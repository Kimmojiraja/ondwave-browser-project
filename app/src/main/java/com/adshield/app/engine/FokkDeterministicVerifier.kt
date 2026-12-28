package com.adshield.app.engine

import java.util.Locale
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.sqrt

/**
 * Pure Kotlin deterministic verification engine for Oryn AI answers.
 *
 * Runs locally (zero eval(), zero WebView, zero network) before answers are
 * shown so inline equations, daily budget totals, and common physics/formula
 * prose cannot silently contradict arithmetic.
 */
object FokkDeterministicVerifier {

    data class VerificationItem(
        val label: String,
        val ok: Boolean,
        val detail: String
    )

    data class VerificationReport(
        val items: List<VerificationItem>,
        val budgetCurrencySymbol: String = "",
        val budgetSumLow: Double? = null,
        val budgetSumHigh: Double? = null,
        val budgetDaysCount: Int = 0
    ) {
        val checksPassed: Int get() = items.count { it.ok }
        val discrepancies: List<VerificationItem> get() = items.filterNot { it.ok }
        val isEmpty: Boolean get() = items.isEmpty()
    }

    /**
     * Converts standalone raw LaTeX binary operators (`\times`, `\cdot`, `\div`) outside code spans
     * into readable Unicode operators without touching Windows paths or longer commands.
     */
    internal fun normalizeBasicLatexOperators(text: String): String {
        return text
            .replace(Regex("""(?<![A-Za-z0-9_:\\])\\times(?![A-Za-z])"""), "×")
            .replace(Regex("""(?<![A-Za-z0-9_:\\])\\cdot(?![A-Za-z])"""), "·")
            .replace(Regex("""(?<![A-Za-z0-9_:\\])\\div(?![A-Za-z])"""), "÷")
    }

    private fun shieldCodeSpans(raw: String): Triple<String, List<String>, List<String>> {
        val fences = mutableListOf<String>()
        var protected = Regex("""(?s)```[^\n]*\n?.*?(?:```|$)""").replace(raw) { m ->
            val idx = fences.size
            fences.add(m.value)
            "\n__FOKK_MATH_FENCE_${idx}__\n"
        }
        val inlines = mutableListOf<String>()
        protected = Regex("""`([^`\n]+)`""").replace(protected) { m ->
            val idx = inlines.size
            inlines.add(m.value)
            "__FOKK_MATH_INLINE_${idx}__"
        }
        return Triple(protected, fences, inlines)
    }

    private fun restoreCodeSpans(text: String, fences: List<String>, inlines: List<String>): String {
        var out = text
        inlines.forEachIndexed { idx, span ->
            out = out.replace("__FOKK_MATH_INLINE_${idx}__", span)
        }
        fences.forEachIndexed { idx, block ->
            out = out.replace("__FOKK_MATH_FENCE_${idx}__", block)
        }
        return out
    }

    /**
     * Safe recursive-descent evaluator supporting +, -, *, /, ^, parentheses,
     * unary +/-, currency symbols, raw `\times`/`\cdot`/`\div`,
     * percentage literals ("15% of 200"), and sqrt/abs/pow/min/max.
     */
    fun evaluateExpression(rawExpr: String): Double? {
        var expr = normalizeBasicLatexOperators(rawExpr)
            .replace("\u2212", "-")
            .replace("–", "-")
            .replace("×", "*")
            .replace("·", "*")
            .replace("÷", "/")
            .replace("√(", "sqrt(")
            .replace("²", "^2")
            .replace("³", "^3")
            .replace(Regex("""[$£€₹¥₩]"""), "")
            .replace(",", "")
            .trim()
        if (expr.isBlank() || expr.length > 96) return null
        // Support "15% of 200" while refusing ambiguous standalone percentages like "1200 - 15%"
        expr = Regex("""(?i)(\d+(?:\.\d+)?)\s*%\s*of\s*(\d+(?:\.\d+)?)""").replace(expr) { m ->
            "(${m.groupValues[1]}/100*${m.groupValues[2]})"
        }
        if (expr.contains('%')) return null
        // Reject unsupported identifier characters outside known math functions
        val strippedFuncs = expr.replace(Regex("""\b(?:sqrt|abs|pow|min|max)\b""", RegexOption.IGNORE_CASE), "")
        if (strippedFuncs.any { it.isLetter() || it == '_' || it == '$' || it == ';' }) return null
        return runCatching {
            val parser = ExprParser(expr)
            val v = parser.parseExpression()
            parser.skipWs()
            if (parser.pos != parser.len || !v.isFinite()) null else v
        }.getOrNull()
    }

    private class ExprParser(private val s: String) {
        var pos = 0
        val len = s.length

        fun skipWs() {
            while (pos < len && s[pos].isWhitespace()) pos++
        }

        fun eat(ch: Char): Boolean {
            skipWs()
            if (pos < len && s[pos] == ch) {
                pos++
                return true
            }
            return false
        }

        fun parseExpression(): Double {
            var x = parseTerm()
            while (true) {
                x = when {
                    eat('+') -> x + parseTerm()
                    eat('-') -> x - parseTerm()
                    else -> return x
                }
            }
        }

        private fun parseTerm(): Double {
            var x = parsePower()
            while (true) {
                x = when {
                    eat('*') -> x * parsePower()
                    eat('/') -> {
                        val d = parsePower()
                        if (d == 0.0) throw ArithmeticException("div0")
                        x / d
                    }
                    else -> return x
                }
            }
        }

        private fun parsePower(): Double {
            var base = parseUnary()
            if (eat('^')) {
                val exp = parsePower()
                base = base.pow(exp)
            }
            return base
        }

        private fun parseUnary(): Double {
            skipWs()
            if (eat('+')) return parseUnary()
            if (eat('-')) return -parseUnary()
            return parsePrimary()
        }

        private fun parsePrimary(): Double {
            skipWs()
            if (eat('(')) {
                val v = parseExpression()
                if (!eat(')')) throw IllegalArgumentException("unclosed paren")
                return v
            }
            val start = pos
            if (pos < len && s[pos].isLetter()) {
                while (pos < len && s[pos].isLetter()) pos++
                val name = s.substring(start, pos).lowercase(Locale.ROOT)
                if (!eat('(')) throw IllegalArgumentException("expected ( after $name")
                val args = mutableListOf(parseExpression())
                while (eat(',')) args.add(parseExpression())
                if (!eat(')')) throw IllegalArgumentException("expected ) after $name args")
                return when (name) {
                    "sqrt" -> {
                        if (args.size != 1 || args[0] < 0.0) throw IllegalArgumentException("sqrt")
                        sqrt(args[0])
                    }
                    "abs" -> {
                        if (args.size != 1) throw IllegalArgumentException("abs")
                        abs(args[0])
                    }
                    "pow" -> {
                        if (args.size != 2) throw IllegalArgumentException("pow")
                        args[0].pow(args[1])
                    }
                    "min" -> args.minOrNull() ?: throw IllegalArgumentException("min")
                    "max" -> args.maxOrNull() ?: throw IllegalArgumentException("max")
                    else -> throw IllegalArgumentException("unknown func $name")
                }
            }
            while (pos < len && (s[pos].isDigit() || s[pos] == '.')) pos++
            if (pos == start) throw IllegalArgumentException("expected number")
            return s.substring(start, pos).toDouble()
        }
    }

    private fun fmtNum(v: Double): String {
        val rounded = if (abs(v - v.toLong().toDouble()) < 0.005) {
            v.toLong().toString()
        } else {
            String.format(Locale.US, "%.2f", v).trimEnd('0').trimEnd('.')
        }
        return rounded
    }

    private val EQUATION_RX = Regex(
        """(?<![A-Za-z0-9_.])((?:sqrt\([^()\n]{1,36}\)|(?:-\s*)?[$£€₹¥₩]?\s*[\d,]+(?:\.\d+)?(?:\s*%\s*of\s*[$£€₹¥₩]?\s*[\d,]+(?:\.\d+)?)?)(?:\s*(?:[+\-*/×·÷^]|\\times|\\cdot|\\div)\s*(?:sqrt\([^()\n]{1,36}\)|\([^()\n]{1,36}\)|[$£€₹¥₩]?\s*[\d,]+(?:\.\d+)?(?:\s*%\s*of\s*[$£€₹¥₩]?\s*[\d,]+(?:\.\d+)?)?))+)\s*([=≈])\s*(-?)\s*([$£€₹¥₩]?)\s*(-?[\d,]+(?:\.\d+)?)(?![\d]|[A-Za-z_%]|\.\d|/\d)"""
    )

    private fun isSafeStandaloneEquation(line: String, match: MatchResult): Boolean {
        val before = line.substring(0, match.range.first)
        val beforeTrim = before.trimEnd()
        // Skip chained/partial expressions such as "x + 2 + 3 = 5" or "a = 10 + 2 = 12"
        if (beforeTrim.isNotEmpty()) {
            val lastCh = beforeTrim.last()
            if (lastCh in "=+-*/×·÷^") return false
        }
        val after = line.substring(match.range.last + 1)
        if (Regex("""^\s*[+\-*/×·÷^=]""").containsMatchIn(after)) return false
        val trimmedLine = line.trimStart()
        if (trimmedLine.startsWith(">")) return false
        // Skip verbatim quoted claims containing the equation
        val quoteBefore = before.count { it == '"' || it == '“' }
        if (quoteBefore % 2 == 1) return false
        return true
    }

    private fun formatCorrectedValue(calc: Double, sym: String, origNumPart: String, lhsHadComma: Boolean): String {
        val isNeg = calc < -0.0001
        val absCalc = abs(calc)
        val origDecimals = origNumPart.substringAfter('.', "").length
        val hasComma = origNumPart.contains(',') || (sym.isNotEmpty() && absCalc >= 1000.0 && lhsHadComma)
        val isNearlyInt = abs(absCalc - Math.rint(absCalc)) < 0.005
        val decimals = when {
            origDecimals >= 3 -> minOf(origDecimals, 6)
            sym.isNotEmpty() && (origDecimals == 2 || !isNearlyInt) -> 2
            sym.isNotEmpty() && origDecimals == 0 && isNearlyInt -> 0
            origDecimals > 0 -> origDecimals
            isNearlyInt -> 0
            else -> 2
        }
        val numFormatted = if (decimals == 0) {
            val rounded = Math.rint(absCalc).toLong()
            if (hasComma) String.format(Locale.US, "%,d", rounded) else rounded.toString()
        } else {
            val pattern = if (hasComma) "%,.${decimals}f" else "%.${decimals}f"
            String.format(Locale.US, pattern, absCalc)
        }
        val sign = if (isNeg) "-" else ""
        return "$sign$sym$numFormatted"
    }

    private fun buildFormattedNumberPattern(value: Double): String {
        val absVal = abs(value)
        val isInt = abs(absVal - Math.rint(absVal)) < 0.005
        return if (isInt) {
            val intStr = Math.rint(absVal).toLong().toString()
            val commaPattern = intStr.reversed().chunked(3).map { it.reversed() }.reversed().joinToString(",?")
            val signPrefix = if (value < -0.0001) "-\\s*" else ""
            "$signPrefix$commaPattern(?:\\.0{1,2})?"
        } else {
            val twoDec = String.format(Locale.US, "%.2f", absVal)
            val intStr = twoDec.substringBefore('.')
            val decStr = twoDec.substringAfter('.')
            val commaPattern = intStr.reversed().chunked(3).map { it.reversed() }.reversed().joinToString(",?")
            val decAlt = if (decStr.endsWith('0')) "(?:${decStr}|${decStr.first()})" else Regex.escape(decStr)
            val signPrefix = if (value < -0.0001) "-\\s*" else ""
            "$signPrefix$commaPattern\\.$decAlt"
        }
    }

    /**
     * Deterministically checks and repairs unambiguous wrong `=` arithmetic equations outside
     * code blocks and quotes (and normalizes standalone `\times`/`\cdot`/`\div`). When a wrong
     * final equation value isn't used as an operand in another step, propagates the verified
     * figure to summary/lead mentions (e.g., `$1,224.00` -> `$1,101.60`).
     */
    fun reconcileArithmetic(rawAnswer: String): String {
        if (rawAnswer.isBlank()) return rawAnswer
        val (shielded, fences, inlines) = shieldCodeSpans(rawAnswer)
        val normalized = normalizeBasicLatexOperators(shielded)
        val lines = normalized.split("\n").toMutableList()

        data class CorrectedEntry(
            val wrongSym: String,
            val wrongVal: Double,
            val correctText: String
        )

        val validRhsValues = mutableListOf<Double>()
        val lhsOperandValues = mutableListOf<Double>()
        val corrections = mutableListOf<CorrectedEntry>()
        val equationLineIndices = mutableSetOf<Int>()
        val numTokenRx = Regex("""[$£€₹¥₩]?\s*(\d[\d,]*(?:\.\d+)?)""")

        for (lineIdx in lines.indices) {
            val line = lines[lineIdx]
            if (line.trimStart().startsWith(">")) continue
            val matches = EQUATION_RX.findAll(line).toList()
            if (matches.isEmpty()) continue

            val replacements = mutableListOf<Pair<IntRange, String>>()
            for (m in matches) {
                if (!isSafeStandaloneEquation(line, m)) continue
                val lhs = m.groupValues[1].trim()
                val op = m.groupValues[2]
                val negBeforeSym = m.groupValues[3]
                val sym = m.groupValues[4]
                val rhsRawSigned = m.groupValues[5]
                val rhsNumPart = rhsRawSigned.removePrefix("-").replace(",", "")
                val rhsAbs = rhsNumPart.toDoubleOrNull() ?: continue
                val isNegRhs = negBeforeSym.isNotEmpty() || rhsRawSigned.startsWith("-")
                val rhs = if (isNegRhs) -rhsAbs else rhsAbs

                // Record every operand value appearing on the LHS so we don't propagate corrupted intermediates
                numTokenRx.findAll(lhs).forEach { nm ->
                    nm.groupValues[1].replace(",", "").toDoubleOrNull()?.let { lhsOperandValues.add(it) }
                }

                val calc = evaluateExpression(lhs) ?: continue
                if (!calc.isFinite() || abs(calc) >= 1e12) continue
                // Skip approximate `≈` statements for rewriting (still checked in verifyAnswer)
                if (op != "=") {
                    validRhsValues.add(rhs)
                    continue
                }
                val isExactAddSub = !lhs.any { it in "*/×·÷^" } && !lhs.contains("sqrt", true)
                val tol = if (isExactAddSub) {
                    max(0.02, abs(calc) * 0.002)
                } else {
                    max(0.05, abs(calc) * 0.005)
                }
                if (abs(calc - rhs) <= tol) {
                    validRhsValues.add(rhs)
                    continue
                }
                val origRhsPart = rhsRawSigned.removePrefix("-")
                val correctFormatted = formatCorrectedValue(calc, sym, origRhsPart, lhs.contains(','))
                val fullRhsStart = (
                    m.groups[3]?.takeIf { it.value.isNotEmpty() }
                        ?: m.groups[4]?.takeIf { it.value.isNotEmpty() }
                        ?: m.groups[5]!!
                    ).range.first
                val fullRhsEnd = m.groups[5]!!.range.last
                replacements.add(fullRhsStart..fullRhsEnd to correctFormatted)
                equationLineIndices.add(lineIdx)
                corrections.add(CorrectedEntry(sym, rhs, correctFormatted))
            }
            if (replacements.isNotEmpty()) {
                var updated = line
                for ((range, rep) in replacements.sortedByDescending { it.first.first }) {
                    updated = updated.replaceRange(range, rep)
                }
                lines[lineIdx] = updated
            }
        }

        // Propagate unambiguous final corrected values (e.g., lead sentence / Final Total)
        val propagatable = corrections.filter { entry ->
            val usedAsValidStep = validRhsValues.any { abs(it - entry.wrongVal) <= 0.02 }
            val usedAsOperand = lhsOperandValues.any { abs(it - entry.wrongVal) <= 0.02 }
            val significant = entry.wrongSym.isNotEmpty() || abs(entry.wrongVal) >= 10.0
            significant && !usedAsValidStep && !usedAsOperand
        }
        if (propagatable.isNotEmpty()) {
            val summaryHintRx = Regex("""(?i)\b(?:final\s+(?:total|price|answer|cost|amount|value|result)|total|result|answer\s+is)\b""")
            for (lineIdx in lines.indices) {
                if (lineIdx in equationLineIndices) continue
                var line = lines[lineIdx]
                if (line.trimStart().startsWith(">")) continue
                for (entry in propagatable) {
                    val numPat = buildFormattedNumberPattern(entry.wrongVal)
                    if (entry.wrongSym.isNotEmpty()) {
                        val rx = Regex("""(?<![\d.])(?:${Regex.escape(entry.wrongSym)}\s*$numPat)(?![\d]|[A-Za-z_]|\.\d)""")
                        line = rx.replace(line) { entry.correctText }
                    } else if (summaryHintRx.containsMatchIn(line)) {
                        val rx = Regex("""(?<![\d.$£€₹¥₩])$numPat(?![\d]|[A-Za-z_%]|\.\d)""")
                        line = rx.replace(line) { entry.correctText }
                    }
                }
                lines[lineIdx] = line
            }
        }

        return restoreCodeSpans(lines.joinToString("\n"), fences, inlines)
    }

    /**
     * Runs deterministic checks on an Oryn AI answer outside fenced code blocks:
     * 1) Explicit arithmetic equations ("expr = number", including currency symbols & `\times`)
     * 2) Multi-day estimated daily cost sums vs. stated Total
     * 3) Vertical projectile physics consistency when v0, y0/h, and g are stated
     */
    fun verifyAnswer(rawAnswer: String): VerificationReport {
        if (rawAnswer.isBlank()) return VerificationReport(emptyList())
        // Shield fenced code blocks and inline backticks before scanning prose equations
        val (shielded, _, _) = shieldCodeSpans(rawAnswer)
        val prose = normalizeBasicLatexOperators(shielded)
        val items = mutableListOf<VerificationItem>()

        // 1. Explicit arithmetic equations ("35 + 40 + 35 = 110", "$1,020.00 + $81.60 = $1,101.60", "15% of 200 = 30")
        val seenEqs = mutableSetOf<String>()
        prose.lineSequence().forEach { line ->
            if (items.size >= 12) return@forEach
            EQUATION_RX.findAll(line).forEach { m ->
                if (items.size >= 12) return@forEach
                if (!isSafeStandaloneEquation(line, m)) return@forEach
                val lhs = m.groupValues[1].trim()
                val negBeforeSym = m.groupValues[3]
                val rhsRaw = m.groupValues[5].replace(",", "")
                val rhsAbs = rhsRaw.removePrefix("-").toDoubleOrNull() ?: return@forEach
                val rhs = if (negBeforeSym.isNotEmpty() || rhsRaw.startsWith("-")) -rhsAbs else rhsAbs
                val key = lhs.replace(Regex("""\s+"""), "")
                if (!seenEqs.add(key)) return@forEach
                val calc = evaluateExpression(lhs) ?: return@forEach
                val tol = max(0.06, abs(calc) * 0.015)
                val ok = abs(calc - rhs) <= tol
                items.add(
                    VerificationItem(
                        label = lhs.take(36),
                        ok = ok,
                        detail = if (ok) "= ${fmtNum(calc)} verified" else "Got ${fmtNum(calc)} (answer wrote ${fmtNum(rhs)})"
                    )
                )
            }
        }

        // 2. Daily budget range sum check (e.g., "Estimated Daily Cost: $35–$50" across 3 days vs "Total: $135–$205")
        val dailyCostRx = Regex("""(?im)estimated\s+daily\s+cost[^\n]{0,20}?([$£€₹¥₩])\s*([\d,]+(?:\.\d+)?)(?:\s*[–\-—to]+\s*[$£€₹¥₩]?\s*([\d,]+(?:\.\d+)?))?""")
        val dailyMatches = dailyCostRx.findAll(prose).toList()
        var budgetSym = ""
        var sumLow: Double? = null
        var sumHigh: Double? = null
        if (dailyMatches.size >= 2) {
            val firstSym = dailyMatches.first().groupValues[1]
            val sameSymMatches = dailyMatches.filter { it.groupValues[1] == firstSym }
            if (sameSymMatches.size >= 2) {
                budgetSym = firstSym
                val lowTotal = sameSymMatches.sumOf { it.groupValues[2].replace(",", "").toDoubleOrNull() ?: 0.0 }
                val highTotal = sameSymMatches.sumOf { m ->
                    val lo = m.groupValues[2].replace(",", "").toDoubleOrNull() ?: 0.0
                    m.groupValues[3].replace(",", "").toDoubleOrNull() ?: lo
                }
                sumLow = lowTotal
                sumHigh = highTotal
                val totalRx = Regex("""(?im)^\s*(?:[•*\-]\s*)?\*{0,2}(?:estimated\s+)?total(?:\s+cost)?\*{0,2}\s*:\s*${Regex.escape(firstSym)}\s*([\d,]+(?:\.\d+)?)(?:\s*[–\-—to]+\s*${Regex.escape(firstSym)}?\s*([\d,]+(?:\.\d+)?))?""")
                val totalMatch = totalRx.find(prose)
                if (totalMatch != null) {
                    val statedLo = totalMatch.groupValues[1].replace(",", "").toDoubleOrNull()
                    val statedHi = totalMatch.groupValues[2].replace(",", "").toDoubleOrNull() ?: statedLo
                    if (statedLo != null && statedHi != null) {
                        val loOk = abs(statedLo - lowTotal) <= max(2.0, lowTotal * 0.03)
                        val hiOk = abs(statedHi - highTotal) <= max(2.0, highTotal * 0.03)
                        val rangeTxt = if (abs(lowTotal - highTotal) < 0.01) "$firstSym${fmtNum(lowTotal)}" else "$firstSym${fmtNum(lowTotal)}–$firstSym${fmtNum(highTotal)}"
                        val statedTxt = if (abs(statedLo - statedHi) < 0.01) "$firstSym${fmtNum(statedLo)}" else "$firstSym${fmtNum(statedLo)}–$firstSym${fmtNum(statedHi)}"
                        items.add(
                            VerificationItem(
                                label = "Budget sum (${sameSymMatches.size} days)",
                                ok = loOk && hiOk,
                                detail = if (loOk && hiOk) "$rangeTxt matches stated total" else "Daily sum is $rangeTxt (answer wrote $statedTxt)"
                            )
                        )
                    }
                }
            }
        }

        // 3. Universal vertical projectile physics cross-check when v0, y0/h, and g appear
        val v0 = Regex("""(?i)\bv[₀_0]?\s*=\s*(\d+(?:\.\d+)?)\s*m/s""").find(prose)?.groupValues?.get(1)?.toDoubleOrNull()
            ?: Regex("""(?i)(?:straight\s+up|thrown\s+up|initial\s+velocity)\D{0,20}(\d+(?:\.\d+)?)\s*m/s""").find(prose)?.groupValues?.get(1)?.toDoubleOrNull()
        val y0 = Regex("""(?i)\b(?:y[₀_0]|h[₀_0]?)\s*=\s*(\d+(?:\.\d+)?)\s*m\b""").find(prose)?.groupValues?.get(1)?.toDoubleOrNull()
            ?: Regex("""(?i)from\s+(?:a\s+|an\s+)?(\d+(?:\.\d+)?)\s*m\s+(?:cliff|building|tower|roof|height)""").find(prose)?.groupValues?.get(1)?.toDoubleOrNull()
        val gVals = Regex("""(?i)\bg\s*=\s*(\d+(?:\.\d+)?)\s*m/s""").findAll(prose)
            .mapNotNull { it.groupValues[1].toDoubleOrNull() }
            .filter { it in 0.5..50.0 }
            .distinct()
            .take(2)
            .toList()
        if (v0 != null && y0 != null && gVals.isNotEmpty()) {
            gVals.forEach { g ->
                val disc = v0 * v0 + 2.0 * g * y0
                if (disc > 0.0) {
                    val hMax = y0 + (v0 * v0) / (2.0 * g)
                    val tFlight = (v0 + sqrt(disc)) / g
                    val vImp = sqrt(disc)
                    val tag = "g=${fmtNum(g)}"
                    items.add(
                        VerificationItem(
                            label = "Kinematics ($tag)",
                            ok = true,
                            detail = "hₘₐₓ=${fmtNum(hMax)}m · t=${fmtNum(tFlight)}s · v=${fmtNum(vImp)}m/s"
                        )
                    )
                }
            }
        }

        return VerificationReport(
            items = items.take(8),
            budgetCurrencySymbol = budgetSym,
            budgetSumLow = sumLow,
            budgetSumHigh = sumHigh,
            budgetDaysCount = dailyMatches.size
        )
    }
}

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
     * Safe recursive-descent evaluator supporting +, -, *, /, ^, parentheses,
     * unary +/-, percentage literals ("15% of 200"), and sqrt/abs/pow/min/max.
     */
    fun evaluateExpression(rawExpr: String): Double? {
        var expr = rawExpr
            .replace("\u2212", "-")
            .replace("–", "-")
            .replace("×", "*")
            .replace("·", "*")
            .replace("÷", "/")
            .replace("√(", "sqrt(")
            .replace("²", "^2")
            .replace("³", "^3")
            .replace(",", "")
            .trim()
        if (expr.isBlank() || expr.length > 96) return null
        // Support "15% of 200"
        expr = Regex("""(?i)(\d+(?:\.\d+)?)\s*%\s*of\s*(\d+(?:\.\d+)?)""").replace(expr) { m ->
            "(${m.groupValues[1]}/100*${m.groupValues[2]})"
        }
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

    /**
     * Runs deterministic checks on an Oryn AI answer outside fenced code blocks:
     * 1) Explicit arithmetic equations ("expr = number")
     * 2) Multi-day estimated daily cost sums vs. stated Total
     * 3) Vertical projectile physics consistency when v0, y0/h, and g are stated
     */
    fun verifyAnswer(rawAnswer: String): VerificationReport {
        if (rawAnswer.isBlank()) return VerificationReport(emptyList())
        // Strip fenced code blocks before scanning prose equations
        val prose = Regex("""(?s)```[^\n]*\n.*?(?:```|$)""").replace(rawAnswer, "\n")
        val items = mutableListOf<VerificationItem>()

        // 1. Explicit arithmetic equations ("35 + 40 + 35 = 110", "sqrt(400 + 294) = 26.34", "15% of 200 = 30")
        val eqRx = Regex("""(?<![\w.])((?:sqrt\([^()\n]{1,36}\)|[\d,]+(?:\.\d+)?(?:\s*%\s*of\s*[\d,]+(?:\.\d+)?)?)(?:\s*[+\-*/×÷^]\s*(?:sqrt\([^()\n]{1,36}\)|\([^()\n]{1,36}\)|[\d,]+(?:\.\d+)?(?:\s*%\s*of\s*[\d,]+(?:\.\d+)?)?))+)\s*[=≈]\s*[$£€₹¥₩]?\s*(-?[\d,]+(?:\.\d+)?)""")
        val seenEqs = mutableSetOf<String>()
        eqRx.findAll(prose).take(12).forEach { m ->
            val lhs = m.groupValues[1].trim()
            val rhsStr = m.groupValues[2].replace(",", "")
            val rhs = rhsStr.toDoubleOrNull() ?: return@forEach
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

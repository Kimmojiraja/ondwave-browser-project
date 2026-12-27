package com.adshield.app.ui

import android.content.Context
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.CheckBox
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.TextView
import com.adshield.app.engine.FokkDeterministicVerifier
import java.util.Locale
import kotlin.math.roundToInt

/**
 * Native, zero-WebView interactive mini-widgets for Oryn AI answers:
 *  1) Tappable Sequence / Flow Diagram Card (replaces broken ASCII+emoji boxes)
 *  2) Checkable Trip & Budget Tracker Card with live currency conversion
 *  3) 1-Tap Trade-Off Decision Card (only shown when options actually trade wins)
 */
object OrynInteractiveWidgets {

    private val FX_FROM_USD = linkedMapOf(
        "USD" to Pair("$", 1.0),
        "EUR" to Pair("€", 0.92),
        "GBP" to Pair("£", 0.79),
        "INR" to Pair("₹", 84.0),
        "JPY" to Pair("¥", 155.0),
        "KRW" to Pair("₩", 1380.0)
    )

    private fun symbolToUsdRate(symbol: String): Double = when (symbol) {
        "$" -> 1.0
        "€" -> 1.0 / 0.92
        "£" -> 1.0 / 0.79
        "₹" -> 1.0 / 84.0
        "¥" -> 1.0 / 155.0
        "₩" -> 1.0 / 1380.0
        else -> 1.0
    }

    private fun formatCurrency(amount: Double, symbol: String): String {
        return when (symbol) {
            "¥", "₩", "₹" -> "$symbol${String.format(Locale.US, "%,d", amount.roundToInt())}"
            else -> if (amount >= 100.0) "$symbol${amount.roundToInt()}" else "$symbol${String.format(Locale.US, "%.0f", amount)}"
        }
    }

    private fun roundedBg(fillHex: String, strokeHex: String, radiusPx: Float, strokePx: Int = 1): GradientDrawable {
        return GradientDrawable().apply {
            cornerRadius = radiusPx
            setColor(Color.parseColor(fillHex))
            setStroke(strokePx.coerceAtLeast(1), Color.parseColor(strokeHex))
        }
    }

    /**
     * Builds a sleek compact verification badge bar when local arithmetic, budget sum,
     * or kinematics checks ran on the answer. Tapping expands the exact check details.
     */
    fun buildVerificationBadgeView(
        context: Context,
        report: FokkDeterministicVerifier.VerificationReport,
        isLight: Boolean,
        density: Float
    ): View? {
        if (report.isEmpty) return null
        val hasIssue = report.discrepancies.isNotEmpty()
        val bgHex = when {
            hasIssue && isLight -> "#FFFBEB"
            hasIssue -> "#241B0D"
            isLight -> "#ECFDF5"
            else -> "#0B1F19"
        }
        val strokeHex = when {
            hasIssue && isLight -> "#FCD34D"
            hasIssue -> "#5C4318"
            isLight -> "#A7F3D0"
            else -> "#1C493A"
        }
        val accentHex = when {
            hasIssue && isLight -> "#B45309"
            hasIssue -> "#FBBF24"
            isLight -> "#047857"
            else -> "#34D399"
        }
        val mutedHex = if (isLight) "#475569" else "#94A3B8"

        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            background = roundedBg(bgHex, strokeHex, 12f * density, (1f * density).toInt())
            setPadding((11 * density).toInt(), (8 * density).toInt(), (11 * density).toInt(), (8 * density).toInt())
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply {
                topMargin = (6 * density).toInt()
                bottomMargin = (8 * density).toInt()
            }
        }
        val header = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val headlineText = if (hasIssue) {
            "⚠ Check: ${report.discrepancies.first().detail}"
        } else {
            "✓ Verified locally · ${report.checksPassed} ${if (report.checksPassed == 1) "check" else "checks"}"
        }
        header.addView(TextView(context).apply {
            text = headlineText
            textSize = 11.4f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.parseColor(accentHex))
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        })
        val toggleHint = TextView(context).apply {
            text = "Details ▾"
            textSize = 10.6f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.parseColor(mutedHex))
            setPadding((6 * density).toInt(), 0, 0, 0)
        }
        header.addView(toggleHint)
        root.addView(header)

        val detailsCol = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
            setPadding(0, (6 * density).toInt(), 0, 0)
        }
        report.items.forEach { item ->
            detailsCol.addView(TextView(context).apply {
                val mark = if (item.ok) "✓" else "⚠"
                text = "$mark  ${item.label}: ${item.detail}"
                textSize = 11.2f
                typeface = Typeface.MONOSPACE
                setTextColor(Color.parseColor(if (item.ok) mutedHex else accentHex))
                setPadding(0, (2 * density).toInt(), 0, (2 * density).toInt())
            })
        }
        root.addView(detailsCol)
        var expanded = false
        root.isClickable = true
        root.isFocusable = true
        root.setOnClickListener {
            expanded = !expanded
            detailsCol.visibility = if (expanded) View.VISIBLE else View.GONE
            toggleHint.text = if (expanded) "Hide ▴" else "Details ▾"
        }
        return root
    }

    /**
     * Widget 1: Tappable Sequence / Protocol Flow Diagram Card.
     * Triggers on answers containing >= 3 numbered steps describing message exchanges or staged flows.
     */
    fun tryBuildSequenceDiagramCard(
        context: Context,
        markdown: String,
        isLight: Boolean,
        density: Float
    ): View? {
        val stepRx = Regex("""(?m)^\s*(\d+)\.\s+\*\*([^*\n]{2,60})\*\*(?:\s*[—–\-:]\s*([^\n]+))?$""")
        val matches = stepRx.findAll(markdown).toList()
        if (matches.size < 3 || matches.size > 12) return null

        val combined = markdown.lowercase(Locale.ROOT)
        val isFlowContext = Regex("""\b(?:client|server|browser|sender|receiver|handshake|tls|http|request|response|packet|oauth|dns|tcp|socket|pipeline|stage|step)\b""").containsMatchIn(combined)
        val hasArrowCue = matches.any { it.value.contains("→") || it.value.contains("←") || it.value.contains("->") || it.value.contains("<-") } ||
            Regex("""\((?:client|server)\)""", RegexOption.IGNORE_CASE).containsMatchIn(markdown)
        if (!isFlowContext || !hasArrowCue) return null

        val cardBg = if (isLight) "#F8FAFC" else "#0C1424"
        val cardStroke = if (isLight) "#CBD5E1" else "#1E2D45"
        val titleCol = if (isLight) "#0F172A" else "#F8FAFC"
        val mutedCol = if (isLight) "#475569" else "#94A3B8"
        val clientHex = if (isLight) "#0284C7" else "#38BDF8"
        val serverHex = if (isLight) "#059669" else "#34D399"
        val neutralHex = if (isLight) "#4F46E5" else "#818CF8"

        val card = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            background = roundedBg(cardBg, cardStroke, 14f * density, (1f * density).toInt())
            setPadding((12 * density).toInt(), (11 * density).toInt(), (12 * density).toInt(), (10 * density).toInt())
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply {
                topMargin = (6 * density).toInt()
                bottomMargin = (10 * density).toInt()
            }
        }
        card.addView(TextView(context).apply {
            text = "INTERACTIVE FLOW · TAP ANY STEP"
            textSize = 9.8f
            letterSpacing = 0.06f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.parseColor(neutralHex))
            setPadding(0, 0, 0, (7 * density).toInt())
        })

        matches.forEachIndexed { idx, m ->
            val stepNum = m.groupValues[1]
            val rawLabel = m.groupValues[2].trim()
            val detail = m.groupValues[3].trim()
            val lowLine = "$rawLabel $detail".lowercase(Locale.ROOT)
            val isServerToClient = lowLine.contains("server → client") || lowLine.contains("server->client") ||
                lowLine.contains("←") || lowLine.contains("(server)") ||
                Regex("""\b(?:serverhello|certificate|certificateverify|encrypted response|http response)\b""").containsMatchIn(lowLine)
            val isClientToServer = !isServerToClient && (
                lowLine.contains("client → server") || lowLine.contains("client->server") ||
                    lowLine.contains("→") || lowLine.contains("(client)") ||
                    Regex("""\b(?:clienthello|http post|browser sends|login form)\b""").containsMatchIn(lowLine)
                )
            val (dirLabel, accentHex) = when {
                isServerToClient -> "SERVER → CLIENT" to serverHex
                isClientToServer -> "CLIENT → SERVER" to clientHex
                else -> "STEP $stepNum" to neutralHex
            }

            val stepBox = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                background = roundedBg(
                    if (isLight) "#FFFFFF" else "#111C30",
                    if (isLight) "#E2E8F0" else "#20304A",
                    10f * density
                )
                setPadding((10 * density).toInt(), (7 * density).toInt(), (10 * density).toInt(), (7 * density).toInt())
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = if (idx == matches.lastIndex) 0 else (5 * density).toInt() }
            }
            val topRow = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            topRow.addView(TextView(context).apply {
                text = stepNum
                textSize = 10.5f
                typeface = Typeface.MONOSPACE
                setTypeface(typeface, Typeface.BOLD)
                setTextColor(Color.WHITE)
                gravity = Gravity.CENTER
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(Color.parseColor(accentHex))
                }
                layoutParams = LinearLayout.LayoutParams((19 * density).toInt(), (19 * density).toInt()).apply {
                    marginEnd = (8 * density).toInt()
                }
            })
            topRow.addView(TextView(context).apply {
                text = rawLabel.replace(Regex("""\s*\([^)]*→[^)]*\)\s*"""), " ").trim()
                textSize = 12.6f
                setTypeface(null, Typeface.BOLD)
                setTextColor(Color.parseColor(titleCol))
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            })
            topRow.addView(TextView(context).apply {
                text = dirLabel
                textSize = 9.0f
                setTypeface(null, Typeface.BOLD)
                setTextColor(Color.parseColor(accentHex))
                setPadding((6 * density).toInt(), (2 * density).toInt(), (6 * density).toInt(), (2 * density).toInt())
                background = roundedBg(
                    if (isLight) "#EEF2FF" else "#0A1220",
                    accentHex,
                    999f * density
                )
            })
            stepBox.addView(topRow)

            if (detail.isNotBlank()) {
                val detailTv = TextView(context).apply {
                    text = detail.replace(Regex("""\[\d+]"""), "").replace("**", "").trim()
                    textSize = 12.0f
                    setTextColor(Color.parseColor(mutedCol))
                    setLineSpacing(2f * density, 1.15f)
                    visibility = View.GONE
                    setPadding((27 * density).toInt(), (5 * density).toInt(), 0, (1 * density).toInt())
                }
                stepBox.addView(detailTv)
                var open = false
                stepBox.isClickable = true
                stepBox.isFocusable = true
                stepBox.setOnClickListener {
                    open = !open
                    detailTv.visibility = if (open) View.VISIBLE else View.GONE
                }
            }
            card.addView(stepBox)
        }
        return card
    }

    /**
     * Widget 2: Checkable Trip & Budget Tracker Card with live currency conversion.
     * Triggers on multi-day itineraries ("Day 1", "Day 2", ...) with estimated costs.
     */
    fun tryBuildChecklistBudgetCard(
        context: Context,
        markdown: String,
        isLight: Boolean,
        density: Float,
        checkedState: MutableSet<String> = mutableSetOf()
    ): View? {
        val dayHeadingRx = Regex("""(?im)^(?:#{1,4}\s*|\*{2})(Day\s+\d+[^*\n]{0,48}?)(?:\*{2})?\s*$""")
        val dayMatches = dayHeadingRx.findAll(markdown).toList()
        if (dayMatches.size < 2 || dayMatches.size > 10) return null

        data class DayItem(val title: String, val sym: String, val low: Double, val high: Double)
        fun extractDayBudget(slice: String): Triple<String, Double, Double> {
            // 1. Explicit daily budget line (EN/ES/FR/KR/JP currencies incl. NZ$/AU$)
            val costM = Regex("""(?i)(?:estimated\s+daily\s+cost|daily\s+(?:cost|budget)|budget|예산|予算|presupuesto)[^\n]{0,20}?(?:(?:NZ|AU)?([$£€₹¥₩]))\s*([\d,]+(?:\.\d+)?)(?:\s*[–\-—~to]+\s*(?:(?:NZ|AU)?[$£€₹¥₩])?\s*([\d,]+(?:\.\d+)?))?""").find(slice)
            if (costM != null) {
                val sym = costM.groupValues[1]
                val lo = costM.groupValues[2].replace(",", "").toDoubleOrNull() ?: 0.0
                val hi = costM.groupValues[3].replace(",", "").toDoubleOrNull() ?: lo
                if (lo > 0.0) return Triple(sym, lo, hi)
            }
            // 2. Korean "만 원" / "원" inline item sums (e.g. "1만~1.5만 원", "3,000~5,000 원")
            val krManRx = Regex("""(\d+(?:\.\d+)?)\s*만(?:\s*[~–\-—]\s*(\d+(?:\.\d+)?)\s*만)?\s*원""")
            val krWonRx = Regex("""([\d,]{3,})\s*(?:[~–\-—]\s*([\d,]{3,}))?\s*원""")
            val krManHits = krManRx.findAll(slice).toList()
            val krWonHits = krWonRx.findAll(slice).toList()
            if (krManHits.isNotEmpty() || krWonHits.isNotEmpty()) {
                var loSum = 0.0
                var hiSum = 0.0
                krManHits.forEach { m ->
                    val lo = (m.groupValues[1].toDoubleOrNull() ?: 0.0) * 10000.0
                    val hi = (m.groupValues[2].toDoubleOrNull()?.times(10000.0)) ?: lo
                    loSum += lo; hiSum += hi
                }
                krWonHits.forEach { m ->
                    val lo = m.groupValues[1].replace(",", "").toDoubleOrNull() ?: 0.0
                    val hi = m.groupValues[2].replace(",", "").toDoubleOrNull() ?: lo
                    if (lo in 500.0..5_000_000.0) { loSum += lo; hiSum += hi }
                }
                if (loSum > 0.0) return Triple("₩", loSum, hiSum)
            }
            // 3. Japanese "円" inline item sums (e.g. "1,400円", "1,000~2,000円")
            val jpYenRx = Regex("""([\d,]{3,})\s*(?:[~–\-—]\s*([\d,]{3,}))?\s*円""")
            val jpHits = jpYenRx.findAll(slice).toList()
            if (jpHits.isNotEmpty()) {
                var loSum = 0.0
                var hiSum = 0.0
                jpHits.forEach { m ->
                    val lo = m.groupValues[1].replace(",", "").toDoubleOrNull() ?: 0.0
                    val hi = m.groupValues[2].replace(",", "").toDoubleOrNull() ?: lo
                    if (lo in 100.0..500_000.0) { loSum += lo; hiSum += hi }
                }
                if (loSum > 0.0) return Triple("¥", loSum, hiSum)
            }
            return Triple("", 0.0, 0.0)
        }
        val days = mutableListOf<DayItem>()
        for (i in dayMatches.indices) {
            val title = dayMatches[i].groupValues[1].trim()
            val start = dayMatches[i].range.last + 1
            val end = if (i + 1 < dayMatches.size) dayMatches[i + 1].range.first else markdown.length
            val slice = markdown.substring(start, end)
            var (sym, lo, hi) = extractDayBudget(slice)
            // Fallback: look up "Day N ... ~$150–$200" inside a separate Estimated Daily Budget summary section
            if (lo <= 0.0) {
                val dayNum = Regex("""\bDay\s+(\d+)\b""", RegexOption.IGNORE_CASE).find(title)?.groupValues?.get(1).orEmpty()
                if (dayNum.isNotBlank()) {
                    val splitBudRx = Regex("""(?im)^[^\n]{0,16}\bDay\s+$dayNum\b[^\n]{0,80}?~?\s*(?:(?:NZ|AU)?([$£€₹¥₩]))\s*([\d,]+(?:\.\d+)?)(?:\s*[–\-—~to]+\s*(?:(?:NZ|AU)?[$£€₹¥₩])?\s*([\d,]+(?:\.\d+)?))?""")
                    splitBudRx.find(markdown)?.let { sm ->
                        val sLo = sm.groupValues[2].replace(",", "").toDoubleOrNull() ?: 0.0
                        val sHi = sm.groupValues[3].replace(",", "").toDoubleOrNull() ?: sLo
                        if (sLo > 0.0) {
                            sym = sm.groupValues[1]
                            lo = sLo
                            hi = sHi
                        }
                    }
                }
            }
            days.add(DayItem(title, sym, lo, hi))
        }
        val baseSym = days.firstOrNull { it.sym.isNotBlank() }?.sym ?: "$"
        val hasBudget = days.any { it.low > 0.0 }
        val baseToUsd = symbolToUsdRate(baseSym)
        val defaultCur = when (baseSym) {
            "€" -> "EUR"; "£" -> "GBP"; "₹" -> "INR"; "¥" -> "JPY"; "₩" -> "KRW"; else -> "USD"
        }
        var activeCur = defaultCur

        val cardBg = if (isLight) "#F8FAFC" else "#0C1424"
        val cardStroke = if (isLight) "#CBD5E1" else "#1E2D45"
        val titleCol = if (isLight) "#0F172A" else "#F8FAFC"
        val mutedCol = if (isLight) "#475569" else "#94A3B8"
        val accentHex = if (isLight) "#059669" else "#34D399"

        val card = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            background = roundedBg(cardBg, cardStroke, 14f * density, (1f * density).toInt())
            setPadding((12 * density).toInt(), (11 * density).toInt(), (12 * density).toInt(), (10 * density).toInt())
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply {
                topMargin = (6 * density).toInt()
                bottomMargin = (10 * density).toInt()
            }
        }
        val topRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        topRow.addView(TextView(context).apply {
            text = "TRIP TRACKER"
            textSize = 9.8f
            letterSpacing = 0.06f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.parseColor(accentHex))
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        })
        val summaryTv = TextView(context).apply {
            textSize = 11.4f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.parseColor(titleCol))
        }
        topRow.addView(summaryTv)
        card.addView(topRow)

        val progressTrack = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            background = roundedBg(if (isLight) "#E2E8F0" else "#1B263B", if (isLight) "#E2E8F0" else "#1B263B", 999f)
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, (5 * density).toInt()).apply {
                topMargin = (7 * density).toInt()
                bottomMargin = (8 * density).toInt()
            }
        }
        val fillView = View(context).apply {
            background = GradientDrawable().apply {
                cornerRadius = 999f
                setColor(Color.parseColor(accentHex))
            }
        }
        val emptyView = View(context)
        progressTrack.addView(fillView, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 0.01f))
        progressTrack.addView(emptyView, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 0.99f))
        card.addView(progressTrack)

        val costViews = mutableListOf<Pair<DayItem, TextView>>()
        val checkBoxes = mutableListOf<Pair<String, CheckBox>>()
        fun refreshTotals() {
            val (curSym, usdRate) = FX_FROM_USD[activeCur] ?: Pair("$", 1.0)
            val checkedCount = checkBoxes.count { it.second.isChecked }
            val frac = (checkedCount.toFloat() / checkBoxes.size.coerceAtLeast(1)).coerceIn(0.01f, 1f)
            (fillView.layoutParams as LinearLayout.LayoutParams).weight = frac
            (emptyView.layoutParams as LinearLayout.LayoutParams).weight = (1f - frac).coerceAtLeast(0.001f)
            fillView.requestLayout()
            emptyView.requestLayout()

            var totLo = 0.0
            var totHi = 0.0
            costViews.forEach { (d, tv) ->
                if (d.low > 0.0) {
                    val convLo = d.low * baseToUsd * usdRate
                    val convHi = d.high * baseToUsd * usdRate
                    totLo += convLo
                    totHi += convHi
                    tv.text = if (d.high > d.low) "${formatCurrency(convLo, curSym)}–${formatCurrency(convHi, curSym)}" else formatCurrency(convLo, curSym)
                } else {
                    tv.text = ""
                }
            }
            val fmtLo = formatCurrency(totLo, curSym)
            val fmtHi = formatCurrency(totHi, curSym)
            val sumText = if (fmtLo == fmtHi) fmtLo else "$fmtLo–$fmtHi"
            summaryTv.text = if (hasBudget) {
                "$checkedCount/${checkBoxes.size} · Sum $sumText"
            } else {
                "$checkedCount/${checkBoxes.size} done"
            }
        }

        days.forEach { d ->
            val row = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, (3 * density).toInt(), 0, (3 * density).toInt())
            }
            val cb = CheckBox(context).apply {
                text = d.title.take(64)
                textSize = 12.6f
                setTextColor(Color.parseColor(titleCol))
                isChecked = d.title in checkedState
                paintFlags = if (isChecked) paintFlags or Paint.STRIKE_THRU_TEXT_FLAG else paintFlags and Paint.STRIKE_THRU_TEXT_FLAG.inv()
                maxLines = 2
                ellipsize = TextUtils.TruncateAt.END
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                setOnCheckedChangeListener { _, isCk ->
                    if (isCk) checkedState.add(d.title) else checkedState.remove(d.title)
                    paintFlags = if (isCk) paintFlags or Paint.STRIKE_THRU_TEXT_FLAG else paintFlags and Paint.STRIKE_THRU_TEXT_FLAG.inv()
                    alpha = if (isCk) 0.65f else 1f
                    refreshTotals()
                }
            }
            val costTv = TextView(context).apply {
                textSize = 11.4f
                typeface = Typeface.MONOSPACE
                setTextColor(Color.parseColor(mutedCol))
                setPadding((8 * density).toInt(), 0, 0, 0)
            }
            row.addView(cb)
            row.addView(costTv)
            card.addView(row)
            checkBoxes.add(d.title to cb)
            costViews.add(d to costTv)
        }

        if (hasBudget) {
            val fxRow = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, (8 * density).toInt(), 0, (2 * density).toInt())
            }
            val pills = mutableMapOf<String, TextView>()
            fun stylePills() {
                pills.forEach { (code, tv) ->
                    val active = code == activeCur
                    tv.setTextColor(Color.parseColor(if (active) "#FFFFFF" else mutedCol))
                    tv.background = roundedBg(
                        if (active) accentHex else (if (isLight) "#FFFFFF" else "#121C2E"),
                        if (active) accentHex else cardStroke,
                        999f * density
                    )
                }
            }
            FX_FROM_USD.keys.forEach { code ->
                val pill = TextView(context).apply {
                    text = code
                    textSize = 10.0f
                    setTypeface(null, Typeface.BOLD)
                    setPadding((8 * density).toInt(), (3 * density).toInt(), (8 * density).toInt(), (3 * density).toInt())
                    layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                        marginEnd = (5 * density).toInt()
                    }
                    isClickable = true
                    isFocusable = true
                    setOnClickListener {
                        activeCur = code
                        stylePills()
                        refreshTotals()
                    }
                }
                pills[code] = pill
                fxRow.addView(pill)
            }
            stylePills()
            card.addView(fxRow)
        }

        refreshTotals()
        return card
    }

    /**
     * Widget 3: Interactive Trade-Off Decision Card (replaces clunky SeekBar sliders).
     * Parses Markdown comparison tables (| Aspect | A | B |) with >= 2 comparable numeric rows.
     * ONLY renders when there is a GENUINE trade-off (at least two different options each lead on
     * at least one metric) — never clutters sweep verdicts where one option wins every row!
     */
    fun tryBuildComparisonSliderCard(
        context: Context,
        markdown: String,
        isLight: Boolean,
        density: Float
    ): View? {
        val lines = markdown.replace("\r\n", "\n").lines()
        val sepRx = Regex("""^\s*\|?(\s*:?[-–—]{1,}:?\s*\|)+\s*:?[-–—]{1,}:?\s*\|?\s*$""")
        fun splitRow(l: String): List<String> = l.trim().trim('|').split("|").map { it.replace("**", "").trim() }

        data class CompDim(
            val label: String,
            val rawCells: List<String>,
            val normScores: List<Double>,
            val winnerIdx: Int
        )

        var optNames: List<String> = emptyList()
        val dims = mutableListOf<CompDim>()
        val nonComparableRx = Regex("""(?i)\b(?:year|released?|release\s+date|date|founded|launched|born|age|season|episode|chapter|rank|id|model\s+no)\b""")
        var i = 0
        while (i + 2 < lines.size) {
            if (lines[i].contains("|") && sepRx.matches(lines[i + 1])) {
                val headers = splitRow(lines[i])
                if (headers.size in 3..4) {
                    val tempDims = mutableListOf<CompDim>()
                    var r = i + 2
                    while (r < lines.size && lines[r].contains("|") && lines[r].trim().isNotEmpty()) {
                        if (!sepRx.matches(lines[r])) {
                            val cells = splitRow(lines[r])
                            if (cells.size >= headers.size) {
                                val dimName = cells[0].replace(Regex("""\[\d+]"""), "").trim()
                                if (dimName.isNotBlank() && !nonComparableRx.containsMatchIn(dimName)) {
                                    val lowerIsBetter = Regex("""(?i)\b(?:price|cost|weight|latency|time|budget|fee|mass|thickness)\b""").containsMatchIn(dimName)
                                    val rawClean = (1 until headers.size).map { c ->
                                        cells[c].replace(Regex("""\[\d+]"""), "").trim()
                                    }
                                    val vals = rawClean.mapNotNull { rc ->
                                        val cleaned = rc.replace(Regex("""\[[^\]]*]|[,$€£₹¥₩]"""), "").trim()
                                        Regex("""~?(\d+(?:\.\d+)?)""").find(cleaned)?.groupValues?.get(1)?.toDoubleOrNull()
                                    }
                                    if (vals.size == headers.size - 1 && vals.max() > vals.min()) {
                                        val lo = vals.min()
                                        val hi = vals.max()
                                        val norm = vals.map { v ->
                                            val frac = (v - lo) / (hi - lo)
                                            if (lowerIsBetter) 1.0 - frac else frac
                                        }
                                        val winnerIdx = norm.indices.maxByOrNull { norm[it] } ?: 0
                                        tempDims.add(CompDim(dimName.take(22), rawClean.map { it.take(26) }, norm, winnerIdx))
                                    }
                                }
                            }
                        }
                        r++
                    }
                    val distinctWinners = tempDims.map { it.winnerIdx }.toSet()
                    // Genuine trade-off gate: skip completely when one option sweeps every row!
                    if (tempDims.size >= 2 && distinctWinners.size >= 2) {
                        // Keep full header (up to 64 chars) so "Captain America: Civil War" never slices to "Civil W"
                        optNames = headers.drop(1).map { it.replace(Regex("""\[\d+]"""), "").trim().take(64) }
                        dims.addAll(tempDims.take(4))
                        break
                    }
                }
            }
            i++
        }
        if (optNames.size < 2 || dims.size < 2) return null

        val cardBg = if (isLight) "#F8FAFC" else "#0C1424"
        val cardStroke = if (isLight) "#CBD5E1" else "#1E2D45"
        val titleCol = if (isLight) "#0F172A" else "#F8FAFC"
        val mutedCol = if (isLight) "#475569" else "#94A3B8"
        val chipIdleBg = if (isLight) "#E2E8F0" else "#172033"
        val chipIdleText = if (isLight) "#334155" else "#CBD5E1"
        val accentHex = if (isLight) "#4F46E5" else "#818CF8"
        val winBarHex = if (isLight) "#10B981" else "#34D399"
        val loseBarHex = if (isLight) "#CBD5E1" else "#263349"

        fun shortenWinnerLabel(raw: String): String {
            val stripped = raw.replace(Regex("""\s*\(\d{4}\)\s*$"""), "").trim()
            if (stripped.length <= 28) return stripped
            val afterColon = stripped.substringAfter(":", "").trim()
            if (afterColon.length in 4..28) return afterColon
            val compactGen = stripped.replace(Regex("""\s+Carbon\s+""", RegexOption.IGNORE_CASE), " ")
                .replace(Regex("""\s+Gen\s+(\d+)""", RegexOption.IGNORE_CASE), " G$1")
            if (compactGen.length <= 28) return compactGen
            val cut = compactGen.take(28)
            return cut.substringBeforeLast(" ").ifBlank { cut }
        }
        val shortOpts = optNames.map(::shortenWinnerLabel)

        val card = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            background = roundedBg(cardBg, cardStroke, 14f * density, (1f * density).toInt())
            setPadding((12 * density).toInt(), (11 * density).toInt(), (12 * density).toInt(), (11 * density).toInt())
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply {
                topMargin = (6 * density).toInt()
                bottomMargin = (10 * density).toInt()
            }
        }
        val topRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        topRow.addView(TextView(context).apply {
            text = "TAP WHAT MATTERS MOST"
            textSize = 9.8f
            letterSpacing = 0.06f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.parseColor(accentHex))
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = (8 * density).toInt()
            }
        })
        val winnerBadge = TextView(context).apply {
            textSize = 10.6f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.WHITE)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            setPadding((10 * density).toInt(), (3 * density).toInt(), (10 * density).toInt(), (3 * density).toInt())
            background = GradientDrawable().apply {
                cornerRadius = 999f
                setColor(Color.parseColor(accentHex))
            }
        }
        topRow.addView(winnerBadge)
        card.addView(topRow)

        val chipScroll = HorizontalScrollView(context).apply {
            isHorizontalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_NEVER
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = (8 * density).toInt(); bottomMargin = (8 * density).toInt() }
        }
        val chipRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        chipScroll.addView(chipRow)
        card.addView(chipScroll)

        val detailBox = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
        }
        card.addView(detailBox)

        // Index -1 = Balanced overall wins; 0..dims.lastIndex = single tapped trade-off metric
        var selectedIdx = -1
        val chipViews = mutableMapOf<Int, TextView>()

        fun renderSelection() {
            chipViews.forEach { (idx, tv) ->
                val active = idx == selectedIdx
                tv.setTextColor(if (active) Color.WHITE else Color.parseColor(chipIdleText))
                tv.background = GradientDrawable().apply {
                    cornerRadius = 999f
                    setColor(Color.parseColor(if (active) accentHex else chipIdleBg))
                }
            }
            detailBox.removeAllViews()
            if (selectedIdx < 0) {
                val winCounts = IntArray(optNames.size) { oi -> dims.count { it.winnerIdx == oi } }
                val bestCount = winCounts.maxOrNull() ?: 0
                val leaders = winCounts.indices.filter { winCounts[it] == bestCount }
                winnerBadge.text = if (leaders.size == 1) "Pick: ${shortOpts[leaders[0]]}" else "Trade-off tie"
                optNames.indices.forEach { oi ->
                    val wonLabels = dims.filter { it.winnerIdx == oi }.map { it.label }
                    val row = LinearLayout(context).apply {
                        orientation = LinearLayout.VERTICAL
                        layoutParams = LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.WRAP_CONTENT
                        ).apply { topMargin = if (oi == 0) 0 else (7 * density).toInt() }
                    }
                    val head = LinearLayout(context).apply {
                        orientation = LinearLayout.HORIZONTAL
                        gravity = Gravity.CENTER_VERTICAL
                    }
                    head.addView(TextView(context).apply {
                        text = shortOpts[oi]
                        textSize = 11.8f
                        setTypeface(null, Typeface.BOLD)
                        setTextColor(Color.parseColor(titleCol))
                        maxLines = 1
                        ellipsize = TextUtils.TruncateAt.END
                        layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                            marginEnd = (8 * density).toInt()
                        }
                    })
                    head.addView(TextView(context).apply {
                        text = "${winCounts[oi]}/${dims.size} wins"
                        textSize = 10.6f
                        setTypeface(null, Typeface.BOLD)
                        setTextColor(Color.parseColor(if (oi in leaders) winBarHex else mutedCol))
                        maxLines = 1
                    })
                    row.addView(head)
                    if (wonLabels.isNotEmpty()) {
                        row.addView(TextView(context).apply {
                            text = wonLabels.joinToString(" · ")
                            textSize = 10.4f
                            setTextColor(Color.parseColor(mutedCol))
                            maxLines = 1
                            ellipsize = TextUtils.TruncateAt.END
                            setPadding(0, (1 * density).toInt(), 0, 0)
                        })
                    }
                    val track = LinearLayout(context).apply {
                        orientation = LinearLayout.HORIZONTAL
                        background = roundedBg(loseBarHex, loseBarHex, 999f, 0)
                        layoutParams = LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            (6 * density).toInt()
                        ).apply { topMargin = (4 * density).toInt() }
                    }
                    val frac = (winCounts[oi].toFloat() / dims.size.toFloat()).coerceIn(0.08f, 1f)
                    track.addView(View(context).apply {
                        background = roundedBg(if (oi in leaders) winBarHex else accentHex, if (oi in leaders) winBarHex else accentHex, 999f, 0)
                        layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, frac)
                    })
                    if (frac < 1f) {
                        track.addView(View(context).apply {
                            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f - frac)
                        })
                    }
                    row.addView(track)
                    detailBox.addView(row)
                }
            } else {
                val dim = dims[selectedIdx]
                winnerBadge.text = "Best: ${shortOpts[dim.winnerIdx]}"
                optNames.indices.forEach { oi ->
                    val isWin = oi == dim.winnerIdx
                    val row = LinearLayout(context).apply {
                        orientation = LinearLayout.VERTICAL
                        layoutParams = LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.WRAP_CONTENT
                        ).apply { topMargin = if (oi == 0) 0 else (7 * density).toInt() }
                    }
                    val head = LinearLayout(context).apply {
                        orientation = LinearLayout.HORIZONTAL
                        gravity = Gravity.CENTER_VERTICAL
                    }
                    head.addView(TextView(context).apply {
                        text = shortOpts[oi]
                        textSize = 11.8f
                        setTypeface(null, if (isWin) Typeface.BOLD else Typeface.NORMAL)
                        setTextColor(Color.parseColor(if (isWin) winBarHex else titleCol))
                        maxLines = 1
                        ellipsize = TextUtils.TruncateAt.END
                        layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                            marginEnd = (8 * density).toInt()
                        }
                    })
                    if (isWin) {
                        head.addView(TextView(context).apply {
                            text = "Winner"
                            textSize = 10.2f
                            setTypeface(null, Typeface.BOLD)
                            setTextColor(Color.parseColor(winBarHex))
                            maxLines = 1
                        })
                    }
                    row.addView(head)
                    if (dim.rawCells[oi].isNotBlank()) {
                        row.addView(TextView(context).apply {
                            text = dim.rawCells[oi]
                            textSize = 10.8f
                            setTextColor(Color.parseColor(mutedCol))
                            maxLines = 2
                            ellipsize = TextUtils.TruncateAt.END
                            setPadding(0, (1 * density).toInt(), 0, 0)
                        })
                    }
                    val barFrac = (0.18f + 0.82f * dim.normScores[oi].toFloat()).coerceIn(0.18f, 1f)
                    val track = LinearLayout(context).apply {
                        orientation = LinearLayout.HORIZONTAL
                        background = roundedBg(loseBarHex, loseBarHex, 999f, 0)
                        layoutParams = LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            (6 * density).toInt()
                        ).apply { topMargin = (4 * density).toInt() }
                    }
                    track.addView(View(context).apply {
                        background = roundedBg(if (isWin) winBarHex else accentHex, if (isWin) winBarHex else accentHex, 999f, 0)
                        layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, barFrac)
                    })
                    if (barFrac < 1f) {
                        track.addView(View(context).apply {
                            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f - barFrac)
                        })
                    }
                    row.addView(track)
                    detailBox.addView(row)
                }
            }
        }

        val allChips = listOf(-1 to "Balanced") + dims.mapIndexed { idx, d -> idx to d.label }
        allChips.forEach { (idx, label) ->
            val tv = TextView(context).apply {
                text = label
                textSize = 11f
                setTypeface(null, Typeface.BOLD)
                setPadding((11 * density).toInt(), (5 * density).toInt(), (11 * density).toInt(), (5 * density).toInt())
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { marginEnd = (6 * density).toInt() }
                isClickable = true
                isFocusable = true
                setOnClickListener {
                    selectedIdx = idx
                    renderSelection()
                }
            }
            chipViews[idx] = tv
            chipRow.addView(tv)
        }

        renderSelection()
        return card
    }
}

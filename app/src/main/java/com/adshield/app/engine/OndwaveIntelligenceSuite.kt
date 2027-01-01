package com.adshield.app.engine

import com.github.difflib.DiffUtils
import com.github.difflib.patch.DeltaType
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Pure-JVM zero-token intelligence suite powering Oryn AI's next-level capabilities:
 *  1. Verify v2 — Source reputation tiers, citation chain tracing, and recycled-news detection
 *  2. Multi-Tab Synthesis — Side-by-side matrix (Products, Media, Recipes) or Consensus vs. Divergent (News/Web)
 *  3. Structured Page Diff — Human-readable "What Changed?" diff between Epoch snapshots and current page
 *  4. Action Lenses — YouTube transcript search, Shopping deal/review signals, Academic BibTeX/APA, Code blocks
 *  5. On-Device Web Brain — Local recurring topic/entity memory & Reading Digest synthesis
 */
object OndwaveIntelligenceSuite {

    // =========================================================================
    // 1. VERIFY v2: SOURCE TIERS, CITATION CHAIN & RECYCLED-NEWS DETECTOR
    // =========================================================================

    enum class SourceTier(val label: String, val shortLabel: String) {
        PRIMARY_OFFICIAL("Primary / Official", "Primary"),
        NEWSROOM("Newsroom", "News"),
        OPINION_BLOG("Opinion / Blog", "Opinion"),
        SOCIAL_AGGREGATOR("Social / Aggregator", "Social"),
        UNKNOWN_WEB("Independent Web", "Web")
    }

    data class CitationStep(
        val label: String,
        val tier: SourceTier,
        val url: String = "",
        val role: String = ""
    )

    data class RecycledWarning(
        val title: String,
        val detail: String,
        val ageDays: Int
    )

    data class VerifyIntel(
        val ownTier: SourceTier,
        val citationChain: List<CitationStep>,
        val recycledWarning: RecycledWarning?,
        val earliestDateLabel: String
    )

    private val PRIMARY_HOSTS = setOf(
        "reuters.com", "apnews.com", "afp.com", "bbc.com", "bbc.co.uk",
        "npr.org", "pbs.org", "who.int", "nasa.gov", "nih.gov", "cdc.gov",
        "arxiv.org", "nature.com", "science.org", "pubmed.ncbi.nlm.nih.gov",
        "github.com", "wikipedia.org", "un.org", "europa.eu", "gov.uk",
        "supremecourt.gov", "sec.gov", "fda.gov", "fifa.com", "uefa.com",
        "premierleague.com", "olympics.com", "prnewswire.com", "businesswire.com"
    )

    private val OPINION_HOSTS = setOf(
        "medium.com", "substack.com", "wordpress.com", "blogspot.com",
        "theatlantic.com", "vox.com", "salon.com", "slate.com",
        "huffpost.com", "nationalreview.com", "jacobin.com",
        "theconversation.com", "ghost.io", "beehiiv.com"
    )

    private val SOCIAL_HOSTS = setOf(
        "x.com", "twitter.com", "reddit.com", "youtube.com", "youtu.be",
        "instagram.com", "tiktok.com", "threads.net", "threads.com",
        "facebook.com", "fb.com", "bsky.app", "linkedin.com", "mastodon.social",
        "t.me", "telegram.me"
    )

    private val URGENT_RECYCLED_RX = Regex(
        """\b(?:breaking|just\s+in|developing\s+story|happening\s+now|today|moments\s+ago|urgent\s+update)\b""",
        RegexOption.IGNORE_CASE
    )

    private val MONTH_MAP = mapOf(
        "jan" to 1, "january" to 1, "feb" to 2, "february" to 2, "mar" to 3, "march" to 3,
        "apr" to 4, "april" to 4, "may" to 5, "jun" to 6, "june" to 6,
        "jul" to 7, "july" to 7, "aug" to 8, "august" to 8, "sep" to 9, "sept" to 9, "september" to 9,
        "oct" to 10, "october" to 10, "nov" to 11, "november" to 11, "dec" to 12, "december" to 12
    )

    fun normalizeHost(raw: String): String =
        raw.trim().lowercase(Locale.ROOT)
            .removePrefix("http://")
            .removePrefix("https://")
            .substringBefore('/')
            .substringBefore('?')
            .removePrefix("www.")
            .removePrefix("m.")

    private fun hostMatches(host: String, set: Set<String>): Boolean =
        set.any { host == it || host.endsWith(".$it") }

    fun classifySourceTier(hostOrUrl: String, snippetOrText: String = "", isSocialCitedRelay: Boolean = false): SourceTier {
        val h = normalizeHost(hostOrUrl)
        if (h.isBlank()) return SourceTier.UNKNOWN_WEB
        if (h.endsWith(".gov") || h.endsWith(".edu") || h.endsWith(".int") ||
            h.contains(".gov.") || h.contains(".ac.") || hostMatches(h, PRIMARY_HOSTS) ||
            OndwaveOpenDataEngine.isPrimaryWireHost(h)
        ) {
            return SourceTier.PRIMARY_OFFICIAL
        }
        if (OndwaveOpenDataEngine.isSatireOrParodyHost(hostOrUrl)) {
            return SourceTier.OPINION_BLOG
        }
        if (hostMatches(h, SOCIAL_HOSTS) || isSocialCitedRelay) {
            return SourceTier.SOCIAL_AGGREGATOR
        }
        if (hostMatches(h, OPINION_HOSTS) || h.contains("opinion") || h.contains("blog")) {
            return SourceTier.OPINION_BLOG
        }
        if (FokkSearchAggregator.isReputableDomain(h)) {
            return SourceTier.NEWSROOM
        }
        // Subtle aggregator heuristic: cites another handle/source immediately inside text
        if (snippetOrText.length >= 20 && Regex("""(?:\[\s*@\w+\s*\]|\bvia\s+@\w+|\bh/t\s+@\w+)""", RegexOption.IGNORE_CASE).containsMatchIn(snippetOrText)) {
            return SourceTier.SOCIAL_AGGREGATOR
        }
        return SourceTier.UNKNOWN_WEB
    }

    /** Approximate epoch day number (pure integer math, works on any JVM/API). */
    fun parseDateToEpochDay(raw: String): Int? {
        val s = raw.trim()
        if (s.length < 6) return null
        // ISO YYYY-MM-DD (also matches ISO timestamps like 2026-12-31T17:31:00Z where no \b sits between day and 'T')
        Regex("""\b(19|20)(\d{2})-(\d{1,2})-(\d{1,2})(?=$|[T\s,./:;])""").find(s)?.let { m ->
            val y = (m.groupValues[1] + m.groupValues[2]).toIntOrNull() ?: return null
            val mo = m.groupValues[3].toIntOrNull() ?: return null
            val d = m.groupValues[4].toIntOrNull() ?: return null
            if (mo in 1..12 && d in 1..31) return toEpochDay(y, mo, d)
        }
        // "Dec 30, 2026" or "30 December 2026"
        Regex("""\b([A-Za-z]{3,9})\.?\s+(\d{1,2}),?\s+(20\d{2}|19\d{2})\b""").find(s)?.let { m ->
            val mo = MONTH_MAP[m.groupValues[1].lowercase(Locale.ROOT)] ?: return@let
            val d = m.groupValues[2].toIntOrNull() ?: return@let
            val y = m.groupValues[3].toIntOrNull() ?: return@let
            if (d in 1..31) return toEpochDay(y, mo, d)
        }
        Regex("""\b(\d{1,2})\s+([A-Za-z]{3,9})\.?\s+(20\d{2}|19\d{2})\b""").find(s)?.let { m ->
            val d = m.groupValues[1].toIntOrNull() ?: return@let
            val mo = MONTH_MAP[m.groupValues[2].lowercase(Locale.ROOT)] ?: return@let
            val y = m.groupValues[3].toIntOrNull() ?: return@let
            if (d in 1..31) return toEpochDay(y, mo, d)
        }
        return null
    }

    private fun toEpochDay(year: Int, month: Int, day: Int): Int {
        var y = year
        val m = month
        y -= if (m <= 2) 1 else 0
        val era = (if (y >= 0) y else y - 399) / 400
        val yoe = y - era * 400
        val doy = (153 * (m + (if (m > 2) -3 else 9)) + 2) / 5 + day - 1
        val doe = yoe * 365 + yoe / 4 - yoe / 100 + doy
        return era * 146097 + doe - 719468
    }

    private fun formatEpochDayLabel(day: Int): String {
        val z = day + 719468
        val era = (if (z >= 0) z else z - 146096) / 146097
        val doe = z - era * 146097
        val yoe = (doe - doe / 1460 + doe / 36524 - doe / 146096) / 365
        var y = yoe + era * 400
        val doy = doe - (365 * yoe + yoe / 4 - yoe / 100)
        val mp = (5 * doy + 2) / 153
        val d = doy - (153 * mp + 2) / 5 + 1
        val m = mp + (if (mp < 10) 3 else -9)
        if (m <= 2) y++
        val mon = arrayOf("", "Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec")
        return "${mon.getOrElse(m) { "" }} $d, $y"
    }

    fun analyzeSourceChainAndFreshness(
        url: String,
        host: String,
        title: String,
        bodyText: String,
        publishedDate: String,
        sources: List<CorroboratedSource>,
        nowEpochDay: Int = (System.currentTimeMillis() / 86_400_000L).toInt()
    ): VerifyIntel {
        val ownHost = normalizeHost(host.ifBlank { url })
        val isRelayed = Regex("""(?:\[\s*@\w+\s*\]|\bvia\s+@\w+|\bh/t\s+@\w+|\bper\s+@\w+)""", RegexOption.IGNORE_CASE)
            .containsMatchIn("$title\n${bodyText.take(1200)}")
        val ownTier = classifySourceTier(ownHost, bodyText.take(800), isRelayed)

        val chain = mutableListOf<CitationStep>()
        val ownLabel = if (ownHost.isNotBlank()) FokkSearchAggregator.cleanPublisherName(ownHost) else "This page"
        chain.add(CitationStep(label = ownLabel, tier = ownTier, url = url, role = "Viewing"))

        // Extract cited handles/outlets inside body/title (excludes poster's own X handle!)
        val ownXHandle = if (ownHost == "x.com" || ownHost == "twitter.com") {
            Regex("""^https?://(?:www\.|mobile\.)?(?:x|twitter)\.com/([A-Za-z0-9_]{2,20})(?:/|$|\?)""", RegexOption.IGNORE_CASE)
                .find(url)?.groupValues?.getOrNull(1)?.lowercase(Locale.ROOT).orEmpty()
        } else ""

        val seenKeys = mutableSetOf(ownLabel.lowercase(Locale.ROOT))
        if (ownXHandle.isNotBlank()) seenKeys.add("@$ownXHandle")

        val postOnly = OndwavePageLensEngine.stripSocialReplies(bodyText)
        val citedInBody = OndwavePageLensEngine.extractCitedSources("$title\n${postOnly.take(1200)}", ownHost, pageUrl = url)
        citedInBody.forEach { hint ->
            val key = hint.display.lowercase(Locale.ROOT)
            if (seenKeys.add(key) && chain.size < 3) {
                val hTier = when {
                    hint.display.startsWith("@") -> SourceTier.SOCIAL_AGGREGATOR
                    !hint.url.isNullOrBlank() -> classifySourceTier(hint.url)
                    else -> SourceTier.NEWSROOM
                }
                chain.add(
                    CitationStep(
                        label = hint.display,
                        tier = hTier,
                        url = hint.url.orEmpty(),
                        role = "Cited"
                    )
                )
            }
        }

        // Earliest corroborated external source by parsed timestamp (exclude encyclopedia/reference pages so background articles never trigger recycled-news alarms!)
        val referenceSkipHosts = setOf("wikipedia.org", "wikidata.org", "wikimedia.org", "britannica.com")
        val datedSources = sources.mapNotNull { src ->
            val sh = normalizeHost(src.domain.ifBlank { src.url })
            if (sh.isBlank() || sh == ownHost || referenceSkipHosts.any { sh == it || sh.endsWith(".$it") }) return@mapNotNull null
            val day = parseDateToEpochDay(src.timestamp) ?: parseDateToEpochDay("${src.title} ${src.snippet}")
            if (day != null) Triple(src, day, sh) else null
        }.sortedBy { it.second }

        val moneyRx = Regex("""([€£$₹])\s*(\d+(?:[.,]\d+)?\s*(?:m|mn|million|b|bn|billion|k|thousand)?)\b""", RegexOption.IGNORE_CASE)
        val hypeStop = setOf("breaking", "major", "exclusive", "latest", "urgent", "update", "just", "report", "news")
        val pageSample = "$title ${bodyText.take(600)}"
        val pageMoney = moneyRx.findAll(pageSample).map { it.value.lowercase(Locale.ROOT).replace(" ", "") }.toSet()
        val pageToks = Regex("""[a-z0-9]{4,}""").findAll(pageSample.lowercase(Locale.ROOT))
            .map { it.value }
            .filter { it !in BRAIN_STOP && it !in hypeStop }
            .toSet()

        fun srcMatchesPageTopic(src: CorroboratedSource): Boolean {
            if (pageToks.size < 2) return true
            val srcText = "${src.title} ${src.snippet}"
            val srcMoney = moneyRx.findAll(srcText).map { it.value.lowercase(Locale.ROOT).replace(" ", "") }.toSet()
            if (pageMoney.isNotEmpty() && srcMoney.isNotEmpty() && pageMoney.intersect(srcMoney).isEmpty()) {
                return false
            }
            val srcToks = Regex("""[a-z0-9]{4,}""").findAll(srcText.lowercase(Locale.ROOT))
                .map { it.value }
                .filter { it !in BRAIN_STOP && it !in hypeStop }
                .toSet()
            return pageToks.intersect(srcToks).size >= 2
        }

        val earliest = datedSources.firstOrNull { srcMatchesPageTopic(it.first) }
        var earliestDateLabel = ""
        if (earliest != null) {
            earliestDateLabel = formatEpochDayLabel(earliest.second)
            val eLabel = FokkSearchAggregator.cleanPublisherName(earliest.third)
            if (seenKeys.add(eLabel.lowercase(Locale.ROOT))) {
                chain.add(
                    CitationStep(
                        label = eLabel,
                        tier = classifySourceTier(earliest.third, earliest.first.snippet),
                        url = earliest.first.url,
                        role = "Earliest match ($earliestDateLabel)"
                    )
                )
            }
        } else {
            val bestPrimary = sources.firstOrNull { src ->
                val sh = normalizeHost(src.domain.ifBlank { src.url })
                sh.isNotBlank() && sh != ownHost && classifySourceTier(sh) == SourceTier.PRIMARY_OFFICIAL
            }
            if (bestPrimary != null) {
                val sh = normalizeHost(bestPrimary.domain.ifBlank { bestPrimary.url })
                val pLabel = FokkSearchAggregator.cleanPublisherName(sh)
                if (seenKeys.add(pLabel.lowercase(Locale.ROOT))) {
                    chain.add(CitationStep(label = pLabel, tier = SourceTier.PRIMARY_OFFICIAL, url = bestPrimary.url, role = "Primary source"))
                }
            }
        }

        // Recycled / zombie news or satire/parody check
        val ownDay = parseDateToEpochDay(publishedDate) ?: nowEpochDay
        val looksUrgent = URGENT_RECYCLED_RX.containsMatchIn("$title ${bodyText.take(360)}")
        val satireWarning = if (OndwaveOpenDataEngine.isSatireOrParodyHost(ownHost.ifBlank { url })) {
            RecycledWarning(
                title = "Satire / parody publisher",
                detail = "${FokkSearchAggregator.cleanPublisherName(ownHost)} publishes humor or satire rather than factual news reporting.",
                ageDays = 0
            )
        } else null
        val recycledWarning = satireWarning ?: run {
            val matchingOlder = datedSources.firstOrNull { (src, day, _) ->
                val gap = ownDay - day
                if (gap < 120 || day < toEpochDay(2005, 1, 1)) return@firstOrNull false
                if (!(looksUrgent || ownTier == SourceTier.SOCIAL_AGGREGATOR)) return@firstOrNull false
                srcMatchesPageTopic(src)
            }
            if (matchingOlder != null) {
                val gapDays = ownDay - matchingOlder.second
                val months = (gapDays / 30).coerceAtLeast(4)
                val ePub = FokkSearchAggregator.cleanPublisherName(matchingOlder.third)
                val oldDateLabel = formatEpochDayLabel(matchingOlder.second)
                RecycledWarning(
                    title = "Possible recycled story ($months mo old)",
                    detail = "Framed as recent/breaking, but $ePub covered matching details on $oldDateLabel ($gapDays days earlier).",
                    ageDays = gapDays
                )
            } else null
        }

        return VerifyIntel(
            ownTier = ownTier,
            citationChain = chain.take(4),
            recycledWarning = recycledWarning,
            earliestDateLabel = earliestDateLabel
        )
    }

    // =========================================================================
    // 2. MULTI-TAB SYNTHESIS ("COMPARE OPEN TABS")
    // =========================================================================

    enum class ComparisonMode(val label: String) {
        PRODUCT("Product Comparison"),
        MEDIA("Film & Series Comparison"),
        RECIPE("Recipe Comparison"),
        NEWS_CONSENSUS("Cross-Source Synthesis")
    }

    data class TabSnapshotInput(
        val tabId: String,
        val title: String,
        val url: String,
        val domain: String,
        val text: String,
        val price: String = "",
        val currency: String = "",
        val rating: String = "",
        val reviewCount: String = "",
        val brand: String = "",
        val availability: String = "",
        val runtime: String = "",
        val director: String = "",
        val genre: String = "",
        val releaseDate: String = "",
        val prepTime: String = "",
        val cookTime: String = "",
        val servings: String = "",
        val ingredientCount: Int = 0
    )

    data class ComparisonRow(
        val label: String,
        val values: List<String>,
        val winnerIndex: Int = -1
    )

    data class TabComparisonResult(
        val mode: ComparisonMode,
        val tabTitles: List<String>,
        val tabDomains: List<String>,
        val rows: List<ComparisonRow>,
        val consensusPoints: List<String>,
        val uniqueHighlights: List<Pair<String, String>>
    )

    private val SPEC_PATTERNS = listOf(
        "RAM" to Regex("""\b(\d{1,3}\s?(?:GB|MB))\s*(?:RAM|memory)\b""", RegexOption.IGNORE_CASE),
        "Storage" to Regex("""\b(\d{2,4}\s?(?:GB|TB))\s*(?:SSD|NVMe|storage|ROM|UFS)?\b""", RegexOption.IGNORE_CASE),
        "Battery" to Regex("""\b(\d{3,5}\s?mAh)\b""", RegexOption.IGNORE_CASE),
        "Display" to Regex("""\b(\d{1,2}(?:\.\d)?\s?(?:inch|in|")(?:\s+\w+)?)\b""", RegexOption.IGNORE_CASE),
        "Charging" to Regex("""\b(\d{2,3}\s?W)\s*(?:fast\s+)?(?:charg|PD)?\b""", RegexOption.IGNORE_CASE),
        "Weight" to Regex("""\b(\d+(?:\.\d+)?\s?(?:kg|g|lbs|oz))\b""", RegexOption.IGNORE_CASE)
    )

    private fun parseNumericValue(raw: String): Double? {
        val m = Regex("""\d+(?:[.,]\d+)?""").find(raw.replace(",", "")) ?: return null
        return m.value.toDoubleOrNull()
    }

    fun buildTabComparison(tabs: List<TabSnapshotInput>): TabComparisonResult {
        val limited = tabs.take(5)
        val shortTitles = limited.map { it.title.replace(Regex("""\s+"""), " ").trim().take(28).ifBlank { it.domain } }
        val domains = limited.map { FokkSearchAggregator.cleanPublisherName(normalizeHost(it.domain.ifBlank { it.url })) }

        val productHits = limited.count { it.price.isNotBlank() || it.brand.isNotBlank() || it.availability.isNotBlank() }
        val mediaHits = limited.count { it.runtime.isNotBlank() || it.director.isNotBlank() || it.genre.isNotBlank() }
        val recipeHits = limited.count { it.prepTime.isNotBlank() || it.cookTime.isNotBlank() || it.ingredientCount > 0 }

        val mode = when {
            productHits >= 2 -> ComparisonMode.PRODUCT
            mediaHits >= 2 -> ComparisonMode.MEDIA
            recipeHits >= 2 -> ComparisonMode.RECIPE
            else -> ComparisonMode.NEWS_CONSENSUS
        }

        val rows = mutableListOf<ComparisonRow>()
        when (mode) {
            ComparisonMode.PRODUCT -> {
                val priceVals = limited.map { t ->
                    val sym = when (t.currency.uppercase(Locale.ROOT)) {
                        "USD" -> "$"; "EUR" -> "€"; "GBP" -> "£"; "INR" -> "₹"
                        else -> t.currency.ifBlank { "" }
                    }
                    if (t.price.isNotBlank()) "$sym${t.price}".trim() else "—"
                }
                val parsedPrices = limited.map { if (it.price.isNotBlank()) parseNumericValue(it.price) else null }
                val minIdx = parsedPrices.withIndex().filter { it.value != null }.minByOrNull { it.value!! }?.index ?: -1
                rows.add(ComparisonRow("Price", priceVals, if (parsedPrices.count { it != null } >= 2) minIdx else -1))

                val ratingVals = limited.map { if (it.rating.isNotBlank()) "${it.rating} ★" else "—" }
                val parsedRatings = limited.map { if (it.rating.isNotBlank()) parseNumericValue(it.rating) else null }
                val maxRatingIdx = parsedRatings.withIndex().filter { it.value != null }.maxByOrNull { it.value!! }?.index ?: -1
                if (ratingVals.any { it != "—" }) {
                    rows.add(ComparisonRow("Rating", ratingVals, if (parsedRatings.count { it != null } >= 2) maxRatingIdx else -1))
                }
                val brandVals = limited.map { it.brand.ifBlank { "—" } }
                if (brandVals.any { it != "—" }) rows.add(ComparisonRow("Brand", brandVals))
                val availVals = limited.map { it.availability.ifBlank { "—" } }
                if (availVals.any { it != "—" }) rows.add(ComparisonRow("Stock", availVals))

                SPEC_PATTERNS.forEach { (specLabel, rx) ->
                    val found = limited.map { t -> rx.find("${t.title} ${t.text.take(2500)}")?.groupValues?.getOrNull(1)?.trim().orEmpty().ifBlank { "—" } }
                    if (found.count { it != "—" } >= 2) {
                        rows.add(ComparisonRow(specLabel, found))
                    }
                }
            }
            ComparisonMode.MEDIA -> {
                val rVals = limited.map { if (it.rating.isNotBlank()) "${it.rating} / 10" else "—" }
                val rNums = limited.map { if (it.rating.isNotBlank()) parseNumericValue(it.rating) else null }
                val bestR = rNums.withIndex().filter { it.value != null }.maxByOrNull { it.value!! }?.index ?: -1
                if (rVals.any { it != "—" }) rows.add(ComparisonRow("Rating", rVals, if (rNums.count { it != null } >= 2) bestR else -1))
                val runVals = limited.map { it.runtime.ifBlank { "—" } }
                if (runVals.any { it != "—" }) rows.add(ComparisonRow("Runtime", runVals))
                val relVals = limited.map { it.releaseDate.ifBlank { "—" } }
                if (relVals.any { it != "—" }) rows.add(ComparisonRow("Release", relVals))
                val gVals = limited.map { it.genre.ifBlank { "—" } }
                if (gVals.any { it != "—" }) rows.add(ComparisonRow("Genre", gVals))
                val dVals = limited.map { it.director.ifBlank { "—" } }
                if (dVals.any { it != "—" }) rows.add(ComparisonRow("Director", dVals))
            }
            ComparisonMode.RECIPE -> {
                rows.add(ComparisonRow("Prep", limited.map { it.prepTime.ifBlank { "—" } }))
                rows.add(ComparisonRow("Cook", limited.map { it.cookTime.ifBlank { "—" } }))
                rows.add(ComparisonRow("Serves", limited.map { it.servings.ifBlank { "—" } }))
                rows.add(ComparisonRow("Ingredients", limited.map { if (it.ingredientCount > 0) "${it.ingredientCount}" else "—" }))
            }
            ComparisonMode.NEWS_CONSENSUS -> {
                rows.add(ComparisonRow("Source", domains))
                val wsRx = Regex("\\s+")
                rows.add(ComparisonRow("Length", limited.map { t -> "${t.text.split(wsRx).count { w -> w.isNotBlank() }} w" }))
            }
        }

        // Cross-tab Consensus vs. Divergent sentences (pure token overlap, 0 LLM tokens)
        val tabSentences = limited.map { t ->
            t.text.replace(Regex("""\s+"""), " ")
                .split(Regex("""(?<=[.!?])\s+"""))
                .map { it.trim() }
                .filter { it.length in 35..220 }
                .take(18)
        }
        val consensus = mutableListOf<String>()
        val unique = mutableListOf<Pair<String, String>>()
        val stop = setOf("the", "and", "for", "that", "this", "with", "from", "have", "has", "was", "were", "are", "but", "not", "you", "your", "their", "they", "about", "into", "over", "after", "when", "where", "which", "will", "would", "could", "been", "more", "some", "than", "then", "also")
        fun toks(s: String): Set<String> = Regex("""[\p{L}\p{N}]{3,}""").findAll(s.lowercase(Locale.ROOT)).map { it.value }.filter { it !in stop }.toSet()

        if (tabSentences.size >= 2) {
            val otherTokenSets = tabSentences.map { sents -> sents.map(::toks) }
            for (s in tabSentences[0]) {
                val st = toks(s)
                if (st.size < 4) continue
                val matchedTabs = (1 until otherTokenSets.size).count { idx ->
                    otherTokenSets[idx].any { ot ->
                        val inter = st.intersect(ot).size
                        inter >= 4 || (inter.toFloat() / st.size.coerceAtLeast(1) >= 0.45f && inter >= 3)
                    }
                }
                if (matchedTabs >= 1 && consensus.size < 4) {
                    consensus.add(s)
                }
            }
            tabSentences.forEachIndexed { idx, sents ->
                val others = otherTokenSets.filterIndexed { i, _ -> i != idx }.flatten()
                val diffSent = sents.firstOrNull { s ->
                    val st = toks(s)
                    st.size >= 5 && others.none { ot -> st.intersect(ot).size >= 4 }
                }
                if (diffSent != null) {
                    unique.add(domains[idx] to diffSent)
                }
            }
        }

        return TabComparisonResult(
            mode = mode,
            tabTitles = shortTitles,
            tabDomains = domains,
            rows = rows,
            consensusPoints = consensus,
            uniqueHighlights = unique.take(4)
        )
    }

    // =========================================================================
    // 3. STRUCTURED "WHAT CHANGED?" PAGE DIFF
    // =========================================================================

    data class PageDiffReport(
        val headlineChanged: Boolean,
        val oldTitle: String,
        val newTitle: String,
        val priceDeltaLabel: String,
        val addedLines: List<String>,
        val removedLines: List<String>,
        val changeSummary: String,
        val wordChanges: List<String> = emptyList()
    )

    private val PRICE_RX = Regex("""([£$€₹])\s?(\d{1,3}(?:,\d{3})*(?:\.\d{1,2})?|\d+(?:\.\d{1,2})?)""")

    fun computeStructuredDiff(
        oldTitle: String,
        newTitle: String,
        oldText: String,
        newText: String
    ): PageDiffReport? {
        fun chunks(raw: String): List<String> = raw
            .replace("\r\n", "\n")
            .split(Regex("""\n{2,}|(?<=[.!?])\s+"""))
            .map { it.replace(Regex("""\s+"""), " ").trim() }
            .filter { it.length >= 24 }
            .distinct()

        val oldList = chunks(oldText)
        val newList = chunks(newText)
        val added = mutableListOf<String>()
        val removed = mutableListOf<String>()
        val wordChanges = mutableListOf<String>()
        val patch = runCatching { DiffUtils.diff(oldList, newList) }.getOrNull()
        if (patch != null) {
            for (delta in patch.deltas) {
                when (delta.type) {
                    DeltaType.INSERT -> added.addAll(delta.target.lines)
                    DeltaType.DELETE -> removed.addAll(delta.source.lines)
                    DeltaType.CHANGE -> {
                        val sLine = delta.source.lines.firstOrNull().orEmpty()
                        val tLine = delta.target.lines.firstOrNull().orEmpty()
                        if (sLine.isNotBlank()) removed.addAll(delta.source.lines)
                        if (tLine.isNotBlank()) added.addAll(delta.target.lines)
                        // Word-level Myers diff on changed sentence pair
                        if (sLine.isNotBlank() && tLine.isNotBlank() && wordChanges.size < 4) {
                            val wsRx = Regex("\\s+")
                            val sWords = sLine.split(wsRx).filter { it.isNotBlank() }
                            val tWords = tLine.split(wsRx).filter { it.isNotBlank() }
                            val wPatch = runCatching { DiffUtils.diff(sWords, tWords) }.getOrNull()
                            wPatch?.deltas?.take(2)?.forEach { wd ->
                                val oldSeg = wd.source.lines.joinToString(" ").trim()
                                val newSeg = wd.target.lines.joinToString(" ").trim()
                                if (oldSeg.isNotBlank() && newSeg.isNotBlank()) {
                                    wordChanges.add("“$oldSeg” → “$newSeg”")
                                }
                            }
                        }
                    }
                    else -> {}
                }
            }
        } else {
            val oldSet = oldList.toHashSet()
            val newSet = newList.toHashSet()
            added.addAll(newList.filter { it !in oldSet })
            removed.addAll(oldList.filter { it !in newSet })
        }
        val finalAdded = added.distinct().take(4)
        val finalRemoved = removed.distinct().take(4)

        val headChanged = oldTitle.isNotBlank() && newTitle.isNotBlank() &&
            !oldTitle.trim().equals(newTitle.trim(), ignoreCase = true)

        var priceDelta = ""
        val oldP = PRICE_RX.find(oldText)
        val newP = PRICE_RX.find(newText)
        if (oldP != null && newP != null && oldP.groupValues[1] == newP.groupValues[1]) {
            val sym = oldP.groupValues[1]
            val oVal = oldP.groupValues[2].replace(",", "").toDoubleOrNull()
            val nVal = newP.groupValues[2].replace(",", "").toDoubleOrNull()
            if (oVal != null && nVal != null && oVal > 0.0 && abs(nVal - oVal) >= 0.01) {
                val diff = nVal - oVal
                val pct = ((diff / oVal) * 100.0).roundToInt()
                val sign = if (diff > 0) "+" else "-"
                val fmtDiff = if (abs(diff) % 1.0 == 0.0) abs(diff).toInt().toString() else String.format(Locale.US, "%.2f", abs(diff))
                priceDelta = "$sym${oldP.groupValues[2]} → $sym${newP.groupValues[2]} ($sign$sym$fmtDiff · ${if (pct > 0) "+" else ""}$pct%)"
            }
        }

        if (!headChanged && priceDelta.isEmpty() && finalAdded.isEmpty() && finalRemoved.isEmpty()) {
            return null
        }

        val parts = mutableListOf<String>()
        if (priceDelta.isNotEmpty()) parts.add(priceDelta)
        if (headChanged) parts.add("Headline updated")
        if (finalAdded.isNotEmpty()) parts.add("${finalAdded.size} new")
        if (finalRemoved.isNotEmpty()) parts.add("${finalRemoved.size} removed")

        return PageDiffReport(
            headlineChanged = headChanged,
            oldTitle = oldTitle.trim(),
            newTitle = newTitle.trim(),
            priceDeltaLabel = priceDelta,
            addedLines = finalAdded,
            removedLines = finalRemoved,
            changeSummary = parts.joinToString(" · "),
            wordChanges = wordChanges.take(4)
        )
    }

    // =========================================================================
    // 4. ACTION LENSES: TRANSCRIPT SEARCH, SHOPPING SIGNALS, PAPER & CODE
    // =========================================================================

    data class TranscriptCue(
        val seconds: Int,
        val timeLabel: String,
        val text: String
    )

    data class ShoppingSignalReport(
        val flags: List<String>,
        val suggestedWatchPrice: String,
        val trustTone: String // GOOD, CAUTION
    )

    data class PaperCitationMeta(
        val doi: String,
        val arxivId: String,
        val bibTex: String,
        val apa: String
    )

    fun formatSeconds(sec: Int): String {
        val s = sec.coerceAtLeast(0)
        val h = s / 3600
        val m = (s % 3600) / 60
        val rem = s % 60
        return if (h > 0) String.format(Locale.US, "%d:%02d:%02d", h, m, rem)
        else String.format(Locale.US, "%d:%02d", m, rem)
    }

    /** Parses YouTube timedtext XML (<text start="12.3">...</text>) or JSON3 ("tStartMs") into cues. */
    fun parseTranscriptPayload(raw: String): List<TranscriptCue> {
        val out = mutableListOf<TranscriptCue>()
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return out

        // JSON3 timedtext format
        if (trimmed.startsWith("{") && trimmed.contains("\"tStartMs\"")) {
            val eventRx = Regex("\"tStartMs\"\\s*:\\s*(\\d+)[\\s\\S]{0,400}?\"utf8\"\\s*:\\s*\"([^\"]{2,240})\"")
            eventRx.findAll(trimmed).forEach { m ->
                val sec = (m.groupValues[1].toLongOrNull() ?: 0L) / 1000L
                val txt = m.groupValues[2].replace("\\n", " ").replace("\\\"", "\"").trim()
                if (txt.isNotBlank() && txt != "\n") {
                    out.add(TranscriptCue(sec.toInt(), formatSeconds(sec.toInt()), txt))
                }
            }
            if (out.isNotEmpty()) return out
        }

        // XML timedtext format
        val xmlRx = Regex("""<(?:text|p)\s+[^>]*?(?:start|t)="(\d+(?:\.\d+)?)"[^>]*>([\s\S]*?)</(?:text|p)>""")
        xmlRx.findAll(trimmed).forEach { m ->
            val rawNum = m.groupValues[1].toDoubleOrNull() ?: 0.0
            val sec = if (m.value.startsWith("<p ")) (rawNum / 1000.0).toInt() else rawNum.toInt()
            val cleaned = m.groupValues[2]
                .replace(Regex("""<[^>]+>"""), " ")
                .replace("&amp;", "&").replace("&quot;", "\"").replace("&#39;", "'")
                .replace("&lt;", "<").replace("&gt;", ">").replace("&nbsp;", " ")
                .replace(Regex("""\s+"""), " ")
                .trim()
            if (cleaned.length >= 2) {
                out.add(TranscriptCue(sec, formatSeconds(sec), cleaned))
            }
        }
        return out
    }

    /** BM25-lite keyword ranking over transcript cues — pure local, 0 tokens. */
    fun searchTranscriptCues(cues: List<TranscriptCue>, query: String, max: Int = 6): List<TranscriptCue> {
        val terms = Regex("""[\p{L}\p{N}]{2,}""").findAll(query.lowercase(Locale.ROOT)).map { it.value }.toSet()
        if (terms.isEmpty() || cues.isEmpty()) return emptyList()
        return cues.mapNotNull { cue ->
            val low = cue.text.lowercase(Locale.ROOT)
            val hits = terms.sumOf { term ->
                when {
                    Regex("""\b${Regex.escape(term)}\b""").containsMatchIn(low) -> 3
                    low.contains(term) -> 1
                    else -> 0
                }
            }
            if (hits > 0) cue to hits else null
        }.sortedWith(compareByDescending<Pair<TranscriptCue, Int>> { it.second }.thenBy { it.first.seconds })
            .map { it.first }
            .distinctBy { it.seconds / 5 }
            .take(max)
    }

    fun analyzeShoppingSignals(product: OndwaveSchemaLensEngine.ProductMeta, bodyText: String): ShoppingSignalReport {
        val flags = mutableListOf<String>()
        val low = bodyText.lowercase(Locale.ROOT)
        val ratingNum = parseNumericValue(product.rating) ?: 0.0
        val reviewNum = parseNumericValue(product.reviewCount)?.toInt() ?: 0

        if (ratingNum >= 4.8 && reviewNum in 1..9) {
            flags.add("High score on few reviews ($reviewNum) — sample is thin.")
        }
        if (Regex("""\b(?:affiliate\s+link|commission\s+from\s+qualifying|as\s+an\s+amazon\s+associate|sponsored\s+post)\b""").containsMatchIn(low)) {
            flags.add("Contains affiliate or sponsored disclosure.")
        }
        if (Regex("""\b(?:only\s+\d+\s+left|offer\s+ends\s+in|hurry!|flash\s+sale\s+ends|selling\s+fast)\b""").containsMatchIn(low)) {
            flags.add("Urgency / scarcity cues detected — verify price elsewhere.")
        }

        val priceNum = parseNumericValue(product.price)
        val sym = when (product.currency.uppercase(Locale.ROOT)) {
            "USD" -> "$"; "EUR" -> "€"; "GBP" -> "£"; "INR" -> "₹"
            else -> product.currency
        }
        val watchTarget = if (priceNum != null && priceNum > 10.0) {
            val dropped = (priceNum * 0.90).roundToInt()
            "$sym$dropped"
        } else ""

        return ShoppingSignalReport(
            flags = flags.take(3),
            suggestedWatchPrice = watchTarget,
            trustTone = if (flags.isEmpty()) "GOOD" else "CAUTION"
        )
    }

    fun buildPaperCitationMeta(
        title: String,
        author: String,
        publishedDate: String,
        url: String,
        doi: String,
        arxivId: String
    ): PaperCitationMeta? {
        val cleanDoi = doi.trim().ifBlank {
            Regex("""\b(10\.\d{4,9}/[^\s"<>]+)\b""").find(url)?.groupValues?.getOrNull(1)?.trimEnd('.', ',', ';').orEmpty()
        }
        val cleanArxiv = arxivId.trim().ifBlank {
            Regex("""arxiv\.org/(?:abs|pdf)/(\d{4}\.\d{4,5}(?:v\d+)?)""", RegexOption.IGNORE_CASE).find(url)?.groupValues?.getOrNull(1).orEmpty()
        }
        if (cleanDoi.isBlank() && cleanArxiv.isBlank()) return null

        val year = Regex("""(19|20)\d{2}""").find(publishedDate)?.value ?: "n.d."
        val safeAuthor = author.trim().ifBlank { "Unknown" }
        val key = (safeAuthor.substringAfterLast(' ').filter(Char::isLetter).lowercase(Locale.ROOT).ifBlank { "paper" }) + year
        val cleanTitle = title.replace(Regex("""\s+"""), " ").trim()
        val bibTex = buildString {
            append("@article{").append(key).append(",\n")
            append("  title={").append(cleanTitle).append("},\n")
            append("  author={").append(safeAuthor).append("},\n")
            append("  year={").append(year).append("},\n")
            if (cleanDoi.isNotBlank()) append("  doi={").append(cleanDoi).append("},\n")
            if (cleanArxiv.isNotBlank()) append("  eprint={").append(cleanArxiv).append("},\n")
            append("  url={").append(url).append("}\n")
            append("}")
        }
        val idRef = when {
            cleanDoi.isNotBlank() -> "https://doi.org/$cleanDoi"
            cleanArxiv.isNotBlank() -> "https://arxiv.org/abs/$cleanArxiv"
            else -> url
        }
        val apa = "$safeAuthor ($year). $cleanTitle. $idRef"
        return PaperCitationMeta(cleanDoi, cleanArxiv, bibTex, apa)
    }

    // =========================================================================
    // 5. ON-DEVICE "WEB BRAIN" TOPIC CLUSTERS & READING DIGEST
    // =========================================================================

    data class BrainHistoryItem(
        val url: String,
        val title: String,
        val verdict: String,
        val timestamp: Long,
        val fullJson: String = ""
    )

    data class TopicCluster(
        val topic: String,
        val count: Int,
        val latestTitle: String,
        val latestVerdict: String,
        val latestUrl: String,
        val latestJson: String
    )

    private val BRAIN_STOP = setOf(
        "the", "and", "for", "that", "this", "with", "from", "have", "has", "was", "were",
        "are", "but", "not", "you", "your", "they", "their", "about", "into", "over",
        "after", "before", "when", "where", "which", "while", "what", "will", "would",
        "could", "should", "been", "being", "also", "more", "most", "some", "than",
        "then", "them", "only", "video", "official", "news", "live", "today", "latest",
        "watch", "review", "update", "report", "page", "article", "summary", "search",
        "results", "google", "youtube", "twitter", "reddit", "home", "oryn", "chat", "post",
        "like", "want", "need", "love", "make", "know", "does", "dont", "cant", "wont",
        "didnt", "isnt", "scene", "scenes", "episode", "season", "clip", "clips", "part",
        "back", "best", "good", "great", "just", "time", "year", "years", "days", "week",
        "month", "show", "film", "movie", "why", "how", "who", "first", "last", "next",
        "said", "says", "very", "here", "there"
    )

    fun buildWebBrainClusters(history: List<BrainHistoryItem>, maxClusters: Int = 8): List<TopicCluster> {
        val sorted = history.sortedByDescending { it.timestamp }
        val buckets = LinkedHashMap<String, MutableList<BrainHistoryItem>>()
        for (item in sorted) {
            if (item.title.isBlank()) continue
            val words = Regex("""\b[A-Za-z][A-Za-z0-9]{3,20}\b""")
                .findAll(item.title)
                .map { it.value }
                .filter { it.lowercase(Locale.ROOT) !in BRAIN_STOP }
                .distinctBy { it.lowercase(Locale.ROOT) }
                .take(4)
            for (w in words) {
                val key = w.lowercase(Locale.ROOT)
                val list = buckets.getOrPut(key) { mutableListOf() }
                if (list.none { it.url == item.url }) list.add(item)
            }
        }
        return buckets.entries
            .filter { it.value.size >= 2 }
            .sortedWith(compareByDescending<Map.Entry<String, MutableList<BrainHistoryItem>>> { it.value.size }
                .thenByDescending { it.value.first().timestamp })
            .take(maxClusters)
            .map { (topicKey, items) ->
                val head = items.first()
                val displayTopic = Regex("""\b${Regex.escape(topicKey)}\b""", RegexOption.IGNORE_CASE)
                    .find(head.title)?.value
                    ?: topicKey.replaceFirstChar { if (it.isLowerCase()) it.titlecase(Locale.ROOT) else it.toString() }
                TopicCluster(
                    topic = displayTopic,
                    count = items.size,
                    latestTitle = head.title,
                    latestVerdict = head.verdict.ifBlank { "Saved" },
                    latestUrl = head.url,
                    latestJson = head.fullJson
                )
            }
    }

    fun findWebBrainMatch(
        activeUrl: String,
        activeTitle: String,
        history: List<BrainHistoryItem>
    ): TopicCluster? {
        fun cleanBrainTitle(raw: String): String = raw
            .replace(Regex("""^\(\d+\)\s*"""), "")
            .replace(Regex("""^[^:]{2,45}(?:\s*\(@[A-Za-z0-9_.-]+\))?\s+on\s+(?:X|Twitter|Reddit|Threads|Instagram|Facebook|YouTube)(?:\s*:\s*|\s*$)""", RegexOption.IGNORE_CASE), "")
            .replace(Regex("""\b(?:MAJOR|BREAKING|JUST\s+IN|EXCLUSIVE)\b""", RegexOption.IGNORE_CASE), " ")
            .replace(Regex("""\s+"""), " ")
            .trim()
        val cleanActive = cleanBrainTitle(activeTitle)
        val other = history.filter { it.url.isNotBlank() && it.url != activeUrl && it.title.isNotBlank() }
            .sortedByDescending { it.timestamp }
        // Prefer 2-word proper-noun bigrams first (e.g. "Breaking Bad" instead of slicing to "Breaking").
        val bigrams = Regex("""\b([A-Z][a-zA-Z0-9]{2,}\s+[A-Z][a-zA-Z0-9]{2,})\b""")
            .findAll(cleanActive)
            .map { it.groupValues[1].trim() }
            .filter { bg -> bg.split(' ').none { it.lowercase(Locale.ROOT) in BRAIN_STOP } }
            .distinct()
            .toList()
        var bestPhrase = ""
        var bestMatches = emptyList<BrainHistoryItem>()
        for (bg in bigrams) {
            val lowBg = bg.lowercase(Locale.ROOT)
            val matches = other.filter { cleanBrainTitle(it.title).lowercase(Locale.ROOT).contains(lowBg) }
            if (matches.size > bestMatches.size) {
                bestMatches = matches
                bestPhrase = bg
            }
        }
        if (bestMatches.isEmpty()) {
            val genericCommonWords = setOf(
                "mind", "lose", "lost", "love", "life", "time", "home", "world", "story", "part",
                "full", "official", "live", "best", "good", "real", "free", "high", "back", "open",
                "more", "most", "some", "very", "just", "like", "know", "over", "down", "here",
                "work", "play", "read", "watch", "make", "take", "give", "find", "show", "movie",
                "film", "song", "music", "track", "video", "news", "update", "review", "guide"
            )
            val currentTokens = Regex("""\b[A-Za-z][A-Za-z0-9]{3,20}\b""")
                .findAll(cleanActive)
                .map { it.value.lowercase(Locale.ROOT) }
                .filter { it !in BRAIN_STOP && it !in genericCommonWords }
                .toSet()
            if (currentTokens.isEmpty()) return null
            var bestTok = ""
            for (tok in currentTokens) {
                val tokRx = Regex("""\b${Regex.escape(tok)}\b""", RegexOption.IGNORE_CASE)
                val matches = other.filter { tokRx.containsMatchIn(it.title) }
                if (matches.size > bestMatches.size) {
                    bestMatches = matches
                    bestTok = tok
                }
            }
            if (bestMatches.isEmpty()) return null
            bestPhrase = Regex("""\b${Regex.escape(bestTok)}\b""", RegexOption.IGNORE_CASE).find(activeTitle)?.value
                ?: bestTok.replaceFirstChar { it.titlecase(Locale.ROOT) }
        }
        val latest = bestMatches.first()
        return TopicCluster(
            topic = bestPhrase,
            count = bestMatches.size,
            latestTitle = latest.title,
            latestVerdict = latest.verdict.ifBlank { "Saved" },
            latestUrl = latest.url,
            latestJson = latest.fullJson
        )
    }
}

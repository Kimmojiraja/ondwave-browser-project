package com.adshield.app.engine

import java.net.URLEncoder
import java.util.Locale

/**
 * Zero-API Browser OS Intelligence Engine for ondwave Flows (0 MB APK bloat, $0 LLM cost).
 *
 * Connects Ondwave's own existing engines — FokkSearchAggregator, OrynQueryRouter,
 * FokkEpochStore, FokkStealthMode, and OndwaveFlowEngine — directly into Flows so
 * official-site jumping, store comparisons, threshold watchers, claim verification,
 * regional news briefs, and privacy lockdown combos work without calling any LLM API.
 */
object OndwaveBrowserOsEngine {

    sealed class OsCommand(val label: String) {
        data class OfficialSiteJump(val query: String) : OsCommand("Finding official site")
        data class CompareStores(
            val product: String,
            val siteA: String,
            val siteB: String,
            val urlA: String,
            val urlB: String
        ) : OsCommand("Comparing $product on $siteA & $siteB")
        data class SmartPriceResearch(val query: String, val maxPrice: Double?) :
            OsCommand("Searching best deals for \"$query\"")
        data class SmartWatch(
            val maxPrice: Double?,
            val keywords: List<String>,
            val summaryLabel: String
        ) : OsCommand(summaryLabel)
        data class VerifyPageClaim(val customClaim: String) : OsCommand("Checking sources")
        data class NewsBrief(val query: String, val region: String, val category: String) :
            OsCommand("Loading $category brief")
        data class PrivacyLockdown(val openVeil: Boolean) :
            OsCommand(if (openVeil) "Privacy lockdown + Veil" else "Site privacy locked down")
        object VaultSaveAndClean : OsCommand("Saved snapshot & clean link")
    }

    data class VerificationVerdict(
        val headline: String,
        val detail: String,
        val supportsCount: Int,
        val contradictsCount: Int,
        val factDbCount: Int,
        val sources: List<CorroboratedSource>
    )

    data class StoreComparisonRow(
        val title: String,
        val domain: String,
        val url: String,
        val priceText: String,
        val numericPrice: Double?
    )

    private fun enc(q: String): String = runCatching { URLEncoder.encode(q, "UTF-8") }.getOrDefault(q.replace(" ", "+"))

    private fun storeSearchUrl(storeName: String, product: String): Pair<String, String> {
        val q = enc(product)
        return when (storeName.lowercase(Locale.ROOT).trim()) {
            "amazon" -> "Amazon" to "https://www.amazon.in/s?k=$q"
            "flipkart" -> "Flipkart" to "https://www.flipkart.com/search?q=$q"
            "myntra" -> "Myntra" to "https://www.myntra.com/$q"
            "meesho" -> "Meesho" to "https://www.meesho.com/search?q=$q"
            "ajio" -> "AJIO" to "https://www.ajio.com/search/?text=$q"
            "croma" -> "Croma" to "https://www.croma.com/searchB?q=$q"
            "ebay" -> "eBay" to "https://www.ebay.com/sch/i.html?_nkw=$q"
            "walmart" -> "Walmart" to "https://www.walmart.com/search?q=$q"
            "target" -> "Target" to "https://www.target.com/s?searchTerm=$q"
            "bestbuy", "best buy" -> "Best Buy" to "https://www.bestbuy.com/site/searchpage.jsp?st=$q"
            "reddit" -> "Reddit" to "https://www.reddit.com/search/?q=$q"
            "youtube", "yt" -> "YouTube" to "https://m.youtube.com/results?search_query=$q"
            "google" -> "Google" to "https://www.google.com/search?q=$q"
            else -> storeName.replaceFirstChar { it.titlecase(Locale.ROOT) } to "https://www.google.com/search?q=${enc("$storeName $product")}"
        }
    }

    /**
     * Parses a natural request into one of Ondwave's zero-API Browser OS commands.
     * Returns null when not a Browser OS request so Tier 0 local rules or Tier 1 fallback run.
     */
    fun parseOsCommand(rawInput: String): OsCommand? {
        val cleaned = OndwaveWakeWordEngine.stripAnyWakePrefix(rawInput.trim())
        if (cleaned.isBlank()) return null
        val low = cleaned.lowercase(Locale.ROOT)
            .replace(Regex("""[?!]+$"""), "")
            .replace(Regex("""\s+"""), " ")
            .trim()
            .removePrefix("please ")
            .removePrefix("can you ")
            .removePrefix("could you ")
            .trim()

        // 1. Privacy Lockdown & Veil combo
        if (Regex("""\b(lock\s*down|super\s+private|max(?:imum)?\s+privacy|full\s+privacy|stealth\s+(?:this\s+site|mode\s+here)|ghost\s+this\s+site|make\s+(?:this\s+)?(?:site|tab)\s+(?:super\s+|extra\s+)?private)\b""").containsMatchIn(low)) {
            val openVeil = low.contains("veil") || low.contains("vpn") || low.contains("route")
            return OsCommand.PrivacyLockdown(openVeil = openVeil)
        }

        // 2. Vault Save + Clean Link combo
        if (Regex("""\b(save|archive|stash)\b""").containsMatchIn(low) &&
            Regex("""\b(vault|offline\s+vault)\b""").containsMatchIn(low)
        ) {
            return OsCommand.VaultSaveAndClean
        }

        // 3. One-sentence Claim / Fact Check (reuses FokkSearchAggregator + OrynQueryRouter)
        if (Regex("""^(?:is\s+this\s+(?:real|true|fake|legit|accurate|verified|a\s+hoax)|fact[\s-]?check(?:\s+this|\s+claim)?|verify\s+(?:this|claim|news|headline|post|article)|check\s+if\s+this\s+is\s+(?:true|real|fake))$""").containsMatchIn(low)) {
            return OsCommand.VerifyPageClaim(customClaim = "")
        }
        val explicitVerify = Regex("""^(?:fact[\s-]?check|verify(?:\s+claim)?)\s+(.+)$""").find(low)
        if (explicitVerify != null && explicitVerify.groupValues[1].length >= 6) {
            return OsCommand.VerifyPageClaim(customClaim = explicitVerify.groupValues[1].trim())
        }

        // 4. Smart Threshold Watch & Alert ("watch this price under 40,000", "tell me when SSC result comes out")
        val isWatchIntent = Regex("""\b(watch\s+(?:this|price|page)|alert\s+me\s+(?:when|if)|notify\s+me\s+(?:when|if)|tell\s+me\s+when|track\s+(?:this|price|when)|monitor\s+(?:this|price|page))\b""").containsMatchIn(low)
        if (isWatchIntent) {
            val maxPrice = if (Regex("""\b(under|below|less\s+than|drops?\s+(?:below|to|under))\b""").containsMatchIn(low)) {
                OndwaveFlowEngine.parseNumericPrice(
                    low.substringAfter("below", "").ifBlank {
                        low.substringAfter("under", "").ifBlank {
                            low.substringAfter("than", "").ifBlank {
                                low.substringAfter("to", "")
                            }
                        }
                    }
                )
            } else null
            val keywords = extractWatchKeywords(low)
            val label = when {
                maxPrice != null -> "Watching price under ${formatCompactPrice(maxPrice)}"
                keywords.isNotEmpty() -> "Watching for ${keywords.joinToString(", ")}"
                else -> "Pinned smart watcher"
            }
            return OsCommand.SmartWatch(maxPrice = maxPrice, keywords = keywords, summaryLabel = label)
        }

        // 5. Cross-Store Comparison ("compare iPhone 16 on Amazon and Flipkart" / "compare X Amazon vs Flipkart")
        val compareMatch = Regex(
            """^compare\s+(.+?)\s+(?:price\s+)?(?:on|between|across)\s+([a-z0-9]+)\s+(?:and|vs\.?|versus|&)\s+([a-z0-9]+)$"""
        ).find(low) ?: Regex(
            """^compare\s+(.+?)\s+([a-z0-9]+)\s+(?:vs\.?|versus)\s+([a-z0-9]+)$"""
        ).find(low)
        if (compareMatch != null) {
            val product = compareMatch.groupValues[1].trim()
            val (sA, uA) = storeSearchUrl(compareMatch.groupValues[2], product)
            val (sB, uB) = storeSearchUrl(compareMatch.groupValues[3], product)
            if (product.length >= 2) {
                return OsCommand.CompareStores(product, sA, sB, uA, uB)
            }
        }

        // 6. Deal / Price Research ("find cheapest earbuds under 3000", "best laptop under 50000")
        val dealMatch = Regex("""^(?:find|search|show)(?:\s+me)?\s+(?:the\s+)?(cheapest|best|top|affordable)\s+(.+?)(?:\s+under\s+([^\s]+))?$""").find(low)
        if (dealMatch != null) {
            val full = listOf(dealMatch.groupValues[1], dealMatch.groupValues[2], dealMatch.groupValues[3].takeIf { it.isNotBlank() }?.let { "under $it" })
                .filterNotNull().joinToString(" ").trim()
            val cap = dealMatch.groupValues[3].takeIf { it.isNotBlank() }?.let { OndwaveFlowEngine.parseNumericPrice(it) }
            if (full.length >= 6) {
                return OsCommand.SmartPriceResearch(query = full, maxPrice = cap)
            }
        }

        // 7. Regional / Category News Brief (reuses OrynQueryRouter directly!)
        val isNewsBrief = Regex("""\b(news\s+brief|daily\s+brief|brief\s+me|headlines|top\s+stories|today'?s\s+(?:\w+\s+)?news|latest\s+(?:\w+\s+)?news)\b""").containsMatchIn(low) ||
            OrynQueryRouter.isBroadNewsBriefQuery(cleaned, isSocialAttach = false)
        if (isNewsBrief) {
            val region = OrynQueryRouter.detectBriefRegion(low)
            val category = OrynQueryRouter.detectBriefCategory(low)
            val query = when {
                low.contains("brief me on ") -> low.substringAfter("brief me on ").trim()
                category != "trending" && region != "global" -> "latest $category news $region"
                category != "trending" -> "latest $category news"
                region != "global" -> "latest news $region"
                else -> "top world news today"
            }
            return OsCommand.NewsBrief(query = query, region = region, category = category)
        }

        // 8. Official-site / portal direct jump ("open official ssc website", "go to iit bombay portal", "open ncert docs")
        val officialMatch = Regex("""^(?:open|go\s+to|visit|take\s+me\s+to|launch)\s+(?:the\s+)?(.+?)$""").find(low)
        if (officialMatch != null) {
            val target = officialMatch.groupValues[1].trim()
            val isReserved = Regex("""\b(tab|tabs|mode|history|bookmark|bookmarks|download|downloads|setting|settings|sport|sports|epoch|halo|flow|flows|veil|vpn|qr|scanner|reader|media|home|private|incognito|template|templates)\b""").containsMatchIn(target)
            val looksOfficialOrPortal = Regex("""\b(official|website|site|portal|docs|documentation|result\s+page|homepage|login\s+page)\b""").containsMatchIn(target) ||
                (target.contains(' ') && target.split(' ').size in 2..5 && !isReserved)
            if (looksOfficialOrPortal && !target.startsWith("http")) {
                return OsCommand.OfficialSiteJump(query = target)
            }
        }

        return null
    }

    private fun extractWatchKeywords(low: String): List<String> {
        val out = mutableListOf<String>()
        val known = listOf("result", "admit", "admit card", "stock", "available", "in stock", "open", "released", "ticket", "tickets", "drop", "sale", "live", "declared", "published", "update")
        for (k in known) {
            if (low.contains(k)) out.add(k)
        }
        val whenMatch = Regex("""\b(?:when|if)\s+(?:the\s+)?([a-z0-9\s]{3,28}?)\s+(?:comes?\s+out|is\s+out|opens?|drops?|is\s+available|goes?\s+live|updates?)""").find(low)
        if (whenMatch != null) {
            whenMatch.groupValues[1].trim().split(' ')
                .filter { it.length >= 3 && it !in setOf("this", "that", "page", "price", "item", "the", "for") }
                .take(2)
                .forEach { if (it !in out) out.add(it) }
        }
        return out.distinct().take(4)
    }

    private fun formatCompactPrice(value: Double): String {
        return if (value % 1.0 == 0.0) String.format(Locale.US, "%,.0f", value)
        else String.format(Locale.US, "%,.2f", value)
    }

    /**
     * Picks the single highest-trust official URL from FokkSearchAggregator results
     * (prioritizes .gov / .edu / .ac / exact query-token domain match over blogs or spam).
     */
    fun pickBestOfficialResult(query: String, sources: List<CorroboratedSource>): CorroboratedSource? {
        if (sources.isEmpty()) return null
        val qTokens = query.lowercase(Locale.ROOT)
            .split(Regex("""[^\p{L}\p{N}]+"""))
            .filter { it.length >= 2 && it !in setOf("the", "official", "website", "site", "portal", "page", "docs", "homepage", "login", "go", "to") }
        return sources
            .filter { it.url.startsWith("http://", true) || it.url.startsWith("https://", true) }
            .maxByOrNull { src ->
                val dom = src.domain.lowercase(Locale.ROOT).removePrefix("www.")
                val titleLow = src.title.lowercase(Locale.ROOT)
                var score = 0
                if (dom.endsWith(".gov") || dom.contains(".gov.") || dom.endsWith(".nic.in")) score += 50
                if (dom.endsWith(".edu") || dom.contains(".edu.") || dom.contains(".ac.")) score += 42
                if (dom.endsWith(".org")) score += 16
                if (src.sourceType == "ENCYCLOPEDIA") score += 10
                if (titleLow.contains("official")) score += 18
                for (tok in qTokens) {
                    if (dom.contains(tok)) score += 30
                    if (titleLow.contains(tok)) score += 10
                }
                if (dom.contains("reddit.") || dom.contains("quora.") || dom.contains("pinterest.")) score -= 25
                score
            }
    }

    /**
     * Summarizes FokkSearchAggregator cross-source stances deterministically (zero LLM tokens!).
     */
    fun summarizeVerification(claim: String, sources: List<CorroboratedSource>): VerificationVerdict {
        if (sources.isEmpty()) {
            return VerificationVerdict(
                headline = "No strong matches found",
                detail = "Could not find enough independent sources to confirm \"$claim\".",
                supportsCount = 0,
                contradictsCount = 0,
                factDbCount = 0,
                sources = emptyList()
            )
        }
        val supports = sources.count { it.stance.equals("SUPPORTS", true) }
        val contradicts = sources.count { it.stance.equals("CONTRADICTS", true) }
        val factDb = sources.count { it.sourceType.equals("FACT_DB", true) }
        val news = sources.count { it.sourceType.equals("NEWS", true) }
        val headline = when {
            contradicts >= 2 && contradicts > supports -> "Disputed across sources"
            contradicts >= 1 && supports >= 1 -> "Mixed reporting found"
            factDb >= 1 -> "Fact-check coverage found"
            supports >= 2 || news >= 2 -> "Corroborated by ${sources.size} sources"
            else -> "${sources.size} related sources found"
        }
        val detail = buildString {
            append("Checked ").append(sources.size).append(" independent ")
            append(if (sources.size == 1) "source" else "sources")
            if (supports > 0) append(" · ").append(supports).append(" supporting")
            if (contradicts > 0) append(" · ").append(contradicts).append(" contradicting")
            if (factDb > 0) append(" · ").append(factDb).append(" fact-check")
        }
        return VerificationVerdict(
            headline = headline,
            detail = detail,
            supportsCount = supports,
            contradictsCount = contradicts,
            factDbCount = factDb,
            sources = sources
        )
    }

    /**
     * Extracts price comparison rows from FokkSearchAggregator results (optional max-price cap).
     */
    fun buildComparisonRows(sources: List<CorroboratedSource>, maxPrice: Double? = null): List<StoreComparisonRow> {
        return sources.mapNotNull { src ->
            if (!src.url.startsWith("http://", true) && !src.url.startsWith("https://", true)) return@mapNotNull null
            val num = OndwaveFlowEngine.parseNumericPrice("${src.title} ${src.snippet}")
            if (maxPrice != null && num != null && num > maxPrice) return@mapNotNull null
            val priceStr = num?.let { formatCompactPrice(it) }.orEmpty()
            StoreComparisonRow(
                title = src.title.trim().take(72),
                domain = src.domain.ifBlank { OndwaveFlowEngine.extractHostAndPath(src.url)?.first.orEmpty() },
                url = src.url,
                priceText = priceStr,
                numericPrice = num
            )
        }.sortedWith(compareBy<StoreComparisonRow> { it.numericPrice == null }.thenBy { it.numericPrice ?: Double.MAX_VALUE })
            .take(8)
    }
}

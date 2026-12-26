package com.adshield.app.engine

import org.json.JSONObject
import java.util.Locale

/**
 * Typed structured-block engine for Oryn AI (Perplexity / Google AI Mode style hybrid output).
 *
 * Prose streams immediately as natural Markdown with zero latency regression, while an optional
 * compact trailing ```oryn-data JSON envelope carries validated, single-source-of-truth entity
 * records and KPI metrics that feed cards directly (eliminating fragile Markdown regex scraping,
 * mismatched prose-vs-card ratings, Author: leaks, and stray numeric fragments).
 *
 * Also performs fast, pure-Kotlin passage-level reranking on retrieved web snippets before
 * generation so the highest-signal sentences appear first for every source index.
 */
object OrynStructuredBlocks {

    data class OrynEntityRecord(
        val title: String,
        val year: String = "",
        val kind: String = "item",
        val ratingSource: String = "",
        val ratingValue: String = "",
        val where: String = "",
        val subtitle: String = "",
        val why: String = "",
        val sourceIndex: Int = 0
    ) {
        fun toFormattedMeta(isWatchable: Boolean): String {
            val parts = mutableListOf<String>()
            val rSrcClean = ratingSource.trim()
            val rValClean = ratingValue.trim()
            if (rSrcClean.isNotBlank() && rValClean.isNotBlank()) {
                val rLow = rSrcClean.lowercase(Locale.ROOT)
                val allowed = !isWatchable || rLow in CANONICAL_CINEMA_AUTHORITIES
                if (allowed) parts.add("$rSrcClean $rValClean")
            }
            if (where.isNotBlank()) parts.add("Stream: $where")
            if (!isWatchable && subtitle.isNotBlank()) parts.add(subtitle)
            return parts.distinctBy { it.lowercase(Locale.ROOT) }.joinToString(" · ")
        }
    }

    data class OrynKpiItem(
        val label: String,
        val value: String,
        val sourceIndex: Int = 0
    )

    data class OrynStructuredPayload(
        val entities: List<OrynEntityRecord> = emptyList(),
        val kpis: List<OrynKpiItem> = emptyList()
    ) {
        val isEmpty: Boolean get() = entities.isEmpty() && kpis.isEmpty()

        companion object {
            val EMPTY = OrynStructuredPayload()
        }
    }

    private const val MAX_CACHED_PAYLOADS = 24
    private const val MAX_ENTITIES = 10
    private const val MAX_KPIS = 6

    private val CANONICAL_CINEMA_AUTHORITIES = setOf("imdb", "rt", "mc", "letterboxd", "mal")
    private val WATCHABLE_KINDS = setOf("movie", "film", "series", "show", "tv", "anime", "documentary")

    private val DATA_BLOCK_RX = Regex("""(?is)\n*[ \t]*```oryn-data[ \t]*\r?\n(.*?)(?:```|$)""")
    private val STREAM_BLOCK_START_RX = Regex("""(?is)\n*[ \t]*```oryn(?:-d(?:a(?:t(?:a)?)?)?)?[\s\S]*$""")
    private val YEAR_ONLY_RX = Regex("""^(?:19|20)\d{2}$""")
    private val WORD_RX = Regex("""[\p{L}\p{N}]{3,}""")
    private val NUM_RX = Regex("""\b(\d{2,}\.\d+|\d{3,})\b""")
    private val BOILERPLATE_RX = Regex(
        """(?i)(subscribe\s+to\s+our|sign\s+up\s+for\s+our|accept\s+(?:all\s+)?cookies|privacy\s+policy|all\s+rights\s+reserved|follow\s+us\s+on|download\s+our\s+app|advertisement|read\s+more\s*:|terms\s+of\s+service|we\s+use\s+cookies)"""
    )
    private val BYLINE_NOISE_RX = Regex("""(?i)\b(?:author|written\s+by|editor|byline|staff\s+writer|published\s+by)\s*:""")
    private val VAGUE_SUBTITLE_RX = Regex(
        """(?i)\b(?:meaningful\s+themes?|engaging\s+film|gripping\s+narrative|worth\s+watching|must[\s-]?watch|top\s+pick|unique\s+twist|critical\s+acclaim|emotional\s+depth|strong\s+action|listed\s+among|top\s+lists?|awaited|highly[\s-]?rated|notable\s+film|crowd\s+pleaser)\b"""
    )

    private val STRUCTURED_QUERY_TRIGGER_RX = Regex(
        """(?i)\b(?:best|top|recommend|watch|watchlist|movies?|films?|series|shows?|anime|songs?|tracks?|soundtrack|books?|novels?|games?|products?|phones?|laptops?|cars?|bikes?|cameras?|headphones?|restaurants?|places?|hotels?|compare|versus|vs\.?|specs?|standings?|rankings?|leaders?|stats?|box\s+office|ratings?|prices?|under\s+\$?\d+|releases?|upcoming)\b"""
    )
    private val SKIP_STRUCTURED_QUERY_RX = Regex(
        """(?i)\b(?:lyrics?|write\s+(?:a\s+)?(?:poem|story|essay|email|code|script)|debug|refactor|sql|regex|translate|proofread|rewrite|solve|calculate|derive|equation)\b"""
    )

    private val payloadCache = LinkedHashMap<String, OrynStructuredPayload>(MAX_CACHED_PAYLOADS + 1, 0.75f, true)

    private fun normKey(query: String): String = query.trim()
        .lowercase(Locale.ROOT)
        .replace(Regex("""\s+"""), " ")

    fun storePayload(query: String, payload: OrynStructuredPayload) {
        if (query.isBlank() || payload.isEmpty) return
        val k = normKey(query)
        synchronized(payloadCache) {
            payloadCache[k] = payload
            while (payloadCache.size > MAX_CACHED_PAYLOADS) {
                val eldest = payloadCache.keys.firstOrNull() ?: break
                payloadCache.remove(eldest)
            }
        }
    }

    fun getPayload(query: String): OrynStructuredPayload? {
        if (query.isBlank()) return null
        val k = normKey(query)
        return synchronized(payloadCache) { payloadCache[k] }
    }

    /**
     * Strips any complete or partially streamed ```oryn-data fence so users never see raw JSON
     * flash on screen during token streaming.
     */
    fun stripStreamingDataBlock(partial: String): String {
        if (partial.isBlank() || !partial.contains("```oryn", ignoreCase = true)) return partial
        return STREAM_BLOCK_START_RX.replace(partial, "").trimEnd()
    }

    /**
     * Returns a compact instruction for the trailing ```oryn-data block ONLY when the query
     * genuinely benefits from typed entity cards or KPI tiles.
     */
    fun promptInstructionForQuery(userQuery: String, hasSources: Boolean, sourceCount: Int): String {
        val q = userQuery.trim()
        if (q.length < 6 || SKIP_STRUCTURED_QUERY_RX.containsMatchIn(q)) return ""
        if (!STRUCTURED_QUERY_TRIGGER_RX.containsMatchIn(q)) return ""
        val srcRule = if (hasSources && sourceCount > 0) {
            "Use exact `src` integer in 1..$sourceCount matching the retrieved source (0 only if unattributed)."
        } else {
            "Set `src` to 0."
        }
        return "\n- OPTIONAL TYPED DATA ENVELOPE (for card rendering): Right before `SUGGESTED_FOLLOWUPS:`, when listing 2+ concrete entities (movies/series/songs/books/games/products/places/athletes) or 2+ short numeric metrics, append ONE compact valid JSON block inside ```` ```oryn-data ```` matching your prose EXACTLY (omit unconfirmed fields — never invent ratings, never include article authors):\n" +
            "  ```oryn-data\n" +
            "  {\"entities\":[{\"title\":\"Exact Title\",\"year\":\"2026\",\"kind\":\"movie\",\"rating_source\":\"IMDb\",\"rating\":\"7.8/10\",\"where\":\"Netflix\",\"subtitle\":\"Genre or Artist\",\"why\":\"Short 1-line summary\",\"src\":1}],\"kpis\":[{\"label\":\"Short Label\",\"value\":\"335.84 Cr\",\"src\":1}]}\n" +
            "  ```\n" +
            "  ($srcRule Only include `entities` and/or `kpis` that genuinely apply; keep KPI `value` under 34 chars.)\n"
    }

    /**
     * Extracts and removes ```oryn-data from raw model output, validating every field strictly
     * against source bounds, canonical cinema rating rules, and anti-byline / anti-bloat limits.
     */
    fun parseAndStrip(rawAnswer: String, maxSourceIdx: Int): Pair<String, OrynStructuredPayload> {
        if (rawAnswer.isBlank() || !rawAnswer.contains("```oryn-data", ignoreCase = true)) {
            return rawAnswer to OrynStructuredPayload.EMPTY
        }
        val match = DATA_BLOCK_RX.find(rawAnswer) ?: return stripStreamingDataBlock(rawAnswer) to OrynStructuredPayload.EMPTY
        val cleanProse = rawAnswer.removeRange(match.range).trim()
        val jsonBody = match.groupValues[1].trim()
        val payload = parseJsonPayload(jsonBody, maxSourceIdx)
        return cleanProse to payload
    }

    internal fun parseJsonPayload(jsonBody: String, maxSourceIdx: Int): OrynStructuredPayload {
        if (jsonBody.isBlank() || !jsonBody.startsWith("{")) return OrynStructuredPayload.EMPTY
        return try {
            val root = JSONObject(jsonBody)
            val entities = mutableListOf<OrynEntityRecord>()
            val seenTitles = mutableSetOf<String>()
            val entArr = root.optJSONArray("entities")
            if (entArr != null) {
                for (i in 0 until minOf(entArr.length(), MAX_ENTITIES * 2)) {
                    if (entities.size >= MAX_ENTITIES) break
                    val obj = entArr.optJSONObject(i) ?: continue
                    val title = obj.optString("title", "").trim()
                        .replace(Regex("""[*_`"]+"""), "")
                        .replace(Regex("""\s*\(\d{4}\)\s*$"""), "")
                        .trim()
                    if (title.length !in 2..84 || BYLINE_NOISE_RX.containsMatchIn(title)) continue
                    val yearRaw = obj.optString("year", "").trim()
                    val year = Regex("""\b(19\d\d|20[0-3]\d)\b""").find(yearRaw)?.groupValues?.get(1).orEmpty()
                    val kind = obj.optString("kind", "item").trim().lowercase(Locale.ROOT).ifBlank { "item" }
                    val isWatchable = kind in WATCHABLE_KINDS

                    val rawRSrc = obj.optString("rating_source", "").trim()
                    val rawRVal = obj.optString("rating", "").trim()
                    val normRSrc = canonicalRatingAuthority(rawRSrc)
                    val scoreValid = rawRVal.isNotBlank() &&
                        Regex("""^\d{1,3}(?:\.\d{1,2})?\s*(?:/\s*(?:5|10|100)|%)?$""").matches(rawRVal)
                    val ratingAllowed = normRSrc.isNotBlank() && scoreValid &&
                        (!isWatchable || normRSrc.lowercase(Locale.ROOT) in CANONICAL_CINEMA_AUTHORITIES)
                    val finalRSrc = if (ratingAllowed) normRSrc else ""
                    val finalRVal = if (ratingAllowed) formatCanonicalScore(normRSrc, rawRVal) else ""

                    val whereRaw = obj.optString("where", "").trim()
                    val where = if (whereRaw.length in 2..36 && !whereRaw.contains('?') && !BYLINE_NOISE_RX.containsMatchIn(whereRaw)) {
                        whereRaw
                    } else ""
                    val subRaw = obj.optString("subtitle", "").trim()
                    val subBad = isWatchable && VAGUE_SUBTITLE_RX.containsMatchIn(subRaw)
                    val subtitle = if (!subBad && subRaw.length in 2..56 && !BYLINE_NOISE_RX.containsMatchIn(subRaw)) subRaw else ""
                    val whyRaw = obj.optString("why", "").trim()
                    val why = if (whyRaw.length >= 10 && Regex("""\p{L}{3,}""").containsMatchIn(whyRaw) && !BYLINE_NOISE_RX.containsMatchIn(whyRaw)) {
                        whyRaw.take(180)
                    } else ""
                    val srcRaw = obj.optInt("src", 0)
                    val srcIdx = if (srcRaw in 1..maxSourceIdx) srcRaw else 0

                    val dedupKey = "${title.lowercase(Locale.ROOT)}|$year"
                    if (seenTitles.add(dedupKey)) {
                        entities.add(OrynEntityRecord(title, year, kind, finalRSrc, finalRVal, where, subtitle, why, srcIdx))
                    }
                }
            }

            val kpis = mutableListOf<OrynKpiItem>()
            val seenLabels = mutableSetOf<String>()
            val kpiArr = root.optJSONArray("kpis")
            if (kpiArr != null) {
                for (i in 0 until minOf(kpiArr.length(), MAX_KPIS * 2)) {
                    if (kpis.size >= MAX_KPIS) break
                    val obj = kpiArr.optJSONObject(i) ?: continue
                    val label = obj.optString("label", "").trim()
                    val value = obj.optString("value", "").trim()
                    if (label.length !in 2..32 || value.length !in 1..34 || value.count { it == ' ' } > 5) continue
                    if (BYLINE_NOISE_RX.containsMatchIn(label) || BYLINE_NOISE_RX.containsMatchIn(value)) continue
                    val srcRaw = obj.optInt("src", 0)
                    val srcIdx = if (srcRaw in 1..maxSourceIdx) srcRaw else 0
                    if (seenLabels.add(label.lowercase(Locale.ROOT))) {
                        kpis.add(OrynKpiItem(label, value, srcIdx))
                    }
                }
            }
            OrynStructuredPayload(entities, kpis)
        } catch (_: Throwable) {
            OrynStructuredPayload.EMPTY
        }
    }

    private fun canonicalRatingAuthority(raw: String): String {
        val low = raw.trim().lowercase(Locale.ROOT)
        return when {
            low == "imdb" || low.startsWith("imdb") -> "IMDb"
            low == "rt" || low.contains("rotten") || low.contains("tomato") -> "RT"
            low == "mc" || low.contains("metacritic") || low.contains("metascore") -> "MC"
            low == "lb" || low.contains("letterboxd") -> "Letterboxd"
            low == "mal" || low.contains("myanimelist") -> "MAL"
            else -> raw.trim().take(16)
        }
    }

    private fun formatCanonicalScore(authority: String, rawVal: String): String {
        val clean = rawVal.replace(" ", "")
        if (clean.contains("/") || clean.contains("%")) return clean
        return when (authority) {
            "IMDb", "MAL" -> "$clean/10"
            "Letterboxd" -> "$clean/5"
            "MC" -> "$clean/100"
            "RT" -> "$clean%"
            else -> clean
        }
    }

    /**
     * Passage-level reranking (pure Kotlin, <1ms): splits each source snippet into passages,
     * drops cookie/newsletter boilerplate when real content exists, and promotes the highest-signal
     * sentence(s) matching the query's tokens and numbers to the front of each snippet.
     * Preserves source list order and citation indices `[1]..[N]` strictly intact.
     */
    fun rerankSourcesByQueryPassages(
        query: String,
        sources: List<CorroboratedSource>
    ): List<CorroboratedSource> {
        if (sources.isEmpty() || query.isBlank()) return sources
        val qLow = query.lowercase(Locale.ROOT)
        val qWords = WORD_RX.findAll(qLow).map { it.value }
            .filter { !FokkSearchAggregator.isFunctionalStopWord(it) }
            .toSet()
        val qNums = NUM_RX.findAll(qLow).map { it.groupValues[1] }
            .filter { !YEAR_ONLY_RX.matches(it) }
            .toSet()
        if (qWords.isEmpty() && qNums.isEmpty()) return sources

        return sources.map { src ->
            val rawSnippet = src.snippet.trim()
            if (rawSnippet.length < 180 || rawSnippet.contains("[TABLE]")) return@map src
            val passages = rawSnippet.split(Regex("""(?<=[.!?])\s+|\s+\|\s+|\n+"""))
                .map { it.trim() }
                .filter { it.length >= 16 }
            if (passages.size < 2) return@map src

            val nonBoilerplate = passages.filterNot { BOILERPLATE_RX.containsMatchIn(it) }
            val active = if (nonBoilerplate.isNotEmpty()) nonBoilerplate else passages
            val scored = active.mapIndexed { idx, p ->
                val pLow = p.lowercase(Locale.ROOT)
                val wHits = qWords.count { w ->
                    pLow.contains(w)
                }
                val nHits = qNums.count { pLow.contains(it) }
                val score = (wHits * 3) + (nHits * 5) - (if (idx == 0) 0 else 1)
                Triple(idx, p, score)
            }
            val reordered = scored.sortedWith(
                compareByDescending<Triple<Int, String, Int>> { it.third }.thenBy { it.first }
            ).map { it.second }.joinToString(" ").trim()
            if (reordered.isBlank() || reordered == rawSnippet) src else src.copy(snippet = reordered)
        }
    }
}

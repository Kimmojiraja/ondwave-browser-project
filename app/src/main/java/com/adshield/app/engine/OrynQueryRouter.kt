package com.adshield.app.engine

import java.util.Locale

enum class OrynDataPath {
    NEWS_BRIEFING,
    HARDWARE_SPECS,
    SOCIAL_FACT_CHECK,
    MEDIA_CATALOG,
    SINGLE_WORK_REVIEW,
    TRAVEL_ITINERARY,
    GENERAL_WEB
}

data class OrynRoute(
    val path: OrynDataPath,
    val isBroadNewsRoundup: Boolean,
    val isBreakingOrNewsQuery: Boolean,
    val isHardwareSpecCompare: Boolean,
    val isVerificationOrFactCheck: Boolean,
    val isSingleWorkReview: Boolean,
    val isTravelItinerary: Boolean,
    val isSocialContextCheck: Boolean,
    val hasExplicitMediaWord: Boolean,
    val useFreshWebSearch: Boolean,
    val regionKey: String,
    val newsCategory: String
)

/**
 * Pure Kotlin single-source-of-truth intent & data-path router for Oryn AI.
 * Has ZERO Android framework dependencies so every routing rule is exercised
 * directly by JUnit tests in CI before any APK is built.
 */
object OrynQueryRouter {

    private val SUPPORTED_BRIEF_REGIONS = setOf(
        "uk", "in", "ca", "de", "au", "fr", "jp", "sg",
        "ae", "br", "za", "nz", "ie", "nl", "kr", "mx"
    )

    private val BROAD_NEWS_STOP_TOKENS = setOf(
        "what", "which", "who", "when", "where", "tell", "give", "show", "get", "me", "the", "are",
        "is", "for", "and", "with", "about", "from", "into", "across", "today", "todays", "tonight",
        "now", "right", "latest", "breaking", "news", "headline", "headlines", "story", "stories",
        "biggest", "major", "main", "top", "daily", "morning", "evening", "current", "events",
        "happened", "update", "updates", "upcoming", "developments", "development",
        "world", "worldwide", "global", "international", "tech", "technology", "business",
        "economy", "economic", "markets", "sports", "sport", "score", "scores", "match", "matches",
        "science", "politics", "political", "entertainment", "culture", "health", "lifestyle", "gaming",
        "concise", "concisely", "numbered", "takeaway", "takeaways", "verified", "newsroom", "newsrooms",
        "source", "sources", "summarize", "summary", "brief", "briefing", "bullet", "bullets", "points",
        "short", "quick", "fresh", "real", "key", "only",
        "india", "indian", "usa", "america", "american", "uk",
        "britain", "british", "canada", "canadian", "germany", "german", "australia", "australian",
        "france", "french", "japan", "japanese", "singapore", "uae", "dubai", "brazil", "ireland",
        "irish", "netherlands", "dutch", "korea", "korean", "mexico", "mexican", "new", "zealand",
        "south", "africa"
    )

    private val BROAD_NEWS_PHRASE_RX = Regex(
        """\b(?:breaking\s+news|latest\s+(?:[a-z]+\s+)?news|top\s+(?:[a-z]+\s+){0,2}(?:news|stories|headlines?)|news\s+today|headlines?\s+today|today'?s?\s+(?:[a-z]+\s+)?news|in\s+the\s+news\s+today|world\s+news|daily\s+news|current\s+events?|what\s+happened\s+today|news\s+updates?|biggest\s+(?:breaking\s+)?news|main\s+news|morning\s+news|evening\s+news)\b"""
    )

    private val EXPLICIT_MEDIA_WORD_RX = Regex(
        """\b(movies?|films?|series|shows?|web\s+series|watchlist|franchise|trilogy|saga|anime|animated|k-?drama|kdrama|cinema|director|filmography)\b"""
    )

    private val VERIFICATION_FACT_CHECK_RX = Regex(
        """\b(?:real\s+or\s+fake|fake\s+or\s+real|is\s+(?:this|it)\s+(?:true|real|fake|ai|edited|photoshopped|legit|confirmed|accurate|a\s+hoax|misleading)|fact[\s-]?check|missing\s+context|debunk|verify|hoax|rumou?r|ai[\s-]?generated|manipulated|doctored|out\s+of\s+context)\b"""
    )

    private val SINGLE_WORK_REVIEW_RX = Regex(
        """\b(?:is\s+(?:this|it|that)\s+(?:movie|film|show|series|book|game|song|app)\s+(?:worth|good)|worth\s+(?:a\s+)?watch(?:ing)?|should\s+i\s+watch)\b"""
    )

    private val TRAVEL_ITINERARY_RX = Regex(
        """\b(?:itinerary|\d+[\s-]*days?\s+(?:trip|road\s+trip|in|to)|road\s+trip|travel\s+plan|day[\s-]+trip|weekend\s+in|street\s+foods?|estimated\s+daily\s+budget)\b|여행\s*코스|박\s*\d+\s*일|길거리\s*음식|여행|旅行|観光|itinerario|voyage|reise"""
    )

    private val COMPARISON_RX = Regex(
        """\b(vs\.?|versus|compare|comparison|compared|better\s+than|difference\s+between|which\s+(?:is\s+|one\s+is\s+)?(?:best|better))\b"""
    )

    private val SPORTS_STATS_COMPARE_RX = Regex(
        """\b(goals|assists|stats|statistically|winger|striker|midfielder|match|season|points|runs|wickets|record|trophies?|career)\b"""
    )

    private val HARDWARE_SPEC_COMPARE_RX = Regex(
        """\b(price|battery|camera|specs?|specifications?|benchmark|performance|chip|processor|display|charging|ram|storage|phone|iphone|galaxy|pixel|samsung|laptop|macbook|tablet|ipad|headphones?|earbuds?|watch|camera\s+sensor|review)\b"""
    )

    private val PLACEHOLDER_BRACKET_RX = Regex(
        """\[(?:your\s+)?(?:region|country|city|area|location|language|device|budget|date|topic|name|currency|platform)[^\[\]]*\]""",
        RegexOption.IGNORE_CASE
    )

    private val PLACEHOLDER_PREP_RX = Regex(
        """\s+(?:in|for|at|from|near)\s+\[(?:your\s+)?(?:region|country|city|area|location|language|device|budget|date|topic|name|currency|platform)[^\[\]]*\]""",
        RegexOption.IGNORE_CASE
    )

    fun detectBriefRegion(queryLower: String, deviceCountry: String = Locale.getDefault().country): String {
        return when {
            Regex("""\b(?:india|indian|delhi|mumbai|bengaluru|bangalore|hyderabad|chennai|kolkata)\b""").containsMatchIn(queryLower) -> "in"
            Regex("""\b(?:uk|britain|british|england|london|scotland)\b""").containsMatchIn(queryLower) -> "uk"
            Regex("""\b(?:canada|canadian|toronto|ottawa)\b""").containsMatchIn(queryLower) -> "ca"
            Regex("""\b(?:germany|german|berlin|deutschland)\b""").containsMatchIn(queryLower) -> "de"
            Regex("""\b(?:australia|australian|sydney|melbourne)\b""").containsMatchIn(queryLower) -> "au"
            Regex("""\b(?:france|french|paris)\b""").containsMatchIn(queryLower) -> "fr"
            Regex("""\b(?:japan|japanese|tokyo)\b""").containsMatchIn(queryLower) -> "jp"
            Regex("""\b(?:singapore)\b""").containsMatchIn(queryLower) -> "sg"
            Regex("""\b(?:uae|dubai|abu\s+dhabi|emirates)\b""").containsMatchIn(queryLower) -> "ae"
            Regex("""\b(?:brazil|brazilian)\b""").containsMatchIn(queryLower) -> "br"
            Regex("""\b(?:south\s+africa)\b""").containsMatchIn(queryLower) -> "za"
            Regex("""\b(?:new\s+zealand|nz)\b""").containsMatchIn(queryLower) -> "nz"
            Regex("""\b(?:ireland|irish|dublin)\b""").containsMatchIn(queryLower) -> "ie"
            Regex("""\b(?:netherlands|dutch|amsterdam)\b""").containsMatchIn(queryLower) -> "nl"
            Regex("""\b(?:korea|korean|seoul)\b""").containsMatchIn(queryLower) -> "kr"
            Regex("""\b(?:mexico|mexican)\b""").containsMatchIn(queryLower) -> "mx"
            Regex("""\b(?:world|global|international)\b""").containsMatchIn(queryLower) -> "global"
            else -> {
                val dev = deviceCountry.lowercase(Locale.ROOT)
                if (dev in SUPPORTED_BRIEF_REGIONS) dev else "global"
            }
        }
    }

    fun detectBriefCategory(queryLower: String): String {
        return when {
            Regex("""\b(?:tech|technology|ai|gadgets?)\b""").containsMatchIn(queryLower) -> "tech"
            Regex("""\b(?:business|economy|economic|markets?|finance)\b""").containsMatchIn(queryLower) -> "business"
            Regex("""\b(?:sports?|cricket|football|soccer|f1|tennis)\b""").containsMatchIn(queryLower) -> "sports"
            Regex("""\b(?:science|space|climate|environment)\b""").containsMatchIn(queryLower) -> "science"
            Regex("""\b(?:entertainment|culture|cinema|movies?|music|arts?)\b""").containsMatchIn(queryLower) -> "culture"
            Regex("""\b(?:gaming|games?)\b""").containsMatchIn(queryLower) -> "gaming"
            Regex("""\b(?:health|lifestyle|wellness)\b""").containsMatchIn(queryLower) -> "lifestyle"
            Regex("""\b(?:world|global|international)\b""").containsMatchIn(queryLower) -> "world"
            else -> "trending"
        }
    }

    fun isBroadNewsBriefQuery(query: String, isSocialAttach: Boolean = false): Boolean {
        if (isSocialAttach) return false
        val qLow = query.lowercase(Locale.ROOT)
        if (!BROAD_NEWS_PHRASE_RX.containsMatchIn(qLow)) return false
        val nonGenericTokens = qLow.split(Regex("""[^\p{L}\p{N}]+""")).filter { tok ->
            tok.length >= 3 && tok !in BROAD_NEWS_STOP_TOKENS
        }
        return nonGenericTokens.isEmpty()
    }

    fun route(
        query: String,
        isSocialAttach: Boolean = false,
        isHistorical: Boolean = false,
        hasLiveTodayCue: Boolean = false,
        deviceCountry: String = Locale.getDefault().country
    ): OrynRoute {
        val qLow = query.lowercase(Locale.ROOT)
        val hasExplicitMediaWord = EXPLICIT_MEDIA_WORD_RX.containsMatchIn(qLow)
        val isVerification = VERIFICATION_FACT_CHECK_RX.containsMatchIn(qLow)
        val isSingleWorkReview = SINGLE_WORK_REVIEW_RX.containsMatchIn(qLow)
        val isTravel = TRAVEL_ITINERARY_RX.containsMatchIn(qLow)
        val isBroadNews = !hasExplicitMediaWord && isBroadNewsBriefQuery(query, isSocialAttach = isSocialAttach)
        val isBreakingOrNews = !hasExplicitMediaWord && BROAD_NEWS_PHRASE_RX.containsMatchIn(qLow)
        val isCompare = COMPARISON_RX.containsMatchIn(qLow)
        val isSportsCompare = isCompare && SPORTS_STATS_COMPARE_RX.containsMatchIn(qLow)
        val isHardwareSpecCompare = isCompare && !isSportsCompare && HARDWARE_SPEC_COMPARE_RX.containsMatchIn(qLow)
        val isSocialContextCheck = isSocialAttach && (isVerification || Regex("""\b(?:what|who|why|when|where|context|true|real|fake|happened)\b""").containsMatchIn(qLow))

        val path = when {
            isSocialContextCheck -> OrynDataPath.SOCIAL_FACT_CHECK
            isBroadNews -> OrynDataPath.NEWS_BRIEFING
            isSingleWorkReview -> OrynDataPath.SINGLE_WORK_REVIEW
            isTravel -> OrynDataPath.TRAVEL_ITINERARY
            isHardwareSpecCompare -> OrynDataPath.HARDWARE_SPECS
            hasExplicitMediaWord && !isVerification -> OrynDataPath.MEDIA_CATALOG
            else -> OrynDataPath.GENERAL_WEB
        }

        // Critical separation: evergreen hardware spec comparisons MUST NOT use freshOnly=true
        // (7-day windows drop GSMArena / Apple / Samsung launch spec sheets!).
        val useFresh = !isHistorical && !isHardwareSpecCompare && (
            path == OrynDataPath.NEWS_BRIEFING ||
                path == OrynDataPath.SOCIAL_FACT_CHECK ||
                isBreakingOrNews ||
                hasLiveTodayCue
            )

        return OrynRoute(
            path = path,
            isBroadNewsRoundup = isBroadNews,
            isBreakingOrNewsQuery = isBreakingOrNews,
            isHardwareSpecCompare = isHardwareSpecCompare,
            isVerificationOrFactCheck = isVerification,
            isSingleWorkReview = isSingleWorkReview,
            isTravelItinerary = isTravel,
            isSocialContextCheck = isSocialContextCheck,
            hasExplicitMediaWord = hasExplicitMediaWord,
            useFreshWebSearch = useFresh,
            regionKey = detectBriefRegion(qLow, deviceCountry),
            newsCategory = detectBriefCategory(qLow)
        )
    }

    fun resolveComparisonSearchHint(
        query: String,
        isHistorical: Boolean,
        currentYear: Int,
        isLiveTodayIntent: Boolean
    ): Pair<String, Boolean> {
        val qLow = query.lowercase(Locale.ROOT)
        val isSports = SPORTS_STATS_COMPARE_RX.containsMatchIn(qLow)
        val isHardwareSpec = !isSports && HARDWARE_SPEC_COMPARE_RX.containsMatchIn(qLow)
        val hint = when {
            isSports -> if (isHistorical) "stats record" else "$currentYear stats record"
            isHardwareSpec -> "full specifications camera battery price"
            Regex("""\b(movie|film|series|show|anime|book|game)\b""").containsMatchIn(qLow) -> "rating review where to watch"
            else -> if (isHistorical) "overview stats" else if (isLiveTodayIntent) "$currentYear latest comparison" else "overview rating reviews"
        }
        // Only force recency-filtered DDG search on comparisons when the user explicitly asks for current/live data.
        // Forcing freshOnly=true on evergreen comparisons (e.g. "Stranger Things vs Breaking Bad") starves older classics.
        val wantFresh = !isHistorical && !isHardwareSpec && isLiveTodayIntent
        return hint to wantFresh
    }

    fun extractQuotedClause(focalPostText: String): String {
        return Regex("""[“"]([^”"]{8,120})[”"]""")
            .findAll(focalPostText)
            .map { it.groupValues[1].trim() }
            .maxByOrNull { it.length }
            .orEmpty()
    }

    fun buildSocialQuoteQueries(
        focalPostText: String,
        focalEntities: List<String>,
        currentYear: Int,
        excludedTerms: Set<String> = emptySet(),
        stopWordFn: (String) -> Boolean = { it.length < 4 }
    ): List<String> {
        if (focalEntities.isEmpty()) return emptyList()
        val quoted = extractQuotedClause(focalPostText)
        if (quoted.isBlank()) return emptyList()
        val entities = focalEntities.take(2).joinToString(" ")
        val out = mutableListOf<String>()
        val quoteTerms = quoted.lowercase(Locale.ROOT)
            .split(Regex("""[^\p{L}\p{N}]+"""))
            .filter { it.length >= 4 && !stopWordFn(it) && it !in excludedTerms }
            .distinct()
            .take(5)
        if (quoteTerms.size >= 2) {
            out.add("$entities ${quoteTerms.joinToString(" ")} $currentYear".trim())
        }
        val exactShort = quoted
            .split(Regex("""[.!?]"""))
            .map { it.trim() }
            .firstOrNull { it.length in 10..42 && it.split(Regex("""\s+""")).size in 2..6 }
            .orEmpty()
        if (exactShort.isNotBlank()) {
            out.add("$entities \"$exactShort\"".trim())
        }
        return out.distinctBy { it.lowercase(Locale.ROOT) }
    }

    fun stripFollowUpPlaceholders(raw: String): String {
        return raw
            .replace(PLACEHOLDER_PREP_RX, "")
            .replace(PLACEHOLDER_BRACKET_RX, "")
            .replace(Regex("""\s+\?"""), "?")
            .replace(Regex("""\s{2,}"""), " ")
            .trim()
    }

    fun shortenWidgetOptionLabel(raw: String, maxLen: Int = 28): String {
        val stripped = raw.replace(Regex("""\s*\(\d{4}\)\s*$"""), "").trim()
        if (stripped.length <= maxLen) return stripped
        val afterColon = stripped.substringAfter(":", "").trim()
        if (afterColon.length in 4..maxLen) return afterColon
        val compactGen = stripped
            .replace(Regex("""\s+Carbon\s+""", RegexOption.IGNORE_CASE), " ")
            .replace(Regex("""\s+Gen\s+(\d+)""", RegexOption.IGNORE_CASE), " G$1")
        if (compactGen.length <= maxLen) return compactGen
        val cut = compactGen.take(maxLen)
        return cut.substringBeforeLast(" ").ifBlank { cut }
    }

    fun formatTrackerSum(fmtLo: String, fmtHi: String): String {
        return if (fmtLo == fmtHi) fmtLo else "$fmtLo–$fmtHi"
    }

    private val RELATIVE_CURRENT_YEAR_RX = Regex(
        """\b(?:this\s+year|current\s+year|of\s+the\s+year|this\s+season|so\s+far|to\s+date)\b""",
        RegexOption.IGNORE_CASE
    )

    private val FOUR_DIGIT_YEAR_RX = Regex("""\b(19\d{2}|20\d{2})\b""")

    /**
     * Guards planned search queries against router models with stale training cutoffs
     * (e.g. turning "best movies of the year" in 2026 into "best movies 2024" or "best movies").
     * Never overrides an explicit year typed by the user (e.g. "best movies of 2024").
     */
    fun enforceCurrentYearInPlannedQueries(
        queries: List<String>,
        userQuery: String,
        prevTurnHadCurrentYear: Boolean,
        isContinuation: Boolean,
        currentYear: Int
    ): List<String> {
        val yrStr = currentYear.toString()
        val userExplicitYear = FOUR_DIGIT_YEAR_RX.find(userQuery)?.groupValues?.get(1)?.toIntOrNull()
        val hasRelativeCue = RELATIVE_CURRENT_YEAR_RX.containsMatchIn(userQuery)
        val wantsCurrentYear = userExplicitYear == null && (hasRelativeCue || (prevTurnHadCurrentYear && isContinuation))
        return queries.map { qStr ->
            val withPhraseResolved = qStr.replace(
                Regex("""\b(?:this\s+year|current\s+year|of\s+the\s+year)\b""", RegexOption.IGNORE_CASE),
                yrStr
            )
            val corrected = if (wantsCurrentYear) {
                val fixedStaleYear = FOUR_DIGIT_YEAR_RX.replace(withPhraseResolved) { m ->
                    val y = m.groupValues[1].toIntOrNull() ?: return@replace m.value
                    if (y in 2015 until currentYear) yrStr else m.value
                }
                if (!FOUR_DIGIT_YEAR_RX.containsMatchIn(fixedStaleYear)) {
                    "$fixedStaleYear $yrStr"
                } else fixedStaleYear
            } else withPhraseResolved
            corrected.replace(Regex("""\b$yrStr(?:\s+$yrStr)+\b"""), yrStr)
                .replace(Regex("""\s+"""), " ").trim()
        }.filter { it.isNotBlank() }.distinctBy { it.lowercase(Locale.ROOT) }.take(3)
    }

    private val DOMAIN_SLUG_WORDS = listOf(
        "independent", "business", "financial", "economic", "entertainment", "technology",
        "international", "magazine", "observer", "standard", "guardian", "express", "chronicle",
        "reporter", "tribune", "insider", "journal", "central", "network", "reviews", "reports",
        "digital", "science", "culture", "studios", "markets", "gadgets", "stories", "sports",
        "movies", "weekly", "global", "herald", "mirror", "digest", "critic", "review", "report",
        "studio", "online", "gaming", "cinema", "street", "times", "daily", "world", "india",
        "lifestyle", "prestige", "regional", "fandom", "hollywood", "professor", "authority", "complete",
        "guide", "today", "watch", "pulse", "scope", "media", "sport", "movie", "music", "tech",
        "android", "mobile", "pocket", "archive",
        "lyrics", "lyric", "songs", "song", "pop",
        "news", "post", "press", "star", "wire", "lens", "blog", "auto", "film", "life", "beat",
        "city", "live", "plus", "data", "club", "desk", "line", "page", "site", "info", "feed",
        "asia", "hub", "new", "the", "app"
    ).distinct().sortedByDescending { it.length }

    private val SCALED_METRIC_RX = Regex(
        """~?\s*[$£€₹¥₩]?\s*(\d+(?:\.\d+)?)\s*(trillion|billion|million|thousand|crores?|lakhs?|lacs?|tn|bn|mn|cr|[tbmwk](?![a-z]))?""",
        RegexOption.IGNORE_CASE
    )

    private val DESCRIPTIVE_COL_HEADERS = setOf(
        "why", "reason", "reasons", "note", "notes", "detail", "details", "description",
        "summary", "key metric", "metric", "metrics", "value", "values", "formula",
        "calculation", "step", "steps", "explanation", "verdict", "winner", "rating",
        "ratings", "where to watch", "pros", "cons", "unit", "amount", "total", "status",
        "category", "source", "sources", "notes / details", "highlights"
    )

    /**
     * Parses numeric comparison values with magnitude suffixes (e.g. "$1 billion" -> 1e9,
     * "$689 million" -> 6.89e8, "Rs 280 crore" -> 2.8e9) without confusing units like "min" for "m".
     */
    fun parseScaledMetricNumber(raw: String): Double? {
        val cleaned = raw
            .replace(Regex("""\[[^\]]*]"""), "")
            .replace(",", "")
            .replace(Regex("""\b(?:rs\.?|inr|usd|eur|gbp|approx\.?|about)\b""", RegexOption.IGNORE_CASE), " ")
            .trim()
        val m = SCALED_METRIC_RX.find(cleaned) ?: return null
        val base = m.groupValues[1].toDoubleOrNull() ?: return null
        val suffix = m.groupValues[2].lowercase(Locale.ROOT)
        val mult = when (suffix) {
            "trillion", "tn", "t" -> 1_000_000_000_000.0
            "billion", "bn", "b" -> 1_000_000_000.0
            "crore", "crores", "cr" -> 10_000_000.0
            "million", "mn", "m" -> 1_000_000.0
            "lakh", "lakhs", "lac", "lacs" -> 100_000.0
            "thousand", "k" -> 1_000.0
            else -> 1.0
        }
        return base * mult
    }

    /**
     * Rejects summary tables whose option columns are descriptive labels (e.g. "| Item | Key Metric | Why |")
     * so the interactive trade-off widget never declares "Best: Why" on math or list tables.
     */
    fun isDescriptiveSummaryTableHeaders(headers: List<String>): Boolean {
        if (headers.size < 2) return true
        return headers.drop(1).any { h ->
            val norm = h.replace(Regex("""[*_`\[\]]+"""), "").trim().lowercase(Locale.ROOT)
            norm.isBlank() || norm in DESCRIPTIVE_COL_HEADERS
        }
    }

    /**
     * Truncates text on a clean word boundary (and strips dangling unclosed "(" fragments).
     */
    fun truncateAtWord(raw: String, maxLen: Int = 36): String {
        val clean = raw.replace(Regex("""\s+"""), " ").trim()
        if (clean.length <= maxLen) return clean
        val cut = clean.take(maxLen)
        val lastSpace = cut.lastIndexOf(' ')
        var out = if (lastSpace >= maxLen / 2) cut.substring(0, lastSpace) else cut
        val openIdx = out.lastIndexOf('(')
        if (openIdx >= 0 && out.indexOf(')', openIdx) < 0) {
            out = out.substring(0, openIdx)
        }
        return out.trimEnd(' ', ',', ';', ':', '-', '–', '—', '·') + "…"
    }

    /**
     * Returns true if a fallback release year is close enough (default ±3y) to recover
     * minor model year drift (e.g. Oppenheimer 2025 -> 2023) without pulling decades-old
     * remakes/TV miniseries (e.g. The Odyssey 2026 -> 1997).
     */
    fun isYearWithinTolerance(targetYear: Int, candidateYear: Int, maxDrift: Int = 3): Boolean {
        if (targetYear <= 0 || candidateYear <= 0) return false
        return kotlin.math.abs(candidateYear - targetYear) <= maxDrift
    }

    /**
     * Strips a trailing or parenthetical 4-digit release year qualifier (e.g. "Oppenheimer (2025)" -> "Oppenheimer")
     * while leaving numeric titles like "1917" or "2001: A Space Odyssey" untouched.
     */
    fun stripYearQualifier(raw: String): String {
        val trimmed = raw.trim()
        if (trimmed.isBlank()) return ""
        val stripped = trimmed
            .replace(Regex("""\s*\(\s*(?:19|20)\d{2}\s*\)\s*$"""), "")
            .replace(Regex("""\s+(?:19|20)\d{2}\s*$"""), "")
            .trim()
        return stripped.ifBlank { trimmed }
    }

    /**
     * Segments squashed lowercase domain roots (e.g. "theindependentcritic", "prestigeonline",
     * "lifestyleasia") into readable title-cased words using generic editorial/media vocabulary.
     * Leaves tokens < 10 chars or partial non-matching tokens untouched.
     */
    private val THE_PREFIX_EXCLUSIONS = listOf(
        "theat", "theme", "theor", "thera", "therm", "there", "these", "thesis", "theft", "their", "thenc", "thesp"
    )

    fun humanizeDomainSlug(rawSlug: String): String {
        val clean = rawSlug.trim()
        val low = clean.lowercase(Locale.ROOT)
        if (low.length < 8 || !low.all { it in 'a'..'z' }) return clean
        if (low.length >= 10) {
            val n = low.length
            val dp = arrayOfNulls<List<String>>(n + 1)
            dp[0] = emptyList()
            for (i in 0 until n) {
                val prev = dp[i] ?: continue
                for (word in DOMAIN_SLUG_WORDS) {
                    if (low.startsWith(word, i)) {
                        val end = i + word.length
                        val cand = prev + word
                        val existing = dp[end]
                        if (existing == null || cand.size < existing.size) {
                            dp[end] = cand
                        }
                    }
                }
            }
            val words = dp[n]
            if (words != null && words.size >= 2) {
                return words.joinToString(" ") { w -> w.replaceFirstChar { it.uppercase(Locale.ROOT) } }
            }
        }
        if (low.startsWith("the") && low.length >= 8 && THE_PREFIX_EXCLUSIONS.none { low.startsWith(it) }) {
            return "The " + low.substring(3).replaceFirstChar { it.uppercase(Locale.ROOT) }
        }
        return clean.replaceFirstChar { it.uppercase(Locale.ROOT) }
    }

    /**
     * Filters out assistant-to-user clarifying questions and dead-end lyric-sheet prompts
     * so Related chips always read as clickable user-to-Oryn questions.
     */
    fun isValidUserFollowUp(question: String): Boolean {
        val q = question.trim()
        if (q.length <= 6) return false
        if (q.startsWith("SUGGESTED", ignoreCase = true)) return false
        val low = q.lowercase(Locale.ROOT)
        val assistantToUserRx = Regex(
            """^(?:is\s+there\s+(?:a\s+specific|any\s+specific|anything\s+else)|are\s+there\s+any\s+specific|would\s+you\s+(?:like|prefer|want)|do\s+you\s+(?:want|need|prefer)|have\s+you\s+(?:checked|tried|looked|considered|seen)|did\s+you\s+(?:check|try|mean)|can\s+i\s+help|shall\s+i|should\s+i|let\s+me\s+know|want\s+me\s+to)\b"""
        )
        if (assistantToUserRx.containsMatchIn(low)) return false
        if (Regex("""\byou(?:'re|\s+are)\s+(?:looking\s+for|interested\s+in|trying\s+to\s+find)\b""").containsMatchIn(low)) return false
        if (Regex("""\bwhere\s+can\s+i\s+find\s+(?:an?\s+)?official\s+lyric\s+sheet\b""").containsMatchIn(low)) return false
        return true
    }

    /**
     * Strips trailing platform tags and video edition labels so augmented web searches
     * for captionless videos or thin pages hit authoritative reference articles cleanly.
     */
    fun cleanMediaSearchTitle(rawTitle: String): String {
        return rawTitle
            .replace(Regex("""\s*[|–—-]\s*(?:YouTube(?:\s+Music)?|Vimeo|Dailymotion|Twitch|Spotify|SoundCloud)\s*$""", RegexOption.IGNORE_CASE), "")
            .replace(Regex("""\s*[\(\[]\s*(?:official\s+(?:music\s+|lyric\s+|audio\s+)?(?:video|audio|lyric(?:s)?(?:\s+video)?|visualizer|mv)|lyric(?:s)?(?:\s+video)?|audio|hd|4k|8k|remastered(?:\s+\d{4})?|full\s+video|full\s+song|video\s+song|clean\s+version|explicit)\s*[\)\]]""", RegexOption.IGNORE_CASE), " ")
            .replace(Regex("""\s+"""), " ")
            .trim(' ', '-', '–', '—', '|', ':')
            .take(160)
    }

    private val MEDIA_TITLE_NOISE_WORDS = setOf(
        "official", "video", "music", "song", "lyric", "lyrics", "audio", "feat", "featuring",
        "remastered", "live", "version", "full", "the", "and", "for", "with", "from", "hd", "4k"
    )

    /**
     * Structural relevance check for automatic thin-page/video web search augmentation.
     * Prevents loosely matched artist/keyword hits (e.g. a P!nk article featuring Khalid when
     * summarizing "Khalid - Better") from polluting sources & inline citations.
     */
    fun isRelevantAugmentSource(
        candidateTitle: String,
        candidateSnippet: String,
        candidateUrl: String,
        augmentQuery: String,
        activePageUrl: String = ""
    ): Boolean {
        val normActive = activePageUrl.trim().trimEnd('/').lowercase(Locale.ROOT)
        val normCand = candidateUrl.trim().trimEnd('/').lowercase(Locale.ROOT)
        if (normActive.isNotBlank() && normCand == normActive) return true

        val cleanedQuery = cleanMediaSearchTitle(augmentQuery)
        if (cleanedQuery.length < 3) return true

        val stopExtra = setOf("ft", "feat", "part", "remix", "edit", "mix", "ost", "teaser", "trailer", "clip", "review", "recap")
        fun tokenize(s: String): List<String> = s.lowercase(Locale.ROOT)
            .split(Regex("""[^\p{L}\p{N}]+"""))
            .filter { it.length >= 3 && it !in MEDIA_TITLE_NOISE_WORDS && it !in stopExtra }

        val titleTokens = tokenize(candidateTitle).toSet()
        if (titleTokens.isEmpty()) return false
        val allTokens = (titleTokens + tokenize(candidateSnippet) + tokenize(candidateUrl))

        val parts = cleanedQuery.split(Regex("""\s+[–—-]\s+|\s*\|\s*|:\s+"""), limit = 2)
            .map { it.trim() }
            .filter { it.isNotBlank() }
        if (parts.size == 2) {
            val leftTokens = tokenize(parts[0]).distinct()
            val rightCore = parts[1].replace(Regex("""\b(?:ft|feat|featuring)\.?\s+.*$""", RegexOption.IGNORE_CASE), "").trim()
            val rightTokens = tokenize(rightCore.ifBlank { parts[1] }).distinct()
            if (rightTokens.isNotEmpty()) {
                val rightHitsInTitle = rightTokens.count { it in titleTokens }
                val minRightHits = if (rightTokens.size == 1) 1 else minOf(2, rightTokens.size)
                val leftHitAnywhere = leftTokens.isEmpty() || leftTokens.any { it in allTokens }
                return rightHitsInTitle >= minRightHits && leftHitAnywhere
            }
        }

        val queryTokens = tokenize(cleanedQuery).distinct()
        if (queryTokens.isEmpty()) return true
        val hitsInTitle = queryTokens.count { it in titleTokens }
        val needed = when (queryTokens.size) {
            1 -> 1
            2 -> 2
            else -> minOf(3, maxOf(2, kotlin.math.ceil(queryTokens.size * 0.5).toInt()))
        }
        return hitsInTitle >= needed
    }

    /**
     * Checks whether a candidate video/song title refers to the same track or video already
     * open in the active tab (catches re-uploads/Vevo mirrors with different video IDs).
     */
    fun isSameMediaTitle(candidateTitle: String, activeTitle: String): Boolean {
        val candClean = cleanMediaSearchTitle(candidateTitle).lowercase(Locale.ROOT)
        val actClean = cleanMediaSearchTitle(activeTitle).lowercase(Locale.ROOT)
        if (candClean.length < 4 || actClean.length < 4) return false
        if (candClean == actClean) return true
        val candTokens = candClean.split(Regex("""[^\p{L}\p{N}]+"""))
            .filter { it.length >= 3 && it !in MEDIA_TITLE_NOISE_WORDS }
            .toSet()
        val actTokens = actClean.split(Regex("""[^\p{L}\p{N}]+"""))
            .filter { it.length >= 3 && it !in MEDIA_TITLE_NOISE_WORDS }
            .toSet()
        if (candTokens.size < 2 || actTokens.size < 2) return false
        val overlap = candTokens.count { it in actTokens }
        val minSize = minOf(candTokens.size, actTokens.size)
        return overlap >= 2 && overlap.toDouble() / minSize.toDouble() >= 0.75
    }

    /**
     * Formats ISO-8601 timestamps (e.g. "2025-01-21T05:04" or "2025-01-21T05:04:00Z")
     * into readable dates ("21 Jan 2025") so raw ISO strings never leak onto UI cards.
     */
    fun formatDisplayDate(raw: String): String {
        val s = raw.trim()
        if (s.isBlank()) return ""
        val isoMatch = Regex("""^(\d{4})-(\d{2})-(\d{2})(?:[T\s].*)?$""").find(s) ?: return s.take(24)
        val year = isoMatch.groupValues[1]
        val monthIdx = isoMatch.groupValues[2].toIntOrNull() ?: return s.take(10)
        val day = isoMatch.groupValues[3].toIntOrNull() ?: return s.take(10)
        val months = arrayOf("", "Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec")
        return if (monthIdx in 1..12 && day in 1..31) "$day ${months[monthIdx]} $year" else s.take(10)
    }

    /**
     * Cleans news/web card snippets by replacing raw pipe delimiters and dropping snippets
     * that merely repeat the headline verbatim.
     */
    fun cleanCardSnippet(rawSnippet: String, headline: String, maxChars: Int = 140): String {
        var s = rawSnippet
            .replace(Regex("""\s*\|\s*"""), " · ")
            .replace(Regex("""\s+"""), " ")
            .trim(' ', '·', '|', '-', '–', '—')
        if (s.isBlank()) return ""
        val headNorm = headline.lowercase(Locale.ROOT).replace(Regex("""[^\p{L}\p{N}]+"""), " ").trim()
        val snipNorm = s.lowercase(Locale.ROOT).replace(Regex("""[^\p{L}\p{N}]+"""), " ").trim()
        if (headNorm.length >= 16) {
            val headPrefix = headNorm.take(minOf(headNorm.length, 48))
            if (snipNorm.startsWith(headPrefix) && snipNorm.length <= headNorm.length + 28) {
                return ""
            }
            val headTokens = headNorm.split(" ").filter { it.length >= 4 }.toSet()
            val snipTokens = snipNorm.split(" ").filter { it.length >= 4 }.toSet()
            if (headTokens.size >= 3 && snipTokens.isNotEmpty()) {
                val overlap = snipTokens.count { it in headTokens }.toDouble() / snipTokens.size.toDouble()
                if (overlap >= 0.85) return ""
            }
        }
        return if (s.length <= maxChars) s else truncateAtWord(s, maxChars)
    }

    /**
     * Detects bare subjectless questions (e.g. "What happened", "Explain", "Context?",
     * "Is this true?") that refer to the currently open social post, video, or article.
     */
    fun isBareDeicticPageQuestion(query: String): Boolean {
        val clean = query.trim().lowercase(Locale.ROOT)
            .replace(Regex("""[^\p{L}\p{N}'’\s]+"""), " ")
            .replace(Regex("""\s+"""), " ")
            .trim()
        if (clean.isBlank()) return false
        val words = clean.split(" ")
        if (words.size > 5) return false
        val bareRx = Regex(
            """^(?:what\s+happened(?:\s+here)?|what(?:'s|\s+is)\s+going\s+on|what(?:'s|\s+is)\s+this|what\s+does\s+this\s+mean|explain(?:\s+this|\s+please)?|context|summary|summarize|summarise|tl\s*dr|why|how|is\s+(?:this|it)\s+(?:true|real|fake|legit|accurate)|real\s+or\s+fake|fact\s*check(?:\s+this)?|verify(?:\s+this)?|check\s+(?:this|it)(?:\s+post)?|who\s+is\s+(?:this|he|she)|source)$"""
        )
        return bareRx.matches(clean)
    }

    /**
     * Detects follow-up questions that explicitly reference the open thread's replies/comments/options
     * (e.g. "Which option do most replies recommend and why?") so they stay anchored to the active
     * Reddit/X/forum page instead of drifting off to unrelated web search results.
     */
    fun isThreadReplyReferenceQuestion(query: String): Boolean {
        val clean = query.trim().lowercase(Locale.ROOT)
        if (clean.isBlank()) return false
        val externalPivot = Regex("""\b(?:compare|vs\.?|versus|latest\s+news|today'?s|official\s+statement|stock\s+price)\b""").containsMatchIn(clean)
        if (externalPivot) return false
        return Regex(
            """\b(?:(?:most|top|other|the|these|those)\s+(?:replies|comments?|commenters?|users?|people\s+here|posters?|responses?)|in\s+(?:the|this)\s+(?:thread|comments?|replies|discussion)|which\s+option\s+do\s+(?:most\s+)?(?:replies|comments?|people|users?))\b"""
        ).containsMatchIn(clean)
    }

    /**
     * Builds a targeted live score/result search query when a follow-up asks for
     * a match result, final score, or goalscorers referencing a matchup in the prior turn.
     */
    fun buildSportsScoreFollowUpQuery(userQuery: String, lastAssistantReply: String): String {
        val qLow = userQuery.trim().lowercase(Locale.ROOT)
        val asksScore = Regex(
            """\b(?:match\s+result|final\s+score|what(?:'s|\s+is|\s+was)\s+the\s+(?:final\s+)?score|scoreline|who\s+won|goal\s*scorers?|scorers?)\b"""
        ).containsMatchIn(qLow)
        if (!asksScore || lastAssistantReply.isBlank()) return ""
        val reply = lastAssistantReply.replace(Regex("""\*+"""), "")
        val possessiveMatch = Regex(
            """\b([A-Z][A-Za-z]+(?:\s+[A-Z][A-Za-z]+)?)(?:'s|’s)\s+[^.\n'’]{0,48}?\bmatch\s+(?:against|vs\.?|versus)\s+([A-Z][A-Za-z]+(?:\s+[A-Z][A-Za-z]+)?)"""
        ).find(reply)
        val vsMatch = if (possessiveMatch == null) {
            Regex(
                """\b([A-Z][A-Za-z]+(?:\s+[A-Z][A-Za-z]+)?)\s+(?:vs\.?|versus|against)\s+([A-Z][A-Za-z]+(?:\s+[A-Z][A-Za-z]+)?)"""
            ).find(reply)
        } else null
        val match = possessiveMatch ?: vsMatch ?: return ""
        val teamA = match.groupValues[1].trim()
        val teamB = match.groupValues[2].trim()
        val badTeamWords = setOf("the", "this", "that", "their", "his", "her", "match", "game", "opponent", "report", "premier", "league")
        if (teamA.lowercase(Locale.ROOT) in badTeamWords || teamB.lowercase(Locale.ROOT) in badTeamWords) return ""
        val dateStr = Regex(
            """\b(?:January|February|March|April|May|June|July|August|September|October|November|December|Jan|Feb|Mar|Apr|Jun|Jul|Aug|Sep|Oct|Nov|Dec)\s+\d{1,2},?\s+20\d{2}\b"""
        ).find(reply)?.value.orEmpty()
        val scoreTerms = if (qLow.contains("scorer")) "score goalscorers result" else "final score result"
        return "$teamA vs $teamB $scoreTerms${if (dateStr.isNotBlank()) " $dateStr" else ""}".trim()
    }

    private val GENERIC_BOLD_LABELS = setOf(
        "main points", "overview", "backstory", "key highlights", "key context", "match summary",
        "bottom line", "missing detail", "missing details", "note", "summary", "verdict",
        "genre", "artist", "artists", "release date", "album", "director", "cast", "price",
        "rating", "ratings", "score", "result", "date", "opponent", "venue", "availability",
        "credits", "metadata", "visual style", "song background", "theme summary",
        "why this match", "media consensus", "key specifications", "flight history",
        "total launches", "successful flights", "failures", "reusability", "payload capacity",
        "engines", "stages", "launch vehicle type", "pros", "cons", "where"
    )

    private val METRIC_FOLLOWUP_SPECS: List<Pair<Regex, String>> = listOf(
        // Specific multi-word metrics must precede generic single-word ones (e.g. "stock price" before "price").
        Regex("""\b(?:stock\s+price|share\s+price|market\s+cap)\b""") to "stock price",
        Regex("""\b(?:box\s+office|worldwide\s+gross|total\s+collection|gross\s+collection)\b""") to "box office collection",
        Regex("""\b(?:where\s+(?:to|can\s+i)\s+watch|streaming|ott\s+release|which\s+platform)\b""") to "where to watch streaming",
        Regex("""\b(?:release\s+date|launch\s+date|when\s+(?:does|did|is|was)\s+(?:it|this|that)\s+(?:come\s+out|release[d]?|launch(?:ed)?))\b""") to "release date",
        Regex("""\b(?:final\s+)?(?:price|cost|mrp)\b|\bhow\s+much\s+(?:is|does|did|was)\s+(?:it|this|that)\b""") to "price",
        Regex("""\b(?:ratings?|imdb|rotten\s+tomatoes|review\s+score|metacritic)\b""") to "rating reviews",
        Regex("""\b(?:who\s+directed|director)\b""") to "director",
        Regex("""\b(?:cast|who\s+stars|starring)\b""") to "cast",
        Regex("""\b(?:net\s+worth)\b""") to "net worth",
        Regex("""\b(?:battery\s+(?:capacity|life|size)|mah)\b""") to "battery capacity specs",
        Regex("""\b(?:camera\s+specs?|camera)\b""") to "camera specs",
        Regex("""\b(?:chip(?:set)?|processor|soc)\b""") to "processor chip specs",
        Regex("""\b(?:ceo|founder)\b""") to "CEO founder",
        Regex("""\b(?:population)\b""") to "population",
        Regex("""\b(?:capital)\b""") to "capital",
        Regex("""\b(?:calories|nutrition)\b""") to "calories nutrition"
    )

    /**
     * Universal follow-up query builder: handles sports match scores/results AND short
     * subjectless fact follow-ups (price, release date, rating, box office, streaming,
     * cast, director, specs, stock price, net worth, CEO, population, etc.) by carrying
     * the focal entity from the previous assistant reply into live search.
     */
    fun buildEntityMetricFollowUpQuery(userQuery: String, lastAssistantReply: String): String {
        if (userQuery.isBlank() || lastAssistantReply.isBlank()) return ""
        val scoreQ = buildSportsScoreFollowUpQuery(userQuery, lastAssistantReply)
        if (scoreQ.isNotBlank()) return scoreQ

        val cleanQ = userQuery.trim()
        val words = cleanQ.split(Regex("""\s+""")).filter { it.isNotBlank() }
        if (words.size > 7) return ""
        // Skip if the user already supplied an explicit named entity (capitalized/camelCase brand token after word 1)
        val hasExplicitEntity = words.drop(1).any { raw ->
            val t = raw.replace(Regex("""[^\p{L}\p{N}]"""), "")
            t.length >= 2 && t.any { it.isUpperCase() } && t.lowercase(Locale.ROOT) !in setOf(
                "i", "imdb", "ott", "ceo", "tv", "usd", "inr", "eur", "gbp", "mah", "ram", "gpu", "cpu", "soc"
            )
        }
        if (hasExplicitEntity) return ""

        val qLow = cleanQ.lowercase(Locale.ROOT)
        val metric = METRIC_FOLLOWUP_SPECS.firstOrNull { (rx, _) -> rx.containsMatchIn(qLow) }?.second ?: return ""

        // Extract focal entity: (1) first non-generic **Bold** span (allow colons inside titles like "Dune: Part Three", reject trailing ":"), (2) short quoted title, (3) proper-noun phrase in sentence 1
        val boldEntity = Regex("""\*\*([^*\n]{2,48}?)\*\*""").findAll(lastAssistantReply)
            .map { it.groupValues[1].trim() }
            .filterNot { it.endsWith(":") || it.endsWith("?") }
            .map { it.trim(' ', '.', ',', ':', ';', '-', '–', '—', '"', '“', '”') }
            .firstOrNull { cand ->
                val low = cand.lowercase(Locale.ROOT)
                cand.length >= 2 &&
                    low !in GENERIC_BOLD_LABELS &&
                    cand.split(Regex("""\s+""")).size <= 5 &&
                    !Regex("""^(?:confirmed|partially|unverified|refuted|note|tip)\b""", RegexOption.IGNORE_CASE).containsMatchIn(cand)
            }
        val quotedEntity = if (boldEntity.isNullOrBlank()) {
            Regex("""["“]([^"”\n]{2,42})["”]""").findAll(lastAssistantReply.take(400))
                .map { it.groupValues[1].trim(' ', '.', ',', ';', ':') }
                .firstOrNull { cand ->
                    val tokCount = cand.split(Regex("""\s+""")).size
                    tokCount in 1..5 && cand.any { it.isLetter() }
                }
        } else null
        val firstSentence = lastAssistantReply.lineSequence()
            .map { it.trim() }
            .firstOrNull { it.length >= 12 && !it.startsWith("#") && !it.startsWith(">") }
            .orEmpty()
            .replace(Regex("""\*+"""), "")
            .substringBefore(". ")
        val properEntity = if (boldEntity.isNullOrBlank() && quotedEntity.isNullOrBlank()) {
            Regex("""\b([A-Z][A-Za-z0-9'’.-]+(?:\s+[A-Z0-9][A-Za-z0-9'’.-]*){1,3})\b""")
                .findAll(firstSentence)
                .map { it.groupValues[1].trim(' ', '.', ',', ':', ';') }
                .firstOrNull { cand ->
                    val firstWordLow = cand.substringBefore(" ").lowercase(Locale.ROOT)
                    firstWordLow !in setOf("the", "this", "that", "these", "those", "according", "while", "however", "despite", "outlets", "based") &&
                        cand.lowercase(Locale.ROOT) !in GENERIC_BOLD_LABELS
                }
        } else null

        val entity = (boldEntity ?: quotedEntity ?: properEntity)?.trim().orEmpty()
        if (entity.length < 2) return ""
        return "$entity $metric".take(120)
    }

    /**
     * Detects captionless video pages or thin/boilerplate webpages where a general summary
     * request ("Summarize this video", "Summarize the main points", "TL;DR") would otherwise
     * stall on hashtags, crew lists, streaming links, or a 1-line stub instead of web context.
     */
    fun shouldAugmentThinPageSummary(
        pageHost: String,
        pageText: String,
        hasTranscript: Boolean,
        userQuery: String
    ): Boolean {
        val qLow = userQuery.trim().lowercase(Locale.ROOT)
        if (qLow.isBlank()) return false
        val isExplicitPageRestricted = Regex(
            """\b(?:only\s+(?:from\s+)?(?:this|the)\s+(?:page|description|article|post)|from\s+(?:this|the)\s+description|read\s+the\s+description|timestamps?|chapters?|key\s+moments?|outline|exact\s+quotes?|verbatim|transcript)\b"""
        ).containsMatchIn(qLow)
        if (isExplicitPageRestricted) return false
        val isSummaryRequest = Regex(
            """\b(?:summar(?:y|ise|ize)|main\s+points?|key\s+takeaways?|tl;?\s*dr|overview|what\s+is\s+(?:this|it)\s+about|about\s+this\s+(?:video|song|track|page|article)|brief\s+on\s+this)\b"""
        ).containsMatchIn(qLow)
        if (!isSummaryRequest) return false

        val hostLow = pageHost.lowercase(Locale.ROOT).removePrefix("www.")
        val isVideoHost = hostLow.contains("youtube.com") || hostLow.contains("youtu.be") ||
            hostLow.contains("vimeo.com") || hostLow.contains("dailymotion.com") || hostLow.contains("twitch.tv")
        if (isVideoHost && hasTranscript) return false

        val boilerplateLineRx = Regex(
            """^(?:video\s+title|channel|playback\s+position|captiontrackurl|description|top\s+comments|lyrics?\s+by|directed\s+by|director|executive\s+producers?|producers?|cinematographer|editor|colorist|vfx|production\s+company|written\s+by|music\s+video\s+by|listen|stream|download|follow|subscribe|connect\s+with|official\s+website|instagram|facebook|twitter|tiktok|snapchat|spotify|apple\s+music|amazon\s+music|deezer|soundcloud|audiomack|itunes|youtube\s+music)\b""",
            RegexOption.IGNORE_CASE
        )
        val proseChars = pageText.lines()
            .map { it.trim() }
            .filter { line ->
                line.length >= 28 &&
                    !line.startsWith("#") &&
                    !line.startsWith("http://", ignoreCase = true) &&
                    !line.startsWith("https://", ignoreCase = true) &&
                    !boilerplateLineRx.containsMatchIn(line) &&
                    !line.contains("http://", ignoreCase = true) &&
                    !line.contains("https://", ignoreCase = true)
            }
            .sumOf { it.length }
        return if (isVideoHost) proseChars < 600 else proseChars < 240
    }

    /**
     * Cleans short card subtitles by removing duplicate leading years and dangling
     * mid-word/ellipsis fragments (e.g. "speculative...").
     */
    fun cleanCardSubtitle(raw: String, yearTag: String = ""): String {
        var s = raw.trim()
        if (s.isBlank()) return ""
        s = s.replace(Regex("""^\d{4}(?:[–-](?:\d{4}|present))?\s+""", RegexOption.IGNORE_CASE), "")
        if (yearTag.isNotBlank()) {
            val escYr = Regex.escape(yearTag.trim())
            s = s.replace(Regex("""^$escYr\s*[·\-–—:]?\s*"""), "")
                .replace(Regex("""\s*\($escYr\)\s*$"""), "")
        }
        // Drop dangling ellipsis fragments that end on a single incomplete word/modifier
        if (s.endsWith("...") || s.endsWith("…")) {
            val noDots = s.removeSuffix("...").removeSuffix("…").trimEnd(',', ';', ':', '-', '–', '—', ' ')
            val wordCount = noDots.split(Regex("""\s+""")).count { it.isNotBlank() }
            if (wordCount <= 2) return ""
            s = noDots.substringBeforeLast(" ").trimEnd(',', ';', ':', '-', '–', '—', ' ')
        }
        return s.replace(Regex("""\s{2,}"""), " ").trim(' ', '·', '-', '–', '—', ',', ';')
    }

    fun formatInlinePublisherLabel(fullPub: String): String {
        if (fullPub.isBlank()) return "Src"
        if (fullPub.length <= 18) return fullPub
        val expanded = if (!fullPub.contains(" ") && !fullPub.contains("-")) {
            humanizeDomainSlug(fullPub)
        } else fullPub
        val noLeadingThe = expanded.replace(Regex("""^The\s+""", RegexOption.IGNORE_CASE), "").trim()
        if (noLeadingThe.length in 2..18) return noLeadingThe
        val words = noLeadingThe.split(" ", "-").filter { it.isNotBlank() }
        if (words.size >= 2) {
            val packed = StringBuilder()
            for (w in words) {
                val candLen = if (packed.isEmpty()) w.length else packed.length + 1 + w.length
                if (candLen <= 18) {
                    if (packed.isNotEmpty()) packed.append(' ')
                    packed.append(w)
                } else break
            }
            if (packed.length >= 2) return packed.toString()
        }
        val firstWord = words.firstOrNull() ?: expanded
        return if (firstWord.length in 2..16) firstWord else firstWord.take(14) + "…"
    }
}

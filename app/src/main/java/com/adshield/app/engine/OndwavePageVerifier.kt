package com.adshield.app.engine

import java.util.Locale

/**
 * Zero-token deterministic page verifier for Oryn AI's Summary & Verify tabs.
 *
 * Works immediately on any webpage (any language) using the extracted article text,
 * URL/host hygiene, live FokkSearchAggregator corroboration snippets, and AI-cadence
 * markers — zero LLM API tokens required. Optional single-shot LLM synthesis can
 * layer richer prose on top without ever blocking verification, sources, or media.
 */
object OndwavePageVerifier {

    enum class VerdictTone { GOOD, NEUTRAL, CAUTION, RISK }
    enum class FlagSeverity { HIGH, MEDIUM, LOW }
    enum class ClaimStatus { SUPPORTED, PARTIAL, DISPUTED, UNVERIFIED }
    enum class VerificationMode(val label: String) {
        OFFICIAL_MEDIA("Official Media"),
        REFERENCE_DOC("Reference Source"),
        NEWS_REPORT("News & Reporting"),
        SOCIAL_PUBLIC_POST("Social / Public Post"),
        GENERAL_WEB("Web Page")
    }

    enum class SourceOriginClass(val label: String, val shortLabel: String) {
        OFFICIAL_WIRE("Official / Wire", "Official"),
        TRUSTED_NEWS("Trusted News", "News"),
        VERIFIED_SOCIAL("Official / Trusted Social", "Trusted Social"),
        INDEPENDENT_CREATOR("Independent Author", "Author"),
        REFERENCE_WIKI("Reference", "Ref"),
        OPINION_BLOG("Opinion / Blog", "Opinion"),
        GENERAL_SOCIAL("Social / Unverified", "Social"),
        UNKNOWN_WEB("Independent Web", "Web")
    }

    data class VerificationFlag(
        val title: String,
        val detail: String,
        val severity: FlagSeverity
    )

    data class ClaimCheck(
        val claimText: String,
        val status: ClaimStatus,
        val matchedPublisher: String,
        val matchedUrl: String,
        val reason: String,
        val matchedDate: String = "",
        val reliedSnippet: String = "",
        val matchedOrigin: SourceOriginClass = SourceOriginClass.UNKNOWN_WEB,
        val searchQuery: String = "",
        val supportingSourceCount: Int = 0
    )

    data class PageVerificationReport(
        val trustScore: Int,
        val verdict: String,
        val verdictTone: VerdictTone,
        val summaryLine: String,
        val independentSourceCount: Int,
        val reputableSourceCount: Int,
        val debunkHitCount: Int,
        val redFlags: List<VerificationFlag>,
        val checks: List<ClaimCheck>,
        val extractiveBullets: List<String>,
        val sourceTier: OndwaveIntelligenceSuite.SourceTier = OndwaveIntelligenceSuite.SourceTier.UNKNOWN_WEB,
        val citationChain: List<OndwaveIntelligenceSuite.CitationStep> = emptyList(),
        val recycledWarning: OndwaveIntelligenceSuite.RecycledWarning? = null,
        val ownOrigin: SourceOriginClass = SourceOriginClass.UNKNOWN_WEB,
        val trustedSocialCount: Int = 0,
        val mode: VerificationMode = VerificationMode.GENERAL_WEB,
        val originByHost: Map<String, SourceOriginClass> = emptyMap(),
        val verifiedClaimCount: Int = 0,
        val partialClaimCount: Int = 0,
        val disputedClaimCount: Int = 0
    )

    private val SUSPICIOUS_TLDS = setOf(
        "zip", "xyz", "top", "click", "loan", "buzz", "gq", "tk", "ml", "cf", "monster", "rest", "icu"
    )

    private val DEBUNK_PATTERNS = Regex(
        """\b(?:hoax|debunk(?:ed|s|ing)?|fact[\s-]?check\s*:\s*(?:false|mostly false|misleading|fake)|fabricated|misleading\s+claim|altered\s+(?:video|photo|image)|manipulated\s+(?:video|photo|image)|deepfake|satire|parody|not\s+true|no\s+evidence\s+that|falsely\s+claim(?:s|ed|ing)?|fake\s+news|scam\s+alert)\b""",
        RegexOption.IGNORE_CASE
    )

    private val CLICKBAIT_PATTERNS = Regex(
        """\b(?:you won'?t believe|shocking truth|doctors hate|one weird trick|what happens next will|share before (?:it'?s )?deleted|they don'?t want you to know|100%\s+guaranteed|mind[- ]blowing secret|miracle cure|secret they hid)\b""",
        RegexOption.IGNORE_CASE
    )

    private val SCAM_PRESSURE_PATTERNS = Regex(
        """\b(?:act immediately|urgent\s+action\s+required|claim your free|verify your (?:bank|account|wallet)|send\s+(?:btc|crypto|usdt|eth)|double your money|guaranteed\s+returns?|limited\s+slots?\s+left)\b""",
        RegexOption.IGNORE_CASE
    )

    private val FACT_CHECK_DOMAINS = setOf(
        "snopes.com", "politifact.com", "factcheck.org", "altnews.in", "boomlive.in",
        "fullfact.org", "afp.com", "reuters.com", "apnews.com", "bbc.com", "bbc.co.uk"
    )

    private val STOP_WORDS = setOf(
        "the", "and", "for", "that", "this", "with", "from", "have", "has", "had",
        "were", "was", "are", "but", "not", "you", "your", "their", "they", "about",
        "into", "over", "after", "before", "when", "where", "which", "while", "what",
        "will", "would", "could", "should", "been", "being", "also", "more", "most",
        "some", "than", "then", "them", "only", "said", "says", "just", "like", "very",
        "much", "many", "such", "here", "there", "these", "those", "because", "through"
    )

    fun resolveSourceHost(host: String, url: String): String {
        val h = normalizeHost(host)
        return if ('.' in h) h else normalizeHost(url)
    }

    private fun normalizeHost(raw: String): String =
        raw.trim().lowercase(Locale.ROOT)
            .removePrefix("http://")
            .removePrefix("https://")
            .substringBefore('/')
            .substringBefore('?')
            .removePrefix("www.")
            .removePrefix("m.")

    private val ACTION_SYNONYM_MAP = mapOf(
        "slashed" to "reduce", "cut" to "reduce", "cuts" to "reduce", "reduced" to "reduce", "reduces" to "reduce", "trimmed" to "reduce", "lowered" to "reduce", "drops" to "reduce", "dropped" to "reduce",
        "unveiled" to "launch", "launched" to "launch", "launches" to "launch", "introduced" to "launch", "released" to "launch", "releases" to "launch", "debuted" to "launch", "rolled" to "launch",
        "confirmed" to "confirm", "confirms" to "confirm", "verified" to "confirm", "announced" to "confirm", "announces" to "confirm", "disclosed" to "confirm", "revealed" to "confirm",
        "denied" to "deny", "denies" to "deny", "rejected" to "deny", "rejects" to "deny", "dismissed" to "deny", "refuted" to "deny",
        "died" to "die", "dies" to "die", "passed" to "die", "killed" to "die",
        "banned" to "restrict", "bans" to "restrict", "blocked" to "restrict", "blocks" to "restrict", "barred" to "restrict", "restricted" to "restrict",
        "signed" to "agree", "agreed" to "agree", "joined" to "agree", "partnered" to "agree",
        "surged" to "rise", "soared" to "rise", "jumped" to "rise", "rose" to "rise", "spiked" to "rise", "increased" to "rise",
        "fell" to "fall", "plunged" to "fall", "tumbled" to "fall", "declined" to "fall", "slumped" to "fall"
    )

    private fun contentTokens(text: String): Set<String> =
        Regex("""[\p{L}\p{N}]+(?:[.,'][\p{N}]+)?""")
            .findAll(text.lowercase(Locale.ROOT))
            .map { it.value.trim('\'', '.', ',') }
            .filter { tok ->
                val isCjkOrHangul = tok.any { ch ->
                    ch.code in 0x3040..0x30FF || ch.code in 0x4E00..0x9FFF || ch.code in 0xAC00..0xD7AF
                }
                (tok.length >= 3 && tok !in STOP_WORDS) ||
                    (isCjkOrHangul && tok.length >= 2) ||
                    tok.any(Char::isDigit)
            }
            .flatMap { tok ->
                val syn = ACTION_SYNONYM_MAP[tok]
                if (syn != null) sequenceOf(tok, syn) else sequenceOf(tok)
            }
            .toSet()

    private fun numericTokens(text: String): Set<String> {
        val normalizedText = text
            .replace(Regex("""(\d)\s+percent\b""", RegexOption.IGNORE_CASE), "$1%")
            .replace(Regex("""(\d)\s*(?:billion|bn)\b""", RegexOption.IGNORE_CASE), "$1bn")
            .replace(Regex("""(\d)\s*(?:million|mn)\b""", RegexOption.IGNORE_CASE), "$1m")
        val out = mutableSetOf<String>()
        Regex("""\d+(?:[.,]\d+)?(?:%|bn|m|k)?""")
            .findAll(normalizedText.lowercase(Locale.ROOT))
            .forEach { m ->
                val raw = m.value.replace(",", "")
                out.add(raw)
                // Also match bare core digits when units differ (e.g. "$2bn" vs "2bn")
                raw.trimEnd('%', 'b', 'n', 'm', 'k').takeIf { it.any(Char::isDigit) && it.length >= 2 }?.let { out.add(it) }
            }
        return out
    }

    private val SECTION_CUTOFF_REGEX = Regex(
        """(?:##\s*(?:conversation|comments|replies|related\s+articles?|more\s+from|read\s+next|most\s+read|trending\s+now)|\n\s*(?:conversation|top comments|replies|unverified user replies|related\s+articles?|related\s+stories|recommended\s+for\s+you|more\s+from\b[^\n]{0,40}|read\s+next|most\s+read|trending\s+now|sign\s+up\s+for\s+(?:our\s+)?newsletter)\s*:?\s*\n|\bview\s+quotes\b|\brelevant\s+view\b|\bshow\s+(?:more\s+)?replies\b|\bread\s+more\s+comments\b|\b\d{1,2}:\d{2}\s*(?:AM|PM)\s*[·•]\s*[A-Za-z]{3}\s+\d{1,2},\s*\d{4}\b|\b\d+(?:\.\d+)?[KMB]?\s+Views\b|\bterms\s+of\s+service\b|\bprivacy\s+policy\b|\bcookie\s+policy\b|\ball\s+rights\s+reserved\b)""",
        RegexOption.IGNORE_CASE
    )

    private val UI_NOISE_CLAIM_REGEX = Regex(
        """(?:\bplayback\s+position\b|\bseek\s+slider\b|\bsubscribe\s+(?:for|and\s+hit)\b|\bsign\s+in\s+to\b|\bwatch\s+later\b|\bturn\s+on\s+notifications\b|\bclick\s+the\s+bell\b|\bvideo\s+title\s*:|\bcaptiontrackurl\s*:|\bchannel\s*:|\[\d{1,2}:\d{2}\]|\bt\.co/\w+|\bad\s+from\s+|\bsponsored\s+by\b|\bpromoted\s+by\b|\buse\s+(?:my\s+)?(?:promo\s+)?code\b|\blink\s+in\s+(?:the\s+)?(?:description|bio)\b|\bcheck\s+out\s+my\s+(?:merch|patreon|store|channel)\b|\b\d+(?:\.\d+)?[kKmMbB]?\s+views\b|@\w+\s+\d+[hmdw]\b|\balt\s+\d{1,2}:\d{2}|\btitles?\s+are\s+generated\s+by\s+ai\b|\bcopyright\s+disclaimer\b|\bsection\s+107\b|\bcopyright\s+act\b|\bfair\s+use\s+is\s+a\s+use\s+permitted\b|\btips\s+the\s+balance\s+in\s+favor\s+of\s+fair\s+use\b|\bno\s+copyright\s+infringement\s+intended\b|\ball\s+rights\s+belong\s+to\s+their\s+respective\s+owners\b|\bfor\s+entertainment\s+purposes\s+only\b|\beducation\s+only,?\s*not\s+(?:medical|financial|legal)\s+advice\b)""",
        RegexOption.IGNORE_CASE
    )

    private val PICTOGRAPH_NOISE_RX = Regex("""[\u2600-\u27BF\u2B00-\u2BFF\u2300-\u23FF\u200B-\u200D\uFE00-\uFE0F\uD83C-\uDBFF\uDC00-\uDFFF]+""")

    private val INLINE_CHECKMARK_RX = Regex("""[✓✔☑✅]""")

    private val TIMESTAMP_TOKEN_RX = Regex("""\b\d{1,2}:\d{2}(?::\d{2})?\b""")

    private val JOURNAL_CITATION_RX = Regex("""\b\d{1,4}\(\d{1,3}\)\s*:\s*\d{1,5}(?:\s*[-–—]\s*\d{1,5})?\b|\bdoi\s*:\s*10\.|\bisbn\b|\bissn\b""", RegexOption.IGNORE_CASE)

    private val SERP_AI_CHROME_RX = Regex(
        """(?:^\s*search\s+results\s*#+\s*ai\s+mode\s+conversation\s*#*\s*(?:ai\s+mode\s+reply\s+for\s+[^\-–—\n]{2,90}[\-–—]\s*)?|\[\s*TABLE\s*\]\s*)""",
        RegexOption.IGNORE_CASE
    )

    private val INLINE_CITATION_BADGE_RX = Regex(
        """\b[A-Z][A-Za-z0-9&]{1,24}\s+\+\d{1,2}\s*(?:[-–—:]\s*|$)"""
    )

    private val LEADING_A11Y_NOISE_REGEX = Regex(
        """^(?:\s*#{1,3}\s*(?:to view keyboard shortcuts[^#\n]*|post|home|explore|navigation|search\s+results|ai\s+mode\s+conversation|ai\s+mode\s+reply[^\n]*)\s*)+""",
        RegexOption.IGNORE_CASE
    )

    private fun stripInlineUiArtifacts(s: String, stripPictographs: Boolean = true): String = s
        .replace(SERP_AI_CHROME_RX, "")
        .replace(INLINE_CITATION_BADGE_RX, "")
        .replace(Regex("""\btitles?\s+are\s+generated\s+by\s+ai(?:\s+from\s+\w+)?\b""", RegexOption.IGNORE_CASE), "")
        .let { if (stripPictographs) it.replace(PICTOGRAPH_NOISE_RX, " ") else it }
        .replace(Regex("""\s*\|\s*\|\s*"""), " · ")
        .replace(Regex("""\s+"""), " ")
        .trim()
        .trimStart('|', '-', '–', '—', ' ')

    private fun stripPeripheralSections(text: String, keepPictographs: Boolean = false): String {
        val trimmedHead = text
            .replace(LEADING_A11Y_NOISE_REGEX, "")
            .replace(Regex("""(?im)^(?:captiontrackurl|playback\s+position|video\s+title|channel|author|account|account\s+type\s+signal|has\s+embedded\s+media|posted|post\s+url|audio\s*/\s*track|visual\s+description|media\s+label|creator|link\s+card)\s*:[^\n]*$"""), "")
            .replace(Regex("""(?im)^(?:description|auto-captions\s*/\s*transcript\s*\(youtube\)|author\s+thread\s+continuation[^:\n]*)\s*:\s*$"""), "")
            .replace(Regex("""(?is)\n\s*(?:top\s+comments|unverified\s+user\s+replies[^\n]*)\s*:.*$"""), "")
            .replace(Regex("""\bview\s+keyboard\s+shortcuts\b""", RegexOption.IGNORE_CASE), "")
            .replace(Regex("""\bpress\s+question\s+mark\b""", RegexOption.IGNORE_CASE), "")
            .replace(Regex("""\s*#{1,3}\s*Post\s*#\s*[^:\n]{2,60}:\s*["“]?""", RegexOption.IGNORE_CASE), "")
            .replace(Regex("""^\s*#*\s*[^:\n]{2,42}\s+on\s+(?:X|Twitter|Threads|Reddit)\s*:\s*["“]?\s*(?:\|\s*)?""", RegexOption.IGNORE_CASE), "")
            .replace(Regex("""^\s*#+\s*"""), "")
            .replace(Regex("""^\s*\|\s*"""), "")
            .trim()
        val m = SECTION_CUTOFF_REGEX.find(trimmedHead)
        val cut = if (m != null && m.range.first > 40) trimmedHead.substring(0, m.range.first) else trimmedHead
        return stripInlineUiArtifacts(cut, stripPictographs = !keepPictographs)
    }

    private fun isNoisyClaimSentence(s: String): Boolean {
        if (UI_NOISE_CLAIM_REGEX.containsMatchIn(s)) return true
        // Skip promotional/product checklists (e.g. "✓ Item 1 ✓ Item 2 ...")
        if (INLINE_CHECKMARK_RX.findAll(s).count() >= 2) return true
        // Skip video chapter/timestamp indexes (e.g. "0:00 Intro 0:17 Topic ...")
        if (TIMESTAMP_TOKEN_RX.findAll(s).count() >= 2) return true
        // Skip bare bibliographic journal volume/issue/page citations
        if (s.length < 110 && JOURNAL_CITATION_RX.containsMatchIn(s)) return true
        // Skip raw markdown pipe tables inside claims/takeaways (e.g. "Col1 | Val1 | | Col2 | Val2")
        if (s.count { it == '|' } >= 3) return true
        val hashtags = Regex("""#\w+""").findAll(s).count()
        if (hashtags >= 2 && s.length < 140) return true
        val words = s.split(Regex("""\s+"""))
        if (words.size >= 4 && words.count { it.startsWith("#") } * 2 >= words.size) return true
        return false
    }

    private val SOCIAL_ORIGIN_HOSTS = setOf(
        "x.com", "twitter.com", "reddit.com", "youtube.com", "youtu.be",
        "instagram.com", "tiktok.com", "threads.net", "threads.com",
        "facebook.com", "fb.com", "bsky.app", "linkedin.com", "mastodon.social", "t.me"
    )

    private val REPOST_AGGREGATOR_RX = Regex(
        """(?:\[\s*@\w+\s*\]|\bvia\s+@\w+|\bh/t\s+@\w+|\bper\s+@\w+|\bbreaking\s*[:|]|\bjust\s+in\s*[:|]|\brumou?r\b|\bexclusive\s*[:|])""",
        RegexOption.IGNORE_CASE
    )

    private fun extractSocialHandle(url: String): String =
        Regex("""^https?://(?:www\.|mobile\.)?(?:x|twitter|threads|instagram|tiktok)\.com/@?([A-Za-z0-9_.-]{2,30})(?:/|$|\?)""", RegexOption.IGNORE_CASE)
            .find(url)?.groupValues?.getOrNull(1).orEmpty()
            .removePrefix("@")
            .lowercase(Locale.ROOT)
            .takeIf { it !in setOf("home", "explore", "search", "i", "intent", "share", "watch") }
            .orEmpty()

    private val REFERENCE_WIKI_HOSTS = setOf(
        "wikipedia.org", "wikidata.org", "wikimedia.org", "britannica.com"
    )

    private val LEADING_HYPE_PREFIX_RX = Regex(
        """^(?:(?:["“”'\s|•\-–—\p{So}\uFE0F]{0,24}?(?:(?:major|huge|massive|urgent)\s+)?(?:new|breaking|just\s+in|exclusive|update|confirmed|official|developing)\s*[:|•\-–—]\s*)+[\s\p{So}\uFE0F]*|[\s\p{So}\uFE0F]+)""",
        RegexOption.IGNORE_CASE
    )

    private val SOCIAL_AUTHOR_ONLY_TITLE_RX = Regex(
        """^\s*(?:\(\d+\)\s*)?[^:]{2,45}(?:\s*\(@[A-Za-z0-9_.-]+\))?\s+on\s+(?:X|Twitter|Threads|Reddit|Instagram|Facebook)\s*$""",
        RegexOption.IGNORE_CASE
    )

    private val SOCIAL_AUTHOR_CHROME_PREFIX_RX = Regex(
        """^\s*(?:\(\d+\)\s*)?[^:]{2,45}(?:\s*\(@[A-Za-z0-9_.-]+\))?\s+on\s+(?:X|Twitter|Threads|Reddit|Instagram|Facebook)\s*:\s*""",
        RegexOption.IGNORE_CASE
    )

    /**
     * Strips notification badges and social author-chrome wrappers. When a social page title is
     * author-only (e.g. "Author (@handle) on X" with no colon/content), derives a clean search
     * headline from the post's first substantive claim so live search never queries the author name.
     */
    fun deriveCleanSubjectTitle(rawTitle: String, bodyText: String, isSocialHost: Boolean): String {
        val stripped = rawTitle
            .replace(Regex("""^\(\d+\)\s*"""), "")
            .replace(SOCIAL_AUTHOR_CHROME_PREFIX_RX, "")
            .replace(Regex("""[\"'“”‘’]"""), "")
            .replace(Regex("""\s*[-|•]\s*(?:X|Twitter|Reddit|YouTube|Google Search|Bing|Threads|Instagram)$""", RegexOption.IGNORE_CASE), "")
            .replace(Regex("""\s+"""), " ")
            .trim()
        val isEmptyOrAuthorOnly = stripped.isBlank() ||
            stripped.equals("Post", ignoreCase = true) ||
            stripped.equals("X", ignoreCase = true) ||
            (isSocialHost && (SOCIAL_AUTHOR_ONLY_TITLE_RX.matches(rawTitle.trim()) || stripped.matches(Regex("""^@[A-Za-z0-9_.-]+$"""))))
        if (isEmptyOrAuthorOnly && bodyText.isNotBlank()) {
            val firstClaim = extractVerifiableClaims(title = "", bodyText = bodyText, maxClaims = 1).firstOrNull()
                ?: stripPeripheralSections(bodyText).replace(LEADING_HYPE_PREFIX_RX, "").trim().lineSequence().firstOrNull { it.trim().length >= 16 }.orEmpty()
            if (firstClaim.isNotBlank()) return firstClaim.take(120).trim()
        }
        return if (isEmptyOrAuthorOnly) "" else stripped
    }

    /** Returns true when a relative or parsed date stamp is clearly stale for fresh/breaking stories. */
    fun isStaleSourceTimestamp(raw: String, maxAgeDays: Int = 90): Boolean {
        val s = raw.trim().lowercase(Locale.ROOT)
        if (s.isBlank()) return false
        Regex("""(\d+)\s+years?\s+ago""").find(s)?.let { return true }
        Regex("""(\d+)\s+months?\s+ago""").find(s)?.let { m ->
            return (m.groupValues[1].toIntOrNull() ?: 0) * 30 >= maxAgeDays
        }
        val day = OndwaveIntelligenceSuite.parseDateToEpochDay(s) ?: return false
        val today = (System.currentTimeMillis() / 86_400_000L).toInt()
        return (today - day) > maxAgeDays
    }

    private val OFFICIAL_MEDIA_HOSTS = setOf(
        "imdb.com", "rottentomatoes.com", "metacritic.com", "themoviedb.org", "tvmaze.com",
        "music.apple.com", "podcasts.apple.com", "open.spotify.com", "deezer.com",
        "store.steampowered.com", "apps.apple.com", "play.google.com", "goodreads.com",
        "openlibrary.org", "netflix.com", "primevideo.com", "tv.apple.com", "disneyplus.com",
        "max.com", "hulu.com", "crunchyroll.com", "bandcamp.com", "soundcloud.com"
    )

    private val OFFICIAL_RELEASE_TITLE_RX = Regex(
        """\b(?:official\s+(?:music\s+)?video|official\s+audio|official\s+(?:teaser|final|launch|gameplay|theatrical)?\s*trailer|official\s+teaser|lyric(?:s)?\s+video|music\s+video|visualizer|provided\s+to\s+youtube|vevo|full\s+album|original\s+soundtrack|original\s+score|\bost\b)\b""",
        RegexOption.IGNORE_CASE
    )

    private val UNOFFICIAL_MEDIA_RX = Regex(
        """\b(?:fan[- ]made|concept\s+trailer|fake\s+trailer|parody|spoof|reaction|reacts\s+to|review|breakdown|ending\s+explained|leaked|leak\b|rumou?r)\b""",
        RegexOption.IGNORE_CASE
    )

    fun classifyVerificationMode(
        url: String,
        host: String,
        title: String,
        bodyText: String,
        ownOrigin: SourceOriginClass
    ): VerificationMode {
        val h = normalizeHost(host.ifBlank { url })
        val lowUrl = url.lowercase(Locale.ROOT)
        val headText = "$title\n${bodyText.take(650)}"
        val isMediaPlatform = OFFICIAL_MEDIA_HOSTS.any { h == it || h.endsWith(".$it") }
        val isYoutube = h == "youtube.com" || h.endsWith(".youtube.com") || h == "youtu.be"
        val isOfficialRelease = OFFICIAL_RELEASE_TITLE_RX.containsMatchIn(title) ||
            (isYoutube && Regex("""\bprovided\s+to\s+youtube\s+by\b|\bofficial\s+(?:music\s+video|audio|trailer|teaser)\b""", RegexOption.IGNORE_CASE).containsMatchIn(bodyText.take(500)))
        if ((isMediaPlatform || (isYoutube && isOfficialRelease)) && !UNOFFICIAL_MEDIA_RX.containsMatchIn(title)) {
            return VerificationMode.OFFICIAL_MEDIA
        }
        val isDocOrPaper = ownOrigin == SourceOriginClass.REFERENCE_WIKI ||
            h.endsWith(".gov") || h.endsWith(".edu") ||
            h == "arxiv.org" || h.endsWith(".arxiv.org") ||
            h == "github.com" || h.startsWith("docs.") || h.startsWith("developer.") ||
            h.contains("pubmed.") || h.contains("doi.org")
        if (isDocOrPaper || (ownOrigin == SourceOriginClass.OFFICIAL_WIRE && !SOCIAL_ORIGIN_HOSTS.any { h == it || h.endsWith(".$it") })) {
            return VerificationMode.REFERENCE_DOC
        }
        if (SOCIAL_ORIGIN_HOSTS.any { h == it || h.endsWith(".$it") }) {
            return VerificationMode.SOCIAL_PUBLIC_POST
        }
        if (ownOrigin == SourceOriginClass.TRUSTED_NEWS ||
            Regex("""/(?:news|article|story|stories|politics|business|sports?|world|tech|science|finance|economy)/\S""").containsMatchIn(lowUrl)
        ) {
            return VerificationMode.NEWS_REPORT
        }
        return VerificationMode.GENERAL_WEB
    }

    /** Filters external hits down to sources that genuinely discuss the page's core subject (excluding author-name and bare club/city collisions). */
    fun filterRelevantSources(
        sources: List<CorroboratedSource>,
        subjectTitle: String,
        bodyText: String,
        authorWordsToIgnore: Set<String> = emptySet(),
        requireAnchorEntity: Boolean = false
    ): List<CorroboratedSource> {
        if (sources.isEmpty()) return emptyList()
        val ignoreLow = authorWordsToIgnore.map { it.lowercase(Locale.ROOT) }.filter { it.length >= 3 }.toSet()
        val claimSample = extractVerifiableClaims(subjectTitle, bodyText, maxClaims = 2).joinToString(" ")
        val baseSample = "$subjectTitle $claimSample".trim()
            .ifBlank { stripPeripheralSections(bodyText).take(400) }
        val focalEntities = extractEntityLikeTokens(baseSample)
            .filter { it.length >= 4 && it !in ignoreLow && it !in STOP_WORDS }
            .toSet()
        val baseTokens = contentTokens(baseSample)
            .filter { it.length >= 4 && it !in ignoreLow && it !in STOP_WORDS }
            .toSet()
        if (baseTokens.isEmpty()) return sources
        val firstClaim = extractVerifiableClaims("", bodyText, maxClaims = 1).firstOrNull().orEmpty()
        val openingWords = firstClaim.split(Regex("""[\s,.;:!?()"'“”\-–—]+"""))
            .map { it.trim('\'', '.', ',', '"', '“', '”') }
            .filter { it.isNotBlank() }
        // Group the opening subject phrase (e.g. "Paris Saint-Germain") so matching only the club/city name never admits unrelated articles
        val openingSubjectTokens = mutableSetOf<String>()
        for (w in openingWords.take(5)) {
            if (w.length >= 3 && w.first().isUpperCase() && !w.all { it.isUpperCase() } && w.lowercase(Locale.ROOT) !in ignoreLow && w.lowercase(Locale.ROOT) !in STOP_WORDS) {
                openingSubjectTokens.add(w.lowercase(Locale.ROOT))
            } else if (openingSubjectTokens.isNotEmpty()) {
                break
            }
        }
        val primaryLeadEntity = openingWords
            .firstOrNull { w -> w.length >= 4 && w.first().isUpperCase() && !w.all { it.isUpperCase() } && w.lowercase(Locale.ROOT) !in ignoreLow && w.lowercase(Locale.ROOT) !in STOP_WORDS }
            ?.lowercase(Locale.ROOT).orEmpty()
        val nonSubjectTokens = (baseTokens - openingSubjectTokens)
        return sources.filter { src ->
            val srcHost = resolveSourceHost(src.domain, src.url)
            val isWikiRef = REFERENCE_WIKI_HOSTS.any { srcHost == it || srcHost.endsWith(".$it") }
            val titleTokens = contentTokens(subjectTitle).filter { it.length >= 4 && it !in ignoreLow }.toSet()
            val srcTitLow = src.title.lowercase(Locale.ROOT)
            val srcToks = contentTokens("${src.title} ${src.snippet}")
                .filter { it.length >= 4 && it !in ignoreLow }
                .toSet()
            // Drop third-party transcript mirrors echoing the exact active video/page title
            if (srcTitLow.contains("transcript") && titleTokens.size >= 3) {
                val titOverlap = titleTokens.intersect(contentTokens(src.title)).size.toFloat() / titleTokens.size.toFloat()
                if (titOverlap >= 0.55f) return@filter false
            }
            // Require stricter overlap for encyclopedia entries so generic side words never pull off-topic articles
            if (isWikiRef && titleTokens.isNotEmpty()) {
                val wikiTitHits = titleTokens.intersect(contentTokens(src.title)).size
                val wikiBodyHits = titleTokens.intersect(srcToks).size
                if (wikiTitHits == 0 && wikiBodyHits < 2) return@filter false
            }
            val hits = baseTokens.intersect(srcToks).size
            val entHits = focalEntities.intersect(srcToks).size
            val nonSubjHits = nonSubjectTokens.intersect(srcToks).size
            val hasPrimary = primaryLeadEntity.isNotBlank() && srcToks.contains(primaryLeadEntity)
            val requiredNonSubj = when {
                nonSubjectTokens.size >= 4 -> 2
                nonSubjectTokens.isNotEmpty() -> 1
                else -> 0
            }
            val onlyClubPrefixOverlap = openingSubjectTokens.size >= 2 && nonSubjectTokens.size >= 2 && nonSubjHits < requiredNonSubj
            if (onlyClubPrefixOverlap) return@filter false
            when {
                requireAnchorEntity && primaryLeadEntity.isNotBlank() ->
                    (hasPrimary && nonSubjHits >= requiredNonSubj) || (nonSubjHits >= 2 && hits >= 3)
                primaryLeadEntity.isNotBlank() ->
                    (hasPrimary && nonSubjHits >= requiredNonSubj) || (entHits >= 1 && hits >= 2 && nonSubjHits >= requiredNonSubj) || hits >= 4
                else -> hits >= 2 || (entHits >= 1 && hits >= 1)
            }
        }
    }

    private val RELATIVE_DATE_RX = Regex(
        """^(?:just\s+now|today|yesterday|\d{1,2}\s*(?:s|sec|secs|second|seconds|m|min|mins|minute|minutes|h|hr|hrs|hour|hours|d|day|days|w|wk|wks|week|weeks|mo|mon|month|months|y|yr|yrs|year|years)\s+ago)$""",
        RegexOption.IGNORE_CASE
    )

    fun formatCleanDate(raw: String, nowEpochDay: Int = (System.currentTimeMillis() / 86_400_000L).toInt()): String {
        val clean = raw.trim()
        if (clean.isBlank()) return ""
        if (RELATIVE_DATE_RX.matches(clean)) return clean
        val day = OndwaveIntelligenceSuite.parseDateToEpochDay(clean) ?: return ""
        val minEpochDay = 9131 // 1995-01-01
        if (day < minEpochDay || day > nowEpochDay + 1) return ""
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

    /**
     * Classifies ANY source (including social accounts) using structural and corroboration signals
     * only — zero hardcoded agency, club, or account-name lists that could be spoofed or go stale.
     * A social account is elevated to [SourceOriginClass.VERIFIED_SOCIAL] only when an independent
     * official/wire or trusted-news source explicitly links or cites it ([corroboratedByTrustedSource]).
     */
    fun classifySourceOrigin(
        url: String,
        host: String,
        snippet: String = "",
        author: String = "",
        corroboratedByTrustedSource: Boolean = false
    ): SourceOriginClass {
        val h = resolveSourceHost(host, url)
        if (h.isBlank()) return SourceOriginClass.UNKNOWN_WEB
        if (REFERENCE_WIKI_HOSTS.any { h == it || h.endsWith(".$it") }) {
            return SourceOriginClass.REFERENCE_WIKI
        }
        if (OndwaveOpenDataEngine.isSatireOrParodyHost(h) || OndwaveOpenDataEngine.isSatireOrParodyHost(url)) {
            return SourceOriginClass.OPINION_BLOG
        }
        val isSocial = SOCIAL_ORIGIN_HOSTS.any { h == it || h.endsWith(".$it") }
        if (!isSocial && OndwaveOpenDataEngine.isPrimaryWireHost(h)) {
            return SourceOriginClass.OFFICIAL_WIRE
        }
        if (isSocial) {
            val isRepostRelay = REPOST_AGGREGATOR_RX.containsMatchIn(snippet)
            val hasNamedAuthor = author.trim().split(Regex("""\s+""")).size in 2..3 &&
                author.all { it.isLetter() || it == ' ' || it == '-' || it == '\'' }
            return when {
                corroboratedByTrustedSource && !isRepostRelay -> SourceOriginClass.VERIFIED_SOCIAL
                !isRepostRelay && hasNamedAuthor -> SourceOriginClass.INDEPENDENT_CREATOR
                else -> SourceOriginClass.GENERAL_SOCIAL
            }
        }
        if (FokkSearchAggregator.isReputableDomain(h)) {
            return SourceOriginClass.TRUSTED_NEWS
        }
        val tier = OndwaveIntelligenceSuite.classifySourceTier(h, snippet)
        return when (tier) {
            OndwaveIntelligenceSuite.SourceTier.PRIMARY_OFFICIAL -> SourceOriginClass.OFFICIAL_WIRE
            OndwaveIntelligenceSuite.SourceTier.NEWSROOM -> SourceOriginClass.TRUSTED_NEWS
            OndwaveIntelligenceSuite.SourceTier.OPINION_BLOG -> SourceOriginClass.OPINION_BLOG
            OndwaveIntelligenceSuite.SourceTier.SOCIAL_AGGREGATOR -> SourceOriginClass.GENERAL_SOCIAL
            OndwaveIntelligenceSuite.SourceTier.UNKNOWN_WEB -> SourceOriginClass.UNKNOWN_WEB
        }
    }

    private fun extractSentences(text: String): List<String> {
        val raw = stripPeripheralSections(text, keepPictographs = true)
            .replace(Regex("""\s+"""), " ")
            .split(Regex("""(?<=[.!?])\s+|(?<=[।。！？])\s*"""))
        val splitClauses = mutableListOf<String>()
        raw.forEach { sent ->
            val trimmed = sent.trim()
            if (trimmed.length < 36) return@forEach
            val parts = if (trimmed.length > 120) {
                trimmed.split(Regex("""\s*[;—]\s*|\s*,\s+(?:while|whereas|and\s+(?=[\p{Lu}]))\s*"""))
                    .map { it.trim().trimEnd(',', ';') }
                    .filter { it.length >= 34 }
            } else emptyList()
            if (parts.size >= 2) splitClauses.addAll(parts) else splitClauses.add(trimmed)
        }
        return splitClauses
            .filterNot { isNoisyClaimSentence(it) }
            .map { rawClause ->
                var c = stripInlineUiArtifacts(rawClause)
                    .replace(LEADING_HYPE_PREFIX_RX, "")
                    .trim()
                    .trim('|', ' ')
                // Balance/strip stray unmatched opening or closing quote marks
                val qCount = c.count { it == '"' || it == '“' || it == '”' }
                if (qCount % 2 == 1) {
                    c = c.trim('"', '“', '”')
                    if (c.endsWith("\".") || c.endsWith("”.")) {
                        c = c.dropLast(2) + "."
                    }
                }
                c.replace(Regex("""\s+"""), " ").trim()
            }
            .filter { it.length in 36..260 && !isNoisyClaimSentence(it) }
            .distinct()
    }

    /**
     * Public claim extractor that splits compound news/social text into distinct verifiable
     * factual claims (never bare headlines or UI chrome) ready for independent per-claim search.
     */
    fun extractVerifiableClaims(title: String, bodyText: String, maxClaims: Int = 5): List<String> {
        val sentences = extractSentences(bodyText)
        val ranked = sentences
            .filterNot { it.endsWith("?") && !Regex("""\d""").containsMatchIn(it) }
            .sortedByDescending { scoreSentenceAsClaim(it) }
        val out = mutableListOf<String>()
        val outTokenSets = mutableListOf<Set<String>>()
        for (cand in ranked) {
            val toks = contentTokens(cand)
            if (toks.size < 3) continue
            val isDup = outTokenSets.any { prev ->
                val inter = prev.intersect(toks).size.toFloat()
                val union = prev.union(toks).size.coerceAtLeast(1).toFloat()
                (inter / union) >= 0.68f
            }
            if (!isDup) {
                out.add(cand)
                outTokenSets.add(toks)
                if (out.size >= maxClaims) break
            }
        }
        return out
    }

    /**
     * Builds a crisp standalone search query for ONE specific claim (proper nouns, numbers,
     * and high-signal verbs/nouns) rather than copying the page headline.
     */
    fun buildClaimSearchQuery(claim: String, titleAnchor: String = "", subjectAnchor: String = ""): String {
        val cleaned = claim
            .replace(LEADING_HYPE_PREFIX_RX, "")
            .replace(Regex("""https?://\S+"""), " ")
            .replace(Regex("""\[?\s*@\w+\s*\]?"""), " ")
            .replace(Regex("""["“”'‘’()\[\]{}]"""), " ")
            .replace(Regex("""\s+"""), " ")
            .trim()
        val tokens = cleaned.split(Regex("""[\s,;:!?]+"""))
            .map { it.trim('.', ',', ';', ':', '!', '?', '-', '–', '—') }
            .filter { it.isNotBlank() }
        val properAndNums = tokens.filterIndexed { idx, w ->
            val wl = w.lowercase(Locale.ROOT)
            val hasDigit = w.any(Char::isDigit)
            val isCap = idx > 0 && w.firstOrNull()?.isUpperCase() == true && w.length >= 3 && wl !in STOP_WORDS
            hasDigit || isCap
        }.distinctBy { it.lowercase(Locale.ROOT) }
        val keyTerms = tokens.filter { w ->
            val wl = w.lowercase(Locale.ROOT)
            w.length >= 4 && wl !in STOP_WORDS && properAndNums.none { it.equals(w, true) }
        }.distinctBy { it.lowercase(Locale.ROOT) }
        val core = (properAndNums.take(5) + keyTerms.take(4)).distinctBy { it.lowercase(Locale.ROOT) }
        val cleanSubj = subjectAnchor.replace(LEADING_HYPE_PREFIX_RX, "").trim().trim('.', ',', ';', ':')
        val hasPronoun = Regex("""\b(?:he|he's|she|she's|his|her|they|they're|their|him|it|its)\b""", RegexOption.IGNORE_CASE).containsMatchIn(cleaned)
        val subjToks = cleanSubj.lowercase(Locale.ROOT).split(Regex("""\s+""")).filter { it.length >= 3 }
        val needsSubj = cleanSubj.isNotBlank() && (hasPronoun || core.size < 3) && subjToks.isNotEmpty() &&
            subjToks.none { st -> core.any { it.equals(st, true) } }
        val prefix = if (needsSubj) listOf(cleanSubj) else emptyList()
        val assembled = (prefix + core).joinToString(" ").trim()
        fun wordSafeTrim(s: String, limit: Int): String =
            if (s.length <= limit) s else s.take(limit).substringBeforeLast(' ').ifBlank { s.take(limit) }.trimEnd('.', ',', ';', ':', '-', ' ')
        return if (assembled.split(Regex("""\s+""")).size >= 3) {
            wordSafeTrim(assembled, 96)
        } else {
            val fallback = listOf(cleanSubj.ifBlank { wordSafeTrim(titleAnchor, 36) }, assembled).filter { it.isNotBlank() }.joinToString(" ").trim()
            wordSafeTrim(fallback, 96)
        }
    }

    private fun cleanSnippetText(raw: String): String = stripInlineUiArtifacts(
        raw
            .replace("&gt;", ">")
            .replace("&lt;", "<")
            .replace("&amp;", "&")
            .replace("&quot;", "\"")
            .replace("&#39;", "'")
            .replace(Regex("""^(?:(?:Stream|Watch)\s+(?:Live|Now|Online|Free|Sports?)|Live\s+Score[s]?|Breaking\s+News)\s+""", RegexOption.IGNORE_CASE), "")
            .replace(Regex("""\s*(?:>{1,3}|»+)\s*"""), " ")
    ).trimStart('>', '»', '•', '|', '-', '–', '—', ' ')

    private fun extractBestMatchingLine(src: CorroboratedSource, cTokens: Set<String>, cNums: Set<String>): String {
        val cleanSnip = cleanSnippetText(src.snippet)
        val cleanTitle = cleanSnippetText(src.title)
        val combined = listOf(cleanSnip, cleanTitle)
            .filter { it.isNotBlank() }
            .joinToString(". ")
            .replace(Regex("""\s+"""), " ")
            .trim()
        if (combined.isBlank()) return ""
        val danglingEndRx = Regex("""\b(?:his|her|their|its|the|a|an|to|of|in|for|with|and|or|by|at|on)\.$""", RegexOption.IGNORE_CASE)
        val lines = combined.split(Regex("""(?<=[.!?])\s+"""))
            .map { cleanSnippetText(it) }
            .filter { it.length >= 26 && !danglingEndRx.containsMatchIn(it) }
        if (lines.isEmpty()) return cleanSnip.ifBlank { cleanTitle }.take(190)
        return lines.maxByOrNull { line ->
            val lToks = contentTokens(line)
            val lNums = numericTokens(line)
            lToks.intersect(cTokens).size + lNums.intersect(cNums).size * 2
        }?.take(210).orEmpty()
    }

    private fun formatSourceDate(src: CorroboratedSource): String {
        if (src.timestamp.isNotBlank()) return formatCleanDate(src.timestamp)
        val explicitPub = Regex("""\b(?:Published|Updated|Posted)\s*:?\s*(?:[A-Za-z]{3,9}\s+\d{1,2},?\s*\d{4}|\d{1,2}\s+[A-Za-z]{3,9}\s+\d{4}|\d{4}-\d{2}-\d{2})""", RegexOption.IGNORE_CASE)
            .find("${src.title} ${src.snippet.take(200)}")?.value.orEmpty()
        return if (explicitPub.isNotBlank()) formatCleanDate(explicitPub) else ""
    }

    private val MONEY_AMOUNT_RX = Regex("""([€£$₹])\s*(\d+(?:[.,]\d+)?\s*(?:m|mn|million|b|bn|billion|k|thousand)?)\b""", RegexOption.IGNORE_CASE)

    private fun extractEntityLikeTokens(claim: String): Set<String> {
        val rawTokens = claim.split(Regex("""[\s,.;:!?()"'“”]+"""))
            .map { it.trim('\'', '.', ',', '"', '“', '”') }
            .filter { it.isNotBlank() }
        val out = mutableSetOf<String>()
        rawTokens.forEachIndexed { idx, w ->
            if (w.length < 3 || !w.first().isUpperCase() || w.all { it.isUpperCase() }) return@forEachIndexed
            val nextIsCap = idx + 1 < rawTokens.size && rawTokens[idx + 1].length >= 2 && rawTokens[idx + 1].first().isUpperCase()
            val prevIsCap = idx > 0 && rawTokens[idx - 1].length >= 2 && rawTokens[idx - 1].first().isUpperCase()
            if (idx > 0 || nextIsCap || prevIsCap) {
                out.add(w.lowercase(Locale.ROOT))
            }
        }
        return out
    }

    private fun scoreSentenceAsClaim(sentence: String): Int {
        var s = 0
        if (Regex("""\d""").containsMatchIn(sentence)) s += 3
        if (Regex("""\b(?:%|percent|million|billion|thousand|crore|lakh|usd|inr|eur|gbp|\$|€|£|₹)\b""", RegexOption.IGNORE_CASE).containsMatchIn(sentence)) s += 2
        if (Regex("""\b(?:according to|reported|announced|confirmed|claimed|study|survey|court|government|ministry|official|police|launched|banned|released|found|signed|agreed|rejected|denied)\b""", RegexOption.IGNORE_CASE).containsMatchIn(sentence)) s += 2
        val capWords = Regex("""\b[\p{Lu}][\p{Ll}]{2,}\b""").findAll(sentence).count()
        s += capWords.coerceAtMost(3)
        return s
    }

    fun verify(
        title: String,
        url: String,
        host: String,
        bodyText: String,
        author: String = "",
        published: String = "",
        sources: List<CorroboratedSource> = emptyList(),
        aiGeneratedProb: Int = 10,
        perClaimSources: Map<String, List<CorroboratedSource>> = emptyMap()
    ): PageVerificationReport {
        val normHost = resolveSourceHost(host, url)
        val isOwnReputable = normHost.isNotBlank() && FokkSearchAggregator.isReputableDomain(normHost)
        val isLocalOrInternal = normHost.isBlank() || normHost == "localhost" || url.startsWith("epoch://")
        val isSearchOrAiModePage = Regex("""(?:^|\.)(?:google|bing|duckduckgo|search\.yahoo|perplexity|chatgpt)\.""").containsMatchIn(normHost) &&
            Regex("""(?:/search\b|\bai\s+mode\b)""", RegexOption.IGNORE_CASE).containsMatchIn("$url $bodyText".take(360))

        val mergedPool = (sources + perClaimSources.values.flatten())
        val rawExternalSources = mergedPool.filter { src ->
            val sh = resolveSourceHost(src.domain, src.url)
            sh.isNotBlank() && sh != normHost
        }.distinctBy { resolveSourceHost(it.domain, it.url) }
        val isSocialPage = SOCIAL_ORIGIN_HOSTS.any { normHost == it || normHost.endsWith(".$it") }
        val ignoreAuthorWords = if (isSocialPage) {
            val h = extractSocialHandle(url)
            (author.split(Regex("""[^A-Za-z0-9]+""")) + listOf(h)).filter { it.length >= 3 }.toSet()
        } else emptySet()
        val relevantExternalAll = filterRelevantSources(
            sources = rawExternalSources,
            subjectTitle = title,
            bodyText = bodyText,
            authorWordsToIgnore = ignoreAuthorWords,
            requireAnchorEntity = isSocialPage
        )

        // First classify non-social external sources so we can structurally check if an official/trusted
        // source corroborates a social handle/URL (no hardcoded handle list!).
        val trustedNonSocialCorpus = relevantExternalAll.filter { src ->
            val sh = resolveSourceHost(src.domain, src.url)
            val isSoc = SOCIAL_ORIGIN_HOSTS.any { sh == it || sh.endsWith(".$it") }
            val isRef = REFERENCE_WIKI_HOSTS.any { sh == it || sh.endsWith(".$it") }
            !isSoc && !isRef && (OndwaveOpenDataEngine.isPrimaryWireHost(sh) || FokkSearchAggregator.isReputableDomain(sh))
        }.joinToString("\n") { "${it.url} ${it.title} ${it.snippet}" }.lowercase(Locale.ROOT)

        fun isSocialCorroborated(targetUrl: String): Boolean {
            if (trustedNonSocialCorpus.isBlank()) return false
            val hnd = extractSocialHandle(targetUrl)
            val normUrlLow = targetUrl.trim().trimEnd('/').lowercase(Locale.ROOT)
            return (hnd.length >= 3 && (
                trustedNonSocialCorpus.contains("@$hnd") ||
                    trustedNonSocialCorpus.contains("/$hnd/status")
                )) || (normUrlLow.length > 20 && trustedNonSocialCorpus.contains(normUrlLow))
        }

        val ownOrigin = classifySourceOrigin(
            url = url,
            host = normHost,
            snippet = bodyText.take(600),
            author = author,
            corroboratedByTrustedSource = isSocialCorroborated(url)
        )
        val verificationMode = classifyVerificationMode(url, normHost, title, bodyText, ownOrigin)
        val isMediaOrRefMode = verificationMode == VerificationMode.OFFICIAL_MEDIA || verificationMode == VerificationMode.REFERENCE_DOC

        val preOriginByHost = relevantExternalAll.associate { src ->
            val sh = resolveSourceHost(src.domain, src.url)
            sh to classifySourceOrigin(
                url = src.url,
                host = sh,
                snippet = src.snippet,
                corroboratedByTrustedSource = isSocialCorroborated(src.url)
            )
        }
        fun originQualityRank(o: SourceOriginClass): Int = when (o) {
            SourceOriginClass.OFFICIAL_WIRE -> 8
            SourceOriginClass.TRUSTED_NEWS -> 7
            SourceOriginClass.REFERENCE_WIKI -> 6
            SourceOriginClass.VERIFIED_SOCIAL -> 5
            SourceOriginClass.INDEPENDENT_CREATOR -> 4
            SourceOriginClass.UNKNOWN_WEB -> 3
            SourceOriginClass.OPINION_BLOG -> 2
            SourceOriginClass.GENERAL_SOCIAL -> 1
        }
        // Always prioritize authoritative sources and cap Verify cleanly at 10 independent sources.
        val externalSources = relevantExternalAll.sortedWith(
            compareByDescending<CorroboratedSource> { src ->
                originQualityRank(preOriginByHost[resolveSourceHost(src.domain, src.url)] ?: SourceOriginClass.UNKNOWN_WEB)
            }.thenByDescending { src ->
                val txt = "${src.title} ${src.snippet}"
                if (DEBUNK_PATTERNS.containsMatchIn(txt)) 1 else 0
            }.thenByDescending { src -> src.snippet.length.coerceAtMost(400) }
        ).take(10)
        val originByHost = externalSources.associate { src ->
            val sh = resolveSourceHost(src.domain, src.url)
            sh to (preOriginByHost[sh] ?: SourceOriginClass.UNKNOWN_WEB)
        }
        val reputableSources = externalSources.filter { src ->
            val o = originByHost[resolveSourceHost(src.domain, src.url)]
            o == SourceOriginClass.OFFICIAL_WIRE || o == SourceOriginClass.TRUSTED_NEWS
        }
        val trustedSocialSources = externalSources.filter { src ->
            val o = originByHost[resolveSourceHost(src.domain, src.url)]
            o == SourceOriginClass.VERIFIED_SOCIAL
        }

        val debunkSources = externalSources.filter { src ->
            val sh = resolveSourceHost(src.domain, src.url)
            val txt = "${src.title} ${src.snippet}"
            DEBUNK_PATTERNS.containsMatchIn(txt) &&
                (FACT_CHECK_DOMAINS.any { sh == it || sh.endsWith(".$it") } ||
                    Regex("""\b(?:false|hoax|fake|debunked|fabricated|satire|parody|altered|manipulated|deepfake)\b""", RegexOption.IGNORE_CASE).containsMatchIn(txt))
        }

        val flags = mutableListOf<VerificationFlag>()
        val combinedHeadlineBody = "$title\n${bodyText.take(2800)}"

        // 1. Transport security check
        if (url.startsWith("http://", ignoreCase = true) && !isLocalOrInternal) {
            flags += VerificationFlag(
                title = "Unencrypted connection (HTTP)",
                detail = "This page is not using HTTPS, so content could be tampered with or spoofed.",
                severity = FlagSeverity.HIGH
            )
        }

        // 2. Host hygiene (punycode / high-abuse TLD)
        val tld = normHost.substringAfterLast('.', "")
        if (normHost.contains("xn--")) {
            flags += VerificationFlag(
                title = "Lookalike internationalized domain",
                detail = "The domain uses punycode (xn--), which is sometimes used to imitate trusted sites.",
                severity = FlagSeverity.HIGH
            )
        } else if (tld in SUSPICIOUS_TLDS && !isOwnReputable) {
            flags += VerificationFlag(
                title = "Unusual top-level domain (.$tld)",
                detail = "Domains ending in .$tld have higher spam and disposable-site rates — verify elsewhere.",
                severity = FlagSeverity.MEDIUM
            )
        }

        // 3. Debunking / contradiction found across independent sources
        if (debunkSources.isNotEmpty()) {
            val outlets = debunkSources.take(3).joinToString(", ") {
                FokkSearchAggregator.cleanPublisherName(normalizeHost(it.domain.ifBlank { it.url }))
            }
            flags += VerificationFlag(
                title = "Fact-check or contradiction found",
                detail = "External coverage ($outlets) contains debunking, satire, or misleading-claim warnings.",
                severity = FlagSeverity.HIGH
            )
        }

        // 4. Scam / urgency pressure phrases
        if (SCAM_PRESSURE_PATTERNS.containsMatchIn(combinedHeadlineBody)) {
            flags += VerificationFlag(
                title = "Urgency or scam-like language",
                detail = "Phrases urging immediate action, money transfers, or guaranteed returns were detected.",
                severity = FlagSeverity.HIGH
            )
        }

        // 5. Clickbait / sensational headline markers
        val alphaChars = title.filter { it.isLetter() }
        val upperRatio = if (alphaChars.length >= 12) alphaChars.count { it.isUpperCase() }.toFloat() / alphaChars.length else 0f
        val punctSpam = Regex("""[!?]{2,}""").containsMatchIn(title)
        val baitMatch = CLICKBAIT_PATTERNS.containsMatchIn(title) || CLICKBAIT_PATTERNS.containsMatchIn(bodyText.take(1200))
        if (baitMatch || upperRatio >= 0.65f || punctSpam) {
            flags += VerificationFlag(
                title = "Sensational or clickbait framing",
                detail = "Headline or opening uses emotional hooks, excessive caps, or bait punctuation.",
                severity = FlagSeverity.MEDIUM
            )
        }

        // 6. Attribution check on substantial pages (detect X/social handle & news byline/inline publish date)
        val isSocialHost = normHost in SOCIAL_ORIGIN_HOSTS || SOCIAL_ORIGIN_HOSTS.any { normHost.endsWith(".$it") }
        val isVideoHost = normHost == "youtube.com" || normHost == "youtu.be" || normHost == "tiktok.com"
        val effectiveAuthor = author.ifBlank {
            when {
                isVideoHost -> Regex("""(?im)^Channel:\s*([^\n]{2,60})$""").find(bodyText)?.groupValues?.getOrNull(1)?.trim()
                    ?.takeIf { !it.equals(title, ignoreCase = true) }.orEmpty()
                isSocialHost -> Regex("""^https?://(?:www\.|mobile\.)?(?:x|twitter)\.com/([A-Za-z0-9_]{2,20})(?:/status/|$|\?)""", RegexOption.IGNORE_CASE)
                    .find(url)?.groupValues?.getOrNull(1)?.let { "@$it" }.orEmpty()
                else -> Regex("""\bBy\s+([\p{Lu}][\p{Ll}]+(?:\s+[\p{Lu}][\p{Ll}'-]+){1,2})\b""")
                    .find(bodyText.take(600))?.groupValues?.getOrNull(1).orEmpty()
            }
        }
        val effectivePublished = published.ifBlank {
            val dateRx = when {
                isVideoHost -> Regex("""\b(?:\d{4}-\d{2}-\d{2}|(?:Jan|Feb|Mar|Apr|May|Jun|Jul|Aug|Sep|Oct|Nov|Dec)[a-z]*\s+\d{1,2},?\s+\d{4}|\d{1,2}\s+(?:s|sec|min|hr|h|d|day|days|wk|week|weeks|mo|mon|month|months|yr|year|years)\s+ago)\b""", RegexOption.IGNORE_CASE)
                isSocialHost -> Regex("""\b(?:Jan|Feb|Mar|Apr|May|Jun|Jul|Aug|Sep|Oct|Nov|Dec)[a-z]*\s+\d{1,2},\s*\d{4}\b""", RegexOption.IGNORE_CASE)
                else -> Regex("""\b(?:Published|Updated|Posted)\s*:?\s+(?:[A-Za-z]{3,9}\s+\d{1,2},?\s+\d{4}|\d{1,2}\s+[A-Za-z]{3,9}\s+\d{4})""", RegexOption.IGNORE_CASE)
            }
            dateRx.find(bodyText.take(2400))?.value.orEmpty()
        }
        val looksSubstantial = bodyText.length >= 400 && !isLocalOrInternal
        if (looksSubstantial && effectiveAuthor.isBlank() && effectivePublished.isBlank() && !isOwnReputable && !isMediaOrRefMode && !isSearchOrAiModePage) {
            flags += VerificationFlag(
                title = "No author or publish date found",
                detail = "Claims without named authorship or timestamps are harder to verify for currency.",
                severity = FlagSeverity.LOW
            )
        }

        // 7. Synthetic / AI-written cadence check (skip on official media descriptions & structured reference docs)
        if (aiGeneratedProb >= 65 && !isMediaOrRefMode) {
            flags += VerificationFlag(
                title = "Likely AI-generated text ($aiGeneratedProb%)",
                detail = "Uniform phrasing patterns suggest synthetic writing — verify facts with primary sources.",
                severity = FlagSeverity.MEDIUM
            )
        }

        // 8. Independent corroboration check (only meaningful for news & social claim pages, never official media/trailers/wikis)
        if (externalSources.isEmpty() && title.trim().length >= 16 && !isLocalOrInternal && !isMediaOrRefMode) {
            flags += VerificationFlag(
                title = "No independent corroboration found yet",
                detail = "Live search did not find other publishers confirming this exact headline.",
                severity = FlagSeverity.LOW
            )
        }

        // Extract top verifiable split claims and cross-check EACH claim against its own search hits + shared pool
        val sentences = extractSentences(bodyText)
        val candidateClaims = extractVerifiableClaims(title, bodyText, maxClaims = 5)
        // Derive a stable subject anchor (e.g. two-word proper name from lead claim) so pronoun-only
        // quote lines ("He's trained...") search with the actual subject instead of bare fragments.
        val derivedSubjectAnchor = run {
            val lead = candidateClaims.firstOrNull().orEmpty()
            val nameMatch = Regex("""\b([\p{Lu}][\p{L}'-]{2,}\s+[\p{Lu}][\p{L}'-]{2,})\b""").find(lead)
            nameMatch?.groupValues?.getOrNull(1).orEmpty()
                .ifBlank { title.replace(SOCIAL_AUTHOR_CHROME_PREFIX_RX, "").replace(LEADING_HYPE_PREFIX_RX, "").trim().split(Regex("""[\s,:]+""")).take(3).joinToString(" ") }
        }
        val anchorToks = contentTokens(derivedSubjectAnchor)

        val externalHosts = externalSources.map { resolveSourceHost(it.domain, it.url) }.toSet()
        val checks = candidateClaims.map { claim ->
            val cTokens = contentTokens(claim)
            val cEntityTokens = extractEntityLikeTokens(claim)
            val cPredicateTokens = cTokens - cEntityTokens
            val cNums = numericTokens(claim)
            val cMoney = MONEY_AMOUNT_RX.findAll(claim).map { it.value.lowercase(Locale.ROOT).replace(" ", "") }.toSet()
            val cQuery = buildClaimSearchQuery(claim, title, derivedSubjectAnchor)
            val claimPool = ((perClaimSources[claim].orEmpty()) + externalSources)
                .filter { src ->
                    val sh = resolveSourceHost(src.domain, src.url)
                    sh.isNotBlank() && sh != normHost && sh in externalHosts && REFERENCE_WIKI_HOSTS.none { sh == it || sh.endsWith(".$it") }
                }
                .distinctBy { resolveSourceHost(it.domain, it.url) }

            var bestSrc: CorroboratedSource? = null
            var bestOverlap = 0
            var bestPredHits = 0
            var bestNumMatch = 0
            var bestMoneyConflict = false
            var bestDisputed = false
            var bestScore = -1
            var supportingCount = 0

            for (src in claimPool) {
                val cleanTitleStr = cleanSnippetText(src.title)
                val cleanSnipStr = cleanSnippetText(src.snippet)
                val srcText = "$cleanTitleStr $cleanSnipStr"
                val sTokens = contentTokens(srcText)
                val shared = cTokens.intersect(sTokens)
                val overlap = shared.size
                val predHits = cPredicateTokens.intersect(sTokens).size
                val numMatch = cNums.intersect(numericTokens(srcText)).size
                val sMoney = MONEY_AMOUNT_RX.findAll(srcText).map { it.value.lowercase(Locale.ROOT).replace(" ", "") }.toSet()
                val moneyConflict = cMoney.isNotEmpty() && sMoney.isNotEmpty() && cMoney.intersect(sMoney).isEmpty()
                val disputed = DEBUNK_PATTERNS.containsMatchIn(srcText)
                val overlapRatio = overlap.toFloat() / cTokens.size.coerceAtLeast(1).toFloat()

                val sh = resolveSourceHost(src.domain, src.url)
                val orig = originByHost[sh] ?: classifySourceOrigin(src.url, sh, src.snippet)
                // Prevent social-to-social echo laundering: a random social post or opinion blog
                // copy-pasting the same rumor NEVER counts as independent SUPPORTED verification.
                val canIndependentlyConfirm = orig != SourceOriginClass.GENERAL_SOCIAL && orig != SourceOriginClass.OPINION_BLOG
                val isHighTrustOrigin = orig == SourceOriginClass.OFFICIAL_WIRE || orig == SourceOriginClass.TRUSTED_NEWS
                val isStrictSupport = canIndependentlyConfirm && !disputed && !moneyConflict && (
                    (overlapRatio >= 0.48f && ((predHits >= 2 && overlap >= 4) || (predHits >= 1 && numMatch >= 1 && overlap >= 3))) ||
                    (isHighTrustOrigin && overlapRatio >= 0.40f && ((predHits >= 2 && overlap >= 4) || (predHits >= 1 && numMatch >= 1 && overlap >= 3)))
                )

                val tierBonus = when (orig) {
                    SourceOriginClass.OFFICIAL_WIRE -> 6
                    SourceOriginClass.TRUSTED_NEWS -> 5
                    SourceOriginClass.VERIFIED_SOCIAL -> 4
                    SourceOriginClass.INDEPENDENT_CREATOR -> 2
                    SourceOriginClass.UNKNOWN_WEB -> 1
                    else -> 0
                }
                if (isStrictSupport) supportingCount++
                val weighted = predHits * 3 + overlap + numMatch * 2 + tierBonus + (if (disputed) 2 else 0) - (if (moneyConflict) 3 else 0)
                val isTrustedNewsroom = orig == SourceOriginClass.OFFICIAL_WIRE || orig == SourceOriginClass.TRUSTED_NEWS
                val matchesSubjectAndTopic = isTrustedNewsroom &&
                    (anchorToks.isNotEmpty() && anchorToks.intersect(sTokens).isNotEmpty()) &&
                    overlap >= 2
                if (overlap >= 2 && (predHits >= 1 || disputed || matchesSubjectAndTopic) && weighted > bestScore) {
                    bestScore = weighted
                    bestSrc = src
                    bestOverlap = overlap
                    bestPredHits = predHits
                    bestNumMatch = numMatch
                    bestMoneyConflict = moneyConflict
                    bestDisputed = disputed
                }
            }

            val bestHost = bestSrc?.let { resolveSourceHost(it.domain, it.url) }.orEmpty()
            val pubName = bestHost.takeIf { it.isNotBlank() }?.let { FokkSearchAggregator.cleanPublisherName(it) }.orEmpty()
            val matchedUrl = bestSrc?.url.orEmpty()
            val matchedOrigin = if (bestSrc != null) originByHost[bestHost] ?: classifySourceOrigin(matchedUrl, bestHost, bestSrc.snippet) else SourceOriginClass.UNKNOWN_WEB
            val matchedDate = bestSrc?.let(::formatSourceDate).orEmpty()
            val reliedLine = bestSrc?.let { extractBestMatchingLine(it, cTokens, cNums) }.orEmpty()
            val bestRatio = bestOverlap.toFloat() / cTokens.size.coerceAtLeast(1).toFloat()
            val bestIsEchoOnly = matchedOrigin == SourceOriginClass.GENERAL_SOCIAL || matchedOrigin == SourceOriginClass.OPINION_BLOG
            val bestIsHighTrust = matchedOrigin == SourceOriginClass.OFFICIAL_WIRE || matchedOrigin == SourceOriginClass.TRUSTED_NEWS
            val strictSupported = bestSrc != null && !bestIsEchoOnly && !bestDisputed && !bestMoneyConflict && (
                (bestRatio >= 0.48f && ((bestPredHits >= 2 && bestOverlap >= 4) || (bestPredHits >= 1 && bestNumMatch >= 1 && bestOverlap >= 3))) ||
                (bestIsHighTrust && bestRatio >= 0.40f && ((bestPredHits >= 2 && bestOverlap >= 4) || (bestPredHits >= 1 && bestNumMatch >= 1 && bestOverlap >= 3)))
            )

            when {
                bestSrc != null && bestDisputed && bestOverlap >= 2 -> ClaimCheck(
                    claimText = claim,
                    status = ClaimStatus.DISPUTED,
                    matchedPublisher = pubName,
                    matchedUrl = matchedUrl,
                    reason = "Conflicting or fact-check warning on $pubName",
                    matchedDate = matchedDate,
                    reliedSnippet = reliedLine,
                    matchedOrigin = matchedOrigin,
                    searchQuery = cQuery,
                    supportingSourceCount = supportingCount
                )
                strictSupported -> ClaimCheck(
                    claimText = claim,
                    status = ClaimStatus.SUPPORTED,
                    matchedPublisher = pubName,
                    matchedUrl = matchedUrl,
                    reason = if (bestNumMatch >= 1) {
                        "Matched on $pubName ($bestPredHits key detail${if (bestPredHits == 1) "" else "s"}, $bestNumMatch number${if (bestNumMatch == 1) "" else "s"})"
                    } else {
                        "Matched on $pubName ($bestOverlap terms, ${(bestRatio * 100).toInt()}% overlap)"
                    },
                    matchedDate = matchedDate,
                    reliedSnippet = reliedLine,
                    matchedOrigin = matchedOrigin,
                    searchQuery = cQuery,
                    supportingSourceCount = supportingCount
                )
                bestSrc != null && (bestMoneyConflict ||
                    (bestOverlap >= 4 && bestPredHits >= 2) ||
                    (bestOverlap >= 3 && bestPredHits >= 1 && bestNumMatch >= 1) ||
                    (!bestIsEchoOnly && (matchedOrigin == SourceOriginClass.TRUSTED_NEWS || matchedOrigin == SourceOriginClass.OFFICIAL_WIRE) &&
                        bestOverlap >= 2 && anchorToks.intersect(contentTokens("${bestSrc.title} ${bestSrc.snippet}")).isNotEmpty())) -> ClaimCheck(
                    claimText = claim,
                    status = ClaimStatus.PARTIAL,
                    matchedPublisher = pubName,
                    matchedUrl = matchedUrl,
                    reason = when {
                        bestMoneyConflict -> "Different figure reported on $pubName — review quoted line"
                        bestIsEchoOnly -> "Echoed on $pubName — no independent newsroom confirmation"
                        else -> "Related coverage on $pubName — specific claim not confirmed"
                    },
                    matchedDate = matchedDate,
                    reliedSnippet = reliedLine,
                    matchedOrigin = matchedOrigin,
                    searchQuery = cQuery,
                    supportingSourceCount = supportingCount
                )
                else -> ClaimCheck(
                    claimText = claim,
                    status = ClaimStatus.UNVERIFIED,
                    matchedPublisher = "",
                    matchedUrl = "",
                    reason = "No matching reporting confirms this specific claim",
                    matchedDate = "",
                    reliedSnippet = "",
                    matchedOrigin = SourceOriginClass.UNKNOWN_WEB,
                    searchQuery = cQuery,
                    supportingSourceCount = 0
                )
            }
        }

        val verifyIntel = OndwaveIntelligenceSuite.analyzeSourceChainAndFreshness(
            url = url,
            host = normHost,
            title = title,
            bodyText = bodyText,
            publishedDate = effectivePublished,
            sources = externalSources
        )
        verifyIntel.recycledWarning?.let { rw ->
            flags += VerificationFlag(
                title = rw.title,
                detail = rw.detail,
                severity = FlagSeverity.MEDIUM
            )
        }

        // Origin & mode-aware deterministic score
        var score = when {
            verificationMode == VerificationMode.OFFICIAL_MEDIA -> 78
            verificationMode == VerificationMode.REFERENCE_DOC -> 78
            ownOrigin == SourceOriginClass.OFFICIAL_WIRE -> 78
            ownOrigin == SourceOriginClass.TRUSTED_NEWS -> 72
            ownOrigin == SourceOriginClass.VERIFIED_SOCIAL -> 64
            ownOrigin == SourceOriginClass.INDEPENDENT_CREATOR -> 58
            ownOrigin == SourceOriginClass.REFERENCE_WIKI -> 68
            ownOrigin == SourceOriginClass.OPINION_BLOG -> 50
            ownOrigin == SourceOriginClass.GENERAL_SOCIAL -> 48
            else -> 54
        }
        val officialCount = externalSources.count { originByHost[resolveSourceHost(it.domain, it.url)] == SourceOriginClass.OFFICIAL_WIRE }
        val newsCount = externalSources.count { originByHost[resolveSourceHost(it.domain, it.url)] == SourceOriginClass.TRUSTED_NEWS }
        val indAuthorCount = externalSources.count { originByHost[resolveSourceHost(it.domain, it.url)] == SourceOriginClass.INDEPENDENT_CREATOR }
        val opinionCount = externalSources.count { originByHost[resolveSourceHost(it.domain, it.url)] == SourceOriginClass.OPINION_BLOG }
        val generalSocialCount = externalSources.count { originByHost[resolveSourceHost(it.domain, it.url)] == SourceOriginClass.GENERAL_SOCIAL }

        score += (officialCount * 11).coerceAtMost(24)
        score += (newsCount * 8).coerceAtMost(20)
        score += (trustedSocialSources.size * 6).coerceAtMost(12)
        score += (indAuthorCount * 4).coerceAtMost(8)
        score += (opinionCount * 1).coerceAtMost(2)
        score += (generalSocialCount * 0)
        if (verificationMode == VerificationMode.OFFICIAL_MEDIA && url.startsWith("https://", ignoreCase = true)) score += 6
        if (verificationMode == VerificationMode.REFERENCE_DOC && url.startsWith("https://", ignoreCase = true)) score += 4
        if (effectiveAuthor.isNotBlank()) score += 4
        if (effectivePublished.isNotBlank()) score += 3
        val supportedCount = checks.count { it.status == ClaimStatus.SUPPORTED }
        val partialCount = checks.count { it.status == ClaimStatus.PARTIAL }
        val disputedCount = checks.count { it.status == ClaimStatus.DISPUTED }
        val supportedByTrusted = checks.count {
            it.status == ClaimStatus.SUPPORTED && (it.matchedOrigin == SourceOriginClass.OFFICIAL_WIRE || it.matchedOrigin == SourceOriginClass.TRUSTED_NEWS || it.matchedOrigin == SourceOriginClass.VERIFIED_SOCIAL)
        }
        val onlySocialEchoMatches = partialCount > 0 && supportedCount == 0 &&
            checks.filter { it.status == ClaimStatus.PARTIAL }.all { it.matchedOrigin == SourceOriginClass.GENERAL_SOCIAL || it.matchedOrigin == SourceOriginClass.OPINION_BLOG }
        score += (supportedByTrusted * 6 + (supportedCount - supportedByTrusted) * 3).coerceAtMost(16)
        // Honesty adjustment on social factual claims lacking independent newsroom/official confirmation
        if (verificationMode == VerificationMode.SOCIAL_PUBLIC_POST &&
            ownOrigin == SourceOriginClass.GENERAL_SOCIAL &&
            checks.isNotEmpty() && supportedCount == 0
        ) {
            score -= if (onlySocialEchoMatches) 4 else 8
        }

        flags.forEach { flag ->
            score -= when (flag.severity) {
                FlagSeverity.HIGH -> 26
                FlagSeverity.MEDIUM -> 12
                FlagSeverity.LOW -> 5
            }
        }
        val finalScore = score.coerceIn(8, 96)
        val highFlagCount = flags.count { it.severity == FlagSeverity.HIGH }

        val (verdict, tone) = when {
            debunkSources.isNotEmpty() || highFlagCount >= 2 || (highFlagCount >= 1 && finalScore < 50) ->
                "Needs Caution" to VerdictTone.RISK
            verificationMode == VerificationMode.OFFICIAL_MEDIA && highFlagCount == 0 ->
                "Official Media" to VerdictTone.GOOD
            verificationMode == VerificationMode.REFERENCE_DOC && highFlagCount == 0 ->
                "Reference Source" to VerdictTone.GOOD
            finalScore >= 80 && (reputableSources.isNotEmpty() || isOwnReputable) ->
                "Corroborated" to VerdictTone.GOOD
            finalScore >= 66 && (supportedCount > 0 || reputableSources.isNotEmpty() || ownOrigin == SourceOriginClass.VERIFIED_SOCIAL) ->
                "Mostly Consistent" to VerdictTone.GOOD
            verificationMode == VerificationMode.SOCIAL_PUBLIC_POST && checks.isEmpty() && flags.isEmpty() ->
                "Discussion" to VerdictTone.NEUTRAL
            supportedCount == 0 && (partialCount == 0 || onlySocialEchoMatches) && debunkSources.isEmpty() && highFlagCount == 0 && !isOwnReputable ->
                "Unverified" to VerdictTone.NEUTRAL
            partialCount > 0 || flags.any { it.severity == FlagSeverity.MEDIUM } || finalScore in 46..65 ->
                "Mixed Signals" to VerdictTone.CAUTION
            else ->
                "Unverified" to VerdictTone.NEUTRAL
        }

        val summaryLine = when {
            debunkSources.isNotEmpty() ->
                "Independent coverage flags fact-check, satire, or misleading warnings — check sources before sharing."
            verificationMode == VerificationMode.OFFICIAL_MEDIA && highFlagCount == 0 ->
                "Official release or media catalog page on ${FokkSearchAggregator.cleanPublisherName(normHost).ifBlank { normHost }}. Security and link hygiene passed."
            verificationMode == VerificationMode.REFERENCE_DOC && highFlagCount == 0 ->
                "Reference or institutional source on ${FokkSearchAggregator.cleanPublisherName(normHost).ifBlank { normHost }}. Best used alongside primary citations."
            reputableSources.size >= 2 ->
                "Backed by ${reputableSources.size} recognized publishers across ${externalSources.size} relevant sources."
            supportedCount > 0 ->
                if (supportedByTrusted > 0) {
                    "$supportedCount of ${checks.size} extracted claim${if (checks.size == 1) "" else "s"} matched recognized reporting."
                } else {
                    "$supportedCount of ${checks.size} extracted claim${if (checks.size == 1) "" else "s"} matched independent web coverage."
                }
            onlySocialEchoMatches ->
                "Only echoed on social or opinion posts — no independent newsroom confirms these claims yet."
            partialCount > 0 ->
                "$partialCount partial match${if (partialCount == 1) "" else "es"} found across ${externalSources.size} relevant source${if (externalSources.size == 1) "" else "s"} — key details remain unconfirmed."
            externalSources.isNotEmpty() ->
                "Related background found on ${externalSources.size} source${if (externalSources.size == 1) "" else "s"}, with no direct confirmation of these specific claims yet."
            isOwnReputable ->
                "Published on a recognized outlet; no additional cross-source matches retrieved yet."
            else ->
                "Single-source post with no independent confirmation retrieved yet."
        }

        // Only keep citation-chain steps that are the viewed page itself, explicitly cited inside the post,
        // or actually matched to a SUPPORTED / PARTIAL / DISPUTED claim (prevents unrelated X → Livescore arrows).
        val matchedClaimUrls = checks
            .filter { it.status != ClaimStatus.UNVERIFIED && it.matchedUrl.isNotBlank() }
            .map { it.matchedUrl.trim().trimEnd('/').lowercase(Locale.ROOT) }
            .toSet()
        val cleanChain = verifyIntel.citationChain.filterIndexed { idx, step ->
            idx == 0 ||
                step.role.equals("Cited", ignoreCase = true) ||
                step.role.equals("Primary source", ignoreCase = true) ||
                step.url.trim().trimEnd('/').lowercase(Locale.ROOT) in matchedClaimUrls
        }

        // Clean extractive summary bullets (zero LLM tokens, zero duplicate/noisy lines)
        val extractive = sentences
            .filterNot { CLICKBAIT_PATTERNS.containsMatchIn(it) || SCAM_PRESSURE_PATTERNS.containsMatchIn(it) }
            .distinctBy { contentTokens(it).take(5).joinToString(" ") }
            .take(5)

        return PageVerificationReport(
            trustScore = finalScore,
            verdict = verdict,
            verdictTone = tone,
            summaryLine = summaryLine,
            independentSourceCount = externalSources.size,
            reputableSourceCount = reputableSources.size,
            debunkHitCount = debunkSources.size,
            redFlags = flags,
            checks = checks,
            extractiveBullets = extractive,
            sourceTier = verifyIntel.ownTier,
            citationChain = cleanChain,
            recycledWarning = verifyIntel.recycledWarning,
            ownOrigin = ownOrigin,
            trustedSocialCount = trustedSocialSources.size,
            mode = verificationMode,
            originByHost = originByHost,
            verifiedClaimCount = supportedCount,
            partialClaimCount = partialCount,
            disputedClaimCount = disputedCount
        )
    }
}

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
        val reason: String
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
        val recycledWarning: OndwaveIntelligenceSuite.RecycledWarning? = null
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

    private fun normalizeHost(raw: String): String =
        raw.trim().lowercase(Locale.ROOT)
            .removePrefix("http://")
            .removePrefix("https://")
            .substringBefore('/')
            .substringBefore('?')
            .removePrefix("www.")
            .removePrefix("m.")

    private fun contentTokens(text: String): Set<String> =
        Regex("""[\p{L}\p{N}]+(?:[.,'][\p{N}]+)?""")
            .findAll(text.lowercase(Locale.ROOT))
            .map { it.value.trim('\'', '.', ',') }
            .filter { tok ->
                tok.length >= 3 && tok !in STOP_WORDS || tok.any(Char::isDigit)
            }
            .toSet()

    private fun numericTokens(text: String): Set<String> =
        Regex("""\d+(?:[.,]\d+)?%?""")
            .findAll(text)
            .map { it.value.replace(",", "") }
            .toSet()

    private val SECTION_CUTOFF_REGEX = Regex(
        """(?:##\s*(?:conversation|comments|replies|related\s+articles?|more\s+from|read\s+next|most\s+read|trending\s+now)|\n\s*(?:conversation|top comments|replies|related\s+articles?|related\s+stories|recommended\s+for\s+you|more\s+from\b[^\n]{0,40}|read\s+next|most\s+read|trending\s+now|sign\s+up\s+for\s+(?:our\s+)?newsletter)\s*\n|\bview\s+quotes\b|\brelevant\s+view\b|\bshow\s+(?:more\s+)?replies\b|\bread\s+more\s+comments\b|\b\d{1,2}:\d{2}\s*(?:AM|PM)\s*[·•]\s*[A-Za-z]{3}\s+\d{1,2},\s*\d{4}\b|\b\d+(?:\.\d+)?[KMB]?\s+Views\b|\bterms\s+of\s+service\b|\bprivacy\s+policy\b|\bcookie\s+policy\b|\ball\s+rights\s+reserved\b)""",
        RegexOption.IGNORE_CASE
    )

    private val UI_NOISE_CLAIM_REGEX = Regex(
        """(?:\bplayback\s+position\b|\bseek\s+slider\b|\bsubscribe\s+for\b|\bsign\s+in\s+to\b|\bwatch\s+later\b|\bturn\s+on\s+notifications\b|\bclick\s+the\s+bell\b|\bvideo\s+title\s*:|\[\d{1,2}:\d{2}\]|\bt\.co/\w+|\bad\s+from\s+|\bsponsored\s+by\b|\bpromoted\s+by\b|\b\d+(?:\.\d+)?[kKmMbB]?\s+views\b|@\w+\s+\d+[hmdw]\b|\balt\s+\d{1,2}:\d{2})""",
        RegexOption.IGNORE_CASE
    )

    private val LEADING_A11Y_NOISE_REGEX = Regex(
        """^(?:\s*#{1,3}\s*(?:to view keyboard shortcuts[^#\n]*|post|home|explore|navigation)\s*)+""",
        RegexOption.IGNORE_CASE
    )

    private fun stripPeripheralSections(text: String): String {
        val trimmedHead = text
            .replace(LEADING_A11Y_NOISE_REGEX, "")
            .replace(Regex("""\bview\s+keyboard\s+shortcuts\b""", RegexOption.IGNORE_CASE), "")
            .replace(Regex("""\bpress\s+question\s+mark\b""", RegexOption.IGNORE_CASE), "")
            .replace(Regex("""\s*#{1,3}\s*Post\s*#\s*[^:\n]{2,60}:\s*["“]?""", RegexOption.IGNORE_CASE), "")
            .replace(Regex("""^\s*#*\s*[^:\n]{2,42}\s+on\s+(?:X|Twitter|Threads|Reddit)\s*:\s*["“]?\s*(?:\|\s*)?""", RegexOption.IGNORE_CASE), "")
            .replace(Regex("""^\s*#+\s*"""), "")
            .replace(Regex("""^\s*\|\s*"""), "")
            .trim()
        val m = SECTION_CUTOFF_REGEX.find(trimmedHead)
        return if (m != null && m.range.first > 40) trimmedHead.substring(0, m.range.first) else trimmedHead
    }

    private fun isNoisyClaimSentence(s: String): Boolean {
        if (UI_NOISE_CLAIM_REGEX.containsMatchIn(s)) return true
        val hashtags = Regex("""#\w+""").findAll(s).count()
        if (hashtags >= 2 && s.length < 140) return true
        val words = s.split(Regex("""\s+"""))
        if (words.size >= 4 && words.count { it.startsWith("#") } * 2 >= words.size) return true
        return false
    }

    private fun extractSentences(text: String): List<String> =
        stripPeripheralSections(text)
            .replace(Regex("""\s+"""), " ")
            .split(Regex("""(?<=[.!?])\s+"""))
            .map { it.trim() }
            .filter { it.length in 45..260 && !isNoisyClaimSentence(it) }
            .distinct()

    private fun scoreSentenceAsClaim(sentence: String): Int {
        var s = 0
        if (Regex("""\d""").containsMatchIn(sentence)) s += 3
        if (Regex("""\b(?:%|percent|million|billion|thousand|crore|lakh|usd|inr|eur|gbp|\$|€|£|₹)\b""", RegexOption.IGNORE_CASE).containsMatchIn(sentence)) s += 2
        if (Regex("""\b(?:according to|reported|announced|confirmed|claimed|study|survey|court|government|ministry|official|police|launched|banned|released|found)\b""", RegexOption.IGNORE_CASE).containsMatchIn(sentence)) s += 2
        val capWords = Regex("""\b[A-Z][a-z]{2,}\b""").findAll(sentence).count()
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
        aiGeneratedProb: Int = 10
    ): PageVerificationReport {
        val normHost = normalizeHost(host.ifBlank { url })
        val isOwnReputable = normHost.isNotBlank() && FokkSearchAggregator.isReputableDomain(normHost)
        val isLocalOrInternal = normHost.isBlank() || normHost == "localhost" || url.startsWith("epoch://")

        val externalSources = sources.filter { src ->
            val sh = normalizeHost(src.domain.ifBlank { src.url })
            sh.isNotBlank() && sh != normHost
        }.distinctBy { normalizeHost(it.domain.ifBlank { it.url }) }

        val reputableSources = externalSources.filter { src ->
            FokkSearchAggregator.isReputableDomain(normalizeHost(src.domain.ifBlank { src.url }))
        }

        val debunkSources = externalSources.filter { src ->
            val sh = normalizeHost(src.domain.ifBlank { src.url })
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
        val isSocialHost = normHost == "x.com" || normHost == "twitter.com" || normHost == "threads.net" || normHost == "reddit.com"
        val effectiveAuthor = author.ifBlank {
            if (isSocialHost) {
                Regex("""^https?://(?:www\.|mobile\.)?(?:x|twitter)\.com/([A-Za-z0-9_]{2,20})(?:/status/|$|\?)""", RegexOption.IGNORE_CASE)
                    .find(url)?.groupValues?.getOrNull(1)?.let { "@$it" }.orEmpty()
            } else {
                Regex("""\bBy\s+([A-Z][a-z]+(?:\s+[A-Z][a-z'-]+){1,2})\b""")
                    .find(bodyText.take(600))?.groupValues?.getOrNull(1).orEmpty()
            }
        }
        val effectivePublished = published.ifBlank {
            val dateRx = if (isSocialHost) {
                Regex("""\b(?:Jan|Feb|Mar|Apr|May|Jun|Jul|Aug|Sep|Oct|Nov|Dec)[a-z]*\s+\d{1,2},\s*\d{4}\b""", RegexOption.IGNORE_CASE)
            } else {
                Regex("""\b(?:Published|Updated|Posted)\s*:?\s+(?:[A-Za-z]{3,9}\s+\d{1,2},?\s+\d{4}|\d{1,2}\s+[A-Za-z]{3,9}\s+\d{4})""", RegexOption.IGNORE_CASE)
            }
            dateRx.find(bodyText.take(1800))?.value.orEmpty()
        }
        val looksSubstantial = bodyText.length >= 400 && !isLocalOrInternal
        if (looksSubstantial && effectiveAuthor.isBlank() && effectivePublished.isBlank() && !isOwnReputable) {
            flags += VerificationFlag(
                title = "No author or publish date found",
                detail = "Claims without named authorship or timestamps are harder to verify for currency.",
                severity = FlagSeverity.LOW
            )
        }

        // 7. Synthetic / AI-written cadence check
        if (aiGeneratedProb >= 65) {
            flags += VerificationFlag(
                title = "Likely AI-generated text ($aiGeneratedProb%)",
                detail = "Uniform phrasing patterns suggest synthetic writing — verify facts with primary sources.",
                severity = FlagSeverity.MEDIUM
            )
        }

        // 8. Independent corroboration check
        if (externalSources.isEmpty() && title.trim().length >= 16 && !isLocalOrInternal) {
            flags += VerificationFlag(
                title = "No independent corroboration found yet",
                detail = "Live search did not find other publishers confirming this exact headline.",
                severity = FlagSeverity.LOW
            )
        }

        // Extract top verifiable sentences and cross-check against retrieved sources
        val sentences = extractSentences(bodyText)
        val candidateClaims = sentences
            .sortedByDescending { scoreSentenceAsClaim(it) }
            .take(4)

        val checks = candidateClaims.map { claim ->
            val cTokens = contentTokens(claim)
            val cNums = numericTokens(claim)
            var bestSrc: CorroboratedSource? = null
            var bestOverlap = 0
            var bestNumMatch = 0
            var bestDisputed = false

            for (src in externalSources) {
                val srcText = "${src.title} ${src.snippet}"
                val sTokens = contentTokens(srcText)
                val overlap = cTokens.intersect(sTokens).size
                val numMatch = cNums.intersect(numericTokens(srcText)).size
                val disputed = DEBUNK_PATTERNS.containsMatchIn(srcText)
                val weighted = overlap + numMatch * 2 + if (disputed) 2 else 0
                val bestWeighted = bestOverlap + bestNumMatch * 2 + if (bestDisputed) 2 else 0
                if (weighted > bestWeighted) {
                    bestSrc = src
                    bestOverlap = overlap
                    bestNumMatch = numMatch
                    bestDisputed = disputed
                }
            }

            val pubName = bestSrc?.let {
                FokkSearchAggregator.cleanPublisherName(normalizeHost(it.domain.ifBlank { it.url }))
            }.orEmpty()
            val matchedUrl = bestSrc?.url.orEmpty()

            when {
                bestSrc != null && bestDisputed && bestOverlap >= 2 -> ClaimCheck(
                    claimText = claim,
                    status = ClaimStatus.DISPUTED,
                    matchedPublisher = pubName,
                    matchedUrl = matchedUrl,
                    reason = "Conflicting or fact-check warning on $pubName"
                )
                bestSrc != null && (bestOverlap >= 4 || (bestOverlap >= 2 && bestNumMatch >= 1)) -> ClaimCheck(
                    claimText = claim,
                    status = ClaimStatus.SUPPORTED,
                    matchedPublisher = pubName,
                    matchedUrl = matchedUrl,
                    reason = if (bestNumMatch >= 1) {
                        "Matched on $pubName ($bestOverlap terms, $bestNumMatch number${if (bestNumMatch == 1) "" else "s"})"
                    } else {
                        "Consistent with $pubName ($bestOverlap matching terms)"
                    }
                )
                bestSrc != null && bestOverlap >= 2 -> ClaimCheck(
                    claimText = claim,
                    status = ClaimStatus.PARTIAL,
                    matchedPublisher = pubName,
                    matchedUrl = matchedUrl,
                    reason = "Partial mention on $pubName — review details"
                )
                else -> ClaimCheck(
                    claimText = claim,
                    status = ClaimStatus.UNVERIFIED,
                    matchedPublisher = "",
                    matchedUrl = "",
                    reason = "No matching coverage in retrieved sources"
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

        // Compute transparent deterministic score (honest — never inflates unverified claims)
        var score = if (isOwnReputable) 72 else 52
        score += (reputableSources.size * 8).coerceAtMost(24)
        score += ((externalSources.size - reputableSources.size).coerceAtLeast(0) * 3).coerceAtMost(9)
        if (effectiveAuthor.isNotBlank()) score += 4
        if (effectivePublished.isNotBlank()) score += 3
        val supportedCount = checks.count { it.status == ClaimStatus.SUPPORTED }
        score += (supportedCount * 3).coerceAtMost(9)

        flags.forEach { flag ->
            score -= when (flag.severity) {
                FlagSeverity.HIGH -> 26
                FlagSeverity.MEDIUM -> 12
                FlagSeverity.LOW -> 5
            }
        }
        val finalScore = score.coerceIn(8, 96)

        val (verdict, tone) = when {
            debunkSources.isNotEmpty() || flags.count { it.severity == FlagSeverity.HIGH } >= 2 ->
                "Needs Caution" to VerdictTone.RISK
            finalScore >= 80 && (reputableSources.isNotEmpty() || isOwnReputable) ->
                "Corroborated" to VerdictTone.GOOD
            finalScore >= 65 ->
                "Mostly Consistent" to VerdictTone.GOOD
            finalScore >= 46 ->
                "Mixed Signals" to VerdictTone.CAUTION
            else ->
                "Needs Caution" to VerdictTone.RISK
        }.let { (v, t) ->
            if (externalSources.isEmpty() && flags.none { it.severity == FlagSeverity.HIGH } && !isOwnReputable) {
                "Unverified" to VerdictTone.NEUTRAL
            } else {
                v to t
            }
        }

        val summaryLine = when {
            debunkSources.isNotEmpty() ->
                "Independent results include fact-check or misleading-claim warnings — read carefully before trusting."
            reputableSources.size >= 2 ->
                "Backed by ${reputableSources.size} recognized publishers across ${externalSources.size} independent sources."
            externalSources.isNotEmpty() ->
                "Found ${externalSources.size} independent source${if (externalSources.size == 1) "" else "s"} covering this topic${if (reputableSources.isEmpty()) " (none major newsrooms)" else ""}."
            isOwnReputable ->
                "Published on a recognized outlet; no additional cross-source matches retrieved yet."
            else ->
                "Could not independently corroborate this page from live search results."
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
            citationChain = verifyIntel.citationChain,
            recycledWarning = verifyIntel.recycledWarning
        )
    }
}

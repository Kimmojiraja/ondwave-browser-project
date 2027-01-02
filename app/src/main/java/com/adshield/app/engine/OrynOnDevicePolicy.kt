package com.adshield.app.engine

import java.util.Locale

/**
 * Pure-Kotlin policy and prompt-budgeting rules for on-device Gemini Nano (Android AICore).
 *
 * Kept strictly Android-free so every chunking rule, context budget, bullet parser,
 * and throttle classification is unit-testable on the JVM without device hardware.
 */
object OrynOnDevicePolicy {

    /** Conservative char ceiling (~2,600 English tokens) leaving headroom inside AICore's ~4K window. */
    const val SUMMARIZER_MAX_CHUNK_CHARS = 10_500

    /** Minimum input characters required by ML Kit Summarization ARTICLE mode. */
    const val SUMMARIZER_MIN_ARTICLE_CHARS = 400

    /** Conservative prompt ceiling (~2,400 tokens) reserving ~1,600 tokens for model output. */
    const val PROMPT_MAX_INPUT_CHARS = 9_400

    /** Stable numeric GenAiException error codes documented by Google AICore / ML Kit GenAI. */
    const val ERR_BUSY = 9
    const val ERR_BATTERY_QUOTA = 27
    const val ERR_BACKGROUND_BLOCKED = 30
    const val ERR_REQUEST_TOO_LARGE = 6
    const val ERR_FEATURE_NOT_FOUND = 606

    enum class ErrorDisposition {
        /** Transient contention — short cooldown (~15s), fall back to deterministic output. */
        BUSY_COOLDOWN,
        /** OS battery/thermal rolling quota hit — longer cooldown (~60 min), fall back cleanly. */
        BATTERY_COOLDOWN,
        /** Foreground-only violation — skip silently without tripping device-unsupported state. */
        BACKGROUND_SKIP,
        /** Hardware/OS does not provision this feature — mark unavailable until explicit refresh. */
        FEATURE_UNAVAILABLE,
        /** Input overflowed the local window — trim and retry or fall back. */
        TOO_LARGE,
        /** Generic failure — fall back to deterministic extraction without crashing. */
        FALLBACK
    }

    enum class BulletTarget {
        ONE_BULLET,
        TWO_BULLETS,
        THREE_BULLETS
    }

    data class SummarizerPlan(
        val isConversation: Boolean,
        val bulletTarget: BulletTarget,
        val chunks: List<String>
    )

    /**
     * Classifies an AICore / GenAiException error code & message into a recovery disposition.
     */
    fun classifyGenAiError(errorCode: Int, message: String?): ErrorDisposition {
        val msg = message.orEmpty().lowercase(Locale.ROOT)
        return when {
            errorCode == ERR_BATTERY_QUOTA || msg.contains("battery") && msg.contains("quota") ->
                ErrorDisposition.BATTERY_COOLDOWN
            errorCode == ERR_BACKGROUND_BLOCKED || msg.contains("background") && msg.contains("block") ->
                ErrorDisposition.BACKGROUND_SKIP
            errorCode == ERR_BUSY || msg.contains("service is busy") || msg.contains("error_code: 9") ->
                ErrorDisposition.BUSY_COOLDOWN
            errorCode == ERR_FEATURE_NOT_FOUND ||
                msg.contains("feature not found") ||
                msg.contains("not available on this device") ||
                msg.contains("unlocked bootloader") ||
                msg.contains("aicore") && msg.contains("not installed") ->
                ErrorDisposition.FEATURE_UNAVAILABLE
            errorCode == ERR_REQUEST_TOO_LARGE || msg.contains("too large") || msg.contains("token limit") ->
                ErrorDisposition.TOO_LARGE
            else -> ErrorDisposition.FALLBACK
        }
    }

    /**
     * Builds a safe chunk plan for ML Kit's Summarizer API, or returns null when the text is
     * too short for ARTICLE mode (caller should route short posts to Prompt API or deterministic extraction).
     */
    fun planSummarization(
        rawText: String,
        isConversation: Boolean,
        maxChunks: Int = 2,
        maxChunkChars: Int = SUMMARIZER_MAX_CHUNK_CHARS
    ): SummarizerPlan? {
        val clean = rawText.replace(Regex("""[ \t]+"""), " ")
            .replace(Regex("""\n{3,}"""), "\n\n")
            .trim()
        if (clean.isEmpty()) return null
        if (!isConversation && clean.length < SUMMARIZER_MIN_ARTICLE_CHARS) return null

        val chunks = chunkForNano(clean, maxChunkChars = maxChunkChars, maxChunks = maxChunks)
        val bullets = when {
            clean.length < 900 -> BulletTarget.TWO_BULLETS
            else -> BulletTarget.THREE_BULLETS
        }
        return SummarizerPlan(
            isConversation = isConversation,
            bulletTarget = bullets,
            chunks = chunks
        )
    }

    /**
     * Splits text into boundary-aware chunks (paragraph -> sentence -> whitespace) so Gemini Nano
     * never receives truncated mid-word sentences or exceeds its local token budget.
     */
    fun chunkForNano(
        text: String,
        maxChunkChars: Int = SUMMARIZER_MAX_CHUNK_CHARS,
        maxChunks: Int = 2
    ): List<String> {
        val clean = text.trim()
        if (clean.isEmpty()) return emptyList()
        if (maxChunkChars <= 0 || maxChunks <= 0) return emptyList()
        if (clean.length <= maxChunkChars) return listOf(clean)

        val chunks = mutableListOf<String>()
        var cursor = 0
        while (cursor < clean.length && chunks.size < maxChunks) {
            val hardEnd = (cursor + maxChunkChars).coerceAtMost(clean.length)
            if (hardEnd >= clean.length) {
                val tail = clean.substring(cursor).trim()
                if (tail.isNotEmpty()) chunks.add(tail)
                break
            }
            val slice = clean.substring(cursor, hardEnd)
            val minBreak = (maxChunkChars * 0.55).toInt()
            val paraBreak = slice.lastIndexOf("\n\n").takeIf { it >= minBreak }
            val sentBreak = Regex("""[.!?]\s+""").findAll(slice)
                .map { it.range.last + 1 }
                .lastOrNull { it >= minBreak }
            val spaceBreak = slice.lastIndexOf(' ').takeIf { it >= minBreak }
            val cutLen = paraBreak ?: sentBreak ?: spaceBreak ?: maxChunkChars
            val part = clean.substring(cursor, cursor + cutLen).trim()
            if (part.isNotEmpty()) chunks.add(part)
            cursor += cutLen
            while (cursor < clean.length && clean[cursor].isWhitespace()) cursor++
        }
        return chunks
    }

    /**
     * Parses ML Kit Summarization bullet output into clean, deduplicated takeaway lines.
     */
    fun parseNanoSummaryToBullets(raw: String, maxBullets: Int = 4): List<String> {
        if (raw.isBlank()) return emptyList()
        val lines = raw.lines()
            .map { line ->
                line.trim()
                    .replace(Regex("""^(?:[-*•▪◦]+|\d+[.)])\s*"""), "")
                    .replace("**", "")
                    .replace("__", "")
                    .trim()
            }
            .filter { it.length >= 18 }

        val candidates = if (lines.size >= 2) {
            lines
        } else {
            raw.trim()
                .replace(Regex("""\s+"""), " ")
                .split(Regex("""(?<=[.!?])\s+"""))
                .map { it.trim().replace("**", "") }
                .filter { it.length >= 18 }
        }

        val seen = HashSet<String>()
        val result = mutableListOf<String>()
        for (item in candidates) {
            val fingerprint = item.lowercase(Locale.ROOT).replace(Regex("""[^a-z0-9]+"""), "")
            if (fingerprint.length < 12) continue
            if (seen.add(fingerprint)) {
                result.add(item)
            }
            if (result.size >= maxBullets) break
        }
        return result
    }

    /**
     * Compact prompt for generating a crisp 2-sentence executive lead strictly from verified bullets.
     */
    fun buildExecutiveLeadPrompt(
        title: String,
        publisher: String,
        bullets: List<String>,
        fallbackExcerpt: String = ""
    ): String {
        val basis = if (bullets.isNotEmpty()) {
            bullets.take(4).joinToString("\n") { "- ${it.take(320)}" }
        } else {
            fallbackExcerpt.replace(Regex("""\s+"""), " ").trim().take(2_400)
        }
        return buildString {
            append("Write exactly 2 crisp, plain-English sentences summarizing the core point and why it matters.\n")
            append("Rules: Use ONLY facts in the notes below. Do not invent names, dates, or quotes. ")
            append("No bullets, no heading, no preamble like 'This article says', no emojis.\n\n")
            if (title.isNotBlank()) append("Title: ").append(title.take(180)).append('\n')
            if (publisher.isNotBlank()) append("Source: ").append(publisher.take(80)).append('\n')
            append("Notes:\n").append(basis.take(3_600))
        }.take(PROMPT_MAX_INPUT_CHARS)
    }

    /**
     * Compact prompt for short pages (< 400 chars, e.g. social posts or brief video descriptions)
     * that cannot invoke ML Kit Summarization ARTICLE mode.
     */
    fun buildShortPageSummaryPrompt(
        title: String,
        publisher: String,
        text: String
    ): String = buildString {
        append("Summarize this short post clearly in 2 plain sentences using ONLY facts explicitly present.\n")
        append("Do not invent background claims or speculation. No preamble, no emojis, no markdown headings.\n\n")
        if (title.isNotBlank()) append("Title: ").append(title.take(180)).append('\n')
        if (publisher.isNotBlank()) append("Platform: ").append(publisher.take(60)).append('\n')
        append("Post:\n").append(text.replace(Regex("""\s+"""), " ").trim().take(2_400))
    }.take(PROMPT_MAX_INPUT_CHARS)

    /**
     * Compact prompt for reading-depth rewrites (ELI5 / Deep Dive) on Gemini Nano.
     */
    fun buildDepthRewritePrompt(
        isEli5: Boolean,
        title: String,
        publisher: String,
        pageContext: String
    ): String {
        val excerpt = pageContext.replace(Regex("""\s+"""), " ").trim().take(6_200)
        return buildString {
            if (isEli5) {
                append("Explain this clearly in everyday plain English using 3 short bullet points.\n")
                append("Avoid jargon (define unavoidable terms in parentheses). ")
                append("Use ONLY facts from the text below; never guess missing details. No emojis, no intro line.\n\n")
            } else {
                append("Provide a sharp 3-bullet analytical deep dive: why it matters, key incentives or trade-offs, and what to watch next.\n")
                append("Start each bullet with a bold 2-4 word label like **Core Dynamic:**. ")
                append("Stay strictly grounded in the text below; never invent statistics or events. No emojis, no intro line.\n\n")
            }
            if (title.isNotBlank()) append("Title: ").append(title.take(160)).append('\n')
            if (publisher.isNotBlank()) append("Source: ").append(publisher.take(70)).append('\n')
            append("Text:\n").append(excerpt)
        }.take(PROMPT_MAX_INPUT_CHARS)
    }

    /**
     * Budgeted, anti-hallucination follow-up prompt tuned for Gemini Nano's ~4K window.
     */
    fun buildGroundedFollowUpPrompt(
        question: String,
        pageTitle: String,
        pagePublisher: String,
        pageExcerpt: String,
        webSnippets: List<String>,
        recentTurns: List<Pair<String, String>> = emptyList()
    ): String {
        val cleanQ = question.replace(Regex("""\s+"""), " ").trim().take(280)
        val header = buildString {
            append("Answer the question directly in 2 to 4 clear, factual sentences.\n")
            append("Rules: Use the page text, web findings, and recent follow-up turns naturally. When the user reacts to or follows up on the last turn, stay on that last turn's subject instead of resetting to the page title. ")
            append("Do not invent scores, dates, quotes, or plot details. Never blend one title's facts onto another. ")
            append("If an exact live detail is missing from the notes, state plainly what is known and what is unconfirmed. ")
            append("Never mention 'snippets', 'provided text', or 'sources you provided', and never tell the user to supply a source. Zero emojis, zero markdown headings.\n\n")
            if (pageTitle.isNotBlank()) append("Page: ").append(pageTitle.take(140))
            if (pagePublisher.isNotBlank()) append(" (").append(pagePublisher.take(60)).append(")")
            append("\n\n")
        }
        val footer = "\nQuestion: $cleanQ"
        val budget = (PROMPT_MAX_INPUT_CHARS - header.length - footer.length - 64).coerceAtLeast(800)
        val histBudget = if (recentTurns.isNotEmpty()) (budget * 0.16).toInt().coerceAtMost(900) else 0
        val webBudget = if (webSnippets.isNotEmpty()) ((budget - histBudget) * 0.55).toInt() else 0
        val pageBudget = (budget - histBudget - webBudget).coerceAtLeast(400)

        val body = buildString {
            if (recentTurns.isNotEmpty() && histBudget > 100) {
                var used = 0
                val histLines = mutableListOf<String>()
                for ((u, a) in recentTurns.takeLast(2)) {
                    val line = "U: ${u.replace(Regex("""\s+"""), " ").take(140)}\nA: ${a.replace(Regex("""\s+"""), " ").take(240)}\n"
                    if (used + line.length > histBudget) break
                    histLines.add(line)
                    used += line.length
                }
                if (histLines.isNotEmpty()) {
                    append("Recent follow-up turns:\n")
                    histLines.forEach { append(it) }
                    append('\n')
                }
            }
            val cleanPage = pageExcerpt.replace(Regex("""\s+"""), " ").trim().take(pageBudget)
            if (cleanPage.isNotBlank()) {
                append("Page text:\n").append(cleanPage).append("\n\n")
            }
            if (webSnippets.isNotEmpty() && webBudget > 0) {
                append("Web findings:\n")
                var used = 0
                for (sn in webSnippets.take(5)) {
                    val line = "- ${sn.replace(Regex("""\s+"""), " ").trim().take(360)}\n"
                    if (used + line.length > webBudget) break
                    append(line)
                    used += line.length
                }
            }
        }
        return (header + body + footer).take(PROMPT_MAX_INPUT_CHARS)
    }

    /**
     * Budgeted interactive research prompt for Oryn AI Home & page chat on Gemini Nano.
     * Enforces strict char budgeting so AICore never fails with REQUEST_TOO_LARGE.
     */
    fun buildGroundedResearchPrompt(
        userQuery: String,
        deviceDate: String,
        pageTitle: String,
        pagePublisher: String,
        pageExcerpt: String,
        sourceLines: List<String>,
        epochMemory: String = "",
        recentTurns: List<Pair<String, String>> = emptyList()
    ): String {
        val cleanQ = userQuery.replace(Regex("""\s+"""), " ").trim().take(340)
        val header = buildString {
            append("You are Oryn AI running privately on-device. Today: $deviceDate.\n")
            append("Answer clearly, concisely, and accurately in clean Markdown (short paragraphs or crisp bullets).\n")
            append("Rules: Ground factual claims in the page text and numbered web sources below; cite inline as [1], [2]. ")
            append("Never invent live scores, news events, quotes, stats, or blend attributes across unrelated titles. ")
            append("Never print internal labels like 'Web sources' or 'Page text'. Zero emojis.\n")
            append("End with one line: SUGGESTED_FOLLOWUPS: Question 1 | Question 2 | Question 3\n\n")
        }
        val footer = "\nUser question: $cleanQ"
        val remaining = (PROMPT_MAX_INPUT_CHARS - header.length - footer.length - 80).coerceAtLeast(1_000)
        val srcBudget = if (sourceLines.isNotEmpty()) (remaining * 0.48).toInt() else 0
        val pageBudget = if (pageExcerpt.isNotBlank()) (remaining * 0.34).toInt() else 0
        val memBudget = if (epochMemory.isNotBlank()) (remaining * 0.10).toInt().coerceAtMost(900) else 0
        val histBudget = (remaining - srcBudget - pageBudget - memBudget).coerceAtLeast(0).coerceAtMost(900)

        val body = buildString {
            if (recentTurns.isNotEmpty() && histBudget > 120) {
                var used = 0
                val histLines = mutableListOf<String>()
                for ((u, a) in recentTurns.takeLast(2)) {
                    val line = "U: ${u.replace(Regex("""\s+"""), " ").take(140)}\nA: ${a.replace(Regex("""\s+"""), " ").take(220)}\n"
                    if (used + line.length > histBudget) break
                    histLines.add(line)
                    used += line.length
                }
                if (histLines.isNotEmpty()) {
                    append("Recent conversation:\n")
                    histLines.forEach { append(it) }
                    append('\n')
                }
            }
            if (pageTitle.isNotBlank() || pageExcerpt.isNotBlank()) {
                append("Active page: ").append(pageTitle.take(140))
                if (pagePublisher.isNotBlank()) append(" (").append(pagePublisher.take(60)).append(")")
                append('\n')
                if (pageExcerpt.isNotBlank() && pageBudget > 80) {
                    append(pageExcerpt.replace(Regex("""\s+"""), " ").trim().take(pageBudget)).append('\n')
                }
                append('\n')
            }
            if (sourceLines.isNotEmpty() && srcBudget > 120) {
                append("Sources:\n")
                var used = 0
                for (s in sourceLines.take(6)) {
                    val line = s.replace(Regex("""\s+"""), " ").trim().take(420) + "\n"
                    if (used + line.length > srcBudget) break
                    append(line)
                    used += line.length
                }
                append('\n')
            }
            if (epochMemory.isNotBlank() && memBudget > 80) {
                append("Saved memory:\n").append(epochMemory.replace(Regex("""\s+"""), " ").trim().take(memBudget)).append("\n\n")
            }
        }
        return (header + body + footer).take(PROMPT_MAX_INPUT_CHARS)
    }

    /**
     * Strips conversational filler, echoed prompt headers, and internal control sentinels
     * Gemini Nano occasionally surfaces despite compact prompt instructions.
     */
    fun cleanNanoOutput(raw: String): String {
        var s = raw.trim()
            .replace(
                Regex(
                    """^(?:(?:Sure|Certainly|Of course)[,!.]?\s*|Here(?:'s|\s+is)\s+(?:a|the)\s+(?:concise\s+|brief\s+|short\s+)?(?:summary|explanation|overview|answer)[^:\n]*:\s*)+""",
                    RegexOption.IGNORE_CASE
                ),
                ""
            )
            .replace(
                Regex(
                    """(?im)^(?:Recent conversation|Recent follow-up turns|Page text|Active page|Sources|Web findings|Saved memory|Notes|User question|Question|Answer)\s*:\s*(?:\r?\n)?"""
                ),
                ""
            )
            .replace(Regex("""(?im)^[UA]:\s*(?=\S)"""), "")
            .replace(Regex("""(?im)^\s*(?:Do not|Never)\s+(?:invent|mention|print)\b[^\n]*(?:\r?\n|\z)"""), "")
            .replace(Regex("""<\|(?:eot_id|im_end|end_of_text|endoftext)\|>|<｜end▁of▁sentence｜>"""), "")
            .trim()
        // Drop internal sentinel replies or trailing prompt-header artifacts cleanly
        val firstLine = s.lineSequence().firstOrNull { it.trim().isNotBlank() }?.trim().orEmpty()
        if (s.length <= 160 && Regex(
                """^(?:[*_`"'()\[\]\s]|__)*(?:NEED[_\s]?WEB|NEEDWEB|MISSING)(?:[*_`"'()\[\].!]*)(?:\s*[:\-–—].*)?$""",
                RegexOption.IGNORE_CASE
            ).matches(firstLine) && s.lines().count { it.isNotBlank() } <= 2
        ) {
            return ""
        }
        return s
    }
}

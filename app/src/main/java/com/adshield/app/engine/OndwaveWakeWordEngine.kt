package com.adshield.app.engine

import java.util.Locale

/**
 * Zero-cost, on-device wake-word detector for ondwave Flows.
 *
 * Designed for foreground hands-free activation inside the browser (like Siri/Alexa short
 * trigger phrases) without cloud audio uploads or paid SDKs.
 *
 * Supports explicit wake phrases ("Hey Flows", "Hey Wave", "Hey Oryn", "OK Flows", "Ondwave")
 * AND a smart short "Hey <browser verb> ..." trigger gated strictly to real browser actions so
 * casual conversation ("hey look at that", "hey how are you") never hijacks the mic.
 */
object OndwaveWakeWordEngine {

    enum class WakePhrase(
        val id: String,
        val displayLabel: String,
        val shortName: String,
        val phrases: List<String>
    ) {
        HEY_FLOWS(
            id = "hey_flows",
            displayLabel = "Hey Flows",
            shortName = "Flows",
            phrases = listOf("hey flows", "hey flow", "hey oryn")
        ),
        HEY_WAVE(
            id = "hey_wave",
            displayLabel = "Hey Wave",
            shortName = "Wave",
            phrases = listOf("hey wave", "hey waves")
        ),
        OK_FLOWS(
            id = "ok_flows",
            displayLabel = "OK Flows",
            shortName = "Flows",
            phrases = listOf("okay flows", "ok flows", "okay flow", "ok flow")
        ),
        ONDWAVE(
            id = "ondwave",
            displayLabel = "Ondwave",
            shortName = "Ondwave",
            phrases = listOf("hey ondwave", "ondwave", "on wave")
        );

        companion object {
            fun fromId(id: String?): WakePhrase =
                values().firstOrNull { it.id.equals(id, ignoreCase = true) } ?: HEY_FLOWS
        }
    }

    // Strict allowlist of first verbs after bare "hey ..." so ambient chatter is ignored.
    private val BARE_HEY_COMMAND_VERBS = setOf(
        "open", "search", "go", "scroll", "play", "pause", "mute", "unmute",
        "close", "new", "dark", "light", "reload", "refresh", "back", "forward",
        "home", "find", "hide", "read", "show", "switch", "volume", "speed",
        "bookmark", "save", "watch", "stop", "skip", "next", "previous", "prev",
        "summarize", "verify", "ask", "clean", "focus", "zoom", "copy", "share"
    )

    private val BARE_HEY_RX = Regex("""^(?:hey|hay)\s+([a-z]+)(?:\s+(.*))?$""")

    data class WakeMatch(
        val matchedPhrase: String,
        val commandAfterWake: String
    ) {
        val hasInlineCommand: Boolean
            get() = commandAfterWake.isNotBlank()
    }

    /**
     * Checks a partial or final speech transcript for the selected wake phrase, common
     * aliases ("hey flows", "hey wave", "hey ondwave", "hey oryn", "ok flows"), or a
     * strict bare "hey <browserCommandVerb> ..." utterance.
     */
    fun detectWake(rawTranscript: String, wakePhrase: WakePhrase): WakeMatch? {
        val cleaned = rawTranscript.trim()
        if (cleaned.isBlank()) return null
        val lower = cleaned.lowercase(Locale.ROOT)
            .replace(Regex("""[.,!?;:]+"""), " ")
            .replace(Regex("""\s+"""), " ")
            .trim()

        // Match selected wake phrase longest-first first
        val ordered = (wakePhrase.phrases + WakePhrase.values().flatMap { it.phrases })
            .distinct()
            .sortedByDescending { it.length }
        for (alias in ordered) {
            val rx = Regex("""(?:^|\s)""" + Regex.escape(alias) + """(?:\s+(.*))?$""")
            val m = rx.find(lower) ?: continue
            val tail = m.groupValues.getOrNull(1).orEmpty()
                .replace(Regex("""^(?:please|um|uh|now|can you|could you)\s+"""), "")
                .trim()
            return WakeMatch(
                matchedPhrase = wakePhrase.displayLabel,
                commandAfterWake = tail
            )
        }

        // Smart short "hey <verb> ..." trigger (e.g. "hey open youtube", "hey scroll down")
        val bareMatch = BARE_HEY_RX.find(lower)
        if (bareMatch != null) {
            val firstWord = bareMatch.groupValues[1]
            val rest = bareMatch.groupValues.getOrNull(2).orEmpty().trim()
            if (firstWord in BARE_HEY_COMMAND_VERBS) {
                // Reject conversational false positives like "hey look", "hey stop that" with vague pronouns
                val cmd = if (rest.isNotBlank()) "$firstWord $rest" else firstWord
                if (firstWord == "home" || firstWord == "back" || firstWord == "forward" ||
                    firstWord == "reload" || firstWord == "refresh" || firstWord == "pause" ||
                    firstWord == "play" || firstWord == "mute" || firstWord == "unmute" ||
                    firstWord == "stop" || firstWord == "dark" || firstWord == "light" ||
                    rest.isNotBlank()
                ) {
                    return WakeMatch(matchedPhrase = "Hey", commandAfterWake = cmd)
                }
            }
        }
        return null
    }

    /**
     * Returns whether any built-in wake phrase matches (used for stripping wake prefixes
     * even inside typed or voice-captured command text).
     */
    fun stripAnyWakePrefix(rawInput: String): String {
        val trimmed = rawInput.trim()
        if (trimmed.isBlank()) return ""
        val lower = trimmed.lowercase(Locale.ROOT)
        val allAliases = WakePhrase.values()
            .flatMap { it.phrases }
            .sortedByDescending { it.length }
        for (alias in allAliases) {
            val rx = Regex("""^""" + Regex.escape(alias) + """[\s,.:;!-]+(.+)$""")
            val m = rx.find(lower) ?: continue
            val tailLen = m.groupValues[1].length
            return trimmed.substring((trimmed.length - tailLen).coerceAtLeast(0)).trim()
        }
        val bareStrip = Regex("""^(?:hey|hay)[\s,.:;!-]+([a-z]+.*)$""", RegexOption.IGNORE_CASE).find(trimmed)
        if (bareStrip != null) {
            val tail = bareStrip.groupValues[1].trim()
            val firstWord = tail.substringBefore(' ').lowercase(Locale.ROOT)
            if (firstWord in BARE_HEY_COMMAND_VERBS) return tail
        }
        return trimmed
    }
}

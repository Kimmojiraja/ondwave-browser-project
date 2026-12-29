package com.adshield.app.engine

import java.util.Locale

/**
 * Zero-cost, on-device wake-word detector for ondwave Flows.
 *
 * Designed for foreground hands-free activation inside the browser (like Siri/Alexa short
 * trigger phrases) without cloud audio uploads or paid SDKs.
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
            phrases = listOf("hey flows", "hey flow", "hay flows", "hay flow", "a flows", "he flows", "hey floss")
        ),
        HEY_WAVE(
            id = "hey_wave",
            displayLabel = "Hey Wave",
            shortName = "Wave",
            phrases = listOf("hey wave", "hey waves", "hay wave", "a wave", "hey wade")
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
            phrases = listOf("hey ondwave", "hey on wave", "ondwave", "on wave", "ond wave", "own wave")
        );

        companion object {
            fun fromId(id: String?): WakePhrase =
                values().firstOrNull { it.id.equals(id, ignoreCase = true) } ?: HEY_FLOWS
        }
    }

    data class WakeMatch(
        val matchedPhrase: String,
        val commandAfterWake: String
    ) {
        val hasInlineCommand: Boolean
            get() = commandAfterWake.isNotBlank()
    }

    /**
     * Checks a partial or final speech transcript for the selected wake phrase.
     * Supports both wake-only ("Hey Flows") and one-breath commands ("Hey Flows, open YouTube").
     */
    fun detectWake(rawTranscript: String, wakePhrase: WakePhrase): WakeMatch? {
        val cleaned = rawTranscript.trim()
        if (cleaned.isBlank()) return null
        val lower = cleaned.lowercase(Locale.ROOT)
            .replace(Regex("""[.,!?;:]+"""), " ")
            .replace(Regex("""\s+"""), " ")
            .trim()

        // Match longest alias first so "hey ondwave" wins over "ondwave"
        val ordered = wakePhrase.phrases.sortedByDescending { it.length }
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
        return trimmed
    }
}

package com.adshield.app.engine

import java.util.Locale

/**
 * 100% on-device, zero-API-cost deterministic voice & text command router for ondwave Flows.
 *
 * Maps natural spoken or typed commands straight onto ondwave's built-in automation, Focus Lock,
 * Halo, Reader Mode, Epoch, Shield, Veil, and navigation actions. Anything open-ended falls back
 * cleanly to [VoiceIntent.AskOryn] so the unified Flows Hub handles both commands and Q&A.
 */
object OndwaveVoiceCommandEngine {

    sealed class VoiceIntent(val confirmationLabel: String) {
        data class RunTemplate(val templateId: String, val label: String) : VoiceIntent(label)
        data class SetFlowsMaster(val enabled: Boolean) :
            VoiceIntent(if (enabled) "Flows resumed" else "All Flows paused")
        data class FocusLockFor(val durationMs: Long, val untilMidnight: Boolean = false, val label: String) :
            VoiceIntent(label)
        data class SetVideoSpeed(val speed: Double) : VoiceIntent("Video speed set to ${speed}×")
        object HideShortForm : VoiceIntent("Hiding Reels, Shorts & feeds")
        object RemoveClutter : VoiceIntent("Hiding popups & cookie banners")
        object OpenReaderMode : VoiceIntent("Opening Reader Mode")
        data class SetDarkTheme(val dark: Boolean) :
            VoiceIntent(if (dark) "Night mode on" else "Day mode on")
        object SaveEpochSnapshot : VoiceIntent("Saving Epoch snapshot")
        object CleanAndCopyLink : VoiceIntent("Clean link copied")
        object BurnCurrentSite : VoiceIntent("Site cookies & storage cleared")
        data class SetShieldEnabled(val enabled: Boolean) :
            VoiceIntent(if (enabled) "Shield turned on" else "Shield turned off")
        data class OpenFeature(val feature: BrowserFeature, val label: String) : VoiceIntent(label)
        data class OpenUrl(val url: String) : VoiceIntent("Opening $url")
        object OpenCreateFlow : VoiceIntent("Opening New Flow builder")
        data class AskOryn(val query: String) : VoiceIntent("Sending to Oryn AI")
    }

    enum class BrowserFeature {
        EPOCH,
        FOCUS_LOCK,
        HALO,
        DOWNLOADS,
        HISTORY,
        BOOKMARKS,
        SPORTS,
        SPLIT_SCREEN,
        NEW_TAB,
        PRIVATE_TAB,
        VEIL,
        MY_FLOWS,
        TEMPLATES,
        ACTIVITY
    }

    private val KNOWN_SITE_ALIASES = mapOf(
        "youtube" to "https://m.youtube.com",
        "instagram" to "https://www.instagram.com",
        "reddit" to "https://www.reddit.com",
        "twitter" to "https://x.com",
        "x" to "https://x.com",
        "wikipedia" to "https://en.wikipedia.org",
        "github" to "https://github.com",
        "amazon" to "https://www.amazon.in",
        "flipkart" to "https://www.flipkart.com",
        "google" to "https://www.google.com",
        "spotify" to "https://open.spotify.com",
        "netflix" to "https://www.netflix.com"
    )

    fun parseCommand(rawInput: String): VoiceIntent {
        val trimmed = rawInput.trim()
        if (trimmed.isBlank()) return VoiceIntent.AskOryn("")
        val t = trimmed.lowercase(Locale.ROOT)
            .replace(Regex("""[^\w\s./:]"""), " ")
            .replace(Regex("""\s+"""), " ")
            .trim()

        // 1. Flow master & builder commands
        if (t.matches(Regex("""^(pause|stop|disable|mute)\s+(all\s+)?flows?$"""))) {
            return VoiceIntent.SetFlowsMaster(false)
        }
        if (t.matches(Regex("""^(resume|start|enable|unpause)\s+(all\s+)?flows?$"""))) {
            return VoiceIntent.SetFlowsMaster(true)
        }
        if (t.contains("create flow") || t.contains("new flow") || t.contains("add flow") || t.contains("make a flow")) {
            return VoiceIntent.OpenCreateFlow
        }
        if (t == "my flows" || t == "show flows" || t == "list flows") {
            return VoiceIntent.OpenFeature(BrowserFeature.MY_FLOWS, "Opening My Flows")
        }
        if (t == "templates" || t == "show templates" || t == "flow templates") {
            return VoiceIntent.OpenFeature(BrowserFeature.TEMPLATES, "Opening Flow templates")
        }
        if (t == "activity" || t == "flow activity" || t == "flow log" || t == "automation log") {
            return VoiceIntent.OpenFeature(BrowserFeature.ACTIVITY, "Opening Flow activity")
        }

        // 2. Built-in Flow template triggers
        if (t.contains("cinema night") || t.contains("movie mode") || t.contains("theater mode") || t.contains("theatre mode")) {
            return VoiceIntent.RunTemplate("cinema_night", "Cinema Night activated")
        }
        if (t.contains("night study") || t.contains("study calm") || t.contains("study mode")) {
            return VoiceIntent.RunTemplate("night_calm", "Night Study Calm activated")
        }
        if (t.contains("deep reader") || t.contains("deep focus reader")) {
            return VoiceIntent.RunTemplate("deep_reader", "Deep Focus Reader activated")
        }

        // 3. Focus Lock timed commands
        if (t.contains("focus") && (t.contains("midnight") || t.contains("tonight"))) {
            return VoiceIntent.FocusLockFor(0L, untilMidnight = true, label = "Focus locked until midnight")
        }
        val focusMatch = Regex("""(?:lock\s+)?focus(?:\s+lock)?\s+(?:for\s+)?(\d{1,3})\s*(h|hr|hrs|hour|hours|m|min|mins|minute|minutes)\b""").find(t)
        if (focusMatch != null) {
            val amount = focusMatch.groupValues[1].toLongOrNull() ?: 1L
            val unit = focusMatch.groupValues[2]
            val isHours = unit.startsWith("h")
            val clamped = if (isHours) amount.coerceIn(1L, 12L) else amount.coerceIn(5L, 240L)
            val ms = if (isHours) clamped * 3_600_000L else clamped * 60_000L
            val label = if (isHours) "Focus locked for ${clamped}h" else "Focus locked for ${clamped}m"
            return VoiceIntent.FocusLockFor(ms, untilMidnight = false, label = label)
        }
        if (t == "focus lock" || t == "open focus lock" || t == "open focus" || t == "show focus lock") {
            return VoiceIntent.OpenFeature(BrowserFeature.FOCUS_LOCK, "Opening Focus Lock")
        }

        // 4. Playback speed
        val speedMatch = Regex("""(?:speed|playback|play(?:\s+at)?)\s*(?:to|at)?\s*(1\.25|1\.5|1\.50|2|2\.0|1|1\.0)\s*x?""").find(t)
        if (speedMatch != null) {
            val spd = speedMatch.groupValues[1].toDoubleOrNull() ?: 1.0
            return VoiceIntent.SetVideoSpeed(spd)
        }
        if (t.contains("normal speed")) return VoiceIntent.SetVideoSpeed(1.0)
        if (t.contains("double speed")) return VoiceIntent.SetVideoSpeed(2.0)

        // 5. Cosmetic / Reading / Privacy commands
        if (t.contains("hide shorts") || t.contains("block shorts") || t.contains("hide reels") || t.contains("block reels") || t.contains("clean feed")) {
            return VoiceIntent.HideShortForm
        }
        if (t.contains("remove popup") || t.contains("hide popup") || t.contains("remove clutter") || t.contains("hide cookie") || t.contains("close cookie")) {
            return VoiceIntent.RemoveClutter
        }
        if (t.contains("reader mode") || t.contains("open reader") || t.contains("read mode") || t == "clean article") {
            return VoiceIntent.OpenReaderMode
        }
        if (t.contains("dark mode") || t.contains("night mode") || t == "go dark") {
            return VoiceIntent.SetDarkTheme(true)
        }
        if (t.contains("light mode") || t.contains("day mode") || t.contains("daylight mode") || t == "go light") {
            return VoiceIntent.SetDarkTheme(false)
        }
        if (t.contains("save snapshot") || t.contains("take snapshot") || t.contains("epoch snapshot")) {
            return VoiceIntent.SaveEpochSnapshot
        }
        if (t.contains("clean link") || t.contains("copy clean") || t.contains("clean url") || t.contains("strip tracker")) {
            return VoiceIntent.CleanAndCopyLink
        }
        if (t.contains("burn site") || t.contains("burn this site") || t.contains("burn tab") || t.contains("clear cookies") || t.contains("wipe site")) {
            return VoiceIntent.BurnCurrentSite
        }
        if (t.matches(Regex("""^(turn\s+off|disable|pause)\s+shield$"""))) {
            return VoiceIntent.SetShieldEnabled(false)
        }
        if (t.matches(Regex("""^(turn\s+on|enable|resume)\s+shield$"""))) {
            return VoiceIntent.SetShieldEnabled(true)
        }

        // 6. Browser features & navigation
        if (t == "open epoch" || t == "epoch" || t == "show epoch" || t == "my watchers") {
            return VoiceIntent.OpenFeature(BrowserFeature.EPOCH, "Opening ondwave Epoch")
        }
        if (t == "open halo" || t == "halo" || t == "ambient mode") {
            return VoiceIntent.OpenFeature(BrowserFeature.HALO, "Opening ondwave Halo")
        }
        if (t == "open downloads" || t == "downloads" || t == "show downloads") {
            return VoiceIntent.OpenFeature(BrowserFeature.DOWNLOADS, "Opening Downloads")
        }
        if (t == "open history" || t == "history" || t == "show history") {
            return VoiceIntent.OpenFeature(BrowserFeature.HISTORY, "Opening History")
        }
        if (t == "open bookmarks" || t == "bookmarks" || t == "show bookmarks") {
            return VoiceIntent.OpenFeature(BrowserFeature.BOOKMARKS, "Opening Bookmarks")
        }
        if (t == "open sports" || t == "live sports" || t == "sports") {
            return VoiceIntent.OpenFeature(BrowserFeature.SPORTS, "Opening Live Sports")
        }
        if (t.contains("split screen") || t.contains("dual screen")) {
            return VoiceIntent.OpenFeature(BrowserFeature.SPLIT_SCREEN, "Toggling split screen")
        }
        if (t == "private tab" || t == "open private tab" || t == "incognito" || t == "new private tab") {
            return VoiceIntent.OpenFeature(BrowserFeature.PRIVATE_TAB, "Opening private tab")
        }
        if (t == "new tab" || t == "open new tab") {
            return VoiceIntent.OpenFeature(BrowserFeature.NEW_TAB, "Opening new tab")
        }
        if (t.contains("veil") || t == "open vpn" || t == "vpn") {
            return VoiceIntent.OpenFeature(BrowserFeature.VEIL, "Opening ondwave Veil")
        }

        // 7. Open explicit URL or known site alias
        val navMatch = Regex("""^(?:open|go to|visit|launch)\s+([a-z0-9.-]+)$""").find(t)
        if (navMatch != null) {
            val target = navMatch.groupValues[1]
            KNOWN_SITE_ALIASES[target]?.let { return VoiceIntent.OpenUrl(it) }
            if (target.contains('.') && !target.startsWith('.') && !target.endsWith('.')) {
                return VoiceIntent.OpenUrl("https://$target")
            }
        }

        // 8. Anything open-ended routes cleanly to Oryn AI
        return VoiceIntent.AskOryn(trimmed)
    }

    /**
     * Compact quick-command chips displayed under the voice orb in the Flows Hub.
     */
    fun quickChips(): List<Pair<String, String>> = listOf(
        "Cinema Night" to "cinema night",
        "Reader Mode" to "reader mode",
        "Focus 1h" to "lock focus for 1 hour",
        "Clean Link" to "copy clean link",
        "Night Mode" to "dark mode",
        "Burn Site" to "burn site"
    )
}

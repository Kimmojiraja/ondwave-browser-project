package com.adshield.app.engine

import java.net.URLEncoder
import java.util.Locale

/**
 * Next-gen 100% local multi-step browser action planner for ondwave Flows.
 *
 * - Supports 50+ real browser, tab, media, DOM, privacy, Halo, Epoch, Focus, and PDF actions.
 * - Chains multiple actions spoken in one sentence ("open youtube, set speed 1.5x, and hide shorts").
 * - Compiles natural "whenever I open ..." / "when I close ..." rules directly into saved Flows.
 * - Replays recorded Teach-Once Macros ("run attendance").
 * - NEVER silently hijacks unrecognized commands into Oryn AI — returns closest local
 *   suggestions and lets the user tap Ask AI explicitly if they want web Q&A.
 */
object OndwaveVoiceCommandEngine {

    enum class ScrollDirection { UP, DOWN, TOP, BOTTOM }
    enum class ExtractKind(val label: String) {
        LINKS("Links"),
        PRICES("Prices"),
        EMAILS("Emails"),
        HEADINGS("Headings")
    }
    enum class HaloModeAction(val label: String) { CINEMA("Cinema"), WARM("Warm OLED"), MUSIC("Music"), OFF("Off") }
    enum class MediaCommand(val label: String) { PLAY("Playing"), PAUSE("Paused"), TOGGLE("Toggled playback"), MUTE("Muted"), UNMUTE("Unmuted"), FULLSCREEN("Fullscreen toggled") }
    enum class NavCommand(val label: String) { BACK("Went back"), FORWARD("Went forward"), RELOAD("Reloaded page"), HOME("Opened home") }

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
        CLOSE_TAB,
        CLOSE_ALL_TABS,
        VEIL,
        SETTINGS,
        MEDIA_GRABBER,
        QR_SCANNER,
        LISTEN_LATER,
        MY_FLOWS,
        TEMPLATES,
        ACTIVITY
    }

    sealed class VoiceIntent(val confirmationLabel: String) {
        data class RunTemplate(val templateId: String, val label: String) : VoiceIntent(label)
        data class RunMacro(val macroQuery: String) : VoiceIntent("Running macro: $macroQuery")
        object StartMacroRecord : VoiceIntent("Recording started")
        data class SetFlowsMaster(val enabled: Boolean) :
            VoiceIntent(if (enabled) "Flows resumed" else "All Flows paused")
        data class FocusLockFor(val durationMs: Long, val untilMidnight: Boolean = false, val label: String) :
            VoiceIntent(label)
        data class SetVideoSpeed(val speed: Double) : VoiceIntent("Speed ${speed}×")
        data class MediaControl(val cmd: MediaCommand) : VoiceIntent(cmd.label)
        data class SeekVideo(val deltaSeconds: Int) :
            VoiceIntent(if (deltaSeconds >= 0) "Skipped +${deltaSeconds}s" else "Rewound ${deltaSeconds}s")
        data class Navigate(val cmd: NavCommand) : VoiceIntent(cmd.label)
        data class ScrollPage(val dir: ScrollDirection) :
            VoiceIntent(
                when (dir) {
                    ScrollDirection.UP -> "Scrolled up"
                    ScrollDirection.DOWN -> "Scrolled down"
                    ScrollDirection.TOP -> "Jumped to top"
                    ScrollDirection.BOTTOM -> "Jumped to bottom"
                }
            )
        data class ClickElement(val targetLabel: String) : VoiceIntent("Clicking \"$targetLabel\"")
        data class TypeIntoElement(val value: String, val fieldLabel: String) : VoiceIntent("Typing into \"$fieldLabel\"")
        data class ExtractFromPage(val kind: ExtractKind) : VoiceIntent("Extracted ${kind.label.lowercase(Locale.ROOT)}")
        data class FindInPage(val query: String) : VoiceIntent("Finding \"$query\"")
        data class SearchWeb(val site: String, val query: String, val url: String) :
            VoiceIntent("Searching $site for \"$query\"")
        data class SetDesktopMode(val desktop: Boolean) :
            VoiceIntent(if (desktop) "Desktop site on" else "Mobile site on")
        data class SetHaloMode(val mode: HaloModeAction) : VoiceIntent("Halo ${mode.label}")
        object HideShortForm : VoiceIntent("Shorts & Reels hidden")
        object RemoveClutter : VoiceIntent("Popups & banners hidden")
        object OpenReaderMode : VoiceIntent("Reader Mode")
        object ReadAloud : VoiceIntent("Reading page aloud")
        object StopReading : VoiceIntent("Stopped reading")
        object SaveAsPdf : VoiceIntent("Opening PDF export")
        object TranslatePage : VoiceIntent("Translating page")
        object BookmarkPage : VoiceIntent("Saved page")
        object SaveToListenLater : VoiceIntent("Added to Listen Later")
        data class SetDarkTheme(val dark: Boolean) :
            VoiceIntent(if (dark) "Night mode on" else "Day mode on")
        object SaveEpochSnapshot : VoiceIntent("Saved Epoch snapshot")
        object WatchCurrentPage : VoiceIntent("Pinned Epoch watcher")
        object CleanAndCopyLink : VoiceIntent("Clean link copied")
        object BurnCurrentSite : VoiceIntent("Site data cleared")
        object BurnSession : VoiceIntent("Burn session opened")
        data class SetShieldEnabled(val enabled: Boolean) :
            VoiceIntent(if (enabled) "Shield on" else "Shield off")
        data class OpenFeature(val feature: BrowserFeature, val label: String) : VoiceIntent(label)
        data class OpenUrl(val url: String) : VoiceIntent("Opening $url")
        object OpenCreateFlow : VoiceIntent("Opening New Flow builder")
        data class CompileFlow(val rule: OndwaveFlowEngine.FlowRule) : VoiceIntent("Ready to save \"${rule.name}\"")
        data class AskOryn(val query: String) : VoiceIntent("Opening Oryn AI")
        data class Unmatched(val raw: String, val suggestions: List<Pair<String, String>>) :
            VoiceIntent("Not matched")
    }

    data class PlannedExecution(
        val steps: List<VoiceIntent>,
        val suggestions: List<Pair<String, String>> = emptyList()
    )

    private val KNOWN_SITE_ALIASES = mapOf(
        "youtube" to "https://m.youtube.com",
        "yt" to "https://m.youtube.com",
        "instagram" to "https://www.instagram.com",
        "insta" to "https://www.instagram.com",
        "reddit" to "https://www.reddit.com",
        "twitter" to "https://x.com",
        "x" to "https://x.com",
        "facebook" to "https://m.facebook.com",
        "wikipedia" to "https://en.wikipedia.org",
        "wiki" to "https://en.wikipedia.org",
        "github" to "https://github.com",
        "amazon" to "https://www.amazon.in",
        "flipkart" to "https://www.flipkart.com",
        "google" to "https://www.google.com",
        "spotify" to "https://open.spotify.com",
        "netflix" to "https://www.netflix.com",
        "linkedin" to "https://www.linkedin.com",
        "news" to "https://news.google.com",
        "gmail" to "https://mail.google.com"
    )

    private fun enc(q: String): String = runCatching { URLEncoder.encode(q, "UTF-8") }.getOrDefault(q.replace(" ", "+"))

    private fun buildSearchUrl(site: String, query: String): Pair<String, String> {
        val q = enc(query)
        return when (site.lowercase(Locale.ROOT)) {
            "youtube", "yt" -> "YouTube" to "https://m.youtube.com/results?search_query=$q"
            "reddit" -> "Reddit" to "https://www.reddit.com/search/?q=$q"
            "wikipedia", "wiki" -> "Wikipedia" to "https://en.wikipedia.org/w/index.php?search=$q"
            "amazon" -> "Amazon" to "https://www.amazon.in/s?k=$q"
            "flipkart" -> "Flipkart" to "https://www.flipkart.com/search?q=$q"
            "github" -> "GitHub" to "https://github.com/search?q=$q"
            "x", "twitter" -> "X" to "https://x.com/search?q=$q"
            "spotify" -> "Spotify" to "https://open.spotify.com/search/$q"
            else -> "Google" to "https://www.google.com/search?q=$q"
        }
    }

    private fun normalize(raw: String): String = raw.trim().lowercase(Locale.ROOT)
        .replace(Regex("""[^\w\s./:'"-]"""), " ")
        .replace(Regex("""\s+"""), " ")
        .trim()

    /**
     * Plans a spoken or typed input into 1..N sequential local browser actions, OR compiles a
     * spoken automation rule ("whenever I open youtube set speed 1.5x and hide shorts").
     * NEVER silently routes unrecognized commands to Oryn AI — only explicit "ask ..." does.
     */
    fun planCommands(rawInput: String): PlannedExecution {
        val trimmed = rawInput.trim()
        if (trimmed.isBlank()) return PlannedExecution(emptyList())

        // Explicit AI request ONLY when user intentionally says "ask ..." / "explain ..." / "summarize ..."
        val low = trimmed.lowercase(Locale.ROOT)
        val explicitAiMatch = Regex("""^(?:ask(?:\s+oryn(?:\s+ai)?|\s+ai)?|explain|summarize\s+this|tell\s+me\s+about)\s+(.+)$""").find(low)
        if (explicitAiMatch != null && !low.startsWith("summarize page") && !low.startsWith("clean")) {
            val idx = trimmed.length - explicitAiMatch.groupValues[1].length
            val q = trimmed.substring(idx.coerceAtLeast(0)).trim().ifBlank { trimmed }
            return PlannedExecution(listOf(VoiceIntent.AskOryn(q)))
        }

        // Pillar 3: Spoken-to-Flow Compiler ("whenever I open youtube, speed 1.5x and hide shorts")
        compileSpokenFlow(trimmed)?.let { compiled ->
            return PlannedExecution(listOf(VoiceIntent.CompileFlow(compiled)))
        }

        // Multi-step chaining splitter (preserves "search ... for X and Y")
        val segments = splitMultiStep(trimmed)
        val parsedSteps = mutableListOf<VoiceIntent>()
        for (seg in segments) {
            val step = parseSingleClause(seg)
            if (step != null && step !is VoiceIntent.Unmatched) {
                parsedSteps.add(step)
            }
        }
        if (parsedSteps.isNotEmpty()) {
            return PlannedExecution(parsedSteps)
        }

        // Nothing matched cleanly — return closest local suggestions (NO silent AI hijack!)
        val suggestions = suggestClosestActions(trimmed)
        return PlannedExecution(
            steps = listOf(VoiceIntent.Unmatched(trimmed, suggestions)),
            suggestions = suggestions
        )
    }

    /**
     * Backward-compatible single-command entry point used by existing tests & callers.
     */
    fun parseCommand(rawInput: String): VoiceIntent {
        val plan = planCommands(rawInput)
        return plan.steps.firstOrNull() ?: VoiceIntent.Unmatched(rawInput.trim(), emptyList())
    }

    private fun splitMultiStep(raw: String): List<String> {
        val low = raw.lowercase(Locale.ROOT)
        // Avoid splitting inside a search query like "search youtube for cats and dogs"
        if (Regex("""^(?:search|look\s+up|find\s+on)\s+\w+\s+for\s+""").containsMatchIn(low) && !low.contains(" then ") && !low.contains(",")) {
            return listOf(raw.trim())
        }
        return raw.split(Regex("""\s+(?:and\s+then|then)\s+|\s*,\s*(?:and\s+)?|\s+and\s+""", RegexOption.IGNORE_CASE))
            .map { it.trim() }
            .filter { it.isNotBlank() }
            .take(6)
    }

    private fun compileSpokenFlow(raw: String): OndwaveFlowEngine.FlowRule? {
        val m = Regex(
            """^(?:whenever|every\s+time|when)(?:\s+i)?\s+(open|visit|go\s+to|load|close|leave)\s+([a-z0-9.*-]+)\s*,?\s*(?:please\s+)?(.+)$""",
            RegexOption.IGNORE_CASE
        ).find(raw.trim())
        val isNightRule = Regex("""^(?:at\s+night|every\s+night|after\s+10\s*pm?)\s*,?\s*(.+)$""", RegexOption.IGNORE_CASE)
            .find(raw.trim())

        val trigger: OndwaveFlowEngine.FlowTrigger
        val domain: String
        val body: String
        val nightOnly: Boolean

        if (m != null) {
            val verb = m.groupValues[1].lowercase(Locale.ROOT)
            trigger = if (verb == "close" || verb == "leave") {
                OndwaveFlowEngine.FlowTrigger.ON_TAB_CLOSE
            } else {
                OndwaveFlowEngine.FlowTrigger.ON_PAGE_LOAD
            }
            val siteToken = m.groupValues[2].lowercase(Locale.ROOT).trim('.')
            domain = KNOWN_SITE_ALIASES[siteToken]?.let {
                OndwaveFlowEngine.extractHostAndPath(it)?.first
            } ?: if (siteToken.contains('.')) siteToken else "$siteToken.com"
            body = m.groupValues[3].trim()
            nightOnly = false
        } else if (isNightRule != null) {
            trigger = OndwaveFlowEngine.FlowTrigger.ON_PAGE_LOAD
            domain = "*"
            body = isNightRule.groupValues[1].trim()
            nightOnly = true
        } else {
            return null
        }

        val actionClauses = splitMultiStep(body)
        val actions = mutableListOf<OndwaveFlowEngine.FlowActionType>()
        for (c in actionClauses) {
            when (val p = parseSingleClause(c)) {
                is VoiceIntent.SetVideoSpeed -> when {
                    p.speed >= 1.9 -> actions.add(OndwaveFlowEngine.FlowActionType.SET_SPEED_200)
                    p.speed >= 1.4 -> actions.add(OndwaveFlowEngine.FlowActionType.SET_SPEED_150)
                    p.speed >= 1.2 -> actions.add(OndwaveFlowEngine.FlowActionType.SET_SPEED_125)
                }
                is VoiceIntent.HideShortForm -> actions.add(OndwaveFlowEngine.FlowActionType.HIDE_SHORT_FORM)
                is VoiceIntent.RemoveClutter -> actions.add(OndwaveFlowEngine.FlowActionType.REMOVE_CLUTTER)
                is VoiceIntent.SetDarkTheme -> if (p.dark) actions.add(OndwaveFlowEngine.FlowActionType.ADAPTIVE_DARK_MODE)
                is VoiceIntent.OpenReaderMode -> actions.add(OndwaveFlowEngine.FlowActionType.AUTO_READER_MODE)
                is VoiceIntent.SaveEpochSnapshot -> actions.add(OndwaveFlowEngine.FlowActionType.SAVE_EPOCH_SNAPSHOT)
                is VoiceIntent.CleanAndCopyLink -> actions.add(OndwaveFlowEngine.FlowActionType.STRIP_TRACKING_PARAMS)
                is VoiceIntent.BurnCurrentSite -> actions.add(OndwaveFlowEngine.FlowActionType.BURN_SITE_DATA)
                is VoiceIntent.SetHaloMode -> when (p.mode) {
                    HaloModeAction.CINEMA -> actions.add(OndwaveFlowEngine.FlowActionType.ENABLE_HALO_CINEMA)
                    HaloModeAction.WARM -> actions.add(OndwaveFlowEngine.FlowActionType.ENABLE_HALO_WARM)
                    else -> {}
                }
                else -> {}
            }
        }
        val unique = actions.distinct().take(OndwaveFlowEngine.MAX_ACTIONS_PER_FLOW)
        if (unique.isEmpty()) return null
        val prettyDomain = if (domain == "*") "Night Rule" else domain.substringBefore('.').replaceFirstChar { it.titlecase(Locale.ROOT) }
        val trigTag = if (trigger == OndwaveFlowEngine.FlowTrigger.ON_TAB_CLOSE) "Exit" else if (nightOnly) "Calm" else "Auto"
        return OndwaveFlowEngine.FlowRule(
            name = "$prettyDomain $trigTag".take(48),
            description = "${trigger.label} on $domain",
            enabled = true,
            trigger = trigger,
            domainPattern = domain,
            nightWindowOnly = nightOnly,
            cooldownMinutes = if (trigger == OndwaveFlowEngine.FlowTrigger.ON_TAB_CLOSE) 0 else 1,
            actions = unique
        )
    }

    private fun parseSingleClause(raw: String): VoiceIntent? {
        val trimmed = raw.trim()
        if (trimmed.isBlank()) return null
        val t = normalize(trimmed)
            .removePrefix("please ")
            .removePrefix("can you ")
            .removePrefix("could you ")
            .removePrefix("hey flows ")
            .removePrefix("flows ")
            .trim()

        // 1. Flow master / builder / macro commands
        if (t.matches(Regex("""^(pause|stop|disable|mute)\s+(all\s+)?flows?$"""))) {
            return VoiceIntent.SetFlowsMaster(false)
        }
        if (t.matches(Regex("""^(resume|start|enable|unpause)(\s+(all\s+)?flows?)?$"""))) {
            return VoiceIntent.SetFlowsMaster(true)
        }
        if (Regex("""\b(create|new|add|make|build)\s+(a\s+|an\s+)?flow\b""").containsMatchIn(t)) {
            return VoiceIntent.OpenCreateFlow
        }
        if (Regex("""\b(record|start\s+recording)\s*(a\s+|new\s+)?(macro|routine|steps?|flow|action)?\b""").containsMatchIn(t) &&
            (t.contains("record") || t.contains("macro"))
        ) {
            return VoiceIntent.StartMacroRecord
        }
        val runMacro = Regex("""^(?:run|replay|execute)\s+(?:macro\s+|flow\s+|routine\s+)?(.+)$""").find(t)
        if (runMacro != null && !t.contains("cinema night") && !t.contains("night study") && !t.contains("deep reader")) {
            return VoiceIntent.RunMacro(runMacro.groupValues[1].trim())
        }
        if (t == "my flows" || t == "show flows" || t == "list flows") {
            return VoiceIntent.OpenFeature(BrowserFeature.MY_FLOWS, "Opening My Flows")
        }
        if (t == "templates" || t == "show templates" || t == "flow templates") {
            return VoiceIntent.OpenFeature(BrowserFeature.TEMPLATES, "Opening Flow templates")
        }
        if (t == "activity" || t == "flow activity" || t == "flow log" || t == "automation log" || t == "log") {
            return VoiceIntent.OpenFeature(BrowserFeature.ACTIVITY, "Opening Activity")
        }

        // 2. Built-in templates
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
        val focusMatch = Regex("""(?:lock\s+)?focus(?:\s+lock)?\s+(?:for\s+)?(\d{1,3}|an?|one)\s*(h|hr|hrs|hour|hours|m|min|mins|minute|minutes)\b""").find(t)
        if (focusMatch != null) {
            val rawAmt = focusMatch.groupValues[1]
            val amount = if (rawAmt == "a" || rawAmt == "an" || rawAmt == "one") 1L else rawAmt.toLongOrNull() ?: 1L
            val isHours = focusMatch.groupValues[2].startsWith("h")
            val clamped = if (isHours) amount.coerceIn(1L, 12L) else amount.coerceIn(5L, 240L)
            val ms = if (isHours) clamped * 3_600_000L else clamped * 60_000L
            return VoiceIntent.FocusLockFor(ms, false, if (isHours) "Focus locked for ${clamped}h" else "Focus locked for ${clamped}m")
        }
        if (t == "focus lock" || t == "open focus lock" || t == "open focus" || t == "show focus lock" || t == "focus") {
            return VoiceIntent.OpenFeature(BrowserFeature.FOCUS_LOCK, "Opening Focus Lock")
        }

        // 4. Media controls & playback speed
        val speedMatch = Regex("""(?:(?:set\s+)?(?:video\s+)?(?:speed|playback)|play(?:\s+at)?)\s*(?:to|at)?\s*(0\.5|0\.75|1\.25|1\.5|1\.50|1\.75|2|2\.0|2\.5|3|1|1\.0)\s*x?""").find(t)
        if (speedMatch != null) {
            val spd = speedMatch.groupValues[1].toDoubleOrNull() ?: 1.0
            return VoiceIntent.SetVideoSpeed(spd)
        }
        if (t.matches(Regex("""^(\d(?:\.\d{1,2})?)\s*x(\s+speed)?$"""))) {
            val spd = Regex("""\d(?:\.\d{1,2})?""").find(t)?.value?.toDoubleOrNull() ?: 1.0
            return VoiceIntent.SetVideoSpeed(spd.coerceIn(0.5, 3.0))
        }
        if (t.contains("normal speed")) return VoiceIntent.SetVideoSpeed(1.0)
        if (t.contains("double speed")) return VoiceIntent.SetVideoSpeed(2.0)
        if (t.contains("half speed")) return VoiceIntent.SetVideoSpeed(0.5)

        val skipMatch = Regex("""^(skip|fast\s+forward|forward|jump\s+ahead)\s*(?:by\s+)?(\d{1,3})\s*(s|sec|secs|second|seconds|m|min|mins|minute|minutes)?$""").find(t)
        if (skipMatch != null) {
            val n = skipMatch.groupValues[2].toIntOrNull() ?: 10
            val sec = if (skipMatch.groupValues[3].startsWith("m")) n * 60 else n
            return VoiceIntent.SeekVideo(sec.coerceIn(5, 600))
        }
        val rwMatch = Regex("""^(rewind|skip\s+back|go\s+back|jump\s+back)\s*(?:by\s+)?(\d{1,3})\s*(s|sec|secs|second|seconds|m|min|mins|minute|minutes)?$""").find(t)
        if (rwMatch != null) {
            val n = rwMatch.groupValues[2].toIntOrNull() ?: 10
            val sec = if (rwMatch.groupValues[3].startsWith("m")) n * 60 else n
            return VoiceIntent.SeekVideo(-sec.coerceIn(5, 600))
        }
        if (t == "mute" || t == "mute video" || t == "mute audio" || t == "mute tab") return VoiceIntent.MediaControl(MediaCommand.MUTE)
        if (t == "unmute" || t == "unmute video" || t == "unmute audio") return VoiceIntent.MediaControl(MediaCommand.UNMUTE)
        if (t == "pause video" || t == "pause media" || t == "pause song" || t == "pause") return VoiceIntent.MediaControl(MediaCommand.PAUSE)
        if (t == "play video" || t == "play media" || t == "play song" || t == "play") return VoiceIntent.MediaControl(MediaCommand.PLAY)
        if (t == "fullscreen" || t == "full screen" || t == "enter fullscreen") return VoiceIntent.MediaControl(MediaCommand.FULLSCREEN)

        // 5. Navigation & Tabs
        if (t == "go back" || t == "back" || t == "previous page") return VoiceIntent.Navigate(NavCommand.BACK)
        if (t == "go forward" || t == "forward" || t == "next page") return VoiceIntent.Navigate(NavCommand.FORWARD)
        if (t == "refresh" || t == "reload" || t == "refresh page" || t == "reload page") return VoiceIntent.Navigate(NavCommand.RELOAD)
        if (t == "home" || t == "go home" || t == "home page") return VoiceIntent.Navigate(NavCommand.HOME)
        if (t == "close tab" || t == "close this tab") return VoiceIntent.OpenFeature(BrowserFeature.CLOSE_TAB, "Closed tab")
        if (t == "close all tabs" || t == "clear all tabs") return VoiceIntent.OpenFeature(BrowserFeature.CLOSE_ALL_TABS, "Closed all tabs")
        if (t == "private tab" || t == "open private tab" || t == "incognito" || t == "new private tab" || t == "open incognito") {
            return VoiceIntent.OpenFeature(BrowserFeature.PRIVATE_TAB, "Opened private tab")
        }
        if (t == "new tab" || t == "open new tab") return VoiceIntent.OpenFeature(BrowserFeature.NEW_TAB, "Opened new tab")
        if (t.contains("desktop site") || t.contains("desktop mode") || t.contains("desktop view")) {
            val enable = !(t.contains("off") || t.contains("disable"))
            return VoiceIntent.SetDesktopMode(enable)
        }
        if (t.contains("mobile site") || t.contains("mobile mode") || t.contains("mobile view")) {
            return VoiceIntent.SetDesktopMode(false)
        }

        // 6. Live DOM control (Scroll, Click, Type, Extract, Find)
        if (t.contains("scroll to top") || t == "go to top" || t == "top of page" || t == "back to top") return VoiceIntent.ScrollPage(ScrollDirection.TOP)
        if (t.contains("scroll to bottom") || t == "go to bottom" || t == "bottom of page" || t == "end of page") return VoiceIntent.ScrollPage(ScrollDirection.BOTTOM)
        if (t == "scroll down" || t == "page down" || t == "down" || t == "scroll") return VoiceIntent.ScrollPage(ScrollDirection.DOWN)
        if (t == "scroll up" || t == "page up" || t == "up") return VoiceIntent.ScrollPage(ScrollDirection.UP)

        val clickMatch = Regex("""^(?:click|tap|press|hit|open\s+button)\s+(?:on\s+|the\s+)?["']?(.+?)["']?$""").find(t)
        if (clickMatch != null) {
            val label = clickMatch.groupValues[1].trim()
            if (label.isNotBlank() && label.length <= 48 && !KNOWN_SITE_ALIASES.containsKey(label)) {
                return VoiceIntent.ClickElement(label)
            }
        }
        val typeMatch = Regex("""^(?:type|enter|fill|write)\s+["']?(.+?)["']?\s+(?:in|into)\s+(?:the\s+)?["']?(.+?)["']?$""").find(trimmed)
        if (typeMatch != null) {
            return VoiceIntent.TypeIntoElement(typeMatch.groupValues[1].trim(), typeMatch.groupValues[2].trim())
        }
        if (t.contains("extract") || t.contains("list all") || t.contains("get all") || t.contains("show all")) {
            if (t.contains("price")) return VoiceIntent.ExtractFromPage(ExtractKind.PRICES)
            if (t.contains("link") || t.contains("url")) return VoiceIntent.ExtractFromPage(ExtractKind.LINKS)
            if (t.contains("email")) return VoiceIntent.ExtractFromPage(ExtractKind.EMAILS)
            if (t.contains("heading") || t.contains("title")) return VoiceIntent.ExtractFromPage(ExtractKind.HEADINGS)
        }
        val findMatch = Regex("""^find\s+(?:in\s+page\s+)?["']?(.+?)["']?$""").find(t)
        if (findMatch != null && !t.startsWith("find on ")) {
            val q = findMatch.groupValues[1].trim()
            if (q.isNotBlank()) return VoiceIntent.FindInPage(q)
        }

        // 7. Search on specific site or Google
        val searchOn = Regex("""^(?:search|look\s+up|find)\s+(?:on\s+)?(youtube|yt|reddit|wikipedia|wiki|amazon|flipkart|github|twitter|x|spotify|google|web)\s+(?:for\s+)?(.+)$""").find(t)
        if (searchOn != null) {
            val (siteLabel, url) = buildSearchUrl(searchOn.groupValues[1], searchOn.groupValues[2].trim())
            return VoiceIntent.SearchWeb(siteLabel, searchOn.groupValues[2].trim(), url)
        }
        val genericSearch = Regex("""^(?:search\s+(?:for\s+)?|google\s+)(.+)$""").find(t)
        if (genericSearch != null) {
            val q = genericSearch.groupValues[1].trim()
            val (siteLabel, url) = buildSearchUrl("google", q)
            return VoiceIntent.SearchWeb(siteLabel, q, url)
        }

        // 8. Cosmetic, Reading, Audio, PDF, Translate, Bookmark, Privacy
        if (t.contains("hide shorts") || t.contains("block shorts") || t.contains("hide reels") || t.contains("block reels") || t.contains("clean feed")) {
            return VoiceIntent.HideShortForm
        }
        if (t.contains("remove popup") || t.contains("hide popup") || t.contains("remove clutter") || t.contains("hide cookie") || t.contains("close cookie") || t.contains("clean page")) {
            return VoiceIntent.RemoveClutter
        }
        if (t.contains("reader mode") || t.contains("open reader") || t.contains("read mode") || t == "clean article") {
            return VoiceIntent.OpenReaderMode
        }
        if (t.contains("stop reading") || t.contains("stop speaking") || t.contains("quiet") || t.contains("stop tts")) {
            return VoiceIntent.StopReading
        }
        if (t.contains("read aloud") || t.contains("read this page") || t.contains("read page") || t.contains("listen to page") || t.contains("speak page")) {
            return VoiceIntent.ReadAloud
        }
        if (t.contains("save pdf") || t.contains("save as pdf") || t.contains("export pdf") || t.contains("print page")) {
            return VoiceIntent.SaveAsPdf
        }
        if (t.contains("translate")) return VoiceIntent.TranslatePage
        if (t.contains("bookmark") || t == "save page" || t == "save this page") return VoiceIntent.BookmarkPage
        if (t.contains("listen later") || t.contains("add to queue")) return VoiceIntent.SaveToListenLater
        if (t.contains("dark mode") || t.contains("night mode") || t == "go dark" || t == "dim page") {
            return VoiceIntent.SetDarkTheme(true)
        }
        if (t.contains("light mode") || t.contains("day mode") || t.contains("daylight mode") || t == "go light") {
            return VoiceIntent.SetDarkTheme(false)
        }
        if (t.contains("watch this") || t.contains("track price") || t.contains("watch price") || t.contains("track this page") || t.contains("pin epoch")) {
            return VoiceIntent.WatchCurrentPage
        }
        if (t.contains("save snapshot") || t.contains("take snapshot") || t.contains("epoch snapshot") || t == "snapshot") {
            return VoiceIntent.SaveEpochSnapshot
        }
        if (t.contains("clean link") || t.contains("copy clean") || t.contains("clean url") || t.contains("strip tracker") || t == "copy link") {
            return VoiceIntent.CleanAndCopyLink
        }
        if (t.contains("burn session") || t.contains("wipe everything") || t.contains("clear session")) {
            return VoiceIntent.BurnSession
        }
        if (t.contains("burn site") || t.contains("burn this site") || t.contains("burn tab") || t.contains("clear cookies") || t.contains("wipe site") || t.contains("forget site")) {
            return VoiceIntent.BurnCurrentSite
        }
        if (t.matches(Regex("""^(turn\s+off|disable|pause)\s+(?:the\s+)?shield$"""))) {
            return VoiceIntent.SetShieldEnabled(false)
        }
        if (t.matches(Regex("""^(turn\s+on|enable|resume)\s+(?:the\s+)?shield$"""))) {
            return VoiceIntent.SetShieldEnabled(true)
        }

        // 9. Halo presets
        if (t.contains("halo")) {
            return when {
                t.contains("off") || t.contains("disable") || t.contains("stop") -> VoiceIntent.SetHaloMode(HaloModeAction.OFF)
                t.contains("warm") || t.contains("theater") || t.contains("theatre") -> VoiceIntent.SetHaloMode(HaloModeAction.WARM)
                t.contains("music") || t.contains("beat") || t.contains("pulse") -> VoiceIntent.SetHaloMode(HaloModeAction.MUSIC)
                t.contains("cinema") || t.contains("on") || t.contains("enable") -> VoiceIntent.SetHaloMode(HaloModeAction.CINEMA)
                else -> VoiceIntent.OpenFeature(BrowserFeature.HALO, "Opening Halo")
            }
        }

        // 10. Ondwave browser hubs & tools
        if (t == "open epoch" || t == "epoch" || t == "show epoch" || t == "my watchers") return VoiceIntent.OpenFeature(BrowserFeature.EPOCH, "Opening Epoch")
        if (t == "open downloads" || t == "downloads" || t == "show downloads") return VoiceIntent.OpenFeature(BrowserFeature.DOWNLOADS, "Opening Downloads")
        if (t == "open history" || t == "history" || t == "show history") return VoiceIntent.OpenFeature(BrowserFeature.HISTORY, "Opening History")
        if (t == "open bookmarks" || t == "bookmarks" || t == "show bookmarks" || t == "saved pages") return VoiceIntent.OpenFeature(BrowserFeature.BOOKMARKS, "Opening Bookmarks")
        if (t == "open sports" || t == "live sports" || t == "sports") return VoiceIntent.OpenFeature(BrowserFeature.SPORTS, "Opening Live Sports")
        if (t.contains("split screen") || t.contains("dual screen")) return VoiceIntent.OpenFeature(BrowserFeature.SPLIT_SCREEN, "Toggled split screen")
        if (t.contains("veil") || t == "open vpn" || t == "vpn") return VoiceIntent.OpenFeature(BrowserFeature.VEIL, "Opening ondwave Veil")
        if (t == "settings" || t == "open settings") return VoiceIntent.OpenFeature(BrowserFeature.SETTINGS, "Opening Settings")
        if (t.contains("media grabber") || t.contains("grab video") || t.contains("download video")) return VoiceIntent.OpenFeature(BrowserFeature.MEDIA_GRABBER, "Opening Media Grabber")
        if (t.contains("qr") || t.contains("scan code")) return VoiceIntent.OpenFeature(BrowserFeature.QR_SCANNER, "Opening QR Scanner")

        // 11. Open known site alias or domain
        val navMatch = Regex("""^(?:open|go\s+to|visit|launch)\s+([a-z0-9.-]+)$""").find(t)
        if (navMatch != null) {
            val target = navMatch.groupValues[1]
            KNOWN_SITE_ALIASES[target]?.let { return VoiceIntent.OpenUrl(it) }
            if (target.contains('.') && !target.startsWith('.') && !target.endsWith('.')) {
                return VoiceIntent.OpenUrl("https://$target")
            }
        }
        KNOWN_SITE_ALIASES[t]?.let { return VoiceIntent.OpenUrl(it) }

        return null
    }

    private val ACTION_CATALOG = listOf(
        "Scroll down" to "scroll down",
        "Hide Shorts & Reels" to "hide shorts",
        "Reader Mode" to "reader mode",
        "Read aloud" to "read aloud",
        "Cinema Night" to "cinema night",
        "Extract prices" to "extract prices",
        "Watch this price" to "watch this price",
        "Clean link" to "copy clean link",
        "Burn this site" to "burn site",
        "Save PDF" to "save pdf",
        "Night mode" to "dark mode",
        "Focus 1h" to "lock focus for 1 hour",
        "Record macro" to "record macro",
        "New Flow" to "create a flow"
    )

    fun suggestClosestActions(raw: String): List<Pair<String, String>> {
        val tokens = normalize(raw).split(' ').filter { it.length >= 2 }.toSet()
        if (tokens.isEmpty()) return ACTION_CATALOG.take(2)
        val scored = ACTION_CATALOG.map { pair ->
            val targetTokens = pair.first.lowercase(Locale.ROOT).split(Regex("""\W+""")).filter { it.isNotBlank() }
            val score = targetTokens.count { tt -> tokens.any { it == tt || tt.startsWith(it) || it.startsWith(tt) } }
            pair to score
        }.filter { it.second > 0 }.sortedByDescending { it.second }
        return if (scored.isNotEmpty()) scored.take(2).map { it.first } else ACTION_CATALOG.take(2)
    }

    fun quickChips(): List<Pair<String, String>> = listOf(
        "Cinema Night" to "cinema night",
        "Reader Mode" to "reader mode",
        "Focus 1h" to "lock focus for 1 hour",
        "Clean Link" to "copy clean link",
        "Night Mode" to "dark mode",
        "Burn Site" to "burn site"
    )
}

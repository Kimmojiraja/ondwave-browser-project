package com.adshield.app.engine

import java.net.URLEncoder
import java.util.Locale

/**
 * World-class 100% local multi-step browser automation & command engine for ondwave Flows.
 *
 * - 120+ natural browser, search-engine, tab, media, DOM, form-typing, zoom, privacy,
 *   Halo, Epoch, Reader, PDF, share, clipboard, and wake-word commands.
 * - Chains multiple actions spoken in one sentence ("open youtube, set speed 1.5x, and hide shorts").
 * - Compiles natural "whenever I open ..." / "when I close ..." rules into saved Flows.
 * - Replays recorded Teach-Once Macros ("run attendance").
 * - NEVER silently hijacks unrecognized commands into Oryn AI — only explicit "ask ..." does.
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
    enum class MediaCommand(val label: String) {
        PLAY("Playing"),
        PAUSE("Paused"),
        TOGGLE("Toggled playback"),
        MUTE("Muted"),
        UNMUTE("Unmuted"),
        FULLSCREEN("Fullscreen toggled"),
        NEXT_TRACK("Skipped to next"),
        PREV_TRACK("Previous track"),
        SKIP_AD("Skipped ad"),
        CAPTIONS("Toggled captions"),
        LOOP("Toggled loop"),
        THEATER("Toggled theater view"),
        RESTART("Restarted playback")
    }
    enum class NavCommand(val label: String) {
        BACK("Went back"),
        FORWARD("Went forward"),
        RELOAD("Reloaded page"),
        HARD_RELOAD("Force reloaded page"),
        STOP_LOADING("Stopped loading"),
        HOME("Opened home")
    }

    enum class BrowserFeature {
        EPOCH,
        HALO,
        DOWNLOADS,
        HISTORY,
        FLOWS_HISTORY,
        BOOKMARKS,
        REMOVE_BOOKMARK,
        SPORTS,
        NEWS_BRIEF,
        SPLIT_SCREEN,
        NEW_TAB,
        PRIVATE_TAB,
        CLOSE_TAB,
        CLOSE_OTHER_TABS,
        CLOSE_ALL_TABS,
        NEXT_TAB,
        PREV_TAB,
        DUPLICATE_TAB,
        SHOW_TABS,
        VEIL,
        SETTINGS,
        FLOWS_SETTINGS,
        MEDIA_GRABBER,
        QR_SCANNER,
        LISTEN_LATER,
        SHARE_PAGE,
        COPY_URL,
        COPY_TITLE,
        PASTE_AND_GO,
        CLEAR_HISTORY,
        CLEAR_CACHE,
        CLEAR_COOKIES_ALL,
        ADD_SHORTCUT,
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
        data class SetWakeWordEnabled(val enabled: Boolean) :
            VoiceIntent(if (enabled) "Wake word enabled" else "Wake word paused")
        data class SwitchSearchEngine(val engineKey: String, val displayName: String) :
            VoiceIntent("Search engine set to $displayName")
        data class SearchCurrentSite(val query: String) :
            VoiceIntent("Searching this page for \"$query\"")
        data class SetVideoSpeed(val speed: Double) : VoiceIntent("Speed ${speed}x")
        data class AdjustVideoSpeed(val delta: Double) :
            VoiceIntent(if (delta >= 0) "Speeding up" else "Slowing down")
        data class MediaControl(val cmd: MediaCommand) : VoiceIntent(cmd.label)
        data class AdjustVolume(val deltaPercent: Int, val absolutePercent: Int? = null) :
            VoiceIntent(
                when {
                    absolutePercent != null -> "Volume ${absolutePercent}%"
                    deltaPercent >= 0 -> "Volume up"
                    else -> "Volume down"
                }
            )
        data class SeekVideo(val deltaSeconds: Int) :
            VoiceIntent(if (deltaSeconds >= 0) "Skipped +${deltaSeconds}s" else "Rewound ${deltaSeconds}s")
        data class Navigate(val cmd: NavCommand) : VoiceIntent(cmd.label)
        data class SwitchToTab(val tabIndex: Int) :
            VoiceIntent(if (tabIndex < 0) "Opened last tab" else "Opened tab ${tabIndex + 1}")
        data class ScrollPage(val dir: ScrollDirection) :
            VoiceIntent(
                when (dir) {
                    ScrollDirection.UP -> "Scrolled up"
                    ScrollDirection.DOWN -> "Scrolled down"
                    ScrollDirection.TOP -> "Jumped to top"
                    ScrollDirection.BOTTOM -> "Jumped to bottom"
                }
            )
        data class StartAutoScroll(val dir: ScrollDirection) :
            VoiceIntent(if (dir == ScrollDirection.UP) "Auto-scrolling up" else "Auto-scrolling down")
        object StopAutoScroll : VoiceIntent("Stopped scrolling")
        data class ClickElement(val targetLabel: String) : VoiceIntent("Opening \"$targetLabel\"")
        data class TypeIntoElement(val value: String, val fieldLabel: String) :
            VoiceIntent(if (fieldLabel.isBlank()) "Typed text" else "Typed into \"$fieldLabel\"")
        object ClearFocusedField : VoiceIntent("Cleared input")
        object PressEnter : VoiceIntent("Submitted")
        data class ExtractFromPage(val kind: ExtractKind) :
            VoiceIntent("Extracted ${kind.label.lowercase(Locale.ROOT)}")
        data class FindInPage(val query: String) : VoiceIntent("Finding \"$query\"")
        data class SetZoom(val delta: Int, val absolutePercent: Int? = null) :
            VoiceIntent(
                when {
                    absolutePercent != null -> "Zoom ${absolutePercent}%"
                    delta > 0 -> "Zoomed in"
                    else -> "Zoomed out"
                }
            )
        data class SetDataSaver(val enabled: Boolean) :
            VoiceIntent(if (enabled) "Image saver on" else "Images enabled")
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
        object BurnCurrentSite : VoiceIntent("Clear site data")
        object BurnSession : VoiceIntent("Burn session opened")
        data class SetShieldEnabled(val enabled: Boolean) :
            VoiceIntent(if (enabled) "Shield on" else "Shield off")
        data class OpenFeature(val feature: BrowserFeature, val label: String) : VoiceIntent(label)
        data class OpenUrl(val url: String) : VoiceIntent("Opened ${OndwaveFlowEngine.extractHostAndPath(url)?.first ?: url}")
        object OpenCreateFlow : VoiceIntent("Opening New Flow builder")
        data class CompileFlow(val rule: OndwaveFlowEngine.FlowRule) : VoiceIntent("Ready to save \"${rule.name}\"")
        data class AskOryn(val query: String) : VoiceIntent("Opening Oryn AI")
        data class Unmatched(val raw: String, val suggestions: List<Pair<String, String>>) :
            VoiceIntent("Choose an action")
    }

    data class PlannedExecution(
        val steps: List<VoiceIntent>,
        val suggestions: List<Pair<String, String>> = emptyList()
    )

    private val SEARCH_ENGINES = mapOf(
        "google" to ("GOOGLE" to "Google"),
        "bing" to ("BING" to "Bing"),
        "microsoft bing" to ("BING" to "Bing"),
        "duckduckgo" to ("DUCKDUCKGO" to "DuckDuckGo"),
        "duck duck go" to ("DUCKDUCKGO" to "DuckDuckGo"),
        "ddg" to ("DUCKDUCKGO" to "DuckDuckGo"),
        "yahoo" to ("YAHOO" to "Yahoo"),
        "ecosia" to ("ECOSIA" to "Ecosia")
    )

    private val KNOWN_SITE_ALIASES = mapOf(
        "youtube" to "https://m.youtube.com",
        "yt" to "https://m.youtube.com",
        "youtube music" to "https://music.youtube.com",
        "yt music" to "https://music.youtube.com",
        "instagram" to "https://www.instagram.com",
        "insta" to "https://www.instagram.com",
        "ig" to "https://www.instagram.com",
        "reddit" to "https://www.reddit.com",
        "twitter" to "https://x.com",
        "x" to "https://x.com",
        "facebook" to "https://m.facebook.com",
        "fb" to "https://m.facebook.com",
        "threads" to "https://www.threads.net",
        "wikipedia" to "https://en.wikipedia.org",
        "wiki" to "https://en.wikipedia.org",
        "github" to "https://github.com",
        "git" to "https://github.com",
        "stackoverflow" to "https://stackoverflow.com",
        "stack overflow" to "https://stackoverflow.com",
        "amazon" to "https://www.amazon.in",
        "flipkart" to "https://www.flipkart.com",
        "myntra" to "https://www.myntra.com",
        "meesho" to "https://www.meesho.com",
        "ajio" to "https://www.ajio.com",
        "swiggy" to "https://www.swiggy.com",
        "zomato" to "https://www.zomato.com",
        "google" to "https://www.google.com",
        "bing" to "https://www.bing.com",
        "duckduckgo" to "https://duckduckgo.com",
        "duck duck go" to "https://duckduckgo.com",
        "ddg" to "https://duckduckgo.com",
        "yahoo" to "https://search.yahoo.com",
        "ecosia" to "https://www.ecosia.org",
        "brave search" to "https://search.brave.com",
        "startpage" to "https://www.startpage.com",
        "yandex" to "https://yandex.com",
        "spotify" to "https://open.spotify.com",
        "soundcloud" to "https://soundcloud.com",
        "netflix" to "https://www.netflix.com",
        "prime video" to "https://www.primevideo.com",
        "hotstar" to "https://www.hotstar.com",
        "jiohotstar" to "https://www.hotstar.com",
        "twitch" to "https://www.twitch.tv",
        "linkedin" to "https://www.linkedin.com",
        "news" to "https://news.google.com",
        "google news" to "https://news.google.com",
        "bbc" to "https://www.bbc.com/news",
        "bbc news" to "https://www.bbc.com/news",
        "cricbuzz" to "https://www.cricbuzz.com",
        "espn" to "https://www.espn.com",
        "gmail" to "https://mail.google.com",
        "mail" to "https://mail.google.com",
        "outlook" to "https://outlook.live.com",
        "drive" to "https://drive.google.com",
        "google drive" to "https://drive.google.com",
        "docs" to "https://docs.google.com",
        "google docs" to "https://docs.google.com",
        "sheets" to "https://sheets.google.com",
        "maps" to "https://maps.google.com",
        "google maps" to "https://maps.google.com",
        "photos" to "https://photos.google.com",
        "calendar" to "https://calendar.google.com",
        "google translate" to "https://translate.google.com",
        "chatgpt" to "https://chatgpt.com",
        "claude" to "https://claude.ai",
        "gemini" to "https://gemini.google.com",
        "perplexity" to "https://www.perplexity.ai",
        "whatsapp" to "https://web.whatsapp.com",
        "telegram" to "https://web.telegram.org",
        "discord" to "https://discord.com/app",
        "pinterest" to "https://www.pinterest.com",
        "quora" to "https://www.quora.com",
        "medium" to "https://medium.com",
        "hacker news" to "https://news.ycombinator.com",
        "canva" to "https://www.canva.com",
        "notion" to "https://www.notion.so",
        "figma" to "https://www.figma.com",
        "imdb" to "https://www.imdb.com",
        "irctc" to "https://www.irctc.co.in",
        "bookmyshow" to "https://in.bookmyshow.com",
        "speedtest" to "https://fast.com",
        "weather" to "https://www.google.com/search?q=weather",
        "archive" to "https://archive.org",
        "mdn" to "https://developer.mozilla.org"
    )

    private fun enc(q: String): String = runCatching { URLEncoder.encode(q, "UTF-8") }.getOrDefault(q.replace(" ", "+"))

    private fun buildSearchUrl(site: String, query: String): Pair<String, String> {
        val q = enc(query)
        return when (site.lowercase(Locale.ROOT)) {
            "youtube", "yt" -> "YouTube" to "https://m.youtube.com/results?search_query=$q"
            "youtube music", "yt music" -> "YouTube Music" to "https://music.youtube.com/search?q=$q"
            "reddit" -> "Reddit" to "https://www.reddit.com/search/?q=$q"
            "wikipedia", "wiki" -> "Wikipedia" to "https://en.wikipedia.org/w/index.php?search=$q"
            "amazon" -> "Amazon" to "https://www.amazon.in/s?k=$q"
            "flipkart" -> "Flipkart" to "https://www.flipkart.com/search?q=$q"
            "myntra" -> "Myntra" to "https://www.myntra.com/$q"
            "github", "git" -> "GitHub" to "https://github.com/search?q=$q"
            "stackoverflow", "stack overflow" -> "Stack Overflow" to "https://stackoverflow.com/search?q=$q"
            "x", "twitter" -> "X" to "https://x.com/search?q=$q"
            "instagram", "insta", "ig" -> "Instagram" to "https://www.instagram.com/explore/search/keyword/?q=$q"
            "spotify" -> "Spotify" to "https://open.spotify.com/search/$q"
            "maps", "google maps" -> "Google Maps" to "https://www.google.com/maps/search/$q"
            "news", "google news" -> "Google News" to "https://news.google.com/search?q=$q"
            "imdb" -> "IMDb" to "https://www.imdb.com/find/?q=$q"
            "pinterest" -> "Pinterest" to "https://www.pinterest.com/search/pins/?q=$q"
            "quora" -> "Quora" to "https://www.quora.com/search?q=$q"
            "linkedin" -> "LinkedIn" to "https://www.linkedin.com/search/results/all/?keywords=$q"
            "bing" -> "Bing" to "https://www.bing.com/search?q=$q"
            "duckduckgo", "ddg" -> "DuckDuckGo" to "https://duckduckgo.com/?q=$q"
            "yahoo" -> "Yahoo" to "https://search.yahoo.com/search?p=$q"
            "ecosia" -> "Ecosia" to "https://www.ecosia.org/search?q=$q"
            "brave", "brave search" -> "Brave Search" to "https://search.brave.com/search?q=$q"
            "perplexity" -> "Perplexity" to "https://www.perplexity.ai/search?q=$q"
            "images", "google images" -> "Images" to "https://www.google.com/search?tbm=isch&q=$q"
            else -> "Google" to "https://www.google.com/search?q=$q"
        }
    }

    private val SITE_SEARCH_ALT =
        "(youtube music|yt music|youtube|yt|reddit|wikipedia|wiki|amazon|flipkart|myntra|github|git|stack\\s?overflow|twitter|x|instagram|insta|spotify|google maps|maps|google news|news|imdb|pinterest|quora|linkedin|duckduckgo|ddg|brave search|brave|bing|yahoo|ecosia|perplexity|google images|images|google|web)"

    private fun normalize(raw: String): String = raw.trim().lowercase(Locale.ROOT)
        // Preserve Unicode letters & digits so multilingual commands (Hindi, Telugu, Spanish, French, etc.) stay intact
        .replace(Regex("""[^\p{L}\p{N}\s./:'"-]"""), " ")
        .replace(Regex("""\s+"""), " ")
        .trim()

    // Lightweight multilingual verb/noun map (covers common Hindi/Hinglish, Telugu, Spanish, French, German, Portuguese phrases)
    private val MULTILINGUAL_TOKEN_MAP = mapOf(
        // Open / Go
        "kholo" to "open", "khol" to "open", "chalao" to "open", "dikhao" to "open",
        "teruvu" to "open", "teravandi" to "open", "chupinchu" to "open",
        "abre" to "open", "abrir" to "open", "ve" to "open",
        "ouvre" to "open", "ouvrir" to "open", "va" to "open",
        "öffne" to "open", "oeffne" to "open", "offne" to "open",
        "abra" to "open", "열어" to "open", "開いて" to "open",
        // Search
        "dhundo" to "search", "dhoondo" to "search", "khojo" to "search", "vetuku" to "search",
        "busca" to "search", "buscar" to "search", "cherche" to "search", "chercher" to "search",
        "suche" to "search", "suchen" to "search", "pesquisa" to "search", "pesquisar" to "search",
        // Close / Pause / Stop / Resume
        "band" to "close", "aapu" to "pause", "roko" to "pause", "ruk" to "pause",
        "cierra" to "close", "cerrar" to "close", "ferme" to "close", "fermer" to "close",
        "schließe" to "close", "schliesse" to "close", "fechar" to "close",
        "pausa" to "pause", "silencia" to "mute", "silencio" to "mute", "muet" to "mute",
        "stumm" to "mute", "chalu" to "play", "resume" to "resume",
        // Navigation / Scroll
        "wapas" to "back", "piche" to "back", "venakki" to "back", "atrás" to "back", "atras" to "back",
        "retour" to "back", "zurück" to "back", "zurueck" to "back", "voltar" to "back",
        "aage" to "forward", "munduku" to "forward", "recarga" to "reload", "actualizar" to "reload",
        "upar" to "up", "painaku" to "up", "neeche" to "down", "niche" to "down", "kindaku" to "down",
        "arriba" to "up", "abajo" to "down", "haut" to "up", "bas" to "down",
        // Nouns / Modes
        "awaaz" to "volume", "aawaz" to "volume", "awaz" to "volume", "sonido" to "volume", "volumen" to "volume",
        "itihaas" to "history", "historial" to "history", "historique" to "history", "verlauf" to "history",
        "oscuro" to "dark", "sombre" to "dark", "dunkel" to "dark", "escuro" to "dark",
        "claro" to "light", "clair" to "light", "hell" to "light",
        "saaf" to "clear", "mitao" to "clear", "borra" to "clear", "borrar" to "clear", "efface" to "clear", "löschen" to "clear",
        "pestaña" to "tab", "onglet" to "tab", "descargas" to "downloads", "marcadores" to "bookmarks",
        "ajustes" to "settings", "configuración" to "settings", "paramètres" to "settings", "einstellungen" to "settings",
        "compartir" to "share", "partager" to "share", "teilen" to "share", "karo" to ""
    )

    private fun canonicalizeMultilingual(input: String): String {
        val rawTokens = input.split(' ').filter { it.isNotBlank() }
        val mapped = rawTokens.mapNotNull { tok ->
            val rep = MULTILINGUAL_TOKEN_MAP[tok]
            when {
                rep == null -> tok
                rep.isEmpty() -> null
                else -> rep
            }
        }
        val joined = mapped.joinToString(" ").replace(Regex("""\s+"""), " ").trim()
        // Handle SOV word order like "youtube open" / "google search" / "history clear" / "dark mode on"
        val sov = Regex("""^([a-z0-9.-]+)\s+(open|close|clear|delete)$""").find(joined)
        if (sov != null && KNOWN_SITE_ALIASES.containsKey(sov.groupValues[1])) {
            return "${sov.groupValues[2]} ${sov.groupValues[1]}"
        }
        if (joined == "history clear" || joined == "history delete") return "clear history"
        if (joined == "cache clear") return "clear cache"
        if (joined == "cookies clear") return "clear cookies"
        if (joined == "dark" || joined == "oscuro" || joined == "sombre") return "dark mode"
        if (joined == "light" || joined == "claro" || joined == "clair") return "light mode"
        return joined
    }

    private fun normalizeNaturalTimeWords(input: String): String = input
        .replace(Regex("""\bhalf\s+(?:a\s+)?minute\b"""), "30 seconds")
        .replace(Regex("""\ba\s+minute\b|\bone\s+minute\b"""), "60 seconds")
        .replace(Regex("""\btwo\s+minutes\b"""), "120 seconds")
        .replace(Regex("""\ba\s+bit\b|\ba\s+little\b|\bslightly\b"""), "")
        .replace(Regex("""\s+"""), " ")
        .trim()

    private fun stripPoliteLeadAndTail(s: String): String {
        var out = canonicalizeMultilingual(normalizeNaturalTimeWords(OndwaveWakeWordEngine.stripAnyWakePrefix(s).trim()))
        val prefixes = listOf(
            "hey flows ", "hey wave ", "ok flows ", "okay flows ", "flows ", "ondwave ",
            "hey buddy ", "hey friend ", "hey ", "hi ", "yo ", "bro ", "actually ",
            "do me a favor and ", "do me a favour and ", "would you mind ", "do you mind ",
            "could you possibly ", "can you possibly ", "i would like you to ", "i d like you to ",
            "id like you to ", "is it possible to ", "please ", "can you ", "could you ",
            "would you ", "will you ", "can we ", "should we ", "go ahead and ", "just go ahead and ",
            "i want to ", "i wanna ", "i need to ", "i would like to ", "id like to ",
            "let's ", "lets ", "just ", "quickly ", "kindly ", "maybe ", "help me "
        )
        var changed = true
        while (changed) {
            changed = false
            for (p in prefixes) {
                if (out.startsWith(p)) {
                    out = out.removePrefix(p).trim()
                    changed = true
                }
            }
        }
        val suffixes = listOf(
            " please", " for me", " right now", " real quick", " now", " thanks", " thank you",
            " on my browser", " in the browser", " in browser", " if you can", " if possible",
            " for my eyes", " a lot", " very much", " buddy", " bro", " pls"
        )
        changed = true
        while (changed) {
            changed = false
            for (sf in suffixes) {
                if (out.endsWith(sf) && out.length > sf.length + 2) {
                    out = out.removeSuffix(sf).trim()
                    changed = true
                }
            }
        }
        return out
    }

    private fun editDistance(a: String, b: String): Int {
        if (a == b) return 0
        if (a.isEmpty()) return b.length
        if (b.isEmpty()) return a.length
        val prev = IntArray(b.length + 1) { it }
        val curr = IntArray(b.length + 1)
        for (i in a.indices) {
            curr[0] = i + 1
            for (j in b.indices) {
                val cost = if (a[i] == b[j]) 0 else 1
                curr[j + 1] = minOf(curr[j] + 1, prev[j + 1] + 1, prev[j] + cost)
            }
            System.arraycopy(curr, 0, prev, 0, b.length + 1)
        }
        return prev[b.length]
    }

    private fun resolveFuzzySite(token: String): String? {
        KNOWN_SITE_ALIASES[token]?.let { return it }
        if (token.length < 5 || token.contains(' ')) return null
        val maxDist = if (token.length >= 8) 2 else 1
        var best: Pair<String, Int>? = null
        for ((alias, url) in KNOWN_SITE_ALIASES) {
            if (alias.contains(' ') || kotlin.math.abs(alias.length - token.length) > maxDist) continue
            val d = editDistance(token, alias)
            if (d in 1..maxDist && (best == null || d < best.second)) {
                best = url to d
            }
        }
        return best?.first
    }

    private fun resolveFuzzySearchEngine(token: String): Pair<String, String>? {
        SEARCH_ENGINES[token]?.let { return it }
        if (token.length < 4) return null
        val maxDist = if (token.length >= 8) 2 else 1
        for ((k, v) in SEARCH_ENGINES) {
            if (!k.contains(' ') && editDistance(token, k) <= maxDist) return v
        }
        return null
    }

    private fun isLikelyQuestion(text: String): Boolean =
        Regex("""^(who|what|when|where|why|how|which|whose|whom|is|are|was|were|did|does|do|tell\s+me|define|explain)\b""").containsMatchIn(text) &&
            !Regex("""\b(dark|light|night|day|history|cache|cookies?|tab|scroll|mute|unmute|volume|speed|shorts|reels|popup|zoom|download|bookmark|reader|pdf|shield|veil|halo|duckduckgo|google|bing|yahoo|ecosia)\b""").containsMatchIn(text)

    /**
     * Layer 3 — Universal conversational bag-of-concepts resolver.
     * Handles casual phrasing, synonyms, indirect requests, and typos across English & translated tokens
     * while refusing to hijack factual questions.
     */
    private fun parseConversationalIntent(clean: String): VoiceIntent? {
        val t = stripPoliteLeadAndTail(normalize(clean))
        if (t.isBlank() || isLikelyQuestion(t)) return null
        val has = { rx: String -> Regex(rx).containsMatchIn(t) }
        val tokens = t.split(' ').filter { it.isNotBlank() }

        // 1. Destructive / privacy actions (UI always asks confirmation before executing!)
        if (has("""\b(wipe|clear|delete|erase|remove|purge|reset|clean)\b""") && has("""\b(history|browsing\s+log|past\s+sites)\b""")) {
            return VoiceIntent.OpenFeature(BrowserFeature.CLEAR_HISTORY, "Clear history")
        }
        if (has("""\b(wipe|clear|delete|erase|remove|purge)\b""") && has("""\bcache\b""")) {
            return VoiceIntent.OpenFeature(BrowserFeature.CLEAR_CACHE, "Clear cache")
        }
        if (has("""\b(wipe|clear|delete|erase|remove|purge)\b""") && has("""\ball\s+cookies\b""")) {
            return VoiceIntent.OpenFeature(BrowserFeature.CLEAR_COOKIES_ALL, "Clear all cookies")
        }
        if (has("""\b(wipe|clear|delete|burn|forget|reset)\b""") && has("""\b(this\s+site|site\s+data|cookies)\b""")) {
            return VoiceIntent.BurnCurrentSite
        }

        // 2. Search engine switching ("jump my default search over to duckduckgo", "use bing instead")
        if (has("""\b(switch|change|use|set|move|prefer|make)\b""")) {
            for (tok in tokens) {
                if (tok == "google" || tok == "bing" || tok == "duckduckgo" || tok == "ddg" || tok == "yahoo" || tok == "ecosia" ||
                    editDistance(tok, "duckduckgo") <= 2 || editDistance(tok, "ecosia") <= 1
                ) {
                    if (has("""\b(search|engine|default|instead|over)\b""") || tok != "google") {
                        resolveFuzzySearchEngine(tok)?.let { return VoiceIntent.SwitchSearchEngine(it.first, it.second) }
                    }
                }
            }
        }

        // 3. Appearance (dark / light) — "easier on my eyes", "make it darker", "too bright"
        if (has("""\b(darker|dark|night|dim|dimmer|too\s+bright|hurts?\s+(?:my\s+)?eyes|easier\s+on\s+(?:my\s+)?eyes)\b""") && !has("""\b(off|disable|light|brighter)\b""")) {
            return VoiceIntent.SetDarkTheme(true)
        }
        if (has("""\b(brighter|light\s+mode|day\s+mode|too\s+dark|sunlight|daylight)\b""")) {
            return VoiceIntent.SetDarkTheme(false)
        }

        // 4. Sound / Volume / Mute
        if (has("""\b(quiet|quieter|softer|lower|down|reduce|ears?\s+hurt)\b""") && has("""\b(sound|volume|audio|music|video|noise|loud)\b""")) {
            return VoiceIntent.AdjustVolume(-20)
        }
        if (has("""\b(louder|up|boost|raise|increase|cant\s+hear|can't\s+hear)\b""") && has("""\b(sound|volume|audio|music|video)\b""")) {
            return VoiceIntent.AdjustVolume(20)
        }
        if (has("""\b(silence|shut\s+the\s+sound|mute|no\s+sound)\b""")) return VoiceIntent.MediaControl(MediaCommand.MUTE)
        if (has("""\b(unmute|sound\s+back|bring\s+(?:the\s+)?audio\s+back)\b""")) return VoiceIntent.MediaControl(MediaCommand.UNMUTE)

        // 5. Scroll & Home movement
        if (has("""\b(home\s+page|homepage|start\s+page|browser\s+home)\b""") && !has("""\b(add|pin|shortcut)\b""")) {
            return VoiceIntent.Navigate(NavCommand.HOME)
        }
        if (has("""\b(top|beginning|start)\b""") && has("""\b(page|article|screen|scroll|jump|go|back)\b""")) {
            return VoiceIntent.ScrollPage(ScrollDirection.TOP)
        }
        if (has("""\b(bottom|end|footer|comments)\b""") && has("""\b(page|article|screen|scroll|jump|go)\b""")) {
            return VoiceIntent.ScrollPage(ScrollDirection.BOTTOM)
        }
        if (has("""\bscroll\b""") && has("""\b(up|higher|above)\b""")) return VoiceIntent.ScrollPage(ScrollDirection.UP)
        if (has("""\bscroll\b""") && has("""\b(down|lower|more|further|below)\b""")) return VoiceIntent.ScrollPage(ScrollDirection.DOWN)

        // 6. Clutter / Shorts / Reader / Text size
        if (has("""\b(shorts|reels)\b""") && has("""\b(hide|block|remove|rid|stop|no|annoying|off)\b""")) {
            return VoiceIntent.HideShortForm
        }
        if (has("""\b(pop\s*ups?|banners?|cookies?|clutter|overlays?)\b""") && has("""\b(hide|block|remove|rid|close|stop|clean|dismiss)\b""")) {
            return VoiceIntent.RemoveClutter
        }
        if (has("""\b(reader|reading\s+view|article\s+view|clean\s+read)\b""")) return VoiceIntent.OpenReaderMode
        if (has("""\b(text|font|letters|words|writing)\b""") && has("""\b(bigger|larger|huge|easier\s+to\s+read|increase|zoom\s+in)\b""")) {
            return VoiceIntent.SetZoom(15)
        }
        if (has("""\b(text|font|letters|words|writing)\b""") && has("""\b(smaller|tiny|shrink|decrease|zoom\s+out)\b""")) {
            return VoiceIntent.SetZoom(-15)
        }

        // 7. Bookmarks / Downloads / History / Settings / Tabs / Share / Save PDF
        if (has("""\b(save|bookmark|keep|remember)\b""") && has("""\b(this|page|site|article|link)\b""") && !has("""\bpdf\b""")) {
            return VoiceIntent.BookmarkPage
        }
        if (has("""\bpdf\b""") && has("""\b(save|export|make|turn|print|download)\b""")) return VoiceIntent.SaveAsPdf
        if (has("""\b(downloads?|downloaded\s+files)\b""") && has("""\b(open|show|view|go|take|see|my|files)\b""")) {
            return VoiceIntent.OpenFeature(BrowserFeature.DOWNLOADS, "Opening Downloads")
        }
        if (has("""\b(bookmarks?|saved\s+pages|favorites?)\b""") && has("""\b(open|show|view|go|see|my)\b""")) {
            return VoiceIntent.OpenFeature(BrowserFeature.BOOKMARKS, "Opening Bookmarks")
        }
        if (has("""\b(history|recently\s+visited|pages\s+i\s+visited)\b""") && has("""\b(open|show|view|see|my|go)\b""")) {
            return VoiceIntent.OpenFeature(BrowserFeature.HISTORY, "Opening History")
        }
        if (has("""\b(share|send)\b""") && has("""\b(this|page|link|url|site|article)\b""")) {
            return VoiceIntent.OpenFeature(BrowserFeature.SHARE_PAGE, "Sharing page")
        }
        if (has("""\b(copy|grab)\b""") && has("""\b(clean\s+link|clean\s+url|without\s+track)\b""")) {
            return VoiceIntent.CleanAndCopyLink
        }

        // 8. Fuzzy single-word site navigation ("open yutube", "go to instgram", "gogle")
        val openSite = Regex("""^(?:open|visit|launch|go|take\s+me|navigate)\s+(?:to\s+)?([a-z0-9]{4,})$""").find(t)
        if (openSite != null) {
            resolveFuzzySite(openSite.groupValues[1])?.let { return VoiceIntent.OpenUrl(it) }
        }
        if (tokens.size == 1 && tokens[0].length >= 5) {
            resolveFuzzySite(tokens[0])?.let { return VoiceIntent.OpenUrl(it) }
        }

        return null
    }

    /**
     * Plans a spoken or typed input into 1..N sequential local browser actions, OR compiles a
     * spoken automation rule ("whenever I open youtube, set speed 1.5x and hide shorts").
     * NEVER silently routes unrecognized commands to Oryn AI — only explicit "ask ..." does.
     */
    fun planCommands(rawInput: String): PlannedExecution {
        val trimmed = OndwaveWakeWordEngine.stripAnyWakePrefix(rawInput.trim())
        if (trimmed.isBlank()) return PlannedExecution(emptyList())

        // Explicit AI request ONLY when user intentionally says "ask ..." / "explain ..." / "summarize ..."
        val low = trimmed.lowercase(Locale.ROOT)
        val explicitAiMatch = Regex("""^(?:ask(?:\s+oryn(?:\s+ai)?|\s+ai)?|explain|summarize\s+this|tell\s+me\s+about)\s+(.+)$""").find(low)
        if (explicitAiMatch != null && !low.startsWith("summarize page") && !low.startsWith("clean")) {
            val idx = trimmed.length - explicitAiMatch.groupValues[1].length
            val q = trimmed.substring(idx.coerceAtLeast(0)).trim().ifBlank { trimmed }
            return PlannedExecution(listOf(VoiceIntent.AskOryn(q)))
        }

        // Spoken-to-Flow Compiler ("whenever I open youtube, speed 1.5x and hide shorts")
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
            return PlannedExecution(fuseNavigationAndSearchSteps(parsedSteps))
        }

        // Layer 3: Conversational bag-of-concepts & fuzzy matching (works for casual styles, typos & multilingual synonyms)
        parseConversationalIntent(trimmed)?.let { conv ->
            return PlannedExecution(listOf(conv))
        }

        val suggestions = suggestClosestActions(trimmed)
        return PlannedExecution(
            steps = listOf(VoiceIntent.Unmatched(trimmed, suggestions)),
            suggestions = suggestions
        )
    }

    fun parseCommand(rawInput: String): VoiceIntent {
        val plan = planCommands(rawInput)
        return plan.steps.firstOrNull() ?: VoiceIntent.Unmatched(rawInput.trim(), emptyList())
    }

    private fun matchSiteAliasForUrl(url: String): String? {
        val targetHost = OndwaveFlowEngine.extractHostAndPath(url)?.first?.lowercase(Locale.ROOT)?.removePrefix("www.")?.removePrefix("m.") ?: return null
        return KNOWN_SITE_ALIASES.entries.firstOrNull { (_, aliasUrl) ->
            val aHost = OndwaveFlowEngine.extractHostAndPath(aliasUrl)?.first?.lowercase(Locale.ROOT)?.removePrefix("www.")?.removePrefix("m.")
            aHost != null && (targetHost == aHost || targetHost.endsWith(".$aHost") || aHost.endsWith(".$targetHost"))
        }?.key
    }

    /**
     * Fuses adjacent [OpenUrl(site), SearchCurrentSite(q)] or [OpenUrl(site), SearchWeb(Google, q)]
     * into one atomic SearchWeb(site, q, directSearchUrl) step so commands like
     * "open instagram and search for music reels" navigate straight to results without racing DOM load.
     */
    private fun fuseNavigationAndSearchSteps(steps: List<VoiceIntent>): List<VoiceIntent> {
        if (steps.size < 2) return steps
        val out = mutableListOf<VoiceIntent>()
        var i = 0
        while (i < steps.size) {
            val cur = steps[i]
            val next = steps.getOrNull(i + 1)
            if (cur is VoiceIntent.OpenUrl && next != null) {
                val siteKey = matchSiteAliasForUrl(cur.url)
                val fusedQuery = when (next) {
                    is VoiceIntent.SearchCurrentSite -> next.query
                    is VoiceIntent.SearchWeb -> if (next.site.equals("Google", ignoreCase = true) || next.site.equals("Web", ignoreCase = true)) next.query else null
                    else -> null
                }
                if (!siteKey.isNullOrBlank() && !fusedQuery.isNullOrBlank()) {
                    val (label, targetUrl) = buildSearchUrl(siteKey, fusedQuery.trim())
                    out.add(VoiceIntent.SearchWeb(label, fusedQuery.trim(), targetUrl))
                    i += 2
                    continue
                }
            }
            out.add(cur)
            i++
        }
        return out
    }

    private fun splitMultiStep(raw: String): List<String> {
        val low = raw.lowercase(Locale.ROOT)
        if (Regex("""^(?:search|look\s+up|find\s+on|play)\s+.+\s+(?:for|on)\s+""").containsMatchIn(low) &&
            !low.contains(" then ") && !low.contains(",")
        ) {
            return listOf(raw.trim())
        }
        if (Regex("""^(?:type|write|enter|fill)\s+""").containsMatchIn(low) &&
            !low.contains(" then ") && !low.contains(",")
        ) {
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
        val t = stripPoliteLeadAndTail(normalize(trimmed))
        if (t.isBlank()) return null

        // 1. Flow master / wake word / builder / macro / settings
        if (t.matches(Regex("""^(pause|stop|disable|mute|turn\s+off)\s+(all\s+)?flows?$"""))) {
            return VoiceIntent.SetFlowsMaster(false)
        }
        if (t.matches(Regex("""^(resume|start|enable|unpause|turn\s+on)(\s+(all\s+)?flows?)?$"""))) {
            return VoiceIntent.SetFlowsMaster(true)
        }
        if (Regex("""^(?:turn\s+off|disable|pause|stop)\s+(?:the\s+)?(?:wake\s+word|hands\s*free|hey\s+flows|hey\s+wave)$""").containsMatchIn(t)) {
            return VoiceIntent.SetWakeWordEnabled(false)
        }
        if (Regex("""^(?:turn\s+on|enable|resume|start)\s+(?:the\s+)?(?:wake\s+word|hands\s*free|hey\s+flows|hey\s+wave)$""").containsMatchIn(t)) {
            return VoiceIntent.SetWakeWordEnabled(true)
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
        if (t == "flows settings" || t == "flow settings" || t == "voice settings" || t == "change voice" || t == "assistant voice" || t == "wake word settings") {
            return VoiceIntent.OpenFeature(BrowserFeature.FLOWS_SETTINGS, "Opening Flows Settings")
        }

        // 2. Search Engine Switching ("switch to duckduckgo", "use google search", "change search engine to bing")
        val engineSwitch = Regex(
            """^(?:switch|change|set)(?:\s+(?:my|the|default))?(?:\s+search)?(?:\s+engine)?\s+(?:to\s+)?(microsoft\s+bing|duck\s*duck\s*go|google|bing|ddg|yahoo|ecosia)(?:\s+search)?$"""
        ).find(t) ?: Regex(
            """^use\s+(microsoft\s+bing|duck\s*duck\s*go|google|bing|ddg|yahoo|ecosia)(?:\s+(?:search|engine|as\s+search(?:\s+engine)?))?$"""
        ).find(t)
        if (engineSwitch != null) {
            val rawEng = engineSwitch.groupValues[1].replace(Regex("""\s+"""), " ").trim()
            val mapped = SEARCH_ENGINES[rawEng] ?: SEARCH_ENGINES[rawEng.replace(" ", "")]
            if (mapped != null) {
                return VoiceIntent.SwitchSearchEngine(mapped.first, mapped.second)
            }
        }

        // 3. Built-in templates
        if (t.contains("cinema night") || t.contains("movie mode")) {
            return VoiceIntent.RunTemplate("cinema_night", "Cinema Night activated")
        }
        if (t.contains("night study") || t.contains("study calm") || t.contains("study mode")) {
            return VoiceIntent.RunTemplate("night_calm", "Night Study Calm activated")
        }
        if (t.contains("deep reader") || t.contains("deep focus reader")) {
            return VoiceIntent.RunTemplate("deep_reader", "Deep Focus Reader activated")
        }

        // 4. Media controls, speed, volume, captions, theater, loop, skip ad
        val speedMatch = Regex("""(?:(?:set\s+)?(?:video\s+)?(?:speed|playback)|play(?:\s+at)?)\s*(?:to|at)?\s*(0\.5|0\.75|1\.25|1\.5|1\.50|1\.75|2|2\.0|2\.5|3|1|1\.0)\s*x?""").find(t)
        if (speedMatch != null) {
            val spd = speedMatch.groupValues[1].toDoubleOrNull() ?: 1.0
            return VoiceIntent.SetVideoSpeed(spd)
        }
        if (t.matches(Regex("""^(\d(?:\.\d{1,2})?)\s*x(\s+speed)?$"""))) {
            val spd = Regex("""\d(?:\.\d{1,2})?""").find(t)?.value?.toDoubleOrNull() ?: 1.0
            return VoiceIntent.SetVideoSpeed(spd.coerceIn(0.5, 3.0))
        }
        if (t.contains("normal speed") || t.contains("reset speed") || t == "1x") return VoiceIntent.SetVideoSpeed(1.0)
        if (t.contains("double speed")) return VoiceIntent.SetVideoSpeed(2.0)
        if (t.contains("half speed")) return VoiceIntent.SetVideoSpeed(0.5)
        if (t == "speed up" || t == "faster" || t == "play faster" || t == "increase speed") return VoiceIntent.AdjustVideoSpeed(0.25)
        if (t == "slow down" || t == "slower" || t == "play slower" || t == "decrease speed") return VoiceIntent.AdjustVideoSpeed(-0.25)

        val volSet = Regex("""^(?:set\s+)?volume(?:\s+to)?\s+(\d{1,3})\s*%?$""").find(t)
        if (volSet != null) {
            val pct = (volSet.groupValues[1].toIntOrNull() ?: 50).coerceIn(0, 100)
            return VoiceIntent.AdjustVolume(0, absolutePercent = pct)
        }
        if (t == "max volume" || t == "full volume") return VoiceIntent.AdjustVolume(0, absolutePercent = 100)
        if (t == "half volume") return VoiceIntent.AdjustVolume(0, absolutePercent = 50)
        if (t in setOf("volume up", "louder", "turn up", "turn it up", "increase volume", "sound up")) return VoiceIntent.AdjustVolume(20)
        if (t in setOf("volume down", "quieter", "softer", "turn down", "turn it down", "decrease volume", "lower volume", "sound down")) return VoiceIntent.AdjustVolume(-20)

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
        if (t == "skip ad" || t == "skip ads" || t == "close ad") return VoiceIntent.MediaControl(MediaCommand.SKIP_AD)
        if (t == "next video" || t == "next song" || t == "next track" || t == "skip video" || t == "skip song") return VoiceIntent.MediaControl(MediaCommand.NEXT_TRACK)
        if (t == "previous video" || t == "previous song" || t == "previous track" || t == "last song") return VoiceIntent.MediaControl(MediaCommand.PREV_TRACK)
        if (t == "restart video" || t == "start over" || t == "replay video" || t == "play from beginning") return VoiceIntent.MediaControl(MediaCommand.RESTART)
        if (t.contains("caption") || t.contains("subtitle") || t == "cc") return VoiceIntent.MediaControl(MediaCommand.CAPTIONS)
        if (t == "loop video" || t == "loop" || t == "repeat video" || t == "toggle loop") return VoiceIntent.MediaControl(MediaCommand.LOOP)
        if (t == "theater mode" || t == "theatre mode" || t == "cinema view") return VoiceIntent.MediaControl(MediaCommand.THEATER)
        if (t == "mute" || t == "mute video" || t == "mute audio" || t == "mute tab" || t == "silence") return VoiceIntent.MediaControl(MediaCommand.MUTE)
        if (t == "unmute" || t == "unmute video" || t == "unmute audio" || t == "unmute tab") return VoiceIntent.MediaControl(MediaCommand.UNMUTE)
        if (t == "pause video" || t == "pause media" || t == "pause song" || t == "pause music" || t == "pause") return VoiceIntent.MediaControl(MediaCommand.PAUSE)
        if (t == "play video" || t == "play media" || t == "play song" || t == "resume video" || t == "resume playback" || t == "play") return VoiceIntent.MediaControl(MediaCommand.PLAY)
        if (t == "fullscreen" || t == "full screen" || t == "enter fullscreen" || t == "exit fullscreen") return VoiceIntent.MediaControl(MediaCommand.FULLSCREEN)

        // 5. Navigation & Tabs (incl. next/prev/duplicate/tab N/close others)
        if (t == "go back" || t == "back" || t == "previous page" || t == "navigate back") return VoiceIntent.Navigate(NavCommand.BACK)
        if (t == "go forward" || t == "forward" || t == "next page" || t == "navigate forward") return VoiceIntent.Navigate(NavCommand.FORWARD)
        if (t == "hard reload" || t == "force reload" || t == "hard refresh" || t == "force refresh") return VoiceIntent.Navigate(NavCommand.HARD_RELOAD)
        if (t == "stop loading" || t == "cancel loading") return VoiceIntent.Navigate(NavCommand.STOP_LOADING)
        if (t == "refresh" || t == "reload" || t == "refresh page" || t == "reload page" || t == "reload tab") return VoiceIntent.Navigate(NavCommand.RELOAD)
        if (Regex("""^(?:(?:go|take\s+me|bring\s+me|return|back|navigate|open)\s+(?:to\s+)?(?:the\s+|my\s+|our\s+)?)?(?:browser\s+)?(?:home(?:\s+page|\s+screen)?|homepage|start\s+page)$""").containsMatchIn(t)) {
            return VoiceIntent.Navigate(NavCommand.HOME)
        }
        if (t == "next tab" || t == "switch to next tab") return VoiceIntent.OpenFeature(BrowserFeature.NEXT_TAB, "Switched to next tab")
        if (t == "previous tab" || t == "prev tab" || t == "last viewed tab") return VoiceIntent.OpenFeature(BrowserFeature.PREV_TAB, "Switched to previous tab")
        if (t == "first tab") return VoiceIntent.SwitchToTab(0)
        if (t == "last tab") return VoiceIntent.SwitchToTab(-1)
        val tabNum = Regex("""^(?:switch\s+to\s+|go\s+to\s+|open\s+)?tab\s+(\d{1,2})$""").find(t)
        if (tabNum != null) {
            val n = (tabNum.groupValues[1].toIntOrNull() ?: 1).coerceAtLeast(1)
            return VoiceIntent.SwitchToTab(n - 1)
        }
        if (t == "duplicate tab" || t == "clone tab" || t == "copy tab") return VoiceIntent.OpenFeature(BrowserFeature.DUPLICATE_TAB, "Duplicated tab")
        if (t == "show tabs" || t == "open tabs" || t == "tabs" || t == "tab switcher" || t == "all tabs") return VoiceIntent.OpenFeature(BrowserFeature.SHOW_TABS, "Opening tabs")
        if (t == "close other tabs" || t == "close all other tabs") return VoiceIntent.OpenFeature(BrowserFeature.CLOSE_OTHER_TABS, "Close other tabs")
        if (t == "close tab" || t == "close this tab" || t == "shut tab") return VoiceIntent.OpenFeature(BrowserFeature.CLOSE_TAB, "Closed tab")
        if (t == "close all tabs" || t == "clear all tabs") return VoiceIntent.OpenFeature(BrowserFeature.CLOSE_ALL_TABS, "Close all tabs")
        if (t.contains("private tab") || t.contains("incognito") || t.contains("ghost tab")) {
            return VoiceIntent.OpenFeature(BrowserFeature.PRIVATE_TAB, "Opened private tab")
        }
        if (t == "new tab" || t == "open new tab" || t == "add tab") return VoiceIntent.OpenFeature(BrowserFeature.NEW_TAB, "Opened new tab")
        if (t.contains("desktop site") || t.contains("desktop mode") || t.contains("desktop view")) {
            val enable = !(t.contains("off") || t.contains("disable") || t.contains("exit"))
            return VoiceIntent.SetDesktopMode(enable)
        }
        if (t.contains("mobile site") || t.contains("mobile mode") || t.contains("mobile view")) {
            return VoiceIntent.SetDesktopMode(false)
        }

        // 6. Zoom & Data Saver
        if (t in setOf("zoom in", "bigger text", "larger text", "increase text size", "make text bigger", "text bigger")) {
            return VoiceIntent.SetZoom(15)
        }
        if (t in setOf("zoom out", "smaller text", "decrease text size", "make text smaller", "text smaller")) {
            return VoiceIntent.SetZoom(-15)
        }
        if (t in setOf("reset zoom", "normal zoom", "default zoom", "normal text size", "reset text size")) {
            return VoiceIntent.SetZoom(0, absolutePercent = 100)
        }
        val zoomPct = Regex("""^(?:zoom|text\s+size)(?:\s+to)?\s+(\d{2,3})\s*%?$""").find(t)
        if (zoomPct != null) {
            return VoiceIntent.SetZoom(0, absolutePercent = (zoomPct.groupValues[1].toIntOrNull() ?: 100).coerceIn(50, 200))
        }
        if (t in setOf("data saver on", "enable data saver", "block images", "hide images", "lite mode")) {
            return VoiceIntent.SetDataSaver(true)
        }
        if (t in setOf("data saver off", "disable data saver", "show images", "load images")) {
            return VoiceIntent.SetDataSaver(false)
        }

        // 7. Active-Page Search, DOM control (Scroll, Auto-Scroll, Click, Type, Write, Clear, Submit, Extract, Find)
        if (t in setOf("stop scrolling", "stop scroll", "stop auto scroll", "pause scrolling", "pause scroll")) {
            return VoiceIntent.StopAutoScroll
        }
        if (Regex("""^(?:keep\s+scrolling|auto[\s-]?scroll|scroll\s+continuously|scroll\s+slowly|scroll\s+automatically)(?:\s+(up|down))?$""").containsMatchIn(t)) {
            val dir = if (t.contains("up")) ScrollDirection.UP else ScrollDirection.DOWN
            return VoiceIntent.StartAutoScroll(dir)
        }
        if (t.contains("scroll to top") || t == "go to top" || t == "top of page" || t == "back to top" || t == "jump to top") return VoiceIntent.ScrollPage(ScrollDirection.TOP)
        if (t.contains("scroll to bottom") || t == "go to bottom" || t == "bottom of page" || t == "end of page" || t == "jump to bottom") return VoiceIntent.ScrollPage(ScrollDirection.BOTTOM)
        if (t == "scroll down" || t == "page down" || t == "down" || t == "scroll") return VoiceIntent.ScrollPage(ScrollDirection.DOWN)
        if (t == "scroll up" || t == "page up" || t == "up") return VoiceIntent.ScrollPage(ScrollDirection.UP)

        if (t in setOf("clear input", "clear field", "clear search box", "clear text", "erase text", "delete text")) {
            return VoiceIntent.ClearFocusedField
        }
        if (t in setOf("press enter", "hit enter", "submit", "submit form", "hit go", "hit search", "send form")) {
            return VoiceIntent.PressEnter
        }

        // "search lo-fi here" / "search this site for iphone" / "search on this page for cats"
        val hereSearch = Regex("""^(?:search|look\s+up)\s+(?:this\s+(?:page|site)|here)\s+(?:for\s+)?(.+)$""").find(t)
            ?: Regex("""^(?:search|look\s+up)\s+(?:for\s+)?(.+?)\s+(?:here|on\s+this\s+(?:page|site)|in\s+this\s+(?:page|site))$""").find(t)
        if (hereSearch != null) {
            val q = hereSearch.groupValues[1].trim()
            if (q.isNotBlank()) return VoiceIntent.SearchCurrentSite(q)
        }

        // "fill email with test@x.com"
        val fillWith = Regex("""^(?:fill|set)\s+(?:the\s+)?["']?(.+?)["']?\s+(?:with|to)\s+["']?(.+?)["']?$""", RegexOption.IGNORE_CASE).find(trimmed)
        if (fillWith != null) {
            val field = fillWith.groupValues[1].trim()
            val value = fillWith.groupValues[2].trim()
            if (field.isNotBlank() && value.isNotBlank() && !field.lowercase(Locale.ROOT).contains("speed") && !field.lowercase(Locale.ROOT).contains("volume") && !field.lowercase(Locale.ROOT).contains("engine")) {
                return VoiceIntent.TypeIntoElement(value, field)
            }
        }
        // "type hello in search box" / "write john in name"
        val typeInto = Regex("""^(?:type|enter|fill|write)\s+["']?(.+?)["']?\s+(?:in|into|inside)\s+(?:the\s+)?["']?(.+?)["']?$""", RegexOption.IGNORE_CASE).find(trimmed)
        if (typeInto != null) {
            return VoiceIntent.TypeIntoElement(typeInto.groupValues[1].trim(), typeInto.groupValues[2].trim())
        }
        // "type hello world" / "write hello" (targets focused input or visible search box!)
        val typePlain = Regex("""^(?:type|write)\s+["']?(.+?)["']?$""", RegexOption.IGNORE_CASE).find(trimmed)
        if (typePlain != null) {
            val v = typePlain.groupValues[1].trim()
            if (v.isNotBlank() && v.length <= 140) return VoiceIntent.TypeIntoElement(v, "")
        }

        val clickMatch = Regex("""^(?:click|tap|press|hit|open\s+button|select)\s+(?:on\s+|the\s+)?["']?(.+?)["']?$""").find(t)
        if (clickMatch != null) {
            val label = clickMatch.groupValues[1].trim()
            if (label.isNotBlank() && label.length <= 48 && !KNOWN_SITE_ALIASES.containsKey(label)) {
                return VoiceIntent.ClickElement(label)
            }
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

        // 8. Site-specific search ("search youtube for X", "search X on youtube", "play X on youtube", "youtube search X")
        val playOnYt = Regex("""^play\s+(.+?)\s+on\s+(youtube\s+music|yt\s+music|youtube|yt|spotify)$""").find(t)
        if (playOnYt != null) {
            val (label, url) = buildSearchUrl(playOnYt.groupValues[2], playOnYt.groupValues[1].trim())
            return VoiceIntent.SearchWeb(label, playOnYt.groupValues[1].trim(), url)
        }
        val searchOn = Regex("""^(?:search|look\s+up|find)\s+(?:on\s+|in\s+)?$SITE_SEARCH_ALT\s+(?:for\s+)?(.+)$""").find(t)
        if (searchOn != null) {
            val q = searchOn.groupValues[2].trim()
            if (q.isNotBlank()) {
                val (siteLabel, url) = buildSearchUrl(searchOn.groupValues[1], q)
                return VoiceIntent.SearchWeb(siteLabel, q, url)
            }
        }
        val searchOnSuffix = Regex("""^(?:search|look\s+up|find)\s+(?:for\s+)?(.+?)\s+(?:on|in)\s+$SITE_SEARCH_ALT$""").find(t)
        if (searchOnSuffix != null) {
            val q = searchOnSuffix.groupValues[1].trim()
            if (q.isNotBlank()) {
                val (siteLabel, url) = buildSearchUrl(searchOnSuffix.groupValues[2], q)
                return VoiceIntent.SearchWeb(siteLabel, q, url)
            }
        }
        val sitePrefixSearch = Regex("""^$SITE_SEARCH_ALT\s+search\s+(?:for\s+)?(.+)$""").find(t)
        if (sitePrefixSearch != null) {
            val q = sitePrefixSearch.groupValues[2].trim()
            if (q.isNotBlank()) {
                val (siteLabel, url) = buildSearchUrl(sitePrefixSearch.groupValues[1], q)
                return VoiceIntent.SearchWeb(siteLabel, q, url)
            }
        }
        val genericSearch = Regex("""^(?:search\s+(?:for\s+|the\s+web\s+for\s+)?|google\s+|bing\s+|look\s+up\s+)(.+)$""").find(t)
        if (genericSearch != null) {
            val q = genericSearch.groupValues[1].trim()
            val eng = when {
                t.startsWith("bing ") -> "bing"
                else -> "google"
            }
            val (siteLabel, url) = buildSearchUrl(eng, q)
            return VoiceIntent.SearchWeb(siteLabel, q, url)
        }

        // 9. Cosmetic, Reading, Audio, PDF, Translate, Bookmark, Share, Clipboard, Privacy
        if (t.contains("hide shorts") || t.contains("block shorts") || t.contains("hide reels") || t.contains("block reels") || t.contains("clean feed")) {
            return VoiceIntent.HideShortForm
        }
        if (t.contains("remove popup") || t.contains("hide popup") || t.contains("remove clutter") || t.contains("hide cookie") || t.contains("close cookie") || t.contains("clean page")) {
            return VoiceIntent.RemoveClutter
        }
        if (t.contains("reader mode") || t.contains("open reader") || t.contains("read mode") || t == "clean article") {
            return VoiceIntent.OpenReaderMode
        }
        if (t.contains("stop reading") || t.contains("stop speaking") || t == "quiet" || t.contains("stop tts") || t == "shut up") {
            return VoiceIntent.StopReading
        }
        if (t.contains("read aloud") || t.contains("read this page") || t.contains("read page") || t.contains("listen to page") || t.contains("speak page")) {
            return VoiceIntent.ReadAloud
        }
        if (t.contains("save pdf") || t.contains("save as pdf") || t.contains("export pdf") || t.contains("print page") || t == "print") {
            return VoiceIntent.SaveAsPdf
        }
        if (t.contains("translate")) return VoiceIntent.TranslatePage
        if (t == "share" || t == "share page" || t == "share this page" || t == "share link" || t == "share url") {
            return VoiceIntent.OpenFeature(BrowserFeature.SHARE_PAGE, "Sharing page")
        }
        if (t == "copy title" || t == "copy page title") return VoiceIntent.OpenFeature(BrowserFeature.COPY_TITLE, "Copied title")
        if (t == "copy url" || t == "copy address" || t == "copy page link") return VoiceIntent.OpenFeature(BrowserFeature.COPY_URL, "Copied link")
        if (t == "paste and go" || t == "open clipboard" || t == "open copied link") return VoiceIntent.OpenFeature(BrowserFeature.PASTE_AND_GO, "Opening clipboard link")
        if (t == "add shortcut" || t == "pin to home" || t == "add to start page") return VoiceIntent.OpenFeature(BrowserFeature.ADD_SHORTCUT, "Added shortcut")
        if (t.contains("remove bookmark") || t.contains("delete bookmark") || t.contains("unbookmark")) {
            return VoiceIntent.OpenFeature(BrowserFeature.REMOVE_BOOKMARK, "Opening saved pages")
        }
        if (t.contains("bookmark") || t == "save page" || t == "save this page" || t == "favorite" || t == "favourite") return VoiceIntent.BookmarkPage
        if (t.contains("listen later") || t.contains("add to queue")) return VoiceIntent.SaveToListenLater
        if (t.contains("dark mode") || t.contains("night mode") || t.contains("dark theme") || t == "go dark" || t == "dim page") {
            return VoiceIntent.SetDarkTheme(true)
        }
        if (t.contains("light mode") || t.contains("day mode") || t.contains("daylight mode") || t.contains("light theme") || t == "go light") {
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
        if (t.contains("clear history") || t.contains("delete history") || t.contains("wipe history")) {
            return VoiceIntent.OpenFeature(BrowserFeature.CLEAR_HISTORY, "Clear history")
        }
        if (t.contains("clear cache") || t.contains("wipe cache") || t.contains("flush cache")) {
            return VoiceIntent.OpenFeature(BrowserFeature.CLEAR_CACHE, "Clear cache")
        }
        if (t.contains("clear all cookies") || t.contains("delete all cookies")) {
            return VoiceIntent.OpenFeature(BrowserFeature.CLEAR_COOKIES_ALL, "Clear all cookies")
        }
        if (t.contains("burn session") || t.contains("wipe everything") || t.contains("clear session")) {
            return VoiceIntent.BurnSession
        }
        if (t.contains("burn site") || t.contains("burn this site") || t.contains("burn tab") || t.contains("clear cookies") || t.contains("wipe site") || t.contains("forget site")) {
            return VoiceIntent.BurnCurrentSite
        }
        if (t.matches(Regex("""^(turn\s+off|disable|pause)\s+(?:the\s+)?(?:shield|ad\s*block(?:er)?|ads\s+blocker)$"""))) {
            return VoiceIntent.SetShieldEnabled(false)
        }
        if (t.matches(Regex("""^(turn\s+on|enable|resume)\s+(?:the\s+)?(?:shield|ad\s*block(?:er)?|ads\s+blocker)$"""))) {
            return VoiceIntent.SetShieldEnabled(true)
        }

        // 10. Halo presets
        if (t.contains("halo")) {
            return when {
                t.contains("off") || t.contains("disable") || t.contains("stop") -> VoiceIntent.SetHaloMode(HaloModeAction.OFF)
                t.contains("warm") || t.contains("theater") || t.contains("theatre") -> VoiceIntent.SetHaloMode(HaloModeAction.WARM)
                t.contains("music") || t.contains("beat") || t.contains("pulse") -> VoiceIntent.SetHaloMode(HaloModeAction.MUSIC)
                t.contains("cinema") || t.contains("on") || t.contains("enable") -> VoiceIntent.SetHaloMode(HaloModeAction.CINEMA)
                else -> VoiceIntent.OpenFeature(BrowserFeature.HALO, "Opening Halo")
            }
        }

        // 11. Ondwave browser hubs & tools (natural phrasing — strips "open", "our", "my", "the", "ondwave", "browser", etc.)
        val isExternalSearchOrDomain = t.startsWith("search ") || t.startsWith("google ") ||
            t.startsWith("bing ") || t.startsWith("find ") || t.contains("google news") ||
            Regex("""\b[a-z0-9-]+\.(?:com|org|net|in|io|ai|co|dev|app|edu|gov|tv|me)\b""").containsMatchIn(t)
        val featureTarget = t
            .replace(Regex("""^(?:open|show|launch|view|check|bring|pull|take|go|navigate|head|let|switch|get|display)\s+(?:up\s+|me\s+|to\s+|see\s+)*"""), "")
            .replace(Regex("""^(?:(?:our|my|your|the|this|app|apps|browser|browsers|ondwave|fokk|oryn|built\s*in|today'?s?|latest|current)\s+)+"""), "")
            .replace(Regex("""\s+(?:page|screen|tab|section|panel|menu|view|please|now)$"""), "")
            .trim()
        if (!isExternalSearchOrDomain && featureTarget.isNotBlank()) {
            val ft = featureTarget
            when {
                ft in setOf("news brief", "daily brief", "morning brief", "evening brief", "news digest", "news", "our news", "today news", "todays news", "latest news", "top news", "headlines", "top headlines", "news summary", "briefing", "brief", "breaking news") ||
                    ft.contains("news brief") || ft.contains("daily brief") || ft.contains("morning brief") ||
                    ft.contains("evening brief") || ft.contains("news digest") || ft.contains("news briefing") ||
                    ft.contains("headline") ->
                    return VoiceIntent.OpenFeature(BrowserFeature.NEWS_BRIEF, "Opening News Brief")
                ft in setOf("epoch", "watchers", "price watchers", "snapshots", "saved snapshots") || ft.contains("epoch") ->
                    return VoiceIntent.OpenFeature(BrowserFeature.EPOCH, "Opening Epoch")
                ft in setOf("downloads", "download list", "downloaded files", "download manager") ->
                    return VoiceIntent.OpenFeature(BrowserFeature.DOWNLOADS, "Opening Downloads")
                ft in setOf("flows history", "flow history", "voice history", "command history", "automation history", "assistant history") ->
                    return VoiceIntent.OpenFeature(BrowserFeature.FLOWS_HISTORY, "Opening Flows History")
                ft in setOf("history", "browsing history", "recent history", "recent pages", "visited pages") ->
                    return VoiceIntent.OpenFeature(BrowserFeature.HISTORY, "Opening History")
                ft in setOf("bookmarks", "saved pages", "favorites", "favourites", "reading list", "saved sites", "saved links") ->
                    return VoiceIntent.OpenFeature(BrowserFeature.BOOKMARKS, "Opening Bookmarks")
                ft in setOf("sports", "live sports", "scores", "live scores", "match scores", "fixtures", "standings", "scoreboard") ->
                    return VoiceIntent.OpenFeature(BrowserFeature.SPORTS, "Opening Live Sports")
                ft in setOf("flows settings", "flow settings", "voice settings", "assistant settings", "assistant voice", "change voice", "wake word settings", "mic settings") ->
                    return VoiceIntent.OpenFeature(BrowserFeature.FLOWS_SETTINGS, "Opening Flows Settings")
                ft in setOf("my flows", "flows", "all flows", "automations", "routines") ->
                    return VoiceIntent.OpenFeature(BrowserFeature.MY_FLOWS, "Opening My Flows")
                ft in setOf("templates", "flow templates", "automation templates", "presets") ->
                    return VoiceIntent.OpenFeature(BrowserFeature.TEMPLATES, "Opening Flow templates")
                ft in setOf("activity", "flow activity", "flow log", "flows log", "automation log", "log", "logs") ->
                    return VoiceIntent.OpenFeature(BrowserFeature.ACTIVITY, "Opening Activity")
                ft in setOf("settings", "preferences", "options", "general settings") ->
                    return VoiceIntent.OpenFeature(BrowserFeature.SETTINGS, "Opening Settings")
                ft in setOf("listen later", "audio queue", "listen queue") ->
                    return VoiceIntent.OpenFeature(BrowserFeature.LISTEN_LATER, "Opening Listen Later")
                ft.contains("split screen") || ft.contains("dual screen") || ft.contains("dual deck") || ft == "side by side" ->
                    return VoiceIntent.OpenFeature(BrowserFeature.SPLIT_SCREEN, "Toggled split screen")
                ft.contains("veil") || ft in setOf("vpn", "proxy", "private tunnel", "shield vpn") ->
                    return VoiceIntent.OpenFeature(BrowserFeature.VEIL, "Opening ondwave Veil")
                ft.contains("media grabber") || ft.contains("video grabber") || ft.contains("grab video") || ft.contains("download video") || ft == "grab media" ->
                    return VoiceIntent.OpenFeature(BrowserFeature.MEDIA_GRABBER, "Opening Media Grabber")
                ft.contains("qr") || ft.contains("scan code") || ft in setOf("scanner", "barcode scanner") ->
                    return VoiceIntent.OpenFeature(BrowserFeature.QR_SCANNER, "Opening QR Scanner")
            }
        }

        // 12. Open known site alias (supports multi-word aliases like "prime video", "google maps", "stack overflow") or domain
        val navMatch = Regex("""^(?:open|go\s+to|visit|launch|navigate\s+to|take\s+me\s+to|bring\s+up|pull\s+up|show\s+me|head\s+to|load)\s+(?:our\s+|the\s+|my\s+)?(.+)$""").find(t)
        if (navMatch != null) {
            val target = navMatch.groupValues[1].trim()
            KNOWN_SITE_ALIASES[target]?.let { return VoiceIntent.OpenUrl(it) }
            if (!target.contains(' ') && target.contains('.') && !target.startsWith('.') && !target.endsWith('.')) {
                return VoiceIntent.OpenUrl(if (target.startsWith("http")) target else "https://$target")
            }
            if (!target.contains(' ') && target.matches(Regex("""^localhost(?::\d{2,5})?$"""))) {
                return VoiceIntent.OpenUrl("http://$target")
            }
        }
        KNOWN_SITE_ALIASES[t]?.let { return VoiceIntent.OpenUrl(it) }
        if (!t.contains(' ') && t.matches(Regex("""^[a-z0-9-]+(?:\.[a-z0-9-]+)*\.(com|org|net|in|io|ai|co|dev|app|edu|gov|tv|me)$"""))) {
            return VoiceIntent.OpenUrl("https://$t")
        }

        return null
    }

    private val ACTION_CATALOG = listOf(
        "Switch to DuckDuckGo" to "switch to duckduckgo",
        "Search this page" to "search here for news",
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
        "Next tab" to "next tab",
        "Zoom in" to "zoom in",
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
        "Clean Link" to "copy clean link",
        "Night Mode" to "dark mode",
        "Burn Site" to "burn site"
    )
}

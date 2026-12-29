package com.adshield.app.engine

import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import java.util.Locale

/**
 * Tier 1 Hybrid Browser Agent Planner for ondwave Flows.
 *
 * Uses strict JSON tool-calling over the live numbered DOM map (OndwaveDomMap) via Oryn's
 * existing multi-org relay/key pool (0 MB APK bloat). Understands ANY language, phrasing,
 * slang, and multi-step page task while enforcing strict schema allowlists and mandatory
 * safety pauses before payments, deletions, passwords, OTPs, or CAPTCHAs.
 */
object OndwaveAgentPlanner {

    const val MAX_STEPS = 6

    private val SENSITIVE_LABEL_RX = Regex(
        """\b(pay|pay\s+now|buy\s+now|place\s+order|checkout|purchase|confirm\s+payment|delete\s+account|remove\s+account|delete\s+all|clear\s+history|wipe|send\s+money|transfer|bank|password|passcode|otp|cvv|card\s+number|captcha|sign\s+out|log\s+out|unsubscribe)\b""",
        RegexOption.IGNORE_CASE
    )

    sealed class AgentStep(val label: String) {
        data class ClickId(val id: Int, val targetLabel: String) : AgentStep("Clicking $targetLabel")
        data class TypeId(val id: Int, val text: String, val submit: Boolean, val targetLabel: String) :
            AgentStep("Typing into $targetLabel")
        data class Scroll(val direction: String) : AgentStep("Scrolled $direction")
        data class OpenUrl(val url: String) : AgentStep("Opening ${OndwaveFlowEngine.extractHostAndPath(url)?.first ?: url}")
        data class SearchSite(val site: String, val query: String, val url: String) :
            AgentStep("Searching $site for \"$query\"")
        data class SearchCurrentSite(val query: String) : AgentStep("Searching this page for \"$query\"")
        data class SwitchEngine(val engineKey: String, val displayName: String) :
            AgentStep("Search engine set to $displayName")
        data class Media(val cmd: String, val speed: Double? = null, val seekSec: Int? = null) :
            AgentStep(
                when {
                    speed != null -> "Speed ${speed}x"
                    seekSec != null -> if (seekSec >= 0) "Skipped +${seekSec}s" else "Rewound ${seekSec}s"
                    else -> cmd.replace('_', ' ').replaceFirstChar { it.titlecase(Locale.ROOT) }
                }
            )
        data class Nav(val cmd: String) : AgentStep(cmd.replace('_', ' ').replaceFirstChar { it.titlecase(Locale.ROOT) })
        data class Tab(val cmd: String, val index: Int? = null) : AgentStep("Tab $cmd")
        data class Theme(val dark: Boolean) : AgentStep(if (dark) "Night mode on" else "Day mode on")
        data class Clean(val kind: String) : AgentStep(
            when (kind) {
                "shorts" -> "Shorts & Reels hidden"
                "popups" -> "Popups hidden"
                else -> "Reader Mode"
            }
        )
        data class Extract(val kind: String) : AgentStep("Extracting $kind")
        data class AskConfirm(val reason: String, val pendingClickId: Int? = null, val pendingAction: String = "") :
            AgentStep("Confirmation needed")
        data class AskOryn(val query: String) : AgentStep("Opening Oryn AI")
    }

    data class AgentPlan(
        val reply: String,
        val steps: List<AgentStep>,
        val saveableFlow: OndwaveFlowEngine.FlowRule? = null
    )

    fun isSensitiveLabel(rawLabel: String): Boolean = SENSITIVE_LABEL_RX.containsMatchIn(rawLabel)

    fun buildSystemPrompt(): String = """
        You are ondwave Flows, a precise mobile browser automation planner.
        Respond with ONLY a single valid JSON object (no markdown fences, no commentary).
        Understand the user in ANY language or casual phrasing and translate their intent into 1..$MAX_STEPS browser tool calls using the live PAGE and ELEMENTS map provided.

        Schema:
        {
          "reply": "Short friendly confirmation in the user's language (max 8 words, no emojis)",
          "steps": [ ... ],
          "save_flow": null OR { "name": "...", "domain": "youtube.com", "trigger": "on_load|on_close", "actions": ["SET_SPEED_150","HIDE_SHORT_FORM","REMOVE_CLUTTER","ADAPTIVE_DARK_MODE","AUTO_READER_MODE","BURN_SITE_DATA","ENABLE_HALO_WARM","ENABLE_HALO_CINEMA","STRIP_TRACKING_PARAMS","SAVE_EPOCH_SNAPSHOT"] }
        }

        Allowed step objects:
        - {"tool":"click","id":<int>}
        - {"tool":"type","id":<int>,"text":"...","submit":true|false}
        - {"tool":"scroll","direction":"up|down|top|bottom"}
        - {"tool":"open_url","url":"https://..."}
        - {"tool":"search","site":"google|youtube|reddit|wikipedia|amazon|flipkart|github|x|spotify|bing|duckduckgo|yahoo|ecosia|maps","query":"..."}
        - {"tool":"search_current_site","query":"..."}
        - {"tool":"switch_engine","engine":"google|bing|duckduckgo|yahoo|ecosia"}
        - {"tool":"media","cmd":"play|pause|mute|unmute|fullscreen|next|prev|skip_ad|captions|loop|theater|restart","speed":null|<0.5..3.0>,"seek_sec":null|<-600..600>}
        - {"tool":"nav","cmd":"back|forward|reload|hard_reload|stop|home"}
        - {"tool":"tab","cmd":"new|private|next|prev|close|close_all|close_others|duplicate|show","index":null|<1-based int>}
        - {"tool":"theme","mode":"dark|light"}
        - {"tool":"clean","kind":"shorts|popups|reader"}
        - {"tool":"extract","kind":"prices|links|emails|headings"}
        - {"tool":"ask_confirm","reason":"short reason"}
        - {"tool":"ask_ai","query":"exact question for web Q&A"}

        Safety rules:
        - NEVER invent element IDs not present in ELEMENTS.
        - If the user asks to buy, pay, checkout, delete data/history/cookies/account, transfer money, sign out, or solve OTP/CAPTCHA, output {"tool":"ask_confirm","reason":"..."} instead of clicking directly.
        - If the user is asking a general factual question (e.g. "who won", "explain", "weather forecast") with no browser action requested, return {"tool":"ask_ai","query":"..."}.
        - Never emit JavaScript, shell commands, or non-http(s) URLs.
    """.trimIndent()

    fun buildUserPrompt(userRequest: String, snapshot: OndwaveDomMap.PageSnapshot): String = buildString {
        append("USER REQUEST: ").append(userRequest.trim()).append("\n\n")
        append(snapshot.toPromptText())
    }

    private fun extractJsonObject(raw: String): String? {
        val trimmed = raw.trim()
            .removePrefix("```json")
            .removePrefix("```JSON")
            .removePrefix("```")
            .removeSuffix("```")
            .trim()
        val start = trimmed.indexOf('{')
        val end = trimmed.lastIndexOf('}')
        if (start < 0 || end <= start) return null
        return trimmed.substring(start, end + 1)
    }

    private fun enc(q: String): String = runCatching { URLEncoder.encode(q, "UTF-8") }.getOrDefault(q.replace(" ", "+"))

    private fun buildSiteSearchUrl(site: String, query: String): Pair<String, String> {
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
            "maps" -> "Google Maps" to "https://www.google.com/maps/search/$q"
            "bing" -> "Bing" to "https://www.bing.com/search?q=$q"
            "duckduckgo", "ddg" -> "DuckDuckGo" to "https://duckduckgo.com/?q=$q"
            "yahoo" -> "Yahoo" to "https://search.yahoo.com/search?p=$q"
            "ecosia" -> "Ecosia" to "https://www.ecosia.org/search?q=$q"
            else -> "Google" to "https://www.google.com/search?q=$q"
        }
    }

    fun parseAgentPlan(rawLlmOutput: String, snapshot: OndwaveDomMap.PageSnapshot): AgentPlan? {
        val jsonStr = extractJsonObject(rawLlmOutput) ?: return null
        return runCatching {
            val obj = JSONObject(jsonStr)
            val reply = obj.optString("reply", "").trim().take(80)
            val arr = obj.optJSONArray("steps") ?: JSONArray()
            val validById = snapshot.elements.associateBy { it.id }
            val steps = mutableListOf<AgentStep>()

            for (i in 0 until minOf(arr.length(), MAX_STEPS)) {
                val s = arr.optJSONObject(i) ?: continue
                when (s.optString("tool", "").lowercase(Locale.ROOT).trim()) {
                    "click" -> {
                        val id = s.optInt("id", -1)
                        val el = validById[id] ?: continue
                        if (el.isSensitive || isSensitiveLabel(el.label)) {
                            steps.add(AgentStep.AskConfirm("Confirm clicking \"${el.label}\"", pendingClickId = el.id))
                        } else {
                            steps.add(AgentStep.ClickId(el.id, el.label.take(36)))
                        }
                    }
                    "type" -> {
                        val id = s.optInt("id", -1)
                        val text = s.optString("text", "").take(200)
                        val submit = s.optBoolean("submit", false)
                        val el = validById[id] ?: continue
                        if (el.isSensitive || isSensitiveLabel(el.label) || text.isBlank()) {
                            steps.add(AgentStep.AskConfirm("Confirm entering text into \"${el.label}\""))
                        } else {
                            steps.add(AgentStep.TypeId(el.id, text, submit, el.label.take(32)))
                        }
                    }
                    "scroll" -> {
                        val dir = s.optString("direction", "down").lowercase(Locale.ROOT)
                        if (dir in setOf("up", "down", "top", "bottom")) steps.add(AgentStep.Scroll(dir))
                    }
                    "open_url" -> {
                        val url = s.optString("url", "").trim()
                        if (url.startsWith("https://", true) || url.startsWith("http://", true)) {
                            steps.add(AgentStep.OpenUrl(url))
                        }
                    }
                    "search" -> {
                        val site = s.optString("site", "google").trim()
                        val query = s.optString("query", "").trim().take(180)
                        if (query.isNotBlank()) {
                            val (label, url) = buildSiteSearchUrl(site, query)
                            steps.add(AgentStep.SearchSite(label, query, url))
                        }
                    }
                    "search_current_site" -> {
                        val query = s.optString("query", "").trim().take(180)
                        if (query.isNotBlank()) steps.add(AgentStep.SearchCurrentSite(query))
                    }
                    "switch_engine" -> {
                        val eng = s.optString("engine", "").lowercase(Locale.ROOT).trim()
                        val mapped = when (eng) {
                            "google" -> "GOOGLE" to "Google"
                            "bing" -> "BING" to "Bing"
                            "duckduckgo", "ddg" -> "DUCKDUCKGO" to "DuckDuckGo"
                            "yahoo" -> "YAHOO" to "Yahoo"
                            "ecosia" -> "ECOSIA" to "Ecosia"
                            else -> null
                        }
                        if (mapped != null) steps.add(AgentStep.SwitchEngine(mapped.first, mapped.second))
                    }
                    "media" -> {
                        val cmd = s.optString("cmd", "").lowercase(Locale.ROOT).trim()
                        val speed = if (s.has("speed") && !s.isNull("speed")) {
                            s.optDouble("speed").takeIf { it.isFinite() }?.coerceIn(0.5, 3.0)
                        } else null
                        val seek = if (s.has("seek_sec") && !s.isNull("seek_sec")) {
                            s.optInt("seek_sec").coerceIn(-600, 600)
                        } else null
                        if (speed != null || seek != null || cmd in setOf(
                                "play", "pause", "mute", "unmute", "fullscreen", "next", "prev",
                                "skip_ad", "captions", "loop", "theater", "restart"
                            )
                        ) {
                            steps.add(AgentStep.Media(cmd.ifBlank { "speed" }, speed = speed, seekSec = seek))
                        }
                    }
                    "nav" -> {
                        val cmd = s.optString("cmd", "").lowercase(Locale.ROOT).trim()
                        if (cmd in setOf("back", "forward", "reload", "hard_reload", "stop", "home")) {
                            steps.add(AgentStep.Nav(cmd))
                        }
                    }
                    "tab" -> {
                        val cmd = s.optString("cmd", "").lowercase(Locale.ROOT).trim()
                        val idx = if (s.has("index") && !s.isNull("index")) (s.optInt("index") - 1).coerceAtLeast(0) else null
                        if (cmd in setOf("new", "private", "next", "prev", "close", "close_all", "close_others", "duplicate", "show")) {
                            if (cmd == "close_all" || cmd == "close_others") {
                                steps.add(AgentStep.AskConfirm("Confirm closing multiple tabs", pendingAction = cmd))
                            } else {
                                steps.add(AgentStep.Tab(cmd, idx))
                            }
                        }
                    }
                    "theme" -> {
                        val mode = s.optString("mode", "").lowercase(Locale.ROOT).trim()
                        if (mode == "dark" || mode == "light") steps.add(AgentStep.Theme(mode == "dark"))
                    }
                    "clean" -> {
                        val kind = s.optString("kind", "").lowercase(Locale.ROOT).trim()
                        if (kind in setOf("shorts", "popups", "reader")) steps.add(AgentStep.Clean(kind))
                    }
                    "extract" -> {
                        val kind = s.optString("kind", "").lowercase(Locale.ROOT).trim()
                        if (kind in setOf("prices", "links", "emails", "headings")) steps.add(AgentStep.Extract(kind))
                    }
                    "ask_confirm" -> {
                        val reason = s.optString("reason", "Confirm this action").trim().take(120)
                        steps.add(AgentStep.AskConfirm(reason))
                    }
                    "ask_ai" -> {
                        val q = s.optString("query", "").trim().take(300)
                        if (q.isNotBlank()) steps.add(AgentStep.AskOryn(q))
                    }
                }
            }

            if (steps.isEmpty()) return null

            val saveObj = obj.optJSONObject("save_flow")
            val saveableFlow = if (saveObj != null) {
                val nm = saveObj.optString("name", "").trim().take(48)
                val dom = saveObj.optString("domain", snapshot.host.ifBlank { "*" }).trim().ifBlank { "*" }.take(80)
                val trig = if (saveObj.optString("trigger").equals("on_close", true)) {
                    OndwaveFlowEngine.FlowTrigger.ON_TAB_CLOSE
                } else {
                    OndwaveFlowEngine.FlowTrigger.ON_PAGE_LOAD
                }
                val aArr = saveObj.optJSONArray("actions") ?: JSONArray()
                val acts = buildList {
                    for (j in 0 until minOf(aArr.length(), OndwaveFlowEngine.MAX_ACTIONS_PER_FLOW)) {
                        OndwaveFlowEngine.FlowActionType.fromName(aArr.optString(j))?.let {
                            if (!it.isJsUnsafe) add(it)
                        }
                    }
                }.distinct()
                if (nm.isNotBlank() && acts.isNotEmpty()) {
                    OndwaveFlowEngine.FlowRule(
                        name = nm,
                        description = "${trig.label} on $dom",
                        enabled = true,
                        trigger = trig,
                        domainPattern = dom,
                        cooldownMinutes = if (trig == OndwaveFlowEngine.FlowTrigger.ON_TAB_CLOSE) 0 else 1,
                        actions = acts
                    )
                } else null
            } else null

            AgentPlan(reply = reply.ifBlank { steps.first().label }, steps = steps, saveableFlow = saveableFlow)
        }.getOrNull()
    }
}

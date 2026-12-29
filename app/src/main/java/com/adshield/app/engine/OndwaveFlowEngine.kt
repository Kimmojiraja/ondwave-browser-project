package com.adshield.app.engine

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.UUID

/**
 * ondwave Flows — deterministic, event-driven cross-feature browser automation engine.
 *
 * Chains Triggers -> Conditions -> Actions directly onto ondwave's built-in engines
 * (Halo, Reader Mode, Epoch snapshots/monitors, Stealth/cookie wipe,
 * playback speed, clutter removal, and split screen) with zero external API usage.
 */
object OndwaveFlowEngine {

    private const val PREFS_NAME = "ondwave_flows_prefs"
    private const val KEY_MASTER_ENABLED = "flows_master_enabled"
    private const val KEY_FLOWS_JSON = "flows_list_json"
    private const val KEY_RUN_LOG_JSON = "flows_run_log_json"

    const val FREE_MAX_ACTIVE_FLOWS = 2
    const val MAX_ACTIONS_PER_FLOW = 5
    const val MAX_RUN_LOG_ITEMS = 40
    const val SCHEMA_VERSION = 1

    enum class FlowTrigger(val label: String, val badge: String) {
        ON_PAGE_LOAD("When opening a site", "ON LOAD"),
        ON_TAB_CLOSE("When closing a tab", "ON CLOSE"),
        ON_EPOCH_CHANGE("When Epoch detects a change", "EPOCH"),
        MANUAL_TAP("1-tap Quick Flow", "1-TAP");

        companion object {
            fun fromName(raw: String?): FlowTrigger =
                values().firstOrNull { it.name.equals(raw, ignoreCase = true) } ?: ON_PAGE_LOAD
        }
    }

    enum class FlowActionType(val label: String, val shortChip: String, val isJsUnsafe: Boolean = false) {
        ENABLE_HALO_CINEMA("Enable Halo Cinema", "Halo"),
        ENABLE_HALO_WARM("Enable Halo Theater Warm", "Warm OLED"),
        SET_SPEED_125("Set video speed 1.25×", "1.25×"),
        SET_SPEED_150("Set video speed 1.5×", "1.5×"),
        SET_SPEED_200("Set video speed 2.0×", "2×"),
        HIDE_SHORT_FORM("Hide Reels, Shorts & feeds", "Clean feed"),
        REMOVE_CLUTTER("Hide popups & cookie bars", "No popups"),
        ADAPTIVE_DARK_MODE("Apply smooth dark surface", "Dark"),
        AUTO_READER_MODE("Open Reader Mode", "Reader"),
        SAVE_EPOCH_SNAPSHOT("Save Epoch snapshot", "Snapshot"),
        STRIP_TRACKING_PARAMS("Clean tracking URL params", "Clean URL"),
        BURN_SITE_DATA("Clear site cookies on close", "Burn data"),
        COPY_LINK("Copy matched link", "Copy link"),
        NOTIFY_ALERT("Send alert notification", "Alert"),
        OPEN_URL("Open companion URL", "Open URL"),
        RUN_CUSTOM_JS("Run custom script", "Custom JS", isJsUnsafe = true);

        companion object {
            fun fromName(raw: String?): FlowActionType? =
                values().firstOrNull { it.name.equals(raw, ignoreCase = true) }
        }
    }

    data class FlowRule(
        val id: String = UUID.randomUUID().toString().take(8),
        val name: String,
        val description: String = "",
        val templateId: String = "",
        val enabled: Boolean = true,
        val trigger: FlowTrigger = FlowTrigger.ON_PAGE_LOAD,
        val domainPattern: String = "*",
        val pathPrefix: String = "",
        val keywordFilter: String = "",
        val maxPriceThreshold: Double? = null,
        val nightWindowOnly: Boolean = false,
        val cooldownMinutes: Int = 5,
        val actions: List<FlowActionType> = emptyList(),
        val targetUrl: String = "",
        val customJs: String = "",
        val runCount: Int = 0,
        val lastRunAtMs: Long = 0L,
        val isProOnly: Boolean = false
    ) {
        val containsCustomJs: Boolean
            get() = FlowActionType.RUN_CUSTOM_JS in actions && customJs.isNotBlank()
    }

    data class FlowRunRecord(
        val id: String = UUID.randomUUID().toString().take(8),
        val flowId: String,
        val flowName: String,
        val host: String,
        val summary: String,
        val timestampMs: Long
    )

    data class ImportedFlowResult(
        val rule: FlowRule?,
        val requiresScriptConsent: Boolean = false,
        val error: String = ""
    )

    fun builtInTemplates(): List<FlowRule> = listOf(
        FlowRule(
            id = "tpl_cinema_night",
            templateId = "cinema_night",
            name = "Cinema Night",
            description = "Warm OLED Halo, 1.25× speed, and distraction-free playback on YouTube videos.",
            trigger = FlowTrigger.ON_PAGE_LOAD,
            domainPattern = "youtube.com",
            pathPrefix = "/watch",
            cooldownMinutes = 1,
            actions = listOf(
                FlowActionType.ENABLE_HALO_WARM,
                FlowActionType.SET_SPEED_125,
                FlowActionType.HIDE_SHORT_FORM
            ),
            isProOnly = false
        ),
        FlowRule(
            id = "tpl_deep_reader",
            templateId = "deep_reader",
            name = "Deep Focus Reader",
            description = "Strip cookie banners and popups, switch to clean Reader Mode, and save a snapshot.",
            trigger = FlowTrigger.ON_PAGE_LOAD,
            domainPattern = "*",
            cooldownMinutes = 10,
            actions = listOf(
                FlowActionType.REMOVE_CLUTTER,
                FlowActionType.AUTO_READER_MODE,
                FlowActionType.SAVE_EPOCH_SNAPSHOT
            ),
            isProOnly = false
        ),
        FlowRule(
            id = "tpl_price_drop",
            templateId = "price_drop",
            name = "Price Drop Alert",
            description = "When Epoch detects a tracked price update or drop, send an alert and copy the link.",
            trigger = FlowTrigger.ON_EPOCH_CHANGE,
            domainPattern = "*",
            cooldownMinutes = 30,
            actions = listOf(
                FlowActionType.NOTIFY_ALERT,
                FlowActionType.COPY_LINK
            ),
            isProOnly = true
        ),
        FlowRule(
            id = "tpl_exam_job_radar",
            templateId = "exam_job_radar",
            name = "Result & Job Radar",
            description = "Alert immediately when Epoch spots updates containing keywords like Result, Admit, or Open.",
            trigger = FlowTrigger.ON_EPOCH_CHANGE,
            domainPattern = "*",
            keywordFilter = "result,admit,open,available",
            cooldownMinutes = 60,
            actions = listOf(
                FlowActionType.NOTIFY_ALERT,
                FlowActionType.COPY_LINK
            ),
            isProOnly = true
        ),
        FlowRule(
            id = "tpl_burn_exit",
            templateId = "burn_exit",
            name = "Burn on Exit",
            description = "Automatically clear cookies and site storage when you close sensitive or throwaway tabs.",
            trigger = FlowTrigger.ON_TAB_CLOSE,
            domainPattern = "*",
            cooldownMinutes = 0,
            actions = listOf(
                FlowActionType.BURN_SITE_DATA
            ),
            isProOnly = true
        ),
        FlowRule(
            id = "tpl_night_calm",
            templateId = "night_calm",
            name = "Night Study Calm",
            description = "Between 10 PM and 6 AM, dim bright pages, hide short-form feeds, and clear popups.",
            trigger = FlowTrigger.ON_PAGE_LOAD,
            domainPattern = "*",
            nightWindowOnly = true,
            cooldownMinutes = 1,
            actions = listOf(
                FlowActionType.ADAPTIVE_DARK_MODE,
                FlowActionType.REMOVE_CLUTTER,
                FlowActionType.HIDE_SHORT_FORM
            ),
            isProOnly = true
        )
    )

    fun extractHostAndPath(rawUrl: String): Pair<String, String>? {
        val trimmed = rawUrl.trim()
        if (!trimmed.startsWith("http://", true) && !trimmed.startsWith("https://", true)) return null
        val noScheme = trimmed.substringAfter("://")
        val hostRaw = noScheme.substringBefore('/').substringBefore('?').substringBefore('#').substringBefore(':')
        val host = hostRaw.lowercase(Locale.ROOT)
            .removePrefix("www.")
            .removePrefix("m.")
            .removePrefix("mobile.")
            .trim('.')
        if (host.isBlank() || !host.contains('.')) return null
        val pathIdx = noScheme.indexOf('/')
        val path = if (pathIdx >= 0) {
            noScheme.substring(pathIdx).substringBefore('?').substringBefore('#').lowercase(Locale.ROOT)
        } else {
            "/"
        }
        return host to path
    }

    fun matchesDomainPattern(host: String, patternRaw: String): Boolean {
        val h = host.lowercase(Locale.ROOT).removePrefix("www.").removePrefix("m.").trim('.')
        val p = patternRaw.trim().lowercase(Locale.ROOT)
            .removePrefix("https://").removePrefix("http://")
            .substringBefore('/').removePrefix("www.").trim('.')
        if (p.isBlank() || p == "*") return true
        if (p.startsWith("*.")) {
            val suffix = p.removePrefix("*.")
            return h == suffix || h.endsWith(".$suffix")
        }
        if (p.contains('*')) {
            val rx = Regex("^" + p.split('*').joinToString(".*") { Regex.escape(it) } + "$")
            return rx.matches(h)
        }
        return h == p || h.endsWith(".$p")
    }

    fun isWithinNightWindow(nowMs: Long): Boolean {
        val hour = Calendar.getInstance().apply { timeInMillis = nowMs }.get(Calendar.HOUR_OF_DAY)
        return hour >= 22 || hour < 6
    }

    fun parseNumericPrice(rawText: String): Double? {
        if (rawText.isBlank()) return null
        val m = Regex("""(?:[$£€₹¥₩]\s*|INR\s*|USD\s*|EUR\s*|GBP\s*)?(\d{1,3}(?:,\d{2,3})+(?:\.\d{1,2})?|\d+(?:\.\d{1,2})?)""", RegexOption.IGNORE_CASE)
            .find(rawText) ?: return null
        return m.groupValues[1].replace(",", "").toDoubleOrNull()
    }

    private val TRACKING_QUERY_PARAMS = setOf(
        "utm_source", "utm_medium", "utm_campaign", "utm_term", "utm_content", "utm_id",
        "fbclid", "gclid", "dclid", "msclkid", "igshid", "mc_cid", "mc_eid", "ref_src", "si"
    )

    fun stripTrackingParams(rawUrl: String): String {
        val qIdx = rawUrl.indexOf('?')
        if (qIdx < 0) return rawUrl
        val hashIdx = rawUrl.indexOf('#', startIndex = qIdx)
        val base = rawUrl.substring(0, qIdx)
        val queryStr = if (hashIdx >= 0) rawUrl.substring(qIdx + 1, hashIdx) else rawUrl.substring(qIdx + 1)
        val frag = if (hashIdx >= 0) rawUrl.substring(hashIdx) else ""
        val kept = queryStr.split('&').filter { pair ->
            if (pair.isBlank()) return@filter false
            val key = pair.substringBefore('=').lowercase(Locale.ROOT)
            key !in TRACKING_QUERY_PARAMS && !key.startsWith("utm_")
        }
        return if (kept.isEmpty()) "$base$frag" else "$base?${kept.joinToString("&")}$frag"
    }

    fun canEnableMoreFlows(flows: List<FlowRule>, isPro: Boolean, candidateId: String): Pair<Boolean, String> {
        if (isPro) return true to ""
        val activeOther = flows.count { it.enabled && it.id != candidateId }
        return if (activeOther >= FREE_MAX_ACTIVE_FLOWS) {
            false to "Free includes $FREE_MAX_ACTIVE_FLOWS active Flows · Upgrade to Pro for unlimited"
        } else {
            true to ""
        }
    }

    fun evaluateMatchingFlows(
        flows: List<FlowRule>,
        trigger: FlowTrigger,
        rawUrl: String,
        textContent: String = "",
        masterEnabled: Boolean = true,
        isPro: Boolean = true,
        nowMs: Long = System.currentTimeMillis()
    ): List<FlowRule> {
        if (!masterEnabled) return emptyList()
        val (host, path) = extractHostAndPath(rawUrl) ?: return emptyList()
        val textLow = textContent.lowercase(Locale.ROOT)
        val numericVal = if (trigger == FlowTrigger.ON_EPOCH_CHANGE) parseNumericPrice(textContent) else null

        return flows.filter { rule ->
            if (!rule.enabled || rule.trigger != trigger) return@filter false
            if (rule.isProOnly && !isPro) return@filter false
            if (rule.actions.isEmpty()) return@filter false
            if (!matchesDomainPattern(host, rule.domainPattern)) return@filter false
            if (rule.pathPrefix.isNotBlank() && !path.startsWith(rule.pathPrefix.lowercase(Locale.ROOT))) return@filter false
            if (rule.nightWindowOnly && !isWithinNightWindow(nowMs)) return@filter false
            if (rule.cooldownMinutes > 0 && rule.lastRunAtMs > 0L) {
                val minGapMs = rule.cooldownMinutes * 60_000L
                if (nowMs - rule.lastRunAtMs < minGapMs) return@filter false
            }
            if (rule.keywordFilter.isNotBlank()) {
                val keywords = rule.keywordFilter.split(',').map { it.trim().lowercase(Locale.ROOT) }.filter { it.isNotBlank() }
                if (keywords.isNotEmpty() && keywords.none { textLow.contains(it) }) return@filter false
            }
            if (rule.maxPriceThreshold != null) {
                if (numericVal == null || numericVal > rule.maxPriceThreshold) return@filter false
            }
            true
        }
    }

    /**
     * Generates a single compact, safe cosmetic/media JS bundle for matching page actions.
     */
    fun buildPageActionJs(actions: List<FlowActionType>, customJs: String = ""): String {
        val parts = mutableListOf<String>()
        val speedAction = when {
            FlowActionType.SET_SPEED_200 in actions -> 2.0
            FlowActionType.SET_SPEED_150 in actions -> 1.5
            FlowActionType.SET_SPEED_125 in actions -> 1.25
            else -> null
        }
        if (speedAction != null) {
            parts.add(
                """
                (function(){
                  var target=$speedAction;
                  function apply(){
                    document.querySelectorAll('video,audio').forEach(function(m){
                      if(Math.abs(m.playbackRate-target)>0.01){ m.playbackRate=target; }
                    });
                  }
                  apply();
                  if(!window.__ondwaveFlowSpeedHook){
                    window.__ondwaveFlowSpeedHook=true;
                    setInterval(apply,1800);
                  }
                })();
                """.trimIndent()
            )
        }
        if (FlowActionType.REMOVE_CLUTTER in actions) {
            parts.add(
                """
                (function(){
                  var sid='ondwave-flow-clutter';
                  if(!document.getElementById(sid)){
                    var st=document.createElement('style');
                    st.id=sid;
                    st.textContent='[id*="cookie" i],[class*="cookie-banner" i],[class*="cookie-consent" i],[class*="newsletter-modal" i],[class*="paywall-overlay" i],[aria-label*="cookie" i],[class*="sticky-banner" i],[class*="promo-banner" i]{display:none!important;}body,html{overflow:auto!important;}';
                    (document.head||document.documentElement).appendChild(st);
                  }
                })();
                """.trimIndent()
            )
        }
        if (FlowActionType.ADAPTIVE_DARK_MODE in actions) {
            parts.add(
                """
                (function(){
                  var sid='ondwave-flow-dark';
                  var oldEl=document.getElementById(sid);
                  var host=(location.hostname||'').toLowerCase();
                  var darkHosts=['youtube.com','youtu.be','reddit.com','x.com','twitter.com','github.com','discord.com','twitch.tv','netflix.com','spotify.com'];
                  var isDarkHost=darkHosts.some(function(d){return host===d||host.endsWith('.'+d);});
                  function parseLum(col){
                    if(!col) return null;
                    var m=col.match(/rgba?\((\d+),\s*(\d+),\s*(\d+)(?:,\s*([\d.]+))?\)/);
                    if(!m) return null;
                    var a=m[4]!==undefined?parseFloat(m[4]):1;
                    if(a<0.25) return null;
                    return 0.299*parseInt(m[1],10)+0.587*parseInt(m[2],10)+0.114*parseInt(m[3],10);
                  }
                  var meta=document.querySelector('meta[name="color-scheme"]');
                  var cs=(getComputedStyle(document.documentElement).colorScheme||'')+' '+(meta?meta.content||'':'');
                  var htmlLum=parseLum(getComputedStyle(document.documentElement).backgroundColor);
                  var bodyLum=document.body?parseLum(getComputedStyle(document.body).backgroundColor):null;
                  var lum=bodyLum!==null?bodyLum:htmlLum;
                  var alreadyDark=isDarkHost || /\bdark\b/i.test(cs) || (lum!==null && lum<115);
                  if(alreadyDark){
                    if(oldEl) oldEl.remove();
                    return;
                  }
                  if(!oldEl && document.body){
                    var scrim=document.createElement('div');
                    scrim.id=sid;
                    scrim.setAttribute('aria-hidden','true');
                    scrim.style.cssText='position:fixed;inset:0;pointer-events:none;z-index:2147483645;background:rgba(15,18,26,0.28);mix-blend-mode:multiply;';
                    document.body.appendChild(scrim);
                  }
                })();
                """.trimIndent()
            )
        }
        if (FlowActionType.HIDE_SHORT_FORM in actions) {
            parts.add(
                """
                (function(){
                  var sid='ondwave-flow-focus';
                  if(!document.getElementById(sid)){
                    var st=document.createElement('style');
                    st.id=sid;
                    st.textContent='ytm-reel-shelf-renderer,ytd-reel-shelf-renderer,ytd-rich-shelf-renderer[is-shorts],a[href^="/shorts"],a[href*="/reels/"],a[href^="/reel/"],a[href*="/explore/"]{display:none!important;}';
                    (document.head||document.documentElement).appendChild(st);
                  }
                })();
                """.trimIndent()
            )
        }
        if (FlowActionType.RUN_CUSTOM_JS in actions && customJs.isNotBlank()) {
            parts.add("try{\n$customJs\n}catch(_e){}")
        }
        return parts.joinToString("\n")
    }

    fun exportFlowJson(rule: FlowRule): String {
        return JSONObject().apply {
            put("format", "ondwave-flow")
            put("version", SCHEMA_VERSION)
            put("name", rule.name)
            put("description", rule.description)
            put("trigger", rule.trigger.name)
            put("domainPattern", rule.domainPattern)
            put("pathPrefix", rule.pathPrefix)
            put("keywordFilter", rule.keywordFilter)
            if (rule.maxPriceThreshold != null) put("maxPriceThreshold", rule.maxPriceThreshold)
            put("nightWindowOnly", rule.nightWindowOnly)
            put("cooldownMinutes", rule.cooldownMinutes)
            put("actions", JSONArray().apply { rule.actions.take(MAX_ACTIONS_PER_FLOW).forEach { put(it.name) } })
            if (rule.targetUrl.isNotBlank()) put("targetUrl", rule.targetUrl)
            if (rule.containsCustomJs) put("customJs", rule.customJs)
        }.toString(2)
    }

    fun importFlowJson(rawJson: String): ImportedFlowResult {
        return runCatching {
            val obj = JSONObject(rawJson.trim())
            val format = obj.optString("format", "")
            if (format.isNotBlank() && format != "ondwave-flow") {
                return ImportedFlowResult(null, error = "Not a valid .ondflow recipe")
            }
            val name = obj.optString("name", "").trim().take(48)
            if (name.isBlank()) return ImportedFlowResult(null, error = "Flow name is missing")
            val actsArr = obj.optJSONArray("actions") ?: JSONArray()
            val actions = buildList {
                for (i in 0 until minOf(actsArr.length(), MAX_ACTIONS_PER_FLOW)) {
                    FlowActionType.fromName(actsArr.optString(i))?.let { add(it) }
                }
            }
            if (actions.isEmpty()) return ImportedFlowResult(null, error = "Flow has no supported actions")
            val customJs = obj.optString("customJs", "").take(4000)
            val rule = FlowRule(
                name = name,
                description = obj.optString("description", "").trim().take(160),
                enabled = false,
                trigger = FlowTrigger.fromName(obj.optString("trigger")),
                domainPattern = obj.optString("domainPattern", "*").trim().ifBlank { "*" }.take(80),
                pathPrefix = obj.optString("pathPrefix", "").trim().take(80),
                keywordFilter = obj.optString("keywordFilter", "").trim().take(160),
                maxPriceThreshold = if (obj.has("maxPriceThreshold") && !obj.isNull("maxPriceThreshold")) {
                    obj.optDouble("maxPriceThreshold").takeIf { it.isFinite() && it > 0.0 }
                } else null,
                nightWindowOnly = obj.optBoolean("nightWindowOnly", false),
                cooldownMinutes = obj.optInt("cooldownMinutes", 5).coerceIn(0, 1440),
                actions = actions,
                targetUrl = obj.optString("targetUrl", "").trim().take(240),
                customJs = customJs
            )
            ImportedFlowResult(rule = rule, requiresScriptConsent = rule.containsCustomJs)
        }.getOrElse {
            ImportedFlowResult(null, error = "Could not parse Flow JSON")
        }
    }

    fun formatRunTime(timestampMs: Long): String {
        return SimpleDateFormat("MMM d · h:mm a", Locale.US).format(Date(timestampMs))
    }

    fun buildMenuSummary(flows: List<FlowRule>, runCountTotal: Int, masterEnabled: Boolean): String {
        if (!masterEnabled) return "Paused · tap to resume automations"
        val active = flows.count { it.enabled }
        return when {
            active == 0 -> "Create 1-tap or automatic site flows"
            runCountTotal > 0 -> "$active active · $runCountTotal ${if (runCountTotal == 1) "run" else "runs"}"
            else -> "$active ${if (active == 1) "flow" else "flows"} active"
        }
    }

    // --- SharedPreferences Persistence ---

    fun isMasterEnabled(context: Context): Boolean =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getBoolean(KEY_MASTER_ENABLED, true)

    fun setMasterEnabled(context: Context, enabled: Boolean) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit()
            .putBoolean(KEY_MASTER_ENABLED, enabled)
            .apply()
    }

    fun loadFlows(context: Context): List<FlowRule> {
        val raw = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_FLOWS_JSON, null) ?: return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            buildList {
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    val actsArr = o.optJSONArray("actions") ?: JSONArray()
                    val acts = buildList {
                        for (j in 0 until actsArr.length()) {
                            FlowActionType.fromName(actsArr.optString(j))?.let { add(it) }
                        }
                    }
                    if (acts.isEmpty()) continue
                    add(
                        FlowRule(
                            id = o.optString("id", UUID.randomUUID().toString().take(8)),
                            name = o.optString("name", "Untitled Flow"),
                            description = o.optString("description", ""),
                            templateId = o.optString("templateId", ""),
                            enabled = o.optBoolean("enabled", true),
                            trigger = FlowTrigger.fromName(o.optString("trigger")),
                            domainPattern = o.optString("domainPattern", "*"),
                            pathPrefix = o.optString("pathPrefix", ""),
                            keywordFilter = o.optString("keywordFilter", ""),
                            maxPriceThreshold = if (o.has("maxPriceThreshold") && !o.isNull("maxPriceThreshold")) {
                                o.optDouble("maxPriceThreshold").takeIf { it.isFinite() && it > 0.0 }
                            } else null,
                            nightWindowOnly = o.optBoolean("nightWindowOnly", false),
                            cooldownMinutes = o.optInt("cooldownMinutes", 5).coerceIn(0, 1440),
                            actions = acts.take(MAX_ACTIONS_PER_FLOW),
                            targetUrl = o.optString("targetUrl", ""),
                            customJs = o.optString("customJs", ""),
                            runCount = o.optInt("runCount", 0).coerceAtLeast(0),
                            lastRunAtMs = o.optLong("lastRunAtMs", 0L).coerceAtLeast(0L),
                            isProOnly = o.optBoolean("isProOnly", false)
                        )
                    )
                }
            }
        }.getOrDefault(emptyList())
    }

    fun saveFlows(context: Context, flows: List<FlowRule>) {
        val arr = JSONArray()
        flows.forEach { r ->
            arr.put(JSONObject().apply {
                put("id", r.id)
                put("name", r.name)
                put("description", r.description)
                put("templateId", r.templateId)
                put("enabled", r.enabled)
                put("trigger", r.trigger.name)
                put("domainPattern", r.domainPattern)
                put("pathPrefix", r.pathPrefix)
                put("keywordFilter", r.keywordFilter)
                if (r.maxPriceThreshold != null) put("maxPriceThreshold", r.maxPriceThreshold)
                put("nightWindowOnly", r.nightWindowOnly)
                put("cooldownMinutes", r.cooldownMinutes)
                put("actions", JSONArray().apply { r.actions.take(MAX_ACTIONS_PER_FLOW).forEach { put(it.name) } })
                put("targetUrl", r.targetUrl)
                put("customJs", r.customJs)
                put("runCount", r.runCount)
                put("lastRunAtMs", r.lastRunAtMs)
                put("isProOnly", r.isProOnly)
            })
        }
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit()
            .putString(KEY_FLOWS_JSON, arr.toString())
            .apply()
    }

    fun loadRunLog(context: Context): List<FlowRunRecord> {
        val raw = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_RUN_LOG_JSON, null) ?: return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            buildList {
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    add(
                        FlowRunRecord(
                            id = o.optString("id"),
                            flowId = o.optString("flowId"),
                            flowName = o.optString("flowName"),
                            host = o.optString("host"),
                            summary = o.optString("summary"),
                            timestampMs = o.optLong("timestampMs", 0L)
                        )
                    )
                }
            }
        }.getOrDefault(emptyList())
    }

    fun clearRunLog(context: Context) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit()
            .remove(KEY_RUN_LOG_JSON)
            .apply()
    }

    fun recordRun(context: Context, flowId: String, host: String, summary: String, nowMs: Long = System.currentTimeMillis()) {
        val flows = loadFlows(context)
        val matched = flows.firstOrNull { it.id == flowId } ?: return
        val updatedFlows = flows.map {
            if (it.id == flowId) it.copy(runCount = it.runCount + 1, lastRunAtMs = nowMs) else it
        }
        saveFlows(context, updatedFlows)

        val log = (listOf(
            FlowRunRecord(
                flowId = flowId,
                flowName = matched.name,
                host = host,
                summary = summary,
                timestampMs = nowMs
            )
        ) + loadRunLog(context)).take(MAX_RUN_LOG_ITEMS)

        val arr = JSONArray()
        log.forEach { rec ->
            arr.put(JSONObject().apply {
                put("id", rec.id)
                put("flowId", rec.flowId)
                put("flowName", rec.flowName)
                put("host", rec.host)
                put("summary", rec.summary)
                put("timestampMs", rec.timestampMs)
            })
        }
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit()
            .putString(KEY_RUN_LOG_JSON, arr.toString())
            .apply()
    }
}

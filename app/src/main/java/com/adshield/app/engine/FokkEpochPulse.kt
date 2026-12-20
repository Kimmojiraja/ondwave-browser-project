package com.adshield.app.engine

import android.content.Context
import android.net.Uri
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArraySet

data class EpochPulseConnection(
    val host: String,
    val category: String,
    var hits: Int = 1,
    var blockedHits: Int = 0,
    var lastSeenAt: Long = System.currentTimeMillis()
)

data class EpochPulsePayload(
    val targetHost: String,
    val method: String,
    val sizeBytes: Int,
    val preview: String,
    val timestamp: Long
)

data class EpochPulseSummary(
    val pageHost: String,
    val totalThirdPartyDomains: Int,
    val blockedCount: Int,
    val trackerCount: Int,
    val severity: String, // "CLEAN", "ADS", "TRACKING"
    val connections: List<EpochPulseConnection>
)

/**
 * Epoch Pulse: Live on-device network & outbound payload telemetry per page.
 * Zero cloud dependency; hooks into WebView shouldInterceptRequest + lightweight JS beacon observer.
 */
object FokkEpochPulse {
    private const val PREFS_PULSE = "fokk_epoch_pulse"
    private const val KEY_KILLED_DOMAINS = "killed_domains"
    private const val KEY_MUTE_BLOAT = "auto_mute_bloat"

    private val pageConnections = ConcurrentHashMap<String, ConcurrentHashMap<String, EpochPulseConnection>>()

    @Volatile
    private var killedCache: CopyOnWriteArraySet<String>? = null

    @Volatile
    private var muteBloatCache: Boolean? = null

    private fun ensureLoaded(context: Context) {
        if (killedCache == null || muteBloatCache == null) {
            val prefs = context.getSharedPreferences(PREFS_PULSE, Context.MODE_PRIVATE)
            if (killedCache == null) {
                val saved = prefs.getStringSet(KEY_KILLED_DOMAINS, emptySet()) ?: emptySet()
                killedCache = CopyOnWriteArraySet(saved.map { it.lowercase(Locale.ROOT) })
            }
            if (muteBloatCache == null) {
                muteBloatCache = prefs.getBoolean(KEY_MUTE_BLOAT, false)
            }
        }
    }

    fun isDomainKilled(context: Context, hostLower: String): Boolean {
        ensureLoaded(context)
        val set = killedCache ?: return false
        if (set.isEmpty()) return false
        if (hostLower in set) return true
        return set.any { killed -> hostLower.endsWith(".$killed") }
    }

    fun killDomain(context: Context, domain: String) {
        ensureLoaded(context)
        val clean = domain.trim().lowercase(Locale.ROOT).removePrefix("www.")
        if (clean.isBlank()) return
        val set = killedCache ?: CopyOnWriteArraySet<String>().also { killedCache = it }
        set.add(clean)
        context.getSharedPreferences(PREFS_PULSE, Context.MODE_PRIVATE)
            .edit().putStringSet(KEY_KILLED_DOMAINS, set.toSet()).apply()
    }

    fun restoreDomain(context: Context, domain: String) {
        ensureLoaded(context)
        val clean = domain.trim().lowercase(Locale.ROOT).removePrefix("www.")
        val set = killedCache ?: return
        set.remove(clean)
        context.getSharedPreferences(PREFS_PULSE, Context.MODE_PRIVATE)
            .edit().putStringSet(KEY_KILLED_DOMAINS, set.toSet()).apply()
    }

    fun getKilledDomains(context: Context): Set<String> {
        ensureLoaded(context)
        return killedCache?.toSet() ?: emptySet()
    }

    fun isAutoMuteBloatEnabled(context: Context): Boolean {
        ensureLoaded(context)
        return muteBloatCache == true
    }

    fun setAutoMuteBloatEnabled(context: Context, enabled: Boolean) {
        ensureLoaded(context)
        muteBloatCache = enabled
        context.getSharedPreferences(PREFS_PULSE, Context.MODE_PRIVATE)
            .edit().putBoolean(KEY_MUTE_BLOAT, enabled).apply()
    }

    fun isBloatMediaUrl(urlLower: String): Boolean {
        return urlLower.contains(".mp4") ||
            urlLower.contains(".webm") ||
            urlLower.contains(".m3u8") ||
            urlLower.contains("videoplayback")
    }

    fun clearPage(pageHost: String?) {
        val clean = normalizeHost(pageHost) ?: return
        pageConnections.remove(clean)
    }

    fun recordConnection(pageHost: String?, targetHost: String, urlLower: String, blocked: Boolean) {
        val pHost = normalizeHost(pageHost) ?: return
        val tHost = normalizeHost(targetHost) ?: return
        if (pHost == tHost || tHost.endsWith(".$pHost") || pHost.endsWith(".$tHost")) return

        val map = pageConnections.getOrPut(pHost) { ConcurrentHashMap() }
        if (map.size > 120 && !map.containsKey(tHost)) return
        val cat = classify(tHost, urlLower)
        val existing = map[tHost]
        if (existing != null) {
            existing.hits += 1
            if (blocked) existing.blockedHits += 1
            existing.lastSeenAt = System.currentTimeMillis()
        } else {
            map[tHost] = EpochPulseConnection(
                host = tHost,
                category = cat,
                hits = 1,
                blockedHits = if (blocked) 1 else 0
            )
        }
    }

    fun getSummary(pageUrl: String?): EpochPulseSummary {
        val pHost = runCatching { normalizeHost(Uri.parse(pageUrl).host) }.getOrNull() ?: "page"
        val list = pageConnections[pHost]?.values?.sortedWith(
            compareByDescending<EpochPulseConnection> { it.blockedHits == 0 && it.category != "Third-Party" }
                .thenByDescending { it.hits }
        ) ?: emptyList()

        val blockedTotal = list.sumOf { it.blockedHits }
        val trackerCount = list.count {
            it.category == "Replay / Heatmap" || it.category == "Analytics"
        }
        val activeTrackers = list.count {
            (it.category == "Replay / Heatmap" || it.category == "Analytics") && it.blockedHits < it.hits
        }
        val severity = when {
            activeTrackers > 0 || list.any { it.category == "Replay / Heatmap" } -> "TRACKING"
            blockedTotal > 0 || list.any { it.category == "Advertising" } -> "ADS"
            else -> "CLEAN"
        }
        return EpochPulseSummary(
            pageHost = pHost,
            totalThirdPartyDomains = list.size,
            blockedCount = blockedTotal,
            trackerCount = trackerCount,
            severity = severity,
            connections = list
        )
    }

    /**
     * Algorithmic page privacy grade (A+ through F) based on live unblocked trackers,
     * replay/heatmap scripts, advertising endpoints, and blocked ratio.
     */
    fun computePrivacyGrade(summary: EpochPulseSummary): Pair<String, String> {
        var score = 100
        for (c in summary.connections) {
            val activeHits = (c.hits - c.blockedHits).coerceAtLeast(0)
            if (activeHits == 0) continue
            score -= when (c.category) {
                "Replay / Heatmap" -> 28
                "Analytics" -> 12
                "Advertising" -> 14
                else -> 2
            }
        }
        val clamped = score.coerceIn(0, 100)
        return when {
            clamped >= 96 -> "A+" to "#10B981"
            clamped >= 86 -> "A" to "#10B981"
            clamped >= 72 -> "B" to "#38BDF8"
            clamped >= 56 -> "C" to "#F59E0B"
            clamped >= 38 -> "D" to "#F97316"
            else -> "F" to "#EF4444"
        }
    }

    fun getPulseHookJs(): String = """
        (function(){
            if (window.__fokkPulseHooked) return;
            window.__fokkPulseHooked = true;
            window.__fokkPulsePayloads = [];
            function rec(url, method, body){
                try {
                    if (!url) return;
                    var u = new URL(url, location.href);
                    if (u.hostname === location.hostname) return;
                    var str = '';
                    var size = 0;
                    if (typeof body === 'string') { str = body; size = body.length; }
                    else if (body && typeof body.byteLength === 'number') { size = body.byteLength; str = '[binary ' + size + 'B]'; }
                    else if (body && typeof body.size === 'number') { size = body.size; str = '[blob ' + size + 'B]'; }
                    if (size <= 0) return;
                    window.__fokkPulsePayloads.push({
                        host: u.hostname.replace(/^www\./,''),
                        method: method || 'POST',
                        size: size,
                        preview: str.slice(0, 180),
                        ts: Date.now()
                    });
                    if (window.__fokkPulsePayloads.length > 40) window.__fokkPulsePayloads.shift();
                } catch(e){}
            }
            if (navigator.sendBeacon) {
                var origBeacon = navigator.sendBeacon.bind(navigator);
                navigator.sendBeacon = function(url, data){
                    rec(url, 'BEACON', data);
                    return origBeacon(url, data);
                };
            }
            if (window.fetch) {
                var origFetch = window.fetch.bind(window);
                window.fetch = function(input, init){
                    try {
                        var u = (typeof input === 'string') ? input : (input && input.url);
                        if (init && init.body) rec(u, (init.method || 'POST').toUpperCase(), init.body);
                    } catch(e){}
                    return origFetch(input, init);
                };
            }
            if (window.XMLHttpRequest && XMLHttpRequest.prototype) {
                var origOpen = XMLHttpRequest.prototype.open;
                var origSend = XMLHttpRequest.prototype.send;
                XMLHttpRequest.prototype.open = function(m, u){
                    this.__fokkMethod = m; this.__fokkUrl = u;
                    return origOpen.apply(this, arguments);
                };
                XMLHttpRequest.prototype.send = function(body){
                    if (body) rec(this.__fokkUrl, (this.__fokkMethod || 'POST').toUpperCase(), body);
                    return origSend.apply(this, arguments);
                };
            }
        })();
    """.trimIndent()

    private fun normalizeHost(host: String?): String? {
        val h = host?.trim()?.lowercase(Locale.ROOT)?.removePrefix("www.") ?: return null
        return h.ifBlank { null }
    }

    private fun classify(host: String, urlLower: String): String {
        if (host.contains("hotjar") || host.contains("clarity.ms") || host.contains("fullstory") ||
            host.contains("mouseflow") || host.contains("logrocket") || host.contains("smartlook") ||
            urlLower.contains("replay") || urlLower.contains("heatmap")) {
            return "Replay / Heatmap"
        }
        if (host.contains("analytics") || host.contains("segment.") || host.contains("mixpanel") ||
            host.contains("amplitude") || host.contains("sentry") || host.contains("newrelic") ||
            host.contains("googletagmanager") || urlLower.contains("collect") || urlLower.contains("beacon")) {
            return "Analytics"
        }
        if (host.contains("doubleclick") || host.contains("googlesyndication") || host.contains("adservice") ||
            host.contains("ads.") || host.contains("adnxs") || host.contains("criteo") || host.contains("taboola") ||
            host.contains("outbrain")) {
            return "Advertising"
        }
        if (isBloatMediaUrl(urlLower) || host.contains("googlevideo") || host.contains("cdn")) {
            return "Media / CDN"
        }
        return "Third-Party"
    }
}

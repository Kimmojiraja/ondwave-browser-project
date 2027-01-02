package com.adshield.app.model

import android.content.Context
import android.util.Log
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale

/**
 * Downloads the upstream filter lists on a weekly schedule and builds one merged rules file
 * in the app's private storage. BraveAdblockEngine prefers this file over the bundled snapshot
 * when it is valid, so blocking rules improve without an app update.
 *
 * No server is needed: the lists are public and fetched directly from their maintainers.
 */
object FilterListUpdater {
    private const val TAG = "FilterListUpdater"
    private const val PREFS = "fokk_filter_list_updates"
    private const val KEY_LAST_UPDATE_MS = "last_update_ms"
    private const val KEY_LAST_STATUS = "last_status"
    private const val KEY_AUTO_UPDATE = "auto_update"
    private const val UPDATE_INTERVAL_MS = 7L * 24L * 60L * 60L * 1000L
    private const val MAX_LIST_BYTES = 18 * 1024 * 1024
    private const val MIN_VALID_TOTAL_BYTES = 1_500_000
    private const val ADMIRAL_SOURCE_NAME = "Admiral domains"
    const val UPDATED_RULES_FILE = "adblock_rules_updated.txt"
    const val UPDATED_RULES_META = "adblock_rules_updated.json"

    private data class Source(val name: String, val url: String, val maxBytes: Int = MAX_LIST_BYTES)

    private val SOURCES = listOf(
        Source("EasyList", "https://easylist.to/easylist/easylist.txt"),
        Source("EasyPrivacy", "https://easylist.to/easylist/easyprivacy.txt"),
        Source("uBlock filters", "https://raw.githubusercontent.com/uBlockOrigin/uAssets/master/filters/filters.txt"),
        Source("uBlock filters - Privacy", "https://raw.githubusercontent.com/uBlockOrigin/uAssets/master/filters/privacy.txt"),
        Source("uBlock filters - Unbreak", "https://raw.githubusercontent.com/uBlockOrigin/uAssets/master/filters/unbreak.txt"),
        Source("uBlock filters - Quick fixes", "https://raw.githubusercontent.com/uBlockOrigin/uAssets/master/filters/quick-fixes.txt"),
        Source("uBlock filters - Annoyances", "https://raw.githubusercontent.com/uBlockOrigin/uAssets/master/filters/annoyances-others.txt"),
        Source("uBlock filters - Cookie notices", "https://raw.githubusercontent.com/uBlockOrigin/uAssets/master/filters/annoyances-cookies.txt"),
        Source("uBlock filters - Mobile", "https://raw.githubusercontent.com/uBlockOrigin/uAssets/master/filters/filters-mobile.txt"),
        Source("Brave Specific", "https://raw.githubusercontent.com/brave/adblock-lists/master/brave-lists/brave-specific.txt"),
        Source("Brave Android Specific", "https://raw.githubusercontent.com/brave/adblock-lists/master/brave-lists/brave-android-specific.txt"),
        Source("Brave Cookie Specific", "https://raw.githubusercontent.com/brave/adblock-lists/master/brave-lists/brave-cookie-specific.txt"),
        Source("Brave Consent-RR", "https://raw.githubusercontent.com/brave/adblock-lists/master/brave-lists/brave-elc-resources.txt"),
        Source("Brave First-Party", "https://raw.githubusercontent.com/brave/adblock-lists/master/brave-lists/brave-firstparty.txt"),
        Source("Brave First-Party CNAME", "https://raw.githubusercontent.com/brave/adblock-lists/master/brave-lists/brave-firstparty-cname.txt"),
        Source("Brave Social", "https://raw.githubusercontent.com/brave/adblock-lists/master/brave-lists/brave-social.txt"),
        Source("Brave SugarCoat", "https://raw.githubusercontent.com/brave/adblock-lists/master/brave-lists/brave-sugarcoat.txt"),
        Source("AdGuard Base", "https://filters.adtidy.org/extension/ublock/filters/2.txt"),
        Source("AdGuard Mobile Ads", "https://filters.adtidy.org/extension/ublock/filters/11.txt"),
        Source("HaGeZi Pop-Up Ads", "https://raw.githubusercontent.com/hagezi/dns-blocklists/main/adblock/popupads.txt"),
        Source("HaGeZi Multi Light", "https://raw.githubusercontent.com/hagezi/dns-blocklists/main/adblock/light.txt"),
        Source(ADMIRAL_SOURCE_NAME, "https://raw.githubusercontent.com/jkrejcha/AdmiraList/master/AdmiraList.txt", 2 * 1024 * 1024)
    )

    private fun updatePrefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private fun adblockDir(context: Context): File = File(context.filesDir, "adblock").apply { mkdirs() }

    fun rulesFile(context: Context): File = File(adblockDir(context), UPDATED_RULES_FILE)

    private fun metaFile(context: Context): File = File(adblockDir(context), UPDATED_RULES_META)

    fun isAutoUpdateEnabled(context: Context): Boolean = updatePrefs(context).getBoolean(KEY_AUTO_UPDATE, true)

    fun setAutoUpdateEnabled(context: Context, enabled: Boolean) {
        updatePrefs(context).edit().putBoolean(KEY_AUTO_UPDATE, enabled).apply()
    }

    fun isUpdateDue(context: Context): Boolean {
        if (!isAutoUpdateEnabled(context)) return false
        val last = updatePrefs(context).getLong(KEY_LAST_UPDATE_MS, 0L)
        if (last <= 0L) return true
        return System.currentTimeMillis() - last >= UPDATE_INTERVAL_MS
    }

    fun lastUpdateMs(context: Context): Long = updatePrefs(context).getLong(KEY_LAST_UPDATE_MS, 0L)

    fun lastStatus(context: Context): String = updatePrefs(context).getString(KEY_LAST_STATUS, "").orEmpty()

    fun hasUpdatedRules(context: Context): Boolean = rulesFile(context).let { it.isFile && it.length() > 1_000_000L }

    /**
     * Downloads the public lists, merges them with the bundled curated prelude and saves the
     * result atomically. Returns true when a new valid rules file is ready for the engine.
     */
    fun updateNow(context: Context): Boolean {
        val prefs = updatePrefs(context)
        val outDir = adblockDir(context)
        val tmpFile = File(outDir, "$UPDATED_RULES_FILE.tmp")
        val tmpMeta = File(outDir, "$UPDATED_RULES_META.tmp")
        try {
            val prelude = context.assets.open("adblock_rules_prelude.txt")
                .bufferedReader(Charsets.UTF_8).use { it.readText() }
            val merged = StringBuilder(5 * 1024 * 1024)
            merged.append("! Fokk Shield auto-updated filter bundle\n")
            prelude.lineSequence().forEach { raw ->
                val line = raw.trim()
                if (line.isNotEmpty() && !line.startsWith("!")) {
                    merged.append(line).append('\n')
                }
            }

            var okSources = 0
            var totalRules = 0
            for (src in SOURCES) {
                val body = download(src.url, src.maxBytes) ?: continue
                if (src.name == ADMIRAL_SOURCE_NAME) {
                    var admiralCount = 0
                    body.lineSequence().forEach { raw ->
                        val dom = raw.trim().lowercase(Locale.ROOT)
                        if (dom.matches(Regex("^[a-z0-9][a-z0-9.-]*\\.[a-z]{2,}$"))) {
                            merged.append("||").append(dom).append("^\n")
                            admiralCount++
                        }
                    }
                    if (admiralCount > 50) okSources++
                    continue
                }
                var added = 0
                body.lineSequence().forEach { raw ->
                    val line = raw.trim()
                    if (line.isEmpty() || line.startsWith("!") || line.startsWith("[") || line == "#" || line.startsWith("# ")) {
                        return@forEach
                    }
                    if (line.contains("#%#") || line.contains("#$#") || line.contains("$@#")) return@forEach
                    if (line.contains("removeparam", ignoreCase = true)) return@forEach
                    merged.append(line).append('\n')
                    added++
                }
                if (added > 100) {
                    okSources++
                    totalRules += added
                }
            }

            val bytes = merged.toString().toByteArray(Charsets.UTF_8)
            if (bytes.size < MIN_VALID_TOTAL_BYTES || okSources < 3) {
                prefs.edit().putString(KEY_LAST_STATUS, "Update failed: downloaded lists were incomplete").apply()
                Log.w(TAG, "Filter update rejected (sources=$okSources bytes=${bytes.size})")
                return false
            }

            tmpFile.writeBytes(bytes)
            val meta = JSONObject().apply {
                put("updatedAt", System.currentTimeMillis())
                put("bytes", bytes.size)
                put("sources", okSources)
                put("rules", totalRules)
            }
            tmpMeta.writeText(meta.toString())
            val target = rulesFile(context)
            target.delete()
            if (!tmpFile.renameTo(target)) throw IllegalStateException("Could not move updated rules file")
            metaFile(context).delete()
            tmpMeta.renameTo(metaFile(context))
            prefs.edit()
                .putLong(KEY_LAST_UPDATE_MS, System.currentTimeMillis())
                .putString(KEY_LAST_STATUS, "Updated ($okSources lists, ${bytes.size / 1024} KB)")
                .apply()
            Log.i(TAG, "Filter lists updated: sources=$okSources bytes=${bytes.size} rules=$totalRules")
            return true
        } catch (t: Throwable) {
            Log.w(TAG, "Filter list update failed: ${t.message}")
            prefs.edit().putString(KEY_LAST_STATUS, "Update failed: ${t.message ?: "network error"}").apply()
            runCatching { tmpFile.delete() }
            runCatching { tmpMeta.delete() }
            return false
        }
    }

    private fun download(rawUrl: String, maxBytes: Int): String? {
        var conn: HttpURLConnection? = null
        return try {
            conn = (URL(rawUrl).openConnection() as HttpURLConnection).apply {
                connectTimeout = 12_000
                readTimeout = 25_000
                instanceFollowRedirects = true
                setRequestProperty("User-Agent", "FokkShield/1.0 (Android)")
                setRequestProperty("Accept", "text/plain,*/*")
            }
            if (conn.responseCode != HttpURLConnection.HTTP_OK) {
                Log.w(TAG, "Download HTTP ${conn.responseCode} for $rawUrl")
                return null
            }
            val bytes = conn.inputStream.use { input ->
                val out = ByteArrayOutputStream(256 * 1024)
                val chunk = ByteArray(32 * 1024)
                var total = 0
                while (true) {
                    val n = input.read(chunk)
                    if (n < 0) break
                    total += n
                    if (total > maxBytes) throw IllegalStateException("List larger than limit")
                    out.write(chunk, 0, n)
                }
                out.toByteArray()
            }
            val text = String(bytes, Charsets.UTF_8)
            val head = text.take(600).lowercase(Locale.ROOT)
            if (head.contains("<!doctype") || head.contains("<html")) {
                Log.w(TAG, "Rejected HTML response for $rawUrl")
                return null
            }
            text
        } catch (t: Throwable) {
            Log.w(TAG, "Failed to download $rawUrl: ${t.message}")
            null
        } finally {
            runCatching { conn?.disconnect() }
        }
    }
}

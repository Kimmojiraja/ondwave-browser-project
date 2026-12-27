package com.adshield.app.engine

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/**
 * Fokk Media Engine & Stream Vault:
 * - Offline Media Playlist & Universal Stream Downloader
 * - Integrates with WebTorrent P2P streamer & background playback engine
 * - Detects HTML5 video/audio streams on web pages
 */
object FokkMediaVault {

    private const val PREFS_NAME = "fokk_media_vault_store"
    private const val KEY_PLAYLIST_ITEMS = "fokk_offline_media_playlist"

    data class MediaVaultItem(
        val id: String,
        val title: String,
        val mediaUrl: String,
        val pageUrl: String,
        val mimeType: String = "video/mp4",
        val localFilePath: String? = null,
        val duration: String? = null,
        val timestamp: Long = System.currentTimeMillis()
    )

    fun getVaultItems(context: Context): List<MediaVaultItem> {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val raw = prefs.getString(KEY_PLAYLIST_ITEMS, null) ?: return emptyList()
        return try {
            val arr = JSONArray(raw)
            val list = mutableListOf<MediaVaultItem>()
            for (i in 0 until arr.length()) {
                val obj = arr.getJSONObject(i)
                list.add(
                    MediaVaultItem(
                        id = obj.optString("id", java.util.UUID.randomUUID().toString()),
                        title = obj.optString("title", "Untitled Media"),
                        mediaUrl = obj.optString("mediaUrl", ""),
                        pageUrl = obj.optString("pageUrl", ""),
                        mimeType = obj.optString("mimeType", "video/mp4"),
                        localFilePath = if (obj.has("localFilePath") && !obj.isNull("localFilePath")) obj.optString("localFilePath").takeIf { it.isNotBlank() } else null,
                        duration = if (obj.has("duration")) obj.optString("duration") else null,
                        timestamp = obj.optLong("timestamp", System.currentTimeMillis())
                    )
                )
            }
            list
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun saveVaultItems(context: Context, items: List<MediaVaultItem>) {
        val arr = JSONArray()
        for (item in items) {
            arr.put(
                JSONObject().apply {
                    put("id", item.id)
                    put("title", item.title)
                    put("mediaUrl", item.mediaUrl)
                    put("pageUrl", item.pageUrl)
                    put("mimeType", item.mimeType)
                    if (item.localFilePath != null) put("localFilePath", item.localFilePath)
                    if (item.duration != null) put("duration", item.duration)
                    put("timestamp", item.timestamp)
                }
            )
        }
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_PLAYLIST_ITEMS, arr.toString())
            .apply()
    }

    fun addItem(context: Context, item: MediaVaultItem) {
        val list = getVaultItems(context).toMutableList()
        list.removeAll { it.mediaUrl == item.mediaUrl || it.id == item.id }
        list.add(0, item)
        saveVaultItems(context, list)
    }

    fun deleteItem(context: Context, id: String) {
        val list = getVaultItems(context).toMutableList()
        val toRemove = list.filter { it.id == id }
        val vaultRoot = runCatching { java.io.File(context.filesDir, "media_vault").canonicalFile }.getOrNull()
        toRemove.forEach { item ->
            val path = item.localFilePath ?: return@forEach
            runCatching {
                val f = java.io.File(path).canonicalFile
                if (vaultRoot != null && f.path.startsWith(vaultRoot.path) && f.isFile) {
                    f.delete()
                }
            }
        }
        list.removeAll { it.id == id }
        saveVaultItems(context, list)
    }

    fun hasValidOfflineFile(item: MediaVaultItem): Boolean {
        val path = item.localFilePath ?: return false
        return runCatching {
            val f = java.io.File(path)
            f.isFile && f.length() > 0L
        }.getOrDefault(false)
    }

    fun isItemSaved(context: Context, mediaUrl: String): Boolean {
        if (mediaUrl.isBlank()) return false
        val list = getVaultItems(context)
        return list.any { it.mediaUrl == mediaUrl }
    }
}

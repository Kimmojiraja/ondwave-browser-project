package com.adshield.app.service

import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.IBinder
import android.os.PowerManager
import android.provider.MediaStore
import android.util.Log
import android.webkit.MimeTypeMap
import android.webkit.URLUtil
import androidx.core.content.FileProvider
import com.adshield.app.AdShieldApp
import com.adshield.app.R
import com.adshield.app.ui.MediaHubActivity
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors

/**
 * High-performance foreground download service providing:
 * - Resumable chunked file transfers with HTTP Range headers
 * - Real-time download speed (KB/s, MB/s) and progress calculation
 * - Cookie preservation for authenticated streams and downloads
 * - Live notification shade progress bar with Pause & Cancel actions
 * - Instant MediaStore registration upon completion
 */
class FokkDownloadService : Service() {

    private val executor = Executors.newFixedThreadPool(3)
    private var wakeLock: PowerManager.WakeLock? = null
    private val activeTasks = ConcurrentHashMap<Int, DownloadTask>()

    data class DownloadTask(
        val downloadId: Int,
        val url: String,
        val fileName: String,
        val userAgent: String?,
        val cookies: String?,
        val targetFile: File?,
        @Volatile var mediaStoreUri: Uri? = null,
        @Volatile var isPaused: Boolean = false,
        @Volatile var isCancelled: Boolean = false,
        @Volatile var totalBytes: Long = -1L,
        @Volatile var downloadedBytes: Long = 0L,
        val isLoopActive: java.util.concurrent.atomic.AtomicBoolean = java.util.concurrent.atomic.AtomicBoolean(false)
    )

    override fun onCreate() {
        super.onCreate()
        val pm = getSystemService(Context.POWER_SERVICE) as? PowerManager
        wakeLock = pm?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "FokkShield:DownloadWakeLock")
        try {
            wakeLock?.acquire(2 * 60 * 60 * 1000L)
        } catch (_: Exception) {}
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val action = intent?.action ?: return START_NOT_STICKY
        val downloadId = intent.getIntExtra(EXTRA_DOWNLOAD_ID, -1)

        when (action) {
            ACTION_START -> {
                val url = intent.getStringExtra(EXTRA_URL).orEmpty()
                val fileName = intent.getStringExtra(EXTRA_FILE_NAME).orEmpty().ifBlank {
                    URLUtil.guessFileName(url, null, null)
                }
                val userAgent = intent.getStringExtra(EXTRA_USER_AGENT)
                val cookies = intent.getStringExtra(EXTRA_COOKIES)
                if (url.isNotBlank()) {
                    startDownload(downloadId, url, fileName, userAgent, cookies)
                }
            }
            ACTION_PAUSE -> {
                activeTasks[downloadId]?.let { task ->
                    task.isPaused = true
                    updateNotification(task, speedText = "Paused")
                }
                if (activeTasks.values.all { it.isPaused } && wakeLock?.isHeld == true) {
                    runCatching { wakeLock?.release() }
                }
            }
            ACTION_RESUME -> {
                activeTasks[downloadId]?.let { task ->
                    task.isPaused = false
                    if (wakeLock?.isHeld == false) runCatching { wakeLock?.acquire(2 * 60 * 60 * 1000L) }
                    executor.execute { runDownloadLoop(task) }
                }
            }
            ACTION_CANCEL -> {
                activeTasks[downloadId]?.let { task ->
                    task.isCancelled = true
                    runCatching { task.targetFile?.delete() }
                    task.mediaStoreUri?.let { uri ->
                        runCatching { contentResolver.delete(uri, null, null) }
                    }
                    removeRecord(this, downloadId)
                    activeTasks.remove(downloadId)
                    val nm = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
                    nm?.cancel(downloadId)
                    checkStopSelf()
                }
            }
        }

        return START_NOT_STICKY
    }

    private fun startDownload(
        id: Int,
        url: String,
        fileName: String,
        userAgent: String?,
        cookies: String?
    ) {
        val safeFileName = File(fileName).name
            .replace("..", "_")
            .ifBlank { "download_${System.currentTimeMillis()}" }
        val targetFile = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            null
        } else {
            val downloadDir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
            if (!downloadDir.exists()) downloadDir.mkdirs()
            File(downloadDir, safeFileName)
        }
        val safeDownloadId = when {
            id > 0 -> id
            else -> {
                val h = url.hashCode()
                if (h == 0 || h == Int.MIN_VALUE) 1 else kotlin.math.abs(h)
            }
        }

        val task = DownloadTask(
            downloadId = safeDownloadId,
            url = url,
            fileName = safeFileName,
            userAgent = userAgent,
            cookies = cookies,
            targetFile = targetFile,
            downloadedBytes = targetFile?.takeIf { it.exists() }?.length() ?: 0L
        )

        upsertRecord(this, task.downloadId, task.url, task.fileName, STATUS_RUNNING, -1L, task.downloadedBytes, "")
        activeTasks[task.downloadId] = task
        startForegroundWithTask(task)
        executor.execute { runDownloadLoop(task) }
    }

    private fun startForegroundWithTask(task: DownloadTask) {
        val notification = buildProgressNotification(task, progress = 0, speedText = "Starting download...")
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startForeground(
                    task.downloadId,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
                )
            } else {
                startForeground(task.downloadId, notification)
            }
        } catch (_: Exception) {
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
            nm?.notify(task.downloadId, notification)
        }
    }

    private fun runDownloadLoop(task: DownloadTask) {
        if (!task.isLoopActive.compareAndSet(false, true)) return
        var connection: HttpURLConnection? = null
        var inputStream: InputStream? = null
        var outputStream: OutputStream? = null

        try {
            val useMediaStore = Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q
            val destFile = task.targetFile
            val existingBytes = if (!useMediaStore && destFile != null && destFile.exists()) destFile.length() else 0L
            task.downloadedBytes = existingBytes

            val urlObj = URL(task.url)
            connection = urlObj.openConnection() as HttpURLConnection
            connection.connectTimeout = 15_000
            connection.readTimeout = 30_000
            connection.instanceFollowRedirects = true

            if (!task.userAgent.isNullOrBlank()) {
                connection.setRequestProperty("User-Agent", task.userAgent)
            }
            if (!task.cookies.isNullOrBlank()) {
                connection.setRequestProperty("Cookie", task.cookies)
            }
            if (existingBytes > 0) {
                connection.setRequestProperty("Range", "bytes=$existingBytes-")
            }

            connection.connect()
            val responseCode = connection.responseCode
            val isPartial = responseCode == HttpURLConnection.HTTP_PARTIAL
            val isOk = responseCode == HttpURLConnection.HTTP_OK

            if (!isOk && !isPartial) {
                throw IllegalStateException("Server returned HTTP $responseCode")
            }

            val serverLength = connection.contentLengthLong
            val totalBytes = if (isPartial && serverLength > 0) {
                existingBytes + serverLength
            } else if (serverLength > 0) {
                serverLength
            } else {
                -1L
            }
            task.totalBytes = totalBytes

            val resolvedMime = resolveMimeType(task.fileName, connection.contentType)
            if (useMediaStore) {
                val uri = task.mediaStoreUri ?: run {
                    val values = ContentValues().apply {
                        put(MediaStore.Downloads.DISPLAY_NAME, task.fileName)
                        put(MediaStore.Downloads.MIME_TYPE, resolvedMime)
                        put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
                        put(MediaStore.Downloads.IS_PENDING, 1)
                    }
                    contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                        ?: throw IllegalStateException("Could not create file in Downloads")
                }
                task.mediaStoreUri = uri
                outputStream = contentResolver.openOutputStream(uri, "wt")
                    ?: throw IllegalStateException("Could not open Downloads output stream")
            } else {
                val append = isPartial && existingBytes > 0
                outputStream = FileOutputStream(destFile!!, append)
            }
            inputStream = connection.inputStream

            val buffer = ByteArray(64 * 1024)
            var bytesRead: Int
            var lastUpdateMs = System.currentTimeMillis()
            var bytesSinceLastUpdate = 0L

            while (inputStream.read(buffer).also { bytesRead = it } != -1) {
                if (task.isCancelled) {
                    destFile?.delete()
                    task.mediaStoreUri?.let { uri -> runCatching { contentResolver.delete(uri, null, null) } }
                    return
                }
                if (task.isPaused) {
                    upsertRecord(this, task.downloadId, task.url, task.fileName, STATUS_PAUSED, task.totalBytes, task.downloadedBytes, task.mediaStoreUri?.toString().orEmpty())
                    return
                }

                outputStream.write(buffer, 0, bytesRead)
                task.downloadedBytes += bytesRead
                bytesSinceLastUpdate += bytesRead

                val now = System.currentTimeMillis()
                val delta = now - lastUpdateMs
                if (delta >= 600L) {
                    val speedBytesSec = (bytesSinceLastUpdate * 1000.0) / delta
                    val speedText = formatSpeed(speedBytesSec)
                    updateNotification(task, speedText)
                    lastUpdateMs = now
                    bytesSinceLastUpdate = 0L
                }
            }

            outputStream.flush()
            runCatching { outputStream?.close() }
            outputStream = null
            onDownloadComplete(task, resolvedMime)

        } catch (e: Exception) {
            Log.e(TAG, "Download error for ${task.fileName}", e)
            if (!task.isCancelled) {
                task.mediaStoreUri?.let { uri -> runCatching { contentResolver.delete(uri, null, null) } }
                task.mediaStoreUri = null
                onDownloadFailed(task, e.message ?: "Network error")
            }
        } finally {
            task.isLoopActive.set(false)
            runCatching { outputStream?.close() }
            runCatching { inputStream?.close() }
            runCatching { connection?.disconnect() }
        }
    }

    private fun updateNotification(task: DownloadTask, speedText: String) {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        val progress = if (task.totalBytes > 0) {
            ((task.downloadedBytes * 100) / task.totalBytes).toInt()
        } else {
            -1
        }
        val notif = buildProgressNotification(task, progress, speedText)
        nm.notify(task.downloadId, notif)
    }

    private fun buildProgressNotification(
        task: DownloadTask,
        progress: Int,
        speedText: String
    ): Notification {
        val pFlags = PendingIntent.FLAG_UPDATE_CURRENT or (if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) PendingIntent.FLAG_IMMUTABLE else 0)

        val pauseResumeIntent = Intent(this, FokkDownloadService::class.java).apply {
            action = if (task.isPaused) ACTION_RESUME else ACTION_PAUSE
            putExtra(EXTRA_DOWNLOAD_ID, task.downloadId)
        }
        val pPauseResume = PendingIntent.getService(this, task.downloadId * 10 + 1, pauseResumeIntent, pFlags)

        val cancelIntent = Intent(this, FokkDownloadService::class.java).apply {
            action = ACTION_CANCEL
            putExtra(EXTRA_DOWNLOAD_ID, task.downloadId)
        }
        val pCancel = PendingIntent.getService(this, task.downloadId * 10 + 2, cancelIntent, pFlags)

        val openBrowserIntent = Intent(this, MediaHubActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val pContent = PendingIntent.getActivity(this, task.downloadId, openBrowserIntent, pFlags)

        val title = task.fileName
        val progressPercentStr = if (progress >= 0) "$progress%" else ""
        val contentText = listOf(progressPercentStr, speedText).filter { it.isNotBlank() }.joinToString(" • ")

        val builder = Notification.Builder(this, AdShieldApp.CHANNEL_ID_DOWNLOADS)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle(title)
            .setContentText(contentText)
            .setContentIntent(pContent)
            .setOngoing(!task.isPaused)
            .setVisibility(Notification.VISIBILITY_PUBLIC)

        if (progress >= 0) {
            builder.setProgress(100, progress, false)
        } else {
            builder.setProgress(100, 0, true)
        }

        val pauseResumeLabel = if (task.isPaused) "Resume" else "Pause"
        val pauseResumeIcon = if (task.isPaused) R.drawable.ic_media_play else R.drawable.ic_media_pause
        builder.addAction(Notification.Action.Builder(
            android.graphics.drawable.Icon.createWithResource(this, pauseResumeIcon),
            pauseResumeLabel,
            pPauseResume
        ).build())

        builder.addAction(Notification.Action.Builder(
            android.graphics.drawable.Icon.createWithResource(this, R.drawable.ic_close),
            "Cancel",
            pCancel
        ).build())

        return builder.build()
    }

    private fun onDownloadComplete(task: DownloadTask, mimeType: String) {
        activeTasks.remove(task.downloadId)
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
        val mime = mimeType.ifBlank { resolveMimeType(task.fileName, null) }

        val openUri: Uri? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && task.mediaStoreUri != null) {
            val uri = task.mediaStoreUri!!
            runCatching {
                val values = ContentValues().apply { put(MediaStore.Downloads.IS_PENDING, 0) }
                contentResolver.update(uri, values, null, null)
            }
            uri
        } else {
            val f = task.targetFile
            if (f != null && f.exists()) {
                MediaScannerConnection.scanFile(this, arrayOf(f.absolutePath), arrayOf(mime)) { _, uri ->
                    Log.d(TAG, "Scanned downloaded file: $uri")
                }
                runCatching {
                    FileProvider.getUriForFile(this@FokkDownloadService, "${packageName}.provider", f)
                }.getOrNull()
            } else null
        }

        upsertRecord(
            this,
            task.downloadId,
            task.url,
            task.fileName,
            STATUS_SUCCESSFUL,
            if (task.totalBytes > 0) task.totalBytes else task.downloadedBytes,
            task.downloadedBytes,
            openUri?.toString().orEmpty()
        )

        val openFileIntent = if (openUri != null) {
            Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(openUri, mime)
                flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK
            }
        } else {
            Intent(android.app.DownloadManager.ACTION_VIEW_DOWNLOADS).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK
            }
        }

        val pFlags = PendingIntent.FLAG_UPDATE_CURRENT or (if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) PendingIntent.FLAG_IMMUTABLE else 0)
        val pOpen = PendingIntent.getActivity(this, task.downloadId, openFileIntent, pFlags)

        val completeNotif = Notification.Builder(this, AdShieldApp.CHANNEL_ID_DOWNLOADS)
            .setSmallIcon(android.R.drawable.stat_sys_download_done)
            .setContentTitle("Download Complete")
            .setContentText(task.fileName)
            .setContentIntent(pOpen)
            .setAutoCancel(true)
            .build()

        nm?.notify(task.downloadId, completeNotif)
        checkStopSelf()
    }

    private fun onDownloadFailed(task: DownloadTask, reason: String) {
        activeTasks.remove(task.downloadId)
        upsertRecord(this, task.downloadId, task.url, task.fileName, STATUS_FAILED, task.totalBytes, task.downloadedBytes, "")
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager

        val failedNotif = Notification.Builder(this, AdShieldApp.CHANNEL_ID_DOWNLOADS)
            .setSmallIcon(android.R.drawable.stat_notify_error)
            .setContentTitle("Download Failed")
            .setContentText("${task.fileName} — $reason")
            .setAutoCancel(true)
            .build()

        nm?.notify(task.downloadId, failedNotif)
        checkStopSelf()
    }

    private fun checkStopSelf() {
        if (activeTasks.isEmpty()) {
            if (wakeLock?.isHeld == true) runCatching { wakeLock?.release() }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                stopForeground(STOP_FOREGROUND_REMOVE)
            } else {
                @Suppress("DEPRECATION")
                stopForeground(true)
            }
            stopSelf()
        }
    }

    private fun formatSpeed(bytesPerSec: Double): String {
        return when {
            bytesPerSec >= 1024 * 1024 -> String.format("%.1f MB/s", bytesPerSec / (1024 * 1024))
            bytesPerSec >= 1024 -> String.format("%.0f KB/s", bytesPerSec / 1024)
            else -> String.format("%.0f B/s", bytesPerSec)
        }
    }

    override fun onDestroy() {
        executor.shutdownNow()
        if (wakeLock?.isHeld == true) runCatching { wakeLock?.release() }
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        private const val TAG = "FokkDownloadService"
        private const val PREFS_NAME = "fokk_fallback_downloads"
        private const val KEY_RECORDS = "records"

        const val STATUS_RUNNING = android.app.DownloadManager.STATUS_RUNNING
        const val STATUS_PAUSED = android.app.DownloadManager.STATUS_PAUSED
        const val STATUS_SUCCESSFUL = android.app.DownloadManager.STATUS_SUCCESSFUL
        const val STATUS_FAILED = android.app.DownloadManager.STATUS_FAILED

        data class FallbackDownloadRecord(
            val id: Int,
            val url: String,
            val fileName: String,
            val status: Int,
            val totalBytes: Long,
            val doneBytes: Long,
            val localUri: String
        )

        fun resolveMimeType(fileName: String, serverContentType: String?): String {
            val cleanServer = serverContentType?.substringBefore(';')?.trim()?.lowercase(Locale.ROOT).orEmpty()
            val ext = MimeTypeMap.getFileExtensionFromUrl(fileName)
                .ifBlank { fileName.substringAfterLast('.', "") }
                .lowercase(Locale.ROOT)
            val mapped = when (ext) {
                "mp4", "m4v" -> "video/mp4"
                "webm" -> "video/webm"
                "mov" -> "video/quicktime"
                "mkv" -> "video/x-matroska"
                "mp3" -> "audio/mpeg"
                "m4a" -> "audio/mp4"
                "aac" -> "audio/aac"
                "ogg" -> "audio/ogg"
                "wav" -> "audio/wav"
                "pdf" -> "application/pdf"
                "zip" -> "application/zip"
                "apk" -> "application/vnd.android.package-archive"
                "jpg", "jpeg" -> "image/jpeg"
                "png" -> "image/png"
                "webp" -> "image/webp"
                "gif" -> "image/gif"
                else -> MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext).orEmpty()
            }
            return when {
                mapped.isNotBlank() -> mapped
                cleanServer.isNotBlank() && cleanServer != "application/octet-stream" && cleanServer != "*/*" -> cleanServer
                else -> "application/octet-stream"
            }
        }

        @Synchronized
        fun getRecords(context: Context): List<FallbackDownloadRecord> {
            val raw = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).getString(KEY_RECORDS, "[]") ?: "[]"
            return runCatching {
                val arr = JSONArray(raw)
                (0 until arr.length()).mapNotNull { i ->
                    val o = arr.optJSONObject(i) ?: return@mapNotNull null
                    FallbackDownloadRecord(
                        id = o.optInt("id", 0),
                        url = o.optString("url", ""),
                        fileName = o.optString("fileName", "Download"),
                        status = o.optInt("status", STATUS_FAILED),
                        totalBytes = o.optLong("totalBytes", -1L),
                        doneBytes = o.optLong("doneBytes", 0L),
                        localUri = o.optString("localUri", "")
                    )
                }
            }.getOrDefault(emptyList())
        }

        @Synchronized
        fun upsertRecord(
            context: Context,
            id: Int,
            url: String,
            fileName: String,
            status: Int,
            totalBytes: Long,
            doneBytes: Long,
            localUri: String
        ) {
            val next = getRecords(context).filterNot { it.id == id }.toMutableList()
            next.add(0, FallbackDownloadRecord(id, url, fileName, status, totalBytes, doneBytes, localUri))
            val arr = JSONArray()
            next.take(40).forEach { r ->
                arr.put(JSONObject().apply {
                    put("id", r.id)
                    put("url", r.url)
                    put("fileName", r.fileName)
                    put("status", r.status)
                    put("totalBytes", r.totalBytes)
                    put("doneBytes", r.doneBytes)
                    put("localUri", r.localUri)
                })
            }
            context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit().putString(KEY_RECORDS, arr.toString()).apply()
        }

        @Synchronized
        fun removeRecord(context: Context, id: Int) {
            val next = getRecords(context).filterNot { it.id == id }
            val arr = JSONArray()
            next.forEach { r ->
                arr.put(JSONObject().apply {
                    put("id", r.id)
                    put("url", r.url)
                    put("fileName", r.fileName)
                    put("status", r.status)
                    put("totalBytes", r.totalBytes)
                    put("doneBytes", r.doneBytes)
                    put("localUri", r.localUri)
                })
            }
            context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit().putString(KEY_RECORDS, arr.toString()).apply()
        }

        const val ACTION_START = "com.adshield.app.DOWNLOAD_START"
        const val ACTION_PAUSE = "com.adshield.app.DOWNLOAD_PAUSE"
        const val ACTION_RESUME = "com.adshield.app.DOWNLOAD_RESUME"
        const val ACTION_CANCEL = "com.adshield.app.DOWNLOAD_CANCEL"

        const val EXTRA_DOWNLOAD_ID = "extra_download_id"
        const val EXTRA_URL = "extra_download_url"
        const val EXTRA_FILE_NAME = "extra_file_name"
        const val EXTRA_USER_AGENT = "extra_user_agent"
        const val EXTRA_COOKIES = "extra_cookies"

        fun start(
            context: Context,
            url: String,
            fileName: String,
            userAgent: String? = null,
            cookies: String? = null
        ) {
            val intent = Intent(context, FokkDownloadService::class.java).apply {
                action = ACTION_START
                putExtra(EXTRA_DOWNLOAD_ID, url.hashCode())
                putExtra(EXTRA_URL, url)
                putExtra(EXTRA_FILE_NAME, fileName)
                putExtra(EXTRA_USER_AGENT, userAgent)
                putExtra(EXTRA_COOKIES, cookies)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        }
    }
}

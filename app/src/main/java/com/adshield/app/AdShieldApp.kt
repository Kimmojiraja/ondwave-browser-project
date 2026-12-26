package com.adshield.app

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.SharedPreferences
import android.os.Build
import android.util.Log
import com.adshield.app.model.BlocklistEngine
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.io.File
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean

class AdShieldApp : Application() {

    private val applicationScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    lateinit var blocklistEngine: BlocklistEngine
        private set

    lateinit var braveEngine: com.adshield.app.model.BraveAdblockEngine
        private set

    lateinit var dohEngine: com.adshield.app.model.DnsOverHttpsEngine
        private set

    lateinit var prefs: SharedPreferences
        private set

    private val needsWebViewCachePurge = AtomicBoolean(false)

    @Volatile
    var didUpgradeThisLaunch: Boolean = false
        private set

    fun consumeNeedsWebViewCacheClear(): Boolean = needsWebViewCachePurge.getAndSet(false)

    override fun onCreate() {
        super.onCreate()
        instance = this
        prefs = getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        syncAppSplashNightMode(this)
        installCrashGuard()
        runAppUpgradeCleanupIfNeeded()

        createNotificationChannels()

        // Initialize engines asynchronously on background IO
        blocklistEngine = BlocklistEngine(this)
        braveEngine = com.adshield.app.model.BraveAdblockEngine(this)
        dohEngine = com.adshield.app.model.DnsOverHttpsEngine().apply {
            val savedProvider = prefs.getString("fokk_doh_provider", com.adshield.app.model.DnsOverHttpsEngine.PROVIDER_CLOUDFLARE)
                ?: com.adshield.app.model.DnsOverHttpsEngine.PROVIDER_CLOUDFLARE
            currentProvider = com.adshield.app.model.DnsOverHttpsEngine.getProviderByName(savedProvider)
            isEnabled = prefs.getBoolean("fokk_doh_tunnel", true)
        }
        applicationScope.launch { blocklistEngine.initialize() }
        applicationScope.launch {
            braveEngine.initialize()
            // Only the main process updates the shared filter bundle on disk so the isolated
            // :private_browser process never races with an in-progress rules overwrite.
            if (!currentProcessTag().contains("private")) {
                runCatching {
                    val updater = com.adshield.app.model.FilterListUpdater
                    if (updater.isUpdateDue(this@AdShieldApp) && updater.updateNow(this@AdShieldApp)) {
                        braveEngine.reloadFromDisk()
                    }
                }.onFailure { Log.w("AdShieldApp", "Filter list auto-update failed: ${it.message}") }
            }
        }
        com.adshield.app.engine.FokkTunnelEngine.init(this)

        // Sync Fokk Pro engines (Pro = 1 by default in Beta; gated by isProModeEnabled)
        com.adshield.app.engine.FokkStealthMode.newSession()
        com.adshield.app.engine.VpnEngine.syncProEngines(this)

        // Ghost DNS: warm cache if Pro & enabled
        if (com.adshield.app.engine.FokkGhostDns.isEnabled) {
            applicationScope.launch {
                com.adshield.app.engine.FokkGhostDns.prefetch(
                    listOf("cloudflare-dns.com", "dns.quad9.net", "dns.adguard.com",
                           "raw.githubusercontent.com", "api4.ipify.org")
                )
            }
        }

        // Canary Shield: run first integrity check 10 s after startup if Pro
        if (com.adshield.app.engine.FokkCanaryShield.isEnabled) {
            applicationScope.launch {
                kotlinx.coroutines.delay(10_000)
                if (com.adshield.app.engine.FokkCanaryShield.isEnabled) {
                    com.adshield.app.engine.FokkCanaryShield.runCheckAsync()
                }
            }
        }
    }

    /**
     * Writes the last crash stack to cache so a force close always leaves a readable cause.
     * The previous handler still runs, so Android crash handling does not change.
     */
    private fun installCrashGuard() {
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            try {
                val dir = File(cacheDir, "crash_logs").apply { mkdirs() }
                File(dir, "last_crash.txt").writeText(
                    "time=" + System.currentTimeMillis() +
                        "\nversion=" + (runCatching { packageManager.getPackageInfo(packageName, 0).versionName }.getOrNull() ?: "?") +
                        "\nthread=" + thread.name +
                        "\n" + Log.getStackTraceString(error)
                )
            } catch (_: Throwable) {
            }
            if (previous != null) previous.uncaughtException(thread, error)
            else android.os.Process.killProcess(android.os.Process.myPid())
        }
    }

    internal fun currentProcessTag(): String {
        val raw = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            runCatching { getProcessName() }.getOrNull()
        } else {
            runCatching { File("/proc/self/cmdline").readText().trim('\u0000', ' ', '\n') }.getOrNull()
        }.orEmpty()
        val suffix = raw.substringAfter(':', "main").ifBlank { "main" }
        return suffix.lowercase(Locale.ROOT).replace(Regex("[^a-z0-9_]"), "_")
    }

    @Suppress("DEPRECATION")
    private fun runAppUpgradeCleanupIfNeeded() {
        val processTag = currentProcessTag()
        val upgradePrefs = getSharedPreferences("fokk_upgrade_state_$processTag", Context.MODE_PRIVATE)
        val currentStamp = computeApkBuildStamp(this)
        val savedStamp = upgradePrefs.getString(KEY_LAST_APK_BUILD_STAMP, null)
        if (savedStamp == currentStamp) return

        didUpgradeThisLaunch = true
        needsWebViewCachePurge.set(true)

        runCatching {
            codeCacheDir?.listFiles()?.forEach { it.deleteRecursively() }
        }
        runCatching {
            com.adshield.app.util.AppUpdateManager.clearStaleUpdateApks(this)
        }

        val isPrivateProcess = processTag.contains("private")
        if (!isPrivateProcess) {
            runCatching {
                cacheDir?.listFiles()?.forEach { child ->
                    val name = child.name
                    if (name.startsWith("adblock_rust_") ||
                        name == "WebView" ||
                        name == "org.chromium.android_webview" ||
                        name == "temp_archives" ||
                        name == "http-cache" ||
                        name == "okhttp"
                    ) {
                        child.deleteRecursively()
                    }
                }
            }
        }

        // Purge Chromium WebView disk/bytecode/ServiceWorker script caches before WebView boots
        runCatching {
            val webViewDirName = if (isPrivateProcess) "app_webview_fokk_private" else "app_webview"
            val webViewRoot = File(File(applicationInfo.dataDir), webViewDirName)
            if (webViewRoot.isDirectory) {
                val relativeCacheDirs = listOf(
                    "Cache",
                    "Code Cache",
                    "GPUCache",
                    "DawnCache",
                    "GrShaderCache",
                    "ShaderCache",
                    "Service Worker/ScriptCache",
                    "Service Worker/CacheStorage"
                )
                listOf(webViewRoot, File(webViewRoot, "Default")).forEach { profileRoot ->
                    if (profileRoot.isDirectory) {
                        relativeCacheDirs.forEach { rel ->
                            val target = File(profileRoot, rel)
                            if (target.exists()) target.deleteRecursively()
                        }
                    }
                }
            }
        }

        upgradePrefs.edit().putString(KEY_LAST_APK_BUILD_STAMP, currentStamp).commit()
        Log.i("AdShieldApp", "Completed upgrade cache refresh for process=$processTag stamp=$currentStamp")
    }

    private fun createNotificationChannels() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID_VPN,
                "AdShield Active Protection",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Shows live status and statistics for active ad blocking"
                setShowBadge(false)
            }

            val ghostChannel = NotificationChannel(
                CHANNEL_ID_GHOST_MODE,
                "Ghost Mode & Privacy Safety",
                NotificationManager.IMPORTANCE_DEFAULT
            ).apply {
                description = "Notifies when private Ghost Mode tabs remain open with one-tap exit"
                setShowBadge(true)
            }

            val mediaChannel = NotificationChannel(
                CHANNEL_ID_MEDIA_PLAYBACK,
                "Media Playback & Lockscreen Controls",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Controls background audio playback and lockscreen media"
                setShowBadge(false)
            }

            val downloadsChannel = NotificationChannel(
                CHANNEL_ID_DOWNLOADS,
                "File Downloads & Background Transfers",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Shows real-time progress, speed and status of active downloads"
                setShowBadge(false)
            }

            val epochChannel = NotificationChannel(
                CHANNEL_ID_EPOCH,
                "Fokk Epoch Monitors",
                NotificationManager.IMPORTANCE_DEFAULT
            ).apply {
                description = "Alerts when a watched price, status, or page element changes"
                setShowBadge(true)
            }

            val notificationManager = getSystemService(NotificationManager::class.java)
            notificationManager?.createNotificationChannel(channel)
            notificationManager?.createNotificationChannel(ghostChannel)
            notificationManager?.createNotificationChannel(mediaChannel)
            notificationManager?.createNotificationChannel(downloadsChannel)
            notificationManager?.createNotificationChannel(epochChannel)
        }
    }

    fun incrementBlockedAds(count: Int = 1) {
        val current = prefs.getLong(KEY_BLOCKED_ADS, 0L)
        prefs.edit().putLong(KEY_BLOCKED_ADS, current + count).apply()
    }

    fun incrementCrossSiteTrackers(count: Int = 1) {
        val current = prefs.getLong(KEY_CROSS_SITE_TRACKERS, 0L)
        prefs.edit().putLong(KEY_CROSS_SITE_TRACKERS, current + count).apply()
    }

    fun incrementSocialTrackers(count: Int = 1) {
        val current = prefs.getLong(KEY_SOCIAL_TRACKERS, 0L)
        prefs.edit().putLong(KEY_SOCIAL_TRACKERS, current + count).apply()
    }

    fun incrementDeceptiveTraps(count: Int = 1) {
        val current = prefs.getLong(KEY_DECEPTIVE_TRAPS, 0L)
        prefs.edit().putLong(KEY_DECEPTIVE_TRAPS, current + count).apply()
    }

    fun getBlockedAdsCount(): Long = prefs.getLong(KEY_BLOCKED_ADS, 0L)

    fun getCrossSiteTrackersCount(): Long {
        return prefs.getLong(KEY_CROSS_SITE_TRACKERS, 0L)
    }

    fun getSocialTrackersCount(): Long {
        return prefs.getLong(KEY_SOCIAL_TRACKERS, 0L)
    }

    fun getDeceptiveTrapsCount(): Long {
        return prefs.getLong(KEY_DECEPTIVE_TRAPS, 0L)
    }

    companion object {
        const val CHANNEL_ID_VPN = "adshield_vpn_channel"
        const val CHANNEL_ID_GHOST_MODE = "fokk_ghost_mode_channel"
        const val CHANNEL_ID_MEDIA_PLAYBACK = "fokk_media_playback_channel"
        const val CHANNEL_ID_DOWNLOADS = "fokk_downloads_channel"
        const val CHANNEL_ID_EPOCH = "fokk_epoch_channel"
        const val PREFS_NAME = "adshield_prefs"

        /**
         * Syncs Android 12+ application night mode with the in-app theme preference so the
         * cold-start splash screen always matches the user's chosen Ondwave theme (dark/light/auto).
         */
        fun syncAppSplashNightMode(context: Context) {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return
            runCatching {
                val sp = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                val systemSync = sp.getBoolean("fokk_theme_system_sync", true)
                val targetMode = when {
                    systemSync -> android.app.UiModeManager.MODE_NIGHT_AUTO
                    sp.getBoolean("fokk_light_theme", false) -> android.app.UiModeManager.MODE_NIGHT_NO
                    else -> android.app.UiModeManager.MODE_NIGHT_YES
                }
                val umm = context.getSystemService(Context.UI_MODE_SERVICE) as? android.app.UiModeManager ?: return
                if (umm.nightMode != targetMode) {
                    umm.setApplicationNightMode(targetMode)
                }
            }
        }
        const val KEY_LAST_APK_BUILD_STAMP = "last_apk_build_stamp"
        const val KEY_BLOCKED_ADS = "key_blocked_ads_count"
        const val KEY_CROSS_SITE_TRACKERS = "key_cross_site_trackers"
        const val KEY_SOCIAL_TRACKERS = "key_social_trackers"
        const val KEY_DECEPTIVE_TRAPS = "key_deceptive_traps"
        const val KEY_VPN_ENABLED = "key_vpn_enabled"

        lateinit var instance: AdShieldApp
            private set

        @Suppress("DEPRECATION")
        fun computeApkBuildStamp(context: Context): String {
            val pInfo = runCatching {
                context.packageManager.getPackageInfo(context.packageName, 0)
            }.getOrNull()
            val pkgCode = if (pInfo == null) {
                BuildConfig.VERSION_CODE.toLong()
            } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                pInfo.longVersionCode
            } else {
                pInfo.versionCode.toLong()
            }
            val lastUpdate = pInfo?.lastUpdateTime ?: 0L
            return "${BuildConfig.VERSION_CODE}:$pkgCode:$lastUpdate:${BuildConfig.VERSION_NAME}"
        }
    }
}

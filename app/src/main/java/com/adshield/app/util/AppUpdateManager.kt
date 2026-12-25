package com.adshield.app.util

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.core.content.FileProvider
import com.adshield.app.R
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.Socket
import java.net.URL
import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.SNIHostName
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory
import kotlin.concurrent.thread

object AppUpdateManager {

    private val RELEASE_REPOS = listOf(
        "Kimmojiraja/ondwave-browser-project",
        "fokk-labs/fokknox"
    )
    private const val DEFAULT_REPO_SLUG = "Kimmojiraja/ondwave-browser-project"

    private data class ReleaseCandidate(
        val versionCode: Int,
        val versionName: String,
        val downloadUrl: String,
        val changelog: String,
        val repoSlug: String,
        val isPrerelease: Boolean = false
    )

    private fun dp(context: Context, value: Int): Int =
        (value * context.resources.displayMetrics.density + 0.5f).toInt()

    private fun buildObsidianDialog(
        activity: Activity,
        title: String,
        subtitle: String? = null,
        badgeText: String? = null,
        bodyText: String? = null,
        customBody: View? = null,
        accentColor: Int = Color.parseColor("#38BDF8"),
        primaryLabel: String? = null,
        onPrimary: (() -> Unit)? = null,
        secondaryLabel: String? = null,
        onSecondary: (() -> Unit)? = null,
        ghostLabel: String? = null,
        onGhost: (() -> Unit)? = null,
        cancelable: Boolean = true,
        autoDismissPrimary: Boolean = true,
        autoDismissSecondary: Boolean = true
    ): AlertDialog {
        val card = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundResource(R.drawable.bg_dialog_obsidian)
            setPadding(dp(activity, 20), dp(activity, 20), dp(activity, 20), dp(activity, 18))
        }

        // Header row: subtle icon badge + title / subtitle
        val headerRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        val iconWrap = LinearLayout(activity).apply {
            gravity = Gravity.CENTER
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.argb(30, Color.red(accentColor), Color.green(accentColor), Color.blue(accentColor)))
                setStroke(dp(activity, 1), Color.argb(85, Color.red(accentColor), Color.green(accentColor), Color.blue(accentColor)))
            }
            layoutParams = LinearLayout.LayoutParams(dp(activity, 40), dp(activity, 40)).apply {
                marginEnd = dp(activity, 12)
            }
        }
        val iconView = ImageView(activity).apply {
            setImageResource(R.drawable.ic_shield_check)
            imageTintList = ColorStateList.valueOf(accentColor)
            layoutParams = LinearLayout.LayoutParams(dp(activity, 20), dp(activity, 20))
        }
        iconWrap.addView(iconView)
        headerRow.addView(iconWrap)

        val titleCol = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        val titleTv = TextView(activity).apply {
            text = title
            setTextColor(Color.parseColor("#F8FAFC"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 16.5f)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            setLineSpacing(0f, 1.15f)
        }
        titleCol.addView(titleTv)

        if (!subtitle.isNullOrBlank()) {
            val subTv = TextView(activity).apply {
                text = subtitle
                setTextColor(Color.parseColor("#94A3B8"))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                setPadding(0, dp(activity, 2), 0, 0)
            }
            titleCol.addView(subTv)
        }
        headerRow.addView(titleCol)
        card.addView(headerRow)

        if (!badgeText.isNullOrBlank()) {
            val badgeTv = TextView(activity).apply {
                text = badgeText
                setTextColor(Color.parseColor("#E2E8F0"))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                background = GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = dp(activity, 999).toFloat()
                    setColor(Color.parseColor("#181C25"))
                    setStroke(dp(activity, 1), Color.parseColor("#2A3242"))
                }
                setPadding(dp(activity, 10), dp(activity, 4), dp(activity, 10), dp(activity, 4))
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = dp(activity, 12) }
            }
            card.addView(badgeTv)
        }

        if (!bodyText.isNullOrBlank()) {
            val scrollBox = ScrollView(activity).apply {
                isVerticalScrollBarEnabled = true
                setBackgroundResource(R.drawable.bg_dialog_changelog)
                setPadding(dp(activity, 14), dp(activity, 12), dp(activity, 14), dp(activity, 12))
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = dp(activity, 14) }
            }
            val bodyTv = TextView(activity).apply {
                text = bodyText
                setTextColor(Color.parseColor("#CBD5E1"))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                setLineSpacing(dp(activity, 2).toFloat(), 1.22f)
            }
            scrollBox.addView(bodyTv)
            card.addView(scrollBox)
            scrollBox.post {
                val maxH = (activity.resources.displayMetrics.heightPixels * 0.34f).toInt()
                if (scrollBox.height > maxH) {
                    scrollBox.layoutParams = (scrollBox.layoutParams as LinearLayout.LayoutParams).apply {
                        height = maxH
                    }
                }
            }
        }

        if (customBody != null) {
            val wrap = LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = dp(activity, 14) }
            }
            wrap.addView(customBody)
            card.addView(wrap)
        }

        val dialog = AlertDialog.Builder(activity)
            .setView(card)
            .setCancelable(cancelable)
            .create()

        if (!primaryLabel.isNullOrBlank() || !secondaryLabel.isNullOrBlank() || !ghostLabel.isNullOrBlank()) {
            val btnRow = LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = dp(activity, 16) }
            }

            if (!primaryLabel.isNullOrBlank()) {
                val primaryBtn = TextView(activity).apply {
                    text = primaryLabel
                    gravity = Gravity.CENTER
                    setTextColor(Color.parseColor("#0B0E14"))
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                    typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
                    setBackgroundResource(R.drawable.bg_btn_primary_pill)
                    isClickable = true
                    isFocusable = true
                    layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        dp(activity, 44)
                    )
                    setOnClickListener {
                        if (autoDismissPrimary && dialog.isShowing) dialog.dismiss()
                        onPrimary?.invoke()
                    }
                }
                btnRow.addView(primaryBtn)
            }

            if (!secondaryLabel.isNullOrBlank() || !ghostLabel.isNullOrBlank()) {
                val subRow = LinearLayout(activity).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT
                    ).apply {
                        topMargin = if (!primaryLabel.isNullOrBlank()) dp(activity, 8) else 0
                    }
                }

                if (!secondaryLabel.isNullOrBlank()) {
                    val secBtn = TextView(activity).apply {
                        text = secondaryLabel
                        gravity = Gravity.CENTER
                        setTextColor(Color.parseColor("#E2E8F0"))
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                        setBackgroundResource(R.drawable.bg_btn_secondary_pill)
                        isClickable = true
                        isFocusable = true
                        layoutParams = LinearLayout.LayoutParams(
                            0,
                            dp(activity, 40),
                            1f
                        ).apply {
                            if (!ghostLabel.isNullOrBlank()) marginEnd = dp(activity, 8)
                        }
                        setOnClickListener {
                            if (autoDismissSecondary && dialog.isShowing) dialog.dismiss()
                            onSecondary?.invoke()
                        }
                    }
                    subRow.addView(secBtn)
                }

                if (!ghostLabel.isNullOrBlank()) {
                    val ghostBtn = TextView(activity).apply {
                        text = ghostLabel
                        gravity = Gravity.CENTER
                        setTextColor(Color.parseColor("#94A3B8"))
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                        setBackgroundResource(R.drawable.bg_btn_secondary_pill)
                        isClickable = true
                        isFocusable = true
                        layoutParams = LinearLayout.LayoutParams(
                            0,
                            dp(activity, 40),
                            1f
                        )
                        setOnClickListener {
                            if (dialog.isShowing) dialog.dismiss()
                            onGhost?.invoke()
                        }
                    }
                    subRow.addView(ghostBtn)
                }

                btnRow.addView(subRow)
            }

            card.addView(btnRow)
        }

        dialog.setOnShowListener {
            dialog.window?.apply {
                setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
                val maxWidth = (activity.resources.displayMetrics.widthPixels * 0.90f).toInt()
                    .coerceAtMost(dp(activity, 420))
                setLayout(maxWidth, WindowManager.LayoutParams.WRAP_CONTENT)
                setDimAmount(0.68f)
            }
        }
        return dialog
    }

    private fun resolveViaDoh(host: String): String? {
        val endpoints = listOf(
            "https://1.1.1.1/dns-query?name=${java.net.URLEncoder.encode(host, "UTF-8")}&type=A",
            "https://8.8.8.8/resolve?name=${java.net.URLEncoder.encode(host, "UTF-8")}&type=A"
        )
        for (ep in endpoints) {
            var c: HttpURLConnection? = null
            try {
                c = (URL(ep).openConnection() as HttpURLConnection).apply {
                    connectTimeout = 4000
                    readTimeout = 4000
                    setRequestProperty("Accept", "application/dns-json")
                }
                if (c.responseCode == 200) {
                    val ans = JSONObject(c.inputStream.bufferedReader().use { it.readText() }).optJSONArray("Answer")
                    if (ans != null) {
                        for (i in 0 until ans.length()) {
                            val item = ans.getJSONObject(i)
                            if (item.optInt("type") == 1) {
                                val ip = item.optString("data", "").trim()
                                if (ip.isNotBlank()) return ip
                            }
                        }
                    }
                }
            } catch (_: Exception) {
            } finally {
                runCatching { c?.disconnect() }
            }
        }
        return null
    }

    private fun openWithDohFallback(urlStr: String, connectTimeoutMs: Int, readTimeoutMs: Int, accept: String? = null): HttpURLConnection {
        try {
            val direct = (URL(urlStr).openConnection() as HttpURLConnection).apply {
                connectTimeout = connectTimeoutMs
                readTimeout = readTimeoutMs
                instanceFollowRedirects = false
                useCaches = false
                setRequestProperty("User-Agent", "ondwave-Browser")
                setRequestProperty("Cache-Control", "no-cache, no-store, max-age=0")
                setRequestProperty("Pragma", "no-cache")
                if (accept != null) setRequestProperty("Accept", accept)
            }
            direct.connect()
            return direct
        } catch (directErr: Exception) {
            val parsed = URL(urlStr)
            if (!parsed.protocol.equals("https", true)) throw directErr
            val ip = resolveViaDoh(parsed.host) ?: throw directErr
            val port = if (parsed.port > 0) parsed.port else 443
            val ipUrl = URL("https", ip, port, parsed.file)
            val baseFactory = SSLSocketFactory.getDefault() as SSLSocketFactory
            val sniFactory = object : SSLSocketFactory() {
                override fun getDefaultCipherSuites() = baseFactory.defaultCipherSuites
                override fun getSupportedCipherSuites() = baseFactory.supportedCipherSuites
                override fun createSocket(s: Socket?, host: String?, p: Int, autoClose: Boolean): Socket {
                    val sock = baseFactory.createSocket(s, parsed.host, p, autoClose) as SSLSocket
                    val params = sock.sslParameters
                    params.serverNames = listOf(SNIHostName(parsed.host))
                    sock.sslParameters = params
                    return sock
                }
                override fun createSocket(h: String?, p: Int) = baseFactory.createSocket(ip, p)
                override fun createSocket(h: String?, p: Int, lh: InetAddress?, lp: Int) = baseFactory.createSocket(ip, p, lh, lp)
                override fun createSocket(h: InetAddress?, p: Int) = baseFactory.createSocket(h, p)
                override fun createSocket(a: InetAddress?, p: Int, la: InetAddress?, lp: Int) = baseFactory.createSocket(a, p, la, lp)
            }
            val conn = (ipUrl.openConnection() as HttpsURLConnection).apply {
                connectTimeout = connectTimeoutMs
                readTimeout = readTimeoutMs
                instanceFollowRedirects = false
                useCaches = false
                sslSocketFactory = sniFactory
                setHostnameVerifier { _, session ->
                    HttpsURLConnection.getDefaultHostnameVerifier().verify(parsed.host, session)
                }
                setRequestProperty("Host", parsed.host)
                setRequestProperty("User-Agent", "ondwave-Browser")
                setRequestProperty("Cache-Control", "no-cache, no-store, max-age=0")
                setRequestProperty("Pragma", "no-cache")
                if (accept != null) setRequestProperty("Accept", accept)
            }
            conn.connect()
            return conn
        }
    }

    private fun parseReleaseObject(
        releaseObj: JSONObject,
        repoSlug: String,
        defaultChangelog: String,
        allowPrerelease: Boolean
    ): ReleaseCandidate? {
        if (releaseObj.optBoolean("draft", false)) return null
        val isPre = releaseObj.optBoolean("prerelease", false)
        if (isPre && !allowPrerelease) return null
        val bodyRaw = releaseObj.optString("body", "").trim()
        val bodyJson = runCatching { JSONObject(bodyRaw) }.getOrNull()
        val tagName = releaseObj.optString("tag_name", "")
        val tagVersionCode = parseVersionCodeFromTag(tagName)
        val parsedCode = bodyJson?.optInt("versionCode", 0)?.takeIf { it > 0 }
            ?: tagVersionCode
        if (parsedCode <= 0) return null
        val parsedName = bodyJson?.optString("versionName", "")?.takeIf { it.isNotBlank() }
            ?: tagName.removePrefix("v")
        val parsedLog = bodyJson?.optString("changelog", "")?.takeIf { it.isNotBlank() }
            ?: bodyRaw.ifBlank { defaultChangelog }
        var apkAssetUrl = bodyJson?.optString("downloadUrl", "")?.takeIf { it.startsWith("https://") } ?: ""
        val assets = releaseObj.optJSONArray("assets")
        if (assets != null && assets.length() > 0) {
            for (i in 0 until assets.length()) {
                val asset = assets.getJSONObject(i)
                val name = asset.optString("name", "")
                if (name.endsWith(".apk", ignoreCase = true)) {
                    val url = asset.optString("browser_download_url", "")
                    if (url.startsWith("https://")) {
                        apkAssetUrl = url
                        break
                    }
                }
            }
        }
        return ReleaseCandidate(parsedCode, parsedName, apkAssetUrl, parsedLog, repoSlug, isPre)
    }

    fun checkForUpdates(activity: Activity, manualCheck: Boolean = false) {
        if (!com.adshield.app.BuildConfig.ENABLE_IN_APP_UPDATER) {
            if (manualCheck) {
                activity.runOnUiThread {
                    Toast.makeText(activity, "Updates are managed via Google Play", Toast.LENGTH_SHORT).show()
                }
            }
            return
        }
        val currentCode = getCurrentVersionCode(activity)
        val currentName = getCurrentVersionName(activity)

        thread {
            val defaultLog = "Performance improvements, shield refinements, and bug fixes."
            var metadataLoaded = false
            var bestStable: ReleaseCandidate? = null
            var bestAny: ReleaseCandidate? = null

            fun considerCandidate(candidate: ReleaseCandidate?) {
                if (candidate == null) return
                metadataLoaded = true
                if (candidate.downloadUrl.isNotBlank()) {
                    if (!candidate.isPrerelease) {
                        val cur = bestStable
                        if (cur == null || candidate.versionCode > cur.versionCode) {
                            bestStable = candidate
                        }
                    }
                    val curAny = bestAny
                    if (curAny == null ||
                        candidate.versionCode > curAny.versionCode ||
                        (candidate.versionCode == curAny.versionCode && curAny.isPrerelease && !candidate.isPrerelease)
                    ) {
                        bestAny = candidate
                    }
                } else if (bestAny == null) {
                    bestAny = candidate
                }
            }

            for (repoSlug in RELEASE_REPOS) {
                // 1. /releases/latest (designated stable release)
                try {
                    val conn = openWithDohFallback(
                        "https://api.github.com/repos/$repoSlug/releases/latest",
                        5000,
                        5000,
                        accept = "application/vnd.github+json"
                    )
                    try {
                        if (conn.responseCode == 200) {
                            val text = conn.inputStream.bufferedReader().use { it.readText() }
                            considerCandidate(parseReleaseObject(JSONObject(text), repoSlug, defaultLog, allowPrerelease = false))
                        }
                    } finally {
                        conn.disconnect()
                    }
                } catch (_: Exception) {}

                // 2. /releases?per_page=10 (catches higher versionCode or branch pre-release APKs)
                try {
                    val conn = openWithDohFallback(
                        "https://api.github.com/repos/$repoSlug/releases?per_page=10",
                        5000,
                        5000,
                        accept = "application/vnd.github+json"
                    )
                    try {
                        if (conn.responseCode == 200) {
                            val text = conn.inputStream.bufferedReader().use { it.readText() }
                            val arr = JSONArray(text)
                            for (i in 0 until arr.length()) {
                                considerCandidate(parseReleaseObject(arr.getJSONObject(i), repoSlug, defaultLog, allowPrerelease = manualCheck))
                            }
                        }
                    } finally {
                        conn.disconnect()
                    }
                } catch (_: Exception) {}

                // 3. Raw version.json fallback on main
                try {
                    val rawUrl = "https://raw.githubusercontent.com/$repoSlug/main/version.json?t=${System.currentTimeMillis()}"
                    val conn = openWithDohFallback(rawUrl, 5000, 5000)
                    try {
                        if (conn.responseCode == HttpURLConnection.HTTP_OK) {
                            val json = JSONObject(conn.inputStream.bufferedReader().use { it.readText() })
                            val rawCode = json.optInt("versionCode", 0)
                            val rawApk = json.optString("downloadUrl", "").trim()
                            if (rawCode > 0 && rawApk.startsWith("https://")) {
                                considerCandidate(
                                    ReleaseCandidate(
                                        versionCode = rawCode,
                                        versionName = json.optString("versionName", currentName),
                                        downloadUrl = rawApk,
                                        changelog = json.optString("changelog", defaultLog),
                                        repoSlug = repoSlug,
                                        isPrerelease = false
                                    )
                                )
                            }
                        }
                    } finally {
                        conn.disconnect()
                    }
                } catch (_: Exception) {}
            }

            val chosen = if (manualCheck) {
                if (bestAny != null && bestAny!!.downloadUrl.isNotBlank()) bestAny else bestStable ?: bestAny
            } else {
                bestStable
            }

            val latestCode = chosen?.versionCode ?: currentCode
            val latestName = chosen?.versionName ?: currentName
            val downloadUrl = chosen?.downloadUrl.orEmpty()
            val changelog = chosen?.changelog ?: defaultLog
            val repoSlug = chosen?.repoSlug ?: DEFAULT_REPO_SLUG
            val isPre = chosen?.isPrerelease == true

            activity.runOnUiThread {
                if (activity.isFinishing || activity.isDestroyed) return@runOnUiThread
                if (latestCode > currentCode && downloadUrl.isNotBlank()) {
                    val prefs = activity.getSharedPreferences("fokk_update_prefs", Context.MODE_PRIVATE)
                    val lastPrompt = prefs.getLong("last_prompt_time", 0L)
                    val lastPromptedCode = prefs.getInt("last_prompted_version", 0)
                    val isNewerThanLastPrompt = latestCode > lastPromptedCode
                    val isCoolingDown = !manualCheck && !isNewerThanLastPrompt && (System.currentTimeMillis() - lastPrompt < 12 * 60 * 60 * 1000L)
                    if (!isCoolingDown) {
                        prefs.edit()
                            .putLong("last_prompt_time", System.currentTimeMillis())
                            .putInt("last_prompted_version", latestCode)
                            .apply()
                        showUpdateDialog(activity, latestName, changelog, downloadUrl, latestCode, currentName, currentCode, repoSlug, isPre)
                    }
                } else if (manualCheck) {
                    if (downloadUrl.isNotBlank()) {
                        val statusTitle = if (latestCode == currentCode) "You're Up to Date" else "Installed Build Is Newer"
                        val tagLabel = if (isPre) "Pre-release • v$latestName (code $latestCode)" else "Latest • v$latestName (code $latestCode)"
                        buildObsidianDialog(
                            activity = activity,
                            title = statusTitle,
                            subtitle = "Installed: v$currentName (code $currentCode)",
                            badgeText = tagLabel,
                            bodyText = changelog,
                            accentColor = Color.parseColor("#38BDF8"),
                            primaryLabel = "Update / Reinstall Build",
                            onPrimary = {
                                checkInstallPermissionAndDownload(activity, downloadUrl, latestName, latestCode, repoSlug)
                            },
                            secondaryLabel = "Web Releases",
                            onSecondary = { openReleasesPage(activity, repoSlug) },
                            ghostLabel = "Close"
                        ).show()
                    } else if (metadataLoaded) {
                        buildObsidianDialog(
                            activity = activity,
                            title = "No Direct APK Attached",
                            subtitle = "Installed: v$currentName (code $currentCode)",
                            badgeText = "Release v$latestName (code $latestCode)",
                            bodyText = "A release entry was found, but no direct APK asset is attached yet.\n\nTry checking again in a minute or open Web Releases to inspect builds.",
                            accentColor = Color.parseColor("#94A3B8"),
                            primaryLabel = "Check Again",
                            onPrimary = { checkForUpdates(activity, manualCheck = true) },
                            secondaryLabel = "Web Releases",
                            onSecondary = { openReleasesPage(activity, repoSlug) },
                            ghostLabel = "Close"
                        ).show()
                    } else {
                        Toast.makeText(activity, "Could not check for updates. Check your connection and try again.", Toast.LENGTH_LONG).show()
                    }
                }
            }
        }
    }

    fun openReleasesPage(activity: Activity, repoSlug: String = DEFAULT_REPO_SLUG) {
        try {
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse("https://github.com/$repoSlug/releases")).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            activity.startActivity(intent)
        } catch (_: Exception) {
            Toast.makeText(activity, "Could not open browser for releases", Toast.LENGTH_SHORT).show()
        }
    }

    private fun showUpdateDialog(
        activity: Activity,
        newVersion: String,
        notes: String,
        downloadUrl: String,
        expectedVersionCode: Int,
        currentName: String,
        currentCode: Int,
        repoSlug: String,
        isPrerelease: Boolean
    ) {
        if (activity.isFinishing || activity.isDestroyed) return
        val badge = if (isPrerelease) {
            "Pre-release  v$newVersion  •  code $expectedVersionCode"
        } else {
            "v$currentName  →  v$newVersion  •  code $expectedVersionCode"
        }
        buildObsidianDialog(
            activity = activity,
            title = "Update Available",
            subtitle = "ondwave v$newVersion is ready to install",
            badgeText = badge,
            bodyText = notes,
            accentColor = Color.parseColor("#38BDF8"),
            primaryLabel = "Update Now",
            onPrimary = {
                checkInstallPermissionAndDownload(activity, downloadUrl, newVersion, expectedVersionCode, repoSlug)
            },
            secondaryLabel = "Web Releases",
            onSecondary = { openReleasesPage(activity, repoSlug) },
            ghostLabel = "Later"
        ).show()
    }

    private fun checkInstallPermissionAndDownload(
        activity: Activity,
        downloadUrl: String,
        newVersion: String,
        expectedVersionCode: Int,
        repoSlug: String
    ) {
        if (activity.isFinishing || activity.isDestroyed) return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            if (!activity.packageManager.canRequestPackageInstalls()) {
                buildObsidianDialog(
                    activity = activity,
                    title = "Allow App Installation",
                    subtitle = "One-time Android permission",
                    bodyText = "To install direct updates inside ondwave, allow \"Install unknown apps\" for this browser in Android Settings, then tap Update Now again.",
                    accentColor = Color.parseColor("#38BDF8"),
                    primaryLabel = "Open Settings",
                    onPrimary = {
                        try {
                            val intent = Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES).apply {
                                data = Uri.parse("package:${activity.packageName}")
                                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                            }
                            activity.startActivity(intent)
                        } catch (_: Exception) {
                            try {
                                activity.startActivity(Intent(Settings.ACTION_SECURITY_SETTINGS).apply {
                                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                })
                            } catch (_: Exception) {
                                openReleasesPage(activity, repoSlug)
                            }
                        }
                    },
                    secondaryLabel = "Web Releases",
                    onSecondary = { openReleasesPage(activity, repoSlug) },
                    ghostLabel = "Cancel"
                ).show()
                return
            }
        }
        startApkDownload(activity, downloadUrl, newVersion, expectedVersionCode, repoSlug)
    }

    fun clearStaleUpdateApks(context: Context) {
        listOfNotNull(context.externalCacheDir, context.cacheDir).forEach { root ->
            val dir = File(root, "updates")
            if (dir.isDirectory) {
                dir.listFiles()?.forEach { file ->
                    if (file.isFile && file.name.endsWith(".apk", ignoreCase = true)) {
                        runCatching { file.delete() }
                    }
                }
            }
        }
    }

    private fun startApkDownload(
        activity: Activity,
        downloadUrl: String,
        newVersion: String,
        expectedVersionCode: Int,
        repoSlug: String
    ) {
        if (activity.isFinishing || activity.isDestroyed) return
        val uri = Uri.parse(downloadUrl)
        if (uri.scheme != "https") {
            Toast.makeText(activity, "Update download must use HTTPS", Toast.LENGTH_LONG).show()
            openReleasesPage(activity, repoSlug)
            return
        }

        val statusLabel = TextView(activity).apply {
            text = "Connecting to update server..."
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            setTextColor(Color.parseColor("#CBD5E1"))
        }

        val progressBar = ProgressBar(activity, null, android.R.attr.progressBarStyleHorizontal).apply {
            isIndeterminate = false
            max = 100
            progress = 0
            progressTintList = ColorStateList.valueOf(Color.parseColor("#38BDF8"))
            progressBackgroundTintList = ColorStateList.valueOf(Color.parseColor("#1E2430"))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(activity, 8)
            ).apply { topMargin = dp(activity, 12) }
        }

        val progressBody = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundResource(R.drawable.bg_dialog_changelog)
            setPadding(dp(activity, 14), dp(activity, 14), dp(activity, 14), dp(activity, 14))
            addView(statusLabel)
            addView(progressBar)
        }

        var isCancelled = false
        val downloadDialog = buildObsidianDialog(
            activity = activity,
            title = "Downloading Update",
            subtitle = "ondwave v$newVersion",
            customBody = progressBody,
            accentColor = Color.parseColor("#38BDF8"),
            ghostLabel = "Cancel",
            onGhost = { isCancelled = true },
            cancelable = false
        )
        downloadDialog.show()

        thread {
            try {
                var currentUrl = downloadUrl
                var conn: HttpURLConnection
                var redirectCount = 0
                while (true) {
                    if (isCancelled) return@thread
                    conn = openWithDohFallback(currentUrl, 15000, 30000)
                    val code = conn.responseCode
                    if ((code == HttpURLConnection.HTTP_MOVED_TEMP || code == HttpURLConnection.HTTP_MOVED_PERM || code == 307 || code == 308) && redirectCount < 5) {
                        val newLocation = conn.getHeaderField("Location")
                        conn.disconnect()
                        if (!newLocation.isNullOrBlank()) {
                            currentUrl = URL(URL(currentUrl), newLocation).toString()
                            redirectCount++
                            continue
                        }
                    }
                    break
                }

                if (isCancelled) return@thread
                if (conn.responseCode !in 200..299) {
                    throw IllegalStateException("Update server returned HTTP ${conn.responseCode}")
                }
                val contentType = conn.contentType.orEmpty().lowercase()
                if (contentType.contains("text/html") || contentType.contains("application/json")) {
                    throw IllegalStateException("Update server did not return an APK package")
                }

                val fileLength = conn.contentLength
                clearStaleUpdateApks(activity)
                val updateDirectory = File(activity.externalCacheDir ?: activity.cacheDir, "updates")
                if (!updateDirectory.isDirectory && !updateDirectory.mkdirs()) {
                    throw IllegalStateException("Could not create update cache directory")
                }
                val safeVer = newVersion.replace(Regex("[^A-Za-z0-9._-]"), "_")
                val apkFile = File(updateDirectory, "ondwave_v${safeVer}_${System.currentTimeMillis()}.apk")
                if (apkFile.exists()) apkFile.delete()

                conn.inputStream.use { input ->
                    FileOutputStream(apkFile).use { output ->
                        val data = ByteArray(8192)
                        var total: Long = 0
                        var count: Int
                        var lastUiPct = -1

                        while (input.read(data).also { count = it } != -1) {
                            if (isCancelled) {
                                if (apkFile.exists()) apkFile.delete()
                                return@thread
                            }
                            total += count.toLong()
                            if (fileLength > 0) {
                                val progress = (total * 100 / fileLength).toInt().coerceIn(0, 100)
                                if (progress != lastUiPct) {
                                    lastUiPct = progress
                                    activity.runOnUiThread {
                                        if (!activity.isFinishing && !activity.isDestroyed && downloadDialog.isShowing) {
                                            progressBar.progress = progress
                                            val mbDone = String.format("%.1f", total / (1024f * 1024f))
                                            val mbTotal = String.format("%.1f", fileLength / (1024f * 1024f))
                                            statusLabel.text = "Downloaded $progress% ($mbDone MB / $mbTotal MB)"
                                        }
                                    }
                                }
                            }
                            output.write(data, 0, count)
                        }
                        output.flush()
                    }
                }

                if (apkFile.length() < 32 * 1024) {
                    apkFile.delete()
                    throw IllegalStateException("Downloaded update package is incomplete")
                }
                val isZipApk = runCatching {
                    java.io.RandomAccessFile(apkFile, "r").use { raf ->
                        raf.readByte() == 0x50.toByte() && raf.readByte() == 0x4B.toByte()
                    }
                }.getOrDefault(false)
                if (!isZipApk) {
                    apkFile.delete()
                    throw IllegalStateException("Downloaded file is not a valid APK archive")
                }

                validateDownloadedApk(activity, apkFile, expectedVersionCode)

                activity.runOnUiThread {
                    if (!activity.isFinishing && !activity.isDestroyed) {
                        if (downloadDialog.isShowing) downloadDialog.dismiss()
                        promptInstallApk(activity, apkFile, repoSlug)
                    }
                }
            } catch (e: Exception) {
                activity.runOnUiThread {
                    if (!activity.isFinishing && !activity.isDestroyed) {
                        if (downloadDialog.isShowing) downloadDialog.dismiss()
                        buildObsidianDialog(
                            activity = activity,
                            title = "Update Download Failed",
                            subtitle = "Direct download interrupted",
                            bodyText = "Could not download the update package: ${e.message ?: "Unknown error"}.\n\nYou can retry or open Web Releases to download manually.",
                            accentColor = Color.parseColor("#F59E0B"),
                            primaryLabel = "Retry Download",
                            onPrimary = { startApkDownload(activity, downloadUrl, newVersion, expectedVersionCode, repoSlug) },
                            secondaryLabel = "Web Releases",
                            onSecondary = { openReleasesPage(activity, repoSlug) },
                            ghostLabel = "Close"
                        ).show()
                    }
                }
            }
        }
    }

    @Suppress("DEPRECATION")
    private fun validateDownloadedApk(context: Context, apkFile: File, expectedVersionCode: Int) {
        val pm = context.packageManager
        val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            android.content.pm.PackageManager.GET_SIGNING_CERTIFICATES
        } else {
            android.content.pm.PackageManager.GET_SIGNATURES
        }
        val archiveInfo = pm.getPackageArchiveInfo(apkFile.absolutePath, flags)
            ?: run {
                apkFile.delete()
                throw IllegalStateException("Downloaded APK package is corrupted or invalid")
            }
        if (archiveInfo.packageName != context.packageName) {
            apkFile.delete()
            throw IllegalStateException("Package ID mismatch (${archiveInfo.packageName})")
        }
        val archiveCode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            archiveInfo.longVersionCode.toInt()
        } else {
            archiveInfo.versionCode
        }
        val currentCode = getCurrentVersionCode(context)
        if (archiveCode < currentCode) {
            apkFile.delete()
            throw IllegalStateException("Downloaded build (code $archiveCode) is older than installed app (code $currentCode)")
        }
        if (expectedVersionCode > currentCode && archiveCode < expectedVersionCode) {
            apkFile.delete()
            throw IllegalStateException("Update server returned stale build (code $archiveCode, expected $expectedVersionCode)")
        }
        val installedInfo = runCatching { pm.getPackageInfo(context.packageName, flags) }.getOrNull()
        if (installedInfo != null) {
            val installedSigs = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                installedInfo.signingInfo?.apkContentsSigners?.map { it.toCharsString() }?.toSet().orEmpty()
            } else {
                installedInfo.signatures?.map { it.toCharsString() }?.toSet().orEmpty()
            }
            val archiveSigs = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                archiveInfo.signingInfo?.apkContentsSigners?.map { it.toCharsString() }?.toSet().orEmpty()
            } else {
                archiveInfo.signatures?.map { it.toCharsString() }?.toSet().orEmpty()
            }
            if (installedSigs.isNotEmpty() && archiveSigs.isNotEmpty() && installedSigs.intersect(archiveSigs).isEmpty()) {
                apkFile.delete()
                throw IllegalStateException("Signing key mismatch with installed app. Uninstall once and install the latest build from Web Releases.")
            }
        }
    }

    private fun promptInstallApk(activity: Activity, apkFile: File, repoSlug: String) {
        try {
            val uri: Uri = FileProvider.getUriForFile(
                activity,
                "${activity.packageName}.provider",
                apkFile
            )

            val intent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, "application/vnd.android.package-archive")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                putExtra(Intent.EXTRA_NOT_UNKNOWN_SOURCE, true)
            }

            val resolveInfos = activity.packageManager.queryIntentActivities(intent, 0)
            for (resolveInfo in resolveInfos) {
                val pkg = resolveInfo.activityInfo.packageName
                activity.grantUriPermission(pkg, uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }

            activity.startActivity(intent)
        } catch (e: Exception) {
            buildObsidianDialog(
                activity = activity,
                title = "Installer Launch Error",
                subtitle = "Could not open Android installer",
                bodyText = "${e.message ?: "Unknown error"}\n\nYou can download the latest APK directly from Web Releases.",
                accentColor = Color.parseColor("#F59E0B"),
                primaryLabel = "Open Web Releases",
                onPrimary = { openReleasesPage(activity, repoSlug) },
                ghostLabel = "Close"
            ).show()
        }
    }

    fun getCurrentVersionCode(context: Context): Int {
        return try {
            val pInfo = context.packageManager.getPackageInfo(context.packageName, 0)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                pInfo.longVersionCode.toInt()
            } else {
                @Suppress("DEPRECATION")
                pInfo.versionCode
            }
        } catch (_: Exception) {
            1
        }
    }

    fun getCurrentVersionName(context: Context): String {
        return try {
            context.packageManager.getPackageInfo(context.packageName, 0).versionName ?: "1.0.0"
        } catch (_: Exception) {
            "1.0.0"
        }
    }

    private fun parseVersionCodeFromTag(tag: String): Int {
        return try {
            val clean = tag.removePrefix("v").trim()
            val parts = clean.split(".")
            if (parts.size >= 2) {
                val major = parts[0].toIntOrNull() ?: 0
                val minor = parts[1].toIntOrNull() ?: 0
                val patch = if (parts.size >= 3) parts[2].toIntOrNull() ?: 0 else 0
                major * 100 + minor * 10 + patch
            } else 0
        } catch (_: Exception) { 0 }
    }
}

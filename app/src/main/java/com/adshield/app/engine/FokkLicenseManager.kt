package com.adshield.app.engine

import android.annotation.SuppressLint
import android.content.Context
import android.provider.Settings
import com.adshield.app.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.nio.charset.StandardCharsets
import java.security.MessageDigest

/**
 * Manages ondwave Pro license keys, 2-device binding, and automatic expiration.
 * Works with the Cloudflare Worker `/license/` endpoints.
 */
object FokkLicenseManager {

    /**
     * Beta build: Pro is open for testers. The Pro switch on the Pro page turns Pro on and off
     * without a key. Flip to `true` when exiting Beta and deploying the Cloudflare Worker
     * `FOKK_LICENSES` KV.
     */
    const val REQUIRE_PAID_PRO_LICENSE = false

    private const val PREFS_LICENSE = "fokk_pro_license_prefs"
    private const val KEY_LICENSE = "license_key"
    private const val KEY_PLAN = "plan"
    private const val KEY_EXPIRES_AT = "expires_at"
    private const val KEY_ACTIVE = "is_active"
    private const val KEY_ACTIVE_DEVICES = "active_devices"
    private const val KEY_MAX_DEVICES = "max_devices"
    private const val KEY_LAST_VERIFIED_AT = "last_verified_at"
    private const val KEY_DEVICE_HASH = "device_hash"
    private const val VERIFY_INTERVAL_MS = 24L * 60 * 60 * 1000L

    data class LicenseStatus(
        val active: Boolean,
        val licenseKey: String,
        val plan: String,
        val expiresAt: Long,
        val activeDevices: Int,
        val maxDevices: Int,
        val message: String = ""
    )

    fun isProEnabled(context: Context): Boolean {
        val vpnPrefs = context.getSharedPreferences("fokk_vpn_prefs", Context.MODE_PRIVATE)
        if (!REQUIRE_PAID_PRO_LICENSE) {
            return vpnPrefs.getBoolean("pro_mode_enabled", true)
        }
        val prefs = context.getSharedPreferences(PREFS_LICENSE, Context.MODE_PRIVATE)
        val active = prefs.getBoolean(KEY_ACTIVE, false)
        val expiresAt = prefs.getLong(KEY_EXPIRES_AT, 0L)
        if (!active || expiresAt <= System.currentTimeMillis()) {
            if (active) {
                prefs.edit().putBoolean(KEY_ACTIVE, false).apply()
            }
            return false
        }
        return vpnPrefs.getBoolean("pro_mode_enabled", true)
    }

    fun getStatus(context: Context): LicenseStatus {
        val prefs = context.getSharedPreferences(PREFS_LICENSE, Context.MODE_PRIVATE)
        val key = prefs.getString(KEY_LICENSE, "").orEmpty()
        val expiresAt = prefs.getLong(KEY_EXPIRES_AT, 0L)
        val active = isProEnabled(context)
        return LicenseStatus(
            active = active,
            licenseKey = key,
            plan = prefs.getString(KEY_PLAN, "free").orEmpty(),
            expiresAt = expiresAt,
            activeDevices = prefs.getInt(KEY_ACTIVE_DEVICES, 0),
            maxDevices = prefs.getInt(KEY_MAX_DEVICES, 2)
        )
    }

    @SuppressLint("HardwareIds")
    fun getDeviceHash(context: Context): String {
        val prefs = context.getSharedPreferences(PREFS_LICENSE, Context.MODE_PRIVATE)
        val cached = prefs.getString(KEY_DEVICE_HASH, "").orEmpty()
        if (cached.isNotBlank()) return cached
        val androidId = runCatching {
            Settings.Secure.getString(context.contentResolver, Settings.Secure.ANDROID_ID)
        }.getOrNull().orEmpty().ifBlank { java.util.UUID.randomUUID().toString() }
        val digest = MessageDigest.getInstance("SHA-256")
            .digest("fokk-device:$androidId".toByteArray(StandardCharsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
            .take(24)
        prefs.edit().putString(KEY_DEVICE_HASH, digest).apply()
        return digest
    }

    private fun resolveLicenseBaseUrl(): String {
        return BuildConfig.FOKK_AI_RELAY_URL.trim().trimEnd('/')
    }

    suspend fun activateKey(context: Context, rawKey: String): LicenseStatus = withContext(Dispatchers.IO) {
        val cleanKey = rawKey.trim().uppercase()
        if (cleanKey.length < 8) {
            return@withContext LicenseStatus(false, cleanKey, "free", 0L, 0, 2, "Enter a valid FOKK-PRO license key.")
        }
        val baseUrl = resolveLicenseBaseUrl()
        if (baseUrl.isBlank()) {
            return@withContext LicenseStatus(false, cleanKey, "free", 0L, 0, 2, "License server URL is not configured yet.")
        }
        val deviceId = getDeviceHash(context)
        val res = postJson("$baseUrl/license/activate", JSONObject().apply {
            put("licenseKey", cleanKey)
            put("deviceId", deviceId)
        })
        if (res.optBoolean("active", false)) {
            val expiresAt = res.optLong("expiresAt", 0L)
            val plan = res.optString("plan", "monthly")
            val activeDevices = res.optInt("activeDevices", 1)
            val maxDevices = res.optInt("maxDevices", 2)
            saveLicenseState(context, cleanKey, true, plan, expiresAt, activeDevices, maxDevices)
            return@withContext LicenseStatus(true, cleanKey, plan, expiresAt, activeDevices, maxDevices, "Pro activated ($activeDevices/$maxDevices devices)")
        }
        val err = res.optString("error", "Could not activate license key.")
        LicenseStatus(false, cleanKey, "free", 0L, 0, 2, err)
    }

    suspend fun deactivateCurrentDevice(context: Context): LicenseStatus = withContext(Dispatchers.IO) {
        val prefs = context.getSharedPreferences(PREFS_LICENSE, Context.MODE_PRIVATE)
        val key = prefs.getString(KEY_LICENSE, "").orEmpty()
        val baseUrl = resolveLicenseBaseUrl()
        if (key.isNotBlank() && baseUrl.isNotBlank()) {
            runCatching {
                postJson("$baseUrl/license/deactivate", JSONObject().apply {
                    put("licenseKey", key)
                    put("deviceId", getDeviceHash(context))
                })
            }
        }
        saveLicenseState(context, "", false, "free", 0L, 0, 2)
        LicenseStatus(false, "", "free", 0L, 0, 2, "Device deactivated.")
    }

    suspend fun verifyIfDue(context: Context) = withContext(Dispatchers.IO) {
        if (!REQUIRE_PAID_PRO_LICENSE) return@withContext
        val prefs = context.getSharedPreferences(PREFS_LICENSE, Context.MODE_PRIVATE)
        val key = prefs.getString(KEY_LICENSE, "").orEmpty()
        val active = prefs.getBoolean(KEY_ACTIVE, false)
        if (!active || key.isBlank()) return@withContext
        val lastVerified = prefs.getLong(KEY_LAST_VERIFIED_AT, 0L)
        if (System.currentTimeMillis() - lastVerified < VERIFY_INTERVAL_MS) return@withContext
        val baseUrl = resolveLicenseBaseUrl()
        if (baseUrl.isBlank()) return@withContext

        val res = postJson("$baseUrl/license/verify", JSONObject().apply {
            put("licenseKey", key)
            put("deviceId", getDeviceHash(context))
        })
        if (res.has("active")) {
            val stillActive = res.optBoolean("active", false)
            if (stillActive) {
                saveLicenseState(
                    context = context,
                    key = key,
                    active = true,
                    plan = res.optString("plan", "monthly"),
                    expiresAt = res.optLong("expiresAt", prefs.getLong(KEY_EXPIRES_AT, 0L)),
                    activeDevices = res.optInt("activeDevices", 1),
                    maxDevices = res.optInt("maxDevices", 2)
                )
            } else {
                saveLicenseState(context, key, false, "free", 0L, 0, 2)
            }
        }
    }

    private fun saveLicenseState(
        context: Context,
        key: String,
        active: Boolean,
        plan: String,
        expiresAt: Long,
        activeDevices: Int,
        maxDevices: Int
    ) {
        context.getSharedPreferences(PREFS_LICENSE, Context.MODE_PRIVATE).edit()
            .putString(KEY_LICENSE, key)
            .putBoolean(KEY_ACTIVE, active)
            .putString(KEY_PLAN, plan)
            .putLong(KEY_EXPIRES_AT, expiresAt)
            .putInt(KEY_ACTIVE_DEVICES, activeDevices)
            .putInt(KEY_MAX_DEVICES, maxDevices)
            .putLong(KEY_LAST_VERIFIED_AT, System.currentTimeMillis())
            .apply()
        context.getSharedPreferences("fokk_vpn_prefs", Context.MODE_PRIVATE).edit()
            .putBoolean("pro_mode_enabled", active)
            .apply()
        VpnEngine.syncProEngines(context)
    }

    private fun postJson(urlStr: String, body: JSONObject): JSONObject {
        return runCatching {
            val bytes = body.toString().toByteArray(StandardCharsets.UTF_8)
            val conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                setRequestProperty("Content-Type", "application/json")
                setFixedLengthStreamingMode(bytes.size)
                connectTimeout = 5000
                readTimeout = 5000
                doOutput = true
            }
            conn.outputStream.use { it.write(bytes) }
            val stream = if (conn.responseCode in 200..299) conn.inputStream else conn.errorStream
            val text = stream?.bufferedReader(StandardCharsets.UTF_8)?.use { it.readText() }.orEmpty()
            conn.disconnect()
            if (text.isNotBlank()) JSONObject(text) else JSONObject()
        }.getOrElse {
            JSONObject().put("error", "Network error: ${it.message ?: "unavailable"}")
        }
    }
}

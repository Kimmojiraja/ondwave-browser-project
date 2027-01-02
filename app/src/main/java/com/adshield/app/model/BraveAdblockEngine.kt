package com.adshield.app.model

import android.content.Context
import android.net.Uri
import android.util.Log
import com.adshield.app.AdShieldApp
import org.mlm.adblock.AdblockEngine
import org.mlm.adblock.BlockDecision
import org.mlm.adblock.CosmeticResources
import org.mlm.adblock.RequestTypeMapper
import java.io.BufferedReader
import java.io.File
import java.io.InputStreamReader
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * High-performance Content Blocking Engine powered by Brave's native `adblock-rust`.
 *
 * Provides:
 * - Sub-millisecond C-FFI network request interception with trie matching
 * - uBlock Origin & EasyList ABP rule compatibility ($third-party, $redirect, $removeparam)
 * - Automatic scriptlet injection (+js) and cosmetic CSS element hiding per page
 * - Cold-start binary serialization caching (<20ms startup)
 * - Hot reload from auto-updated filter lists (FilterListUpdater) without restarting the app
 * - Safe fallback to legacy domain blocklist if native libraries cannot be loaded
 */
class BraveAdblockEngine(private val context: Context) {

    private val engineLock = Any()
    @Volatile
    private var engine: AdblockEngine? = null
    private val isReady = AtomicBoolean(false)
    private val isFailed = AtomicBoolean(false)
    private val initializationComplete = CountDownLatch(1)

    @Volatile
    var ruleCount: Int = 0
        private set

    @Volatile
    var rulesRevision: Int = 0
        private set

    fun initialize() {
        if (isReady.get() || isFailed.get()) return

        synchronized(this) {
            if (isReady.get() || isFailed.get()) return

            try {
                val startTime = System.currentTimeMillis()
                val instance = buildEngine()
                synchronized(engineLock) {
                    engine = instance
                }
                isReady.set(true)
                val duration = System.currentTimeMillis() - startTime
                Log.i(TAG, "Brave adblock-rust engine successfully initialized in ${duration}ms")
            } catch (t: Throwable) {
                Log.e(TAG, "Failed to initialize native Brave adblock-rust engine; falling back to legacy", t)
                isFailed.set(true)
                engine = null
            } finally {
                initializationComplete.countDown()
            }
        }
    }

    /**
     * Rebuilds the engine from the latest rules file (after a filter list update) and swaps it
     * in. Safe to call while requests are being checked; the old engine closes under the lock.
     */
    fun reloadFromDisk() {
        synchronized(this) {
            try {
                val startTime = System.currentTimeMillis()
                val fresh = buildEngine(forceRecompile = true)
                val previous = synchronized(engineLock) {
                    val old = engine
                    engine = fresh
                    old
                }
                isReady.set(true)
                isFailed.set(false)
                rulesRevision++
                runCatching { previous?.close() }
                Log.i(TAG, "Brave adblock-rust engine reloaded in ${System.currentTimeMillis() - startTime}ms (rules=$ruleCount)")
            } catch (t: Throwable) {
                Log.w(TAG, "Brave engine reload failed; keeping previous rules", t)
            }
        }
    }

    private fun cleanLegacyCaches() {
        runCatching {
            File(context.cacheDir, "adblock_rust_v1.bin").takeIf { it.exists() }?.delete()
            File(context.cacheDir, "adblock_rust_v2_easylist.bin").takeIf { it.exists() }?.delete()
            context.cacheDir.listFiles()?.forEach { f ->
                if (f.name.startsWith("adblock_rust_v5_")) f.delete()
            }
        }
    }

    private fun buildEngine(forceRecompile: Boolean = false): AdblockEngine {
        cleanLegacyCaches()
        val instance = AdblockEngine.create()

        val processTag = runCatching { AdShieldApp.instance.currentProcessTag() }.getOrDefault("main")
        val cacheFile = File(context.cacheDir, "${CACHE_FILE_PREFIX}_${processTag}.bin")
        val stampFile = File(context.cacheDir, "${CACHE_FILE_PREFIX}_${processTag}.stamp")
        val sharedCacheFile = File(context.cacheDir, "${CACHE_FILE_PREFIX}_shared.bin")
        val sharedStampFile = File(context.cacheDir, "${CACHE_FILE_PREFIX}_shared.stamp")
        val mainFallbackCache = File(context.cacheDir, "${CACHE_FILE_PREFIX}_main.bin")
        val mainFallbackStamp = File(context.cacheDir, "${CACHE_FILE_PREFIX}_main.stamp")
        val updatedFile = FilterListUpdater.rulesFile(context)
        val updatedStamp = if (updatedFile.isFile && updatedFile.length() > 1_000_000L) {
            "${updatedFile.lastModified()}:${updatedFile.length()}"
        } else "bundled"
        val currentStamp = AdShieldApp.computeApkBuildStamp(context) + "|" + updatedStamp
        fun stampMatches(f: File): Boolean =
            f.isFile && runCatching { f.readText().trim() == currentStamp }.getOrDefault(false)

        // Reuse the shared (or already-compiled main-process) binary cache across BOTH the main and
        // :private_browser processes so Incognito starts with all ~140k rules in <20ms instead of
        // recompiling from scratch and timing out (which let every adult/VAST ad slip through!).
        val cacheSources = listOf(
            sharedCacheFile to sharedStampFile,
            cacheFile to stampFile,
            mainFallbackCache to mainFallbackStamp
        )
        var loadedFromCache = false
        if (!forceRecompile) {
            for ((srcBin, srcStamp) in cacheSources) {
                if (stampMatches(srcStamp) && srcBin.isFile && srcBin.length() > 0L) {
                    try {
                        loadedFromCache = instance.deserializeFrom(srcBin)
                        if (loadedFromCache) {
                            Log.d(TAG, "Deserialized Brave engine cache from ${srcBin.name} (${srcBin.length()} bytes)")
                            break
                        }
                    } catch (e: Exception) {
                        Log.w(TAG, "Cache deserialization failed for ${srcBin.name}", e)
                        if (srcBin == cacheFile) {
                            runCatching { cacheFile.delete() }
                            runCatching { stampFile.delete() }
                        }
                    }
                }
            }
        }
        if (!loadedFromCache && cacheFile.exists() && !stampMatches(stampFile)) {
            Log.i(TAG, "Rules changed; purging stale Brave engine binary cache")
            runCatching { cacheFile.delete() }
        }

        if (!loadedFromCache) {
            val rulesBuilder = StringBuilder(6 * 1024 * 1024)
            var rules = 0

            // 0. Always prepend curated prelude rules first so adult/mirror/mobile/payment rules
            // apply on cold start and immediately after APK updates even offline.
            try {
                context.assets.open("adblock_rules_prelude.txt").use { input ->
                    BufferedReader(InputStreamReader(input, Charsets.UTF_8)).use { reader ->
                        reader.forEachLine { line ->
                            val trimmed = line.trim()
                            if (trimmed.isNotEmpty() && !trimmed.startsWith("!") && !trimmed.startsWith("[")) {
                                rulesBuilder.append(trimmed).append('\n')
                                rules++
                            }
                        }
                    }
                }
            } catch (e: Exception) {
                Log.w(TAG, "Could not load adblock_rules_prelude.txt", e)
            }

            // 1. Prefer the auto-updated merged list when present; otherwise use the bundled snapshot.
            val mainRulesBefore = rules
            val updatedText = if (updatedFile.isFile && updatedFile.length() > 1_000_000L) {
                runCatching { updatedFile.bufferedReader(Charsets.UTF_8).use { it.readText() } }.getOrNull()
            } else null
            if (!updatedText.isNullOrBlank() && updatedText.length > 800_000) {
                val before = rulesBuilder.length
                updatedText.lineSequence().forEach { raw ->
                    val t = raw.trim()
                    if (t.isNotEmpty() && !t.startsWith("!") && !t.startsWith("[")) {
                        rulesBuilder.append(t).append('\n')
                        rules++
                    }
                }
                Log.i(TAG, "Loaded ${rulesBuilder.length - before} chars of auto-updated filter lists")
            }

            if (rules == mainRulesBefore) {
                try {
                    context.assets.open("adblock_rules_curated.txt").use { input ->
                        BufferedReader(InputStreamReader(input, Charsets.UTF_8)).use { reader ->
                            reader.forEachLine { line ->
                                val trimmed = line.trim()
                                if (trimmed.isNotEmpty() && !trimmed.startsWith("!") && !trimmed.startsWith("[")) {
                                    rulesBuilder.append(trimmed).append('\n')
                                    rules++
                                }
                            }
                        }
                    }
                } catch (e: Exception) {
                    Log.w(TAG, "Could not load adblock_rules_curated.txt", e)
                }
            }

            // 2. Core mobile ad/tracker domain list formatted as ABP network rules.
            try {
                context.assets.open("blocklist_core.txt").use { input ->
                    BufferedReader(InputStreamReader(input, Charsets.UTF_8)).use { reader ->
                        reader.forEachLine { line ->
                            val trimmed = line.trim()
                            if (trimmed.isNotEmpty() && !trimmed.startsWith("#") && !trimmed.startsWith("!")) {
                                if (trimmed.startsWith("@@") || trimmed.startsWith("||")) {
                                    rulesBuilder.append(trimmed).append('\n')
                                } else {
                                    rulesBuilder.append("||").append(trimmed).append("^\n")
                                }
                                rules++
                            }
                        }
                    }
                }
            } catch (e: Exception) {
                Log.w(TAG, "Could not load blocklist_core.txt for Brave engine", e)
            }

            val rulesText = rulesBuilder.toString()
            instance.loadFilterList(rulesText)
            ruleCount = rules
            Log.d(TAG, "Loaded $rules rules into Brave adblock-rust engine (length: ${rulesText.length})")

            // Serialize compiled engine atomically into the shared cache so BOTH main and :private_browser
            // processes immediately deserialize full ~140k rules + VAST/adult filters on cold start.
            if (rules > 0) {
                val targetBin = if (processTag == "main" || !sharedCacheFile.exists()) sharedCacheFile else cacheFile
                val targetStamp = if (targetBin == sharedCacheFile) sharedStampFile else stampFile
                try {
                    val tmpCache = File(context.cacheDir, "${targetBin.name}.${processTag}.tmp")
                    val tmpStamp = File(context.cacheDir, "${targetStamp.name}.${processTag}.tmp")
                    instance.serializeTo(tmpCache)
                    tmpStamp.writeText(currentStamp)
                    if (tmpCache.length() > 0L && tmpCache.renameTo(targetBin)) {
                        if (!tmpStamp.renameTo(targetStamp)) {
                            targetStamp.writeText(currentStamp)
                            tmpStamp.delete()
                        }
                        Log.d(TAG, "Serialized Brave engine to ${targetBin.name} (${targetBin.length()} bytes)")
                    } else {
                        tmpCache.delete()
                        tmpStamp.delete()
                    }
                } catch (e: Exception) {
                    runCatching { targetStamp.delete() }
                    Log.w(TAG, "Failed to serialize Brave engine cache", e)
                }
            }
        } else if (ruleCount == 0) {
            // Cache path: give the UI a rough estimate until a recompile happens.
            ruleCount = 140_000
        }

        // Scriptlet & redirect resources must be loaded after deserialize (not stored in the binary).
        try {
            context.assets.open("adblock/resources.json").use { input ->
                val resourcesJson = input.bufferedReader(Charsets.UTF_8).use { it.readText() }
                val loaded = instance.loadResources(resourcesJson)
                if (loaded) {
                    Log.i(TAG, "Loaded Brave/uBO scriptlet & redirect resources (${resourcesJson.length} chars)")
                } else {
                    Log.w(TAG, "adblock-rust rejected bundled adblock/resources.json")
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "Bundled adblock/resources.json not loaded: ${e.message}")
        }

        return instance
    }

    /**
     * Checks if a network request should be blocked, rewritten, or served a replacement resource.
     */
    fun checkNetworkRequest(url: String, sourceUrl: String, mimeOrType: String?): BlockDecision {
        if (!isReady.get() && !isFailed.get()) {
            try {
                initializationComplete.await(INITIALIZATION_WAIT_MS, TimeUnit.MILLISECONDS)
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
            }
        }
        synchronized(engineLock) {
            val currentEngine = engine
            if (currentEngine == null || !isReady.get()) {
                return FALLBACK_ALLOW_DECISION
            }
            return try {
                val parsedUri = Uri.parse(url)
                val requestType = RequestTypeMapper.from(parsedUri, mimeOrType)
                currentEngine.checkNetworkRequest(url, sourceUrl, requestType)
            } catch (t: Throwable) {
                Log.w(TAG, "Error checking network request: ${t.message}")
                FALLBACK_ALLOW_DECISION
            }
        }
    }

    /**
     * Extracts cosmetic filtering CSS selectors and scriptlets for the given page URL.
     */
    fun getCosmeticResources(pageUrl: String): CosmeticResources? {
        synchronized(engineLock) {
            val currentEngine = engine
            if (currentEngine == null || !isReady.get()) return null
            return try {
                currentEngine.cosmeticResources(pageUrl)
            } catch (t: Throwable) {
                Log.w(TAG, "Error getting cosmetic resources: ${t.message}")
                null
            }
        }
    }

    fun isEngineReady(): Boolean = isReady.get() && engine != null

    fun ruleCountLabel(): String {
        val count = ruleCount
        return when {
            count >= 1000 -> "${count / 1000}K RULES"
            count > 0 -> "$count RULES"
            else -> "ACTIVE"
        }
    }

    fun close() {
        synchronized(engineLock) {
            try {
                engine?.close()
            } catch (_: Throwable) {}
            engine = null
            isReady.set(false)
        }
    }

    companion object {
        private const val TAG = "BraveAdblockEngine"
        private const val CACHE_FILE_PREFIX = "adblock_rust_v6_hybrid_resources"
        private const val INITIALIZATION_WAIT_MS = 8000L

        private val FALLBACK_ALLOW_DECISION = BlockDecision(
            matched = false,
            important = false,
            redirect = null,
            rewrittenUrl = null,
            exception = false
        )
    }
}

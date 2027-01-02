package com.adshield.app.engine

import android.content.Context
import android.util.Log
import com.google.mlkit.genai.common.DownloadCallback
import com.google.mlkit.genai.common.DownloadStatus
import com.google.mlkit.genai.common.FeatureStatus
import com.google.mlkit.genai.common.GenAiException
import com.google.mlkit.genai.prompt.Generation
import com.google.mlkit.genai.prompt.GenerativeModel
import com.google.mlkit.genai.prompt.TextPart
import com.google.mlkit.genai.prompt.generateContentRequest
import com.google.mlkit.genai.summarization.Summarization
import com.google.mlkit.genai.summarization.SummarizationRequest
import com.google.mlkit.genai.summarization.Summarizer
import com.google.mlkit.genai.summarization.SummarizerOptions
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException

/**
 * Production manager for on-device Gemini Nano inference via Android AICore (ML Kit GenAI).
 *
 * Design guarantees:
 * - Zero cloud LLM tokens, zero network payload, zero APK model weight bloat.
 * - Serialized NPU access via [npuMutex] to minimize AICore BUSY collisions.
 * - Graceful cooldown breakers on BUSY (15s) and rolling battery quota (60m).
 * - Foreground-aware guard so background jobs never slam AICore.
 * - Instant null/empty fallback so callers seamlessly use deterministic extraction when
 *   a device lacks AICore, has an unlocked bootloader, or is still downloading model assets.
 */
object OrynOnDeviceAiEngine {

    private const val TAG = "OrynOnDeviceAI"
    private const val PREFS_NAME = "adshield_prefs"
    private const val PREF_HW_CACHE_FINGERPRINT = "oryn_nano_hw_fp"
    private const val PREF_HW_CACHE_PROMPT = "oryn_nano_hw_prompt"
    private const val PREF_HW_CACHE_SUMM = "oryn_nano_hw_summ"
    private const val PREF_HW_CACHE_TS = "oryn_nano_hw_ts"
    private const val HW_UNAVAILABLE_CACHE_MS = 24 * 60 * 60 * 1000L
    private const val STATUS_CACHE_MS = 60_000L
    private const val BUSY_COOLDOWN_MS = 15_000L
    private const val BATTERY_COOLDOWN_MS = 60 * 60_000L
    private const val SUMMARIZE_TIMEOUT_SEC = 30L

    enum class EngineState {
        UNKNOWN,
        AVAILABLE,
        DOWNLOADABLE,
        DOWNLOADING,
        UNAVAILABLE,
        THROTTLED
    }

    data class StatusSnapshot(
        val summarizerState: EngineState,
        val promptState: EngineState,
        val detailMessage: String,
        val downloadProgressPercent: Int? = null
    ) {
        val isAnyReady: Boolean
            get() = summarizerState == EngineState.AVAILABLE || promptState == EngineState.AVAILABLE
        val isAnyDownloadable: Boolean
            get() = summarizerState == EngineState.DOWNLOADABLE || promptState == EngineState.DOWNLOADABLE
        val isAnyDownloading: Boolean
            get() = summarizerState == EngineState.DOWNLOADING || promptState == EngineState.DOWNLOADING
    }

    private val npuMutex = Mutex()

    @Volatile
    private var promptClient: GenerativeModel? = null

    private val summarizerClients = mutableMapOf<String, Summarizer>()

    @Volatile
    private var isUiForeground: Boolean = true

    @Volatile
    private var cachedSummarizerStatus: Int = FeatureStatus.UNAVAILABLE

    @Volatile
    private var cachedPromptStatus: Int = FeatureStatus.UNAVAILABLE

    @Volatile
    private var lastStatusCheckMs: Long = 0L

    @Volatile
    private var throttleUntilMs: Long = 0L

    @Volatile
    private var lastThrottleReason: String = ""

    @Volatile
    private var lastErrorMessage: String = ""

    @Volatile
    private var downloadInProgress: Boolean = false

    @Volatile
    private var downloadPercent: Int? = null

    fun setForeground(inForeground: Boolean) {
        isUiForeground = inForeground
    }

    /** True only when AICore confirmed at least one local Gemini Nano capability is ready and unthrottled. */
    fun isAnyReadyNow(): Boolean {
        if (System.currentTimeMillis() < throttleUntilMs) return false
        return cachedSummarizerStatus == FeatureStatus.AVAILABLE || cachedPromptStatus == FeatureStatus.AVAILABLE
    }

    private fun toEngineState(status: Int): EngineState {
        if (System.currentTimeMillis() < throttleUntilMs) return EngineState.THROTTLED
        return when (status) {
            FeatureStatus.AVAILABLE -> EngineState.AVAILABLE
            FeatureStatus.DOWNLOADABLE -> EngineState.DOWNLOADABLE
            FeatureStatus.DOWNLOADING -> EngineState.DOWNLOADING
            else -> EngineState.UNAVAILABLE
        }
    }

    private fun getOrCreatePromptClient(): GenerativeModel? {
        promptClient?.let { return it }
        return runCatching {
            Generation.getClient().also { promptClient = it }
        }.onFailure { err ->
            lastErrorMessage = err.message.orEmpty()
            Log.w(TAG, "Prompt API init failed: ${err.message}")
        }.getOrNull()
    }

    private fun getOrCreateSummarizer(
        context: Context,
        isConversation: Boolean,
        bulletTarget: OrynOnDevicePolicy.BulletTarget
    ): Summarizer? {
        val key = "${isConversation}_${bulletTarget.name}"
        synchronized(summarizerClients) {
            summarizerClients[key]?.let { return it }
            return runCatching {
                val inputType = if (isConversation) {
                    SummarizerOptions.InputType.CONVERSATION
                } else {
                    SummarizerOptions.InputType.ARTICLE
                }
                val outputType = when (bulletTarget) {
                    OrynOnDevicePolicy.BulletTarget.ONE_BULLET -> SummarizerOptions.OutputType.ONE_BULLET
                    OrynOnDevicePolicy.BulletTarget.TWO_BULLETS -> SummarizerOptions.OutputType.TWO_BULLETS
                    OrynOnDevicePolicy.BulletTarget.THREE_BULLETS -> SummarizerOptions.OutputType.THREE_BULLETS
                }
                val options = SummarizerOptions.builder(context.applicationContext)
                    .setInputType(inputType)
                    .setOutputType(outputType)
                    .setLanguage(SummarizerOptions.Language.ENGLISH)
                    .setLongInputAutoTruncationEnabled(true)
                    .build()
                Summarization.getClient(options).also { summarizerClients[key] = it }
            }.onFailure { err ->
                lastErrorMessage = err.message.orEmpty()
                Log.w(TAG, "Summarizer init failed: ${err.message}")
            }.getOrNull()
        }
    }

    private fun handleGenAiThrowable(throwable: Throwable, target: String) {
        if (throwable is CancellationException) throw throwable
        val actual = if (throwable.cause is GenAiException) throwable.cause!! else throwable
        val code = if (actual is GenAiException) actual.errorCode else -1
        val msg = actual.message.orEmpty()
        lastErrorMessage = msg
        when (OrynOnDevicePolicy.classifyGenAiError(code, msg)) {
            OrynOnDevicePolicy.ErrorDisposition.BATTERY_COOLDOWN -> {
                throttleUntilMs = System.currentTimeMillis() + BATTERY_COOLDOWN_MS
                lastThrottleReason = "AICore battery quota reached — using instant extraction temporarily."
                Log.w(TAG, "$target throttled (battery quota, code=$code): $msg")
            }
            OrynOnDevicePolicy.ErrorDisposition.BUSY_COOLDOWN -> {
                throttleUntilMs = System.currentTimeMillis() + BUSY_COOLDOWN_MS
                lastThrottleReason = "AICore is busy — falling back temporarily."
                Log.w(TAG, "$target busy (code=$code): $msg")
            }
            OrynOnDevicePolicy.ErrorDisposition.BACKGROUND_SKIP -> {
                Log.d(TAG, "$target skipped (background blocked, code=$code)")
            }
            OrynOnDevicePolicy.ErrorDisposition.FEATURE_UNAVAILABLE -> {
                if (target == "summarizer") cachedSummarizerStatus = FeatureStatus.UNAVAILABLE
                if (target == "prompt") cachedPromptStatus = FeatureStatus.UNAVAILABLE
                Log.i(TAG, "$target unavailable on device (code=$code): $msg")
            }
            else -> {
                Log.w(TAG, "$target inference failed (code=$code): $msg")
            }
        }
    }

    /**
     * Checks live AICore feature availability for both Summarization and Prompt APIs.
     */
    suspend fun checkStatus(
        context: Context,
        forceRefresh: Boolean = false
    ): StatusSnapshot = withContext(Dispatchers.IO) {
        val now = System.currentTimeMillis()
        if (!forceRefresh && lastStatusCheckMs > 0L && now - lastStatusCheckMs < STATUS_CACHE_MS && !downloadInProgress) {
            return@withContext buildSnapshot()
        }

        val appCtx = context.applicationContext
        val prefs = appCtx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val fp = runCatching { "${android.os.Build.FINGERPRINT}|${android.os.Build.VERSION.SDK_INT}" }.getOrDefault("unknown")
        if (!forceRefresh) {
            val cachedFp = prefs.getString(PREF_HW_CACHE_FINGERPRINT, "").orEmpty()
            val cachedTs = prefs.getLong(PREF_HW_CACHE_TS, 0L)
            val cachedP = prefs.getInt(PREF_HW_CACHE_PROMPT, FeatureStatus.UNAVAILABLE)
            val cachedS = prefs.getInt(PREF_HW_CACHE_SUMM, FeatureStatus.UNAVAILABLE)
            if (cachedFp == fp && cachedTs > 0L && (now - cachedTs) < HW_UNAVAILABLE_CACHE_MS &&
                cachedP == FeatureStatus.UNAVAILABLE && cachedS == FeatureStatus.UNAVAILABLE
            ) {
                cachedPromptStatus = FeatureStatus.UNAVAILABLE
                cachedSummarizerStatus = FeatureStatus.UNAVAILABLE
                lastStatusCheckMs = now
                return@withContext buildSnapshot()
            }
        }

        val promptStatus = runCatching {
            val client = getOrCreatePromptClient() ?: return@runCatching FeatureStatus.UNAVAILABLE
            client.checkStatus()
        }.onFailure { err ->
            handleGenAiThrowable(err, "prompt")
        }.getOrDefault(FeatureStatus.UNAVAILABLE)

        val summarizerStatus = runCatching {
            val client = getOrCreateSummarizer(
                appCtx,
                isConversation = false,
                bulletTarget = OrynOnDevicePolicy.BulletTarget.THREE_BULLETS
            ) ?: return@runCatching FeatureStatus.UNAVAILABLE
            val future = client.checkFeatureStatus()
            try {
                future.get(5L, TimeUnit.SECONDS)
            } catch (te: TimeoutException) {
                future.cancel(true)
                FeatureStatus.UNAVAILABLE
            }
        }.onFailure { err ->
            handleGenAiThrowable(err, "summarizer")
        }.getOrDefault(FeatureStatus.UNAVAILABLE)

        cachedPromptStatus = promptStatus
        cachedSummarizerStatus = summarizerStatus
        lastStatusCheckMs = System.currentTimeMillis()
        runCatching {
            prefs.edit()
                .putString(PREF_HW_CACHE_FINGERPRINT, fp)
                .putInt(PREF_HW_CACHE_PROMPT, promptStatus)
                .putInt(PREF_HW_CACHE_SUMM, summarizerStatus)
                .putLong(PREF_HW_CACHE_TS, lastStatusCheckMs)
                .apply()
        }
        if (promptStatus == FeatureStatus.AVAILABLE || summarizerStatus == FeatureStatus.AVAILABLE) {
            downloadInProgress = false
            downloadPercent = null
        }
        buildSnapshot()
    }

    private fun buildSnapshot(): StatusSnapshot {
        val sState = if (downloadInProgress && cachedSummarizerStatus == FeatureStatus.DOWNLOADABLE) {
            EngineState.DOWNLOADING
        } else {
            toEngineState(cachedSummarizerStatus)
        }
        val pState = if (downloadInProgress && cachedPromptStatus == FeatureStatus.DOWNLOADABLE) {
            EngineState.DOWNLOADING
        } else {
            toEngineState(cachedPromptStatus)
        }
        val detail = when {
            System.currentTimeMillis() < throttleUntilMs -> lastThrottleReason.ifBlank {
                "AICore temporarily cooling down. Instant extraction active."
            }
            sState == EngineState.AVAILABLE && pState == EngineState.AVAILABLE ->
                "Gemini Nano ready locally via Android AICore (zero cloud tokens)."
            sState == EngineState.AVAILABLE ->
                "On-device Summarizer ready via AICore (Prompt API: ${pState.name.lowercase()})."
            pState == EngineState.AVAILABLE ->
                "On-device Prompt API ready via AICore (Summarizer: ${sState.name.lowercase()})."
            downloadInProgress || sState == EngineState.DOWNLOADING || pState == EngineState.DOWNLOADING -> {
                val pct = downloadPercent?.let { " ($it%)" }.orEmpty()
                "Downloading Gemini Nano via AICore$pct. Instant extraction remains active."
            }
            sState == EngineState.DOWNLOADABLE || pState == EngineState.DOWNLOADABLE ->
                "This device supports Gemini Nano. Tap Download Model to enable local AI."
            else -> {
                val extra = lastErrorMessage.takeIf { it.isNotBlank() }?.let { " ($it)" }.orEmpty()
                "Gemini Nano unavailable on this device (requires supported AICore hardware & locked bootloader). Using instant local extraction$extra."
            }
        }
        return StatusSnapshot(
            summarizerState = sState,
            promptState = pState,
            detailMessage = detail,
            downloadProgressPercent = downloadPercent
        )
    }

    /**
     * Lightweight synchronous label for menus and headers (never blocks the UI thread).
     */
    fun getStatusLabel(): String = when {
        System.currentTimeMillis() < throttleUntilMs -> "On-Device · Cooling Down"
        downloadInProgress ||
            cachedSummarizerStatus == FeatureStatus.DOWNLOADING ||
            cachedPromptStatus == FeatureStatus.DOWNLOADING -> {
            val pct = downloadPercent?.let { " $it%" }.orEmpty()
            "On-Device · Downloading$pct"
        }
        cachedSummarizerStatus == FeatureStatus.AVAILABLE ||
            cachedPromptStatus == FeatureStatus.AVAILABLE -> "On-Device · Gemini Nano"
        cachedSummarizerStatus == FeatureStatus.DOWNLOADABLE ||
            cachedPromptStatus == FeatureStatus.DOWNLOADABLE -> "On-Device · Ready to Download"
        lastStatusCheckMs == 0L -> "On-Device · Gemini Nano (AICore)"
        else -> "On-Device · Smart Extraction"
    }

    /**
     * Explicitly triggers Gemini Nano model/feature download via AICore when the user taps Download.
     */
    suspend fun downloadModels(
        context: Context,
        onProgress: (StatusSnapshot) -> Unit
    ): StatusSnapshot = withContext(Dispatchers.IO) {
        val current = checkStatus(context, forceRefresh = true)
        if (!current.isAnyDownloadable) {
            onProgress(current)
            return@withContext current
        }

        downloadInProgress = true
        downloadPercent = 0
        onProgress(buildSnapshot())

        try {
            // 1. Prompt API download (Flow<DownloadStatus>)
            if (cachedPromptStatus == FeatureStatus.DOWNLOADABLE) {
                val client = getOrCreatePromptClient()
                if (client != null) {
                    var totalExpected = 0L
                    client.download()
                        .catch { err -> handleGenAiThrowable(err, "prompt") }
                        .collect { status ->
                            when (status) {
                                is DownloadStatus.DownloadStarted -> {
                                    totalExpected = status.bytesToDownload
                                    downloadPercent = 0
                                    onProgress(buildSnapshot())
                                }
                                is DownloadStatus.DownloadProgress -> {
                                    if (totalExpected > 0L) {
                                        downloadPercent = ((status.totalBytesDownloaded * 100L) / totalExpected)
                                            .toInt().coerceIn(0, 99)
                                    }
                                    onProgress(buildSnapshot())
                                }
                                is DownloadStatus.DownloadCompleted -> {
                                    cachedPromptStatus = FeatureStatus.AVAILABLE
                                    downloadPercent = 100
                                    onProgress(buildSnapshot())
                                }
                                is DownloadStatus.DownloadFailed -> {
                                    handleGenAiThrowable(status.e, "prompt")
                                }
                            }
                        }
                }
            }

            // 2. Summarizer feature download (ListenableFuture + DownloadCallback)
            if (cachedSummarizerStatus == FeatureStatus.DOWNLOADABLE) {
                val summ = getOrCreateSummarizer(
                    context.applicationContext,
                    isConversation = false,
                    bulletTarget = OrynOnDevicePolicy.BulletTarget.THREE_BULLETS
                )
                if (summ != null) {
                    val totalExpected = java.util.concurrent.atomic.AtomicLong(0L)
                    val future = summ.downloadFeature(object : DownloadCallback {
                        override fun onDownloadStarted(bytesToDownload: Long) {
                            totalExpected.set(bytesToDownload)
                            downloadPercent = 0
                            onProgress(buildSnapshot())
                        }

                        override fun onDownloadProgress(totalBytesDownloaded: Long) {
                            val expected = totalExpected.get()
                            if (expected > 0L) {
                                downloadPercent = ((totalBytesDownloaded * 100L) / expected)
                                    .toInt().coerceIn(0, 99)
                            }
                            onProgress(buildSnapshot())
                        }

                        override fun onDownloadCompleted() {
                            cachedSummarizerStatus = FeatureStatus.AVAILABLE
                            downloadPercent = 100
                            onProgress(buildSnapshot())
                        }

                        override fun onDownloadFailed(e: GenAiException) {
                            handleGenAiThrowable(e, "summarizer")
                        }
                    })
                    try {
                        future.get(180L, TimeUnit.SECONDS)
                    } catch (te: TimeoutException) {
                        future.cancel(true)
                    }
                }
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: Exception) {
            handleGenAiThrowable(e, "download")
        } finally {
            downloadInProgress = false
            downloadPercent = null
        }

        val updated = checkStatus(context, forceRefresh = true)
        onProgress(updated)
        updated
    }

    /**
     * Runs turnkey on-device bullet summarization via ML Kit Summarization API.
     * Returns clean deduplicated bullet lines, or emptyList() on unsupported/busy/short inputs.
     */
    suspend fun summarizeToBullets(
        context: Context,
        rawText: String,
        isConversation: Boolean = false
    ): List<String> = withContext(Dispatchers.IO) {
        if (!isUiForeground || System.currentTimeMillis() < throttleUntilMs) return@withContext emptyList()
        val plan = OrynOnDevicePolicy.planSummarization(rawText, isConversation = isConversation)
            ?: return@withContext emptyList()
        val status = checkStatus(context)
        if (status.summarizerState != EngineState.AVAILABLE) return@withContext emptyList()

        npuMutex.withLock {
            if (!isUiForeground || System.currentTimeMillis() < throttleUntilMs) return@withLock emptyList()
            val summ = getOrCreateSummarizer(context.applicationContext, plan.isConversation, plan.bulletTarget)
                ?: return@withLock emptyList()

            val collected = mutableListOf<String>()
            for (chunk in plan.chunks) {
                val request = SummarizationRequest.builder(chunk).build()
                val rawSummary = try {
                    val future = summ.runInference(request)
                    try {
                        future.get(SUMMARIZE_TIMEOUT_SEC, TimeUnit.SECONDS).summary.orEmpty()
                    } catch (te: TimeoutException) {
                        future.cancel(true)
                        ""
                    }
                } catch (ce: CancellationException) {
                    throw ce
                } catch (e: Exception) {
                    handleGenAiThrowable(e, "summarizer")
                    ""
                }
                if (rawSummary.isNotBlank()) {
                    collected.addAll(OrynOnDevicePolicy.parseNanoSummaryToBullets(rawSummary, maxBullets = 3))
                }
                if (System.currentTimeMillis() < throttleUntilMs) break
            }
            collected.distinct().take(4)
        }
    }

    /**
     * Runs single-shot local inference via ML Kit Prompt API (Gemini Nano).
     */
    suspend fun generateText(
        context: Context,
        prompt: String,
        temperature: Float = 0.2f,
        maxOutputTokens: Int = 384
    ): String = withContext(Dispatchers.IO) {
        if (!isUiForeground || System.currentTimeMillis() < throttleUntilMs) return@withContext ""
        val trimmedPrompt = prompt.trim().take(OrynOnDevicePolicy.PROMPT_MAX_INPUT_CHARS)
        if (trimmedPrompt.isEmpty()) return@withContext ""
        val status = checkStatus(context)
        if (status.promptState != EngineState.AVAILABLE) return@withContext ""

        npuMutex.withLock {
            if (!isUiForeground || System.currentTimeMillis() < throttleUntilMs) return@withLock ""
            val client = getOrCreatePromptClient() ?: return@withLock ""
            try {
                val request = generateContentRequest(TextPart(trimmedPrompt)) {
                    this.temperature = temperature
                    this.candidateCount = 1
                    this.maxOutputTokens = maxOutputTokens
                }
                val response = client.generateContent(request)
                OrynOnDevicePolicy.cleanNanoOutput(response.candidates.firstOrNull()?.text.orEmpty())
            } catch (ce: CancellationException) {
                throw ce
            } catch (e: Exception) {
                handleGenAiThrowable(e, "prompt")
                ""
            }
        }
    }

    /**
     * Runs streaming local inference via ML Kit Prompt API (Gemini Nano).
     * Accumulates incremental chunks into cumulative text before invoking [onPartialText].
     */
    suspend fun generateTextStream(
        context: Context,
        prompt: String,
        temperature: Float = 0.22f,
        maxOutputTokens: Int = 512,
        requestControl: AiRequestControl? = null,
        onPartialText: ((String) -> Unit)? = null
    ): String = withContext(Dispatchers.IO) {
        if (!isUiForeground || requestControl?.cancelled?.get() == true) return@withContext ""
        if (System.currentTimeMillis() < throttleUntilMs) return@withContext ""
        val trimmedPrompt = prompt.trim().take(OrynOnDevicePolicy.PROMPT_MAX_INPUT_CHARS)
        if (trimmedPrompt.isEmpty()) return@withContext ""
        val status = checkStatus(context)
        if (status.promptState != EngineState.AVAILABLE) return@withContext ""

        npuMutex.withLock {
            if (!isUiForeground || requestControl?.cancelled?.get() == true) return@withLock ""
            if (System.currentTimeMillis() < throttleUntilMs) return@withLock ""
            val client = getOrCreatePromptClient() ?: return@withLock ""
            val sb = StringBuilder()
            try {
                val request = generateContentRequest(TextPart(trimmedPrompt)) {
                    this.temperature = temperature
                    this.candidateCount = 1
                    this.maxOutputTokens = maxOutputTokens
                }
                client.generateContentStream(request).collect { chunk ->
                    if (requestControl?.cancelled?.get() == true) {
                        throw CancellationException("Oryn on-device request cancelled")
                    }
                    val delta = chunk.candidates.firstOrNull()?.text.orEmpty()
                    if (delta.isNotEmpty()) {
                        sb.append(delta)
                        onPartialText?.invoke(OrynOnDevicePolicy.cleanNanoOutput(sb.toString()))
                    }
                }
                OrynOnDevicePolicy.cleanNanoOutput(sb.toString())
            } catch (ce: CancellationException) {
                throw ce
            } catch (e: Exception) {
                handleGenAiThrowable(e, "prompt")
                OrynOnDevicePolicy.cleanNanoOutput(sb.toString())
            }
        }
    }

    /**
     * Releases AICore client bindings when the host activity is destroyed.
     */
    fun release() {
        runCatching { promptClient?.close() }
        promptClient = null
        synchronized(summarizerClients) {
            summarizerClients.values.forEach { s -> runCatching { s.close() } }
            summarizerClients.clear()
        }
    }
}

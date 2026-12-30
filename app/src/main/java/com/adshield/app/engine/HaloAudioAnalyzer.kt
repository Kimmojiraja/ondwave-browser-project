package com.adshield.app.engine

import android.media.audiofx.Visualizer
import android.os.SystemClock
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

/**
 * Direct system audio-mix analyzer for ondwave Halo powered by Android [Visualizer].
 *
 * Captures real-time FFT bands directly from the playback pipeline (Bass / Mid / High)
 * with zero speaker-to-mic acoustic latency. Gracefully disables itself if the current
 * playback stream is DRM-protected or blocked by OEM audio policy.
 */
class HaloAudioAnalyzer {

    interface Listener {
        fun onAudioSpectrum(
            bass: Float,
            mid: Float,
            high: Float,
            level: Float,
            bpm: Float,
            confidence: Float,
            onset: Boolean
        )
    }

    @Volatile
    var listener: Listener? = null

    private val running = AtomicBoolean(false)
    private var visualizer: Visualizer? = null
    private val tracker = HaloBeatTracker()

    @Volatile
    private var signalActive = false

    @Volatile
    private var zeroFrameStreak = 0

    @Volatile
    private var lastCallbackAtMs = 0L

    @Volatile
    private var startedAtMs = 0L

    private var bassPeak = 18f
    private var midPeak = 14f
    private var highPeak = 10f
    private var envelope = 0f
    private var lastOnsetMs = 0L

    val isRunning: Boolean get() = running.get()
    val hasLiveSignal: Boolean get() = running.get() && signalActive
    val isPlaybackMixBlocked: Boolean get() = running.get() && !signalActive && zeroFrameStreak > 24
    val isStale: Boolean
        get() {
            if (!running.get()) return false
            val ref = if (lastCallbackAtMs > 0L) lastCallbackAtMs else startedAtMs
            return ref > 0L && (SystemClock.uptimeMillis() - ref) > 1500L
        }

    fun forceRestart(audioSessionId: Int = 0): Boolean {
        stop()
        return start(audioSessionId)
    }

    fun start(audioSessionId: Int = 0): Boolean {
        if (running.get()) {
            if (!isStale) return true
            stop()
        }
        return try {
            val vis = Visualizer(audioSessionId)
            val range = Visualizer.getCaptureSizeRange()
            val targetSize = 1024.coerceIn(range[0], range[1])
            vis.enabled = false
            vis.captureSize = targetSize
            runCatching { vis.scalingMode = Visualizer.SCALING_MODE_NORMALIZED }
            val rateHz = Visualizer.getMaxCaptureRate().coerceAtMost(20_000)

            tracker.clear()
            bassPeak = 18f
            midPeak = 14f
            highPeak = 10f
            envelope = 0f
            lastOnsetMs = 0L
            zeroFrameStreak = 0
            signalActive = false
            startedAtMs = SystemClock.uptimeMillis()
            lastCallbackAtMs = 0L

            val capSize = vis.captureSize.coerceAtLeast(128)
            val sampleRateHz = (vis.samplingRate.takeIf { it > 0 } ?: 44_100_000) / 1000f
            val hzPerBin = sampleRateHz / capSize.toFloat()

            vis.setDataCaptureListener(
                object : Visualizer.OnDataCaptureListener {
                    override fun onWaveFormDataCapture(v: Visualizer?, waveform: ByteArray?, samplingRate: Int) {}

                    override fun onFftDataCapture(v: Visualizer?, fft: ByteArray?, samplingRate: Int) {
                        if (!running.get() || fft == null || fft.size < 16) return
                        processFftFrame(fft, hzPerBin)
                    }
                },
                rateHz,
                false,
                true
            )
            vis.enabled = true
            visualizer = vis
            running.set(true)
            true
        } catch (_: Throwable) {
            runCatching { visualizer?.release() }
            visualizer = null
            running.set(false)
            signalActive = false
            false
        }
    }

    fun stop() {
        running.set(false)
        signalActive = false
        val vis = visualizer
        visualizer = null
        if (vis != null) {
            runCatching { vis.setDataCaptureListener(null, 0, false, false) }
            runCatching { vis.enabled = false }
            runCatching { vis.release() }
        }
    }

    private fun processFftFrame(fft: ByteArray, hzPerBin: Float) {
        lastCallbackAtMs = SystemClock.uptimeMillis()
        val maxBin = (fft.size / 2) - 1
        if (maxBin < 4) return

        var bassSum = 0f
        var bassCount = 0
        var midSum = 0f
        var midCount = 0
        var highSum = 0f
        var highCount = 0
        var anyNonZero = false

        var k = 1
        while (k <= maxBin) {
            val re = fft[2 * k].toFloat()
            val im = fft[2 * k + 1].toFloat()
            if (re != 0f || im != 0f) anyNonZero = true
            val mag = hypot(re, im)
            val freq = k * hzPerBin
            when {
                freq in 24f..185f -> {
                    bassSum += mag
                    bassCount++
                }
                freq in 210f..2200f -> {
                    midSum += mag
                    midCount++
                }
                freq in 2500f..12000f -> {
                    highSum += mag
                    highCount++
                }
            }
            k++
        }

        if (!anyNonZero) {
            zeroFrameStreak++
            if (zeroFrameStreak > 24) signalActive = false
            listener?.onAudioSpectrum(0f, 0f, 0f, 0f, tracker.bpm, tracker.confidence, false)
            return
        }

        zeroFrameStreak = 0
        signalActive = true

        val rawBass = if (bassCount > 0) bassSum / bassCount else 0f
        val rawMid = if (midCount > 0) midSum / midCount else 0f
        val rawHigh = if (highCount > 0) highSum / highCount else 0f

        bassPeak = max(12f, max(rawBass, bassPeak * 0.985f))
        midPeak = max(10f, max(rawMid, midPeak * 0.985f))
        highPeak = max(8f, max(rawHigh, highPeak * 0.985f))

        val bass = (rawBass / bassPeak).coerceIn(0f, 1f)
        val mid = (rawMid / midPeak).coerceIn(0f, 1f)
        val high = (rawHigh / highPeak).coerceIn(0f, 1f)
        val kickEnergy = (bass * 0.66f + mid * 0.25f + high * 0.09f).coerceIn(0f, 1f)

        val now = SystemClock.uptimeMillis()
        val flux = max(0f, kickEnergy - envelope)
        envelope = envelope * 0.76f + kickEnergy * 0.24f

        val onset = flux > 0.068f && kickEnergy > 0.14f && now - lastOnsetMs > 170L
        if (onset) lastOnsetMs = now

        tracker.push(min(1f, flux * 5.2f), now)
        listener?.onAudioSpectrum(
            bass = bass,
            mid = mid,
            high = high,
            level = kickEnergy,
            bpm = tracker.bpm,
            confidence = tracker.confidence,
            onset = onset
        )
    }
}

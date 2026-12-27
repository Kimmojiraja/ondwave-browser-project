package com.adshield.app.engine

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Process
import android.os.SystemClock
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * Local, on-device 3-band beat detector for ondwave Halo.
 *
 * Reads short PCM frames from the microphone, extracts Bass/Mid/High Goertzel energies
 * alongside transient flux, and estimates tempo via [HaloBeatTracker].
 * Audio is only analysed in memory. Nothing is recorded, stored, logged or sent anywhere.
 */
class HaloMicBeatDetector {

    interface Listener {
        /** Called on a background thread, roughly 20 times a second. */
        fun onMicBeat(level: Float, bpm: Float, confidence: Float, onset: Boolean)

        /** Optional 3-band callback for spectrum & multi-zone edge glow. */
        fun onMicBeatBands(
            bass: Float,
            mid: Float,
            high: Float,
            level: Float,
            bpm: Float,
            confidence: Float,
            onset: Boolean
        ) {
            onMicBeat(level, bpm, confidence, onset)
        }
    }

    @Volatile
    var listener: Listener? = null

    private val running = AtomicBoolean(false)
    private var worker: Thread? = null
    private val tracker = HaloBeatTracker()
    private var audioRecord: AudioRecord? = null

    val isRunning: Boolean get() = running.get()

    @SuppressLint("MissingPermission")
    fun start(): Boolean {
        if (running.get()) return true
        val record = openRecord() ?: return false
        audioRecord = record
        tracker.clear()
        running.set(true)
        val t = Thread({ readLoop(record) }, "HaloMicBeat")
        t.isDaemon = true
        worker = t
        try {
            t.start()
        } catch (_: Throwable) {
            running.set(false)
            audioRecord = null
            runCatching { record.release() }
            return false
        }
        return true
    }

    fun stop() {
        running.set(false)
        val r = audioRecord
        audioRecord = null
        runCatching { r?.stop() }
        val t = worker
        worker = null
        if (t != null && t !== Thread.currentThread()) {
            try {
                t.join(300)
            } catch (_: InterruptedException) {
            }
        }
        runCatching { r?.release() }
    }

    @SuppressLint("MissingPermission")
    private fun openRecord(): AudioRecord? {
        val sampleRate = 16000
        val minBuf = AudioRecord.getMinBufferSize(
            sampleRate,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        )
        if (minBuf <= 0) return null
        val bufSize = maxOf(minBuf * 2, sampleRate / 5)
        val sources = intArrayOf(
            MediaRecorder.AudioSource.VOICE_RECOGNITION,
            MediaRecorder.AudioSource.UNPROCESSED,
            MediaRecorder.AudioSource.MIC
        )
        for (source in sources) {
            val record = try {
                AudioRecord(
                    source,
                    sampleRate,
                    AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT,
                    bufSize
                )
            } catch (_: Throwable) {
                null
            } ?: continue
            if (record.state == AudioRecord.STATE_INITIALIZED) return record
            runCatching { record.release() }
        }
        return null
    }

    private fun goertzelMag(samples: FloatArray, n: Int, coeff: Float): Float {
        var q1 = 0f
        var q2 = 0f
        for (i in 0 until n) {
            val q0 = coeff * q1 - q2 + samples[i]
            q2 = q1
            q1 = q0
        }
        val power = max(0f, q1 * q1 + q2 * q2 - coeff * q1 * q2)
        return sqrt(power) / n.toFloat()
    }

    private fun precomputeCoeff(targetHz: Float, sampleRate: Int): Float {
        return (2.0 * cos(2.0 * PI * targetHz / sampleRate.toDouble())).toFloat()
    }

    private fun readLoop(record: AudioRecord) {
        Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND)
        val sampleRate = 16000
        val frame = 512 // ~32 ms low-CPU frame at 16 kHz
        val pcm = ShortArray(frame)
        val norm = FloatArray(frame)
        val cBass1 = precomputeCoeff(68f, sampleRate)
        val cBass2 = precomputeCoeff(125f, sampleRate)
        val cMid1 = precomputeCoeff(440f, sampleRate)
        val cMid2 = precomputeCoeff(1180f, sampleRate)
        val cHigh1 = precomputeCoeff(3400f, sampleRate)
        val cHigh2 = precomputeCoeff(6200f, sampleRate)
        var bassEnvelope = 0f
        var avgFlux = 0.04f
        var bassPeak = 0.08f
        var midPeak = 0.07f
        var highPeak = 0.05f
        var lastOnsetMs = 0L
        var lastEmitMs = 0L
        try {
            record.startRecording()
            while (running.get()) {
                val n = record.read(pcm, 0, frame)
                if (n <= 0) {
                    if (n == AudioRecord.ERROR_INVALID_OPERATION || n == AudioRecord.ERROR_BAD_VALUE) break
                    continue
                }
                var sum = 0f
                var i = 0
                while (i < n) {
                    val s = pcm[i] / 32768f
                    norm[i] = s
                    sum += s * s
                    i++
                }
                val rms = sqrt(sum / n)
                val now = SystemClock.uptimeMillis()
                // Silence gate: emit clean zeros when muted or silent so Halo rests instead of fluttering on room noise.
                if (rms < 0.012f) {
                    bassEnvelope *= 0.85f
                    if (now - lastEmitMs >= 50L) {
                        lastEmitMs = now
                        listener?.onMicBeatBands(
                            bass = 0f,
                            mid = 0f,
                            high = 0f,
                            level = 0f,
                            bpm = tracker.bpm,
                            confidence = tracker.confidence,
                            onset = false
                        )
                    }
                    continue
                }
                val level = (rms * 5f).coerceIn(0f, 1f)

                val rawBass = (goertzelMag(norm, n, cBass1) + goertzelMag(norm, n, cBass2)) * 0.5f
                val rawMid = (goertzelMag(norm, n, cMid1) + goertzelMag(norm, n, cMid2)) * 0.5f
                val rawHigh = (goertzelMag(norm, n, cHigh1) + goertzelMag(norm, n, cHigh2)) * 0.5f

                bassPeak = max(0.03f, max(rawBass, bassPeak * 0.990f))
                midPeak = max(0.025f, max(rawMid, midPeak * 0.990f))
                highPeak = max(0.02f, max(rawHigh, highPeak * 0.990f))

                val bass = (rawBass / bassPeak).coerceIn(0f, 1f)
                val mid = (rawMid / midPeak).coerceIn(0f, 1f)
                val high = (rawHigh / highPeak).coerceIn(0f, 1f)
                val weighted = (bass * 0.65f + mid * 0.25f + high * 0.10f)

                val flux = maxOf(0f, weighted - bassEnvelope)
                bassEnvelope = bassEnvelope * 0.76f + weighted * 0.24f
                avgFlux = avgFlux * 0.92f + flux * 0.08f
                val adaptiveThreshold = max(0.10f, avgFlux * 1.45f)
                val onset = flux > adaptiveThreshold && rms > 0.018f && now - lastOnsetMs > 165L
                if (onset) lastOnsetMs = now
                tracker.push(min(1f, flux * 4.8f), now)
                if (onset || now - lastEmitMs >= 32L) {
                    lastEmitMs = now
                    listener?.onMicBeatBands(
                        bass = bass,
                        mid = mid,
                        high = high,
                        level = max(level, weighted),
                        bpm = tracker.bpm,
                        confidence = tracker.confidence,
                        onset = onset
                    )
                }
            }
        } catch (_: Throwable) {
            // Fall through to cleanup.
        } finally {
            running.set(false)
            runCatching { record.stop() }
        }
    }
}

package com.adshield.app.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.SweepGradient
import android.os.SystemClock
import android.util.AttributeSet
import android.view.View
import com.adshield.app.engine.FokkHaloEngine
import com.adshield.app.engine.HaloBeatTracker
import com.adshield.app.engine.HaloEdgePalette
import com.adshield.app.engine.HaloPresetMode
import com.adshield.app.engine.HaloVisualStyle
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/**
 * Hardware-friendly ambient OLED edge lighting overlay for ondwave Halo.
 * Strictly non-interactive (passes all touches through to underlying video/webview),
 * allocates zero gradient shaders per frame once settled, and drives four modern
 * lighting shaders from direct system audio FFT, 3-band mic beats, or frame colors.
 */
class HaloAmbientOverlayView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    private var presetMode: HaloPresetMode = HaloPresetMode.CINEMA_SYNC
    private var visualStyle: HaloVisualStyle = HaloVisualStyle.AURORA_WASH
    private var intensity: Float = 0.78f
    private var thicknessScale: Float = 0.95f
    private var speedScale: Float = 1.0f
    private var sensitivity: Float = 1.05f
    private var fadeMultiplier: Float = 1.0f
    private var isPlayingMedia: Boolean = false
    private var isCompactPortraitMode: Boolean = false

    private var currentPalette: HaloEdgePalette = FokkHaloEngine.DEFAULT_SPECTRUM_PALETTE
    private var targetPalette: HaloEdgePalette = FokkHaloEngine.DEFAULT_SPECTRUM_PALETTE
    private var lastFrameMs: Long = 0L
    private var lastDrawMs: Long = 0L
    private var comfortStartMs: Long = 0L
    private var comfortFactor: Float = 1f
    private var beatPunchScale: Float = 0.45f
    private var phaseRad: Float = 0f
    private var beatPhase: Float = 0f
    private var transientEnergy: Float = 0f
    private var lyricPulse: Float = 0f
    private var hitPulse: Float = 0f
    private val beatTracker = HaloBeatTracker()

    private var manualBpm = 0f
    private var manualLocked = false
    private val tapTimes = LongArray(8)
    private var tapCount = 0

    // Direct Visualizer FFT or 3-band mic telemetry
    @Volatile private var directAudioEnabled = false
    @Volatile private var directHasSignal = false
    @Volatile private var directBass = 0f
    @Volatile private var directMid = 0f
    @Volatile private var directHigh = 0f
    @Volatile private var directLevel = 0f
    @Volatile private var directBpm = 0f
    @Volatile private var directConfidence = 0f
    @Volatile private var directOnsetAtMs = 0L

    @Volatile private var micBeatEnabled = false
    @Volatile private var micBeatBpm = 0f
    @Volatile private var micBeatConfidence = 0f
    @Volatile private var micBeatLevel = 0f
    @Volatile private var micBass = 0f
    @Volatile private var micMid = 0f
    @Volatile private var micHigh = 0f
    @Volatile private var micOnsetAtMs = 0L

    private var smoothBass = 0f
    private var smoothMid = 0f
    private var smoothHigh = 0f
    private var lastActiveBeatSource = "Auto"

    // Pre-allocated paint and geometry helpers for glitch-free 30fps rendering
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val rimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val eqPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val eqGlowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val reusableRect = RectF()
    private val reusableMatrix = Matrix()
    private val eqTopPath = Path()
    private val eqBottomPath = Path()
    private val eqLeftPath = Path()
    private val eqRightPath = Path()

    // Cached unit shaders refreshed only when quantized palette shifts (>12 per RGB channel)
    private var cachedTopCol = 0
    private var cachedRightCol = 0
    private var cachedBottomCol = 0
    private var cachedLeftCol = 0
    private var topEdgeShader: LinearGradient? = null
    private var bottomEdgeShader: LinearGradient? = null
    private var leftEdgeShader: LinearGradient? = null
    private var rightEdgeShader: LinearGradient? = null
    private var tlCornerShader: RadialGradient? = null
    private var trCornerShader: RadialGradient? = null
    private var blCornerShader: RadialGradient? = null
    private var brCornerShader: RadialGradient? = null
    private var sweepShader: SweepGradient? = null
    private var cachedSweepKey = 0L

    private fun colorShiftSignificant(a: Int, b: Int, threshold: Int = 12): Boolean {
        val dr = abs(((a ushr 16) and 0xFF) - ((b ushr 16) and 0xFF))
        val dg = abs(((a ushr 8) and 0xFF) - ((b ushr 8) and 0xFF))
        val db = abs((a and 0xFF) - (b and 0xFF))
        return dr > threshold || dg > threshold || db > threshold
    }

    private var animRunning = false

    private val frameTick = object : Runnable {
        override fun run() {
            if (!animRunning || visibility != VISIBLE || !isAttachedToWindow) {
                animRunning = false
                return
            }
            val now = SystemClock.uptimeMillis()
            if (now - lastDrawMs < 28L) {
                postOnAnimation(this)
                return
            }
            lastDrawMs = now
            stepSimulation()
            invalidate()
            postOnAnimation(this)
        }
    }

    init {
        isClickable = false
        isFocusable = false
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    fun applyConfig(
        mode: HaloPresetMode,
        intensity: Float,
        thickness: Float,
        speed: Float,
        compactPortrait: Boolean = false,
        visualStyle: HaloVisualStyle = this.visualStyle,
        sensitivity: Float = this.sensitivity
    ) {
        val nextIntensity = intensity.coerceIn(0.20f, 1.0f)
        val nextThickness = thickness.coerceIn(0.45f, 1.50f)
        val nextSpeed = speed.coerceIn(0.35f, 1.80f)
        val nextSens = sensitivity.coerceIn(0.50f, 2.0f)
        if (this.presetMode == mode &&
            this.visualStyle == visualStyle &&
            abs(this.intensity - nextIntensity) < 0.005f &&
            abs(this.thicknessScale - nextThickness) < 0.005f &&
            abs(this.speedScale - nextSpeed) < 0.005f &&
            abs(this.sensitivity - nextSens) < 0.005f &&
            this.isCompactPortraitMode == compactPortrait
        ) {
            return
        }
        this.presetMode = mode
        this.visualStyle = visualStyle
        this.intensity = nextIntensity
        this.thicknessScale = nextThickness
        this.speedScale = nextSpeed
        this.sensitivity = nextSens
        this.isCompactPortraitMode = compactPortrait
        invalidate()
    }

    fun setFadeMultiplier(mult: Float) {
        fadeMultiplier = mult.coerceIn(0f, 1f)
        if (visibility == VISIBLE) invalidate()
    }

    fun setMediaPlaying(playing: Boolean) {
        if (this.isPlayingMedia == playing) return
        this.isPlayingMedia = playing
        if (playing) {
            comfortStartMs = SystemClock.uptimeMillis()
            beatTracker.clear()
        }
        if (visibility == VISIBLE) invalidate()
    }

    fun updateTargetPalette(palette: HaloEdgePalette, snapImmediately: Boolean = false) {
        if (!snapImmediately && this.targetPalette == palette) return
        this.targetPalette = palette
        if (snapImmediately) {
            this.currentPalette = palette
        }
        if (visibility == VISIBLE) {
            ensureAnimating()
            invalidate()
        }
    }

    /** Soft accent pulse triggered by lyric changes, seek events, and scene cuts. */
    fun triggerPulse(strength: Float = 1f) {
        lyricPulse = max(lyricPulse, (strength * sensitivity).coerceIn(0.15f, 1.15f))
        if (visibility == VISIBLE) {
            ensureAnimating()
            invalidate()
        }
    }

    fun tapBeat(): Float {
        val now = SystemClock.uptimeMillis()
        if (tapCount > 0) {
            val last = tapTimes[(tapCount - 1) % tapTimes.size]
            if (now - last > 2_500L) tapCount = 0
        }
        tapTimes[tapCount % tapTimes.size] = now
        tapCount++
        if (tapCount < 4) return 0f
        val n = min(tapCount, tapTimes.size)
        val first = tapTimes[(tapCount - n) % tapTimes.size]
        val last = tapTimes[(tapCount - 1) % tapTimes.size]
        val avgMs = (last - first).toFloat() / (n - 1).toFloat()
        if (avgMs < 250f || avgMs > 1_500f) return 0f
        var bpm = 60_000f / avgMs
        while (bpm > 180f) bpm /= 2f
        while (bpm < 60f) bpm *= 2f
        manualBpm = bpm
        manualLocked = true
        beatPhase = 0f
        hitPulse = max(hitPulse, 0.72f)
        if (visibility == VISIBLE) {
            ensureAnimating()
            invalidate()
        }
        return bpm
    }

    fun applyTempoLock(bpm: Float) {
        if (bpm in 60f..180f) {
            manualBpm = bpm
            manualLocked = true
        } else {
            manualBpm = 0f
            manualLocked = false
            tapCount = 0
        }
        if (visibility == VISIBLE) invalidate()
    }

    fun isTempoLocked(): Boolean = manualLocked

    fun feedAudioSpectrum(
        bass: Float,
        mid: Float,
        high: Float,
        level: Float,
        bpm: Float,
        confidence: Float,
        onset: Boolean,
        hasSignal: Boolean
    ) {
        directHasSignal = hasSignal
        directBass = bass.coerceIn(0f, 1f)
        directMid = mid.coerceIn(0f, 1f)
        directHigh = high.coerceIn(0f, 1f)
        directLevel = level.coerceIn(0f, 1f)
        directBpm = bpm
        directConfidence = confidence
        if (onset) directOnsetAtMs = SystemClock.uptimeMillis()
    }

    fun setDirectAudioActive(active: Boolean) {
        directAudioEnabled = active
        if (!active) {
            directHasSignal = false
            directBass = 0f
            directMid = 0f
            directHigh = 0f
            directLevel = 0f
            directBpm = 0f
            directConfidence = 0f
            directOnsetAtMs = 0L
        }
    }

    fun feedMicBeat(
        level: Float,
        bpm: Float,
        confidence: Float,
        onset: Boolean,
        bass: Float = level,
        mid: Float = level * 0.85f,
        high: Float = level * 0.65f
    ) {
        micBeatLevel = level.coerceIn(0f, 1f)
        micBass = bass.coerceIn(0f, 1f)
        micMid = mid.coerceIn(0f, 1f)
        micHigh = high.coerceIn(0f, 1f)
        micBeatBpm = bpm
        micBeatConfidence = confidence
        if (onset) micOnsetAtMs = SystemClock.uptimeMillis()
    }

    fun setMicBeatActive(active: Boolean) {
        micBeatEnabled = active
        if (!active) {
            micBeatBpm = 0f
            micBeatConfidence = 0f
            micBeatLevel = 0f
            micBass = 0f
            micMid = 0f
            micHigh = 0f
            micOnsetAtMs = 0L
        }
    }

    fun getLiveSyncLabel(): String {
        val bpm = when {
            manualLocked && manualBpm in 60f..180f -> manualBpm
            directAudioEnabled && directHasSignal && directBpm in 60f..180f -> directBpm
            micBeatEnabled && micBeatBpm in 60f..180f -> micBeatBpm
            beatTracker.confidence >= 0.22f && beatTracker.bpm in 60f..170f -> beatTracker.bpm
            else -> 0f
        }
        val bpmSuffix = if (bpm > 0f) " · ${bpm.toInt()} BPM" else ""
        return when {
            manualLocked -> "Tap Sync$bpmSuffix"
            directAudioEnabled && directHasSignal -> "Direct Mix$bpmSuffix"
            micBeatEnabled -> "Mic 3-Band$bpmSuffix"
            lastActiveBeatSource == "Visual" -> "Visual Lock$bpmSuffix"
            else -> "Ambient Flow"
        }
    }

    fun startGlow() {
        if (visibility == VISIBLE && animRunning) return
        if (visibility != VISIBLE) comfortStartMs = SystemClock.uptimeMillis()
        visibility = VISIBLE
        lastFrameMs = SystemClock.uptimeMillis()
        lastDrawMs = lastFrameMs
        ensureAnimating()
        invalidate()
    }

    fun stopGlow() {
        animRunning = false
        removeCallbacks(frameTick)
        visibility = GONE
    }

    private fun ensureAnimating() {
        if (!animRunning && visibility == VISIBLE && isAttachedToWindow) {
            animRunning = true
            lastFrameMs = SystemClock.uptimeMillis()
            postOnAnimation(frameTick)
        }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (visibility == VISIBLE) ensureAnimating()
    }

    override fun onDetachedFromWindow() {
        animRunning = false
        removeCallbacks(frameTick)
        super.onDetachedFromWindow()
    }

    override fun onVisibilityChanged(changedView: View, visibility: Int) {
        super.onVisibilityChanged(changedView, visibility)
        if (visibility == VISIBLE && isAttachedToWindow) {
            ensureAnimating()
        } else {
            animRunning = false
            removeCallbacks(frameTick)
        }
    }

    private fun stepSimulation() {
        val now = SystemClock.uptimeMillis()
        val dtSec = ((now - lastFrameMs).coerceIn(4L, 64L)) / 1000f
        lastFrameMs = now

        val responseSec = when (presetMode) {
            HaloPresetMode.CINEMA_SYNC -> 0.045f
            HaloPresetMode.MUSIC_PULSE -> 0.068f
            HaloPresetMode.SPECTRUM_DRIFT -> 0.11f
            HaloPresetMode.THEATER_WARM -> 0.18f
            HaloPresetMode.CUSTOM_DUOTONE -> 0.095f
        }

        val dist = FokkHaloEngine.paletteDistance(currentPalette, targetPalette)
        if (dist > 0.14f) {
            transientEnergy = max(transientEnergy, (dist * 1.45f).coerceAtMost(1f))
        }
        if (isPlayingMedia) {
            beatTracker.push(dist, now)
        } else if (beatTracker.bpm != 0f || beatTracker.confidence != 0f) {
            beatTracker.clear()
        }

        currentPalette = HaloEdgePalette(
            top = FokkHaloEngine.smoothColor(currentPalette.top, targetPalette.top, dtSec, responseSec),
            right = FokkHaloEngine.smoothColor(currentPalette.right, targetPalette.right, dtSec, responseSec),
            bottom = FokkHaloEngine.smoothColor(currentPalette.bottom, targetPalette.bottom, dtSec, responseSec),
            left = FokkHaloEngine.smoothColor(currentPalette.left, targetPalette.left, dtSec, responseSec),
            accent = FokkHaloEngine.smoothColor(currentPalette.accent, targetPalette.accent, dtSec, responseSec)
        )

        transientEnergy *= exp(-dtSec / 0.20f)
        lyricPulse *= exp(-dtSec / 0.17f)
        hitPulse *= exp(-dtSec / 0.12f)
        if (transientEnergy < 0.002f) transientEnergy = 0f
        if (lyricPulse < 0.002f) lyricPulse = 0f
        if (hitPulse < 0.002f) hitPulse = 0f

        val playBoost = if (isPlayingMedia) 1.0f else 0.30f
        val angularVel = when (presetMode) {
            HaloPresetMode.MUSIC_PULSE -> 2.35f
            HaloPresetMode.SPECTRUM_DRIFT -> 1.35f
            HaloPresetMode.CINEMA_SYNC -> 0.92f
            HaloPresetMode.THEATER_WARM -> 0.44f
            HaloPresetMode.CUSTOM_DUOTONE -> 1.15f
        } * speedScale * playBoost
        phaseRad = (phaseRad + angularVel * dtSec) % (2f * PI.toFloat())

        val baseBpm = when (presetMode) {
            HaloPresetMode.MUSIC_PULSE -> 106f
            HaloPresetMode.CINEMA_SYNC -> 94f
            else -> 88f
        }
        val useManualBeat = manualLocked && manualBpm in 60f..180f
        val directLive = !useManualBeat && directAudioEnabled && directHasSignal && isPlayingMedia
        val useDirectTempo = directLive && directConfidence >= 0.16f && directBpm in 60f..180f
        val micLive = !useManualBeat && !directLive && micBeatEnabled && isPlayingMedia && micBeatLevel > 0.012f
        val useMicTempo = micLive && micBeatConfidence >= 0.16f && micBeatBpm in 60f..180f
        val trackedBpm = beatTracker.bpm
        val useTrackedTempo = !useManualBeat && !directLive && !micLive && isPlayingMedia &&
            beatTracker.confidence >= 0.22f && trackedBpm in 60f..170f

        lastActiveBeatSource = when {
            useManualBeat -> "Tap"
            directLive -> "Direct"
            micLive -> "Mic"
            useTrackedTempo -> "Visual"
            else -> "Auto"
        }

        val bpm = (when {
            useManualBeat -> manualBpm
            useDirectTempo -> directBpm
            useMicTempo -> micBeatBpm
            useTrackedTempo -> trackedBpm
            else -> baseBpm
        }) * speedScale
        beatPhase = (beatPhase + (bpm / 60f) * dtSec * playBoost) % 1f

        val directHit = directLive && directOnsetAtMs > 0L && (now - directOnsetAtMs) < 120L
        if (directHit) directOnsetAtMs = 0L
        val micHit = micLive && micOnsetAtMs > 0L && (now - micOnsetAtMs) < 120L
        if (micHit) micOnsetAtMs = 0L
        val trackedHit = useTrackedTempo && beatTracker.consumeOnset()

        if (directHit) {
            hitPulse = max(hitPulse, (0.95f * sensitivity).coerceAtMost(1.25f))
        } else if (micHit) {
            hitPulse = max(hitPulse, (0.95f * sensitivity).coerceAtMost(1.25f))
        } else if (trackedHit) {
            hitPulse = max(hitPulse, (0.68f * sensitivity).coerceAtMost(1.05f))
        }
        if (directHit || micHit || trackedHit) {
            beatPhase = 0f
        }

        // Smooth 3-band Bass / Mid / High targets (synthesized subtly from beat envelope if no live FFT)
        val synthBeat = max(0f, 1f - beatPhase)
        val rawTargetBass = when {
            directLive -> (directBass * sensitivity).coerceIn(0f, 1f)
            micLive -> (micBass * sensitivity).coerceIn(0f, 1f)
            isPlayingMedia -> (synthBeat * synthBeat * 0.65f + hitPulse * 0.45f).coerceIn(0f, 1f)
            else -> 0.12f
        }
        val rawTargetMid = when {
            directLive -> (directMid * sensitivity).coerceIn(0f, 1f)
            micLive -> (micMid * sensitivity).coerceIn(0f, 1f)
            isPlayingMedia -> (0.28f + 0.34f * abs(sin(phaseRad.toDouble()).toFloat()) + lyricPulse * 0.42f).coerceIn(0f, 1f)
            else -> 0.14f
        }
        val rawTargetHigh = when {
            directLive -> (directHigh * sensitivity).coerceIn(0f, 1f)
            micLive -> (micHigh * sensitivity).coerceIn(0f, 1f)
            isPlayingMedia -> (0.20f + 0.28f * abs(cos((phaseRad * 1.7f).toDouble()).toFloat()) + transientEnergy * 0.45f).coerceIn(0f, 1f)
            else -> 0.10f
        }

        val attackCoeff = 1f - exp(-dtSec / 0.030f)
        val releaseCoeff = 1f - exp(-dtSec / 0.140f)
        smoothBass += (rawTargetBass - smoothBass) * (if (rawTargetBass > smoothBass) attackCoeff else releaseCoeff)
        smoothMid += (rawTargetMid - smoothMid) * (if (rawTargetMid > smoothMid) attackCoeff else releaseCoeff)
        smoothHigh += (rawTargetHigh - smoothHigh) * (if (rawTargetHigh > smoothHigh) attackCoeff else releaseCoeff)

        beatPunchScale = if (useManualBeat || directLive || micLive || useTrackedTempo) {
            (0.88f * sensitivity).coerceIn(0.6f, 1.45f)
        } else {
            (0.45f * sensitivity).coerceIn(0.35f, 0.90f)
        }

        val visibleFor = (now - comfortStartMs).coerceAtLeast(0L)
        comfortFactor = if (visibleFor <= 60_000L) {
            1f
        } else {
            val t = ((visibleFor - 60_000L) / 120_000f).coerceIn(0f, 1f)
            1f - 0.28f * t * t * (3f - 2f * t)
        }
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 8f || h <= 8f || fadeMultiplier <= 0.01f) return

        val drawPalette = if (presetMode == HaloPresetMode.SPECTRUM_DRIFT) {
            val w1 = (sin(phaseRad.toDouble()).toFloat() * 0.5f + 0.5f)
            val w2 = (cos((phaseRad * 0.75f).toDouble()).toFloat() * 0.5f + 0.5f)
            HaloEdgePalette(
                top = FokkHaloEngine.lerpColor(0xFF14B8A6.toInt(), 0xFF818CF8.toInt(), w1),
                right = FokkHaloEngine.lerpColor(0xFF38BDF8.toInt(), 0xFFEC4899.toInt(), w2),
                bottom = FokkHaloEngine.lerpColor(0xFF6366F1.toInt(), 0xFFF59E0B.toInt(), 1f - w1),
                left = FokkHaloEngine.lerpColor(0xFF34D399.toInt(), 0xFF0EA5E9.toInt(), 1f - w2),
                accent = FokkHaloEngine.lerpColor(0xFF2DD4BF.toInt(), 0xFFA855F7.toInt(), w1)
            )
        } else {
            currentPalette
        }

        val beatPunch = when (presetMode) {
            HaloPresetMode.MUSIC_PULSE -> {
                val p = 1f - beatPhase
                p * p * p
            }
            HaloPresetMode.CINEMA_SYNC -> {
                val p = 1f - beatPhase
                p * p * 0.72f
            }
            HaloPresetMode.CUSTOM_DUOTONE -> {
                val p = 1f - beatPhase
                p * p * 0.78f
            }
            HaloPresetMode.THEATER_WARM -> {
                val p = 1f - beatPhase
                p * p * 0.40f
            }
            else -> {
                val p = 1f - beatPhase
                p * p * 0.62f
            }
        }
        val audioBoost = (smoothBass * 0.65f + smoothMid * 0.25f + smoothHigh * 0.15f)
        val liveEnergy = (transientEnergy * 0.75f + lyricPulse * 0.90f + hitPulse + audioBoost * 0.65f).coerceIn(0f, 1.65f)
        val breath = if (isPlayingMedia) 0.93f + 0.07f * sin(phaseRad.toDouble()).toFloat() else 0.78f
        val scaledBeat = beatPunch * beatPunchScale
        val pulseFactor = (breath + scaledBeat * 0.36f + liveEnergy * 0.34f).coerceIn(0.65f, 2.0f)

        val baseDepth = min(w, h) * (if (isCompactPortraitMode) 0.095f else 0.145f) *
            thicknessScale * (1f + 0.34f * scaledBeat + 0.36f * liveEnergy) * (0.86f + 0.14f * comfortFactor)
        val styleAlphaFactor = when (visualStyle) {
            HaloVisualStyle.MINIMAL_RIM -> 0.34f
            HaloVisualStyle.PULSE_SPECTRUM -> 0.88f
            else -> 1.0f
        }
        val alphaScale = intensity * pulseFactor * comfortFactor * fadeMultiplier *
            (if (isCompactPortraitMode) 0.80f else 1.0f)
        val primaryAlpha = (146f * alphaScale * styleAlphaFactor).toInt().coerceIn(10, 232)
        val density = context.resources.displayMetrics.density
        val cornerRadiusPx = if (isCompactPortraitMode) 22f * density else 28f * density

        refreshEdgeShadersIfNeeded(w, h, baseDepth, drawPalette)

        when (visualStyle) {
            HaloVisualStyle.AURORA_WASH -> {
                drawSmoothGradientWash(canvas, w, h, baseDepth, drawPalette, primaryAlpha)
                drawCornerBlooms(canvas, w, h, baseDepth, drawPalette, primaryAlpha, liveEnergy)
                drawOledRoundedContour(canvas, w, h, cornerRadiusPx, drawPalette.accent, primaryAlpha, liveEnergy, scaledBeat, density)
            }
            HaloVisualStyle.PULSE_SPECTRUM -> {
                drawSmoothGradientWash(canvas, w, h, baseDepth * 0.82f, drawPalette, (primaryAlpha * 0.76f).toInt())
                drawPerimeterSpectrumArcs(canvas, w, h, baseDepth, drawPalette, alphaScale, density)
                drawOledRoundedContour(canvas, w, h, cornerRadiusPx, drawPalette.accent, (primaryAlpha * 0.9f).toInt(), liveEnergy, scaledBeat, density)
            }
            HaloVisualStyle.PRISM_FLOW -> {
                drawSmoothGradientWash(canvas, w, h, baseDepth * 0.78f, drawPalette, (primaryAlpha * 0.72f).toInt())
                drawPrismSweepBorder(canvas, w, h, cornerRadiusPx, drawPalette, alphaScale, liveEnergy, scaledBeat, density)
                drawCornerBlooms(canvas, w, h, baseDepth * 1.15f, drawPalette, (primaryAlpha * 0.90f).toInt(), liveEnergy)
            }
            HaloVisualStyle.MINIMAL_RIM -> {
                drawSmoothGradientWash(canvas, w, h, baseDepth * 0.45f, drawPalette, primaryAlpha)
                val crispAlpha = (165f * alphaScale + 65f * liveEnergy).toInt().coerceIn(24, 245)
                drawOledRoundedContour(canvas, w, h, cornerRadiusPx, drawPalette.accent, crispAlpha, liveEnergy * 1.15f, scaledBeat, density)
            }
            HaloVisualStyle.BOREALIS_WAVE -> {
                drawSmoothGradientWash(canvas, w, h, baseDepth * 0.85f, drawPalette, (primaryAlpha * 0.78f).toInt())
                drawBorealisWaves(canvas, w, h, baseDepth, drawPalette, alphaScale, density)
                drawCornerBlooms(canvas, w, h, baseDepth * 0.9f, drawPalette, (primaryAlpha * 0.65f).toInt(), liveEnergy)
            }
            HaloVisualStyle.HEARTBEAT_PULSE -> {
                drawSmoothGradientWash(canvas, w, h, baseDepth * 0.68f, drawPalette, (primaryAlpha * 0.70f).toInt())
                drawHeartbeatRings(canvas, w, h, cornerRadiusPx, drawPalette, alphaScale, scaledBeat, liveEnergy, density)
            }
            HaloVisualStyle.CYBER_CORNER -> {
                drawSmoothGradientWash(canvas, w, h, baseDepth * 0.42f, drawPalette, (primaryAlpha * 0.55f).toInt())
                drawCyberCornerBrackets(canvas, w, h, cornerRadiusPx, drawPalette, alphaScale, liveEnergy, scaledBeat, density)
            }
            HaloVisualStyle.SOLAR_HALO -> {
                drawSmoothGradientWash(canvas, w, h, baseDepth * 0.62f, drawPalette, (primaryAlpha * 0.65f).toInt())
                drawSolarOrbitBlooms(canvas, w, h, baseDepth, drawPalette, alphaScale, liveEnergy, density)
                drawOledRoundedContour(canvas, w, h, cornerRadiusPx, drawPalette.accent, (primaryAlpha * 0.55f).toInt(), liveEnergy, scaledBeat, density)
            }
        }
    }

    private fun refreshEdgeShadersIfNeeded(w: Float, h: Float, depth: Float, p: HaloEdgePalette) {
        if (topEdgeShader != null &&
            !colorShiftSignificant(p.top, cachedTopCol) &&
            !colorShiftSignificant(p.right, cachedRightCol) &&
            !colorShiftSignificant(p.bottom, cachedBottomCol) &&
            !colorShiftSignificant(p.left, cachedLeftCol)
        ) {
            return
        }
        cachedTopCol = p.top
        cachedRightCol = p.right
        cachedBottomCol = p.bottom
        cachedLeftCol = p.left

        val stops = floatArrayOf(0f, 0.28f, 0.68f, 1f)
        fun ramp(col: Int): IntArray = intArrayOf(
            FokkHaloEngine.withAlpha(col, 240),
            FokkHaloEngine.withAlpha(col, 138),
            FokkHaloEngine.withAlpha(col, 38),
            0x00000000
        )

        // Unit 0..1 gradients scaled via Matrix on draw so beat depth never reallocates shaders
        topEdgeShader = LinearGradient(0f, 0f, 0f, 1f, ramp(p.top), stops, Shader.TileMode.CLAMP)
        bottomEdgeShader = LinearGradient(0f, 0f, 0f, -1f, ramp(p.bottom), stops, Shader.TileMode.CLAMP)
        leftEdgeShader = LinearGradient(0f, 0f, 1f, 0f, ramp(p.left), stops, Shader.TileMode.CLAMP)
        rightEdgeShader = LinearGradient(0f, 0f, -1f, 0f, ramp(p.right), stops, Shader.TileMode.CLAMP)

        val cornerStops = floatArrayOf(0f, 0.34f, 0.72f, 1f)
        fun radial(col: Int): RadialGradient = RadialGradient(0f, 0f, 1f, ramp(col), cornerStops, Shader.TileMode.CLAMP)
        tlCornerShader = radial(FokkHaloEngine.lerpColor(p.top, p.left, 0.5f))
        trCornerShader = radial(FokkHaloEngine.lerpColor(p.top, p.right, 0.5f))
        blCornerShader = radial(FokkHaloEngine.lerpColor(p.bottom, p.left, 0.5f))
        brCornerShader = radial(FokkHaloEngine.lerpColor(p.bottom, p.right, 0.5f))
    }

    private fun drawSmoothGradientWash(
        canvas: Canvas,
        w: Float,
        h: Float,
        depth: Float,
        palette: HaloEdgePalette,
        primaryAlpha: Int
    ) {
        val d = max(depth, 8f)
        val bassGain = (0.85f + 0.45f * smoothBass).coerceIn(0.75f, 1.35f)
        val midGain = (0.85f + 0.40f * smoothMid).coerceIn(0.75f, 1.30f)
        val highGain = (0.85f + 0.35f * smoothHigh).coerceIn(0.75f, 1.25f)

        topEdgeShader?.let { sh ->
            reusableMatrix.reset()
            reusableMatrix.setScale(1f, d)
            sh.setLocalMatrix(reusableMatrix)
            glowPaint.shader = sh
            glowPaint.alpha = (primaryAlpha * highGain).toInt().coerceIn(8, 245)
            canvas.drawRect(0f, 0f, w, d, glowPaint)
        }
        bottomEdgeShader?.let { sh ->
            reusableMatrix.reset()
            reusableMatrix.setScale(1f, d)
            reusableMatrix.postTranslate(0f, h)
            sh.setLocalMatrix(reusableMatrix)
            glowPaint.shader = sh
            glowPaint.alpha = (primaryAlpha * bassGain).toInt().coerceIn(8, 250)
            canvas.drawRect(0f, h - d, w, h, glowPaint)
        }
        leftEdgeShader?.let { sh ->
            reusableMatrix.reset()
            reusableMatrix.setScale(d, 1f)
            sh.setLocalMatrix(reusableMatrix)
            glowPaint.shader = sh
            glowPaint.alpha = (primaryAlpha * midGain).toInt().coerceIn(8, 245)
            canvas.drawRect(0f, 0f, d, h, glowPaint)
        }
        rightEdgeShader?.let { sh ->
            reusableMatrix.reset()
            reusableMatrix.setScale(d, 1f)
            reusableMatrix.postTranslate(w, 0f)
            sh.setLocalMatrix(reusableMatrix)
            glowPaint.shader = sh
            glowPaint.alpha = (primaryAlpha * midGain).toInt().coerceIn(8, 245)
            canvas.drawRect(w - d, 0f, w, h, glowPaint)
        }
        glowPaint.shader = null
        glowPaint.alpha = 255
    }

    private fun drawCornerBlooms(
        canvas: Canvas,
        w: Float,
        h: Float,
        depth: Float,
        palette: HaloEdgePalette,
        primaryAlpha: Int,
        liveEnergy: Float
    ) {
        val cornerRadius = (depth * (1.55f + 0.25f * smoothBass)).coerceAtLeast(16f)
        val cornerAlpha = (primaryAlpha * (0.48f + 0.24f * liveEnergy)).toInt().coerceIn(8, 165)

        fun bloomAt(cx: Float, cy: Float, shader: RadialGradient?) {
            if (shader == null) return
            reusableMatrix.reset()
            reusableMatrix.setScale(cornerRadius, cornerRadius)
            reusableMatrix.postTranslate(cx, cy)
            shader.setLocalMatrix(reusableMatrix)
            glowPaint.shader = shader
            glowPaint.alpha = cornerAlpha
            canvas.drawCircle(cx, cy, cornerRadius, glowPaint)
        }

        bloomAt(0f, 0f, tlCornerShader)
        bloomAt(w, 0f, trCornerShader)
        bloomAt(0f, h, blCornerShader)
        bloomAt(w, h, brCornerShader)
        glowPaint.shader = null
        glowPaint.alpha = 255
    }

    private fun drawOledRoundedContour(
        canvas: Canvas,
        w: Float,
        h: Float,
        cornerRadiusPx: Float,
        accentColor: Int,
        baseAlpha: Int,
        liveEnergy: Float,
        scaledBeat: Float,
        density: Float
    ) {
        val rimCore = FokkHaloEngine.lerpColor(accentColor, 0xFFFFFFFF.toInt(), 0.26f)
        // Outer feathered bloom stroke
        val bloomWidth = (3.4f * density * (1f + 0.28f * liveEnergy)).coerceAtLeast(2f)
        rimPaint.shader = null
        rimPaint.strokeWidth = bloomWidth
        rimPaint.color = FokkHaloEngine.withAlpha(accentColor, (baseAlpha * 0.42f).toInt().coerceIn(6, 120))
        reusableRect.set(bloomWidth * 0.5f, bloomWidth * 0.5f, w - bloomWidth * 0.5f, h - bloomWidth * 0.5f)
        canvas.drawRoundRect(reusableRect, cornerRadiusPx, cornerRadiusPx, rimPaint)

        // Inner crisp optical edge contour
        val coreWidth = (1.35f * density).coerceAtLeast(1f)
        val coreAlpha = (baseAlpha * 0.80f + 78f * liveEnergy + 52f * scaledBeat).toInt().coerceIn(18, 250)
        rimPaint.strokeWidth = coreWidth
        rimPaint.color = FokkHaloEngine.withAlpha(rimCore, coreAlpha)
        reusableRect.set(coreWidth * 0.5f, coreWidth * 0.5f, w - coreWidth * 0.5f, h - coreWidth * 0.5f)
        canvas.drawRoundRect(reusableRect, cornerRadiusPx, cornerRadiusPx, rimPaint)
    }

    private fun drawPrismSweepBorder(
        canvas: Canvas,
        w: Float,
        h: Float,
        cornerRadiusPx: Float,
        palette: HaloEdgePalette,
        alphaScale: Float,
        liveEnergy: Float,
        scaledBeat: Float,
        density: Float
    ) {
        val key = (palette.top.toLong() shl 32) xor palette.bottom.toLong() xor (w.toLong() shl 16)
        if (sweepShader == null || key != cachedSweepKey) {
            cachedSweepKey = key
            sweepShader = SweepGradient(
                w * 0.5f,
                h * 0.5f,
                intArrayOf(palette.top, palette.right, palette.bottom, palette.left, palette.accent, palette.top),
                floatArrayOf(0f, 0.22f, 0.48f, 0.72f, 0.88f, 1f)
            )
        }
        val sh = sweepShader ?: return
        reusableMatrix.reset()
        reusableMatrix.setRotate(Math.toDegrees(phaseRad.toDouble()).toFloat(), w * 0.5f, h * 0.5f)
        sh.setLocalMatrix(reusableMatrix)

        val outerW = (8.5f * density * thicknessScale * (1f + 0.35f * liveEnergy + 0.25f * scaledBeat)).coerceAtLeast(4f)
        rimPaint.shader = sh
        rimPaint.strokeWidth = outerW
        rimPaint.alpha = (115f * alphaScale).toInt().coerceIn(16, 175)
        reusableRect.set(outerW * 0.5f, outerW * 0.5f, w - outerW * 0.5f, h - outerW * 0.5f)
        canvas.drawRoundRect(reusableRect, cornerRadiusPx, cornerRadiusPx, rimPaint)

        val coreW = (2.1f * density).coerceAtLeast(1.5f)
        rimPaint.strokeWidth = coreW
        rimPaint.alpha = (210f * alphaScale + 45f * liveEnergy).toInt().coerceIn(30, 255)
        reusableRect.set(coreW * 0.5f, coreW * 0.5f, w - coreW * 0.5f, h - coreW * 0.5f)
        canvas.drawRoundRect(reusableRect, cornerRadiusPx, cornerRadiusPx, rimPaint)
        rimPaint.shader = null
        rimPaint.alpha = 255
    }

    private fun drawPerimeterSpectrumArcs(
        canvas: Canvas,
        w: Float,
        h: Float,
        depth: Float,
        palette: HaloEdgePalette,
        alphaScale: Float,
        density: Float
    ) {
        val ampMax = (depth * (0.42f + 0.36f * thicknessScale)).coerceAtLeast(12f * density)
        val pad = (4f * density)
        val steps = 34

        eqTopPath.reset()
        eqBottomPath.reset()
        for (i in 0..steps) {
            val u = i.toFloat() / steps.toFloat()
            val x = pad + u * (w - 2f * pad)
            val env = sin((u * PI)).toFloat() // taper cleanly into rounded corners
            val bassWave = abs(sin((u * 5.0 * PI + phaseRad * 1.4).toDouble()).toFloat())
            val highWave = abs(sin((u * 9.0 * PI - phaseRad * 2.1).toDouble()).toFloat())
            val bDisp = (smoothBass * 0.72f + smoothMid * 0.28f) * bassWave * ampMax * env + 3f * density * env
            val tDisp = (smoothHigh * 0.65f + smoothMid * 0.35f) * highWave * (ampMax * 0.72f) * env + 2.5f * density * env
            if (i == 0) {
                eqBottomPath.moveTo(x, h - bDisp)
                eqTopPath.moveTo(x, tDisp)
            } else {
                eqBottomPath.lineTo(x, h - bDisp)
                eqTopPath.lineTo(x, tDisp)
            }
        }

        val sideSteps = 22
        eqLeftPath.reset()
        eqRightPath.reset()
        for (i in 0..sideSteps) {
            val u = i.toFloat() / sideSteps.toFloat()
            val y = pad + u * (h - 2f * pad)
            val env = sin((u * PI)).toFloat()
            val midWave = abs(sin((u * 6.0 * PI + phaseRad * 1.6).toDouble()).toFloat())
            val sDisp = (smoothMid * 0.68f + smoothBass * 0.32f) * midWave * (ampMax * 0.80f) * env + 2.5f * density * env
            if (i == 0) {
                eqLeftPath.moveTo(sDisp, y)
                eqRightPath.moveTo(w - sDisp, y)
            } else {
                eqLeftPath.lineTo(sDisp, y)
                eqRightPath.lineTo(w - sDisp, y)
            }
        }

        val glowW = (5.5f * density).coerceAtLeast(3f)
        val coreW = (1.9f * density).coerceAtLeast(1.2f)
        val baseGlowA = (92f * alphaScale).toInt().coerceIn(14, 150)
        val baseCoreA = (205f * alphaScale).toInt().coerceIn(32, 250)

        fun strokeWave(path: Path, col: Int) {
            eqGlowPaint.strokeWidth = glowW
            eqGlowPaint.color = FokkHaloEngine.withAlpha(col, baseGlowA)
            canvas.drawPath(path, eqGlowPaint)
            eqPaint.strokeWidth = coreW
            eqPaint.color = FokkHaloEngine.withAlpha(FokkHaloEngine.lerpColor(col, 0xFFFFFFFF.toInt(), 0.25f), baseCoreA)
            canvas.drawPath(path, eqPaint)
        }

        strokeWave(eqBottomPath, palette.bottom)
        strokeWave(eqTopPath, palette.top)
        strokeWave(eqLeftPath, palette.left)
        strokeWave(eqRightPath, palette.right)
    }

    private fun drawBorealisWaves(
        canvas: Canvas,
        w: Float,
        h: Float,
        depth: Float,
        palette: HaloEdgePalette,
        alphaScale: Float,
        density: Float
    ) {
        val steps = 28
        val amp = (depth * (0.48f + 0.30f * smoothBass)).coerceAtLeast(10f * density)
        eqTopPath.reset()
        eqBottomPath.reset()
        for (i in 0..steps) {
            val u = i.toFloat() / steps.toFloat()
            val x = u * w
            val wave1 = (0.5f + 0.5f * sin((u * 3.0 * PI + phaseRad * 0.85).toDouble()).toFloat()) * amp
            val wave2 = (0.5f + 0.5f * cos((u * 2.4 * PI - phaseRad * 1.15).toDouble()).toFloat()) * amp * 0.9f
            if (i == 0) {
                eqTopPath.moveTo(x, wave1)
                eqBottomPath.moveTo(x, h - wave2)
            } else {
                eqTopPath.lineTo(x, wave1)
                eqBottomPath.lineTo(x, h - wave2)
            }
        }
        val glowW = (14f * density).coerceAtLeast(8f)
        val coreW = (2.4f * density).coerceAtLeast(1.5f)
        val gAlpha = (74f * alphaScale).toInt().coerceIn(14, 130)
        val cAlpha = (185f * alphaScale).toInt().coerceIn(30, 235)
        eqGlowPaint.strokeWidth = glowW
        eqGlowPaint.color = FokkHaloEngine.withAlpha(palette.top, gAlpha)
        canvas.drawPath(eqTopPath, eqGlowPaint)
        eqGlowPaint.color = FokkHaloEngine.withAlpha(palette.bottom, gAlpha)
        canvas.drawPath(eqBottomPath, eqGlowPaint)
        eqPaint.strokeWidth = coreW
        eqPaint.color = FokkHaloEngine.withAlpha(FokkHaloEngine.lerpColor(palette.accent, 0xFFFFFFFF.toInt(), 0.30f), cAlpha)
        canvas.drawPath(eqTopPath, eqPaint)
        canvas.drawPath(eqBottomPath, eqPaint)
    }

    private fun drawHeartbeatRings(
        canvas: Canvas,
        w: Float,
        h: Float,
        cornerRadiusPx: Float,
        palette: HaloEdgePalette,
        alphaScale: Float,
        scaledBeat: Float,
        liveEnergy: Float,
        density: Float
    ) {
        val pulseProg = beatPhase.coerceIn(0f, 1f)
        val fade = (1f - pulseProg) * (1f - pulseProg)
        val inset1 = (2f * density) + pulseProg * (22f * density * thicknessScale)
        val inset2 = (2f * density) + ((pulseProg + 0.35f) % 1f) * (20f * density * thicknessScale)
        val a1 = ((190f * fade + 60f * liveEnergy) * alphaScale).toInt().coerceIn(12, 240)
        val a2 = ((110f * (1f - ((pulseProg + 0.35f) % 1f)) + 40f * scaledBeat) * alphaScale).toInt().coerceIn(8, 170)
        rimPaint.shader = null
        rimPaint.strokeWidth = (3.0f * density * (1f + 0.35f * scaledBeat)).coerceAtLeast(2f)
        rimPaint.color = FokkHaloEngine.withAlpha(palette.accent, a1)
        reusableRect.set(inset1, inset1, w - inset1, h - inset1)
        canvas.drawRoundRect(reusableRect, cornerRadiusPx, cornerRadiusPx, rimPaint)
        rimPaint.strokeWidth = (1.6f * density).coerceAtLeast(1f)
        rimPaint.color = FokkHaloEngine.withAlpha(FokkHaloEngine.lerpColor(palette.left, palette.right, 0.5f), a2)
        reusableRect.set(inset2, inset2, w - inset2, h - inset2)
        canvas.drawRoundRect(reusableRect, cornerRadiusPx, cornerRadiusPx, rimPaint)
    }

    private fun drawCyberCornerBrackets(
        canvas: Canvas,
        w: Float,
        h: Float,
        cornerRadiusPx: Float,
        palette: HaloEdgePalette,
        alphaScale: Float,
        liveEnergy: Float,
        scaledBeat: Float,
        density: Float
    ) {
        val segLen = (min(w, h) * 0.16f * (1f + 0.22f * smoothBass)).coerceIn(22f * density, 72f * density)
        val pad = 4f * density
        val glowW = (7f * density).coerceAtLeast(4f)
        val coreW = (2.4f * density).coerceAtLeast(1.6f)
        val aGlow = ((95f + 60f * liveEnergy) * alphaScale).toInt().coerceIn(16, 170)
        val aCore = ((210f + 45f * scaledBeat) * alphaScale).toInt().coerceIn(36, 255)
        fun drawBracket(path: Path, col: Int) {
            eqGlowPaint.strokeWidth = glowW
            eqGlowPaint.color = FokkHaloEngine.withAlpha(col, aGlow)
            canvas.drawPath(path, eqGlowPaint)
            eqPaint.strokeWidth = coreW
            eqPaint.color = FokkHaloEngine.withAlpha(FokkHaloEngine.lerpColor(col, 0xFFFFFFFF.toInt(), 0.35f), aCore)
            canvas.drawPath(path, eqPaint)
        }
        eqTopPath.reset()
        eqTopPath.moveTo(pad, pad + segLen); eqTopPath.lineTo(pad, pad); eqTopPath.lineTo(pad + segLen, pad)
        drawBracket(eqTopPath, palette.top)
        eqRightPath.reset()
        eqRightPath.moveTo(w - pad - segLen, pad); eqRightPath.lineTo(w - pad, pad); eqRightPath.lineTo(w - pad, pad + segLen)
        drawBracket(eqRightPath, palette.right)
        eqBottomPath.reset()
        eqBottomPath.moveTo(w - pad, h - pad - segLen); eqBottomPath.lineTo(w - pad, h - pad); eqBottomPath.lineTo(w - pad - segLen, h - pad)
        drawBracket(eqBottomPath, palette.bottom)
        eqLeftPath.reset()
        eqLeftPath.moveTo(pad + segLen, h - pad); eqLeftPath.lineTo(pad, h - pad); eqLeftPath.lineTo(pad, h - pad - segLen)
        drawBracket(eqLeftPath, palette.left)
    }

    private fun drawSolarOrbitBlooms(
        canvas: Canvas,
        w: Float,
        h: Float,
        depth: Float,
        palette: HaloEdgePalette,
        alphaScale: Float,
        liveEnergy: Float,
        density: Float
    ) {
        val perim = 2f * (w + h)
        fun pointAt(dist: Float): Pair<Float, Float> {
            val d = ((dist % perim) + perim) % perim
            return when {
                d < w -> d to 0f
                d < w + h -> w to (d - w)
                d < 2f * w + h -> (2f * w + h - d) to h
                else -> 0f to (perim - d)
            }
        }
        val travel = (phaseRad / (2f * PI.toFloat())) * perim
        val radius = (depth * (1.75f + 0.35f * liveEnergy)).coerceAtLeast(28f * density)
        val alpha = (145f * alphaScale).toInt().coerceIn(20, 210)
        val (x1, y1) = pointAt(travel)
        val (x2, y2) = pointAt(travel + perim * 0.5f)
        fun drawOrb(cx: Float, cy: Float, sh: RadialGradient?) {
            if (sh == null) return
            reusableMatrix.reset()
            reusableMatrix.setScale(radius, radius)
            reusableMatrix.postTranslate(cx, cy)
            sh.setLocalMatrix(reusableMatrix)
            glowPaint.shader = sh
            glowPaint.alpha = alpha
            canvas.drawCircle(cx, cy, radius, glowPaint)
        }
        drawOrb(x1, y1, tlCornerShader)
        drawOrb(x2, y2, brCornerShader)
        glowPaint.shader = null
        glowPaint.alpha = 255
    }
}

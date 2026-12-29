package com.adshield.app.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.Shader
import android.graphics.SweepGradient
import android.os.SystemClock
import android.util.AttributeSet
import android.view.View
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * 60fps hardware-accelerated organic wave-ring voice orb for ondwave Flows.
 * Inspired by translucent silk-aurora rings with a completely neutral geometric core
 * (zero letters, zero brand-heavy icons). Reacts smoothly to on-device mic RMS levels.
 */
class OndwaveFlowsOrbView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    enum class OrbState {
        IDLE,
        LISTENING,
        THINKING,
        SUCCESS
    }

    private var orbState: OrbState = OrbState.IDLE
    private var isLightTheme: Boolean = false
    private var targetAudioLevel: Float = 0f
    private var smoothedAudioLevel: Float = 0f
    private var stateEnergy: Float = 0.25f
    private var phase: Double = 0.0
    private var lastFrameMs: Long = 0L
    private var successBurst: Float = 0f
    private var isAnimating: Boolean = false

    private val coreGlowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val ribbonPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val ribbonFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val glyphPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val wavePath = Path()

    private var cachedRadius: Float = -1f
    private var cachedLight: Boolean = false
    private var coreShader: RadialGradient? = null
    private var ringShader: SweepGradient? = null
    private val ribbonShaders = arrayOfNulls<LinearGradient>(5)

    // Precomputed harmonic parameters for 5 flowing silk wave ribbons
    private val lobes = intArrayOf(3, 4, 5, 3, 6)
    private val speedMult = doubleArrayOf(1.0, -0.78, 1.32, 0.56, -1.08)
    private val phaseOffset = doubleArrayOf(0.0, 1.3, 2.7, 4.1, 5.2)
    private val alphaBase = intArrayOf(115, 95, 78, 145, 65)
    private val strokeDp = floatArrayOf(2.2f, 1.8f, 1.4f, 2.6f, 1.2f)

    fun setLightTheme(light: Boolean) {
        if (isLightTheme != light) {
            isLightTheme = light
            cachedRadius = -1f
            invalidate()
        }
    }

    fun setState(state: OrbState) {
        if (orbState != state) {
            orbState = state
            if (state == OrbState.SUCCESS) {
                successBurst = 1f
            }
            if (state != OrbState.LISTENING) {
                targetAudioLevel = 0f
            }
            invalidate()
        }
    }

    /**
     * Normalized audio energy in [0f, 1f], typically mapped from SpeechRecognizer.onRmsChanged.
     */
    fun setAudioLevel(level: Float) {
        targetAudioLevel = level.coerceIn(0f, 1f)
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        lastFrameMs = SystemClock.uptimeMillis()
        isAnimating = true
        postInvalidateOnAnimation()
    }

    override fun onDetachedFromWindow() {
        isAnimating = false
        super.onDetachedFromWindow()
    }

    private fun ensureShaders(cx: Float, cy: Float, radius: Float) {
        if (cachedRadius == radius && cachedLight == isLightTheme) return
        cachedRadius = radius
        cachedLight = isLightTheme

        coreShader = if (isLightTheme) {
            RadialGradient(
                cx, cy, radius * 1.15f,
                intArrayOf(
                    Color.argb(66, 99, 102, 241),
                    Color.argb(38, 45, 212, 191),
                    Color.argb(14, 56, 189, 248),
                    Color.TRANSPARENT
                ),
                floatArrayOf(0f, 0.42f, 0.72f, 1f),
                Shader.TileMode.CLAMP
            )
        } else {
            RadialGradient(
                cx, cy, radius * 1.18f,
                intArrayOf(
                    Color.argb(115, 56, 189, 248),
                    Color.argb(68, 99, 102, 241),
                    Color.argb(32, 45, 212, 191),
                    Color.TRANSPARENT
                ),
                floatArrayOf(0f, 0.40f, 0.72f, 1f),
                Shader.TileMode.CLAMP
            )
        }

        ringShader = SweepGradient(
            cx, cy,
            if (isLightTheme) {
                intArrayOf(
                    Color.parseColor("#0F766E"),
                    Color.parseColor("#0284C7"),
                    Color.parseColor("#6366F1"),
                    Color.parseColor("#8B5CF6"),
                    Color.parseColor("#0F766E")
                )
            } else {
                intArrayOf(
                    Color.parseColor("#2DD4BF"),
                    Color.parseColor("#38BDF8"),
                    Color.parseColor("#818CF8"),
                    Color.parseColor("#C084FC"),
                    Color.parseColor("#2DD4BF")
                )
            },
            null
        )

        val palettes = if (isLightTheme) {
            arrayOf(
                intArrayOf(Color.parseColor("#0D9488"), Color.parseColor("#3B82F6")),
                intArrayOf(Color.parseColor("#6366F1"), Color.parseColor("#06B6D4")),
                intArrayOf(Color.parseColor("#8B5CF6"), Color.parseColor("#0EA5E9")),
                intArrayOf(Color.parseColor("#0EA5E9"), Color.parseColor("#2DD4BF")),
                intArrayOf(Color.parseColor("#64748B"), Color.parseColor("#818CF8"))
            )
        } else {
            arrayOf(
                intArrayOf(Color.parseColor("#2DD4BF"), Color.parseColor("#38BDF8")),
                intArrayOf(Color.parseColor("#818CF8"), Color.parseColor("#22D3EE")),
                intArrayOf(Color.parseColor("#A78BFA"), Color.parseColor("#38BDF8")),
                intArrayOf(Color.parseColor("#67E8F9"), Color.parseColor("#818CF8")),
                intArrayOf(Color.parseColor("#C4B5FD"), Color.parseColor("#5EEAD4"))
            )
        }
        for (i in palettes.indices) {
            val angle = i * 0.65
            val dx = (cos(angle) * radius).toFloat()
            val dy = (sin(angle) * radius).toFloat()
            ribbonShaders[i] = LinearGradient(
                cx - dx, cy - dy, cx + dx, cy + dy,
                palettes[i][0], palettes[i][1],
                Shader.TileMode.CLAMP
            )
        }
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        val now = SystemClock.uptimeMillis()
        val dt = ((now - lastFrameMs).coerceIn(1L, 50L)) / 1000.0
        lastFrameMs = now

        val desiredEnergy = when (orbState) {
            OrbState.IDLE -> 0.28f
            OrbState.LISTENING -> 0.58f + targetAudioLevel * 0.72f
            OrbState.THINKING -> 0.78f
            OrbState.SUCCESS -> 0.55f
        }
        val speedFactor = when (orbState) {
            OrbState.IDLE -> 0.95
            OrbState.LISTENING -> 1.85 + targetAudioLevel * 1.4
            OrbState.THINKING -> 3.05
            OrbState.SUCCESS -> 2.1
        }
        smoothedAudioLevel += (targetAudioLevel - smoothedAudioLevel) * (dt.toFloat() * 10f).coerceAtMost(1f)
        stateEnergy += (desiredEnergy - stateEnergy) * (dt.toFloat() * 5.5f).coerceAtMost(1f)
        if (successBurst > 0f) {
            successBurst = (successBurst - dt.toFloat() * 1.35f).coerceAtLeast(0f)
        }
        phase += dt * speedFactor

        val cx = w * 0.5f
        val cy = h * 0.5f
        val minDim = minOf(w, h)
        val baseRadius = minDim * 0.305f
        val d = resources.displayMetrics.density

        ensureShaders(cx, cy, baseRadius * 1.42f)

        // 1. Soft radial aurora aura backdrop
        coreGlowPaint.shader = coreShader
        val auraScale = 1f + sin(phase * 0.9).toFloat() * 0.045f + smoothedAudioLevel * 0.14f
        canvas.drawCircle(cx, cy, baseRadius * 1.48f * auraScale, coreGlowPaint)

        // 2. Success bloom ring (fades cleanly after command completes)
        if (successBurst > 0.01f) {
            ringPaint.shader = null
            ringPaint.color = Color.argb(
                (successBurst * 165).toInt().coerceIn(0, 255),
                45, 212, 191
            )
            ringPaint.strokeWidth = (1.5f + (1f - successBurst) * 2.5f) * d
            canvas.drawCircle(cx, cy, baseRadius * (1.02f + (1f - successBurst) * 0.52f), ringPaint)
        }

        // 3. Five flowing organic silk wave ribbons (polar harmonic closed curves)
        val segments = 96
        for (i in lobes.indices) {
            val k = lobes[i]
            val p = phase * speedMult[i] + phaseOffset[i]
            val radialBase = baseRadius * (0.94f + i * 0.036f + smoothedAudioLevel * 0.09f)
            val amp1 = baseRadius * (0.045f + 0.075f * stateEnergy)
            val amp2 = baseRadius * (0.025f + 0.042f * stateEnergy)

            wavePath.reset()
            for (s in 0..segments) {
                val theta = (s.toFloat() / segments) * (2.0 * PI)
                val wave = sin(theta * k + p) * amp1 + cos(theta * (k + 2) - p * 0.72) * amp2
                val r = radialBase + wave.toFloat()
                val px = cx + (cos(theta) * r).toFloat()
                val py = cy + (sin(theta) * r).toFloat()
                if (s == 0) wavePath.moveTo(px, py) else wavePath.lineTo(px, py)
            }
            wavePath.close()

            ribbonFillPaint.shader = ribbonShaders[i]
            ribbonFillPaint.alpha = (alphaBase[i] * if (isLightTheme) 0.14f else 0.18f).toInt().coerceIn(0, 255)
            canvas.drawPath(wavePath, ribbonFillPaint)

            ribbonPaint.shader = ribbonShaders[i]
            ribbonPaint.strokeWidth = strokeDp[i] * d
            val pulseAlpha = alphaBase[i] + if (orbState == OrbState.LISTENING) (smoothedAudioLevel * 90).toInt() else 0
            ribbonPaint.alpha = pulseAlpha.coerceIn(30, 235)
            canvas.drawPath(wavePath, ribbonPaint)
        }

        // 4. Crisp translucent glass core ring
        val coreR = baseRadius * (0.64f + sin(phase * 1.1).toFloat() * 0.018f + smoothedAudioLevel * 0.045f)
        coreGlowPaint.shader = null
        coreGlowPaint.color = if (isLightTheme) {
            Color.argb(232, 255, 255, 255)
        } else {
            Color.argb(218, 12, 16, 23)
        }
        canvas.drawCircle(cx, cy, coreR, coreGlowPaint)

        ringPaint.shader = ringShader
        ringPaint.alpha = if (isLightTheme) 195 else 220
        ringPaint.strokeWidth = 1.6f * d
        canvas.save()
        canvas.rotate((phase * 24.0).toFloat() % 360f, cx, cy)
        canvas.drawCircle(cx, cy, coreR, ringPaint)
        canvas.restore()

        // 5. Neutral minimalist soundwave / node glyph inside core (zero letters, zero brand "A")
        val glyphColor = if (orbState == OrbState.SUCCESS) {
            Color.parseColor(if (isLightTheme) "#0F766E" else "#2DD4BF")
        } else if (isLightTheme) {
            Color.parseColor("#0F172A")
        } else {
            Color.parseColor("#F8FAFC")
        }
        glyphPaint.color = glyphColor
        glyphPaint.strokeWidth = 2.8f * d
        dotPaint.color = glyphColor

        val barSpacing = 9.5f * d
        val barHeights = floatArrayOf(0.32f, 0.72f, 1.0f, 0.72f, 0.32f)
        for (idx in barHeights.indices) {
            val bx = cx + (idx - 2) * barSpacing
            val dynamic = when (orbState) {
                OrbState.IDLE -> 0.55f + 0.16f * sin(phase * 2.1 + idx * 0.9).toFloat()
                OrbState.LISTENING -> 0.45f + (0.55f + smoothedAudioLevel * 0.75f) * (0.65f + 0.35f * sin(phase * 5.0 + idx * 1.1).toFloat())
                OrbState.THINKING -> 0.42f + 0.48f * (0.5f + 0.5f * sin(phase * 4.5 - idx * 0.85).toFloat())
                OrbState.SUCCESS -> 0.65f
            }
            val halfH = (coreR * 0.34f * barHeights[idx] * dynamic).coerceAtLeast(1.8f * d)
            canvas.drawLine(bx, cy - halfH, bx, cy + halfH, glyphPaint)
        }

        if (isAnimating && isShown && windowVisibility == VISIBLE) {
            postInvalidateOnAnimation()
        }
    }
}

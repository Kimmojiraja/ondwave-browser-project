package com.adshield.app.engine

import android.content.Context
import android.graphics.Bitmap
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Ambient cinema, video & music edge-lighting presets for ondwave Halo.
 * 100% local, zero external telemetry, zero mic/screen-capture permissions.
 */
enum class HaloPresetMode(
    val id: String,
    val label: String,
    val subtitle: String
) {
    CINEMA_SYNC(
        id = "cinema",
        label = "Cinema Sync",
        subtitle = "Mirrors live frame perimeter colors automatically"
    ),
    MUSIC_PULSE(
        id = "music",
        label = "Music Pulse",
        subtitle = "Syncs ambient glow to track artwork with soft beat breathing"
    ),
    SPECTRUM_DRIFT(
        id = "spectrum",
        label = "Spectrum Drift",
        subtitle = "Smooth multi-hue theater wash for late-night viewing"
    ),
    THEATER_WARM(
        id = "warm",
        label = "Theater Warm",
        subtitle = "Calibrated 2700K eye-comfort bias light for OLED dark rooms"
    ),
    CUSTOM_DUOTONE(
        id = "custom",
        label = "Custom Glow",
        subtitle = "Curated dual-tone edge gradient of your choice"
    );

    companion object {
        fun fromId(id: String?): HaloPresetMode {
            return entries.firstOrNull { it.id.equals(id, ignoreCase = true) } ?: CINEMA_SYNC
        }
    }
}

enum class HaloVisualStyle(
    val id: String,
    val label: String,
    val subtitle: String
) {
    AURORA_WASH(
        id = "aurora_wash",
        label = "Aurora Wash",
        subtitle = "Silky gradient wash and soft corner blooms"
    ),
    PULSE_SPECTRUM(
        id = "spectrum_bars",
        label = "Pulse Spectrum",
        subtitle = "Audio-reactive bass & vocal edge wave arcs"
    ),
    PRISM_FLOW(
        id = "prism_flow",
        label = "Prism Flow",
        subtitle = "Sweeping liquid multi-hue glow around OLED corners"
    ),
    MINIMAL_RIM(
        id = "minimal_rim",
        label = "Minimal Rim",
        subtitle = "Precision razor contour for dark-room focus"
    ),
    BOREALIS_WAVE(
        id = "borealis_wave",
        label = "Borealis Wave",
        subtitle = "Drifting northern-lights silk ribbons on top & bottom"
    ),
    HEARTBEAT_PULSE(
        id = "heartbeat_pulse",
        label = "Heartbeat Pulse",
        subtitle = "Rhythmic dual-ring shockwaves synced to bass & BPM"
    ),
    CYBER_CORNER(
        id = "cyber_corner",
        label = "Cyber Corner",
        subtitle = "Futuristic glowing L-brackets energized by audio bands"
    ),
    SOLAR_HALO(
        id = "solar_halo",
        label = "Solar Halo",
        subtitle = "Twin orbiting luminous corona blooms along OLED edges"
    );

    companion object {
        fun fromId(id: String?): HaloVisualStyle {
            return entries.firstOrNull { it.id.equals(id, ignoreCase = true) } ?: AURORA_WASH
        }
    }
}

enum class HaloSyncMode(
    val id: String,
    val label: String,
    val subtitle: String
) {
    BEAT_SYNC(
        id = "beat",
        label = "Beat Sync",
        subtitle = "Real-time acoustic/FFT & BPM-locked ambient glow"
    ),
    LYRICS_SYNC(
        id = "lyrics",
        label = "Lyrics Sync",
        subtitle = "Active page captions or your own local .LRC file"
    );

    companion object {
        fun fromId(id: String?): HaloSyncMode {
            return entries.firstOrNull { it.id.equals(id, ignoreCase = true) } ?: BEAT_SYNC
        }
    }
}

enum class HaloLyricMode(
    val id: String,
    val label: String
) {
    OFF("off", "Off"),
    COMPACT("compact", "Single Line"),
    DUAL_LINE("dual", "Dual Line");

    companion object {
        fun fromId(id: String?): HaloLyricMode {
            return entries.firstOrNull { it.id.equals(id, ignoreCase = true) } ?: DUAL_LINE
        }
    }
}

data class SyncedLyricLine(
    val timeMs: Long,
    val text: String
)

data class ActiveLyricState(
    val currentIndex: Int,
    val currentLine: String,
    val nextLine: String,
    val lineProgress: Float,
    val lineStartMs: Long
)

data class HaloEdgePalette(
    val top: Int,
    val right: Int,
    val bottom: Int,
    val left: Int,
    val accent: Int
)

data class HaloSettings(
    val enabled: Boolean,
    val presetMode: HaloPresetMode,
    val intensity: Float,
    val thickness: Float,
    val speed: Float,
    val customPaletteIndex: Int,
    val glowInPortraitMedia: Boolean,
    val micBeatEnabled: Boolean = false,
    val visualStyle: HaloVisualStyle = HaloVisualStyle.AURORA_WASH,
    val sensitivity: Float = 1.0f,
    val lyricMode: HaloLyricMode = HaloLyricMode.DUAL_LINE,
    val lyricOffsetMs: Int = 0,
    val sleepTimerMinutes: Int = 0,
    val syncMode: HaloSyncMode = HaloSyncMode.BEAT_SYNC,
    val beatSyncEnabled: Boolean = true,
    val lyricsSyncEnabled: Boolean = false
)

data class HaloCustomTheme(
    val name: String,
    val primary: Int,
    val secondary: Int
)

/**
 * Pure on-device color & synced-lyric engine powering ondwave Halo.
 */
object FokkHaloEngine {
    private const val PREFS_HALO = "fokk_halo_prefs"
    private const val KEY_ENABLED = "halo_enabled"
    private const val KEY_PRESET = "halo_preset"
    private const val KEY_INTENSITY = "halo_intensity"
    private const val KEY_THICKNESS = "halo_thickness"
    private const val KEY_SPEED = "halo_speed"
    private const val KEY_CUSTOM_IDX = "halo_custom_idx"
    private const val KEY_PORTRAIT_MEDIA = "halo_portrait_media"
    private const val KEY_MIC_BEAT = "halo_mic_beat"
    private const val KEY_VISUAL_STYLE = "halo_visual_style"
    private const val KEY_SENSITIVITY = "halo_sensitivity"
    private const val KEY_LYRIC_MODE = "halo_lyric_mode"
    private const val KEY_LYRIC_OFFSET_MS = "halo_lyric_offset_ms"
    private const val KEY_SLEEP_TIMER_MIN = "halo_sleep_timer_min"
    private const val KEY_SYNC_MODE = "halo_sync_mode"
    private const val KEY_BEAT_SYNC_ENABLED = "halo_beat_sync_enabled"
    private const val KEY_LYRICS_SYNC_ENABLED = "halo_lyrics_sync_enabled"
    private const val PREFS_CUSTOM_LRC = "fokk_halo_custom_lrc"

    val WARM_THEATER_PALETTE = HaloEdgePalette(
        top = 0xFFFF9E44.toInt(),
        right = 0xFFE8792E.toInt(),
        bottom = 0xFFD96426.toInt(),
        left = 0xFFF58E3C.toInt(),
        accent = 0xFFFFAE5C.toInt()
    )

    val DEFAULT_SPECTRUM_PALETTE = HaloEdgePalette(
        top = 0xFF14B8A6.toInt(),
        right = 0xFF38BDF8.toInt(),
        bottom = 0xFF818CF8.toInt(),
        left = 0xFF34D399.toInt(),
        accent = 0xFF2DD4BF.toInt()
    )

    val CUSTOM_THEMES = listOf(
        HaloCustomTheme("Emerald Mist", 0xFF10B981.toInt(), 0xFF06B6D4.toInt()),
        HaloCustomTheme("Royal Indigo", 0xFF6366F1.toInt(), 0xFFA855F7.toInt()),
        HaloCustomTheme("Electric Cyan", 0xFF0EA5E9.toInt(), 0xFF2DD4BF.toInt()),
        HaloCustomTheme("Sunset Ember", 0xFFEF4444.toInt(), 0xFFF59E0B.toInt()),
        HaloCustomTheme("Velvet Rose", 0xFFEC4899.toInt(), 0xFF8B5CF6.toInt()),
        HaloCustomTheme("Arctic Silver", 0xFF94A3B8.toInt(), 0xFF38BDF8.toInt()),
        HaloCustomTheme("Cyber Neon", 0xFF00F5D4.toInt(), 0xFFFF2A85.toInt()),
        HaloCustomTheme("Deep Ocean", 0xFF0284C7.toInt(), 0xFF4F46E5.toInt())
    )

    fun loadSettings(context: Context): HaloSettings {
        val prefs = context.getSharedPreferences(PREFS_HALO, Context.MODE_PRIVATE)
        val isPro = VpnEngine.isProModeEnabled(context)
        val rawEnabled = prefs.getBoolean(KEY_ENABLED, isPro)
            val legacyMode = HaloSyncMode.fromId(prefs.getString(KEY_SYNC_MODE, HaloSyncMode.BEAT_SYNC.id))
            val beatOn = if (prefs.contains(KEY_BEAT_SYNC_ENABLED)) prefs.getBoolean(KEY_BEAT_SYNC_ENABLED, true) else true
            val lyricsOn = if (prefs.contains(KEY_LYRICS_SYNC_ENABLED)) prefs.getBoolean(KEY_LYRICS_SYNC_ENABLED, false) else (legacyMode == HaloSyncMode.LYRICS_SYNC)
            return HaloSettings(
                enabled = isPro && rawEnabled,
                presetMode = HaloPresetMode.fromId(prefs.getString(KEY_PRESET, HaloPresetMode.CINEMA_SYNC.id)),
                intensity = prefs.getFloat(KEY_INTENSITY, 0.78f).coerceIn(0.25f, 1.0f),
                thickness = prefs.getFloat(KEY_THICKNESS, 0.95f).coerceIn(0.45f, 1.50f),
                speed = prefs.getFloat(KEY_SPEED, 1.0f).coerceIn(0.40f, 1.80f),
                customPaletteIndex = prefs.getInt(KEY_CUSTOM_IDX, 0).coerceIn(0, CUSTOM_THEMES.lastIndex),
                glowInPortraitMedia = prefs.getBoolean(KEY_PORTRAIT_MEDIA, true),
                micBeatEnabled = prefs.getBoolean(KEY_MIC_BEAT, false),
                visualStyle = HaloVisualStyle.fromId(prefs.getString(KEY_VISUAL_STYLE, HaloVisualStyle.AURORA_WASH.id)),
                sensitivity = prefs.getFloat(KEY_SENSITIVITY, 1.05f).coerceIn(0.50f, 2.0f),
                lyricMode = HaloLyricMode.fromId(prefs.getString(KEY_LYRIC_MODE, HaloLyricMode.DUAL_LINE.id)),
                lyricOffsetMs = prefs.getInt(KEY_LYRIC_OFFSET_MS, 0).coerceIn(-5000, 5000),
                sleepTimerMinutes = prefs.getInt(KEY_SLEEP_TIMER_MIN, 0).coerceIn(0, 120),
                syncMode = if (lyricsOn) HaloSyncMode.LYRICS_SYNC else HaloSyncMode.BEAT_SYNC,
                beatSyncEnabled = beatOn,
                lyricsSyncEnabled = lyricsOn
            )
    }

    fun isUserToggleEnabledRaw(context: Context): Boolean {
        return context.getSharedPreferences(PREFS_HALO, Context.MODE_PRIVATE)
            .getBoolean(KEY_ENABLED, true)
    }

    fun saveSettings(context: Context, settings: HaloSettings, rawToggleState: Boolean? = null) {
        val edit = context.getSharedPreferences(PREFS_HALO, Context.MODE_PRIVATE).edit()
        if (rawToggleState != null) {
            edit.putBoolean(KEY_ENABLED, rawToggleState)
        } else {
            edit.putBoolean(KEY_ENABLED, settings.enabled)
        }
        edit.putString(KEY_PRESET, settings.presetMode.id)
        edit.putFloat(KEY_INTENSITY, settings.intensity.coerceIn(0.25f, 1.0f))
        edit.putFloat(KEY_THICKNESS, settings.thickness.coerceIn(0.45f, 1.50f))
        edit.putFloat(KEY_SPEED, settings.speed.coerceIn(0.40f, 1.80f))
        edit.putInt(KEY_CUSTOM_IDX, settings.customPaletteIndex.coerceIn(0, CUSTOM_THEMES.lastIndex))
        edit.putBoolean(KEY_PORTRAIT_MEDIA, settings.glowInPortraitMedia)
        edit.putBoolean(KEY_MIC_BEAT, settings.micBeatEnabled)
        edit.putString(KEY_VISUAL_STYLE, settings.visualStyle.id)
        edit.putFloat(KEY_SENSITIVITY, settings.sensitivity.coerceIn(0.50f, 2.0f))
        edit.putString(KEY_LYRIC_MODE, settings.lyricMode.id)
        edit.putInt(KEY_LYRIC_OFFSET_MS, settings.lyricOffsetMs.coerceIn(-5000, 5000))
        edit.putInt(KEY_SLEEP_TIMER_MIN, settings.sleepTimerMinutes.coerceIn(0, 120))
        edit.putString(KEY_SYNC_MODE, if (settings.lyricsSyncEnabled) HaloSyncMode.LYRICS_SYNC.id else HaloSyncMode.BEAT_SYNC.id)
        edit.putBoolean(KEY_BEAT_SYNC_ENABLED, settings.beatSyncEnabled)
        edit.putBoolean(KEY_LYRICS_SYNC_ENABLED, settings.lyricsSyncEnabled)
        edit.apply()
    }

    private fun customLrcPrefsKey(trackKey: String): String =
        "lrc_" + (trackKey.trim().lowercase().take(120).hashCode() and 0x7FFFFFFF).toString(16)

    /** Stores user-provided .LRC text strictly locally in app-private storage (max 10 tracks). */
    fun saveCustomLrcForTrack(context: Context, trackKey: String, rawLrc: String) {
        val clean = rawLrc.trim().take(25_000)
        if (trackKey.isBlank() || clean.isBlank()) return
        val prefs = context.getSharedPreferences(PREFS_CUSTOM_LRC, Context.MODE_PRIVATE)
        val edit = prefs.edit()
        val k = customLrcPrefsKey(trackKey)
        if (prefs.all.size >= 10 && !prefs.contains(k)) {
            prefs.all.keys.firstOrNull()?.let { edit.remove(it) }
        }
        edit.putString(k, clean).apply()
    }

    fun loadCustomLrcForTrack(context: Context, trackKey: String): String {
        if (trackKey.isBlank()) return ""
        return context.getSharedPreferences(PREFS_CUSTOM_LRC, Context.MODE_PRIVATE)
            .getString(customLrcPrefsKey(trackKey), "")
            .orEmpty()
    }

    fun clearCustomLrcForTrack(context: Context, trackKey: String) {
        if (trackKey.isBlank()) return
        context.getSharedPreferences(PREFS_CUSTOM_LRC, Context.MODE_PRIVATE)
            .edit().remove(customLrcPrefsKey(trackKey)).apply()
    }

    private val LRC_TAG_REGEX = Regex("""\[(\d{1,3}):(\d{2})(?:\.(\d{1,3}))?]""")

    /** Parses standard LRC timestamps into sorted [SyncedLyricLine] entries. */
    fun parseLrcLyrics(lrcText: String): List<SyncedLyricLine> {
        if (lrcText.isBlank()) return emptyList()
        val parsed = mutableListOf<SyncedLyricLine>()
        for (rawLine in lrcText.lineSequence()) {
            val matches = LRC_TAG_REGEX.findAll(rawLine).toList()
            if (matches.isEmpty()) continue
            val textPart = rawLine.replace(LRC_TAG_REGEX, "")
                .replace(Regex("""<\d{1,2}:\d{2}(?:\.\d{1,3})?>"""), "")
                .trim()
            if (textPart.isBlank()) continue
            for (m in matches) {
                val mins = m.groupValues[1].toLongOrNull() ?: continue
                val secs = m.groupValues[2].toLongOrNull() ?: continue
                val fracRaw = m.groupValues[3]
                val millis = when (fracRaw.length) {
                    0 -> 0L
                    1 -> (fracRaw.toLongOrNull() ?: 0L) * 100L
                    2 -> (fracRaw.toLongOrNull() ?: 0L) * 10L
                    else -> fracRaw.take(3).toLongOrNull() ?: 0L
                }
                val timeMs = (mins * 60_000L) + (secs * 1000L) + millis
                parsed.add(SyncedLyricLine(timeMs, textPart))
            }
        }
        return parsed.sortedBy { it.timeMs }
    }

    /** Parses YouTube timedtext (`fmt=json3` JSON or XML `<text start="...">`) into sorted lyrics. */
    fun parseYouTubeTimedTextLyrics(rawBody: String): List<SyncedLyricLine> {
        val trimmed = rawBody.trim()
        if (trimmed.isBlank()) return emptyList()
        val parsed = mutableListOf<SyncedLyricLine>()
        if (trimmed.startsWith("{")) {
            runCatching {
                val events = org.json.JSONObject(trimmed).optJSONArray("events") ?: return@runCatching
                for (i in 0 until events.length()) {
                    val ev = events.optJSONObject(i) ?: continue
                    val startMs = ev.optLong("tStartMs", -1L)
                    if (startMs < 0L) continue
                    val segs = ev.optJSONArray("segs") ?: continue
                    val sb = StringBuilder()
                    for (j in 0 until segs.length()) {
                        val utf8 = segs.optJSONObject(j)?.optString("utf8", "").orEmpty()
                            .replace("\n", " ")
                            .trim()
                        if (utf8.isNotBlank()) {
                            if (sb.isNotEmpty()) sb.append(' ')
                            sb.append(utf8)
                        }
                    }
                    val lineText = sb.toString().replace(Regex("""\s+"""), " ").trim()
                    if (lineText.isNotBlank() &&
                        !lineText.equals("[Music]", ignoreCase = true) &&
                        !lineText.equals("[Applause]", ignoreCase = true)
                    ) {
                        parsed.add(SyncedLyricLine(startMs, lineText))
                    }
                }
            }
        } else {
            runCatching {
                val doc = org.jsoup.Jsoup.parse(trimmed, "", org.jsoup.parser.Parser.xmlParser())
                for (el in doc.select("text")) {
                    val startSec = el.attr("start").toDoubleOrNull() ?: continue
                    val startMs = (startSec * 1000.0).toLong().coerceAtLeast(0L)
                    val lineText = org.jsoup.parser.Parser.unescapeEntities(el.text(), false)
                        .replace("\n", " ")
                        .replace(Regex("""\s+"""), " ")
                        .trim()
                    if (lineText.isNotBlank() &&
                        !lineText.equals("[Music]", ignoreCase = true) &&
                        !lineText.equals("[Applause]", ignoreCase = true)
                    ) {
                        parsed.add(SyncedLyricLine(startMs, lineText))
                    }
                }
            }
        }
        return parsed.sortedBy { it.timeMs }
    }

    /** Binary-search lookup returning current line, next line preview, and normalized line progress. */
    fun findActiveLyricState(
        lines: List<SyncedLyricLine>,
        positionMs: Long,
        offsetMs: Int = 0
    ): ActiveLyricState? {
        if (lines.isEmpty() || positionMs < 0L) return null
        val adjustedMs = (positionMs + offsetMs).coerceAtLeast(0L)
        if (adjustedMs < lines.first().timeMs) {
            return if (lines.first().timeMs - adjustedMs <= 12_000L) {
                ActiveLyricState(-1, "", lines.first().text, 0f, lines.first().timeMs)
            } else {
                null
            }
        }
        var lo = 0
        var hi = lines.lastIndex
        var activeIdx = 0
        while (lo <= hi) {
            val mid = (lo + hi) ushr 1
            if (lines[mid].timeMs <= adjustedMs) {
                activeIdx = mid
                lo = mid + 1
            } else {
                hi = mid - 1
            }
        }
        val cur = lines[activeIdx]
        val next = lines.getOrNull(activeIdx + 1)
        val spanMs = if (next != null) (next.timeMs - cur.timeMs).coerceIn(600L, 12_000L) else 4_500L
        val progress = ((adjustedMs - cur.timeMs).toFloat() / spanMs.toFloat()).coerceIn(0f, 1f)
        return ActiveLyricState(
            currentIndex = activeIdx,
            currentLine = cur.text,
            nextLine = next?.text.orEmpty(),
            lineProgress = progress,
            lineStartMs = cur.timeMs
        )
    }

    fun paletteForCustomTheme(index: Int): HaloEdgePalette {
        val t = CUSTOM_THEMES[index.coerceIn(0, CUSTOM_THEMES.lastIndex)]
        return HaloEdgePalette(
            top = t.primary,
            right = lerpColor(t.primary, t.secondary, 0.5f),
            bottom = t.secondary,
            left = lerpColor(t.secondary, t.primary, 0.5f),
            accent = t.primary
        )
    }

    /**
     * Checks whether a sampled viewport buffer is near pitch black (e.g. fade-to-black or
     * OS-protected playback surfaces), so callers can smoothly hold/fall back to artwork glow.
     */
    fun isFrameNearBlack(pixels: IntArray): Boolean {
        if (pixels.isEmpty()) return true
        var brightCount = 0
        val step = max(1, pixels.size / 48)
        var i = 0
        while (i < pixels.size) {
            val c = pixels[i]
            val luma = (((c ushr 16) and 0xFF) * 299 + ((c ushr 8) and 0xFF) * 587 + (c and 0xFF) * 114) / 1000
            if (luma >= 14) {
                brightCount++
                if (brightCount >= 3) return false
            }
            i += step
        }
        return true
    }

    /**
     * Extracts 4 perimeter edge colors (Top, Right, Bottom, Left) from a downscaled frame pixel buffer.
     * Automatically skips black cinema letterbox / pillarbox bars by probing slightly inward when needed.
     */
    fun extractEdgePaletteFromPixels(pixels: IntArray, width: Int, height: Int): HaloEdgePalette {
        if (width <= 2 || height <= 2 || pixels.size < width * height) {
            return DEFAULT_SPECTRUM_PALETTE
        }

        fun avgZoneColor(x0Ratio: Float, y0Ratio: Float, x1Ratio: Float, y1Ratio: Float): Pair<Int, Int> {
            val xStart = (width * x0Ratio).toInt().coerceIn(0, width - 1)
            val xEnd = (width * x1Ratio).toInt().coerceIn(xStart + 1, width)
            val yStart = (height * y0Ratio).toInt().coerceIn(0, height - 1)
            val yEnd = (height * y1Ratio).toInt().coerceIn(yStart + 1, height)
            var rSum = 0L
            var gSum = 0L
            var bSum = 0L
            var weightSum = 0L
            for (y in yStart until yEnd) {
                val rowOff = y * width
                for (x in xStart until xEnd) {
                    val c = pixels[rowOff + x]
                    val r = (c ushr 16) and 0xFF
                    val g = (c ushr 8) and 0xFF
                    val b = c and 0xFF
                    val maxC = max(r, max(g, b))
                    val minC = min(r, min(g, b))
                    // Prefer vivid pixels over dim neutral blacks inside film frames
                    val chromaBoost = (maxC - minC) / 24 + 1
                    rSum += r.toLong() * chromaBoost
                    gSum += g.toLong() * chromaBoost
                    bSum += b.toLong() * chromaBoost
                    weightSum += chromaBoost
                }
            }
            if (weightSum <= 0L) return 0xFF1E293B.toInt() to 0
            val avgR = (rSum / weightSum).toInt().coerceIn(0, 255)
            val avgG = (gSum / weightSum).toInt().coerceIn(0, 255)
            val avgB = (bSum / weightSum).toInt().coerceIn(0, 255)
            val luma = (avgR * 299 + avgG * 587 + avgB * 114) / 1000
            val packed = (0xFF shl 24) or (avgR shl 16) or (avgG shl 8) or avgB
            return enhanceGlowColor(packed) to luma
        }

        // Probe outer edge strip; if cinema letterbox/pillarbox black bar detected, probe inner video zone
        val (outerTop, outerTopLuma) = avgZoneColor(0.10f, 0.02f, 0.90f, 0.14f)
        val topColor = if (outerTopLuma >= 18) outerTop else avgZoneColor(0.12f, 0.16f, 0.88f, 0.30f).first

        val (outerBottom, outerBottomLuma) = avgZoneColor(0.10f, 0.86f, 0.90f, 0.98f)
        val bottomColor = if (outerBottomLuma >= 18) outerBottom else avgZoneColor(0.12f, 0.70f, 0.88f, 0.84f).first

        val (outerLeft, outerLeftLuma) = avgZoneColor(0.02f, 0.14f, 0.14f, 0.86f)
        val leftColor = if (outerLeftLuma >= 18) outerLeft else avgZoneColor(0.16f, 0.18f, 0.28f, 0.82f).first

        val (outerRight, outerRightLuma) = avgZoneColor(0.86f, 0.14f, 0.98f, 0.86f)
        val rightColor = if (outerRightLuma >= 18) outerRight else avgZoneColor(0.72f, 0.18f, 0.84f, 0.82f).first

        val accent = avgZoneColor(0.28f, 0.28f, 0.72f, 0.72f).first
        return HaloEdgePalette(topColor, rightColor, bottomColor, leftColor, accent)
    }

    fun extractFromBitmap(bitmap: Bitmap): HaloEdgePalette? {
        if (bitmap.isRecycled || bitmap.width <= 2 || bitmap.height <= 2) return null
        val w = bitmap.width
        val h = bitmap.height
        val pixels = IntArray(w * h)
        bitmap.getPixels(pixels, 0, w, 0, 0, w, h)
        if (isFrameNearBlack(pixels)) return null
        return extractEdgePaletteFromPixels(pixels, w, h)
    }

    /**
     * Extracts two harmonious vibrant colors from track/album artwork pixels to paint Music Pulse aura.
     */
    fun extractPaletteFromArtworkPixels(pixels: IntArray, width: Int, height: Int): HaloEdgePalette {
        if (pixels.isEmpty() || width <= 0 || height <= 0) return DEFAULT_SPECTRUM_PALETTE
        val hueBuckets = 12
        val weightSums = FloatArray(hueBuckets)
        val rSums = FloatArray(hueBuckets)
        val gSums = FloatArray(hueBuckets)
        val bSums = FloatArray(hueBuckets)

        val step = max(1, pixels.size / 256)
        var idx = 0
        while (idx < pixels.size) {
            val c = pixels[idx]
            val r = ((c ushr 16) and 0xFF) / 255f
            val g = ((c ushr 8) and 0xFF) / 255f
            val b = (c and 0xFF) / 255f
            val hsv = rgbToHsv(r, g, b)
            val sat = hsv[1]
            val valBr = hsv[2]
            if (valBr in 0.14f..0.95f && sat >= 0.18f) {
                val bucket = ((hsv[0] / 360f) * hueBuckets).toInt().coerceIn(0, hueBuckets - 1)
                val w = sat * sat * (0.4f + valBr)
                weightSums[bucket] += w
                rSums[bucket] += r * w
                gSums[bucket] += g * w
                bSums[bucket] += b * w
            }
            idx += step
        }

        val sortedBuckets = (0 until hueBuckets)
            .filter { weightSums[it] > 0.05f }
            .sortedByDescending { weightSums[it] }

        if (sortedBuckets.isEmpty()) {
            return extractEdgePaletteFromPixels(pixels, width, height)
        }

        fun bucketColor(bIdx: Int): Int {
            val w = weightSums[bIdx].coerceAtLeast(0.001f)
            val rr = (rSums[bIdx] / w * 255f).roundToInt().coerceIn(0, 255)
            val gg = (gSums[bIdx] / w * 255f).roundToInt().coerceIn(0, 255)
            val bb = (bSums[bIdx] / w * 255f).roundToInt().coerceIn(0, 255)
            return enhanceGlowColor((0xFF shl 24) or (rr shl 16) or (gg shl 8) or bb)
        }

        val primary = bucketColor(sortedBuckets.first())
        val distinctSecondaryIdx = sortedBuckets.drop(1).firstOrNull { cand ->
            val diff = abs(cand - sortedBuckets.first())
            min(diff, hueBuckets - diff) >= 2
        } ?: sortedBuckets.getOrNull(1)
        val secondary = if (distinctSecondaryIdx != null) {
            bucketColor(distinctSecondaryIdx)
        } else {
            shiftHue(primary, 38f)
        }

        return HaloEdgePalette(
            top = primary,
            right = lerpColor(primary, secondary, 0.35f),
            bottom = secondary,
            left = lerpColor(secondary, primary, 0.35f),
            accent = primary
        )
    }

    fun extractFromArtworkBitmap(bitmap: Bitmap): HaloEdgePalette {
        if (bitmap.isRecycled || bitmap.width <= 2 || bitmap.height <= 2) return DEFAULT_SPECTRUM_PALETTE
        val targetW = min(bitmap.width, 32)
        val targetH = min(bitmap.height, 32)
        val scaled = if (bitmap.width > targetW || bitmap.height > targetH) {
            Bitmap.createScaledBitmap(bitmap, targetW, targetH, true)
        } else {
            bitmap
        }
        val pixels = IntArray(scaled.width * scaled.height)
        scaled.getPixels(pixels, 0, scaled.width, 0, 0, scaled.width, scaled.height)
        val palette = extractPaletteFromArtworkPixels(pixels, scaled.width, scaled.height)
        if (scaled !== bitmap) scaled.recycle()
        return palette
    }

    /**
     * Frame-rate independent colour smoothing (exponential approach).
     * [responseSec] is the time to cover most of the distance to the target color.
     */
    fun smoothColor(from: Int, to: Int, dtSec: Float, responseSec: Float): Int {
        val factor = (1f - kotlin.math.exp(-dtSec / responseSec.coerceAtLeast(0.001f))).coerceIn(0f, 1f)
        return lerpColor(from, to, factor)
    }

    /**
     * Normalised 0..1 visual difference between two edge palettes.
     * Callers use it to detect scene cuts / bright flashes for glow energy.
     */
    fun paletteDistance(a: HaloEdgePalette, b: HaloEdgePalette): Float {
        fun dist(c1: Int, c2: Int): Int {
            val dr = kotlin.math.abs(((c1 ushr 16) and 0xFF) - ((c2 ushr 16) and 0xFF))
            val dg = kotlin.math.abs(((c1 ushr 8) and 0xFF) - ((c2 ushr 8) and 0xFF))
            val db = kotlin.math.abs((c1 and 0xFF) - (c2 and 0xFF))
            return (dr + dg + db) / 3
        }
        val avg = (dist(a.top, b.top) + dist(a.right, b.right) + dist(a.bottom, b.bottom) + dist(a.left, b.left)) / 4
        return (avg / 255f).coerceIn(0f, 1f)
    }

    fun lerpColor(c1: Int, c2: Int, t: Float): Int {
        val f = t.coerceIn(0f, 1f)
        val a = (((c1 ushr 24) and 0xFF) + (((c2 ushr 24) and 0xFF) - ((c1 ushr 24) and 0xFF)) * f).roundToInt().coerceIn(0, 255)
        val r = (((c1 ushr 16) and 0xFF) + (((c2 ushr 16) and 0xFF) - ((c1 ushr 16) and 0xFF)) * f).roundToInt().coerceIn(0, 255)
        val g = (((c1 ushr 8) and 0xFF) + (((c2 ushr 8) and 0xFF) - ((c1 ushr 8) and 0xFF)) * f).roundToInt().coerceIn(0, 255)
        val b = ((c1 and 0xFF) + ((c2 and 0xFF) - (c1 and 0xFF)) * f).roundToInt().coerceIn(0, 255)
        return (a shl 24) or (r shl 16) or (g shl 8) or b
    }

    fun withAlpha(color: Int, alpha: Int): Int {
        return ((alpha.coerceIn(0, 255)) shl 24) or (color and 0x00FFFFFF)
    }

    private fun enhanceGlowColor(argb: Int): Int {
        val r = ((argb ushr 16) and 0xFF) / 255f
        val g = ((argb ushr 8) and 0xFF) / 255f
        val b = (argb and 0xFF) / 255f
        val hsv = rgbToHsv(r, g, b)
        hsv[1] = if (hsv[1] > 0.08f) (hsv[1] * 1.28f).coerceIn(0.28f, 0.96f) else hsv[1]
        hsv[2] = hsv[2].coerceIn(0.24f, 0.90f)
        return hsvToArgb(hsv[0], hsv[1], hsv[2])
    }

    private fun shiftHue(argb: Int, deltaDeg: Float): Int {
        val r = ((argb ushr 16) and 0xFF) / 255f
        val g = ((argb ushr 8) and 0xFF) / 255f
        val b = (argb and 0xFF) / 255f
        val hsv = rgbToHsv(r, g, b)
        hsv[0] = ((hsv[0] + deltaDeg) % 360f + 360f) % 360f
        return hsvToArgb(hsv[0], hsv[1].coerceAtLeast(0.45f), hsv[2].coerceIn(0.35f, 0.88f))
    }

    private fun rgbToHsv(r: Float, g: Float, b: Float): FloatArray {
        val maxC = max(r, max(g, b))
        val minC = min(r, min(g, b))
        val delta = maxC - minC
        val h = when {
            delta < 1e-5f -> 0f
            maxC == r -> 60f * (((g - b) / delta) % 6f)
            maxC == g -> 60f * (((b - r) / delta) + 2f)
            else -> 60f * (((r - g) / delta) + 4f)
        }.let { if (it < 0f) it + 360f else it }
        val s = if (maxC < 1e-5f) 0f else delta / maxC
        return floatArrayOf(h, s, maxC)
    }

    private fun hsvToArgb(h: Float, s: Float, v: Float): Int {
        val c = v * s
        val x = c * (1f - abs(((h / 60f) % 2f) - 1f))
        val m = v - c
        val (rf, gf, bf) = when {
            h < 60f -> Triple(c, x, 0f)
            h < 120f -> Triple(x, c, 0f)
            h < 180f -> Triple(0f, c, x)
            h < 240f -> Triple(0f, x, c)
            h < 300f -> Triple(x, 0f, c)
            else -> Triple(c, 0f, x)
        }
        val r = ((rf + m) * 255f).roundToInt().coerceIn(0, 255)
        val g = ((gf + m) * 255f).roundToInt().coerceIn(0, 255)
        val b = ((bf + m) * 255f).roundToInt().coerceIn(0, 255)
        return (0xFF shl 24) or (r shl 16) or (g shl 8) or b
    }
}

/**
 * Lightweight on-device tempo tracker for ondwave Halo.
 *
 * It watches visual change onsets (scene cuts, flashes, colour hits) from the live frame
 * sampler, autocorrelates the last few seconds of onsets and reports an estimated tempo.
 * It falls back softly (low confidence) when no clear rhythm is found.
 * No audio capture, no microphone, no recording permission.
 */
class HaloBeatTracker {
    private val capacity = 192
    private val samples = FloatArray(capacity)
    private var head = 0
    private var count = 0
    private var envelope = 0f
    private var lastOnsetMs = 0L
    private var lastComputeMs = 0L
    private var onsetPending = false
    private var smoothedBpm = 0f

    /** Estimated tempo in beats per minute (0 when unknown). */
    var bpm: Float = 0f
        private set

    /** 0..1 how sure the tracker is about [bpm]. */
    var confidence: Float = 0f
        private set

    fun clear() {
        for (i in 0 until capacity) samples[i] = 0f
        head = 0
        count = 0
        envelope = 0f
        lastOnsetMs = 0L
        lastComputeMs = 0L
        onsetPending = false
        smoothedBpm = 0f
        bpm = 0f
        confidence = 0f
    }

    /**
     * Feed one visual change amount (0..1) from the live frame loop, about 30 times a second.
     */
    fun push(energy: Float, nowMs: Long) {
        val e = energy.coerceIn(0f, 1f)
        val flux = max(0f, e - envelope)
        envelope = envelope * 0.82f + e * 0.18f
        samples[head] = flux
        head = (head + 1) % capacity
        if (count < capacity) count++
        if (flux > 0.10f && nowMs - lastOnsetMs > 200L) {
            lastOnsetMs = nowMs
            onsetPending = true
        }
        if (nowMs - lastComputeMs >= 500L && count >= 64) {
            lastComputeMs = nowMs
            estimateTempo()
        }
    }

    /** True once after a strong onset; callers use it to re-phase the beat pulse. */
    fun consumeOnset(): Boolean {
        val v = onsetPending
        onsetPending = false
        return v
    }

    private fun sampleAt(index: Int): Float {
        val start = if (count < capacity) 0 else head
        return samples[(start + index) % capacity]
    }

    private fun estimateTempo() {
        val n = count
        if (n < 64) return
        var mean = 0f
        for (i in 0 until n) mean += sampleAt(i)
        mean /= n.toFloat()
        var norm = 0f
        for (i in 0 until n) {
            val v = sampleAt(i) - mean
            norm += v * v
        }
        if (norm <= 1e-4f) {
            confidence *= 0.8f
            return
        }
        // Frame spacing is about 1/30 s, so lags 9..34 cover roughly 53..200 bpm.
        val minLag = 9
        val maxLag = 34
        var bestLag = 0
        var bestScore = 0f
        for (lag in minLag..maxLag) {
            if (lag >= n) break
            var sum = 0f
            for (i in 0 until n - lag) {
                sum += (sampleAt(i) - mean) * (sampleAt(i + lag) - mean)
            }
            val score = sum / norm
            if (score > bestScore) {
                bestScore = score
                bestLag = lag
            }
        }
        if (bestLag > 0 && bestScore > 0.18f) {
            var candidate = 60f / (bestLag * (1f / 30f))
            while (candidate > 150f) candidate /= 2f
            while (candidate < 70f) candidate *= 2f
            smoothedBpm = if (smoothedBpm <= 0f) candidate else smoothedBpm * 0.75f + candidate * 0.25f
            bpm = smoothedBpm
            confidence = bestScore.coerceIn(0f, 1f)
        } else {
            confidence *= 0.8f
            if (confidence < 0.05f) {
                confidence = 0f
                bpm = 0f
                smoothedBpm = 0f
            }
        }
    }
}

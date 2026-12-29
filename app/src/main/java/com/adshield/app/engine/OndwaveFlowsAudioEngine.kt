package com.adshield.app.engine

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.Voice
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale
import java.util.UUID
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.sin

/**
 * Local UI Earcon synthesizer, multi-voice assistant preferences, safe system-beep suppressor,
 * and persistent Flows command history store (zero external assets, zero cloud/API cost).
 */
object OndwaveFlowsAudioEngine {

    private const val PREFS_NAME = "ondwave_flows_audio_prefs"
    private const val KEY_VOICE_REPLY = "flows_voice_reply_enabled"
    private const val KEY_CHIMES_ENABLED = "flows_modern_chimes_enabled"
    private const val KEY_SILENCE_SYS_BEEP = "flows_silence_system_beep"
    private const val KEY_SAVE_HISTORY = "flows_save_request_history"
    private const val KEY_AUTO_LISTEN = "flows_auto_listen_overlay"
    private const val KEY_WAKE_WORD_ENABLED = "flows_wake_word_enabled"
    private const val KEY_WAKE_WORD_PHRASE = "flows_wake_word_phrase_id"
    private const val KEY_VOICE_PRESET = "flows_voice_preset_id"
    private const val KEY_SYSTEM_VOICE_NAME = "flows_system_voice_name"
    private const val KEY_SPEECH_RATE = "flows_speech_rate"
    private const val KEY_HISTORY_JSON = "flows_request_history_json"
    private const val MAX_HISTORY_ITEMS = 200
    private const val SAMPLE_RATE = 44100

    private val mainHandler: Handler by lazy { Handler(Looper.getMainLooper()) }
    private var mutedStreamMusicByUs = false
    private var mutedStreamSystemByUs = false

    enum class VoicePreset(
        val id: String,
        val label: String,
        val subtitle: String,
        val targetGender: String,
        val pitch: Float,
        val rateMult: Float
    ) {
        DEFAULT("default", "System Default", "Device voice", "any", 1.0f, 1.0f),
        FEMALE_NATURAL("female_natural", "Aria · Female", "Natural & calm", "female", 1.04f, 0.98f),
        FEMALE_BRIGHT("female_bright", "Nova · Female", "Crisp & upbeat", "female", 1.14f, 1.06f),
        MALE_WARM("male_warm", "Orion · Male", "Warm & steady", "male", 0.88f, 0.98f),
        MALE_DEEP("male_deep", "Atlas · Male", "Deep & calm", "male", 0.78f, 0.93f);

        companion object {
            fun fromId(id: String?): VoicePreset =
                values().firstOrNull { it.id.equals(id, ignoreCase = true) } ?: DEFAULT
        }
    }

    data class FlowsAudioSettings(
        val voiceReplyEnabled: Boolean = true,
        val modernChimesEnabled: Boolean = true,
        val silenceSystemBeep: Boolean = true,
        val saveFlowsHistory: Boolean = true,
        val autoListenOverlay: Boolean = true,
        val wakeWordEnabled: Boolean = false,
        val wakeWordPhrase: OndwaveWakeWordEngine.WakePhrase = OndwaveWakeWordEngine.WakePhrase.HEY_FLOWS,
        val voicePreset: VoicePreset = VoicePreset.DEFAULT,
        val systemVoiceName: String = "",
        val speechRate: Float = 1.0f
    )

    data class FlowsHistoryEntry(
        val id: String = UUID.randomUUID().toString().take(8),
        val inputText: String,
        val source: String,
        val summary: String,
        val host: String,
        val outcome: String,
        val timestampMs: Long
    )

    fun loadSettings(context: Context): FlowsAudioSettings {
        val p = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return FlowsAudioSettings(
            voiceReplyEnabled = p.getBoolean(KEY_VOICE_REPLY, true),
            modernChimesEnabled = p.getBoolean(KEY_CHIMES_ENABLED, true),
            silenceSystemBeep = p.getBoolean(KEY_SILENCE_SYS_BEEP, true),
            saveFlowsHistory = p.getBoolean(KEY_SAVE_HISTORY, true),
            autoListenOverlay = p.getBoolean(KEY_AUTO_LISTEN, true),
            // Force false until dedicated offline KWS engine (sherpa-onnx) ships; avoids SpeechRecognizer restart loops.
            wakeWordEnabled = false,
            wakeWordPhrase = OndwaveWakeWordEngine.WakePhrase.fromId(
                p.getString(KEY_WAKE_WORD_PHRASE, OndwaveWakeWordEngine.WakePhrase.HEY_FLOWS.id)
            ),
            voicePreset = VoicePreset.fromId(p.getString(KEY_VOICE_PRESET, VoicePreset.DEFAULT.id)),
            systemVoiceName = p.getString(KEY_SYSTEM_VOICE_NAME, "").orEmpty(),
            speechRate = p.getFloat(KEY_SPEECH_RATE, 1.0f).coerceIn(0.75f, 1.4f)
        )
    }

    fun saveSettings(context: Context, settings: FlowsAudioSettings) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit()
            .putBoolean(KEY_VOICE_REPLY, settings.voiceReplyEnabled)
            .putBoolean(KEY_CHIMES_ENABLED, settings.modernChimesEnabled)
            .putBoolean(KEY_SILENCE_SYS_BEEP, settings.silenceSystemBeep)
            .putBoolean(KEY_SAVE_HISTORY, settings.saveFlowsHistory)
            .putBoolean(KEY_AUTO_LISTEN, settings.autoListenOverlay)
            .putBoolean(KEY_WAKE_WORD_ENABLED, settings.wakeWordEnabled)
            .putString(KEY_WAKE_WORD_PHRASE, settings.wakeWordPhrase.id)
            .putString(KEY_VOICE_PRESET, settings.voicePreset.id)
            .putString(KEY_SYSTEM_VOICE_NAME, settings.systemVoiceName)
            .putFloat(KEY_SPEECH_RATE, settings.speechRate.coerceIn(0.75f, 1.4f))
            .apply()
    }

    // --- Modern Synthesized Glass Chimes (zero MP3 assets, silky harmonic envelopes) ---

    fun playListenStartChime(context: Context, force: Boolean = false) {
        if (!force && !loadSettings(context).modernChimesEnabled) return
        // Soft ascending glass two-note shimmer (C5 -> E5)
        playNotesAsync(
            notes = listOf(
                Triple(523.25, 0, 95),
                Triple(659.25, 42, 130)
            ),
            gain = 0.16
        )
    }

    fun playSuccessChime(context: Context, force: Boolean = false) {
        if (!force && !loadSettings(context).modernChimesEnabled) return
        // Warm airy chord resolve (E5 -> G5 -> B5)
        playNotesAsync(
            notes = listOf(
                Triple(659.25, 0, 95),
                Triple(783.99, 44, 115),
                Triple(987.77, 86, 155)
            ),
            gain = 0.14
        )
    }

    fun playSoftDismissChime(context: Context, force: Boolean = false) {
        if (!force && !loadSettings(context).modernChimesEnabled) return
        // Gentle muted descending note (E4 -> C4)
        playNotesAsync(
            notes = listOf(
                Triple(392.00, 0, 70),
                Triple(329.63, 38, 105)
            ),
            gain = 0.10
        )
    }

    private fun playNotesAsync(notes: List<Triple<Double, Int, Int>>, gain: Double) {
        Thread {
            runCatching {
                val totalMs = notes.maxOfOrNull { it.second + it.third } ?: 160
                val sampleCount = (SAMPLE_RATE * totalMs) / 1000
                val pcm = ShortArray(sampleCount)
                for ((freq, startMs, durMs) in notes) {
                    val startSample = (SAMPLE_RATE * startMs) / 1000
                    val durSamples = (SAMPLE_RATE * durMs) / 1000
                    val attack = (SAMPLE_RATE * 0.008).toInt().coerceAtLeast(1)
                    for (i in 0 until durSamples) {
                        val idx = startSample + i
                        if (idx >= sampleCount) break
                        val t = i.toDouble() / SAMPLE_RATE
                        val env = if (i < attack) {
                            i.toDouble() / attack
                        } else {
                            exp(-4.6 * (i - attack).toDouble() / durSamples.coerceAtLeast(1))
                        }
                        // Fundamental sine + gentle second harmonic for velvety glass warmth
                        val wave = sin(2.0 * PI * freq * t) * 0.78 + sin(2.0 * PI * freq * 2.0 * t) * 0.22
                        val sample = (wave * env * gain * Short.MAX_VALUE).toInt()
                        val mixed = pcm[idx].toInt() + sample
                        pcm[idx] = mixed.coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
                    }
                }
                val attr = AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build()
                val fmt = AudioFormat.Builder()
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setSampleRate(SAMPLE_RATE)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                    .build()
                val track = AudioTrack.Builder()
                    .setAudioAttributes(attr)
                    .setAudioFormat(fmt)
                    .setTransferMode(AudioTrack.MODE_STATIC)
                    .setBufferSizeInBytes(pcm.size * 2)
                    .build()
                track.write(pcm, 0, pcm.size)
                track.play()
                Thread.sleep((totalMs + 45).toLong())
                track.stop()
                track.release()
            }
        }.start()
    }

    // --- Safe temporary suppressor for harsh Android SpeechRecognizer earcon beep ---

    fun muteSystemBeepBriefly(context: Context) {
        if (!loadSettings(context).silenceSystemBeep) return
        runCatching {
            val am = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.M) {
                var mutedAny = false
                if (!am.isStreamMute(AudioManager.STREAM_MUSIC) && !mutedStreamMusicByUs) {
                    runCatching {
                        am.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_MUTE, 0)
                        mutedStreamMusicByUs = true
                        mutedAny = true
                    }
                }
                if (!am.isStreamMute(AudioManager.STREAM_SYSTEM) && !mutedStreamSystemByUs) {
                    runCatching {
                        am.adjustStreamVolume(AudioManager.STREAM_SYSTEM, AudioManager.ADJUST_MUTE, 0)
                        mutedStreamSystemByUs = true
                        mutedAny = true
                    }
                }
                if (mutedAny) {
                    mainHandler.postDelayed({ restoreSystemBeep(context) }, 420L)
                }
            }
        }
    }

    fun restoreSystemBeep(context: Context) {
        val unmuteMusic = mutedStreamMusicByUs
        val unmuteSystem = mutedStreamSystemByUs
        if (!unmuteMusic && !unmuteSystem) return
        mutedStreamMusicByUs = false
        mutedStreamSystemByUs = false
        runCatching {
            val am = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.M) {
                if (unmuteMusic) {
                    runCatching { am.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_UNMUTE, 0) }
                }
                if (unmuteSystem) {
                    runCatching { am.adjustStreamVolume(AudioManager.STREAM_SYSTEM, AudioManager.ADJUST_UNMUTE, 0) }
                }
            }
        }
    }

    // --- Multi-Voice Selector (matches real installed Android TTS voices + pitch/rate tuning) ---

    fun guessVoiceGender(voiceName: String): String {
        val low = voiceName.lowercase(Locale.ROOT)
        return when {
            low.contains("female") || low.contains("woman") ||
                Regex("""(?:^|[-_])(sfg|tpc|iom|iol|tpf|iog|sfa|sfc|ena|enf)(?:[-_]|$)""").containsMatchIn(low) -> "female"
            low.contains("male") || low.contains("man") ||
                Regex("""(?:^|[-_])(rjs|iob|sfb|tpd|tpe|enm|sfd)(?:[-_]|$)""").containsMatchIn(low) -> "male"
            else -> "unknown"
        }
    }

    fun applyVoiceSettingsToTts(tts: TextToSpeech, settings: FlowsAudioSettings) {
        runCatching {
            tts.setPitch(settings.voicePreset.pitch)
            tts.setSpeechRate((settings.speechRate * settings.voicePreset.rateMult).coerceIn(0.65f, 1.8f))
            val voices = tts.voices ?: return@runCatching
            if (settings.systemVoiceName.isNotBlank()) {
                voices.firstOrNull { it.name == settings.systemVoiceName }?.let {
                    tts.voice = it
                    return@runCatching
                }
            }
            if (settings.voicePreset.targetGender != "any") {
                val loc = Locale.getDefault()
                val sameLang = voices.filter { it.locale.language == loc.language && !it.isNetworkConnectionRequired }
                    .ifEmpty { voices.filter { it.locale.language == loc.language } }
                val match = sameLang.firstOrNull { guessVoiceGender(it.name) == settings.voicePreset.targetGender }
                if (match != null) {
                    tts.voice = match
                }
            }
        }
    }

    fun listInstalledLocalVoices(tts: TextToSpeech?): List<Pair<String, String>> {
        val voices: Set<Voice> = runCatching { tts?.voices.orEmpty() }.getOrDefault(emptySet())
        val lang = Locale.getDefault().language
        val candidates = voices.filter { it.locale.language == lang || it.locale.language == "en" }
            .sortedWith(compareBy({ it.isNetworkConnectionRequired }, { it.name }))
            .take(8)
        return candidates.mapIndexed { idx, v ->
            val g = guessVoiceGender(v.name)
            val gLabel = when (g) {
                "female" -> "Female"
                "male" -> "Male"
                else -> "Voice ${idx + 1}"
            }
            val region = v.locale.displayCountry.ifBlank { v.locale.language.uppercase(Locale.ROOT) }
            val offline = if (!v.isNetworkConnectionRequired) " · On-device" else ""
            v.name to "$gLabel · $region$offline"
        }
    }

    /**
     * Generates warm, natural spoken confirmations ("Opened YouTube", "Muted the video", etc.).
     */
    fun buildSpokenConfirmation(intent: OndwaveVoiceCommandEngine.VoiceIntent): String {
        return when (intent) {
            is OndwaveVoiceCommandEngine.VoiceIntent.OpenUrl -> {
                val host = OndwaveFlowEngine.extractHostAndPath(intent.url)?.first.orEmpty()
                val friendly = host.substringBefore('.').replaceFirstChar { it.titlecase(Locale.ROOT) }
                if (friendly.isNotBlank()) "Opened $friendly" else "Opened website"
            }
            is OndwaveVoiceCommandEngine.VoiceIntent.SearchWeb -> "Searching ${intent.site} for ${intent.query}"
            is OndwaveVoiceCommandEngine.VoiceIntent.SetVideoSpeed -> "Speed set to ${intent.speed} x"
            is OndwaveVoiceCommandEngine.VoiceIntent.MediaControl -> when (intent.cmd) {
                OndwaveVoiceCommandEngine.MediaCommand.MUTE -> "Muted audio"
                OndwaveVoiceCommandEngine.MediaCommand.UNMUTE -> "Unmuted audio"
                OndwaveVoiceCommandEngine.MediaCommand.PLAY -> "Playing"
                OndwaveVoiceCommandEngine.MediaCommand.PAUSE -> "Paused"
                OndwaveVoiceCommandEngine.MediaCommand.FULLSCREEN -> "Toggled fullscreen"
                OndwaveVoiceCommandEngine.MediaCommand.TOGGLE -> "Toggled playback"
                OndwaveVoiceCommandEngine.MediaCommand.NEXT_TRACK -> "Next track"
                OndwaveVoiceCommandEngine.MediaCommand.PREV_TRACK -> "Previous track"
                OndwaveVoiceCommandEngine.MediaCommand.SKIP_AD -> "Skipped ad"
                OndwaveVoiceCommandEngine.MediaCommand.CAPTIONS -> "Toggled captions"
                OndwaveVoiceCommandEngine.MediaCommand.LOOP -> "Toggled loop"
                OndwaveVoiceCommandEngine.MediaCommand.THEATER -> "Toggled theater view"
                OndwaveVoiceCommandEngine.MediaCommand.RESTART -> "Restarted playback"
            }
            is OndwaveVoiceCommandEngine.VoiceIntent.Navigate -> when (intent.cmd) {
                OndwaveVoiceCommandEngine.NavCommand.BACK -> "Went back"
                OndwaveVoiceCommandEngine.NavCommand.FORWARD -> "Went forward"
                OndwaveVoiceCommandEngine.NavCommand.RELOAD -> "Reloaded page"
                OndwaveVoiceCommandEngine.NavCommand.HARD_RELOAD -> "Force reloaded page"
                OndwaveVoiceCommandEngine.NavCommand.STOP_LOADING -> "Stopped loading"
                OndwaveVoiceCommandEngine.NavCommand.HOME -> "Opened home"
            }
            is OndwaveVoiceCommandEngine.VoiceIntent.OpenFeature -> intent.label
            is OndwaveVoiceCommandEngine.VoiceIntent.SwitchSearchEngine -> "Switched search to ${intent.displayName}"
            is OndwaveVoiceCommandEngine.VoiceIntent.SearchCurrentSite -> "Searching this page for ${intent.query}"
            is OndwaveVoiceCommandEngine.VoiceIntent.SetWakeWordEnabled -> if (intent.enabled) "Wake word on" else "Wake word off"
            is OndwaveVoiceCommandEngine.VoiceIntent.SetDarkTheme -> if (intent.dark) "Night mode turned on" else "Day mode turned on"
            is OndwaveVoiceCommandEngine.VoiceIntent.SetShieldEnabled -> if (intent.enabled) "Shield enabled" else "Shield paused"
            is OndwaveVoiceCommandEngine.VoiceIntent.SetHaloMode -> "Halo ${intent.mode.label} active"
            OndwaveVoiceCommandEngine.VoiceIntent.CleanAndCopyLink -> "Clean link copied"
            OndwaveVoiceCommandEngine.VoiceIntent.BurnCurrentSite -> "Cleared cookies and site data"
            OndwaveVoiceCommandEngine.VoiceIntent.OpenReaderMode -> "Opened Reader Mode"
            OndwaveVoiceCommandEngine.VoiceIntent.SaveEpochSnapshot -> "Saved an Epoch snapshot"
            OndwaveVoiceCommandEngine.VoiceIntent.WatchCurrentPage -> "Pinned this page in Epoch"
            else -> intent.confirmationLabel
        }
    }

    // --- Flows Request History Persistence (shown in History -> Flows tab!) ---

    fun recordRequestHistory(
        context: Context,
        inputText: String,
        source: String,
        summary: String,
        host: String,
        outcome: String,
        nowMs: Long = System.currentTimeMillis()
    ) {
        if (!loadSettings(context).saveFlowsHistory) return
        val cleanInput = inputText.trim().take(200)
        if (cleanInput.isBlank()) return
        val entry = FlowsHistoryEntry(
            inputText = cleanInput,
            source = source,
            summary = summary.take(180),
            host = host.take(80),
            outcome = outcome,
            timestampMs = nowMs
        )
        val merged = (listOf(entry) + loadRequestHistory(context)).take(MAX_HISTORY_ITEMS)
        saveRequestHistory(context, merged)
    }

    fun loadRequestHistory(context: Context): List<FlowsHistoryEntry> {
        val raw = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_HISTORY_JSON, null) ?: return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            buildList {
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    val inp = o.optString("inputText", "").trim()
                    if (inp.isBlank()) continue
                    add(
                        FlowsHistoryEntry(
                            id = o.optString("id", UUID.randomUUID().toString().take(8)),
                            inputText = inp,
                            source = o.optString("source", "typed"),
                            summary = o.optString("summary", ""),
                            host = o.optString("host", ""),
                            outcome = o.optString("outcome", "done"),
                            timestampMs = o.optLong("timestampMs", 0L)
                        )
                    )
                }
            }
        }.getOrDefault(emptyList())
    }

    fun deleteRequestHistoryItem(context: Context, entryId: String) {
        saveRequestHistory(context, loadRequestHistory(context).filterNot { it.id == entryId })
    }

    fun clearRequestHistory(context: Context) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit()
            .remove(KEY_HISTORY_JSON)
            .apply()
    }

    private fun saveRequestHistory(context: Context, items: List<FlowsHistoryEntry>) {
        val arr = JSONArray()
        items.take(MAX_HISTORY_ITEMS).forEach { e ->
            arr.put(JSONObject().apply {
                put("id", e.id)
                put("inputText", e.inputText)
                put("source", e.source)
                put("summary", e.summary)
                put("host", e.host)
                put("outcome", e.outcome)
                put("timestampMs", e.timestampMs)
            })
        }
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit()
            .putString(KEY_HISTORY_JSON, arr.toString())
            .apply()
    }
}

package com.adshield.app.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class OndwaveFlowsAudioEngineTest {

    @Test
    fun `buildSpokenConfirmation phrases site opens and actions naturally`() {
        val openYt = OndwaveFlowsAudioEngine.buildSpokenConfirmation(
            OndwaveVoiceCommandEngine.VoiceIntent.OpenUrl("https://m.youtube.com")
        )
        assertEquals("Opened Youtube", openYt)

        val search = OndwaveFlowsAudioEngine.buildSpokenConfirmation(
            OndwaveVoiceCommandEngine.VoiceIntent.SearchWeb("YouTube", "lo-fi", "https://m.youtube.com/results?search_query=lo-fi")
        )
        assertEquals("Searching YouTube for lo-fi", search)

        val mute = OndwaveFlowsAudioEngine.buildSpokenConfirmation(
            OndwaveVoiceCommandEngine.VoiceIntent.MediaControl(OndwaveVoiceCommandEngine.MediaCommand.MUTE)
        )
        assertEquals("Muted audio", mute)
    }

    @Test
    fun `guessVoiceGender classifies common Android TTS voice tokens`() {
        assertEquals("female", OndwaveFlowsAudioEngine.guessVoiceGender("en-us-x-sfg-local"))
        assertEquals("female", OndwaveFlowsAudioEngine.guessVoiceGender("en-in-x-ena-local"))
        assertEquals("male", OndwaveFlowsAudioEngine.guessVoiceGender("en-gb-x-rjs-local"))
        assertEquals("male", OndwaveFlowsAudioEngine.guessVoiceGender("en-us-x-iob-network"))
        assertEquals("unknown", OndwaveFlowsAudioEngine.guessVoiceGender("custom-voice-42"))
    }

    @Test
    fun `voice preset lookup falls back safely to default`() {
        assertEquals(OndwaveFlowsAudioEngine.VoicePreset.FEMALE_NATURAL, OndwaveFlowsAudioEngine.VoicePreset.fromId("female_natural"))
        assertEquals(OndwaveFlowsAudioEngine.VoicePreset.MALE_DEEP, OndwaveFlowsAudioEngine.VoicePreset.fromId("male_deep"))
        assertEquals(OndwaveFlowsAudioEngine.VoicePreset.DEFAULT, OndwaveFlowsAudioEngine.VoicePreset.fromId("nonexistent"))
        assertTrue(OndwaveFlowsAudioEngine.VoicePreset.MALE_WARM.pitch < OndwaveFlowsAudioEngine.VoicePreset.FEMALE_BRIGHT.pitch)
    }
}

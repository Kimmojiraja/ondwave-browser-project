package com.adshield.app.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class OndwaveVoiceCommandEngineTest {

    @Test
    fun `parses flow master and builder commands locally`() {
        assertEquals(OndwaveVoiceCommandEngine.VoiceIntent.SetFlowsMaster(false), OndwaveVoiceCommandEngine.parseCommand("Pause all flows"))
        assertEquals(OndwaveVoiceCommandEngine.VoiceIntent.SetFlowsMaster(true), OndwaveVoiceCommandEngine.parseCommand("resume flows"))
        assertEquals(OndwaveVoiceCommandEngine.VoiceIntent.OpenCreateFlow, OndwaveVoiceCommandEngine.parseCommand("create a flow"))
    }

    @Test
    fun `parses focus lock duration and midnight commands`() {
        val oneHour = OndwaveVoiceCommandEngine.parseCommand("lock focus for 1 hour") as OndwaveVoiceCommandEngine.VoiceIntent.FocusLockFor
        assertEquals(3_600_000L, oneHour.durationMs)
        val thirtyMin = OndwaveVoiceCommandEngine.parseCommand("focus 30 min") as OndwaveVoiceCommandEngine.VoiceIntent.FocusLockFor
        assertEquals(1_800_000L, thirtyMin.durationMs)
        val midnight = OndwaveVoiceCommandEngine.parseCommand("focus lock until midnight") as OndwaveVoiceCommandEngine.VoiceIntent.FocusLockFor
        assertTrue(midnight.untilMidnight)
    }

    @Test
    fun `parses playback speed, reading, theme, and privacy commands`() {
        assertEquals(OndwaveVoiceCommandEngine.VoiceIntent.SetVideoSpeed(1.5), OndwaveVoiceCommandEngine.parseCommand("speed 1.5x"))
        assertEquals(OndwaveVoiceCommandEngine.VoiceIntent.SetVideoSpeed(2.0), OndwaveVoiceCommandEngine.parseCommand("double speed"))
        assertEquals(OndwaveVoiceCommandEngine.VoiceIntent.HideShortForm, OndwaveVoiceCommandEngine.parseCommand("hide reels"))
        assertEquals(OndwaveVoiceCommandEngine.VoiceIntent.RemoveClutter, OndwaveVoiceCommandEngine.parseCommand("remove popups"))
        assertEquals(OndwaveVoiceCommandEngine.VoiceIntent.OpenReaderMode, OndwaveVoiceCommandEngine.parseCommand("open reader mode"))
        assertEquals(OndwaveVoiceCommandEngine.VoiceIntent.SetDarkTheme(true), OndwaveVoiceCommandEngine.parseCommand("dark mode"))
        assertEquals(OndwaveVoiceCommandEngine.VoiceIntent.SetDarkTheme(false), OndwaveVoiceCommandEngine.parseCommand("light mode"))
        assertEquals(OndwaveVoiceCommandEngine.VoiceIntent.CleanAndCopyLink, OndwaveVoiceCommandEngine.parseCommand("copy clean link"))
        assertEquals(OndwaveVoiceCommandEngine.VoiceIntent.BurnCurrentSite, OndwaveVoiceCommandEngine.parseCommand("burn this site"))
        assertEquals(OndwaveVoiceCommandEngine.VoiceIntent.SetShieldEnabled(false), OndwaveVoiceCommandEngine.parseCommand("turn off shield"))
    }

    @Test
    fun `parses template triggers and site navigation`() {
        val cinema = OndwaveVoiceCommandEngine.parseCommand("cinema night") as OndwaveVoiceCommandEngine.VoiceIntent.RunTemplate
        assertEquals("cinema_night", cinema.templateId)
        val yt = OndwaveVoiceCommandEngine.parseCommand("open youtube") as OndwaveVoiceCommandEngine.VoiceIntent.OpenUrl
        assertEquals("https://m.youtube.com", yt.url)
        val wiki = OndwaveVoiceCommandEngine.parseCommand("go to wikipedia.org") as OndwaveVoiceCommandEngine.VoiceIntent.OpenUrl
        assertEquals("https://wikipedia.org", wiki.url)
    }

    @Test
    fun `routes open-ended questions cleanly to Oryn AI`() {
        val q = "Who won the 2026 Champions League final?"
        val intent = OndwaveVoiceCommandEngine.parseCommand(q) as OndwaveVoiceCommandEngine.VoiceIntent.AskOryn
        assertEquals(q, intent.query)
    }
}

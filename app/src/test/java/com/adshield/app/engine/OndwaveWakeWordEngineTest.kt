package com.adshield.app.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OndwaveWakeWordEngineTest {

    @Test
    fun `detects wake phrase alone and opens ready state`() {
        val m = OndwaveWakeWordEngine.detectWake("Hey Flows", OndwaveWakeWordEngine.WakePhrase.HEY_FLOWS)
        assertNotNull(m)
        assertEquals("Hey Flows", m!!.matchedPhrase)
        assertFalse(m.hasInlineCommand)

        val alias = OndwaveWakeWordEngine.detectWake("hey flow", OndwaveWakeWordEngine.WakePhrase.HEY_FLOWS)
        assertNotNull(alias)
        assertEquals("", alias!!.commandAfterWake)
    }

    @Test
    fun `extracts inline command spoken right after wake word`() {
        val m = OndwaveWakeWordEngine.detectWake(
            "Hey Flows, open YouTube",
            OndwaveWakeWordEngine.WakePhrase.HEY_FLOWS
        )
        assertNotNull(m)
        assertTrue(m!!.hasInlineCommand)
        assertEquals("open youtube", m.commandAfterWake)

        val mid = OndwaveWakeWordEngine.detectWake(
            "um hey wave please switch to duckduckgo",
            OndwaveWakeWordEngine.WakePhrase.HEY_WAVE
        )
        assertNotNull(mid)
        assertEquals("switch to duckduckgo", mid!!.commandAfterWake)
    }

    @Test
    fun `ignores unrelated speech and supports preset fallback`() {
        assertNull(OndwaveWakeWordEngine.detectWake("open youtube please", OndwaveWakeWordEngine.WakePhrase.HEY_FLOWS))
        assertNull(OndwaveWakeWordEngine.detectWake("water flows downhill", OndwaveWakeWordEngine.WakePhrase.HEY_FLOWS))
        assertEquals(OndwaveWakeWordEngine.WakePhrase.ONDWAVE, OndwaveWakeWordEngine.WakePhrase.fromId("ondwave"))
        assertEquals(OndwaveWakeWordEngine.WakePhrase.HEY_FLOWS, OndwaveWakeWordEngine.WakePhrase.fromId("unknown"))
        assertEquals("mute video", OndwaveWakeWordEngine.stripAnyWakePrefix("Hey Wave, mute video"))
    }

    @Test
    fun `supports bare hey browser verb commands while ignoring casual chatter`() {
        val openYt = OndwaveWakeWordEngine.detectWake("hey open youtube", OndwaveWakeWordEngine.WakePhrase.HEY_FLOWS)
        assertNotNull(openYt)
        assertEquals("open youtube", openYt!!.commandAfterWake)

        val scroll = OndwaveWakeWordEngine.detectWake("hey scroll down", OndwaveWakeWordEngine.WakePhrase.HEY_FLOWS)
        assertNotNull(scroll)
        assertEquals("scroll down", scroll!!.commandAfterWake)

        val oryn = OndwaveWakeWordEngine.detectWake("hey oryn summarize this", OndwaveWakeWordEngine.WakePhrase.HEY_FLOWS)
        assertNotNull(oryn)
        assertEquals("summarize this", oryn!!.commandAfterWake)

        assertNull(OndwaveWakeWordEngine.detectWake("hey look at that", OndwaveWakeWordEngine.WakePhrase.HEY_FLOWS))
        assertNull(OndwaveWakeWordEngine.detectWake("hey how are you", OndwaveWakeWordEngine.WakePhrase.HEY_FLOWS))
        assertEquals("open reddit", OndwaveWakeWordEngine.stripAnyWakePrefix("hey open reddit"))
    }
}

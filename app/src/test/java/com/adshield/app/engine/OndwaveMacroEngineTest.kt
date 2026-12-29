package com.adshield.app.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OndwaveMacroEngineTest {

    @Test
    fun `parseRecordedStepJson never persists passwords`() {
        val step = OndwaveMacroEngine.parseRecordedStepJson(
            """{"type":"INPUT","selector":"#pw","label":"Password","value":"superSecret123","isPassword":true}"""
        )
        assertNotNull(step)
        assertTrue(step!!.isPassword)
        assertEquals("", step.value)
    }

    @Test
    fun `findMatchingMacro resolves exact and partial spoken macro names`() {
        val list = listOf(
            OndwaveMacroEngine.BrowserMacro(
                name = "College Attendance",
                domain = "portal.edu",
                startUrl = "https://portal.edu/att",
                steps = listOf(OndwaveMacroEngine.MacroStep(OndwaveMacroEngine.StepType.CLICK, "#btn", "Attendance"))
            ),
            OndwaveMacroEngine.BrowserMacro(
                name = "Electricity Bill",
                domain = "bill.gov.in",
                startUrl = "https://bill.gov.in",
                steps = listOf(OndwaveMacroEngine.MacroStep(OndwaveMacroEngine.StepType.SCROLL, scrollY = 400))
            )
        )
        assertEquals("College Attendance", OndwaveMacroEngine.findMatchingMacro(list, "attendance")?.name)
        assertEquals("Electricity Bill", OndwaveMacroEngine.findMatchingMacro(list, "electricity bill")?.name)
        assertNull(OndwaveMacroEngine.findMatchingMacro(list, "unknown workflow"))
    }

    @Test
    fun `buildReplayStepJs pauses on password steps and emits captcha and otp guards`() {
        val pwJs = OndwaveMacroEngine.buildReplayStepJs(
            OndwaveMacroEngine.MacroStep(OndwaveMacroEngine.StepType.INPUT, "#pw", "Password", isPassword = true)
        )
        assertTrue(pwJs.contains("paused_gate"))

        val clickJs = OndwaveMacroEngine.buildReplayStepJs(
            OndwaveMacroEngine.MacroStep(OndwaveMacroEngine.StepType.CLICK, "#login", "Sign in")
        )
        assertTrue(clickJs.contains("recaptcha"))
        assertTrue(clickJs.contains("cf-turnstile"))

        val inputJs = OndwaveMacroEngine.buildReplayStepJs(
            OndwaveMacroEngine.MacroStep(OndwaveMacroEngine.StepType.INPUT, "#code", "OTP", value = "1234")
        )
        assertTrue(inputJs.contains("one-time-code"))
    }
}

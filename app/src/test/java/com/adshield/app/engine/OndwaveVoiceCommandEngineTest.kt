package com.adshield.app.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class OndwaveVoiceCommandEngineTest {

    @Test
    fun `parses flow master, builder, and macro commands locally`() {
        assertEquals(OndwaveVoiceCommandEngine.VoiceIntent.SetFlowsMaster(false), OndwaveVoiceCommandEngine.parseCommand("Pause all flows"))
        assertEquals(OndwaveVoiceCommandEngine.VoiceIntent.SetFlowsMaster(true), OndwaveVoiceCommandEngine.parseCommand("resume"))
        assertEquals(OndwaveVoiceCommandEngine.VoiceIntent.OpenCreateFlow, OndwaveVoiceCommandEngine.parseCommand("create a flow"))
        assertEquals(OndwaveVoiceCommandEngine.VoiceIntent.StartMacroRecord, OndwaveVoiceCommandEngine.parseCommand("record a macro"))
        val runMac = OndwaveVoiceCommandEngine.parseCommand("run attendance") as OndwaveVoiceCommandEngine.VoiceIntent.RunMacro
        assertEquals("attendance", runMac.macroQuery)
    }

    @Test
    fun `chains multi-step browser automations locally without calling AI`() {
        val plan = OndwaveVoiceCommandEngine.planCommands("open youtube, set speed 1.5x, and hide shorts")
        assertEquals(3, plan.steps.size)
        assertTrue(plan.steps[0] is OndwaveVoiceCommandEngine.VoiceIntent.OpenUrl)
        assertEquals(OndwaveVoiceCommandEngine.VoiceIntent.SetVideoSpeed(1.5), plan.steps[1])
        assertEquals(OndwaveVoiceCommandEngine.VoiceIntent.HideShortForm, plan.steps[2])
    }

    @Test
    fun `compiles spoken rules straight into saved Flow rules`() {
        val compiled = OndwaveVoiceCommandEngine.parseCommand(
            "whenever I open youtube set speed 1.5x and hide shorts"
        ) as OndwaveVoiceCommandEngine.VoiceIntent.CompileFlow
        assertEquals("youtube.com", compiled.rule.domainPattern)
        assertEquals(OndwaveFlowEngine.FlowTrigger.ON_PAGE_LOAD, compiled.rule.trigger)
        assertTrue(OndwaveFlowEngine.FlowActionType.SET_SPEED_150 in compiled.rule.actions)
        assertTrue(OndwaveFlowEngine.FlowActionType.HIDE_SHORT_FORM in compiled.rule.actions)

        val exitRule = OndwaveVoiceCommandEngine.parseCommand(
            "when I close reddit clear cookies"
        ) as OndwaveVoiceCommandEngine.VoiceIntent.CompileFlow
        assertEquals(OndwaveFlowEngine.FlowTrigger.ON_TAB_CLOSE, exitRule.rule.trigger)
        assertTrue(OndwaveFlowEngine.FlowActionType.BURN_SITE_DATA in exitRule.rule.actions)
    }

    @Test
    fun `parses DOM, media, navigation, and site search actions`() {
        assertEquals(
            OndwaveVoiceCommandEngine.VoiceIntent.ScrollPage(OndwaveVoiceCommandEngine.ScrollDirection.BOTTOM),
            OndwaveVoiceCommandEngine.parseCommand("scroll to bottom")
        )
        val click = OndwaveVoiceCommandEngine.parseCommand("click sign in") as OndwaveVoiceCommandEngine.VoiceIntent.ClickElement
        assertEquals("sign in", click.targetLabel)
        val search = OndwaveVoiceCommandEngine.parseCommand("search youtube for lo-fi music") as OndwaveVoiceCommandEngine.VoiceIntent.SearchWeb
        assertEquals("YouTube", search.site)
        assertTrue(search.url.contains("search_query=lo-fi"))
        assertEquals(OndwaveVoiceCommandEngine.VoiceIntent.SeekVideo(30), OndwaveVoiceCommandEngine.parseCommand("skip 30 seconds"))
        assertEquals(
            OndwaveVoiceCommandEngine.VoiceIntent.ExtractFromPage(OndwaveVoiceCommandEngine.ExtractKind.PRICES),
            OndwaveVoiceCommandEngine.parseCommand("extract prices")
        )
    }

    @Test
    fun `never silently hijacks unrecognized commands into Oryn AI`() {
        val unmatched = OndwaveVoiceCommandEngine.parseCommand("do something totally random")
        assertTrue(unmatched is OndwaveVoiceCommandEngine.VoiceIntent.Unmatched)

        val explicitAsk = OndwaveVoiceCommandEngine.parseCommand("ask who won the 2026 final")
        assertTrue(explicitAsk is OndwaveVoiceCommandEngine.VoiceIntent.AskOryn)
    }
}

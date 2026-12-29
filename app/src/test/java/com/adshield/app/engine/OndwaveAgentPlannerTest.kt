package com.adshield.app.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OndwaveAgentPlannerTest {

    private val sampleSnap = OndwaveDomMap.PageSnapshot(
        url = "https://m.youtube.com/results?search_query=lofi",
        title = "lofi - YouTube",
        host = "youtube.com",
        elements = listOf(
            OndwaveDomMap.DomElement(1, "input", "Search YouTube"),
            OndwaveDomMap.DomElement(2, "link", "Lofi Girl — beats to relax/study to", "youtube.com/watch"),
            OndwaveDomMap.DomElement(3, "button", "Buy Now ₹1,999", isSensitive = true)
        )
    )

    @Test
    fun `parses fenced JSON tool plan and validates live DOM IDs`() {
        val raw = """
            ```json
            {
              "reply": "Opening Lofi Girl",
              "steps": [
                {"tool":"click","id":2},
                {"tool":"click","id":999},
                {"tool":"open_url","url":"javascript:alert(1)"},
                {"tool":"media","cmd":"speed","speed":1.5}
              ],
              "save_flow": {
                "name": "Study YouTube",
                "domain": "youtube.com",
                "trigger": "on_load",
                "actions": ["SET_SPEED_150","HIDE_SHORT_FORM"]
              }
            }
            ```
        """.trimIndent()
        val plan = OndwaveAgentPlanner.parseAgentPlan(raw, sampleSnap)
        assertNotNull(plan)
        assertEquals("Opening Lofi Girl", plan!!.reply)
        // Drops hallucinated id=999 and unsafe javascript: URL!
        assertEquals(2, plan.steps.size)
        assertTrue(plan.steps[0] is OndwaveAgentPlanner.AgentStep.ClickId)
        assertEquals(2, (plan.steps[0] as OndwaveAgentPlanner.AgentStep.ClickId).id)
        assertEquals(1.5, (plan.steps[1] as OndwaveAgentPlanner.AgentStep.Media).speed ?: 0.0, 0.01)
        assertNotNull(plan.saveableFlow)
        assertEquals("youtube.com", plan.saveableFlow!!.domainPattern)
    }

    @Test
    fun `downgrades sensitive clicks and multi-tab closes to confirmation`() {
        val raw = """
            {"reply":"Confirm first","steps":[
              {"tool":"click","id":3},
              {"tool":"tab","cmd":"close_all"}
            ]}
        """.trimIndent()
        val plan = OndwaveAgentPlanner.parseAgentPlan(raw, sampleSnap)
        assertNotNull(plan)
        assertEquals(2, plan!!.steps.size)
        assertTrue(plan.steps[0] is OndwaveAgentPlanner.AgentStep.AskConfirm)
        assertEquals(3, (plan.steps[0] as OndwaveAgentPlanner.AgentStep.AskConfirm).pendingClickId)
        assertTrue(plan.steps[1] is OndwaveAgentPlanner.AgentStep.AskConfirm)
    }

    @Test
    fun `formats compact DOM prompt and rejects malformed output`() {
        val text = sampleSnap.toPromptText()
        assertTrue(text.contains("[1] input \"Search YouTube\""))
        assertTrue(text.contains("[3] button \"Buy Now"))
        assertTrue(text.contains("[SENSITIVE]"))
        assertNull(OndwaveAgentPlanner.parseAgentPlan("not json at all", sampleSnap))
        assertNull(OndwaveAgentPlanner.parseAgentPlan("{\"steps\":[]}", sampleSnap))
    }
}

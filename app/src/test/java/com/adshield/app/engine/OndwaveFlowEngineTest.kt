package com.adshield.app.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OndwaveFlowEngineTest {

    @Test
    fun `matchesDomainPattern handles wildcards, subdomains, and mobile prefixes`() {
        assertTrue(OndwaveFlowEngine.matchesDomainPattern("m.youtube.com", "youtube.com"))
        assertTrue(OndwaveFlowEngine.matchesDomainPattern("ssc.gov.in", "*.gov.in"))
        assertTrue(OndwaveFlowEngine.matchesDomainPattern("example.org", "*"))
        assertFalse(OndwaveFlowEngine.matchesDomainPattern("notyoutube.com", "youtube.com"))
        assertFalse(OndwaveFlowEngine.matchesDomainPattern("example.com", "*.gov.in"))
    }

    @Test
    fun `stripTrackingParams removes ad trackers while keeping real query params`() {
        val cleaned = OndwaveFlowEngine.stripTrackingParams(
            "https://www.youtube.com/watch?v=dQw4w9WgXcQ&utm_source=share&si=abc123&fbclid=xyz#t=42"
        )
        assertEquals("https://www.youtube.com/watch?v=dQw4w9WgXcQ#t=42", cleaned)
    }

    @Test
    fun `parseNumericPrice parses Indian, US, and European prices accurately`() {
        assertEquals(49999.0, OndwaveFlowEngine.parseNumericPrice("₹49,999") ?: 0.0, 0.01)
        assertEquals(1199.50, OndwaveFlowEngine.parseNumericPrice("$1,199.50") ?: 0.0, 0.01)
        assertEquals(89.99, OndwaveFlowEngine.parseNumericPrice("EUR 89.99") ?: 0.0, 0.01)
    }

    @Test
    fun `evaluateMatchingFlows handles Epoch keyword, price threshold, and cooldowns`() {
        val now = 10_000_000L
        val priceFlow = OndwaveFlowEngine.FlowRule(
            id = "f1",
            name = "Price Drop",
            trigger = OndwaveFlowEngine.FlowTrigger.ON_EPOCH_CHANGE,
            domainPattern = "amazon.in",
            maxPriceThreshold = 50_000.0,
            cooldownMinutes = 10,
            actions = listOf(OndwaveFlowEngine.FlowActionType.NOTIFY_ALERT),
            isProOnly = true
        )
        val resultFlow = OndwaveFlowEngine.FlowRule(
            id = "f2",
            name = "Result Alert",
            trigger = OndwaveFlowEngine.FlowTrigger.ON_EPOCH_CHANGE,
            domainPattern = "*.gov.in",
            keywordFilter = "result,admit",
            cooldownMinutes = 0,
            actions = listOf(OndwaveFlowEngine.FlowActionType.NOTIFY_ALERT),
            isProOnly = true
        )
        val matchedDrop = OndwaveFlowEngine.evaluateMatchingFlows(
            listOf(priceFlow, resultFlow),
            OndwaveFlowEngine.FlowTrigger.ON_EPOCH_CHANGE,
            "https://www.amazon.in/dp/B0TEST",
            textContent = "₹47,999",
            isPro = true,
            nowMs = now
        )
        assertEquals(listOf("f1"), matchedDrop.map { it.id })

        val blockedTooHigh = OndwaveFlowEngine.evaluateMatchingFlows(
            listOf(priceFlow),
            OndwaveFlowEngine.FlowTrigger.ON_EPOCH_CHANGE,
            "https://www.amazon.in/dp/B0TEST",
            textContent = "₹55,000",
            isPro = true,
            nowMs = now
        )
        assertTrue(blockedTooHigh.isEmpty())

        val onCooldown = OndwaveFlowEngine.evaluateMatchingFlows(
            listOf(priceFlow.copy(lastRunAtMs = now - 60_000L)),
            OndwaveFlowEngine.FlowTrigger.ON_EPOCH_CHANGE,
            "https://www.amazon.in/dp/B0TEST",
            textContent = "₹45,000",
            isPro = true,
            nowMs = now
        )
        assertTrue(onCooldown.isEmpty())

        val govHit = OndwaveFlowEngine.evaluateMatchingFlows(
            listOf(priceFlow, resultFlow),
            OndwaveFlowEngine.FlowTrigger.ON_EPOCH_CHANGE,
            "https://ssc.gov.in/notices",
            textContent = "Final Result Declared",
            isPro = true,
            nowMs = now
        )
        assertEquals(listOf("f2"), govHit.map { it.id })
    }

    @Test
    fun `free plan caps active flows at two while pro allows unlimited`() {
        val f1 = OndwaveFlowEngine.FlowRule(id = "a", name = "A", enabled = true, actions = listOf(OndwaveFlowEngine.FlowActionType.REMOVE_CLUTTER))
        val f2 = OndwaveFlowEngine.FlowRule(id = "b", name = "B", enabled = true, actions = listOf(OndwaveFlowEngine.FlowActionType.HIDE_SHORT_FORM))
        assertFalse(OndwaveFlowEngine.canEnableMoreFlows(listOf(f1, f2), isPro = false, candidateId = "c").first)
        assertTrue(OndwaveFlowEngine.canEnableMoreFlows(listOf(f1, f2), isPro = true, candidateId = "c").first)
    }

    @Test
    fun `export and import round-trip preserves flow and flags custom JS for consent`() {
        val rule = OndwaveFlowEngine.FlowRule(
            name = "Cinema Custom",
            trigger = OndwaveFlowEngine.FlowTrigger.ON_PAGE_LOAD,
            domainPattern = "youtube.com",
            pathPrefix = "/watch",
            actions = listOf(OndwaveFlowEngine.FlowActionType.SET_SPEED_150, OndwaveFlowEngine.FlowActionType.RUN_CUSTOM_JS),
            customJs = "console.log('hi');"
        )
        val json = OndwaveFlowEngine.exportFlowJson(rule)
        val imported = OndwaveFlowEngine.importFlowJson(json)
        assertNotNull(imported.rule)
        assertTrue(imported.requiresScriptConsent)
        assertFalse("Imported flows start disabled until user confirms", imported.rule!!.enabled)
        assertEquals("youtube.com", imported.rule!!.domainPattern)
    }

    @Test
    fun `buildPageActionJs bundles speed, clutter, dark mode, and short-form rules`() {
        val js = OndwaveFlowEngine.buildPageActionJs(
            listOf(
                OndwaveFlowEngine.FlowActionType.SET_SPEED_150,
                OndwaveFlowEngine.FlowActionType.REMOVE_CLUTTER,
                OndwaveFlowEngine.FlowActionType.ADAPTIVE_DARK_MODE,
                OndwaveFlowEngine.FlowActionType.HIDE_SHORT_FORM
            )
        )
        assertTrue(js.contains("var target=1.5"))
        assertTrue(js.contains("ondwave-flow-clutter"))
        assertTrue(js.contains("ondwave-flow-dark"))
        assertTrue(js.contains("ondwave-flow-focus"))
    }
}

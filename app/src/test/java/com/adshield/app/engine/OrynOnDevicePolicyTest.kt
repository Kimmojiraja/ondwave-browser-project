package com.adshield.app.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OrynOnDevicePolicyTest {

    @Test
    fun `planSummarization rejects short article below 400 chars`() {
        val shortPost = "Breaking update from the match tonight. Final score confirmed after stoppage time."
        assertNull(OrynOnDevicePolicy.planSummarization(shortPost, isConversation = false))
    }

    @Test
    fun `planSummarization allows short conversation`() {
        val convo = "Alice: Are we shipping today?\nBob: Yes, right after QA signs off."
        val plan = OrynOnDevicePolicy.planSummarization(convo, isConversation = true)
        assertNotNull(plan)
        assertTrue(plan!!.isConversation)
        assertEquals(OrynOnDevicePolicy.BulletTarget.TWO_BULLETS, plan.bulletTarget)
        assertEquals(1, plan.chunks.size)
    }

    @Test
    fun `chunkForNano splits long text cleanly at sentence boundaries`() {
        val sentence = "This is a complete factual sentence reporting verifiable project details. "
        val longText = sentence.repeat(120)
        val chunks = OrynOnDevicePolicy.chunkForNano(longText, maxChunkChars = 2_000, maxChunks = 3)
        assertTrue(chunks.size in 2..3)
        chunks.forEach { chunk ->
            assertTrue("Chunk exceeded limit: ${chunk.length}", chunk.length <= 2_000)
            assertTrue("Chunk should end cleanly on sentence", chunk.endsWith("."))
        }
    }

    @Test
    fun `parseNanoSummaryToBullets cleans markers and deduplicates`() {
        val raw = """
            - **First key finding:** Revenue rose 12% across all regions this quarter.
            * First key finding: Revenue rose 12% across all regions this quarter.
            • Second key finding: Operating costs fell after infrastructure consolidation.
            3. Too short
        """.trimIndent()
        val bullets = OrynOnDevicePolicy.parseNanoSummaryToBullets(raw)
        assertEquals(2, bullets.size)
        assertTrue(bullets[0].startsWith("First key finding:"))
        assertTrue(bullets[1].startsWith("Second key finding:"))
    }

    @Test
    fun `prompts stay strictly inside Nano context budget`() {
        val hugePage = "Evidence paragraph with facts and figures. ".repeat(800)
        val hugeSources = List(10) { i -> "[$i] Publisher $i: Headline about topic $i — " + "detail ".repeat(120) }

        val research = OrynOnDevicePolicy.buildGroundedResearchPrompt(
            userQuery = "What are the main findings?",
            deviceDate = "Wednesday, December 30, 2026",
            pageTitle = "Major Policy Report",
            pagePublisher = "Example News",
            pageExcerpt = hugePage,
            sourceLines = hugeSources,
            epochMemory = "Saved memory note. ".repeat(100),
            recentTurns = listOf("Earlier Q" to "Earlier A".repeat(50))
        )
        assertTrue("Research prompt too long: ${research.length}", research.length <= OrynOnDevicePolicy.PROMPT_MAX_INPUT_CHARS)

        val followUp = OrynOnDevicePolicy.buildGroundedFollowUpPrompt(
            question = "Who confirmed the timeline?",
            pageTitle = "Major Policy Report",
            pagePublisher = "Example News",
            pageExcerpt = hugePage,
            webSnippets = hugeSources,
            recentTurns = listOf("Earlier summary?" to "Officials outlined the Q4 plan.")
        )
        assertTrue("Follow-up prompt too long: ${followUp.length}", followUp.length <= OrynOnDevicePolicy.PROMPT_MAX_INPUT_CHARS)
        assertTrue(followUp.contains("Recent follow-up turns:"))
    }

    @Test
    fun `classifyGenAiError maps throttle and availability codes`() {
        assertEquals(
            OrynOnDevicePolicy.ErrorDisposition.BUSY_COOLDOWN,
            OrynOnDevicePolicy.classifyGenAiError(OrynOnDevicePolicy.ERR_BUSY, "Service is busy")
        )
        assertEquals(
            OrynOnDevicePolicy.ErrorDisposition.BATTERY_COOLDOWN,
            OrynOnDevicePolicy.classifyGenAiError(OrynOnDevicePolicy.ERR_BATTERY_QUOTA, "quota exceeded")
        )
        assertEquals(
            OrynOnDevicePolicy.ErrorDisposition.BACKGROUND_SKIP,
            OrynOnDevicePolicy.classifyGenAiError(OrynOnDevicePolicy.ERR_BACKGROUND_BLOCKED, "blocked")
        )
        assertEquals(
            OrynOnDevicePolicy.ErrorDisposition.FEATURE_UNAVAILABLE,
            OrynOnDevicePolicy.classifyGenAiError(OrynOnDevicePolicy.ERR_FEATURE_NOT_FOUND, "Feature not found")
        )
        assertEquals(
            OrynOnDevicePolicy.ErrorDisposition.FEATURE_UNAVAILABLE,
            OrynOnDevicePolicy.classifyGenAiError(-1, "Device has unlocked bootloader")
        )
    }

    @Test
    fun `cleanNanoOutput strips conversational preambles, headers, and control sentinels`() {
        val cleaned = OrynOnDevicePolicy.cleanNanoOutput("Sure! Here's a concise summary: Growth accelerated in Q4.")
        assertEquals("Growth accelerated in Q4.", cleaned)
        assertEquals("", OrynOnDevicePolicy.cleanNanoOutput("NEED_WEB"))
        assertEquals("", OrynOnDevicePolicy.cleanNanoOutput("**NEED_WEB:** missing facts"))
        assertEquals("Battery lasts two days.", OrynOnDevicePolicy.cleanNanoOutput("Page text: Battery lasts two days."))
    }

    @Test
    fun `streaming sanitizer, sentinel guard, and local endpoint normalizer prevent leaks`() {
        org.junit.Assert.assertTrue(FokkAiEngine.isInternalControlSentinel("NEED_WEB: search latest"))
        org.junit.Assert.assertTrue(FokkAiEngine.isInternalControlSentinel("__NEED_WEB__"))
        org.junit.Assert.assertFalse(FokkAiEngine.isInternalControlSentinel("The rocket launched from orbit yesterday."))

        assertEquals("", FokkAiEngine.sanitizeStreamingPreview("NEED_"))
        assertEquals("", FokkAiEngine.sanitizeStreamingPreview("NEED_WEB: checking web"))
        val safeStream = FokkAiEngine.sanitizeStreamingPreview(
            "<think>internal plan</think>Here is the result.\n```oryn-data\n{\"entities\":[{\"title\":\"Test\""
        )
        assertEquals("Here is the result.", safeStream)
        val noFollowTail = FokkAiEngine.sanitizeStreamingPreview("Direct answer.\nSUGGESTED_FOLLOWUPS: Q1? | Q2?")
        assertEquals("Direct answer.", noFollowTail)

        org.junit.Assert.assertTrue(FokkAiEngine.looksLikeChainOfThought("Okay, let's check the rules carefully."))
        org.junit.Assert.assertFalse(FokkAiEngine.looksLikeChainOfThought("Solar panels convert sunlight via photovoltaic cells."))

        assertEquals(
            "http://127.0.0.1:11434/v1/chat/completions",
            FokkAiEngine.normalizeLocalLlmChatUrl("http://127.0.0.1:11434/v1")
        )
        assertEquals(
            "http://127.0.0.1:8080/v1/chat/completions",
            FokkAiEngine.normalizeLocalLlmChatUrl("http://127.0.0.1:8080")
        )
        assertEquals("", FokkAiEngine.normalizeLocalLlmChatUrl("ftp://invalid-host"))
    }

    @Test
    fun `hybrid engine config enables AICore-first Tier-1 cloud fallback`() {
        org.junit.Assert.assertFalse(FokkAiEngine.ON_DEVICE_ONLY_MODE)
        assertTrue(FokkAiEngine.HYBRID_ON_DEVICE_FIRST)
        assertTrue(FokkAiEngine.TIER1_AND_CAPABLE_CLOUD_ONLY)
        assertEquals(10, FokkAiEngine.FREE_DAILY_AI_LIMIT)
    }
}

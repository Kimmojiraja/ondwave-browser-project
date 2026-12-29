package com.adshield.app.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OndwaveAiPanelEngineTest {

    @Test
    fun `builds safe launch URLs with query param only when supported and short`() {
        val ytUrl = OndwaveAiPanelEngine.buildLaunchUrl(OndwaveAiPanelEngine.AiProvider.CHATGPT, "summarize this")
        assertTrue(ytUrl.startsWith("https://chatgpt.com/?q="))
        assertTrue(ytUrl.contains("summarize"))

        val perp = OndwaveAiPanelEngine.buildLaunchUrl(OndwaveAiPanelEngine.AiProvider.PERPLEXITY, "latest AI news")
        assertTrue(perp.startsWith("https://www.perplexity.ai/search?q="))

        // Gemini has no official ?q= prefill -> falls back cleanly to baseUrl (uses DOM auto-fill + clipboard!)
        val gem = OndwaveAiPanelEngine.buildLaunchUrl(OndwaveAiPanelEngine.AiProvider.GEMINI, "explain quantum")
        assertEquals("https://gemini.google.com/app", gem)

        // Very long article prompts fall back cleanly to baseUrl instead of overflowing URL limits
        val hugePrompt = "a".repeat(2500)
        assertEquals(
            "https://chatgpt.com/",
            OndwaveAiPanelEngine.buildLaunchUrl(OndwaveAiPanelEngine.AiProvider.CHATGPT, hugePrompt)
        )
    }

    @Test
    fun `sanitizes WebView user agent for Google OAuth sign-in compatibility`() {
        val raw = "Mozilla/5.0 (Linux; Android 15; Pixel 9; wv) AppleWebKit/537.36 (KHTML, like Gecko) Version/4.0 Chrome/131.0.0.0 Mobile Safari/537.36"
        val clean = OndwaveAiPanelEngine.sanitizeUserAgentForOAuth(raw)
        assertFalse(clean.contains("; wv"))
        assertFalse(clean.contains("Version/4.0"))
        assertTrue(clean.contains("Chrome/131.0.0.0"))
    }

    @Test
    fun `detects explicit provider routing from voice and builds clean context prompts`() {
        val claude = OndwaveAiPanelEngine.detectProviderFromAsk("ask Claude to summarize this article")
        assertNotNull(claude)
        assertEquals(OndwaveAiPanelEngine.AiProvider.CLAUDE, claude!!.first)
        assertEquals("summarize this article", claude.second)

        val deep = OndwaveAiPanelEngine.detectProviderFromAsk("Hey Flows, ask deep seek how quicksort works")
        assertNotNull(deep)
        assertEquals(OndwaveAiPanelEngine.AiProvider.DEEPSEEK, deep!!.first)

        assertNull(OndwaveAiPanelEngine.detectProviderFromAsk("open youtube"))

        val prompt = OndwaveAiPanelEngine.buildPromptWithContext(
            instruction = "Summarize briefly",
            pageTitle = "Sample Article",
            pageUrl = "https://example.com/post",
            cleanBody = "Clean paragraph text without ads.",
            author = "Jane Doe",
            published = "2026-12-30"
        )
        assertTrue(prompt.contains("Summarize briefly"))
        assertTrue(prompt.contains("Title: Sample Article"))
        assertTrue(prompt.contains("Source: https://example.com/post"))
        assertTrue(prompt.contains("Jane Doe"))
        assertTrue(prompt.contains("Clean paragraph text"))
    }

    @Test
    fun `official logo URLs use 128px domains and fallback cleanly`() {
        assertEquals(
            "https://www.google.com/s2/favicons?sz=128&domain=claude.ai",
            OndwaveAiPanelEngine.AiProvider.CLAUDE.officialLogoUrl()
        )
        assertEquals("", OndwaveAiPanelEngine.AiProvider.ORYN.officialLogoUrl())
        assertEquals(OndwaveAiPanelEngine.AiProvider.CHATGPT, OndwaveAiPanelEngine.AiProvider.fromId("nonexistent"))
    }

    @Test
    fun `default assistant mode parses safely and falls back to Flows`() {
        assertEquals(
            OndwaveAiPanelEngine.DefaultAssistantMode.FLOWS,
            OndwaveAiPanelEngine.DefaultAssistantMode.fromId("flows")
        )
        assertEquals(
            OndwaveAiPanelEngine.DefaultAssistantMode.AI,
            OndwaveAiPanelEngine.DefaultAssistantMode.fromId("AI")
        )
        assertEquals(
            OndwaveAiPanelEngine.DefaultAssistantMode.FLOWS,
            OndwaveAiPanelEngine.DefaultAssistantMode.fromId(null)
        )
        assertEquals(
            OndwaveAiPanelEngine.DefaultAssistantMode.FLOWS,
            OndwaveAiPanelEngine.DefaultAssistantMode.fromId("unknown")
        )
    }
}

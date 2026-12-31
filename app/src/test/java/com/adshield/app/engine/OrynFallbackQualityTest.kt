package com.adshield.app.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OrynFallbackQualityTest {

    @Test
    fun `isPromoOrNavNoiseLine catches CTA, hashtags, and nav menus`() {
        assertTrue(FokkAiEngine.isPromoOrNavNoiseLine("Popular Superhero Clips -- SUBSCRIBE for more SUPERHERO videos here: #XMen #Marvel #Apocalpyse"))
        assertTrue(FokkAiEngine.isPromoOrNavNoiseLine("Download App Sign In News TOI Select Videos India World Travel City Gadgets Now Auto Life & Style Entertainment Astro Business Tech TOI Games Cricket Sports"))
        assertTrue(FokkAiEngine.isPromoOrNavNoiseLine("Buy the film here!"))
        assertTrue(FokkAiEngine.isPromoOrNavNoiseLine("Check out our new channel for daily clips!"))
        assertFalse(FokkAiEngine.isPromoOrNavNoiseLine("After the re-emergence of the first mutant, the team must unite to stop his plan."))
        assertFalse(FokkAiEngine.isPromoOrNavNoiseLine("Arsenal defeated Fulham 2-1 at the Emirates on Saturday evening."))
    }

    @Test
    fun `stripRawMetaPrefixes removes raw video headers and promo lines`() {
        val raw = """
            Video Title: X-MEN: APOCALYPSE (2016) Quicksilver Saves Everyone [HD]
            Notes: PLOT: After the re-emergence of the world's first mutant, the X-Men unite. CAST: James McAvoy, Oscar Isaac Buy the film here!
            Popular Superhero Clips -- SUBSCRIBE for more SUPERHERO videos here: #XMen #Marvel
        """.trimIndent()
        val cleaned = FokkAiEngine.stripRawMetaPrefixes(raw)
        assertFalse(cleaned.contains("Video Title:"))
        assertFalse(cleaned.contains("Notes:"))
        assertFalse(cleaned.contains("PLOT:"))
        assertFalse(cleaned.contains("Buy the film here"))
        assertFalse(cleaned.contains("SUBSCRIBE"))
        assertTrue(cleaned.contains("After the re-emergence"))
        assertTrue(cleaned.contains("Cast: James McAvoy"))
    }

    @Test
    fun `synthesizeOfflineAnalysis excludes promo lines and personalizes followups`() {
        val analysis = FokkAiEngine.synthesizeOfflineAnalysis(
            title = "Example Sci-Fi Clip [HD]",
            host = "m.youtube.com",
            pageContext = "Video Title: Example Sci-Fi Clip\nNotes: PLOT: A rescue crew races against time inside a collapsing station. Another sentence explains how the mission succeeds.\nPopular Clips -- SUBSCRIBE for more videos here: #SciFi #Film",
            sources = emptyList()
        )
        assertFalse(analysis.executiveBrief.contains("SUBSCRIBE"))
        assertFalse(analysis.executiveBrief.contains("Video Title:"))
        assertTrue(analysis.keyEvidencePoints.none { it.contains("SUBSCRIBE", ignoreCase = true) })
        assertTrue(analysis.followUpQuestions.any { it.contains("Example Sci-Fi Clip") })
    }

    @Test
    fun `buildOfflineForensicSynthesis renders headlines instead of recommendations for top news`() {
        val sources = listOf(
            CorroboratedSource(
                title = "Central Bank Holds Rates Steady Amid Inflation Watch",
                url = "https://www.reuters.com/markets/central-bank-holds-rates-2026-12-30/",
                domain = "reuters.com",
                snippet = "Policymakers kept benchmark rates unchanged while signaling data-dependent decisions next quarter.",
                sourceType = "WEB"
            ),
            CorroboratedSource(
                title = "Latest News Today: Breaking News, Top Headlines from India",
                url = "https://www.firstpost.com/",
                domain = "firstpost.com",
                snippet = "Download App Sign In News Select Videos India World Travel City Gadgets Now Auto Business Tech Games Cricket Sports",
                sourceType = "WEB"
            ),
            CorroboratedSource(
                title = "USA Today",
                url = "https://en.wikipedia.org/wiki/USA_Today",
                domain = "en.wikipedia.org",
                snippet = "USA Today is an American daily newspaper founded in 1980.",
                sourceType = "ENCYCLOPEDIA"
            )
        )
        val out = FokkAiEngine.buildOfflineForensicSynthesis(
            query = "Today's top headlines",
            pageContext = "",
            sources = sources
        )
        assertTrue("Expected Top Headlines section, got:\n$out", out.contains("### Top Headlines"))
        assertFalse(out.contains("Recommended on platform"))
        assertFalse(out.contains("Download App Sign In"))
        assertFalse(out.contains("founded in 1980"))
        assertTrue(out.contains("Central Bank Holds Rates Steady"))
    }

    @Test
    fun `buildContextualFollowUps returns news-specific prompts for headlines`() {
        val f = FokkAiEngine.buildContextualFollowUps("Oryn AI", "Today's top headlines")
        assertEquals(2, f.size)
        assertTrue(f.any { it.contains("headlines", ignoreCase = true) || it.contains("stories", ignoreCase = true) })
        assertTrue(f.none { it.contains("these stories", ignoreCase = true) })
    }

    @Test
    fun `news brief never falls back to wikipedia and strips leading dash from snippets`() {
        val wikiOnly = listOf(
            CorroboratedSource(
                title = "Epos Now",
                url = "https://en.wikipedia.org/wiki/Epos_Now",
                domain = "en.wikipedia.org",
                snippet = "Epos Now is a SaaS and payments services provider.",
                sourceType = "ENCYCLOPEDIA"
            )
        )
        val outWiki = FokkAiEngine.buildOfflineForensicSynthesis(
            query = "Which of these stories is developing fastest right now?",
            pageContext = "",
            sources = wikiOnly
        )
        assertFalse(outWiki.contains("Epos Now"))
        assertFalse(outWiki.contains("cloud LLM keys disabled"))

        val dashNews = listOf(
            CorroboratedSource(
                title = "Key Court Ruling Expected Friday in Major Antitrust Case",
                url = "https://www.reuters.com/legal/court-ruling-antitrust-2026-12-30/",
                domain = "reuters.com",
                snippet = "- Regulators presented final arguments after a six-week hearing.",
                sourceType = "NEWS"
            )
        )
        val outDash = FokkAiEngine.buildOfflineForensicSynthesis(
            query = "Today's top headlines",
            pageContext = "",
            sources = dashNews
        )
        assertTrue(outDash.contains("— Regulators presented final arguments"))
        assertFalse(outDash.contains("— - "))
    }

    @Test
    fun `isBroadNewsBriefQuery matches Home news starters with formatting instructions`() {
        assertTrue(
            OrynQueryRouter.isBroadNewsBriefQuery(
                "What are today's top breaking news headlines worldwide and in India? Give concise numbered takeaways from verified newsrooms."
            )
        )
        assertTrue(
            OrynQueryRouter.isBroadNewsBriefQuery(
                "What are the biggest technology and AI developments in the news today? Summarize concisely with sources."
            )
        )
        assertFalse(
            OrynQueryRouter.isBroadNewsBriefQuery("What is the latest news about Arsenal transfer rumours?")
        )
    }

    @Test
    fun `skip navigation crumbs are caught as noise and stripped from cleaned snippets`() {
        assertTrue(FokkAiEngine.isPromoOrNavNoiseLine("Skip navigation EPL Tue Dec 29 Arsenal vs Fulham"))
        assertTrue(FokkAiEngine.isPromoOrNavNoiseLine("Skip menu Sports Home Scores"))
        val cleaned = FokkSearchAggregator.cleanHtmlText("Skip navigation | EPL Tue Dec 29 Arsenal defeated Fulham 2-1.")
        assertFalse(cleaned.startsWith("Skip navigation", ignoreCase = true))
        assertTrue(cleaned.contains("Arsenal defeated Fulham"))
    }

    @Test
    fun `OrynWorkspaceStore ships four valid built-in reusable cards`() {
        val cards = OrynWorkspaceStore.DEFAULT_CARDS
        assertEquals(4, cards.size)
        assertTrue(cards.all { it.isBuiltIn && it.id.isNotBlank() && it.title.isNotBlank() && it.prompt.length >= 16 })
        assertEquals(4, cards.map { it.id }.toSet().size)
    }
}

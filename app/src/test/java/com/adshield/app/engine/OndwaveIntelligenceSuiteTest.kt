package com.adshield.app.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OndwaveIntelligenceSuiteTest {

    @Test
    fun classifiesSourceTiersAndTracesCitationChainWithRecycledWarning() {
        assertEquals(
            OndwaveIntelligenceSuite.SourceTier.PRIMARY_OFFICIAL,
            OndwaveIntelligenceSuite.classifySourceTier("https://www.reuters.com/world/story")
        )
        assertEquals(
            OndwaveIntelligenceSuite.SourceTier.PRIMARY_OFFICIAL,
            OndwaveIntelligenceSuite.classifySourceTier("https://arxiv.org/abs/2501.00001")
        )
        assertEquals(
            OndwaveIntelligenceSuite.SourceTier.SOCIAL_AGGREGATOR,
            OndwaveIntelligenceSuite.classifySourceTier("https://x.com/TheMatchdayHQ/status/123")
        )
        assertEquals(
            OndwaveIntelligenceSuite.SourceTier.OPINION_BLOG,
            OndwaveIntelligenceSuite.classifySourceTier("https://writer.substack.com/p/essay")
        )

        val sources = listOf(
            CorroboratedSource(
                title = "Transfer rumor from earlier window",
                url = "https://www.bbc.com/sport/football/old",
                domain = "bbc.com",
                snippet = "Arsenal discussed move back in 2025.",
                sourceType = "NEWS",
                timestamp = "2025-08-10"
            )
        )
        val intel = OndwaveIntelligenceSuite.analyzeSourceChainAndFreshness(
            url = "https://x.com/TheMatchdayHQ/status/12345",
            host = "x.com",
            title = "BREAKING: Arsenal considering move [@elnacionalcat]",
            bodyText = "BREAKING: Arsenal are considering Karim Adeyemi. [@elnacionalcat]",
            publishedDate = "2026-12-30",
            sources = sources
        )
        assertEquals(OndwaveIntelligenceSuite.SourceTier.SOCIAL_AGGREGATOR, intel.ownTier)
        assertTrue(intel.citationChain.any { it.label.equals("@elnacionalcat", ignoreCase = true) })
        assertTrue(intel.citationChain.none { it.label.equals("@TheMatchdayHQ", ignoreCase = true) })
        assertNotNull(intel.recycledWarning)
        assertTrue(intel.recycledWarning!!.ageDays > 400)
    }

    @Test
    fun buildsProductAndNewsComparisons() {
        val products = listOf(
            OndwaveIntelligenceSuite.TabSnapshotInput(
                tabId = "1", title = "Phone A", url = "https://a.example/p", domain = "a.example",
                text = "6.7 inch display, 12GB RAM, 5000mAh battery", price = "799", currency = "USD", rating = "4.4", brand = "Acme"
            ),
            OndwaveIntelligenceSuite.TabSnapshotInput(
                tabId = "2", title = "Phone B", url = "https://b.example/p", domain = "b.example",
                text = "6.3 inch display, 16GB RAM, 4800mAh battery", price = "699", currency = "USD", rating = "4.7", brand = "Zen"
            )
        )
        val pRes = OndwaveIntelligenceSuite.buildTabComparison(products)
        assertEquals(OndwaveIntelligenceSuite.ComparisonMode.PRODUCT, pRes.mode)
        val priceRow = pRes.rows.first { it.label == "Price" }
        assertEquals(1, priceRow.winnerIndex)
        val ratingRow = pRes.rows.first { it.label == "Rating" }
        assertEquals(1, ratingRow.winnerIndex)
        assertTrue(pRes.rows.any { it.label == "RAM" })

        val news = listOf(
            OndwaveIntelligenceSuite.TabSnapshotInput(
                tabId = "1", title = "Report A", url = "https://reuters.com/a", domain = "reuters.com",
                text = "The central bank held benchmark interest rates steady at four percent on Wednesday. Analysts noted softer housing demand."
            ),
            OndwaveIntelligenceSuite.TabSnapshotInput(
                tabId = "2", title = "Report B", url = "https://bbc.com/b", domain = "bbc.com",
                text = "The central bank held benchmark interest rates steady at four percent on Wednesday. Export orders climbed unexpectedly."
            )
        )
        val nRes = OndwaveIntelligenceSuite.buildTabComparison(news)
        assertEquals(OndwaveIntelligenceSuite.ComparisonMode.NEWS_CONSENSUS, nRes.mode)
        assertTrue(nRes.consensusPoints.isNotEmpty())
        assertTrue(nRes.uniqueHighlights.isNotEmpty())
    }

    @Test
    fun computesStructuredPageDiffWithPriceDelta() {
        val diff = OndwaveIntelligenceSuite.computeStructuredDiff(
            oldTitle = "Widget Pro — Launch Price",
            newTitle = "Widget Pro — Holiday Sale",
            oldText = "Widget Pro ships today for $799 with two-year warranty coverage.\nStandard free delivery takes five days.",
            newText = "Widget Pro ships today for $699 with two-year warranty coverage.\nExpress overnight shipping is included free."
        )
        assertNotNull(diff)
        assertTrue(diff!!.headlineChanged)
        assertTrue(diff.priceDeltaLabel.contains("$799"))
        assertTrue(diff.priceDeltaLabel.contains("$699"))
        assertTrue(diff.addedLines.any { it.contains("Express overnight") })
        assertTrue(diff.removedLines.any { it.contains("Standard free delivery") })

        val identical = OndwaveIntelligenceSuite.computeStructuredDiff(
            "Same", "Same", "This paragraph has not changed at all since yesterday.", "This paragraph has not changed at all since yesterday."
        )
        assertNull(identical)
    }

    @Test
    fun parsesAndSearchesTranscriptXmlAndJson3() {
        val xml = """<transcript><text start="12.5" dur="3.0">Welcome to the camera review</text><text start="124.2" dur="4.0">Battery life lasts nearly two full days</text></transcript>"""
        val xmlCues = OndwaveIntelligenceSuite.parseTranscriptPayload(xml)
        assertEquals(2, xmlCues.size)
        val hits = OndwaveIntelligenceSuite.searchTranscriptCues(xmlCues, "battery life")
        assertEquals(1, hits.size)
        assertEquals("2:04", hits[0].timeLabel)

        val json3 = """{"events":[{"tStartMs":65000,"segs":[{"utf8":"Testing thermal throttling under load"}]}]}"""
        val jCues = OndwaveIntelligenceSuite.parseTranscriptPayload(json3)
        assertEquals(1, jCues.size)
        assertEquals("1:05", jCues[0].timeLabel)
    }

    @Test
    fun buildsShoppingSignalsPaperCitationsAndWebBrainClusters() {
        val prod = OndwaveSchemaLensEngine.ProductMeta(
            price = "200", currency = "USD", availability = "In stock", rating = "4.9", reviewCount = "4", brand = "Test"
        )
        val sig = OndwaveIntelligenceSuite.analyzeShoppingSignals(prod, "Contains affiliate link and offer ends in 2 hours.")
        assertTrue(sig.flags.size >= 2)
        assertEquals("$180", sig.suggestedWatchPrice)

        val paper = OndwaveIntelligenceSuite.buildPaperCitationMeta(
            title = "Attention Is All You Need",
            author = "Ashish Vaswani",
            publishedDate = "2017-06-12",
            url = "https://arxiv.org/abs/1706.03762",
            doi = "",
            arxivId = ""
        )
        assertNotNull(paper)
        assertTrue(paper!!.bibTex.contains("1706.03762"))
        assertTrue(paper.apa.contains("2017"))

        val history = listOf(
            OndwaveIntelligenceSuite.BrainHistoryItem("https://a.com/1", "Arsenal sign midfielder", "Corroborated", 2000L, "{}"),
            OndwaveIntelligenceSuite.BrainHistoryItem("https://b.com/2", "Arsenal eye January winger", "Unverified", 3000L, "{}"),
            OndwaveIntelligenceSuite.BrainHistoryItem("https://c.com/3", "Cooking pasta basics", "Neutral", 1000L, "{}")
        )
        val clusters = OndwaveIntelligenceSuite.buildWebBrainClusters(history)
        assertTrue(clusters.any { it.topic.equals("Arsenal", ignoreCase = true) && it.count == 2 })
        val match = OndwaveIntelligenceSuite.findWebBrainMatch("https://d.com/4", "Arsenal match preview", history)
        assertNotNull(match)
        assertEquals(2, match!!.count)

        val genericHistory = listOf(
            OndwaveIntelligenceSuite.BrainHistoryItem("https://e.com/1", "Mindfulness tips for work", "Neutral", 2000L, "{}"),
            OndwaveIntelligenceSuite.BrainHistoryItem("https://e.com/2", "Lost keys guide", "Neutral", 1000L, "{}")
        )
        val noGenericMatch = OndwaveIntelligenceSuite.findWebBrainMatch("https://e.com/3", "Lose My Mind - (F1: The Movie)", genericHistory)
        assertTrue(noGenericMatch == null)
    }
}

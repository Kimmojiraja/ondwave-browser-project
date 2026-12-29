package com.adshield.app.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OndwaveBrowserOsEngineTest {

    @Test
    fun `parses official site jump, store comparison, price watch, and privacy lockdown`() {
        val jump = OndwaveBrowserOsEngine.parseOsCommand("open official ssc website") as OndwaveBrowserOsEngine.OsCommand.OfficialSiteJump
        assertTrue(jump.query.contains("ssc"))

        val cmp = OndwaveBrowserOsEngine.parseOsCommand("compare iPhone 16 on Amazon and Flipkart") as OndwaveBrowserOsEngine.OsCommand.CompareStores
        assertEquals("Amazon", cmp.siteA)
        assertEquals("Flipkart", cmp.siteB)
        assertTrue(cmp.urlA.contains("amazon.in"))
        assertTrue(cmp.urlB.contains("flipkart.com"))

        val watch = OndwaveBrowserOsEngine.parseOsCommand("watch this price and alert me if it drops below 40,000") as OndwaveBrowserOsEngine.OsCommand.SmartWatch
        assertEquals(40000.0, watch.maxPrice ?: 0.0, 0.01)

        val resWatch = OndwaveBrowserOsEngine.parseOsCommand("tell me when SSC result comes out") as OndwaveBrowserOsEngine.OsCommand.SmartWatch
        assertTrue("result" in resWatch.keywords)

        val priv = OndwaveBrowserOsEngine.parseOsCommand("make this site super private") as OndwaveBrowserOsEngine.OsCommand.PrivacyLockdown
        assertEquals(false, priv.openVeil)
    }

    @Test
    fun `ranks official gov and edu domains above blogs and summarizes verification`() {
        val sources = listOf(
            CorroboratedSource("SSC Guide Blog", "https://exampleblog.com/ssc", "exampleblog.com", "Unofficial tips"),
            CorroboratedSource("Staff Selection Commission Official", "https://ssc.gov.in/", "ssc.gov.in", "Official portal"),
            CorroboratedSource("SSC Discussion", "https://reddit.com/r/ssc", "reddit.com", "Forum")
        )
        val best = OndwaveBrowserOsEngine.pickBestOfficialResult("official ssc website", sources)
        assertNotNull(best)
        assertEquals("ssc.gov.in", best!!.domain)

        val disputed = OndwaveBrowserOsEngine.summarizeVerification(
            "viral claim",
            listOf(
                CorroboratedSource("Fact check", "https://a.org", "a.org", "False", sourceType = "FACT_DB", stance = "CONTRADICTS"),
                CorroboratedSource("Rebuttal", "https://b.org", "b.org", "Debunked", sourceType = "NEWS", stance = "CONTRADICTS")
            )
        )
        assertEquals("Disputed across sources", disputed.headline)
        assertEquals(2, disputed.contradictsCount)
        assertEquals(1, disputed.factDbCount)
    }

    @Test
    fun `routes news briefs, price deals, and ignores regular non-OS commands`() {
        val brief = OndwaveBrowserOsEngine.parseOsCommand("today's tech news in India") as OndwaveBrowserOsEngine.OsCommand.NewsBrief
        assertEquals("in", brief.region)
        assertEquals("tech", brief.category)

        val deal = OndwaveBrowserOsEngine.parseOsCommand("find cheapest wireless earbuds under 3000") as OndwaveBrowserOsEngine.OsCommand.SmartPriceResearch
        assertEquals(3000.0, deal.maxPrice ?: 0.0, 0.01)

        val rows = OndwaveBrowserOsEngine.buildComparisonRows(
            listOf(
                CorroboratedSource("Expensive Buds", "https://storeA.com/a", "storeA.com", "₹4,500"),
                CorroboratedSource("Budget Buds", "https://storeB.com/b", "storeB.com", "₹2,499")
            ),
            maxPrice = 3000.0
        )
        assertEquals(1, rows.size)
        assertEquals("storeB.com", rows[0].domain)

        assertNull(OndwaveBrowserOsEngine.parseOsCommand("scroll down"))
        assertNull(OndwaveBrowserOsEngine.parseOsCommand("mute"))
    }
}

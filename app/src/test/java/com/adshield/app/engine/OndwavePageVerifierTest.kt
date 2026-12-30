package com.adshield.app.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class OndwavePageVerifierTest {

    @Test
    fun `flags debunked clickbait and insecure pages honestly`() {
        val report = OndwavePageVerifier.verify(
            title = "SHOCKING TRUTH!! You won't believe this miracle cure!!",
            url = "http://fake-health-news.xyz/miracle",
            host = "fake-health-news.xyz",
            bodyText = "Act immediately and share before deleted. A viral post claims drinking lemon salt water cures diabetes in 48 hours according to anonymous sources. Double your money with guaranteed returns today.",
            author = "",
            published = "",
            sources = listOf(
                CorroboratedSource(
                    title = "Fact check: False claim that lemon salt water cures diabetes",
                    url = "https://www.reuters.com/fact-check/lemon-water-false",
                    domain = "reuters.com",
                    snippet = "The viral claim is false and debunked by medical experts. No evidence that lemon salt water cures diabetes."
                )
            ),
            aiGeneratedProb = 72
        )

        assertEquals(OndwavePageVerifier.VerdictTone.RISK, report.verdictTone)
        assertTrue(report.trustScore < 40)
        assertTrue(report.debunkHitCount >= 1)
        assertTrue(report.redFlags.any { it.title.contains("Fact-check", ignoreCase = true) })
        assertTrue(report.redFlags.any { it.title.contains("Unencrypted", ignoreCase = true) })
        assertTrue(report.redFlags.any { it.title.contains("Sensational", ignoreCase = true) })
        assertTrue(report.checks.any { it.status == OndwavePageVerifier.ClaimStatus.DISPUTED })
    }

    @Test
    fun `corroborates reputable multi-source reporting cleanly`() {
        val report = OndwavePageVerifier.verify(
            title = "Central bank holds benchmark interest rate steady at 4.5 percent",
            url = "https://www.bbc.com/news/business-12345",
            host = "bbc.com",
            bodyText = "The central bank announced Wednesday that its benchmark interest rate remains at 4.5 percent following the latest inflation report. Policymakers cited steady employment growth and easing core inflation during the fourth quarter.",
            author = "Jane Reporter",
            published = "2026-12-30",
            sources = listOf(
                CorroboratedSource(
                    title = "Central bank keeps interest rate unchanged at 4.5 percent",
                    url = "https://www.reuters.com/markets/rates-hold",
                    domain = "reuters.com",
                    snippet = "Policymakers held the benchmark interest rate at 4.5 percent citing easing core inflation and steady employment growth."
                ),
                CorroboratedSource(
                    title = "Rates remain at 4.5 percent after inflation report",
                    url = "https://apnews.com/article/central-bank-rate",
                    domain = "apnews.com",
                    snippet = "The central bank announced Wednesday that interest rates remain steady at 4.5 percent."
                )
            ),
            aiGeneratedProb = 12
        )

        assertEquals(OndwavePageVerifier.VerdictTone.GOOD, report.verdictTone)
        assertTrue(report.trustScore >= 80)
        assertEquals(2, report.independentSourceCount)
        assertEquals(2, report.reputableSourceCount)
        assertEquals(0, report.debunkHitCount)
        assertTrue(report.checks.any { it.status == OndwavePageVerifier.ClaimStatus.SUPPORTED })
        assertTrue(report.extractiveBullets.isNotEmpty())
    }

    @Test
    fun `marks unknown uncorroborated pages as unverified instead of inflating confidence`() {
        val report = OndwavePageVerifier.verify(
            title = "Local blog post about a new café opening downtown",
            url = "https://example-notes.org/cafe-opening",
            host = "example-notes.org",
            bodyText = "A small espresso bar opened quietly near the main station earlier this week serving single-origin pour-overs and fresh croissants every morning.",
            author = "Alex",
            published = "2026-12-28",
            sources = emptyList(),
            aiGeneratedProb = 10
        )

        assertEquals("Unverified", report.verdict)
        assertEquals(OndwavePageVerifier.VerdictTone.NEUTRAL, report.verdictTone)
        assertEquals(0, report.independentSourceCount)
    }

    @Test
    fun `filters YouTube player UI noise and hashtag spam from claims checked`() {
        val report = OndwavePageVerifier.verify(
            title = "Charlie Puth - Attention [Official Video]",
            url = "https://m.youtube.com/watch?v=nfs8NYg7yQM",
            host = "m.youtube.com",
            bodyText = "#CharliePuth #Attention #MusicVideo Playback Position: [0:15]. Subscribe for the latest music videos, performances, and more. Attention is the lead single from Voicenotes released in 2018.",
            sources = emptyList(),
            aiGeneratedProb = 10
        )
        assertTrue(report.checks.none { it.claimText.contains("Playback Position", ignoreCase = true) })
        assertTrue(report.checks.none { it.claimText.contains("Subscribe for", ignoreCase = true) })
        assertTrue(report.checks.any { it.claimText.contains("Voicenotes", ignoreCase = true) })
    }

    @Test
    fun `structurally truncates reply threads, legal footers, and promoted ads`() {
        val report = OndwavePageVerifier.verify(
            title = "Space agency restores cooling loops",
            url = "https://x.com/NASA/status/123",
            host = "x.com",
            bodyText = """
                Astronauts completed their third spacewalk to restore both external cooling loops on the station.
                ## Conversation
                @randomuser 12h Some unrelated reply that should never be checked as a claim.
                Special promo Ad from example.com 3K views click here now.
                Terms of Service apply to all users worldwide.
            """.trimIndent(),
            sources = emptyList(),
            aiGeneratedProb = 10
        )
        assertTrue(report.checks.none { it.claimText.contains("unrelated reply", ignoreCase = true) })
        assertTrue(report.checks.none { it.claimText.contains("Ad from example", ignoreCase = true) })
        assertTrue(report.checks.none { it.claimText.contains("Terms of Service", ignoreCase = true) })
        assertTrue(report.checks.any { it.claimText.contains("cooling loops", ignoreCase = true) })
    }

    @Test
    fun `strips X accessibility keyboard shortcut headers from claims`() {
        val report = OndwavePageVerifier.verify(
            title = "Breaking transfer rumor",
            url = "https://x.com/Example/status/456",
            host = "x.com",
            bodyText = "## To view keyboard shortcuts, press question mark View keyboard shortcuts ## Post # MatchdayHQ on X: \" | BREAKING: Arsenal are considering a January transfer move for the winger and have made enquiries.",
            sources = emptyList(),
            aiGeneratedProb = 10
        )
        assertTrue(report.checks.none { it.claimText.contains("keyboard shortcuts", ignoreCase = true) })
        assertTrue(report.checks.any { it.claimText.contains("Arsenal", ignoreCase = true) })
    }
}

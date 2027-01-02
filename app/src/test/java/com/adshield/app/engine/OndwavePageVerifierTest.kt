package com.adshield.app.engine

import java.time.LocalDate
import java.time.ZoneOffset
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

    @Test
    fun `splits compound sentences into separate claims and builds crisp search queries`() {
        val claims = OndwavePageVerifier.extractVerifiableClaims(
            title = "Quarterly report",
            bodyText = "Revenue rose 18% to 4.2 billion dollars in Q4 2026; operating margin expanded to 24% across Europe, while hiring slowed by 12% in North America."
        )
        assertTrue(claims.size >= 2)
        val q0 = OndwavePageVerifier.buildClaimSearchQuery(claims[0], "Quarterly report")
        assertTrue(q0.isNotBlank() && q0.length <= 96)
        assertTrue(q0.contains("18%") || q0.contains("24%") || q0.contains("12%"))
    }

    @Test
    fun `classifies social origins structurally via corroboration instead of hardcoded handles`() {
        // Spoofed/uncorroborated handle name alone must NEVER become VERIFIED_SOCIAL
        val uncorroboratedOfficialName = OndwavePageVerifier.classifySourceOrigin(
            url = "https://x.com/ExampleOfficialOrg/status/1000",
            host = "x.com",
            snippet = "Some announcement without independent confirmation.",
            corroboratedByTrustedSource = false
        )
        assertEquals(OndwavePageVerifier.SourceOriginClass.GENERAL_SOCIAL, uncorroboratedOfficialName)

        // Elevated ONLY when independently corroborated by an official/trusted source
        val corroboratedReport = OndwavePageVerifier.verify(
            title = "Spacewalk completed",
            url = "https://x.com/SpaceOpsExample/status/1001",
            host = "x.com",
            bodyText = "Astronauts completed the 6-hour spacewalk outside the orbital station on Dec 28, 2026.",
            sources = listOf(
                CorroboratedSource(
                    title = "Agency confirms orbital spacewalk",
                    url = "https://www.reuters.com/science/spacewalk-2026",
                    domain = "reuters.com",
                    snippet = "In a post from @SpaceOpsExample, astronauts completed the 6-hour spacewalk on Dec 28, 2026.",
                    timestamp = "Dec 28, 2026"
                )
            )
        )
        assertEquals(OndwavePageVerifier.SourceOriginClass.VERIFIED_SOCIAL, corroboratedReport.ownOrigin)

        val relaySocial = OndwavePageVerifier.classifySourceOrigin(
            url = "https://x.com/RandomAggregator/status/2002",
            host = "x.com",
            snippet = "BREAKING: Rumor claims big signing soon [@otheraccount]"
        )
        assertEquals(OndwavePageVerifier.SourceOriginClass.GENERAL_SOCIAL, relaySocial)

        val independentAuthor = OndwavePageVerifier.classifySourceOrigin(
            url = "https://x.com/localwriter/status/3003",
            host = "x.com",
            snippet = "I attended the city budget hearing this morning and reviewed the draft.",
            author = "Maya Patel"
        )
        assertEquals(OndwavePageVerifier.SourceOriginClass.INDEPENDENT_CREATOR, independentAuthor)

        val officialReport = OndwavePageVerifier.verify(
            title = "Agency launches weather satellite",
            url = "https://www.example-agency.gov/missions/weather-sat-2026",
            host = "example-agency.gov",
            bodyText = "The agency launched a new polar weather satellite carrying 4 atmospheric sensors on Dec 28, 2026.",
            author = "Press Office",
            published = "Dec 28, 2026",
            perClaimSources = mapOf(
                "The agency launched a new polar weather satellite carrying 4 atmospheric sensors on Dec 28, 2026." to listOf(
                    CorroboratedSource(
                        title = "Polar weather satellite enters orbit",
                        url = "https://www.reuters.com/science/satellite-2026",
                        domain = "reuters.com",
                        snippet = "The agency launched a polar weather satellite with 4 atmospheric sensors on Dec 28, 2026.",
                        timestamp = "Dec 28, 2026"
                    )
                )
            )
        )
        assertEquals(OndwavePageVerifier.SourceOriginClass.OFFICIAL_WIRE, officialReport.ownOrigin)
        val firstChk = officialReport.checks.first()
        assertEquals(OndwavePageVerifier.ClaimStatus.SUPPORTED, firstChk.status)
        assertEquals("Dec 28, 2026", firstChk.matchedDate)
        assertTrue(firstChk.reliedSnippet.contains("4 atmospheric sensors"))
    }

    @Test
    fun `rejects false-supported transfer rumors, wiki recycled alarms, and truncates RSS dates cleanly`() {
        assertEquals("Nov 17, 2026", OndwavePageVerifier.formatCleanDate("Tue, 17 Nov 2026 08:00:00 GMT"))
        assertEquals("Dec 30, 2026", OndwavePageVerifier.formatCleanDate("Wed, 30 Dec 2026 13:28:00 +0000"))
        val recentSourceDate = LocalDate.now(ZoneOffset.UTC)

        val report = OndwavePageVerifier.verify(
            title = "MAJOR BREAKING: Club A interested in signing Player X from Club B",
            url = "https://x.com/UnverifiedRumor/status/555",
            host = "x.com",
            bodyText = "MAJOR BREAKING: Club A will offer Forward Y plus €10m for the midfielder in the summer. Club A have been monitoring Player X for two years now and plan to strike soon.",
            sources = listOf(
                CorroboratedSource(
                    title = "2026 Cup Final - Wikipedia",
                    url = "https://en.wikipedia.org/wiki/2026_Cup_Final",
                    domain = "en.wikipedia.org",
                    snippet = "The match took place on 22 March 2026 featuring Player X.",
                    timestamp = "Mar 22, 2026"
                ),
                CorroboratedSource(
                    title = "Forward Y signs new Club A deal worth €470,000 a week until 2032",
                    url = "https://example-sport.org/forward-deal",
                    domain = "example-sport.org",
                    snippet = "Forward Y signed a contract extension with Club A worth €470,000 a week.",
                    timestamp = recentSourceDate.minusDays(10).toString()
                ),
                CorroboratedSource(
                    title = "Club B hail director as Player X agrees £300k-a-week contract",
                    url = "https://example-news.org/player-contract",
                    domain = "example-news.org",
                    snippet = "Player X agreed a new long-term contract extension with Club B.",
                    timestamp = recentSourceDate.minusDays(5).toString()
                )
            )
        )
        assertTrue(report.checks.none { it.status == OndwavePageVerifier.ClaimStatus.SUPPORTED })
        assertTrue(report.redFlags.none { it.title.contains("recycled", ignoreCase = true) })
        assertTrue(report.checks.none { it.claimText.startsWith("MAJOR BREAKING:", ignoreCase = true) })
        assertEquals(
            OndwavePageVerifier.SourceOriginClass.REFERENCE_WIKI,
            OndwavePageVerifier.classifySourceOrigin("https://en.wikipedia.org/wiki/Example", "en.wikipedia.org")
        )
    }

    @Test
    fun `parses ISO timestamps, strips author-only X titles, anchors pronoun claims, and drops off-topic hits`() {
        assertEquals("Dec 31, 2026", OndwavePageVerifier.formatCleanDate("2026-12-31T17:31"))
        assertEquals("Dec 21, 2026", OndwavePageVerifier.formatCleanDate("2026-12-21T09:50:12Z"))
        assertTrue(OndwavePageVerifier.isStaleSourceTimestamp("2 years ago", maxAgeDays = 90))
        assertTrue(OndwavePageVerifier.isStaleSourceTimestamp("3 months ago", maxAgeDays = 90))

        val postBody = "BREAKING: Striker Alpha will be out for three to five months due to a foot injury. Injury also ends his chances of January exit — follows DailyWire story."
        val derived = OndwavePageVerifier.deriveCleanSubjectTitle(
            rawTitle = "Reporter Name (@ReporterHandle) on X",
            bodyText = postBody,
            isSocialHost = true
        )
        assertTrue(derived.contains("Striker Alpha", ignoreCase = true))
        assertTrue(!derived.contains("Reporter Name", ignoreCase = true))

        val pronounQ = OndwavePageVerifier.buildClaimSearchQuery(
            claim = "Injury also ends his chances of January exit — follows DailyWire story.",
            titleAnchor = derived,
            subjectAnchor = "Striker Alpha"
        )
        assertTrue(pronounQ.startsWith("Striker Alpha"))

        val filtered = OndwavePageVerifier.filterRelevantSources(
            sources = listOf(
                CorroboratedSource(
                    title = "Reporter Name (@ReporterHandle) on X: Veteran Star leaves City FC",
                    url = "https://www.reddit.com/r/soccer/old",
                    domain = "reddit.com",
                    snippet = "Veteran Star told City FC he will not extend his contract.",
                    timestamp = "2 years ago"
                ),
                CorroboratedSource(
                    title = "DailyWire: Rival Club accelerates defender pursuit",
                    url = "https://rival-blog.example/defender",
                    domain = "rival-blog.example",
                    snippet = "Rival Club needs a new centre-back in January.",
                    timestamp = "2026-12-21T09:50"
                ),
                CorroboratedSource(
                    title = "Striker Alpha faces 4-6 months out with foot injury",
                    url = "https://sports-news.example/alpha-injury",
                    domain = "sports-news.example",
                    snippet = "> > Striker Alpha will be out for three to five months due to a foot injury.",
                    timestamp = "2026-12-31T17:31"
                )
            ),
            subjectTitle = derived,
            bodyText = postBody,
            authorWordsToIgnore = setOf("reporter", "name", "reporterhandle"),
            requireAnchorEntity = true
        )
        assertEquals(1, filtered.size)
        assertEquals("sports-news.example", filtered.first().domain)
    }

    @Test
    fun `scores official media and reference pages calmly and drops club-prefix-only collisions`() {
        val officialMusic = OndwavePageVerifier.verify(
            title = "Artist Name - Sample Track [Official Music Video]",
            url = "https://www.youtube.com/watch?v=abc123def45",
            host = "youtube.com",
            bodyText = "Official music video for Sample Track. Stream on digital platforms worldwide.",
            sources = emptyList(),
            aiGeneratedProb = 10
        )
        assertEquals(OndwavePageVerifier.VerificationMode.OFFICIAL_MEDIA, officialMusic.mode)
        assertEquals("Official Media", officialMusic.verdict)
        assertEquals(OndwavePageVerifier.VerdictTone.GOOD, officialMusic.verdictTone)
        assertTrue(officialMusic.trustScore >= 80)

        val officialTrailer = OndwavePageVerifier.verify(
            title = "Example Film | Official Trailer",
            url = "https://www.youtube.com/watch?v=xyz987uvw65",
            host = "youtube.com",
            bodyText = "Watch the official trailer for Example Film arriving in theaters next summer.",
            sources = emptyList(),
            aiGeneratedProb = 10
        )
        assertEquals(OndwavePageVerifier.VerificationMode.OFFICIAL_MEDIA, officialTrailer.mode)
        assertEquals(OndwavePageVerifier.VerdictTone.GOOD, officialTrailer.verdictTone)

        val unconfirmedSocial = OndwavePageVerifier.verify(
            title = "Club Gamma contract update",
            url = "https://x.com/SomeAccount/status/999",
            host = "x.com",
            bodyText = "Club Gamma United prepare new long term deals for both Player One and Player Two with higher salaries.",
            sources = listOf(
                CorroboratedSource(
                    title = "Club Gamma United find Veteran Defender successor",
                    url = "https://livescore.example/gamma-defender",
                    domain = "livescore.example",
                    snippet = "A surprise name: Club Gamma United find Veteran Defender's successor for next window.",
                    timestamp = "Nov 30, 2026"
                ),
                CorroboratedSource(
                    title = "Ambitious Club Gamma FC prepare for capital derby",
                    url = "https://citizen.example/gamma-derby",
                    domain = "citizen.example",
                    snippet = "Ambitious Club Gamma FC prepare to measure up in the capital derby.",
                    timestamp = "Dec 12, 2026"
                ),
                CorroboratedSource(
                    title = "FC Rival 6-1 Club Gamma United - Wikipedia",
                    url = "https://en.wikipedia.org/wiki/Rival_vs_Gamma",
                    domain = "en.wikipedia.org",
                    snippet = "The 2017 match ended 6-1 between FC Rival and Club Gamma United."
                )
            )
        )
        assertEquals(OndwavePageVerifier.VerificationMode.SOCIAL_PUBLIC_POST, unconfirmedSocial.mode)
        assertEquals(0, unconfirmedSocial.independentSourceCount)
        assertEquals(OndwavePageVerifier.VerdictTone.NEUTRAL, unconfirmedSocial.verdictTone)
        assertEquals("Unverified", unconfirmedSocial.verdict)
        assertTrue(unconfirmedSocial.checks.none { it.status == OndwavePageVerifier.ClaimStatus.PARTIAL })
        assertTrue(unconfirmedSocial.citationChain.size <= 1)
    }

    @Test
    fun `blocks social echo laundering, strips SERP noise, validates dates, resolves bare host, and caps sources at 10`() {
        val echoReport = OndwavePageVerifier.verify(
            title = "Player Alpha on returning to Club Beta",
            url = "https://x.com/RumorRelay/status/111",
            host = "x.com",
            bodyText = """Player Alpha when asked about returning to Club Beta: "If the coach calls me this January, I'm packing my bags." """,
            sources = listOf(
                CorroboratedSource(
                    title = "Player Alpha on possible return to Club Beta",
                    url = "https://www.facebook.com/SomePage/posts/222",
                    domain = "facebook.com",
                    snippet = """Titles are generated by AI from Meta Player Alpha when asked about returning to Club Beta: "If the coach calls me this January, I'm packing my bags." """,
                    timestamp = "Player Alpha"
                )
            )
        )
        assertTrue(echoReport.checks.none { it.status == OndwavePageVerifier.ClaimStatus.SUPPORTED })
        assertTrue(echoReport.checks.all { it.matchedDate.isBlank() })
        assertTrue(echoReport.summaryLine.contains("social", ignoreCase = true))

        assertEquals("", OndwavePageVerifier.formatCleanDate("Some Person Name", nowEpochDay = 20819))
        assertEquals("", OndwavePageVerifier.formatCleanDate("Dec 31, 2035", nowEpochDay = 20819))
        assertEquals("4 days ago", OndwavePageVerifier.formatCleanDate("4 days ago", nowEpochDay = 20819))
        assertEquals("Dec 22, 2026", OndwavePageVerifier.formatCleanDate("2026-12-22", nowEpochDay = 20819))

        assertEquals(
            OndwavePageVerifier.SourceOriginClass.GENERAL_SOCIAL,
            OndwavePageVerifier.classifySourceOrigin("https://x.com/OrgOne/status/1", "X", "post snippet")
        )

        val cleanedClaims = OndwavePageVerifier.extractVerifiableClaims(
            title = "Launch vehicle overview",
            bodyText = "Search Results # AI Mode Conversation ### AI Mode reply for launch vehicle - OrgName +1 - Stacked height reaches 124 meters on the current orbital configuration. | Col1 | Val1 | | Col2 | Val2 | | Col3 | Val3 |"
        )
        assertTrue(cleanedClaims.none { it.contains("AI Mode", ignoreCase = true) })
        assertTrue(cleanedClaims.none { it.contains("OrgName +1") })
        assertTrue(cleanedClaims.none { it.count { ch -> ch == '|' } >= 3 })

        val manySources = (1..14).map { idx ->
            CorroboratedSource(
                title = "Launch vehicle flight test $idx completed orbital mission",
                url = "https://source$idx.example/article-$idx",
                domain = "source$idx.example",
                snippet = "The launch vehicle completed orbital flight test $idx reaching full height."
            )
        }
        val cappedReport = OndwavePageVerifier.verify(
            title = "Launch vehicle orbital test",
            url = "https://example-notes.org/launch-vehicle",
            host = "example-notes.org",
            bodyText = "The launch vehicle completed its orbital flight test reaching 124 meters height this week.",
            sources = manySources
        )
        assertTrue(cappedReport.independentSourceCount <= 10)
    }

    @Test
    fun `matches paraphrased wire claims via action synonyms and stripped video promos`() {
        val paraphraseReport = OndwavePageVerifier.verify(
            title = "Tech regulator fines cloud vendor",
            url = "https://www.threads.com/@techwatch/post/abc123",
            host = "threads.com",
            bodyText = """
                Author: @techwatch
                Has Embedded Media: yes (1)
                Regulators slashed antitrust tariffs by 15 percent across cloud contracts in Europe.
                Use promo code SAVE20 and check out my link in bio for merch.
                Auto-Captions / Transcript (YouTube):
                European regulators also unveiled new interoperability requirements for cloud providers this month.
            """.trimIndent(),
            sources = listOf(
                CorroboratedSource(
                    title = "EU regulators reduced cloud tariffs by 15% and announced rules",
                    url = "https://www.reuters.com/technology/eu-cloud-tariffs-2026/",
                    domain = "reuters.com",
                    snippet = "European regulators reduced antitrust cloud tariffs by 15% while interoperability requirements launched across Europe.",
                    timestamp = "Dec 28, 2026"
                )
            )
        )
        assertTrue(paraphraseReport.checks.none { it.claimText.contains("SAVE20", ignoreCase = true) })
        assertTrue(paraphraseReport.checks.none { it.claimText.contains("Has Embedded Media", ignoreCase = true) })
        assertTrue(paraphraseReport.checks.any { it.status == OndwavePageVerifier.ClaimStatus.SUPPORTED })
    }
}

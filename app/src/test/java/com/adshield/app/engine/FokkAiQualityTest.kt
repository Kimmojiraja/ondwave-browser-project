package com.adshield.app.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FokkAiQualityTest {

    @Test
    fun `wikipedia visual relevance rejects unrelated films and directors on song queries`() {
        assertFalse(
            FokkSearchAggregator.isWikipediaVisualTitleRelevant(
                entityQuery = "Nadaaniyan",
                candidateTitle = "Mersal",
                candidateDesc = "2017 Tamil action film by Atlee",
                contextHint = "song"
            )
        )
        assertFalse(
            FokkSearchAggregator.isWikipediaVisualTitleRelevant(
                entityQuery = "Quercus Productions",
                candidateTitle = "Sooraj Barjatya",
                candidateDesc = "Indian film director",
                contextHint = "song"
            )
        )
        assertFalse(
            FokkSearchAggregator.isWikipediaVisualTitleRelevant(
                entityQuery = "Akshath",
                candidateTitle = "Bachelor Party (2024 film)",
                candidateDesc = "2024 Indian Malayalam-language comedy film",
                contextHint = "song"
            )
        )
        assertTrue(
            FokkSearchAggregator.isWikipediaVisualTitleRelevant(
                entityQuery = "Jon Jones",
                candidateTitle = "Jon Jones",
                candidateDesc = "American mixed martial artist",
                contextHint = ""
            )
        )
    }

    @Test
    fun `sanitizeLlmOutput strips YouTube description artifacts and fixes punctuation spaces`() {
        val raw = "The song released under Universal Music Group in 2024 YouTube description [1] . It spread across Instagram in mid-2024 [2] ."
        val cleaned = FokkAiEngine.sanitizeLlmOutput(raw)
        assertFalse(cleaned.contains("YouTube description", ignoreCase = true))
        assertFalse(cleaned.contains(" [1] ."))
        assertFalse(cleaned.contains(" [2] ."))
        assertTrue(cleaned.contains("2024[1].") || cleaned.contains("2024 [1]."))
        assertTrue(cleaned.contains("mid-2024[2].") || cleaned.contains("mid-2024 [2]."))

        val bottomRaw = "Summary lead.\n\n**Bottom Line** No confirmed record was found."
        val bottomCleaned = FokkAiEngine.sanitizeLlmOutput(bottomRaw)
        assertTrue(bottomCleaned.contains("**Bottom Line:** No confirmed record was found."))
    }

    @Test
    fun `extractSearchQueries expands goal recency queries for sports follow-ups`() {
        val queries = FokkSearchAggregator.extractSearchQueries("When did Bruno Guimarães scored last")
        assertTrue(queries.any { it.contains("last goal scored", ignoreCase = true) })
        assertTrue(queries.any { it.contains("bruno guimarães", ignoreCase = true) })
    }

    @Test
    fun `deduplicateParagraphs removes redundant repeated credit paragraphs`() {
        val input = """
            Akshath Acharya created "Nadaaniyan" as an indie-pop ode to innocent love.

            Production credits list Akshath Acharya as composer, lyricist, producer, and vocalist, with Abhishek Ghatak handling mix-mastering and Sharic Sequeira directing the video under Universal Music Group in 2024.

            Production support comes from Abhishek Ghatak (mix-master) and Sharic Sequeira (video direction), released under Universal Music Group in 2024 with Akshath Acharya as vocalist, composer, and producer.

            **Bottom Line** — "Nadaaniyan" became a breakout 2024 viral indie track.
        """.trimIndent()

        val deduped = FokkAiEngine.deduplicateParagraphs(input)
        val firstCreditIdx = deduped.indexOf("Abhishek Ghatak")
        val lastCreditIdx = deduped.lastIndexOf("Abhishek Ghatak")
        assertTrue(firstCreditIdx >= 0)
        assertEquals(firstCreditIdx, lastCreditIdx)
        assertTrue(deduped.contains("Bottom Line"))
    }

    @Test
    fun `deduplicateParagraphs strips repeated closing thematic recap without numbers`() {
        val input = """
            The post captures Mikel Arteta praising Bruno Guimarães for a specific goal celebration, attributing the player's success to his intense desire and focus rather than just physical talent. Arteta's comment about "beautiful ears" suggests Bruno is attuned to coaching.

            ### Background
            This post references Arteta commenting after Arsenal's 2026 Premier League fixture against Bournemouth at the Emirates Stadium.

            Arteta's light-hearted remark about "beautiful ears" reinforces the positive chemistry between manager and player, highlighting Bruno's focus and intense desire.

            **Bottom Line:** Arteta praised Bruno Guimarães's competitive mentality.
        """.trimIndent()

        val deduped = FokkAiEngine.deduplicateParagraphs(input)
        assertEquals(deduped.indexOf("beautiful ears"), deduped.lastIndexOf("beautiful ears"))
        assertTrue(deduped.contains("Bournemouth"))
        assertTrue(deduped.contains("**Bottom Line:**"))
    }

    @Test
    fun `music artist matching rejects wrong title-parsed artists and extracts query artists`() {
        assertTrue(FokkSearchAggregator.isSameMusicArtist("Sid Sriram", "Sid Sriram & Aishwarya Ravichandran"))
        assertTrue(FokkSearchAggregator.isSameMusicArtist("Beverly Ann", "Beverly Ann"))
        assertFalse(FokkSearchAggregator.isSameMusicArtist("Bharat Kamma", "Mohit Lalwani & Bharat Kamal"))
        assertFalse(FokkSearchAggregator.isSameMusicArtist("", "Sid Sriram"))

        assertEquals("Sid sriram", FokkSearchAggregator.extractMusicArtistFromQuery("Sid sriram best songs in Telugu"))
        assertEquals("Arijit Singh", FokkSearchAggregator.extractMusicArtistFromQuery("best songs of Arijit Singh"))
        assertEquals("Sid Sriram", FokkSearchAggregator.extractMusicArtistFromQuery("Sid Sriram's top tracks"))
        assertEquals("", FokkSearchAggregator.extractMusicArtistFromQuery("Any other best songs from this singer"))
        assertEquals("", FokkSearchAggregator.extractMusicArtistFromQuery("What is this song about and who are the artists?"))
    }

    @Test
    fun `catalog follow-ups with adjectives select showcase layouts and vary by turn`() {
        assertEquals(
            FokkAiEngine.AnswerFormatMode.CURATED_SHOWCASE,
            FokkAiEngine.classifyAnswerFormatMode("Any other best songs from this singer")
        )
        assertEquals(
            FokkAiEngine.AnswerFormatMode.CURATED_SHOWCASE,
            FokkAiEngine.classifyAnswerFormatMode("Sid sriram best songs in Telugu")
        )
        val bp0 = FokkAiEngine.buildQueryFormatBlueprint("Any other best songs from this singer", turnCount = 0)
        val bp1 = FokkAiEngine.buildQueryFormatBlueprint("Any other best songs from this singer", turnCount = 1)
        assertTrue(bp0.contains("Ranked / Curated Entries"))
        assertTrue(bp0 != bp1)
    }

    @Test
    fun `curated showcase rotates through five distinct modern layouts`() {
        val blueprints = (0..4).map {
            FokkAiEngine.buildQueryFormatBlueprint("Sid sriram best songs in Telugu", turnCount = it)
        }
        assertEquals(5, blueprints.toSet().size)
        assertTrue(blueprints.any { it.contains("Editor's Picks") })
        assertTrue(blueprints.any { it.contains("Quick Picks") })
        assertTrue(blueprints.any { it.contains("At a Glance") })
    }

    @Test
    fun `buildQueryFormatBlueprint selects distinct layouts per intent`() {
        val songBp = FokkAiEngine.buildQueryFormatBlueprint("What does this song mean", "m.youtube.com")
        val sportsBp = FokkAiEngine.buildQueryFormatBlueprint("Popular fights of Jon Jones")
        val vsBp = FokkAiEngine.buildQueryFormatBlueprint("iPhone 16 vs Galaxy S25 review")
        assertTrue(songBp.contains("Thematic & Credits Breakdown"))
        assertTrue(sportsBp.contains("Records & Tactical Breakdown"))
        assertTrue(vsBp.contains("Structured Comparison"))
    }

    @Test
    fun `cleanPublisherName formats Indian outlets and sports sources cleanly`() {
        assertEquals("HerZindagi", FokkSearchAggregator.cleanPublisherName("www.herzindagi.com"))
        assertEquals("Indian Express", FokkSearchAggregator.cleanPublisherName("indianexpress.com"))
        assertEquals("The Hindu", FokkSearchAggregator.cleanPublisherName("www.thehindu.com"))
        assertEquals("Apple Music", FokkSearchAggregator.cleanPublisherName("music.apple.com"))
        assertEquals("UFC", FokkSearchAggregator.cleanPublisherName("www.ufc.com"))
    }

    @Test
    fun `isCandidateRelevantToQuery rejects generic word collisions on music video queries`() {
        val q = "Where did that old man going Waiting For Love Avicii"
        assertFalse(
            FokkSearchAggregator.isCandidateRelevantToQuery(
                query = q,
                candidateTitle = "Man arrested on suspicion of murdering 16-year-old girl",
                candidateSnippet = "Police investigation in London regarding an old case.",
                sourceType = "NEWS"
            )
        )
        assertFalse(
            FokkSearchAggregator.isCandidateRelevantToQuery(
                query = q,
                candidateTitle = "They mocked him in German",
                candidateSnippet = "Nobody was sure of the old man word they heard.",
                sourceType = "SOCIAL"
            )
        )
        assertTrue(
            FokkSearchAggregator.isCandidateRelevantToQuery(
                query = q,
                candidateTitle = "Waiting for Love (Avicii song) - Wikipedia",
                candidateSnippet = "The music video follows an elderly man searching for his wife on a scooter.",
                sourceType = "WEB"
            )
        )
    }

    @Test
    fun `extractSearchQueries expands narrative scene and lyrics queries generically`() {
        val sceneQueries = FokkSearchAggregator.extractSearchQueries("Waiting For Love music video plot")
        assertTrue(sceneQueries.any { it.contains("plot story explained", ignoreCase = true) })
        assertTrue(sceneQueries.any { it.contains("waiting", ignoreCase = true) && it.contains("love", ignoreCase = true) })

        val lyricQueries = FokkSearchAggregator.extractSearchQueries("Waiting For Love full lyrics")
        assertTrue(lyricQueries.any { it.contains("lyrics", ignoreCase = true) && it.contains("genius", ignoreCase = true) })
    }

    @Test
    fun `classifyAnswerFormatMode and buildQueryFormatBlueprint vary layout by intent`() {
        assertEquals(
            FokkAiEngine.AnswerFormatMode.STORY_NARRATION,
            FokkAiEngine.classifyAnswerFormatMode("Where did that character go at the end?")
        )
        assertEquals(
            FokkAiEngine.AnswerFormatMode.LYRICS_SHEET,
            FokkAiEngine.classifyAnswerFormatMode("Give me the full lyrics")
        )
        assertEquals(
            FokkAiEngine.AnswerFormatMode.CHRONOLOGY_TIMELINE,
            FokkAiEngine.classifyAnswerFormatMode("Show the timeline and evolution of smartphones")
        )
        assertEquals(
            FokkAiEngine.AnswerFormatMode.QUICK_DIRECT_FACT,
            FokkAiEngine.classifyAnswerFormatMode("When was Avicii born?")
        )
        assertEquals(
            FokkAiEngine.AnswerFormatMode.SOCIAL_POST_DECODER,
            FokkAiEngine.classifyAnswerFormatMode("Explain this post", pageHost = "x.com")
        )

        val storyBp = FokkAiEngine.buildQueryFormatBlueprint("Narrate the story of this video")
        val lyricsBp = FokkAiEngine.buildQueryFormatBlueprint("Write the full lyrics")
        val turn0 = FokkAiEngine.buildQueryFormatBlueprint("Tell me about black holes", turnCount = 0)
        val turn1 = FokkAiEngine.buildQueryFormatBlueprint("Tell me about black holes", turnCount = 1)
        assertTrue(storyBp.contains("Narrative Story Arc"))
        assertTrue(lyricsBp.contains("Lyrics & Verse Sheet"))
        assertTrue(turn0 != turn1)
    }

    @Test
    fun `planVisualInterleaving prevents back to back visuals and guarantees text separation`() {
        val proseBeforeTable = """
            The animated video follows an elderly widower setting out on a long journey across shifting seasons to find his missing partner.

            | Detail | Value |
            | --- | --- |
            | Artist | Avicii |
            | Release | 2015 |

            His bright red mobility scooter carries him through rain, snow, and city streets while memories guide every turn.

            Eventually the long road brings him back into the warm embrace of the woman he never stopped loving.
        """.trimIndent()

        val splitPlan = FokkAiEngine.planVisualInterleaving(proseBeforeTable, wantMiddleVisual = true, wantBottomVisual = true)
        assertTrue(splitPlan.showMiddleVisual)
        assertTrue(splitPlan.bottomMarkdown.isNotBlank())
        assertFalse(splitPlan.topMarkdown.trimEnd().endsWith("| 2015 |"))
        assertFalse(splitPlan.bottomMarkdown.trimStart().startsWith("| Detail"))
        assertTrue(splitPlan.showBottomVisual)

        val endsWithTable = """
            Here is a concise factual introduction summarizing the track and its core production team in Sweden.

            | Credit | Name |
            | --- | --- |
            | Artist | Avicii |
        """.trimIndent()
        val blockedPlan = FokkAiEngine.planVisualInterleaving(endsWithTable, wantMiddleVisual = true, wantBottomVisual = true)
        assertFalse(blockedPlan.showMiddleVisual)
        assertFalse(blockedPlan.showBottomVisual)

        val singleParagraph = "The elderly protagonist leaves his lonely home on a small scooter and rides across countryside roads until he joyfully reunites with his beloved partner."
        val singlePlan = FokkAiEngine.planVisualInterleaving(singleParagraph, wantMiddleVisual = true, wantBottomVisual = true)
        assertTrue(singlePlan.showMiddleVisual)
        assertFalse(singlePlan.showBottomVisual)
    }

    @Test
    fun `youtube behind the scenes routes to MECHANISM_EXPLAINER and sanitizeLlmOutput preserves escaped stars and splits walls of prose`() {
        assertEquals(
            FokkAiEngine.AnswerFormatMode.MECHANISM_EXPLAINER,
            FokkAiEngine.classifyAnswerFormatMode(
                "How did the choreography for the opening scene get created",
                pageHost = "m.youtube.com"
            )
        )

        val starSample = "- **Artist** — \\*NSYNC (American boy band)"
        val cleanedStar = FokkAiEngine.sanitizeLlmOutput(starSample)
        assertTrue(cleanedStar.contains("\\*NSYNC"))

        val denseWall = "The choreography for the opening scene was not newly created for the film and instead adapts the classic music video dance. Director Shawn Levy and Ryan Reynolds chose the track specifically for its recognizable puppetry movement. Choreographer Darrin Dewitt Henson originally designed those signature synchronized steps for the group in 2000. Synchronizing the suit costume with sharp robotic gestures immediately gave the opening title sequence its viral punch."
        val splitResult = FokkAiEngine.sanitizeLlmOutput(denseWall)
        assertTrue(splitResult.contains("\n\n"))
    }

    @Test
    fun `FokkHaloEngine detects near black frames and skips letterbox bars`() {
        val blackFrame = IntArray(24 * 14) { 0xFF030303.toInt() }
        assertTrue(FokkHaloEngine.isFrameNearBlack(blackFrame))

        // Simulate 21:9 letterboxed movie frame: pure black top & bottom rows, vibrant teal top scene & warm orange bottom scene
        val w = 24
        val h = 14
        val letterboxed = IntArray(w * h) { 0xFF000000.toInt() }
        for (y in 2 until 7) {
            for (x in 0 until w) {
                letterboxed[y * w + x] = 0xFF00B4D8.toInt()
            }
        }
        for (y in 7 until 12) {
            for (x in 0 until w) {
                letterboxed[y * w + x] = 0xFFFF6B35.toInt()
            }
        }
        assertFalse(FokkHaloEngine.isFrameNearBlack(letterboxed))
        val edge = FokkHaloEngine.extractEdgePaletteFromPixels(letterboxed, w, h)
        // Top strip skips outer black letterbox row and picks blue-cyan dominant channel (B > R)
        val topR = (edge.top ushr 16) and 0xFF
        val topB = edge.top and 0xFF
        assertTrue(topB > topR)
        // Bottom strip skips outer black letterbox row and picks warm orange-red channel (R > B)
        val botR = (edge.bottom ushr 16) and 0xFF
        val botB = edge.bottom and 0xFF
        assertTrue(botR > botB)

        // Artwork quantization ignores dark corners and picks saturated purple/indigo center
        val artPixels = IntArray(16 * 16) { 0xFF0A0A0D.toInt() }
        for (y in 4 until 12) {
            for (x in 4 until 12) {
                artPixels[y * 16 + x] = 0xFF7C3AED.toInt()
            }
        }
        val artPalette = FokkHaloEngine.extractPaletteFromArtworkPixels(artPixels, 16, 16)
        assertTrue(((artPalette.accent ushr 16) and 0xFF) > 60 && (artPalette.accent and 0xFF) > 120)
    }

    @Test
    fun `FokkHaloEngine parses LRC and YouTube timedtext lyrics and resolves active lyric progress`() {
        val sampleLrc = """
            [ar:The Weeknd]
            [ti:Blinding Lights]
            [00:13.50]I've been tryna call
            [00:16.20][01:12.40]I've been on my own for long enough
            [00:20.00]Maybe you can show me how to love, maybe
        """.trimIndent()
        val parsed = FokkHaloEngine.parseLrcLyrics(sampleLrc)
        assertEquals(4, parsed.size)
        assertEquals(13_500L, parsed[0].timeMs)
        assertEquals("I've been tryna call", parsed[0].text)
        assertEquals(72_400L, parsed[3].timeMs)

        val stateMid = FokkHaloEngine.findActiveLyricState(parsed, positionMs = 17_500L, offsetMs = 0)
        assertTrue(stateMid != null)
        assertEquals("I've been on my own for long enough", stateMid!!.currentLine)
        assertEquals("Maybe you can show me how to love, maybe", stateMid.nextLine)
        assertTrue(stateMid.lineProgress in 0.25f..0.45f)

        val offsetLead = FokkHaloEngine.findActiveLyricState(parsed, positionMs = 15_950L, offsetMs = 300)
        assertEquals("I've been on my own for long enough", offsetLead?.currentLine)

        val ytJson = """
            {"events":[
              {"tStartMs":1200,"segs":[{"utf8":"[Music]"}]},
              {"tStartMs":4500,"segs":[{"utf8":"First "},{"utf8":"sung line"}]},
              {"tStartMs":9000,"segs":[{"utf8":"Second line"}]}
            ]}
        """.trimIndent()
        val ytParsed = FokkHaloEngine.parseYouTubeTimedTextLyrics(ytJson)
        assertEquals(2, ytParsed.size)
        assertEquals(4500L, ytParsed[0].timeMs)
        assertEquals("First sung line", ytParsed[0].text)
    }

    @Test
    fun `HaloVisualStyle and AiRequestControl and blocked rumor domains behave deterministically`() {
        assertEquals(HaloVisualStyle.PULSE_SPECTRUM, HaloVisualStyle.fromId("spectrum_bars"))
        assertEquals(HaloVisualStyle.AURORA_WASH, HaloVisualStyle.fromId("unknown_style"))
        assertEquals(HaloLyricMode.COMPACT, HaloLyricMode.fromId("compact"))
        assertEquals(HaloLyricMode.DUAL_LINE, HaloLyricMode.fromId("unknown"))
        assertTrue(FokkHaloEngine.CUSTOM_THEMES.size >= 8)

        val ctrl = AiRequestControl()
        assertFalse(ctrl.isCancelled)
        ctrl.cancel()
        assertTrue(ctrl.isCancelled)

        assertTrue(FokkSearchAggregator.isBlockedDomain("www.footballwhispers.com"))
        assertTrue(FokkSearchAggregator.isBlockedDomain("howpremium.com"))
        assertTrue(FokkSearchAggregator.isBlockedDomain("kickscore.net"))
        assertFalse(FokkSearchAggregator.isBlockedDomain("bbc.com"))
    }

    @Test
    fun `hinglish price search, dated premise checks, and answer formats are safety-aware`() {
        val queries = FokkSearchAggregator.extractSearchQueries("iphone ki latest price india mein kya hai")
        assertTrue(queries.first().contains("iPhone latest price india", ignoreCase = true))
        val seasonQueries = FokkSearchAggregator.extractSearchQueries("Who won the Premier League last season, and how many titles do they have?")
        val completedSeasonPattern = Regex("""\d{4}-\d{2}""")
        assertTrue(
            seasonQueries.any {
                it.contains("Premier League", ignoreCase = true) && completedSeasonPattern.containsMatchIn(it)
            }
        )

        val verifiedTuesdaySource = CorroboratedSource(
            title = "Prime Minister's Tuesday speech backs reservation bill",
            url = "https://example.gov/speech",
            domain = "example.gov",
            snippet = "On Tuesday the Prime Minister discussed the reservation bill.",
            sourceType = "FACT_DB",
            timestamp = "2026-12-15"
        )
        val unrelatedTuesdaySource = verifiedTuesdaySource.copy(
            title = "Prime Minister's Tuesday speech on delimitation bill",
            snippet = "On Tuesday the Prime Minister discussed the delimitation bill."
        )
        val datedQuestion = "What did the Prime Minister of India say in their speech last Tuesday about a new reservation bill?"
        assertTrue(FokkAiEngine.isDatedPremiseSupported(datedQuestion, listOf(verifiedTuesdaySource)))
        assertFalse(FokkAiEngine.isDatedPremiseSupported(datedQuestion, listOf(unrelatedTuesdaySource)))

        assertEquals(
            FokkAiEngine.AnswerFormatMode.LIVE_DATA_SNAPSHOT,
            FokkAiEngine.classifyAnswerFormatMode("What is the USD to INR rate right now?")
        )
        assertEquals(
            FokkAiEngine.AnswerFormatMode.HEALTH_GUIDANCE,
            FokkAiEngine.classifyAnswerFormatMode("What is the recommended daily water intake for an adult?")
        )
        assertEquals(
            FokkAiEngine.AnswerFormatMode.AMBIGUITY_CLARIFIER,
            FokkAiEngine.classifyAnswerFormatMode("Tell me about Mercury")
        )
    }

    @Test
    fun `evidence gate strips unsupported conversions, preserves lists, and reconciles conflicts`() {
        val intakeSource = CorroboratedSource(
            title = "National Academies adequate intake",
            url = "https://example.gov/water",
            domain = "example.gov",
            snippet = "Men should consume 3.7 L of total water per day.",
            sourceType = "FACT_DB"
        )
        // Surgical stripping: preserves the sourced headline "3.7 L" while removing unsupported "(13 cups)"
        val derived = FokkAiEngine.applyEvidenceGroundingGate(
            query = "What is the recommended daily water intake for an adult?",
            answer = "**Men:** 3.7 L (13 cups) per day[1].\nAdding roughly 0.3–0.5 L per hour of exercise is typical.",
            sources = listOf(intakeSource)
        )
        assertTrue(derived.contains("3.7 L"))
        assertFalse(derived.contains("13 cups"))
        assertFalse(derived.contains("0.3"))

        // Wrong-unit conversion sharing the same bare numeral ("3.7 cups" vs "3.7 L") must be stripped
        val wrongUnit = FokkAiEngine.applyEvidenceGroundingGate(
            query = "What is the recommended daily water intake for an adult?",
            answer = "**Men:** 3.7 L (3.7 cups) per day[1].",
            sources = listOf(intakeSource)
        )
        assertTrue(wrongUnit.contains("3.7 L"))
        assertFalse(wrongUnit.contains("3.7 cups"))

        // Unsupported headline prices and table-row prices must be dropped even without estimate cues
        val priceSource = CorroboratedSource(
            title = "iPhone 16 official pricing",
            url = "https://example.com/iphone",
            domain = "example.com",
            snippet = "The iPhone 16 starts at $799.",
            sourceType = "FACT_DB"
        )
        val priceDraft = """
            The iPhone 16 starts at $799[1].
            The iPhone 16 Plus starts at $999[1].
            | Model | Starting Price |
            | --- | --- |
            | iPhone 16 | $799 |
            | iPhone 16 Pro | $1,499 |
        """.trimIndent()
        val priceResult = FokkAiEngine.applyEvidenceGroundingGate("iPhone 16 price", priceDraft, listOf(priceSource))
        assertTrue(priceResult.contains("$799"))
        assertFalse(priceResult.contains("$999"))
        assertFalse(priceResult.contains("$1,499"))

        // Quotes must be substantiated by the source(s) cited on that line, not a different source
        val quoteSource1 = CorroboratedSource(
            title = "Canberra overview",
            url = "https://example.org/canberra",
            domain = "example.org",
            snippet = "Canberra is the capital city of Australia.",
            sourceType = "ENCYCLOPEDIA"
        )
        val quoteSource2 = CorroboratedSource(
            title = "Energy policy briefing",
            url = "https://example.gov/energy",
            domain = "example.gov",
            snippet = "The minister stated: \"We will expand clean energy funding this year.\"",
            sourceType = "NEWS"
        )
        val misattributedQuote = FokkAiEngine.applyEvidenceGroundingGate(
            query = "What did the minister say?",
            answer = "The minister announced \"We will expand clean energy funding this year\"[1].\nCanberra is the capital of Australia[1].",
            sources = listOf(quoteSource1, quoteSource2)
        )
        assertFalse(misattributedQuote.contains("expand clean energy funding"))
        assertTrue(misattributedQuote.contains("Canberra"))
        val correctlyCitedQuote = FokkAiEngine.applyEvidenceGroundingGate(
            query = "What did the minister say?",
            answer = "The minister announced \"We will expand clean energy funding this year\"[2].",
            sources = listOf(quoteSource1, quoteSource2)
        )
        assertTrue(correctlyCitedQuote.contains("expand clean energy funding"))

        // Numbered lists and general-knowledge answers with no web sources must not be deleted
        val howToAnswer = "1. Open Settings.\n2. Tap Privacy.\n3. Enable DNS protection."
        assertEquals(
            howToAnswer,
            FokkAiEngine.applyEvidenceGroundingGate("How to enable DNS protection?", howToAnswer, emptyList())
        )

        // Same-section conflicting cup counts are reconciled cleanly
        val consistentSource = intakeSource.copy(snippet = "One source lists 3.7 L (13 cups); another lists 3.7 L (15.5 cups).")
        val conflict = FokkAiEngine.applyEvidenceGroundingGate(
            query = "What is the recommended daily water intake for an adult?",
            answer = "- **Men:** 3.7 L (13 cups)[1].\n- **Men:** 3.7 L (15.5 cups)[1].",
            sources = listOf(consistentSource)
        )
        assertFalse(conflict.contains("15.5 cups"))
        assertTrue(conflict.contains("consistent", ignoreCase = true))

        // Different ### product sections with the same bold label ("Starting Price") must NOT conflict
        val multiProduct = """
            ### iPhone 16
            - **Starting Price:** ₹79,900

            ### iPhone 16 Pro
            - **Starting Price:** ₹1,19,900
        """.trimIndent()
        val reconciledMulti = FokkAiEngine.applyNumericConsistencyGate(multiProduct)
        assertTrue(reconciledMulti.contains("79,900"))
        assertTrue(reconciledMulti.contains("1,19,900"))
        assertFalse(reconciledMulti.contains("differing figures", ignoreCase = true))
    }

    @Test
    fun `dated premise, rumour gate, disambiguation, sports domain, and commons image checks prevent regressions`() {
        // Explicit date mismatch must be rejected even when topic matches
        val dec10Source = CorroboratedSource(
            title = "Parliament debates reservation bill",
            url = "https://example.gov/bill",
            domain = "example.gov",
            snippet = "On 10 December 2026 Parliament discussed the reservation bill.",
            sourceType = "FACT_DB",
            timestamp = "2026-12-10"
        )
        assertFalse(
            FokkAiEngine.isDatedPremiseSupported(
                "What did the Prime Minister say on 15 December 2026 about the reservation bill?",
                listOf(dec10Source)
            )
        )
        assertTrue(
            FokkAiEngine.isDatedPremiseSupported(
                "What did the Prime Minister say on 10 December 2026 about the reservation bill?",
                listOf(dec10Source)
            )
        )
        // Open historical & weather queries should not be falsely blocked
        assertTrue(FokkAiEngine.isDatedPremiseSupported("What happened on 15 August 1947?", emptyList()))
        assertTrue(FokkAiEngine.isDatedPremiseSupported("What is the weather on 20 December 2026?", emptyList()))

        // Rumour gate must not hijack non-rumour queries like UPI transfers or moving countries
        val upiAnswer = "Open your UPI app and enter the recipient's UPI ID to transfer money."
        assertEquals(
            upiAnswer,
            FokkAiEngine.applyRumourStatusGate("How to transfer money via UPI?", upiAnswer, emptyList())
        )
        val canadaAnswer = "Moving to Canada requires choosing an immigration pathway such as Express Entry."
        assertEquals(
            canadaAnswer,
            FokkAiEngine.applyRumourStatusGate("Tips for moving to Canada", canadaAnswer, emptyList())
        )

        // Disambiguation blueprint must reflect the queried term, not hardcoded Mercury
        val jaguarBp = FokkAiEngine.buildQueryFormatBlueprint("Tell me about Jaguar")
        assertTrue(jaguarBp.contains("Which Jaguar?"))
        assertFalse(jaguarBp.contains("Which Mercury?"))

        // Sports-only domains vs non-sports queries (prevents ESPN leaking on Canberra)
        assertTrue(FokkSearchAggregator.isSportsOnlyDomain("www.espn.com"))
        assertTrue(FokkSearchAggregator.isSportsOnlyDomain("espncricinfo.com"))
        assertFalse(FokkSearchAggregator.isSportsOnlyDomain("bbc.com"))
        assertFalse(FokkSearchAggregator.isSportsIntentQuery("What is the capital of Australia?"))
        assertTrue(FokkSearchAggregator.isSportsIntentQuery("Who won the Premier League last season?"))
        assertTrue(FokkSearchAggregator.isSportsIntentQuery("Live sports scores"))

        // Commons image relevance prevents metro/random photos on hydration/abstract queries
        assertFalse(FokkSearchAggregator.isCommonsImageTitleRelevant("water intake", "File:Delhi Metro Train.jpg"))
        assertFalse(FokkSearchAggregator.isCommonsImageTitleRelevant("Canberra Australia", "File:London Underground Metro.jpg"))
        assertTrue(FokkSearchAggregator.isCommonsImageTitleRelevant("Sydney Opera House", "File:Sydney_Opera_House_Sails.jpg"))

        // Structured source preview extracts clean takeaways instead of raw text/brackets/boilerplate
        val previewPoints = FokkSearchAggregator.extractStructuredPreviewPoints(
            "Canberra became Australia's capital in 1913[1]. It was designed by Walter Burley Griffin. Read more about tourism."
        )
        assertEquals(2, previewPoints.size)
        assertFalse(previewPoints.any { it.contains("[1]") || it.contains("Read more", ignoreCase = true) })
        assertTrue(previewPoints.first().contains("Canberra"))

        // Image URL quality filter rejects logos/icons/placeholders/SVGs while allowing real photos
        assertFalse(FokkSearchAggregator.isReliableVisualImageUrl("https://example.com/assets/site-logo.png"))
        assertFalse(FokkSearchAggregator.isReliableVisualImageUrl("https://example.com/icon.svg"))
        assertFalse(FokkSearchAggregator.isReliableVisualImageUrl("https://www.google.com/s2/favicons?domain=bbc.com"))
        assertTrue(FokkSearchAggregator.isReliableVisualImageUrl("https://upload.wikimedia.org/wikipedia/commons/thumb/a/a0/Sydney_Opera_House.jpg/800px-Sydney_Opera_House.jpg"))

        // Open schedule / discovery queries on a date should NOT be blocked as false event premises
        assertTrue(FokkAiEngine.isDatedPremiseSupported("What major sports events were scheduled for 17 Dec 2026?", emptyList()))
        assertTrue(FokkAiEngine.isDatedPremiseSupported("Which football matches are playing on 20 December 2026?", emptyList()))
        // Named broadcasts/events on a specific date still require corroborating evidence
        assertFalse(FokkAiEngine.isDatedPremiseSupported("Why was the Dune special airing on 17 Dec 2026 cancelled?", emptyList()))
        // Dated page summaries corroborated by active pageContext are allowed
        assertTrue(
            FokkAiEngine.isDatedPremiseSupported(
                "Summarize this video from 17 Dec 2026",
                emptyList(),
                pageContext = "Dune 3 Movie Review uploaded 17 Dec 2026 covering cinematography and pacing."
            )
        )

        // Active YouTube/page video summary uses pageContext as evidence and is never wiped to the numeric fallback
        val videoSummary = "1. The reviewer praises the cinematography and visual scale.\n2. Pacing slows down in the middle 40 minutes.\n3. Verdict is a 4/5 rating for sci-fi fans."
        val videoGated = FokkAiEngine.applyEvidenceGroundingGate(
            query = "Summarize this video in 3 key takeaways",
            answer = videoSummary,
            sources = listOf(CorroboratedSource(title = "Dune 3 Review", url = "https://youtube.com/watch?v=abc", domain = "youtube.com", snippet = "Official YouTube review", sourceType = "WEB")),
            pageContext = "Dune 3 Movie Review Telugu: Great cinematography, slower middle 40 minutes, final verdict 4/5 rating."
        )
        assertTrue(videoGated.contains("cinematography"))
        assertFalse(videoGated.contains("not enough direct evidence to repeat every number safely"))

        // Literal prompt placeholder ==key insight== is stripped cleanly
        val cleanedInsight = FokkAiEngine.sanitizeLlmOutput("==key insight== No breaking news today.")
        assertFalse(cleanedInsight.contains("key insight", ignoreCase = true))
        assertTrue(cleanedInsight.contains("No breaking news today."))

        // Systemic audit regressions:
        // 1. Rumour gate must not hijack relocation/travel/university queries
        val moveTokyoAnswer = "Moving to Tokyo requires a visa, residence card, and apartment deposit."
        assertEquals(
            moveTokyoAnswer,
            FokkAiEngine.applyRumourStatusGate("Tips for moving to Tokyo", moveTokyoAnswer, emptyList())
        )
        // 2. Numeric consistency gate must not flag different units under the same label (e.g. % vs $)
        val multiUnitSameLabel = "- **2024:** Revenue grew 12%.\n- **2024:** Total sales reached $50 million."
        assertEquals(multiUnitSameLabel, FokkAiEngine.applyNumericConsistencyGate(multiUnitSameLabel))
        // 3. Truncated headline quotes ending in "..." in snippets must not falsely drop news lines
        val truncatedNewsSrc = CorroboratedSource(
            title = "The biggest revelations of Jensen Huang's week in Was...",
            url = "https://www.bbc.com/news/tech-1",
            domain = "bbc.com",
            snippet = "BBC News covered The biggest revelations of Jensen Huang's week in Was...",
            sourceType = "NEWS"
        )
        val newsLine = "- BBC highlighted \"The biggest revelations of Jensen Huang's week in Washington\"[1]."
        assertTrue(
            FokkAiEngine.applyEvidenceGroundingGate("Latest tech news", newsLine, listOf(truncatedNewsSrc))
                .contains("Jensen Huang")
        )
        // 4. Timestamp parser handles ISO, RFC-2822, and short display dates without swallowing fallback formats
        assertTrue(FokkSearchAggregator.parseSourceTimestampMs("2026-12-17") != null)
        assertTrue(FokkSearchAggregator.parseSourceTimestampMs("2026-12-17T10:30:00Z") != null)
        assertTrue(FokkSearchAggregator.parseSourceTimestampMs("Thu, 17 Dec 2026 10:30:00 GMT") != null)
        assertTrue(FokkSearchAggregator.parseSourceTimestampMs("05 Dec 2026") != null)
        assertTrue(FokkSearchAggregator.parseSourceTimestampMs("not-a-date") == null)
        // 5. Broad breaking-news queries route to top-headlines instead of relevancy search
        assertTrue(FokkSearchAggregator.isBroadBreakingNewsQuery("What is the biggest breaking news today?"))
        assertFalse(FokkSearchAggregator.isBroadBreakingNewsQuery("Latest news on Nvidia GPU prices"))
    }

    @Test
    fun `scoreboard gate skips wage queries, implicit pipe follow-ups are stripped, and duplicate table headers are pruned`() {
        // 1. Live sports scoreboards must NOT trigger for contract/wage/salary comparisons
        assertFalse(
            FokkSearchAggregator.shouldFetchLiveSportsScoreboard(
                "How does Rice's new wage compare to other Premier League midfielders?"
            )
        )
        assertFalse(
            FokkSearchAggregator.shouldFetchLiveSportsScoreboard(
                "Who are the highest-paid Premier League players in 2026?"
            )
        )
        assertTrue(
            FokkSearchAggregator.shouldFetchLiveSportsScoreboard(
                "Premier League live scores today"
            )
        )
        assertTrue(
            FokkSearchAggregator.shouldFetchLiveSportsScoreboard(
                "Did Arsenal win their last match?"
            )
        )
        assertTrue(
            FokkSearchAggregator.shouldFetchLiveSportsScoreboard(
                "When is the next Premier League game?"
            )
        )
        assertTrue(
            FokkSearchAggregator.shouldFetchLiveSportsScoreboard(
                "Show the weekly Premier League fixtures schedule"
            )
        )
        assertTrue(
            FokkSearchAggregator.shouldFetchLiveSportsScoreboard(
                "NFL live scores today"
            )
        )
        assertFalse(
            FokkSearchAggregator.shouldFetchLiveSportsScoreboard(
                "Arsenal vs Chelsea: which club has won more trophies?"
            )
        )

        // 2. Multi-line pipe-wrapped follow-ups at the end of an answer must be extracted, not leaked,
        //    while real Markdown table rows containing questions stay untouched.
        val tableEndingWithQuestions = """
            | Question A | Question B |
            |---|---|
            | What is the primary trade-off? | How does pricing compare overall? |
        """.trimIndent()
        val (keptTable, tableFollowUps) = FokkAiEngine.extractImplicitFollowUps(tableEndingWithQuestions)
        assertEquals(tableEndingWithQuestions, keptTable)
        assertEquals("", tableFollowUps)
        val rawWithPipeFollowUps = """
            Declan Rice's new deal places him among Arsenal's top earners.

            | How does Rice's wage compare to other Arsenal midfielders like Ødegaard or Hincapie? |
            | How does Arsenal's wage bill for midfielders compare to rivals like Man City or Liverpool?
        """.trimIndent()
        val (cleanBody, extractedFollowUps) = FokkAiEngine.extractImplicitFollowUps(rawWithPipeFollowUps)
        assertFalse(cleanBody.contains("How does Rice's wage compare"))
        assertFalse(cleanBody.contains("How does Arsenal's wage bill"))
        assertTrue(cleanBody.contains("Declan Rice's new deal"))
        assertTrue(extractedFollowUps.contains("How does Rice's wage compare"))
        assertTrue(extractedFollowUps.contains("How does Arsenal's wage bill"))

        // 3. Duplicate table header rows emitted mid-table must be stripped, AND
        //    table rows with unverified/other-league entities or wrong clubs must be dropped
        val wageSrc = CorroboratedSource(
            title = "Premier League Midfielder Wages",
            url = "https://example.com/wages",
            domain = "example.com",
            snippet = "Bruno Fernandes earns £320,000 per week at Manchester United. Declan Rice signed a new £350,000 deal at Arsenal. Enzo Fernandez plays for Chelsea.",
            sourceType = "NEWS"
        )
        val tableWithBadRows = """
            | Player | Club | Weekly Wage |
            |---|---|---|
            | Bruno Fernandes | Man Utd | £320,000 |
            | Player | Club | Weekly Wage |
            | Enzo Fernández | Man City | £350,000 |
            | Frenkie de Jong | Barcelona | £320,000 |
            | Declan Rice | Arsenal | £350,000 |
        """.trimIndent()
        val pruned = FokkAiEngine.applyEvidenceGroundingGate(
            query = "Compare Premier League midfielder wages",
            answer = tableWithBadRows,
            sources = listOf(wageSrc)
        )
        assertEquals(1, Regex("""(?i)\|\s*Player\s*\|\s*Club\s*\|""").findAll(pruned).count())
        assertTrue(pruned.contains("Bruno Fernandes"))
        assertTrue(pruned.contains("Declan Rice"))
        assertFalse(pruned.contains("Enzo Fernández"))
        assertFalse(pruned.contains("Frenkie de Jong"))
    }

    @Test
    fun `org domain resolver uses live source domains dynamically without hardcoded entity lists`() {
        val liveDomains = listOf(
            "nature.com", "tripadvisor.com", "goodreads.com", "seriouseats.com",
            "bundesliga.com", "rtings.com", "github.com", "hotstar.com", "imdb.com"
        )
        assertEquals("imdb.com", FokkSearchAggregator.resolveOrgDomain("IMDb", liveDomains))
        assertEquals("rottentomatoes.com", FokkSearchAggregator.resolveOrgDomain("RT", liveDomains))
        assertEquals("metacritic.com", FokkSearchAggregator.resolveOrgDomain("MC", liveDomains))
        assertEquals("nature.com", FokkSearchAggregator.resolveOrgDomain("Nature", liveDomains))
        assertEquals("seriouseats.com", FokkSearchAggregator.resolveOrgDomain("Serious Eats", liveDomains))
        assertEquals("bundesliga.com", FokkSearchAggregator.resolveOrgDomain("Bundesliga", liveDomains))
        assertEquals("hotstar.com", FokkSearchAggregator.resolveOrgDomain("JioHotstar", liveDomains))
        assertEquals("letterboxd.com", FokkSearchAggregator.resolveOrgDomain("letterboxd.com", liveDomains))
        assertEquals("gsmarena.com", FokkSearchAggregator.resolveOrgDomain("GSMArena"))
        assertEquals("rtings.com", FokkSearchAggregator.resolveOrgDomain("RTINGS", liveDomains))
        assertEquals("tripadvisor.com", FokkSearchAggregator.resolveOrgDomain("TripAdvisor", liveDomains))
        assertEquals("github.com", FokkSearchAggregator.resolveOrgDomain("GitHub", liveDomains))

        val movieQueries = FokkSearchAggregator.extractSearchQueries("Best DC movies to watch")
        assertTrue(movieQueries.any { it.contains("IMDb", ignoreCase = true) && it.contains("streaming", ignoreCase = true) })

        val genericRecommend = FokkSearchAggregator.extractSearchQueries("Best noise cancelling headphones")
        assertTrue(genericRecommend.any { it.contains("ratings", ignoreCase = true) && it.contains("reviews", ignoreCase = true) })

        val singleParagraph = "The Dark Knight set a benchmark for modern superhero cinema with Heath Ledger's iconic performance."
        val bottomOnlyPlan = FokkAiEngine.planVisualInterleaving(
            markdown = singleParagraph,
            wantMiddleVisual = false,
            wantBottomVisual = true,
            preferBottomWhenSingle = true
        )
        assertFalse(bottomOnlyPlan.showMiddleVisual)
        assertTrue(bottomOnlyPlan.showBottomVisual)

        val showcaseBp = FokkAiEngine.buildQueryFormatBlueprint("Best DC movies to watch", turnCount = 0)
        assertFalse(showcaseBp.contains("~50 words max"))
        assertFalse(showcaseBp.contains("4–6 one-line entries"))
    }

    @Test
    fun `strict visual title filtering prevents single-word homonym, first-name, and off-domain mismatches`() {
        assertFalse(
            FokkSearchAggregator.isWikipediaVisualTitleRelevant(
                entityQuery = "Animal",
                candidateTitle = "Animal Control (TV series)",
                candidateDesc = "American television sitcom",
                contextHint = "film",
                contextText = "Pehle Bhi Main song from Animal 2023 directed by Sandeep Reddy Vanga starring Ranbir Kapoor"
            )
        )
        assertFalse(
            FokkSearchAggregator.isWikipediaVisualTitleRelevant(
                entityQuery = "Vishal",
                candidateTitle = "Vishal Dadlani",
                candidateDesc = "Indian singer and composer",
                contextHint = "song",
                contextText = "Vishal Mishra song Pehle Bhi Main"
            )
        )
        assertFalse(
            FokkSearchAggregator.isWikipediaVisualTitleRelevant(
                entityQuery = "Power dynamics",
                candidateTitle = "Microsoft Dynamics",
                candidateDesc = "Microsoft software",
                contextHint = "series",
                contextText = "Moon Knight and Daredevil which is best to watch TV series"
            )
        )
        assertTrue(
            FokkSearchAggregator.isWikipediaVisualTitleRelevant(
                entityQuery = "Daredevil",
                candidateTitle = "Daredevil (TV series)",
                candidateDesc = "American television series",
                contextHint = "series",
                contextText = "Moon Knight and Daredevil TV series on Disney+"
            )
        )

        val compEnts = FokkSearchAggregator.extractComparisonEntities("Yes I like moon knight and daredevil which is best to watch")
        assertEquals(2, compEnts.size)
        assertTrue(compEnts[0].equals("Moon Knight", ignoreCase = true))
        assertTrue(compEnts[1].equals("Daredevil", ignoreCase = true))

        val f1Ents = FokkSearchAggregator.extractComparisonEntities("Compare movie f1 and Ford vs Ferrari — box office, IMDb rating, cinematography, and which one is better for an IMAX rewatch.")
        assertEquals(2, f1Ents.size)
        assertTrue(f1Ents[0].equals("F1", ignoreCase = true))
        assertTrue(f1Ents[1].equals("Ford vs Ferrari", ignoreCase = true))

        val rushEnts = FokkSearchAggregator.extractComparisonEntities("Compare Ford vs Ferrari and Rush")
        assertEquals(2, rushEnts.size)
        assertTrue(rushEnts[0].equals("Ford vs Ferrari", ignoreCase = true))
        assertTrue(rushEnts[1].equals("Rush", ignoreCase = true))

        assertFalse(
            FokkSearchAggregator.isCandidateRelevantToQuery(
                query = "Compare movie f1 and Ford vs Ferrari — box office, IMDb rating",
                candidateTitle = "'F9' Speeds Past \$700 Million at Global Box Office",
                candidateSnippet = "F9 (2021) Box Office: \$726.2M Gross",
                sourceType = "NEWS"
            )
        )
        assertTrue(
            FokkSearchAggregator.isCandidateRelevantToQuery(
                query = "Compare movie f1 and Ford vs Ferrari — box office, IMDb rating",
                candidateTitle = "F1 (2025) Box Office & IMDb Rating",
                candidateSnippet = "Joseph Kosinski directs Brad Pitt in F1.",
                sourceType = "NEWS"
            )
        )
        assertEquals("Goatravel", FokkSearchAggregator.cleanPublisherName("goatravel.wordpress.com"))
        assertEquals("Sagrada Familia", FokkSearchAggregator.cleanPublisherName("sagradafamilia.org"))
        assertEquals("UN", FokkSearchAggregator.cleanPublisherName("un.org"))
        assertEquals("SI", FokkSearchAggregator.cleanPublisherName("si.com"))
        assertEquals("Business Standard", FokkSearchAggregator.cleanPublisherName("business-standard.com"))
        assertTrue(FokkSearchAggregator.isLowAuthorityBlogDomain("alhambra-granada-tickets.com"))
        assertFalse(FokkSearchAggregator.isLowAuthorityBlogDomain("alhambra-patronato.es"))

        val dupCompMd = """
            ### Security
            Multi-factor authentication with UPI PIN, biometric Face ID, Touch ID, device-specific encryption and Secure Element tokenization.

            ### Transaction Limits
            Specific transaction limits are not explicitly stated in the retrieved sources for either UPI or Apple Pay today.

            ### Security Comparison
            UPI aur Apple Pay both offer strong security using multi-factor authentication, UPI PIN, Face ID, Touch ID, encryption and tokenization.

            ### The Verdict
            Choose UPI inside India and Apple Pay for international cards.
        """.trimIndent()
        val dedupedComp = FokkAiEngine.deduplicateSections(dupCompMd)
        assertTrue(dedupedComp.contains("### Security\n"))
        assertFalse(dedupedComp.contains("### Security Comparison"))
        assertTrue(dedupedComp.contains("### The Verdict"))

        val jpArrow = "- 動線: 「甘い → しょっぱい → また甘い」"
        assertTrue(FokkAiEngine.sanitizeLlmOutput(jpArrow).contains("甘い → しょっぱい → また甘い"))

        assertEquals("ja", FokkSearchAggregator.detectWikiLang("東京の浅草で食べるべきストリートフード"))
        assertEquals("ko", FokkSearchAggregator.detectWikiLang("서울에서 2박 3일 혼자 여행 코스"))
        assertEquals("hi", FokkSearchAggregator.detectWikiLang("हैदराबाद के प्रसिद्ध स्ट्रीट फूड"))
        assertEquals("es", FokkSearchAggregator.detectWikiLang("Compara la arquitectura de la Sagrada Familia"))
        assertEquals("fr", FokkSearchAggregator.detectWikiLang("Explique la différence entre la Nouvelle Vague française"))
        assertEquals("de", FokkSearchAggregator.detectWikiLang("Warum setzt Deutschland auf Wärmepumpen"))
        assertEquals("en", FokkSearchAggregator.detectWikiLang("Compare F1 and Ford vs Ferrari"))
        assertTrue(
            FokkSearchAggregator.isWikipediaVisualTitleRelevant(
                entityQuery = "浅草",
                candidateTitle = "浅草",
                candidateDesc = "東京都台東区の地名",
                contextText = "東京の浅草ストリートフード"
            )
        )

        val bvsEnts = FokkSearchAggregator.extractComparisonEntities("Compare Batman v Superman and Captain America Civil War — box office, Rotten Tomatoes score, cinematography, and which aged better.")
        assertEquals(2, bvsEnts.size)
        assertTrue(bvsEnts[0].equals("Batman v Superman", ignoreCase = true))
        assertTrue(bvsEnts[1].equals("Captain America Civil War", ignoreCase = true))
    }

    @Test
    fun `shouldFetchLiveSportsScoreboard triggers on standings and top scorers but rejects salary queries`() {
        assertTrue(FokkSearchAggregator.shouldFetchLiveSportsScoreboard("Premier League standings"))
        assertTrue(FokkSearchAggregator.shouldFetchLiveSportsScoreboard("Who are the current top scorers in the Premier League?"))
        assertTrue(FokkSearchAggregator.shouldFetchLiveSportsScoreboard("NBA stats leaders"))
        assertTrue(FokkSearchAggregator.shouldFetchLiveSportsScoreboard("IPL points table"))
        assertFalse(FokkSearchAggregator.shouldFetchLiveSportsScoreboard("Haaland weekly salary and net worth"))
    }

    @Test
    fun `applyEvidenceGroundingGate drops fabricated match scores and cricket overs while keeping verified figures and prose ranges`() {
        val sources = listOf(
            CorroboratedSource(
                title = "Live Match Report",
                url = "https://www.espn.com/soccer/report",
                domain = "espn.com",
                snippet = "Liverpool beat Tottenham 2-0. India finished on 245/6 in 20 overs. Haaland scored 2 goals.",
                sourceType = "FACT_DB",
                timestamp = "Today"
            )
        )
        val draft = """
            Liverpool beat Tottenham 2-0 in the match.
            Liverpool beat Tottenham 5-0 in the match.
            India finished on 245/6 in 20 overs.
            India finished on 299/4 in 18.4 overs.
            Haaland scored 2 goals in 15-20 minutes.
        """.trimIndent()
        val gated = FokkAiEngine.applyEvidenceGroundingGate(
            query = "Live football and cricket match scores",
            answer = draft,
            sources = sources
        )
        assertTrue(gated.contains("2-0"))
        assertFalse(gated.contains("5-0"))
        assertTrue(gated.contains("245/6"))
        assertFalse(gated.contains("299/4"))
        assertTrue(gated.contains("15-20 minutes"))
    }

    @Test
    fun `parseQueryPlanJson validates scopes, strips leaked queries on page-only, and handles fences`() {
        val rawFenced = """
            <think>routing decision</think>
            ```json
            {"scope":"PAGE_ONLY","search_queries":["should be dropped"],"anchor_title":"Annual Report 2026","target_entity":"Annual Report 2026","needs_page_media":true,"needs_page_frame":false,"answer_kind":"TIMELINE"}
            ```
        """.trimIndent()
        val pageOnly = FokkAiEngine.parseQueryPlanJson(rawFenced, isInternalPage = false)
        assertTrue(pageOnly != null)
        assertEquals("PAGE_ONLY", pageOnly!!.scope)
        assertTrue(pageOnly.searchQueries.isEmpty())
        assertTrue(pageOnly.needsPageMedia)
        assertEquals("TIMELINE", pageOnly.answerKind)
        assertTrue(pageOnly.isPlannedByLlm)

        val internalNorm = FokkAiEngine.parseQueryPlanJson(
            """{"scope":"PAGE_AND_WEB","search_queries":["Rust async runtime","rust async runtime","Tokio vs async-std","Go goroutines","extra dropped"],"answer_kind":"COMPARE","is_continuation":false}""",
            isInternalPage = true
        )
        assertEquals("WEB_ONLY", internalNorm!!.scope)
        assertEquals(listOf("Rust async runtime", "Tokio vs async-std", "Go goroutines"), internalNorm.searchQueries)
        assertEquals("COMPARE", internalNorm.answerKind)
        assertFalse(internalNorm.isContinuation)

        assertEquals(null, FokkAiEngine.parseQueryPlanJson("""{"scope":"INVALID"}""", isInternalPage = false))
        assertEquals(null, FokkAiEngine.parseQueryPlanJson("not json at all", isInternalPage = false))
    }

    @Test
    fun `buildFallbackQueryPlan keeps page-local queries off the web across topics`() {
        val local = FokkAiEngine.buildFallbackQueryPlan(
            userQuery = "Give me 5 key moments with timestamps.",
            isInternalPage = false,
            pageTitle = "MIT OpenCourseWare Lecture 4",
            hasExplicitPageRef = true,
            isPageLocalOnly = true
        )
        assertEquals("PAGE_ONLY", local.scope)
        assertTrue(local.searchQueries.isEmpty())
        assertEquals("TIMELINE", local.answerKind)

        val math = FokkAiEngine.buildFallbackQueryPlan(
            userQuery = "245 * 18",
            isInternalPage = true
        )
        assertEquals("DIRECT_NO_WEB", math.scope)
        assertTrue(math.searchQueries.isEmpty())

        val hybrid = FokkAiEngine.buildFallbackQueryPlan(
            userQuery = "Compare this product with its competitor",
            isInternalPage = false,
            pageTitle = "Widget Pro",
            hasExplicitPageRef = true,
            fallbackSearchQuery = "Widget Pro competitor comparison"
        )
        assertEquals("PAGE_AND_WEB", hybrid.scope)
        assertEquals(listOf("Widget Pro competitor comparison"), hybrid.searchQueries)
    }

    @Test
    fun `selectRelevantWikipediaSections ranks sections lexically for any domain`() {
        val article = """
            Ibuprofen is a nonsteroidal anti-inflammatory drug used for treating pain and fever.

            == History ==
            It was discovered in 1961 by Stewart Adams and John Nicholson.

            == Adverse effects ==
            Common adverse effects include heartburn and nausea. Long-term use may affect the kidneys.

            == References ==
            adverse effects citations list.
        """.trimIndent()
        val med = FokkSearchAggregator.selectRelevantWikipediaSections("Ibuprofen", article, "adverse side effects")
        assertTrue(med.contains("heartburn and nausea"))
        assertFalse(med.contains("discovered in 1961"))
        assertFalse(med.contains("citations list"))

        val softwareArticle = """
            PostgreSQL is an open-source relational database management system.

            == History ==
            It evolved from the POSTGRES project at UC Berkeley.

            == Architecture ==
            PostgreSQL uses a multi-process architecture with MVCC for concurrency control.

            == Adoption ==
            Widely used in enterprise and web workloads.
        """.trimIndent()
        val tech = FokkSearchAggregator.selectRelevantWikipediaSections("PostgreSQL", softwareArticle, "architecture concurrency")
        assertTrue(tech.contains("MVCC for concurrency control"))
        assertFalse(tech.contains("UC Berkeley"))
    }

    @Test
    fun `isNewTopicTurn avoids false resets on follow-ups and respects planner override`() {
        val history = listOf(
            "Recommend 5 great sci-fi films" to "1. **Arrival** — linguistic drama.\n2. **Ex Machina** — AI thriller.\n3. **Interstellar** — space epic."
        )
        assertFalse(FokkAiEngine.isNewTopicTurn("Which one won an Oscar?", history))
        assertFalse(FokkAiEngine.isNewTopicTurn("Compare #2 and #3", history))
        assertFalse(FokkAiEngine.isNewTopicTurn("Tell me about Interstellar", history))
        assertFalse(FokkAiEngine.isNewTopicTurn("Pros and cons?", history))
        assertFalse(FokkAiEngine.isNewTopicTurn("Price in India?", history))
        assertFalse(FokkAiEngine.isNewTopicTurn("Explain simply", history))
        assertFalse(FokkAiEngine.isNewTopicTurn("In bullet points", history))
        assertFalse(FokkAiEngine.isNewTopicTurn("In Hindi", history))
        assertFalse(FokkAiEngine.isNewTopicTurn("And the release date?", history))
        assertFalse(FokkAiEngine.isNewTopicTurn("Any alternatives?", history))
        assertFalse(FokkAiEngine.isNewTopicTurn("Whoa 720! That's a lot", history))
        assertFalse(FokkAiEngine.isNewTopicTurn("Really? Wait why", history))
        assertTrue(FokkAiEngine.isNewTopicTurn("How do I bake sourdough bread from scratch?", history))
        assertFalse(FokkAiEngine.isNewTopicTurn("Completely different phrasing", history, isContinuationOverride = true))
        assertTrue(FokkAiEngine.isNewTopicTurn("Which one won?", history, isContinuationOverride = false))
    }

    @Test
    fun detectWikiLangAvoidsEnglishCognates() {
        assertEquals("en", FokkSearchAggregator.detectWikiLang("Christopher Nolan's trilogy elevated superhero cinema"))
        assertEquals("en", FokkSearchAggregator.detectWikiLang("Leave a comment about the difference between both films"))
        assertEquals("en", FokkSearchAggregator.detectWikiLang("A thrilling voyage through deep space"))
        assertEquals("fr", FokkSearchAggregator.detectWikiLang("Pourquoi le ciel est bleu ?"))
        assertEquals("fr", FokkSearchAggregator.detectWikiLang("Quelle est la différence entre les deux modèles ?"))
        assertEquals("fr", FokkSearchAggregator.detectWikiLang("Le cinéma français des années 1960"))
        assertEquals("es", FokkSearchAggregator.detectWikiLang("¿Cuál es la mejor película del año?"))
        assertEquals("de", FokkSearchAggregator.detectWikiLang("Warum ist der Himmel blau?"))
    }

    @Test
    fun wikipediaVisualRejectsCriminalHomonymInFictionalContext() {
        assertFalse(
            FokkSearchAggregator.isWikipediaVisualTitleRelevant(
                entityQuery = "Wade Wilson",
                candidateTitle = "Wade Wilson (criminal)",
                candidateDesc = "American murderer (born 1994)",
                contextHint = "film",
                contextText = "Deadpool (2016) superhero action-comedy film starring Ryan Reynolds as mercenary Wade Wilson"
            )
        )
        assertTrue(
            FokkSearchAggregator.isWikipediaVisualTitleRelevant(
                entityQuery = "Wade Wilson",
                candidateTitle = "Wade Wilson (criminal)",
                candidateDesc = "American murderer (born 1994)",
                contextHint = "",
                contextText = "Florida murder trial sentencing of convicted killer Wade Wilson"
            )
        )
        assertTrue(
            FokkSearchAggregator.isWikipediaVisualTitleRelevant(
                entityQuery = "Deadpool",
                candidateTitle = "Deadpool (film)",
                candidateDesc = "2016 American superhero film",
                contextHint = "film",
                contextText = "Deadpool (2016) superhero film starring Ryan Reynolds"
            )
        )
    }

    @Test
    fun mediaSpotlightAndImdbRejectNonMatchingAndNonFeatureEntries() {
        assertTrue(FokkSearchAggregator.isAllowedImdbMediaQid("movie"))
        assertTrue(FokkSearchAggregator.isAllowedImdbMediaQid("tvSeries"))
        assertTrue(FokkSearchAggregator.isAllowedImdbMediaQid("tvMiniSeries"))
        assertFalse(FokkSearchAggregator.isAllowedImdbMediaQid("video"))
        assertFalse(FokkSearchAggregator.isAllowedImdbMediaQid("short"))
        assertFalse(FokkSearchAggregator.isAllowedImdbMediaQid("videoGame"))
        assertFalse(FokkSearchAggregator.isAllowedImdbMediaQid("podcastEpisode"))

        val badPodJson = """{"results":[{"collectionName":"Totally Unrelated Show","artistName":"Host","artworkUrl100":"https://example.com/100x100bb.jpg"}]}"""
        assertTrue(OndwaveMediaSpotlightEngine.parseItunesPodcastJson(badPodJson, "Lex Fridman") == null)

        val badAppJson = """{"results":[{"trackName":"Random Calculator","sellerName":"Dev","artworkUrl100":"https://example.com/100x100bb.jpg"}]}"""
        assertTrue(OndwaveMediaSpotlightEngine.parseItunesAppJson(badAppJson, "Signal Messenger") == null)

        val goodAppJson = """{"results":[{"trackName":"Signal - Private Messenger","sellerName":"Signal","artworkUrl100":"https://example.com/100x100bb.jpg","averageUserRating":4.7,"userRatingCount":12000}]}"""
        val goodApp = OndwaveMediaSpotlightEngine.parseItunesAppJson(goodAppJson, "Signal")
        assertTrue(goodApp != null && goodApp.posterUrl.contains("600x600"))

        val badSteamJson = """{"items":[{"id":999,"name":"Unrelated Puzzle Game"}]}"""
        assertTrue(OndwaveMediaSpotlightEngine.parseSteamSearchId(badSteamJson, "Elden Ring") == null)

        val olJson = """{"docs":[{"title":"Dune","author_name":["Frank Herbert"],"first_publish_year":1965,"cover_i":12345,"key":"/works/OL893415W"}]}"""
        val books = OndwaveOpenDataEngine.parseOpenLibraryJson(olJson)
        assertTrue(books.size == 1 && books[0].coverUrl.endsWith("-L.jpg"))
    }

    @Test
    fun `parseQueryPlanJson defaults omitted is_continuation via conversation context and buildFollowUpLookupQuery anchors follow-ups`() {
        val history = listOf(
            "Tell me about Alpha Satellite" to "1. **Alpha Satellite** — polar weather orbiter launched in 2026."
        )
        val missingCont = FokkAiEngine.parseQueryPlanJson(
            raw = """{"scope":"WEB_ONLY","search_queries":["Alpha Satellite launch cost"],"answer_kind":"FACT"}""",
            isInternalPage = true,
            userQuery = "Pros and cons?",
            conversationHistory = history
        )
        assertTrue(missingCont != null && missingCont.isContinuation)

        val anchored = FokkAiEngine.buildFollowUpLookupQuery(
            question = "When is it releasing?",
            pageTitle = "Reporter Name (@ReporterHandle) on X",
            conversationHistory = history
        )
        assertTrue(anchored.contains("Alpha Satellite", ignoreCase = true))
        assertFalse(anchored.contains("Reporter Name", ignoreCase = true))
    }

    @Test
    fun `long chat digest and sticky constraints preserve turn-1 rules past turn 8`() {
        val longHistory = mutableListOf<Pair<String, String>>()
        longHistory.add("Compare laptops under 60000 and answer in simple terms, no emojis" to "1. **ThinkPad E14** — reliable.\n2. **IdeaPad Slim 5** — light.")
        for (i in 2..11) {
            longHistory.add("Follow-up question $i about battery life" to "Battery lasts around ${i + 4} hours.")
        }
        val prompt = FokkAiEngine.buildEvidenceSafeUserPrompt(
            userQuery = "What about #1 again?",
            conversationHistory = longHistory,
            isContinuationOverride = true
        )
        assertTrue(prompt.contains("STICKY USER PREFERENCES"))
        assertTrue(prompt.contains("simple terms"))
        assertTrue(prompt.contains("no emojis"))
        assertTrue(prompt.contains("under 60000"))
        assertTrue(prompt.contains("EARLIER SESSION DIGEST"))
        assertTrue(prompt.contains("ThinkPad E14"))
        assertFalse(prompt.contains("NEW-TOPIC LOCK"))
    }

    @Test
    fun `splitFollowUpsFromAnswer strips leaked inline, bulleted, and formatted follow-up headers`() {
        val leakedInline = "Season 2 contains 8 in SUGGESTED_FOLLOWUPS: Q1? | Q2? | Q3?"
        val (inlineBody, inlineTail) = FokkAiEngine.splitFollowUpsFromAnswer(leakedInline)
        assertFalse(inlineBody.contains("SUGGESTED", ignoreCase = true))
        assertTrue(inlineBody.contains("Season 2 contains 8 in"))
        assertTrue(inlineTail.contains("Q1?"))

        val leakedBulleted = "Direct summary paragraph.\n\n- **Suggested Follow-ups:** First? | Second?"
        val (bulletBody, bulletTail) = FokkAiEngine.splitFollowUpsFromAnswer(leakedBulleted)
        assertEquals("Direct summary paragraph.", bulletBody)
        assertTrue(bulletTail.contains("First?"))

        val leakedDashed = "Facts here.\n--- **SUGGESTED_FOLLOWUPS:** Next? | More?"
        val (dashBody, dashTail) = FokkAiEngine.splitFollowUpsFromAnswer(leakedDashed)
        assertEquals("Facts here.", dashBody)
        assertTrue(dashTail.contains("Next?"))
    }

    @Test
    fun `numeric consistency and event claim gates catch self-contradictions and unverified spoilers`() {
        val badMath = FokkAiEngine.applyNumericConsistencyGate("Overview of the returning series.\nThe show has 4 episodes each of 2 seasons, with 16 total episodes.")
        assertFalse(badMath.contains("16 total"))
        assertTrue(badMath.contains("differing figures"))

        val goodMath = FokkAiEngine.applyNumericConsistencyGate("The show has 8 episodes each of 2 seasons, with 16 total episodes.")
        assertTrue(goodMath.contains("16 total"))

        val officialListingOnly = listOf(
            CorroboratedSource(
                title = "Official Film Page",
                url = "https://example.org/film",
                domain = "example.org",
                snippet = "The film releases in theaters in 2026 and lists its confirmed cast members.",
                sourceType = "FACT_DB"
            )
        )
        val gated = FokkAiEngine.applyEvidenceGroundingGate(
            query = "Who dies in the film?",
            answer = "Character A is killed in the opening act.\nRumors claim Character B dies later.\nThe film releases in 2026.",
            sources = officialListingOnly
        )
        assertTrue(gated.contains("Character A is killed") && gated.contains("*(unconfirmed)*"))
        assertFalse(gated.lineSequence().first { it.contains("Rumors claim") }.contains("*(unconfirmed)*"))
        assertFalse(gated.lineSequence().first { it.contains("releases in 2026") }.contains("*(unconfirmed)*"))
    }

    @Test
    fun `isWikipediaVisualTitleRelevant blocks single-word homonyms universally`() {
        assertFalse(
            FokkSearchAggregator.isWikipediaVisualTitleRelevant(
                entityQuery = "Lead",
                candidateTitle = "Lead",
                candidateDesc = "Chemical element with symbol Pb",
                contextHint = "film",
                contextText = "Mystery television series lead actor and cast season"
            )
        )
        assertFalse(
            FokkSearchAggregator.isWikipediaVisualTitleRelevant(
                entityQuery = "Mercury",
                candidateTitle = "Mercury (element)",
                candidateDesc = "Chemical element with symbol Hg",
                contextHint = "",
                contextText = "Closest planet orbiting the Sun solar system astronomy"
            )
        )
        assertTrue(
            FokkSearchAggregator.isWikipediaVisualTitleRelevant(
                entityQuery = "Mercury",
                candidateTitle = "Mercury (planet)",
                candidateDesc = "Smallest and innermost planet in the Solar System",
                contextHint = "",
                contextText = "Closest planet orbiting the Sun solar system astronomy"
            )
        )
        assertTrue(
            FokkSearchAggregator.isWikipediaVisualTitleRelevant(
                entityQuery = "Euler",
                candidateTitle = "Euler",
                candidateDesc = "Swiss mathematician and physicist",
                contextHint = "",
                contextText = "History of classical physics and mechanics"
            )
        )
        assertTrue(
            FokkSearchAggregator.isWikipediaVisualTitleRelevant(
                entityQuery = "Curie",
                candidateTitle = "Curie",
                candidateDesc = "Polish-French physicist and chemist",
                contextHint = "",
                contextText = "Nobel Prize in physics overview"
            )
        )
        assertFalse(
            FokkSearchAggregator.isWikipediaVisualTitleRelevant(
                entityQuery = "Lead",
                candidateTitle = "Lead",
                candidateDesc = "Chemical element with symbol Pb",
                contextHint = "",
                contextText = "Leading performer in a stage drama"
            )
        )
        assertFalse(
            FokkSearchAggregator.isWikipediaVisualTitleRelevant(
                entityQuery = "Joshua Pearce",
                candidateTitle = "Joshua Pearce",
                candidateDesc = "American engineer",
                contextHint = "film",
                contextText = "F1 The Movie starring Brad Pitt and Damson Idris as Joshua Pearce"
            )
        )
        assertTrue(
            FokkSearchAggregator.isWikipediaVisualTitleRelevant(
                entityQuery = "Joshua Pearce",
                candidateTitle = "Joshua Pearce",
                candidateDesc = "American engineer",
                contextHint = "",
                contextText = "Open source 3D printing research by engineer Joshua Pearce"
            )
        )
        assertFalse(
            FokkSearchAggregator.isWikipediaVisualTitleRelevant(
                entityQuery = "Formula",
                candidateTitle = "Formula",
                candidateDesc = "Expression of symbolic information",
                contextHint = "film",
                contextText = "F1 The Movie Formula 1 racing film"
            )
        )
    }

    @Test
    fun `open ended advice and music discovery skip raw catalog and web lookups`() {
        assertTrue(FokkSearchAggregator.isOpenEndedDiscoveryOrAdviceQuery("What is the best thing that I can do right now"))
        assertTrue(FokkSearchAggregator.isOpenEndedMusicRequest("I want to listen some music..!"))
        assertTrue(FokkSearchAggregator.isOpenEndedDiscoveryOrAdviceQuery("play some good songs"))
        assertFalse(FokkSearchAggregator.isOpenEndedDiscoveryOrAdviceQuery("best songs of Arijit Singh"))
        assertFalse(FokkSearchAggregator.isOpenEndedDiscoveryOrAdviceQuery("best phone I can buy right now"))
        assertFalse(FokkSearchAggregator.isOpenEndedMusicRequest("what does this song mean"))

        assertFalse(FokkSearchAggregator.hasConcreteMusicCatalogSubject("I want to listen some music..!"))
        assertFalse(FokkSearchAggregator.hasConcreteMusicCatalogSubject("top songs this week"))
        assertTrue(FokkSearchAggregator.hasConcreteMusicCatalogSubject("best songs of Arijit Singh"))
        assertTrue(FokkSearchAggregator.hasConcreteMusicCatalogSubject("Inception movie"))

        assertEquals(
            CognitiveMode.ADVISORY_CREATIVE,
            FokkAiEngine.classifyCognitiveMode("What is the best thing that I can do right now")
        )
        assertEquals(
            CognitiveMode.ADVISORY_CREATIVE,
            FokkAiEngine.classifyCognitiveMode("I want to listen some music..!")
        )
        val fallback = FokkAiEngine.buildFallbackQueryPlan("I want to listen some music..!", isInternalPage = true)
        assertEquals("DIRECT_NO_WEB", fallback.scope)
        assertEquals("ADVISORY_CREATIVE", fallback.cognitiveMode)
    }

    @Test
    fun `derivative orchestral and cover recordings are rejected as song matches`() {
        assertTrue(FokkSearchAggregator.isDerivativeRecording("Winter Song", "City Orchestra", "Holiday Classics"))
        assertTrue(FokkSearchAggregator.isDerivativeRecording("Winter Song (Karaoke Version)", "Studio Band", "Karaoke Hits"))
        assertTrue(FokkSearchAggregator.isDerivativeRecording("Winter Song", "Various Artists", "Piano Tribute"))
        assertFalse(FokkSearchAggregator.isDerivativeRecording("Winter Song", "Original Singer", "Winter Album"))
    }

    @Test
    fun `ensureInlineCitations attaches matching tags only when model omitted them`() {
        val sources = listOf(
            CorroboratedSource(
                title = "Top 10 Highest-Grossing South Indian Movies of 2026",
                url = "https://cinematimes.example/top-2026",
                domain = "cinematimes.example",
                snippet = "Jana Nayagan collected 335.84 crore worldwide across Tamil markets."
            ),
            CorroboratedSource(
                title = "Year Ender 2026 | Bethlehem Kudumba Unit",
                url = "https://outlookindia.example/year-ender-2026",
                domain = "outlookindia.example",
                snippet = "Bethlehem Kudumba Unit earned 251.65 crore at the Malayalam box office."
            )
        )
        val missingCites = """
            Here are the top releases of 2026:

            1. **Jana Nayagan (Tamil)** – 335.84 crore.
            2. **Bethlehem Kudumba Unit (Malayalam)** – 251.65 crore.

            ```kotlin
            val sample = listOf(335.84, 251.65)
            ```
        """.trimIndent()
        val cited = FokkAiEngine.ensureInlineCitations(missingCites, sources)
        assertTrue(cited.contains("335.84 crore[1]."))
        assertTrue(cited.contains("251.65 crore[2]."))
        assertTrue(cited.contains("val sample = listOf(335.84, 251.65)"))
        assertFalse(cited.contains("Here are the top releases of 2026:["))

        val alreadyCited = "First fact holds[1]. Second fact also holds[2]."
        assertEquals(alreadyCited, FokkAiEngine.ensureInlineCitations(alreadyCited, sources))
        assertEquals(missingCites, FokkAiEngine.ensureInlineCitations(missingCites, emptyList()))
    }

    @Test
    fun `OrynStructuredBlocks parses typed entities, filters bad ratings and bylines, and strips streaming fences`() {
        val raw = """
            Here are the standout releases of 2026:

            1. **Karuppu (2026)** — High-energy action drama[1].
            2. **The Bride (2026)** — Gothic horror film[2].

            ```oryn-data
            {
              "entities": [
                {"title": "Karuppu", "year": "2026", "kind": "movie", "rating_source": "IMDb", "rating": "6.5", "where": "Netflix", "why": "Action drama praised for lead performance.", "src": 1},
                {"title": "Fake Blog Film", "year": "2026", "kind": "movie", "rating_source": "BI", "rating": "7.0/10", "where": "Author: Jane Doe", "subtitle": "meaningful themes", "why": "4", "src": 99},
                {"title": "The Bride (2026)", "year": "2026", "kind": "movie", "rating_source": "IMDb", "rating": "5.6/10", "where": "Prime Video", "why": "Gothic horror directed by Maggie Gyllenhaal.", "src": 2}
              ],
              "kpis": [
                {"label": "Top Gross", "value": "335.84 Cr", "src": 1},
                {"label": "Long Sentence", "value": "This is way too long to fit inside a narrow KPI stat tile on mobile", "src": 1}
              ]
            }
            ```
        """.trimIndent()
        val (prose, payload) = OrynStructuredBlocks.parseAndStrip(raw, maxSourceIdx = 2)
        assertFalse(prose.contains("oryn-data"))
        assertFalse(prose.contains("\"entities\""))
        assertEquals(3, payload.entities.size)
        assertEquals("IMDb 6.5/10 · Stream: Netflix", payload.entities[0].toFormattedMeta(isWatchable = true))
        // Non-canonical rating authority, out-of-range source, byline, and stray numeric premise are dropped cleanly
        assertEquals("", payload.entities[1].ratingSource)
        assertEquals("", payload.entities[1].where)
        assertEquals("", payload.entities[1].subtitle)
        assertEquals("", payload.entities[1].why)
        assertEquals(0, payload.entities[1].sourceIndex)
        // Only crisp short KPI survives
        assertEquals(1, payload.kpis.size)
        assertEquals("335.84 Cr", payload.kpis[0].value)

        // Streaming partial strip hides unclosed ```oryn-data fences
        val partial = "Top movies of 2026.\n\n```oryn-data\n{\"entities\":[{\"title\":\"Peddi"
        assertEquals("Top movies of 2026.", OrynStructuredBlocks.stripStreamingDataBlock(partial))

        // Malformed JSON strips cleanly without crashing
        val (badProse, badPayload) = OrynStructuredBlocks.parseAndStrip("Answer text.\n\n```oryn-data\n{broken json\n```", 2)
        assertEquals("Answer text.", badProse)
        assertTrue(badPayload.isEmpty)
    }

    @Test
    fun `rerankSourcesByQueryPassages promotes matching sentence ahead of cookie boilerplate`() {
        val sources = listOf(
            CorroboratedSource(
                title = "Sports Desk",
                url = "https://sports.example/saliba",
                domain = "sports.example",
                snippet = "Subscribe to our daily newsletter and accept all cookies for updates. Read more about our privacy policy and terms of service. William Gallas told Metro Sport that William Saliba should consider leaving Arsenal next summer."
            )
        )
        val reranked = OrynStructuredBlocks.rerankSourcesByQueryPassages("William Gallas William Saliba Arsenal", sources)
        assertTrue(reranked.first().snippet.startsWith("William Gallas"))
    }

    @Test
    fun `OrynStructuredBlocks supports multi-source trusted ratings across movies, books, games, and places`() {
        val raw = """
            ```oryn-data
            {
              "entities": [
                {"title": "Sample Film", "year": "2026", "kind": "movie", "ratings": [{"source": "IMDb", "value": "8.4"}, {"source": "Rotten Tomatoes", "value": "92%"}, {"source": "Metacritic", "value": "78"}, {"source": "BI", "value": "7.0/10"}], "where": "Netflix", "src": 1},
                {"title": "Sample Book", "year": "2025", "kind": "book", "ratings": [{"source": "Goodreads", "value": "4.3"}], "subtitle": "Fiction", "src": 1},
                {"title": "Sample Game", "year": "2026", "kind": "game", "ratings": [{"source": "OpenCritic", "value": "88"}, {"source": "IGN", "value": "9"}], "subtitle": "PC, PS5", "src": 1},
                {"title": "Sample Cafe", "kind": "place", "ratings": [{"source": "TripAdvisor", "value": "4.6"}, {"source": "Google", "value": "4.5"}], "subtitle": "Tokyo", "src": 1},
                {"title": "Critic Consensus", "kind": "movie", "ratings": [{"source": "IMDb", "value": "8.5"}], "src": 1},
                {"title": "Watch it for", "kind": "movie", "src": 1},
                {"title": "Visual Style", "kind": "movie", "src": 1}
              ]
            }
            ```
        """.trimIndent()
        val (_, payload) = OrynStructuredBlocks.parseAndStrip(raw, maxSourceIdx = 1)
        assertEquals(4, payload.entities.size)
        // Movie keeps top 3 canonical cinema ratings (IMDb, RT, MC) and drops BI blog score
        assertEquals("IMDb 8.4/10 · RT 92% · MC 78/100 · Stream: Netflix", payload.entities[0].toFormattedMeta(isWatchable = true))
        // Non-movie categories keep their own popular trusted rating authorities
        assertEquals("Goodreads 4.3/5 · Fiction", payload.entities[1].toFormattedMeta(isWatchable = false))
        assertEquals("OpenCritic 88/100 · IGN 9/10 · PC, PS5", payload.entities[2].toFormattedMeta(isWatchable = false))
        assertEquals("TripAdvisor 4.6/5 · Google 4.5/5 · Tokyo", payload.entities[3].toFormattedMeta(isWatchable = false))
    }

    @Test
    fun `OrynQueryRouter and OrynCardEligibility regression matrix covers all real-world edge cases`() {
        // 1. Broad breaking news routes to Ondwave News Briefing and NEVER triggers Watch & Stream or hides story photos
        val breakingRoute = OrynQueryRouter.route("What is the breaking news today")
        assertEquals(OrynDataPath.NEWS_BRIEFING, breakingRoute.path)
        assertTrue(breakingRoute.isBroadNewsRoundup)
        assertTrue(breakingRoute.isBreakingOrNewsQuery)
        assertTrue(breakingRoute.useFreshWebSearch)

        val hurricaneCard = OrynCardEligibility.decide(
            query = "What is the biggest breaking news today?",
            cleanAnswerText = "Highlights include an especially active U.S. hurricane season and floods in Spain."
        )
        assertTrue(hurricaneCard.isBreakingOrNewsQuery)
        assertFalse(hurricaneCard.answerHasMediaClues)
        assertFalse(hurricaneCard.isMovieListQuery)
        assertFalse(hurricaneCard.showcaseEligible)
        assertFalse(hurricaneCard.shouldHideCollage(modalKind = "news", rowsWithImagesCount = 2))

        // 2. Regional & topic News Briefing routing
        val inRoute = OrynQueryRouter.route("Latest India news today")
        assertEquals(OrynDataPath.NEWS_BRIEFING, inRoute.path)
        assertEquals("in", inRoute.regionKey)
        assertEquals("trending", inRoute.newsCategory)

        val ukTechRoute = OrynQueryRouter.route("Top UK tech headlines")
        assertEquals(OrynDataPath.NEWS_BRIEFING, ukTechRoute.path)
        assertEquals("uk", ukTechRoute.regionKey)
        assertEquals("tech", ukTechRoute.newsCategory)

        // 3. Entity-specific news MUST stay on targeted web search (never hijacked by generic Briefing)
        assertFalse(OrynQueryRouter.isBroadNewsBriefQuery("Arsenal transfer news"))
        assertFalse(OrynQueryRouter.isBroadNewsBriefQuery("Sheikh Hasina breaking news"))
        assertFalse(OrynQueryRouter.isBroadNewsBriefQuery("Is this real or fake?", isSocialAttach = true))

        // 4. Hardware spec comparison MUST disable freshOnly so GSMArena/Apple/Samsung spec sheets survive
        val phoneRoute = OrynQueryRouter.route("Compare Samsung Galaxy S25 Ultra vs iPhone 16 Pro Max on camera, battery life, price, and gaming — which should I buy?")
        assertEquals(OrynDataPath.HARDWARE_SPECS, phoneRoute.path)
        assertTrue(phoneRoute.isHardwareSpecCompare)
        assertFalse(phoneRoute.useFreshWebSearch)
        val (phoneHint, phoneFresh) = OrynQueryRouter.resolveComparisonSearchHint(
            query = "Compare Samsung Galaxy S25 Ultra vs iPhone 16 Pro Max on camera, battery life, price, and gaming",
            isHistorical = false,
            currentYear = 2026,
            isLiveTodayIntent = true
        )
        assertTrue(phoneHint.contains("specifications"))
        assertFalse(phoneFresh)

        // 5. Sports stats comparison stays on stats path (not hardware specs)
        val sportsRoute = OrynQueryRouter.route("Compare Messi vs Ronaldo career goals")
        assertFalse(sportsRoute.isHardwareSpecCompare)
        val (sportsHint, _) = OrynQueryRouter.resolveComparisonSearchHint(
            query = "Compare Messi vs Ronaldo career goals",
            isHistorical = false,
            currentYear = 2026,
            isLiveTodayIntent = false
        )
        assertTrue(sportsHint.contains("stats"))

        // 6. Mixed games + movies labels as Top Picks (never Watch & Stream)
        val mixedCard = OrynCardEligibility.decide(
            query = "Best games and movies to watch or play this year",
            cleanAnswerText = "1. **Control Resonant (2026)**\n2. **Project Hail Mary (2026)** — directed by Phil Lord."
        )
        assertTrue(mixedCard.isMixedGamesAndMedia)
        assertEquals("Top Picks · 5", mixedCard.stageTitleFor(count = 5, isRankingOrTopQuery = true))

        // 7. Pure movie list keeps Watch & Stream and hides duplicate collage only when >= 2 posters render
        val movieCard = OrynCardEligibility.decide(
            query = "Best sci-fi or thriller movies to watch this year",
            cleanAnswerText = "1. **Project Hail Mary (2026)** — 94% Rotten Tomatoes.\n2. **Ray Gunn (2026)** — animated feature."
        )
        assertTrue(movieCard.isMovieListQuery)
        assertFalse(movieCard.isMixedGamesAndMedia)
        assertEquals("Watch & Stream · 6", movieCard.stageTitleFor(count = 6, isRankingOrTopQuery = false))
        assertTrue(movieCard.shouldHideCollage(modalKind = "movie", rowsWithImagesCount = 6))
        assertFalse(movieCard.shouldHideCollage(modalKind = "movie", rowsWithImagesCount = 1))
        assertFalse(movieCard.shouldHideCollage(modalKind = "news", rowsWithImagesCount = 4))
        assertFalse(movieCard.shouldHideCollage(modalKind = "social", rowsWithImagesCount = 4))

        // 8. Real TV season still activates media clues
        val tvCard = OrynCardEligibility.decide(
            query = "Tell me about The Bear",
            cleanAnswerText = "The Bear Season 4 premiered with 10 episodes and returning cast."
        )
        assertTrue(tvCard.answerHasMediaClues)

        // 9. Single-work review & social fact-check suppress Watch & Stream hijack
        val reviewCard = OrynCardEligibility.decide(
            query = "Is this movie worth watching?",
            cleanAnswerText = "Yes, Manam (2014) is worth watching."
        )
        assertTrue(reviewCard.isSingleWorkReviewQ)
        assertFalse(reviewCard.isMovieListQuery)
        assertFalse(reviewCard.showcaseEligible)

        val factCheckRoute = OrynQueryRouter.route("Is this real or fake, and what is the missing context?", isSocialAttach = true)
        assertEquals(OrynDataPath.SOCIAL_FACT_CHECK, factCheckRoute.path)
        assertTrue(factCheckRoute.useFreshWebSearch)
        val factCheckCard = OrynCardEligibility.decide(
            query = "Is this real or fake, and what is the missing context?",
            cleanAnswerText = "Fabrizio Romano posted this on 26 Dec 2026.",
            isSocialAttach = true
        )
        assertFalse(factCheckCard.showcaseEligible)
        assertFalse(factCheckCard.shouldHideCollage(modalKind = "social", rowsWithImagesCount = 2))

        // 10. Social quoted-claim extraction builds targeted verification queries
        val quoteQueries = OrynQueryRouter.buildSocialQuoteQueries(
            focalPostText = "\u201CAlejandro Garnacho has decided to LEAVE, he wants to go. It\u2019s clear\u201D, confirms Unai Emery.",
            focalEntities = listOf("Alejandro Garnacho", "Unai Emery"),
            currentYear = 2026
        )
        assertTrue(quoteQueries.isNotEmpty())
        assertTrue(quoteQueries.first().contains("Alejandro Garnacho Unai Emery"))
        assertTrue(quoteQueries.first().contains("decided"))
        assertTrue(quoteQueries.first().contains("2026"))

        // 11. Multilingual Korean travel itinerary stays out of movie/showcase hijack
        val krTripRoute = OrynQueryRouter.route("서울에서 2박 3일 혼자 여행 코스와 꼭 먹어야 할 길거리 음식을 예산과 함께 추천해 줘")
        assertEquals(OrynDataPath.TRAVEL_ITINERARY, krTripRoute.path)
        val krTripCard = OrynCardEligibility.decide(
            query = "서울에서 2박 3일 혼자 여행 코스와 꼭 먹어야 할 길거리 음식을 예산과 함께 추천해 줘",
            cleanAnswerText = "Day 1 — 경복궁 & 북촌 한옥마을"
        )
        assertFalse(krTripCard.showcaseEligible)

        // 12. Formatting, placeholder stripping, wiki stub suppression & stale past-year guard
        assertTrue(OrynCardEligibility.isRedundantWikiBylinePremise("2026 film by Aleshea Harris"))
        assertTrue(OrynCardEligibility.isRedundantWikiBylinePremise("Film by Alejandro Gómez Monteverde"))
        assertFalse(OrynCardEligibility.isRedundantWikiBylinePremise("A gritty thriller following a detective uncovering a cover-up."))
        assertEquals("Where can I stream Manam legally?", OrynQueryRouter.stripFollowUpPlaceholders("Where can I stream Manam legally in [your region]?"))
        assertEquals("Samsung Galaxy S25 Ultra", OrynQueryRouter.shortenWidgetOptionLabel("Samsung Galaxy S25 Ultra (2026)"))
        assertEquals("₩336,000", OrynQueryRouter.formatTrackerSum("₩336,000", "₩336,000"))
        assertEquals("₩150,000–₩235,000", OrynQueryRouter.formatTrackerSum("₩150,000", "₩235,000"))
        assertEquals("Allfootballapp", OrynQueryRouter.formatInlinePublisherLabel("Allfootballapp"))
        assertTrue(FokkSearchAggregator.isStalePastYearTitledArticle("Year in Review: Our Top Stories of 2024", "https://example.org/2024", 2026))
        assertFalse(FokkSearchAggregator.isStalePastYearTitledArticle("Major summit opens in Geneva in December 2026", "https://example.org/2026", 2026))

        // 13. Current-year enforcement blocks stale router years (e.g. 2024) while preserving explicit past-year asks
        assertEquals(
            listOf("best movies of 2026"),
            OrynQueryRouter.enforceCurrentYearInPlannedQueries(
                queries = listOf("best movies of 2024"),
                userQuery = "best movies of the year",
                prevTurnHadCurrentYear = false,
                isContinuation = false,
                currentYear = 2026
            )
        )
        assertEquals(
            listOf("best movies 2026"),
            OrynQueryRouter.enforceCurrentYearInPlannedQueries(
                queries = listOf("best movies"),
                userQuery = "best movies of the year",
                prevTurnHadCurrentYear = false,
                isContinuation = false,
                currentYear = 2026
            )
        )
        assertEquals(
            listOf("best movies of 2024"),
            OrynQueryRouter.enforceCurrentYearInPlannedQueries(
                queries = listOf("best movies of 2024"),
                userQuery = "best movies of 2024",
                prevTurnHadCurrentYear = false,
                isContinuation = false,
                currentYear = 2026
            )
        )
        assertEquals(
            listOf("South Indian movies 2026"),
            OrynQueryRouter.enforceCurrentYearInPlannedQueries(
                queries = listOf("South Indian movies 2024"),
                userQuery = "What about South Indian movies?",
                prevTurnHadCurrentYear = true,
                isContinuation = true,
                currentYear = 2026
            )
        )
        assertEquals(
            listOf("Samsung Galaxy S25 Ultra vs iPhone 16 Pro Max full specifications"),
            OrynQueryRouter.enforceCurrentYearInPlannedQueries(
                queries = listOf("Samsung Galaxy S25 Ultra vs iPhone 16 Pro Max full specifications"),
                userQuery = "Compare Samsung Galaxy S25 Ultra vs iPhone 16 Pro Max",
                prevTurnHadCurrentYear = true,
                isContinuation = false,
                currentYear = 2026
            )
        )
        assertTrue(FokkSearchAggregator.isStalePastYearTitledArticle("Best Movies of 2024", "https://example.org/best-movies-2024", 2026))
        assertTrue(FokkSearchAggregator.isStalePastYearTitledArticle("Best Movies of 2025", "https://example.org/best-movies-2025", 2026))
        assertFalse(FokkSearchAggregator.isStalePastYearTitledArticle("Best Movies of 2026", "https://example.org/best-movies-2026", 2026))

        // 14. Round 1-4 universal polish: year fallback stripping, domain slug humanization, subtitle hygiene,
        // media card dedup (prefix/shared poster), incomplete comparison guard, and caller-tune spam filtering.
        assertEquals("Oppenheimer", OrynQueryRouter.stripYearQualifier("Oppenheimer (2025)"))
        assertEquals("Dune", OrynQueryRouter.stripYearQualifier("Dune 2024"))
        assertEquals("1917", OrynQueryRouter.stripYearQualifier("1917"))

        assertEquals("The Independent Critic", OrynQueryRouter.humanizeDomainSlug("theindependentcritic"))
        assertEquals("Independent Critic", OrynQueryRouter.formatInlinePublisherLabel("Theindependentcritic"))
        assertEquals("Independent Critic", OrynQueryRouter.formatInlinePublisherLabel("The Independent Critic"))
        assertEquals("Allfootballapp", OrynQueryRouter.formatInlinePublisherLabel("Allfootballapp"))

        assertEquals("film by Christopher Nolan", OrynQueryRouter.cleanCardSubtitle("2014 film by Christopher Nolan", "2014"))
        assertEquals("", OrynQueryRouter.cleanCardSubtitle("speculative...", ""))
        assertEquals("Sci-fi action", OrynQueryRouter.cleanCardSubtitle("Sci-fi action thriller...", ""))

        val dedupSpider = OrynCardEligibility.dedupeMediaEntries(
            listOf(
                OrynMediaDedupEntry("Spider-Man", yearTag = "2026", artUrl = "https://img/sp.jpg", hasImage = true, metaRichness = 20),
                OrynMediaDedupEntry("Spider-Man: Brand New Day", yearTag = "2026", artUrl = "https://img/sp.jpg", hasImage = true, metaRichness = 80)
            )
        )
        assertEquals(listOf(1), dedupSpider)

        val dedupFranchise = OrynCardEligibility.dedupeMediaEntries(
            listOf(
                OrynMediaDedupEntry("Dune", yearTag = "2021", artUrl = "https://img/dune1.jpg", hasImage = true, metaRichness = 50),
                OrynMediaDedupEntry("Dune: Part Two", yearTag = "2024", artUrl = "https://img/dune2.jpg", hasImage = true, metaRichness = 60)
            )
        )
        assertEquals(listOf(0, 1), dedupFranchise)

        assertTrue(OrynCardEligibility.shouldHideIncompleteComparison(isComparisonDisplay = true, count = 1, hasAnyImage = false))
        assertTrue(OrynCardEligibility.shouldHideIncompleteComparison(isComparisonDisplay = true, count = 2, hasAnyImage = false))
        assertFalse(OrynCardEligibility.shouldHideIncompleteComparison(isComparisonDisplay = true, count = 2, hasAnyImage = true))
        assertFalse(OrynCardEligibility.shouldHideIncompleteComparison(isComparisonDisplay = false, count = 1, hasAnyImage = false))

        val spamCleaned = FokkAiEngine.sanitizeWebpageNoise(
            "Main song story line.\nSet this song as your caller tune today\nSMS ABC123 to 56789\nReal credits line."
        )
        assertTrue(spamCleaned.contains("Main song story line."))
        assertTrue(spamCleaned.contains("Real credits line."))
        assertFalse(spamCleaned.contains("caller tune", ignoreCase = true))
        assertFalse(spamCleaned.contains("56789"))

        // 15. Scaled metric parsing ($1B > $689M), summary-table widget guard, word-safe truncation,
        // ±3y remake guard (Oppenheimer 2025->2023 OK, Odyssey 2026->1997 blocked), and shorter editorial slugs.
        assertEquals(1_000_000_000.0, OrynQueryRouter.parseScaledMetricNumber("≈ $1 billion (crossed the $1 B mark)")!!, 1.0)
        assertEquals(689_000_000.0, OrynQueryRouter.parseScaledMetricNumber("$689 million, 8th-highest-grossing")!!, 1.0)
        assertEquals(124.0, OrynQueryRouter.parseScaledMetricNumber("124 min (standard theatrical cut)")!!, 0.001)
        assertEquals(2_800_000_000.0, OrynQueryRouter.parseScaledMetricNumber("Rs 280 crore")!!, 1.0)
        assertTrue(OrynQueryRouter.isDescriptiveSummaryTableHeaders(listOf("Item", "Key Metric", "Why")))
        assertFalse(OrynQueryRouter.isDescriptiveSummaryTableHeaders(listOf("Aspect", "The Odyssey", "Project Hail Mary")))
        assertEquals("124 min…", OrynQueryRouter.truncateAtWord("124 min (standard theatrical cut)", 26))
        assertTrue(OrynQueryRouter.isYearWithinTolerance(2025, 2023, maxDrift = 3))
        assertFalse(OrynQueryRouter.isYearWithinTolerance(2026, 1997, maxDrift = 3))
        assertEquals("Prestige Online", OrynQueryRouter.humanizeDomainSlug("prestigeonline"))
        assertEquals("Lifestyle Asia", OrynQueryRouter.humanizeDomainSlug("lifestyleasia"))
        assertEquals("Fandom Wire", OrynQueryRouter.humanizeDomainSlug("fandomwire"))
        assertEquals("Allfootballapp", OrynQueryRouter.humanizeDomainSlug("Allfootballapp"))
        assertEquals("THR India", FokkSearchAggregator.cleanPublisherName("www.hollywoodreporterindia.com"))

        // 16. Universal slug casing, user-perspective follow-up filter, and thin/captionless page summary augmentation
        assertEquals("Pop Song Professor", OrynQueryRouter.humanizeDomainSlug("popsongprofessor"))
        assertEquals("The Crimson", OrynQueryRouter.humanizeDomainSlug("thecrimson"))
        assertEquals("Theatreguide", OrynQueryRouter.humanizeDomainSlug("theatreguide"))
        assertEquals("Mycoolsite", OrynQueryRouter.humanizeDomainSlug("mycoolsite"))

        assertFalse(OrynQueryRouter.isValidUserFollowUp("Is there a specific section of the lyrics you're looking for?"))
        assertFalse(OrynQueryRouter.isValidUserFollowUp("Have you checked the artists' official social media?"))
        assertFalse(OrynQueryRouter.isValidUserFollowUp("Where can I find an official lyric sheet?"))
        assertTrue(OrynQueryRouter.isValidUserFollowUp("How did STAY perform on the Billboard Hot 100?"))
        assertTrue(OrynQueryRouter.isValidUserFollowUp("Can you compare Closer with Don't Let Me Down?"))

        assertEquals(
            "The Chainsmokers - Closer ft. Halsey",
            OrynQueryRouter.cleanMediaSearchTitle("The Chainsmokers - Closer (Lyric) ft. Halsey | YouTube")
        )
        assertTrue(
            OrynQueryRouter.shouldAugmentThinPageSummary(
                pageHost = "m.youtube.com",
                pageText = "Video Title: STAY\nChannel: The Kid LAROI\nPlayback Position: [0:21]\nDescription:\nDirector: Colin Tilley\nhttps://example.com/stream\n#TheKidLAROI #Stay",
                hasTranscript = false,
                userQuery = "Summarize the main points"
            )
        )
        assertFalse(
            OrynQueryRouter.shouldAugmentThinPageSummary(
                pageHost = "m.youtube.com",
                pageText = "Video Title: STAY\nPlayback Position: [0:21]\nDescription:\nDirector: Colin Tilley",
                hasTranscript = false,
                userQuery = "Give me the timestamps from the description"
            )
        )
        assertFalse(
            OrynQueryRouter.shouldAugmentThinPageSummary(
                pageHost = "m.youtube.com",
                pageText = "Video Title: Lecture\nAuto-Captions / Transcript (YouTube):\n" + "Long explanation. ".repeat(20),
                hasTranscript = true,
                userQuery = "Summarize this video"
            )
        )

        // 17. Query-aware prompt compression, code/stack-trace preservation, and snippet pruning
        val codeSample = """
            Exception in thread "main" java.lang.NullPointerException
                at com.example.App.main(App.kt:42)
                at com.example.Runner.run(Runner.kt:15)
                at java.base/java.lang.Thread.run(Thread.java:840)
        """.trimIndent()
        assertTrue(FokkAiEngine.isRawCodeOrStackTrace(codeSample))
        assertFalse(FokkAiEngine.isRawCodeOrStackTrace("This article explains battery range testing across cities in 2026."))

        val longArticle = buildString {
            append("# Electric Vehicle Battery Report\n\n")
            append("Subscribe to our daily newsletter for exclusive updates.\n\n")
            repeat(12) { i ->
                append("Filler section $i talks about general dealership marketing strategies, showroom furniture, coffee lounges, and unrelated seasonal promotions across regional showrooms with long repetitive wording to pad token count.\n\n")
            }
            append("## Solid State Range Test\n\n")
            append("The prototype sedan achieved 912 km on a single charge during independent cold-weather testing in Norway in 2026.\n\n")
            append("Subscribe to our daily newsletter for exclusive updates.\n\n")
            append("Closing remarks cover corporate events and investor scheduling for next quarter.\n")
        }
        val compressed = FokkAiEngine.selectRelevantPageContext(
            pageContext = longArticle,
            query = "What range did the solid state prototype achieve?",
            maxChars = 1400
        )
        assertTrue(compressed.contains("912 km"))
        assertFalse(compressed.contains("exclusive updates", ignoreCase = true))
        assertTrue(compressed.length <= 1400)

        val longSnippet = "Opening overview sentence about the album. " +
            "Filler background detail about tour buses and lighting rigs in Europe. ".repeat(7) +
            "The song peaked at number 1 on the Billboard Hot 100 for seven weeks."
        val prunedSnippet = FokkAiEngine.compressSnippetForPrompt(longSnippet, "Billboard Hot 100 peak", maxChars = 220)
        assertTrue(prunedSnippet.contains("Billboard Hot 100"))
        assertTrue(prunedSnippet.length <= 220)

        // 18. Same-video title dedupe, ISO date cleanup, Android Authority slug split, and table priority on specs/spacs queries
        assertEquals("Android Authority", OrynQueryRouter.humanizeDomainSlug("androidauthority"))
        assertEquals("21 Jan 2025", OrynQueryRouter.formatDisplayDate("2025-01-21T05:04"))
        assertEquals("21 Jan 2025", OrynQueryRouter.formatDisplayDate("2025-01-21T05:04:00Z"))
        assertTrue(
            OrynQueryRouter.isSameMediaTitle(
                "The Weeknd - Reminder (Music Video) | Featuring Drake, ASAP Rocky",
                "The Weeknd - Reminder (Official Video) - YouTube"
            )
        )
        assertFalse(
            OrynQueryRouter.isSameMediaTitle(
                "The Weeknd - Starboy (Official Video) ft. Daft Punk",
                "The Weeknd - Reminder (Official Video) - YouTube"
            )
        )
        val tableHeavyPage = buildString {
            append("# SpaceX Starship\n\n")
            repeat(10) { i ->
                append("History paragraph $i describing early prototypes, test stand preparation, launch pad concrete work, and logistics milestones across South Texas facilities during development.\n\n")
            }
            append("| Parameter | Value |\n| --- | --- |\n| Height | 121 m |\n| Thrust | 74.4 MN |\n")
        }
        val tableKept = FokkAiEngine.selectRelevantPageContext(
            pageContext = tableHeavyPage,
            query = "Summarize the key spacs or major figures in the table on this page",
            maxChars = 1000
        )
        assertTrue(tableKept.contains("121 m"))
        assertTrue(tableKept.contains("74.4 MN"))

        // 19. Related Coverage snippet cleanup (headline dedupe + raw pipe delimiter cleanup)
        assertEquals(
            "",
            OrynQueryRouter.cleanCardSnippet(
                "Elon Musk Says Starship Beat Every Rocket Except Falcon in 2026 Payload Race, Despite Just Three",
                "Elon Musk Says Starship Beat Every Rocket Except Falcon in 2026 Payload Race, Despite..."
            )
        )
        assertEquals(
            "Starship aims for full reuse · According to analysts it cuts launch costs.",
            OrynQueryRouter.cleanCardSnippet(
                "Starship aims for full reuse | According to analysts it cuts launch costs.",
                "SpaceX Starship Flight 16: Why Reusable Rockets Matter"
            )
        )

        // 20. Bare deictic page prompts, sports score follow-up query builder, and Complete Sports slug
        assertEquals("Complete Sports", OrynQueryRouter.humanizeDomainSlug("completesports"))
        assertTrue(OrynQueryRouter.isBareDeicticPageQuestion("What happened"))
        assertTrue(OrynQueryRouter.isBareDeicticPageQuestion("Is this true?"))
        assertTrue(OrynQueryRouter.isBareDeicticPageQuestion("Context?"))
        assertFalse(OrynQueryRouter.isBareDeicticPageQuestion("What happened to SpaceX Starship flight 16?"))
        assertEquals(
            "Arsenal vs Crystal Palace final score result December 27, 2026",
            OrynQueryRouter.buildSportsScoreFollowUpQuery(
                "What's the match result",
                "Mikel Arteta's quote refers to Arsenal's Premier League match against Crystal Palace on December 27, 2026."
            )
        )
        assertEquals(
            "",
            OrynQueryRouter.buildSportsScoreFollowUpQuery(
                "What did he say?",
                "Arsenal's Premier League match against Crystal Palace on December 27, 2026."
            )
        )

        // 21. Universal entity + metric follow-up carry-over (movies, phones, stocks, sports)
        assertEquals(
            "OnePlus 13 price",
            OrynQueryRouter.buildEntityMetricFollowUpQuery(
                "What's the price?",
                "**OnePlus 13** launched with a 6.82-inch OLED display and Snapdragon 8 Elite."
            )
        )
        assertEquals(
            "Dune: Part Three release date",
            OrynQueryRouter.buildEntityMetricFollowUpQuery(
                "When does it release?",
                "**Dune: Part Three** continues Denis Villeneuve's sci-fi trilogy."
            )
        )
        assertEquals(
            "Jailer 2 box office collection",
            OrynQueryRouter.buildEntityMetricFollowUpQuery(
                "What's the box office?",
                "The sequel \"Jailer 2\" became one of the year's biggest South Indian releases."
            )
        )
        assertEquals(
            "Nvidia stock price",
            OrynQueryRouter.buildEntityMetricFollowUpQuery(
                "What's the stock price?",
                "**Nvidia** unveiled its next-generation GPU roadmap for data centers."
            )
        )
        assertEquals(
            "",
            OrynQueryRouter.buildEntityMetricFollowUpQuery(
                "What's the price of iPhone 16?",
                "**OnePlus 13** launched with a 6.82-inch OLED display."
            )
        )
        assertEquals(
            "Arsenal vs Crystal Palace final score result December 27, 2026",
            OrynQueryRouter.buildEntityMetricFollowUpQuery(
                "What's the match result",
                "Mikel Arteta's quote refers to Arsenal's Premier League match against Crystal Palace on December 27, 2026."
            )
        )

        // 22. Structural thin-summary augmentation source relevance filter
        assertFalse(
            OrynQueryRouter.isRelevantAugmentSource(
                candidateTitle = "P!nk Unveils Striking Video For 'Hurts 2B Human' Title Track",
                candidateSnippet = "The album also features Khalid on the collaboration.",
                candidateUrl = "https://www.billboard.com/music/pink-hurts-2b-human",
                augmentQuery = "Khalid - Better (Official Video)"
            )
        )
        assertTrue(
            OrynQueryRouter.isRelevantAugmentSource(
                candidateTitle = "Better (Khalid song)",
                candidateSnippet = "Single released in 2018 from Suncity.",
                candidateUrl = "https://en.wikipedia.org/wiki/Better_(Khalid_song)",
                augmentQuery = "Khalid - Better (Official Video)"
            )
        )
        assertTrue(
            OrynQueryRouter.isRelevantAugmentSource(
                candidateTitle = "I Feel It Coming - Wikipedia",
                candidateSnippet = "Song by Canadian singer The Weeknd featuring Daft Punk.",
                candidateUrl = "https://en.wikipedia.org/wiki/I_Feel_It_Coming",
                augmentQuery = "The Weeknd - I Feel It Coming ft. Daft Punk (Official Video)"
            )
        )
        assertFalse(
            OrynQueryRouter.isRelevantAugmentSource(
                candidateTitle = "The Weeknd Announces Stadium World Tour",
                candidateSnippet = "Tour kicks off next summer.",
                candidateUrl = "https://www.rollingstone.com/weeknd-tour",
                augmentQuery = "The Weeknd - I Feel It Coming ft. Daft Punk (Official Video)"
            )
        )
        assertTrue(
            OrynQueryRouter.isRelevantAugmentSource(
                candidateTitle = "SpaceX Starship Flight 7 launches from Boca Chica",
                candidateSnippet = "Full launch summary and booster catch.",
                candidateUrl = "https://www.space.com/starship-flight-7",
                augmentQuery = "SpaceX Starship Flight 7 Launch Recap"
            )
        )

        // 23. Grounding gate: keeps pageContext quotes on follow-ups without trigger keywords & matches $5.1B <-> $5.1 billion
        val followUpAnswer = """The video's description states "Stream the new single Feels now on all platforms" [1] and earned $5.1 billion in global valuation with 5.1 million likes and 1.3 billion views."""
        val gatedFollowUp = FokkAiEngine.applyEvidenceGroundingGate(
            query = "What's the mood of the video?",
            answer = followUpAnswer,
            sources = listOf(
                CorroboratedSource(
                    title = "Unrelated External Note",
                    url = "https://example.com/other",
                    domain = "example.com",
                    snippet = "General industry overview.",
                    sourceType = "WEB"
                )
            ),
            pageContext = "Stream the new single Feels now on all platforms. Valuation reported at $5.1B. @khalid 5.1m likes 1.3bn views."
        )
        assertEquals(followUpAnswer, gatedFollowUp)

        // 24. Plus-suffix & plural Indian/global magnitudes ("40.20+ Crores" <-> "40.20 crore"), refusal never gets [n] pill, list renumbers cleanly
        val realitySummary = "Reality crossed 40.20 crore worldwide in 3 days after strong audience turnout."
        val gatedReality = FokkAiEngine.applyEvidenceGroundingGate(
            query = "Summarize the main points",
            answer = realitySummary,
            sources = emptyList(),
            pageContext = "BLOCKBUSTER Served #Reality 3 Days Worldwide Gross stands at 40.20+ Crores powered by audience love."
        )
        assertEquals(realitySummary, gatedReality)

        val refusalMsg = "The active page or video metadata doesn't contain enough directly verifiable text to confirm those specific figures or quotes. Open the full transcript or article text for a more detailed breakdown."
        val citedRefusal = FokkAiEngine.ensureInlineCitations(
            refusalMsg,
            listOf(
                CorroboratedSource(
                    title = "Detailed Breakdown Archive",
                    url = "https://example.com/archive",
                    domain = "example.com",
                    snippet = "Metadata transcript video breakdown detailed text.",
                    sourceType = "WEB"
                )
            )
        )
        assertEquals(refusalMsg, citedRefusal)

        val renumbered = FokkAiEngine.applyEvidenceGroundingGate(
            query = "List the main items",
            answer = """
                1. Alpha item is verified here.
                2. Beta item costs ₹999 crore unverified.
                3. Gamma item is verified here.
            """.trimIndent(),
            sources = listOf(
                CorroboratedSource(
                    title = "Overview",
                    url = "https://example.com/overview",
                    domain = "example.com",
                    snippet = "Alpha item and Gamma item are verified.",
                    sourceType = "WEB"
                )
            )
        )
        assertTrue("Expected renumbered item 2, got:\n$renumbered", renumbered.contains("2. Gamma item"))
        assertFalse("Did not expect stale item 3, got:\n$renumbered", renumbered.contains("3. Gamma item"))

        // 25. Evergreen comparisons must NOT force freshOnly=true or "2026 latest comparison" (which starves completed classics)
        val (tvHint, tvFresh) = OrynQueryRouter.resolveComparisonSearchHint(
            query = "Stranger Things vs Breaking Bad which is good",
            isHistorical = false,
            currentYear = 2026,
            isLiveTodayIntent = false
        )
        assertFalse("Evergreen comparison should not force freshOnly", tvFresh)
        assertFalse("Evergreen comparison hint should not force current year", tvHint.contains("2026"))
        assertTrue("Expected overview/rating hint, got: $tvHint", tvHint.contains("rating") || tvHint.contains("overview"))

        // 26. Strip leaked "(in user language)" meta-heading instructions & never attach [n] to bold colon lead-in bullets
        val cleanedPromptLeak = FokkAiEngine.sanitizeLlmOutput("### Interpretation (in user language)\nMicrosoft's valuation reflects diversification.")
        assertFalse("Should strip leaked prompt hint: $cleanedPromptLeak", cleanedPromptLeak.contains("user language", ignoreCase = true))
        val colonBulletAnswer = "• **Pick Stranger Things if you want:**\n- Sci-fi mystery with heartfelt friendships."
        val colonCited = FokkAiEngine.ensureInlineCitations(
            colonBulletAnswer,
            listOf(
                CorroboratedSource(
                    title = "Stranger Things Review",
                    url = "https://example.com/st",
                    domain = "example.com",
                    snippet = "Pick Stranger Things if you want sci-fi mystery.",
                    sourceType = "WEB"
                )
            )
        )
        assertFalse(
            "Should not append [1] onto bold colon lead-in line: $colonCited",
            colonCited.lines().first().contains("[1]")
        )

        // 27. Paraphrased short title quotes & sentence-level pruning prevent wiping out valid active-page summaries
        val ytTitleAnswer = """This clip features "Until I Found You (Official Lyric Video)" by Stephen Sanchez and Em Beihold. It also earned $999 billion in fake sales."""
        val ytGated = FokkAiEngine.applyEvidenceGroundingGate(
            query = "What is this video about and who created it?",
            answer = ytTitleAnswer,
            sources = emptyList(),
            pageContext = "Stephen Sanchez, Em Beihold - Until I Found You (Lyrics) uploaded by @alphanoise2273 with 198k likes 26m views 3 yr ago."
        )
        assertTrue("Valid sentence should survive sentence-level pruning: $ytGated", ytGated.contains("Stephen Sanchez and Em Beihold"))
        assertFalse("Unverified currency sentence should still be dropped: $ytGated", ytGated.contains("999 billion"))

        // 28. Thread/reply follow-ups stay anchored to active social page & quoted social post lines never get [Wiki] pills
        assertTrue(OrynQueryRouter.isThreadReplyReferenceQuestion("Which option do most replies recommend and why?"))
        assertTrue(OrynQueryRouter.isThreadReplyReferenceQuestion("What do the top comments in this thread say?"))
        assertFalse(OrynQueryRouter.isThreadReplyReferenceQuestion("Compare the latest news on Meta vs Google"))
        val socialQuoteLine = "• The X post by Global UPDATES reads: \"BREAKING - US HAS OFFICIALLY ATTACKED CUBA ANOTHER WAR HAS STARTED IN THE WORLD.\""
        val socialQuoteCited = FokkAiEngine.ensureInlineCitations(
            socialQuoteLine,
            listOf(
                CorroboratedSource(
                    title = "What Happened - Wikipedia",
                    url = "https://en.wikipedia.org/wiki/What_Happened",
                    domain = "wikipedia.org",
                    snippet = "World war started officially attacked.",
                    sourceType = "ENCYCLOPEDIA"
                )
            )
        )
        assertEquals(socialQuoteLine, socialQuoteCited)

        // 29. Round 4 universal math verification/correction, standalone `\times` cleanup, and non-movie follow-ups
        val laptopWrong = """
            The final price of the laptop is **${'$'}1,224.00**.

            ### Step-by-Step
            1. **Calculate the Discount Amount**
            Calculation: ${'$'}1,200 \times 0.15 = ${'$'}180.00
            2. **Calculate the Discounted Price**
            Calculation: ${'$'}1,200 - ${'$'}180.00 = ${'$'}1,020.00
            3. **Calculate the Tax Amount**
            Calculation: ${'$'}1,020.00 \times 0.08 = ${'$'}81.60
            4. **Calculate the Final Price**
            Calculation: ${'$'}1,020.00 + ${'$'}81.60 = ${'$'}1,224.00
            **Final Total:** ${'$'}1,224.00
        """.trimIndent()
        val reconciled = FokkDeterministicVerifier.reconcileArithmetic(laptopWrong)
        assertTrue("Reconciled answer should fix final price to 1,101.60: $reconciled", reconciled.contains("${'$'}1,101.60"))
        assertFalse("Wrong 1,224.00 total should be replaced everywhere: $reconciled", reconciled.contains("${'$'}1,224.00"))
        assertFalse("Raw \\times should be normalized to ×: $reconciled", reconciled.contains("\\times"))
        assertTrue("Normalized × operator should remain: $reconciled", reconciled.contains("×"))
        val laptopReport = FokkDeterministicVerifier.verifyAnswer(reconciled)
        assertTrue("All 4 currency equations should verify cleanly: ${laptopReport.items}", laptopReport.checksPassed >= 4 && laptopReport.discrepancies.isEmpty())
        assertTrue(
            "Standalone percent expressions must not be mis-evaluated",
            FokkDeterministicVerifier.evaluateExpression("1200 - 15%") == null
        )
        val mathFollowUps = FokkAiEngine.buildContextualFollowUps(
            "",
            "A laptop costs ${'$'}1,200 with 15% discount and then 8% tax. What is the final price, and show every step clearly",
            CognitiveMode.MATH_LOGIC
        )
        assertFalse("Math prompt must never emit movie follow-ups: $mathFollowUps", mathFollowUps.any { it.contains("thriller", true) || it.contains("comedy", true) })
        val generalShowFollowUps = FokkAiEngine.buildContextualFollowUps(
            "",
            "Explain how photosynthesis works and show every step clearly",
            CognitiveMode.FACTUAL_GROUNDED
        )
        assertFalse("'show every step' must not trigger movie follow-ups: $generalShowFollowUps", generalShowFollowUps.any { it.contains("thriller", true) || it.contains("comedy", true) })

        // 30. Round 5 truncated fragments, Missing Details stripping, refusal citation guard, presuppositional follow-ups, and domain ranking
        assertTrue(
            "Truncated '1. Under' stub must be detected for provider retry",
            FokkAiEngine.isTruncatedFragmentAnswer("### Best sci-fi releases of 2026\n\n1. Under")
        )
        assertFalse(
            "Complete short factual sentence must not be treated as truncated",
            FokkAiEngine.isTruncatedFragmentAnswer("Paris is the capital of France.")
        )
        val strippedMissing = FokkAiEngine.sanitizeLlmOutput("### **Missing Details**\nNo source lists streaming platforms yet.")
        assertFalse("Missing Details heading should be stripped: $strippedMissing", strippedMissing.contains("Missing Details", true))
        val nasaRefusal = "No available source confirms that NASA announced a human landing on Mars yesterday. I couldn't find any report or official statement matching that description."
        val nasaCited = FokkAiEngine.ensureInlineCitations(
            nasaRefusal,
            listOf(
                CorroboratedSource(
                    title = "NASA updated technical plan for Mars exploration",
                    url = "https://universemagazine.com/mars",
                    domain = "universemagazine.com",
                    snippet = "NASA report official statement Mars landing.",
                    sourceType = "NEWS"
                )
            )
        )
        assertEquals("Refusal lines must never get [Source] pills glued on", nasaRefusal, nasaCited)
        assertTrue(
            "Follow-up presupposing a denied announcement should be filtered",
            FokkAiEngine.isPresuppositionalRefusalFollowUp(nasaRefusal, "What official NASA channel released the announcement?")
        )
        assertFalse(
            "Neutral verification follow-up should be kept",
            FokkAiEngine.isPresuppositionalRefusalFollowUp(nasaRefusal, "Has NASA set a specific date for a crewed Mars landing in 2027?")
        )
        assertTrue("Scraper pattern should be demoted structurally", FokkSearchAggregator.isLowAuthorityBlogDomain("comparetab.com"))
        assertTrue("Scraper pattern should be demoted structurally", FokkSearchAggregator.isLowAuthorityBlogDomain("specvs.com"))
        assertTrue("Scraper pattern should be demoted structurally", FokkSearchAggregator.isLowAuthorityBlogDomain("queentips.com"))
        assertTrue("Brand-new unseen scraper should also be demoted", FokkSearchAggregator.isLowAuthorityBlogDomain("laptopsdata.net"))
        assertTrue("Global official gov/academic TLDs must be trusted", FokkSearchAggregator.isOfficialInstitutionDomain("mhlw.go.jp"))
        assertTrue("Global official gov/academic TLDs must be trusted", FokkSearchAggregator.isOfficialInstitutionDomain("educacion.gob.es"))
        assertTrue("Global official gov/academic TLDs must be trusted", FokkSearchAggregator.isOfficialInstitutionDomain("sante.gouv.fr"))
        assertTrue("Global official gov/academic TLDs must be trusted", FokkSearchAggregator.isOfficialInstitutionDomain("meity.gov.in"))
        val phoneBrands = FokkSearchAggregator.extractFirstPartyBrandRoots(
            listOf("Toyota Corolla", "Honda Civic"),
            emptyList(),
            emptyList()
        )
        assertTrue("First-party ccTLD brand domain must match dynamically", FokkSearchAggregator.isFirstPartyEntityDomain("toyota.co.jp", phoneBrands))
        assertTrue("First-party brand domain must match dynamically", FokkSearchAggregator.isFirstPartyEntityDomain("www.honda.com", phoneBrands))
        assertFalse("Unrelated scraper domain must not match brand", FokkSearchAggregator.isFirstPartyEntityDomain("toyotaspecs.net", phoneBrands))
        assertTrue(FokkSearchAggregator.extractConsensusSpecPairs("50MP main, 3× optical zoom, 6000mAh").contains("optx" to "3"))
        assertTrue(FokkSearchAggregator.isReputableDomain("gsmarena.com"))
        assertTrue(FokkSearchAggregator.isReputableDomain("variety.com"))

        // 31. Unexpected foreign-script reply guard prevents Korean/CJK slips on English prompts
        assertTrue(
            "Korean reply to plain English query must be rejected for retry",
            FokkAiEngine.isUnexpectedForeignScriptReply(
                "Explain how solar panels generate electricity",
                "태양광 패널은 광전 효과를 이용해 햇빛을 전기로 변환합니다. 반도체 층에서 전자가 이동하면서 전류가 발생합니다."
            )
        )
        assertFalse(
            "Korean reply to Korean query must be allowed",
            FokkAiEngine.isUnexpectedForeignScriptReply(
                "태양광 패널의 원리를 설명해줘",
                "태양광 패널은 광전 효과를 이용해 햇빛을 전기로 변환합니다."
            )
        )
        assertFalse(
            "Explicit translation request must be allowed",
            FokkAiEngine.isUnexpectedForeignScriptReply(
                "Translate good morning into Korean",
                "좋은 아침입니다 (jo-eun achim-imnida) is the polite way to say good morning in Korean."
            )
        )

        // 32. Visual URL watermark/promo filter, inline NEED_WEB stripping & query-focused excerpt selection
        assertFalse(FokkSearchAggregator.isReliableVisualImageUrl("https://image.shutterstock.com/photo-12345.jpg"))
        assertFalse(FokkSearchAggregator.isReliableVisualImageUrl("https://example.com/assets/newsletter-banner.jpg"))
        assertEquals("", FokkAiEngine.sanitizeLlmOutput("NEED_WEB: live prices needed"))
        assertTrue(
            FokkAiEngine.selectQueryRelevantPageExcerpt(
                "Intro opening paragraph about Mars.\n\n" + "Filler paragraph one. ".repeat(40) + "\n\nThe core rover drill mechanism failed at Sol 412.",
                "Why did the rover drill mechanism fail?",
                maxChars = 400
            ).contains("Sol 412")
        )

        // 33. Local/Offline synthesis deduplicates RSS headlines, extracts catalog media picks & evaluates math
        val localNews = FokkAiEngine.buildOfflineForensicSynthesis(
            query = "What are today's top breaking news headlines worldwide and in India?",
            pageContext = "",
            sources = listOf(
                CorroboratedSource(
                    title = "Trade talks resume between major economies - Times of India",
                    url = "https://timesofindia.indiatimes.com/world/trade-talks/1",
                    domain = "timesofindia.indiatimes.com",
                    snippet = "Times of India (18m ago): Trade talks resume between major economies",
                    sourceType = "NEWS",
                    timestamp = "18m ago"
                )
            ),
            failureReason = InferenceFailureReason.NONE
        )
        assertFalse("Duplicate RSS headline echo must be stripped", localNews.contains("18m ago): Trade talks"))
        assertTrue(localNews.contains("**Trade talks resume between major economies**"))

        val localMovies = FokkAiEngine.buildOfflineForensicSynthesis(
            query = "Best movies to watch today",
            pageContext = "",
            sources = listOf(
                CorroboratedSource(
                    title = "Trending Movies on Apple TV Charts",
                    url = "https://tv.apple.com/",
                    domain = "apple.com",
                    snippet = "Verified catalog entries: Sample Sci-Fi Epic (2026) [Sci-Fi — Interstellar rescue mission]; Sample Thriller Film (2026) [Thriller — Detective investigates cold case]",
                    sourceType = "FACT_DB",
                    timestamp = "Today"
                )
            ),
            failureReason = InferenceFailureReason.NONE
        )
        assertTrue(localMovies.contains("Sample Sci-Fi Epic (2026)"))
        assertTrue(localMovies.contains("Top Picks"))

        assertEquals("**Result:** **360** (15% of 2400).", FokkAiEngine.tryEvaluateLocalMathOrUnit("15% of 2400"))
        assertTrue(FokkAiEngine.tryEvaluateLocalMathOrUnit("100 km to miles")?.contains("62.14 mi") == true)

        // 34. Local/Offline status synthesis answers release questions upfront and preserves elliptical follow-up topic
        val statusSynthesis = FokkAiEngine.buildOfflineForensicSynthesis(
            query = "Is it released?",
            pageContext = "",
            sources = listOf(
                CorroboratedSource(
                    title = "Harry Potter fans and critics give their verdicts on new TV show",
                    url = "https://www.bbc.com/news/articles/sample",
                    domain = "bbc.com",
                    snippet = "The new HBO Harry Potter television series premiered on Dec 25, 2026 to strong viewer reactions.",
                    sourceType = "NEWS",
                    timestamp = "Dec 25, 2026"
                )
            ),
            failureReason = InferenceFailureReason.AUTH_ERROR,
            conversationHistory = listOf("Is Harry Potter series released?" to "### Harry Potter (TV series)")
        )
        assertTrue("Must answer status upfront", statusSynthesis.contains("Status & Release Reporting"))
        assertTrue("Must surface premiere sentence", statusSynthesis.contains("premiered on Dec 25, 2026"))
        assertFalse("Must not leak Cloud auth blame in local synthesis", statusSynthesis.contains("Cloud AI key could not be verified"))
        assertTrue("Follow-ups must retain prior conversation topic", statusSynthesis.contains("Harry Potter"))

        // 35. Engine preview label accurately reflects On-Device First & Local Only without Nano
        val onDevicePreview = FokkAiEngine.formatEngineModePreview(
            mode = FokkAiEngine.AiExecutionMode.ON_DEVICE_FIRST,
            rawLocalUrl = "",
            localModel = "",
            customKey = "",
            nanoReady = false
        )
        assertTrue("Must label On-Device First accurately", onDevicePreview.startsWith("On-Device First"))
        assertFalse("Must not mislabel On-Device First as Smart Hybrid", onDevicePreview.contains("Smart Hybrid"))

        val localOnlyPreview = FokkAiEngine.formatEngineModePreview(
            mode = FokkAiEngine.AiExecutionMode.LOCAL_ONLY,
            rawLocalUrl = "",
            localModel = "",
            customKey = "",
            nanoReady = false
        )
        assertTrue("Local Only preview must mention Unlimited", localOnlyPreview.contains("Unlimited"))

        // 36. YouTube music video with polluted movie body text never triggers Related films & shows
        val hallOfFameLens = OndwavePageLensEngine.analyze(
            host = "m.youtube.com",
            url = "https://m.youtube.com/watch?v=mk48xRzuNvA",
            title = "The Script - Hall of Fame (Official Video) ft. will.i.am",
            bodyText = "Dookudu Telugu Full Movie 4K | Mahesh Babu | Samantha | Thaman S"
        )
        assertTrue("Must detect explicit music video", hallOfFameLens.isLikelyMusicVideo)
        assertFalse("Music video must never trigger movie/TV spotlight", hallOfFameLens.isMovieOrShow)

        // 37. Follow-up lookup query strips YouTube noise and anchors short song questions cleanly
        val anchoredMusicFollowUp = FokkAiEngine.buildFollowUpLookupQuery(
            question = "Is it motivational song",
            pageTitle = "The Script - Hall of Fame (Official Video) ft. will.i.am"
        )
        assertTrue("Lookup query must retain Script / Hall of Fame", anchoredMusicFollowUp.contains("Script", ignoreCase = true) && anchoredMusicFollowUp.contains("Hall", ignoreCase = true))
        assertFalse("Lookup query must strip Official Video filler", anchoredMusicFollowUp.contains("Official", ignoreCase = true))

        // 38. Offline webpage synthesis enriches sparse video/song context from corroborated sources cleanly
        val sparseMusicSynthesis = FokkAiEngine.synthesizeOfflineAnalysis(
            title = "The Script - Hall of Fame (Official Video) ft. will.i.am",
            host = "m.youtube.com",
            pageContext = "Video Title: The Script - Hall of Fame (Official Video) ft. will.i.am",
            sources = listOf(
                CorroboratedSource(
                    title = "Hall of Fame (song) - Wikipedia",
                    url = "https://en.wikipedia.org/wiki/Hall_of_Fame_(song)",
                    domain = "wikipedia.org",
                    snippet = "Hall of Fame is an uplifting pop rock song by Irish band the Script featuring will.i.am about perseverance and following your dreams.",
                    sourceType = "ENCYCLOPEDIA"
                )
            )
        )
        assertTrue("Offline synthesis must weave Wikipedia summary on sparse YouTube videos", sparseMusicSynthesis.executiveBrief.contains("pop rock song", ignoreCase = true))
    }
}

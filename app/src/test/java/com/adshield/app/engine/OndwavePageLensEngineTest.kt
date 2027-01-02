package com.adshield.app.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OndwavePageLensEngineTest {

    @Test
    fun `extracts clickable YouTube chapters and detects music videos`() {
        val ytProfile = OndwavePageLensEngine.analyze(
            host = "m.youtube.com",
            url = "https://m.youtube.com/watch?v=abc123",
            title = "Glass Animals - Heat Waves (Official Video)",
            bodyText = """
                0:00 Intro walk
                0:45 First chorus
                2:14 Bridge & crowd shot
                3:55 Outro credits
            """.trimIndent()
        )
        assertEquals(OndwavePageLensEngine.PageKind.YOUTUBE_VIDEO, ytProfile.kind)
        assertEquals(4, ytProfile.timestamps.size)
        assertEquals(45, ytProfile.timestamps[1].seconds)
        assertEquals("First chorus", ytProfile.timestamps[1].label)
        assertTrue(ytProfile.isLikelyMusicVideo)
        assertEquals("Glass Animals", ytProfile.musicArtistHint)
        assertEquals("Heat Waves", ytProfile.musicSongHint)
    }

    @Test
    fun `extracts cited handles and sources from X posts cleanly`() {
        val xProfile = OndwavePageLensEngine.analyze(
            host = "x.com",
            url = "https://x.com/DailyAFC/status/12345",
            title = "(3) DailyAFC on X: \"Arsenal believe they have enough options in January\"",
            bodyText = "The progress of Tzolis and Bukayo Saka strengthened that belief. [@SamiMokbel_BBC] via BBC Sport https://www.bbc.com/sport/football/123",
            entities = listOf("Bukayo Saka", "Arsenal")
        )
        assertEquals(OndwavePageLensEngine.PageKind.X_POST, xProfile.kind)
        assertFalse(xProfile.isLikelyMusicVideo)
        assertTrue(xProfile.citedSources.any { it.display.contains("SamiMokbel_BBC") })
        assertTrue(xProfile.citedSources.any { it.display.contains("BBC") })
        assertTrue(xProfile.relatedTopics.contains("Bukayo Saka"))
    }

    @Test
    fun `detects movie pages and builds clean banner query hint`() {
        val movie = OndwavePageLensEngine.analyze(
            host = "www.imdb.com",
            url = "https://www.imdb.com/title/tt15239678/",
            title = "Dune: Part Two (2024) - IMDb",
            bodyText = "Directed by Denis Villeneuve. Starring Timothee Chalamet and Zendaya. Now streaming."
        )
        assertEquals(OndwavePageLensEngine.PageKind.MOVIE_OR_SHOW, movie.kind)
        assertTrue(movie.isMovieOrShow)
        assertTrue(movie.mediaSearchHint.contains("Dune"))
    }

    @Test
    fun `filters YouTube player UI noise from timestamps and topics`() {
        val ytNoise = OndwavePageLensEngine.analyze(
            host = "m.youtube.com",
            url = "https://m.youtube.com/watch?v=xyz",
            title = "Glass Animals - Heat Waves (Official Video)",
            bodyText = """
                00:08 Description
                00:25 Transcript
                01:12 First chorus
                02:40 Bridge breakdown
                Playback Position
                Seek Slider
            """.trimIndent(),
            entities = listOf("Glass Animals", "Playback Position", "Heat Waves", "Subscribe")
        )
        assertFalse(ytNoise.timestamps.any { it.label.equals("Description", ignoreCase = true) })
        assertFalse(ytNoise.timestamps.any { it.label.equals("Transcript", ignoreCase = true) })
        assertTrue(ytNoise.timestamps.any { it.label.equals("First chorus", ignoreCase = true) })
        assertFalse(ytNoise.relatedTopics.any { it.contains("Playback", ignoreCase = true) })
        assertFalse(ytNoise.relatedTopics.any { it.equals("Subscribe", ignoreCase = true) })
        assertTrue(ytNoise.relatedTopics.contains("Glass Animals"))
    }

    @Test
    fun `detects 1v1 comparison pages cleanly`() {
        val vs = OndwavePageLensEngine.detectComparison("iPhone 16 Pro vs Galaxy S25 Ultra: Full Specs Comparison")
        assertEquals("iPhone 16 Pro" to "Galaxy S25 Ultra", vs)
        val nonVs = OndwavePageLensEngine.detectComparison("Glass Animals - Heat Waves (Official Video)")
        assertEquals(null, nonVs)
    }

    @Test
    fun `strips X conversation replies and detects movie scene clips`() {
        val xClean = OndwavePageLensEngine.analyze(
            host = "x.com",
            url = "https://x.com/NASA/status/999",
            title = "NASA on X: \"Astronauts completed spacewalk\"",
            bodyText = "NASA restored cooling loops on the International Space Station.\n## Conversation\nHardricch @Hardricch2 12h Three trips outside.",
            entities = listOf("NASA", "Details", "Conversation", "Hardricch")
        )
        assertFalse(xClean.relatedTopics.any { it.equals("Details", true) || it.equals("Conversation", true) || it.contains("Hardricch", true) })
        assertTrue(xClean.relatedTopics.contains("NASA"))

        val clip = OndwavePageLensEngine.analyze(
            host = "m.youtube.com",
            url = "https://m.youtube.com/watch?v=josh123",
            title = "Student Stands Against Principal | Josh Telugu Movie Scenes | Naga Chaitanya",
            bodyText = "A classic Telugu movie scene from Josh (2009)."
        )
        assertTrue(clip.isMovieOrShow)

        val musicNoise = OndwavePageLensEngine.extractRelatedTopics(
            title = "The Chainsmokers - Closer",
            bodyText = "Halsey\nNotes Follow on Facebook and Instagram",
            entities = listOf("Closer", "Halsey", "Facebook", "Instagram")
        )
        assertFalse(musicNoise.any { it.contains("\n") || it.equals("Facebook", true) || it.equals("Instagram", true) })
        assertTrue(musicNoise.contains("Halsey"))

        val xCaps = OndwavePageLensEngine.extractRelatedTopics(
            title = "BREAKING: Arsenal CONSIDERING move",
            bodyText = "Arsenal made ENQUIRIES for Karim Adeyemi.",
            entities = emptyList()
        )
        assertFalse(xCaps.any { it.equals("CONSIDERING", true) || it.equals("ENQUIRIES", true) })
        assertTrue(xCaps.contains("Arsenal"))

        val selfAuthorTopics = OndwavePageLensEngine.extractRelatedTopics(
            title = "MatchdayHQ (@TheMatchdayHQ) on X: \"BREAKING: Arsenal move for Karim Adeyemi\"",
            bodyText = "Arsenal are considering Karim Adeyemi in January.",
            entities = listOf("MatchdayHQ", "TheMatchdayHQ", "Arsenal", "Karim Adeyemi"),
            pageUrl = "https://x.com/TheMatchdayHQ/status/123456"
        )
        assertFalse(selfAuthorTopics.any { it.contains("MatchdayHQ", true) })
        assertTrue(selfAuthorTopics.contains("Arsenal"))

        val serpMovie = OndwavePageLensEngine.analyze(
            host = "google.com",
            url = "https://www.google.com/search?q=Troy+2004",
            title = "Troy 2004",
            bodyText = "Troy (2004) opened in theatres with a theatrical runtime of 162 minutes and a box-office gross of $497 million."
        )
        assertTrue(serpMovie.isMovieOrShow)
        assertEquals("Troy", serpMovie.mediaSearchHint)

        val bbScene = OndwavePageLensEngine.analyze(
            host = "m.youtube.com",
            url = "https://m.youtube.com/watch?v=bb123",
            title = "Why Don't You Like Them? | Breaking Bad Season 2 Episode 2",
            bodyText = "Tuco confronts Walt and Jesse. Listen on Spotify or follow our channel for more clips."
        )
        assertTrue(bbScene.isMovieOrShow)
        assertFalse(bbScene.isLikelyMusicVideo)
        assertEquals("Breaking Bad", bbScene.mediaSearchHint)
        assertFalse(bbScene.relatedTopics.any { it.equals("Episode", true) || it.equals("Need", true) })
    }

    @Test
    fun `extractMediaSearchHint prefers franchise over short episode word`() {
        assertEquals(
            "Breaking Bad",
            OndwavePageLensEngine.extractMediaSearchHint("Stay Out Of My Territory | Over | Breaking Bad")
        )
        assertEquals(
            "Stranger Things",
            OndwavePageLensEngine.extractMediaSearchHint("Mall Scene | Lost | Stranger Things")
        )
    }

    @Test
    fun `numeric prefix homonym and RFC-2822 timeline dates are handled cleanly`() {
        assertFalse(
            FokkSearchAggregator.isWikipediaVisualTitleRelevant(
                entityQuery = "Eleven",
                candidateTitle = "7-Eleven",
                candidateDesc = "American multinational convenience store chain",
                contextText = "El & Max Shopping Scene Stranger Things 3 Eleven mall"
            )
        )
        val timeline = OndwaveSchemaLensEngine.buildStoryTimeline(
            sources = listOf(
                CorroboratedSource(
                    title = "Transfer update",
                    url = "https://www.reuters.com/sports/transfer-update-2026/",
                    domain = "reuters.com",
                    snippet = "Club stance confirmed.",
                    sourceType = "NEWS",
                    timestamp = "Sun, 27 Dec 2026 14:30:00 GMT"
                ),
                CorroboratedSource(
                    title = "Shortlink noise",
                    url = "https://t.co/abc123",
                    domain = "t.co",
                    snippet = "Redirect",
                    sourceType = "WEB",
                    timestamp = "Wed, 14 Oct 2026 09:00:00 GMT"
                )
            ),
            ownHost = "x.com"
        )
        assertEquals(1, timeline.size)
        assertEquals("27 Dec 2026", timeline[0].dateLabel)
    }

    @Test
    fun `extractCitedSources excludes X comment-section replies and Real topic noise`() {
        val postBody = """
            BREAKING: Arsenal have entered the race to sign Amad Diallo in January.
            [@sachavolieri]
            7:45 PM · Dec 29, 2026 · 21.1K Views
            Adedotun David @adenz101 Arteta cooking
            Santoshi Pal @Santoshi_P_ Random comment reply
        """.trimIndent()
        val cited = OndwavePageLensEngine.extractCitedSources(
            text = postBody,
            host = "x.com",
            pageUrl = "https://x.com/TheMatchdayHQ/status/999"
        )
        assertTrue(cited.any { it.display.equals("@TheMatchdayHQ", ignoreCase = true) })
        assertTrue(cited.any { it.display.equals("@sachavolieri", ignoreCase = true) })
        assertFalse(cited.any { it.display.contains("adenz101", ignoreCase = true) })
        assertFalse(cited.any { it.display.contains("Santoshi_P_", ignoreCase = true) })

        val topics = OndwavePageLensEngine.extractRelatedTopics(
            title = "Post",
            bodyText = "Kamal Haasan and Shruti Haasan... Real news",
            entities = listOf("Shruti Haasan", "Real")
        )
        assertFalse(topics.any { it.equals("Real", ignoreCase = true) })

        val v = OndwavePageVerifier.verify(
            title = "MatchdayHQ on X: \"| BREAKING: Arsenal target Amad Diallo in January\"",
            url = "https://x.com/TheMatchdayHQ/status/999",
            host = "x.com",
            bodyText = "MatchdayHQ on X: \"| BREAKING: Arsenal have entered the race to sign Manchester United winger Amad Diallo in January.\" 7:45 PM · Dec 29, 2026 · 21.1K Views\n@adenz101 Arteta cooking\n" + "x".repeat(420),
            sources = emptyList()
        )
        assertFalse(v.redFlags.any { it.title.contains("No author", ignoreCase = true) })
        assertFalse(v.checks.any { it.claimText.contains("on X:", ignoreCase = true) })
        assertFalse(v.citationChain.any { it.label.contains("adenz101", ignoreCase = true) })
    }

    @Test
    fun `news articles mentioning films stay NEWS_ARTICLE and detect inline byline plus strip sidebar`() {
        val kind = OndwavePageLensEngine.detectPageKind(
            host = "theguardian.com",
            url = "https://www.theguardian.com/film/2026/dec/31/award-season-preview",
            title = "Award contenders lead global box office",
            bodyText = "The drama directed by a veteran filmmaker earned strong reviews ahead of Academy Awards nominations."
        )
        assertEquals(OndwavePageLensEngine.PageKind.NEWS_ARTICLE, kind)

        val report = OndwavePageVerifier.verify(
            title = "Central Bank Holds Rates Steady",
            url = "https://example-news.org/story/central-bank-rates",
            host = "example-news.org",
            bodyText = "By Jane Doe\nPublished Dec 31, 2026\nPolicymakers kept rates steady at 4.5 percent after inflation cooled for three straight months.\n" +
                "Economists expect markets to remain calm heading into the first quarter of next year.\n" +
                "More research reports will be reviewed before the February policy meeting next month.\n".repeat(4) +
                "\nRelated Articles\nTop celebrity vacations you must see this weekend before tickets sell out everywhere!",
            sources = emptyList()
        )
        assertFalse(report.redFlags.any { it.title.contains("No author", ignoreCase = true) })
        assertFalse(report.extractiveBullets.any { it.contains("celebrity vacations", ignoreCase = true) })
    }

    @Test
    fun `preserves hyphenated compounds like Spider-Man without emitting severed halves`() {
        val topics = OndwavePageLensEngine.extractRelatedTopics(
            title = "Spider-Man: Homecoming (2017) - IMDb",
            bodyText = "Spider-Man faces the Vulture while balancing high school in Queens.",
            entities = emptyList()
        )
        assertTrue(topics.any { it.contains("Spider-Man", ignoreCase = true) })
        assertFalse(topics.any { it.equals("Spider", ignoreCase = true) })
    }

    @Test
    fun `drops shouted 4+ letter hype words and standalone demonyms from related topics`() {
        val topics = OndwavePageLensEngine.extractRelatedTopics(
            title = "MAJOR BREAKING: Club A targets English midfielder Declan Rice",
            bodyText = "LIVE report says Arsenal rejected inquiries for Declan Rice.",
            entities = emptyList()
        )
        assertFalse(topics.any { it.equals("MAJOR", ignoreCase = true) })
        assertFalse(topics.any { it.equals("English", ignoreCase = true) })
        assertTrue(topics.any { it.contains("Declan Rice", ignoreCase = true) })
    }

    @Test
    fun `drops generic editorial nouns and bare month names from related topics`() {
        val topics = OndwavePageLensEngine.extractRelatedTopics(
            title = "Reporter Name (@ReporterHandle) on X",
            bodyText = "Sources confirm Striker Alpha suffered an Injury. Chances of a January exit are over.",
            entities = emptyList(),
            pageUrl = "https://x.com/ReporterHandle/status/777"
        )
        assertFalse(topics.any { it.equals("Sources", ignoreCase = true) })
        assertFalse(topics.any { it.equals("Injury", ignoreCase = true) })
        assertFalse(topics.any { it.equals("January", ignoreCase = true) })
        assertFalse(topics.any { it.contains("Reporter Name", ignoreCase = true) })
        assertTrue(topics.any { it.contains("Striker Alpha", ignoreCase = true) })
    }

    @Test
    fun `suppresses decorative country flags on non-geo queries and strips copyright boilerplate topics`() {
        assertTrue(
            FokkSearchAggregator.isLowValueGeoOrFlagVisual(
                title = "India",
                caption = "Country in South Asia",
                imageUrl = "https://upload.wikimedia.org/wikipedia/en/thumb/4/41/Flag_of_India.svg/960px-Flag_of_India.svg.png",
                contextQuery = "Is Starlink accepted in India"
            )
        )
        assertFalse(
            FokkSearchAggregator.isLowValueGeoOrFlagVisual(
                title = "India",
                caption = "Country in South Asia",
                imageUrl = "https://upload.wikimedia.org/wikipedia/en/thumb/4/41/Flag_of_India.svg/960px-Flag_of_India.svg.png",
                contextQuery = "India"
            )
        )
        assertFalse(
            FokkSearchAggregator.isLowValueGeoOrFlagVisual(
                title = "France",
                caption = "Country in Western Europe",
                imageUrl = "https://upload.wikimedia.org/wikipedia/en/thumb/c/c3/Flag_of_France.svg/960px-Flag_of_France.svg.png",
                contextQuery = "Best travel itinerary and map of France"
            )
        )
        val topics = OndwavePageLensEngine.extractRelatedTopics(
            title = "Maximum Effort Highway Clip",
            bodyText = "Uploader claims Fair Use material for Educational commentary and basic Copyright Disclaimer.",
            entities = listOf("Fair", "Educational", "Copyright", "Maximum Effort")
        )
        assertFalse(topics.any { it.equals("Fair", ignoreCase = true) })
        assertFalse(topics.any { it.equals("Educational", ignoreCase = true) })
        assertFalse(topics.any { it.equals("Copyright", ignoreCase = true) })
        assertTrue("Expected Maximum Effort in $topics", topics.any { it.equals("Maximum Effort", ignoreCase = true) })
    }
}

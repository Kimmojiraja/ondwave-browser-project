package com.adshield.app.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OndwaveMediaSpotlightEngineTest {

    @Test
    fun `extractRatingsFromSnippets parses explicit movie ratings without inventing values`() {
        val sources = listOf(
            CorroboratedSource(
                title = "Example Film Review",
                url = "https://www.imdb.com/title/tt1234567/",
                domain = "imdb.com",
                snippet = "Rated IMDb 8.7/10 by viewers and holds 92% on Rotten Tomatoes with a Metascore 84.",
                sourceType = "WEB"
            )
        )
        val badges = OndwaveMediaSpotlightEngine.extractRatingsFromSnippets(sources, pageContext = "", isMusic = false)
        assertEquals("8.7/10", badges.firstOrNull { it.orgLabel == "IMDb" }?.valueText)
        assertEquals("92%", badges.firstOrNull { it.orgLabel == "RT" }?.valueText)
        assertEquals("84/100", badges.firstOrNull { it.orgLabel == "Metacritic" }?.valueText)

        val empty = OndwaveMediaSpotlightEngine.extractRatingsFromSnippets(emptyList(), pageContext = "A great film with amazing acting.", isMusic = false)
        assertTrue(empty.isEmpty())
    }

    @Test
    fun `extractRatingsFromSnippets detects Billboard peak for music`() {
        val badges = OndwaveMediaSpotlightEngine.extractRatingsFromSnippets(
            sources = emptyList(),
            pageContext = "The single topped the Billboard Hot 100 in August 2021.",
            isMusic = true
        )
        assertEquals("#1", badges.firstOrNull { it.orgLabel == "Billboard" }?.valueText)
    }

    @Test
    fun `mapNetworkToDomain resolves major streaming platforms and ignores unknowns`() {
        assertEquals("netflix.com", OndwaveMediaSpotlightEngine.mapNetworkToDomain("Netflix"))
        assertEquals("max.com", OndwaveMediaSpotlightEngine.mapNetworkToDomain("HBO"))
        assertEquals("primevideo.com", OndwaveMediaSpotlightEngine.mapNetworkToDomain("Prime Video"))
        assertNull(OndwaveMediaSpotlightEngine.mapNetworkToDomain("Local Unknown Channel XYZ"))
    }

    @Test
    fun `formatCompactCount formats thousands and millions cleanly`() {
        assertEquals("840", OndwaveMediaSpotlightEngine.formatCompactCount(840))
        assertEquals("1.2k", OndwaveMediaSpotlightEngine.formatCompactCount(1240))
        assertEquals("12k", OndwaveMediaSpotlightEngine.formatCompactCount(12400))
        assertEquals("2M", OndwaveMediaSpotlightEngine.formatCompactCount(2_000_000))
        assertEquals("2.4M", OndwaveMediaSpotlightEngine.formatCompactCount(2_410_000))
    }

    @Test
    fun `classifySpotlightKind routes categories without hijacking news articles`() {
        assertEquals(
            OndwaveMediaSpotlightEngine.SpotlightKind.PODCAST,
            OndwaveMediaSpotlightEngine.classifySpotlightKind(
                url = "https://podcasts.apple.com/us/podcast/example-show/id12345",
                title = "Example Show",
                pageKind = OndwavePageLensEngine.PageKind.GENERAL_WEB,
                isLikelyMusicVideo = false,
                isMovieOrShow = false,
                mediaSearchHint = ""
            )
        )
        assertEquals(
            OndwaveMediaSpotlightEngine.SpotlightKind.GAME,
            OndwaveMediaSpotlightEngine.classifySpotlightKind(
                url = "https://store.steampowered.com/app/99999/Sample_Game/",
                title = "Save 50% on Sample Game on Steam",
                pageKind = OndwavePageLensEngine.PageKind.GENERAL_WEB,
                isLikelyMusicVideo = false,
                isMovieOrShow = false,
                mediaSearchHint = ""
            )
        )
        assertEquals(
            OndwaveMediaSpotlightEngine.SpotlightKind.APP,
            OndwaveMediaSpotlightEngine.classifySpotlightKind(
                url = "https://play.google.com/store/apps/details?id=com.example.app",
                title = "Example Reader - Apps on Google Play",
                pageKind = OndwavePageLensEngine.PageKind.GENERAL_WEB,
                isLikelyMusicVideo = false,
                isMovieOrShow = false,
                mediaSearchHint = ""
            )
        )
        assertEquals(
            OndwaveMediaSpotlightEngine.SpotlightKind.NONE,
            OndwaveMediaSpotlightEngine.classifySpotlightKind(
                url = "https://www.reuters.com/world/politics-author-of-bill-speaks-2026/",
                title = "Author of trade bill speaks in parliament",
                pageKind = OndwavePageLensEngine.PageKind.NEWS_ARTICLE,
                isLikelyMusicVideo = false,
                isMovieOrShow = false,
                mediaSearchHint = ""
            )
        )
    }

    @Test
    fun `cleanStoreQuery strips store suffixes universally`() {
        assertEquals("Sample Game", OndwaveMediaSpotlightEngine.cleanStoreQuery("Save 40% on Sample Game on Steam"))
        assertEquals("Note App", OndwaveMediaSpotlightEngine.cleanStoreQuery("Note App - Apps on Google Play"))
        assertEquals("Tech Weekly", OndwaveMediaSpotlightEngine.cleanStoreQuery("Tech Weekly - Apple Podcasts"))
    }

    @Test
    fun `parseItunesPodcastJson extracts host episodes and rss platform`() {
        val json = """
            {"results":[{
              "collectionName":"Sample Tech Podcast",
              "artistName":"Jane Host",
              "artworkUrl600":"https://example.com/art600.jpg",
              "trackCount":142,
              "primaryGenreName":"Technology",
              "collectionViewUrl":"https://podcasts.apple.com/us/podcast/sample/id1",
              "feedUrl":"https://example.com/feed.xml"
            }]}
        """.trimIndent()
        val spot = OndwaveMediaSpotlightEngine.parseItunesPodcastJson(json, "Sample Tech Podcast")!!
        assertEquals("Sample Tech Podcast", spot.title)
        assertEquals(OndwaveMediaSpotlightEngine.VisualStyle.SQUARE, spot.visualStyle)
        assertEquals("Jane Host · 142 ep · Technology", spot.subtitle)
        assertEquals(3, spot.platforms.size)
        assertTrue(spot.platforms.any { it.name == "RSS" })
    }

    @Test
    fun `parseItunesAppJson parses app icon rating and store links`() {
        val json = """
            {"results":[{
              "trackName":"Sample Notes",
              "sellerName":"Example Studio",
              "artworkUrl512":"https://example.com/icon512.png",
              "averageUserRating":4.76,
              "userRatingCount":18400,
              "primaryGenreName":"Productivity",
              "formattedPrice":"Free",
              "trackViewUrl":"https://apps.apple.com/app/sample-notes/id99"
            }]}
        """.trimIndent()
        val spot = OndwaveMediaSpotlightEngine.parseItunesAppJson(json, "Sample Notes")!!
        assertEquals(OndwaveMediaSpotlightEngine.VisualStyle.APP_ICON, spot.visualStyle)
        assertEquals("Example Studio · Productivity · Free", spot.subtitle)
        assertEquals("4.8/5 (18k)", spot.ratings.firstOrNull()?.valueText)
        assertEquals("Play Store", spot.platforms.last().name)
    }

    @Test
    fun `parseSteamSearchId and parseSteamAppDetailsJson produce wide game spotlight`() {
        val searchJson = """{"items":[{"id":4242,"name":"Sample Quest"},{"id":9999,"name":"Sample Quest Soundtrack"}]}"""
        assertEquals(4242, OndwaveMediaSpotlightEngine.parseSteamSearchId(searchJson, "Sample Quest"))

        val detailsJson = """
            {"4242":{"success":true,"data":{
              "name":"Sample Quest",
              "header_image":"https://example.com/header.jpg",
              "developers":["Indie Lab"],
              "genres":[{"description":"Action"}],
              "metacritic":{"score":89,"url":"https://www.metacritic.com/game/sample-quest/"},
              "recommendations":{"total":24500},
              "is_free":false,
              "price_overview":{"final_formatted":"$29.99"},
              "release_date":{"date":"12 Mar, 2024"}
            }}}
        """.trimIndent()
        val spot = OndwaveMediaSpotlightEngine.parseSteamAppDetailsJson(detailsJson, 4242)!!
        assertEquals(OndwaveMediaSpotlightEngine.VisualStyle.WIDE_BANNER, spot.visualStyle)
        assertEquals("Indie Lab · 2024 · Action · $29.99", spot.subtitle)
        assertEquals("89/100", spot.ratings.firstOrNull { it.orgLabel == "Metacritic" }?.valueText)
        assertEquals("24k rec.", spot.ratings.firstOrNull { it.orgLabel == "Steam" }?.valueText)
        assertEquals(2, spot.platforms.size)
    }

    @Test
    fun `rejects non-spotlight articles using ambiguous words like novel, app, or video game`() {
        assertEquals(
            OndwaveMediaSpotlightEngine.SpotlightKind.NONE,
            OndwaveMediaSpotlightEngine.classifySpotlightKind(
                url = "https://www.reuters.com/science/novel-battery-chemistry-2026/",
                title = "Scientists test a novel approach to solid-state battery chemistry",
                pageKind = OndwavePageLensEngine.PageKind.NEWS_ARTICLE,
                isLikelyMusicVideo = false,
                isMovieOrShow = false,
                mediaSearchHint = ""
            )
        )
        assertEquals(
            OndwaveMediaSpotlightEngine.SpotlightKind.NONE,
            OndwaveMediaSpotlightEngine.classifySpotlightKind(
                url = "https://example.org/blog/android-app-security",
                title = "Why Android app permission bugs matter in 2026",
                pageKind = OndwavePageLensEngine.PageKind.GENERAL_WEB,
                isLikelyMusicVideo = false,
                isMovieOrShow = false,
                mediaSearchHint = ""
            )
        )
        assertNull(
            OndwaveMediaSpotlightEngine.parseItunesAppJson(
                """{"results":[{"trackName":"Completely Unrelated Utility"}]}""",
                "Very Specific App Name"
            )
        )
    }
}

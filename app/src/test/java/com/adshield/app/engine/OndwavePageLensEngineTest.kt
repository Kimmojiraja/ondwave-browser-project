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
}

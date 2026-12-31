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
}

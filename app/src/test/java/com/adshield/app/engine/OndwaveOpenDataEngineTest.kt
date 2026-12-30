package com.adshield.app.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OndwaveOpenDataEngineTest {

    @Test
    fun `parses SponsorBlock segments and extracts YouTube ID`() {
        assertEquals(
            "dQw4w9WgXcQ",
            OndwaveOpenDataEngine.extractYouTubeVideoId("https://m.youtube.com/watch?v=dQw4w9WgXcQ&t=12s")
        )
        assertEquals(
            "abc123DEF45",
            OndwaveOpenDataEngine.extractYouTubeVideoId("https://youtu.be/abc123DEF45")
        )
        val raw = """
            [
              {"category":"sponsor","segment":[72.2,118.9]},
              {"category":"intro","segment":[0,12]}
            ]
        """.trimIndent()
        val parsed = OndwaveOpenDataEngine.parseSponsorBlockJson(raw)
        assertEquals(2, parsed.size)
        assertEquals("Intro", parsed[0].label)
        assertEquals("0:00–0:12", parsed[0].rangeLabel)
        assertEquals("Sponsor", parsed[1].label)
        assertEquals("1:12–1:58", parsed[1].rangeLabel)
    }

    @Test
    fun `parses Open Library, OpenAlex, MusicBrainz, and Wikidata JSON`() {
        val books = OndwaveOpenDataEngine.parseOpenLibraryJson(
            """{"docs":[{"title":"Dune","author_name":["Frank Herbert"],"first_publish_year":1965,"number_of_pages_median":688,"ratings_average":4.4,"cover_i":12345,"key":"/works/OL893415W"}]}"""
        )
        assertEquals(1, books.size)
        assertEquals("Dune", books[0].title)
        assertEquals("Frank Herbert", books[0].author)
        assertEquals("4.4", books[0].rating)
        assertEquals("https://covers.openlibrary.org/b/id/12345-M.jpg", books[0].coverUrl)

        val paper = OndwaveOpenDataEngine.parseOpenAlexJson(
            """{"display_name":"Attention Is All You Need","cited_by_count":120000,"publication_year":2017,"primary_location":{"source":{"display_name":"NeurIPS"}},"best_oa_location":{"pdf_url":"https://arxiv.org/pdf/1706.03762"}}"""
        )
        assertNotNull(paper)
        assertEquals(120000, paper!!.citedByCount)
        assertEquals("NeurIPS", paper.venue)
        assertEquals("https://arxiv.org/pdf/1706.03762", paper.openAccessPdfUrl)

        val rec = OndwaveOpenDataEngine.parseMusicBrainzJson(
            """{"recordings":[{"id":"mb-123","title":"One Kiss","artist-credit":[{"name":"Calvin Harris"}],"releases":[{"title":"Funk Wav","date":"2018-04-06"}]}]}"""
        )
        assertNotNull(rec)
        assertEquals("2018", rec!!.releaseYear)
        assertEquals("Calvin Harris", rec.artist)

        val fact = OndwaveOpenDataEngine.parseWikidataJson(
            """{"search":[{"id":"Q2277","label":"Roman Empire","description":"period of post-Republican ancient Rome","concepturi":"https://www.wikidata.org/wiki/Q2277"}]}"""
        )
        assertNotNull(fact)
        assertEquals("Roman Empire", fact!!.label)
        assertTrue(fact.description.contains("ancient Rome"))
    }

    @Test
    fun `detects satire parody and primary wire domains accurately`() {
        assertTrue(OndwaveOpenDataEngine.isSatireOrParodyHost("www.theonion.com"))
        assertTrue(OndwaveOpenDataEngine.isSatireOrParodyHost("https://babylonbee.com/news/test"))
        assertFalse(OndwaveOpenDataEngine.isSatireOrParodyHost("reuters.com"))
        assertTrue(OndwaveOpenDataEngine.isPrimaryWireHost("https://apnews.com/article/x"))
        assertTrue(OndwaveOpenDataEngine.isPrimaryWireHost("https://arxiv.org/abs/1706.03762"))
    }

    @Test
    fun `computes Myers diff word level changes on revised text`() {
        val report = OndwaveIntelligenceSuite.computeStructuredDiff(
            oldTitle = "Match Preview",
            newTitle = "Match Report",
            oldText = "The release date is scheduled for March 2026 across all major regions worldwide.",
            newText = "The release date is scheduled for June 2026 across all major regions worldwide."
        )
        assertNotNull(report)
        assertTrue(report!!.headlineChanged)
        assertTrue(report.wordChanges.any { it.contains("March") && it.contains("June") })
    }
}

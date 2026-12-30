package com.adshield.app.engine

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OndwaveSchemaLensEngineTest {

    @Test
    fun `parses product, recipe, and GitHub structured metadata`() {
        assertEquals("1h 42m", OndwaveSchemaLensEngine.formatIsoDuration("PT1H42M"))
        assertEquals("25m", OndwaveSchemaLensEngine.formatIsoDuration("PT25M"))

        val prodObj = JSONObject().apply {
            put("type", "Product")
            put("price", "799")
            put("currency", "USD")
            put("availability", "In Stock")
            put("ratingValue", "4.7")
            put("reviewCount", "1240")
            put("brand", "Acme")
        }
        val prodMeta = OndwaveSchemaLensEngine.parseStructuredMeta(prodObj, "https://shop.example.com/item")
        assertNotNull(prodMeta.product)
        assertEquals("799", prodMeta.product?.price)
        assertEquals("Track price", OndwaveSchemaLensEngine.pickContextualAction("https://shop.example.com/item", OndwavePageLensEngine.PageKind.GENERAL_WEB, prodMeta)?.label)

        val recipeObj = JSONObject().apply {
            put("type", "Recipe")
            put("prepTime", "PT15M")
            put("cookTime", "PT30M")
            put("recipeYield", "4 servings")
            put("ingredients", JSONArray(listOf("2 cups flour", "1 tsp salt")))
        }
        val recipeMeta = OndwaveSchemaLensEngine.parseStructuredMeta(recipeObj, "https://cook.example.com/bread")
        assertNotNull(recipeMeta.recipe)
        assertEquals("15m", recipeMeta.recipe?.prepTime)
        assertEquals(2, recipeMeta.recipe?.ingredients?.size)

        val gh = OndwaveSchemaLensEngine.extractGitHubRepo("https://github.com/square/okhttp")
        assertEquals("square" to "okhttp", gh)
    }

    @Test
    fun `classifies coverage balance and builds chronological timeline`() {
        val sources = listOf(
            CorroboratedSource("Wire report", "https://reuters.com/world/a", "reuters.com", "", timestamp = "2026-12-30"),
            CorroboratedSource("Column", "https://theatlantic.com/opinion/b", "theatlantic.com", "", timestamp = "2026-12-28"),
            CorroboratedSource("Thread", "https://reddit.com/r/news/c", "reddit.com", "", timestamp = "2 hours ago"),
            CorroboratedSource("Story", "https://cnn.com/world/d", "cnn.com", "", timestamp = "2026-12-29")
        )
        val bal = OndwaveSchemaLensEngine.classifyCoverageBalance(sources, "example.com")
        assertEquals(1, bal.primaryWire)
        assertEquals(1, bal.opinion)
        assertEquals(1, bal.social)
        assertEquals(1, bal.news)

        val timeline = OndwaveSchemaLensEngine.buildStoryTimeline(sources, "example.com")
        assertTrue(timeline.isNotEmpty())
        assertEquals("2 hours ago", timeline.first().dateLabel)
    }

    @Test
    fun `finds related previous read from local history`() {
        val history = listOf(
            Triple("https://a.com/1", "NASA restores cooling loops on space station", 1000L),
            Triple("https://b.com/2", "Best sourdough bread recipes for beginners", 2000L)
        )
        val hit = OndwaveSchemaLensEngine.findPreviousRelatedRead(
            currentUrl = "https://c.com/3",
            currentTitle = "Space station cooling loop repair update",
            historyEntries = history
        )
        assertNotNull(hit)
        assertEquals("https://a.com/1", hit?.first)
    }
}

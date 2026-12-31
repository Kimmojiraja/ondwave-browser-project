package com.adshield.app.engine

import org.json.JSONObject
import java.util.Locale

/**
 * Pure JVM zero-token intelligence layer powering:
 *  1. Structured Schema.org / JSON-LD lenses (Product, Movie/TV, Recipe, Event, GitHub)
 *  2. Verify Coverage Balance breakdown (Primary / Wire · News · Opinion · Social)
 *  3. Story Timeline ("How this unfolded") from corroborated source timestamps
 *  4. One-tap contextual Epoch actions (Track price / Watch updates / Save digest)
 *  5. Local cross-tab "Read before" topic matching
 */
object OndwaveSchemaLensEngine {

    data class ProductMeta(
        val price: String,
        val currency: String,
        val availability: String,
        val rating: String,
        val reviewCount: String,
        val brand: String
    )

    data class MediaMeta(
        val rating: String,
        val runtime: String,
        val releaseDate: String,
        val director: String,
        val genre: String,
        val cast: List<String>
    )

    data class RecipeMeta(
        val prepTime: String,
        val cookTime: String,
        val servings: String,
        val ingredients: List<String>
    )

    data class EventMeta(
        val startDate: String,
        val venue: String
    )

    data class StructuredPageMeta(
        val schemaType: String,
        val author: String,
        val publishedDate: String,
        val product: ProductMeta?,
        val media: MediaMeta?,
        val recipe: RecipeMeta?,
        val event: EventMeta?,
        val githubRepo: Pair<String, String>?
    )

    data class CoverageBalance(
        val primaryWire: Int,
        val news: Int,
        val opinion: Int,
        val social: Int
    ) {
        val total: Int get() = primaryWire + news + opinion + social
    }

    data class TimelineEvent(
        val dateLabel: String,
        val publisher: String,
        val title: String,
        val url: String
    )

    data class ContextualAction(
        val label: String,
        val actionType: String, // WATCH_PRICE, WATCH_UPDATES, SAVE_DIGEST
        val confirmMessage: String
    )

    private val WIRE_PRIMARY_HOSTS = setOf(
        "reuters.com", "apnews.com", "afp.com", "bbc.com", "bbc.co.uk",
        "npr.org", "pbs.org", "who.int", "nasa.gov", "arxiv.org",
        "nature.com", "science.org", "github.com", "wikipedia.org"
    )

    private val OPINION_HOSTS = setOf(
        "medium.com", "substack.com", "theatlantic.com", "vox.com", "salon.com",
        "slate.com", "opinion", "blog", "huffpost.com", "nationalreview.com",
        "jacobin.com", "theconversation.com"
    )

    private val SOCIAL_HOSTS = setOf(
        "x.com", "twitter.com", "reddit.com", "youtube.com", "youtu.be",
        "instagram.com", "tiktok.com", "threads.net", "threads.com",
        "facebook.com", "fb.com", "bsky.app", "linkedin.com"
    )

    private val MEMORY_STOP_WORDS = setOf(
        "the", "and", "for", "that", "this", "with", "from", "have", "has", "was",
        "were", "are", "but", "not", "you", "your", "they", "their", "about", "into",
        "over", "after", "before", "when", "where", "which", "while", "what", "will",
        "would", "could", "should", "been", "being", "also", "more", "most", "some",
        "than", "then", "them", "only", "video", "official", "news", "live", "today",
        "latest", "watch", "review", "update", "report", "page", "article", "summary"
    )

    private val GITHUB_REPO_RX = Regex(
        """^https?://(?:www\.)?github\.com/([A-Za-z0-9_.-]+)/([A-Za-z0-9_.-]+)(?:/|$|\?)""",
        RegexOption.IGNORE_CASE
    )

    private val GITHUB_RESERVED = setOf(
        "features", "explore", "topics", "collections", "trending", "pricing",
        "marketplace", "sponsors", "login", "join", "settings", "notifications",
        "pulls", "issues", "orgs", "about", "security", "enterprise"
    )

    fun formatIsoDuration(raw: String): String {
        val clean = raw.trim().uppercase(Locale.ROOT)
        if (!clean.startsWith("PT") && !clean.startsWith("P")) return raw.trim()
        val m = Regex("""^P(?:(\d+)D)?T?(?:(\d+)H)?(?:(\d+)M)?(?:(\d+)S)?$""").find(clean) ?: return raw.trim()
        val d = m.groupValues[1].toIntOrNull() ?: 0
        val h = m.groupValues[2].toIntOrNull() ?: 0
        val min = m.groupValues[3].toIntOrNull() ?: 0
        val sec = m.groupValues[4].toIntOrNull() ?: 0
        return buildList {
            if (d > 0) add("${d}d")
            if (h > 0) add("${h}h")
            if (min > 0) add("${min}m")
            if (d == 0 && h == 0 && sec > 0) add("${sec}s")
        }.joinToString(" ").ifBlank { raw.trim() }
    }

    fun extractGitHubRepo(url: String): Pair<String, String>? {
        val m = GITHUB_REPO_RX.find(url.trim()) ?: return null
        val owner = m.groupValues[1]
        val repo = m.groupValues[2].removeSuffix(".git")
        if (owner.lowercase(Locale.ROOT) in GITHUB_RESERVED || repo.isBlank()) return null
        return owner to repo
    }

    fun parseStructuredMeta(schemaJson: JSONObject?, pageUrl: String): StructuredPageMeta {
        val gh = extractGitHubRepo(pageUrl)
        if (schemaJson == null) {
            return StructuredPageMeta("", "", "", null, null, null, null, gh)
        }
        val type = schemaJson.optString("type").trim()
        val tLow = type.lowercase(Locale.ROOT)
        val author = schemaJson.optString("author").trim()
        val published = schemaJson.optString("publishedDate").trim().take(24)

        val price = schemaJson.optString("price").trim()
        val currency = schemaJson.optString("currency").trim()
        val availability = schemaJson.optString("availability").trim()
        val rating = schemaJson.optString("ratingValue").trim()
        val reviews = schemaJson.optString("reviewCount").trim()
        val brand = schemaJson.optString("brand").trim()

        val product = if (price.isNotBlank() || tLow.contains("product")) {
            if (price.isNotBlank() || rating.isNotBlank()) {
                ProductMeta(price, currency, availability, rating, reviews, brand)
            } else null
        } else null

        val castArr = schemaJson.optJSONArray("cast")
        val castList = mutableListOf<String>()
        if (castArr != null) {
            for (i in 0 until castArr.length()) {
                val c = castArr.optString(i).trim()
                if (c.isNotBlank()) castList.add(c)
            }
        }
        val director = schemaJson.optString("director").trim()
        val runtime = formatIsoDuration(schemaJson.optString("duration").trim())
        val genre = schemaJson.optString("genre").trim()
        val media = if (tLow.contains("movie") || tLow.contains("tvseries") || tLow.contains("tvseason") || tLow.contains("tvepisode") || castList.isNotEmpty() || director.isNotBlank()) {
            MediaMeta(rating, runtime, published.take(10), director, genre, castList.take(6))
        } else null

        val ingArr = schemaJson.optJSONArray("ingredients")
        val ingredients = mutableListOf<String>()
        if (ingArr != null) {
            for (i in 0 until ingArr.length()) {
                val ing = ingArr.optString(i).trim()
                if (ing.isNotBlank()) ingredients.add(ing)
            }
        }
        val recipe = if (tLow.contains("recipe") || ingredients.isNotEmpty()) {
            RecipeMeta(
                prepTime = formatIsoDuration(schemaJson.optString("prepTime").trim()),
                cookTime = formatIsoDuration(schemaJson.optString("cookTime").trim()),
                servings = schemaJson.optString("recipeYield").trim(),
                ingredients = ingredients.take(10)
            )
        } else null

        val evStart = schemaJson.optString("eventStart").trim()
        val evVenue = schemaJson.optString("eventVenue").trim()
        val event = if (tLow.contains("event") || evStart.isNotBlank()) {
            EventMeta(evStart.take(16), evVenue)
        } else null

        return StructuredPageMeta(type, author, published, product, media, recipe, event, gh)
    }

    private fun normHost(raw: String): String =
        raw.trim().lowercase(Locale.ROOT)
            .removePrefix("http://").removePrefix("https://")
            .substringBefore('/').substringBefore('?')
            .removePrefix("www.").removePrefix("m.")

    fun classifyCoverageBalance(sources: List<CorroboratedSource>, ownHost: String): CoverageBalance {
        val own = normHost(ownHost)
        val external = sources.filter {
            val h = normHost(it.domain.ifBlank { it.url })
            h.isNotBlank() && h != own
        }.distinctBy { normHost(it.domain.ifBlank { it.url }) }

        var primary = 0
        var news = 0
        var opinion = 0
        var social = 0
        for (src in external) {
            val h = normHost(src.domain.ifBlank { src.url })
            val lowUrl = src.url.lowercase(Locale.ROOT)
            when {
                SOCIAL_HOSTS.any { h == it || h.endsWith(".$it") } -> social++
                WIRE_PRIMARY_HOSTS.any { h == it || h.endsWith(".$it") } ||
                    h.endsWith(".gov") || h.endsWith(".edu") || h.endsWith(".int") -> primary++
                OPINION_HOSTS.any { h.contains(it) } ||
                    lowUrl.contains("/opinion/") || lowUrl.contains("/blog/") || lowUrl.contains("/editorial/") -> opinion++
                else -> news++
            }
        }
        return CoverageBalance(primary, news, opinion, social)
    }

    fun buildStoryTimeline(sources: List<CorroboratedSource>, ownHost: String, max: Int = 5): List<TimelineEvent> {
        val own = normHost(ownHost)
        val skipHosts = setOf("t.co", "bit.ly", "tinyurl.com", "giphy.com", "tenor.com")
        val ownNorm = if (own == "twitter.com") "x.com" else own
        val candidates = sources.filter {
            val h = normHost(it.domain.ifBlank { it.url }).let { d -> if (d == "twitter.com") "x.com" else d }
            h.isNotBlank() && h != ownNorm && h !in skipHosts && it.timestamp.isNotBlank()
        }.distinctBy { normHost(it.domain.ifBlank { it.url }) }

        fun sortKey(ts: String): Long {
            val low = ts.lowercase(Locale.ROOT).trim()
            val relMatch = Regex("""(\d+)\s*(m|min|h|hr|hour|d|day|w|week)""").find(low)
            if (relMatch != null) {
                val n = relMatch.groupValues[1].toLongOrNull() ?: 1L
                val mult = when {
                    relMatch.groupValues[2].startsWith("m") -> 1L
                    relMatch.groupValues[2].startsWith("h") -> 60L
                    relMatch.groupValues[2].startsWith("d") -> 1440L
                    else -> 10080L
                }
                return 9_999_999_999L - (n * mult)
            }
            val isoMatch = Regex("""(\d{4})-(\d{2})-(\d{2})""").find(low)
            if (isoMatch != null) {
                return (isoMatch.groupValues[1] + isoMatch.groupValues[2] + isoMatch.groupValues[3]).toLongOrNull() ?: 0L
            }
            val yrMatch = Regex("""\b((?:19|20)\d{2})\b""").find(low)
            return (yrMatch?.groupValues?.get(1)?.toLongOrNull() ?: 0L) * 10000L
        }

        return candidates
            .sortedByDescending { sortKey(it.timestamp) }
            .take(max)
            .map { src ->
                val rfcDate = Regex("""(?:Mon|Tue|Wed|Thu|Fri|Sat|Sun),?\s+(\d{1,2}\s+[A-Za-z]{3}\s+\d{4})""").find(src.timestamp)?.groupValues?.get(1)
                val cleanTs = (rfcDate ?: src.timestamp.replace(Regex("""T.*$"""), "").replace(Regex("""\s+\d{1,2}:\d{2}(?::\d{2})?.*$"""), "")).trim().take(16)
                TimelineEvent(
                    dateLabel = cleanTs,
                    publisher = FokkSearchAggregator.cleanPublisherName(normHost(src.domain.ifBlank { src.url })),
                    title = src.title.trim(),
                    url = src.url
                )
            }
    }

    fun pickContextualAction(
        url: String,
        kind: OndwavePageLensEngine.PageKind,
        meta: StructuredPageMeta
    ): ContextualAction? {
        if (!url.startsWith("http://") && !url.startsWith("https://")) return null
        return when {
            meta.product != null -> ContextualAction("Track price", "WATCH_PRICE", "Price watch added in Epoch")
            meta.event != null || kind == OndwavePageLensEngine.PageKind.NEWS_ARTICLE || kind == OndwavePageLensEngine.PageKind.X_POST ->
                ContextualAction("Watch updates", "WATCH_UPDATES", "Update radar added in Epoch")
            meta.recipe != null || meta.githubRepo != null || kind == OndwavePageLensEngine.PageKind.GENERAL_WEB ->
                ContextualAction("Save digest", "SAVE_DIGEST", "Saved offline in Epoch")
            else -> null
        }
    }

    fun findPreviousRelatedRead(
        currentUrl: String,
        currentTitle: String,
        historyEntries: List<Triple<String, String, Long>> // (url, title, timestampMs)
    ): Triple<String, String, Long>? {
        val curClean = currentUrl.substringBefore('#').trim().lowercase(Locale.ROOT)
        val curTokens = currentTitle.lowercase(Locale.ROOT)
            .split(Regex("""[^a-z0-9]+"""))
            .filter { it.length >= 4 && it !in MEMORY_STOP_WORDS }
            .toSet()
        if (curTokens.size < 2) return null

        var best: Triple<String, String, Long>? = null
        var bestScore = 1
        for (entry in historyEntries) {
            val hUrl = entry.first.substringBefore('#').trim().lowercase(Locale.ROOT)
            if (hUrl.isBlank() || hUrl == curClean) continue
            val hTokens = entry.second.lowercase(Locale.ROOT)
                .split(Regex("""[^a-z0-9]+"""))
                .filter { it.length >= 4 && it !in MEMORY_STOP_WORDS }
                .toSet()
            val overlap = curTokens.intersect(hTokens).size
            if (overlap > bestScore) {
                bestScore = overlap
                best = entry
            }
        }
        return best
    }
}

package com.adshield.app.engine

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import java.util.Locale

/**
 * 100% keyless, free, universal media spotlight engine for Oryn AI.
 *
 * Powers sleek horizontal **left-banner · right-ratings + platform links** strips for:
 *  - Movies & Series (IMDb suggestion + TVMaze live rating/network + verified snippet scores + JustWatch link)
 *  - Songs / Music (Apple Music live Top-100 chart RSS + iTunes Search + Deezer rank + verified Billboard mentions)
 *  - Books (Open Library ratings, pages, year, cover & links via OndwaveOpenDataEngine)
 *
 * Zero API keys required, zero daily quota risk, zero fabricated ratings — a badge is shown ONLY
 * when backed by an actual live API field or an explicit figure in corroborated source snippets.
 */
object OndwaveMediaSpotlightEngine {

    data class RatingBadge(
        val orgLabel: String,
        val valueText: String,
        val logoDomain: String,
        val linkUrl: String = ""
    )

    data class PlatformBadge(
        val name: String,
        val logoDomain: String,
        val url: String
    )

    data class MediaSpotlight(
        val title: String,
        val subtitle: String,
        val posterUrl: String,
        val isSquareArt: Boolean,
        val previewUrl: String = "",
        val primaryUrl: String = "",
        val ratings: List<RatingBadge> = emptyList(),
        val platforms: List<PlatformBadge> = emptyList()
    )

    @Volatile
    private var appleChartCache: Pair<String, Pair<Long, Map<String, Int>>>? = null
    private const val CHART_TTL_MS = 30 * 60 * 1000L

    private fun enc(s: String): String = runCatching { URLEncoder.encode(s, "UTF-8") }.getOrDefault(s)

    private fun normTitle(s: String): String =
        s.lowercase(Locale.ROOT)
            .replace(Regex("""\s*[\(\[][^\)\]]*[\)\]]"""), " ")
            .replace(Regex("""[^a-z0-9]+"""), " ")
            .trim()

    private fun justWatchCountrySlug(): String {
        val cc = Locale.getDefault().country.lowercase(Locale.ROOT)
        return when (cc) {
            "in", "us", "uk", "gb", "ca", "au", "de", "fr", "es", "it", "jp", "br", "mx" ->
                if (cc == "gb") "uk" else cc
            else -> "us"
        }
    }

    private fun appleStoreCountry(): String {
        val cc = Locale.getDefault().country.lowercase(Locale.ROOT)
        return if (cc.length == 2 && cc.all { it in 'a'..'z' }) cc else "us"
    }

    fun mapNetworkToDomain(networkName: String): String? {
        val n = networkName.lowercase(Locale.ROOT).trim()
        return when {
            n.contains("netflix") -> "netflix.com"
            n.contains("prime video") || n.contains("amazon") -> "primevideo.com"
            n.contains("apple tv") -> "tv.apple.com"
            n.contains("disney") -> "disneyplus.com"
            n.contains("hotstar") -> "hotstar.com"
            n.contains("hbo") || n == "max" -> "max.com"
            n.contains("hulu") -> "hulu.com"
            n.contains("amc") -> "amc.com"
            n.contains("bbc") -> "bbc.co.uk"
            n.contains("peacock") -> "peacocktv.com"
            n.contains("paramount") -> "paramountplus.com"
            n.contains("crunchyroll") -> "crunchyroll.com"
            n.contains("fx") -> "fxnetworks.com"
            n.contains("showtime") -> "sho.com"
            n.contains("starz") -> "starz.com"
            n.contains("nbc") -> "nbc.com"
            n.contains("abc") -> "abc.com"
            n.contains("cbs") -> "cbs.com"
            n.contains("fox") -> "fox.com"
            n.contains("itv") -> "itv.com"
            n.contains("sony") -> "sonyliv.com"
            n.contains("zee") -> "zee5.com"
            n.contains("jio") -> "jiocinema.com"
            else -> null
        }
    }

    /**
     * Pure deterministic extractor for explicitly stated official scores inside corroborated
     * source snippets or article context (never fabricates or interpolates a rating).
     */
    fun extractRatingsFromSnippets(
        sources: List<CorroboratedSource>,
        pageContext: String,
        isMusic: Boolean = false
    ): List<RatingBadge> {
        val corpus = buildString {
            append(pageContext.take(4000))
            append('\n')
            sources.take(6).forEach { s ->
                append(s.title).append(' ').append(s.snippet).append('\n')
            }
        }
        val out = LinkedHashMap<String, RatingBadge>()
        fun findUrl(hostPart: String): String =
            sources.firstOrNull { it.domain.lowercase(Locale.ROOT).contains(hostPart) }?.url.orEmpty()

        if (isMusic) {
            // Billboard Hot 100 / Global 200 peak or #1 mention
            val bbTop = Regex("""\b(?:topped|number\s+one|no\.?\s*1|#\s*1)\s+(?:on\s+|the\s+)?billboard\s+(?:hot\s+100|global\s+200|200)\b""", RegexOption.IGNORE_CASE)
                .containsMatchIn(corpus)
            val bbPeak = Regex("""\bpeaked\s+at\s+(?:no\.?\s*|#)(\d{1,3})\b[^.\n]{0,40}\bbillboard\b|\bbillboard\s+(?:hot\s+100|global\s+200|200)[^.\n]{0,35}(?:no\.?\s*|#)(\d{1,3})\b""", RegexOption.IGNORE_CASE)
                .find(corpus)
            val peakNum = bbPeak?.groupValues?.getOrNull(1)?.toIntOrNull()
                ?: bbPeak?.groupValues?.getOrNull(2)?.toIntOrNull()
            when {
                bbTop -> out["bb"] = RatingBadge("Billboard", "#1", "billboard.com", findUrl("billboard.com"))
                peakNum != null && peakNum in 1..200 -> out["bb"] = RatingBadge("Billboard", "Peak #$peakNum", "billboard.com", findUrl("billboard.com"))
            }
            return out.values.toList()
        }

        // IMDb X.X/10
        Regex("""\bimdb\b[^.\n\d]{0,22}(\d(?:\.\d)?)\s*/\s*10\b|\b(\d(?:\.\d)?)\s*/\s*10\s+(?:on\s+)?imdb\b""", RegexOption.IGNORE_CASE)
            .find(corpus)?.let { m ->
                val raw = m.groupValues[1].ifBlank { m.groupValues[2] }.toDoubleOrNull()
                if (raw != null && raw in 1.0..10.0) {
                    out["imdb"] = RatingBadge("IMDb", String.format(Locale.US, "%.1f/10", raw), "imdb.com", findUrl("imdb.com"))
                }
            }

        // Rotten Tomatoes NN%
        Regex("""\b(?:rotten\s+tomatoes|tomatometer)\b[^.\n\d]{0,24}(\d{1,3})\s*%|\b(\d{1,3})\s*%\s+(?:on\s+)?rotten\s+tomatoes\b""", RegexOption.IGNORE_CASE)
            .find(corpus)?.let { m ->
                val pct = m.groupValues[1].ifBlank { m.groupValues[2] }.toIntOrNull()
                if (pct != null && pct in 0..100) {
                    out["rt"] = RatingBadge("RT", "$pct%", "rottentomatoes.com", findUrl("rottentomatoes.com"))
                }
            }

        // Metacritic / Metascore NN/100
        Regex("""\b(?:metacritic|metascore)\b[^.\n\d]{0,22}(\d{1,3})(?:\s*/\s*100)?\b""", RegexOption.IGNORE_CASE)
            .find(corpus)?.let { m ->
                val sc = m.groupValues[1].toIntOrNull()
                if (sc != null && sc in 1..100) {
                    out["mc"] = RatingBadge("Metacritic", "$sc/100", "metacritic.com", findUrl("metacritic.com"))
                }
            }

        return out.values.toList()
    }

    private fun getAppleMusicTopChart(country: String): Map<String, Int> {
        val now = System.currentTimeMillis()
        appleChartCache?.let { (cachedCc, pair) ->
            if (cachedCc == country && now - pair.first < CHART_TTL_MS) return pair.second
        }
        val url = "https://rss.applemarketingtools.com/api/v2/$country/music/most-played/100/songs.json"
        val body = OndwaveOpenDataEngine.fetchText(url) ?: return emptyMap()
        val parsed = runCatching {
            val arr = JSONObject(body).optJSONObject("feed")?.optJSONArray("results") ?: return@runCatching emptyMap()
            buildMap<String, Int> {
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    val name = normTitle(o.optString("name"))
                    if (name.isNotBlank() && !containsKey(name)) {
                        put(name, i + 1)
                    }
                }
            }
        }.getOrDefault(emptyMap())
        if (parsed.isNotEmpty()) appleChartCache = country to (now to parsed)
        return parsed
    }

    private fun formatCompactRank(n: Int): String = when {
        n >= 1_000_000 -> String.format(Locale.US, "%.1fM", n / 1_000_000.0)
        n >= 1_000 -> String.format(Locale.US, "%dk", n / 1_000)
        else -> n.toString()
    }

    suspend fun fetchMovieOrSeriesSpotlight(
        query: String,
        sources: List<CorroboratedSource>,
        pageContext: String
    ): MediaSpotlight? = withContext(Dispatchers.IO) {
        val cleanQ = query.replace(Regex("""\b(?:19|20)\d{2}\b"""), " ").replace(Regex("""\s+"""), " ").trim()
        if (cleanQ.length < 2) return@withContext null
        val qNorm = normTitle(cleanQ)

        coroutineScope {
            val imdbDef = async {
                val fc = cleanQ.lowercase(Locale.ROOT).firstOrNull { it.isLetterOrDigit() } ?: return@async null
                val body = OndwaveOpenDataEngine.fetchText("https://v3.sg.media-imdb.com/suggestion/$fc/${enc(cleanQ)}.json") ?: return@async null
                val arr = runCatching { JSONObject(body).optJSONArray("d") }.getOrNull() ?: return@async null
                var best: JSONObject? = null
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    if (!o.optString("id").startsWith("tt")) continue
                    val nameNorm = normTitle(o.optString("l"))
                    if (nameNorm == qNorm) { best = o; break }
                    if (best == null && (nameNorm.startsWith(qNorm) || qNorm.startsWith(nameNorm))) best = o
                }
                best
            }
            val tvDef = async {
                val body = OndwaveOpenDataEngine.fetchText("https://api.tvmaze.com/search/shows?q=${enc(cleanQ)}") ?: return@async null
                val arr = runCatching { JSONArray(body) }.getOrNull() ?: return@async null
                var best: JSONObject? = null
                for (i in 0 until arr.length()) {
                    val show = arr.optJSONObject(i)?.optJSONObject("show") ?: continue
                    val nameNorm = normTitle(show.optString("name"))
                    if (nameNorm == qNorm) { best = show; break }
                    if (best == null && nameNorm.startsWith(qNorm)) best = show
                }
                best
            }

            val imdb = imdbDef.await()
            val tv = tvDef.await()
            if (imdb == null && tv == null) return@coroutineScope null

            val title = imdb?.optString("l")?.trim()?.takeIf { it.isNotBlank() }
                ?: tv?.optString("name")?.trim().orEmpty()
            if (title.isBlank()) return@coroutineScope null

            val imdbId = imdb?.optString("id").orEmpty()
            val imdbUrl = if (imdbId.startsWith("tt")) "https://www.imdb.com/title/$imdbId/" else ""
            val tvUrl = tv?.optString("url").orEmpty()

            val posterRaw = imdb?.optJSONObject("i")?.optString("imageUrl").orEmpty()
                .replace(Regex("""\._V1_[^.]*\.jpg$""", RegexOption.IGNORE_CASE), "._V1_UX380_.jpg")
                .ifBlank { tv?.optJSONObject("image")?.optString("medium").orEmpty() }
            if (!posterRaw.startsWith("http")) return@coroutineScope null

            val year = imdb?.optInt("y", 0)?.takeIf { it in 1900..2035 }?.toString()
                ?: tv?.optString("premiered")?.take(4).orEmpty()
            val qid = imdb?.optString("qid").orEmpty().lowercase(Locale.ROOT)
            val kind = when {
                tv != null && !qid.contains("movie") -> "Series"
                qid.contains("series") || (qid.contains("tv") && !qid.contains("movie")) -> "Series"
                else -> "Film"
            }
            val runtimeInt = tv?.optInt("averageRuntime", 0)?.takeIf { it > 0 } ?: tv?.optInt("runtime", 0) ?: 0
            val runtimeStr = if (runtimeInt > 0) "${runtimeInt}m" else ""
            val subtitle = listOf(year, kind, runtimeStr).filter { it.isNotBlank() }.joinToString(" · ")

            val ratings = mutableListOf<RatingBadge>()
            val snippetRatings = extractRatingsFromSnippets(sources, pageContext, isMusic = false)
            ratings.addAll(snippetRatings)
            val tvAvg = tv?.optJSONObject("rating")?.optDouble("average", Double.NaN) ?: Double.NaN
            if (!tvAvg.isNaN() && tvAvg > 0.0) {
                ratings.add(RatingBadge("TVMaze", String.format(Locale.US, "%.1f/10", tvAvg), "tvmaze.com", tvUrl))
            }

            val platforms = mutableListOf<PlatformBadge>()
            val netName = tv?.optJSONObject("webChannel")?.optString("name")?.takeIf { it.isNotBlank() }
                ?: tv?.optJSONObject("network")?.optString("name").orEmpty()
            val netSite = tv?.optString("officialSite")?.takeIf { it.startsWith("http") }
                ?: tv?.optJSONObject("webChannel")?.optString("officialSite")?.takeIf { it.startsWith("http") }.orEmpty()
            if (netName.isNotBlank()) {
                val netDom = mapNetworkToDomain(netName) ?: "justwatch.com"
                val netHref = netSite.ifBlank { "https://www.justwatch.com/${justWatchCountrySlug()}/search?q=${enc(title)}" }
                platforms.add(PlatformBadge(netName, netDom, netHref))
            }
            if (imdbUrl.isNotBlank()) {
                platforms.add(PlatformBadge("IMDb", "imdb.com", imdbUrl))
            }
            platforms.add(PlatformBadge("Watch", "justwatch.com", "https://www.justwatch.com/${justWatchCountrySlug()}/search?q=${enc(title)}"))

            MediaSpotlight(
                title = title,
                subtitle = subtitle,
                posterUrl = posterRaw,
                isSquareArt = false,
                primaryUrl = imdbUrl.ifBlank { tvUrl },
                ratings = ratings.distinctBy { it.orgLabel }.take(3),
                platforms = platforms.distinctBy { it.name.lowercase(Locale.ROOT) }.take(3)
            )
        }
    }

    suspend fun fetchSongSpotlight(
        songTitle: String,
        artistName: String,
        sources: List<CorroboratedSource>,
        pageContext: String
    ): MediaSpotlight? = withContext(Dispatchers.IO) {
        val term = listOf(songTitle, artistName).filter { it.isNotBlank() }.joinToString(" ").trim()
        if (term.length < 2) return@withContext null
        val songNorm = normTitle(songTitle)
        val cc = appleStoreCountry()

        coroutineScope {
            val itunesDef = async {
                val body = OndwaveOpenDataEngine.fetchText("https://itunes.apple.com/search?term=${enc(term)}&entity=song&country=${cc.uppercase(Locale.US)}&limit=5") ?: return@async null
                val arr = runCatching { JSONObject(body).optJSONArray("results") }.getOrNull() ?: return@async null
                var best: JSONObject? = null
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    val tn = normTitle(o.optString("trackName"))
                    if (songNorm.isNotBlank() && tn == songNorm) { best = o; break }
                    if (best == null) best = o
                }
                best
            }
            val deezerDef = async {
                val body = OndwaveOpenDataEngine.fetchText("https://api.deezer.com/search?q=${enc(term)}&limit=3") ?: return@async null
                val arr = runCatching { JSONObject(body).optJSONArray("data") }.getOrNull() ?: return@async null
                arr.optJSONObject(0)
            }
            val chartDef = async { getAppleMusicTopChart(cc) }

            val itunes = itunesDef.await()
            val deezer = deezerDef.await()
            val charts = chartDef.await()
            if (itunes == null && deezer == null) return@coroutineScope null

            val title = itunes?.optString("trackName")?.takeIf { it.isNotBlank() }
                ?: deezer?.optString("title").orEmpty()
            val artist = itunes?.optString("artistName")?.takeIf { it.isNotBlank() }
                ?: deezer?.optJSONObject("artist")?.optString("name").orEmpty()
            val year = itunes?.optString("releaseDate")?.take(4).orEmpty()
            val durMs = itunes?.optLong("trackTimeMillis", 0L)?.takeIf { it > 0L }
                ?: ((deezer?.optLong("duration", 0L) ?: 0L) * 1000L)
            val durStr = if (durMs > 0L) {
                val secs = (durMs / 1000L).toInt()
                "${secs / 60}:${String.format(Locale.US, "%02d", secs % 60)}"
            } else ""
            val art = itunes?.optString("artworkUrl100")?.replace("100x100", "400x400")?.takeIf { it.startsWith("http") }
                ?: deezer?.optJSONObject("album")?.optString("cover_medium").orEmpty()
            if (title.isBlank() || !art.startsWith("http")) return@coroutineScope null

            val preview = itunes?.optString("previewUrl")?.takeIf { it.startsWith("http") }
                ?: deezer?.optString("preview").orEmpty()
            val appleUrl = itunes?.optString("trackViewUrl").orEmpty()
            val deezerUrl = deezer?.optString("link").orEmpty()
            val spotifySearchUrl = "https://open.spotify.com/search/${enc("$title $artist")}"

            val ratings = mutableListOf<RatingBadge>()
            val chartPos = charts[normTitle(title)] ?: if (songNorm.isNotBlank()) charts[songNorm] else null
            if (chartPos != null) {
                ratings.add(RatingBadge("Apple Music", "#$chartPos Chart", "music.apple.com", appleUrl))
            }
            val dzRank = deezer?.optInt("rank", 0) ?: 0
            if (dzRank >= 100_000) {
                ratings.add(RatingBadge("Deezer", "${formatCompactRank(dzRank)} rank", "deezer.com", deezerUrl))
            }
            ratings.addAll(extractRatingsFromSnippets(sources, pageContext, isMusic = true))

            val platforms = buildList {
                if (appleUrl.startsWith("http")) add(PlatformBadge("Apple Music", "music.apple.com", appleUrl))
                if (deezerUrl.startsWith("http")) add(PlatformBadge("Deezer", "deezer.com", deezerUrl))
                add(PlatformBadge("Spotify", "open.spotify.com", spotifySearchUrl))
            }

            MediaSpotlight(
                title = title,
                subtitle = listOf(artist, year, durStr).filter { it.isNotBlank() }.joinToString(" · "),
                posterUrl = art,
                isSquareArt = true,
                previewUrl = preview,
                primaryUrl = appleUrl.ifBlank { deezerUrl },
                ratings = ratings.distinctBy { it.orgLabel }.take(3),
                platforms = platforms.take(3)
            )
        }
    }

    suspend fun fetchBookSpotlight(query: String): MediaSpotlight? = withContext(Dispatchers.IO) {
        val books = OndwaveOpenDataEngine.fetchBookMeta(query)
        val b = books.firstOrNull { it.coverUrl.startsWith("http") } ?: return@withContext null
        val ratings = buildList {
            if (b.rating.isNotBlank()) add(RatingBadge("Open Library", "${b.rating}/5", "openlibrary.org", b.url))
        }
        val subtitle = listOf(
            b.author,
            b.year,
            if (b.pages > 0) "${b.pages}p" else ""
        ).filter { it.isNotBlank() }.joinToString(" · ")
        val platforms = listOf(
            PlatformBadge("Open Library", "openlibrary.org", b.url),
            PlatformBadge("Google Books", "books.google.com", "https://www.google.com/search?tbm=bks&q=${enc("${b.title} ${b.author}")}")
        )
        MediaSpotlight(
            title = b.title,
            subtitle = subtitle,
            posterUrl = b.coverUrl,
            isSquareArt = false,
            primaryUrl = b.url,
            ratings = ratings,
            platforms = platforms
        )
    }
}

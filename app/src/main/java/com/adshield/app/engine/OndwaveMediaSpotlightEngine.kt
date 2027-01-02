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
 * Powers sleek horizontal **left-visual · right-ratings + platform links** strips for:
 *  - Movies & Series (IMDb suggestion + TVMaze live rating/network + verified snippet scores + JustWatch link)
 *  - Songs / Music (Apple Music live Top-100 chart RSS + iTunes Search + Deezer rank + verified Billboard mentions)
 *  - Podcasts (iTunes Search: square artwork, host, episode count, genre, Apple Podcasts / Spotify / RSS links)
 *  - Apps & Mobile Games (iTunes Software Search: squircle icon, App Store /5 rating + reviews, price, store links)
 *  - PC / Console Games (Steam Store search + appdetails: wide banner, Metacritic, review count, price, store links)
 *  - Books (Open Library ratings, pages, year, cover & links via OndwaveOpenDataEngine)
 *
 * Zero API keys required, zero daily quota risk, zero fabricated ratings — a badge is shown ONLY
 * when backed by an actual live API field or an explicit figure in corroborated source snippets.
 */
object OndwaveMediaSpotlightEngine {

    enum class VisualStyle {
        POSTER,
        SQUARE,
        APP_ICON,
        WIDE_BANNER
    }

    enum class SpotlightKind {
        NONE,
        SONG,
        PODCAST,
        GAME,
        APP,
        MOVIE_OR_SERIES,
        BOOK
    }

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
        val platforms: List<PlatformBadge> = emptyList(),
        val visualStyle: VisualStyle = if (isSquareArt) VisualStyle.SQUARE else VisualStyle.POSTER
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

    private fun formatCompactRank(n: Int): String = formatCompactCount(n)

    fun formatCompactCount(n: Int): String = when {
        n >= 1_000_000 -> String.format(Locale.US, "%.1fM", n / 1_000_000.0).replace(".0M", "M")
        n >= 10_000 -> String.format(Locale.US, "%dk", n / 1_000)
        n >= 1_000 -> String.format(Locale.US, "%.1fk", n / 1_000.0).replace(".0k", "k")
        else -> n.toString()
    }

    /**
     * Universal classifier deciding which keyless spotlight strip (if any) belongs on a page.
     * Avoids hijacking general news articles unless the URL is a dedicated store/media page or
     * the headline explicitly identifies a review/work.
     */
    fun classifySpotlightKind(
        url: String,
        title: String,
        pageKind: OndwavePageLensEngine.PageKind,
        isLikelyMusicVideo: Boolean,
        isMovieOrShow: Boolean,
        mediaSearchHint: String
    ): SpotlightKind {
        val lowUrl = url.lowercase(Locale.ROOT)
        val isNews = pageKind == OndwavePageLensEngine.PageKind.NEWS_ARTICLE
        val isSocial = pageKind == OndwavePageLensEngine.PageKind.X_POST || pageKind == OndwavePageLensEngine.PageKind.SOCIAL_MEDIA
        val isRoundupOrOpinion = Regex(
            """\b(?:best|top\s+\d+|why\s+|how\s+to|worst|most\s+popular|list\s+of|deals?\b|prices?\b|flaw|bug|warning|scam|malware|approach|method|industry)\b""",
            RegexOption.IGNORE_CASE
        ).containsMatchIn(title)

        if (isLikelyMusicVideo) return SpotlightKind.SONG

        val podcastHost = lowUrl.contains("podcasts.apple.com") ||
            lowUrl.contains("open.spotify.com/show/") ||
            lowUrl.contains("open.spotify.com/episode/") ||
            lowUrl.contains("pocketcasts.com") ||
            lowUrl.contains("overcast.fm") ||
            lowUrl.contains("pca.st") ||
            lowUrl.contains("castbox.fm")
        val podcastTitle = !isNews && !isSocial && !isMovieOrShow && !isRoundupOrOpinion &&
            Regex("""\b(?:podcast|full\s+episode|podcast\s+episode)\b""", RegexOption.IGNORE_CASE).containsMatchIn(title)
        if (podcastHost || podcastTitle) return SpotlightKind.PODCAST

        val gameHost = lowUrl.contains("store.steampowered.com/app/") ||
            lowUrl.contains("steamcommunity.com/app/") ||
            lowUrl.contains("metacritic.com/game/") ||
            lowUrl.contains("ign.com/games/") ||
            lowUrl.contains("gamespot.com/games/")
        val gameTitle = !isSocial && !isNews && !isRoundupOrOpinion &&
            Regex("""\b(?:steam\s+game|game\s+review|gameplay\s+trailer|launch\s+trailer|ps5\s+review|switch\s+review|xbox\s+review)\b""", RegexOption.IGNORE_CASE)
                .containsMatchIn(title)
        if (gameHost || gameTitle) return SpotlightKind.GAME

        val appHost = lowUrl.contains("apps.apple.com/") ||
            lowUrl.contains("play.google.com/store/apps/") ||
            lowUrl.contains("f-droid.org/") ||
            lowUrl.contains("apkmirror.com/apk/")
        val appTitle = !isNews && !isSocial && !isRoundupOrOpinion &&
            Regex("""\b(?:app\s+review|apps?\s+on\s+google\s+play|on\s+the\s+app\s+store)\b""", RegexOption.IGNORE_CASE)
                .containsMatchIn(title)
        if (appHost || appTitle) return SpotlightKind.APP

        if (isMovieOrShow && mediaSearchHint.length >= 2) return SpotlightKind.MOVIE_OR_SERIES

        val bookHost = lowUrl.contains("goodreads.com/") ||
            lowUrl.contains("openlibrary.org/") ||
            lowUrl.contains("storygraph.com/") ||
            lowUrl.contains("bookshop.org/")
        val nonBookNovelUse = Regex("""\bnovel\s+(?:approach|method|way|technique|treatment|therapy|drug|vaccine|coronavirus|virus|idea|concept|design)\b""", RegexOption.IGNORE_CASE)
            .containsMatchIn(title)
        val bookTitle = !isSocial && !isRoundupOrOpinion && !nonBookNovelUse &&
            (!isNews || Regex("""\bbook\s+review\b""", RegexOption.IGNORE_CASE).containsMatchIn(title)) &&
            Regex("""\b(?:book\s+review|hardcover|paperback|isbn|audiobook|novel\s+(?:review|by)|memoir\s+(?:review|by))\b""", RegexOption.IGNORE_CASE)
                .containsMatchIn(title)
        if (bookHost || bookTitle) return SpotlightKind.BOOK

        return SpotlightKind.NONE
    }

    fun cleanStoreQuery(rawTitle: String, stripByAuthor: Boolean = false): String {
        var stripped = rawTitle
            .replace(Regex("""^\s*save\s+\d+%\s+on\s+""", RegexOption.IGNORE_CASE), "")
            .replace(Regex("""\s+on\s+(?:steam|the\s+app\s+store|apple\s+podcasts?)\s*$""", RegexOption.IGNORE_CASE), "")
            .replace(Regex("""\s*[-|–—:]\s*(?:apps?\s+on\s+google\s+play|google\s+play|on\s+the\s+app\s+store|app\s+store|apple\s+podcasts?|podcasts?\s+on\s+spotify|on\s+steam|steam|goodreads|open\s+library|storygraph|ign|gamespot|metacritic|f-droid|apkmirror).*$""", RegexOption.IGNORE_CASE), "")
            .replace(Regex("""\s*[\(\[](?:podcast|full\s+episode|game\s+review|app\s+review|book\s+review|novel|hardcover|paperback|official\s+trailer|gameplay|review|pc|ps5|xbox|switch)[^\)\]]*[\)\]]""", RegexOption.IGNORE_CASE), "")
            .replace(Regex("""\s+(?:game\s+review|app\s+review|book\s+review|review|podcast)\s*$""", RegexOption.IGNORE_CASE), "")
        if (stripByAuthor) {
            stripped = stripped.replace(Regex("""\s+by\s+.{2,40}$""", RegexOption.IGNORE_CASE), "")
        }
        return stripped.replace(Regex("""\s+"""), " ").trim().take(64).trim()
    }

    suspend fun fetchMovieOrSeriesSpotlight(
        query: String,
        sources: List<CorroboratedSource>,
        pageContext: String
    ): MediaSpotlight? = withContext(Dispatchers.IO) {
        val cleanQ = query.replace(Regex("""\b(?:19|20)\d{2}\b"""), " ").replace(Regex("""\s+"""), " ").trim()
        if (cleanQ.length < 2) return@withContext null
        val qNorm = normTitle(cleanQ)
        val qNormBase = qNorm.replace(Regex("""\s+1$"""), "").trim()

        fun pickBestImdb(rawBody: String?): JSONObject? {
            if (rawBody.isNullOrBlank()) return null
            val arr = runCatching { JSONObject(rawBody).optJSONArray("d") }.getOrNull() ?: return null
            val eligible = mutableListOf<Pair<Int, JSONObject>>()
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                if (!o.optString("id").startsWith("tt")) continue
                val qid = o.optString("qid").lowercase(Locale.ROOT).trim()
                if (!FokkSearchAggregator.isAllowedImdbMediaQid(qid)) continue
                val rank = o.optInt("rank", 9_999_999).let { if (it <= 0) 9_999_999 else it }
                val nameNorm = normTitle(o.optString("l"))
                val matchTier = when {
                    nameNorm == qNorm || (qNormBase.length >= 2 && nameNorm == qNormBase) -> 0
                    nameNorm.startsWith(qNorm) || (qNormBase.length >= 3 && nameNorm.startsWith(qNormBase)) -> 1
                    qNorm.length >= 3 && qNorm.startsWith(nameNorm) -> 2
                    else -> continue
                }
                eligible.add((matchTier * 10_000_000 + rank) to o)
            }
            return eligible.minByOrNull { it.first }?.second
        }

        coroutineScope {
            val imdbDef = async {
                val lookupTerm = if (qNormBase.length >= 2 && qNormBase != qNorm) qNormBase else cleanQ
                val fc = lookupTerm.lowercase(Locale.ROOT).firstOrNull { it.isLetterOrDigit() } ?: return@async null
                val body = OndwaveOpenDataEngine.fetchText("https://v3.sg.media-imdb.com/suggestion/$fc/${enc(lookupTerm)}.json")
                pickBestImdb(body) ?: if (lookupTerm != cleanQ) {
                    val fc2 = cleanQ.lowercase(Locale.ROOT).firstOrNull { it.isLetterOrDigit() } ?: return@async null
                    pickBestImdb(OndwaveOpenDataEngine.fetchText("https://v3.sg.media-imdb.com/suggestion/$fc2/${enc(cleanQ)}.json"))
                } else null
            }
            val tvDef = async {
                val lookupTerm = if (qNormBase.length >= 2 && qNormBase != qNorm) qNormBase else cleanQ
                val body = OndwaveOpenDataEngine.fetchText("https://api.tvmaze.com/search/shows?q=${enc(lookupTerm)}") ?: return@async null
                val arr = runCatching { JSONArray(body) }.getOrNull() ?: return@async null
                var best: JSONObject? = null
                for (i in 0 until arr.length()) {
                    val show = arr.optJSONObject(i)?.optJSONObject("show") ?: continue
                    val nameNorm = normTitle(show.optString("name"))
                    if (nameNorm == qNorm || (qNormBase.length >= 2 && nameNorm == qNormBase)) { best = show; break }
                    if (best == null && (nameNorm.startsWith(qNorm) || (qNormBase.length >= 3 && nameNorm.startsWith(qNormBase)))) best = show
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
                .replace(Regex("""\._V1_[^.]*\.jpg$""", RegexOption.IGNORE_CASE), "._V1_UX720_.jpg")
                .ifBlank {
                    tv?.optJSONObject("image")?.optString("original").orEmpty()
                        .ifBlank { tv?.optJSONObject("image")?.optString("medium").orEmpty() }
                }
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
            val artistNorm = normTitle(artistName)
            val itunesDef = async {
                val body = OndwaveOpenDataEngine.fetchText("https://itunes.apple.com/search?term=${enc(term)}&entity=song&country=${cc.uppercase(Locale.US)}&limit=8") ?: return@async null
                val arr = runCatching { JSONObject(body).optJSONArray("results") }.getOrNull() ?: return@async null
                var best: JSONObject? = null
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    val tn = normTitle(o.optString("trackName"))
                    val an = normTitle(o.optString("artistName"))
                    if (FokkSearchAggregator.isDerivativeRecording(o.optString("trackName"), o.optString("artistName"), o.optString("collectionName"))) continue
                    val titleExact = songNorm.isNotBlank() && tn == songNorm
                    val titleMatch = songNorm.isBlank() || tn.startsWith(songNorm) || tn.contains(songNorm) || songNorm.contains(tn)
                    val artistMatch = artistNorm.isBlank() || an.contains(artistNorm) || artistNorm.contains(an)
                    if (titleExact && artistMatch) { best = o; break }
                    if (best == null && titleMatch && artistMatch) best = o
                }
                best
            }
            val deezerDef = async {
                val body = OndwaveOpenDataEngine.fetchText("https://api.deezer.com/search?q=${enc(term)}&limit=6") ?: return@async null
                val arr = runCatching { JSONObject(body).optJSONArray("data") }.getOrNull() ?: return@async null
                var best: JSONObject? = null
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    val tn = normTitle(o.optString("title"))
                    val an = normTitle(o.optJSONObject("artist")?.optString("name").orEmpty())
                    val titleMatch = songNorm.isBlank() || tn == songNorm || tn.startsWith(songNorm) || tn.contains(songNorm) || songNorm.contains(tn)
                    val artistMatch = artistNorm.isBlank() || an.contains(artistNorm) || artistNorm.contains(an)
                    if (tn == songNorm && artistMatch) { best = o; break }
                    if (best == null && titleMatch && artistMatch) best = o
                }
                best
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
            val art = itunes?.optString("artworkUrl100")?.replace("100x100", "600x600")?.takeIf { it.startsWith("http") }
                ?: deezer?.optJSONObject("album")?.optString("cover_big")?.takeIf { it.startsWith("http") }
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

    fun parseItunesPodcastJson(rawJson: String, query: String): MediaSpotlight? {
        val arr = runCatching { JSONObject(rawJson).optJSONArray("results") }.getOrNull() ?: return null
        val qNorm = normTitle(query)
        val qTokens = qNorm.split(' ').filter { it.length >= 3 }.toSet()
        var best: JSONObject? = null
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val name = normTitle(o.optString("collectionName"))
            if (qNorm.isNotBlank() && name == qNorm) { best = o; break }
            val nTokens = name.split(' ').filter { it.length >= 3 }.toSet()
            val tokMatch = qTokens.isNotEmpty() && qTokens.all { it in nTokens }
            if (best == null && (name.startsWith(qNorm) || (qNorm.length >= 4 && qNorm.startsWith(name)) || tokMatch)) {
                best = o
            }
        }
        val pod = best ?: return null
        if (pod == null) return null
        val title = pod.optString("collectionName").trim()
        val art = pod.optString("artworkUrl600").takeIf { it.startsWith("http") }
            ?: pod.optString("artworkUrl100").replace("100x100", "600x600").takeIf { it.startsWith("http") }
            ?: return null
        if (title.isBlank()) return null

        val host = pod.optString("artistName").trim()
        val episodes = pod.optInt("trackCount", 0)
        val genre = pod.optString("primaryGenreName").trim()
        val appleUrl = pod.optString("collectionViewUrl").takeIf { it.startsWith("http") }.orEmpty()
        val feedUrl = pod.optString("feedUrl").takeIf { it.startsWith("http") }.orEmpty()

        val subtitle = listOf(
            host,
            if (episodes > 0) "$episodes ep" else "",
            genre
        ).filter { it.isNotBlank() }.joinToString(" · ")

        val platforms = buildList {
            if (appleUrl.isNotBlank()) add(PlatformBadge("Apple Podcasts", "podcasts.apple.com", appleUrl))
            add(PlatformBadge("Spotify", "open.spotify.com", "https://open.spotify.com/search/${enc(title)}/shows"))
            if (feedUrl.isNotBlank()) add(PlatformBadge("RSS", "rss.com", feedUrl))
        }.take(3)

        return MediaSpotlight(
            title = title,
            subtitle = subtitle,
            posterUrl = art,
            isSquareArt = true,
            primaryUrl = appleUrl.ifBlank { feedUrl },
            ratings = emptyList(),
            platforms = platforms,
            visualStyle = VisualStyle.SQUARE
        )
    }

    suspend fun fetchPodcastSpotlight(rawTitle: String): MediaSpotlight? = withContext(Dispatchers.IO) {
        val query = cleanStoreQuery(rawTitle)
        if (query.length < 2) return@withContext null
        val cc = appleStoreCountry()
        val body = OndwaveOpenDataEngine.fetchText(
            "https://itunes.apple.com/search?term=${enc(query)}&entity=podcast&country=${cc.uppercase(Locale.US)}&limit=5"
        ) ?: return@withContext null
        parseItunesPodcastJson(body, query)
    }

    fun parseItunesAppJson(rawJson: String, query: String): MediaSpotlight? {
        val arr = runCatching { JSONObject(rawJson).optJSONArray("results") }.getOrNull() ?: return null
        val qNorm = normTitle(query)
        val qTokens = qNorm.split(' ').filter { it.length >= 3 }.toSet()
        var best: JSONObject? = null
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val name = normTitle(o.optString("trackName"))
            if (qNorm.isNotBlank() && name == qNorm) { best = o; break }
            val nTokens = name.split(' ').filter { it.length >= 3 }.toSet()
            val tokMatch = qTokens.isNotEmpty() && qTokens.all { it in nTokens }
            if (best == null && (name.startsWith(qNorm) || (qNorm.length >= 4 && qNorm.startsWith(name)) || tokMatch)) best = o
        }
        val app = best ?: return null
        if (app == null) return null
        val title = app.optString("trackName").trim()
        val art = app.optString("artworkUrl512").takeIf { it.startsWith("http") }
            ?: app.optString("artworkUrl100").replace("100x100", "600x600").takeIf { it.startsWith("http") }
            ?: return null
        if (title.isBlank()) return null

        val dev = app.optString("sellerName").trim().ifBlank { app.optString("artistName").trim() }
        val genre = app.optString("primaryGenreName").trim()
        val price = app.optString("formattedPrice").trim()
        val appleUrl = app.optString("trackViewUrl").takeIf { it.startsWith("http") }.orEmpty()
        val avg = app.optDouble("averageUserRating", 0.0)
        val count = app.optInt("userRatingCount", 0)

        val ratings = buildList {
            if (avg > 0.0 && count > 0) {
                val valStr = String.format(Locale.US, "%.1f/5 (%s)", avg, formatCompactCount(count))
                add(RatingBadge("App Store", valStr, "apps.apple.com", appleUrl))
            }
        }
        val subtitle = listOf(dev, genre, price).filter { it.isNotBlank() }.joinToString(" · ")
        val platforms = buildList {
            if (appleUrl.isNotBlank()) add(PlatformBadge("App Store", "apps.apple.com", appleUrl))
            add(PlatformBadge("Play Store", "play.google.com", "https://play.google.com/store/search?q=${enc(title)}&c=apps"))
        }.take(3)

        return MediaSpotlight(
            title = title,
            subtitle = subtitle,
            posterUrl = art,
            isSquareArt = true,
            primaryUrl = appleUrl,
            ratings = ratings,
            platforms = platforms,
            visualStyle = VisualStyle.APP_ICON
        )
    }

    suspend fun fetchAppSpotlight(rawTitle: String): MediaSpotlight? = withContext(Dispatchers.IO) {
        val query = cleanStoreQuery(rawTitle)
        if (query.length < 2) return@withContext null
        val cc = appleStoreCountry()
        val body = OndwaveOpenDataEngine.fetchText(
            "https://itunes.apple.com/search?term=${enc(query)}&entity=software&country=${cc.uppercase(Locale.US)}&limit=5"
        ) ?: return@withContext null
        parseItunesAppJson(body, query)
    }

    fun parseSteamSearchId(rawJson: String, query: String): Int? {
        val items = runCatching { JSONObject(rawJson).optJSONArray("items") }.getOrNull() ?: return null
        val qNorm = normTitle(query)
        val qTokens = qNorm.split(' ').filter { it.length >= 3 }.toSet()
        var fallbackId: Int? = null
        for (i in 0 until items.length()) {
            val o = items.optJSONObject(i) ?: continue
            val id = o.optInt("id", 0)
            if (id <= 0) continue
            val name = normTitle(o.optString("name"))
            if (qNorm.isNotBlank() && name == qNorm) return id
            val nTokens = name.split(' ').filter { it.length >= 3 }.toSet()
            val tokMatch = qTokens.isNotEmpty() && qTokens.all { it in nTokens }
            if (fallbackId == null && (name.startsWith(qNorm) || (qNorm.length >= 4 && qNorm.startsWith(name)) || tokMatch)) {
                fallbackId = id
            }
        }
        return fallbackId
    }

    fun parseSteamAppDetailsJson(rawJson: String, appId: Int): MediaSpotlight? {
        val entry = runCatching { JSONObject(rawJson).optJSONObject(appId.toString()) }.getOrNull() ?: return null
        if (!entry.optBoolean("success", false)) return null
        val data = entry.optJSONObject("data") ?: return null
        val title = data.optString("name").trim()
        val banner = data.optString("header_image").takeIf { it.startsWith("http") } ?: return null
        if (title.isBlank()) return null

        val dev = data.optJSONArray("developers")?.optString(0)?.trim().orEmpty()
        val genre = data.optJSONArray("genres")?.optJSONObject(0)?.optString("description")?.trim().orEmpty()
        val year = Regex("""\b(19|20)\d{2}\b""").find(data.optJSONObject("release_date")?.optString("date").orEmpty())?.value.orEmpty()
        val price = if (data.optBoolean("is_free", false)) {
            "Free"
        } else {
            data.optJSONObject("price_overview")?.optString("final_formatted")?.trim().orEmpty()
        }
        val steamUrl = "https://store.steampowered.com/app/$appId/"

        val ratings = buildList {
            val mcObj = data.optJSONObject("metacritic")
            val mcScore = mcObj?.optInt("score", 0) ?: 0
            if (mcScore in 1..100) {
                add(RatingBadge("Metacritic", "$mcScore/100", "metacritic.com", mcObj?.optString("url").orEmpty()))
            }
            val recTotal = data.optJSONObject("recommendations")?.optInt("total", 0) ?: 0
            if (recTotal >= 100) {
                add(RatingBadge("Steam", "${formatCompactCount(recTotal)} rec.", "store.steampowered.com", steamUrl))
            }
        }
        val mcUrl = data.optJSONObject("metacritic")?.optString("url")?.takeIf { it.startsWith("http") }.orEmpty()
        val platforms = buildList {
            add(PlatformBadge("Steam", "store.steampowered.com", steamUrl))
            if (mcUrl.isNotBlank()) add(PlatformBadge("Metacritic", "metacritic.com", mcUrl))
        }
        val subtitle = listOf(dev, year, genre, price).filter { it.isNotBlank() }.joinToString(" · ")

        return MediaSpotlight(
            title = title,
            subtitle = subtitle,
            posterUrl = banner,
            isSquareArt = false,
            primaryUrl = steamUrl,
            ratings = ratings,
            platforms = platforms,
            visualStyle = VisualStyle.WIDE_BANNER
        )
    }

    suspend fun fetchGameSpotlight(url: String, rawTitle: String): MediaSpotlight? = withContext(Dispatchers.IO) {
        val cc = appleStoreCountry()
        val directId = Regex("""store\.steampowered\.com/app/(\d+)""", RegexOption.IGNORE_CASE)
            .find(url)?.groupValues?.getOrNull(1)?.toIntOrNull()
        val appId = directId ?: run {
            val q = cleanStoreQuery(rawTitle)
            if (q.length < 2) return@withContext null
            val sBody = OndwaveOpenDataEngine.fetchText(
                "https://store.steampowered.com/api/storesearch/?term=${enc(q)}&l=english&cc=${cc.uppercase(Locale.US)}"
            ) ?: return@withContext null
            parseSteamSearchId(sBody, q)
        } ?: return@withContext null
        val dBody = OndwaveOpenDataEngine.fetchText(
            "https://store.steampowered.com/api/appdetails?appids=$appId&cc=${cc.uppercase(Locale.US)}&l=english"
        ) ?: return@withContext null
        parseSteamAppDetailsJson(dBody, appId)
    }

    suspend fun fetchBookSpotlight(query: String): MediaSpotlight? = withContext(Dispatchers.IO) {
        val cleanQ = cleanStoreQuery(query, stripByAuthor = true).ifBlank { query }
        val qNorm = normTitle(cleanQ)
        val qTokens = qNorm.split(' ').filter { it.length >= 3 }.toSet()
        val books = OndwaveOpenDataEngine.fetchBookMeta(cleanQ)
        val b = books.firstOrNull { cand ->
            if (!cand.coverUrl.startsWith("http")) return@firstOrNull false
            if (qNorm.length < 3) return@firstOrNull true
            val tNorm = normTitle(cand.title)
            tNorm == qNorm || tNorm.startsWith(qNorm) || qNorm.startsWith(tNorm) ||
                (qTokens.isNotEmpty() && qTokens.count { tok -> tNorm.contains(tok) } >= minOf(2, qTokens.size))
        } ?: return@withContext null
        val ratings = buildList {
            if (b.rating.isNotBlank()) add(RatingBadge("Open Library", "${b.rating}/5", "openlibrary.org", b.openLibraryUrl))
        }
        val subtitle = listOf(
            b.author,
            b.firstYear,
            if (b.pages > 0) "${b.pages}p" else ""
        ).filter { it.isNotBlank() }.joinToString(" · ")
        val platforms = listOf(
            PlatformBadge("Open Library", "openlibrary.org", b.openLibraryUrl),
            PlatformBadge("Google Books", "books.google.com", "https://www.google.com/search?tbm=bks&q=${enc("${b.title} ${b.author}")}")
        )
        MediaSpotlight(
            title = b.title,
            subtitle = subtitle,
            posterUrl = b.coverUrl,
            isSquareArt = false,
            primaryUrl = b.openLibraryUrl,
            ratings = ratings,
            platforms = platforms,
            visualStyle = VisualStyle.POSTER
        )
    }
}

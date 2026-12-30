package com.adshield.app.engine

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import coil.ImageLoader
import coil.disk.DiskCache
import coil.memory.MemoryCache
import okhttp3.ConnectionPool
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import java.util.Locale
import java.util.concurrent.TimeUnit

/**
 * Shared HTTP/2 network layer, Coil image-loader provider, zero-key open-data API clients
 * (SponsorBlock, Open Library, OpenAlex, MusicBrainz, Wikidata), and open community
 * satire/parody & primary-wire reputation lists.
 *
 * All APIs used here require zero API keys, zero LLM tokens, and respect rate limits cleanly.
 */
object OndwaveOpenDataEngine {

    const val APP_USER_AGENT = "ondwaveBrowser/3.3 (https://ondwave.app; contact@ondwave.app)"
    private const val MOBILE_UA =
        "Mozilla/5.0 (Linux; Android 12; Mobile) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/128.0.0.0 Mobile Safari/537.36"

    val httpClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectionPool(ConnectionPool(8, 2, TimeUnit.MINUTES))
            .connectTimeout(5, TimeUnit.SECONDS)
            .readTimeout(6, TimeUnit.SECONDS)
            .writeTimeout(5, TimeUnit.SECONDS)
            .followRedirects(true)
            .followSslRedirects(true)
            .retryOnConnectionFailure(true)
            .build()
    }

    @Volatile
    private var coilLoader: ImageLoader? = null

    fun imageLoader(context: Context): ImageLoader {
        coilLoader?.let { return it }
        return synchronized(this) {
            coilLoader ?: run {
                val appCtx = context.applicationContext
                val imgClient = httpClient.newBuilder()
                    .connectTimeout(4, TimeUnit.SECONDS)
                    .readTimeout(5, TimeUnit.SECONDS)
                    .addInterceptor { chain ->
                        val req = chain.request()
                        val url = req.url.toString()
                        val isWiki = url.contains("wikimedia.org", ignoreCase = true) ||
                            url.contains("wikipedia.org", ignoreCase = true)
                        val b = req.newBuilder()
                        if (isWiki) {
                            b.header("User-Agent", APP_USER_AGENT)
                            b.removeHeader("Referer")
                        } else if (req.header("User-Agent").isNullOrBlank()) {
                            b.header("User-Agent", MOBILE_UA)
                        }
                        chain.proceed(b.build())
                    }
                    .build()
                ImageLoader.Builder(appCtx)
                    .okHttpClient(imgClient)
                    .memoryCache {
                        MemoryCache.Builder(appCtx)
                            .maxSizePercent(0.16)
                            .build()
                    }
                    .diskCache {
                        DiskCache.Builder()
                            .directory(appCtx.cacheDir.resolve("oryn_coil_cache"))
                            .maxSizeBytes(32L * 1024L * 1024L)
                            .build()
                    }
                    .crossfade(120)
                    .respectCacheHeaders(false)
                    .build()
                    .also { coilLoader = it }
            }
        }
    }

    fun fetchBitmapSync(url: String, referer: String = "", maxDim: Int = 480): Bitmap? {
        if (!url.startsWith("http://") && !url.startsWith("https://")) return null
        val target = url.trim()
        val isWiki = target.contains("wikimedia.org", ignoreCase = true) ||
            target.contains("wikipedia.org", ignoreCase = true)
        val reqBuilder = Request.Builder().url(target)
        if (isWiki) {
            reqBuilder.header("User-Agent", APP_USER_AGENT)
        } else {
            reqBuilder.header("User-Agent", MOBILE_UA)
            if (referer.startsWith("http")) reqBuilder.header("Referer", referer)
        }
        return runCatching {
            httpClient.newCall(reqBuilder.build()).execute().use { resp ->
                if (!resp.isSuccessful) return@use null
                val bytes = resp.body?.bytes() ?: return@use null
                if (bytes.size < 200) return@use null
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
                var sample = 1
                while (maxOf(bounds.outWidth, bounds.outHeight) / sample > maxDim * 2) sample *= 2
                val opts = BitmapFactory.Options().apply { inSampleSize = sample }
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
            }
        }.getOrNull()
    }

    fun fetchText(url: String, userAgent: String = APP_USER_AGENT, accept: String = "application/json"): String? {
        if (!url.startsWith("https://") && !url.startsWith("http://")) return null
        val req = Request.Builder()
            .url(url)
            .header("User-Agent", userAgent)
            .header("Accept", accept)
            .build()
        return runCatching {
            httpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) null else resp.body?.string()
            }
        }.getOrNull()
    }

    private fun enc(s: String): String =
        runCatching { URLEncoder.encode(s, "UTF-8") }.getOrDefault(s.replace(" ", "+"))

    // =========================================================================
    // 1. OPEN COMMUNITY SATIRE / PARODY & PRIMARY-WIRE DOMAIN LISTS
    // =========================================================================

    val SATIRE_PARODY_HOSTS = setOf(
        "theonion.com", "babylonbee.com", "clickhole.com", "reductress.com",
        "thehardtimes.net", "hard-drive.net", "duffelblog.com", "thebeaverton.com",
        "thedailymash.co.uk", "newsthump.com", "waterfordwhispersnews.com",
        "fakingnews.com", "theunrealtimes.com", "worldnewsdailyreport.com",
        "empirenews.net", "nationalreport.net", "thespoof.com", "borowitzreport.com",
        "private-eye.co.uk", "der-postillon.com", "legorafi.fr", "elmundotoday.com",
        "theshovel.com.au", "betootaadvocate.com", "thechaser.com.au", "satirewire.com",
        "thepoke.co.uk", "thepoke.com", "newyorker.com/humor", "sensacionalista.com.br"
    )

    val PRIMARY_WIRE_HOSTS = setOf(
        "reuters.com", "apnews.com", "afp.com", "dpa-international.com",
        "bloomberg.com", "ft.com", "bbc.com", "bbc.co.uk", "npr.org", "pbs.org",
        "dw.com", "france24.com", "aljazeera.com", "pti.in", "aniin.com",
        "who.int", "un.org", "nasa.gov", "esa.int", "nih.gov", "cdc.gov",
        "fda.gov", "sec.gov", "supremecourt.gov", "europa.eu", "gov.uk",
        "arxiv.org", "nature.com", "science.org", "thelancet.com", "nejm.org",
        "pubmed.ncbi.nlm.nih.gov", "semanticscholar.org", "openalex.org",
        "doi.org", "github.com", "ietf.org", "w3.org", "fifa.com", "uefa.com",
        "premierleague.com", "olympics.com", "icc-cricket.com", "bcci.tv",
        "prnewswire.com", "businesswire.com", "globenewswire.com",
        "wikipedia.org", "wikidata.org"
    )

    fun normalizeHost(raw: String): String =
        raw.trim().lowercase(Locale.ROOT)
            .removePrefix("http://")
            .removePrefix("https://")
            .substringBefore('/')
            .substringBefore('?')
            .removePrefix("www.")
            .removePrefix("m.")

    fun isSatireOrParodyHost(hostOrUrl: String): Boolean {
        val h = normalizeHost(hostOrUrl)
        if (h.isBlank()) return false
        return SATIRE_PARODY_HOSTS.any { sat ->
            if (sat.contains('/')) {
                hostOrUrl.lowercase(Locale.ROOT).contains(sat)
            } else {
                h == sat || h.endsWith(".$sat")
            }
        }
    }

    fun isPrimaryWireHost(hostOrUrl: String): Boolean {
        val h = normalizeHost(hostOrUrl)
        if (h.isBlank()) return false
        if (h.endsWith(".gov") || h.endsWith(".edu") || h.endsWith(".int") ||
            h.contains(".gov.") || h.contains(".ac.")
        ) return true
        return PRIMARY_WIRE_HOSTS.any { h == it || h.endsWith(".$it") }
    }

    // =========================================================================
    // 2. SPONSORBLOCK (YouTube sponsored/intro/outro segments, zero-key)
    // =========================================================================

    data class SponsorSegment(
        val category: String,
        val label: String,
        val startSec: Int,
        val endSec: Int
    ) {
        val rangeLabel: String
            get() = "${OndwaveIntelligenceSuite.formatSeconds(startSec)}–${OndwaveIntelligenceSuite.formatSeconds(endSec)}"
    }

    fun extractYouTubeVideoId(url: String?): String {
        if (url.isNullOrBlank()) return ""
        val patterns = listOf(
            Regex("""[?&]v=([A-Za-z0-9_-]{11})"""),
            Regex("""youtu\.be/([A-Za-z0-9_-]{11})"""),
            Regex("""youtube\.com/(?:shorts|embed|live)/([A-Za-z0-9_-]{11})""")
        )
        for (p in patterns) {
            p.find(url)?.groupValues?.getOrNull(1)?.let { return it }
        }
        return ""
    }

    fun parseSponsorBlockJson(rawJson: String): List<SponsorSegment> {
        val arr = runCatching { JSONArray(rawJson.trim()) }.getOrNull() ?: return emptyList()
        val labelMap = mapOf(
            "sponsor" to "Sponsor",
            "selfpromo" to "Self-promo",
            "interaction" to "Reminder",
            "intro" to "Intro",
            "outro" to "Outro",
            "preview" to "Preview",
            "music_offtopic" to "Non-music"
        )
        val out = mutableListOf<SponsorSegment>()
        for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i) ?: continue
            val cat = obj.optString("category", "").trim().lowercase(Locale.ROOT)
            val seg = obj.optJSONArray("segment") ?: continue
            if (seg.length() < 2) continue
            val start = seg.optDouble(0, -1.0).toInt()
            val end = seg.optDouble(1, -1.0).toInt()
            if (start < 0 || end <= start + 1) continue
            val label = labelMap[cat] ?: continue
            out.add(SponsorSegment(cat, label, start, end))
        }
        return out.sortedBy { it.startSec }.distinctBy { "${it.category}:${it.startSec / 3}" }.take(6)
    }

    fun fetchSponsorSegments(videoId: String): List<SponsorSegment> {
        if (videoId.length != 11) return emptyList()
        val cats = enc("[\"sponsor\",\"selfpromo\",\"interaction\",\"intro\",\"outro\"]")
        val url = "https://sponsor.ajay.app/api/skipSegments?videoID=${enc(videoId)}&categories=$cats"
        val body = fetchText(url) ?: return emptyList()
        return parseSponsorBlockJson(body)
    }

    // =========================================================================
    // 3. OPEN LIBRARY (Books metadata & covers, zero-key)
    // =========================================================================

    data class BookMeta(
        val title: String,
        val author: String,
        val firstYear: String,
        val pages: Int,
        val rating: String,
        val coverUrl: String,
        val openLibraryUrl: String
    )

    fun parseOpenLibraryJson(rawJson: String): List<BookMeta> {
        val root = runCatching { JSONObject(rawJson) }.getOrNull() ?: return emptyList()
        val docs = root.optJSONArray("docs") ?: return emptyList()
        val out = mutableListOf<BookMeta>()
        for (i in 0 until minOf(docs.length(), 4)) {
            val d = docs.optJSONObject(i) ?: continue
            val title = d.optString("title", "").trim()
            if (title.isBlank()) continue
            val authors = d.optJSONArray("author_name")
            val author = if (authors != null && authors.length() > 0) authors.optString(0, "").trim() else ""
            val year = d.optInt("first_publish_year", 0).let { if (it > 0) it.toString() else "" }
            val pages = d.optInt("number_of_pages_median", 0)
            val ratingRaw = d.optDouble("ratings_average", 0.0)
            val rating = if (ratingRaw > 0.5) String.format(Locale.US, "%.1f", ratingRaw) else ""
            val coverId = d.optInt("cover_i", 0)
            val coverUrl = if (coverId > 0) "https://covers.openlibrary.org/b/id/$coverId-M.jpg" else ""
            val key = d.optString("key", "").trim()
            val url = if (key.startsWith("/")) "https://openlibrary.org$key" else "https://openlibrary.org/search?q=${enc(title)}"
            out.add(BookMeta(title, author, year, pages, rating, coverUrl, url))
        }
        return out
    }

    fun fetchBookMeta(query: String): List<BookMeta> {
        val clean = query.trim().take(80)
        if (clean.length < 3) return emptyList()
        val url = "https://openlibrary.org/search.json?q=${enc(clean)}&limit=4&fields=title,author_name,first_publish_year,number_of_pages_median,ratings_average,cover_i,key"
        val body = fetchText(url) ?: return emptyList()
        return parseOpenLibraryJson(body)
    }

    // =========================================================================
    // 4. OPENALEX (Academic paper citations, OA PDF & venue, zero-key)
    // =========================================================================

    data class PaperOpenMeta(
        val title: String,
        val citedByCount: Int,
        val year: String,
        val venue: String,
        val openAccessPdfUrl: String,
        val workUrl: String
    )

    fun parseOpenAlexJson(rawJson: String): PaperOpenMeta? {
        val root = runCatching { JSONObject(rawJson) }.getOrNull() ?: return null
        val obj = if (root.has("results")) {
            root.optJSONArray("results")?.optJSONObject(0) ?: return null
        } else root
        val title = obj.optString("display_name", obj.optString("title", "")).trim()
        if (title.isBlank()) return null
        val citedBy = obj.optInt("cited_by_count", 0)
        val year = obj.optInt("publication_year", 0).let { if (it > 0) it.toString() else "" }
        val venue = obj.optJSONObject("primary_location")
            ?.optJSONObject("source")
            ?.optString("display_name", "")
            ?.trim().orEmpty()
        val oaPdf = obj.optJSONObject("best_oa_location")
            ?.optString("pdf_url", "")
            ?.takeIf { it.startsWith("http") }
            ?: obj.optJSONObject("open_access")?.optString("oa_url", "")?.takeIf { it.startsWith("http") }
            ?: ""
        val workUrl = obj.optString("doi", "").takeIf { it.startsWith("http") }
            ?: obj.optString("id", "").takeIf { it.startsWith("http") }
            ?: ""
        return PaperOpenMeta(title, citedBy, year, venue, oaPdf, workUrl)
    }

    fun fetchPaperMeta(doi: String, title: String): PaperOpenMeta? {
        val cleanDoi = doi.trim().removePrefix("https://doi.org/").removePrefix("http://doi.org/")
        val url = when {
            cleanDoi.startsWith("10.") -> "https://api.openalex.org/works/https://doi.org/${enc(cleanDoi)}"
            title.trim().length >= 8 -> "https://api.openalex.org/works?search=${enc(title.trim().take(100))}&per-page=1"
            else -> return null
        }
        val body = fetchText(url) ?: return null
        return parseOpenAlexJson(body)
    }

    // =========================================================================
    // 5. MUSICBRAINZ (Recording label / release year / MBID, zero-key)
    // =========================================================================

    data class RecordingMeta(
        val title: String,
        val artist: String,
        val album: String,
        val releaseYear: String,
        val recordingUrl: String
    )

    fun parseMusicBrainzJson(rawJson: String): RecordingMeta? {
        val root = runCatching { JSONObject(rawJson) }.getOrNull() ?: return null
        val rec = root.optJSONArray("recordings")?.optJSONObject(0) ?: return null
        val title = rec.optString("title", "").trim()
        if (title.isBlank()) return null
        val artist = rec.optJSONArray("artist-credit")
            ?.optJSONObject(0)
            ?.optString("name", "")
            ?.trim().orEmpty()
        val firstRel = rec.optJSONArray("releases")?.optJSONObject(0)
        val album = firstRel?.optString("title", "")?.trim().orEmpty()
        val year = (firstRel?.optString("date", "") ?: rec.optString("first-release-date", ""))
            .take(4).takeIf { it.length == 4 && it.all(Char::isDigit) }.orEmpty()
        val mbid = rec.optString("id", "").trim()
        val url = if (mbid.isNotBlank()) "https://musicbrainz.org/recording/$mbid" else ""
        return RecordingMeta(title, artist, album, year, url)
    }

    fun fetchRecordingMeta(title: String, artist: String = ""): RecordingMeta? {
        val t = title.trim().take(60)
        if (t.length < 2) return null
        val q = buildString {
            append("recording:\"").append(t.replace("\"", "")).append("\"")
            val a = artist.trim().take(40)
            if (a.length >= 2) append(" AND artist:\"").append(a.replace("\"", "")).append("\"")
        }
        val url = "https://musicbrainz.org/ws/2/recording/?query=${enc(q)}&fmt=json&limit=1"
        val body = fetchText(url) ?: return null
        return parseMusicBrainzJson(body)
    }

    // =========================================================================
    // 6. WIKIDATA (Structured entity description for Verify v2, zero-key)
    // =========================================================================

    data class EntityFact(
        val id: String,
        val label: String,
        val description: String,
        val conceptUrl: String
    )

    fun parseWikidataJson(rawJson: String): EntityFact? {
        val root = runCatching { JSONObject(rawJson) }.getOrNull() ?: return null
        val item = root.optJSONArray("search")?.optJSONObject(0) ?: return null
        val id = item.optString("id", "").trim()
        val label = item.optString("label", "").trim()
        val desc = item.optString("description", "").trim()
        if (label.isBlank() || desc.isBlank()) return null
        val url = item.optString("concepturi", "").takeIf { it.startsWith("http") }
            ?: if (id.isNotBlank()) "https://www.wikidata.org/wiki/$id" else ""
        return EntityFact(id, label, desc, url)
    }

    fun fetchEntityFacts(query: String): EntityFact? {
        val clean = query.trim().take(64)
        if (clean.length < 2) return null
        val url = "https://www.wikidata.org/w/api.php?action=wbsearchentities&search=${enc(clean)}&language=en&format=json&limit=1"
        val body = fetchText(url) ?: return null
        return parseWikidataJson(body)
    }
}

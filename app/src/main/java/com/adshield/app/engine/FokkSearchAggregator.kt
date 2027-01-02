package com.adshield.app.engine

import android.net.Uri
import com.adshield.app.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.nio.charset.StandardCharsets
import java.util.Collections
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

/**
 * Data class representing an externally corroborated intelligence source.
 */
data class CorroboratedSource(
    val title: String,
    val url: String,
    val domain: String,
    val snippet: String,
    val sourceType: String = "WEB", // NEWS, WEB, ENCYCLOPEDIA, FACT_DB
    val timestamp: String = "",
    val stance: String = "SUPPORTS" // SUPPORTS, PARTIAL, CONTRADICTS
)

/**
 * Verified visual context card (real editorial/encyclopedic photo of a key person,
 * organization, place, or concept referenced in the active page).
 */
data class VisualEvidenceItem(
    val title: String,
    val caption: String,
    val imageUrl: String,
    val sourceUrl: String
)

/**
 * Verified related music track returned by Oryn AI discovery ("You may like these").
 */
data class RecommendedTrackItem(
    val title: String,
    val artist: String,
    val album: String,
    val year: String,
    val durationStr: String,
    val artworkUrl: String,
    val previewUrl: String,
    val openUrl: String,
    val isAlbum: Boolean = false
)

/**
 * Movie / Series poster card with zero-token ratings, year, runtime & genre metadata
 * sourced from free TVMaze + Apple iTunes Search APIs.
 */
data class MediaBannerItem(
    val title: String,
    val year: String,
    val genre: String,
    val rating: String,
    val runtime: String,
    val kind: String,
    val posterUrl: String,
    val openUrl: String
)

/**
 * Zero-token 1v1 comparison side fetched from free Wikipedia REST summaries.
 */
data class ComparisonSideItem(
    val title: String,
    val summary: String,
    val imageUrl: String,
    val sourceUrl: String,
    val highlights: List<String>
)

/**
 * Zero-token lyrics preview fetched from free LRCLIB API.
 */
data class LyricsSnippetItem(
    val trackName: String,
    val artistName: String,
    val albumName: String,
    val lines: List<String>,
    val synced: Boolean
)

/**
 * Zero-token GitHub repository quick-reference metadata.
 */
data class GitHubRepoMeta(
    val fullName: String,
    val description: String,
    val stars: Int,
    val forks: Int,
    val language: String,
    val license: String,
    val updatedDate: String,
    val htmlUrl: String
)

/**
 * Fokk AI Intelligence Aggregator — multi-source, ranked, cross-corroborated web intelligence.
 *
 * Sources & Methodology:
 *   1. Google News RSS — real-time headlines from verified newsrooms (zero API key).
 *   2. Bing News RSS — complementary news feed for coverage depth.
 *   3. DuckDuckGo HTML — broad web search with strict domain reputation filtering.
 *   4. DuckDuckGo Instant Answer — encyclopedia-grade quick facts (no API key).
 *   5. Wikipedia Full-Text — encyclopedic context for people, places, organisations.
 *   6. Live Structured Feeds — real-time APIs: Frankfurter ECB (FX), CoinGecko (crypto),
 *      Open-Meteo (weather), ESPNcricinfo + ESPN scoreboards (sports scores).
 *
 * Quality Architecture:
 *   - Reputable domain whitelist: sources from known editorial outlets ranked first.
 *   - Blocked domain blacklist: tabloids, rumor farms, e-commerce, and Q&A spam filtered out.
 *   - Parallel fetch with per-provider circuit breakers (cooldown on 429/403).
 *   - Source deduplication by domain + semantic title similarity.
 *   - Contradiction detection: sources marked SUPPORTS / PARTIAL / CONTRADICTS.
 *   - Freshness bias: live/today queries use 90s cache TTL, others use 5m TTL.
 */
object FokkSearchAggregator {

    private const val USER_AGENT = "Mozilla/5.0 (Linux; Android 10; K) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0.0.0 Mobile Safari/537.36"
    private const val CONNECT_TIMEOUT_MS = 3500
    private const val READ_TIMEOUT_MS = 4500
    private const val SEARCH_CACHE_TTL_MS = 5 * 60 * 1000L

    private data class CachedSearchEntry(val results: List<CorroboratedSource>, val cachedAtMs: Long)

    private val searchCache: MutableMap<String, CachedSearchEntry> = Collections.synchronizedMap(
        object : LinkedHashMap<String, CachedSearchEntry>(64, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, CachedSearchEntry>?): Boolean = size > 60
        }
    )

    private val providerCooldownUntil = ConcurrentHashMap<String, Long>()
    private val gnewsCursor = AtomicInteger(0)
    // Conservative sliding-window guards so TinyFish (30 RPM limit) stays strictly a rare backup.
    private val tinyFishSearchHitsMs = Collections.synchronizedList(mutableListOf<Long>())
    private val tinyFishFetchHitsMs = Collections.synchronizedList(mutableListOf<Long>())

    private fun tryAcquireTinyFishSlot(bucket: MutableList<Long>, maxPerMinute: Int): Boolean {
        val now = System.currentTimeMillis()
        synchronized(bucket) {
            bucket.removeAll { now - it >= 60_000L }
            if (bucket.size >= maxPerMinute) return false
            bucket.add(now)
            return true
        }
    }

    private fun isProviderReady(providerId: String): Boolean {
        val until = providerCooldownUntil[providerId] ?: return true
        return System.currentTimeMillis() >= until
    }

    private fun markProviderCooldown(providerId: String, httpCode: Int) {
        val durationMs = when (httpCode) {
            401, 402, 403, 432 -> 60 * 60 * 1000L // 1 hour on invalid/exhausted plan
            429 -> 2 * 60 * 1000L // 2 minutes on transient rate limit
            else -> 60 * 1000L
        }
        providerCooldownUntil[providerId] = System.currentTimeMillis() + durationMs
    }

    private val BLOCKED_DOMAINS = setOf(
        // Meta/search engines — never useful as sources
        "duckduckgo.com", "bing.com", "google.com", "msn.com", "yahoo.com",
        // Social bookmarking / Q&A spam
        "wn.com", "article.wn.com", "powerpopradio.com", "whopostedwhat.com",
        "pressreader.com", "pinterest.com", "quora.com", "brainly.com",
        "brainly.in", "chegg.com", "scribd.com", "slideshare.net",
        "answers.com", "ask.com",
        // E-commerce & non-sports auction houses (never news sources)
        "ebay.com", "amazon.com", "aliexpress.com", "walmart.com",
        "etsy.com", "flipkart.com", "meesho.com",
        "liveauctioneers.com", "invaluable.com", "sothebys.com", "christies.com",
        // Football rumor farms & clickbait/AI-slop aggregators
        "sportslens.com", "footballtransfers.com", "givemesport.com", "sportsmole.co.uk",
        "caughtoffside.com", "hitc.com", "tbrfootball.com", "nowarsenal.com",
        "dailycannon.com", "footballinsider247.com", "ghanasoccernet.com", "soccersouls.com",
        "tribuna.com", "fabrizio-romano-fan.com", "esportport.com",
        "kickscore.com", "kickscore.net", "kickscore.co.uk", "kickscore.org", "kickscore.io",
        "vitalfootball.co.uk", "footballwhispers.com", "howpremium.com",
        // Gossip & tabloid clickbait
        "thesun.co.uk", "dailystar.co.uk", "express.co.uk", "dailymail.co.uk",
        "mirror.co.uk", "ok.co.uk", "heatworld.com", "tmz.com",
        // Quiz / clickbait / UGC listicle spam (never reliable advisory or factual sources)
        "opinionstage.com", "lemon8-app.com", "buzzfeed.com", "playbuzz.com",
        "quotev.com", "proprofs.com", "sporcle.com", "ranker.com",
        // B2B data scraping & library-guide meta pages
        "cbinsights.com", "rocketreach.co", "zoominfo.com", "crunchbase.com",
        "fixthecourt.com", "libguides.com",
        // Fan wikis (too often inaccurate for factual queries)
        "fandom.com", "sportskeeda.com",
        // Paywalled-but-snippeted / thin lyrics-farm / SEO song-finder spam
        "medium.com", "similarsongfinder.com", "loibaihathay.com",
        "searchsongs.net", "searchsongs.com", "searchsongs.org",
        "songtell.com", "songsense.io", "explainsong.com",
        "tuneinsights.com", "meaningof.io", "oldtimemusic.com"
    )

    private val ACRONYM_MAP = mapOf(
        "gk" to "goalkeeper",
        "gks" to "goalkeepers",
        "cb" to "centre-back",
        "cbs" to "centre-backs",
        "rb" to "right-back",
        "lb" to "left-back",
        "cmf" to "central midfielder",
        "dmf" to "defensive midfielder",
        "amf" to "attacking midfielder",
        "st" to "striker",
        "cf" to "centre forward",
        "pm" to "prime minister",
        "cm" to "chief minister",
        "ceo" to "chief executive officer",
        "cfo" to "chief financial officer",
        "cto" to "chief technology officer",
        "potus" to "president",
        "vp" to "vice president",
        "mp" to "member of parliament",
        "mla" to "member of legislative assembly"
    )

    private val SOCIAL_DOMAINS = setOf(
        "reddit.com", "x.com", "twitter.com", "bsky.app", "threads.net", "threads.com",
        "instagram.com", "facebook.com", "youtube.com", "youtu.be", "tiktok.com", "linkedin.com"
    )

    // Governing and competition bodies can establish formal rulings/statements.
    private val AUTHORITATIVE_SPORTS_DOMAINS = setOf(
        "premierleague.com", "pgmol.com", "thefa.com", "uefa.com", "fifa.com"
    )

    private val REPUTABLE_DOMAINS = setOf(
        // Wire services & global broadcast
        "reuters.com", "apnews.com", "afp.com",
        // UK
        "bbc.com", "bbc.co.uk", "theguardian.com", "thetimes.com", "thetimes.co.uk",
        "independent.co.uk", "telegraph.co.uk", "ft.com", "sky.com", "news.sky.com",
        "skysports.com", "thestandard.co.uk", "lbc.co.uk", "channel4.com",
        // US
        "nytimes.com", "washingtonpost.com", "wsj.com", "bloomberg.com",
        "economist.com", "npr.org", "pbs.org", "cnn.com", "abcnews.go.com",
        "cbsnews.com", "nbcnews.com", "politico.com", "politico.eu", "axios.com",
        "forbes.com", "theverge.com", "techcrunch.com", "arstechnica.com", "wired.com",
        "theathletic.com", "espn.com", "time.com", "theatlantic.com",
        // Canada
        "cbc.ca", "ctvnews.ca", "globalnews.ca", "nationalpost.com", "thestar.com",
        // Australia & New Zealand
        "abc.net.au", "smh.com.au", "theage.com.au", "sbs.com.au", "9news.com.au",
        "rnz.co.nz", "nzherald.co.nz", "stuff.co.nz", "newsroom.co.nz", "thespinoff.co.nz",
        // Ireland
        "rte.ie", "irishtimes.com", "independent.ie", "thejournal.ie", "the42.ie",
        "siliconrepublic.com",
        // France
        "lemonde.fr", "lefigaro.fr", "liberation.fr", "lesechos.fr", "francetvinfo.fr",
        "rfi.fr", "lequipe.fr", "sciencesetavenir.fr", "numerama.com", "france24.com",
        // Germany
        "spiegel.de", "zeit.de", "sueddeutsche.de", "faz.net", "tagesschau.de",
        "sportschau.de", "kicker.de", "heise.de", "golem.de", "t3n.de", "dw.com",
        // Netherlands
        "nos.nl", "nrc.nl", "volkskrant.nl", "nu.nl", "dutchnews.nl", "nltimes.nl",
        // Spain & Italy
        "elpais.com", "elmundo.es", "rtve.es", "lavanguardia.com", "marca.com",
        "corriere.it", "repubblica.it", "ansa.it",
        // Japan
        "nhk.or.jp", "asahi.com", "mainichi.jp", "japantimes.co.jp", "japantoday.com",
        "asia.nikkei.com", "itmedia.co.jp", "gigazine.net", "soranews24.com",
        // South Korea
        "koreaherald.com", "koreatimes.co.kr", "koreajoongangdaily.joins.com",
        "en.yna.co.kr", "english.hani.co.kr", "chosun.com", "zdnet.co.kr",
        // Singapore & Southeast Asia
        "straitstimes.com", "channelnewsasia.com", "businesstimes.com.sg",
        "asiaone.com", "mothership.sg", "techinasia.com", "vulcanpost.com",
        // Middle East & Global International
        "aljazeera.com", "euronews.com", "scmp.com", "thenationalnews.com",
        "gulfnews.com", "khaleejtimes.com", "english.alarabiya.net", "arabianbusiness.com",
        // South Africa
        "dailymaverick.co.za", "news24.com", "mg.co.za", "ewn.co.za",
        "timeslive.co.za", "businesstech.co.za", "mybroadband.co.za", "techcentral.co.za",
        // Brazil & Mexico
        "folha.uol.com.br", "estadao.com.br", "g1.globo.com", "ge.globo.com",
        "uol.com.br", "agenciabrasil.ebc.com.br", "canaltech.com.br", "tecnoblog.net",
        "eluniversal.com.mx", "elfinanciero.com.mx", "jornada.com.mx", "milenio.com",
        "proceso.com.mx", "animalpolitico.com", "mexiconewsdaily.com", "xataka.com.mx",
        // India
        "thehindu.com", "indianexpress.com", "ndtv.com", "hindustantimes.com",
        "livemint.com", "economictimes.indiatimes.com", "timesofindia.indiatimes.com",
        "deccanherald.com", "indiatoday.in", "firstpost.com", "theprint.in",
        "moneycontrol.com", "inc42.com", "scroll.in", "thewire.in",
        // Global Gaming & Entertainment (matches News Briefing editions)
        "ign.com", "espncricinfo.com",
        // Additional UK / US Briefing Outlets
        "standard.co.uk", "skynews.com",
        // Science & Medicine
        "nature.com", "science.org", "thelancet.com", "nejm.org",
        "pubmed.ncbi.nlm.nih.gov", "who.int", "un.org", "cdc.gov",
        "arxiv.org", "ieee.org", "acm.org", "sciencedirect.com",
        "springer.com", "wiley.com", "nber.org", "oecd.org",
        "worldbank.org", "imf.org",
        // Official Technical Standards, Docs, Payments & Global Travel/Architecture/Cinema Guides
        "rfc-editor.org", "datatracker.ietf.org", "developer.mozilla.org",
        "docs.python.org", "kotlinlang.org", "nps.gov",
        "npci.org.in", "rbi.org.in", "support.apple.com", "developer.apple.com",
        "nationalgeographic.com", "lonelyplanet.com", "japan-guide.com",
        "tabelog.com", "livejapan.com", "gotokyo.org", "timeout.jp", "matcha-jp.com",
        "earthtrekkers.com", "visitseoul.net", "english.visitkorea.or.kr", "english.seoul.go.kr",
        "sagradafamilia.org", "alhambra-patronato.es", "spain.info", "barcelonaturisme.com",
        "cnc.fr", "cinematheque.fr", "allocine.fr", "telerama.fr", "cahiersducinema.com",
        // Film, Music & Entertainment Reference
        "imdb.com", "rottentomatoes.com", "metacritic.com", "boxofficemojo.com",
        "the-numbers.com", "variety.com", "hollywoodreporter.com", "deadline.com",
        "indiewire.com", "empireonline.com", "rogerebert.com", "justwatch.com",
        "collider.com", "screenrant.com", "rollingstone.com", "billboard.com",
        "pitchfork.com", "songfacts.com", "genius.com", "allmusic.com", "nme.com",
        // Independent Hardware & Lab Testing Authorities (first-party brand domains are boosted dynamically)
        "gsmarena.com", "nanoreview.net", "tomsguide.com", "tomshardware.com",
        "cnet.com", "pcmag.com", "androidauthority.com", "9to5mac.com",
        "macrumors.com", "rtings.com", "notebookcheck.net", "dxomark.com",
        // Reference
        "en.wikipedia.org", "britannica.com",
        // Finance & Markets
        "cnbc.com", "marketwatch.com", "seekingalpha.com"
    )

    private val FUNCTIONAL_STOP_WORDS = setOf(
        "a", "about", "above", "after", "again", "against", "all", "am", "an", "and", "any", "are", "aren't", "aren",
        "as", "at", "be", "because", "been", "before", "being", "below", "between", "both", "but", "by",
        "can", "can't", "cannot", "could", "couldn't", "couldn", "did", "didn't", "didn", "do", "does", "doesn't", "doesn", "doing",
        "don't", "don", "down", "during", "each", "few", "for", "from", "further", "had", "hadn't", "hadn", "has", "hasn't", "hasn",
        "have", "haven't", "haven", "having", "he", "he'd", "he'll", "he's", "her", "here", "here's", "hers", "herself",
        "him", "himself", "his", "how", "how's", "i", "i'd", "i'll", "i'm", "i've", "if", "in", "into", "is",
        "isn't", "isn", "it", "it's", "its", "itself", "let's", "me", "more", "most", "mustn't", "mustn", "my", "myself", "no",
        "nor", "not", "of", "off", "on", "once", "only", "or", "other", "ought", "our", "ours", "ourselves",
        "out", "over", "own", "same", "shan't", "shan", "she", "she'd", "she'll", "she's", "should", "shouldn't", "shouldn", "so",
        "some", "such", "than", "that", "that's", "the", "their", "theirs", "them", "themselves", "then", "there",
        "there's", "these", "they", "they'd", "they'll", "they're", "they've", "this", "those", "through", "to",
        "too", "under", "until", "up", "very", "was", "wasn't", "wasn", "we", "we'd", "we'll", "we're", "we've", "were",
        "weren't", "weren", "what", "what's", "when", "when's", "where", "where's", "which", "while", "who", "who's", "whom",
        "why", "why's", "with", "won't", "won", "would", "wouldn't", "wouldn", "you", "you'd", "you'll", "you're", "you've", "your",
        "yours", "yourself", "yourselves", "tell", "explain", "summarize", "page", "article", "post", "posted",
        "brief", "give", "just", "make", "made", "said", "says", "like", "part",
        "ok", "okay", "alright", "yes", "yeah", "no", "nah", "nope", "well", "any",
        "sure", "right", "cool", "thanks", "thank", "btw", "actually", "really", "wait"
    )

    fun isFunctionalStopWord(term: String): Boolean {
        return FUNCTIONAL_STOP_WORDS.contains(term.lowercase(Locale.ROOT))
    }

    /**
     * Generic words that describe asking for content or advice rather than naming a concrete
     * subject. They let open-ended turns avoid catalog/web lookups on raw conversational text.
     */
    private val OPEN_REQUEST_GENERIC_WORDS = setOf(
        "want", "wanna", "wish", "would", "like", "love", "need", "please", "pls", "hey", "hi", "hello",
        "some", "any", "something", "anything", "stuff", "thing", "things",
        "good", "great", "nice", "cool", "fun", "funny", "interesting", "best", "better", "top",
        "new", "fresh", "recommend", "recommended", "recommendation", "recommendations",
        "suggest", "suggestion", "suggestions", "give", "show", "tell", "find", "play", "put",
        "listen", "listening", "hear", "hearing", "music", "song", "songs", "track", "tracks",
        "tune", "tunes", "playlist", "playlists", "audio", "sound", "sounds", "vibe", "vibes",
        "mood", "moods", "day", "time", "life", "right", "now", "today", "tonight",
        "currently", "current", "trending", "popular", "chart", "charts", "weekly", "daily",
        "week", "month", "year", "sad", "happy", "romantic", "party", "workout", "gym",
        "study", "studying", "focus", "relax", "relaxing", "sleep", "sleepy", "chill", "upbeat",
        "energetic", "motivational", "motivation", "latest", "famous", "iconic", "similar",
        "vocalist", "vocalists", "singer", "singers", "artist", "artists", "band", "bands",
        "composer", "composers", "director", "directors", "actor", "actors", "actress", "actresses",
        "hero", "heroine", "soundtrack", "soundtracks", "tracklist", "discography", "filmography",
        "watchlist", "lyrics", "video", "videos", "full", "audio", "meaning", "cast",
        "movie", "movies", "film", "films", "cinema", "hindi", "telugu", "tamil", "english",
        "malayalam", "kannada", "marathi", "punjabi", "bengali", "bollywood", "tollywood", "kollywood"
    )

    internal fun hasConcreteDiscoverySubject(query: String): Boolean {
        val tokens = query.lowercase(Locale.ROOT)
            .split(Regex("""[^\p{L}\p{N}']+"""))
            .map { it.trim('\'', '’') }
            .filter { it.isNotBlank() }
        if (tokens.isEmpty()) return false
        return tokens.any { tok ->
            tok !in OPEN_REQUEST_GENERIC_WORDS && !isFunctionalStopWord(tok)
        }
    }

    /** True for open-ended music requests such as "I want to listen to some music". */
    internal fun isOpenEndedMusicRequest(query: String): Boolean {
        val q = query.lowercase(Locale.ROOT).replace(Regex("""\s+"""), " ").trim()
        if (q.isBlank()) return false
        if (Regex("""\b(?:this|that|these|those)\s+(?:song|track|album|playlist|artist|page|video)\b""").containsMatchIn(q)) return false
        val hasMusicCue = Regex("""\b(?:music|songs?|tracks?|tunes?|playlists?|something\s+to\s+(?:listen|play)|dj)\b""").containsMatchIn(q)
        if (!hasMusicCue) return false
        if (hasConcreteDiscoverySubject(q)) return false
        return Regex("""\b(?:want|wanna|wish|would\s+like|like\s+to|need|give|play|put\s+on|listen|hear|suggest|recommend|find|some|any|what\s+should)\b|^(?:music|songs?|tracks?)\b""").containsMatchIn(q)
    }

    /** True for open-ended personal-advice questions with no concrete subject or live fact. */
    internal fun isOpenEndedAdviceQuery(query: String): Boolean {
        val q = query.lowercase(Locale.ROOT).replace(Regex("""\s+"""), " ").trim()
        if (q.isBlank() || hasConcreteDiscoverySubject(q)) return false
        return Regex("""\b(?:what\s+(?:is\s+the\s+)?(?:best|good|great)\s+thing|what\s+should\s+i\s+do|what\s+can\s+i\s+do|how\s+(?:should|can)\s+i\s+spend|something\s+(?:fun|interesting|productive|relaxing|useful)\s+to\s+do|give\s+me\s+(?:some\s+)?(?:ideas?|advice|suggestions?)|any\s+(?:ideas?|suggestions?|advice))\b""").containsMatchIn(q)
    }

    internal fun isOpenEndedDiscoveryOrAdviceQuery(query: String): Boolean =
        isOpenEndedMusicRequest(query) || isOpenEndedAdviceQuery(query)

    /** True when a catalog lookup carries a real entity (artist, title, album, creator, franchise). */
    internal fun hasConcreteMusicCatalogSubject(query: String): Boolean {
        val tokens = query.lowercase(Locale.ROOT)
            .replace(Regex("""['’]s\b"""), " ")
            .split(Regex("""[^\p{L}\p{N}']+"""))
            .map { it.trim('\'', '’') }
            .filter { it.length >= 2 && !isFunctionalStopWord(it) && !it.all { c -> c.isDigit() } }
        if (tokens.isEmpty()) return false
        return tokens.any { it !in OPEN_REQUEST_GENERIC_WORDS }
    }

    fun isBlockedDomain(domain: String): Boolean {
        val d = domain.lowercase(Locale.ROOT).removePrefix("www.")
        if (d.isBlank()) return true
        return BLOCKED_DOMAINS.any { blocked -> d == blocked || d.endsWith(".$blocked") }
    }

    /**
     * Universal detector for retail/e-commerce store pages (e.g. Shopify storefronts,
     * "Official Store" product listings, cart/checkout URLs) so research/editorial
     * strips never promote shop pages unless the user explicitly asks to buy/shop.
     */
    fun isEcommerceOrStoreResult(title: String, url: String, domain: String = ""): Boolean {
        val d = domain.lowercase(Locale.ROOT).removePrefix("www.")
        val u = url.lowercase(Locale.ROOT)
        val t = title.lowercase(Locale.ROOT)
        if (d.endsWith(".myshopify.com") || d.startsWith("shop.") || d.startsWith("store.")) return true
        if (Regex("""/(?:products?|collections?|cart|checkout|shop-all|add-to-cart)(?:/|$|\?)""").containsMatchIn(u)) return true
        if (Regex("""\b(?:official\s+store|online\s+store|online\s+shop|add\s+to\s+cart|shop\s+now|free\s+shipping\s+on\s+orders|buy\s+now\s+at)\b""").containsMatchIn(t)) return true
        return false
    }

    /**
     * Detects non-English articles (e.g. Vietnamese lyrics sites, German music reviews) so English
     * research/discovery strips never fill up with foreign-language pages the user didn't request.
     */
    fun isLikelyForeignLanguageResult(title: String, snippet: String, query: String): Boolean {
        val qHasNonAscii = query.any { it.code > 127 }
        if (qHasNonAscii) return false
        val qLow = query.lowercase(Locale.ROOT)
        if (Regex("""\b(?:in\s+(?:german|french|spanish|vietnamese|korean|japanese|chinese|hindi|tamil|telugu|arabic|russian|portuguese|italian)|translate|lyrics\s+in)\b""").containsMatchIn(qLow)) {
            return false
        }
        val combined = "$title $snippet"
        // Strong foreign-language script or phrasing markers (general multilingual signals across ES/PT/FR/IT/DE/VI)
        if (Regex("""(?i)\b(?:lời\s+bài\s+hát|thông\s+tin\s+bài\s+hát|của\s+the|songanalyse|tiefenanalyse|deutung|nicht\s+als|bản\s+anthem|und\s+die|der\s+das|les\s+meilleurs|por\s+qué|cómo\s+funciona|ciencia\s+ficci[oó]n|pel[ií]culas?|mejores\s+(?:pel[ií]culas?|series|juegos)|estrenos|tr[aá]iler\s+(?:en\s+espa[ñn]ol|oficial)|resumen\s+de|rese[ñn]a|cr[ií]tica\s+de|melhores\s+filmes?|nouveaut[eé]s|bande[\s-]annonce|meilleurs\s+films?|die\s+besten\s+filme?|filmkritik|ausblick)\b""").containsMatchIn(combined)) {
            return true
        }
        if (combined.contains("„") && combined.contains("“")) return true
        val foreignDiacritics = combined.count { it in "ăâđêôơưĂÂĐÊÔƠƯáàảãạắằẳẵặấầẩẫậéèẻẽẹếềểễệíìỉĩịóòỏõọốồổỗộớờởỡợúùủũụứừửữựýỳỷỹỵñÑçÇ" }
        if (foreignDiacritics >= 4) return true
        return false
    }

    /**
     * Detects retrospective / past-year-titled articles (e.g. "Year in Review: Our Top Stories of 2024")
     * even when a crawler or feed stamps them with a current-year date.
     */
    fun isStalePastYearTitledArticle(title: String, url: String, currentYear: Int): Boolean {
        val hay = "$title $url"
        val retrospectiveRx = Regex(
            """(?i)\b(?:year[\s-]+in[\s-]+review|(?:best|top)\s+(?:(?:\d+\s+)?[\p{L}\-]+\s+){0,2}of|biggest\s+(?:[\p{L}\-]+\s+){0,2}of|look\s+back\s+at|highlights?\s+of|recap\s+of|in\s+review)\b[^0-9\n]{0,24}\b(20\d{2})\b|\b(20\d{2})\s+(?:year[\s-]+in[\s-]+review|in\s+review|highlights?\s+recap)\b"""
        )
        val retroMatch = retrospectiveRx.find(hay)
        if (retroMatch != null) {
            val retroYr = (retroMatch.groupValues[1].ifBlank { retroMatch.groupValues[2] }).toIntOrNull()
            if (retroYr != null && retroYr < currentYear && !Regex("""\b$currentYear\b""").containsMatchIn(title)) {
                return true
            }
        }
        val titleYears = Regex("""\b(20[0-2]\d)\b""").findAll(title).mapNotNull { it.groupValues[1].toIntOrNull() }.toList()
        if (titleYears.isNotEmpty() && titleYears.none { it >= currentYear - 1 } && titleYears.all { it <= currentYear - 2 }) {
            return true
        }
        return false
    }

    private val MULTI_PART_CCTLDS = setOf(
        "co", "com", "org", "net", "edu", "ac", "gov", "gob", "gouv", "govt", "go", "ne", "or", "nic", "mil", "gv"
    )

    internal fun registrableDomainLabel(domain: String): String {
        val parts = domain.lowercase(Locale.ROOT)
            .removePrefix("www.")
            .removePrefix("m.")
            .removePrefix("mobile.")
            .trim('.')
            .split('.')
            .filter { it.isNotBlank() }
        if (parts.isEmpty()) return ""
        if (parts.size == 1) return parts[0]
        // Handle country multi-part suffixes like toyota.co.jp, gov.in, bbc.co.uk, uol.com.br
        val idx = if (parts.size >= 3 && parts.last().length == 2 && parts[parts.size - 2] in MULTI_PART_CCTLDS) {
            parts.size - 3
        } else {
            parts.size - 2
        }
        return parts.getOrElse(idx) { parts[0] }
    }

    internal fun isOfficialInstitutionDomain(domain: String): Boolean {
        val d = domain.lowercase(Locale.ROOT).removePrefix("www.").trim('.')
        return Regex(
            """(?:\.(?:gov|edu|int|mil)$|\.(?:gov|gob|gouv|govt|edu|ac)\.[a-z]{2,3}$|\.go\.(?:jp|kr|id|th|ke|tz|ug)$|\.nic\.in$|\.gv\.at$|\.admin\.ch$|\.europa\.eu$)"""
        ).containsMatchIn(d)
    }

    private val SEO_SCRAPER_LABEL_RX = Regex(
        """^(?:(?:compare|specs?|versus)[a-z0-9\-]{2,}|(?:phones?|mobiles?|gadgets?|devices?|laptops?|cars?|bikes?|gpus?|cpus?|movies?|films?)(?:data|specs?|db|list|zone|tips|rank|vs)|(?:top\d+|best\d+)[a-z0-9\-]*|(?:queen|king|daily|smart|easy|best|top|quick|mega|super|ultra)(?:tips|tricks|hacks|picks|lists?))$|(?:^|-)(?:vs|versus)(?:-|$)|(?:specs?|compare|versus)(?:tab|tabs|sheet|data|vs|finder|picker|hub|arena|rank)$"""
    )

    internal fun isLowAuthorityBlogDomain(domain: String): Boolean {
        val d = domain.lowercase(Locale.ROOT).removePrefix("www.")
        if (d.endsWith(".blogspot.com") || d.endsWith(".tistory.com") || d.endsWith(".wordpress.com") ||
            d == "blogspot.com" || d == "tistory.com" || d == "tumblr.com" ||
            Regex("""(?:^|-)tickets?\.""").containsMatchIn(d)
        ) return true
        // Never penalize recognized reputable, official institution, or social domains
        if (isReputableDomain(d) || isOfficialInstitutionDomain(d) || isSocialDomain(d)) return false
        val label = registrableDomainLabel(d)
        if (label.isBlank()) return false
        if (d.count { it == '-' } >= 3) return true
        return SEO_SCRAPER_LABEL_RX.containsMatchIn(label)
    }

    internal fun extractFirstPartyBrandRoots(
        comparisonEntities: List<String>,
        focalEntityPhrases: List<String>,
        subjectKeywords: List<String>
    ): Set<String> {
        val genericWords = setOf(
            "pro", "max", "ultra", "plus", "mini", "lite", "air", "edge", "note", "fold", "flip",
            "series", "edition", "model", "gen", "new", "best", "top", "compare", "comparison",
            "vs", "versus", "price", "specs", "spec", "review", "camera", "battery", "chip",
            "chipset", "display", "phone", "phones", "laptop", "laptops", "watch", "cars", "car",
            "bike", "movie", "movies", "film", "films", "show", "shows", "news", "latest", "today",
            "update", "updates", "release", "releases", "india", "global", "world", "official"
        )
        val roots = mutableSetOf<String>()
        fun addLeadToken(raw: String, minLen: Int) {
            val tok = raw.lowercase(Locale.ROOT)
                .split(Regex("""[^\p{L}\p{N}]+"""))
                .firstOrNull { it.isNotBlank() } ?: return
            if (tok.length >= minLen && tok.any(Char::isLetter) && tok !in genericWords && !isFunctionalStopWord(tok)) {
                roots.add(tok)
            }
        }
        comparisonEntities.forEach { addLeadToken(it, 3) }
        focalEntityPhrases.forEach { addLeadToken(it, 4) }
        if (roots.isEmpty()) {
            subjectKeywords.take(2).forEach { kw ->
                val clean = kw.lowercase(Locale.ROOT)
                if (clean.length >= 4 && clean.any(Char::isLetter) && clean !in genericWords && !isFunctionalStopWord(clean)) {
                    roots.add(clean)
                }
            }
        }
        return roots
    }

    internal fun isFirstPartyEntityDomain(domain: String, brandRoots: Set<String>): Boolean {
        if (brandRoots.isEmpty()) return false
        val d = domain.lowercase(Locale.ROOT).removePrefix("www.")
        if (isSocialDomain(d)) return false
        val label = registrableDomainLabel(d)
        return label.isNotBlank() && label in brandRoots
    }

    private val CONSENSUS_SPEC_RX = Regex(
        """(?i)\b(\d+(?:\.\d+)?)\s*(mp|mah|ghz|khz|hz|gb|tb|nm|nits|wh|hp|kw|fps|w)\b|\b(\d+(?:\.\d+)?)\s*[x×]\s*(?:optical(?:\s+zoom)?|zoom)\b"""
    )

    internal fun extractConsensusSpecPairs(text: String): Set<Pair<String, String>> {
        if (text.isBlank()) return emptySet()
        val out = mutableSetOf<Pair<String, String>>()
        CONSENSUS_SPEC_RX.findAll(text).forEach { m ->
            if (m.groupValues[1].isNotBlank()) {
                val num = m.groupValues[1].trimEnd('0').trimEnd('.').ifBlank { m.groupValues[1] }
                val unit = m.groupValues[2].lowercase(Locale.ROOT)
                out.add(unit to num)
            } else if (m.groupValues[3].isNotBlank()) {
                val num = m.groupValues[3].trimEnd('0').trimEnd('.').ifBlank { m.groupValues[3] }
                out.add("optx" to num)
            }
        }
        return out
    }

    fun isSocialDomain(domain: String): Boolean {
        val d = domain.lowercase(Locale.ROOT).removePrefix("www.")
        return SOCIAL_DOMAINS.any { s -> d == s || d.endsWith(".$s") }
    }

    /**
     * Returns true when a URL points to a bare social-media account profile/channel rather than
     * a specific post, article, thread, or video — prevents reposting accounts (e.g. an aggregator's
     * profile page) from leaking into factual context sources.
     */
    fun isBareSocialProfileUrl(url: String): Boolean {
        val raw = url.trim()
        if (raw.isBlank()) return false
        val uri = runCatching { java.net.URI(raw) }.getOrNull() ?: return false
        val host = uri.host?.lowercase(Locale.ROOT)?.removePrefix("www.")?.removePrefix("mobile.") ?: return false
        val segs = uri.path.orEmpty().trim('/').split('/').filter { it.isNotBlank() }.map { it.lowercase(Locale.ROOT) }
        if (segs.isEmpty()) return isSocialDomain(host)
        return when {
            host == "x.com" || host == "twitter.com" || host.endsWith(".x.com") || host.endsWith(".twitter.com") -> {
                if (segs.contains("status")) return false
                val reserved = setOf("home", "explore", "search", "i", "intent", "share", "settings", "hashtag", "notifications", "messages", "compose")
                if (segs[0] in reserved) return false
                segs.size == 1 || (segs.size == 2 && segs[1] in setOf("with_replies", "media", "likes", "highlights", "following", "followers", "lists", "articles"))
            }
            host == "instagram.com" || host.endsWith(".instagram.com") -> {
                if (segs[0] in setOf("p", "reel", "reels", "tv", "stories")) return false
                segs.size == 1 || (segs.size == 2 && segs[1] in setOf("reels", "tagged", "saved", "following", "followers"))
            }
            host == "threads.net" || host == "threads.com" || host.endsWith(".threads.net") || host.endsWith(".threads.com") -> {
                !segs.contains("post") && segs.size <= 2
            }
            host == "tiktok.com" || host.endsWith(".tiktok.com") -> {
                segs.size == 1 && segs[0].startsWith("@")
            }
            host == "bsky.app" -> {
                segs.size == 2 && segs[0] == "profile"
            }
            host == "facebook.com" || host.endsWith(".facebook.com") -> {
                if (segs[0] in setOf("watch", "events", "groups", "share", "story.php", "permalink.php", "photo.php", "reel")) return false
                if (segs.size >= 3 && segs[1] in setOf("posts", "videos", "photos")) return false
                segs.size == 1 || (segs.size == 2 && segs[1] in setOf("posts", "about", "photos", "videos", "reels"))
            }
            host == "reddit.com" || host.endsWith(".reddit.com") -> {
                segs.size == 2 && segs[0] in setOf("u", "user", "r")
            }
            else -> false
        }
    }

    /**
     * Strips metadata headers (Author, Posted, replies, URLs, hashtags) from an extracted social
     * post context while keeping any same-author thread continuation inside the focal caption.
     */
    fun extractFocalSocialCaption(rawContext: String): String {
        if (rawContext.isBlank()) return ""
        val stopIdx = rawContext.indexOf("Unverified User Replies", ignoreCase = true)
        val body = if (stopIdx >= 0) rawContext.substring(0, stopIdx) else rawContext
        val skipLineRx = Regex("""^(?:(?:author|posted|posted-by-account|channel|link card|community note|visual description|media label|account type signal|has embedded media|author thread continuation|visible image clues|active page context|attached document)\s*:?|(?:views?|replies|reposts?|likes?|bookmarks?|translate post|see translation|see more|show more|read more|relevant|view quotes|follow|following|followers)\s*$)""", RegexOption.IGNORE_CASE)
        val lines = body.lines()
            .map { it.trim() }
            .map { if (it.startsWith("- ")) it.removePrefix("- ").trim() else it }
            .filter { line ->
                line.length >= 8 &&
                    !skipLineRx.containsMatchIn(line) &&
                    !line.startsWith("@") &&
                    !line.startsWith("http", ignoreCase = true) &&
                    !line.startsWith("[Visual / media post", ignoreCase = true)
            }
            .map { it.replace(Regex("""https?://\S+"""), " ").replace(Regex("""@\w+"""), " ").replace(Regex("""#\S+"""), " ").replace(Regex("""\s+"""), " ").trim() }
            .filter { it.length >= 8 }
        return lines.take(5).joinToString(" ").trim().take(520)
    }

    /**
     * Universally detects parody, satire, meme, commentary, or unofficial fan-account framing from
     * account headers, platform labels, subreddit/flair hints, and explicit caption hashtags —
     * avoids falsely matching serious news articles that merely discuss satire or parody claims.
     */
    fun detectSocialAccountNature(
        pageContext: String,
        pageTitle: String = "",
        pageHost: String = "",
        pageUrl: String = ""
    ): String? {
        val hLow = pageHost.lowercase(Locale.ROOT)
        if (!isSocialDomain(hLow) && !pageContext.contains("Account Type Signal:", ignoreCase = true)) return null
        val cueRx = Regex(
            """\b(?:parody(?:\s+account)?|satire|satirical|spoof|meme\s+account|meme\s+page|fan\s+account|fan\s+page|unofficial\s+fan|not\s+affiliated|commentary\s+account|shitpost(?:ing)?|circlejerk|troll\s+account|joke\s+account|fake\s+account|humor\s+account|humour\s+account)\b""",
            RegexOption.IGNORE_CASE
        )
        val authorLines = Regex("""(?im)^(?:Author|Account|Account Type Signal|Posted-By-Account)\s*:\s*([^\n]+)$""")
            .findAll(pageContext)
            .map { it.groupValues[1].trim() }
            .toList()
        for (line in authorLines) {
            cueRx.find(line)?.let { m ->
                return "Account label/name contains '${m.value}' — treat as likely parody, satire, commentary, or unofficial fan content rather than an official/verified statement."
            }
        }
        if (hLow.contains("reddit.com")) {
            val uLow = pageUrl.lowercase(Locale.ROOT)
            if (Regex("""/r/(?:[a-z0-9_]*(?:circlejerk|okbuddy|memes?|dankmemes|shitpost|funny|satire)[a-z0-9_]*)/""").containsMatchIn(uLow)) {
                return "Subreddit is a humor/meme/satire community — verify any factual claim independently before treating it as real news."
            }
            if (Regex("""\[(?:satire|parody|meme|shitpost|humor|humour|joke|fake)\]""", RegexOption.IGNORE_CASE).containsMatchIn("$pageTitle $pageContext")) {
                return "Post carries a humor/satire/meme flair — do not explain jokes literally as real news."
            }
        }
        val stopIdx = pageContext.indexOf("Unverified User Replies", ignoreCase = true)
        val focalBody = if (stopIdx >= 0) pageContext.substring(0, stopIdx) else pageContext
        val tagMatch = Regex("""#(?:parody|satire|satirical|shitpost|sarcasm|meme|spoof|joke)\b""", RegexOption.IGNORE_CASE).find(focalBody)
        if (tagMatch != null) {
            return "Focal post includes '${tagMatch.value}' — treat it as likely humor, sarcasm, or satire unless primary sources confirm otherwise."
        }
        return null
    }

    /**
     * Extracts words belonging to a social post's author line (name + @handle) so aggregator/reposter
     * handles never satisfy relevance for unrelated articles from the same publisher.
     */
    fun extractSocialAuthorTokens(rawContext: String, focalCaption: String = ""): Set<String> {
        val authorLine = Regex("""(?im)^Author:\s*([^\n]+)$""").find(rawContext)?.groupValues?.get(1).orEmpty()
        if (authorLine.isBlank()) return emptySet()
        val captionTokens = focalCaption.lowercase(Locale.ROOT)
            .split(Regex("""[^\p{L}\p{N}]+"""))
            .filter { it.length >= 3 }
            .toSet()
        val genericKeep = setOf("news", "official", "daily", "times", "post", "world")
        return authorLine.lowercase(Locale.ROOT)
            .split(Regex("""[^\p{L}\p{N}]+"""))
            .filter { tok -> tok.length >= 3 && tok !in captionTokens && tok !in genericKeep && !isFunctionalStopWord(tok) }
            .toSet()
    }

    /**
     * Universally extracts concrete multi-word proper-noun entity phrases (people, clubs, organizations,
     * places, products, works) from focal prose — works across sports, politics, cinema, science, and business.
     */
    fun extractNamedEntityPhrases(
        text: String,
        excludeTerms: Set<String> = emptySet(),
        maxEntities: Int = 3
    ): List<String> {
        if (text.isBlank()) return emptyList()
        val cleaned = text
            .replace(Regex("""https?://\S+"""), " ")
            .replace(Regex("""@\w+"""), " ")
            .replace(Regex("""#\S+"""), " ")
            .replace(Regex("""[*_`"\[\]]"""), " ")
            .replace(Regex("""\s+"""), " ")
            .trim()
        val excl = excludeTerms.map { it.lowercase(Locale.ROOT) }.filter { it.length >= 2 }.toSet()
        val leadNoise = setOf(
            "the", "this", "that", "these", "those", "breaking", "exclusive", "official", "watch",
            "just", "update", "report", "news", "video", "photo", "image", "today", "tonight",
            "yesterday", "monday", "tuesday", "wednesday", "thursday", "friday", "saturday", "sunday",
            "january", "february", "march", "april", "may", "june", "july", "august", "september",
            "october", "november", "december", "jan", "feb", "mar", "apr", "jun", "jul", "aug", "sep", "oct", "nov", "dec",
            "new", "old", "big", "top", "best", "first", "last", "next", "after", "before", "during",
            "since", "until", "when", "while", "where", "what", "which", "who", "how", "why", "here", "there"
        )
        val connectors = setOf("de", "del", "da", "di", "la", "le", "van", "von", "der", "den", "dos", "das", "al", "bin", "ibn", "of")
        val suffixes = setOf("jr", "jr.", "sr", "sr.", "ii", "iii", "iv")
        val trailingGeneric = setOf(
            "shirt", "jersey", "kit", "post", "video", "clip", "photo", "image", "story", "news",
            "report", "speech", "interview", "deal", "contract", "bill", "law", "match", "game",
            "season", "cup", "league", "tour", "movie", "film", "song", "album", "book", "break",
            "winter", "summer", "spring", "autumn", "fall", "national", "team", "fans", "star", "boss",
            "club", "company", "party", "government", "president", "minister", "coach", "manager",
            "player", "winger", "defender", "striker", "midfielder", "goalkeeper", "partner", "wife", "husband"
        )
        val phraseRx = Regex("""\b(\p{Lu}[\p{L}'’.\-]{1,22}(?:\s+(?:(?:de|del|da|di|la|le|van|von|der|den|dos|das|al|bin|ibn|of)\s+)?\p{Lu}[\p{L}'’.\-]{1,22}){1,3})\b""")
        val out = mutableListOf<String>()
        val seenLower = mutableSetOf<String>()
        for (m in phraseRx.findAll(cleaned)) {
            var words = m.groupValues[1].trim().split(Regex("""\s+""")).toMutableList()
            while (words.size >= 2 && words.first().lowercase(Locale.ROOT).trimEnd('.', '’', '\'') in leadNoise) {
                words.removeAt(0)
            }
            while (words.size >= 2 && words.last().lowercase(Locale.ROOT).trimEnd('.', '’', '\'') in trailingGeneric) {
                words.removeAt(words.lastIndex)
            }
            while (words.size >= 2 && words.last().lowercase(Locale.ROOT) in connectors) {
                words.removeAt(words.lastIndex)
            }
            // Strip possessive 's on trailing words
            words = words.mapIndexed { idx, w ->
                if (idx == words.lastIndex) w.replace(Regex("""['’]s$"""), "") else w
            }.toMutableList()
            if (words.size < 2) continue
            // Reject generic all-caps scream headlines
            if (words.all { it.length >= 3 && it == it.uppercase(Locale.ROOT) && it !in setOf("FC", "AC", "SC", "CF", "UK", "US", "USA", "UN", "EU", "AI", "CEO", "GTA") }) continue
            val meaningful = words.map { it.lowercase(Locale.ROOT).trimEnd('.', '’', '\'') }
                .filter { it.length >= 2 && it !in connectors && it !in suffixes && !isFunctionalStopWord(it) }
            if (meaningful.size < 2) continue
            if (meaningful.all { it in excl }) continue
            val phrase = words.joinToString(" ").trim()
            val key = phrase.lowercase(Locale.ROOT)
            if (key.length in 5..52 && seenLower.add(key)) {
                out.add(phrase)
                if (out.size >= maxEntities) break
            }
        }
        return out
    }

    fun isReputableDomain(domain: String): Boolean {
        val d = domain.lowercase(Locale.ROOT).removePrefix("www.")
        if (isOfficialInstitutionDomain(d)) return true
        return REPUTABLE_DOMAINS.any { rep -> d == rep || d.endsWith(".$rep") }
    }

    private fun isAuthoritativeSportsDomain(domain: String): Boolean {
        val d = domain.lowercase(Locale.ROOT).removePrefix("www.")
        return AUTHORITATIVE_SPORTS_DOMAINS.any { trusted -> d == trusted || d.endsWith(".$trusted") }
    }

    fun cleanPublisherName(domain: String): String {
        val d = domain.lowercase(Locale.ROOT).removePrefix("www.")
        return when {
            d.contains("reddit.com") -> "Reddit"
            d.contains("x.com") || d.contains("twitter.com") -> "X"
            d.contains("bsky.app") -> "Bluesky"
            d.contains("threads.net") || d.contains("threads.com") -> "Threads"
            d.contains("linkedin.com") -> "LinkedIn"
            d.contains("instagram.com") -> "Instagram"
            d.contains("facebook.com") -> "Facebook"
            d.contains("youtube.com") || d.contains("youtu.be") -> "YouTube"
            d.contains("tiktok.com") -> "TikTok"
            d.contains("independent.co.uk") -> "The Independent"
            d.contains("thetimes.com") || d.contains("thetimes.co.uk") -> "The Times"
            d.contains("thestandard.co.uk") -> "The Standard"
            d.contains("theguardian.com") -> "The Guardian"
            d.contains("skysports.com") -> "Sky Sports"
            d.contains("sky.com") -> "Sky News"
            d.contains("bbc.com") || d.contains("bbc.co.uk") -> "BBC News"
            d.contains("nytimes.com") -> "NY Times"
            d.contains("washingtonpost.com") -> "Washington Post"
            d.contains("herzindagi.com") -> "HerZindagi"
            d.contains("indianexpress.com") -> "Indian Express"
            d.contains("indulgexpress.com") -> "Indulge Express"
            d.contains("thehindu.com") -> "The Hindu"
            d.contains("hindustantimes.com") -> "Hindustan Times"
            d.contains("timesofindia") || d.contains("indiatimes.com") -> "Times of India"
            d.contains("ndtv.com") -> "NDTV"
            d.contains("livemint.com") -> "Mint"
            d.contains("moneycontrol.com") -> "Moneycontrol"
            d.contains("ufc.com") -> "UFC"
            d.contains("sherdog.com") -> "Sherdog"
            d.contains("tapology.com") -> "Tapology"
            d.contains("mmajunkie") -> "MMA Junkie"
            d.contains("music.apple.com") -> "Apple Music"
            d.contains("rollingstone.com") -> "Rolling Stone"
            d.contains("reuters.com") -> "Reuters"
            d.contains("apnews.com") -> "AP News"
            d.contains("bloomberg.com") -> "Bloomberg"
            d.contains("ft.com") -> "Financial Times"
            d.contains("economist.com") -> "The Economist"
            d.contains("wsj.com") -> "Wall Street Journal"
            d.contains("theathletic.com") -> "The Athletic"
            d.contains("telegraph.co.uk") -> "The Telegraph"
            d.contains("lbc.co.uk") -> "LBC"
            d.contains("npr.org") -> "NPR"
            d.contains("cnn.com") -> "CNN"
            d.contains("politico.") -> "Politico"
            d.contains("theverge.com") -> "The Verge"
            d.contains("techcrunch.com") -> "TechCrunch"
            d.contains("arstechnica.com") -> "Ars Technica"
            d.contains("wikipedia.org") -> "Wikipedia"
            d.contains("sagradafamilia.org") -> "Sagrada Familia"
            d.contains("alhambra-patronato.es") -> "Alhambra"
            d.contains("npci.org.in") -> "NPCI"
            d.contains("support.apple.com") -> "Apple Support"
            d.contains("tabelog.com") -> "Tabelog"
            d.contains("livejapan.com") -> "Live Japan"
            d.contains("gotokyo.org") -> "Go Tokyo"
            d.contains("timeout.jp") -> "Time Out Tokyo"
            d.contains("matcha-jp.com") -> "MATCHA"
            d.contains("wikidata.org") -> "Wikidata"
            d.contains("hollywoodreporterindia") -> "THR India"
            d.contains("hollywoodreporter.com") -> "Hollywood Reporter"
            d.contains("rottentomatoes.com") -> "Rotten Tomatoes"
            d.contains("boxofficemojo.com") -> "Box Office Mojo"
            d.contains("movieweb.com") -> "MovieWeb"
            d.contains("screenrant.com") -> "Screen Rant"
            d.contains("netflixlife.com") -> "Netflix Life"
            d.contains("collider.com") -> "Collider"
            d.contains("variety.com") -> "Variety"
            d.contains("deadline.com") -> "Deadline"
            d.contains("imdb.com") -> "IMDb"
            d.contains("cbr.com") -> "CBR"
            d.contains("ign.com") -> "IGN"
            d.contains("britannica.com") -> "Britannica"
            d.contains("billboard.com") -> "Billboard"
            d.contains("rollingstone.com") -> "Rolling Stone"
            d.contains("pitchfork.com") -> "Pitchfork"
            d.contains("genius.com") -> "Genius"
            d.contains("lrclib.net") -> "LRCLIB"
            d.contains("musixmatch.com") -> "Musixmatch"
            d.contains("songfacts.com") -> "Songfacts"
            d.contains("lyrics.com") -> "Lyrics.com"
            d.contains("polygon.com") -> "Polygon"
            d.contains("indiewire.com") -> "IndieWire"
            d.contains("gamespot.com") -> "GameSpot"
            d.contains("metacritic.com") -> "Metacritic"
            d.contains("goal.com") -> "Goal.com"
            d.contains("espncricinfo.com") -> "ESPNcricinfo"
            d.contains("espn.com") -> "ESPN"
            d.contains("cricbuzz.com") -> "Cricbuzz"
            d.contains("forbes.com") -> "Forbes"
            d.contains("time.com") -> "TIME"
            d.contains("people.com") -> "People"
            d.contains("azlyrics.com") -> "AZLyrics"
            d.contains("djmag.com") -> "DJ Mag"
            d.contains("bleacherreport.com") -> "Bleacher Report"
            d.contains("transfermarkt.") -> "Transfermarkt"
            d.contains("themoviedb.org") -> "TMDB"
            d.contains("letterboxd.com") -> "Letterboxd"
            d.contains("goodreads.com") -> "Goodreads"
            d.contains("justwatch.com") -> "JustWatch"
            d.contains("netflix.com") -> "Netflix"
            d.contains("primevideo.com") || d.contains("amazon.") -> "Prime Video"
            d.contains("max.com") || d.contains("hbomax.com") -> "Max"
            d.contains("disneyplus.com") -> "Disney+"
            d.contains("hotstar.com") -> "JioHotstar"
            d.contains("tv.apple.com") -> "Apple TV+"
            d.contains("hulu.com") -> "Hulu"
            d.contains("peacocktv.com") -> "Peacock"
            d.contains("paramountplus.com") -> "Paramount+"
            d.contains("crunchyroll.com") -> "Crunchyroll"
            d.contains("spotify.com") -> "Spotify"
            d.contains("steampowered.com") -> "Steam"
            d.contains("yahoo.com") -> "Yahoo News"
            else -> {
                val parts = d.split(".")
                val blogHostRoots = setOf("wordpress", "blogspot", "substack", "tistory", "tumblr")
                val secondLevel = setOf("co", "com", "org", "gov", "net", "ac", "edu")
                val genericWrapperTlds = setOf(
                    "info", "site", "online", "store", "shop", "page", "link", "click",
                    "email", "host", "cloud", "space", "blog", "wiki", "buzz", "work",
                    "best", "cool", "zone", "life"
                )
                val sld = if (parts.size >= 2) parts[parts.size - 2] else d
                val tld = parts.lastOrNull().orEmpty()
                val root = if (parts.size >= 3 && sld in blogHostRoots) {
                    parts.first().replace(Regex("""[-_]+"""), " ").trim()
                } else if (parts.size >= 3 && secondLevel.contains(sld)) {
                    parts[parts.size - 3]
                } else if (parts.size >= 2 && sld !in secondLevel && sld !in blogHostRoots && tld.length >= 4 && tld !in genericWrapperTlds) {
                    "$sld $tld"
                } else if (parts.size >= 2) {
                    sld
                } else {
                    d
                }
                root.split(Regex("""[-_\s]+"""))
                    .filter { it.isNotBlank() }
                    .joinToString(" ") { w ->
                        val wLow = w.lowercase(Locale.ROOT)
                        when {
                            w.length == 2 && w.all { it.isLetter() } && wLow !in setOf("go", "my", "to", "in", "on", "of", "by", "at", "up", "no") ->
                                w.uppercase(Locale.ROOT)
                            w.length >= 10 && w.all { it.isLetter() } ->
                                OrynQueryRouter.humanizeDomainSlug(w)
                            else -> w.replaceFirstChar { it.uppercase() }
                        }
                    }
            }
        }
    }

    /**
     * Advanced Universal Search Query Formulator:
     * Strips conversational filler, extracts core substantive keywords without dropping
     * short terms, and generates multi-faceted natural and distilled search queries.
     */
    private fun fetchLiveStructuredFeeds(query: String): List<CorroboratedSource> {
        val out = mutableListOf<CorroboratedSource>()
        val qLower = query.lowercase(Locale.ROOT)

        // 1. Live Currency Conversion (Frankfurter ECB API — 0 API keys)
        val fxMatch = Regex("""\b(\d+(?:\.\d+)?)?\s*([a-z]{3})\s+(?:to|in|into|vs)\s+([a-z]{3})\b""", RegexOption.IGNORE_CASE).find(query)
        val validCurrencies = setOf("USD", "EUR", "GBP", "INR", "JPY", "AUD", "CAD", "CHF", "CNY", "SGD", "AED", "SAR", "KRW", "BRL", "MXN")
        if (fxMatch != null) {
            val amount = fxMatch.groupValues[1].toDoubleOrNull() ?: 1.0
            val from = fxMatch.groupValues[2].uppercase(Locale.US)
            val to = fxMatch.groupValues[3].uppercase(Locale.US)
            if (from in validCurrencies && to in validCurrencies && from != to) {
                runCatching {
                    val conn = (URL("https://api.frankfurter.app/latest?amount=$amount&from=$from&to=$to").openConnection() as HttpURLConnection).apply {
                        connectTimeout = 2500
                        readTimeout = 2500
                    }
                    if (conn.responseCode == 200) {
                        val json = JSONObject(conn.inputStream.bufferedReader().use { it.readText() })
                        val date = json.optString("date", "Today")
                        val converted = json.optJSONObject("rates")?.optDouble(to, Double.NaN)
                        if (converted != null && !converted.isNaN()) {
                            out.add(
                                CorroboratedSource(
                                    title = "Live Exchange Rate: $amount $from = $converted $to",
                                    url = "https://www.frankfurter.app/",
                                    domain = "frankfurter.app",
                                    snippet = "Official ECB reference rate ($date): $amount $from = $converted $to.",
                                    sourceType = "FACT_DB",
                                    timestamp = "Today"
                                )
                            )
                        }
                    }
                    conn.disconnect()
                }
            }
        }

        // 2. Live Crypto Price (CoinGecko — 0 API keys)
        val cryptoMap = mapOf(
            "bitcoin" to "bitcoin", "btc" to "bitcoin",
            "ethereum" to "ethereum", "eth" to "ethereum",
            "solana" to "solana", "sol" to "solana",
            "dogecoin" to "dogecoin", "doge" to "dogecoin",
            "xrp" to "ripple", "ripple" to "ripple"
        )
        if (Regex("""\b(price|rate|value|worth|usd|inr)\b""").containsMatchIn(qLower)) {
            val matchedCoin = cryptoMap.entries.firstOrNull { (k, _) -> Regex("""\b$k\b""").containsMatchIn(qLower) }?.value
            if (matchedCoin != null) {
                runCatching {
                    val vs = if (qLower.contains("inr")) "usd,inr" else "usd"
                    val conn = (URL("https://api.coingecko.com/api/v3/simple/price?ids=$matchedCoin&vs_currencies=$vs&include_24hr_change=true").openConnection() as HttpURLConnection).apply {
                        connectTimeout = 2500
                        readTimeout = 2500
                    }
                    if (conn.responseCode == 200) {
                        val json = JSONObject(conn.inputStream.bufferedReader().use { it.readText() }).optJSONObject(matchedCoin)
                        if (json != null) {
                            val usd = json.optDouble("usd", Double.NaN)
                            val chg = json.optDouble("usd_24h_change", Double.NaN)
                            val inr = if (json.has("inr")) json.optDouble("inr", Double.NaN) else Double.NaN
                            if (!usd.isNaN()) {
                                val chgStr = if (!chg.isNaN()) String.format(Locale.US, " (24h: %+.2f%%)", chg) else ""
                                val inrStr = if (!inr.isNaN()) " / ₹$inr INR" else ""
                                out.add(
                                    CorroboratedSource(
                                        title = "Live ${matchedCoin.replaceFirstChar { it.uppercase() }} Price",
                                        url = "https://www.coingecko.com/en/coins/$matchedCoin",
                                        domain = "coingecko.com",
                                        snippet = "Live price: \$$usd USD$inrStr$chgStr.",
                                        sourceType = "FACT_DB",
                                        timestamp = "Today"
                                    )
                                )
                            }
                        }
                    }
                    conn.disconnect()
                }
            }
        }

        // 3. Live Weather (Open-Meteo — 0 API keys)
        if (Regex("""\b(weather|temperature|forecast|rain|humidity)\b""").containsMatchIn(qLower) &&
            !Regex("""\b(my hometown|my city|near me|here)\b""").containsMatchIn(qLower)
        ) {
            val cityCandidate = query
                .replace(Regex("""(?i)\b(what|is|the|current|live|today|todays|today's|weather|temperature|forecast|rain|humidity|in|at|for|of|now|right)\b"""), " ")
                .replace(Regex("""[?!.,]+"""), " ")
                .replace(Regex("""\s+"""), " ")
                .trim()
            if (cityCandidate.length in 2..40) {
                runCatching {
                    val geoConn = (URL("https://geocoding-api.open-meteo.com/v1/search?name=${Uri.encode(cityCandidate)}&count=1&language=en&format=json").openConnection() as HttpURLConnection).apply {
                        connectTimeout = 2500
                        readTimeout = 2500
                    }
                    if (geoConn.responseCode == 200) {
                        val geoArr = JSONObject(geoConn.inputStream.bufferedReader().use { it.readText() }).optJSONArray("results")
                        val place = geoArr?.optJSONObject(0)
                        if (place != null) {
                            val lat = place.optDouble("latitude")
                            val lon = place.optDouble("longitude")
                            val placeName = listOfNotNull(
                                place.optString("name").takeIf { it.isNotBlank() },
                                place.optString("country").takeIf { it.isNotBlank() }
                            ).joinToString(", ")
                            val wxConn = (URL("https://api.open-meteo.com/v1/forecast?latitude=$lat&longitude=$lon&current=temperature_2m,relative_humidity_2m,apparent_temperature,wind_speed_10m&daily=temperature_2m_max,temperature_2m_min,precipitation_probability_max&forecast_days=2&timezone=auto").openConnection() as HttpURLConnection).apply {
                                connectTimeout = 2500
                                readTimeout = 2500
                            }
                            if (wxConn.responseCode == 200) {
                                val wx = JSONObject(wxConn.inputStream.bufferedReader().use { it.readText() })
                                val cur = wx.optJSONObject("current")
                                val daily = wx.optJSONObject("daily")
                                if (cur != null) {
                                    val temp = cur.optDouble("temperature_2m")
                                    val feels = cur.optDouble("apparent_temperature")
                                    val hum = cur.optInt("relative_humidity_2m")
                                    val wind = cur.optDouble("wind_speed_10m")
                                    val hi = daily?.optJSONArray("temperature_2m_max")?.optDouble(0)
                                    val lo = daily?.optJSONArray("temperature_2m_min")?.optDouble(0)
                                    val rainProb = daily?.optJSONArray("precipitation_probability_max")?.optInt(0)
                                    val hiLo = if (hi != null && lo != null) " Today High/Low: ${hi}°C / ${lo}°C." else ""
                                    val rainStr = if (rainProb != null) " Rain chance: ${rainProb}%." else ""
                                    out.add(
                                        CorroboratedSource(
                                            title = "Live Weather in $placeName",
                                            url = "https://open-meteo.com/",
                                            domain = "open-meteo.com",
                                            snippet = "Current: ${temp}°C (feels like ${feels}°C), Humidity: ${hum}%, Wind: ${wind} km/h.$hiLo$rainStr",
                                            sourceType = "FACT_DB",
                                            timestamp = "Today"
                                        )
                                    )
                                }
                            }
                            wxConn.disconnect()
                        }
                    }
                    geoConn.disconnect()
                }
            }
        }
        // 4. Live Sports Scoreboard (ESPNcricinfo RSS + ESPN Scoreboards — 0 API keys)
        if (shouldFetchLiveSportsScoreboard(qLower)) {
            if (Regex("""\b(cricket|ipl|t20|odi|test|india|pakistan|australia|england|nz|new zealand|south africa|live sports|sports scores|match results)\b""").containsMatchIn(qLower)) {
                runCatching {
                    val cricConn = (URL("https://www.espncricinfo.com/rss/livescores.xml").openConnection() as HttpURLConnection).apply {
                        connectTimeout = 2500
                        readTimeout = 2500
                        setRequestProperty("User-Agent", USER_AGENT)
                    }
                    if (cricConn.responseCode == 200) {
                        val xml = cricConn.inputStream.bufferedReader(StandardCharsets.UTF_8).use { it.readText() }
                        val items = Regex("<item>(.*?)</item>", RegexOption.DOT_MATCHES_ALL).findAll(xml)
                            .mapNotNull { m ->
                                val t = Regex("<title>(.*?)</title>", RegexOption.DOT_MATCHES_ALL).find(m.groupValues[1])?.groupValues?.get(1)
                                t?.let { cleanHtmlText(it) }?.takeIf { it.isNotBlank() }
                            }
                            .distinct()
                            .take(8)
                            .toList()
                        val pubMatch = Regex("<pubDate>(.*?)</pubDate>", RegexOption.DOT_MATCHES_ALL).find(xml)?.groupValues?.get(1)?.trim().orEmpty()
                        val snippetText = if (items.isNotEmpty()) {
                            "Live/Current Cricket Scoreboard (ESPNcricinfo): " + items.joinToString(" | ")
                        } else {
                            "No live cricket matches currently listed on ESPNcricinfo live scoreboard. Do NOT invent or guess any scores."
                        }
                        out.add(
                            CorroboratedSource(
                                title = "ESPNcricinfo Live Cricket Scores",
                                url = "https://www.espncricinfo.com/live-cricket-score",
                                domain = "espncricinfo.com",
                                snippet = snippetText,
                                sourceType = "FACT_DB",
                                timestamp = pubMatch.ifBlank { "Today" }
                            )
                        )
                    }
                    cricConn.disconnect()
                }
            }

            val wantsMatchWindow = Regex("""\b(recent|last|latest|previous|next|upcoming|fixture|fixtures|schedule|match|matches|result|results)\b""").containsMatchIn(qLower)
            val espnDateFmt = java.text.SimpleDateFormat("yyyyMMdd", Locale.US).apply {
                timeZone = java.util.TimeZone.getTimeZone("UTC")
            }
            val nowMsForWindow = System.currentTimeMillis()
            val windowSuffix = if (wantsMatchWindow) {
                val startStr = espnDateFmt.format(java.util.Date(nowMsForWindow - 10L * 86_400_000L))
                val endStr = espnDateFmt.format(java.util.Date(nowMsForWindow + 7L * 86_400_000L))
                "?dates=$startStr-$endStr"
            } else ""

            val feeds = mutableListOf<Triple<String, String, String>>()
            val isGenericLiveSports = Regex("""\b(sports scores|live sports|match results|today'?s matches)\b""").containsMatchIn(qLower)
            val espnLeagueCatalog = listOf(
                Triple("Premier League", "soccer/eng.1", Regex("""\b(premier league|epl|english football)\b""")),
                Triple("La Liga", "soccer/esp.1", Regex("""\b(la liga|spanish football)\b""")),
                Triple("Bundesliga", "soccer/ger.1", Regex("""\b(bundesliga|german football)\b""")),
                Triple("Serie A", "soccer/ita.1", Regex("""\b(serie a|italian football)\b""")),
                Triple("Ligue 1", "soccer/fra.1", Regex("""\b(ligue 1|french football)\b""")),
                Triple("Champions League", "soccer/uefa.champions", Regex("""\b(champions league|ucl|uefa)\b""")),
                Triple("MLS", "soccer/usa.1", Regex("""\b(mls|major league soccer)\b""")),
                Triple("ISL", "soccer/ind.1", Regex("""\b(isl|indian super league|indian football)\b""")),
                Triple("NBA", "basketball/nba", Regex("""\b(nba|basketball)\b""")),
                Triple("WNBA", "basketball/wnba", Regex("""\b(wnba)\b""")),
                Triple("NFL", "football/nfl", Regex("""\b(nfl|super bowl|american football)\b""")),
                Triple("MLB", "baseball/mlb", Regex("""\b(mlb|baseball|world series)\b""")),
                Triple("NHL", "hockey/nhl", Regex("""\b(nhl|ice hockey|stanley cup)\b""")),
                Triple("UFC", "mma/ufc", Regex("""\b(ufc|mma)\b""")),
                Triple("F1", "racing/f1", Regex("""\b(f1|formula\s*1|grand prix)\b"""))
            )
            val isGenericFootball = Regex("""\b(football|soccer)\b""").containsMatchIn(qLower) && !Regex("""\b(nfl|american football)\b""").containsMatchIn(qLower)
            espnLeagueCatalog.forEach { (leagueName, sportPath, pattern) ->
                val includeGeneric = (isGenericLiveSports && leagueName in setOf("Premier League", "La Liga", "NBA", "NFL", "Champions League")) ||
                    (isGenericFootball && leagueName in setOf("Premier League", "La Liga", "Champions League"))
                if (pattern.containsMatchIn(qLower) || includeGeneric) {
                    val useWindow = sportPath.startsWith("soccer/")
                    val ep = "https://site.api.espn.com/apis/site/v2/sports/$sportPath/scoreboard${if (useWindow) windowSuffix else ""}"
                    val webPath = if (sportPath.startsWith("soccer/")) "soccer/scoreboard/_/league/${sportPath.substringAfter("/")}" else "${sportPath.substringAfter("/")}/scoreboard"
                    feeds.add(Triple(leagueName, ep, "https://www.espn.com/$webPath"))
                }
            }
            val nowMs = System.currentTimeMillis()
            val isoFmt = java.text.SimpleDateFormat("yyyy-MM-dd'T'HH:mm", Locale.US).apply {
                timeZone = java.util.TimeZone.getTimeZone("UTC")
            }
            val scoreboardStopwords = setOf(
                "score", "scores", "scoreboard", "match", "matches", "fixture", "fixtures",
                "schedule", "result", "results", "live", "sports", "today", "tonight", "yesterday",
                "next", "last", "recent", "latest", "upcoming", "game", "games", "playing",
                "premier", "league", "champions", "football", "soccer", "basketball", "cricket",
                "standings", "table", "when", "what", "who", "did", "win", "won", "the", "for", "show"
            )
            val queriedEntityTerms = Regex("""[a-z0-9]+""").findAll(qLower)
                .map { it.value }
                .filter { it.length >= 3 && it !in scoreboardStopwords }
                .distinct()
                .toList()
            feeds.take(6).forEach { (leagueName, ep, webUrl) ->
                runCatching {
                    val conn = (URL(ep).openConnection() as HttpURLConnection).apply {
                        connectTimeout = 2200
                        readTimeout = 2200
                        setRequestProperty("User-Agent", USER_AGENT)
                    }
                    if (conn.responseCode == 200) {
                        val events = JSONObject(conn.inputStream.bufferedReader().use { it.readText() }).optJSONArray("events")
                        val lines = mutableListOf<String>()
                        val clubMatchedLines = mutableListOf<String>()
                        if (events != null) {
                            val maxScan = if (wantsMatchWindow) minOf(events.length(), 40) else minOf(events.length(), 8)
                            for (i in 0 until maxScan) {
                                val ev = events.optJSONObject(i) ?: continue
                                // Guard against historical/archived ESPN tournaments: skip events >10 days old
                                val evDateStr = ev.optString("date", "")
                                if (evDateStr.length >= 16) {
                                    val evMs = runCatching { isoFmt.parse(evDateStr.take(16))?.time }.getOrNull()
                                    if (evMs != null && (nowMs - evMs) > 10L * 86_400_000L) continue
                                }
                                val comp = ev.optJSONArray("competitions")?.optJSONObject(0) ?: continue
                                val statusType = comp.optJSONObject("status")?.optJSONObject("type")
                                val statusDesc = statusType?.optString("shortDetail", "").orEmpty()
                                val comps = comp.optJSONArray("competitors") ?: continue
                                if (comps.length() >= 2) {
                                    val c0 = comps.optJSONObject(0) ?: continue
                                    val c1 = comps.optJSONObject(1) ?: continue
                                    val t0 = c0.optJSONObject("team")?.optString("shortDisplayName", "").orEmpty()
                                        .ifBlank { c0.optJSONObject("team")?.optString("name", "Team A").orEmpty() }
                                    val t1 = c1.optJSONObject("team")?.optString("shortDisplayName", "").orEmpty()
                                        .ifBlank { c1.optJSONObject("team")?.optString("name", "Team B").orEmpty() }
                                    val s0 = c0.optString("score", "")
                                    val s1 = c1.optString("score", "")
                                    val scorePart = if (s0.isNotBlank() || s1.isNotBlank()) "$t0 $s0 - $s1 $t1" else "$t0 vs $t1"
                                    val datePrefix = if (evDateStr.length >= 10) "${evDateStr.take(10)} " else ""
                                    val line = if (statusDesc.isNotBlank()) "$datePrefix$scorePart ($statusDesc)" else "$datePrefix$scorePart"
                                    lines.add(line)
                                    val teamsLower = "${t0.lowercase(Locale.ROOT)} ${t1.lowercase(Locale.ROOT)}"
                                    if (queriedEntityTerms.isNotEmpty() && queriedEntityTerms.any { teamsLower.contains(it) }) {
                                        clubMatchedLines.add(line)
                                    }
                                }
                            }
                        }
                        val finalLines = if (queriedEntityTerms.isNotEmpty() && clubMatchedLines.isNotEmpty()) clubMatchedLines else lines
                        // Always emit a FACT_DB entry so AI is not left in silence:
                        val isUpcomingFixtureQuery = Regex("""\b(next|upcoming|schedule|scheduled|fixture|fixtures|when\s+(?:is|does|will))\b""").containsMatchIn(qLower)
                        if (finalLines.isNotEmpty() || !isUpcomingFixtureQuery) {
                            // If ESPN returns 0 current events, tell AI explicitly rather than letting it invent scores from memory.
                            val snippetText = if (finalLines.isNotEmpty()) finalLines.take(10).joinToString(" | ")
                            else "ESPN's scoreboard has no $leagueName matches in this window. Do NOT invent scores, opponents, goalscorers, or fixture dates from memory."
                            out.add(
                                CorroboratedSource(
                                    title = "ESPN Live $leagueName Scoreboard",
                                    url = webUrl,
                                    domain = "espn.com",
                                    snippet = snippetText,
                                    sourceType = "FACT_DB",
                                    timestamp = "Today"
                                )
                            )
                        }
                    }
                    conn.disconnect()
                }
            }

            // Free live ESPN /standings and /leaders JSON feeds (0 API keys — unlimited free tabular stats)
            val wantsStandings = Regex("""\b(standings?|points?\s+table|league\s+table|table|rankings?)\b""").containsMatchIn(qLower)
            val wantsLeaders = Regex("""\b(top\s+scorers?|scorers?|leaders?|golden\s+boot|most\s+(?:goals?|assists?|points?|rebounds?|yards?|touchdowns?|home\s+runs?)|stat\s+leaders?)\b""").containsMatchIn(qLower)
            if (wantsStandings || wantsLeaders) {
                val matchedLeagues = espnLeagueCatalog.filter { (_, sportPath, pattern) ->
                    pattern.containsMatchIn(qLower) && !sportPath.startsWith("mma/") && !sportPath.startsWith("racing/")
                }.ifEmpty {
                    if (isGenericFootball) espnLeagueCatalog.filter { it.first == "Premier League" } else emptyList()
                }.take(2)
                for ((leagueName, sportPath, _) in matchedLeagues) {
                    val webBase = if (sportPath.startsWith("soccer/")) "soccer" else sportPath.substringAfter("/")
                    if (wantsStandings) {
                        runCatching {
                            val stUrl = "https://site.api.espn.com/apis/v2/sports/$sportPath/standings"
                            val stConn = (URL(stUrl).openConnection() as HttpURLConnection).apply {
                                connectTimeout = 2500
                                readTimeout = 2800
                                setRequestProperty("User-Agent", USER_AGENT)
                            }
                            if (stConn.responseCode == 200) {
                                val root = JSONObject(stConn.inputStream.bufferedReader().use { it.readText() })
                                val groups = mutableListOf<Pair<String, org.json.JSONArray>>()
                                root.optJSONObject("standings")?.optJSONArray("entries")?.let {
                                    groups.add(leagueName to it)
                                }
                                root.optJSONArray("children")?.let { kids ->
                                    for (k in 0 until minOf(kids.length(), 2)) {
                                        val kid = kids.optJSONObject(k) ?: continue
                                        val gName = kid.optString("name", leagueName).ifBlank { leagueName }
                                        kid.optJSONObject("standings")?.optJSONArray("entries")?.let {
                                            groups.add(gName to it)
                                        }
                                    }
                                }
                                val tableBlocks = mutableListOf<String>()
                                val isSoccer = sportPath.startsWith("soccer/")
                                for ((gName, entries) in groups) {
                                    val rowLines = mutableListOf<String>()
                                    val maxRows = minOf(entries.length(), if (groups.size > 1) 8 else 12)
                                    for (i in 0 until maxRows) {
                                        val entry = entries.optJSONObject(i) ?: continue
                                        val team = entry.optJSONObject("team")?.optString("shortDisplayName", "").orEmpty()
                                            .ifBlank { entry.optJSONObject("team")?.optString("displayName", "").orEmpty() }
                                        if (team.isBlank()) continue
                                        val statMap = mutableMapOf<String, String>()
                                        entry.optJSONArray("stats")?.let { stats ->
                                            for (sIdx in 0 until stats.length()) {
                                                val st = stats.optJSONObject(sIdx) ?: continue
                                                val key = st.optString("name", "").lowercase(Locale.ROOT)
                                                val dv = st.optString("displayValue", "").trim()
                                                if (key.isNotBlank() && dv.isNotBlank()) statMap[key] = dv
                                            }
                                        }
                                        val rank = statMap["rank"] ?: "${i + 1}"
                                        if (isSoccer) {
                                            val gp = statMap["gamesplayed"] ?: "-"
                                            val w = statMap["wins"] ?: "-"
                                            val d = statMap["ties"] ?: "-"
                                            val l = statMap["losses"] ?: "-"
                                            val gd = statMap["pointdifferential"] ?: "-"
                                            val pts = statMap["points"] ?: "-"
                                            rowLines.add("$rank | $team | $gp | $w | $d | $l | $gd | $pts")
                                        } else {
                                            val w = statMap["wins"] ?: "-"
                                            val l = statMap["losses"] ?: "-"
                                            val pct = statMap["winpercent"] ?: statMap["points"] ?: "-"
                                            val gb = statMap["gamesbehind"] ?: statMap["pointdifferential"] ?: "-"
                                            rowLines.add("$rank | $team | $w | $l | $pct | $gb")
                                        }
                                    }
                                    if (rowLines.isNotEmpty()) {
                                        val hdr = if (isSoccer) "Rank | Team | GP | W | D | L | GD | PTS" else "Rank | Team | W | L | PCT/PTS | GB/DIFF"
                                        tableBlocks.add("[TABLE] $gName ($hdr) ; ${rowLines.joinToString(" ; ")}")
                                    }
                                }
                                if (tableBlocks.isNotEmpty()) {
                                    val webUrl = if (sportPath.startsWith("soccer/")) "https://www.espn.com/soccer/standings/_/league/${sportPath.substringAfter("/")}" else "https://www.espn.com/$webBase/standings"
                                    out.add(
                                        CorroboratedSource(
                                            title = "ESPN Live $leagueName Standings",
                                            url = webUrl,
                                            domain = "espn.com",
                                            snippet = tableBlocks.joinToString(" | ").take(2400),
                                            sourceType = "FACT_DB",
                                            timestamp = "Today"
                                        )
                                    )
                                }
                            }
                            stConn.disconnect()
                        }
                    }
                    if (wantsLeaders) {
                        runCatching {
                            val ldUrl = "https://site.api.espn.com/apis/site/v2/sports/$sportPath/leaders"
                            val ldConn = (URL(ldUrl).openConnection() as HttpURLConnection).apply {
                                connectTimeout = 2500
                                readTimeout = 2800
                                setRequestProperty("User-Agent", USER_AGENT)
                            }
                            if (ldConn.responseCode == 200) {
                                val root = JSONObject(ldConn.inputStream.bufferedReader().use { it.readText() })
                                val categories = root.optJSONArray("leaders")
                                val tableBlocks = mutableListOf<String>()
                                if (categories != null) {
                                    val maxCats = minOf(categories.length(), 3)
                                    for (cIdx in 0 until maxCats) {
                                        val cat = categories.optJSONObject(cIdx) ?: continue
                                        val catName = cat.optString("displayName", cat.optString("name", "Leaders")).trim()
                                        val items = cat.optJSONArray("leaders") ?: continue
                                        val rowLines = mutableListOf<String>()
                                        for (i in 0 until minOf(items.length(), 10)) {
                                            val item = items.optJSONObject(i) ?: continue
                                            val athlete = item.optJSONObject("athlete")?.optString("displayName", "").orEmpty()
                                            if (athlete.isBlank()) continue
                                            val team = item.optJSONObject("team")?.optString("shortDisplayName", "").orEmpty()
                                                .ifBlank { item.optJSONObject("team")?.optString("name", "").orEmpty() }
                                            val valStr = item.optString("displayValue", "").trim()
                                            if (valStr.isNotBlank()) {
                                                rowLines.add("${i + 1} | $athlete | ${team.ifBlank { "-" }} | $valStr")
                                            }
                                        }
                                        if (rowLines.isNotEmpty()) {
                                            tableBlocks.add("[TABLE] $catName (Rank | Player | Team | $catName) ; ${rowLines.joinToString(" ; ")}")
                                        }
                                    }
                                }
                                if (tableBlocks.isNotEmpty()) {
                                    val webUrl = if (sportPath.startsWith("soccer/")) "https://www.espn.com/soccer/stats/_/league/${sportPath.substringAfter("/")}" else "https://www.espn.com/$webBase/stats"
                                    out.add(
                                        CorroboratedSource(
                                            title = "ESPN Live $leagueName Stats Leaders",
                                            url = webUrl,
                                            domain = "espn.com",
                                            snippet = tableBlocks.joinToString(" | ").take(2400),
                                            sourceType = "FACT_DB",
                                            timestamp = "Today"
                                        )
                                    )
                                }
                            }
                            ldConn.disconnect()
                        }
                    }
                }
            }
        }
        return out
    }

    fun extractComparisonEntities(query: String): List<String> {
        val clean = query
            .replace(Regex("""[*_`"]"""), "")
            .replace(
                Regex("""\b([A-Z][\p{L}'’\-]{2,})['’]s\s+(?:previous|earlier|older|other|prior|last)\s+(?:epics?|films?|movies?|works?|projects?|albums?|books?|novels?|games?|shows?|series|entries)\b""", RegexOption.IGNORE_CASE),
                " "
            )
            .replace(Regex("""[?!.,;()]+"""), " ")
            .trim()
        val leadStripWords = setOf(
            "how", "what", "which", "who", "why", "when", "where", "does", "do", "did", "is", "are",
            "can", "could", "would", "should", "ok", "ook", "okay", "yes", "no", "like", "watch",
            "now", "leave", "say", "tell", "compare", "compared", "comparison", "versus", "vs",
            "between", "and", "or", "to", "with", "in", "of", "for", "on", "at", "from", "the", "a", "an",
            "better", "best", "prefer", "choose", "pick", "buy", "use", "me", "us", "please",
            "i", "im", "i'm", "love", "want", "one", "ones", "yeah", "yep", "sure"
        )
        fun cleanComparisonSide(rawSide: String): String {
            var s = rawSide.trim()
                // Strip leading command words (+ generic media/category noun) before stripping possessive creator prefix
                .replace(Regex("""^(?:compare|between|choose|pick|prefer|which\s+is\s+better\s*:?)\s+(?:(?:the\s+)?(?:movies?|films?|shows?|series|songs?|albums?|books?|phones?|laptops?|cars?)\s+)?""", RegexOption.IGNORE_CASE), "")
                // Strip leading possessive creator/brand prefix: "Christopher Nolan's the Odyssey" -> "the Odyssey"
                .replace(Regex("""^(?:[A-Z][\p{L}'’.\-]+\s+){0,2}[A-Z][\p{L}'’.\-]+['’]s\s+"""), "")
                // Also handle trailing clause like "— box office, IMDb rating..."
                .replace(Regex("""\s*[—–]\s*.*$"""), "")
                .replace(Regex("""\s+(?:which|what|who|box\s+office|imdb|rating|specs?|price|camera|battery|cinematography|for\s+an?)\b.*$""", RegexOption.IGNORE_CASE), "")
                .replace(Regex("""['’]s\b"""), "")
                .trim()
            val toks = s.split(Regex("""\s+"""))
                .dropWhile { it.lowercase(Locale.ROOT) in leadStripWords }
                .dropLastWhile { it.lowercase(Locale.ROOT) in leadStripWords }
            val joined = toks.joinToString(" ") { t ->
                if (t.length <= 2 && t.lowercase(Locale.ROOT) in setOf("of", "in", "to", "on", "at")) t
                else if (t.all { c -> c.isLowerCase() }) t.replaceFirstChar { it.titlecase(Locale.ROOT) }
                else t
            }.trim()
            // Keep leading "The " on film/work titles like "The Odyssey" when original started with "the"
            return if (Regex("""^the\s+""", RegexOption.IGNORE_CASE).containsMatchIn(s) && joined.isNotBlank() && !joined.startsWith("The ", ignoreCase = true)) {
                "The $joined"
            } else joined
        }

        // Priority 1: Explicit "A vs/versus/compared to B" split preserves exact multi-word titles & "Part 3",
        // while keeping embedded title "X vs Y" intact when paired via "and" (e.g. "Compare movie f1 and Ford vs Ferrari").
        val explicitSplit = Regex("""\s+(?:vs\.?|versus|compared\s+(?:to|with))\s+""", RegexOption.IGNORE_CASE).split(clean, limit = 3)
        if (explicitSplit.size >= 2) {
            if (explicitSplit.size == 2) {
                val leftCleaned = cleanComparisonSide(explicitSplit[0])
                val rightCleaned = cleanComparisonSide(explicitSplit[1])
                val leftAndSplit = Regex("""\s+and\s+""", RegexOption.IGNORE_CASE).split(leftCleaned)
                val rightAndSplit = Regex("""\s+and\s+""", RegexOption.IGNORE_CASE).split(rightCleaned)
                val rightWords = rightCleaned.split(Regex("""\s+""")).filter { it.isNotBlank() }
                val leftWords = leftCleaned.split(Regex("""\s+""")).filter { it.isNotBlank() }
                if (leftAndSplit.size >= 2 && rightWords.size in 1..2 && leftAndSplit.last().split(Regex("""\s+""")).size in 1..2) {
                    val ent1 = cleanComparisonSide(leftAndSplit.dropLast(1).joinToString(" and "))
                    val ent2 = "${cleanComparisonSide(leftAndSplit.last())} vs $rightCleaned".trim()
                    if (ent1.length >= 2 && ent2.length >= 5) return listOf(ent1, ent2)
                }
                if (rightAndSplit.size >= 2 && leftWords.size in 1..2 && rightAndSplit.first().split(Regex("""\s+""")).size in 1..2) {
                    val ent1 = "$leftCleaned vs ${cleanComparisonSide(rightAndSplit.first())}".trim()
                    val ent2 = cleanComparisonSide(rightAndSplit.drop(1).joinToString(" and "))
                    if (ent1.length >= 5 && ent2.length >= 2) return listOf(ent1, ent2)
                }
            }
            val pairEntities = explicitSplit.map(::cleanComparisonSide)
                .filter { it.length >= 2 }
                .distinctBy { it.lowercase(Locale.ROOT) }
            if (pairEntities.size >= 2) return pairEntities.take(3)
        }

        // Priority 2: "between A and B" or lowercase "like/prefer/compare/choose A and/or/vs B which is best..."
        Regex("""(?i)\bbetween\s+(.{2,60}?)\s+and\s+(.{2,60}?)(?:\s*[—–?!.,]|\s+(?:which|what|who|is|are|for|to\s+watch|to\s+buy|best|better)\b|$)""")
            .find(clean)?.let { bm ->
                val pairEntities = listOf(cleanComparisonSide(bm.groupValues[1]), cleanComparisonSide(bm.groupValues[2]))
                    .filter { it.length >= 2 }
                    .distinctBy { it.lowercase(Locale.ROOT) }
                if (pairEntities.size >= 2) return pairEntities.take(3)
            }
        Regex("""(?i)(?:^|between\s+|like\s+|prefer\s+|compare\s+|choose\s+)([a-z0-9][a-z0-9'’.\- ]{1,40}?)\s+(?:vs\.?|versus|or|and)\s+([a-z0-9][a-z0-9'’.\- ]{1,40}?)(?=\s*[—–]|\s+(?:which|what|who|is|are|for|to\s+watch|to\s+buy|best|better|box\s+office|rotten|imdb|rating|specs?|price)\b|$)""")
            .find(clean)?.let { pm ->
                val pairEntities = listOf(cleanComparisonSide(pm.groupValues[1]), cleanComparisonSide(pm.groupValues[2]))
                    .filter { it.length >= 2 }
                    .distinctBy { it.lowercase(Locale.ROOT) }
                if (pairEntities.size >= 2) return pairEntities.take(3)
            }

        val cleanNoPoss = clean.replace(Regex("""['’]s\b"""), "")
        val stopWords = setOf(
            "How", "What", "Which", "Who", "Why", "When", "Where", "Does", "Do", "Did", "Is", "Are",
            "Can", "Could", "Would", "Should", "Ok", "Ook", "Okay", "Yes", "No", "Like", "Watch",
            "Now", "Leave", "Say", "Tell", "Compare", "Compared", "Comparison", "Versus", "Current",
            "Performance", "Statistically", "Stats", "Other", "Premier", "League", "Wingers",
            "Players", "Between", "And", "Or", "To", "With", "In", "Of", "For", "On", "At", "From",
            "Better", "Best", "Previous", "Earlier", "Older", "Epic", "Epics", "Story", "Parts"
        )
        val entities = mutableListOf<String>()
        val nameRegex = Regex("""\b((?:The\s+)?[A-Z\p{Lu}][\p{L}0-9.\-]+(?:\s+(?:Jr\.?|Sr\.?|of|the|and|part|\d+|[A-Z\p{Lu}][\p{L}0-9.\-]+)){0,3})\b""")
        for (m in nameRegex.findAll(cleanNoPoss)) {
            val rawCand = m.groupValues[1].trim()
            val words = rawCand.split(Regex("""\s+""")).toMutableList()
            while (words.isNotEmpty() && stopWords.contains(words.first())) words.removeAt(0)
            while (words.isNotEmpty() && (stopWords.contains(words.last()) || words.last().equals("The", true))) words.removeAt(words.lastIndex)
            if (words.size == 1 && words.first().equals("The", true)) continue
            val cleaned = words.joinToString(" ").trim()
            if (cleaned.length >= 3 && !entities.any { it.equals(cleaned, ignoreCase = true) }) {
                entities.add(cleaned)
                if (entities.size >= 3) break
            }
        }
        return entities.take(3)
    }

    fun extractSearchQueries(rawQuery: String): List<String> {
        val q = normalizeHinglishSearchQuery(rawQuery)
        if (q.isBlank()) return emptyList()

        // 1. Strip conversational dismissals, acknowledgments, and polite wrappers
        val resetClause = Regex(
            """^(?:(?:ok+|okay|alright|got it|sure|right|fine|cool|nice|hmm+|uh+|ah+|oh+|well|so|btw|anyway|actually|thanks|ty|yep|yup|nah)\b[.,!\s]*|(?:leave|forget|skip|ignore|drop)\s+(?:that|this|it|the\s+(?:last|previous)\s+one)\b[.,!\s]*|move\s+on\b[.,!\s]*|(?:now|then)\b[.,!\s]+)""",
            RegexOption.IGNORE_CASE
        )
        var cleanedStage = q.replace(Regex("""[*_`"]"""), "")
        repeat(4) {
            val next = cleanedStage.replace(resetClause, "").trim()
            if (next.isNotBlank() && next != cleanedStage) cleanedStage = next
        }
        val conversationalPrefix = Regex(
            """^(?:(?:please\s+)?(?:can|could|would|will)\s+you\s+(?:please\s+)?(?:say|tell\s+me|explain|show\s+me|give\s+me|share)\s+|(?:please\s+)?(?:say|tell\s+me|show\s+me|explain|what\s+is\s+(?:that|this)|what\s+about|do\s+you\s+know\s+about)\s+|(?:i\s+(?:want\s+to\s+know|saw|heard|read)\s+(?:that\s+)?)|(?:is\s+it\s+true\s+that)\s+)""",
            RegexOption.IGNORE_CASE
        )
        val cleaned = cleanedStage.replace(conversationalPrefix, "").trim().ifBlank { q }

        val variants = mutableListOf<String>()

        // 1. Cleaned natural question query (e.g. "who is the cm of tamil nadu")
        val cleanedOneLine = cleaned.replace(Regex("""\s+"""), " ").trim()
        if (cleanedOneLine.isNotBlank()) {
            variants.add(cleanedOneLine.take(240))
        }

        // 1b. Dedicated per-entity queries on explicit comparisons ("X vs Y") so BOTH sides get ratings, specs, and box office
        if (Regex("""\b(?:vs\.?|versus|compared\s+(?:to|with))\b""", RegexOption.IGNORE_CASE).containsMatchIn(cleanedOneLine)) {
            val compSides = extractComparisonEntities(cleanedOneLine)
            if (compSides.size >= 2) {
                val metricHint = when {
                    Regex("""(?i)\b(?:box\s+office|imdb|cinematography|imax|movie|film)\b""").containsMatchIn(cleanedOneLine) -> "box office IMDb rating"
                    Regex("""(?i)\b(?:price|battery|camera|specs?|anc|sound)\b""").containsMatchIn(cleanedOneLine) -> "specs price review"
                    else -> ""
                }
                compSides.take(2).forEach { side ->
                    val qSide = listOf(side, metricHint).filter { it.isNotBlank() }.joinToString(" ").trim()
                    if (qSide.isNotBlank() && !variants.contains(qSide)) {
                        variants.add(qSide.take(160))
                    }
                }
            }
        }

        // 2. Acronym expansion variant (e.g. "Who are other GKs of Arsenal" -> "Who are other goalkeepers of Arsenal")
        val words = cleanedOneLine.split(Regex("""\s+"""))
        var hasAcronym = false
        val expandedWords = words.map { w ->
            val cleanW = w.lowercase(Locale.ROOT).replace(Regex("""[^a-z0-9]"""), "")
            val expansion = ACRONYM_MAP[cleanW]
            if (expansion != null) {
                hasAcronym = true
                expansion
            } else {
                w
            }
        }
        if (hasAcronym) {
            val expandedQuery = expandedWords.joinToString(" ").replace(Regex("""\s+"""), " ").trim()
            if (expandedQuery.isNotBlank() && !variants.contains(expandedQuery)) {
                // Priority variant placed first for news/search lookups
                variants.add(0, expandedQuery.take(240))
            }
        }

        // 3. Distilled substantive keywords with acronym normalization
        val sourceForKeywords = if (hasAcronym) expandedWords.joinToString(" ") else cleanedOneLine
        val keywords = sourceForKeywords.lowercase(Locale.ROOT)
            .split(Regex("[^\\p{L}\\p{N}]+"))
            .map { ACRONYM_MAP[it] ?: it }
            .filter { it.isNotBlank() && it.length > 1 && !isFunctionalStopWord(it) }

        if (keywords.isNotEmpty()) {
            val distilled = keywords.take(6).joinToString(" ")
            if (!variants.contains(distilled)) {
                variants.add(distilled)
            }
            if (keywords.size >= 4) {
                // Shorter 4-token fallback variant helps when one word is a user typo (e.g. "soot" vs "shot")
                val compact = keywords.take(4).joinToString(" ")
                if (!variants.contains(compact)) {
                    variants.add(compact)
                }
            }

            // 4. Temporal / Modern query if the query seeks current facts / leadership / updates (skip historical year queries)
            val hasHistoricalYear = Regex("""\b(?:1[0-9]{3}|200\d|201\d|202[0-5])\b""").containsMatchIn(q)
            val isStatusInquiry = Regex("""^(?:who|what|where|when|which|latest|current|who's|whats|how)\b""", RegexOption.IGNORE_CASE)
                .containsMatchIn(q)
            if (isStatusInquiry && !hasHistoricalYear && keywords.size >= 2) {
                val modernQuery = "current $distilled"
                if (!variants.contains(modernQuery)) {
                    variants.add(modernQuery)
                }
            }

            // 5. Sports squad / roster search expansion (e.g. goalkeepers, squad, team roster)
            val isRosterInquiry = keywords.any { it.contains("keeper") || it.contains("goalkeeper") || it == "gk" || it == "gks" || it == "squad" || it == "roster" || it == "player" || it == "players" }
            if (isRosterInquiry && keywords.size >= 2) {
                val squadQuery = "$distilled squad roster"
                if (!variants.contains(squadQuery)) {
                    variants.add(squadQuery)
                }
            }

            // 5b. Sports goal / scoring recency expansion (e.g. "scored last" -> "last goal scored", "latest match goal")
            val isGoalRecencyInquiry = Regex("""\b(?:scored?\s+last|last\s+(?:scored?|score|goal|goals)|most\s+recent\s+goal|latest\s+goal)\b""", RegexOption.IGNORE_CASE).containsMatchIn(q)
            if (isGoalRecencyInquiry && keywords.size >= 2) {
                val subjectTokens = keywords.filterNot {
                    it in setOf("when", "did", "scored", "score", "last", "goal", "goals", "most", "recent", "latest", "today", "yesterday")
                }
                if (subjectTokens.isNotEmpty()) {
                    val subjectStr = subjectTokens.take(4).joinToString(" ")
                    val goalQuery = "$subjectStr last goal scored"
                    val matchQuery = "$subjectStr latest match goal"
                    if (!variants.contains(goalQuery)) variants.add(0, goalQuery)
                    if (!variants.contains(matchQuery)) variants.add(1.coerceAtMost(variants.size), matchQuery)
                }
            }

            // Materialize "last season" generically for ANY competition/sport/league query
            // (e.g. Dec 2026 -> 2025-26) without hardcoding a single league name.
            if (Regex("""\blast\s+season\b""", RegexOption.IGNORE_CASE).containsMatchIn(q)) {
                val cal = java.util.Calendar.getInstance()
                val year = cal.get(java.util.Calendar.YEAR)
                val month = cal.get(java.util.Calendar.MONTH)
                val lastSeasonStart = if (month >= java.util.Calendar.JULY) year - 1 else year - 2
                val completedSeason = "$lastSeasonStart-${(lastSeasonStart + 1) % 100}"
                val seasonSubject = cleanedOneLine
                    .replace(Regex("""\b(?:who|whom|won|win|winner|winners|champion|champions|last|this|season|and|how|many|much|titles?|do|does|did|they|them|have|has|had|the|in|of|for|is|are|was|were|which|what|a|an)\b""", RegexOption.IGNORE_CASE), " ")
                    .replace(Regex("""[^\p{L}\p{N}'\- ]+"""), " ")
                    .replace(Regex("""\s+"""), " ").trim()
                val seasonQuery = q.replace(Regex("""\blast\s+season\b""", RegexOption.IGNORE_CASE), "$completedSeason season").trim()
                if (seasonQuery.isNotBlank() && !variants.contains(seasonQuery)) {
                    variants.add(0, seasonQuery)
                }
                // Also query the completed season for the named competition so current standings do not mix in.
                if (seasonSubject.isNotBlank()) {
                    val officialSeasonQuery = "$seasonSubject $completedSeason season"
                    if (!variants.contains(officialSeasonQuery)) {
                        variants.add(0, officialSeasonQuery)
                    }
                }
            }

            // 6. Song lyrics / quote lookup expansion (pulls actual verbatim lyrics instead of news commentary)
            val isLyricsInquiry = keywords.any { it == "lyric" || it == "lyrics" || it == "chorus" || it == "verse" || it == "verses" }
            if (isLyricsInquiry && keywords.size >= 2) {
                val songTokens = keywords.filterNot { it in setOf("iconic", "memorable", "most", "best", "famous", "lyric", "lyrics", "chorus", "verse", "verses", "meaning", "explain", "full", "give", "show") }
                if (songTokens.isNotEmpty()) {
                    val lyricTarget = "${songTokens.joinToString(" ")} lyrics"
                    val geniusTarget = "${songTokens.joinToString(" ")} lyrics genius"
                    if (!variants.contains(lyricTarget)) variants.add(0, lyricTarget)
                    if (!variants.contains(geniusTarget)) variants.add(1.coerceAtMost(variants.size), geniusTarget)
                }
            }

            // 6b. Narrative / scene / ending expansion (generic across films, shows, books, videos)
            val hasVideoSceneCue = Regex("""\b(music\s+video|storyline|plot|what\s+happens|ending\s+explained|narrate|retell|recap\s+the\s+story|describe\s+the\s+scene)\b""", RegexOption.IGNORE_CASE).containsMatchIn(q)
            val isMovieOrSportExplicit = Regex("""\b(cricket|ipl|nba|nfl|ufc|premier\s+league|champions\s+league|football|soccer|goal|goals|match)\b""", RegexOption.IGNORE_CASE).containsMatchIn(q)
            if (hasVideoSceneCue && !isMovieOrSportExplicit && keywords.size >= 2) {
                val sceneNoise = setOf("understood", "understand", "what", "where", "who", "happens", "happening", "happened", "narrate", "retell", "recap", "story", "storyline", "video", "song", "music", "scene", "ending", "explained", "character", "describe")
                val subjectTokens = keywords.filterNot { it in sceneNoise }
                if (subjectTokens.size >= 2) {
                    val subjStr = subjectTokens.take(4).joinToString(" ")
                    val mvPlot = "$subjStr plot story explained"
                    val mvMeaning = "$subjStr summary meaning"
                    if (!variants.contains(mvPlot)) variants.add(0, mvPlot)
                    if (!variants.contains(mvMeaning)) variants.add(1.coerceAtMost(variants.size), mvMeaning)
                }
            }

            // 7. Honest product/buying/comparison expansion (pulls real-world user complaints & catches alongside specs)
            val isProductDecisionQuery = Regex("""\b(worth\s+it|should\s+i\s+buy|pros\s+and\s+cons|review|reviews|vs\.?|versus|compare|comparison|dealbreaker|problems|issues|hidden\s+fees|good\s+or\s+bad)\b""", RegexOption.IGNORE_CASE)
                .containsMatchIn(q)
            if (isProductDecisionQuery && keywords.size >= 2) {
                val communityTarget = "$distilled reddit issues pros cons"
                if (!variants.contains(communityTarget)) {
                    variants.add(communityTarget)
                }
            }

            // 8. Franchise / Media "parts / installments / sequels / order" normalization
            val isPhysicalHardwarePartsQuery = Regex("""\b(car|bike|motorcycle|engine|auto|automotive|spare|replacement|repair|laptop|pc|gpu|cpu|printer|tractor|machine|bicycle)\b""", RegexOption.IGNORE_CASE)
                .containsMatchIn(q)
            val hasMediaPartsTerm = Regex("""\b(parts?|installments?|sequels?|prequels?|watch\s+order|timeline|franchise|trilogy|saga)\b""", RegexOption.IGNORE_CASE)
                .containsMatchIn(q)
            if (!isPhysicalHardwarePartsQuery && hasMediaPartsTerm && keywords.size >= 2) {
                val strippedTitle = cleanedOneLine
                    .replace(Regex("""\b(?:all\s+)?(?:parts?|installments?|sequels?|prequels?|watch\s+order|in\s+order|timeline|franchise|list)\b""", RegexOption.IGNORE_CASE), " ")
                    .replace(Regex("""\s+"""), " ")
                    .trim()
                if (strippedTitle.length >= 3) {
                    val franchiseVariant = "$strippedTitle movies franchise series"
                    if (!variants.contains(franchiseVariant)) variants.add(0, franchiseVariant)
                    if (!variants.contains(strippedTitle)) variants.add(strippedTitle)
                }
            }
            // 9. Screen media ratings & availability expansion
            val isScreenMediaInquiry = Regex("""\b(movies?|films?|series|shows?|sitcoms?|kdramas?|anime|documentar(?:y|ies)|stream(?:ing)?|where\s+to\s+watch|to\s+watch|ott|watch\s+order)\b""", RegexOption.IGNORE_CASE)
                .containsMatchIn(q)
            if (isScreenMediaInquiry && keywords.size >= 2) {
                val ratingsWatchQuery = "$distilled IMDb Rotten Tomatoes where to watch streaming"
                if (!variants.contains(ratingsWatchQuery)) {
                    variants.add(ratingsWatchQuery)
                }
            }

            // 10. Universal entity / recommendation / comparison enrichment (topic-agnostic)
            val isGeneralRecommendOrCompare = Regex("""\b(best|top|recommend(?:ed|ations?)?|which\s+is\s+better|worth\s+it|pros\s+and\s+cons|reviews?)\b""", RegexOption.IGNORE_CASE).containsMatchIn(q)
            if (isGeneralRecommendOrCompare && keywords.size >= 2 && !isScreenMediaInquiry) {
                val enrichQuery = "$distilled ratings reviews details comparison"
                if (!variants.contains(enrichQuery)) {
                    variants.add(enrichQuery)
                }
            }
        }

        return variants.distinct().filter { it.isNotBlank() }
    }

    /**
     * Resolves ANY organization, platform, publisher, league, journal, or store name to its real
     * domain dynamically using live retrieved [sourceDomains] first (zero hardcoded entity lists),
     * falling back only to direct domain pass-through, a few non-inferable abbreviations, or `<slug>.com`.
     */
    fun resolveOrgDomain(nameOrDomain: String, sourceDomains: Collection<String> = emptyList()): String {
        val raw = nameOrDomain.trim()
        if (raw.isBlank()) return ""
        val lower = raw.lowercase(Locale.ROOT)
        val bare = lower.removePrefix("www.")
        if (Regex("""^[a-z0-9.-]+\.[a-z]{2,}$""").matches(bare)) {
            return bare
        }
        val slug = lower.replace(Regex("""[^a-z0-9]+"""), "")
        val tokens = lower.split(Regex("""[^a-z0-9]+""")).filter { it.length >= 2 }

        // 1. Prefer live retrieved source domains (works for ANY topic, org, journal, league, or service)
        if (sourceDomains.isNotEmpty() && slug.length >= 2) {
            var bestDomain = ""
            var bestScore = 0
            for (srcDom in sourceDomains) {
                val d = srcDom.trim().lowercase(Locale.ROOT).removePrefix("www.")
                if (!d.contains(".")) continue
                val hostLabel = d.substringBeforeLast('.').replace(Regex("""[^a-z0-9]+"""), "")
                val score = when {
                    hostLabel == slug -> 100
                    slug.length >= 4 && hostLabel.contains(slug) -> 75
                    hostLabel.length >= 4 && slug.contains(hostLabel) -> 65
                    tokens.size >= 2 && tokens.all { t -> d.contains(t) } -> 60
                    else -> 0
                }
                if (score > bestScore) {
                    bestScore = score
                    bestDomain = d
                }
            }
            if (bestDomain.isNotBlank()) return bestDomain
        }

        // 2. Minimal abbreviation/subdomain map for names whose slug != canonical domain
        return when {
            lower == "rt" || lower.contains("rotten") -> "rottentomatoes.com"
            lower == "mc" || lower.contains("metascore") -> "metacritic.com"
            lower == "mal" -> "myanimelist.net"
            lower == "hbo" -> "max.com"
            lower == "prime" || lower.contains("prime video") -> "primevideo.com"
            lower.contains("disney") -> "disneyplus.com"
            lower.contains("hotstar") -> "hotstar.com"
            lower.contains("apple tv") -> "tv.apple.com"
            lower.contains("apple music") -> "music.apple.com"
            lower.contains("google play") || lower.contains("play store") -> "play.google.com"
            lower.contains("app store") -> "apps.apple.com"
            lower == "steam" -> "steampowered.com"
            lower == "wikipedia" -> "wikipedia.org"
            else -> if (slug.length >= 2) "$slug.com" else ""
        }
    }

    /**
     * Normalizes the small, high-frequency Hinglish vocabulary used in product and price
     * questions before retrieval.  This is deliberately narrow: it improves searches such as
     * "iphone ki latest price india mein kya hai" without pretending to translate Hindi prose.
     */
    internal fun normalizeHinglishSearchQuery(rawQuery: String): String {
        val raw = rawQuery.trim()
            .replace(Regex("""\s+"""), " ")
            // Generic stretched-letter normalization (e.g. "sooo" -> "so", "goood" -> "good")
            .replace(Regex("""([A-Za-z])\1{2,}"""), "$1")
        if (raw.isBlank()) return ""
        val lower = raw.lowercase(Locale.ROOT)
        val hasHinglishCommerceCue = Regex("""\b(?:ki|ka|ke|mein|mai|me|kya|hai|kitne|daam|kimat|keemat|latest|price)\b""")
            .containsMatchIn(lower) &&
            Regex("""\b(?:iphone|phone|mobile|laptop|price|rate|cost|kitne|daam|kimat|keemat)\b""")
                .containsMatchIn(lower)
        if (!hasHinglishCommerceCue) return raw

        return lower
            .replace(Regex("""\b(?:iphone|i[- ]?phone)\b"""), "iPhone")
            .replace(Regex("""\b(?:ki|ka|ke|mein|mai|me|kya|hai|kaun\s+sa|please)\b"""), " ")
            .replace(Regex("""\b(?:daam|kimat|keemat|kitne\s+ka)\b"""), " price ")
            .replace(Regex("""\b(?:bharat|hindustan)\b"""), " India ")
            .replace(Regex("""\s+"""), " ")
            .trim()
    }

    /**
     * Aggregates intelligence across all sources in parallel, filtering out spam
     * and irrelevant hits while ranking reputable sources first.
     */
    suspend fun aggregate(
        query: String,
        pageTitle: String = "",
        pageHost: String = "",
        pagePublished: String = "",
        maxResults: Int = 6,
        plannedQueries: List<String> = emptyList(),
        focalPostText: String = "",
        excludeAuthorTerms: Set<String> = emptySet(),
        allowTinyFishFallback: Boolean = true
    ): List<CorroboratedSource> = withContext(Dispatchers.IO) {
        val cleanPlannedQueries = plannedQueries
            .map { normalizeHinglishSearchQuery(it).take(160) }
            .filter { it.length >= 3 }
            .distinctBy { it.lowercase(Locale.ROOT) }
            .take(3)
        val cleanQuery = normalizeHinglishSearchQuery(query.ifBlank { cleanPlannedQueries.firstOrNull().orEmpty() })
        if (cleanQuery.isBlank() && cleanPlannedQueries.isEmpty()) return@withContext emptyList()
        if (isOpenEndedDiscoveryOrAdviceQuery(cleanQuery)) return@withContext emptyList()
        val effectiveIntentText = if (cleanPlannedQueries.isNotEmpty()) {
            (cleanPlannedQueries + cleanQuery).distinct().joinToString(" ")
        } else cleanQuery

        val isInternalPage = pageTitle.equals("Fokk", ignoreCase = true) ||
                pageTitle.equals("Oryn AI", ignoreCase = true) ||
                pageTitle.equals("TMB AI", ignoreCase = true) ||
                pageTitle.equals("Fokk AI", ignoreCase = true) ||
                pageHost.contains("localhost") ||
                pageHost.contains("fokk") ||
                pageTitle.startsWith("New Tab", ignoreCase = true)

        val qLowerCheck = cleanQuery.lowercase(Locale.ROOT)
        val currentYearNowTop = java.util.Calendar.getInstance().get(java.util.Calendar.YEAR)
        val hasCurrentYearCue = Regex("""\b(?:this\s+year|current\s+year|of\s+the\s+year|this\s+season|so\s+far|this\s+month|this\s+week|released\s+in\s+$currentYearNowTop)\b""").containsMatchIn(qLowerCheck)
        val explicitRequestedYear = Regex("""\b(202[4-9]|2030)\b""").find(qLowerCheck)?.groupValues?.get(1)?.toIntOrNull()
            ?: if (hasCurrentYearCue) currentYearNowTop else null
        val isHistoricalQuery = Regex("""\b(?:history|historical|archive|archived|old|older|previous season|last season|in\s+(?:19|20[01]\d|202[0-3])|from\s+(?:19|20[01]\d|202[0-3]))\b""")
            .containsMatchIn(qLowerCheck)
        val isUpdateSeekingQuery = hasCurrentYearCue || explicitRequestedYear != null && explicitRequestedYear >= currentYearNowTop || Regex("""\b(today|tonight|yesterday|last night|live|right now|now|current|currently|latest|recent|recently|update|updated|updates|new|newest|breaking|just happened|what happened|rate|rates|price|prices|weather|forecast|score|scores)\b""")
            .containsMatchIn(qLowerCheck)
        val isStrictLiveUpdateQuery = hasCurrentYearCue || (explicitRequestedYear != null && explicitRequestedYear >= currentYearNowTop && !isHistoricalQuery) || Regex("""\b(breaking|tonight|yesterday|last night|right now|just happened|what happened|score|scores|scored|goal|goals|match|matches|fixture|fixtures|result|results|weather|forecast|stock|price|prices|rate|rates|election|elections|vote|votes|voting|ballot|poll|polls|president|prime\s+minister|chancellor|minister|senate|congress|parliament|cabinet|policy|bill|law|supreme\s+court|court|ruling|verdict|indictment|arrest|arrested|charged|statement|announced|announcement|speech|press\s+conference|resign(?:ed|ation)?|fired|sacked|impeach(?:ed|ment)?|war|ceasefire|strike|attack|sanctions?|tariffs?|inflation|gdp|budget|economy|fed|interest\s+rate|summit|treaty|protest|protests|scandal|investigation|controversy|backlash|viral|trending|claim|claims|fact[\s-]?check|missing\s+context|debunk|outage|recall|ban|banned|deal|merger|acquisition|ipo|earnings|layoffs?|news|latest|transfer|transfers|target|targets|signing|signings|window|auction|retentions?|injury|injuries|lineup|standings|$currentYearNowTop|${currentYearNowTop + 1})\b""")
            .containsMatchIn(qLowerCheck) ||
            (Regex("""\blast\b""").containsMatchIn(qLowerCheck) && Regex("""\b(?:scored?|goal|goals|match|game|played|won|vote|election|speech|statement|meeting|quarter|week|month)\b""").containsMatchIn(qLowerCheck))
        val isPopularOrEvergreenQuery = Regex("""\b(popular|famous|best|top|greatest|legend|history|meaning|lyrics|recommend|movies?|songs?)\b""")
            .containsMatchIn(qLowerCheck) && !isStrictLiveUpdateQuery && !hasCurrentYearCue && explicitRequestedYear == null
        // Social-media posts (X, Instagram, Threads, Reddit, Facebook, TikTok, Bluesky, LinkedIn) across ALL
        // topics (politics, world news, economy, tech, sports, entertainment) are ALWAYS treated as freshness-
        // critical by default — even when the post omits a timestamp — unless the post itself carries an explicit
        // date older than 14 days or the user asks a clearly historical/evergreen question.
        val isFeedSocialHost = isSocialDomain(pageHost) &&
            !pageHost.contains("youtube.com", ignoreCase = true) &&
            !pageHost.contains("youtu.be", ignoreCase = true)
        val postDateMatch = Regex("""\b(\d{4}-\d{2}-\d{2}|(?:Jan|Feb|Mar|Apr|May|Jun|Jul|Aug|Sep|Oct|Nov|Dec)[a-z]*\s+\d{1,2},?\s+\d{4})\b""", RegexOption.IGNORE_CASE)
            .find(pagePublished)?.value.orEmpty()
        val parsedPostMs = if (postDateMatch.isNotBlank()) parseSourceTimestampMs(postDateMatch) else null
        val agePostMs = if (parsedPostMs != null) System.currentTimeMillis() - parsedPostMs else null
        val postIsExplicitlyOld = agePostMs != null && agePostMs > 14L * 24L * 3_600_000L
        val postIsWithin14Days = agePostMs != null && agePostMs in (-24L * 3_600_000L)..(14L * 24L * 3_600_000L)
        val isCurrentSocialPost = (isFeedSocialHost && !postIsExplicitlyOld) || (
            isSocialDomain(pageHost) && (
                postIsWithin14Days || Regex("""\b(?:today|yesterday|hour|hours|min|minutes|just now|\d+h|\d+m)\b""", RegexOption.IGNORE_CASE)
                    .containsMatchIn(pagePublished)
                )
            )
        val requiresFreshEvidence = !isHistoricalQuery && !isPopularOrEvergreenQuery && (isStrictLiveUpdateQuery || isCurrentSocialPost)
        val hasSubYearLiveCue = Regex("""\b(today|tonight|yesterday|last night|right now|now|breaking|live|this\s+week|this\s+month|just\s+happened|what\s+happened|score|scores|scored|match|matches|fixture|fixtures|result|results|weather|forecast|stock|price|prices|rate|rates|election|elections|news|latest|transfer|transfers|signing|injury|lineup|claim|claims|fact[\s-]?check|debunk)\b""")
            .containsMatchIn(qLowerCheck)
        // Full-year roundups (e.g. "best movies 2026", "top games 2026") need full-year search
        // coverage rather than DuckDuckGo's 7-day df=w window.
        val isYearAnchoredCatalogQuery = !isHistoricalQuery && !isCurrentSocialPost && !hasSubYearLiveCue &&
            (hasCurrentYearCue || (explicitRequestedYear != null && explicitRequestedYear >= currentYearNowTop))
        val isLiveTodayGlobal = requiresFreshEvidence || isUpdateSeekingQuery
        val asksAboutAuthor = Regex("""\b(?:who\s+(?:posted|wrote|runs|owns|is\s+@)|track\s+record|credib(?:le|ility)\s+of\s+(?:this\s+)?(?:account|author|poster)|source\s+reliability)\b""")
            .containsMatchIn(qLowerCheck)
        val effectiveExcludeAuthorTerms = if (!asksAboutAuthor && excludeAuthorTerms.isNotEmpty()) {
            excludeAuthorTerms.map { it.lowercase(Locale.ROOT) }.filter { it.length >= 3 }.toSet()
        } else emptySet()
        val isSocialContextQuery = isCurrentSocialPost && !asksAboutAuthor && focalPostText.isNotBlank()
        val focalEntityPhrases = when {
            isSocialContextQuery -> extractNamedEntityPhrases(focalPostText, effectiveExcludeAuthorTerms, maxEntities = 3)
            !asksAboutAuthor && !isHistoricalQuery && isStrictLiveUpdateQuery ->
                extractNamedEntityPhrases(cleanQuery, effectiveExcludeAuthorTerms, maxEntities = 3).takeIf { it.size >= 2 }.orEmpty()
            else -> emptyList()
        }
        val focalCaptionTokens = if (isSocialContextQuery) {
            (focalEntityPhrases.joinToString(" ") + " " + focalPostText).lowercase(Locale.ROOT)
                .split(Regex("""[^\p{L}\p{N}]+"""))
                .filter { tok -> tok.length >= 3 && !isFunctionalStopWord(tok) && tok !in effectiveExcludeAuthorTerms && !tok.all { it.isDigit() } }
                .distinct()
                .take(14)
        } else emptyList()
        val cacheTtl = if (isLiveTodayGlobal) 90_000L else SEARCH_CACHE_TTL_MS
        val cacheKey = "${cleanQuery.lowercase(Locale.ROOT)}|${cleanPlannedQueries.joinToString(";").lowercase(Locale.ROOT)}|${if (isInternalPage) "" else pageHost.lowercase(Locale.ROOT)}|${pagePublished.lowercase(Locale.ROOT)}|${focalEntityPhrases.joinToString(",").lowercase(Locale.ROOT)}|$asksAboutAuthor|$maxResults"
        searchCache[cacheKey]?.let { entry ->
            if (System.currentTimeMillis() - entry.cachedAtMs <= cacheTtl && entry.results.isNotEmpty()) {
                return@withContext entry.results
            }
        }

        val rawSearchVariants = if (cleanPlannedQueries.isNotEmpty()) {
            val backupKeywords = cleanPlannedQueries.first().lowercase(Locale.ROOT)
                .split(Regex("[^\\p{L}\\p{N}]+"))
                .filter { it.length > 1 && !isFunctionalStopWord(it) }
                .take(6)
                .joinToString(" ")
            (cleanPlannedQueries + listOfNotNull(backupKeywords.takeIf { it.isNotBlank() }))
                .distinctBy { it.lowercase(Locale.ROOT) }
        } else {
            extractSearchQueries(cleanQuery)
        }
        // Always resolve relative "this year / current year" to the exact calendar year and add a crisp
        // named-entity query on social posts so Google News / Bing News find breaking quotes immediately.
        val searchVariants = buildList {
            rawSearchVariants.forEach { v ->
                val resolvedV = if (hasCurrentYearCue) {
                    v.replace(Regex("""\b(?:this\s+year|current\s+year|of\s+the\s+year)\b""", RegexOption.IGNORE_CASE), currentYearNowTop.toString())
                        .replace(Regex("""\s+"""), " ").trim()
                } else v
                add(resolvedV)
            }
            if (isSocialContextQuery && focalEntityPhrases.size >= 2) {
                add(focalEntityPhrases.take(2).joinToString(" "))
            }
            if (isSocialContextQuery && focalEntityPhrases.isNotEmpty()) {
                addAll(
                    OrynQueryRouter.buildSocialQuoteQueries(
                        focalPostText = focalPostText,
                        focalEntities = focalEntityPhrases,
                        currentYear = currentYearNowTop,
                        excludedTerms = effectiveExcludeAuthorTerms,
                        stopWordFn = ::isFunctionalStopWord
                    )
                )
            }
            if (explicitRequestedYear != null && !isHistoricalQuery) {
                val yrStr = explicitRequestedYear.toString()
                val baseSeed = rawSearchVariants.firstOrNull().orEmpty()
                    .replace(Regex("""\b(?:this\s+year|current\s+year|of\s+the\s+year)\b""", RegexOption.IGNORE_CASE), "")
                    .replace(Regex("""\s+"""), " ").trim()
                if (baseSeed.length >= 4 && !baseSeed.contains(yrStr)) {
                    add("$baseSeed $yrStr")
                }
            }
        }.filter { it.length >= 3 }.distinctBy { it.lowercase(Locale.ROOT) }
        val primaryQuery = searchVariants.firstOrNull() ?: cleanQuery

        val routingSeedQuery = cleanPlannedQueries.firstOrNull() ?: cleanQuery
        val tokens = routingSeedQuery.lowercase(Locale.ROOT)
            .split(Regex("[^\\p{L}\\p{N}]+"))
            .filter { it.isNotBlank() && !isFunctionalStopWord(it) }

        val isIndependentQuery = tokens.size >= 2
        val anchorText = if (cleanPlannedQueries.isNotEmpty()) {
            cleanPlannedQueries.joinToString(" ")
        } else if (isIndependentQuery || isInternalPage || pageTitle.isBlank()) {
            "$cleanQuery $primaryQuery"
        } else {
            "$pageTitle $primaryQuery $cleanQuery"
        }

        val topicKeywords = anchorText.lowercase(Locale.ROOT)
            .split(Regex("[^\\p{L}\\p{N}]+"))
            .filter { it.isNotBlank() && !isFunctionalStopWord(it) && (isSocialContextQuery.not() || it !in effectiveExcludeAuthorTerms) }
            .distinct()
            .take(14)

        val genericTemporalOrMetaWords = setOf(
            "news", "latest", "recent", "recently", "today", "tonight", "yesterday", "breaking",
            "report", "reports", "reported", "update", "updates", "incident", "details", "confirmed",
            "verified", "official", "story", "article", "current", "happening", "live", "video",
            "photo", "photos", "image", "images", "source", "sources", "year", "month", "week",
            "sports", "score", "scores", "match", "matches", "result", "results", "fixture", "fixtures",
            "rate", "rates", "price", "prices",
            "fake", "real", "misleading", "fact", "check", "verify", "true", "false", "legit",
            "claim", "claims", "post", "posts", "rumor", "rumors", "hoax", "scam", "explain",
            "summary", "summarize", "after",
            "rule", "rules", "make", "makes", "made", "decision", "decisions", "specific",
            "target", "targets", "targeting", "issue", "issued", "statement", "activity",
            "potential", "identify", "identified", "replacement", "window",
            "exact", "before", "after", "during", "until", "since", "prior", "previous",
            "run", "streak", "record", "stat", "stats", "count", "total", "number",
            "many", "much", "far", "long", "high", "low", "real", "actual", "full",
            "complete", "compare", "compared", "comparison", "season", "campaign",
            "ook", "ok", "okay", "leave", "forget", "skip", "say", "tell", "now", "actually",
            "part", "parts", "story", "plot", "ending", "mean", "meaning", "tough", "tougher",
            "harder", "easier", "better", "worse", "previous", "earlier", "difference", "between",
            "2023", "2024", "2025", "2026", "2027"
        )
        val coreKeywords = topicKeywords.filter { kw ->
            kw.length >= 3 && !genericTemporalOrMetaWords.contains(kw) && !kw.all { it.isDigit() }
        }
        val genericVisualAndSceneWords = setOf(
            "old", "young", "new", "man", "men", "woman", "women", "guy", "guys", "girl", "girls",
            "boy", "boys", "person", "people", "character", "characters", "going", "went", "come",
            "came", "looking", "find", "found", "didn", "didnt", "understood", "understand",
            "happening", "happened", "happens", "scene", "scenes", "clip", "clips", "narrate",
            "narration", "music", "song", "songs", "track", "tracks", "album", "movie", "movies",
            "film", "films", "show", "shows", "series", "lyrics", "lyric", "verse", "verses",
            "chorus", "hook", "line", "lines", "official", "sing", "sang", "sung", "title",
            "listen", "listening", "hear", "hearing", "watch", "watching", "read", "reading",
            "play", "playing", "pick", "picks", "choose", "mood", "vibe", "vibes", "best", "good",
            "great", "nice", "cool", "favorite", "favourite", "enjoy", "right", "thing", "things",
            "something", "anything", "advice", "idea", "ideas", "suggestion", "suggestions", "tip", "tips"
        )
        val subjectEntityKeywords = coreKeywords.filterNot { it in genericVisualAndSceneWords }

        val finalResults = coroutineScope {
            val qLower = effectiveIntentText.lowercase(Locale.ROOT)
            val isMatchupQuery = Regex("""\bvs\.?\b""").containsMatchIn(qLower) &&
                !Regex("""\b(react|vue|angular|python|java|kotlin|android|ios|iphone|samsung|mac|windows|laptop|gpu|cpu|framework|database|sql)\b""").containsMatchIn(qLower)
            val isNewsIntent = isMatchupQuery || Regex("""\b(news|latest|recent|recently|today|tonight|yesterday|breaking|score|scores|match|matches|fixture|fixtures|result|results|highlights|standings|injury|injuries|lineup|transfer|election|announced|updates?|currently|happening|released today|stock|price|prices|rate|rates|cost|weather|forecast|petrol|diesel|gold|silver|chicken|mutton|egg|tomato|onion|exchange|currency|live|prime minister|president|ceo|politics|headlines)\b""")
                .containsMatchIn(qLower)
            val broadNewsModifiers = setOf(
                "biggest", "major", "main", "top", "headline", "headlines", "daily", "world", "global",
                "usa", "america", "india", "uk", "britain", "europe", "politics", "political",
                "business", "economy", "tech", "technology", "science", "entertainment", "sports"
            )
            val isBroadNewsRoundup = isNewsIntent && !isMatchupQuery &&
                OrynQueryRouter.isBroadNewsBriefQuery(cleanQuery, isSocialAttach = isSocialContextQuery)
            val isLiveTodayIntent = requiresFreshEvidence
            val isComparisonQuery = Regex("""\b(compare|comparison|compared|vs\.?|versus|statistically|better\s+than|difference\s+between|which\s+(?:is\s+|one\s+is\s+)?(?:best|better))\b""")
                .containsMatchIn(qLower)
            val comparisonEntities = if (isComparisonQuery) extractComparisonEntities(cleanQuery) else emptyList()
            val isSongOrAlbumQuery = !isComparisonQuery && Regex("""\b(songs?|tracks?|hits?|singles?|albums?|playlist|music|soundtrack|tracklist|discography)\b""").containsMatchIn(qLower)
            val isLyricsIntent = Regex("""\b(lyrics?|lyric|chorus|verse|verses|hook|sing\s+this|full\s+lyrics)\b""").containsMatchIn(qLower)
            val isVideoOrStoryExplainIntent = Regex("""\b(narrate|storyline|plot|music\s+video|what\s+happens|scene|ending\s+explained)\b""").containsMatchIn(qLower)
            val isPhysicalPartsQuery = Regex("""\b(car|bike|motorcycle|engine|auto|automotive|spare|replacement|repair|laptop|pc|gpu|cpu|printer|tractor|machine|bicycle)\b""").containsMatchIn(qLower)
            val isMovieCatalogQuery = !isComparisonQuery && !isSongOrAlbumQuery && !isPhysicalPartsQuery &&
                Regex("""\b(movies?|films?|series|shows?|franchise|trilogy|saga|sequels?|prequels?|installments?|watch\s+order|parts?|anime|animated|thrillers?|comedies|dramas?|horror|sci-fi|action)\b""").containsMatchIn(qLower)
            val isGuideOrListIntent = !isNewsIntent && !isComparisonQuery && Regex("""\b(best|top|recommend|recommended|recommendations|watchlist|movies?|series|shows?|films?|books?|apps?|tools?|places?|restaurants?|how to|guide|vs|comparison|franchise|trilogy|parts)\b""")
                .containsMatchIn(qLower)
            // A one-line evergreen lookup (for example a capital city or a first World Cup)
            // should strongly favour reference/official material over passing news mentions.
            val isReferenceFactQuery = Regex("""\b(?:capital(?:\s+of)?|first\s+(?:cricket\s+)?world\s+cup|what\s+year|when\s+did\s+.+\s+first|who\s+was\s+the\s+captain)\b""")
                .containsMatchIn(qLower)
            val isSportsQuery = isMatchupQuery || isSportsIntentQuery(qLower)
            val isTimelessEntityQuery = !isNewsIntent && !isLiveTodayIntent && !isMatchupQuery &&
                !isBroadNewsRoundup && !isCurrentSocialPost && !isHistoricalQuery &&
                explicitRequestedYear == null && !isSongOrAlbumQuery && !isLyricsIntent &&
                !isVideoOrStoryExplainIntent && !isMovieCatalogQuery && !isGuideOrListIntent &&
                !isSportsQuery && !isComparisonQuery
            val isEntertainmentQuery = isSongOrAlbumQuery || isMovieCatalogQuery || isLyricsIntent || isVideoOrStoryExplainIntent ||
                Regex("""\b(?:actor|actress|director|singer|celebrity|box\s+office|oscar|grammy|emmy|netflix|disney|hollywood|bollywood|tollywood|anime|manga|album|concert|billboard|cast)\b""").containsMatchIn(qLower)
            val isSportsSeasonRecordQuery = Regex("""\b(?:premier\s+league|epl)\b.*\b(?:last\s+season|champion|winner|won|titles?)\b|\b(?:last\s+season|champion|winner|won|titles?)\b.*\b(?:premier\s+league|epl)\b""")
                .containsMatchIn(qLower)

            // A social post that says a club wants an explanation is not evidence of the
            // individual match incidents.  Demand that retrieved reporting match the named
            // teams/entities, and never promote social posts into the evidence set for this
            // particularly hallucination-prone class of question.
            val isSportsControversyQuery = Regex("""\b(?:var|drs|umpire|stewards|referee|refereeing|offside|handball|penalty|appeal|complaint|controvers(?:y|ial)|decision|foul|red card)\b""")
                .containsMatchIn(qLower) && isSportsIntentQuery(qLower)
            val sportsEntityTerms = coreKeywords.filterNot {
                it in setOf("specific", "incident", "incidents", "appeal", "complaint", "complaints", "decision", "decisions", "controversial", "controversy", "referee", "refereeing", "match", "matches", "prompted", "against", "across", "last", "night", "about", "what", "which", "city")
            }.take(4)

            val effectivePrimaryQuery = if (isMatchupQuery && !qLower.contains("score") && !qLower.contains("result")) {
                "$primaryQuery score result"
            } else {
                primaryQuery
            }

            fun isFreshEnoughForUpdate(src: CorroboratedSource): Boolean {
                val timestamp = src.timestamp.trim()
                val lower = timestamp.lowercase(Locale.ROOT)
                if (lower.isBlank()) return false
                if (Regex("""\b(?:just now|today|yesterday|\d+\s*(?:m|min|mins|minute|minutes|h|hr|hrs|hour|hours)\s+ago|[1-7]d\s+ago)\b""").containsMatchIn(lower)) return true
                val formats = listOf(
                    "EEE, dd MMM yyyy HH:mm:ss Z", "EEE, dd MMM yyyy HH:mm:ss z",
                    "EEE, dd MMM yyyy", "yyyy-MM-dd'T'HH:mm:ss", "yyyy-MM-dd"
                )
                val publishedMs = formats.asSequence().mapNotNull { format ->
                    runCatching { java.text.SimpleDateFormat(format, Locale.US).parse(timestamp.take(if (format == "yyyy-MM-dd") 10 else timestamp.length))?.time }.getOrNull()
                }.firstOrNull() ?: return false
                val ageMs = System.currentTimeMillis() - publishedMs
                return ageMs in (-43_200_000L)..(7L * 86_400_000L)
            }

            // STAGE 1: Unlimited free browser sources first (0 API credits consumed)
            val broadHeadlinesDeferred: kotlinx.coroutines.Deferred<List<CorroboratedSource>>? = if (isBroadNewsRoundup) {
                async {
                    val asksGlobal = Regex("""\b(?:world|worldwide|global|international)\b""").containsMatchIn(qLower)
                    val asksCountry = Regex("""\b(?:india|indian|usa|u\.s\.|us|america|uk|britain)\b""").containsMatchIn(qLower)
                    val combined = if (asksGlobal && asksCountry) {
                        val countryOnly = qLower.replace(Regex("""\b(?:world|worldwide|global|international)\b"""), " ")
                        val (worldList, countryList) = coroutineScope {
                            val w = async { fetchGoogleNewsHeadlines("world news", max = 8) }
                            val c = async { fetchGoogleNewsHeadlines(countryOnly, max = 8) }
                            w.await() to c.await()
                        }
                        buildList {
                            val maxLen = maxOf(worldList.size, countryList.size)
                            for (i in 0 until maxLen) {
                                worldList.getOrNull(i)?.let { add(it) }
                                countryList.getOrNull(i)?.let { add(it) }
                            }
                        }
                    } else {
                        fetchGoogleNewsHeadlines(qLower, max = 14)
                    }
                    // Round-robin interleave by publisher domain so one outlet never dominates all headline slots
                    val byDomain = LinkedHashMap<String, kotlin.collections.ArrayDeque<CorroboratedSource>>()
                    combined.forEach { src ->
                        val dom = src.domain.lowercase(Locale.ROOT).removePrefix("www.")
                        byDomain.getOrPut(dom) { kotlin.collections.ArrayDeque() }.addLast(src)
                    }
                    val diversified = mutableListOf<CorroboratedSource>()
                    var round = 0
                    while (diversified.size < 14) {
                        var added = false
                        for (q in byDomain.values) {
                            q.removeFirstOrNull()?.let { diversified.add(it); added = true }
                            if (diversified.size >= 14) break
                        }
                        round++
                        if (!added || round > 6) break
                    }
                    diversified
                }
            } else null
            val googleNewsDeferreds = (listOf(effectivePrimaryQuery) + searchVariants.take(4)).distinct().map { q ->
                async { fetchGoogleNews(q, max = 10) }
            }
            val bingNewsDeferreds = (listOf(effectivePrimaryQuery) + searchVariants.take(4)).distinct().map { q ->
                async { fetchBingNews(q, max = 10) }
            }
            val liveStructuredDeferred = async { runCatching { fetchLiveStructuredFeeds(routingSeedQuery) }.getOrDefault(emptyList()) }
            val shouldFetchItunesCatalog = (isSongOrAlbumQuery || isMovieCatalogQuery) &&
                hasConcreteMusicCatalogSubject(routingSeedQuery)
            val itunesCatalogDeferred: kotlinx.coroutines.Deferred<List<CorroboratedSource>>? = if (shouldFetchItunesCatalog) {
                async { runCatching { fetchItunesCatalogSource(routingSeedQuery, isSong = isSongOrAlbumQuery) }.getOrDefault(emptyList()) }
            } else if ((isMovieCatalogQuery || isSongOrAlbumQuery) && isGuideOrListIntent) {
                async { runCatching { fetchTrendingMediaCatalogSource(qLower, isSong = isSongOrAlbumQuery) }.getOrDefault(emptyList()) }
            } else null
            val lyricsDeferred: kotlinx.coroutines.Deferred<List<CorroboratedSource>>? = if (isLyricsIntent) {
                async { runCatching { fetchSongLyricsSource(routingSeedQuery) }.getOrDefault(emptyList()) }
            } else null
            val ddgInstantDeferred = async { fetchDuckDuckGoInstant(primaryQuery) }
            val ddgHtmlDeferred = async { fetchDuckDuckGoHtml(effectivePrimaryQuery, max = 12, freshOnly = isLiveTodayIntent && !isYearAnchoredCatalogQuery) }
            val secondaryDdgQuery = searchVariants.firstOrNull { !it.equals(effectivePrimaryQuery, ignoreCase = true) }
            val ddgHtmlSecondaryDeferred = if (!secondaryDdgQuery.isNullOrBlank()) {
                async { fetchDuckDuckGoHtml(secondaryDdgQuery, max = 10, freshOnly = (isLiveTodayIntent && !isYearAnchoredCatalogQuery) || isSocialContextQuery) }
            } else null
            val tertiaryDdgQuery = searchVariants.getOrNull(2)?.takeIf {
                it.isNotBlank() && !it.equals(effectivePrimaryQuery, ignoreCase = true) && !it.equals(secondaryDdgQuery, ignoreCase = true)
            }
            val ddgHtmlTertiaryDeferred = if (!tertiaryDdgQuery.isNullOrBlank()) {
                async { fetchDuckDuckGoHtml(tertiaryDdgQuery, max = 8, freshOnly = false) }
            } else null
            val currentYearNow = java.util.Calendar.getInstance().get(java.util.Calendar.YEAR)
            val comparisonDeferreds = if (comparisonEntities.size >= 2) {
                val (contextHint, wantFreshComp) = OrynQueryRouter.resolveComparisonSearchHint(
                    query = cleanQuery,
                    isHistorical = isHistoricalQuery,
                    currentYear = currentYearNow,
                    isLiveTodayIntent = isLiveTodayIntent
                )
                comparisonEntities.take(4).mapIndexed { idx, entity ->
                    entity to async {
                        kotlinx.coroutines.delay((idx + 1) * 140L)
                        fetchDuckDuckGoHtml("$entity $contextHint", max = 6, freshOnly = wantFreshComp)
                    }
                }
            } else emptyList()
            val wikiMetaNoiseRx = Regex(
                """\b(?:fact[\s-]?check(?:ing)?|what\s+actually\s+happened|what\s+happened|whatever\s+happened|tell\s+me|this\s+(?:post|tweet|thread|article|video|clip|page)|is\s+this\s+(?:true|real|fake|legit)|real\s+or\s+fake|actually|happened|verify|consensus|disagreements?|summarize|summarise|main\s+points?|replies|comments?)\b""",
                RegexOption.IGNORE_CASE
            )
            fun sanitizeWikiTarget(raw: String): String = raw
                .replace(wikiMetaNoiseRx, " ")
                .replace(Regex("""[^\p{L}\p{N}\s'-]+"""), " ")
                .replace(Regex("""\s+"""), " ")
                .trim()
            val rawWikiTarget = (searchVariants.lastOrNull {
                !it.equals(effectivePrimaryQuery, ignoreCase = true) && !it.startsWith("current ", ignoreCase = true)
            } ?: searchVariants.getOrNull(1) ?: primaryQuery)
            val wikiQueryTarget = sanitizeWikiTarget(rawWikiTarget)
            val cleanWikiEntityQuery = if (subjectEntityKeywords.size >= 2) {
                sanitizeWikiTarget(subjectEntityKeywords.take(4).joinToString(" "))
            } else ""
            val wikiBadMetaTitleRx = Regex(
                """^(?:what\s+happened|fact[\s-]?check(?:ing)?|happened[\s-]before|disambiguation)$""",
                RegexOption.IGNORE_CASE
            )
            val isPureMovieQuery = Regex("""\b(?:movies?|films?|cinema)\b""", RegexOption.IGNORE_CASE).containsMatchIn(qLower) &&
                !Regex("""\b(?:tv|shows?|series|episodes?|seasons?|sitcoms?|anime)\b""", RegexOption.IGNORE_CASE).containsMatchIn(qLower)
            val wikiTvJunkForMoviesRx = Regex("""(?i)(?:^list\s+of\s+.+\s+episodes$|\bseason\s+\d+\b)""")
            fun filterWikiMetaJunk(list: List<CorroboratedSource>): List<CorroboratedSource> = list.filterNot { src ->
                val cleanT = src.title.replace(Regex("""\s*[-–—]\s*(?:Wikipedia|Wikidata).*$""", RegexOption.IGNORE_CASE), "")
                    .replace(Regex("""\s*\(Entity Record\)\s*$""", RegexOption.IGNORE_CASE), "")
                    .trim()
                val badMeta = wikiBadMetaTitleRx.matches(cleanT) && !qLower.contains("what is fact") && !qLower.contains("happened-before")
                val badTvForMovies = isPureMovieQuery && wikiTvJunkForMoviesRx.containsMatchIn(cleanT)
                badMeta || badTvForMovies
            }
            val wikiDeferred = async {
                if (wikiQueryTarget.length < 4 && cleanWikiEntityQuery.length < 4) return@async emptyList<CorroboratedSource>()
                val primaryWiki = if (wikiQueryTarget.length >= 4) {
                    filterWikiMetaJunk(fetchWikipedia(wikiQueryTarget, max = 5, focusQuery = cleanQuery))
                } else emptyList()
                if (cleanWikiEntityQuery.length >= 4 && !cleanWikiEntityQuery.equals(wikiQueryTarget, ignoreCase = true)) {
                    val entityWiki = filterWikiMetaJunk(fetchWikipedia(cleanWikiEntityQuery, max = 3, focusQuery = cleanQuery))
                    (entityWiki + primaryWiki).distinctBy { it.url }
                } else {
                    primaryWiki
                }
            }
            val wikidataDeferred = async {
                val wdTarget = cleanWikiEntityQuery.ifBlank { wikiQueryTarget }
                if (wdTarget.length < 4) emptyList<CorroboratedSource>()
                else filterWikiMetaJunk(fetchWikidata(wdTarget, max = 1))
            }
            // Per-entity Wikipedia bio grounding: ensures multi-entity social posts and breaking
            // queries (e.g. two athletes, politicians, or CEOs mentioned together) ALWAYS receive each
            // named entity's real current club/team/role/office rather than forcing the LLM to guess.
            val entityBioDeferreds = if (comparisonEntities.size < 2 && focalEntityPhrases.isNotEmpty()) {
                focalEntityPhrases.map { ent -> ent to async { fetchWikipediaEntityBio(ent) } }
            } else emptyList()

            val broadHeadlinesResults = broadHeadlinesDeferred?.let { runCatching { it.await() }.getOrDefault(emptyList()) } ?: emptyList()
            val googleNewsResults = googleNewsDeferreds.flatMap { runCatching { it.await() }.getOrDefault(emptyList()) }
            val bingNewsResults = bingNewsDeferreds.flatMap { runCatching { it.await() }.getOrDefault(emptyList()) }
            val ddgInstantResults = runCatching { ddgInstantDeferred.await() }.getOrDefault(emptyList())
            val ddgHtmlResults = runCatching { ddgHtmlDeferred.await() }.getOrDefault(emptyList()) +
                (ddgHtmlSecondaryDeferred?.let { runCatching { it.await() }.getOrDefault(emptyList()) } ?: emptyList()) +
                (ddgHtmlTertiaryDeferred?.let { runCatching { it.await() }.getOrDefault(emptyList()) } ?: emptyList())
            val wikiResults = runCatching { wikiDeferred.await() }.getOrDefault(emptyList())
            val wikidataResults = runCatching { wikidataDeferred.await() }.getOrDefault(emptyList())
            val entityBioResults = entityBioDeferreds
                .mapNotNull { (_, def) -> runCatching { def.await() }.getOrNull() }
                .distinctBy { it.url.lowercase(Locale.ROOT) }
            val comparisonEntityResults = comparisonDeferreds.map { (entity, def) ->
                entity to runCatching { def.await() }.getOrDefault(emptyList())
            }
            val liveStructuredResults = liveStructuredDeferred.await() +
                (itunesCatalogDeferred?.let { runCatching { it.await() }.getOrDefault(emptyList()) } ?: emptyList()) +
                (lyricsDeferred?.let { runCatching { it.await() }.getOrDefault(emptyList()) } ?: emptyList())

            val candidates = mutableListOf<Triple<CorroboratedSource, Int, Int>>()
            val seenUrls = mutableSetOf<String>()
            val domainCounts = mutableMapOf<String, Int>()
            val normalizedPageHost = if (isInternalPage) "" else pageHost.lowercase(Locale.ROOT).removePrefix("www.").removePrefix("mobile.")
            val normalizedPageFamily = when (normalizedPageHost) {
                "x.com", "twitter.com" -> setOf("x.com", "twitter.com")
                "threads.net", "threads.com" -> setOf("threads.net", "threads.com")
                else -> if (normalizedPageHost.isNotBlank()) setOf(normalizedPageHost) else emptySet()
            }

            fun evaluateAndAdd(src: CorroboratedSource, baseScore: Int, strictRelevance: Boolean) {
                val normUrl = src.url.trim().lowercase(Locale.ROOT)
                val normDomain = src.domain.trim().lowercase(Locale.ROOT).removePrefix("www.").removePrefix("mobile.")
                if (normUrl.isBlank() || seenUrls.contains(normUrl)) return
                if (normDomain in normalizedPageFamily && normalizedPageFamily.isNotEmpty()) return
                if (!asksAboutAuthor && isBareSocialProfileUrl(src.url)) return
                if (isBlockedDomain(normDomain)) return

                val domainCount = domainCounts.getOrDefault(normDomain, 0)
                // For comparison queries allow up to 3 per domain; structured FACT_DB scoreboards bypass domain cap
                val domainCap = when {
                    src.sourceType == "FACT_DB" -> 6
                    comparisonEntities.size >= 2 -> 3
                    else -> 2
                }
                if (domainCount >= domainCap) return

                val haystack = "${src.title} ${src.snippet}".lowercase(Locale.ROOT)
                // Hard-drop past-season Wikipedia pages (e.g. "2023–24 Arsenal F.C. season") on live/current-social queries
                if (!isHistoricalQuery && (requiresFreshEvidence || isCurrentSocialPost) && src.domain.contains("wikipedia.org", ignoreCase = true)) {
                    val pastSeasonRx = Regex("""\b20(?:1\d|2[0-4])\s*[–\-]\s*(?:20)?(?:1\d|2[0-5])\b""")
                    if (pastSeasonRx.containsMatchIn(src.title)) return
                }
                // On social-post context queries, every external article (even in the safety fallback!)
                // MUST match at least one substantive token from the focal post caption (excluding the
                // posting account's handle/brand) so unrelated stories on the same publisher domain never leak.
                if (isSocialContextQuery && focalCaptionTokens.isNotEmpty() && src.sourceType != "FACT_DB") {
                    val entityTokensForGate = focalEntityPhrases.flatMap { p ->
                        p.lowercase(Locale.ROOT).split(Regex("""[^\p{L}\p{N}]+""")).filter { it.length >= 3 && !isFunctionalStopWord(it) && it !in effectiveExcludeAuthorTerms }
                    }.distinct()
                    val requiredGateTokens = if (entityTokensForGate.isNotEmpty()) entityTokensForGate else focalCaptionTokens
                    val gateHits = requiredGateTokens.count { tok ->
                        Regex("""\b${Regex.escape(tok)}\b""").containsMatchIn(haystack) || (tok.length >= 5 && haystack.contains(tok))
                    }
                    if (gateHits == 0) return
                }
                // Hard-drop generic site homepages (e.g. "IMDb: Ratings, Reviews, and Where to Watch the Best Movies")
                if (Regex("""(?i)^(?:imdb:\s*ratings,\s*reviews,\s*and\s+where\s+to\s+watch|rotten\s+tomatoes:\s*movies\s*\|\s*tv|metacritic\s*-\s*movie\s+reviews)""").containsMatchIn(src.title)) {
                    return
                }
                // On broad breaking-news roundups, reject SEO school-assembly digests and ancient articles (> 30 days old)
                if (isBroadNewsRoundup && !isHistoricalQuery && src.sourceType == "NEWS") {
                    if (Regex("""(?i)\bschool\s+assembly\s+news\b""").containsMatchIn(src.title)) return
                    val artMs = if (src.timestamp.isNotBlank()) parseSourceTimestampMs(src.timestamp) else null
                    if (artMs != null && (System.currentTimeMillis() - artMs) > 30L * 86_400_000L) return
                }
                // Prefer fresh dated reporting for update-seeking queries, but NEVER drop all
                // undated DDG/Bing/Wiki or slightly older articles if we still have < 6 sources.
                if (requiresFreshEvidence && !isFreshEnoughForUpdate(src) && candidates.size >= 6) {
                    if (src.timestamp.isNotBlank() || baseScore < 40) return
                }
                if (isSportsControversyQuery) {
                    if (src.sourceType == "SOCIAL" || isSocialDomain(normDomain)) return
                    // Sources about another match (or a generic VAR explainer) must not be used
                    // to answer a named-match complaint.  Require the identifiable team/entity
                    // terms to be present in the headline/excerpt itself.
                    if (sportsEntityTerms.isNotEmpty()) {
                        val entityHits = sportsEntityTerms.count { term ->
                            Regex("""\b${Regex.escape(term)}\b""").containsMatchIn(haystack)
                        }
                        val requiredHits = if (sportsEntityTerms.size >= 2) 2 else 1
                        if (entityHits < requiredHits) return
                    }
                    // A non-editorial web result is not sufficient for a disputed officiating
                    // claim. Keep established reporting, news outlets, and official competition statements.
                    if (src.sourceType != "NEWS" && !isReputableDomain(normDomain) && !isAuthoritativeSportsDomain(normDomain)) return
                }
                // Reject sports-only outlets (e.g. ESPN, Cricinfo, UEFA) on non-sports queries so
                // passing location/country mentions (like Canberra in a cricket article) never leak,
                // while preserving explicitly fetched structured FACT_DB scoreboards.
                if (!isSportsQuery && src.sourceType != "FACT_DB" && isSportsOnlyDomain(normDomain)) {
                    return
                }
                if (isSportsSeasonRecordQuery) {
                    val reliableSportsRecord = src.sourceType in setOf("ENCYCLOPEDIA", "FACT_DB") ||
                        isAuthoritativeSportsDomain(normDomain) || isReputableDomain(normDomain)
                    val reportsAChampion = Regex("""\b(?:champions?|winners?|won|title)\b""").containsMatchIn(haystack)
                    if (!reliableSportsRecord || !reportsAChampion) return
                }
                if (haystack.contains("products, competitors, financials") ||
                    haystack.contains("employees, headquarters") ||
                    haystack.contains("it department") ||
                    haystack.contains("engineering department") ||
                    normDomain.contains("libguides") ||
                    (!isPhysicalPartsQuery && (normDomain.contains("parts") || haystack.contains("spare parts") || haystack.contains("replacement parts") || haystack.contains("auto parts") || haystack.contains("add to cart"))) ||
                    (normDomain.endsWith(".edu") && (haystack.contains("fake news") || haystack.contains("media literacy") || haystack.contains("evaluating sources")))
                ) return

                val keywordHits = topicKeywords.count { kw ->
                    val kwA = if (kw.contains("aa")) kw.replace("aa", "a") else ""
                    val kwW = if (kw.contains("v")) kw.replace("v", "w") else if (kw.contains("w")) kw.replace("w", "v") else ""
                    haystack.contains(kw) ||
                        (kwA.isNotBlank() && haystack.contains(kwA)) ||
                        (kwW.isNotBlank() && haystack.contains(kwW))
                }
                val coreHits = coreKeywords.count { kw ->
                    val kwAlt = if (kw.contains("aa")) kw.replace("aa", "a") else ""
                    val kwW = if (kw.contains("v")) kw.replace("v", "w") else if (kw.contains("w")) kw.replace("w", "v") else ""
                    val aliasMatch = (kw == "ucl" && haystack.contains("champions league")) ||
                        (kw == "epl" && haystack.contains("premier league"))
                    aliasMatch ||
                        Regex("""\b${Regex.escape(kw)}\b""").containsMatchIn(haystack) ||
                        (kw.length >= 5 && haystack.contains(kw)) ||
                        (kwAlt.isNotBlank() && (Regex("""\b${Regex.escape(kwAlt)}\b""").containsMatchIn(haystack) || (kwAlt.length >= 4 && haystack.contains(kwAlt)))) ||
                        (kwW.isNotBlank() && (Regex("""\b${Regex.escape(kwW)}\b""").containsMatchIn(haystack) || (kwW.length >= 4 && haystack.contains(kwW))))
                }

                val subjectHits = if (subjectEntityKeywords.isNotEmpty()) {
                    subjectEntityKeywords.count { kw ->
                        val kwAlt = if (kw.contains("aa")) kw.replace("aa", "a") else ""
                        Regex("""\b${Regex.escape(kw)}\b""").containsMatchIn(haystack) ||
                            (kw.length >= 5 && haystack.contains(kw)) ||
                            (kwAlt.isNotBlank() && (Regex("""\b${Regex.escape(kwAlt)}\b""").containsMatchIn(haystack) || (kwAlt.length >= 4 && haystack.contains(kwAlt))))
                    }
                } else coreHits

                if (!isBroadNewsRoundup && subjectEntityKeywords.isNotEmpty() && src.sourceType != "FACT_DB") {
                    val minSubjRequired = if (subjectEntityKeywords.size >= 3) 2 else 1
                    if (subjectHits < minSubjRequired) return
                }

                if (strictRelevance && topicKeywords.isNotEmpty()) {
                    val minCoreRequired = when {
                        comparisonEntities.size >= 2 -> 1
                        coreKeywords.size >= 4 -> 2
                        coreKeywords.isNotEmpty() -> 1
                        else -> 0
                    }
                    if (coreHits < minCoreRequired || keywordHits == 0) return
                }

                var score = baseScore + (subjectHits * 24) + (coreHits * 16) + (keywordHits * 8)
                if (isLiveTodayIntent) {
                    val ts = src.timestamp.trim()
                    val tsLower = ts.lowercase(Locale.ROOT)
                    val parsedMs = parseSourceTimestampMs(ts)
                    if (parsedMs != null) {
                        val ageHours = (System.currentTimeMillis() - parsedMs) / 3_600_000L
                        if (ageHours >= -6L) {
                            val ageDays = (ageHours.coerceAtLeast(0L)) / 24L
                            when {
                                ageDays <= 1L -> score += 65
                                ageDays <= 3L -> score += 28
                                ageDays in 4L..6L -> score -= 24
                                ageDays >= 7L -> score -= 75
                            }
                        }
                    } else {
                        when {
                            tsLower.contains("m ago") || tsLower.contains("h ago") || tsLower.contains("just now") || tsLower == "today" -> score += 35
                            tsLower == "1d ago" || tsLower == "yesterday" -> score += 20
                            Regex("""\b([8-9]|[1-9]\d+)d ago\b""").containsMatchIn(tsLower) || tsLower.contains("month") || tsLower.contains("year") -> score -= 40
                        }
                    }
                }
                val isCurrentStatusOrRelationship = Regex("""\b(dating|girlfriend|boyfriend|wife|husband|partner|spouse|married|marriage|engaged|engagement|divorce|breakup|broke up|single|relationship|current status|still together)\b""").containsMatchIn(qLower)
                val isGeneralPrimaryOrWire = isOfficialInstitutionDomain(normDomain) ||
                    normDomain in setOf(
                        "bbc.com", "bbc.co.uk", "reuters.com", "apnews.com", "theguardian.com",
                        "nytimes.com", "washingtonpost.com", "nature.com", "who.int", "nasa.gov",
                        "britannica.com"
                    )
                val isFirstPartyOfficial = isFirstPartyEntityDomain(
                    normDomain,
                    extractFirstPartyBrandRoots(comparisonEntities, focalEntityPhrases, subjectEntityKeywords)
                )
                val isSportsPrimary = isSportsQuery && isSportsOnlyDomain(normDomain)
                val isEntertainmentPrimary = isEntertainmentQuery && normDomain in setOf(
                    "people.com", "variety.com", "hollywoodreporter.com", "billboard.com", "rottentomatoes.com"
                )
                val isPrimaryOrWire = isGeneralPrimaryOrWire || isSportsPrimary || isEntertainmentPrimary
                val isCrowdsourcedRef = normDomain in setOf("en.wikipedia.org", "wikipedia.org", "imdb.com", "wikidata.org")
                val isTabloidOrSpeculation = normDomain in setOf(
                    "tmz.com", "dailymail.co.uk", "thesun.co.uk", "pagesix.com", "mirror.co.uk",
                    "fandom.com", "reddit.com", "quora.com", "x.com", "twitter.com", "instagram.com", "tiktok.com"
                )
                val isSocialPost = src.sourceType == "SOCIAL" || normDomain in setOf("instagram.com", "tiktok.com", "linkedin.com")
                when {
                    isPrimaryOrWire -> score += 60
                    isFirstPartyOfficial -> score += 45
                    isCrowdsourcedRef -> score += if (isCurrentStatusOrRelationship || isNewsIntent || isLiveTodayIntent) -15 else 45
                    isTabloidOrSpeculation -> score -= if (isCurrentStatusOrRelationship || isNewsIntent) 25 else 5
                    isLowAuthorityBlogDomain(normDomain) -> score -= 32
                    isReputableDomain(normDomain) -> score += 35
                }
                if (isSocialPost && (isGuideOrListIntent || Regex("""\b(compare|difference|food|street\s+food|itinerary|architecture)\b|ストリートフード|旅行|맛집|여행""").containsMatchIn(qLower))) {
                    score -= 30
                }
                if (isSocialContextQuery && focalEntityPhrases.isNotEmpty()) {
                    val titleLow = src.title.lowercase(Locale.ROOT)
                    val matchedEntitiesInTitle = focalEntityPhrases.count { ep ->
                        val toks = ep.lowercase(Locale.ROOT).split(Regex("""[^\p{L}\p{N}]+""")).filter { it.length >= 3 }
                        toks.isNotEmpty() && toks.any { titleLow.contains(it) }
                    }
                    if (matchedEntitiesInTitle >= 2 && !src.title.contains(';')) {
                        score += 45
                    }
                    // Downrank multi-topic semicolon transfer/news digest roundups whose lead headline is about a different subject
                    if (src.title.contains(';')) {
                        val leadClauseLow = src.title.substringBefore(';').lowercase(Locale.ROOT)
                        val leadMatchesFocal = focalEntityPhrases.any { ep ->
                            val lastTok = ep.lowercase(Locale.ROOT).split(Regex("""[^\p{L}\p{N}]+""")).lastOrNull { it.length >= 3 }.orEmpty()
                            lastTok.isNotBlank() && leadClauseLow.contains(lastTok)
                        }
                        if (!leadMatchesFocal) score -= 55
                    }
                    // When the post itself carries a fresh date, favor reports from the same day/newer over older pre-post roundups
                    if (parsedPostMs != null && postIsWithin14Days && src.timestamp.isNotBlank()) {
                        val artMs = parseSourceTimestampMs(src.timestamp)
                        if (artMs != null && (parsedPostMs - artMs) > 3L * 86_400_000L) {
                            score -= 45
                        }
                    }
                }
                if (isReferenceFactQuery) {
                    val isOfficialOrRef = src.sourceType in setOf("ENCYCLOPEDIA", "FACT_DB") ||
                        normDomain.endsWith(".gov") || normDomain.endsWith(".edu") || normDomain.contains("britannica.com")
                    if (isOfficialOrRef) score += 55 else if (src.sourceType == "NEWS") score -= 30
                }
                if (isCurrentStatusOrRelationship && Regex("""\b(rumou?r(?:ed|s)?|speculat(?:ion|ed)|allegedly|sparked dating|spotted together|gossip|unconfirmed|blind item)\b""").containsMatchIn(haystack)) {
                    score -= 15
                }
                if (src.sourceType == "NEWS") score += if (isNewsIntent || isLiveTodayIntent || isCurrentStatusOrRelationship) 30 else 5
                if (src.sourceType == "ENCYCLOPEDIA") score += if (!isNewsIntent && !isLiveTodayIntent && !isCurrentStatusOrRelationship) 35 else 5
                if (src.sourceType == "FACT_DB") score += 20
                if ((isLyricsIntent || isVideoOrStoryExplainIntent) &&
                    (normDomain.contains("genius.com") || normDomain.contains("lrclib.net") ||
                        normDomain.contains("songfacts.com") || normDomain.contains("azlyrics.com") ||
                        normDomain.contains("musixmatch.com") || normDomain.contains("wikipedia.org"))
                ) {
                    score += 45
                }
                if (isGuideOrListIntent && src.sourceType == "WEB" && src.snippet.length > 60) {
                    score += 35
                }
                if (Regex("""\b(next|upcoming|fixture|fixtures|schedule|when)\b""").containsMatchIn(qLower) &&
                    Regex("""\b(fixture|fixtures|schedule|kick-?off|upcoming|vs\.?|against|round|matchday)\b""").containsMatchIn(haystack)
                ) {
                    score += 25
                }
                if (Regex("""\b(you won't believe|shocking|click here|rumor has it|viral)\b""").containsMatchIn(haystack)) {
                    score -= 25
                }
                if (src.snippet.trim().length < 30 && src.sourceType != "FACT_DB" && !isBroadNewsRoundup) {
                    score -= if (src.snippet.isBlank()) 22 else 15
                } else if (src.snippet.trim().length >= 60 && !isBroadNewsRoundup) {
                    score += 10
                }

                val tsLower = src.timestamp.lowercase(Locale.ROOT)
                var recencyBoost = 0
                if (isNewsIntent || isLiveTodayIntent) {
                    if (Regex("""\b(minute|minutes|min|hour|hours|hr|hrs|just now|today)\b""").containsMatchIn(tsLower)) {
                        recencyBoost = 110
                    } else if (Regex("""\b([12]\s*days?\s*ago|yesterday)\b""").containsMatchIn(tsLower)) {
                        recencyBoost = 75
                    } else if (src.timestamp.isNotBlank()) {
                        val parsedMs = parseSourceTimestampMs(src.timestamp)
                        if (parsedMs != null) {
                            val ageHours = (System.currentTimeMillis() - parsedMs) / 3_600_000L
                            recencyBoost = when {
                                ageHours < -6L -> 0
                                ageHours in -6L..24L -> 110
                                ageHours in 25L..72L -> 75
                                ageHours in 73L..(24L * 7L) -> 35
                                (isNewsIntent || isLiveTodayIntent) && ageHours > 24L * 180L -> -180
                                (isNewsIntent || isLiveTodayIntent) && ageHours > 24L * 21L -> -95
                                isLiveTodayIntent && ageHours > 24L * 7L -> -55
                                else -> 0
                            }
                        }
                    }
                    if (recencyBoost == 0 && (haystack.contains("current") || haystack.contains("latest"))) {
                        recencyBoost = 15
                    }
                } else if (!isHistoricalQuery && !isTimelessEntityQuery && src.timestamp.isNotBlank()) {
                    val parsedMs = parseSourceTimestampMs(src.timestamp)
                    if (parsedMs != null) {
                        val ageDays = (System.currentTimeMillis() - parsedMs) / 86_400_000L
                        recencyBoost = when {
                            ageDays in -1L..30L -> 28
                            ageDays in 31L..180L -> 16
                            ageDays in 181L..365L -> 6
                            ageDays > 730L -> -25
                            else -> 0
                        }
                    }
                }
                if (isTimelessEntityQuery) {
                    val qTrim = cleanQuery.trim().lowercase(Locale.ROOT)
                    val tTrim = src.title.trim().lowercase(Locale.ROOT)
                    if (qTrim.length >= 3 && (tTrim == qTrim || tTrim.startsWith("$qTrim ") || tTrim.startsWith("$qTrim(") || tTrim.startsWith("$qTrim:"))) {
                        score += 38
                    }
                    if (Regex("""^\d+\s+.+\b(?:dumb|shocking|insane|crazy|worst|weird|hilarious|never knew|you won't believe)\b""", RegexOption.IGNORE_CASE).containsMatchIn(src.title)) {
                        score -= 35
                    }
                }
                if ((isLiveTodayIntent || (explicitRequestedYear != null && explicitRequestedYear >= currentYearNow)) && !isHistoricalQuery &&
                    isStalePastYearTitledArticle(src.title, normUrl, explicitRequestedYear ?: currentYearNow)
                ) {
                    return
                }
                if ((isNewsIntent || isLiveTodayIntent || explicitRequestedYear != null) && !isHistoricalQuery) {
                    val targetYr = explicitRequestedYear ?: currentYearNow
                    val oldYearsRx = Regex("""\b(201\d|202\d)\b""")
                    val yearsInTitleUrl = oldYearsRx.findAll("${src.title} $normUrl").mapNotNull { it.groupValues[1].toIntOrNull() }.toList()
                    val hasTargetOrNewerInTitleUrl = yearsInTitleUrl.any { it >= targetYr }
                    val hasOnlyOlderInTitleUrl = yearsInTitleUrl.isNotEmpty() && !hasTargetOrNewerInTitleUrl && yearsInTitleUrl.all { it < targetYr }
                    if (isYearAnchoredCatalogQuery && targetYr >= currentYearNow && hasOnlyOlderInTitleUrl) {
                        return
                    }
                    if (hasOnlyOlderInTitleUrl) {
                        score -= 320
                    } else {
                        val allYearsInHay = oldYearsRx.findAll("$haystack $normUrl").mapNotNull { it.groupValues[1].toIntOrNull() }.toList()
                        val mentionsOldYear = allYearsInHay.any { it in (targetYr - 6) until targetYr }
                        val mentionsCurrentOrFutureYear = allYearsInHay.any { it >= targetYr }
                        if (mentionsOldYear && !mentionsCurrentOrFutureYear) {
                            score -= 180
                        }
                    }
                    if (src.timestamp.isBlank() && src.sourceType != "FACT_DB") {
                        score -= 35
                    }
                }
                score += recencyBoost

                seenUrls.add(normUrl)
                domainCounts[normDomain] = domainCount + 1
                candidates.add(Triple(src, score, keywordHits))
            }

            liveStructuredResults.forEach { evaluateAndAdd(it, baseScore = 115, strictRelevance = false) }
            if (isBroadNewsRoundup) {
                broadHeadlinesResults.forEach { evaluateAndAdd(it, baseScore = 95, strictRelevance = false) }
            }
            val skipNewsFallback = !isNewsIntent && !isLiveTodayIntent && !isMatchupQuery &&
                (isSongOrAlbumQuery || isLyricsIntent || isVideoOrStoryExplainIntent || isMovieCatalogQuery || isGuideOrListIntent)
            if (isGuideOrListIntent || isLyricsIntent || isVideoOrStoryExplainIntent) {
                ddgHtmlResults.forEach { evaluateAndAdd(it, baseScore = 70, strictRelevance = true) }
                ddgInstantResults.forEach { evaluateAndAdd(it, baseScore = 45, strictRelevance = true) }
                if (!skipNewsFallback) {
                    bingNewsResults.forEach { evaluateAndAdd(it, baseScore = 35, strictRelevance = true) }
                    googleNewsResults.forEach { evaluateAndAdd(it, baseScore = 25, strictRelevance = true) }
                }
            } else if (isTimelessEntityQuery) {
                ddgInstantResults.forEach { evaluateAndAdd(it, baseScore = 76, strictRelevance = true) }
                ddgHtmlResults.forEach { evaluateAndAdd(it, baseScore = 72, strictRelevance = true) }
                wikiResults.forEach { evaluateAndAdd(it, baseScore = 88, strictRelevance = false) }
                wikidataResults.forEach { evaluateAndAdd(it, baseScore = 66, strictRelevance = false) }
                googleNewsResults.forEach { evaluateAndAdd(it, baseScore = 26, strictRelevance = true) }
                bingNewsResults.forEach { evaluateAndAdd(it, baseScore = 24, strictRelevance = true) }
            } else {
                googleNewsResults.forEach { evaluateAndAdd(it, baseScore = 55, strictRelevance = !isBroadNewsRoundup) }
                bingNewsResults.forEach { evaluateAndAdd(it, baseScore = 52, strictRelevance = !isBroadNewsRoundup) }
                ddgInstantResults.forEach { evaluateAndAdd(it, baseScore = 40, strictRelevance = true) }
                ddgHtmlResults.forEach { evaluateAndAdd(it, baseScore = 42, strictRelevance = true) }
            }
            // Multi-source safety net: never flood creative/music/lyrics queries with unrelated breaking news
            if (candidates.size < 4) {
                val safetyPool = if (skipNewsFallback) ddgHtmlResults else (googleNewsResults + bingNewsResults + ddgHtmlResults)
                safetyPool.forEach {
                    if (candidates.size < 8) evaluateAndAdd(it, baseScore = 38, strictRelevance = false)
                }
            }
            comparisonEntityResults.forEach { (_, list) ->
                list.take(2).forEach { evaluateAndAdd(it, baseScore = 72, strictRelevance = false) }
            }

            val nonStopEntityTerms = coreKeywords
                .filter { it.length >= 4 && !isFunctionalStopWord(it) }
                .ifEmpty { topicKeywords.filter { it.length >= 4 && !isFunctionalStopWord(it) } }
            val minEntityHits = if (nonStopEntityTerms.size >= 3) 2 else 1
            if (nonStopEntityTerms.isNotEmpty()) {
                wikiResults.forEach { w ->
                    val haystack = "${w.title} ${w.snippet}".lowercase(Locale.ROOT)
                    val hits = nonStopEntityTerms.count { kw ->
                        val kwAlt = if (kw.contains("aa")) kw.replace("aa", "a") else ""
                        val kwW = if (kw.contains("v")) kw.replace("v", "w") else if (kw.contains("w")) kw.replace("w", "v") else ""
                        Regex("""\b${Regex.escape(kw)}\b""").containsMatchIn(haystack) ||
                            (kwAlt.isNotBlank() && Regex("""\b${Regex.escape(kwAlt)}\b""").containsMatchIn(haystack)) ||
                            (kwW.isNotBlank() && Regex("""\b${Regex.escape(kwW)}\b""").containsMatchIn(haystack))
                    }
                    if (hits >= minEntityHits) {
                        evaluateAndAdd(w, baseScore = 40, strictRelevance = false)
                    }
                }
                wikidataResults.forEach { wd ->
                    val haystack = "${wd.title} ${wd.snippet}".lowercase(Locale.ROOT)
                    val hits = nonStopEntityTerms.count { kw ->
                        val kwAlt = if (kw.contains("aa")) kw.replace("aa", "a") else ""
                        val kwW = if (kw.contains("v")) kw.replace("v", "w") else if (kw.contains("w")) kw.replace("w", "v") else ""
                        Regex("""\b${Regex.escape(kw)}\b""").containsMatchIn(haystack) ||
                            (kwAlt.isNotBlank() && Regex("""\b${Regex.escape(kwAlt)}\b""").containsMatchIn(haystack)) ||
                            (kwW.isNotBlank() && Regex("""\b${Regex.escape(kwW)}\b""").containsMatchIn(haystack))
                    }
                    if (hits >= minEntityHits) {
                        evaluateAndAdd(wd, baseScore = 35, strictRelevance = false)
                    }
                }
            }

            // Helpers for accent-folding and typo-tolerant matching used across gap-fill and Layer 2 gating
            fun foldAccents(s: String): String =
                java.text.Normalizer.normalize(s, java.text.Normalizer.Form.NFD)
                    .replace(Regex("""\p{InCombiningDiacriticalMarks}+"""), "")
            fun editDistanceLeq(a: String, b: String, maxDist: Int): Boolean {
                if (kotlin.math.abs(a.length - b.length) > maxDist) return false
                var prev = IntArray(b.length + 1) { it }
                var curr = IntArray(b.length + 1)
                for (i in 1..a.length) {
                    curr[0] = i
                    var rowMin = curr[0]
                    for (j in 1..b.length) {
                        val cost = if (a[i - 1] == b[j - 1]) 0 else 1
                        curr[j] = minOf(prev[j] + 1, curr[j - 1] + 1, prev[j - 1] + cost)
                        if (curr[j] < rowMin) rowMin = curr[j]
                    }
                    if (rowMin > maxDist) return false
                    val tmp = prev; prev = curr; curr = tmp
                }
                return prev[b.length] <= maxDist
            }
            fun fuzzyWordMatch(kw: String, hayFolded: String, hayWords: List<String>): Boolean {
                val kwFolded = foldAccents(kw)
                if (Regex("""\b${Regex.escape(kwFolded)}\b""").containsMatchIn(hayFolded)) return true
                if (kwFolded.length >= 5 && hayFolded.contains(kwFolded)) return true
                if (kwFolded.length >= 4) {
                    val maxDist = if (kwFolded.length >= 6) 2 else 1
                    return hayWords.any { w ->
                        w.length >= 4 && w.first() == kwFolded.first() && editDistanceLeq(kwFolded, w, maxDist)
                    }
                }
                return false
            }

            // 2-Hop Canonical Recovery for Soundtrack/Movie Catalog queries (e.g. minor typos like "sarrinodu" -> "Sarrainodu")
            if ((isSongOrAlbumQuery || isMovieCatalogQuery) &&
                wikiResults.isNotEmpty() &&
                liveStructuredResults.none { it.domain.equals("music.apple.com", ignoreCase = true) }
            ) {
                val topWikiTitle = wikiResults.firstOrNull()?.title
                    ?.replace(Regex("""\s*[-–—]\s*Wikipedia.*$""", RegexOption.IGNORE_CASE), "")
                    ?.replace(Regex("""\s*\([^)]+\)\s*$"""), "")
                    ?.trim()
                    .orEmpty()
                val topWikiLow = topWikiTitle.lowercase(Locale.ROOT)
                val wikiHayWords = topWikiLow.split(Regex("""[^a-z0-9]+""")).filter { it.length >= 3 }
                val matchesEntityOrTypo = topWikiTitle.length >= 3 && (
                    nonStopEntityTerms.isEmpty() ||
                        nonStopEntityTerms.any { kw -> fuzzyWordMatch(kw, topWikiLow, wikiHayWords) }
                    )
                if (matchesEntityOrTypo) {
                    val canonicalItunes = runCatching {
                        fetchItunesCatalogSource(topWikiTitle, isSong = isSongOrAlbumQuery)
                    }.getOrDefault(emptyList())
                    canonicalItunes.forEach { evaluateAndAdd(it, baseScore = 115, strictRelevance = false) }
                }
            }

            // 2-Hop Gap-Fill: if a compared entity still has 0 matching sources, run an evergreen web search + Wikipedia bio lookup
            // so classic/older subjects (e.g. Breaking Bad vs a trending 2026 show) never end up with "No recent source provided".
            if (comparisonEntities.size >= 2) {
                val missingEntities = comparisonEntities.filter { entity ->
                    val tokensE = entity.lowercase(Locale.ROOT).split(Regex("\\s+")).filter { it.length >= 3 }
                    candidates.none { (src, _, _) ->
                        val titleLow = src.title.lowercase(Locale.ROOT)
                        tokensE.isNotEmpty() && tokensE.all { t -> titleLow.contains(t) }
                    }
                }
                if (missingEntities.isNotEmpty()) {
                    val gapHint = if (isLiveTodayIntent && !isHistoricalQuery) "$currentYearNow latest" else "overview rating reviews"
                    val gapWebDeferreds = missingEntities.map { ent ->
                        async { fetchDuckDuckGoHtml("$ent $gapHint", max = 3, freshOnly = isLiveTodayIntent && !isHistoricalQuery) }
                    }
                    val gapWikiDeferreds = missingEntities.map { ent ->
                        async { fetchWikipediaEntityBio(ent) }
                    }
                    val gapResults = gapWebDeferreds.flatMap { runCatching { it.await() }.getOrDefault(emptyList()) } +
                        gapWikiDeferreds.mapNotNull { runCatching { it.await() }.getOrNull() }
                    gapResults.forEach { evaluateAndAdd(it, baseScore = 76, strictRelevance = false) }
                }
            }

            // STAGE 2: Escalate to AI-native / news APIs when Stage 1 strong (and, for time-sensitive queries, fresh) sources fall short
            fun countStrongCandidates(): Int {
                val minCore = if (coreKeywords.size >= 2) minOf(2, coreKeywords.size) else 1
                return candidates.count { (src, _, _) ->
                    if (src.sourceType == "FACT_DB") return@count true
                    if (isLiveTodayIntent && src.timestamp.isNotBlank() && !isFreshEnoughForUpdate(src)) return@count false
                    if (src.sourceType == "ENCYCLOPEDIA") return@count !isLiveTodayIntent
                    val hay = "${src.title} ${src.snippet}".lowercase(Locale.ROOT)
                    coreKeywords.count { kw -> hay.contains(kw) } >= minCore
                }
            }
            val freshMatchCount = if (isNewsIntent || isLiveTodayIntent) {
                candidates.count { (src, _, _) ->
                    src.sourceType == "FACT_DB" || isFreshEnoughForUpdate(src) ||
                        (explicitRequestedYear != null && "${src.title} ${src.url}".contains(explicitRequestedYear.toString()))
                }
            } else 0
            // Keep all API-key search providers strictly as fallback options to preserve daily/monthly quotas.
            val hasRequestedYearMatches = explicitRequestedYear == null || candidates.count { (src, _, _) ->
                "${src.title} ${src.url} ${src.timestamp}".contains(explicitRequestedYear.toString())
            } >= 2
            val needsFreshEscalation = !isHistoricalQuery && ((isNewsIntent || isLiveTodayIntent) && freshMatchCount < 2 || !hasRequestedYearMatches)
            val strongFreeCount = countStrongCandidates()
            val minNeeded = minOf(maxResults, 4)
            if (strongFreeCount < minNeeded || needsFreshEscalation) {
                if (isNewsIntent && (countStrongCandidates() < minNeeded || needsFreshEscalation)) {
                    val newsSlots = listOf<suspend () -> List<CorroboratedSource>>(
                        { fetchGNewsApi(primaryQuery, max = 3) },
                        { fetchNewsApi(primaryQuery, max = 3) },
                        { fetchNewsDataApi(primaryQuery, max = 3) }
                    )
                    val startIdx = ((System.currentTimeMillis() / 1000L) % newsSlots.size).toInt()
                    var paidNews = runCatching { newsSlots[startIdx]() }.getOrDefault(emptyList())
                    if (paidNews.isEmpty()) {
                        paidNews = runCatching { newsSlots[(startIdx + 1) % newsSlots.size]() }.getOrDefault(emptyList())
                    }
                    paidNews.forEach { evaluateAndAdd(it, baseScore = 60, strictRelevance = true) }
                }

                // TinyFish Search fallback (rare backup only — 30 RPM cap!):
                // Only fire when allowed, free Stage 1 + news APIs found < 2 strong hits, and within our 6/min sliding window.
                val afterNewsCount = countStrongCandidates()
                if (allowTinyFishFallback && afterNewsCount < minOf(maxResults, 2) && BuildConfig.FOKK_AI_TINYFISH_KEY.isNotBlank() && isProviderReady("tinyfish")) {
                    val tinyQuery = if (primaryQuery.length >= 6) primaryQuery else cleanQuery
                    val tinyResults = runCatching {
                        fetchTinyFishSearch(tinyQuery, max = maxResults)
                    }.getOrDefault(emptyList())
                    tinyResults.forEach { evaluateAndAdd(it, baseScore = 68, strictRelevance = true) }
                }
            }

            // Universal low-signal filter for news/briefing queries: keep real newsrooms & primary sources,
            // never replace headlines with random Facebook/Instagram posts or SEO "School Assembly" stub pages.
            val userAskedSocial = Regex("""\b(?:facebook|fb|instagram|ig|tiktok|pinterest|reddit|tweet|twitter|x\.com|social\s+media)\b""").containsMatchIn(qLower)
            val userAskedWiki = Regex("""\b(?:wikipedia|wiki|history\s+of|what\s+is|who\s+is|founded|about\s+the\s+newspaper)\b""").containsMatchIn(qLower)
            val seoFillerTitleRx = Regex(
                """\b(?:school\s+assembly|morning\s+assembly|assembly\s+news|news\s+(?:headlines?\s+)?for\s+students|gk\s+quiz|current\s+affairs\s+quiz|thought\s+of\s+the\s+day|thought\s+for\s+the\s+day|wordle\s+hint|daily\s+horoscope|lottery\s+result)\b""",
                RegexOption.IGNORE_CASE
            )
            val genericNewsHomepageTitleRx = Regex(
                """^(?:latest|breaking|today'?s|top)\s+(?:news|headlines?)\b.*(?:headlines?|top\s+stories|breaking\s+news|current\s+affairs|updates?)|^(?:[a-z]+\s+)?news\s*\|\s*today'?s\s+top\s+stories$""",
                RegexOption.IGNORE_CASE
            )
            val socialSpamHosts = setOf("facebook.com", "m.facebook.com", "fb.com", "instagram.com", "tiktok.com", "pinterest.com", "linkedin.com")
            val qualityFilteredCandidates = if (isNewsIntent && !userAskedSocial) {
                val cleaned = candidates.filter { (src, _, _) ->
                    val dom = src.domain.lowercase(Locale.ROOT).removePrefix("www.").removePrefix("m.")
                    val isSocialSpam = socialSpamHosts.any { dom == it || dom.endsWith(".$it") }
                    val isSeoFiller = seoFillerTitleRx.containsMatchIn("${src.title} ${src.snippet.take(180)}")
                    val isPublisherWiki = src.sourceType == "ENCYCLOPEDIA" && !userAskedWiki
                    val pathPart = runCatching { java.net.URI(src.url).path.orEmpty().trim('/') }.getOrDefault("")
                    val isGenericHome = genericNewsHomepageTitleRx.containsMatchIn(src.title.trim()) ||
                        (pathPart.isEmpty() && !Regex("""\d""").containsMatchIn(src.title))
                    !isSocialSpam && !isSeoFiller && !isPublisherWiki && !isGenericHome
                }
                cleaned.ifEmpty {
                    candidates.filter { (src, _, _) ->
                        val dom = src.domain.lowercase(Locale.ROOT).removePrefix("www.").removePrefix("m.")
                        !socialSpamHosts.any { dom == it || dom.endsWith(".$it") } &&
                            !seoFillerTitleRx.containsMatchIn("${src.title} ${src.snippet.take(180)}") &&
                            (src.sourceType != "ENCYCLOPEDIA" || userAskedWiki)
                    }
                }.ifEmpty { candidates }
            } else {
                candidates
            }

            // Layer 2 Relevance Gate: never pass off-topic articles (e.g. Temu or crime news on a song query)
            // when the query specifies concrete topic entities that have zero match in the candidate.
            // Uses accent-folding and light prefix/edit tolerance so minor user typos (e.g. magalahais/magalhaes) still match.
            // Broad news roundups (e.g. "Today's top headlines" / "Give concise numbered takeaways...") must NOT
            // drop real breaking newsroom stories just because a headline lacks meta words like "concise" or "headlines".
            val relevantCandidates = if (!isBroadNewsRoundup && (coreKeywords.size >= 2 || subjectEntityKeywords.isNotEmpty())) {
                val minCoreMatches = minOf(2, coreKeywords.size)
                qualityFilteredCandidates.filter { (src, _, _) ->
                    if (src.sourceType == "FACT_DB") return@filter true
                    val hayFolded = foldAccents("${src.title} ${src.snippet}".lowercase(Locale.ROOT))
                    val hayWords = hayFolded.split(Regex("""[^\p{L}\p{N}]+""")).filter { it.length >= 4 }
                    val hitCount = coreKeywords.count { kw -> fuzzyWordMatch(kw, hayFolded, hayWords) }
                    val subjectMatch = if (subjectEntityKeywords.isNotEmpty()) {
                        val minSubj = if (subjectEntityKeywords.size >= 3) 2 else 1
                        subjectEntityKeywords.count { kw -> fuzzyWordMatch(kw, hayFolded, hayWords) } >= minSubj
                    } else true
                    subjectMatch && hitCount >= minCoreMatches
                }
            } else {
                qualityFilteredCandidates
            }
            // Universal recency boost for time-sensitive / news / live / ranking queries across ALL feeds
            val nowMsForSort = System.currentTimeMillis()
            val recencyDateFormats = listOf(
                "EEE, dd MMM yyyy HH:mm:ss Z", "EEE, dd MMM yyyy HH:mm:ss z",
                "EEE, dd MMM yyyy", "yyyy-MM-dd'T'HH:mm:ss", "yyyy-MM-dd"
            )
            fun parseAgeDays(tsRaw: String): Long? {
                val ts = tsRaw.trim()
                if (ts.isBlank()) return null
                val tl = ts.lowercase(Locale.ROOT)
                if (Regex("""\b(?:just now|today|\d+\s*(?:m|min|mins|minute|minutes|h|hr|hrs|hour|hours)\s+ago)\b""").containsMatchIn(tl)) return 0L
                if (tl.contains("yesterday")) return 1L
                Regex("""\b(\d{1,2})\s*d(?:ays?)?\s+ago\b""").find(tl)?.groupValues?.get(1)?.toLongOrNull()?.let { return it }
                val parsedMs = recencyDateFormats.asSequence().mapNotNull { fmt ->
                    runCatching {
                        java.text.SimpleDateFormat(fmt, Locale.US)
                            .parse(ts.take(if (fmt == "yyyy-MM-dd") 10 else ts.length))?.time
                    }.getOrNull()
                }.firstOrNull() ?: return null
                val diffDays = (nowMsForSort - parsedMs) / 86_400_000L
                return if (diffDays >= -1L) diffDays.coerceAtLeast(0L) else null
            }
            val hasTargetYearCandidates = explicitRequestedYear != null && !isHistoricalQuery && relevantCandidates.count { (src, _, _) ->
                "${src.title} ${src.url} ${src.timestamp}".contains(explicitRequestedYear.toString())
            } >= 2
            val yearScopedCandidates = if (hasTargetYearCandidates) {
                val yrRx = Regex("""\b(201\d|202\d)\b""")
                relevantCandidates.filter { (src, _, _) ->
                    if (src.sourceType == "FACT_DB") return@filter true
                    val titleUrlYrs = yrRx.findAll("${src.title} ${src.url}").mapNotNull { it.groupValues[1].toIntOrNull() }.toList()
                    titleUrlYrs.isEmpty() || titleUrlYrs.any { it >= explicitRequestedYear!! } ||
                        src.timestamp.contains(explicitRequestedYear.toString())
                }.ifEmpty { relevantCandidates }
            } else relevantCandidates
            val hasFreshCandidates = (isNewsIntent || isLiveTodayIntent) && yearScopedCandidates.count { (src, _, _) ->
                (parseAgeDays(src.timestamp) ?: 999L) <= 14L
            } >= 2
            // Universal cross-source spec/number consensus (country-, language-, and brand-agnostic):
            // boosts unflagged snippets that agree with >= 2 distinct domains and penalizes lone outlier
            // numbers on non-authoritative WEB pages when authoritative consensus already exists.
            val specBrandRoots = extractFirstPartyBrandRoots(comparisonEntities, focalEntityPhrases, subjectEntityKeywords)
            val unitValueDomains = mutableMapOf<String, MutableMap<String, MutableSet<String>>>()
            val candidateSpecPairs = yearScopedCandidates.map { (src, _, _) ->
                val dom = src.domain.lowercase(Locale.ROOT).removePrefix("www.")
                val pairs = extractConsensusSpecPairs("${src.title} ${src.snippet}")
                for ((unit, num) in pairs) {
                    unitValueDomains.getOrPut(unit) { mutableMapOf() }
                        .getOrPut(num) { mutableSetOf() }
                        .add(dom)
                }
                pairs
            }
            val consensusRequiredCount = if (comparisonEntities.size >= 2) 2 else 1
            val consensusAdjustedCandidates = yearScopedCandidates.mapIndexed { idx, triple ->
                val (src, score, kwHits) = triple
                val dom = src.domain.lowercase(Locale.ROOT).removePrefix("www.")
                val isTrusted = isReputableDomain(dom) || isOfficialInstitutionDomain(dom) || isFirstPartyEntityDomain(dom, specBrandRoots)
                val pairs = candidateSpecPairs[idx]
                if (pairs.isEmpty()) {
                    triple
                } else {
                    var delta = 0
                    var agreed = 0
                    var outliers = 0
                    for ((unit, num) in pairs) {
                        val valMap = unitValueDomains[unit] ?: continue
                        val countForThis = valMap[num]?.size ?: 0
                        val corroboratedVals = valMap.count { it.value.size >= 2 }
                        if (countForThis >= 2) {
                            agreed++
                        } else if (!isTrusted && src.sourceType == "WEB" && corroboratedVals >= consensusRequiredCount) {
                            outliers++
                        }
                    }
                    delta += (agreed * 8).coerceAtMost(24)
                    delta -= (outliers * 12).coerceAtMost(30)
                    Triple(src, score + delta, kwHits)
                }
            }
            val sortedCandidates = consensusAdjustedCandidates.sortedByDescending { (src, score, _) ->
                if (isNewsIntent || isLiveTodayIntent || isStrictLiveUpdateQuery) {
                    val ageDays = parseAgeDays(src.timestamp)
                    val recencyAdj = when {
                        ageDays == null -> 0
                        ageDays <= 2L -> 28
                        ageDays <= 7L -> 18
                        ageDays <= 14L -> 10
                        ageDays <= 30L -> 2
                        hasFreshCandidates && ageDays > 60L -> -22
                        else -> -8
                    }
                    score + recencyAdj
                } else {
                    score
                }
            }.map { it.first }
            val topRanked = if (comparisonEntities.size >= 2) {
                val balanced = mutableListOf<CorroboratedSource>()
                val usedUrls = mutableSetOf<String>()
                for (ent in comparisonEntities.take(3)) {
                    val entTokens = ent.lowercase(Locale.ROOT).split(Regex("\\s+")).filter { it.length >= 3 }
                    val matches = sortedCandidates.filter { src ->
                        !usedUrls.contains(src.url) && entTokens.any { t ->
                            "${src.title} ${src.snippet}".lowercase(Locale.ROOT).contains(t)
                        }
                    }.take(2)
                    matches.forEach {
                        balanced.add(it)
                        usedUrls.add(it.url)
                    }
                }
                for (src in sortedCandidates) {
                    if (balanced.size >= maxResults) break
                    if (usedUrls.add(src.url)) balanced.add(src)
                }
                balanced.take(maxResults)
            } else {
                sortedCandidates.take(maxResults)
            }

            // Reserve verified per-entity Wikipedia bios outside the news cap so breaking news
            // keeps all its slots while the LLM always receives each entity's true affiliation/role.
            val existingUrlsLower = topRanked.map { it.url.trim().lowercase(Locale.ROOT) }.toSet()
            val reservedEntityBios = entityBioResults.filter { bio ->
                bio.url.trim().lowercase(Locale.ROOT) !in existingUrlsLower
            }.take(3)
            val topRankedWithBios = if (reservedEntityBios.isNotEmpty()) topRanked + reservedEntityBios else topRanked

            // Deep-enrich up to 3 top non-encyclopedia web results (skip JS-only streaming/media landing pages that block HTTP)
            val indicesToEnrich = topRankedWithBios.mapIndexedNotNull { idx, src ->
                val d = src.domain.lowercase(Locale.ROOT)
                val isUnreadableMediaSite = d.contains("imdb.com") || d.contains("spotify.com") ||
                    d.contains("jiosaavn.com") || d.contains("music.apple.com") ||
                    d.contains("gaana.com") || d.contains("wynk.in") || d.contains("youtube.com")
                val isEnrichable = src.sourceType != "ENCYCLOPEDIA" &&
                    src.sourceType != "FACT_DB" &&
                    (src.snippet.length < 900 || src.snippet.endsWith("...") || src.snippet.endsWith("…")) &&
                    !isUnreadableMediaSite
                if (isEnrichable) idx else null
            }.sortedBy { idx ->
                val src = topRankedWithBios[idx]
                when {
                    src.snippet.trim().length < 220 -> 0
                    src.url.contains("news.google.com") -> 1
                    else -> 2
                }
            }.take(8)

            if (indicesToEnrich.isEmpty()) {
                topRankedWithBios
            } else {
                // Fallback TinyFish Fetch: max 1/query normally; allow up to 2 ONLY on tabular/stats-heavy queries when free static HTML had no [TABLE]
                val isTabularOrStatsQuery = Regex("""\b(standings?|points?\s+table|league\s+table|top\s+scorers?|leaders?|stats?|statistics|box\s*score|scoreboard|compare|comparison|vs\.?|versus|specs?|specifications?|table|rankings?|ratings?)\b""")
                    .containsMatchIn(qLower)
                val tinyFetchRemaining = java.util.concurrent.atomic.AtomicInteger(if (isTabularOrStatsQuery) 2 else 1)
                val enrichedMap = indicesToEnrich.map { idx ->
                    idx to async {
                        val localExcerpt = fetchReadableArticleExcerpt(topRankedWithBios[idx].url, isGuideOrListIntent, coreKeywords)
                        val missingNeededTable = isTabularOrStatsQuery && !localExcerpt.contains("[TABLE]")
                        if (localExcerpt.isNotBlank() && !missingNeededTable) {
                            localExcerpt
                        } else if (allowTinyFishFallback &&
                            BuildConfig.FOKK_AI_TINYFISH_KEY.isNotBlank() &&
                            isProviderReady("tinyfish_fetch") &&
                            tinyFetchRemaining.getAndDecrement() > 0
                        ) {
                            // Fallback to TinyFetch only when free Readability4J/HTTP extraction fails or a stats query lacks static [TABLE] data
                            val tiny = fetchTinyFishContent(topRankedWithBios[idx].url, coreKeywords)
                            tiny.ifBlank { localExcerpt }
                        } else {
                            localExcerpt
                        }
                    }
                }.associate { (idx, def) ->
                    idx to runCatching { def.await() }.getOrDefault("")
                }

                topRankedWithBios.mapIndexed { idx, src ->
                    val excerpt = enrichedMap[idx].orEmpty()
                    when {
                        excerpt.isBlank() -> src
                        src.snippet.isBlank() -> src.copy(snippet = excerpt)
                        excerpt.contains(src.snippet.take(60), ignoreCase = true) -> src.copy(snippet = excerpt)
                        excerpt.length > 80 -> src.copy(snippet = "${src.snippet.trim()} | $excerpt".take(2800))
                        else -> src
                    }
                }
            }
        }

        // ── Anti-hallucination post-processing ──────────────────────────────
        // 1. Deduplicate syndicated wire stories by title similarity (Jaccard ≥70%)
        // 2. Assign stance (SUPPORTS/PARTIAL/CONTRADICTS) based on snippet content
        val processedResults = deduplicateByTitle(finalResults).map { src ->
            val stance = detectStance(src.snippet, cleanQuery)
            if (stance != src.stance) src.copy(stance = stance) else src
        }

        if (processedResults.isNotEmpty()) {
            searchCache[cacheKey] = CachedSearchEntry(processedResults, System.currentTimeMillis())
        }
        processedResults
    }

    /**
     * Fallback web search via TinyFish Search API (GET https://api.search.tinyfish.ai).
     * Only invoked in Stage 2 when free in-browser Stage 1 sources fall short.
     */
    fun fetchTinyFishSearch(query: String, max: Int = 6): List<CorroboratedSource> {
        val apiKey = BuildConfig.FOKK_AI_TINYFISH_KEY.trim()
        if (apiKey.isBlank() || !isProviderReady("tinyfish")) return emptyList()
        if (!tryAcquireTinyFishSlot(tinyFishSearchHitsMs, maxPerMinute = 6)) return emptyList()
        val results = mutableListOf<CorroboratedSource>()
        var conn: HttpURLConnection? = null
        try {
            val encoded = java.net.URLEncoder.encode(query.take(180), StandardCharsets.UTF_8.name())
            conn = (URL("https://api.search.tinyfish.ai?query=$encoded").openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                setRequestProperty("X-API-Key", apiKey)
                setRequestProperty("Accept", "application/json")
                connectTimeout = 5000
                readTimeout = 7000
            }
            val code = conn.responseCode
            if (code == HttpURLConnection.HTTP_OK) {
                val body = conn.inputStream.bufferedReader(StandardCharsets.UTF_8).use { it.readText() }
                val arr = JSONObject(body).optJSONArray("results") ?: JSONArray()
                for (i in 0 until minOf(arr.length(), max)) {
                    val obj = arr.optJSONObject(i) ?: continue
                    val title = cleanHtmlText(obj.optString("title", ""))
                    val url = obj.optString("url", "").trim()
                    val snippet = cleanHtmlText(obj.optString("snippet", ""))
                    val published = obj.optString("date", "").trim()
                    val domain = runCatching { Uri.parse(url).host }.getOrNull().orEmpty().removePrefix("www.")
                    if (title.isNotBlank() && url.startsWith("http") && domain.isNotBlank()) {
                        results.add(
                            CorroboratedSource(
                                title = title,
                                url = url,
                                domain = domain,
                                snippet = snippet.take(360),
                                timestamp = published,
                                sourceType = when {
                                    domain.contains("wikipedia.org") -> "ENCYCLOPEDIA"
                                    published.isNotBlank() || isReputableDomain(domain) -> "NEWS"
                                    else -> "WEB"
                                }
                            )
                        )
                    }
                }
            } else if (code == 401 || code == 402 || code == 403 || code == 429) {
                markProviderCooldown("tinyfish", code)
            }
        } catch (_: Exception) {
        } finally {
            conn?.disconnect()
        }
        return results
    }

    /**
     * Fallback full-page content extraction via TinyFish Fetch API (POST https://api.fetch.tinyfish.ai).
     * Only invoked when in-browser HTTP extraction returns empty (e.g. JS-rendered or anti-bot pages).
     */
    fun fetchTinyFishContent(url: String, focusKeywords: List<String> = emptyList()): String {
        val apiKey = BuildConfig.FOKK_AI_TINYFISH_KEY.trim()
        if (apiKey.isBlank() || !url.startsWith("http") || !isProviderReady("tinyfish_fetch")) return ""
        if (!tryAcquireTinyFishSlot(tinyFishFetchHitsMs, maxPerMinute = 4)) return ""
        var conn: HttpURLConnection? = null
        return try {
            val payload = JSONObject().apply {
                put("urls", JSONArray().put(url))
            }.toString().toByteArray(StandardCharsets.UTF_8)
            conn = (URL("https://api.fetch.tinyfish.ai").openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                setRequestProperty("X-API-Key", apiKey)
                setRequestProperty("Content-Type", "application/json")
                setRequestProperty("Accept", "application/json")
                setFixedLengthStreamingMode(payload.size)
                connectTimeout = 5000
                readTimeout = 8000
                doOutput = true
            }
            conn.outputStream.use { it.write(payload) }
            val code = conn.responseCode
            if (code == HttpURLConnection.HTTP_OK) {
                val body = conn.inputStream.bufferedReader(StandardCharsets.UTF_8).use { it.readText() }
                val arr = JSONObject(body).optJSONArray("results") ?: return ""
                val first = arr.optJSONObject(0) ?: return ""
                val rawText = cleanHtmlText(first.optString("text", ""))
                if (rawText.length < 60) return ""
                val blocks = rawText.split(Regex("""(?:\n+|\s{2,}|(?<=[.!?])\s+(?=[A-Z]))"""))
                    .map { it.trim() }
                    .filter { it.length >= 45 }
                if (blocks.size <= 6 || focusKeywords.isEmpty()) {
                    blocks.take(6).joinToString(" | ").take(1500)
                } else {
                    val bestIdx = blocks.indices.maxByOrNull { idx ->
                        val bLower = blocks[idx].lowercase(Locale.ROOT)
                        focusKeywords.count { kw -> bLower.contains(kw) }
                    } ?: 0
                    val startIdx = (bestIdx - 1).coerceAtLeast(0)
                    val endIdx = (startIdx + 5).coerceAtMost(blocks.lastIndex)
                    blocks.subList(startIdx, endIdx + 1).joinToString(" | ").take(1500)
                }
            } else {
                if (code == 401 || code == 402 || code == 403 || code == 429) {
                    markProviderCooldown("tinyfish_fetch", code)
                }
                ""
            }
        } catch (_: Exception) {
            ""
        } finally {
            conn?.disconnect()
        }
    }

    fun fetchGNewsApi(query: String, max: Int = 3): List<CorroboratedSource> {
        val keys = BuildConfig.FOKK_AI_GNEWS_KEYS.split(",").map { it.trim() }.filter { it.isNotBlank() }
        if (keys.isEmpty()) return emptyList()
        val start = Math.floorMod(gnewsCursor.getAndIncrement(), keys.size)
        for (offset in keys.indices) {
            val idx = (start + offset) % keys.size
            val pid = "gnews_$idx"
            if (!isProviderReady(pid)) continue
            val apiKey = keys[idx]
            var conn: HttpURLConnection? = null
            try {
                val urlStr = if (isBroadBreakingNewsQuery(query)) {
                    "https://gnews.io/api/v4/top-headlines?lang=en&max=$max&apikey=$apiKey"
                } else {
                    "https://gnews.io/api/v4/search?q=${Uri.encode(query)}&lang=en&max=$max&apikey=$apiKey"
                }
                conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
                    setRequestProperty("User-Agent", USER_AGENT)
                    connectTimeout = CONNECT_TIMEOUT_MS
                    readTimeout = READ_TIMEOUT_MS
                }
                val code = conn.responseCode
                if (code == HttpURLConnection.HTTP_OK) {
                    val jsonText = conn.inputStream.bufferedReader(StandardCharsets.UTF_8).use { it.readText() }
                    val arr = JSONObject(jsonText).optJSONArray("articles") ?: continue   // BUG FIX: was `return emptyList()` — abandoned remaining API keys on first null response; `continue` tries next key instead
                    val results = mutableListOf<CorroboratedSource>()
                    for (i in 0 until arr.length()) {
                        val a = arr.optJSONObject(i) ?: continue
                        val title = cleanHtmlText(a.optString("title", ""))
                        val targetUrl = a.optString("url", "").trim()
                        val desc = cleanHtmlText(a.optString("description", ""))
                        val pubAt = a.optString("publishedAt", "").take(10)
                        val domain = runCatching { Uri.parse(targetUrl).host }.getOrNull().orEmpty().removePrefix("www.")
                        if (title.isNotBlank() && targetUrl.startsWith("http") && domain.isNotBlank() && !isBlockedDomain(domain)) {
                            results.add(CorroboratedSource(title, targetUrl, domain, desc, "NEWS", pubAt))
                        }
                    }
                    return results
                } else if (code == 401 || code == 403 || code == 429) {
                    markProviderCooldown(pid, code)
                }
            } catch (_: Exception) {
            } finally {
                conn?.disconnect()
            }
        }
        return emptyList()
    }

    /**
     * Fetches real-time news via NewsAPI.org.
     */
    fun fetchNewsApi(query: String, max: Int = 3): List<CorroboratedSource> {
        val apiKey = BuildConfig.FOKK_AI_NEWSAPI_KEY.trim()
        if (apiKey.isBlank() || !isProviderReady("newsapi")) return emptyList()
        val results = mutableListOf<CorroboratedSource>()
        var conn: HttpURLConnection? = null
        try {
            val urlStr = if (isBroadBreakingNewsQuery(query)) {
                "https://newsapi.org/v2/top-headlines?language=en&pageSize=$max&apiKey=$apiKey"
            } else {
                val sortBy = if (Regex("""\b(?:today|latest|breaking|live|recent|now)\b""", RegexOption.IGNORE_CASE).containsMatchIn(query)) "publishedAt" else "relevancy"
                "https://newsapi.org/v2/everything?q=${Uri.encode(query)}&language=en&sortBy=$sortBy&pageSize=$max&apiKey=$apiKey"
            }
            conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
                setRequestProperty("User-Agent", USER_AGENT)
                connectTimeout = CONNECT_TIMEOUT_MS
                readTimeout = READ_TIMEOUT_MS
            }
            val code = conn.responseCode
            if (code == HttpURLConnection.HTTP_OK) {
                val jsonText = conn.inputStream.bufferedReader(StandardCharsets.UTF_8).use { it.readText() }
                val arr = JSONObject(jsonText).optJSONArray("articles") ?: return results
                for (i in 0 until arr.length()) {
                    val a = arr.optJSONObject(i) ?: continue
                    val title = cleanHtmlText(a.optString("title", ""))
                    val targetUrl = a.optString("url", "").trim()
                    val desc = cleanHtmlText(a.optString("description", ""))
                    val pubAt = a.optString("publishedAt", "").take(10)
                    val domain = runCatching { Uri.parse(targetUrl).host }.getOrNull().orEmpty().removePrefix("www.")
                    if (title.isNotBlank() && !title.equals("[Removed]", true) && targetUrl.startsWith("http") && domain.isNotBlank() && !isBlockedDomain(domain)) {
                        results.add(CorroboratedSource(title, targetUrl, domain, desc, "NEWS", pubAt))
                    }
                }
            } else if (code == 401 || code == 426 || code == 429) {
                markProviderCooldown("newsapi", code)
            }
        } catch (_: Exception) {
        } finally {
            conn?.disconnect()
        }
        return results
    }

    /**
     * Fetches latest news dispatches via NewsData.io.
     */
    fun fetchNewsDataApi(query: String, max: Int = 3): List<CorroboratedSource> {
        val apiKey = BuildConfig.FOKK_AI_NEWSDATA_KEY.trim()
        if (apiKey.isBlank() || !isProviderReady("newsdata")) return emptyList()
        val results = mutableListOf<CorroboratedSource>()
        var conn: HttpURLConnection? = null
        try {
            val urlStr = "https://newsdata.io/api/1/latest?q=${Uri.encode(query)}&language=en&apikey=$apiKey"
            conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
                setRequestProperty("User-Agent", USER_AGENT)
                connectTimeout = CONNECT_TIMEOUT_MS
                readTimeout = READ_TIMEOUT_MS
            }
            val code = conn.responseCode
            if (code == HttpURLConnection.HTTP_OK) {
                val jsonText = conn.inputStream.bufferedReader(StandardCharsets.UTF_8).use { it.readText() }
                val arr = JSONObject(jsonText).optJSONArray("results") ?: return results
                for (i in 0 until minOf(arr.length(), max)) {
                    val a = arr.optJSONObject(i) ?: continue
                    val title = cleanHtmlText(a.optString("title", ""))
                    val targetUrl = a.optString("link", "").trim()
                    val desc = cleanHtmlText(a.optString("description", ""))
                    val pubAt = a.optString("pubDate", "").take(10)
                    val domain = runCatching { Uri.parse(targetUrl).host }.getOrNull().orEmpty().removePrefix("www.")
                    if (title.isNotBlank() && targetUrl.startsWith("http") && domain.isNotBlank() && !isBlockedDomain(domain)) {
                        results.add(CorroboratedSource(title, targetUrl, domain, desc.take(1200), "NEWS", pubAt))
                    }
                }
            } else if (code == 401 || code == 403 || code == 429) {
                markProviderCooldown("newsdata", code)
            }
        } catch (_: Exception) {
        } finally {
            conn?.disconnect()
        }
        return results
    }

    /**
     * Fetches real-time headlines and snippets from Bing News RSS feed.
     */
    fun fetchBingNews(query: String, max: Int = 5): List<CorroboratedSource> {
        val results = mutableListOf<CorroboratedSource>()
        var conn: HttpURLConnection? = null
        try {
            val encodedQuery = Uri.encode(query)
            val rssUrl = "https://www.bing.com/news/search?q=$encodedQuery&format=rss"
            conn = (URL(rssUrl).openConnection() as HttpURLConnection).apply {
                setRequestProperty("User-Agent", USER_AGENT)
                connectTimeout = CONNECT_TIMEOUT_MS
                readTimeout = READ_TIMEOUT_MS
            }

            if (conn.responseCode == HttpURLConnection.HTTP_OK) {
                val xml = conn.inputStream.bufferedReader(StandardCharsets.UTF_8).use { it.readText() }
                val itemRegex = Regex("<item>(.*?)</item>", RegexOption.DOT_MATCHES_ALL)
                val titleRegex = Regex("<title>(.*?)</title>", RegexOption.DOT_MATCHES_ALL)
                val linkRegex = Regex("<link>(.*?)</link>", RegexOption.DOT_MATCHES_ALL)
                val descRegex = Regex("<description>(.*?)</description>", RegexOption.DOT_MATCHES_ALL)
                val pubDateRegex = Regex("<pubDate>(.*?)</pubDate>", RegexOption.DOT_MATCHES_ALL)
                val sourceRegex = Regex("<News:Source>(.*?)</News:Source>", RegexOption.DOT_MATCHES_ALL)

                for (match in itemRegex.findAll(xml)) {
                    val itemContent = match.groupValues[1]
                    val rawTitle = titleRegex.find(itemContent)?.groupValues?.get(1).orEmpty()
                    val rawLink = linkRegex.find(itemContent)?.groupValues?.get(1).orEmpty()
                    val rawDesc = descRegex.find(itemContent)?.groupValues?.get(1).orEmpty()
                    val pubDate = pubDateRegex.find(itemContent)?.groupValues?.get(1).orEmpty()
                    val sourceName = sourceRegex.find(itemContent)?.groupValues?.get(1).orEmpty()

                    val unescapedLink = rawLink.replace("&amp;", "&").trim()
                    val targetUrl = if (unescapedLink.contains("url=")) {
                        val parsed = runCatching { Uri.parse(unescapedLink) }.getOrNull()
                        parsed?.getQueryParameter("url") ?: unescapedLink
                    } else {
                        unescapedLink
                    }

                    val domain = runCatching { Uri.parse(targetUrl).host }.getOrNull().orEmpty().removePrefix("www.")
                    if (domain.isBlank() || isBlockedDomain(domain)) continue

                    val cleanTitle = cleanHtmlText(rawTitle)
                    val cleanDesc = cleanHtmlText(rawDesc)
                    if (cleanTitle.isNotBlank() && targetUrl.startsWith("http")) {
                        // Keep the complete RFC-822 timestamp. Truncating it can cut the timezone
                        // (for example "GMT") and prevents the freshness validator from parsing it.
                        val formattedDate = pubDate.trim()
                        val snippet = when {
                            cleanDesc.isNotBlank() && sourceName.isNotBlank() -> "$cleanDesc ($sourceName)"
                            cleanDesc.isNotBlank() -> cleanDesc
                            sourceName.isNotBlank() -> sourceName
                            else -> cleanPublisherName(domain)
                        }

                        results.add(
                            CorroboratedSource(
                                title = cleanTitle,
                                url = targetUrl,
                                domain = domain,
                                snippet = snippet,
                                sourceType = "NEWS",
                                timestamp = formattedDate
                            )
                        )
                    }
                }
                if (results.size > 1) {
                    val sortedNewest = results.sortedByDescending { parseSourceTimestampMs(it.timestamp) ?: 0L }.take(max)
                    results.clear()
                    results.addAll(sortedNewest)
                }
            }
        } catch (_: Exception) {
        } finally {
            conn?.disconnect()
        }
        return results
    }

    /**
     * Fetches real-time instant encyclopedic / web abstract from DuckDuckGo API.
     */
    fun fetchDuckDuckGoInstant(query: String): List<CorroboratedSource> {
        val results = mutableListOf<CorroboratedSource>()
        var conn: HttpURLConnection? = null
        try {
            val encodedQuery = Uri.encode(query)
            val apiUrl = "https://api.duckduckgo.com/?q=$encodedQuery&format=json&no_html=1&skip_disambig=1"
            conn = (URL(apiUrl).openConnection() as HttpURLConnection).apply {
                setRequestProperty("User-Agent", USER_AGENT)
                connectTimeout = CONNECT_TIMEOUT_MS
                readTimeout = READ_TIMEOUT_MS
            }

            if (conn.responseCode == HttpURLConnection.HTTP_OK) {
                val jsonText = conn.inputStream.bufferedReader(StandardCharsets.UTF_8).use { it.readText() }
                val root = JSONObject(jsonText)
                val heading = root.optString("Heading", "").trim()
                val abstractText = root.optString("AbstractText", "").trim()
                val abstractUrl = root.optString("AbstractURL", "").trim()
                val abstractSource = root.optString("AbstractSource", "Web").trim()

                if (heading.isNotBlank() && abstractText.isNotBlank()) {
                    val domain = runCatching { Uri.parse(abstractUrl).host }.getOrNull().orEmpty().removePrefix("www.")
                    results.add(
                        CorroboratedSource(
                            title = "$heading - $abstractSource",
                            url = abstractUrl.ifBlank { "https://duckduckgo.com/?q=$encodedQuery" },
                            domain = domain.ifBlank { "duckduckgo.com" },
                            snippet = abstractText,
                            sourceType = "FACT_DB"
                        )
                    )
                }

                val relatedArr = root.optJSONArray("RelatedTopics")
                if (relatedArr != null) {
                    for (i in 0 until minOf(relatedArr.length(), 2)) {
                        val topic = relatedArr.optJSONObject(i) ?: continue
                        val text = topic.optString("Text", "").trim()
                        val firstUrl = topic.optString("FirstURL", "").trim()
                        if (text.isNotBlank() && firstUrl.isNotBlank()) {
                            val domain = runCatching { Uri.parse(firstUrl).host }.getOrNull().orEmpty().removePrefix("www.")
                            results.add(
                                CorroboratedSource(
                                    title = text.take(60),
                                    url = firstUrl,
                                    domain = domain.ifBlank { "duckduckgo.com" },
                                    snippet = text,
                                    sourceType = "WEB"
                                )
                            )
                        }
                    }
                }
            }
        } catch (_: Exception) {
        } finally {
            conn?.disconnect()
        }
        return results
    }

    /**
     * Extracts multi-perspective headlines or summary text from Google News RSS description HTML.
     */
    fun cleanGoogleNewsDescription(rawDesc: String): String {
        if (rawDesc.isBlank()) return ""
        val liMatches = Regex("<li[^>]*>(.*?)</li>", RegexOption.DOT_MATCHES_ALL).findAll(rawDesc)
        val headlines = mutableListOf<String>()
        for (m in liMatches) {
            val cleaned = cleanHtmlText(m.groupValues[1])
            if (cleaned.isNotBlank()) {
                headlines.add(cleaned)
            }
        }
        if (headlines.isNotEmpty()) {
            return headlines.take(3).joinToString(" | ")
        }
        val cleaned = cleanHtmlText(rawDesc)
        if (cleaned.startsWith("http://") || cleaned.startsWith("https://") || cleaned.contains("<") || cleaned.contains(">") || cleaned.contains("&")) return ""
        return cleaned
    }

    /**
     * Queries free open LRCLIB API for verified song lyrics so lyrics requests return real
     * verse/chorus text instead of failing or guessing.
     */
    fun fetchSongLyricsSource(query: String): List<CorroboratedSource> {
        val cleanTerm = query.lowercase(Locale.ROOT)
            .replace(Regex("""['’]s\b"""), "")
            .replace(Regex("""\b(what|which|who|give|me|show|list|all|the|full|exact|complete|real|actual|lyrics?|lyric|chorus|verse|verses|hook|lines?|sing|song|songs|track|tracks|meaning|explain|of|for|by|from|this|that|in|and|or|to|with|please|official|video|audio|hd|4k|youtube|feat\.?|ft\.?|featuring)\b"""), " ")
            .replace(Regex("""\s+"""), " ")
            .trim()
        if (cleanTerm.length < 3) return emptyList()
        val termTokens = cleanTerm.split(Regex("""[^a-z0-9]+""")).filter { it.length >= 3 && !isFunctionalStopWord(it) }.distinct()
        var conn: HttpURLConnection? = null
        return try {
            val apiUrl = "https://lrclib.net/api/search?q=${Uri.encode(cleanTerm)}"
            conn = (URL(apiUrl).openConnection() as HttpURLConnection).apply {
                setRequestProperty("User-Agent", "ondwaveBrowser/3.3 (https://ondwave.app)")
                setRequestProperty("Accept", "application/json")
                connectTimeout = 2500
                readTimeout = 2800
            }
            if (conn.responseCode != HttpURLConnection.HTTP_OK) return emptyList()
            val arr = JSONArray(conn.inputStream.bufferedReader(StandardCharsets.UTF_8).use { it.readText() })
            val wantsCover = Regex("""\b(cover|acoustic|karaoke|instrumental|remix|sped|slowed)\b""", RegexOption.IGNORE_CASE).containsMatchIn(query)
            val coverRx = Regex("""\b(cover|karaoke|instrumental|tribute|made famous|8-bit|lullaby)\b""", RegexOption.IGNORE_CASE)
            var bestScore = -1
            var bestTrack = ""
            var bestArtist = ""
            var bestAlbum = ""
            var bestLyrics = ""
            var bestId = 0L
            for (i in 0 until minOf(arr.length(), 10)) {
                val obj = arr.optJSONObject(i) ?: continue
                val lyrics = obj.optString("plainLyrics", "").trim()
                if (lyrics.length < 60) continue
                val track = obj.optString("trackName", "").trim()
                val artist = obj.optString("artistName", "").trim()
                val album = obj.optString("albumName", "").trim()
                val hay = "$track $artist $album".lowercase(Locale.ROOT)
                if (!wantsCover && coverRx.containsMatchIn(hay)) continue
                val hits = if (termTokens.isNotEmpty()) termTokens.count { hay.contains(it) } else 1
                if (termTokens.isNotEmpty() && hits == 0) continue
                // Avoid returning an unrelated same-title song by a different artist when query specifies >= 3 terms
                if (termTokens.size >= 3 && hits < maxOf(2, (termTokens.size + 1) / 2)) continue
                val score = hits * 35 + (if (hits == termTokens.size && termTokens.isNotEmpty()) 40 else 0) +
                    (if (track.isNotBlank() && artist.isNotBlank()) 10 else 0)
                if (score > bestScore) {
                    bestScore = score
                    bestTrack = track
                    bestArtist = artist
                    bestAlbum = album
                    bestLyrics = lyrics
                    bestId = obj.optLong("id", 0L)
                }
            }
            if (bestLyrics.isBlank()) return emptyList()
            val header = listOfNotNull(bestTrack.takeIf { it.isNotBlank() }, bestArtist.takeIf { it.isNotBlank() }).joinToString(" — ")
            val albumNote = if (bestAlbum.isNotBlank()) "Album: $bestAlbum\n" else ""
            listOf(
                CorroboratedSource(
                    title = "${header.ifBlank { cleanTerm }} (Lyrics)",
                    url = if (bestId > 0L) "https://lrclib.net/api/get/$bestId" else "https://lrclib.net/",
                    domain = "lrclib.net",
                    snippet = "${albumNote}Lyrics:\n${bestLyrics.take(2600)}",
                    sourceType = "FACT_DB"
                )
            )
        } catch (_: Exception) {
            emptyList()
        } finally {
            conn?.disconnect()
        }
    }

    /**
     * Fetches time-synced LRC lyrics from LRCLIB for ondwave Halo's kinetic lyric stage.
     * Supports exact `/api/get` lookup when track+artist are known plus scored `/api/search`
     * with duration matching so YouTube Music, Spotify web, and video titles resolve cleanly.
     */
    fun fetchSyncedLyricsLrc(
        rawTitle: String,
        rawArtist: String = "",
        durationMs: Long = -1L
    ): List<SyncedLyricLine> {
        val noiseTagRx = Regex(
            """[\[(](?:official\s*(?:music\s*)?(?:video|audio|lyric(?:s)?\s*video|visualizer|hd|4k)|lyric(?:s)?(?:\s+video)?|audio|hd|4k|8k|remaster(?:ed)?(?:\s+\d{4})?|full\s*(?:video|song|audio)|explicit|clean|live(?:\s+at[^)\]]*)?|slowed(?:\s*\+\s*reverb)?|sped\s*up)[\])]""",
            RegexOption.IGNORE_CASE
        )
        val cleanRaw = rawTitle
            .replace(noiseTagRx, " ")
            .replace(Regex("""\s*\|\s*YouTube.*$""", RegexOption.IGNORE_CASE), "")
            .replace(Regex("""\s+[-–—]\s*Topic\b""", RegexOption.IGNORE_CASE), "")
            .replace(Regex("""\s+(?:official\s+music\s+video|official\s+video|official\s+audio|full\s+song|with\s+lyrics)\s*$""", RegexOption.IGNORE_CASE), "")
            .replace(Regex("""\s+"""), " ")
            .trim()
        val cleanArtistInput = rawArtist
            .replace(Regex("""\s+[-–—]\s*Topic\b""", RegexOption.IGNORE_CASE), "")
            .replace(Regex("""\s+VEVO\b""", RegexOption.IGNORE_CASE), "")
            .trim()
        if (cleanRaw.length < 2 && cleanArtistInput.length < 2) return emptyList()

        val durationSec = if (durationMs in 15_000L..1_800_000L) (durationMs / 1000L).toInt() else -1
        var guessArtist = cleanArtistInput
        var guessTrack = cleanRaw
        if (guessArtist.isBlank()) {
            val parts = cleanRaw.split(Regex("""\s+[-–—]\s+"""), limit = 2)
            if (parts.size == 2 && parts[0].isNotBlank() && parts[1].isNotBlank()) {
                guessArtist = parts[0].trim()
                guessTrack = parts[1].trim()
            }
        }
        val stripFeatRx = Regex("""\s+(?:feat\.?|ft\.?|featuring)\s+.*$""", RegexOption.IGNORE_CASE)
        val normalizedTrack = guessTrack.replace(stripFeatRx, "").trim().ifBlank { guessTrack }
        val normalizedArtist = guessArtist.replace(stripFeatRx, "").trim().ifBlank { guessArtist }

        fun httpGetJson(url: String): String? {
            var c: HttpURLConnection? = null
            return try {
                c = (URL(url).openConnection() as HttpURLConnection).apply {
                    setRequestProperty("User-Agent", "ondwaveBrowser/3.3 (https://ondwave.app)")
                    setRequestProperty("Accept", "application/json")
                    connectTimeout = 2800
                    readTimeout = 3000
                }
                if (c.responseCode == HttpURLConnection.HTTP_OK) {
                    c.inputStream.bufferedReader(StandardCharsets.UTF_8).use { it.readText() }
                } else null
            } catch (_: Exception) {
                null
            } finally {
                c?.disconnect()
            }
        }

        // 1. Direct LRCLIB exact lookup when both artist & track are present
        if (normalizedArtist.isNotBlank() && normalizedTrack.isNotBlank()) {
            val pairs = listOf(normalizedArtist to normalizedTrack, normalizedTrack to normalizedArtist)
            for ((aName, tName) in pairs) {
                val durParam = if (durationSec > 0) "&duration=$durationSec" else ""
                val exactUrl = "https://lrclib.net/api/get?artist_name=${Uri.encode(aName)}&track_name=${Uri.encode(tName)}$durParam"
                val exactBody = httpGetJson(exactUrl)
                if (!exactBody.isNullOrBlank()) {
                    val synced = runCatching { JSONObject(exactBody).optString("syncedLyrics", "") }.getOrDefault("")
                    val lines = FokkHaloEngine.parseLrcLyrics(synced)
                    if (lines.size >= 4) return lines
                }
            }
        }

        // 2. Fallback scored search on LRCLIB
        val searchQueries = listOfNotNull(
            listOf(normalizedTrack, normalizedArtist).filter { it.isNotBlank() }.joinToString(" ").trim().takeIf { it.length >= 3 },
            normalizedTrack.takeIf { it.length >= 3 && it != normalizedArtist }
        ).distinct()

        val wantsCover = Regex("""\b(cover|acoustic|karaoke|instrumental|remix|sped|slowed|live)\b""", RegexOption.IGNORE_CASE).containsMatchIn(rawTitle)
        val coverRx = Regex("""\b(karaoke|tribute|8-bit|lullaby|made famous|ringtone)\b""", RegexOption.IGNORE_CASE)

        for (sq in searchQueries) {
            val searchTokens = sq.lowercase(Locale.ROOT)
                .split(Regex("""[^\p{L}\p{N}]+"""))
                .filter { it.length >= 2 && !isFunctionalStopWord(it) }
                .distinct()
            val body = httpGetJson("https://lrclib.net/api/search?q=${Uri.encode(sq)}") ?: continue
            val arr = runCatching { JSONArray(body) }.getOrNull() ?: continue
            var bestScore = -1
            var bestLines: List<SyncedLyricLine> = emptyList()
            for (i in 0 until minOf(arr.length(), 12)) {
                val obj = arr.optJSONObject(i) ?: continue
                val syncedLrc = obj.optString("syncedLyrics", "").trim()
                if (syncedLrc.length < 24) continue
                val track = obj.optString("trackName", "").trim()
                val artist = obj.optString("artistName", "").trim()
                val hay = "$track $artist".lowercase(Locale.ROOT)
                if (!wantsCover && coverRx.containsMatchIn(hay)) continue
                val hits = if (searchTokens.isNotEmpty()) searchTokens.count { hay.contains(it) } else 1
                if (searchTokens.isNotEmpty() && hits == 0) continue
                val itemDur = obj.optInt("duration", -1)
                val durBonus = when {
                    durationSec <= 0 || itemDur <= 0 -> 0
                    kotlin.math.abs(itemDur - durationSec) <= 6 -> 45
                    kotlin.math.abs(itemDur - durationSec) <= 15 -> 20
                    else -> -25
                }
                val parsed = FokkHaloEngine.parseLrcLyrics(syncedLrc)
                if (parsed.size < 4) continue
                val score = hits * 30 + durBonus + minOf(parsed.size, 30)
                if (score > bestScore) {
                    bestScore = score
                    bestLines = parsed
                }
            }
            if (bestLines.isNotEmpty()) return bestLines
        }
        return emptyList()
    }

    /**
     * Verifies whether a web/news candidate genuinely matches the query's concrete subject entities
     * rather than colliding solely on generic scene/descriptor words like "old" or "man".
     */
    fun isCandidateRelevantToQuery(
        query: String,
        candidateTitle: String,
        candidateSnippet: String = "",
        sourceType: String = "WEB"
    ): Boolean {
        if (sourceType == "FACT_DB") return true
        val genericWords = setOf(
            "old", "young", "new", "man", "men", "woman", "women", "guy", "guys", "girl", "girls",
            "boy", "boys", "person", "people", "character", "characters", "going", "went", "come",
            "came", "looking", "find", "found", "didn", "didnt", "understood", "understand",
            "happening", "happened", "happens", "scene", "scenes", "clip", "clips", "narrate",
            "narration", "music", "song", "songs", "track", "tracks", "album", "movie", "movies",
            "film", "films", "show", "shows", "series", "lyrics", "lyric", "verse", "verses",
            "chorus", "hook", "line", "lines", "official", "sing", "sang", "sung", "title",
            "story", "plot", "ending", "mean", "meaning", "video", "explain", "what", "where", "who",
            "how", "why", "when", "which", "this", "that", "there", "here"
        )
        val shortAlphaNumRx = Regex("""^(?:[a-z]+\d+|\d+[a-z]+)$""")
        val tokens = query.lowercase(Locale.ROOT)
            .split(Regex("""[^\p{L}\p{N}]+"""))
            .filter { (it.length >= 3 || shortAlphaNumRx.matches(it)) && !isFunctionalStopWord(it) && !genericWords.contains(it) && !it.all { c -> c.isDigit() } }
            .distinct()
        if (tokens.isEmpty()) return true
        val hay = "$candidateTitle $candidateSnippet".lowercase(Locale.ROOT)
        // On comparison queries, require matching at least one concrete token of a compared entity
        // so unrelated titles colliding solely on criteria words (e.g. "F9" matching "box office") are dropped.
        if (Regex("""\b(?:compare|vs\.?|versus|compared\s+to)\b""", RegexOption.IGNORE_CASE).containsMatchIn(query)) {
            val compEntities = extractComparisonEntities(query)
            if (compEntities.size >= 2) {
                val entToks = compEntities.flatMap { ent ->
                    ent.lowercase(Locale.ROOT).split(Regex("""[^\p{L}\p{N}]+"""))
                        .filter { (it.length >= 3 || shortAlphaNumRx.matches(it)) && !isFunctionalStopWord(it) && it !in setOf("vs", "versus", "the", "and") }
                }.distinct()
                if (entToks.isNotEmpty() && entToks.none { t -> Regex("""\b${Regex.escape(t)}\b""").containsMatchIn(hay) }) {
                    return false
                }
            }
        }
        val minRequired = if (tokens.size >= 3) 2 else 1
        val hits = tokens.count { tok ->
            Regex("""\b${Regex.escape(tok)}\b""").containsMatchIn(hay) || (tok.length >= 5 && hay.contains(tok))
        }
        if (hits < minRequired) return false
        // Guard against wrong-destination / wrong-subject drift (e.g. "Fukuoka, Japan" matching only "Japan" for a "Kyoto" query)
        val qProperEntities = Regex("""\b[A-Z][a-z]{3,}(?:\s+[A-Z][a-z]{3,})?\b""")
            .findAll(query)
            .map { it.value.lowercase(Locale.ROOT) }
            .filterNot { ent ->
                ent in setOf(
                    "monday", "tuesday", "wednesday", "thursday", "friday", "saturday", "sunday",
                    "january", "february", "march", "april", "june", "july", "august", "september",
                    "october", "november", "december", "morning", "afternoon", "evening", "plan",
                    "show", "explain", "compare", "list", "give", "find", "make", "tell", "best",
                    "most", "top", "how", "why", "what", "when", "where", "which", "does", "national",
                    "parks", "park", "united", "states", "japan", "india", "china", "europe", "asia",
                    "america", "africa", "world", "global", "english", "french", "german", "spanish",
                    "write", "create", "build", "design", "calculate", "solve", "convert", "check",
                    "verify", "suggest", "recommend", "review", "debug", "help", "draft", "summarize",
                    "should", "could", "would", "will", "please", "compare", "trip", "budget"
                )
            }
            .distinct()
            .toList()
        if (qProperEntities.size == 1) {
            val anchor = qProperEntities.first()
            val anchorWords = anchor.split(" ").filter { it.length >= 4 }
            if (anchorWords.isNotEmpty() && anchorWords.none { w -> hay.contains(w) }) {
                return false
            }
        }
        return true
    }

    /** True when the domain is a dedicated sports outlet that should not leak onto non-sports queries. */
    internal fun parseSourceTimestampMs(timestamp: String): Long? {
        val ts = timestamp.trim()
        if (ts.isBlank()) return null
        val patterns = listOf(
            "EEE, dd MMM yyyy HH:mm:ss Z" to ts,
            "EEE, dd MMM yyyy HH:mm:ss z" to ts,
            "EEE, dd MMM yyyy" to ts.take(16).trim(),
            "yyyy-MM-dd'T'HH:mm:ss" to ts.take(19),
            "yyyy-MM-dd" to ts.take(10),
            "dd MMM yyyy" to ts,
            "MMM dd, yyyy" to ts
        )
        for ((pattern, candidate) in patterns) {
            if (candidate.length < 8) continue
            val parsed = runCatching {
                java.text.SimpleDateFormat(pattern, Locale.US).apply { isLenient = false }.parse(candidate)?.time
            }.getOrNull()
            if (parsed != null) return parsed
        }
        return null
    }

    internal fun isBroadBreakingNewsQuery(query: String): Boolean {
        val q = query.lowercase(Locale.ROOT).replace(Regex("""[^a-z0-9\s]"""), " ").replace(Regex("""\s+"""), " ").trim()
        val hasNewsCue = Regex("""\b(?:breaking\s+news|top\s+headlines|latest\s+news|world\s+news|global\s+headlines|biggest\s+news|news\s+today|headlines\s+today)\b""").containsMatchIn(q)
        if (!hasNewsCue) return false
        val genericWords = setOf(
            "what", "is", "are", "the", "biggest", "top", "latest", "breaking", "news", "headlines",
            "stories", "world", "global", "today", "now", "right", "current", "happening", "major", "in"
        )
        val specificTerms = q.split(" ").filter { it.length >= 3 && it !in genericWords }
        return specificTerms.isEmpty()
    }

    fun isSportsOnlyDomain(domain: String): Boolean {
        val d = domain.trim().lowercase(Locale.ROOT).removePrefix("www.")
        val sportsDomains = setOf(
            "espn.com", "espn.co.uk", "espn.in", "espncricinfo.com", "uefa.com",
            "premierleague.com", "skysports.com", "fifa.com", "theathletic.com",
            "cricbuzz.com", "goal.com", "bleacherreport.com", "cbssports.com",
            "nbcsports.com", "foxsports.com", "eurosport.com", "ufc.com",
            "nba.com", "nfl.com", "mlb.com", "nhl.com", "formula1.com",
            "atptour.com", "wtatennis.com", "icc-cricket.com"
        )
        return sportsDomains.any { sd -> d == sd || d.endsWith(".$sd") }
    }

    /**
     * Live sports scoreboards (ESPN / ESPNcricinfo) should only be injected when the user is
     * asking for live scores, fixtures, schedules, standings, or match results — never for
     * contract, wage, salary, transfer-fee, or general player-comparison queries.
     */
    fun shouldFetchLiveSportsScoreboard(query: String): Boolean {
        val q = query.lowercase(Locale.ROOT)
        val hasSportsScope = isSportsIntentQuery(q) || Regex(
            """\b(score|scores|scoreboard|match|matches|fixture|fixtures|live sports|sports scores|match results)\b"""
        ).containsMatchIn(q)
        if (!hasSportsScope) return false

        val asksScoreOrFixture = Regex(
            """\b(score|scores|scoreboard|match|matches|fixture|fixtures|schedule|scheduled|result|results|live|tonight|today|yesterday|playing|standings?|points?\s+table|league\s+table|top\s+scorers?|scorers?|leaders?|golden\s+boot|rankings?|most\s+(?:goals?|assists?|points?|rebounds?|runs?|wickets?|wins?)|who won|did .* win|highlights|kickoff|kick-off)\b|\b(next|last|upcoming|recent)\b.{0,30}\b(game|games|match|matches|fixture|fixtures)\b"""
        ).containsMatchIn(q)
        val asksBusinessOrHistorical = Regex(
            """\b(wage|wages|salary|salaries|weekly wage|weekly salary|contract|contracts|pay|paid|highest[- ]paid|earning|earnings|net worth|transfer fee|market value|release clause|agent|extension|deal worth|per week|a week|per year|all[- ]time|history|historical|trophy|trophies|more titles|career stats)\b"""
        ).containsMatchIn(q)
        return asksScoreOrFixture && !asksBusinessOrHistorical
    }

    /** True when the query has genuine sports/athletics/competition intent (generic across sports & leagues, not hardcoded to specific clubs). */
    fun isSportsIntentQuery(query: String): Boolean {
        val q = query.lowercase(Locale.ROOT)
        return Regex(
            """\b(?:sports?|scores?|scoreboards?|playoffs?|nfl|nba|wnba|mlb|nhl|ncaa|mls|isl|football|soccer|cricket|basketball|baseball|hockey|tennis|golf|rugby|boxing|ufc|mma|f1|formula\s*1|grand\s+prix|olympics?|world\s+cup|super\s+bowl|premier\s+league|epl|champions\s+league|ucl|la\s+liga|serie\s+a|bundesliga|ligue\s+1|ipl|ashes|test\s+match|odi|t20|wicket|wickets|goal|goals|scored|assist|assists|striker|midfielder|defender|goalkeeper|captain|coach|manager|transfer|fixture|fixtures|standings|trophy|trophies|title|titles|championship|match|matches|player|players|club|clubs|team|teams|stadium|referee|umpire|stewards|var|drs|offside|penalty|knockout|fight|fights|bout|bouts|athlete)\b"""
        ).containsMatchIn(q)
    }

    /**
     * Validates a Wikimedia Commons File title against the image search query so unrelated
     * stock/transit photos (e.g. a metro train photo on a hydration query) cannot leak into
     * the visual strip.
     */
    fun isCommonsImageTitleRelevant(query: String, fileTitle: String): Boolean {
        val qLow = query.lowercase(Locale.ROOT).trim()
        if (qLow.length < 3) return false
        val abstractConcepts = setOf(
            "water", "water intake", "daily water intake", "hydration", "health", "wellness",
            "physical activity", "exercise", "finance", "financial", "currency", "exchange rate",
            "price", "prices", "latest price", "recommended intake", "adult", "adults",
            "facts", "information", "overview", "comparison", "news", "breaking news", "rate", "rates"
        )
        if (abstractConcepts.any { c -> qLow == c || (c.length >= 6 && qLow.contains(c)) }) {
            return false
        }
        val cleanFile = fileTitle
            .replace(Regex("""^File:""", RegexOption.IGNORE_CASE), "")
            .replace(Regex("""\.[a-z0-9]{2,5}$""", RegexOption.IGNORE_CASE), "")
            .replace(Regex("""[_\-]+"""), " ")
            .lowercase(Locale.ROOT)
            .trim()
        if (cleanFile.isBlank()) return false
        if (Regex("""\b(?:diagram|chart|flowchart|schema|graph|logo|icon|flag of|map of|coat of arms|screenshot|signage|metro|subway|train station)\b""").containsMatchIn(cleanFile) &&
            !Regex("""\b(?:diagram|chart|logo|flag|map|metro|subway|train|station)\b""").containsMatchIn(qLow)
        ) {
            return false
        }
        val queryTokens = qLow.split(Regex("""[^a-z0-9]+"""))
            .filter { it.length >= 4 && !isFunctionalStopWord(it) }
            .distinct()
        if (queryTokens.isEmpty()) return false
        val requiredHits = if (queryTokens.size >= 2) 2 else 1
        val hits = queryTokens.count { tok ->
            Regex("""\b${Regex.escape(tok)}\b""").containsMatchIn(cleanFile) ||
                (tok.length >= 5 && cleanFile.contains(tok))
        }
        return hits >= requiredHits
    }

    /**
     * Converts a raw source snippet into clean, scannable key-point takeaways for structured
     * source previews rather than dumping raw unformatted text.
     */
    fun extractStructuredPreviewPoints(rawSnippet: String, maxPoints: Int = 4): List<String> {
        val cleaned = rawSnippet
            .replace(Regex("""<[^>]+>"""), " ")
            .replace(Regex("""\[\d+(?:\s*,\s*\d+)*]"""), "")
            .replace("&amp;", "&").replace("&quot;", "\"").replace("&#39;", "'").replace("&nbsp;", " ")
            .replace(Regex("""\s+"""), " ")
            .trim()
        if (cleaned.isBlank()) return emptyList()

        val boilerplateRx = Regex("""(?i)^(?:read more|click here|subscribe|sign up|learn more|cookie|privacy policy|all rights reserved|advertisement|sponsored)\b""")
        val rawSegments = cleaned
            .split(Regex("""(?<=[.!?])\s+(?=[A-Z0-9"“])|\s*[•·|]\s+"""))
            .map { it.trim().trimEnd('.', ';', ':', '-', '–', '—').trim() }
            .filter { seg ->
                seg.length >= 18 && !boilerplateRx.containsMatchIn(seg)
            }

        val out = mutableListOf<String>()
        val seenNorm = mutableSetOf<String>()
        for (seg in rawSegments) {
            val capped = if (seg.length > 180) seg.take(177).substringBeforeLast(' ', seg.take(177)) + "…" else "$seg."
            val norm = capped.lowercase(Locale.ROOT).replace(Regex("""[^a-z0-9]"""), "").take(48)
            if (norm.length >= 10 && seenNorm.add(norm)) {
                out.add(capped)
                if (out.size >= maxPoints) break
            }
        }
        return if (out.isNotEmpty()) out else listOf(cleaned.take(220))
    }

    /**
     * Filters out low-quality, logo, favicon, avatar, sprite, and placeholder image URLs so
     * horizontal cards and visual strips render accurate, high-resolution photography.
     */
    fun isReliableVisualImageUrl(url: String): Boolean {
        val u = url.trim().lowercase(Locale.ROOT)
        if (!u.startsWith("http://") && !u.startsWith("https://")) return false
        val pathOnly = u.substringBefore('?').substringBefore('#')
        if (pathOnly.endsWith(".svg") || pathOnly.endsWith(".ico") || pathOnly.endsWith(".gif")) return false
        val badTokenRx = Regex("""(?:^|[/_.\-])(?:logo|favicon|apple-touch-icon|avatar|profile[_-]?pic|placeholder|default[_-]?(?:og|image|thumb|banner|share)?|sprite|blank|spacer|pixel|1x1|watermark|badge|icon[_-]?\d+|social[_-]?share|og[_-]?default|diagram|chart|flowchart|timeline|graph|comparison_of|browser_wars|infographic|schema|newsletter|promo[_-]?banner|fallback[_-]?(?:image|thumb)|masthead|author[_-]?photo|subscribe)(?:$|[/_.\-])""")
        if (badTokenRx.containsMatchIn(pathOnly)) return false
        val watermarkedOrGenericHost = u.contains("shutterstock.com") ||
            u.contains("gettyimages.") ||
            u.contains("istockphoto.com") ||
            u.contains("alamy.com") ||
            u.contains("123rf.com") ||
            u.contains("dreamstime.com") ||
            u.contains("depositphotos.com")
        if (watermarkedOrGenericHost) return false
        if (u.contains("s2/favicons") || u.contains("gravatar.com/avatar") || u.contains("doubleclick.net")) return false
        return true
    }

    /** Source-level relevance aliases used by callers and tests. */
    fun isSourceRelevantToQuery(
        query: String,
        candidateTitle: String,
        candidateSnippet: String = "",
        sourceType: String = "WEB"
    ): Boolean = isCandidateRelevantToQuery(query, candidateTitle, candidateSnippet, sourceType)

    fun isSourceRelevant(
        query: String,
        candidateTitle: String,
        candidateSnippet: String = "",
        sourceType: String = "WEB"
    ): Boolean = isCandidateRelevantToQuery(query, candidateTitle, candidateSnippet, sourceType)

    fun isRelevantSource(
        query: String,
        candidateTitle: String,
        candidateSnippet: String = "",
        sourceType: String = "WEB"
    ): Boolean = isCandidateRelevantToQuery(query, candidateTitle, candidateSnippet, sourceType)

    fun isImageCandidateRelevant(
        query: String,
        candidateTitle: String,
        candidateSnippet: String = "",
        sourceType: String = "WEB"
    ): Boolean = isCandidateRelevantToQuery(query, candidateTitle, candidateSnippet, sourceType)

    fun isImageRelevantToQuery(
        entityQuery: String,
        candidateTitle: String,
        candidateDesc: String = "",
        contextHint: String = "",
        contextText: String = ""
    ): Boolean = isWikipediaVisualTitleRelevant(entityQuery, candidateTitle, candidateDesc, contextHint, contextText)

    /**
     * Fetches real trending movies, TV shows, or top songs from zero-key public charts
     * (Apple Top Movies RSS, Apple Music Top Charts RSS, TVMaze Schedule) so open discovery
     * queries like "Best movies to watch today" always receive real titled picks rather than
     * SEO roundup listicles.
     */
    fun fetchTrendingMediaCatalogSource(queryLower: String, isSong: Boolean): List<CorroboratedSource> {
        val ccUpper = itunesStoreCountryUpper()
        val ccLower = ccUpper.lowercase(Locale.ROOT)
        fun httpGetJson(url: String): String {
            var conn: HttpURLConnection? = null
            return try {
                conn = (URL(url).openConnection() as HttpURLConnection).apply {
                    setRequestProperty("User-Agent", USER_AGENT)
                    connectTimeout = 2800
                    readTimeout = 2800
                }
                if (conn.responseCode == HttpURLConnection.HTTP_OK) {
                    conn.inputStream.bufferedReader(StandardCharsets.UTF_8).use { it.readText() }
                } else ""
            } catch (_: Exception) {
                ""
            } finally {
                conn?.disconnect()
            }
        }

        if (isSong) {
            val raw = httpGetJson("https://rss.applemarketingtools.com/api/v2/$ccLower/music/most-played/12/songs.json")
                .ifBlank { httpGetJson("https://rss.applemarketingtools.com/api/v2/us/music/most-played/12/songs.json") }
            val results = runCatching { JSONObject(raw).optJSONObject("feed")?.optJSONArray("results") }.getOrNull()
            if (results != null && results.length() > 0) {
                val entries = mutableListOf<String>()
                for (i in 0 until minOf(results.length(), 10)) {
                    val o = results.optJSONObject(i) ?: continue
                    val name = o.optString("name").trim()
                    val artist = o.optString("artistName").trim()
                    val year = o.optString("releaseDate").take(4)
                    if (name.isNotBlank() && artist.isNotBlank()) {
                        val yrTag = if (year.length == 4) " ($year)" else ""
                        entries.add("$name$yrTag — $artist")
                    }
                }
                if (entries.size >= 3) {
                    return listOf(
                        CorroboratedSource(
                            title = "Apple Music Top Trending Songs",
                            url = "https://music.apple.com/$ccLower/charts",
                            domain = "music.apple.com",
                            snippet = "Verified catalog entries: " + entries.joinToString("; "),
                            sourceType = "FACT_DB",
                            timestamp = "Today"
                        )
                    )
                }
            }
            return emptyList()
        }

        val wantsSeries = Regex("""\b(?:tv\s*shows?|tv\s*series|web\s*series|series|shows?|sitcoms?|episodes?)\b""").containsMatchIn(queryLower) &&
            !Regex("""\b(?:movies?|films?|cinema)\b""").containsMatchIn(queryLower)
        val genreFilter = listOf("action", "comedy", "drama", "thriller", "horror", "sci-fi", "romance", "animation", "documentary", "family", "crime")
            .firstOrNull { g -> Regex("""\b${Regex.escape(g)}\b""").containsMatchIn(queryLower) }

        val entries = mutableListOf<String>()
        if (!wantsSeries) {
            val raw = httpGetJson("https://itunes.apple.com/$ccLower/rss/topmovies/limit=15/json")
                .ifBlank { httpGetJson("https://itunes.apple.com/us/rss/topmovies/limit=15/json") }
            val arr = runCatching { JSONObject(raw).optJSONObject("feed")?.optJSONArray("entry") }.getOrNull()
            if (arr != null) {
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    val title = o.optJSONObject("im:name")?.optString("label").orEmpty().trim()
                    val genre = o.optJSONObject("category")?.optJSONObject("attributes")?.optString("label").orEmpty().trim()
                    if (genreFilter != null && genre.isNotBlank() && !genre.contains(genreFilter, ignoreCase = true)) continue
                    val year = o.optJSONObject("im:releaseDate")?.optString("label").orEmpty().take(4)
                    val summary = o.optJSONObject("summary")?.optString("label").orEmpty()
                        .replace(Regex("""\s+"""), " ").trim().take(110)
                    if (title.isNotBlank()) {
                        val yrTag = if (year.length == 4) " ($year)" else ""
                        val meta = listOf(genre, summary).filter { it.isNotBlank() }.joinToString(" — ")
                        entries.add(if (meta.isNotBlank()) "$title$yrTag [$meta]" else "$title$yrTag")
                    }
                    if (entries.size >= 8) break
                }
            }
        }
        if (entries.size < 4 || wantsSeries) {
            val tvRaw = httpGetJson("https://api.tvmaze.com/schedule?country=$ccUpper")
                .ifBlank { httpGetJson("https://api.tvmaze.com/schedule?country=US") }
            val tvArr = runCatching { org.json.JSONArray(tvRaw) }.getOrNull()
            val seenShow = HashSet<String>()
            if (tvArr != null) {
                for (i in 0 until tvArr.length()) {
                    val ep = tvArr.optJSONObject(i) ?: continue
                    val show = ep.optJSONObject("show") ?: continue
                    val name = show.optString("name").trim()
                    val sType = show.optString("type").lowercase(Locale.ROOT)
                    if (name.isBlank() || sType in setOf("news", "sports", "game show", "talk show") || !seenShow.add(name.lowercase(Locale.ROOT))) continue
                    val genres = show.optJSONArray("genres")?.let { ga -> (0 until ga.length()).mapNotNull { ga.optString(it) } }.orEmpty()
                    if (genreFilter != null && genres.isNotEmpty() && genres.none { it.contains(genreFilter, true) }) continue
                    val net = show.optJSONObject("webChannel")?.optString("name")?.takeIf { it.isNotBlank() }
                        ?: show.optJSONObject("network")?.optString("name").orEmpty()
                    val rating = show.optJSONObject("rating")?.optDouble("average", Double.NaN) ?: Double.NaN
                    val rStr = if (!rating.isNaN() && rating > 0.0) String.format(Locale.US, "TVMaze %.1f/10", rating) else ""
                    val year = show.optString("premiered").take(4)
                    val yrTag = if (year.length == 4) " ($year)" else ""
                    val meta = listOf(genres.firstOrNull().orEmpty(), rStr, net.takeIf { it.isNotBlank() }?.let { "Stream: $it" }.orEmpty())
                        .filter { it.isNotBlank() }.joinToString(" · ")
                    entries.add(if (meta.isNotBlank()) "$name$yrTag [$meta]" else "$name$yrTag")
                    if (entries.size >= 8) break
                }
            }
        }
        return if (entries.size >= 2) {
            listOf(
                CorroboratedSource(
                    title = if (wantsSeries) "Trending TV & Streaming Shows" else "Trending Movies on Apple TV Charts",
                    url = if (wantsSeries) "https://www.tvmaze.com/shows" else "https://tv.apple.com/",
                    domain = if (wantsSeries) "tvmaze.com" else "apple.com",
                    snippet = "Verified catalog entries: " + entries.distinct().take(8).joinToString("; "),
                    sourceType = "FACT_DB",
                    timestamp = "Today"
                )
            )
        } else emptyList()
    }

    /**
     * Queries Apple iTunes Search API
     * for verified music tracks/albums or movies so the AI
     * never has to guess titles from unreadable Spotify/JioSaavn landing pages.
     */
    fun fetchItunesCatalogSource(query: String, isSong: Boolean): List<CorroboratedSource> {
        fun queryStore(cleanTerm: String, termTokens: List<String>, countryCode: String): List<String> {
            var conn: HttpURLConnection? = null
            return try {
                val entity = if (isSong) "song" else "movie"
                val limit = if (isSong) 12 else 8
                val apiUrl = "https://itunes.apple.com/search?term=${Uri.encode(cleanTerm)}&entity=$entity&country=$countryCode&limit=$limit"
                conn = (URL(apiUrl).openConnection() as HttpURLConnection).apply {
                    setRequestProperty("User-Agent", USER_AGENT)
                    connectTimeout = 2500
                    readTimeout = 2500
                }
                if (conn.responseCode == HttpURLConnection.HTTP_OK) {
                    val jsonText = conn.inputStream.bufferedReader(StandardCharsets.UTF_8).use { it.readText() }
                    val arr = JSONObject(jsonText).optJSONArray("results") ?: return emptyList()
                    val items = mutableListOf<String>()
                    for (i in 0 until arr.length()) {
                        val obj = arr.getJSONObject(i)
                        val track = obj.optString("trackName", "").trim()
                        val artist = obj.optString("artistName", "").trim()
                        val album = obj.optString("collectionName", "").trim()
                        val year = obj.optString("releaseDate", "").take(4)
                        if (isDerivativeRecording(track, artist, album)) continue
                        val hay = "$track $artist $album".lowercase(Locale.ROOT)
                        val primaryHay = "$track $artist".lowercase(Locale.ROOT)
                        if (termTokens.isNotEmpty()) {
                            val hits = termTokens.count { tok ->
                                Regex("""\b${Regex.escape(tok)}\b""").containsMatchIn(hay) || (tok.length >= 5 && hay.contains(tok))
                            }
                            val required = if (termTokens.size >= 3) termTokens.size - 1 else termTokens.size
                            if (hits < required || termTokens.none { tok -> primaryHay.contains(tok) }) continue
                        }
                        if (track.isNotBlank()) {
                            val meta = listOf(artist, album, year).filter { it.isNotBlank() }.joinToString(", ")
                            items.add(if (meta.isNotBlank()) "$track ($meta)" else track)
                        }
                    }
                    items.distinct()
                } else emptyList()
            } catch (_: Exception) {
                emptyList()
            } finally {
                conn?.disconnect()
            }
        }

        val catalogTokens = query.lowercase(Locale.ROOT)
            .replace(Regex("""['’]s\b"""), " ")
            .split(Regex("""[^a-z0-9]+"""))
            .filter { it.length >= 2 && !isFunctionalStopWord(it) && !OPEN_REQUEST_GENERIC_WORDS.contains(it) && !it.all { c -> c.isDigit() } }
            .distinct()
        if (catalogTokens.isEmpty()) return emptyList()
        val cleanTerm = catalogTokens.joinToString(" ").take(80)
        val termTokens = catalogTokens
        val distinct = queryStore(cleanTerm, termTokens, "US").ifEmpty {
            queryStore(cleanTerm, termTokens, "IN")
        }
        return if (distinct.size >= 2) {
            listOf(
                CorroboratedSource(
                    title = "Apple Music / iTunes Catalog: $cleanTerm",
                    url = "https://music.apple.com/search?term=${Uri.encode(cleanTerm)}",
                    domain = "music.apple.com",
                    snippet = "Verified catalog entries: " + distinct.joinToString("; "),
                    sourceType = "FACT_DB"
                )
            )
        } else emptyList()
    }

    /**
     * Fetches real-time top headlines from Google News RSS for broad breaking-news / daily-update queries.
     */
    fun fetchGoogleNewsHeadlines(queryLower: String, max: Int = 8): List<CorroboratedSource> {
        val results = mutableListOf<CorroboratedSource>()
        var conn: HttpURLConnection? = null
        try {
            val isUs = Regex("""\b(usa|u\.s\.|us|america|american|washington)\b""").containsMatchIn(queryLower)
            val isIndia = Regex("""\b(india|indian|delhi|mumbai)\b""").containsMatchIn(queryLower)
            val isUk = Regex("""\b(uk|britain|british|london)\b""").containsMatchIn(queryLower)
            val isExplicitWorld = Regex("""\b(world|worldwide|global|international)\b""").containsMatchIn(queryLower)
            val (country, lang) = when {
                isExplicitWorld && !isIndia && !isUs && !isUk -> "US" to "en"
                isUs -> "US" to "en"
                isIndia -> "IN" to "en"
                isUk -> "GB" to "en"
                else -> (Locale.getDefault().country.takeIf { it.length == 2 }?.uppercase(Locale.US) ?: "US") to
                    (Locale.getDefault().language.takeIf { it.length == 2 }?.lowercase(Locale.US) ?: "en")
            }
            val rssUrl = when {
                queryLower.contains("politic") ->
                    "https://news.google.com/rss/search?q=${Uri.encode(if (isUs) "US politics" else if (isIndia) "India politics" else "politics news")}&hl=$lang-$country&gl=$country&ceid=$country:$lang"
                queryLower.contains("tech") ->
                    "https://news.google.com/rss/headlines/section/topic/TECHNOLOGY?hl=$lang-$country&gl=$country&ceid=$country:$lang"
                queryLower.contains("business") || queryLower.contains("econom") ->
                    "https://news.google.com/rss/headlines/section/topic/BUSINESS?hl=$lang-$country&gl=$country&ceid=$country:$lang"
                queryLower.contains("sport") ->
                    "https://news.google.com/rss/headlines/section/topic/SPORTS?hl=$lang-$country&gl=$country&ceid=$country:$lang"
                queryLower.contains("world") || queryLower.contains("global") ->
                    "https://news.google.com/rss/headlines/section/topic/WORLD?hl=$lang-$country&gl=$country&ceid=$country:$lang"
                else ->
                    "https://news.google.com/rss?hl=$lang-$country&gl=$country&ceid=$country:$lang"
            }
            conn = (URL(rssUrl).openConnection() as HttpURLConnection).apply {
                setRequestProperty("User-Agent", USER_AGENT)
                connectTimeout = CONNECT_TIMEOUT_MS
                readTimeout = READ_TIMEOUT_MS
            }
            if (conn.responseCode == HttpURLConnection.HTTP_OK) {
                val xml = conn.inputStream.bufferedReader(StandardCharsets.UTF_8).use { it.readText() }
                val itemRegex = Regex("<item>(.*?)</item>", RegexOption.DOT_MATCHES_ALL)
                val titleRegex = Regex("<title>(.*?)</title>", RegexOption.DOT_MATCHES_ALL)
                val linkRegex = Regex("<link>(.*?)</link>", RegexOption.DOT_MATCHES_ALL)
                val descRegex = Regex("<description>(.*?)</description>", RegexOption.DOT_MATCHES_ALL)
                val pubDateRegex = Regex("<pubDate>(.*?)</pubDate>", RegexOption.DOT_MATCHES_ALL)
                val sourceRegex = Regex("<source[^>]*url=\"([^\"]*)\"[^>]*>(.*?)</source>", RegexOption.DOT_MATCHES_ALL)

                for (match in itemRegex.findAll(xml)) {
                    val itemContent = match.groupValues[1]
                    val rawTitle = titleRegex.find(itemContent)?.groupValues?.get(1).orEmpty()
                    val rawLink = linkRegex.find(itemContent)?.groupValues?.get(1).orEmpty()
                    val rawDesc = descRegex.find(itemContent)?.groupValues?.get(1).orEmpty()
                    val pubDate = pubDateRegex.find(itemContent)?.groupValues?.get(1).orEmpty()
                    val sourceMatch = sourceRegex.find(itemContent)

                    val domain = runCatching {
                        sourceMatch?.groupValues?.get(1)?.let { Uri.parse(it).host }
                    }.getOrNull()?.ifBlank { null }
                        ?: runCatching { Uri.parse(rawLink).host }.getOrNull()
                        ?: "news.google.com"
                    val cleanDomain = domain.removePrefix("www.")
                    if (isBlockedDomain(cleanDomain)) continue

                    val cleanTitleRaw = cleanHtmlText(rawTitle)
                    val cleanTitle = cleanTitleRaw.replace(Regex("""\s+[-–—]\s+[^-–—]{2,40}$"""), "").trim()
                        .ifBlank { cleanTitleRaw }
                    if (cleanTitle.isNotBlank() && rawLink.isNotBlank()) {
                        val richSnippet = cleanGoogleNewsDescription(rawDesc)
                        val normTitle = cleanTitle.lowercase(Locale.ROOT).replace(Regex("[^a-z0-9]"), "")
                        val normRich = richSnippet.lowercase(Locale.ROOT).replace(Regex("[^a-z0-9]"), "")
                        val snippet = if (richSnippet.isNotBlank() && normRich != normTitle && !(normTitle.length >= 16 && normRich.startsWith(normTitle))) richSnippet else ""
                        results.add(
                            CorroboratedSource(
                                title = cleanTitle,
                                url = rawLink,
                                domain = cleanDomain,
                                snippet = snippet,
                                sourceType = "NEWS",
                                timestamp = pubDate.trim()
                            )
                        )
                    }
                }
                // Sort newest-first and prefer articles from the last 3 days so breaking-news roundups stay fresh
                val nowMs = System.currentTimeMillis()
                val sortedWithAge = results.map { src ->
                    val tsMs = parseSourceTimestampMs(src.timestamp) ?: 0L
                    src to tsMs
                }.sortedByDescending { it.second }
                val freshOnly = sortedWithAge.filter { (_, tsMs) -> tsMs > 0L && (nowMs - tsMs) <= 3L * 86_400_000L }
                results.clear()
                results.addAll((if (freshOnly.isNotEmpty()) freshOnly else sortedWithAge).take(max).map { it.first })
            }
            if (results.isEmpty() && country != "US" && !queryLower.contains("india") && !queryLower.contains("uk") && !queryLower.contains("usa")) {
                return fetchGoogleNewsHeadlines("$queryLower usa", max = max)
            }
        } catch (_: Exception) {
        } finally {
            conn?.disconnect()
        }
        return results
    }

    /**
     * Fetches real-time headlines from Google News RSS feed.
     */
    fun fetchGoogleNews(query: String, max: Int = 4): List<CorroboratedSource> {
        val results = mutableListOf<CorroboratedSource>()
        var conn: HttpURLConnection? = null
        try {
            val encodedQuery = Uri.encode(query)
            val country = Locale.getDefault().country.takeIf { it.length == 2 }?.uppercase(Locale.US) ?: "US"
            val lang = Locale.getDefault().language.takeIf { it.length == 2 }?.lowercase(Locale.US) ?: "en"
            val rssUrl = "https://news.google.com/rss/search?q=$encodedQuery&hl=$lang-$country&gl=$country&ceid=$country:$lang"
            conn = (URL(rssUrl).openConnection() as HttpURLConnection).apply {
                setRequestProperty("User-Agent", USER_AGENT)
                connectTimeout = CONNECT_TIMEOUT_MS
                readTimeout = READ_TIMEOUT_MS
            }

            if (conn.responseCode == HttpURLConnection.HTTP_OK) {
                val xml = conn.inputStream.bufferedReader(StandardCharsets.UTF_8).use { it.readText() }
                val itemRegex = Regex("<item>(.*?)</item>", RegexOption.DOT_MATCHES_ALL)
                val titleRegex = Regex("<title>(.*?)</title>", RegexOption.DOT_MATCHES_ALL)
                val linkRegex = Regex("<link>(.*?)</link>", RegexOption.DOT_MATCHES_ALL)
                val descRegex = Regex("<description>(.*?)</description>", RegexOption.DOT_MATCHES_ALL)
                val pubDateRegex = Regex("<pubDate>(.*?)</pubDate>", RegexOption.DOT_MATCHES_ALL)
                val sourceRegex = Regex("<source[^>]*url=\"([^\"]*)\"[^>]*>(.*?)</source>", RegexOption.DOT_MATCHES_ALL)

                for (match in itemRegex.findAll(xml)) {
                    val itemContent = match.groupValues[1]
                    val rawTitle = titleRegex.find(itemContent)?.groupValues?.get(1).orEmpty()
                    val rawLink = linkRegex.find(itemContent)?.groupValues?.get(1).orEmpty()
                    val rawDesc = descRegex.find(itemContent)?.groupValues?.get(1).orEmpty()
                    val pubDate = pubDateRegex.find(itemContent)?.groupValues?.get(1).orEmpty()
                    val sourceMatch = sourceRegex.find(itemContent)

                    val domain = runCatching {
                        sourceMatch?.groupValues?.get(1)?.let { Uri.parse(it).host }
                    }.getOrNull()?.ifBlank { null }
                        ?: runCatching { Uri.parse(rawLink).host }.getOrNull()
                        ?: "news.google.com"

                    val cleanDomain = domain.removePrefix("www.")
                    if (isBlockedDomain(cleanDomain)) continue

                    val sourceName = cleanHtmlText(sourceMatch?.groupValues?.get(2).orEmpty()).ifBlank {
                        cleanPublisherName(cleanDomain)
                    }

                    val cleanTitleRaw = cleanHtmlText(rawTitle)
                    // Strip trailing " - Publisher" from Google News title if present so it doesn't clutter or duplicate
                    val cleanTitle = cleanTitleRaw.replace(Regex("""\s+[-–—]\s+[^-–—]{2,40}$"""), "").trim()
                        .ifBlank { cleanTitleRaw }

                    if (cleanTitle.isNotBlank() && rawLink.isNotBlank()) {
                        // Keep the complete RFC-822 timestamp for reliable freshness validation.
                        val formattedDate = pubDate.trim()
                        val richSnippet = cleanGoogleNewsDescription(rawDesc)
                        val normTitle = cleanTitle.lowercase(Locale.ROOT).replace(Regex("[^a-z0-9]"), "")
                        val normRich = richSnippet.lowercase(Locale.ROOT).replace(Regex("[^a-z0-9]"), "")
                        val isDuplicateSnippet = richSnippet.isBlank() ||
                            normRich == normTitle ||
                            (normTitle.length >= 16 && normRich.startsWith(normTitle))

                        val snippet = if (!isDuplicateSnippet) {
                            richSnippet
                        } else {
                            ""
                        }

                        results.add(
                            CorroboratedSource(
                                title = cleanTitle,
                                url = rawLink,
                                domain = cleanDomain,
                                snippet = snippet,
                                sourceType = "NEWS",
                                timestamp = formattedDate
                            )
                        )
                    }
                }
                if (results.size > 1) {
                    val sortedNewest = results.sortedByDescending { parseSourceTimestampMs(it.timestamp) ?: 0L }.take(max)
                    results.clear()
                    results.addAll(sortedNewest)
                }
            }
        } catch (_: Exception) {
        } finally {
            conn?.disconnect()
        }
        return results
    }

    /**
     * Fetches real-time web search results via DuckDuckGo Lite (reliable, fast, low-block)
     * with clean snippet extraction and spam domain filtering.
     */
    fun fetchDuckDuckGoHtml(
        query: String,
        max: Int = 6,
        freshOnly: Boolean = false,
        connectTimeoutMs: Int = CONNECT_TIMEOUT_MS,
        readTimeoutMs: Int = READ_TIMEOUT_MS
    ): List<CorroboratedSource> {
        val results = mutableListOf<CorroboratedSource>()
        var conn: HttpURLConnection? = null
        try {
            val formBody = buildString {
                append("q=").append(Uri.encode(query))
                // For "today/live" intent use df=d (last day); for general fresh use df=w (last week)
                if (freshOnly) {
                    val qL = query.lowercase(Locale.ROOT)
                    val isTodayStrict = Regex("""\b(today|tonight|right now|live|breaking|current price|current rate)\b""").containsMatchIn(qL)
                    // Avoid df=d on comparison/stats/match queries where recent reporting may be 2-5 days old
                    val isStatsOrComparison = Regex("""\b(stats|goals|assists|compare|vs\.?|versus|recent|last|match)\b""").containsMatchIn(qL)
                    append(if (isTodayStrict && !isStatsOrComparison) "&df=d" else "&df=w")
                }
            }
            val postData = formBody.toByteArray(StandardCharsets.UTF_8)
            val searchUrl = "https://lite.duckduckgo.com/lite/"
            conn = (URL(searchUrl).openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                setRequestProperty("User-Agent", USER_AGENT)
                setRequestProperty("Content-Type", "application/x-www-form-urlencoded")
                setRequestProperty("Accept", "text/html,application/xhtml+xml")
                setRequestProperty("Accept-Language", "en-US,en;q=0.9")
                connectTimeout = connectTimeoutMs
                readTimeout = readTimeoutMs
                doOutput = true
            }
            conn.outputStream.use { it.write(postData) }

            if (conn.responseCode == HttpURLConnection.HTTP_OK) {
                val html = conn.inputStream.bufferedReader(StandardCharsets.UTF_8).use { it.readText() }

                val linkRegex = Regex("""<a\b[^>]*class=['"]result-link['"][^>]*>(.*?)</a>""", RegexOption.DOT_MATCHES_ALL)
                val hrefRegex = Regex("""href=['"]([^'"]+)['"]""", RegexOption.IGNORE_CASE)
                val snippetRegex = Regex("""<td\b[^>]*class=['"]result-snippet['"][^>]*>(.*?)</td>""", RegexOption.DOT_MATCHES_ALL)

                val linkMatches = linkRegex.findAll(html).toList()
                for (i in linkMatches.indices) {
                    val match = linkMatches[i]
                    val rawHref = hrefRegex.find(match.value)?.groupValues?.get(1)?.replace("&amp;", "&").orEmpty()
                    val rawTitle = match.groupValues[1]

                    val blockEnd = if (i + 1 < linkMatches.size) linkMatches[i + 1].range.first else minOf(html.length, match.range.last + 2500)
                    val blockSlice = html.substring(match.range.last, blockEnd)
                    val rawSnippet = snippetRegex.find(blockSlice)?.groupValues?.get(1).orEmpty()

                    val targetUrl = if (rawHref.contains("uddg=")) {
                        val parsed = runCatching { Uri.parse(if (rawHref.startsWith("http")) rawHref else "https:$rawHref") }.getOrNull()
                        parsed?.getQueryParameter("uddg") ?: rawHref
                    } else if (rawHref.startsWith("//")) {
                        "https:$rawHref"
                    } else {
                        rawHref
                    }

                    val cleanTitle = cleanHtmlText(rawTitle)
                    val cleanSnippet = cleanHtmlText(rawSnippet)
                    val domain = runCatching { Uri.parse(targetUrl).host }.getOrNull().orEmpty().removePrefix("www.")

                    if (cleanTitle.isNotBlank() && targetUrl.startsWith("http") && domain.isNotBlank() && !isBlockedDomain(domain)) {
                        val sourceType = when {
                            isSocialDomain(domain) -> "SOCIAL"
                            isReputableDomain(domain) && !domain.contains("wikipedia") -> "NEWS"
                            else -> "WEB"
                        }
                        results.add(
                            CorroboratedSource(
                                title = cleanTitle,
                                url = targetUrl,
                                domain = domain,
                                snippet = cleanSnippet,
                                sourceType = sourceType
                            )
                        )
                        if (results.size >= max) break
                    }
                }
            }
        } catch (_: Exception) {
        } finally {
            conn?.disconnect()
        }
        // Fallback: if freshOnly (df=d / df=w) returned too few hits, retry without date filter
        if (freshOnly && results.size < 2) {
            return fetchDuckDuckGoHtml(query, max = max, freshOnly = false)
        }
        return results
    }

    /**
     * Lightweight page excerpt extractor: pulls clean headings/list items (for guides & recommendations)
     * and informative paragraphs from a top search result so the AI and fallback have concrete facts.
     */
    private fun resolveGoogleNewsRedirectUrl(rssArticleUrl: String): String {
        var conn: HttpURLConnection? = null
        return try {
            conn = (URL(rssArticleUrl).openConnection() as HttpURLConnection).apply {
                setRequestProperty("User-Agent", USER_AGENT)
                setRequestProperty("Accept", "text/html,application/xhtml+xml")
                instanceFollowRedirects = true
                connectTimeout = 1800
                readTimeout = 2000
            }
            val code = conn.responseCode
            val finalUrl = conn.url?.toString().orEmpty()
            if (finalUrl.startsWith("http") && !finalUrl.contains("news.google.com", ignoreCase = true)) {
                return finalUrl
            }
            if (code == HttpURLConnection.HTTP_OK) {
                val snippet = conn.inputStream.bufferedReader(StandardCharsets.UTF_8).use {
                    val buf = CharArray(8192)
                    val n = it.read(buf)
                    if (n > 0) String(buf, 0, n) else ""
                }
                val match = Regex("""href=['"](https?://(?!news\.google\.com|policies\.google\.com|accounts\.google\.com)[^'"]+)['"]""", RegexOption.IGNORE_CASE).find(snippet)
                if (match != null) return match.groupValues[1]
            }
            ""
        } catch (_: Exception) {
            ""
        } finally {
            conn?.disconnect()
        }
    }

    fun fetchReadableArticleExcerpt(
        url: String,
        preferListHeadings: Boolean = false,
        focusKeywords: List<String> = emptyList()
    ): String {
        if (!url.startsWith("http")) return ""
        val targetUrl = if (url.contains("news.google.com/rss/", ignoreCase = true)) {
            resolveGoogleNewsRedirectUrl(url).ifBlank { return "" }
        } else url
        var conn: HttpURLConnection? = null
        return try {
            conn = (URL(targetUrl).openConnection() as HttpURLConnection).apply {
                setRequestProperty("User-Agent", USER_AGENT)
                setRequestProperty("Accept", "text/html,application/xhtml+xml")
                setRequestProperty("Accept-Language", "en-US,en;q=0.9")
                instanceFollowRedirects = true
                connectTimeout = 3000
                readTimeout = 3500
            }
            if (conn.responseCode != HttpURLConnection.HTTP_OK) return ""
            val contentType = conn.contentType.orEmpty().lowercase(Locale.ROOT)
            if (contentType.isNotBlank() && !contentType.contains("html") && !contentType.contains("text")) return ""

            val rawHtml = conn.inputStream.bufferedReader(StandardCharsets.UTF_8).use { reader ->
                val sb = StringBuilder()
                val buf = CharArray(8192)
                var total = 0
                while (total < 380_000) {
                    val n = reader.read(buf)
                    if (n <= 0) break
                    sb.append(buf, 0, n)
                    total += n
                }
                sb.toString()
            }
            if (rawHtml.length < 400) return ""

            if (targetUrl.contains("genius.com", ignoreCase = true)) {
                val geniusLyrics = runCatching {
                    val doc = org.jsoup.Jsoup.parse(rawHtml)
                    doc.select("[data-lyrics-container=true]").joinToString("\n") { el ->
                        el.select("br").append("\\n")
                        el.text().replace("\\n", "\n").replace(Regex("""[ \t]{2,}"""), " ").trim()
                    }.trim()
                }.getOrDefault("")
                if (geniusLyrics.length >= 120) {
                    return "Lyrics:\n${geniusLyrics.take(2800)}"
                }
            }

            val cleanedBody = rawHtml
                .replace(Regex("(?is)<(script|style|noscript|nav|header|footer|aside|svg|form)[^>]*>.*?</\\1>"), " ")

            // Always extract the most relevant structured HTML tables (stats, standings, specs, pricing, ratings)
            // even when Readability4J succeeds, so the AI reads aligned tabular numbers directly instead of guessing.
            val extractedTableBlock = run {
                val tableRegex = Regex("""(?is)<table[^>]*>(.*?)</table>""")
                val trRegex = Regex("""(?is)<tr[^>]*>(.*?)</tr>""")
                val cellRegex = Regex("""(?is)<t[hd][^>]*>(.*?)</t[hd]>""")
                data class ScoredTable(val score: Int, val header: String, val rows: List<String>)
                val scoredTables = mutableListOf<ScoredTable>()
                for (tm in tableRegex.findAll(cleanedBody)) {
                    val rawTable = tm.groupValues[1]
                    val parsedRows = mutableListOf<List<String>>()
                    for (tr in trRegex.findAll(rawTable)) {
                        val cells = cellRegex.findAll(tr.groupValues[1])
                            .map { cleanHtmlText(it.groupValues[1]) }
                            .filter { it.isNotBlank() && it.length <= 48 }
                            .toList()
                        if (cells.size in 2..8) {
                            parsedRows.add(cells)
                            if (parsedRows.size >= 24) break
                        }
                    }
                    if (parsedRows.size < 2) continue
                    val headerRow = parsedRows.first().joinToString(" | ")
                    val dataRows = parsedRows.drop(1).map { it.joinToString(" | ") }.filter { it.length in 6..180 }
                    if (dataRows.isEmpty()) continue
                    val blobLow = (headerRow + " " + dataRows.joinToString(" ")).lowercase(Locale.ROOT)
                    val kwScore = if (focusKeywords.isEmpty()) 1 else focusKeywords.count { kw -> blobLow.contains(kw) }
                    val numericRowCount = dataRows.count { row -> row.any(Char::isDigit) }
                    if (kwScore == 0 && numericRowCount < 2) continue
                    val totalScore = kwScore * 10 + numericRowCount.coerceAtMost(8) + dataRows.size.coerceAtMost(6)
                    scoredTables.add(ScoredTable(totalScore, headerRow, dataRows.take(12)))
                }
                val best = scoredTables.sortedByDescending { it.score }.take(2)
                if (best.isEmpty()) "" else best.joinToString(" | ") { tbl ->
                    "[TABLE] ${tbl.header} ; ${tbl.rows.joinToString(" ; ")}"
                }.take(1600)
            }

            // On-device Readability4J DOM extraction first (strips sidebars, nav, related-post boxes)
            // Keep short list/table lines (>= 12 chars) so titles, songs, and season-champion rows are preserved.
            val readabilityText = runCatching {
                net.dankito.readability4j.Readability4J(url, rawHtml).parse().textContent.orEmpty()
            }.getOrDefault("")
            if (!preferListHeadings && readabilityText.length >= 120) {
                val blocks = readabilityText.split(Regex("""\n+"""))
                    .map { cleanHtmlText(it) }
                    .filter {
                        it.length >= 12 &&
                            !it.contains("cookie", ignoreCase = true) &&
                            !it.contains("all rights reserved", ignoreCase = true) &&
                            !it.contains("sign up for", ignoreCase = true) &&
                            !it.contains("privacy policy", ignoreCase = true)
                    }
                if (blocks.isNotEmpty()) {
                    val proseExcerpt = if (blocks.size <= 12 || focusKeywords.isEmpty()) {
                        blocks.take(24).joinToString(" | ").take(if (extractedTableBlock.isNotBlank()) 2900 else 4500)
                    } else {
                        val bestIdx = blocks.indices.maxByOrNull { idx ->
                            val bLower = blocks[idx].lowercase(Locale.ROOT)
                            focusKeywords.count { kw -> bLower.contains(kw) }
                        } ?: 0
                        val startIdx = (bestIdx - 2).coerceAtLeast(0)
                        val endIdx = (startIdx + 11).coerceAtMost(blocks.lastIndex)
                        blocks.subList(startIdx, endIdx + 1).joinToString(" | ").take(if (extractedTableBlock.isNotBlank()) 2900 else 4500)
                    }
                    val combinedReadability = listOf(extractedTableBlock, proseExcerpt).filter { it.isNotBlank() }.joinToString(" | ").take(4500)
                    if (combinedReadability.length >= 80) return combinedReadability
                }
            }

            // Extract JSON-LD articleBody and meta descriptions before stripping <script> tags
            // (essential for modern React/Next.js news sites with sparse SSR <p> tags).
            val jsonLdBody = Regex(""""articleBody"\s*:\s*"((?:\\.|[^"\\]){80,3000})"""")
                .find(rawHtml)?.groupValues?.get(1)
                ?.replace("\\n", " ")?.replace("\\\"", "\"")?.replace("\\/", "/")
                ?.let { cleanHtmlText(it) }
                .orEmpty()
            val metaDesc = (Regex("""(?is)<meta[^>]+(?:property=["']og:description["']|name=["']description["'])[^>]+content=["']([^"']{40,500})["']""")
                .find(rawHtml)?.groupValues?.get(1)
                ?: Regex("""(?is)<meta[^>]+content=["']([^"']{40,500})["'][^>]+(?:property=["']og:description["']|name=["']description["'])""")
                    .find(rawHtml)?.groupValues?.get(1))
                ?.let { cleanHtmlText(it) }
                .orEmpty()

            val boilerplateHeading = Regex(
                """(?i)^(?:by\s+[a-z\s.-]+|related|read more|also read|trending|popular|newsletter|subscribe|comments?|leave a reply|share|menu|navigation|table of contents|advertisement|more from|you may also like|sign up|log in|privacy|cookie|entertainment|lifestyle|movies|series|shows|reviews|features|tags|categories|latest|editorial|home)$"""
            )

            val parts = mutableListOf<String>()

            if (preferListHeadings) {
                val headingRegex = Regex("""(?is)<h[23][^>]*>(.*?)</h[23]>""")
                for (m in headingRegex.findAll(cleanedBody)) {
                    val hText = cleanHtmlText(m.groupValues[1])
                    val wordCount = hText.split(Regex("\\s+")).filter { it.isNotBlank() }.size
                    val looksLikeListItem = Regex("""^\d+[.)]\s+|\(\d{4}""").containsMatchIn(hText) || wordCount >= 2
                    if (hText.length in 4..95 &&
                        looksLikeListItem &&
                        !boilerplateHeading.containsMatchIn(hText) &&
                        !hText.contains("cookie", ignoreCase = true)
                    ) {
                        parts.add(hText)
                        if (parts.size >= 10) break
                    }
                }
            }

            if (parts.size < 3) {
                if (!preferListHeadings) parts.clear()
                val pRegex = Regex("""(?is)<p[^>]*>(.*?)</p>""")
                val candidateParagraphs = mutableListOf<String>()
                for (m in pRegex.findAll(cleanedBody)) {
                    val pText = cleanHtmlText(m.groupValues[1])
                    if (pText.length in 50..420 &&
                        !pText.contains("cookie", ignoreCase = true) &&
                        !pText.contains("subscribe", ignoreCase = true) &&
                        !pText.contains("all rights reserved", ignoreCase = true)
                    ) {
                        candidateParagraphs.add(pText)
                        if (candidateParagraphs.size >= 30) break
                    }
                }
                if (focusKeywords.isNotEmpty() && candidateParagraphs.size > 6) {
                    // Pick a contiguous window around the best-matching paragraph so adjacent
                    // sentences stay together (never cherry-pick disconnected items from live blogs).
                    val bestIdx = candidateParagraphs.indices.maxByOrNull { idx ->
                        val pLower = candidateParagraphs[idx].lowercase(Locale.ROOT)
                        focusKeywords.count { kw -> pLower.contains(kw) }
                    } ?: 0
                    val startIdx = (bestIdx - 1).coerceAtLeast(0)
                    val endIdx = (startIdx + 5).coerceAtMost(candidateParagraphs.lastIndex)
                    for (i in startIdx..endIdx) {
                        parts.add(candidateParagraphs[i])
                    }
                } else {
                    parts.addAll(candidateParagraphs.take(6))
                }
            }

            if (parts.size < 2) {
                if (jsonLdBody.length >= 80) parts.add(jsonLdBody.take(1100))
                else if (metaDesc.length >= 45 && parts.none { it.contains(metaDesc.take(40), ignoreCase = true) }) {
                    parts.add(metaDesc)
                }
            }

            val combined = (listOfNotNull(extractedTableBlock.takeIf { it.isNotBlank() }) + parts).distinct().joinToString(" | ").take(3500)
            val junkPageRegex = Regex("""(?i)\b(?:your browser is out of date|browser is not supported|please update your browser|enable javascript|access denied|just a moment\.{0,3}|checking your browser|verify you are human|cloudflare ray id)\b""")
            if (combined.length < 55 || junkPageRegex.containsMatchIn(combined)) "" else combined
        } catch (_: Exception) {
            ""
        } finally {
            conn?.disconnect()
        }
    }

    /**
     * Lightweight single-entity Wikipedia REST summary fetch with strict title verification.
     * Ensures named people/teams/organizations/companies mentioned in social posts or news queries
     * get accurate background facts (current club, role, office, affiliation) without conflating entities.
     */
    private fun fetchWikipediaEntityBio(entity: String): CorroboratedSource? {
        val cleanEnt = entity.trim()
        if (cleanEnt.length < 4) return null
        val words = cleanEnt.split(Regex("""\s+""")).filter { it.isNotBlank() }
        val candidatesToTry = buildList {
            add(cleanEnt)
            if (words.size >= 3) add(words.take(2).joinToString(" "))
        }.distinct()
        for (attempt in candidatesToTry) {
            val entTokens = attempt.lowercase(Locale.ROOT)
                .split(Regex("""[^\p{L}\p{N}]+"""))
                .filter { it.length >= 3 && !isFunctionalStopWord(it) }
                .distinct()
            if (entTokens.isEmpty()) continue
            var conn: HttpURLConnection? = null
            val matchedTitle = try {
                val encoded = Uri.encode(attempt)
                val searchUrl = "https://en.wikipedia.org/w/api.php?action=query&list=search&srsearch=$encoded&format=json&utf8=&srlimit=3"
                conn = (URL(searchUrl).openConnection() as HttpURLConnection).apply {
                    setRequestProperty("User-Agent", "FokkBrowser/2.8 (support@fokkbrowser.com)")
                    connectTimeout = 2200
                    readTimeout = 2200
                }
                if (conn.responseCode != HttpURLConnection.HTTP_OK) "" else {
                    val jsonText = conn.inputStream.bufferedReader(StandardCharsets.UTF_8).use { it.readText() }
                    val arr = JSONObject(jsonText).optJSONObject("query")?.optJSONArray("search")
                    var bestTitle = ""
                    var bestScore = Int.MIN_VALUE
                    if (arr != null) {
                        for (i in 0 until arr.length()) {
                            val candTitle = arr.optJSONObject(i)?.optString("title", "")?.trim().orEmpty()
                            if (candTitle.isBlank()) continue
                            val titleLow = candTitle.replace(Regex("""\s*\([^)]+\)\s*$"""), "").lowercase(Locale.ROOT).trim()
                            val titleWords = titleLow.split(Regex("""[^\p{L}\p{N}]+""")).filter { it.length >= 2 }
                            val hits = entTokens.count { t -> Regex("""\b${Regex.escape(t)}\b""").containsMatchIn(titleLow) || (t.length >= 5 && titleLow.contains(t)) }
                            val minReq = if (entTokens.size >= 2) 2 else 1
                            if (hits >= minReq) {
                                val score = hits * 10 - kotlin.math.abs(titleWords.size - hits) * 2
                                if (score > bestScore) {
                                    bestScore = score
                                    bestTitle = candTitle
                                }
                            }
                        }
                    }
                    bestTitle
                }
            } catch (_: Exception) {
                ""
            } finally {
                conn?.disconnect()
            }
            if (matchedTitle.isNotBlank()) {
                val extract = fetchWikipediaSummaryExtract(matchedTitle)
                if (extract.length >= 30) {
                    val pageUrl = "https://en.wikipedia.org/wiki/" + Uri.encode(matchedTitle.replace(' ', '_'))
                    return CorroboratedSource(
                        title = "$matchedTitle — Entity Bio (Wikipedia)",
                        url = pageUrl,
                        domain = "en.wikipedia.org",
                        snippet = extract.take(650),
                        sourceType = "ENCYCLOPEDIA"
                    )
                }
            }
        }
        return null
    }

    fun fetchWikipediaSummaryExtract(title: String): String {
        var conn: HttpURLConnection? = null
        return try {
            val encodedTitle = Uri.encode(title.replace(' ', '_'))
            val summaryUrl = "https://en.wikipedia.org/api/rest_v1/page/summary/$encodedTitle"
            conn = (URL(summaryUrl).openConnection() as HttpURLConnection).apply {
                setRequestProperty("User-Agent", "FokkBrowser/2.8 (support@fokkbrowser.com)")
                connectTimeout = 2500
                readTimeout = 2500
            }
            if (conn.responseCode == HttpURLConnection.HTTP_OK) {
                val jsonText = conn.inputStream.bufferedReader(StandardCharsets.UTF_8).use { it.readText() }
                val root = JSONObject(jsonText)
                root.optString("extract", "").trim()
            } else {
                ""
            }
        } catch (_: Exception) {
            ""
        } finally {
            conn?.disconnect()
        }
    }

    /**
     * Domain-agnostic lexical Wikipedia section selector: ranks every `== Section ==` in an
     * article against the query's aspect tokens (excluding words already in the article title)
     * so ANY subject (science, law, medicine, history, software, music, sports, cooking) surfaces
     * its most relevant sections without hardcoded heading lists.
     */
    internal fun selectRelevantWikipediaSections(
        title: String,
        rawExtract: String,
        focusQuery: String,
        maxChars: Int = 3400
    ): String {
        val sections = rawExtract.split(Regex("""(?m)(?=^==+\s*[^=\n]+\s*==+)"""))
            .map { it.trim() }
            .filter { it.isNotBlank() }
        if (sections.size <= 1) {
            return rawExtract.replace(Regex("""\s+"""), " ").trim().take(2400)
        }
        val titleTokens = title.lowercase(Locale.ROOT)
            .split(Regex("""[^\p{L}\p{N}]+"""))
            .filter { it.length >= 3 }
            .toSet()
        val aspectTokens = focusQuery.lowercase(Locale.ROOT)
            .split(Regex("""[^\p{L}\p{N}]+"""))
            .filter { it.length >= 3 && !isFunctionalStopWord(it) && it !in titleTokens }
            .distinct()
        val lead = sections.first().replace(Regex("""\s+"""), " ").trim().take(750)
        if (aspectTokens.isEmpty()) {
            return rawExtract.replace(Regex("""\s+"""), " ").trim().take(2600)
        }
        val skipHeadings = setOf("references", "external links", "see also", "further reading", "notes", "bibliography sources", "footnotes")
        val scored = sections.drop(1).mapNotNull { sec ->
            val headingLine = sec.lineSequence().firstOrNull().orEmpty()
                .replace(Regex("""=+\s*"""), "")
                .trim()
            val headingLow = headingLine.lowercase(Locale.ROOT)
            if (headingLow in skipHeadings) return@mapNotNull null
            val bodyLow = sec.lowercase(Locale.ROOT)
            var rawScore = 0.0
            for (tok in aspectTokens) {
                val stem = if (tok.length >= 5) tok.take(tok.length - 1) else tok
                if (Regex("""\b${Regex.escape(tok)}\b""").containsMatchIn(headingLow)) rawScore += 6.0
                else if (headingLow.contains(stem)) rawScore += 3.0
                val bodyExact = Regex("""\b${Regex.escape(tok)}\b""").findAll(bodyLow).take(5).count()
                if (bodyExact > 0) rawScore += bodyExact.toDouble()
                else if (tok.length >= 5 && bodyLow.contains(stem)) rawScore += 0.8
            }
            if (rawScore <= 0.0) return@mapNotNull null
            val normScore = rawScore / kotlin.math.sqrt(sec.length / 400.0 + 1.0)
            Triple(sec, normScore, headingLine)
        }.sortedByDescending { it.second }.take(2)
        return if (scored.isNotEmpty()) {
            (listOf(lead) + scored.map { it.first.replace(Regex("""\s+"""), " ").trim() })
                .joinToString(" ")
                .take(maxChars)
        } else {
            rawExtract.replace(Regex("""\s+"""), " ").trim().take(2600)
        }
    }

    private fun fetchWikipediaDeepExtract(title: String, focusQuery: String = ""): String {
        var conn: HttpURLConnection? = null
        return try {
            val encodedTitle = Uri.encode(title)
            val apiUrl = "https://en.wikipedia.org/w/api.php?action=query&titles=$encodedTitle&prop=extracts&explaintext=1&exchars=12000&format=json&utf8="
            conn = (URL(apiUrl).openConnection() as HttpURLConnection).apply {
                setRequestProperty("User-Agent", "FokkBrowser/2.8 (support@fokkbrowser.com)")
                connectTimeout = 2500
                readTimeout = 2800
            }
            if (conn.responseCode == HttpURLConnection.HTTP_OK) {
                val jsonText = conn.inputStream.bufferedReader(StandardCharsets.UTF_8).use { it.readText() }
                val pages = JSONObject(jsonText).optJSONObject("query")?.optJSONObject("pages") ?: return ""
                val firstKey = pages.keys().asSequence().firstOrNull() ?: return ""
                val rawExtract = pages.optJSONObject(firstKey)?.optString("extract", "").orEmpty()
                if (rawExtract.isBlank()) return ""
                selectRelevantWikipediaSections(title, rawExtract, focusQuery)
            } else ""
        } catch (_: Exception) {
            ""
        } finally {
            conn?.disconnect()
        }
    }

    fun fetchWikipedia(query: String, max: Int = 2, focusQuery: String = query): List<CorroboratedSource> {
        val results = mutableListOf<CorroboratedSource>()
        var conn: HttpURLConnection? = null
        try {
            val encodedQuery = Uri.encode(query)
            val apiUrl = "https://en.wikipedia.org/w/api.php?action=query&list=search&srsearch=$encodedQuery&format=json&utf8=&srlimit=$max"
            conn = (URL(apiUrl).openConnection() as HttpURLConnection).apply {
                setRequestProperty("User-Agent", "FokkBrowser/2.8 (support@fokkbrowser.com)")
                connectTimeout = CONNECT_TIMEOUT_MS
                readTimeout = READ_TIMEOUT_MS
            }

            if (conn.responseCode == HttpURLConnection.HTTP_OK) {
                val jsonText = conn.inputStream.bufferedReader(StandardCharsets.UTF_8).use { it.readText() }
                val root = JSONObject(jsonText)
                val searchArr = root.optJSONObject("query")?.optJSONArray("search") ?: return results

                for (i in 0 until searchArr.length()) {
                    val item = searchArr.getJSONObject(i)
                    val title = item.optString("title", "").trim()
                    if (title.isBlank()) continue

                    val searchSnippet = cleanHtmlText(item.optString("snippet", ""))
                    val pageUrl = "https://en.wikipedia.org/wiki/" + Uri.encode(title.replace(' ', '_'))

                    // Fetch authoritative REST extract, plus lexically matched deep sections whenever the
                    // query asks about a specific aspect beyond the article title itself.
                    val titleWords = title.lowercase(Locale.ROOT).split(Regex("""[^\p{L}\p{N}]+""")).filter { it.length >= 3 }.toSet()
                    val wantsDeepSections = focusQuery.lowercase(Locale.ROOT)
                        .split(Regex("""[^\p{L}\p{N}]+"""))
                        .any { it.length >= 3 && !isFunctionalStopWord(it) && it !in titleWords }
                    val restExtract = fetchWikipediaSummaryExtract(title)
                    val deepExtract = if (wantsDeepSections) fetchWikipediaDeepExtract(title, focusQuery) else ""
                    val bestSnippet = when {
                        deepExtract.length > restExtract.length -> deepExtract
                        restExtract.isNotBlank() -> restExtract
                        else -> searchSnippet
                    }

                    results.add(
                        CorroboratedSource(
                            title = "$title - Wikipedia",
                            url = pageUrl,
                            domain = "en.wikipedia.org",
                            snippet = bestSnippet,
                            sourceType = "ENCYCLOPEDIA"
                        )
                    )
                }
            }
        } catch (_: Exception) {
        } finally {
            conn?.disconnect()
        }
        return results
    }

    /**
     * Fetches structured entity data from Wikidata.
     */
    fun fetchWikidata(query: String, max: Int = 1): List<CorroboratedSource> {
        val results = mutableListOf<CorroboratedSource>()
        var conn: HttpURLConnection? = null
        try {
            val encodedQuery = Uri.encode(query)
            val apiUrl = "https://www.wikidata.org/w/api.php?action=wbsearchentities&search=$encodedQuery&language=en&format=json&limit=$max"
            conn = (URL(apiUrl).openConnection() as HttpURLConnection).apply {
                setRequestProperty("User-Agent", "FokkBrowser/2.8 (support@fokkbrowser.com)")
                connectTimeout = CONNECT_TIMEOUT_MS
                readTimeout = READ_TIMEOUT_MS
            }

            if (conn.responseCode == HttpURLConnection.HTTP_OK) {
                val jsonText = conn.inputStream.bufferedReader(StandardCharsets.UTF_8).use { it.readText() }
                val root = JSONObject(jsonText)
                val searchArr = root.optJSONArray("search") ?: return results

                for (i in 0 until searchArr.length()) {
                    val item = searchArr.getJSONObject(i)
                    val id = item.optString("id", "")
                    val label = item.optString("label", "").trim()
                    val desc = item.optString("description", "").trim()
                    val conceptUri = item.optString("concepturi", "https://www.wikidata.org/wiki/$id")

                    if (label.isNotBlank() && desc.isNotBlank()) {
                        results.add(
                            CorroboratedSource(
                                title = "$label (Entity Record)",
                                url = conceptUri,
                                domain = "wikidata.org",
                                snippet = desc,
                                sourceType = "FACT_DB"
                            )
                        )
                    }
                }
            }
        } catch (_: Exception) {
        } finally {
            conn?.disconnect()
        }
        return results
    }

    private val wikiVisualCache = java.util.concurrent.ConcurrentHashMap<String, List<VisualEvidenceItem>>()

    /**
     * Fetches relevant, high-resolution verified photographs for concrete subject thumbnails (persons,
     * places, landmarks, books, films, products) in the story via the free Wikipedia PageImages API.
     */
    suspend fun fetchVisualEvidence(
        entities: List<String>,
        fallbackTitle: String = "",
        max: Int = 5,
        contextHint: String = "",
        contextText: String = ""
    ): List<VisualEvidenceItem> = withContext(Dispatchers.IO) {
        val visualStopWords = setOf(
            "the", "this", "that", "these", "those", "what", "which", "who", "whom", "where",
            "when", "why", "how", "yes", "now", "ook", "okay", "leave", "first", "however",
            "while", "although", "many", "most", "some", "critics", "analysts", "source",
            "sources", "french", "english", "british", "american", "indian", "spanish", "german",
            "bottom", "line", "story", "parts", "overview", "youtube", "wikipedia", "imdb",
            "network", "channel", "studio", "director", "starring", "cast", "crew",
            "producer", "writer", "creator", "platform", "streaming", "release", "runtime",
            "episode", "episodes", "season", "seasons", "genre", "genres", "language",
            "country", "budget", "rating", "ratings", "score", "status", "format",
            "credits", "theme", "themes", "context", "strengths", "weaknesses", "verdict",
            "summary", "details", "analysis", "timeline", "production", "conflict",
            "dynamics", "specs", "camera", "battery", "display", "processor", "storage",
            "performance",
            "comment", "comments", "reply", "replies", "thread", "threads", "video", "videos",
            "post", "posts", "tweet", "tweets", "reel", "reels", "short", "shorts",
            "viral", "trending", "update", "updates", "breaking", "claim", "claims",
            "report", "reports", "statement", "debate", "opinion", "policy", "privacy",
            "security", "guide", "tutorial", "reaction", "reactions", "podcast", "article",
            "page", "transcript", "twitter", "reddit", "instagram", "facebook", "tiktok",
            "january", "february", "march", "april", "may", "june",
            "july", "august", "september", "october", "november", "december"
        )
        // These are concepts, not image subjects. Searching PageImages for them is the main
        // reason an answer about hydration can acquire a random metro/train photo or a generic
        // exercise image. Images are additive evidence, so skip them unless a concrete entity is
        // available (person, place, work, organization, product model, etc.).
        val abstractVisualTopics = setOf(
            "water", "water intake", "daily water intake", "hydration", "health", "wellness",
            "physical activity", "exercise", "finance", "financial", "currency", "exchange rate",
            "price", "prices", "latest price", "recommended intake", "adult", "adults",
            "facts", "information", "overview", "comparison", "news", "breaking news",
            "air date", "us air date", "release date", "box office", "production details",
            "scene context", "core conflict", "character dynamics", "key differences",
            "social media", "internet", "online", "users", "people", "comment section",
            "fact check", "breaking report", "policy update"
        )
        val shortTokenRx = Regex("""^(?:[a-z]+\d+|\d+[a-z]+)$""")
        fun isValidVisualEntity(cand: String): Boolean {
            val cl = cand.lowercase(Locale.ROOT)
            if (cand.length > 60 || visualStopWords.contains(cl) || abstractVisualTopics.contains(cl) || isFunctionalStopWord(cl)) return false
            val hasNonAsciiWord = cand.any { it.code > 127 && it.isLetter() }
            return cand.length >= 3 || (cand.length == 2 && (hasNonAsciiWord || shortTokenRx.matches(cl)))
        }
        // Promote/drop severed halves of hyphenated compounds present in context (e.g. "Spider" on a "Spider-Man" page -> "Spider-Man")
        val compoundMap = buildMap<String, String> {
            val scanSource = "$fallbackTitle $contextText"
            Regex("""\b([A-Za-z][A-Za-z0-9]{1,20}-[A-Za-z0-9][A-Za-z0-9\-]{0,20})\b""").findAll(scanSource).forEach { m ->
                val comp = m.groupValues[1].trim('-')
                if (comp.count { it == '-' } <= 2 && comp.length in 4..32 && comp.any { it.isUpperCase() }) {
                    val parts = comp.split('-').map { it.lowercase(Locale.ROOT) }.filter { it.length >= 3 }
                    parts.forEach { p -> putIfAbsent(p, comp) }
                }
            }
        }
        val queries = entities
            .map { raw ->
                val cleaned = raw.replace(Regex("""[*_`"]"""), "").trim()
                val low = cleaned.lowercase(Locale.ROOT)
                if (!cleaned.contains(' ') && !cleaned.contains('-') && compoundMap.containsKey(low)) {
                    compoundMap.getValue(low)
                } else cleaned
            }
            .filter(::isValidVisualEntity)
            .distinctBy { it.lowercase(Locale.ROOT) }
            .take(max.coerceIn(1, 8))
            .ifEmpty {
                    val fallbackWords = fallbackTitle
                        .replace(Regex("""[^\p{L}\p{N}\s\-']"""), " ")
                        .split(Regex("\\s+"))
                        .filter { w ->
                            val wl = w.lowercase(Locale.ROOT)
                            val hasCjk = w.any { it.code in 0x3040..0x9FFF || it.code in 0xAC00..0xD7AF }
                            ((w.length >= 4) || (w.length >= 2 && (hasCjk || shortTokenRx.matches(wl)))) &&
                                !visualStopWords.contains(wl) && !isFunctionalStopWord(wl)
                        }
                    // Long sentence-like fallback headlines (over 5 content tokens) produce noisy random hits
                    val cleaned = if (fallbackWords.size in 1..5) fallbackWords.take(4).joinToString(" ") else ""
                    val fallbackIsAbstract = abstractVisualTopics.any { topic ->
                        cleaned.equals(topic, ignoreCase = true) ||
                            (topic.length >= 8 && cleaned.contains(topic, ignoreCase = true))
                    }
                    if (cleaned.isNotBlank() && !fallbackIsAbstract) listOf(cleaned) else emptyList()
            }

        if (queries.isEmpty()) return@withContext emptyList()

        val normalizedHint = contextHint.trim().lowercase(Locale.ROOT)
        val sportCueMatch = Regex(
            """\b(football|soccer|cricket|basketball|baseball|hockey|rugby|tennis|volleyball|badminton|boxing|mma)\b""",
            RegexOption.IGNORE_CASE
        ).find("$fallbackTitle $contextText")?.groupValues?.getOrNull(1)?.lowercase(Locale.ROOT).orEmpty()
        val hasClubSportsCtx = sportCueMatch.isNotBlank() || Regex(
            """\b(?:midfielder|winger|striker|defender|goalkeeper|footballer|transfer|club|league|match|coach|manager)\b""",
            RegexOption.IGNORE_CASE
        ).containsMatchIn("$fallbackTitle $contextText")
        val wikiLang = detectWikiLang("${queries.joinToString(" ")} $fallbackTitle $contextText")
        coroutineScope {
            val deferreds = queries.map { q ->
                val searchQ = if (normalizedHint.isNotBlank() && wikiLang == "en" && !q.lowercase(Locale.ROOT).contains(normalizedHint)) {
                    "$q $normalizedHint"
                } else q
                val isPrimaryEntity = fallbackTitle.isNotBlank() && q.equals(fallbackTitle.trim(), ignoreCase = true)
                val skipCorp = !isPrimaryEntity &&
                    Regex("""\b(?:film|movie|series|tv\s*show|superhero|comic|character|season|episode|song|album|novel|book)\b""", RegexOption.IGNORE_CASE).containsMatchIn("$fallbackTitle $contextText")
                async {
                    var items = fetchSingleWikipediaVisual(searchQ, originalEntity = q, contextHint = normalizedHint, contextText = contextText, wikiLang = wikiLang, skipCorporateEntities = skipCorp)
                    // Disambiguate bare single-word sports/club names using the actual sport term present in context (never assume one sport)
                    if (items.isEmpty() && hasClubSportsCtx && wikiLang == "en" && !q.contains(' ')) {
                        val qual = if (sportCueMatch.isNotBlank()) "$sportCueMatch club" else "sports club"
                        items = fetchSingleWikipediaVisual("$q $qual", originalEntity = q, contextHint = "sports", contextText = "$contextText $qual", wikiLang = wikiLang, skipCorporateEntities = skipCorp)
                    }
                    if (items.isEmpty() && searchQ != q) {
                        items = fetchSingleWikipediaVisual(q, originalEntity = q, contextHint = normalizedHint, contextText = contextText, wikiLang = wikiLang, skipCorporateEntities = skipCorp)
                    }
                    // If a query carried a stale/wrong 4-digit year (e.g. "Oppenheimer (2025)") and returned empty,
                    // retry cleanly without the year qualifier so real artwork is recovered instead of a blank monogram.
                    val yearlessQ = OrynQueryRouter.stripYearQualifier(q)
                    if (items.isEmpty() && yearlessQ.isNotBlank() && yearlessQ != q) {
                        val strippedYear = Regex("""\b(?:19|20)\d{2}\b(?=\s*\)?\s*$)""").find(q)?.value.orEmpty()
                        val targetYrInt = strippedYear.toIntOrNull() ?: 0
                        val yearlessCtx = if (strippedYear.isNotBlank()) {
                            contextText.replace(Regex("""\b$strippedYear\b"""), " ")
                        } else contextText
                        val candYearless = fetchSingleWikipediaVisual(yearlessQ, originalEntity = yearlessQ, contextHint = normalizedHint, contextText = yearlessCtx, wikiLang = wikiLang)
                        items = candYearless.filter { vi ->
                            val cYr = Regex("""\b((?:19|20)\d{2})\b""").find(vi.title)?.groupValues?.get(1)?.toIntOrNull() ?: 0
                            cYr == 0 || targetYrInt == 0 || OrynQueryRouter.isYearWithinTolerance(targetYrInt, cYr, maxDrift = 3)
                        }
                    }
                    if (items.isEmpty() && wikiLang != "en") {
                        val enQ = if (normalizedHint.isNotBlank() && !q.lowercase(Locale.ROOT).contains(normalizedHint)) "$q $normalizedHint" else q
                        items = fetchSingleWikipediaVisual(enQ, originalEntity = q, contextHint = normalizedHint, contextText = contextText, wikiLang = "en")
                        if (items.isEmpty() && enQ != q) {
                            items = fetchSingleWikipediaVisual(q, originalEntity = q, contextHint = normalizedHint, contextText = contextText, wikiLang = "en")
                        }
                        if (items.isEmpty() && yearlessQ.isNotBlank() && yearlessQ != q) {
                            val strippedYear = Regex("""\b(?:19|20)\d{2}\b(?=\s*\)?\s*$)""").find(q)?.value.orEmpty()
                            val targetYrInt = strippedYear.toIntOrNull() ?: 0
                            val yearlessCtx = if (strippedYear.isNotBlank()) {
                                contextText.replace(Regex("""\b$strippedYear\b"""), " ")
                            } else contextText
                            val candYearless = fetchSingleWikipediaVisual(yearlessQ, originalEntity = yearlessQ, contextHint = normalizedHint, contextText = yearlessCtx, wikiLang = "en")
                            items = candYearless.filter { vi ->
                                val cYr = Regex("""\b((?:19|20)\d{2})\b""").find(vi.title)?.groupValues?.get(1)?.toIntOrNull() ?: 0
                                cYr == 0 || targetYrInt == 0 || OrynQueryRouter.isYearWithinTolerance(targetYrInt, cYr, maxDrift = 3)
                            }
                        }
                    }
                    items
                }
            }
            val seenImages = mutableSetOf<String>()
            val seenTitles = mutableSetOf<String>()
            val out = mutableListOf<VisualEvidenceItem>()
            for (d in deferreds) {
                val items = runCatching { d.await() }.getOrDefault(emptyList())
                for (item in items) {
                    val keyTitle = item.title.lowercase(Locale.ROOT)
                    if (seenImages.add(item.imageUrl) && seenTitles.add(keyTitle)) {
                        out.add(item)
                        if (out.size >= max) break
                    }
                }
                if (out.size >= max) break
            }
            out
        }
    }

    private val GEO_FLAG_ASSET_RX = Regex(
        """(?i)(?:flag[_\s]of[_\s]|coat[_\s]of[_\s]arms|seal[_\s]of[_\s]|emblem[_\s]of[_\s]|locator[_\s]map|orthographic[_\s]projection|map[_\s]of[_\s])"""
    )

    private val GENERIC_GEO_DESC_RX = Regex(
        """(?i)\b(?:country\s+in|sovereign\s+state|federal\s+republic|republic\s+in|constitutional\s+monarchy|island\s+country|landlocked\s+country|continent\s+(?:in|of)|state\s+(?:in|of)\s+(?:the\s+)?[a-z]|province\s+(?:in|of)|district\s+(?:in|of)|county\s+(?:in|of)|municipality\s+in|administrative\s+region|capital\s+(?:and\s+largest\s+city\s+)?of|city\s+in|town\s+in|village\s+in|autonomous\s+region)\b"""
    )

    private val GEO_QUERY_INTENT_RX = Regex(
        """(?i)\b(?:geography|travel|tourism|tourist|visit|itinerary|capital|population|demographics|flag|map|border|borders|climate|weather|timezone|visa|currency|continent|languages?\s+spoken|history\s+of|economy\s+of|culture\s+of|facts\s+about|guide\s+to|where\s+is)\b"""
    )

    /**
     * Universally suppresses decorative country/state/city flags and locator maps when a place name
     * appears incidentally in a tech, business, sports, or entertainment query/article. Keeps them
     * only when the query or page is genuinely about that place (geography, travel, flag, history, etc.).
     */
    fun isLowValueGeoOrFlagVisual(
        title: String,
        caption: String,
        imageUrl: String = "",
        contextQuery: String = ""
    ): Boolean {
        val urlLow = imageUrl.lowercase(Locale.ROOT)
        val hasFlagOrMapAsset = GEO_FLAG_ASSET_RX.containsMatchIn(urlLow)
        val isGenericGeoDesc = GENERIC_GEO_DESC_RX.containsMatchIn(caption.trim())
        if (!hasFlagOrMapAsset && !isGenericGeoDesc) return false
        val cleanT = title.replace(Regex("""\s*\([^)]+\)\s*$"""), "").trim().lowercase(Locale.ROOT)
        val cleanQ = contextQuery.replace(Regex("""\s*\([^)]+\)\s*$"""), "").trim().lowercase(Locale.ROOT)
        if (cleanT.isNotBlank() && (cleanQ == cleanT || cleanQ.equals("about $cleanT"))) return false
        if (GEO_QUERY_INTENT_RX.containsMatchIn(contextQuery)) return false
        return true
    }

    /**
     * Validates that a Wikipedia page title & description genuinely correspond to the requested
     * entity rather than an unrelated pop-culture hit sharing generic context words like "song" or a year.
     */
    fun isWikipediaVisualTitleRelevant(
        entityQuery: String,
        candidateTitle: String,
        candidateDesc: String = "",
        contextHint: String = "",
        contextText: String = ""
    ): Boolean {
        val cleanTitle = candidateTitle.replace(Regex("""\s*\([^)]+\)\s*$"""), "").trim().lowercase(Locale.ROOT)
        val fullTitleLow = candidateTitle.lowercase(Locale.ROOT)
        val descLow = candidateDesc.lowercase(Locale.ROOT)
        val hintLow = contextHint.trim().lowercase(Locale.ROOT)
        if (cleanTitle.isBlank()) return false

        val genericSkip = setOf(
            "the", "and", "for", "with", "from", "song", "songs", "track", "album", "music",
            "film", "movie", "movies", "series", "show", "book", "novel", "official", "video",
            "audio", "artist", "artists", "singer", "productions", "universal", "records", "group",
            "part", "chapter", "season", "episode"
        )
        val shortTokenRx = Regex("""^(?:[a-z]+\d+|\d+[a-z]+)$""")
        val hasCjkEntity = entityQuery.any { it.code in 0x3040..0x9FFF || it.code in 0xAC00..0xD7AF || it.code in 0x0900..0x097F }
        val entityTokens = entityQuery.lowercase(Locale.ROOT)
            .split(Regex("""[^\p{L}\p{N}]+"""))
            .filter { tok ->
                val isCjkTok = tok.any { it.code in 0x3040..0x9FFF || it.code in 0xAC00..0xD7AF || it.code in 0x0900..0x097F }
                ((tok.length >= 3) || (tok.length == 2 && (isCjkTok || shortTokenRx.matches(tok)))) &&
                    !genericSkip.contains(tok) && !isFunctionalStopWord(tok)
            }
            .distinct()
        if (entityTokens.isEmpty()) return false

        val titleTokens = cleanTitle.split(Regex("""[^\p{L}\p{N}]+""")).filter { tok ->
            val isCjkTok = tok.any { it.code in 0x3040..0x9FFF || it.code in 0xAC00..0xD7AF || it.code in 0x0900..0x097F }
            val isStandaloneDigit = tok.length in 1..2 && tok.all { it.isDigit() }
            tok.length >= 3 || isStandaloneDigit || (tok.length == 2 && (isCjkTok || shortTokenRx.matches(tok)))
        }.distinct()
        val titleTokenSet = titleTokens.toSet()
        val exactHits = entityTokens.count { tok ->
            titleTokenSet.contains(tok) || ((tok.length >= 5 || (hasCjkEntity && tok.length >= 2)) && cleanTitle.contains(tok))
        }
        // Strict multi-token fidelity: for <= 3 token queries (e.g., an artist's "First Last" or 2-3 word title),
        // require ALL entity tokens so a single shared first/last name never returns the wrong person/work.
        val minRequiredHits = when {
            entityTokens.size <= 3 -> entityTokens.size
            else -> kotlin.math.ceil(entityTokens.size * 0.75).toInt().coerceAtLeast(3)
        }
        if (exactHits < minRequiredHits) {
            val phraseMatchedInDesc = entityTokens.size == 2 && exactHits >= 1 &&
                descLow.contains(entityTokens.joinToString(" "))
            if (!phraseMatchedInDesc) return false
        }
        if (entityTokens.size == 1 && !titleTokenSet.contains(entityTokens[0]) && !cleanTitle.contains(entityTokens[0])) {
            return false
        }

        // Guard against homonym/substring collisions & ungrounded extra title words (e.g. "Animal" -> "Animal Control", "Telusa" -> "Nenu Meeku Telusa?")
        val contextLow = "$entityQuery $contextText".lowercase(Locale.ROOT)
        val contextTokSet = contextLow.split(Regex("""[^\p{L}\p{N}]+""")).filter { it.length >= 2 }.toSet()
        val extraTitleTokens = titleTokens.filter { tok ->
            !entityTokens.contains(tok) && !genericSkip.contains(tok) && !isFunctionalStopWord(tok)
        }
        val ungroundedExtras = extraTitleTokens.count { tok ->
            tok !in contextTokSet && !contextLow.contains(tok)
        }
        // Single-token titles must never accept ANY ungrounded extra noun (fixes "Animal" -> "Animal Control" and first-name collisions).
        if (!hasCjkEntity && entityTokens.size == 1 && (ungroundedExtras >= 1 || extraTitleTokens.size >= 2)) {
            return false
        }
        if (!hasCjkEntity && ungroundedExtras >= 2) return false
        // Universal crime/felony homonym guard across ALL name lengths (e.g. fictional character sharing a name with a real-life criminal)
        val parenDisambigLow = Regex("""\(([^)]+)\)\s*$""").find(candidateTitle)?.groupValues?.get(1).orEmpty().lowercase(Locale.ROOT)
        val crimeDisambigRx = Regex("""\b(?:criminal|murderer|serial\s+killer|felon|convict(?:ed)?|rapist|terrorist|gangster|mobster|assassin|massacre|sex\s+offender|drug\s+lord|fugitive|outlaw|inmate|executed\s+for|sentenced\s+to|killer)\b""")
        val crimeCtxRx = Regex("""\b(?:murder|crime|criminal|killer|arrest(?:ed)?|trial|convict(?:ed)?|prison|jail|police|fbi|court|sentenc(?:e|ed)|guilty|lawsuit|indicted|homicide|terrorist|shooting|true\s+crime|victim|mugshot|incarcerat(?:e|ed))\b""")
        if ((crimeDisambigRx.containsMatchIn(parenDisambigLow) || crimeDisambigRx.containsMatchIn(descLow)) && !crimeCtxRx.containsMatchIn(contextLow)) {
            return false
        }
        // Reject unrelated parenthetical role disambiguators for 1–2 word names in creative/media contexts
        if (!hasCjkEntity && entityTokens.size <= 2 && parenDisambigLow.isNotBlank() &&
            Regex("""\b(?:film|movie|series|superhero|comic|character|anti-hero|novel|video\s+game|anime|manga|animated)\b""").containsMatchIn(contextLow)
        ) {
            val unrelatedRoleRx = Regex("""\b(?:politician|footballer|soccer|basketball|baseball|cricketer|athlete|boxer|lawyer|attorney|doctor|surgeon|professor|chemist|physicist|bishop|pastor|priest|banker|company|bank|town|city|village|river|lake|mountain|county|district)\b""")
            if (unrelatedRoleRx.containsMatchIn(parenDisambigLow) &&
                parenDisambigLow.split(Regex("""[^a-z0-9]+""")).filter { it.length >= 4 }.none { tok -> contextLow.contains(tok) }
            ) {
                return false
            }
        }
        // Reject wrong-domain Wikipedia concepts during media / sports queries (e.g. "Power dynamics" -> "Microsoft software", "Spider-Man" -> "Spider" arachnid, "Arsenal F.C." -> weaponry shipyard)
        val queryIsMediaOrSports = hintLow in setOf("film", "movie", "series", "tv", "song", "novel", "sports") ||
            Regex("""\b(?:film|movie|series|tv\s*show|season|episode|watch|imdb|netflix|disney|hotstar|prime\s+video|soundtrack|song|singer|album|match|league|football|soccer|midfielder|winger|striker|transfer|signing|cricket|basketball)\b""").containsMatchIn(contextLow)
        if (queryIsMediaOrSports && Regex("""\b(?:search engine|web browser|review aggregator|streaming service|social media|social networking|online database|internet company|subscription service|video-on-demand|software product|software suite|application software|software company|computer program|programming language|sentences of the form|grammatical|propositional|theorem|expression of symbolic|symbolic information|mathematical expression|mathematical formula|chemical formula|algebraic|scientific notation|chemical compound|chemical element|transition metal|alkali metal|post-transition metal|metalloid|mineral|isotope|enzyme|species of|genus of|family of|order of|suborder of|class of|arachnid|arthropod|insect|mammal|rodent|reptile|amphibian|fungus|flowering plant|herbaceous|unit of|legal term|village in|municipality in|place where|weaponry|munitions|armory|armoury|shipyard|fortress|military facility|storage facility)\b""").containsMatchIn(descLow)) {
            return false
        }
        // Reject unrelated real-world profession homonyms (e.g. a fictional character sharing a name
        // with an "American engineer" or "politician") in creative/media contexts unless that role
        // actually appears in the surrounding context or the person also has a media/creative role.
        val isCreativeMediaContext = hintLow in setOf("film", "movie", "series", "tv", "song", "novel") ||
            Regex("""\b(?:film|movie|series|tv\s*show|season|episode|soundtrack|song|singer|album|novel|comic|character|superhero|animated|fictional)\b""").containsMatchIn(contextLow)
        if (!hasCjkEntity && isCreativeMediaContext && descLow.isNotBlank()) {
            val nonMediaProfessionRx = Regex("""\b(?:engineer|professor|chemist|physicist|biologist|geologist|scientist|mathematician|astronomer|physician|surgeon|lawyer|attorney|judge|politician|senator|congressman|diplomat|bishop|pastor|priest|clergyman|banker|economist|accountant|entrepreneur|businessman|researcher|academic|architect|dentist|pharmacist)\b""")
            val mediaOrSportsRoleRx = Regex("""\b(?:actor|actress|filmmaker|director|producer|screenwriter|writer|author|singer|songwrit|musician|composer|rapper|band|vocalist|artist|performer|comedian|host|animator|character|fictional|film|movie|series|television|soundtrack|album|racing|driver|athlete|player|coach)\b""")
            val profMatch = nonMediaProfessionRx.find(descLow)
            if (profMatch != null && !mediaOrSportsRoleRx.containsMatchIn(descLow)) {
                val profWord = profMatch.value
                if (!Regex("""\b${Regex.escape(profWord)}""").containsMatchIn(contextLow)) {
                    return false
                }
            }
        }
        // Guard against severed hyphenated compounds in entityQuery (e.g. "Spider-Man" never matches bare "Spider")
        if (!hasCjkEntity && entityQuery.contains('-')) {
            val compRx = Regex("""\b([A-Za-z][A-Za-z0-9]{1,20}-[A-Za-z0-9]{1,20})\b""")
            val hasSameCompound = compRx.findAll(entityQuery).any { m ->
                val cLow = m.groupValues[1].lowercase(Locale.ROOT)
                val joined = cLow.replace("-", " ")
                val compact = cLow.replace("-", "")
                fullTitleLow.contains(cLow) || fullTitleLow.contains(joined) || fullTitleLow.contains(compact) ||
                    descLow.contains(cLow) || descLow.contains(joined)
            }
            if (!hasSameCompound) return false
        }
        // Universal homonym guard: for ANY single-word Latin entity query, require its encyclopedia
        // description or title disambiguator to share at least one meaningful topic/domain stem
        // with the surrounding context (skip for CJK where words don't space-tokenize like English).
        if (!hasCjkEntity && entityTokens.size == 1 && contextText.isNotBlank() && descLow.isNotBlank()) {
            val parenLow = Regex("""\(([^)]+)\)\s*$""").find(candidateTitle)?.groupValues?.get(1).orEmpty().lowercase(Locale.ROOT)
            val topicNoise = setOf("the", "and", "for", "with", "from", "official", "part", "chapter", "video", "audio")
            fun normalizeTopicStem(raw: String): String {
                val t = when (raw) {
                    "tv", "television", "telecast" -> return "television"
                    "movie", "movies", "film", "films" -> return "film"
                    "show", "shows", "series" -> return "series"
                    "book", "books", "novel", "novels" -> return "novel"
                    "track", "tracks", "single", "singles", "song", "songs" -> return "song"
                    else -> raw
                }
                var s = when {
                    t.length >= 9 && (t.endsWith("ation") || t.endsWith("ition")) -> t.dropLast(5)
                    t.length >= 8 && t.endsWith("ologist") -> t.dropLast(3)
                    t.length >= 7 && t.endsWith("ology") -> t.dropLast(1)
                    t.length >= 7 && t.endsWith("ists") -> t.dropLast(4)
                    t.length >= 7 && t.endsWith("ist") -> t.dropLast(3)
                    t.length >= 6 && t.endsWith("ies") -> t.dropLast(3) + "y"
                    t.length >= 7 && t.endsWith("ing") -> t.dropLast(3)
                    t.length >= 7 && (t.endsWith("ers") || t.endsWith("ors")) -> t.dropLast(3)
                    t.length >= 7 && (t.endsWith("er") || t.endsWith("or")) -> t.dropLast(2)
                    t.length >= 6 && t.endsWith("ed") -> t.dropLast(2)
                    t.length >= 6 && Regex("""(?:ches|shes|sses|xes|zes)$""").containsMatchIn(t) -> t.dropLast(2)
                    t.length >= 5 && t.endsWith("s") && !t.endsWith("ss") && !t.endsWith("us") && !t.endsWith("is") -> t.dropLast(1)
                    else -> t
                }
                if (s.length >= 6 && s.endsWith("e")) {
                    s = s.dropLast(1)
                } else if (s.length >= 7 && s.endsWith("y") && !s.endsWith("ey") && !s.endsWith("ay") && !s.endsWith("oy")) {
                    s = s.dropLast(1)
                }
                return s
            }
            val entityStem = normalizeTopicStem(entityTokens[0])
            fun extractTopicTokens(text: String): Set<String> = text.lowercase(Locale.ROOT)
                .split(Regex("""[^a-z0-9]+"""))
                .filter { tok ->
                    tok == "tv" || (tok.length >= 4 && !isFunctionalStopWord(tok) && !topicNoise.contains(tok))
                }
                .map { normalizeTopicStem(it) }
                .filter { it.isNotBlank() && it != entityStem }
                .toSet()
            val descToks = extractTopicTokens("$descLow $parenLow")
            val topicCtxToks = extractTopicTokens("$contextText $contextHint")
            if (topicCtxToks.isNotEmpty() && descToks.intersect(topicCtxToks).isEmpty()) {
                return false
            }
        }

        // Reject conflicting anime/manga or wrong work years relative to context (checking both candidate title & description)
        if (Regex("""\b(?:anime|manga)\b""").containsMatchIn(descLow) &&
            !Regex("""\b(?:anime|manga|animated|animation)\b""").containsMatchIn(contextLow)
        ) {
            return false
        }
        val contextYears = Regex("""\b(19\d\d|20[0-2]\d)\b""").findAll(contextLow).map { it.groupValues[1] }.toSet()
        if (contextYears.isNotEmpty()) {
            val titleYear = Regex("""\((19\d\d|20[0-2]\d)""").find(fullTitleLow)?.groupValues?.get(1).orEmpty()
            if (titleYear.isNotBlank() && titleYear !in contextYears) {
                return false
            }
            val workYear = Regex("""\b(19\d\d|20[0-2]\d)\b[^.\n]{0,42}\b(?:film|movie|song|single|album|soundtrack|series|show|anime|manga|novel|book|video game)\b""")
                .find(descLow)?.groupValues?.get(1).orEmpty()
            if (workYear.isNotBlank() && workYear !in contextYears) {
                return false
            }
        }

        // Prevent song/music visual searches from returning unrelated film directors or Indian cinema films
        if (hintLow == "song") {
            val isUnrelatedFilm = (descLow.contains("film") || descLow.contains("filmmaker") || descLow.contains("director")) &&
                !descLow.contains("song") && !descLow.contains("single") && !descLow.contains("soundtrack") &&
                !descLow.contains("album") && !descLow.contains("singer") && !descLow.contains("musician") &&
                !descLow.contains("composer") && !fullTitleLow.contains("song") && !fullTitleLow.contains("soundtrack")
            if (isUnrelatedFilm) return false
        }
        return true
    }

    internal fun detectWikiLang(text: String): String = when {
        text.any { it.code in 0x3040..0x30FF } -> "ja"
        text.any { it.code in 0xAC00..0xD7AF } -> "ko"
        text.any { it.code in 0x0900..0x097F } -> "hi"
        Regex("""[¿¡ñ]|(?i)\b(?:compara|arquitectura|cu[aá]l|conviene|d[oó]nde|c[oó]mo|viaje|ciudad|palacio|pel[ií]cula|temporada)\b""").containsMatchIn(text) -> "es"
        Regex("""(?i)\b(?:explique|diff[eé]rence\s+entre|fran[cç]aise?|cin[eé]ma\s+fran[cç]ais|r[eé]alisateur|pourquoi|aujourd'hui|quelqu'un|histoire|comment\s+(?:faire|fonctionne|est|se|[cç]a)|c'est|est-ce|qu'il|qu'elle|d'un|d'une|entre\s+(?:le|la|les|des|un|une))\b|cinéma|différence|série|écrit""").containsMatchIn(text) -> "fr"
        Regex("""[äöüß]|(?i)\b(?:warum|erkl[aä]re|zwischen|deutschland|punkte|vorteil|nachteil|heizung)\b""").containsMatchIn(text) -> "de"
        else -> "en"
    }

    /**
     * Free, zero-API-key high-resolution photo gallery focused on the SINGLE primary subject
     * (for clean 2×2 photo mosaics like flagship AI answers — zero random office buildings or homonyms).
     * Combines: (1) IMDb HD poster when media-relevant, (2) TVMaze images for series, and
     * (3) curated photographs embedded on the canonical Wikipedia article via `prop=images` + `imageinfo`.
     */
    suspend fun fetchSubjectPhotoGallery(
        subject: String,
        contextText: String = "",
        max: Int = 4,
        contextHint: String = ""
    ): List<VisualEvidenceItem> = withContext(Dispatchers.IO) {
        val cleanSubj = subject
            .replace(Regex("""\s*\([^)]*\)\s*$"""), "")
            .replace(Regex("""\s+"""), " ")
            .trim()
        if (cleanSubj.length < 2) return@withContext emptyList()

        val ctxLow = "$cleanSubj $contextText $contextHint".lowercase(Locale.ROOT)
        val wantsFilmOrSeries = contextHint.lowercase(Locale.ROOT) in setOf("film", "movie", "series", "tv") ||
            Regex("""\b(?:film|movie|movies|series|tv\s*show|season|episode|superhero|actor|actress|directed\s+by|starring|cinema|trailer|box\s+office|imdb|rotten\s+tomatoes|metacritic|watch|comic|character|anti-hero|sequel|trilogy|franchise|streaming|netflix|disney|hbo|prime\s+video|animated|anime)\b""").containsMatchIn(ctxLow)
        val wantsSeriesOnly = Regex("""\b(?:tv\s*series|television\s*series|tv\s*show|season\s+\d+|episodes?|sitcom|miniseries|anime)\b""").containsMatchIn(ctxLow) &&
            !Regex("""\b(?:feature\s+film|movie|theatrical|box\s+office|directed\s+by)\b""").containsMatchIn(ctxLow)
        val targetYears = Regex("""\b(19\d\d|20[0-2]\d)\b""").findAll(ctxLow).mapNotNull { it.groupValues[1].toIntOrNull() }.toSet()

        fun httpGet(url: String, timeoutMs: Int = 3800): String {
            var conn: HttpURLConnection? = null
            return try {
                conn = (URL(url).openConnection() as HttpURLConnection).apply {
                    setRequestProperty("User-Agent", "ondwaveBrowser/3.3 (https://ondwave.app)")
                    connectTimeout = timeoutMs
                    readTimeout = timeoutMs
                }
                if (conn.responseCode == HttpURLConnection.HTTP_OK) {
                    conn.inputStream.bufferedReader(StandardCharsets.UTF_8).use { it.readText() }
                } else ""
            } catch (_: Exception) {
                ""
            } finally {
                conn?.disconnect()
            }
        }

        val normSubj = cleanSubj.lowercase(Locale.ROOT).replace(Regex("""[^a-z0-9]+"""), " ").trim()
        val wikiLang = detectWikiLang("$cleanSubj $contextText")
        val host = "$wikiLang.wikipedia.org"

        val out = mutableListOf<VisualEvidenceItem>()
        val seenUrls = mutableSetOf<String>()
        val seenNames = mutableSetOf<String>()

        fun addItem(item: VisualEvidenceItem) {
            if (out.size >= max || !item.imageUrl.startsWith("http")) return
            val urlKey = item.imageUrl.substringBefore('?').lowercase(Locale.ROOT)
            val nameKey = urlKey.substringAfterLast('/')
            if (seenUrls.add(urlKey) && seenNames.add(nameKey)) {
                out.add(item)
            }
        }

        coroutineScope {
            val imdbDef = if (wantsFilmOrSeries) async {
                runCatching {
                    val qClean = cleanSubj.replace(Regex("""[:/\\]+"""), " ").trim()
                    val fc = qClean.lowercase(Locale.ROOT).firstOrNull { it.isLetterOrDigit() } ?: return@runCatching null
                    val body = httpGet("https://v3.sg.media-imdb.com/suggestion/$fc/${Uri.encode(qClean)}.json", 3500)
                    if (body.isBlank()) return@runCatching null
                    val arr = JSONObject(body).optJSONArray("d") ?: return@runCatching null
                    val exactHits = mutableListOf<Triple<Int, String, VisualEvidenceItem>>()
                    for (i in 0 until arr.length()) {
                        val o = arr.optJSONObject(i) ?: continue
                        val id = o.optString("id").trim()
                        if (!id.startsWith("tt")) continue
                        val name = o.optString("l").trim()
                        val nameNorm = name.lowercase(Locale.ROOT).replace(Regex("""[^a-z0-9]+"""), " ").trim()
                        if (nameNorm != normSubj) continue
                        val rawImg = o.optJSONObject("i")?.optString("imageUrl").orEmpty().trim()
                        if (!rawImg.startsWith("http")) continue
                        val qid = o.optString("qid").lowercase(Locale.ROOT)
                        if (wantsSeriesOnly && !(qid.contains("series") || qid.contains("tv"))) continue
                        val yr = o.optInt("y", 0)
                        val hdImg = rawImg.replace(Regex("""\._V1_[^.]*\.jpg$""", RegexOption.IGNORE_CASE), "._V1_UX720_.jpg")
                        val yearPenalty = when {
                            targetYears.isNotEmpty() && yr in targetYears -> 0
                            targetYears.isNotEmpty() && yr > 0 -> 100 + yr
                            yr in 1920..2035 -> yr
                            else -> 3000
                        }
                        val kindLbl = if (qid.contains("series") || (qid.contains("tv") && !qid.contains("movie"))) "Series" else "Film"
                        val cap = listOfNotNull(yr.takeIf { it in 1900..2035 }?.toString(), kindLbl).joinToString(" · ")
                        exactHits.add(Triple(yearPenalty, id, VisualEvidenceItem(name, cap, hdImg, "https://www.imdb.com/title/$id/")))
                    }
                    exactHits.minByOrNull { it.first }?.third
                }.getOrNull()
            } else null

            // 2. Canonical Wikipedia article lead image + curated embedded photographs (`prop=images` + batched `imageinfo`)
            val wikiDef = async {
                runCatching {
                    val searchHint = when {
                        wantsSeriesOnly && !normSubj.contains("series") -> "$cleanSubj TV series"
                        wantsFilmOrSeries && !normSubj.contains("film") && !normSubj.contains("movie") -> "$cleanSubj film"
                        else -> cleanSubj
                    }
                    var searchBody = httpGet("https://$host/w/api.php?action=query&generator=search&gsrsearch=${Uri.encode(searchHint)}&gsrlimit=5&prop=pageimages|description|images&piprop=thumbnail&pilicense=any&pithumbsize=960&imlimit=24&format=json")
                    var pagesObj = JSONObject(searchBody.ifBlank { "{}" }).optJSONObject("query")?.optJSONObject("pages")
                    fun pickBestPage(pages: JSONObject?): JSONObject? {
                        if (pages == null) return null
                        val list = mutableListOf<JSONObject>()
                        val keys = pages.keys()
                        while (keys.hasNext()) pages.optJSONObject(keys.next())?.let { list.add(it) }
                        list.sortBy { it.optInt("index", 99) }
                        return list.firstOrNull { pg ->
                            val pTitle = pg.optString("title", "").trim()
                            val pDesc = pg.optString("description", "").trim()
                            val pLow = pDesc.lowercase(Locale.ROOT)
                            !pLow.contains("disambiguation") &&
                                !pLow.contains("wikimedia list article") &&
                                !pLow.contains("topics referred to by") &&
                                isWikipediaVisualTitleRelevant(
                                    entityQuery = cleanSubj,
                                    candidateTitle = pTitle,
                                    candidateDesc = pDesc,
                                    contextHint = if (wantsSeriesOnly) "series" else if (wantsFilmOrSeries) "film" else contextHint,
                                    contextText = contextText
                                )
                        }
                    }
                    var bestPage = pickBestPage(pagesObj)
                    if (bestPage == null && searchHint != cleanSubj) {
                        searchBody = httpGet("https://$host/w/api.php?action=query&generator=search&gsrsearch=${Uri.encode(cleanSubj)}&gsrlimit=5&prop=pageimages|description|images&piprop=thumbnail&pilicense=any&pithumbsize=960&imlimit=24&format=json")
                        pagesObj = JSONObject(searchBody.ifBlank { "{}" }).optJSONObject("query")?.optJSONObject("pages")
                        bestPage = pickBestPage(pagesObj)
                    }
                    if (bestPage == null) return@runCatching emptyList<VisualEvidenceItem>()

                    val pageTitle = bestPage.optString("title", cleanSubj).trim()
                    val pageDesc = bestPage.optString("description", "").trim()
                    val pageUrl = "https://$host/wiki/" + Uri.encode(pageTitle.replace(' ', '_'))
                    val found = mutableListOf<VisualEvidenceItem>()

                    val leadThumb = bestPage.optJSONObject("thumbnail")?.optString("source", "").orEmpty().trim()
                    val hasValidLeadThumb = leadThumb.startsWith("http") && !leadThumb.lowercase(Locale.ROOT).endsWith(".svg") &&
                        !isLowValueGeoOrFlagVisual(pageTitle, pageDesc, leadThumb, contextQuery = cleanSubj)
                    // When IMDb already supplied the movie/series theatrical poster, prefer Wikipedia's distinct
                    // embedded scene/cast/premiere photographs first and only fall back to leadThumb if sparse
                    // (prevents identical theatrical posters appearing side-by-side in the 2x2 mosaic).
                    val deferLeadThumb = hasValidLeadThumb && wantsFilmOrSeries && imdbDef != null

                    val skipFileRx = Regex(
                        """(?i)(?:commons-logo|ambox|flag[_\s]of|symbol[_\s]|icon|edit-ltr|noun-|map[_\s]of|locator|coat[_\s]of[_\s]arms|seal[_\s]of|signature|autograph|chart|graph|diagram|wordmark|lock-|star[_\s]|question[_\s]|placeholder|disambig|blue[_\s]pencil|wikiquote|wiktionary|wikisource|wikinews|wikipe[-_\s]?tan|comic[-_\s]?book|stub[-_\s]?|red[_\s]pog|blank|logo\.|logo_|poster[_\s]logo|soundtrack|rating|tv-ma|pg-13|mpaa|certificate|warning|arrow|button|badge|emblem|stamp|coin|banknote|medal|trophy[_\s]icon|qr[_\s]code|screenshot|webpage|search[_\s-]?engine|search[_\s-]?results|results[_\s-]?page|serp)"""
                    )
                    val skipCorpBuildingRx = Regex("""(?i)\b(?:headquarters|office[_\s]building|hq|studios?[_\s]lot|campus)\b""")
                    val wantsCorpBuilding = Regex("""(?i)\b(?:headquarters|building|office|campus|architecture|tower|stadium|studio\s+lot)\b""").containsMatchIn(ctxLow)
                    val candidateFiles = mutableListOf<String>()
                    val imgsArr = bestPage.optJSONArray("images")
                    if (imgsArr != null) {
                        for (i in 0 until imgsArr.length()) {
                            val fTitle = imgsArr.optJSONObject(i)?.optString("title", "").orEmpty().trim()
                            val fLow = fTitle.lowercase(Locale.ROOT)
                            if (!fTitle.startsWith("File:", ignoreCase = true)) continue
                            if (!(fLow.endsWith(".jpg") || fLow.endsWith(".jpeg") || fLow.endsWith(".png") || fLow.endsWith(".webp"))) continue
                            if (skipFileRx.containsMatchIn(fTitle)) continue
                            if (!wantsCorpBuilding && skipCorpBuildingRx.containsMatchIn(fTitle)) continue
                            candidateFiles.add(fTitle)
                            if (candidateFiles.size >= 14) break
                        }
                    }
                    val foundEmbedded = mutableListOf<VisualEvidenceItem>()
                    if (candidateFiles.isNotEmpty()) {
                        val titlesParam = candidateFiles.joinToString("|")
                        val infoBody = httpGet("https://$host/w/api.php?action=query&titles=${Uri.encode(titlesParam)}&prop=imageinfo&iiprop=url|size|mime&iiurlwidth=800&format=json", 4000)
                        val infoPages = JSONObject(infoBody.ifBlank { "{}" }).optJSONObject("query")?.optJSONObject("pages")
                        if (infoPages != null) {
                            val scoredFiles = mutableListOf<Pair<Int, VisualEvidenceItem>>()
                            val keys = infoPages.keys()
                            while (keys.hasNext()) {
                                val fp = infoPages.optJSONObject(keys.next()) ?: continue
                                val rawFTitle = fp.optString("title", "").trim()
                                val ii = fp.optJSONArray("imageinfo")?.optJSONObject(0) ?: continue
                                val mime = ii.optString("mime", "").lowercase(Locale.ROOT)
                                if (!mime.startsWith("image/") || mime.contains("svg") || mime.contains("gif")) continue
                                val w = ii.optInt("width", 0)
                                val h = ii.optInt("height", 0)
                                if (w < 240 || h < 200) continue
                                val ratio = w.toFloat() / h.toFloat().coerceAtLeast(1f)
                                if (ratio > 2.15f || ratio < 0.52f) continue
                                val imgUrl = ii.optString("thumburl", "").ifBlank { ii.optString("url", "") }.trim()
                                if (!imgUrl.startsWith("http")) continue
                                val cleanCap = rawFTitle
                                    .replace(Regex("""^File:""", RegexOption.IGNORE_CASE), "")
                                    .replace(Regex("""\.[a-z0-9]{2,5}$""", RegexOption.IGNORE_CASE), "")
                                    .replace(Regex("""[_\-]+"""), " ")
                                    .replace(Regex("""\s*\([^)]*(?:cropped|luigi novi|wikimedia|\d{6,})[^)]*\)""", RegexOption.IGNORE_CASE), "")
                                    .replace(Regex("""\s+"""), " ")
                                    .trim()
                                    .take(58)
                                val resScore = when {
                                    w >= 800 && h >= 500 -> 40
                                    w >= 480 && h >= 320 -> 25
                                    else -> 10
                                }
                                val subjHitBonus = if (cleanCap.lowercase(Locale.ROOT).contains(normSubj.substringBefore(' '))) 20 else 0
                                val posterBonus = if (Regex("""(?i)\b(?:poster|cast|still|scene|mocap|premiere|cover)\b""").containsMatchIn(cleanCap)) 15 else 0
                                val aspectBonus = if (ratio in 0.65f..1.85f) 10 else 0
                                val captionText = if (cleanCap.length in 4..58) cleanCap else pageDesc.ifBlank { pageTitle }
                                scoredFiles.add((resScore + subjHitBonus + posterBonus + aspectBonus) to VisualEvidenceItem(pageTitle, captionText, imgUrl, pageUrl))
                            }
                            scoredFiles.sortByDescending { it.first }
                            foundEmbedded.addAll(scoredFiles.map { it.second })
                        }
                    }
                    if (!deferLeadThumb && hasValidLeadThumb) {
                        found.add(VisualEvidenceItem(pageTitle, pageDesc.ifBlank { cleanSubj }, leadThumb, pageUrl))
                    }
                    found.addAll(foundEmbedded)
                    if (deferLeadThumb && foundEmbedded.size < (max - 1).coerceAtLeast(1)) {
                        found.add(VisualEvidenceItem(pageTitle, pageDesc.ifBlank { cleanSubj }, leadThumb, pageUrl))
                    }
                    found
                }.getOrDefault(emptyList())
            }

            val imdbItem = imdbDef?.await()
            val wikiItems = wikiDef.await()
            imdbItem?.let { addItem(it) }
            val imdbNormTitle = imdbItem?.title?.lowercase(Locale.ROOT)?.replace(Regex("""[^a-z0-9]+"""), " ")?.trim().orEmpty()
            wikiItems.forEach { item ->
                // Skip Wikipedia's identical theatrical poster thumbnail when IMDb already gave the exact movie/series poster
                val isWikiPosterThumb = imdbItem != null &&
                    item.imageUrl.contains("upload.wikimedia.org", ignoreCase = true) &&
                    item.title.lowercase(Locale.ROOT).replace(Regex("""[^a-z0-9]+"""), " ").trim() == imdbNormTitle &&
                    !item.caption.contains("cast", true) && !item.caption.contains("premiere", true) && !item.caption.contains("scene", true)
                val looksLikeGenericPoster = isWikiPosterThumb && (
                    item.imageUrl.contains("poster", true) ||
                        item.caption.contains("film", true) ||
                        item.caption.contains("series", true) ||
                        item.caption.equals(item.title, true)
                    )
                if (!looksLikeGenericPoster) addItem(item)
            }
            if (out.size < 2 && imdbItem != null) {
                wikiItems.forEach { addItem(it) }
            }
        }
        out
    }

    private fun fetchSingleWikipediaVisual(
        query: String,
        originalEntity: String = query,
        contextHint: String = "",
        contextText: String = "",
        wikiLang: String = "en",
        skipCorporateEntities: Boolean = false
    ): List<VisualEvidenceItem> {
        val cacheKey = "$wikiLang|${query.lowercase(Locale.ROOT)}|${contextHint.lowercase(Locale.ROOT)}|$skipCorporateEntities"
        wikiVisualCache[cacheKey]?.let { cached ->
            if (cached.isEmpty()) return emptyList()
            val verifiedCached = cached.filter {
                !isLowValueGeoOrFlagVisual(it.title, it.caption, it.imageUrl, contextQuery = "$originalEntity $contextText") &&
                isWikipediaVisualTitleRelevant(
                    entityQuery = originalEntity,
                    candidateTitle = it.title,
                    candidateDesc = it.caption,
                    contextHint = contextHint,
                    contextText = contextText
                )
            }
            if (verifiedCached.isNotEmpty()) return verifiedCached
        }
        val results = mutableListOf<VisualEvidenceItem>()
        var conn: HttpURLConnection? = null
        try {
            val encoded = Uri.encode(query)
            val host = "$wikiLang.wikipedia.org"
            val apiUrl = "https://$host/w/api.php?action=query&generator=search&gsrsearch=$encoded&gsrlimit=5&prop=pageimages|description&piprop=thumbnail&pilicense=any&pithumbsize=960&format=json"
            conn = (URL(apiUrl).openConnection() as HttpURLConnection).apply {
                setRequestProperty("User-Agent", "ondwaveBrowser/3.3 (https://ondwave.app)")
                connectTimeout = 2800
                readTimeout = 3000
            }
            if (conn.responseCode == HttpURLConnection.HTTP_OK) {
                val text = conn.inputStream.bufferedReader(StandardCharsets.UTF_8).use { it.readText() }
                val pages = JSONObject(text).optJSONObject("query")?.optJSONObject("pages") ?: return results
                val sortedPages = mutableListOf<JSONObject>()
                val keys = pages.keys()
                while (keys.hasNext()) {
                    pages.optJSONObject(keys.next())?.let { sortedPages.add(it) }
                }
                sortedPages.sortBy { it.optInt("index", 99) }
                val wantsFilmOrSeries = contextHint.contains("film") || contextHint.contains("movie") || contextHint.contains("series")
                for (page in sortedPages) {
                    val title = page.optString("title", "").trim()
                    val desc = page.optString("description", "").trim()
                    val thumb = page.optJSONObject("thumbnail")?.optString("source", "").orEmpty().trim()
                    val lowerTitle = title.lowercase(Locale.ROOT)
                    val lowerThumb = thumb.lowercase(Locale.ROOT)
                    val lowerDesc = desc.lowercase(Locale.ROOT)
                    val wrongSense = (wantsFilmOrSeries && (lowerDesc.contains("epic poem") || lowerDesc.contains("ancient greek") || lowerDesc.contains("poem attributed"))) ||
                        (skipCorporateEntities && Regex("""\b(?:entertainment company|film studio|production company|record label|publisher|subsidiary|conglomerate|corporation|media company|media franchise)\b""").containsMatchIn(lowerDesc)) ||
                        lowerDesc.contains("definite article") ||
                        lowerDesc.contains("english determiner") ||
                        lowerDesc.contains("letter of the") ||
                        lowerTitle in setOf("the", "a", "an")
                    val isGenericHomeTitle = lowerTitle in setOf(
                        "search engine results page", "web search engine", "google search",
                        "bing", "list of search engines", "search results", "ai mode",
                        "home page", "landing page", "web page", "website", "screenshot"
                    )
                    val isGenericIconOrDisambig =
                        isGenericHomeTitle ||
                        lowerThumb.endsWith(".svg") ||
                        lowerThumb.contains("flag_of_") ||
                        lowerThumb.contains("commons-logo") ||
                        lowerThumb.contains("question_book") ||
                        lowerThumb.contains("ambox") ||
                        lowerThumb.contains("magnifying") ||
                        lowerThumb.contains("search_icon") ||
                        lowerThumb.contains("nuvola_") ||
                        lowerThumb.contains("crystal_clear") ||
                        lowerThumb.contains("gnome-") ||
                        lowerThumb.contains("gtk-") ||
                        lowerThumb.contains("no_image") ||
                        lowerThumb.contains("placeholder") ||
                        lowerThumb.contains("disambig") ||
                        lowerThumb.contains("wikipe-tan") ||
                        lowerThumb.contains("wikipe_tan") ||
                        lowerThumb.contains("comic_book") ||
                        lowerThumb.contains("comic-book") ||
                        lowerThumb.contains("search_engine") ||
                        lowerThumb.contains("search_results") ||
                        lowerDesc.contains("results page") ||
                        lowerDesc.contains("display of results") ||
                        lowerDesc.contains("disambiguation") ||
                        lowerDesc.contains("wikimedia list article") ||
                        lowerDesc.contains("topics referred to by") ||
                        lowerDesc == "film genre" ||
                        lowerDesc == "literary genre" ||
                        lowerDesc == "music genre" ||
                        lowerDesc == "category of creative works"
                    val titleMatches = !isLowValueGeoOrFlagVisual(title, desc, thumb, contextQuery = "$originalEntity $contextText") &&
                        isWikipediaVisualTitleRelevant(
                        entityQuery = originalEntity,
                        candidateTitle = title,
                        candidateDesc = desc,
                        contextHint = contextHint,
                        contextText = contextText
                    )
                    if (title.isNotBlank() && thumb.startsWith("http") && !wrongSense && !isGenericIconOrDisambig && titleMatches) {
                        val pageUrl = "https://$host/wiki/" + Uri.encode(title.replace(' ', '_'))
                        results.add(
                            VisualEvidenceItem(
                                title = title,
                                caption = desc.ifBlank { "Verified encyclopedic context" },
                                imageUrl = thumb,
                                sourceUrl = pageUrl
                            )
                        )
                        // Return the best verified match per entity so unrelated search hits cannot flood the gallery
                        break
                    }
                }
            }
        } catch (_: Exception) {
        } finally {
            conn?.disconnect()
        }
        if (wikiVisualCache.size > 240) wikiVisualCache.clear()
        if (results.isNotEmpty()) wikiVisualCache[cacheKey] = results
        return results
    }

    /**
     * Strips HTML tags, entities, and excessive whitespace.
     */
    /**
     * Cleans raw HTML text, decodes HTML entities, and eliminates all markup tags.
     */
    fun cleanHtmlText(raw: String): String {
        if (raw.isBlank()) return ""
        // 1. First strip all direct HTML tags, CDATA, comments
        var s = raw.replace(Regex("<!\\[CDATA\\[.*?\\]\\]>", RegexOption.DOT_MATCHES_ALL), "")
            .replace(Regex("<!--.*?-->", RegexOption.DOT_MATCHES_ALL), "")
            .replace(Regex("<[^>]+?>", RegexOption.DOT_MATCHES_ALL), " ")

        // 2. Decode standard HTML entities
        s = s.replace("&amp;", "&")
            .replace("&quot;", "\"")
            .replace("&#39;", "'")
            .replace("&#x27;", "'")
            .replace("&apos;", "'")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&nbsp;", " ")

        // 3. Unescape any complex HTML entities using HtmlCompat if available
        try {
            s = androidx.core.text.HtmlCompat.fromHtml(s, androidx.core.text.HtmlCompat.FROM_HTML_MODE_LEGACY).toString()
        } catch (_: Exception) {}

        // 4. Final pass: thoroughly strip all remaining tags, entities, and extra spaces
        return s
            .replace(Regex("<[^>]+?>", RegexOption.DOT_MATCHES_ALL), " ")
            .replace("&nbsp;", " ")
            .replace("&amp;", "&")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace(Regex("<.*?>", RegexOption.DOT_MATCHES_ALL), " ")
            // Strip leading site skip-nav crumbs leaked into search snippets
            .replace(Regex("""^\s*(?:Skip\s+(?:to\s+(?:main\s+)?content|navigation|menu)\s*[-–—|:·]*\s*)+""", RegexOption.IGNORE_CASE), "")
            // Repair words glued across stripped HTML tags (e.g. "PetersIs He" -> "Peters Is He")
            .replace(Regex("""([a-z]{3,})((?:Is|Are|Was|Were|Has|Have|Had|Will|Can|May|How|Why|What|When|Where|Who)\b)"""), "$1 $2")
            .replace(Regex("\\s+"), " ")
            .trim()
    }

    // ─────────────────────────────────────────────────────────────────────────
    // Source Stance Detection
    // ─────────────────────────────────────────────────────────────────────────

    /**
     * Analyses a source snippet to decide whether it SUPPORTS, PARTIALLY
     * supports, or CONTRADICTS the working query context.
     *
     * Logic:
     *   - Look for contradiction signal words ("denies", "disputes", "refutes",
     *     "contradicts", "however", "but actually", "in contrast", "on the other
     *     hand") — classify as CONTRADICTS
     *   - Look for hedging signals ("some argue", "partly", "mixed", "unclear",
     *     "debated", "however") — classify as PARTIAL
     *   - Otherwise — classify as SUPPORTS
     *
     * This feeds the CorroboratedSource.stance field so the AI response can
     * say "3 sources support this, 1 source partially disagrees" instead of
     * blindly treating all results as confirmation.
     *
     * @param snippet    The raw text snippet from the search result
     * @param queryContext  The original user query (for relevance anchoring)
     * @return  "SUPPORTS", "PARTIAL", or "CONTRADICTS"
     */
    fun detectStance(snippet: String, queryContext: String = ""): String {
        val lower = snippet.lowercase()

        val contradictionSignals = listOf(
            "denies", "disputes", "refutes", "contradicts", "debunks",
            "is false", "is incorrect", "is not true", "fact check: false",
            "in reality", "actually,", "contrary to", "in contrast",
            "however the evidence", "but the data shows", "despite claims",
            "has been disputed", "experts disagree", "scientists reject"
        )

        val partialSignals = listOf(
            "however", "but", "although", "some argue", "partly",
            "partially", "mixed evidence", "unclear", "debated",
            "not fully", "limited evidence", "on the other hand",
            "while some", "it depends", "nuanced", "complex picture",
            "both sides", "not all experts", "emerging research"
        )

        // Weight: contradiction beats partial
        val contradictionScore = contradictionSignals.count { lower.contains(it) }
        val partialScore = partialSignals.count { lower.contains(it) }

        return when {
            contradictionScore >= 1 -> "CONTRADICTS"
            partialScore >= 2       -> "PARTIAL"
            partialScore == 1 && contradictionScore == 0 -> "PARTIAL"
            else                   -> "SUPPORTS"
        }
    }

    // ─────────────────────────────────────────────────────────────────────────
    // Semantic Title Deduplication
    // ─────────────────────────────────────────────────────────────────────────

    /**
     * Deduplicates a list of SearchResult objects by title similarity.
     *
     * Two results are considered duplicates when:
     *   - Their cleaned titles share >70% word overlap (Jaccard similarity),
     *     AND
     *   - They are not from the same domain (domain-level dedup already handled
     *     elsewhere; this catches cross-domain syndicated content)
     *
     * When duplicates are found, the one from the higher-reputation domain
     * (as ranked by REPUTABLE_DOMAINS) is kept. If neither is in REPUTABLE_DOMAINS,
     * the one with the longer snippet is kept (more context = better).
     *
     * This prevents the AI from citing the same Reuters wire story five times
     * under different outlet mastheads.
     *
     * @param results   List of CorroboratedSource objects to deduplicate
     * @return  Deduplicated list, order preserved for the surviving entries
     */
    fun deduplicateByTitle(results: List<CorroboratedSource>): List<CorroboratedSource> {
        if (results.size <= 1) return results

        val kept = mutableListOf<CorroboratedSource>()
        val removed = mutableSetOf<Int>()

        for (i in results.indices) {
            if (i in removed) continue
            var winner = results[i]

            for (j in i + 1 until results.size) {
                if (j in removed) continue
                val candidate = results[j]

                // Skip if same domain — domain dedup handles that
                val domainI = winner.domain.lowercase(Locale.ROOT).removePrefix("www.")
                val domainJ = candidate.domain.lowercase(Locale.ROOT).removePrefix("www.")
                if (domainI == domainJ) continue

                val similarity = titleJaccard(winner.title, candidate.title)
                val threshold = if (winner.sourceType == "NEWS" && candidate.sourceType == "NEWS") 0.50f else 0.70f
                if (similarity >= threshold) {
                    // Pick the higher-reputation one
                    val winnerRep = isReputableDomain(domainI)
                    val candidateRep = isReputableDomain(domainJ)

                    winner = when {
                        winnerRep && !candidateRep -> winner
                        !winnerRep && candidateRep -> candidate
                        // Both reputable or neither: keep longer snippet
                        candidate.snippet.length > winner.snippet.length -> candidate
                        else -> winner
                    }
                    removed.add(j)
                }
            }

            kept.add(winner)
        }

        return kept
    }

    /** Jaccard similarity between two title strings (word-level, case-insensitive) */
    private fun titleJaccard(titleA: String, titleB: String): Float {
        val stopWords = setOf("the", "a", "an", "and", "or", "in", "of", "to",
            "for", "is", "are", "was", "were", "on", "at", "by", "with", "that")
        fun words(t: String) = t.lowercase()
            .replace(Regex("[^a-z0-9\\s]"), "")
            .split(Regex("\\s+"))
            .filter { it.length > 2 && it !in stopWords }
            .toSet()

        val a = words(titleA)
        val b = words(titleB)
        if (a.isEmpty() && b.isEmpty()) return 1f
        if (a.isEmpty() || b.isEmpty()) return 0f
        val intersection = (a intersect b).size
        val union = (a union b).size
        return intersection.toFloat() / union.toFloat()
    }

    internal fun musicArtistTokens(name: String): List<String> = name
        .replace(Regex("""\([^)]*\)|\[[^\]]*]"""), " ")
        .lowercase(Locale.ROOT)
        .split(Regex("""[^a-z0-9]+"""))
        .filter { it.length >= 2 && !isFunctionalStopWord(it) }
        .distinct()

    internal fun isSameMusicArtist(requestedArtist: String, candidateArtist: String): Boolean {
        val reqTokens = musicArtistTokens(requestedArtist)
        if (reqTokens.isEmpty()) return false
        val candNorm = " " + candidateArtist.lowercase(Locale.ROOT).replace(Regex("""[^a-z0-9]+"""), " ").trim() + " "
        return reqTokens.all { tok -> candNorm.contains(" $tok ") }
    }

    /**
     * Extracts an artist name typed directly by the user (for example "Sid Sriram best songs in Telugu").
     * Returns "" for pronoun follow-ups such as "any other best songs from this singer".
     */
    internal fun extractMusicArtistFromQuery(rawQuery: String): String {
        val q = rawQuery.replace(Regex("""[*_`"]"""), " ").replace(Regex("""\s+"""), " ").trim()
        if (q.isBlank()) return ""
        val blocked = setOf(
            "what", "which", "who", "when", "where", "why", "how", "give", "show", "tell", "list", "me", "my",
            "the", "this", "that", "these", "those", "a", "an", "some", "any", "all", "more", "other", "another",
            "best", "top", "popular", "famous", "greatest", "iconic", "latest", "new", "hit", "hits",
            "song", "songs", "track", "tracks", "single", "singles", "album", "albums", "discography", "music",
            "playlist", "singer", "singers", "vocalist", "artist", "artists", "band", "composer", "director",
            "from", "of", "by", "in", "on", "for", "with", "and", "or", "please", "about", "explain", "meaning",
            "lyrics", "find", "recommend", "suggest", "also", "him", "her", "his", "their", "its",
            "telugu", "tamil", "hindi", "english", "malayalam", "kannada", "bollywood", "tollywood", "kollywood",
            "indian", "south", "film", "films", "movie", "movies", "cinema"
        )
        val adj = "(?:best|top|popular|famous|greatest|iconic|hit|latest|new|other|more)"
        val pluralNoun = "(?:songs|tracks|hits|singles|albums|discography)"
        val anyNoun = "(?:songs?|tracks?|hits?|singles?|albums?|discography)"
        val patterns = listOf(
            Regex("""\b$anyNoun\s+(?:of|by|from)\s+([\p{L}][\p{L}'’ .\-]*(?:\s+[\p{L}][\p{L}'’ .\-]*){0,3})""", RegexOption.IGNORE_CASE),
            Regex("""\b([\p{L}][\p{L}'’ .\-]*(?:\s+[\p{L}][\p{L}'’ .\-]*){0,3})['’]s\s+(?:\w+\s+){0,2}$anyNoun\b""", RegexOption.IGNORE_CASE),
            Regex("""^((?!(?:what|which|who|when|where|why|how|give|show|tell|list|any|other|more|all)\b)[\p{L}][\p{L}'’ .\-]*(?:\s+[\p{L}][\p{L}'’ .\-]*){0,3})\s+(?:$adj\s+){0,2}$pluralNoun\b""", RegexOption.IGNORE_CASE)
        )
        for (rx in patterns) {
            val raw = rx.find(q)?.groupValues?.get(1)?.trim().orEmpty()
            if (raw.isBlank()) continue
            val kept = mutableListOf<String>()
            for (w in raw.split(Regex("""\s+"""))) {
                if (w.isBlank()) continue
                val wl = w.lowercase(Locale.ROOT).trim('.', ',', '?', '!', '\'', '’')
                if (wl.isBlank() || wl in blocked) break
                kept.add(w)
                if (kept.size >= 3) break
            }
            if (kept.isNotEmpty()) {
                return kept.joinToString(" ").replaceFirstChar { if (it.isLowerCase()) it.titlecase(Locale.ROOT) else it.toString() }
            }
        }
        return ""
    }

    /**
     * Fetches curated, artwork-backed track recommendations related to an active song/artist
     * using the free iTunes Search catalog (zero API key required), excluding covers/karaoke
     * and the currently playing track itself.
     */
    private val COVER_VERSION_WORDS = Regex(
        """\b(?:cover|guitar|acoustic|piano|violin|cello|saxophone|flute|instrumental|karaoke|tribute|lullaby|music\s+box|made\s+famous|originally\s+performed|8-?bit|16-?bit|sped\s+up|slowed(?:\s*\+?\s*reverb)?|nightcore|glee\s+cast|kidz\s+bop|piano\s+version|orchestral\s+version|string\s+version|rendition)\b""",
        RegexOption.IGNORE_CASE
    )

    private val COVER_PERFORMER_WORDS = Regex(
        """\b(?:orchestra|orchestral|philharmonic|string\s+quartet|brass\s+band|pipe\s+band|big\s+band|wind\s+ensemble|choir|chorus|ensemble|tribute\s+band|karaoke\s+band)\b""",
        RegexOption.IGNORE_CASE
    )

    internal fun isAllowedImdbMediaQid(qid: String): Boolean {
        val q = qid.lowercase(Locale.ROOT).trim()
        return q in setOf("movie", "tvseries", "tvminiseries", "tvmovie", "tvspecial")
    }

    private fun itunesStoreCountryUpper(): String {
        val cc = Locale.getDefault().country.uppercase(Locale.US)
        return if (cc.length == 2 && cc.all { it in 'A'..'Z' }) cc else "US"
    }

    internal fun isDerivativeRecording(title: String, artist: String = "", album: String = ""): Boolean =
        COVER_VERSION_WORDS.containsMatchIn("$title $album") || COVER_PERFORMER_WORDS.containsMatchIn("$artist $album")

    suspend fun fetchSimilarMusicRecommendations(
        songTitle: String,
        artistName: String,
        max: Int = 5
    ): List<RecommendedTrackItem> = withContext(Dispatchers.IO) {
        val cleanArtist = artistName
            .replace("\\*", "*")
            .replace(Regex("""\([^)]*\)|\[[^\]]*]"""), " ")
            .replace(Regex("""(?i)\b(?:american|british|canadian|korean|indian|english)\s+(?:boy\s+band|girl\s+group|singer|rapper|band|duo|dj|artist)\b.*$"""), "")
            .replace(Regex("""\s+"""), " ")
            .trim()
        val searchArtist = cleanArtist.replace("*", "").trim()
        val cleanSong = songTitle
            .replace("\\*", "*")
            .replace(Regex("""\([^)]*\)|\[[^\]]*]"""), " ")
            .replace(Regex("""\b(?:official\s+video|music\s+video|lyrics?|audio|hd|4k)\b""", RegexOption.IGNORE_CASE), " ")
            .replace(Regex("""\s+"""), " ")
            .trim()
        if (cleanArtist.isBlank() && cleanSong.isBlank()) return@withContext emptyList()

        val artistNormTokens = searchArtist.lowercase(Locale.ROOT)
            .split(Regex("""[^a-z0-9]+"""))
            .filter { it.length >= 2 && !isFunctionalStopWord(it) }
            .distinct()
        val songNormLow = cleanSong.lowercase(Locale.ROOT).replace(Regex("""[^a-z0-9]+"""), " ").trim()

        data class RawTrackCandidate(
            val item: RecommendedTrackItem,
            val primaryGenre: String
        )

        fun queryItunesSongs(term: String, limit: Int, attribute: String = "", includeSongMatch: Boolean = false): Pair<List<RawTrackCandidate>, Pair<String, Int>> {
            if (term.isBlank()) return emptyList<RawTrackCandidate>() to ("" to 0)
            var conn: HttpURLConnection? = null
            val out = mutableListOf<RawTrackCandidate>()
            var detectedGenre = ""
            var detectedYear = 0
            try {
                val attrParam = if (attribute.isNotBlank()) "&attribute=$attribute" else ""
                val url = "https://itunes.apple.com/search?term=${Uri.encode(term)}&entity=song$attrParam&country=${itunesStoreCountryUpper()}&limit=$limit"
                conn = (URL(url).openConnection() as HttpURLConnection).apply {
                    setRequestProperty("User-Agent", "ondwaveBrowser/3.3")
                    connectTimeout = 2600
                    readTimeout = 2600
                }
                if (conn.responseCode == HttpURLConnection.HTTP_OK) {
                    val body = conn.inputStream.bufferedReader(StandardCharsets.UTF_8).use { it.readText() }
                    val arr = JSONObject(body).optJSONArray("results") ?: return emptyList<RawTrackCandidate>() to ("" to 0)
                    for (i in 0 until arr.length()) {
                        val obj = arr.getJSONObject(i)
                        val track = obj.optString("trackName", "").trim()
                        val artist = obj.optString("artistName", "").trim()
                        val album = obj.optString("collectionName", "").trim()
                        val genre = obj.optString("primaryGenreName", "").trim()
                        if (track.isBlank() || artist.isBlank()) continue
                        if (isDerivativeRecording(track, artist, album)) continue
                        val year = obj.optString("releaseDate", "").take(4)
                        val yearNum = year.toIntOrNull() ?: 0
                        if (detectedGenre.isBlank() && genre.isNotBlank()) detectedGenre = genre
                        if (detectedYear == 0 && yearNum in 1950..2030) detectedYear = yearNum
                        val trackNorm = track.replace(Regex("""\([^)]*\)|\[[^\]]*]"""), "")
                            .lowercase(Locale.ROOT).replace(Regex("""[^a-z0-9]+"""), " ").trim()
                        if (!includeSongMatch && songNormLow.length >= 3 && (trackNorm == songNormLow || trackNorm.startsWith("$songNormLow "))) {
                            continue
                        }
                        val art = obj.optString("artworkUrl100", "").trim().replace("100x100bb", "600x600bb")
                        if (!art.startsWith("http")) continue
                        val durMs = obj.optLong("trackTimeMillis", 0L)
                        val durStr = if (durMs > 30_000L) {
                            val secs = (durMs / 1000L).toInt()
                            "${secs / 60}:${String.format(Locale.US, "%02d", secs % 60)}"
                        } else ""
                        val preview = obj.optString("previewUrl", "").trim()
                        val ytUrl = "https://m.youtube.com/results?search_query=${Uri.encode("$artist - $track")}"
                        out.add(RawTrackCandidate(RecommendedTrackItem(track, artist, album, year, durStr, art, preview, ytUrl), genre))
                    }
                }
            } catch (_: Exception) {
            } finally {
                conn?.disconnect()
            }
            return out to (detectedGenre to detectedYear)
        }

        fun resolveArtistFromSongTitle(): String {
            if (cleanSong.isBlank() || songNormLow.length < 3) return ""
            val (songPool, _) = queryItunesSongs(cleanSong, 8, includeSongMatch = true)
            val exactSong = songPool.firstOrNull { cand ->
                val tn = cand.item.title.replace(Regex("""\([^)]*\)|\[[^\]]*]"""), "")
                    .lowercase(Locale.ROOT).replace(Regex("""[^a-z0-9]+"""), " ").trim()
                tn == songNormLow || tn.startsWith("$songNormLow ")
            }
            return exactSong?.item?.artist.orEmpty()
                .split(Regex("""\s*(?:&|,|feat\.?|ft\.?|with)\s*"""), limit = 2)
                .firstOrNull()?.trim().orEmpty()
        }

        val seenKeys = mutableSetOf<String>()
        val results = mutableListOf<RecommendedTrackItem>()

        fun matchesSameArtist(candArtist: String): Boolean {
            if (artistNormTokens.isEmpty()) return false
            val candNorm = candArtist.lowercase(Locale.ROOT).replace(Regex("""[^a-z0-9]+"""), " ").trim()
            return artistNormTokens.all { tok -> candNorm.contains(tok) }
        }

        fun isGenreCompatible(targetGenre: String, candGenre: String): Boolean {
            if (targetGenre.isBlank() || candGenre.isBlank()) return true
            val t = targetGenre.lowercase(Locale.ROOT)
            val c = candGenre.lowercase(Locale.ROOT)
            if (c == t || c.contains(t) || t.contains(c)) return true
            if (t.contains("pop") && (c.contains("dance") || c.contains("r&b") || c.contains("electronic"))) {
                return !c.contains("rock") && !c.contains("metal") && !c.contains("country")
            }
            if ((t.contains("dance") || t.contains("electronic")) && (c.contains("pop") || c.contains("house"))) return true
            return false
        }

        if (searchArtist.isNotBlank()) {
            val (attrPool, _) = queryItunesSongs(searchArtist, 16, attribute = "artistTerm")
            val attrStrict = attrPool.filter { matchesSameArtist(it.item.artist) }
            val (fallbackPool, _) = if (attrStrict.size < 3) queryItunesSongs(cleanArtist, 14) else emptyList<RawTrackCandidate>() to ("" to 0)
            var strictlyMatched = (attrStrict + fallbackPool.filter { matchesSameArtist(it.item.artist) })
                .distinctBy { "${it.item.title.lowercase(Locale.ROOT)}|${it.item.artist.lowercase(Locale.ROOT)}" }
            // A wrong artist hint (for example a director or label parsed from a video title) must never
            // pull in unrelated genre peers. Recover the real artist from an exact lookup of the song title.
            if (strictlyMatched.isEmpty() && cleanSong.isNotBlank() && songNormLow.length >= 3) {
                val resolvedArtist = resolveArtistFromSongTitle()
                if (resolvedArtist.length >= 2 && !isSameMusicArtist(searchArtist, resolvedArtist)) {
                    val (realPool, _) = queryItunesSongs(resolvedArtist, 16, attribute = "artistTerm")
                    strictlyMatched = realPool.filter { isSameMusicArtist(resolvedArtist, it.item.artist) }
                }
            }
            // Genre and year come only from tracks that truly match the resolved artist.
            val detectedGenre = strictlyMatched.firstOrNull { it.primaryGenre.isNotBlank() }?.primaryGenre.orEmpty()
            val detectedYear = strictlyMatched.firstOrNull { (it.item.year.toIntOrNull() ?: 0) > 1950 }?.item?.year?.toIntOrNull() ?: 0
            for (cand in strictlyMatched) {
                val key = cand.item.title.replace(Regex("""\([^)]*\)"""), "").trim().lowercase(Locale.ROOT)
                if (seenKeys.add(key)) {
                    results.add(cand.item)
                    if (results.size >= max) break
                }
            }
            // Only add same-genre peers when the artist genuinely matched but has too few tracks here.
            if (strictlyMatched.size < 2 && results.size < max && detectedGenre.isNotBlank()) {
                val decadeHint = when (detectedYear) {
                    in 1995..2004 -> "2000s"
                    in 2005..2014 -> "2010s"
                    in 2015..2026 -> "2020s"
                    else -> ""
                }
                val peerQuery = listOf(detectedGenre, decadeHint, if (detectedGenre.equals("Pop", true)) "hits" else "")
                    .filter { it.isNotBlank() }
                    .joinToString(" ")
                val (peerPool, _) = queryItunesSongs(peerQuery, 14)
                val scoredPeers = peerPool.filter { cand ->
                    !matchesSameArtist(cand.item.artist) &&
                        isGenreCompatible(detectedGenre, cand.primaryGenre) &&
                        (detectedYear <= 1950 || (cand.item.year.toIntOrNull() ?: detectedYear) in (detectedYear - 10)..(detectedYear + 10))
                }
                for (cand in scoredPeers) {
                    if (results.size >= max) break
                    val key = "${cand.item.title.lowercase(Locale.ROOT)}|${cand.item.artist.lowercase(Locale.ROOT)}"
                    if (seenKeys.add(key)) results.add(cand.item)
                }
            }
        } else {
            // No artist hint: recover the real artist from an exact song-title match first.
            val resolvedArtist = resolveArtistFromSongTitle()
            if (resolvedArtist.length >= 2) {
                val (realPool, _) = queryItunesSongs(resolvedArtist, 16, attribute = "artistTerm")
                val matched = realPool.filter { isSameMusicArtist(resolvedArtist, it.item.artist) }
                for (cand in matched) {
                    if (results.size >= max) break
                    val key = cand.item.title.replace(Regex("""\([^)]*\)"""), "").trim().lowercase(Locale.ROOT)
                    if (seenKeys.add(key)) results.add(cand.item)
                }
            }
            if (results.isEmpty()) {
                val (songPool, _) = queryItunesSongs(cleanSong, 10)
                for (cand in songPool) {
                    if (results.size >= max) break
                    val key = cand.item.title.replace(Regex("""\([^)]*\)"""), "").trim().lowercase(Locale.ROOT)
                    if (seenKeys.add(key)) results.add(cand.item)
                }
            }
        }
        results.take(max)
    }

    /**
     * Zero-token expandable music discovery: finds the song's genre via iTunes Search, then pulls
     * similar-vibe tracks STRICTLY from OTHER artists plus related albums for the expanded "More" row.
     */
    suspend fun fetchSimilarVibeDiscovery(
        songTitle: String,
        artistName: String,
        excludeTitles: Set<String> = emptySet(),
        maxTracks: Int = 6,
        maxAlbums: Int = 4
    ): Pair<String, List<RecommendedTrackItem>> = withContext(Dispatchers.IO) {
        val cleanArtist = artistName.replace(Regex("""\([^)]*\)|\[[^\]]*]"""), " ").trim()
        val cleanSong = songTitle
            .replace(Regex("""\([^)]*\)|\[[^\]]*]"""), " ")
            .replace(Regex("""\b(?:official\s+video|music\s+video|lyrics?|audio|hd|4k)\b""", RegexOption.IGNORE_CASE), " ")
            .trim()
        val artistNorm = cleanArtist.lowercase(Locale.ROOT)
        val excluded = excludeTitles.map { it.lowercase(Locale.ROOT).trim() }.toSet()

        fun httpGet(url: String): String {
            var conn: HttpURLConnection? = null
            return try {
                conn = (URL(url).openConnection() as HttpURLConnection).apply {
                    setRequestProperty("User-Agent", "ondwaveBrowser/3.3")
                    connectTimeout = 3000
                    readTimeout = 3000
                }
                if (conn.responseCode == HttpURLConnection.HTTP_OK) {
                    conn.inputStream.bufferedReader(StandardCharsets.UTF_8).use { it.readText() }
                } else ""
            } catch (_: Exception) {
                ""
            } finally {
                conn?.disconnect()
            }
        }

        val seedQuery = listOf(cleanArtist, cleanSong).filter { it.isNotBlank() }.joinToString(" ").trim()
        if (seedQuery.isBlank()) return@withContext "" to emptyList()

        val storeCc = itunesStoreCountryUpper()
        val seedBody = httpGet("https://itunes.apple.com/search?term=${Uri.encode(seedQuery)}&entity=song&country=$storeCc&limit=8")
        var genre = ""
        var seedYear = 0
        if (seedBody.isNotBlank()) {
            val arr = runCatching { JSONObject(seedBody).optJSONArray("results") }.getOrNull()
            if (arr != null) {
                val songNorm = cleanSong.lowercase(Locale.ROOT).replace(Regex("""[^a-z0-9]+"""), " ").trim()
                val candidates = (0 until arr.length()).mapNotNull { arr.optJSONObject(it) }.filter { o ->
                    !isDerivativeRecording(o.optString("trackName"), o.optString("artistName"), o.optString("collectionName"))
                }
                val matched = candidates.firstOrNull { o ->
                    val tn = o.optString("trackName").replace(Regex("""\([^)]*\)|\[[^\]]*]"""), "")
                        .lowercase(Locale.ROOT).replace(Regex("""[^a-z0-9]+"""), " ").trim()
                    val ar = o.optString("artistName").trim()
                    val songOk = songNorm.length < 2 || tn == songNorm || tn.startsWith("$songNorm ") || tn.contains(songNorm)
                    val artistOk = artistNorm.length < 2 || ar.lowercase(Locale.ROOT).contains(artistNorm) || isSameMusicArtist(cleanArtist, ar)
                    songOk && artistOk
                } ?: candidates.firstOrNull { o ->
                    val ar = o.optString("artistName").trim()
                    artistNorm.length >= 2 && (ar.lowercase(Locale.ROOT).contains(artistNorm) || isSameMusicArtist(cleanArtist, ar))
                }
                if (matched != null) {
                    genre = matched.optString("primaryGenreName").trim()
                    val y = matched.optString("releaseDate").take(4).toIntOrNull() ?: 0
                    if (y in 1950..2030) seedYear = y
                }
            }
        }

        val vibeGenre = genre.ifBlank { "Pop" }
        val decade = when (seedYear) {
            in 1980..1989 -> "80s"
            in 1990..1999 -> "90s"
            in 2000..2009 -> "2000s"
            in 2010..2019 -> "2010s"
            in 2020..2030 -> "hits"
            else -> "hits"
        }

        val peerItems = mutableListOf<RecommendedTrackItem>()
        val seenPeer = mutableSetOf<String>()
        val peerQueryTerm = when {
            vibeGenre.equals("Dance", ignoreCase = true) -> "electronic pop"
            else -> "$vibeGenre $decade"
        }
        val peerBody = httpGet("https://itunes.apple.com/search?term=${Uri.encode(peerQueryTerm)}&entity=song&country=$storeCc&limit=30")
        if (peerBody.isNotBlank()) {
            val arr = runCatching { JSONObject(peerBody).optJSONArray("results") }.getOrNull()
            if (arr != null) {
                for (i in 0 until arr.length()) {
                    if (peerItems.size >= maxTracks) break
                    val o = arr.optJSONObject(i) ?: continue
                    val tr = o.optString("trackName").trim()
                    val ar = o.optString("artistName").trim()
                    val al = o.optString("collectionName").trim()
                    val trLow = tr.lowercase(Locale.ROOT)
                    if (tr.isBlank() || ar.isBlank() || isDerivativeRecording(tr, ar, al)) continue
                    if (trLow == vibeGenre.lowercase(Locale.ROOT) || trLow.startsWith("${vibeGenre.lowercase(Locale.ROOT)} ")) continue
                    if (artistNorm.length >= 2 && (ar.lowercase(Locale.ROOT).contains(artistNorm) || isSameMusicArtist(cleanArtist, ar))) continue
                    if (trLow in excluded || !seenPeer.add("$trLow|${ar.lowercase(Locale.ROOT)}")) continue
                    val art = o.optString("artworkUrl100").trim().replace("100x100bb", "600x600bb")
                    if (!art.startsWith("http")) continue
                    val year = o.optString("releaseDate").take(4)
                    val preview = o.optString("previewUrl").trim()
                    val open = "https://m.youtube.com/results?search_query=${Uri.encode("$ar - $tr")}"
                    peerItems.add(RecommendedTrackItem(tr, ar, al, year, "", art, preview, open, isAlbum = false))
                }
            }
        }

        // Also pull related albums from the artist & genre for richer discovery
        val albumTerm = cleanArtist.ifBlank { "$vibeGenre album" }
        val albumBody = httpGet("https://itunes.apple.com/search?term=${Uri.encode(albumTerm)}&entity=album&country=$storeCc&limit=8")
        var albumsAdded = 0
        if (albumBody.isNotBlank()) {
            val arr = runCatching { JSONObject(albumBody).optJSONArray("results") }.getOrNull()
            if (arr != null) {
                for (i in 0 until arr.length()) {
                    if (albumsAdded >= maxAlbums) break
                    val o = arr.optJSONObject(i) ?: continue
                    val alTitle = o.optString("collectionName").trim()
                    val alArtist = o.optString("artistName").trim()
                    if (alTitle.isBlank() || alArtist.isBlank() || isDerivativeRecording(alTitle, alArtist)) continue
                    if (alTitle.lowercase(Locale.ROOT).contains("single")) continue
                    if (!seenPeer.add("alb|${alTitle.lowercase(Locale.ROOT)}")) continue
                    val art = o.optString("artworkUrl100").trim().replace("100x100bb", "600x600bb")
                    if (!art.startsWith("http")) continue
                    val year = o.optString("releaseDate").take(4)
                    val sub = if (year.isNotBlank()) "Album · $year" else "Album"
                    val open = o.optString("collectionViewUrl").ifBlank {
                        "https://m.youtube.com/results?search_query=${Uri.encode("$alArtist $alTitle album")}"
                    }
                    peerItems.add(RecommendedTrackItem(alTitle, sub, alArtist, year, "", art, "", open, isAlbum = true))
                    albumsAdded++
                }
            }
        }
        vibeGenre to peerItems
    }

    /**
     * Zero-token Movie & Series discovery with ratings, year, runtime, and genre using
     * free TVMaze + Apple iTunes Search APIs. Returns (primaryRow, expandedSimilarRow).
     */
    suspend fun fetchRelatedMediaWithRatings(
        query: String,
        maxPrimary: Int = 5,
        maxMore: Int = 6,
        preferredKind: String = ""
    ): Pair<List<MediaBannerItem>, List<MediaBannerItem>> = withContext(Dispatchers.IO) {
        val cleanQ = query
            .replace(Regex("""\b(?:19|20)\d{2}\b"""), " ")
            .replace(Regex("""\s+"""), " ")
            .trim()
        if (cleanQ.isBlank()) return@withContext emptyList<MediaBannerItem>() to emptyList()

        fun httpGet(url: String): String {
            var conn: HttpURLConnection? = null
            return try {
                conn = (URL(url).openConnection() as HttpURLConnection).apply {
                    setRequestProperty("User-Agent", "ondwaveBrowser/3.3")
                    connectTimeout = 4200
                    readTimeout = 4200
                }
                if (conn.responseCode == HttpURLConnection.HTTP_OK) {
                    conn.inputStream.bufferedReader(StandardCharsets.UTF_8).use { it.readText() }
                } else ""
            } catch (_: Exception) {
                ""
            } finally {
                conn?.disconnect()
            }
        }

        fun fetchImdbSuggestions(term: String, requireDatedPopular: Boolean = false): Pair<List<MediaBannerItem>, String> {
            val t = term.replace(Regex("""[:/\\]+"""), " ").replace(Regex("""\s+"""), " ").trim()
            if (t.isBlank()) return emptyList<MediaBannerItem>() to ""
            val firstChar = t.lowercase(Locale.ROOT).firstOrNull { it.isLetterOrDigit() } ?: return emptyList<MediaBannerItem>() to ""
            val body = httpGet("https://v3.sg.media-imdb.com/suggestion/$firstChar/${Uri.encode(t)}.json")
            if (body.isBlank()) return emptyList<MediaBannerItem>() to ""
            val arr = runCatching { JSONObject(body).optJSONArray("d") }.getOrNull() ?: return emptyList<MediaBannerItem>() to ""
            data class RankedImdb(val rank: Int, val item: MediaBannerItem, val firstCast: String)
            val ranked = mutableListOf<RankedImdb>()
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val id = o.optString("id").trim()
                if (!id.startsWith("tt")) continue
                val qid = o.optString("qid").lowercase(Locale.ROOT).trim()
                // Strictly keep real feature films & TV series (exclude YouTube promos, shorts, parodies, podcasts, games)
                if (!isAllowedImdbMediaQid(qid)) continue
                val name = o.optString("l").trim()
                val rawImg = o.optJSONObject("i")?.optString("imageUrl").orEmpty().trim()
                if (name.isBlank() || !rawImg.startsWith("http")) continue
                val rank = o.optInt("rank", 9_999_999).let { if (it <= 0) 9_999_999 else it }
                val yearInt = o.optInt("y", 0)
                val yearStr = if (yearInt in 1900..2035) yearInt.toString() else ""
                if (requireDatedPopular && (yearStr.isBlank() || rank > 250_000)) continue
                val fastImg = rawImg.replace(Regex("""\._V1_[^.]*\.jpg$""", RegexOption.IGNORE_CASE), "._V1_UX720_.jpg")
                val kindLbl = if (qid.contains("series") || qid == "tvminiseries" || (qid.contains("tv") && !qid.contains("movie"))) "Series" else "Film"
                val stars = o.optString("s").trim()
                val firstCast = stars.substringBefore(',').trim()
                val open = "https://www.imdb.com/title/$id/"
                ranked.add(RankedImdb(rank, MediaBannerItem(name, yearStr, stars.take(36), "", "", kindLbl, fastImg, open), firstCast))
            }
            ranked.sortWith(
                compareBy<RankedImdb>(
                    { if (preferredKind.isNotBlank() && !it.item.kind.equals(preferredKind, ignoreCase = true)) 1 else 0 },
                    { it.rank }
                )
            )
            val leadCast = ranked.firstOrNull { it.firstCast.length >= 3 }?.firstCast.orEmpty()
            return ranked.map { it.item } to leadCast
        }

        val all = mutableListOf<MediaBannerItem>()
        val seen = mutableSetOf<String>()
        var detectedGenre = ""

        // 1. Free IMDb public suggestion endpoint (primary for Movies & Series — filtered strictly to movies/series, sorted by popularity rank)
        val (imdbHits, rawLeadActor) = fetchImdbSuggestions(cleanQ)
        var leadActor = rawLeadActor
        // If user searched a first-installment shorthand like "<Title> 1", also merge the canonical base title results
        val baseTitleMatch = Regex("""^(.{3,})\s+1$""").find(cleanQ)
        val baseHitsPair = if (baseTitleMatch != null) fetchImdbSuggestions(baseTitleMatch.groupValues[1].trim()) else null
        val mergedImdbHits = if (baseHitsPair != null) {
            (baseHitsPair.first + imdbHits).distinctBy { it.openUrl }
        } else imdbHits
        if (leadActor.isBlank() && baseHitsPair != null) leadActor = baseHitsPair.second
        for (item in mergedImdbHits) {
            if (all.size >= maxPrimary + maxMore) break
            if (seen.add(item.title.lowercase(Locale.ROOT))) all.add(item)
        }
        // Fast path: when looking up a single Film card (e.g. inline follow-up shelf) and IMDb already returned an exact Film match,
        // skip slower TV-only TVMaze/iTunes calls so concurrent multi-film lookups don't time out into Wikipedia fallbacks.
        if (maxMore == 0 && preferredKind.equals("Film", ignoreCase = true) &&
            all.any { it.kind.equals("Film", ignoreCase = true) && it.title.equals(cleanQ, ignoreCase = true) }
        ) {
            return@withContext all.take(maxPrimary) to emptyList()
        }

        // 2. Free TVMaze search (year-stripped — real critic/user ratings, premiere year, genres, runtime)
        val tvmBody = httpGet("https://api.tvmaze.com/search/shows?q=${Uri.encode(cleanQ)}")
        if (tvmBody.isNotBlank()) {
            val arr = runCatching { org.json.JSONArray(tvmBody) }.getOrNull()
            if (arr != null) {
                for (i in 0 until arr.length()) {
                    if (all.size >= maxPrimary + maxMore) break
                    val show = arr.optJSONObject(i)?.optJSONObject("show") ?: continue
                    val name = show.optString("name").trim()
                    val img = show.optJSONObject("image")?.optString("original").orEmpty()
                        .ifBlank { show.optJSONObject("image")?.optString("medium").orEmpty() }
                    if (name.isBlank() || !img.startsWith("http") || !seen.add(name.lowercase(Locale.ROOT))) continue
                    val year = show.optString("premiered").take(4)
                    val avgRating = show.optJSONObject("rating")?.optDouble("average", Double.NaN) ?: Double.NaN
                    val ratingStr = if (!avgRating.isNaN() && avgRating > 0.0) String.format(Locale.US, "★ %.1f", avgRating) else ""
                    val genresArr = show.optJSONArray("genres")
                    val genreStr = if (genresArr != null && genresArr.length() > 0) genresArr.optString(0) else ""
                    if (detectedGenre.isBlank() && genreStr.isNotBlank()) detectedGenre = genreStr
                    val rt = show.optInt("averageRuntime", show.optInt("runtime", 0))
                    val rtStr = if (rt > 0) "${rt}m" else ""
                    val open = show.optString("url").ifBlank { "https://www.imdb.com/find?q=${Uri.encode(name)}" }
                    all.add(MediaBannerItem(name, year, genreStr, ratingStr, rtStr, "Series", img, open))
                }
            }
        }

        // 3. Free Apple iTunes TV Season search (active globally; Apple retired entity=movie which returns 0)
        if (all.size < maxPrimary + maxMore) {
            val body = httpGet("https://itunes.apple.com/search?term=${Uri.encode(cleanQ)}&entity=tvSeason&country=${itunesStoreCountryUpper()}&limit=6")
            if (body.isNotBlank()) {
                val arr = runCatching { JSONObject(body).optJSONArray("results") }.getOrNull()
                if (arr != null) {
                    for (i in 0 until arr.length()) {
                        if (all.size >= maxPrimary + maxMore) break
                        val o = arr.optJSONObject(i) ?: continue
                        val t = o.optString("trackName").ifBlank { o.optString("collectionName") }.trim()
                        val art = o.optString("artworkUrl100").replace("100x100", "600x900")
                        if (t.isBlank() || !art.startsWith("http") || !seen.add(t.lowercase(Locale.ROOT))) continue
                        val year = o.optString("releaseDate").take(4)
                        val g = o.optString("primaryGenreName").trim()
                        if (detectedGenre.isBlank() && g.isNotBlank()) detectedGenre = g
                        val open = o.optString("trackViewUrl").ifBlank { o.optString("collectionViewUrl") }
                        all.add(MediaBannerItem(t, year, g, "", "", "Series", art, open))
                    }
                }
            }
        }

        val primary = all.take(maxPrimary).toMutableList()
        val morePool = all.drop(maxPrimary).toMutableList()

        // 4. Cast-linked peer titles & TVMaze genre fallback so expanded "More similar titles" stays rich
        if ((primary.size < maxPrimary || morePool.size < maxMore) && leadActor.length >= 3) {
            val (castMovies, _) = fetchImdbSuggestions(leadActor, requireDatedPopular = true)
            for (cm in castMovies) {
                if (!seen.add(cm.title.lowercase(Locale.ROOT))) continue
                if (primary.size < maxPrimary) primary.add(cm)
                else if (morePool.size < maxMore) morePool.add(cm)
            }
        }
        if (morePool.size < maxMore && detectedGenre.isNotBlank()) {
            val gBody = httpGet("https://api.tvmaze.com/search/shows?q=${Uri.encode(detectedGenre)}")
            if (gBody.isNotBlank()) {
                val arr = runCatching { org.json.JSONArray(gBody) }.getOrNull()
                if (arr != null) {
                    for (i in 0 until arr.length()) {
                        if (morePool.size >= maxMore) break
                        val show = arr.optJSONObject(i)?.optJSONObject("show") ?: continue
                        val name = show.optString("name").trim()
                        val img = show.optJSONObject("image")?.optString("original").orEmpty()
                            .ifBlank { show.optJSONObject("image")?.optString("medium").orEmpty() }
                        if (name.isBlank() || !img.startsWith("http") || !seen.add(name.lowercase(Locale.ROOT))) continue
                        val year = show.optString("premiered").take(4)
                        val avgRating = show.optJSONObject("rating")?.optDouble("average", Double.NaN) ?: Double.NaN
                        val ratingStr = if (!avgRating.isNaN() && avgRating > 0.0) String.format(Locale.US, "★ %.1f", avgRating) else ""
                        val open = show.optString("url").ifBlank { "https://www.imdb.com/find?q=${Uri.encode(name)}" }
                        morePool.add(MediaBannerItem(name, year, detectedGenre, ratingStr, "", "Series", img, open))
                    }
                }
            }
        }
        primary.toList() to morePool.take(maxMore)
    }

    /**
     * Zero-token 1v1 Head-to-Head factual comparison profiles via free Wikipedia REST summaries.
     */
    suspend fun fetchComparisonProfiles(
        sideA: String,
        sideB: String
    ): Pair<ComparisonSideItem, ComparisonSideItem>? = withContext(Dispatchers.IO) {
        fun fetchOne(term: String): ComparisonSideItem? {
            return try {
                val searchUrl = "https://en.wikipedia.org/api/rest_v1/page/summary/${Uri.encode(term.replace(' ', '_'))}"
                val c1 = (URL(searchUrl).openConnection() as HttpURLConnection).apply {
                    setRequestProperty("User-Agent", "ondwaveBrowser/3.3 (contact@ondwave.app)")
                    connectTimeout = 3000
                    readTimeout = 3000
                }
                val resolvedBody = (try {
                    if (c1.responseCode == HttpURLConnection.HTTP_OK) {
                        c1.inputStream.bufferedReader(StandardCharsets.UTF_8).use { it.readText() }
                    } else ""
                } finally {
                    c1.disconnect()
                }).ifBlank {
                    val qConn = (URL("https://en.wikipedia.org/w/api.php?action=opensearch&limit=1&namespace=0&format=json&search=${Uri.encode(term)}").openConnection() as HttpURLConnection).apply {
                        setRequestProperty("User-Agent", "ondwaveBrowser/3.3")
                        connectTimeout = 2800
                        readTimeout = 2800
                    }
                    val opBody = try {
                        qConn.inputStream.bufferedReader(StandardCharsets.UTF_8).use { it.readText() }
                    } catch (_: Exception) {
                        ""
                    } finally {
                        qConn.disconnect()
                    }
                    val hitTitle = runCatching { org.json.JSONArray(opBody).optJSONArray(1)?.optString(0).orEmpty() }.getOrDefault("")
                    if (hitTitle.isBlank()) return null
                    val c2 = (URL("https://en.wikipedia.org/api/rest_v1/page/summary/${Uri.encode(hitTitle.replace(' ', '_'))}").openConnection() as HttpURLConnection).apply {
                        setRequestProperty("User-Agent", "ondwaveBrowser/3.3")
                        connectTimeout = 3000
                        readTimeout = 3000
                    }
                    try {
                        if (c2.responseCode != HttpURLConnection.HTTP_OK) return null
                        c2.inputStream.bufferedReader(StandardCharsets.UTF_8).use { it.readText() }
                    } finally {
                        c2.disconnect()
                    }
                }
                val o = JSONObject(resolvedBody)
                val t = o.optString("title").ifBlank { term }.trim()
                val extract = o.optString("extract").replace(Regex("""\s+"""), " ").trim()
                if (extract.length < 25) return null
                val desc = o.optString("description").trim()
                val img = o.optJSONObject("thumbnail")?.optString("source").orEmpty()
                val pageUrl = o.optJSONObject("content_urls")?.optJSONObject("mobile")?.optString("page").orEmpty()
                    .ifBlank { "https://en.wikipedia.org/wiki/${Uri.encode(t.replace(' ', '_'))}" }
                val nums = Regex("""(?:\$\d[\d,.]*|\b\d{4}\b|\b\d+(?:\.\d+)?\s*(?:inch|mm|GB|TB|mAh|Hz|MP|km|million|billion|%)\b)""", RegexOption.IGNORE_CASE)
                    .findAll(extract).map { it.value.trim() }.distinct().take(3).toList()
                val chips = buildList {
                    if (desc.isNotBlank()) add(desc.take(34))
                    addAll(nums)
                }.take(3)
                ComparisonSideItem(t, extract.take(150), img, pageUrl, chips)
            } catch (_: Exception) {
                null
            }
        }
        val a = fetchOne(sideA) ?: return@withContext null
        val b = fetchOne(sideB) ?: return@withContext null
        a to b
    }

    /**
     * Zero-token lyrics excerpt via free LRCLIB API (no API key, no LLM tokens).
     */
    suspend fun fetchLyricsSnippet(
        songTitle: String,
        artistName: String,
        maxLines: Int = 8
    ): LyricsSnippetItem? = withContext(Dispatchers.IO) {
        val cleanTrack = songTitle.replace(Regex("""\[[^\]]*]|\([^)]*\)"""), " ").replace(Regex("""\s+"""), " ").trim()
        val cleanArtist = artistName.replace(Regex("""\[[^\]]*]|\([^)]*\)"""), " ").replace(Regex("""\s+"""), " ").trim()
        if (cleanTrack.isBlank()) return@withContext null

        fun httpGet(url: String): String {
            var conn: HttpURLConnection? = null
            return try {
                conn = (URL(url).openConnection() as HttpURLConnection).apply {
                    setRequestProperty("User-Agent", "ondwaveBrowser/3.3 (https://ondwave.app)")
                    connectTimeout = 3000
                    readTimeout = 3000
                }
                if (conn.responseCode == HttpURLConnection.HTTP_OK) {
                    conn.inputStream.bufferedReader(StandardCharsets.UTF_8).use { it.readText() }
                } else ""
            } catch (_: Exception) {
                ""
            } finally {
                conn?.disconnect()
            }
        }

        val directObj = if (cleanArtist.isNotBlank()) {
            val body = httpGet("https://lrclib.net/api/get?artist_name=${Uri.encode(cleanArtist)}&track_name=${Uri.encode(cleanTrack)}")
            if (body.isNotBlank()) runCatching { JSONObject(body) }.getOrNull() else null
        } else null

        val hitObj = directObj ?: run {
            val q = listOf(cleanArtist, cleanTrack).filter { it.isNotBlank() }.joinToString(" ")
            val body = httpGet("https://lrclib.net/api/search?q=${Uri.encode(q)}")
            if (body.isBlank()) return@run null
            val arr = runCatching { org.json.JSONArray(body) }.getOrNull() ?: return@run null
            val wantTrackLow = cleanTrack.lowercase(Locale.ROOT)
            val wantArtistLow = cleanArtist.lowercase(Locale.ROOT)
            val trackToks = wantTrackLow.split(Regex("""[^a-z0-9]+""")).filter { it.length >= 3 }.toSet()
            var best: JSONObject? = null
            for (i in 0 until arr.length()) {
                val cand = arr.optJSONObject(i) ?: continue
                val cTrack = cand.optString("trackName").lowercase(Locale.ROOT)
                val cArtist = cand.optString("artistName").lowercase(Locale.ROOT)
                val artistOk = wantArtistLow.isBlank() || cArtist.contains(wantArtistLow) || wantArtistLow.contains(cArtist)
                val trackTokHits = if (trackToks.isEmpty()) 0 else trackToks.count { cTrack.contains(it) }
                val trackExact = cTrack == wantTrackLow || (wantTrackLow.length >= 5 && cTrack.contains(wantTrackLow))
                if ((trackExact && artistOk) || (artistOk && trackTokHits >= trackToks.size.coerceAtMost(2) && trackToks.size >= 2)) {
                    best = cand
                    break
                }
            }
            best
        } ?: return@withContext null

        val syncedRaw = hitObj.optString("syncedLyrics").trim()
        val plainRaw = hitObj.optString("plainLyrics").trim()
        val isSynced = syncedRaw.isNotBlank()
        val sourceRaw = if (isSynced) syncedRaw else plainRaw
        if (sourceRaw.isBlank()) return@withContext null

        val lines = sourceRaw.lineSequence()
            .map { it.replace(Regex("""\[\d{1,2}:\d{2}(?:\.\d{1,3})?]\s*"""), "").trim() }
            .filter { it.length in 3..90 && !it.startsWith("[") && !it.startsWith("by:") }
            .take(maxLines)
            .toList()
        if (lines.size < 2) return@withContext null

        val rawAlbum = hitObj.optString("albumName").substringBefore('\n').replace(Regex("""\s+"""), " ").trim()
        val safeAlbum = if (rawAlbum.length in 1..68 &&
            !rawAlbum.contains("[Verse", ignoreCase = true) &&
            !rawAlbum.contains("[Chorus", ignoreCase = true) &&
            !Regex("""[.!?].+[.!?]""").containsMatchIn(rawAlbum)
        ) rawAlbum else ""

        LyricsSnippetItem(
            trackName = hitObj.optString("trackName").ifBlank { cleanTrack },
            artistName = hitObj.optString("artistName").ifBlank { cleanArtist },
            albumName = safeAlbum,
            lines = lines,
            synced = isSynced
        )
    }

    /**
     * Zero-token GitHub repository metadata via public REST API (no API key, no LLM tokens).
     */
    suspend fun fetchGitHubRepoMeta(owner: String, repo: String): GitHubRepoMeta? = withContext(Dispatchers.IO) {
        var conn: HttpURLConnection? = null
        try {
            val url = "https://api.github.com/repos/${Uri.encode(owner)}/${Uri.encode(repo)}"
            conn = (URL(url).openConnection() as HttpURLConnection).apply {
                setRequestProperty("User-Agent", "ondwaveBrowser/3.3")
                setRequestProperty("Accept", "application/vnd.github+json")
                connectTimeout = 3000
                readTimeout = 3000
            }
            if (conn.responseCode != HttpURLConnection.HTTP_OK) return@withContext null
            val body = conn.inputStream.bufferedReader(StandardCharsets.UTF_8).use { it.readText() }
            val o = JSONObject(body)
            val fullName = o.optString("full_name").ifBlank { "$owner/$repo" }
            val lic = o.optJSONObject("license")?.optString("spdx_id").orEmpty().takeIf { it != "NOASSERTION" }.orEmpty()
            GitHubRepoMeta(
                fullName = fullName,
                description = o.optString("description").trim(),
                stars = o.optInt("stargazers_count", 0),
                forks = o.optInt("forks_count", 0),
                language = o.optString("language").trim(),
                license = lic,
                updatedDate = o.optString("pushed_at").take(10),
                htmlUrl = o.optString("html_url").ifBlank { "https://github.com/$owner/$repo" }
            )
        } catch (_: Exception) {
            null
        } finally {
            conn?.disconnect()
        }
    }

}

package com.adshield.app.engine

import java.util.Locale

/**
 * Zero-token Adaptive Page Lens engine for Oryn AI.
 *
 * Detects the type of webpage (YouTube video, X post, other social media, news article,
 * movie/show page, or general web) and extracts structured, site-specific views —
 * clickable video timestamps, cited social sources, music/movie discovery hints,
 * and related topics — without spending a single LLM API token.
 */
object OndwavePageLensEngine {

    enum class PageKind(val label: String) {
        YOUTUBE_VIDEO("Moments & Chapters"),
        X_POST("Sources & Context"),
        SOCIAL_MEDIA("Post Context"),
        NEWS_ARTICLE("Editorial Brief"),
        MOVIE_OR_SHOW("Film & Series Lens"),
        GENERAL_WEB("Page Brief")
    }

    data class VideoTimestamp(
        val timeLabel: String,
        val seconds: Int,
        val label: String
    )

    data class CitedSourceHint(
        val display: String,
        val url: String?
    )

    data class PageLensProfile(
        val kind: PageKind,
        val timestamps: List<VideoTimestamp>,
        val citedSources: List<CitedSourceHint>,
        val isLikelyMusicVideo: Boolean,
        val musicSongHint: String,
        val musicArtistHint: String,
        val isMovieOrShow: Boolean,
        val mediaSearchHint: String,
        val relatedTopics: List<String>
    )

    private val SOCIAL_HOSTS = setOf(
        "instagram.com", "threads.net", "threads.com", "reddit.com",
        "tiktok.com", "facebook.com", "fb.com", "bsky.app", "linkedin.com"
    )

    private val MOVIE_HOSTS = setOf(
        "imdb.com", "rottentomatoes.com", "letterboxd.com", "themoviedb.org",
        "metacritic.com", "justwatch.com", "boxofficemojo.com"
    )

    private val NEWS_KEYWORDS = Regex(
        """\b(?:reuters|bbc|apnews|cnn|theguardian|nytimes|washingtonpost|cnbc|bloomberg|ft\.com|economist|aljazeera|thehindu|indianexpress|ndtv|timesofindia|hindustantimes|espn|skysports|theathletic|techcrunch|theverge|arstechnica|wired|npr|abcnews|cbsnews|nbcnews|foxbusiness|forbes|axios|politico)\b""",
        RegexOption.IGNORE_CASE
    )

    private val MUSIC_TITLE_HINT = Regex(
        """\b(?:official\s+(?:music\s+)?video|official\s+audio|lyric(?:s)?\s+video|music\s+video|full\s+song|ft\.|feat\.|vevo|visualizer|live\s+session|acoustic\s+version)\b""",
        RegexOption.IGNORE_CASE
    )

    private val MOVIE_TEXT_HINT = Regex(
        """\b(?:official\s+trailer|teaser\s+trailer|box\s+office|directed\s+by|starring|rotten\s+tomatoes|imdb\s+rating|season\s+\d+|episode\s+\d+|release\s+date|in\s+theaters|in\s+cinemas|now\s+streaming|web\s+series|netflix\s+series|feature\s+film)\b""",
        RegexOption.IGNORE_CASE
    )

    private val TOPIC_STOP_WORDS = setOf(
        "the", "and", "for", "that", "this", "with", "from", "have", "has", "had",
        "are", "was", "were", "but", "not", "you", "your", "they", "their", "about",
        "into", "over", "after", "before", "when", "where", "which", "while", "what",
        "will", "would", "could", "should", "been", "being", "also", "more", "most",
        "some", "than", "then", "them", "only", "said", "says", "just", "like", "very",
        "video", "official", "watch", "post", "twitter", "youtube", "reddit", "breaking",
        "live", "news", "update", "today", "latest", "report", "reports", "says", "after",
        "over", "under", "amid", "through", "enough", "without", "believe", "know", "full"
    )

    private val TIMESTAMP_LINE_REGEX = Regex(
        """^\s*[-*•\[\(]*(\d{1,2}(?::\d{2}){1,2})[\]\)]*\s*(?:[-–—:|\.]\s*)?(.{3,90})$"""
    )

    private val INLINE_TIMESTAMP_REGEX = Regex(
        """(?:^|[\s(\[])(\d{1,2}:\d{2}(?::\d{2})?)(?:[\s)\]]|$)\s*[-–—:]?\s*([A-Za-z0-9][^\n.;|]{3,70})"""
    )

    fun normalizeHost(raw: String): String =
        raw.trim().lowercase(Locale.ROOT)
            .removePrefix("http://")
            .removePrefix("https://")
            .substringBefore('/')
            .substringBefore('?')
            .removePrefix("www.")
            .removePrefix("m.")

    fun cleanHeadline(rawTitle: String): String =
        rawTitle
            .replace(Regex("""^\(\d+\)\s*"""), "")
            .replace(Regex("""^[^:]{2,45}\s+on\s+(?:X|Twitter|Reddit|Threads|Instagram|Facebook|YouTube)\s*:\s*""", RegexOption.IGNORE_CASE), "")
            .replace(Regex("""[\"'“”‘’]"""), "")
            .replace(Regex("""\s*[-|•]\s*(?:X|Twitter|Reddit|YouTube|Instagram|TikTok)$""", RegexOption.IGNORE_CASE), "")
            .replace(Regex("""\s+"""), " ")
            .trim()

    fun parseTimeToSeconds(label: String): Int {
        val parts = label.trim().split(':').mapNotNull { it.toIntOrNull() }
        return when (parts.size) {
            2 -> parts[0] * 60 + parts[1]
            3 -> parts[0] * 3600 + parts[1] * 60 + parts[2]
            else -> 0
        }
    }

    fun detectPageKind(host: String, url: String, title: String, bodyText: String): PageKind {
        val h = normalizeHost(host.ifBlank { url })
        val lowUrl = url.lowercase(Locale.ROOT)
        return when {
            h.contains("youtube.com") || h.contains("youtu.be") -> PageKind.YOUTUBE_VIDEO
            h == "x.com" || h.endsWith(".x.com") || h == "twitter.com" || h.endsWith(".twitter.com") -> PageKind.X_POST
            MOVIE_HOSTS.any { h == it || h.endsWith(".$it") } -> PageKind.MOVIE_OR_SHOW
            SOCIAL_HOSTS.any { h == it || h.endsWith(".$it") } -> PageKind.SOCIAL_MEDIA
            MOVIE_TEXT_HINT.containsMatchIn("$title ${bodyText.take(600)}") &&
                !lowUrl.contains("news") -> PageKind.MOVIE_OR_SHOW
            NEWS_KEYWORDS.containsMatchIn(h) || lowUrl.contains("/news/") || lowUrl.contains("/article/") -> PageKind.NEWS_ARTICLE
            else -> PageKind.GENERAL_WEB
        }
    }

    fun extractTimestamps(text: String, max: Int = 8): List<VideoTimestamp> {
        if (text.isBlank()) return emptyList()
        val found = LinkedHashMap<Int, VideoTimestamp>()
        text.lineSequence().forEach { rawLine ->
            val line = rawLine.trim()
            if (line.length > 140) return@forEach
            val m = TIMESTAMP_LINE_REGEX.find(line) ?: return@forEach
            val tLbl = m.groupValues[1]
            val sec = parseTimeToSeconds(tLbl)
            val label = m.groupValues[2].trim().trimEnd('-', '–', ':', '|', ' ')
            if (sec >= 0 && label.length >= 3 && !found.containsKey(sec)) {
                found[sec] = VideoTimestamp(tLbl, sec, label)
            }
        }
        if (found.size < 2) {
            INLINE_TIMESTAMP_REGEX.findAll(text).forEach { m ->
                val tLbl = m.groupValues[1]
                val sec = parseTimeToSeconds(tLbl)
                val label = m.groupValues[2].trim().trimEnd('-', '–', ':', '|', '.', ' ')
                if (sec >= 0 && label.length >= 3 && !found.containsKey(sec) && found.size < max) {
                    found[sec] = VideoTimestamp(tLbl, sec, label)
                }
            }
        }
        return found.values.sortedBy { it.seconds }.take(max)
    }

    fun extractCitedSources(text: String, host: String): List<CitedSourceHint> {
        val out = LinkedHashMap<String, CitedSourceHint>()
        val ownHost = normalizeHost(host)

        // Handles cited in brackets or "via/@handle" (e.g. [@SamiMokbel_BBC], via @FabrizioRomano)
        Regex("""\[?\s*@([A-Za-z0-9_]{3,30})\s*\]?""").findAll(text).forEach { m ->
            val handle = "@${m.groupValues[1]}"
            val key = handle.lowercase(Locale.ROOT)
            if (!out.containsKey(key)) {
                out[key] = CitedSourceHint(handle, "https://x.com/${m.groupValues[1]}")
            }
        }

        // Explicit URLs inside text/caption
        Regex("""https?://[^\s)\]"'<>]+""").findAll(text).forEach { m ->
            val rawUrl = m.value.trimEnd('.', ',', ';', ':')
            val h = normalizeHost(rawUrl)
            if (h.isNotBlank() && h != ownHost && !h.contains("t.co") && !h.contains("pbs.twimg.com")) {
                val label = FokkSearchAggregator.cleanPublisherName(h)
                val key = h
                if (!out.containsKey(key)) {
                    out[key] = CitedSourceHint(label, rawUrl)
                }
            }
        }

        // Explicit journalistic attribution ("via BBC", "reporting by Reuters", "source: The Athletic")
        Regex(
            """\b(?:via|source|citing|reported\s+by|per)\s*:?\s+((?:The\s+)?[A-Z][A-Za-z0-9&]{2,}(?:\s+[A-Z][A-Za-z0-9&]{2,})?)\b"""
        ).findAll(text).forEach { m ->
            val name = m.groupValues[1].trim()
            val key = name.lowercase(Locale.ROOT)
            if (!out.containsKey(key) && name.length <= 28) {
                out[key] = CitedSourceHint(name, null)
            }
        }
        return out.values.take(6)
    }

    fun parseArtistAndSong(rawTitle: String): Pair<String, String> {
        val cleaned = cleanHeadline(rawTitle)
            .replace(Regex("""\s*[\(\[][^\)\]]*(?:official|video|audio|lyric|hd|4k|vevo|visualizer|live|mv|remaster)[^\)\]]*[\)\]]""", RegexOption.IGNORE_CASE), "")
            .replace(Regex("""\s*\|\s*.*$"""), "")
            .trim()
        val sepMatch = Regex("""^(.{2,45}?)\s+[-–—]\s+(.{2,60})$""").find(cleaned)
        return if (sepMatch != null) {
            sepMatch.groupValues[1].trim() to sepMatch.groupValues[2].trim()
        } else {
            "" to cleaned
        }
    }

    fun extractRelatedTopics(title: String, bodyText: String, entities: List<String>, max: Int = 6): List<String> {
        val out = LinkedHashMap<String, String>()
        entities.forEach { raw ->
            val t = raw.trim().replace(Regex("""\s+"""), " ")
            if (t.length in 3..32 && t.lowercase(Locale.ROOT) !in TOPIC_STOP_WORDS) {
                out.putIfAbsent(t.lowercase(Locale.ROOT), t)
            }
        }
        // Extract capitalized proper-noun phrases (1–3 words) from clean title & opening body
        val sample = "${cleanHeadline(title)}. ${bodyText.take(600)}"
        Regex("""\b([A-Z][a-zA-Z0-9]+(?:\s+[A-Z][a-zA-Z0-9]+){0,2})\b""").findAll(sample).forEach { m ->
            val phrase = m.groupValues[1].trim()
            val low = phrase.lowercase(Locale.ROOT)
            if (phrase.length in 4..28 && low !in TOPIC_STOP_WORDS && out.size < max * 2) {
                val words = low.split(' ')
                if (words.none { it in TOPIC_STOP_WORDS }) {
                    out.putIfAbsent(low, phrase)
                }
            }
        }
        return out.values.take(max)
    }

    fun extractMediaSearchHint(title: String): String {
        val cleaned = cleanHeadline(title)
            .replace(Regex("""\b(?:official|teaser|trailer|review|ending\s+explained|full\s+movie|watch\s+online|season\s+\d+|episode\s+\d+|imdb|rotten\s+tomatoes|netflix|prime\s+video|box\s+office)\b""", RegexOption.IGNORE_CASE), " ")
            .replace(Regex("""[\(\)\[\]\|:\-–—]+"""), " ")
            .replace(Regex("""\s+"""), " ")
            .trim()
        return cleaned.split(' ').take(5).joinToString(" ").trim()
    }

    fun analyze(
        host: String,
        url: String,
        title: String,
        bodyText: String,
        entities: List<String> = emptyList()
    ): PageLensProfile {
        val kind = detectPageKind(host, url, title, bodyText)
        val timestamps = if (kind == PageKind.YOUTUBE_VIDEO) extractTimestamps(bodyText) else emptyList()
        val cited = if (kind == PageKind.X_POST || kind == PageKind.SOCIAL_MEDIA) {
            extractCitedSources("$title\n$bodyText", host)
        } else emptyList()

        val isMusic = kind == PageKind.YOUTUBE_VIDEO && MUSIC_TITLE_HINT.containsMatchIn("$title ${bodyText.take(260)}")
        val (artist, song) = if (isMusic) parseArtistAndSong(title) else "" to ""

        val isMovie = kind == PageKind.MOVIE_OR_SHOW ||
            (kind == PageKind.YOUTUBE_VIDEO && MOVIE_TEXT_HINT.containsMatchIn(title))
        val mediaHint = if (isMovie) extractMediaSearchHint(title) else ""

        val topics = extractRelatedTopics(title, bodyText, entities)
        return PageLensProfile(
            kind = kind,
            timestamps = timestamps,
            citedSources = cited,
            isLikelyMusicVideo = isMusic,
            musicSongHint = song,
            musicArtistHint = artist,
            isMovieOrShow = isMovie,
            mediaSearchHint = mediaHint,
            relatedTopics = topics
        )
    }
}

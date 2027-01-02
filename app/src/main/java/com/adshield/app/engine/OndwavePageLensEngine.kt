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
        val relatedTopics: List<String>,
        val comparisonSides: Pair<String, String>? = null
    )

    private val SOCIAL_HOSTS = setOf(
        "instagram.com", "threads.net", "threads.com", "reddit.com",
        "tiktok.com", "facebook.com", "fb.com", "bsky.app", "linkedin.com"
    )

    private val MOVIE_HOSTS = setOf(
        "imdb.com", "rottentomatoes.com", "letterboxd.com", "themoviedb.org",
        "metacritic.com", "justwatch.com", "boxofficemojo.com"
    )

    private val MUSIC_TITLE_HINT = Regex(
        """\b(?:official\s+(?:music\s+)?video|official\s+audio|lyric(?:s)?\s+video|music\s+video|full\s+song|ft\.|feat\.|vevo|visualizer|live\s+session|acoustic\s+version|provided\s+to\s+youtube|listen\s+on\s+spotify|apple\s+music)\b""",
        RegexOption.IGNORE_CASE
    )

    private val MOVIE_TEXT_HINT = Regex(
        """\b(?:official\s+trailer|teaser\s+trailer|box[\s-]office|directed\s+by|starring|rotten\s+tomatoes|imdb(?:\s+rating)?|metacritic|tmdb|season\s+\d+|episode\s+\d+|s\d{1,2}\s*e\d{1,2}|release\s+date|in\s+theaters|in\s+cinemas|now\s+streaming|web\s+series|tv\s+series|mini[\s-]series|netflix\s+series|feature\s+film|theatrical\s+runtime|director'?s\s+cut|academy\s+awards?|screenplay|movie\s+scene(?:s)?|film\s+scene(?:s)?|movie\s+clip(?:s)?|climax\s+scene|comedy\s+scene|action\s+scene|fight\s+scene|ending\s+explained|full\s+movie|\(film\)|\(movie\)|\(\d{4}\s+film\)|(?:19|20)\d{2}\s+(?:epic|drama|thriller|sci-fi|action|horror|biopic)\b)\b""",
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
        "over", "under", "amid", "through", "enough", "without", "believe", "know", "full",
        "playback", "position", "seek", "slider", "elapsed", "duration", "subscribe",
        "subscribed", "transcript", "description", "captions", "caption", "settings",
        "fullscreen", "autoplay", "comments", "comment", "share", "save", "download",
        "mute", "unmute", "quality", "speed", "chapter", "chapters", "skip", "pause",
        "play", "loading", "player", "volume", "screen", "next", "prev", "previous",
        "menu", "home", "search", "sign", "login", "account", "channel", "playlist",
        "remix", "shorts", "clips", "clip", "like", "likes", "dislike", "views", "view",
        "details", "conversation", "relevant", "quotes", "quote", "replies", "reply",
        "repost", "reposts", "retweets", "retweet", "bookmark", "bookmarks", "alt",
        "members", "member", "notes", "follow", "following", "followers", "promoted",
        "facebook", "instagram", "insta", "tiktok", "snapchat", "spotify", "soundcloud",
        "itunes", "apple", "discord", "patreon", "merch", "pinterest", "threads", "twitch",
        "linkedin", "whatsapp", "telegram", "subscribe",
        "need", "want", "episode", "season", "scene", "scenes", "don", "dont", "cant", "wont",
        "didn", "didnt", "isn", "isnt", "why", "how", "who", "what", "does", "did", "make", "love",
        "part", "show", "series", "movie", "film", "trailer", "clip", "back", "best", "good",
        "great", "first", "last", "time", "year", "years", "day", "days", "new", "big", "old",
        "real", "fake", "viral", "exclusive", "rumor", "rumour", "rumors", "rumours", "confirmed",
        "sources", "source", "injury", "injuries", "chances", "chance", "story", "stories",
        "action", "issue", "issues", "months", "month", "weeks", "week", "hours", "hour",
        "exit", "deal", "move", "transfer", "transfers", "contract", "several", "following",
        "january", "february", "march", "april", "june", "july", "august", "september",
        "october", "november", "december", "spring", "summer", "autumn", "winter",
        "fair", "free", "basic", "use", "material", "educational", "commentary",
        "copyright", "disclaimer", "purpose", "purposes", "resolution", "start",
        "became", "began", "made", "took", "gave", "went", "came", "kept", "held",
        "brought", "built", "shown", "led", "fell", "grew", "rose", "lost", "paid",
        "sent", "spent", "told", "sold", "called", "tried", "asked", "used"
    )

    private val NOISE_UI_PHRASES = Regex(
        """^(?:playback\s+position|seek\s+slider|elapsed\s+time|watch\s+later|up\s+next|show\s+more|show\s+less|skip\s+to(?:\s+main)?|auto\s*-?\s*play|sign\s+in|log\s+in|open\s+app|turn\s+on\s+captions|hide\s+chat|live\s+chat|top\s+comments|add\s+a\s+comment)$""",
        RegexOption.IGNORE_CASE
    )

    private val TIMESTAMP_NOISE_REGEX = Regex(
        """^(?:description|transcript|subscribe|playback(?:\s+position)?|skip\s+to.*|mute|unmute|settings|captions?|full\s*screen|auto\s*-?\s*play|elapsed(?:\s+time)?|seek(?:\s+slider)?|comments?|share|save|download|more|less|chapters?|intro|outro|video\s+player|loading.*|audio|quality|speed|volume|up\s+next|watch\s+later)$""",
        RegexOption.IGNORE_CASE
    )

    private val COMPARISON_TITLE_REGEX = Regex(
        """^(.{2,38}?)\s+(?:vs\.?|versus)\s+(.{2,38}?)(?:\s*[:|\-–—(].*)?$""",
        RegexOption.IGNORE_CASE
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
            FokkSearchAggregator.isReputableDomain(h) ||
                Regex("""/(?:news|article|story|stories|world|politics|business|sports?|tech|science|culture|film|entertainment)/\S""").containsMatchIn(lowUrl) -> PageKind.NEWS_ARTICLE
            MOVIE_TEXT_HINT.containsMatchIn("$title ${bodyText.take(600)}") -> PageKind.MOVIE_OR_SHOW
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
            if (sec >= 0 && label.length >= 3 && !isNoiseTimestampLabel(label) && !found.containsKey(sec)) {
                found[sec] = VideoTimestamp(tLbl, sec, label)
            }
        }
        if (found.size < 2) {
            INLINE_TIMESTAMP_REGEX.findAll(text).forEach { m ->
                val tLbl = m.groupValues[1]
                val sec = parseTimeToSeconds(tLbl)
                val label = m.groupValues[2].trim().trimEnd('-', '–', ':', '|', '.', ' ')
                if (sec >= 0 && label.length >= 3 && !isNoiseTimestampLabel(label) && !found.containsKey(sec) && found.size < max) {
                    found[sec] = VideoTimestamp(tLbl, sec, label)
                }
            }
        }
        return found.values.sortedBy { it.seconds }.take(max)
    }

    private fun isNoiseTimestampLabel(label: String): Boolean {
        val cleaned = label.replace(Regex("""\s+"""), " ").trim()
        if (cleaned.length < 3) return true
        if (TIMESTAMP_NOISE_REGEX.matches(cleaned)) return true
        if (NOISE_UI_PHRASES.matches(cleaned)) return true
        val low = cleaned.lowercase(Locale.ROOT)
        if (low.startsWith("playback ") || low.startsWith("seek ") || low.startsWith("elapsed ")) return true
        return false
    }

    fun detectComparison(rawTitle: String): Pair<String, String>? {
        val cleaned = cleanHeadline(rawTitle)
            .replace(Regex("""\b(?:review|comparison|compared|which\s+is\s+better|difference\s+between|full\s+specs|specs|head\s+to\s+head)\b""", RegexOption.IGNORE_CASE), "")
            .replace(Regex("""\s+"""), " ")
            .trim()
        val m = COMPARISON_TITLE_REGEX.find(cleaned) ?: return null
        val left = m.groupValues[1].trim().trimEnd('-', ':', '|', ',')
        val right = m.groupValues[2].trim().trimEnd('-', ':', '|', ',', '?')
        if (left.length < 2 || right.length < 2) return null
        if (left.equals(right, ignoreCase = true)) return null
        if (left.split(' ').size > 5 || right.split(' ').size > 5) return null
        return left to right
    }

    private val SOCIAL_REPLY_CUT_REGEX = Regex(
        """(?:##\s*(?:conversation|comments|replies)|\n\s*(?:conversation|top comments|replies)\s*\n|\bview\s+quotes\b|\bshow\s+(?:more\s+)?replies\b|\brelevant\s*\n|\b\d{1,2}:\d{2}\s*(?:AM|PM)\s*[·•]\s*[A-Za-z]{3}\s+\d{1,2},\s*\d{4}\b|\b\d+(?:\.\d+)?[KMB]?\s+Views\b)""",
        RegexOption.IGNORE_CASE
    )

    /** Cuts off social-media comment/reply sections (and everything after X's timestamp/view-count footer). */
    fun stripSocialReplies(text: String): String {
        val m = SOCIAL_REPLY_CUT_REGEX.find(text)
        return if (m != null && m.range.first > 0) text.substring(0, m.range.first) else text
    }

    fun extractCitedSources(text: String, host: String, pageUrl: String = ""): List<CitedSourceHint> {
        val out = LinkedHashMap<String, CitedSourceHint>()
        val ownHost = normalizeHost(host)
        val isSocial = ownHost == "x.com" || ownHost == "twitter.com" || SOCIAL_HOSTS.any { ownHost == it || ownHost.endsWith(".$it") }
        val postOnlyText = if (isSocial) stripSocialReplies(text) else text

        // If on X/Twitter, optionally list the post author handle first when URL identifies it
        if (ownHost == "x.com" || ownHost == "twitter.com") {
            val postAuthorHandle = Regex("""^https?://(?:www\.|mobile\.)?(?:x|twitter)\.com/([A-Za-z0-9_]{2,20})(?:/status/|$|\?)""", RegexOption.IGNORE_CASE)
                .find(pageUrl)?.groupValues?.getOrNull(1).orEmpty()
            if (postAuthorHandle.isNotBlank() && postAuthorHandle.lowercase(Locale.ROOT) !in setOf("home", "explore", "search", "i", "intent")) {
                val ah = "@$postAuthorHandle"
                out[ah.lowercase(Locale.ROOT)] = CitedSourceHint(ah, "https://x.com/$postAuthorHandle")
            }
        }

        // Handles cited strictly inside the post body (never comment-section replies)
        Regex("""\[?\s*@([A-Za-z0-9_]{3,30})\s*\]?""").findAll(postOnlyText).forEach { m ->
            val handle = "@${m.groupValues[1]}"
            val key = handle.lowercase(Locale.ROOT)
            if (!out.containsKey(key)) {
                out[key] = CitedSourceHint(handle, "https://x.com/${m.groupValues[1]}")
            }
        }

        // Explicit URLs inside text/caption
        Regex("""https?://[^\s)\]"'<>]+""").findAll(postOnlyText).forEach { m ->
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
            """\b(?:via|source|citing|reported\s+by|per)\s*:?\s+((?:The\s+)?[\p{Lu}][\p{L}\p{N}&]{2,}(?:\s+[\p{Lu}][\p{L}\p{N}&]{2,})?)\b"""
        ).findAll(postOnlyText).forEach { m ->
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

    fun extractRelatedTopics(title: String, bodyText: String, entities: List<String>, max: Int = 6, pageUrl: String = ""): List<String> {
        val replyCutMatch = Regex(
            """(?:##\s*(?:conversation|comments|replies)|\n\s*(?:conversation|top comments|replies)\s*\n|\bview\s+quotes\b|\brelevant\s*\n)""",
            RegexOption.IGNORE_CASE
        ).find(bodyText)
        val mainBodyFull = if (replyCutMatch != null) bodyText.substring(0, replyCutMatch.range.first) else bodyText
        val replyTailLow = if (replyCutMatch != null) bodyText.substring(replyCutMatch.range.first).lowercase(Locale.ROOT) else ""
        val mainLow = "${cleanHeadline(title)} $mainBodyFull".lowercase(Locale.ROOT)
        val mainBodyOnly = mainBodyFull.take(600)
        val mainBodyLow = mainBodyFull.lowercase(Locale.ROOT)

        val selfHandle = Regex("""^https?://(?:www\.|mobile\.)?(?:x|twitter)\.com/([A-Za-z0-9_]{2,20})(?:/|$|\?)""", RegexOption.IGNORE_CASE)
            .find(pageUrl)?.groupValues?.getOrNull(1)?.lowercase(Locale.ROOT).orEmpty()
        val selfDisplayPrefix = Regex("""^([^:(@]{2,36}?)\s*(?:\(@[A-Za-z0-9_.-]+\))?\s+on\s+(?:X|Twitter|Threads|Reddit|Instagram|Facebook)(?:\s*:|\s*$)""", RegexOption.IGNORE_CASE)
            .find(title)?.groupValues?.getOrNull(1)?.trim()?.lowercase(Locale.ROOT).orEmpty()
        val selfSkip = setOf(selfHandle, selfDisplayPrefix).filter { it.length >= 2 }.toSet()
        fun isSelfAuthorChrome(candidateLow: String): Boolean {
            val clean = candidateLow.removePrefix("@").trim()
            val matchesSelf = selfSkip.any { s -> clean == s || (s.length >= 4 && clean.contains(s)) || (clean.length >= 4 && s.contains(clean)) }
            if (!matchesSelf) return false
            // Keep when the account itself is the actual subject mentioned inside the post body (e.g. NASA posting about NASA),
            // strip when it is only poster chrome / aggregator header (e.g. MatchdayHQ posting about Arsenal).
            return !Regex("""\b${Regex.escape(clean)}\b""").containsMatchIn(mainBodyLow)
        }

        val out = LinkedHashMap<String, String>()
        entities.forEach { raw ->
            val t = raw.trim().replace(Regex("""\s+"""), " ")
            val low = t.lowercase(Locale.ROOT)
            val words = low.split(' ')
            val onlyInReplies = replyTailLow.isNotBlank() && replyTailLow.contains(low) && !mainLow.contains(low)
            if (!onlyInReplies && !isSelfAuthorChrome(low) && t.length in 3..32 && low !in TOPIC_STOP_WORDS &&
                !NOISE_UI_PHRASES.matches(t) && words.none { it in TOPIC_STOP_WORDS }
            ) {
                out.putIfAbsent(low, t)
            }
        }
        // Extract capitalized proper-noun phrases (1–3 words, Unicode-safe for names like Kenan Yıldız, Roberto Martínez, hyphenated compounds)
        val standaloneSkip = setOf(
            "english", "french", "spanish", "german", "italian", "brazilian", "portuguese",
            "dutch", "indian", "american", "british", "australian", "canadian", "japanese",
            "korean", "chinese", "russian", "african", "european", "asian", "scottish", "welsh", "irish",
            "major", "huge", "massive", "urgent", "latest", "summer", "winter", "spring", "autumn"
        )
        val sample = "${cleanHeadline(title)}. $mainBodyOnly"
        val compoundHalves = Regex("""\b([\p{L}\p{N}]+)-([\p{L}\p{N}]+)\b""")
            .findAll(sample)
            .flatMap { listOf(it.groupValues[1].lowercase(Locale.ROOT), it.groupValues[2].lowercase(Locale.ROOT)) }
            .filter { it.length >= 2 }
            .toSet()
        Regex("""\b([\p{Lu}][\p{L}\p{N}]+(?:-[\p{L}\p{N}]+)*(?:[ \t]+[\p{Lu}][\p{L}\p{N}]+(?:-[\p{L}\p{N}]+)*){0,2})\b""").findAll(sample).forEach { m ->
            // Strip shouted ALL-CAPS words >= 4 chars (e.g. "MAJOR", "BREAKING", "CONSIDERING") while preserving short acronyms (AI, US, UK, F1, NBA).
            val cleanWords = m.groupValues[1]
                .replace(Regex("""\s+"""), " ")
                .trim()
                .split(' ')
                .filterNot { w -> w.length >= 4 && w == w.uppercase(Locale.ROOT) && !w.contains('-') }
            val phrase = cleanWords.joinToString(" ").trim()
            val low = phrase.lowercase(Locale.ROOT)
            val isSeveredCompoundHalf = !phrase.contains('-') && !phrase.contains(' ') && low in compoundHalves
            val isStandaloneNoise = !phrase.contains(' ') && low in standaloneSkip
            if (phrase.length in 4..32 && !isSeveredCompoundHalf && !isStandaloneNoise && !isSelfAuthorChrome(low) && low !in TOPIC_STOP_WORDS && !NOISE_UI_PHRASES.matches(phrase) && out.size < max * 2) {
                val words = low.split(' ')
                if (words.none { it in TOPIC_STOP_WORDS }) {
                    out.putIfAbsent(low, phrase)
                }
            }
        }
        val titleFragmentVerbs = Regex(
            """\b(?:finds|gets|says|makes|goes|gives|takes|tells|shows|reveals|watches|meets|kills|dies|wins|loses|reacts|explains|breaks|learns|learnt|knows)\b$""",
            RegexOption.IGNORE_CASE
        )
        // Drop verb-fragment title snippets (e.g. "Walt Finds") and single words already contained in a fuller phrase (e.g. "White" when "Walter White" exists).
        val cleanCandidates = out.values.filterNot { phrase ->
            val words = phrase.split(' ')
            words.size in 1..2 && titleFragmentVerbs.containsMatchIn(phrase)
        }
        val multiWordLows = cleanCandidates
            .filter { it.contains(' ') }
            .map { it.lowercase(Locale.ROOT) }
        val deduped = cleanCandidates.filter { cand ->
            val low = cand.lowercase(Locale.ROOT)
            if (cand.contains(' ')) true
            else multiWordLows.none { mw -> Regex("""\b${Regex.escape(low)}\b""").containsMatchIn(mw) }
        }
        return deduped.ifEmpty { cleanCandidates }.take(max)
    }

    fun extractMediaSearchHint(title: String): String {
        val rawClean = cleanHeadline(title)
        val segments = rawClean.split(Regex("""\s*(?:\||::|\s+—\s+|\s+–\s+)\s*"""))
            .map { it.trim() }
            .filter { it.length >= 2 }
        val cueRx = Regex(
            """\b(?:season\s+\d+|episode\s+\d+|s\d{1,2}\s*e\d{1,2}|official\s+trailer|teaser|movie\s+scenes?|film\s+scenes?|movie\s+clips?|full\s+movie|film|movie|series|netflix|hbo|amc|prime\s+video|imdb|rotten\s+tomatoes)\b""",
            RegexOption.IGNORE_CASE
        )
        val noiseOnlyRx = Regex(
            """^(?:official\s+trailer|teaser\s+trailer|trailer|teaser|full\s+movie|movie\s+clips?|clip|clips|hd|4k|scene|scenes|ending\s+explained|review)$""",
            RegexOption.IGNORE_CASE
        )
        val sceneVerbRx = Regex("""\b(?:finds?|meets?|kills?|tells?|asks?|gets?|goes?|reacts?|confronts?|escapes?|watches?|destroys?|explains?)\b""", RegexOption.IGNORE_CASE)
        fun stripParens(s: String) = s.replace(Regex("""\([^)]*\)|\[[^\]]*\]"""), " ").replace(Regex("""\s+"""), " ").trim()
        val genericSingleSegRx = Regex(
            """^(?:over|under|out|back|down|up|home|stay|open|end|run|one|two|part|full|new|lost|dead|gone|life|love|time|clip|clips|scene|scenes|intro|outro|edit|remix|live|best|top|more|watch|next|final|last|first|true|real|dark|cold|hot)$""",
            RegexOption.IGNORE_CASE
        )
        val chosenSeg = if (segments.size >= 2) {
            val withCue = segments.filter { cueRx.containsMatchIn(it) && !noiseOnlyRx.matches(it) }
            val nonScene = segments.filter { seg ->
                val bare = stripParens(seg)
                bare.length in 2..40 &&
                    !noiseOnlyRx.matches(bare) &&
                    !genericSingleSegRx.matches(bare) &&
                    !bare.endsWith("?") &&
                    !sceneVerbRx.containsMatchIn(bare)
            }
            val multiWordFranchise = nonScene.filter { stripParens(it).contains(' ') && stripParens(it).split(' ').size in 2..4 }
            when {
                withCue.isNotEmpty() -> withCue.minByOrNull { seg ->
                    val stripped = stripParens(seg).replace(cueRx, " ").replace(Regex("""\s+"""), " ").trim()
                    if (stripped.length >= 2) stripped.length else 999
                } ?: segments.first()
                // Prefer the trailing franchise segment (e.g. "Stay Out Of My Territory | Over | Breaking Bad" -> "Breaking Bad")
                multiWordFranchise.isNotEmpty() -> multiWordFranchise.last()
                nonScene.isNotEmpty() -> nonScene.last()
                else -> segments.firstOrNull { !noiseOnlyRx.matches(it) && !it.endsWith("?") } ?: segments.first()
            }
        } else rawClean

        val cleaned = stripParens(chosenSeg)
            .replace(Regex("""\b(?:official|teaser|trailer|review|ending\s+explained|full\s+movie|watch\s+online|season\s+\d+|episode\s+\d+|s\d{1,2}\s*e\d{1,2}|imdb|rotten\s+tomatoes|wikipedia|netflix|prime\s+video|box[\s-]office|movie\s+scenes?|film\s+scenes?|movie\s+clips?|clips?|scenes?|film|movie|series|cast|plot)\b""", RegexOption.IGNORE_CASE), " ")
            .replace(Regex("""\b(?:19|20)\d{2}\b"""), " ")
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
            extractCitedSources("$title\n$bodyText", host, pageUrl = url)
        } else emptyList()

        // Detect explicit music signals from the title FIRST so unrelated body text (or stale SPA snippets)
        // never hijack a music video into "Related films & shows".
        val explicitMusicTitle = Regex(
            """\b(?:official\s+(?:music\s+)?video|official\s+audio|lyric(?:s)?\s+video|music\s+video|full\s+song|ft\.|feat\.|vevo|visualizer|acoustic\s+version)\b""",
            RegexOption.IGNORE_CASE
        ).containsMatchIn(title)
        val explicitMovieTitle = Regex(
            """\b(?:official\s+trailer|teaser\s+trailer|trailer|teaser|full\s+movie|movie\s+clips?|film\s+clips?|scenes?|season\s+\d+|episode\s+\d+|s\d{1,2}\s*e\d{1,2}|ost\b|soundtrack\b|box[\s-]office)\b""",
            RegexOption.IGNORE_CASE
        ).containsMatchIn(title)
        val titleHasMusicCue = MUSIC_TITLE_HINT.containsMatchIn(title)
        val hasArtistSongSep = kind == PageKind.YOUTUBE_VIDEO &&
            !explicitMovieTitle &&
            Regex("""^.{2,40}\s+[-–—]\s+.{2,50}$""").containsMatchIn(cleanHeadline(title))
        val bodyMusicCue = Regex("""\b(?:provided\s+to\s+youtube|listen\s+on\s+spotify|apple\s+music|record\s+label|official\s+audio|music\s+video)\b""", RegexOption.IGNORE_CASE)
            .containsMatchIn(bodyText.take(400))

        val isMovie = when {
            kind == PageKind.MOVIE_OR_SHOW -> true
            explicitMusicTitle || (titleHasMusicCue && !explicitMovieTitle) -> false
            kind == PageKind.YOUTUBE_VIDEO -> explicitMovieTitle || MOVIE_TEXT_HINT.containsMatchIn(title) ||
                (!hasArtistSongSep && !bodyMusicCue && MOVIE_TEXT_HINT.containsMatchIn(bodyText.take(280)))
            else -> false
        }
        val mediaHint = if (isMovie) extractMediaSearchHint(title) else ""

        val isMusic = kind == PageKind.YOUTUBE_VIDEO &&
            (explicitMusicTitle || titleHasMusicCue || (!isMovie && (MUSIC_TITLE_HINT.containsMatchIn(bodyText.take(360)) || (hasArtistSongSep && bodyMusicCue))))
        val (artist, song) = if (isMusic) parseArtistAndSong(title) else "" to ""

        val topics = extractRelatedTopics(title, bodyText, entities, pageUrl = url)
        val comparison = detectComparison(title)
        return PageLensProfile(
            kind = kind,
            timestamps = timestamps,
            citedSources = cited,
            isLikelyMusicVideo = isMusic,
            musicSongHint = song,
            musicArtistHint = artist,
            isMovieOrShow = isMovie,
            mediaSearchHint = mediaHint,
            relatedTopics = topics,
            comparisonSides = comparison
        )
    }
}

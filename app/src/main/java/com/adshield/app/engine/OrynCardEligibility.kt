package com.adshield.app.engine

import java.util.Locale

data class OrynCardDecision(
    val isBreakingOrNewsQuery: Boolean,
    val isVerificationOrFactCheckQ: Boolean,
    val isSingleWorkReviewQ: Boolean,
    val isTravelOrItineraryPrompt: Boolean,
    val answerHasMediaClues: Boolean,
    val isSongListQuery: Boolean,
    val isMovieContextFromText: Boolean,
    val isMovieListQuery: Boolean,
    val isBookListQuery: Boolean,
    val isPodcastListQuery: Boolean,
    val isAppListQuery: Boolean,
    val isVisualPlaceOrProductList: Boolean,
    val isGeneralListQuery: Boolean,
    val isMixedGamesAndMedia: Boolean,
    val isSeriesHintQuery: Boolean,
    val isPhysicalPartsQ: Boolean,
    val isPageOrVideoTakeawayQ: Boolean,
    val hasExplicitMediaWordInQ: Boolean,
    val hasExplicitShowcaseNoun: Boolean,
    val questionMentionsTitleCasedName: Boolean,
    val showcaseEligible: Boolean,
    val answerLooksLikeTracklist: Boolean,
    val answerIsClarification: Boolean
) {
    /**
     * Single authoritative rule governing whether the hero visual gallery (`imgStripScroll`)
     * should hide once `mediaRowsContainer` mounts.
     * NEVER hides verified story photos for news, social, web, video, or general queries.
     */
    fun shouldHideCollage(modalKind: String, rowsWithImagesCount: Int, isComparisonCards: Boolean = false): Boolean {
        if (isComparisonCards) return true
        return modalKind in setOf("movie", "music") && rowsWithImagesCount >= 2
    }

    fun stageTitleFor(count: Int, isRankingOrTopQuery: Boolean): String {
        return when {
            isSongListQuery -> "Listen Next · $count"
            isMixedGamesAndMedia -> "Top Picks · $count"
            isMovieListQuery -> "Watch & Stream · $count"
            isRankingOrTopQuery -> "Top Picks · $count"
            else -> "Explore Further · $count"
        }
    }
}

data class OrynMediaDedupEntry(
    val title: String,
    val yearTag: String = "",
    val artUrl: String = "",
    val hasImage: Boolean = false,
    val metaRichness: Int = 0
)

/**
 * Pure Kotlin card/showcase/visual-strip eligibility evaluator for Oryn AI.
 * Zero Android dependencies so CI JUnit tests verify every edge case directly.
 */
object OrynCardEligibility {

    private fun normalizeDedupTitle(raw: String): String = raw
        .replace(Regex("""\s*\([^)]*\)"""), "")
        .lowercase(Locale.ROOT)
        .replace(Regex("""[^\p{L}\p{N}]+"""), " ")
        .replace(Regex("""\s+"""), " ")
        .trim()

    /**
     * Returns kept original indices (preserving order) after removing exact duplicates,
     * duplicate-poster entries (e.g. "Spider-Man" + "Spider-Man: Brand New Day" sharing art),
     * and shorter un-pictured stub prefixes when a richer subtitle-qualified entry exists.
     * Distinct franchise works with different years and different posters (e.g. "Dune (2021)"
     * vs "Dune: Part Two (2024)") are both preserved.
     */
    fun dedupeMediaEntries(entries: List<OrynMediaDedupEntry>): List<Int> {
        if (entries.size <= 1) return entries.indices.toList()
        data class Indexed(val idx: Int, val e: OrynMediaDedupEntry, val normTitle: String, val normArt: String)
        val items = entries.mapIndexed { idx, e ->
            Indexed(idx, e, normalizeDedupTitle(e.title), e.artUrl.trim().lowercase(Locale.ROOT))
        }
        fun richnessScore(x: Indexed): Int =
            (if (x.e.hasImage) 1000 else 0) +
                (if (x.e.yearTag.isNotBlank()) 100 else 0) +
                (x.e.metaRichness * 10) +
                x.normTitle.length

        val dropped = BooleanArray(items.size)
        for (i in items.indices) {
            if (dropped[i]) continue
            val a = items[i]
            for (j in i + 1 until items.size) {
                if (dropped[j]) continue
                val b = items[j]
                val sameArt = a.normArt.isNotBlank() && a.normArt == b.normArt
                val sameTitle = a.normTitle.isNotBlank() && a.normTitle == b.normTitle
                val yearA = a.e.yearTag.trim()
                val yearB = b.e.yearTag.trim()
                val compatibleYear = yearA == yearB || yearA.isBlank() || yearB.isBlank()
                val isExactDup = sameTitle && compatibleYear
                val aPrefixOfB = a.normTitle.length >= 3 && b.normTitle.startsWith("${a.normTitle} ")
                val bPrefixOfA = b.normTitle.length >= 3 && a.normTitle.startsWith("${b.normTitle} ")
                val prefixDup = (aPrefixOfB && (sameArt || (yearA.isNotBlank() && yearA == yearB) || (yearA.isBlank() && !a.e.hasImage))) ||
                    (bPrefixOfA && (sameArt || (yearB.isNotBlank() && yearA == yearB) || (yearB.isBlank() && !b.e.hasImage)))
                if (isExactDup || sameArt || prefixDup) {
                    val dropI = when {
                        aPrefixOfB && (sameArt || (yearA.isNotBlank() && yearA == yearB) || (yearA.isBlank() && !a.e.hasImage)) -> true
                        bPrefixOfA && (sameArt || (yearB.isNotBlank() && yearA == yearB) || (yearB.isBlank() && !b.e.hasImage)) -> false
                        else -> richnessScore(b) > richnessScore(a)
                    }
                    if (dropI) {
                        dropped[i] = true
                        break
                    } else {
                        dropped[j] = true
                    }
                }
            }
        }
        return items.filterNot { dropped[it.idx] }.map { it.idx }
    }

    /**
     * Prevents lonely grey monogram cards (e.g. single "AA" box when the second compared
     * device failed lookup) from rendering below a comparison verdict.
     */
    fun shouldHideIncompleteComparison(isComparisonDisplay: Boolean, count: Int, hasAnyImage: Boolean): Boolean {
        return isComparisonDisplay && (count < 2 || !hasAnyImage)
    }

    private val MEDIA_CLUES_RX = Regex(
        """\b(?:directed\s+by|starring|screenplay|box\s+office|theatrical|runtime|episodes?|tv\s+season|season\s+\d+|new\s+season|final\s+season|spin-?off|imdb|rotten\s+tomatoes|animated\s+feature|live-?action|filmography|blockbuster|imax|trilogy|film\s+saga|movie\s+series|adaptation|filming|published\s+in\s+(?:19|20)\d{2}\s+by|novel\s+by)\b"""
    )

    private val TRACKLIST_RX = Regex(
        """(?im)^(?:#{1,4}\s*.*?(?:tracklist|soundtrack|discography|songs?)|.*?\b(?:full\s+tracklist|full\s+soundtrack|songs?\s+list|discography)\b)"""
    )

    private val SHOWCASE_NOUN_RX = Regex(
        """\b(movies?|films?|tv\s+series|web\s+series|watchlist|sitcom|anime|k-?drama|kdrama|franchise|trilogy|saga|parts?|installments?|sequels?|prequels?|blockbuster|adaptation|songs?|tracks?|hits?|singles?|albums?|playlists?|discography|soundtrack|tracklist|singers?|vocalists?|podcasts?|books?|novels?|authors?|apps?|games?|video\s+games?|software|places?|cities|countries|landmarks?|destinations?|stadiums?|museums?|phones?|laptops?|cars?|cameras?|watches?)\b"""
    )

    private val REDUNDANT_WIKI_BYLINE_RX = Regex(
        """(?i)^\s*(?:(?:19|20)\d{2}\s+)?(?:[\p{L}\-]+\s+){0,3}(?:film|movie|documentary(?:\s+film)?|animated\s+film|series|tv\s+series|show|miniseries|novel|book|video\s+game|game|song|album)\s+(?:by|directed\s+by|written\s+by|created\s+by|from)\s+.{2,80}$"""
    )

    fun isRedundantWikiBylinePremise(premise: String): Boolean {
        return premise.length <= 95 && REDUNDANT_WIKI_BYLINE_RX.matches(premise.trim().trimEnd('.'))
    }

    fun decide(
        query: String,
        cleanAnswerText: String,
        prevUserQuery: String = "",
        pageTitle: String = "",
        isComparisonDisplay: Boolean = false,
        isOpenEndedMusicTurn: Boolean = false,
        isSocialAttach: Boolean = false
    ): OrynCardDecision {
        val route = OrynQueryRouter.route(query, isSocialAttach = isSocialAttach)
        val qMetaLower = query.lowercase(Locale.ROOT)
        val ansMetaLower = cleanAnswerText.lowercase(Locale.ROOT)
        val prevQMetaLower = prevUserQuery.lowercase(Locale.ROOT)

        val isBreakingOrNews = route.isBreakingOrNewsQuery
        val isVerification = route.isVerificationOrFactCheck
        val isSingleWorkReview = route.isSingleWorkReview
        val isTravel = route.isTravelItinerary
        val hasExplicitMediaWord = route.hasExplicitMediaWord

        val answerLooksLikeTracklist = TRACKLIST_RX.containsMatchIn(cleanAnswerText)
        val answerHasMediaClues = !isBreakingOrNews && !isVerification && !isSingleWorkReview &&
            MEDIA_CLUES_RX.containsMatchIn(ansMetaLower)

        val isPageOrVideoTakeawayQ = Regex("""\b(this\s+video|this\s+song|this\s+page|summarize|summary|key\s+takeaways?|takeaways?)\b""").containsMatchIn(qMetaLower) &&
            !Regex("""\b(best|top|other|more|similar|recommend(?:ed|ations?)?|watchlist|compare|vs\.?|versus|list\s+of|movies\s+like|shows\s+like|songs\s+like)\b""").containsMatchIn(qMetaLower)
        val isPhysicalPartsQ = !hasExplicitMediaWord && !answerHasMediaClues &&
            Regex("""\b(car|bike|motorcycle|engine|auto|automotive|spare|replacement|repair|laptop|pc|gpu|cpu|printer|tractor|machine|bicycle)\b""").containsMatchIn(qMetaLower)

        val isSongListQuery = !isBreakingOrNews && !isVerification && !isComparisonDisplay && !isPageOrVideoTakeawayQ && (
            Regex("""\b(songs?|tracks?|hits?|singles?|albums?|playlist|music|soundtrack|tracklist|discography|lyrics?|singer|vocalist)\b""").containsMatchIn(qMetaLower) ||
                (answerLooksLikeTracklist && (Regex("""\b(songs?|tracks?|albums?|soundtrack|tracklist|music|singer)\b""").containsMatchIn("$prevQMetaLower $pageTitle") || cleanAnswerText.contains("Composer", ignoreCase = true) || cleanAnswerText.contains("Singer", ignoreCase = true) || cleanAnswerText.contains("Vocalist", ignoreCase = true)))
            )

        val isSeriesHintQuery = Regex("""\b(series|tv\s*shows?|web\s+series|tv\s+season|season\s+\d+|episodes?|anime|sitcom|k-?drama|kdrama)\b""").containsMatchIn("$qMetaLower $ansMetaLower")
        val isMovieContextFromText = !isBreakingOrNews && !isVerification &&
            Regex("""\b(?:film|movie|series|tv\s*show|tv\s+season|season\s+\d+|episodes|director|cast|imax|blockbuster|starring|box\s+office|theatrical|trailer|cinemat|imdb|rotten\s+tomatoes|streaming)\b""").containsMatchIn("$qMetaLower $ansMetaLower")

        val isMovieListQuery = !isBreakingOrNews && !isVerification && !isSingleWorkReview && !isComparisonDisplay && !isSongListQuery && !isPhysicalPartsQ && !isPageOrVideoTakeawayQ && (
            Regex("""\b(movies?|films?|series|shows?|web\s+series|watchlist|thrillers?|comedies|dramas?|rom-?coms?|romantic|horror|sci-?fi|action|banners?|posters?|franchise|trilogy|saga|sequels?|prequels?|installments?|watch\s+order|parts?|anime|animated|k-?drama|kdrama|sitcom|documentar(?:y|ies)|cinema|ott|netflix|prime\s+video|hotstar|director|filmography)\b""").containsMatchIn(qMetaLower) ||
                answerHasMediaClues
            )
        val isBookListQuery = !isVerification && !isComparisonDisplay && !isSongListQuery && !isMovieListQuery &&
            Regex("""\b(books?|novels?|reading\s+list|author|bibliography|published\s+in\s+(?:19|20)\d{2}\s+by)\b""").containsMatchIn("$qMetaLower ${ansMetaLower.take(650)}")
        val isPodcastListQuery = !isVerification && !isComparisonDisplay && !isSongListQuery && !isMovieListQuery && !isBookListQuery &&
            Regex("""\b(podcasts?)\b""").containsMatchIn(qMetaLower)
        val isAppListQuery = !isVerification && !isComparisonDisplay && !isSongListQuery && !isMovieListQuery && !isBookListQuery && !isPodcastListQuery &&
            Regex("""\b(apps?|games?|video\s+games?|software)\b""").containsMatchIn(qMetaLower)
        val isVisualPlaceOrProductList = !isVerification && !isComparisonDisplay && !isSongListQuery && !isMovieListQuery && !isBookListQuery && !isPodcastListQuery && !isAppListQuery &&
            Regex("""\b(places?|cities|countries|landmarks?|phones?|laptops?|cars?|watches?|cameras?|destinations?|stadiums?|museums?)\b""").containsMatchIn(qMetaLower)
        val isGeneralListQuery = !isVerification && !isComparisonDisplay && !isSongListQuery && !isMovieListQuery && !isBookListQuery && !isPodcastListQuery && !isAppListQuery && !isVisualPlaceOrProductList &&
            Regex("""\b(b\s?e?\s?st|top|famous|popular|greatest|legends?|players?|tools?|recommend(?:ed|ations?)?|recommendation)\b""").containsMatchIn(qMetaLower)

        val isMixedGamesAndMedia = isMovieListQuery &&
            Regex("""\b(?:games?|video\s+games?)\b""").containsMatchIn(qMetaLower) &&
            Regex("""\b(?:movies?|films?|series|shows?)\b""").containsMatchIn(qMetaLower)

        val answerIsClarification = ansMetaLower.take(420).contains("ambiguous") || ansMetaLower.contains("could you clarify") ||
            ansMetaLower.contains("which one do you mean") || ansMetaLower.contains("could you specify") ||
            ansMetaLower.contains("there are no verified")
        val hasExplicitShowcaseNoun = !isVerification && !isBreakingOrNews && (SHOWCASE_NOUN_RX.containsMatchIn(qMetaLower) || answerHasMediaClues)
        val questionMentionsTitleCasedName = query.replace(Regex("""[^\p{L}\p{N}'’\-\s]"""), " ")
            .split(Regex("""\s+""")).drop(1)
            .count { Regex("""^[A-Z][A-Za-z0-9'’\-]{2,}$""").matches(it) } >= 1
        val hasTitledLineInAnswer = Regex("""(?m)^\s*(?:[-*•]|\d+[.)])\s+(?:\*\*[^*\n]{2,80}\*\*|[^\n]{2,80}\(\d{4}(?:[–-](?:\d{4}|present))?\))""")
            .findAll(cleanAnswerText).count() >= 2

        val showcaseEligible = !isBreakingOrNews && !isVerification && !isSingleWorkReview && !isTravel && !answerIsClarification && !isPageOrVideoTakeawayQ && !isOpenEndedMusicTurn && (
            isComparisonDisplay ||
                hasExplicitShowcaseNoun ||
                isMovieListQuery ||
                isBookListQuery ||
                ((questionMentionsTitleCasedName || hasTitledLineInAnswer) && (isSongListQuery || isPodcastListQuery || isAppListQuery)) ||
                (hasTitledLineInAnswer && (isGeneralListQuery || isVisualPlaceOrProductList))
            )

        return OrynCardDecision(
            isBreakingOrNewsQuery = isBreakingOrNews,
            isVerificationOrFactCheckQ = isVerification,
            isSingleWorkReviewQ = isSingleWorkReview,
            isTravelOrItineraryPrompt = isTravel,
            answerHasMediaClues = answerHasMediaClues,
            isSongListQuery = isSongListQuery,
            isMovieContextFromText = isMovieContextFromText,
            isMovieListQuery = isMovieListQuery,
            isBookListQuery = isBookListQuery,
            isPodcastListQuery = isPodcastListQuery,
            isAppListQuery = isAppListQuery,
            isVisualPlaceOrProductList = isVisualPlaceOrProductList,
            isGeneralListQuery = isGeneralListQuery,
            isMixedGamesAndMedia = isMixedGamesAndMedia,
            isSeriesHintQuery = isSeriesHintQuery,
            isPhysicalPartsQ = isPhysicalPartsQ,
            isPageOrVideoTakeawayQ = isPageOrVideoTakeawayQ,
            hasExplicitMediaWordInQ = hasExplicitMediaWord,
            hasExplicitShowcaseNoun = hasExplicitShowcaseNoun,
            questionMentionsTitleCasedName = questionMentionsTitleCasedName,
            showcaseEligible = showcaseEligible,
            answerLooksLikeTracklist = answerLooksLikeTracklist,
            answerIsClarification = answerIsClarification
        )
    }
}

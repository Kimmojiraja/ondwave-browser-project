package com.adshield.app.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OndwaveFocusEngineTest {

    @Test
    fun `normalizeDomain cleans mobile prefixes, schemes, paths, and rejects junk`() {
        assertEquals("instagram.com", OndwaveFocusEngine.normalizeDomain("https://www.instagram.com/direct/inbox/"))
        assertEquals("youtube.com", OndwaveFocusEngine.normalizeDomain("https://m.youtube.com/shorts/abc123"))
        assertEquals("x.com", OndwaveFocusEngine.normalizeDomain("mobile.x.com/home?lang=en"))
        assertEquals("", OndwaveFocusEngine.normalizeDomain("not a domain"))
    }

    @Test
    fun `Shorts and Reels are blocked while YouTube watch and Instagram DMs stay open`() {
        val state = OndwaveFocusEngine.FocusState(
            hideYouTubeShorts = true,
            hideInstagramReels = true,
            hideFacebookReels = true,
            hideTikTok = true,
            usageDateKey = "2026-12-29"
        )
        assertTrue(OndwaveFocusEngine.evaluateUrl(state, "https://m.youtube.com/shorts/xyz", isPro = false, dateKey = "2026-12-29") is OndwaveFocusEngine.FocusDecision.BlockRoute)
        assertTrue(OndwaveFocusEngine.evaluateUrl(state, "https://m.youtube.com/watch?v=abc", isPro = false, dateKey = "2026-12-29") is OndwaveFocusEngine.FocusDecision.Allow)

        // Pro hides Reels & Explore while preserving DMs and profiles
        assertTrue(OndwaveFocusEngine.evaluateUrl(state, "https://www.instagram.com/reels/abc/", isPro = true, dateKey = "2026-12-29") is OndwaveFocusEngine.FocusDecision.BlockRoute)
        assertTrue(OndwaveFocusEngine.evaluateUrl(state, "https://www.instagram.com/explore/", isPro = true, dateKey = "2026-12-29") is OndwaveFocusEngine.FocusDecision.BlockRoute)
        assertTrue(OndwaveFocusEngine.evaluateUrl(state, "https://www.instagram.com/direct/inbox/", isPro = true, dateKey = "2026-12-29") is OndwaveFocusEngine.FocusDecision.Allow)
        assertTrue(OndwaveFocusEngine.evaluateUrl(state, "https://www.instagram.com/nasa/", isPro = true, dateKey = "2026-12-29") is OndwaveFocusEngine.FocusDecision.Allow)

        // Free tier respects Pro gate on Reels shield
        assertTrue(OndwaveFocusEngine.evaluateUrl(state, "https://www.instagram.com/reels/abc/", isPro = false, dateKey = "2026-12-29") is OndwaveFocusEngine.FocusDecision.Allow)
        assertTrue(OndwaveFocusEngine.evaluateUrl(state, "https://www.facebook.com/watch/?v=123", isPro = true, dateKey = "2026-12-29") is OndwaveFocusEngine.FocusDecision.BlockRoute)
        assertTrue(OndwaveFocusEngine.evaluateUrl(state, "https://www.tiktok.com/@user", isPro = true, dateKey = "2026-12-29") is OndwaveFocusEngine.FocusDecision.BlockRoute)
    }

    @Test
    fun `daily timers block at limit and reset cleanly at midnight`() {
        val state = OndwaveFocusEngine.FocusState(
            dailyLimitsMinutes = mapOf("instagram.com" to 15),
            usageSecondsToday = mapOf("instagram.com" to 900),
            usageDateKey = "2026-12-29"
        )
        val blocked = OndwaveFocusEngine.evaluateUrl(state, "https://www.instagram.com/direct/inbox/", isPro = true, dateKey = "2026-12-29")
        assertTrue(blocked is OndwaveFocusEngine.FocusDecision.DailyLimitReached)
        val nextDay = OndwaveFocusEngine.evaluateUrl(state, "https://www.instagram.com/direct/inbox/", isPro = true, dateKey = "2026-12-30")
        assertTrue(nextDay is OndwaveFocusEngine.FocusDecision.Allow)
    }

    @Test
    fun `strict focus lock blocks loosening rules but allows tightening`() {
        val now = 1_000_000L
        val locked = OndwaveFocusEngine.FocusState(
            hideYouTubeShorts = true,
            hideInstagramReels = true,
            dailyLimitsMinutes = mapOf("instagram.com" to 20),
            focusLockUntilMs = now + 3_600_000L
        )
        assertFalse(OndwaveFocusEngine.canChangeToggle(locked, OndwaveFocusEngine.ShieldToggle.INSTAGRAM_REELS, false, isPro = true, nowMs = now).first)
        assertTrue(OndwaveFocusEngine.canChangeToggle(locked, OndwaveFocusEngine.ShieldToggle.X_FEED, true, isPro = true, nowMs = now).first)
        assertFalse(OndwaveFocusEngine.canSetDailyLimit(locked, "instagram.com", 40, isPro = true, nowMs = now).first)
        assertTrue(OndwaveFocusEngine.canSetDailyLimit(locked, "instagram.com", 10, isPro = true, nowMs = now).first)
        assertFalse(OndwaveFocusEngine.canRemoveDailyLimit(locked, "instagram.com", nowMs = now).first)

        // Once expired, unlocking/removing works normally
        val expiredNow = now + 3_600_001L
        assertTrue(OndwaveFocusEngine.canChangeToggle(locked, OndwaveFocusEngine.ShieldToggle.INSTAGRAM_REELS, false, isPro = true, nowMs = expiredNow).first)
        assertTrue(OndwaveFocusEngine.canRemoveDailyLimit(locked, "instagram.com", nowMs = expiredNow).first)
    }

    @Test
    fun `free plan caps daily timers at one and allows YouTube Shorts preview`() {
        val state = OndwaveFocusEngine.FocusState(dailyLimitsMinutes = mapOf("youtube.com" to 30))
        assertTrue(OndwaveFocusEngine.canChangeToggle(state, OndwaveFocusEngine.ShieldToggle.YOUTUBE_SHORTS, true, isPro = false, nowMs = 0L).first)
        assertFalse(OndwaveFocusEngine.canChangeToggle(state, OndwaveFocusEngine.ShieldToggle.INSTAGRAM_REELS, true, isPro = false, nowMs = 0L).first)
        assertFalse(OndwaveFocusEngine.canSetDailyLimit(state, "instagram.com", 15, isPro = false, nowMs = 0L).first)
        assertTrue(OndwaveFocusEngine.canSetDailyLimit(state, "instagram.com", 15, isPro = true, nowMs = 0L).first)
    }

    @Test
    fun `cosmetic JS injects Shorts and Reels rules without blocking Instagram DMs`() {
        val state = OndwaveFocusEngine.FocusState(hideYouTubeShorts = true, hideInstagramReels = true, hideXFeed = true)
        val igJs = OndwaveFocusEngine.getFocusCosmeticJs(state, "https://www.instagram.com/", isPro = true)
        assertTrue(igJs.contains("/reels"))
        assertTrue(igJs.contains("/direct/inbox/"))
        val ytJs = OndwaveFocusEngine.getFocusCosmeticJs(state, "https://m.youtube.com/", isPro = false)
        assertTrue(ytJs.contains("ytm-reel-shelf-renderer"))
        val xJs = OndwaveFocusEngine.getFocusCosmeticJs(state, "https://x.com/home", isPro = true)
        assertTrue(xJs.contains("Home feed paused"))
    }
}

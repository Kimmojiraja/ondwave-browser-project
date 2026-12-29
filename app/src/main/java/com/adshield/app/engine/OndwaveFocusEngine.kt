package com.adshield.app.engine

import android.content.Context
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import kotlin.math.ceil

/**
 * Pure on-device distraction control & Strict Focus Lock engine for ondwave Pro.
 *
 * Zero server cost, zero telemetry, zero network calls:
 * - Blocks short-form video feeds (YouTube Shorts, Instagram Reels & Explore, Facebook Reels & Watch,
 *   TikTok) and algorithmic home feeds (X/Twitter Home, Reddit Home/Popular/All) while keeping
 *   useful utilities like DMs, Search, Profiles, and direct subreddits open.
 * - Enforces per-site daily time limits resetting at local midnight.
 * - Strict Focus Lock prevents impulsively turning off shields or raising limits until expiry.
 */
object OndwaveFocusEngine {

    private const val PREFS_NAME = "ondwave_focus_prefs"
    private const val KEY_HIDE_YT_SHORTS = "hide_yt_shorts"
    private const val KEY_HIDE_IG_REELS = "hide_ig_reels"
    private const val KEY_HIDE_FB_REELS = "hide_fb_reels"
    private const val KEY_HIDE_X_FEED = "hide_x_feed"
    private const val KEY_HIDE_REDDIT_FEED = "hide_reddit_feed"
    private const val KEY_HIDE_TIKTOK = "hide_tiktok"
    private const val KEY_DAILY_LIMITS = "daily_limits_json"
    private const val KEY_USAGE_SECONDS = "usage_seconds_json"
    private const val KEY_USAGE_DATE = "usage_date_key"
    private const val KEY_LOCK_UNTIL_MS = "focus_lock_until_ms"

    const val FOCUS_WALL_BASE_URL = "https://focus.ondwave.local/"
    const val FREE_MAX_TIMERS = 1

    enum class ShieldToggle(
        val title: String,
        val subtitle: String,
        val isProOnly: Boolean
    ) {
        YOUTUBE_SHORTS("YouTube Shorts", "Hide Shorts shelves, tab & video player", false),
        INSTAGRAM_REELS("Instagram Reels & Explore", "Keep DMs, search & profiles open", true),
        FACEBOOK_REELS("Facebook Reels & Watch", "Keep Groups, Marketplace & Messenger", true),
        X_FEED("X / Twitter Home Feed", "Hide For You feed, keep DMs & search", true),
        REDDIT_FEED("Reddit Infinite Feed", "Hide Home/Popular/All, keep subreddits", true),
        TIKTOK("TikTok Feed", "Pause TikTok feed inside ondwave", true)
    }

    data class FocusState(
        val hideYouTubeShorts: Boolean = false,
        val hideInstagramReels: Boolean = false,
        val hideFacebookReels: Boolean = false,
        val hideXFeed: Boolean = false,
        val hideRedditFeed: Boolean = false,
        val hideTikTok: Boolean = false,
        val dailyLimitsMinutes: Map<String, Int> = emptyMap(),
        val usageSecondsToday: Map<String, Int> = emptyMap(),
        val usageDateKey: String = "",
        val focusLockUntilMs: Long = 0L
    ) {
        fun isLocked(nowMs: Long): Boolean = focusLockUntilMs > nowMs

        fun isToggleEnabled(toggle: ShieldToggle): Boolean = when (toggle) {
            ShieldToggle.YOUTUBE_SHORTS -> hideYouTubeShorts
            ShieldToggle.INSTAGRAM_REELS -> hideInstagramReels
            ShieldToggle.FACEBOOK_REELS -> hideFacebookReels
            ShieldToggle.X_FEED -> hideXFeed
            ShieldToggle.REDDIT_FEED -> hideRedditFeed
            ShieldToggle.TIKTOK -> hideTikTok
        }

        fun enabledToggleCount(): Int = ShieldToggle.values().count { isToggleEnabled(it) }

        fun withToggle(toggle: ShieldToggle, enabled: Boolean): FocusState = when (toggle) {
            ShieldToggle.YOUTUBE_SHORTS -> copy(hideYouTubeShorts = enabled)
            ShieldToggle.INSTAGRAM_REELS -> copy(hideInstagramReels = enabled)
            ShieldToggle.FACEBOOK_REELS -> copy(hideFacebookReels = enabled)
            ShieldToggle.X_FEED -> copy(hideXFeed = enabled)
            ShieldToggle.REDDIT_FEED -> copy(hideRedditFeed = enabled)
            ShieldToggle.TIKTOK -> copy(hideTikTok = enabled)
        }

        fun remainingLockMs(nowMs: Long): Long = (focusLockUntilMs - nowMs).coerceAtLeast(0L)
    }

    sealed class FocusDecision {
        object Allow : FocusDecision()

        data class BlockRoute(
            val title: String,
            val subtitle: String,
            val safeCtaLabel: String,
            val safeCtaUrl: String
        ) : FocusDecision()

        data class DailyLimitReached(
            val domain: String,
            val limitMinutes: Int,
            val usedMinutes: Int
        ) : FocusDecision()
    }

    fun isFocusWallUrl(url: String?): Boolean {
        return url?.startsWith(FOCUS_WALL_BASE_URL, ignoreCase = true) == true
    }

    fun todayDateKey(nowMs: Long = System.currentTimeMillis()): String {
        return SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date(nowMs))
    }

    fun endOfTodayMs(nowMs: Long = System.currentTimeMillis()): Long {
        return Calendar.getInstance().apply {
            timeInMillis = nowMs
            set(Calendar.HOUR_OF_DAY, 23)
            set(Calendar.MINUTE, 59)
            set(Calendar.SECOND, 59)
            set(Calendar.MILLISECOND, 999)
        }.timeInMillis
    }

    fun normalizeDomain(rawInput: String): String {
        val trimmed = rawInput.trim().lowercase(Locale.ROOT)
        if (trimmed.isBlank()) return ""
        val withoutScheme = trimmed
            .removePrefix("https://")
            .removePrefix("http://")
            .substringBefore('/')
            .substringBefore('?')
            .substringBefore('#')
            .substringBefore(':')
        val cleaned = withoutScheme
            .removePrefix("www.")
            .removePrefix("m.")
            .removePrefix("mobile.")
            .trim('.')
        return if (cleaned.contains('.') && Regex("""^[a-z0-9.-]+$""").matches(cleaned)) cleaned else ""
    }

    fun extractHostAndPath(rawUrl: String): Pair<String, String>? {
        val trimmed = rawUrl.trim()
        if (!trimmed.startsWith("http://", true) && !trimmed.startsWith("https://", true)) return null
        val noScheme = trimmed.substringAfter("://")
        val authority = noScheme.substringBefore('/').substringBefore('?').substringBefore('#')
        val host = normalizeDomain(authority)
        if (host.isBlank()) return null
        val pathStart = noScheme.indexOf('/')
        val path = if (pathStart >= 0) {
            noScheme.substring(pathStart).substringBefore('?').substringBefore('#').lowercase(Locale.ROOT)
        } else {
            "/"
        }
        return host to path
    }

    fun matchesDomain(host: String, target: String): Boolean {
        return host == target || host.endsWith(".$target")
    }

    fun rolloverDayIfNeeded(state: FocusState, dateKey: String): FocusState {
        if (state.usageDateKey == dateKey) return state
        return state.copy(usageSecondsToday = emptyMap(), usageDateKey = dateKey)
    }

    /**
     * Evaluates a proposed toggle change against Strict Focus Lock and Pro tier access.
     * While locked, enabling MORE shields is allowed; disabling an active shield is refused.
     */
    fun canChangeToggle(
        state: FocusState,
        toggle: ShieldToggle,
        targetEnabled: Boolean,
        isPro: Boolean,
        nowMs: Long
    ): Pair<Boolean, String> {
        if (targetEnabled && toggle.isProOnly && !isPro) {
            return false to "Upgrade to ondwave Pro to unlock ${toggle.title}"
        }
        if (!targetEnabled && state.isToggleEnabled(toggle) && state.isLocked(nowMs)) {
            return false to "Focus Lock active · ${formatDuration(state.remainingLockMs(nowMs))} left"
        }
        return true to ""
    }

    /**
     * Evaluates adding/editing a daily site timer. While locked, tightening (lowering) a limit
     * or adding a brand-new limit is allowed; raising or removing an existing limit is refused.
     */
    fun canSetDailyLimit(
        state: FocusState,
        rawDomain: String,
        minutes: Int,
        isPro: Boolean,
        nowMs: Long
    ): Pair<Boolean, String> {
        val domain = normalizeDomain(rawDomain)
        if (domain.isBlank()) return false to "Enter a valid website domain (e.g. instagram.com)"
        if (minutes !in 1..720) return false to "Choose a limit between 1 and 720 minutes"
        val existing = state.dailyLimitsMinutes[domain]
        if (existing == null && !isPro && state.dailyLimitsMinutes.size >= FREE_MAX_TIMERS) {
            return false to "Free plan includes $FREE_MAX_TIMERS site timer · Pro unlocks unlimited"
        }
        if (existing != null && minutes > existing && state.isLocked(nowMs)) {
            return false to "Cannot raise limit while Focus Lock is active"
        }
        return true to ""
    }

    fun canRemoveDailyLimit(state: FocusState, rawDomain: String, nowMs: Long): Pair<Boolean, String> {
        val domain = normalizeDomain(rawDomain)
        if (state.dailyLimitsMinutes.containsKey(domain) && state.isLocked(nowMs)) {
            return false to "Cannot remove timer while Focus Lock is active"
        }
        return true to ""
    }

    /**
     * Pure evaluation of whether a URL should be allowed, routed to a Focus Wall for short-form
     * distraction blocking, or paused because the site's daily timer has expired.
     */
    fun evaluateUrl(
        stateRaw: FocusState,
        rawUrl: String,
        isPro: Boolean,
        dateKey: String = todayDateKey()
    ): FocusDecision {
        if (isFocusWallUrl(rawUrl)) return FocusDecision.Allow
        val (host, path) = extractHostAndPath(rawUrl) ?: return FocusDecision.Allow
        val state = rolloverDayIfNeeded(stateRaw, dateKey)

        // 1. Check daily site limit first (matches exact root domain or subdomain)
        val matchedTimer = state.dailyLimitsMinutes.entries
            .firstOrNull { (dom, _) -> matchesDomain(host, dom) }
        if (matchedTimer != null) {
            val (dom, limitMins) = matchedTimer
            val usedSec = state.usageSecondsToday[dom] ?: 0
            if (usedSec >= limitMins * 60) {
                return FocusDecision.DailyLimitReached(
                    domain = dom,
                    limitMinutes = limitMins,
                    usedMinutes = (usedSec / 60).coerceAtLeast(limitMins)
                )
            }
        }

        // 2. Short-form distraction shields (keep DMs, Search, Profiles, and useful pages open!)
        if (state.hideYouTubeShorts && matchesDomain(host, "youtube.com") &&
            (path == "/shorts" || path.startsWith("/shorts/"))
        ) {
            return FocusDecision.BlockRoute(
                title = "Shorts paused by Focus Lock",
                subtitle = "Long-form videos, subscriptions, and search remain available.",
                safeCtaLabel = "Open YouTube Home",
                safeCtaUrl = "https://m.youtube.com/"
            )
        }

        if (isPro && state.hideInstagramReels && matchesDomain(host, "instagram.com")) {
            val isBlockedIg = path == "/reels" || path.startsWith("/reels/") ||
                path == "/reel" || path.startsWith("/reel/") ||
                path == "/explore" || path.startsWith("/explore/")
            if (isBlockedIg) {
                return FocusDecision.BlockRoute(
                    title = "Reels & Explore hidden",
                    subtitle = "Your DMs, search, and profiles stay open without algorithmic scrolling.",
                    safeCtaLabel = "Open DMs",
                    safeCtaUrl = "https://www.instagram.com/direct/inbox/"
                )
            }
        }

        if (isPro && state.hideFacebookReels && matchesDomain(host, "facebook.com")) {
            val isBlockedFb = path == "/reel" || path.startsWith("/reel/") ||
                path == "/reels" || path.startsWith("/reels/") ||
                path == "/watch" || path.startsWith("/watch/")
            if (isBlockedFb) {
                return FocusDecision.BlockRoute(
                    title = "Reels & Watch paused",
                    subtitle = "Groups, Marketplace, and Messenger stay available.",
                    safeCtaLabel = "Open Facebook",
                    safeCtaUrl = "https://m.facebook.com/"
                )
            }
        }

        if (isPro && state.hideTikTok && matchesDomain(host, "tiktok.com")) {
            return FocusDecision.BlockRoute(
                title = "TikTok paused by Focus Lock",
                subtitle = "Short-form video browsing is paused inside ondwave.",
                safeCtaLabel = "Back to Home",
                safeCtaUrl = "fokk://focus/home"
            )
        }

        return FocusDecision.Allow
    }

    fun getMatchedTimerDomain(state: FocusState, rawUrl: String): String? {
        val (host, _) = extractHostAndPath(rawUrl) ?: return null
        return state.dailyLimitsMinutes.keys.firstOrNull { matchesDomain(host, it) }
    }

    /**
     * Generates lightweight SPA-aware CSS/JS cosmetic rules to hide Reels/Shorts tabs,
     * shelves, and algorithmic home feeds while keeping DMs, Search, and Profiles functional.
     */
    fun getFocusCosmeticJs(state: FocusState, rawUrl: String, isPro: Boolean): String {
        val (host, _) = extractHostAndPath(rawUrl) ?: return ""
        val blocks = mutableListOf<String>()

        if (state.hideYouTubeShorts && matchesDomain(host, "youtube.com")) {
            blocks.add(
                """
                (function(){
                  var sid='ondwave-focus-yt';
                  if(!document.getElementById(sid)){
                    var st=document.createElement('style');
                    st.id=sid;
                    st.textContent='ytm-reel-shelf-renderer,ytd-reel-shelf-renderer,ytd-rich-shelf-renderer[is-shorts],ytm-rich-section-renderer:has(a[href^="/shorts"]),ytm-pivot-bar-item-renderer:has(a[href^="/shorts"]),ytd-guide-entry-renderer:has(a[href^="/shorts"]),ytd-mini-guide-entry-renderer:has(a[href^="/shorts"]),a[href^="/shorts"]{display:none!important;}';
                    (document.head||document.documentElement).appendChild(st);
                  }
                  function checkYt(){
                    if(location.pathname==='/shorts'||location.pathname.indexOf('/shorts/')===0){
                      location.replace('https://m.youtube.com/');
                    }
                  }
                  checkYt();
                  if(!window.__ondwaveFocusYtHooked){
                    window.__ondwaveFocusYtHooked=true;
                    setInterval(checkYt,1200);
                  }
                })();
                """.trimIndent()
            )
        }

        if (isPro && state.hideInstagramReels && matchesDomain(host, "instagram.com")) {
            blocks.add(
                """
                (function(){
                  var sid='ondwave-focus-ig';
                  if(!document.getElementById(sid)){
                    var st=document.createElement('style');
                    st.id=sid;
                    st.textContent='a[href^="/reels"],a[href*="/reels/"],a[href^="/reel/"],a[href^="/explore"],a[href*="/explore/"]{display:none!important;}';
                    (document.head||document.documentElement).appendChild(st);
                  }
                  function checkIg(){
                    var p=location.pathname||'';
                    if(p.indexOf('/reels')===0||p.indexOf('/reel/')===0||p.indexOf('/explore')===0){
                      location.replace('https://www.instagram.com/direct/inbox/');
                    }
                  }
                  checkIg();
                  if(!window.__ondwaveFocusIgHooked){
                    window.__ondwaveFocusIgHooked=true;
                    setInterval(checkIg,1200);
                  }
                })();
                """.trimIndent()
            )
        }

        if (isPro && state.hideFacebookReels && matchesDomain(host, "facebook.com")) {
            blocks.add(
                """
                (function(){
                  var sid='ondwave-focus-fb';
                  if(!document.getElementById(sid)){
                    var st=document.createElement('style');
                    st.id=sid;
                    st.textContent='a[href^="/reel"],a[href*="/reel/"],a[href^="/watch"],a[href*="/watch/"]{display:none!important;}';
                    (document.head||document.documentElement).appendChild(st);
                  }
                })();
                """.trimIndent()
            )
        }

        if (isPro && state.hideXFeed && (matchesDomain(host, "x.com") || matchesDomain(host, "twitter.com"))) {
            blocks.add(
                """
                (function(){
                  function updateX(){
                    var p=location.pathname||'/';
                    var onHome=(p==='/'||p==='/home');
                    var banner=document.getElementById('ondwave-focus-x-banner');
                    var feed=document.querySelector('[data-testid="primaryColumn"] section');
                    if(onHome){
                      if(feed) feed.style.display='none';
                      if(!banner){
                        var col=document.querySelector('[data-testid="primaryColumn"]');
                        if(col){
                          banner=document.createElement('div');
                          banner.id='ondwave-focus-x-banner';
                          banner.style.cssText='margin:24px 16px;padding:20px;border-radius:16px;background:rgba(15,118,110,0.10);border:1px solid rgba(45,212,191,0.35);font-family:system-ui,sans-serif;text-align:center;';
                          banner.innerHTML='<div style="font-weight:700;font-size:16px;margin-bottom:6px;">Home feed paused</div><div style="font-size:13px;opacity:0.8;margin-bottom:14px;">Search, bookmarks, profiles, and DMs stay open.</div><a href="/messages" style="display:inline-block;padding:8px 18px;border-radius:999px;background:#0F766E;color:#fff;text-decoration:none;font-weight:600;font-size:13px;">Open Messages</a>';
                          col.appendChild(banner);
                        }
                      } else {
                        banner.style.display='block';
                      }
                    } else {
                      if(feed) feed.style.display='';
                      if(banner) banner.style.display='none';
                    }
                  }
                  updateX();
                  if(!window.__ondwaveFocusXHooked){
                    window.__ondwaveFocusXHooked=true;
                    setInterval(updateX,1200);
                  }
                })();
                """.trimIndent()
            )
        }

        if (isPro && state.hideRedditFeed && matchesDomain(host, "reddit.com")) {
            blocks.add(
                """
                (function(){
                  function updateR(){
                    var p=(location.pathname||'/').toLowerCase();
                    var onFeed=(p==='/'||p==='/r/popular'||p.indexOf('/r/popular/')===0||p==='/r/all'||p.indexOf('/r/all/')===0||p==='/best'||p==='/hot');
                    var feed=document.querySelector('shreddit-feed,main');
                    var banner=document.getElementById('ondwave-focus-r-banner');
                    if(onFeed){
                      if(feed) feed.style.visibility='hidden';
                      if(!banner){
                        banner=document.createElement('div');
                        banner.id='ondwave-focus-r-banner';
                        banner.style.cssText='position:fixed;left:16px;right:16px;top:96px;z-index:99999;padding:22px;border-radius:16px;background:#131720;color:#F8FAFC;border:1px solid #222938;font-family:system-ui,sans-serif;text-align:center;box-shadow:0 12px 32px rgba(0,0,0,0.28);';
                        banner.innerHTML='<div style="font-weight:700;font-size:16px;margin-bottom:6px;">Reddit feed paused</div><div style="font-size:13px;color:#94A3B8;margin-bottom:14px;">Search directly for a topic or open a specific subreddit.</div><a href="/search" style="display:inline-block;padding:8px 18px;border-radius:999px;background:#0F766E;color:#fff;text-decoration:none;font-weight:600;font-size:13px;">Search Reddit</a>';
                        (document.body||document.documentElement).appendChild(banner);
                      } else {
                        banner.style.display='block';
                      }
                    } else {
                      if(feed) feed.style.visibility='visible';
                      if(banner) banner.style.display='none';
                    }
                  }
                  updateR();
                  if(!window.__ondwaveFocusRHooked){
                    window.__ondwaveFocusRHooked=true;
                    setInterval(updateR,1200);
                  }
                })();
                """.trimIndent()
            )
        }

        return blocks.joinToString("\n")
    }

    fun formatDuration(ms: Long): String {
        val totalMins = ceil(ms / 60_000.0).toLong().coerceAtLeast(1L)
        val hrs = totalMins / 60L
        val mins = totalMins % 60L
        return when {
            hrs > 0 && mins > 0 -> "${hrs}h ${mins}m"
            hrs > 0 -> "${hrs}h"
            else -> "${mins}m"
        }
    }

    fun buildSummaryLabel(state: FocusState, isPro: Boolean, nowMs: Long = System.currentTimeMillis()): String {
        val activeToggles = ShieldToggle.values().count {
            state.isToggleEnabled(it) && (!it.isProOnly || isPro)
        }
        val activeTimers = state.dailyLimitsMinutes.size
        val lockNote = if (state.isLocked(nowMs)) " · Locked ${formatDuration(state.remainingLockMs(nowMs))}" else ""
        return when {
            activeToggles == 0 && activeTimers == 0 && !state.isLocked(nowMs) -> "Block Reels, Shorts & set site timers"
            activeToggles > 0 && activeTimers > 0 -> "$activeToggles shields · $activeTimers timers$lockNote"
            activeToggles > 0 -> "$activeToggles ${if (activeToggles == 1) "shield" else "shields"} active$lockNote"
            activeTimers > 0 -> "$activeTimers daily ${if (activeTimers == 1) "timer" else "timers"}$lockNote"
            else -> "Locked ${formatDuration(state.remainingLockMs(nowMs))}"
        }
    }

    private fun escapeHtml(raw: String): String = raw
        .replace("&", "&amp;")
        .replace("<", "&lt;")
        .replace(">", "&gt;")
        .replace("\"", "&quot;")

    fun buildFocusWallHtml(
        decision: FocusDecision,
        state: FocusState,
        isLight: Boolean,
        nowMs: Long = System.currentTimeMillis()
    ): String {
        val bg = if (isLight) "#FAF9F6" else "#0C0F14"
        val card = if (isLight) "#FFFFFF" else "#131720"
        val stroke = if (isLight) "#E2E8F0" else "#222938"
        val titleCol = if (isLight) "#0F172A" else "#F8FAFC"
        val subCol = if (isLight) "#64748B" else "#94A3B8"
        val accent = if (isLight) "#0F766E" else "#2DD4BF"
        val accentText = if (isLight) "#FFFFFF" else "#042F2E"

        val (heading, subtitle, ctaLabel, ctaUrl) = when (decision) {
            is FocusDecision.BlockRoute -> listOf(decision.title, decision.subtitle, decision.safeCtaLabel, decision.safeCtaUrl)
            is FocusDecision.DailyLimitReached -> listOf(
                "Daily limit reached",
                "You spent ${decision.usedMinutes}m of your ${decision.limitMinutes}m daily budget on ${decision.domain}. Resets at midnight.",
                "Back to Home",
                "fokk://focus/home"
            )
            FocusDecision.Allow -> return ""
        }
        val lockChip = if (state.isLocked(nowMs)) {
            "<div class=\"lock\">Strict Lock active · ${escapeHtml(formatDuration(state.remainingLockMs(nowMs)))} remaining</div>"
        } else ""

        return """
            <!doctype html>
            <html>
            <head>
              <meta charset="utf-8"/>
              <meta name="viewport" content="width=device-width,initial-scale=1"/>
              <title>ondwave Focus Lock</title>
              <style>
                *{box-sizing:border-box}
                body{margin:0;min-height:100vh;display:flex;align-items:center;justify-content:center;padding:24px;background:$bg;color:$titleCol;font-family:-apple-system,BlinkMacSystemFont,'Segoe UI',Roboto,sans-serif}
                .card{width:100%;max-width:400px;background:$card;border:1px solid $stroke;border-radius:22px;padding:28px 24px;text-align:center;box-shadow:0 12px 32px rgba(0,0,0,0.08)}
                .badge{display:inline-block;font-size:11px;font-weight:700;letter-spacing:.08em;text-transform:uppercase;color:$accent;background:rgba(15,118,110,0.12);padding:5px 11px;border-radius:999px;margin-bottom:14px}
                h1{margin:0 0 10px;font-size:21px;line-height:1.25;letter-spacing:-.02em}
                p{margin:0 0 18px;font-size:14.5px;line-height:1.5;color:$subCol}
                .lock{display:inline-block;margin:0 0 18px;padding:6px 12px;border-radius:10px;font-size:12px;font-weight:600;color:$accent;border:1px solid rgba(15,118,110,0.28)}
                .btn{display:block;width:100%;padding:13px 16px;border-radius:13px;background:$accent;color:$accentText;text-decoration:none;font-weight:700;font-size:14.5px;margin-bottom:10px}
                .ghost{display:block;width:100%;padding:11px 16px;border-radius:13px;border:1px solid $stroke;color:$titleCol;text-decoration:none;font-weight:600;font-size:13.5px}
                .foot{margin-top:16px;font-size:11.5px;color:$subCol}
              </style>
            </head>
            <body>
              <div class="card">
                <div class="badge">ondwave Focus Lock</div>
                <h1>${escapeHtml(heading)}</h1>
                <p>${escapeHtml(subtitle)}</p>
                $lockChip
                <a class="btn" href="${escapeHtml(ctaUrl)}">${escapeHtml(ctaLabel)}</a>
                <a class="ghost" href="fokk://focus/open">Open Focus Lock</a>
                <div class="foot">100% on-device · Zero tracking · Zero servers</div>
              </div>
            </body>
            </html>
        """.trimIndent()
    }

    // --- SharedPreferences persistence ---

    fun loadState(context: Context, nowMs: Long = System.currentTimeMillis()): FocusState {
        val p = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val limits = parseIntMap(p.getString(KEY_DAILY_LIMITS, null))
        val usage = parseIntMap(p.getString(KEY_USAGE_SECONDS, null))
        val storedDate = p.getString(KEY_USAGE_DATE, "").orEmpty()
        val raw = FocusState(
            hideYouTubeShorts = p.getBoolean(KEY_HIDE_YT_SHORTS, false),
            hideInstagramReels = p.getBoolean(KEY_HIDE_IG_REELS, false),
            hideFacebookReels = p.getBoolean(KEY_HIDE_FB_REELS, false),
            hideXFeed = p.getBoolean(KEY_HIDE_X_FEED, false),
            hideRedditFeed = p.getBoolean(KEY_HIDE_REDDIT_FEED, false),
            hideTikTok = p.getBoolean(KEY_HIDE_TIKTOK, false),
            dailyLimitsMinutes = limits,
            usageSecondsToday = usage,
            usageDateKey = storedDate,
            focusLockUntilMs = p.getLong(KEY_LOCK_UNTIL_MS, 0L)
        )
        val rolled = rolloverDayIfNeeded(raw, todayDateKey(nowMs))
        if (rolled.usageDateKey != storedDate) saveState(context, rolled)
        return rolled
    }

    fun saveState(context: Context, state: FocusState) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit()
            .putBoolean(KEY_HIDE_YT_SHORTS, state.hideYouTubeShorts)
            .putBoolean(KEY_HIDE_IG_REELS, state.hideInstagramReels)
            .putBoolean(KEY_HIDE_FB_REELS, state.hideFacebookReels)
            .putBoolean(KEY_HIDE_X_FEED, state.hideXFeed)
            .putBoolean(KEY_HIDE_REDDIT_FEED, state.hideRedditFeed)
            .putBoolean(KEY_HIDE_TIKTOK, state.hideTikTok)
            .putString(KEY_DAILY_LIMITS, encodeIntMap(state.dailyLimitsMinutes))
            .putString(KEY_USAGE_SECONDS, encodeIntMap(state.usageSecondsToday))
            .putString(KEY_USAGE_DATE, state.usageDateKey)
            .putLong(KEY_LOCK_UNTIL_MS, state.focusLockUntilMs)
            .apply()
    }

    /**
     * Adds elapsed foreground seconds for the active site's configured timer.
     * Returns the updated FocusState and true if the site just reached its daily limit.
     */
    fun recordForegroundSeconds(
        context: Context,
        rawUrl: String,
        deltaSeconds: Int,
        nowMs: Long = System.currentTimeMillis()
    ): Pair<FocusState, FocusDecision.DailyLimitReached?> {
        if (deltaSeconds <= 0) return loadState(context, nowMs) to null
        val state = loadState(context, nowMs)
        val matched = getMatchedTimerDomain(state, rawUrl) ?: return state to null
        val limitMins = state.dailyLimitsMinutes[matched] ?: return state to null
        val nextSec = (state.usageSecondsToday[matched] ?: 0) + deltaSeconds
        val updated = state.copy(
            usageSecondsToday = state.usageSecondsToday + (matched to nextSec)
        )
        saveState(context, updated)
        return if (nextSec >= limitMins * 60) {
            updated to FocusDecision.DailyLimitReached(matched, limitMins, (nextSec / 60).coerceAtLeast(limitMins))
        } else {
            updated to null
        }
    }

    private fun parseIntMap(raw: String?): Map<String, Int> {
        if (raw.isNullOrBlank()) return emptyMap()
        return runCatching {
            val obj = JSONObject(raw)
            buildMap {
                val keys = obj.keys()
                while (keys.hasNext()) {
                    val k = keys.next()
                    val v = obj.optInt(k, 0)
                    if (k.isNotBlank() && v > 0) put(k, v)
                }
            }
        }.getOrDefault(emptyMap())
    }

    private fun encodeIntMap(map: Map<String, Int>): String {
        return JSONObject().apply {
            map.forEach { (k, v) -> put(k, v) }
        }.toString()
    }
}

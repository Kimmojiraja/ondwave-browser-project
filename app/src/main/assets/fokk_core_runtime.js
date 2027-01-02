// Fokk Core Browser Runtime (non-adblock UI, scroll, media playback, PiP, and YouTube layout)
// Runs independently of ondwave Shield adblock toggle so turning ads on/off never breaks site UI or scrolling.
(function() {
    'use strict';
    if (window.__fokk_core_runtime_loaded) return;
    window.__fokk_core_runtime_loaded = true;

    const currentHost = ((window.location && window.location.hostname) || '').toLowerCase();
    const currentHref = ((window.location && window.location.href) || '').toLowerCase();
    const currentPath = ((window.location && window.location.pathname) || '').toLowerCase();
    if (currentHost.includes('webxprt') || currentHost.includes('principledtechnologies') || currentHost.includes('browserbench') ||
        currentHost.includes('speedometer') || currentHost.includes('kraken-benchmark') || currentHost.includes('octane') ||
        currentHost.includes('jetstream') || currentHost.includes('motionmark')) {
        return;
    }
    const isMetaAuthHost = currentHost === 'accountscenter.instagram.com' ||
        currentHost === 'accountscenter.facebook.com' ||
        currentHost === 'accountscenter.meta.com' ||
        currentHost === 'auth.meta.com' ||
        currentHost === 'mbasic.facebook.com';
    const isAuthOrCaptchaHost = isMetaAuthHost ||
        currentHost === 'challenges.cloudflare.com' || currentHost.endsWith('.challenges.cloudflare.com') ||
        currentHost === 'turnstile.com' || currentHost.endsWith('.turnstile.com') ||
        currentHost === 'hcaptcha.com' || currentHost.endsWith('.hcaptcha.com') ||
        currentHost === 'recaptcha.net' || currentHost.endsWith('.recaptcha.net') ||
        currentHost === 'arkoselabs.com' || currentHost.endsWith('.arkoselabs.com') ||
        currentHost === 'funcaptcha.com' || currentHost.endsWith('.funcaptcha.com') ||
        currentHost.endsWith('.datadome.co') || currentHost === 'geo.captcha-delivery.com' ||
        currentHost.endsWith('.perimeterx.net') || currentHost.endsWith('.px-cloud.net') ||
        currentHost === 'accounts.google.com' || currentHost === 'accounts.youtube.com' ||
        currentHost === 'myaccount.google.com' || currentHost === 'consent.google.com' || currentHost === 'consent.youtube.com' ||
        currentHost === 'appleid.apple.com' || currentHost === 'idmsa.apple.com' ||
        currentHost === 'login.microsoftonline.com' || currentHost === 'login.microsoft.com' ||
        currentHost === 'login.live.com' || currentHost === 'account.live.com' ||
        currentHost === 'login.yahoo.com' || currentHost === 'login.x.com' || currentHost === 'oauth.reddit.com' ||
        currentHost === 'accounts.spotify.com' || currentHost === 'id.twitch.tv' || currentHost === 'passport.twitch.tv' ||
        currentHost === 'auth.openai.com' || currentHost === 'id.atlassian.com' ||
        currentHost === 'js.stripe.com' || currentHost === 'm.stripe.network' || currentHost === 'checkout.stripe.com' ||
        currentHost === 'paypal.com' || currentHost.endsWith('.paypal.com') ||
        currentHost.endsWith('.auth0.com') || currentHost.endsWith('.okta.com') || currentHost.endsWith('.duosecurity.com') ||
        currentHost.endsWith('.b2clogin.com') || currentHost.endsWith('.amazoncognito.com') ||
        currentHost.endsWith('.firebaseapp.com') || currentHost.endsWith('.onelogin.com') ||
        currentHost.endsWith('.pingidentity.com') || currentHost.endsWith('.clerk.accounts.dev') ||
        currentHref.includes('/cdn-cgi/challenge') || currentHref.includes('turnstile');
    const isMetaAuthPath = (currentHost.includes('instagram.com') || currentHost.includes('facebook.com') || currentHost.includes('meta.com') || currentHost.includes('threads.net')) &&
        (/(?:^|\/)(?:accounts\/(?:login|signup|onetap|password)|login|checkpoint|challenge|two[_-]?factor|2fa|onetap|fxcal|consent|dialog\/oauth|oauth)(?:$|\/|\.(?:php|html?))/i.test(currentPath));
    if (isAuthOrCaptchaHost || isMetaAuthPath) {
        return;
    }

    function isAnyAuthDomOrPath() {
        try {
            const p = ((window.location && window.location.pathname) || '').toLowerCase();
            if (/(?:^|\/)(?:accounts\/(?:login|signup|onetap|password)|login|signin|sign-in|log-in|oauth2?|auth|sso|saml|oidc|checkpoint|challenge|two[_-]?factor|2fa|mfa|fxcal|consent|authorize)(?:$|\/|\.(?:php|aspx?|html?|jsp))/.test(p)) {
                return true;
            }
            return !!document.querySelector(
                'form input[type="password"], input[name="username"][autocomplete*="username"], ' +
                'input[name="verificationCode"], input[name="approvals_code"], input[autocomplete="one-time-code"]'
            );
        } catch (_) {
            return false;
        }
    }

    function hostIs(name) {
        return currentHost === name || currentHost.endsWith('.' + name);
    }
    const isYouTube = hostIs('youtube.com') || hostIs('youtu.be') || currentHost.endsWith('.youtube.com');

    // Guarantee initial opaque canvas background ONLY for dark-text transparent pages (never social/YouTube/dark pages)
    try {
        const isTransparentBg = function(bg) {
            return !bg || bg === 'rgba(0, 0, 0, 0)' || bg === 'transparent';
        };
        const isLightTextColor = function(col) {
            const m = col && col.match(/rgba?\((\d+),\s*(\d+),\s*(\d+)/);
            if (!m) return false;
            const lum = 0.299 * parseInt(m[1], 10) + 0.587 * parseInt(m[2], 10) + 0.114 * parseInt(m[3], 10);
            return lum > 140;
        };
        const applyCanvas = function() {
            if (window.self !== window.top) return;
            if (currentHost.includes('instagram.com') || currentHost.includes('facebook.com') ||
                currentHost.includes('threads.net') || currentHost.includes('x.com') ||
                currentHost.includes('twitter.com') || currentHost.includes('reddit.com')) return;
            const doc = document.documentElement;
            const body = document.body;
            if (!doc || !body) return;
            const docStyle = window.getComputedStyle(doc);
            const bodyStyle = window.getComputedStyle(body);
            if (!isTransparentBg(docStyle.backgroundColor) || !isTransparentBg(bodyStyle.backgroundColor)) {
                return;
            }
            if (isLightTextColor(bodyStyle.color) || isLightTextColor(docStyle.color) ||
                (docStyle.colorScheme && docStyle.colorScheme.includes('dark'))) {
                return;
            }
            if (!doc.style.backgroundColor) {
                doc.style.backgroundColor = '#ffffff';
            }
        };
        if (document.readyState === 'loading') {
            document.addEventListener('DOMContentLoaded', applyCanvas, { once: true });
        } else {
            applyCanvas();
        }
    } catch (_) {}

    // Universal Nested HTML Scroll Detector:
    // Prevents SwipeRefreshLayout from hijacking scrolls inside YouTube comments/playlists/drawers,
    // Shadow DOMs, modals, or any scrollable container across all websites (especially at scrollTop === 0).
    try {
        if (window.FokkShieldBridge && typeof window.FokkShieldBridge.setInnerScrollActive === 'function') {
            const NESTED_COOLDOWN_MS = 1400;
            let lastNested = null;
            let lastNestedActivityAt = 0;
            let touchInNestedContext = false;
            let lastTouchedScroller = null;
            let lastBeatSentAt = 0;
            let cooldownTimer = null;

            const sendScrollBeat = function() {
                const now = Date.now();
                if (now - lastBeatSentAt < 75) return;
                lastBeatSentAt = now;
                try {
                    if (typeof window.FokkShieldBridge.markScrollActivity === 'function') {
                        window.FokkShieldBridge.markScrollActivity();
                    }
                } catch (_) {}
            };

            const pushScrollState = function(active) {
                if (active) sendScrollBeat();
                if (lastNested === active) return;
                lastNested = active;
                try { window.FokkShieldBridge.setInnerScrollActive(active); } catch (_) {}
            };

            const PANEL_SELECTOR =
                'ytm-engagement-panel-section-list-renderer, ytd-engagement-panel-section-list-renderer, ' +
                'ytm-playlist-panel-renderer, ytd-playlist-panel-renderer, .watch-playlist-panel, .playlist-panel-content, ' +
                'ytm-comment-section-renderer, ytd-comments, ytm-comments-entry-point-header-renderer, ' +
                'ytm-item-section-renderer[section-identifier*="comment" i], [target-id*="comment" i], [panel-identifier], ' +
                'ytm-bottom-sheet-renderer, .bottom-sheet-container, .bottom-sheet-layout, ' +
                '.engagement-panel-container, .engagement-panel-content, yt-sheet-view-model, ' +
                'tp-yt-paper-dialog, dialog[open], [role="dialog"][aria-modal="true"], [aria-modal="true"]';

            const INTERACTIVE_PANEL_TAG_RE = /^(ytm-playlist-panel-renderer|ytd-playlist-panel-renderer|ytm-engagement-panel-section-list-renderer|ytd-engagement-panel-section-list-renderer|ytd-comments|ytm-comment-section-renderer|ytm-comment-thread-renderer|ytm-bottom-sheet-renderer|yt-sheet-view-model|tp-yt-paper-dialog|dialog)$/i;
            const INNER_SCROLL_CLASS_RE = /(?:playlist-items|watch-playlist-list|watch-playlist-panel|engagement-panel|bottom-sheet|comment-section|comment-drawer|comments-section|scrollable|drawer|modal-body|sheet-content|overflow-auto)/i;

            const isPanelVisible = function(el, minHeight) {
                if (!el || el.nodeType !== 1) return false;
                if (el.hasAttribute && el.hasAttribute('hidden')) return false;
                if (el.getAttribute) {
                    if (el.getAttribute('aria-hidden') === 'true') return false;
                    const visAttr = el.getAttribute('visibility') || '';
                    if (visAttr === 'ENGAGEMENT_PANEL_VISIBILITY_HIDDEN' || visAttr === 'ENGAGEMENT_PANEL_VISIBILITY_MINIMIZED') {
                        return false;
                    }
                }
                const cs = window.getComputedStyle(el);
                if (!cs || cs.display === 'none' || cs.visibility === 'hidden' || parseFloat(cs.opacity || '1') < 0.05) {
                    return false;
                }
                const rect = el.getBoundingClientRect ? el.getBoundingClientRect() : null;
                return !!(rect && rect.height > (minHeight || 72) && rect.width > 100 && rect.bottom > 0 && rect.top < window.innerHeight);
            };

            const isOverlayModalOrExpandedPanel = function(el) {
                if (!isPanelVisible(el, 72)) return false;
                const tag = (el.tagName || '').toLowerCase();
                if (tag === 'ytm-playlist-panel-renderer' || tag === 'ytd-playlist-panel-renderer' ||
                    (el.classList && el.classList.contains('watch-playlist-panel'))) {
                    const cs = window.getComputedStyle(el);
                    const r = el.getBoundingClientRect();
                    return cs.position === 'fixed' || cs.position === 'absolute' || r.height > 145;
                }
                if (tag === 'ytm-engagement-panel-section-list-renderer' || tag === 'ytd-engagement-panel-section-list-renderer') {
                    return isPanelVisible(el, 110);
                }
                if (tag === 'ytm-item-section-renderer' || tag === 'ytm-comment-section-renderer' ||
                    tag === 'ytd-comments' || tag === 'ytm-comments-entry-point-header-renderer') {
                    const cs = window.getComputedStyle(el);
                    return cs.position === 'fixed' || cs.position === 'absolute';
                }
                return isPanelVisible(el, 96);
            };

            const hasOpenOverlayOrPanel = function() {
                try {
                    const panels = document.querySelectorAll(PANEL_SELECTOR);
                    for (let i = 0; i < panels.length; i++) {
                        if (isOverlayModalOrExpandedPanel(panels[i])) return true;
                    }
                    const shadowHosts = document.querySelectorAll('ytm-app, ytd-app');
                    for (let h = 0; h < shadowHosts.length; h++) {
                        const sr = shadowHosts[h] && shadowHosts[h].shadowRoot;
                        if (!sr) continue;
                        const innerPanels = sr.querySelectorAll(PANEL_SELECTOR);
                        for (let j = 0; j < innerPanels.length; j++) {
                            if (isOverlayModalOrExpandedPanel(innerPanels[j])) return true;
                        }
                    }
                } catch (_) {}
                return false;
            };

            const isScrollableBox = function(el, treatZeroTopAsNested) {
                if (!el || el.nodeType !== 1 || el === document.body || el === document.documentElement) return false;
                if (el.scrollTop > 2) return true;
                if (el.scrollHeight <= el.clientHeight + 2) return false;
                const cs = window.getComputedStyle(el);
                if (!cs) return false;
                const ov = cs.overflowY;
                if (ov !== 'auto' && ov !== 'scroll' && ov !== 'overlay') return false;
                if (!treatZeroTopAsNested) return false;
                const r = el.getBoundingClientRect ? el.getBoundingClientRect() : null;
                if (r && cs.position !== 'fixed' && cs.position !== 'sticky' &&
                    r.height >= (window.innerHeight || 0) * 0.92 &&
                    r.width >= (window.innerWidth || 0) * 0.94) {
                    const tag = (el.tagName || '').toLowerCase();
                    if (!INTERACTIVE_PANEL_TAG_RE.test(tag)) return false;
                }
                return true;
            };

            const checkNodeNested = function(el) {
                if (!el || el.nodeType !== 1 || el === document.body || el === document.documentElement) return false;
                const tag = (el.tagName || '').toLowerCase();
                const id = (el.id || '').toLowerCase();
                const cls = typeof el.className === 'string' ? el.className : '';
                if (el.getAttribute) {
                    const role = el.getAttribute('role') || '';
                    if (role === 'slider' || (tag === 'input' && el.type === 'range')) return true;
                    if (role === 'dialog' || el.getAttribute('aria-modal') === 'true') {
                        return isPanelVisible(el, 60);
                    }
                }
                if (INTERACTIVE_PANEL_TAG_RE.test(tag) || id === 'playlist' || id === 'comments' || id === 'panels' ||
                    INNER_SCROLL_CLASS_RE.test(cls)) {
                    if (isPanelVisible(el, 48) || el.scrollHeight > el.clientHeight + 2 || el.scrollTop > 0) {
                        lastTouchedScroller = el;
                        return true;
                    }
                }
                if (el.scrollWidth > el.clientWidth + 8) {
                    const csX = window.getComputedStyle(el);
                    if (csX && (csX.overflowX === 'auto' || csX.overflowX === 'scroll' || csX.overflowX === 'overlay')) {
                        return true;
                    }
                }
                if (isScrollableBox(el, true)) {
                    lastTouchedScroller = el;
                    return true;
                }
                return false;
            };

            const walkNodeChain = function(target) {
                let el = target;
                let depth = 0;
                while (el && el !== document && el !== window && depth < 40) {
                    depth++;
                    if (checkNodeNested(el)) return true;
                    if (el.parentElement) {
                        el = el.parentElement;
                    } else {
                        const root = el.getRootNode && el.getRootNode();
                        el = (root && root.host) ? root.host : null;
                    }
                }
                return false;
            };

            const isPageScrolled = function() {
                return (window.scrollY || 0) > 2 ||
                    !!(document.scrollingElement && document.scrollingElement.scrollTop > 2) ||
                    !!(document.documentElement && document.documentElement.scrollTop > 2) ||
                    !!(document.body && document.body.scrollTop > 2);
            };

            const isNestedScrolling = function(eventOrTarget) {
                try {
                    if (isPageScrolled() || touchInNestedContext || hasOpenOverlayOrPanel()) return true;
                    if ((Date.now() - lastNestedActivityAt) < NESTED_COOLDOWN_MS) return true;
                    if (lastTouchedScroller && lastTouchedScroller.isConnected && lastTouchedScroller.scrollTop > 2) {
                        return true;
                    }
                    if (eventOrTarget && typeof eventOrTarget.composedPath === 'function') {
                        const path = eventOrTarget.composedPath();
                        for (let i = 0; i < path.length; i++) {
                            if (checkNodeNested(path[i])) return true;
                        }
                        return false;
                    }
                    if (eventOrTarget) {
                        return walkNodeChain(eventOrTarget);
                    }
                } catch (_) {}
                return false;
            };

            const scheduleCooldownRecheck = function() {
                if (cooldownTimer) clearTimeout(cooldownTimer);
                cooldownTimer = setTimeout(function() {
                    cooldownTimer = null;
                    pushScrollState(isNestedScrolling(null));
                }, NESTED_COOLDOWN_MS + 60);
            };

            document.addEventListener('touchstart', function(e) {
                if (e.touches && e.touches.length > 1) {
                    touchInNestedContext = true;
                    lastNestedActivityAt = Date.now();
                    pushScrollState(true);
                    return;
                }
                if (lastTouchedScroller && e.target && (!lastTouchedScroller.contains || !lastTouchedScroller.contains(e.target))) {
                    lastTouchedScroller = null;
                }
                const pathNested = isNestedScrolling(e);
                touchInNestedContext = pathNested;
                if (pathNested) {
                    lastNestedActivityAt = Date.now();
                    sendScrollBeat();
                }
                pushScrollState(pathNested);
            }, { capture: true, passive: true });

            document.addEventListener('touchmove', function(e) {
                if (e.touches && e.touches.length > 1) {
                    touchInNestedContext = true;
                    pushScrollState(true);
                    return;
                }
                if (touchInNestedContext) {
                    lastNestedActivityAt = Date.now();
                    sendScrollBeat();
                    pushScrollState(true);
                    return;
                }
                const active = isNestedScrolling(e);
                if (active) {
                    touchInNestedContext = true;
                    lastNestedActivityAt = Date.now();
                }
                pushScrollState(active);
            }, { capture: true, passive: true });

            document.addEventListener('scroll', function(e) {
                const target = e && e.target;
                sendScrollBeat();
                if (target && target !== document && target !== document.documentElement && target !== window) {
                    lastNestedActivityAt = Date.now();
                    if (target !== document.body) {
                        lastTouchedScroller = target;
                    }
                    pushScrollState(true);
                    scheduleCooldownRecheck();
                    return;
                }
                pushScrollState(isNestedScrolling(null));
            }, { capture: true, passive: true });

            const onTouchFinish = function() {
                if (touchInNestedContext) {
                    lastNestedActivityAt = Date.now();
                }
                touchInNestedContext = false;
                scheduleCooldownRecheck();
                setTimeout(function() { pushScrollState(isNestedScrolling(null)); }, 450);
            };
            window.addEventListener('touchend', onTouchFinish, { passive: true });
            window.addEventListener('touchcancel', onTouchFinish, { passive: true });

            const resetScrollState = function() {
                lastTouchedScroller = null;
                touchInNestedContext = false;
                lastNestedActivityAt = 0;
                lastNested = null;
                pushScrollState(isNestedScrolling(null));
            };
            if (window.MutationObserver && document.documentElement) {
                let panelSyncScheduled = false;
                new MutationObserver(function() {
                    if (panelSyncScheduled) return;
                    panelSyncScheduled = true;
                    setTimeout(function() {
                        panelSyncScheduled = false;
                        pushScrollState(isNestedScrolling(null));
                    }, 120);
                }).observe(document.documentElement, {
                    childList: true,
                    subtree: true,
                    attributes: true,
                    attributeFilter: ['visibility', 'hidden', 'aria-hidden', 'open']
                });
            }
            window.addEventListener('pageshow', resetScrollState, { passive: true });
            window.addEventListener('yt-navigate-finish', resetScrollState, { capture: true, passive: true });
            window.addEventListener('hashchange', resetScrollState, { passive: true });
        }
    } catch (_) {}

    // Native PiP surface promotion styles (must run regardless of adblock toggle)
    (function injectCorePipStyles() {
        const pipCss = `
        /* Activity PiP captures the page, not a native video surface.  Promote only
           the active video above the page so a browser toolbar/feed can never become
           the PiP thumbnail. */
        html.fokk-pip-active,
        html.fokk-pip-active body {
            width: 100% !important;
            height: 100% !important;
            margin: 0 !important;
            padding: 0 !important;
            overflow: hidden !important;
            background: #000 !important;
        }
        html.fokk-pip-active video[data-fokk-pip-video="true"] {
            position: fixed !important;
            inset: 0 !important;
            display: block !important;
            width: 100vw !important;
            height: 100vh !important;
            min-width: 100vw !important;
            min-height: 100vh !important;
            max-width: none !important;
            max-height: none !important;
            visibility: visible !important;
            opacity: 1 !important;
            object-fit: contain !important;
            background: #000 !important;
            z-index: 2147483647 !important;
            transform: none !important;
        }
        html.fokk-pip-active [data-fokk-pip-ancestor="true"] {
            width: 100vw !important;
            height: 100vh !important;
            min-width: 100vw !important;
            min-height: 100vh !important;
            overflow: visible !important;
            transform: none !important;
            contain: none !important;
            clip-path: none !important;
        }
        html.fokk-pip-active [data-fokk-pip-hidden="true"] {
            display: none !important;
        }


        `;
        function applyPipCss() {
            if (document.getElementById('__fokk_pip_style')) return;
            const target = document.head || document.documentElement;
            if (!target) return;
            const s = document.createElement('style');
            s.id = '__fokk_pip_style';
            s.textContent = pipCss;
            target.appendChild(s);
        }
        applyPipCss();
        if (document.readyState === 'loading') {
            document.addEventListener('DOMContentLoaded', applyPipCss, { once: true });
            document.addEventListener('readystatechange', applyPipCss);
        }
    })();

    // Fullscreen container support for HTML5 video controls
    if (window.location.hostname.includes('youtube.com')) {
        // Force HTML5 Fullscreen API on player container rather than raw video element
        // This guarantees all player controls (play/pause, timeline, gear, 3-dots, exit fullscreen) remain interactive in fullscreen!
        try {
            delete HTMLVideoElement.prototype.webkitEnterFullscreen;
        } catch (e) {
            try {
                HTMLVideoElement.prototype.webkitEnterFullscreen = function() {
                    const playerContainer = document.getElementById('movie_player') ||
                                            document.querySelector('.html5-video-player, #player');
                    if (playerContainer && typeof playerContainer.requestFullscreen === 'function') {
                        return playerContainer.requestFullscreen();
                    }
                    if (typeof this.requestFullscreen === 'function') {
                        return this.requestFullscreen();
                    }
                };
            } catch (e2) {}
        }

        // YouTube Shorts Support with Unprompted Cold-Boot Auto-Open Guard:
        // YouTube mobile sometimes auto-opens /shorts on cold launch from stale sessionStorage or entry promos.
        // We guard against unprompted cold-boot redirect, but once the user interacts or clicks a Short / Shorts tab,
        // we allow full native YouTube Shorts with swipe reels and real YouTube feel.
        let userHasInteracted = false;
        let userInitiatedShorts = false;

        ['pointerdown', 'touchstart', 'mousedown', 'keydown', 'click'].forEach(function(evt) {
            window.addEventListener(evt, function(e) {
                userHasInteracted = true;
                const target = e.target;
                if (target && target.closest && (
                    target.closest('a[href*="/shorts/"]') ||
                    target.closest('ytm-pivot-bar-item-renderer:nth-child(2)') ||
                    target.closest('[aria-label*="Shorts" i]') ||
                    target.closest('ytm-reel-shelf-renderer') ||
                    target.closest('ytd-reel-shelf-renderer') ||
                    target.closest('ytm-shorts-lockup-view-model') ||
                    target.closest('.ytm-shorts-entry-point')
                )) {
                    userInitiatedShorts = true;
                }
            }, { capture: true, passive: true });
        });

        // Prevent cold-start unprompted auto-opening of Shorts when landing on Home
        try {
            if (window.location.hostname.includes('youtube.com')) {
                const currentPath = window.location.pathname || '';
                if (currentPath === '/' || currentPath === '') {
                    for (let i = sessionStorage.length - 1; i >= 0; i--) {
                        const k = sessionStorage.key(i);
                        if (k && (k.includes('shorts') || k.includes('reel') || k.includes('autonav'))) {
                            sessionStorage.removeItem(k);
                        }
                    }
                }
            }
        } catch (e) {}

        // Hook history.pushState and replaceState ONLY to prevent unprompted auto-routing to Shorts on cold start
        const origPushState = window.history.pushState;
        window.history.pushState = function(state, title, url) {
            if (url && typeof url === 'string' && window.location.hostname.includes('youtube.com')) {
                const isShorts = url.includes('/shorts');
                const isColdHome = (window.location.pathname === '/' || window.location.pathname === '');
                // Only block if cold home boot and user has NOT touched/initiated anything
                if (isShorts && isColdHome && !userHasInteracted && !userInitiatedShorts) {
                    console.warn('[Fokk Shield] Prevented unprompted cold-start auto-jump to Shorts:', url);
                    return;
                }
            }
            return origPushState.apply(this, arguments);
        };

        const origReplaceState = window.history.replaceState;
        window.history.replaceState = function(state, title, url) {
            if (url && typeof url === 'string' && window.location.hostname.includes('youtube.com')) {
                const isShorts = url.includes('/shorts');
                const isColdHome = (window.location.pathname === '/' || window.location.pathname === '');
                if (isShorts && isColdHome && !userHasInteracted && !userInitiatedShorts) {
                    console.warn('[Fokk Shield] Prevented unprompted cold-start auto-jump to Shorts (replaceState):', url);
                    return;
                }
            }
            return origReplaceState.apply(this, arguments);
        };

        // YouTube Shorts Tap-to-Pause Handler
        // Silky smooth single-tap play/pause without opening description drawers,
        // modal dark glass scrims, double-toggling, or locking vertical swipe reels.
        let shortsTouchX = 0, shortsTouchY = 0, shortsTouchTime = 0, shortsMoved = false;
        let shortsTapHandledUntil = 0;
        let shortsLastToggleTime = 0;
        let userExplicitPaused = false;

        function findActiveShortsVideo() {
            const vids = document.querySelectorAll('video');
            const cy = window.innerHeight / 2;
            for (let i = 0; i < vids.length; i++) {
                const v = vids[i];
                const r = v.getBoundingClientRect();
                if (r.top <= cy && r.bottom >= cy && r.height > 100) {
                    return v;
                }
            }
            for (let i = 0; i < vids.length; i++) {
                const v = vids[i];
                const r = v.getBoundingClientRect();
                if (r.top < window.innerHeight && r.bottom > 0 && r.height > 100) {
                    return v;
                }
            }
            return null;
        }

        function tryDismissShortsOverlayScrim(target) {
            if (!target || !target.closest) return false;
            const backdrop = target.closest(
                'tp-yt-iron-overlay-backdrop, .iron-overlay-backdrop, .modal-backdrop, ' +
                '[class*="overlay-backdrop" i], [class*="sheet-backdrop" i], [class*="scrim" i]'
            );
            const sheet = target.closest('ytm-bottom-sheet-renderer, .bottom-sheet-container, .bottom-sheet-layout');
            if (sheet) {
                const sr = sheet.getBoundingClientRect();
                const hasControls = sheet.querySelector('ytm-menu-service-item-renderer, ytm-comment-thread-renderer, ytm-share-panel-renderer, a[href], input, textarea');
                // Only auto-dismiss collapsed/empty bottom-sheet handles that trap the screen
                if (sr.height > 135 || hasControls) return false;
            }
            if (!backdrop && !sheet) return false;
            try {
                if (backdrop) {
                    backdrop.click();
                    backdrop.style.setProperty('pointer-events', 'none', 'important');
                    backdrop.style.setProperty('opacity', '0', 'important');
                    backdrop.removeAttribute('opened');
                }
                document.querySelectorAll('ytm-bottom-sheet-renderer, .bottom-sheet-container, [role="dialog"][aria-modal="true"]').forEach(function(el) {
                    const r = el.getBoundingClientRect();
                    if (r.height <= 140 || el.hasAttribute('hidden')) {
                        el.setAttribute('hidden', '');
                        el.style.setProperty('display', 'none', 'important');
                    }
                });
                if (document.body) {
                    document.body.style.overflow = '';
                    document.body.style.touchAction = '';
                }
                if (document.documentElement) {
                    document.documentElement.style.overflow = '';
                    document.documentElement.style.touchAction = '';
                }
                try {
                    document.dispatchEvent(new KeyboardEvent('keydown', { key: 'Escape', code: 'Escape', keyCode: 27, which: 27, bubbles: true, cancelable: true }));
                } catch (_) {}
            } catch (_) {}
            return true;
        }

        function isInsideShortsInteractivePanel(target) {
            if (!target || !target.closest) return false;
            return !!target.closest(
                'ytm-engagement-panel-section-list-renderer, .engagement-panel-container, .engagement-panel-content, ' +
                'ytm-comment-section-renderer, ytm-comment-thread-renderer, ytm-comment-renderer, ' +
                'ytm-comments-entry-point-header-renderer, [target-id*="comment" i], ' +
                'ytm-bottom-sheet-renderer, .bottom-sheet-container, .bottom-sheet-layout, [role="dialog"]'
            );
        }

        function resetStuckShortsPlaybackRate() {
            try {
                const vids = document.querySelectorAll('video');
                for (let i = 0; i < vids.length; i++) {
                    if (vids[i] && vids[i].playbackRate > 1.01) {
                        vids[i].playbackRate = 1.0;
                    }
                }
            } catch (_) {}
        }

        window.addEventListener('touchstart', function(e) {
            if (!window.location.pathname.includes('/shorts')) return;
            if (isInsideShortsInteractivePanel(e.target)) {
                shortsTouchTime = 0;
                shortsMoved = true;
                return;
            }
            shortsMoved = false;
            if (e.touches && e.touches.length === 1) {
                shortsTouchX = e.touches[0].clientX;
                shortsTouchY = e.touches[0].clientY;
                shortsTouchTime = Date.now();
            }
        }, { capture: true, passive: true });

        window.addEventListener('touchmove', function(e) {
            if (!window.location.pathname.includes('/shorts')) return;
            if (isInsideShortsInteractivePanel(e.target)) {
                shortsMoved = true;
                shortsTapHandledUntil = 0;
                return;
            }
            if (e.touches && e.touches.length === 1) {
                const dx = Math.abs(e.touches[0].clientX - shortsTouchX);
                const dy = Math.abs(e.touches[0].clientY - shortsTouchY);
                if (dx > 12 || dy > 12) {
                    shortsMoved = true;
                    // Never swallow follow-up interactions when user is scrolling/swiping
                    shortsTapHandledUntil = 0;
                }
            }
        }, { capture: true, passive: true });

        window.addEventListener('touchcancel', function() {
            shortsTapHandledUntil = 0;
            shortsMoved = true;
            if (window.location.pathname.includes('/shorts')) {
                setTimeout(resetStuckShortsPlaybackRate, 60);
            }
        }, { capture: true, passive: true });

        window.addEventListener('pointercancel', function() {
            shortsTapHandledUntil = 0;
            if (window.location.pathname.includes('/shorts')) {
                setTimeout(resetStuckShortsPlaybackRate, 60);
            }
        }, { capture: true, passive: true });

        window.addEventListener('popstate', function() {
            shortsTapHandledUntil = 0;
            setTimeout(resetStuckShortsPlaybackRate, 80);
        }, true);
        window.addEventListener('yt-navigate-finish', function() {
            shortsTapHandledUntil = 0;
            if (window.location.pathname.includes('/shorts')) {
                setTimeout(resetStuckShortsPlaybackRate, 120);
            }
        }, true);
        document.addEventListener('click', function(e) {
            if (!window.location.pathname.includes('/shorts')) return;
            const t = e.target;
            if (t && t.closest && (
                t.closest('[aria-label*="Close" i]') ||
                t.closest('[aria-label*="Back" i]') ||
                t.closest('ytm-reel-player-header-renderer button')
            )) {
                shortsTapHandledUntil = 0;
                setTimeout(resetStuckShortsPlaybackRate, 80);
                setTimeout(resetStuckShortsPlaybackRate, 260);
            }
        }, true);

        window.addEventListener('touchend', function(e) {
            if (!window.location.pathname.includes('/shorts')) return;
            if (isInsideShortsInteractivePanel(e.target)) return;
            if (shortsMoved || shortsTouchTime === 0 || !e.changedTouches || e.changedTouches.length !== 1) return;

            const dt = Date.now() - shortsTouchTime;
            const dx = Math.abs(e.changedTouches[0].clientX - shortsTouchX);
            const dy = Math.abs(e.changedTouches[0].clientY - shortsTouchY);

            // Clean tap detection (allow fast taps too, reject drags/long-presses)
            if (dt >= 0 && dt < 450 && dx < 22 && dy < 22) {
                const now = Date.now();
                const target = e.target;

                // If a dark glass backdrop/collapsed sheet handle is trapping the Short, dismiss it immediately.
                if (tryDismissShortsOverlayScrim(target)) {
                    shortsTapHandledUntil = now + 420;
                    shortsLastToggleTime = now;
                    resetStuckShortsPlaybackRate();
                    const activeVideo = findActiveShortsVideo();
                    if (activeVideo && activeVideo.paused) {
                        userExplicitPaused = false;
                        activeVideo.play().catch(function() {});
                    }
                    return;
                }

                if (now - shortsLastToggleTime < 220) {
                    return;
                }

                const hitRoleBtn = target && target.closest ? target.closest('[role="button"]') : null;
                const isSmallRoleBtn = hitRoleBtn && (function() {
                    const br = hitRoleBtn.getBoundingClientRect();
                    return br.width < window.innerWidth * 0.65 && br.height < window.innerHeight * 0.55;
                })();
                // Never intercept real interactive controls (like, comments, share, channel link, subscribe, menus, pivot bar)
                if (target && target.closest && (
                    isSmallRoleBtn ||
                    target.closest('button') ||
                    target.closest('a') ||
                    target.closest('input') ||
                    target.closest('textarea') ||
                    target.closest('ytm-engagement-panel-section-list-renderer') ||
                    target.closest('ytm-menu-service-item-renderer') ||
                    target.closest('.pivot-bar-item-tab') ||
                    target.closest('ytm-pivot-bar-renderer') ||
                    target.closest('.reel-player-overlay-actions') ||
                    target.closest('#comments-button') ||
                    target.closest('.metadata-container') ||
                    target.closest('ytm-reel-player-header-renderer') ||
                    target.closest('.reel-player-header') ||
                    target.closest('[aria-label*="Like" i]') ||
                    target.closest('[aria-label*="Dislike" i]') ||
                    target.closest('[aria-label*="Share" i]') ||
                    target.closest('[aria-label*="Comments" i]') ||
                    target.closest('[aria-label*="Subscribe" i]') ||
                    target.closest('[aria-label*="More" i]')
                )) {
                    return;
                }

                // Do NOT swallow pointerup/mouseup or YouTube's 2x long-press listener stays stuck forever!
                // Only suppress the synthetic trailing click event after toggling play/pause.
                shortsTapHandledUntil = now + 420;
                shortsLastToggleTime = now;

                const activeVideo = findActiveShortsVideo();
                if (activeVideo) {
                    if (activeVideo.playbackRate > 1.01) {
                        activeVideo.playbackRate = 1.0;
                    }
                    if (activeVideo.paused) {
                        userExplicitPaused = false;
                        activeVideo.play().catch(function() {});
                    } else {
                        userExplicitPaused = true;
                        activeVideo.pause();
                    }
                }
                setTimeout(resetStuckShortsPlaybackRate, 120);
            }
        }, { capture: true, passive: true });

        // Only suppress synthetic click immediately following a handled Shorts tap; let pointerup/mouseup through
        // so YouTube ALWAYS releases its 2x hold-speed gesture cleanly.
        window.addEventListener('click', function(e) {
            if (!window.location.pathname.includes('/shorts')) return;
            if (isInsideShortsInteractivePanel(e.target)) return;
            if (Date.now() < shortsTapHandledUntil) {
                if (e.cancelable) e.preventDefault();
                e.stopPropagation();
                e.stopImmediatePropagation();
                shortsTapHandledUntil = 0;
            }
        }, { capture: true, passive: false });

        // Prevent WebView dark selection/context scrim on Shorts video long-press
        window.addEventListener('contextmenu', function(e) {
            if (!window.location.pathname.includes('/shorts')) return;
            const t = e.target;
            if (t && (t.tagName === 'VIDEO' || (t.closest && (t.closest('ytm-reel-video-renderer') || t.closest('#shorts-player') || t.closest('ytm-reel-player-overlay-renderer'))))) {
                if (e.cancelable) e.preventDefault();
            }
        }, { capture: true, passive: false });
    }

    // Preserve active media smoothly across screen-off / home / app-switch transitions
    // without disturbing foreground pages or auth/payment checks.
    const fokkBackgroundMedia = new Set();
    let fokkLastUserMediaGestureAt = 0;
    ['pointerdown', 'touchstart', 'mousedown', 'keydown'].forEach(function(evtName) {
        window.addEventListener(evtName, function() {
            fokkLastUserMediaGestureAt = Date.now();
        }, { capture: true, passive: true });
    });

    const fokkOrigHiddenDesc = Object.getOwnPropertyDescriptor(Document.prototype, 'hidden') ||
        Object.getOwnPropertyDescriptor(document, 'hidden');
    const fokkOrigVisDesc = Object.getOwnPropertyDescriptor(Document.prototype, 'visibilityState') ||
        Object.getOwnPropertyDescriptor(document, 'visibilityState');
    const fokkOrigWebkitHiddenDesc = Object.getOwnPropertyDescriptor(Document.prototype, 'webkitHidden');
    const fokkOrigWebkitVisDesc = Object.getOwnPropertyDescriptor(Document.prototype, 'webkitVisibilityState');
    const fokkOrigHasFocus = Document.prototype.hasFocus;

    function fokkRealDocHidden() {
        try {
            if (fokkOrigHiddenDesc && fokkOrigHiddenDesc.get) {
                return !!fokkOrigHiddenDesc.get.call(document);
            }
            if (fokkOrigVisDesc && fokkOrigVisDesc.get) {
                return fokkOrigVisDesc.get.call(document) === 'hidden';
            }
        } catch (e) {}
        return false;
    }
    window.__fokk_realDocHidden = fokkRealDocHidden;

    function fokkIsBgPrefEnabled() {
        try {
            if (window.FokkMediaBridge && typeof window.FokkMediaBridge.isBackgroundAudioEnabled === 'function') {
                return !!window.FokkMediaBridge.isBackgroundAudioEnabled();
            }
        } catch (e) {}
        return true;
    }
    function fokkAppIsBackgrounded() {
        try {
            if (window.FokkMediaBridge && typeof window.FokkMediaBridge.isAppBackgrounded === 'function') {
                return !!window.FokkMediaBridge.isAppBackgrounded();
            }
        } catch (e) {}
        return false;
    }
    function fokkHasActiveOrArmedMedia() {
        for (const m of fokkBackgroundMedia) {
            if (m && m.isConnected && !m.ended && !m._fokkUserPaused) return true;
        }
        const list = document.querySelectorAll('audio, video');
        for (let i = 0; i < list.length; i++) {
            const m = list[i];
            if (!m || m.ended || m._fokkUserPaused) continue;
            if (!m.paused || (m._fokkWasPlaying && (m.currentTime > 0 || m.readyState >= 1))) return true;
        }
        return false;
    }
    function fokkInBackgroundTransition() {
        if (window.__fokk_is_background) return true;
        if (fokkRealDocHidden()) return true;
        if (fokkAppIsBackgrounded()) return true;
        return false;
    }
    function fokkShouldShieldVisibility() {
        if (!fokkIsBgPrefEnabled()) return false;
        if (window.__fokk_paused_by_focus) return false;
        if (isAnyAuthDomOrPath()) return false;
        if (!fokkInBackgroundTransition()) return false;
        return fokkHasActiveOrArmedMedia();
    }
    function fokkSnapshotLiveMediaToBackground() {
        window.__fokk_is_background = true;
        if (!window.__fokk_bg_started_at) window.__fokk_bg_started_at = Date.now();
        document.querySelectorAll('audio, video').forEach(function(m) {
            if (!m || m.ended || m._fokkUserPaused) return;
            if (!m.paused || (m._fokkWasPlaying && (m.currentTime > 0 || m.readyState >= 1))) {
                m._fokkWasPlaying = true;
                m._fokkUserPaused = false;
                fokkBackgroundMedia.add(m);
            }
        });
    }

    try {
        if (fokkOrigHiddenDesc && fokkOrigHiddenDesc.configurable) {
            Object.defineProperty(Document.prototype, 'hidden', {
                configurable: true,
                get: function() {
                    if (fokkShouldShieldVisibility()) return false;
                    return fokkOrigHiddenDesc.get.call(this);
                }
            });
        }
        if (fokkOrigVisDesc && fokkOrigVisDesc.configurable) {
            Object.defineProperty(Document.prototype, 'visibilityState', {
                configurable: true,
                get: function() {
                    if (fokkShouldShieldVisibility()) return 'visible';
                    return fokkOrigVisDesc.get.call(this);
                }
            });
        }
        if (fokkOrigWebkitHiddenDesc && fokkOrigWebkitHiddenDesc.configurable) {
            Object.defineProperty(Document.prototype, 'webkitHidden', {
                configurable: true,
                get: function() {
                    if (fokkShouldShieldVisibility()) return false;
                    return fokkOrigWebkitHiddenDesc.get.call(this);
                }
            });
        }
        if (fokkOrigWebkitVisDesc && fokkOrigWebkitVisDesc.configurable) {
            Object.defineProperty(Document.prototype, 'webkitVisibilityState', {
                configurable: true,
                get: function() {
                    if (fokkShouldShieldVisibility()) return 'visible';
                    return fokkOrigWebkitVisDesc.get.call(this);
                }
            });
        }
        if (typeof fokkOrigHasFocus === 'function') {
            Document.prototype.hasFocus = function() {
                if (fokkShouldShieldVisibility()) return true;
                return fokkOrigHasFocus.call(this);
            };
        }
    } catch (e) {}

    ['visibilitychange', 'webkitvisibilitychange', 'pagehide', 'freeze'].forEach(function(evtName) {
        const stopIfBackgroundAudio = function(ev) {
            if (!fokkIsBgPrefEnabled() || isAnyAuthDomOrPath()) return;
            if (window.__fokk_paused_by_focus) return;
            if (fokkHasActiveOrArmedMedia() && fokkInBackgroundTransition()) {
                fokkSnapshotLiveMediaToBackground();
                if (typeof ev.stopImmediatePropagation === 'function') ev.stopImmediatePropagation();
            }
        };
        document.addEventListener(evtName, stopIfBackgroundAudio, true);
        window.addEventListener(evtName, stopIfBackgroundAudio, true);
    });
    window.addEventListener('blur', function(ev) {
        if (ev.target !== window) return;
        if (!fokkIsBgPrefEnabled() || isAnyAuthDomOrPath() || window.__fokk_paused_by_focus) return;
        if (fokkHasActiveOrArmedMedia() && fokkInBackgroundTransition()) {
            fokkSnapshotLiveMediaToBackground();
            if (typeof ev.stopImmediatePropagation === 'function') ev.stopImmediatePropagation();
        }
    }, true);

    document.addEventListener('play', function(event) {
        const media = event.target;
        if (media instanceof HTMLMediaElement && !media.ended) {
            media._fokkWasPlaying = true;
            media._fokkUserPaused = false;
            media._fokkFocusPaused = false;
            if (!window.__fokk_is_background && !fokkAppIsBackgrounded()) {
                window.__fokk_paused_by_focus = false;
            } else {
                fokkBackgroundMedia.add(media);
            }
        }
    }, true);

    function fokkTryResumeMediaEl(media) {
        if (!media || media._fokkUserPaused || media.ended || !media.isConnected || window.__fokk_paused_by_focus) return;
        if (!media.paused) return;
        try {
            const p = media.play();
            if (p && typeof p.catch === 'function') p.catch(function() {});
        } catch (e) {}
        if (isYouTube) {
            try {
                const mp = document.getElementById('movie_player');
                if (mp && typeof mp.playVideo === 'function') {
                    mp.playVideo();
                }
            } catch (_) {}
        }
    }

    document.addEventListener('pause', function(event) {
        const media = event.target;
        if (!(media instanceof HTMLMediaElement)) return;
        const bgActive = fokkIsBgPrefEnabled() && !media.ended && fokkInBackgroundTransition();
        if (!bgActive) {
            media._fokkWasPlaying = false;
            media._fokkUserPaused = true;
            fokkBackgroundMedia.delete(media);
            return;
        }
        if (window.__fokk_paused_by_focus || media._fokkUserPaused || !media.isConnected) return;

        // While backgrounded or screen-locked, preserve active playback seamlessly unless a real
        // external call or external music app took over audio output.
        media._fokkWasPlaying = true;
        media._fokkUserPaused = false;
        window.__fokk_is_background = true;
        if (!window.__fokk_bg_started_at) window.__fokk_bg_started_at = Date.now();
        fokkBackgroundMedia.add(media);

        let inCall = false;
        try {
            if (window.FokkMediaBridge && typeof window.FokkMediaBridge.isInCallOrVoiceMode === 'function') {
                inCall = !!window.FokkMediaBridge.isInCallOrVoiceMode();
            }
        } catch (e) {}
        if (inCall) {
            window.__fokk_paused_by_focus = true;
            media._fokkFocusPaused = true;
            try {
                if (window.FokkMediaBridge && typeof window.FokkMediaBridge.notifyFocusLossPaused === 'function') {
                    window.FokkMediaBridge.notifyFocusLossPaused();
                }
            } catch (e) {}
            return;
        }

        const inBgGraceWindow = (Date.now() - (window.__fokk_bg_started_at || 0)) < 2500;
        const isOtherAudioNow = function() {
            try {
                return !!(window.FokkMediaBridge && typeof window.FokkMediaBridge.isExternalAudioPlaying === 'function' && window.FokkMediaBridge.isExternalAudioPlaying());
            } catch (e) { return false; }
        };
        if (isOtherAudioNow()) {
            window.__fokk_paused_by_focus = true;
            media._fokkFocusPaused = true;
            try {
                if (window.FokkMediaBridge && typeof window.FokkMediaBridge.notifyFocusLossPaused === 'function') {
                    window.FokkMediaBridge.notifyFocusLossPaused();
                }
            } catch (e) {}
            return;
        }
        // Immediate smooth recovery (0ms) + gentle retry at 140ms only during the Home/app-switch grace window
        // and only if no external app took audio focus.
        if (inBgGraceWindow) {
            setTimeout(function() {
                if (!fokkIsBgPrefEnabled() || !fokkInBackgroundTransition() || window.__fokk_paused_by_focus || media._fokkUserPaused || media.ended) return;
                if (isOtherAudioNow()) return;
                fokkTryResumeMediaEl(media);
            }, 0);
            setTimeout(function() {
                if (!fokkIsBgPrefEnabled() || !fokkInBackgroundTransition() || window.__fokk_paused_by_focus || media._fokkUserPaused || media.ended) return;
                if (isOtherAudioNow()) return;
                if (media.paused) fokkTryResumeMediaEl(media);
            }, 140);
        }

        // Wait 600ms (past Chromium AudioTrack drain) before attributing a sustained pause to an external app.
        if (!media._fokkExternalAudioTimer) {
            media._fokkExternalAudioTimer = setTimeout(function() {
                media._fokkExternalAudioTimer = null;
                if (!fokkIsBgPrefEnabled() || !fokkInBackgroundTransition() || window.__fokk_paused_by_focus || media._fokkUserPaused || media.ended || !media.paused) {
                    return;
                }
                const anyLocalPlaying = Array.from(document.querySelectorAll('audio, video')).some(function(m) {
                    return m && !m.paused && !m.ended && !m.muted;
                });
                let otherAudioActive = false;
                try {
                    if (!anyLocalPlaying && window.FokkMediaBridge && typeof window.FokkMediaBridge.isExternalAudioAfterDrain === 'function') {
                        otherAudioActive = !!window.FokkMediaBridge.isExternalAudioAfterDrain();
                    } else if (window.FokkMediaBridge && typeof window.FokkMediaBridge.isExternalAudioPlaying === 'function') {
                        otherAudioActive = !!window.FokkMediaBridge.isExternalAudioPlaying();
                    }
                } catch (e) {}
                if (otherAudioActive) {
                    window.__fokk_paused_by_focus = true;
                    media._fokkFocusPaused = true;
                    try {
                        if (window.FokkMediaBridge && typeof window.FokkMediaBridge.notifyFocusLossPaused === 'function') {
                            window.FokkMediaBridge.notifyFocusLossPaused();
                        }
                    } catch (e) {}
                } else {
                    fokkTryResumeMediaEl(media);
                }
            }, 600);
        }
    }, true);

    window.__fokk_setMediaDuck = function(ducked) {
        const applyDuck = function(media) {
            if (!media || media.ended) return;
            try {
                if (ducked) {
                    if (media._fokkOrigVolume === undefined) {
                        media._fokkOrigVolume = typeof media.volume === 'number' ? media.volume : 1.0;
                    }
                    if (!media.muted && media.volume > 0.2) {
                        media.volume = Math.min(media._fokkOrigVolume, 0.18);
                    }
                } else if (media._fokkOrigVolume !== undefined) {
                    media.volume = media._fokkOrigVolume;
                    delete media._fokkOrigVolume;
                }
            } catch (e) {}
        };
        fokkBackgroundMedia.forEach(applyDuck);
        document.querySelectorAll('audio, video').forEach(applyDuck);
    };

    window.__fokk_pauseForFocusLoss = function() {
        window.__fokk_paused_by_focus = true;
        window.__fokk_setMediaDuck(false);
        fokkBackgroundMedia.forEach(function(media) {
            if (!media.ended && !media._fokkUserPaused) {
                media._fokkFocusPaused = true;
                if (!media.paused) {
                    try { media.pause(); } catch (e) {}
                }
            }
        });
        document.querySelectorAll('audio, video').forEach(function(media) {
            if (!media.paused && !media.ended) {
                media._fokkFocusPaused = true;
                try { media.pause(); } catch (e) {}
            }
        });
    };

    window.__fokk_resumeFromFocusGain = function() {
        window.__fokk_paused_by_focus = false;
        const seen = new Set();
        const tryResume = function(media) {
            if (!media || seen.has(media)) return;
            seen.add(media);
            if (media._fokkFocusPaused && !media._fokkUserPaused && !media.ended) {
                media._fokkFocusPaused = false;
                try {
                    const p = media.play();
                    if (p && typeof p.catch === 'function') p.catch(function() {});
                } catch (e) {}
            }
        };
        fokkBackgroundMedia.forEach(tryResume);
        document.querySelectorAll('audio, video').forEach(tryResume);
    };

    window.__fokk_beginBackgroundPlayback = function() {
        window.__fokk_paused_by_focus = false;
        window.__fokk_bg_started_at = Date.now();
        fokkBackgroundMedia.clear();
        document.querySelectorAll('audio, video').forEach(function(media) {
            if (!media.ended && !media._fokkUserPaused && (!media.paused || (media._fokkWasPlaying && media.currentTime > 0))) {
                fokkBackgroundMedia.add(media);
                if (media.paused) {
                    try {
                        const p = media.play();
                        if (p && typeof p.catch === 'function') p.catch(function() {});
                    } catch (e) {}
                }
            }
        });
        window.__fokk_is_background = fokkBackgroundMedia.size > 0;
        return fokkBackgroundMedia.size > 0;
    };
    window.__fokk_prepareBackgroundPlayback = function() {
        if (window.__fokk_paused_by_focus) return true;
        let hasLiveMedia = false;
        window.__fokk_is_background = true;
        Array.from(fokkBackgroundMedia).forEach(function(media) {
            if (!media.isConnected) {
                fokkBackgroundMedia.delete(media);
                return;
            }
            if (media.ended || media._fokkUserPaused) {
                fokkBackgroundMedia.delete(media);
                return;
            }
            hasLiveMedia = true;
            if (media.paused && !media._fokkFocusPaused) {
                const inGrace = (Date.now() - (window.__fokk_bg_started_at || 0)) < 8000;
                const anyLocalNow = Array.from(document.querySelectorAll('audio, video')).some(function(m) {
                    return m && !m.paused && !m.ended && !m.muted;
                });
                let otherAudio = false;
                try {
                    if (!anyLocalNow && window.FokkMediaBridge && typeof window.FokkMediaBridge.isExternalAudioAfterDrain === 'function') {
                        otherAudio = !!window.FokkMediaBridge.isExternalAudioAfterDrain();
                    } else if (window.FokkMediaBridge && typeof window.FokkMediaBridge.isExternalAudioPlaying === 'function') {
                        otherAudio = !!window.FokkMediaBridge.isExternalAudioPlaying();
                    }
                } catch (e) {}
                if (otherAudio) {
                    window.__fokk_paused_by_focus = true;
                    media._fokkFocusPaused = true;
                    try {
                        if (window.FokkMediaBridge && typeof window.FokkMediaBridge.notifyFocusLossPaused === 'function') {
                            window.FokkMediaBridge.notifyFocusLossPaused();
                        }
                    } catch (e) {}
                } else if (inGrace || window.__fokk_is_background) {
                    try {
                        const p = media.play();
                        if (p && typeof p.catch === 'function') p.catch(function() {});
                    } catch (e) {}
                }
            }
        });
        if (!hasLiveMedia) {
            // Re-scan active/loading media so YouTube Mix/Playlist track transitions don't terminate background keep-alive
            const inPlaylist = !!(document.querySelector('ytm-playlist-panel-renderer, ytd-playlist-panel-renderer') ||
                ((window.location && window.location.search) || '').indexOf('list=') !== -1);
            document.querySelectorAll('audio, video').forEach(function(m) {
                if (!m || m._fokkUserPaused) return;
                if (!m.ended && (!m.paused || m._fokkWasPlaying || (inPlaylist && (m.currentSrc || m.src || m.readyState >= 1)))) {
                    fokkBackgroundMedia.add(m);
                    hasLiveMedia = true;
                    if (m.paused && !m._fokkFocusPaused) {
                        try {
                            const p = m.play();
                            if (p && typeof p.catch === 'function') p.catch(function() {});
                        } catch (e) {}
                    }
                }
            });
        }
        return hasLiveMedia;
    };
    window.__fokk_returnToForeground = function() {
        window.__fokk_is_background = false;
        window.__fokk_paused_by_focus = false;
        fokkBackgroundMedia.forEach(function(media) {
            if (media) media._fokkFocusPaused = false;
        });
        document.querySelectorAll('audio, video').forEach(function(media) {
            media._fokkFocusPaused = false;
        });
    };
    window.__fokk_endBackgroundPlayback = function() {
        window.__fokk_paused_by_focus = false;
        fokkBackgroundMedia.forEach(function(media) {
            media._fokkUserPaused = true;
            media._fokkWasPlaying = false;
            media._fokkFocusPaused = false;
        });
        fokkBackgroundMedia.clear();
        window.__fokk_returnToForeground();
    };
    window.__fokk_mediaPlay = function() {
        window.__fokk_paused_by_focus = false;
        window.__fokk_manual_play_at = Date.now();
        const tryPlayEl = function(m) {
            if (!m) return false;
            if (m.currentTime > 0 || m.readyState >= 1 || m._fokkWasPlaying || m.src || m.currentSrc) {
                m._fokkUserPaused = false;
                m._fokkFocusPaused = false;
                if (window.__fokk_is_background) {
                    fokkBackgroundMedia.add(m);
                }
                try { const p = m.play(); if (p && typeof p.catch === 'function') p.catch(function() {}); } catch (e) {}
                return true;
            }
            return false;
        };
        let played = false;
        for (const m of fokkBackgroundMedia) {
            if (tryPlayEl(m)) { played = true; break; }
        }
        if (!played) {
            const list = document.querySelectorAll('video, audio');
            for (let i = 0; i < list.length; i++) {
                if (tryPlayEl(list[i])) { played = true; break; }
            }
        }
        try {
            const mp = document.getElementById('movie_player');
            if (mp && typeof mp.playVideo === 'function') {
                setTimeout(function() {
                    const v = document.querySelector('#movie_player video, video');
                    if (!v || v.paused) {
                        try { mp.playVideo(); } catch (_) {}
                    }
                }, 60);
            }
        } catch (_) {}
        try { if (typeof notifyNativePlayback === 'function') notifyNativePlayback(true, !!document.querySelector('video'), true); } catch (_) {}
    };
    window.__fokk_mediaPause = function() {
        if (typeof window.__fokk_endBackgroundPlayback === 'function') window.__fokk_endBackgroundPlayback();
        document.querySelectorAll('video, audio').forEach(function(m) {
            m._fokkUserPaused = true;
            try { m.pause(); } catch (e) {}
        });
        try {
            const mp = document.getElementById('movie_player');
            if (mp && typeof mp.pauseVideo === 'function') mp.pauseVideo();
        } catch (_) {}
        try { if (typeof notifyNativePlayback === 'function') notifyNativePlayback(false, !!document.querySelector('video'), true); } catch (_) {}
    };
    window.__fokk_mediaSeek = function(sec) {
        const list = document.querySelectorAll('video, audio');
        let target = null;
        for (let i = 0; i < list.length; i++) {
            const m = list[i];
            if (!m.paused || m.currentTime > 0 || m._fokkWasPlaying) {
                target = m;
                break;
            }
        }
        if (!target && list.length > 0) target = list[0];
        if (target) {
            try {
                const dur = isFinite(target.duration) && target.duration > 0 ? target.duration : (target.currentTime + Math.max(0, sec) + 30);
                target.currentTime = Math.min(dur, Math.max(0, (target.currentTime || 0) + sec));
            } catch (e) {}
            try { if (typeof notifyNativePlayback === 'function') notifyNativePlayback(!target.paused && !target.ended, target.tagName === 'VIDEO', true); } catch (_) {}
        }
    };
    window.__fokk_mediaSeekTo = function(targetSec) {
        const list = document.querySelectorAll('video, audio');
        let target = null;
        for (let i = 0; i < list.length; i++) {
            const m = list[i];
            if (!m.paused || m.currentTime > 0 || m._fokkWasPlaying) {
                target = m;
                break;
            }
        }
        if (!target && list.length > 0) target = list[0];
        if (target) {
            try {
                const dur = isFinite(target.duration) && target.duration > 0 ? target.duration : Math.max(0, targetSec);
                target.currentTime = Math.min(dur, Math.max(0, targetSec));
            } catch (e) {}
            try { if (typeof notifyNativePlayback === 'function') notifyNativePlayback(!target.paused && !target.ended, target.tagName === 'VIDEO', true); } catch (_) {}
        }
    };
    window.__fokk_advancePlaylistOrQueue = function() {
        try {
            const mp = document.getElementById('movie_player');
            if (mp && typeof mp.nextVideo === 'function') {
                mp.nextVideo();
                return true;
            }
            const nextBtn = document.querySelector(
                '.ytp-next-button, .icon-player-next, button[aria-label*="Next video" i], button[aria-label="Next" i], [aria-label*="Next track" i]'
            );
            if (nextBtn) {
                const ncs = getComputedStyle(nextBtn);
                if (ncs.display !== 'none' && ncs.visibility !== 'hidden' && nextBtn.getAttribute('aria-disabled') !== 'true') {
                    nextBtn.click();
                    return true;
                }
            }
            const panels = document.querySelectorAll('ytm-playlist-panel-renderer, ytd-playlist-panel-renderer');
            for (let pi = 0; pi < panels.length; pi++) {
                const items = Array.from(panels[pi].querySelectorAll(
                    'ytm-playlist-panel-video-renderer, ytd-playlist-panel-video-renderer'
                ));
                if (items.length === 0) continue;
                const selIdx = items.findIndex(function(it) {
                    return it.hasAttribute('selected') || it.getAttribute('aria-selected') === 'true' ||
                        !!it.querySelector('[selected], [aria-selected="true"]');
                });
                const nextItem = (selIdx >= 0 && selIdx + 1 < items.length) ? items[selIdx + 1] : null;
                const nextLink = nextItem && (nextItem.querySelector('a[href*="/watch"]') || nextItem);
                if (nextLink && typeof nextLink.click === 'function') {
                    nextLink.click();
                    return true;
                }
            }
        } catch (_) {}
        return false;
    };
    document.addEventListener('ended', function(ev) {
        const m = ev && ev.target;
        if (!(m instanceof HTMLMediaElement)) return;
        if (!window.__fokk_is_background || window.__fokk_paused_by_focus || m._fokkUserPaused) return;
        if (!isYouTube) return;
        const hasQueue = !!document.querySelector('ytm-playlist-panel-renderer, ytd-playlist-panel-renderer') ||
            ((window.location && window.location.search) || '').indexOf('list=') !== -1;
        if (!hasQueue) return;
        setTimeout(function() {
            if (!window.__fokk_is_background || window.__fokk_paused_by_focus || m._fokkUserPaused) return;
            if (m.ended) {
                window.__fokk_advancePlaylistOrQueue();
            }
        }, 700);
    }, true);


    // Play-Store-safe audio reload guard: unmutes regular video playback after page refresh if WebView auto-muted it,
    // without touching video ads, forcing currentTime jumps, changing playbackRate, or clicking player controls.
    function restoreYouTubeAudioOnResume() {
        try {
            if (fokkRealDocHidden() || window.__fokkUserMuted) return;
            const player = document.querySelector('.html5-video-player, #movie_player');
            if (!player) return;
            const adOverlayPresent = !!player.querySelector(
                '.ytp-ad-player-overlay, .ytp-ad-player-overlay-layout, .ytp-ad-preview-container, ' +
                '.ytp-skip-ad-button, .ytp-ad-skip-button, .ytp-ad-skip-button-modern'
            );
            if (player.classList.contains('ad-showing') ||
                player.classList.contains('ad-interrupting') ||
                adOverlayPresent) {
                return;
            }
            const vid = player.querySelector('video');
            if (vid && !vid.paused && vid.muted && vid.currentTime > 0.25) {
                try {
                    vid.muted = false;
                    if (vid.volume < 0.05) vid.volume = 1;
                } catch (_) {}
            }
        } catch (_) {}
    }


    if (isYouTube) {
        window.__fokkUserMuted = false;
        document.addEventListener('click', function(e) {
            try {
                const btn = e.target && e.target.closest ? e.target.closest(
                    '.ytp-mute-button, button.ytm-mute-button, button[aria-label*="Mute" i], button[aria-label*="Unmute" i]'
                ) : null;
                if (btn) {
                    const label = (btn.getAttribute('aria-label') || btn.getAttribute('data-title-no-tooltip') || '').toLowerCase();
                    if (label.includes('unmute')) {
                        window.__fokkUserMuted = false;
                    } else if (label.includes('mute')) {
                        window.__fokkUserMuted = true;
                    }
                }
            } catch (_) {}
        }, { capture: true, passive: true });

        ['playing', 'loadedmetadata'].forEach(function(evtName) {
            window.addEventListener(evtName, function() {
                if (!fokkRealDocHidden()) restoreYouTubeAudioOnResume();
            }, { capture: true, passive: true });
        });
        document.addEventListener('visibilitychange', function() {
            if (!fokkRealDocHidden()) restoreYouTubeAudioOnResume();
        }, { passive: true });
        window.addEventListener('yt-navigate-finish', function() {
            if (!fokkRealDocHidden()) restoreYouTubeAudioOnResume();
        }, { capture: true, passive: true });
        window.addEventListener('yt-page-data-updated', function() {
            if (!fokkRealDocHidden()) restoreYouTubeAudioOnResume();
        }, { capture: true, passive: true });
        window.addEventListener('popstate', function() {
            if (!fokkRealDocHidden()) restoreYouTubeAudioOnResume();
        }, { capture: true, passive: true });
    }

    // =========================================================================
    // Media Playback State Reporter & native PiP coordination
    // =========================================================================
    function findActiveVideoForPip() {
        const videos = Array.from(document.querySelectorAll('video'));
        return videos.sort(function(a, b) {
            const aScore = (!a.paused && !a.ended ? 100000000 : 0) + (a.videoWidth * a.videoHeight);
            const bScore = (!b.paused && !b.ended ? 100000000 : 0) + (b.videoWidth * b.videoHeight);
            return bScore - aScore;
        })[0] || null;
    }

    window.__fokk_enter_pip_view = function() {
        const video = findActiveVideoForPip();
        if (!video || video.paused || video.ended || !document.body) return false;
        document.documentElement.classList.add('fokk-pip-active');
        video.setAttribute('data-fokk-pip-video', 'true');
        // Keep the video in place so React players continue to own it, and hide
        // siblings at each level of its ancestor chain. Hiding only body children
        // leaves menus and captions visible on sites that render everything under
        // one root node.
        let branch = video;
        while (branch && branch.parentElement && branch.parentElement !== document.body) {
            const parent = branch.parentElement;
            Array.from(parent.children).forEach(function(node) {
                if (node !== branch && !/^(SCRIPT|STYLE|LINK)$/i.test(node.tagName)) {
                    node.setAttribute('data-fokk-pip-hidden', 'true');
                }
            });
            parent.setAttribute('data-fokk-pip-ancestor', 'true');
            branch = parent;
        }
        if (branch && branch.parentElement === document.body) {
            Array.from(document.body.children).forEach(function(node) {
                if (node !== branch && !/^(SCRIPT|STYLE|LINK)$/i.test(node.tagName)) {
                    node.setAttribute('data-fokk-pip-hidden', 'true');
                }
            });
        }
        window.dispatchEvent(new Event('resize'));
        return true;
    };

    window.__fokk_exit_pip_view = function() {
        document.documentElement.classList.remove('fokk-pip-active');
        document.querySelectorAll('[data-fokk-pip-video]').forEach(function(video) {
            video.removeAttribute('data-fokk-pip-video');
        });
        document.querySelectorAll('[data-fokk-pip-hidden]').forEach(function(node) {
            node.removeAttribute('data-fokk-pip-hidden');
        });
        document.querySelectorAll('[data-fokk-pip-ancestor]').forEach(function(node) {
            node.removeAttribute('data-fokk-pip-ancestor');
        });
        window.dispatchEvent(new Event('resize'));
    };

    let lastNativeProgressReportMs = 0;
    let lastNativeReportedPlayState = null;

    function resolveMediaDetailsForHost(activeMedia) {
        let title = (document.title || '').replace(/\s*[-–|]\s*(YouTube|Spotify|SoundCloud)\s*$/i, '').trim();
        let artist = '';
        let artworkUrl = '';
        try {
            const msMeta = (navigator.mediaSession && navigator.mediaSession.metadata) ? navigator.mediaSession.metadata : null;
            if (msMeta) {
                if (msMeta.title) title = String(msMeta.title).trim();
                if (msMeta.artist) artist = String(msMeta.artist).trim();
                if (Array.isArray(msMeta.artwork) && msMeta.artwork.length > 0) {
                    const sortedArt = msMeta.artwork.slice().sort(function(a, b) {
                        const sa = parseInt((a && a.sizes ? a.sizes : '0').split('x')[0], 10) || 0;
                        const sb = parseInt((b && b.sizes ? b.sizes : '0').split('x')[0], 10) || 0;
                        return sb - sa;
                    });
                    if (sortedArt[0] && sortedArt[0].src) artworkUrl = String(sortedArt[0].src).trim();
                }
            }
        } catch (_) {}

        try {
            const ytTitle = document.querySelector('h1.ytd-watch-metadata, h1.title, .slim-video-information-title, ytm-slim-video-metadata-renderer .title, .reel-player-overlay-main-content .yt-core-attributed-string');
            if (ytTitle && ytTitle.textContent && ytTitle.textContent.trim().length > 1) {
                title = ytTitle.textContent.trim();
            }
            if (!artist) {
                const ownerEl = document.querySelector('ytd-channel-name #text, ytm-slim-owner-renderer .slim-owner-channel-name, .slim-owner-channel-name');
                if (ownerEl && ownerEl.textContent) artist = ownerEl.textContent.trim();
            }
        } catch (_) {}

        try {
            const loc = window.location ? window.location.href : '';
            const ytIdMatch = loc.match(/(?:[?&]v=|\/shorts\/|youtu\.be\/)([A-Za-z0-9_-]{11})/);
            if (ytIdMatch && ytIdMatch[1]) {
                if (!artworkUrl || artworkUrl.indexOf('i.ytimg.com') === -1) {
                    artworkUrl = 'https://i.ytimg.com/vi/' + ytIdMatch[1] + '/hqdefault.jpg';
                }
            }
            if (!artworkUrl) {
                if (activeMedia && activeMedia.poster && activeMedia.poster.indexOf('http') === 0) {
                    artworkUrl = activeMedia.poster;
                } else {
                    const og = document.querySelector('meta[property="og:image"], meta[name="twitter:image"]');
                    if (og && og.content && og.content.indexOf('http') === 0) {
                        artworkUrl = og.content.trim();
                    }
                }
            }
        } catch (_) {}

        return { title: title, artist: artist, artworkUrl: artworkUrl };
    }

    function notifyNativePlayback(isPlaying, hasActiveVideo, forceImmediate) {
        try {
            const nowMs = Date.now();
            if (!forceImmediate && lastNativeReportedPlayState === isPlaying && (nowMs - lastNativeProgressReportMs < 1100)) {
                return;
            }
            lastNativeProgressReportMs = nowMs;
            lastNativeReportedPlayState = isPlaying;

            const allMedia = Array.from(document.querySelectorAll('video, audio'));
            const activeMedia = allMedia.find(function(m) { return !m.paused && !m.ended; })
                || allMedia.find(function(m) { return m._fokkWasPlaying && m.currentTime > 0; })
                || allMedia.find(function(m) { return m.currentTime > 0; })
                || allMedia[0]
                || null;

            const posMs = (activeMedia && isFinite(activeMedia.currentTime)) ? Math.max(0, Math.round(activeMedia.currentTime * 1000)) : -1;
            const durMs = (activeMedia && isFinite(activeMedia.duration) && activeMedia.duration > 0) ? Math.round(activeMedia.duration * 1000) : 0;
            const info = resolveMediaDetailsForHost(activeMedia);

            const isMutedNow = !activeMedia || !!activeMedia.muted || activeMedia.volume < 0.02;
            const bridge = window.FokkMediaBridge || window.FokkShieldBridge;
            if (bridge) {
                if (typeof bridge.reportMediaMuted === 'function') {
                    bridge.reportMediaMuted(isMutedNow);
                }
                if (typeof bridge.reportMediaPlaybackState === 'function') {
                    bridge.reportMediaPlaybackState(isPlaying, hasActiveVideo, info.title, info.artist, posMs, durMs, info.artworkUrl);
                } else if (typeof bridge.reportMediaPlayback === 'function') {
                    bridge.reportMediaPlayback(isPlaying, hasActiveVideo, info.title);
                } else if (typeof bridge.onMediaPlaybackChanged === 'function') {
                    bridge.onMediaPlaybackChanged(isPlaying, hasActiveVideo);
                }
            }
        } catch (e) {}
    }


    function hookMediaPlayback(media) {
        if (!media || media.__fokk_hooked) return;
        media.__fokk_hooked = true;

        let pendingState = false;
        let forceNextPush = false;
        const updateState = function(immediate) {
            if (immediate === true) forceNextPush = true;
            if (pendingState) return;
            pendingState = true;
            requestAnimationFrame(function() {
                const isForced = forceNextPush;
                pendingState = false;
                forceNextPush = false;
                const playingMedia = Array.from(document.querySelectorAll('audio, video'))
                    .filter(function(item) { return !item.paused && !item.ended; });
                const isPlaying = playingMedia.length > 0;
                const hasActiveVideo = playingMedia.some(function(item) {
                    return item.tagName === 'VIDEO' && item.currentTime > 0;
                });
                notifyNativePlayback(isPlaying, hasActiveVideo, isForced);
            });
        };

        media.addEventListener('play', function() { updateState(true); });
        media.addEventListener('playing', function() { updateState(true); });
        media.addEventListener('pause', function() { updateState(true); });
        media.addEventListener('ended', function() { updateState(true); });
        media.addEventListener('emptied', function() { updateState(true); });
        media.addEventListener('seeking', function() { updateState(true); });
        media.addEventListener('seeked', function() { updateState(true); });
        media.addEventListener('durationchange', function() { updateState(true); });
        media.addEventListener('loadedmetadata', function() { updateState(true); });
        media.addEventListener('volumechange', function() { updateState(true); });
        media.addEventListener('timeupdate', function() { updateState(false); });

        if (!media.paused && !media.ended) {
            updateState();
        }
    }
    const hookVideoPlayback = hookMediaPlayback;

    try {
        const origMediaPlay = HTMLMediaElement.prototype.play;
        HTMLMediaElement.prototype.play = function() {
            hookMediaPlayback(this);
            return origMediaPlay.apply(this, arguments);
        };
    } catch (e) {}

    window.__fokk_hookMediaPlayback = hookMediaPlayback;
    if (document.readyState === 'loading') {
        document.addEventListener('DOMContentLoaded', function() {
            document.querySelectorAll('video, audio').forEach(hookMediaPlayback);
        }, { once: true });
    } else {
        document.querySelectorAll('video, audio').forEach(hookMediaPlayback);
    }
    document.addEventListener('loadedmetadata', function(e) {
        if (e && e.target instanceof HTMLMediaElement) hookMediaPlayback(e.target);
    }, true);

    // =========================================================================
    // 1B. PLAY-STORE-SAFE NAV BAR CLEARANCE + SCROLL SYNC + YOUTUBE GLASS UI
    // Pure layout/backdrop styling only (zero player/ad/stream tampering).
    // =========================================================================
    (function installEdgeToEdgeAndDockGuard() {
        try {
            if (window.self !== window.top) return;

            var dockScanTimer = null;
            var dockStyleId = '__fokk_bottom_dock_guard';
            var safeEnvProbe = null;

            function injectDockGuardStyles() {
                if (!isYouTube) return;
                if (document.getElementById(dockStyleId)) return;
                var style = document.createElement('style');
                style.id = dockStyleId;
                style.textContent =
                    'html [data-fokk-nav-clear="1"],' +
                    'html ytm-pivot-bar-renderer {' +
                    '  will-change: translate, transform !important;' +
                    '  backface-visibility: hidden !important;' +
                    '  -webkit-backface-visibility: hidden !important;' +
                    '  transition: translate 0.14s cubic-bezier(0.22, 1, 0.36, 1), transform 0.14s cubic-bezier(0.22, 1, 0.36, 1) !important;' +
                    '}' +
                    'html.fokk-needs-nav-clear [data-fokk-nav-clear="1"] {' +
                    '  translate: 0 calc(-1 * var(--fokk-safe-bottom, 0px)) !important;' +
                    '}' +
                    'html.fokk-needs-nav-clear.fokk-locked-viewport-shell,' +
                    'html.fokk-needs-nav-clear.fokk-locked-viewport-shell body {' +
                    '  box-sizing: border-box !important;' +
                    '  padding-bottom: var(--fokk-safe-bottom, 0px) !important;' +
                    '}' +
                    'body {' +
                    '  scroll-padding-bottom: calc(96px + var(--fokk-safe-bottom, 0px)) !important;' +
                    '}';
                (document.head || document.documentElement).appendChild(style);
            }

            function readSafeBottomPx() {
                var html = document.documentElement;
                if (!html) return 0;
                var cs = getComputedStyle(html);
                return parseFloat(cs.getPropertyValue('--fokk-safe-bottom') || '0') || 0;
            }

            function probeEnvSafeBottom() {
                try {
                    if (!document.body) return 0;
                    if (!safeEnvProbe || !safeEnvProbe.isConnected) {
                        safeEnvProbe = document.createElement('div');
                        safeEnvProbe.id = '__fokk_env_probe';
                        safeEnvProbe.style.cssText =
                            'position:fixed;bottom:0;left:0;width:1px;height:env(safe-area-inset-bottom,0px);' +
                            'visibility:hidden;pointer-events:none;z-index:-1;';
                        document.body.appendChild(safeEnvProbe);
                    }
                    return parseFloat(getComputedStyle(safeEnvProbe).height || '0') || 0;
                } catch (_) {
                    return 0;
                }
            }

            function scanAndLiftBottomControls() {
                try {
                    if (!isYouTube) return;
                    injectDockGuardStyles();
                    var html = document.documentElement;
                    var body = document.body;
                    if (!html || !body) return;

                    var safeBottomPx = readSafeBottomPx();
                    var envBottomPx = probeEnvSafeBottom();
                    var needsNavClear = (safeBottomPx > 1) && (envBottomPx <= 1);
                    html.classList.toggle('fokk-needs-nav-clear', needsNavClear);

                    var htmlCs = getComputedStyle(html);
                    var bodyCs = getComputedStyle(body);
                    var isLockedShell = !isYouTube &&
                        (htmlCs.overflowY === 'hidden' || bodyCs.overflowY === 'hidden') &&
                        html.scrollHeight <= (window.innerHeight + 8);
                    html.classList.toggle('fokk-locked-viewport-shell', isLockedShell);

                    var prevCleared = document.querySelectorAll('[data-fokk-nav-clear="1"], [data-fokk-lifted="1"]');
                    for (var p = 0; p < prevCleared.length; p++) {
                        var pe = prevCleared[p];
                        if (pe.hasAttribute('data-fokk-lifted')) {
                            pe.removeAttribute('data-fokk-lifted');
                        }
                        if (pe.getAttribute('data-fokk-nav-clear') === '1') {
                            if (!needsNavClear) {
                                pe.removeAttribute('data-fokk-nav-clear');
                            } else {
                                var pcs = getComputedStyle(pe);
                                var pr = pe.getBoundingClientRect();
                                if ((pcs.position !== 'fixed' && pcs.position !== 'sticky') ||
                                    pcs.display === 'none' || pr.height > 175) {
                                    pe.removeAttribute('data-fokk-nav-clear');
                                }
                            }
                        }
                    }

                    if (!needsNavClear || window.innerHeight <= 0) return;

                    var vh = window.innerHeight;
                    var vw = window.innerWidth || 360;
                    var dangerTop = vh - safeBottomPx + 2;
                    var seen = new Set();
                    var candidateList = [];

                    function collectFixedCandidate(node) {
                        var cur = node;
                        for (var d = 0; d < 8 && cur && cur !== html && cur !== body; d++) {
                            if (!seen.has(cur)) {
                                seen.add(cur);
                                candidateList.push(cur);
                            }
                            if (cur.parentElement) {
                                cur = cur.parentElement;
                            } else {
                                var root = cur.getRootNode && cur.getRootNode();
                                cur = (root && root.host) ? root.host : null;
                            }
                        }
                    }

                    // 1. Hit-test bottom navigation band to catch fixed bottom bars & FABs.
                    if (typeof document.elementsFromPoint === 'function') {
                        var sampleXs = [vw * 0.2, vw * 0.5, vw * 0.85];
                        var sampleYs = [vh - 10, vh - Math.max(24, Math.min(safeBottomPx, 72))];
                        for (var xi = 0; xi < sampleXs.length; xi++) {
                            for (var yi = 0; yi < sampleYs.length; yi++) {
                                if (sampleYs[yi] < 0) continue;
                                var hits = document.elementsFromPoint(sampleXs[xi], sampleYs[yi]);
                                for (var hi = 0; hi < hits.length && hi < 8; hi++) {
                                    collectFixedCandidate(hits[hi]);
                                }
                            }
                        }
                    }

                    // 2. Supplement with semantic bottom bars & navigation containers.
                    var queried = document.querySelectorAll(
                        '.playlist-controls, ' +
                        'ytm-miniplayer-bar-renderer, ytm-bottom-ui-container, tp-yt-paper-toast, ' +
                        'footer, nav, [role="toolbar"], [role="navigation"], [role="tablist"], ' +
                        '[role="contentinfo"], [data-testid="BottomBar"], ' +
                        '[class*="bottom-bar" i], [class*="sticky-footer" i]'
                    );
                    for (var q = 0; q < queried.length && q < 150; q++) {
                        if (!seen.has(queried[q])) {
                            seen.add(queried[q]);
                            candidateList.push(queried[q]);
                        }
                    }

                    for (var i = 0; i < candidateList.length; i++) {
                        var el = candidateList[i];
                        if (!el || el === html || el === body) continue;
                        if (el.id && el.id.indexOf('__fokk') === 0) continue;
                        if (el.tagName && el.tagName.toLowerCase() === 'ytm-pivot-bar-renderer') continue;
                        if (isYouTube && el.closest && el.closest('ytm-playlist-panel-renderer, ytm-engagement-panel-section-list-renderer, .watch-playlist-panel')) continue;
                        if (el.parentElement && el.parentElement.closest('[data-fokk-nav-clear="1"]')) continue;

                        var cs = getComputedStyle(el);
                        if (cs.position !== 'fixed' && cs.position !== 'sticky') continue;
                        if (cs.display === 'none' || cs.visibility === 'hidden' || parseFloat(cs.opacity || '1') < 0.05) continue;

                        var r = el.getBoundingClientRect();
                        if (r.width < 36 || r.height < 22 || r.height > 175) continue;

                        var already = el.getAttribute('data-fokk-nav-clear') === '1';
                        var baseBottom = r.bottom + (already ? safeBottomPx : 0);
                        var baseTop = r.top + (already ? safeBottomPx : 0);

                        if (baseBottom > dangerTop && baseTop >= (vh - 200) && baseTop <= vh) {
                            var childCleared = el.querySelectorAll('[data-fokk-nav-clear="1"]');
                            for (var c = 0; c < childCleared.length; c++) {
                                childCleared[c].removeAttribute('data-fokk-nav-clear');
                            }
                            el.setAttribute('data-fokk-nav-clear', '1');
                        } else if (already) {
                            el.removeAttribute('data-fokk-nav-clear');
                        }
                    }
                } catch (_) {}
            }

            // The native bridge calls __fokkSyncNavClearance after every inset update.
            // Re-scan only when the safe-bottom value changed or a DOM change asks for it,
            // so long social feeds do not run a full DOM scan on every scroll frame.
            var lastScannedSafeBottom = -1;
            var scanHasRun = false;
            var lastTouchMoveAt = 0;
            document.addEventListener('touchmove', function() {
                lastTouchMoveAt = Date.now();
            }, { capture: true, passive: true });

            function runBottomControlScan() {
                if (dockScanTimer) return;
                dockScanTimer = requestAnimationFrame(function() {
                    dockScanTimer = null;
                    scanAndLiftBottomControls();
                });
            }

            window.__fokkScanBottomControls = function(force) {
                if (!isYouTube) return;
                var sb = readSafeBottomPx();
                if (!force && scanHasRun && Math.abs(sb - lastScannedSafeBottom) < 0.5) return;
                lastScannedSafeBottom = sb;
                scanHasRun = true;
                runBottomControlScan();
            };
            window.__fokkSyncNavClearance = function() {
                if (!isYouTube) return;
                window.__fokkScanBottomControls(false);
            };

            if (isYouTube) {
                if (document.readyState === 'loading') {
                    document.addEventListener('DOMContentLoaded', function() { window.__fokkScanBottomControls(true); }, { once: true });
                } else {
                    window.__fokkScanBottomControls(true);
                }
                var dockResizeTimer = null;
                window.addEventListener('resize', function() {
                    if (dockResizeTimer) clearTimeout(dockResizeTimer);
                    dockResizeTimer = setTimeout(function() {
                        dockResizeTimer = null;
                        window.__fokkScanBottomControls(true);
                    }, 140);
                }, { passive: true });
                setTimeout(function() { window.__fokkScanBottomControls(true); }, 500);
                setTimeout(function() { window.__fokkScanBottomControls(true); }, 1400);

                var dockObsTimer = null;
                var dockObserver = new MutationObserver(function() {
                    if (readSafeBottomPx() <= 1) return;
                    if (dockObsTimer) return;
                    dockObsTimer = setTimeout(function() {
                        dockObsTimer = null;
                        if (Date.now() - lastTouchMoveAt < 220) return;
                        if (dockResizeTimer) return;
                        window.__fokkScanBottomControls(true);
                    }, 420);
                });
                dockObserver.observe(document.documentElement, { childList: true, subtree: true });
            }

            // Sync inner container & touch scroll gestures with native command pill hide/show.
            // One signal per direction change, so the bar can hide and reveal in the same swipe.
            var touchStartY = 0;
            var touchStartX = 0;
            var lastTouchY = 0;
            var touchDir = 0;
            var touchAccum = 0;
            var touchHorizontal = false;
            var MIN_DIRECTION_STEP = 44;
            function findScrollParentTop(target) {
                var node = target;
                while (node && node !== document && node !== document.body && node !== document.documentElement) {
                    if (node.scrollTop > 0) return node.scrollTop;
                    node = node.parentElement;
                }
                return 0;
            }
            function sendChromeScrollGesture(direction, target) {
                if (!window.FokkShieldBridge || typeof window.FokkShieldBridge.onPageScrollGesture !== 'function') return;
                if (direction < 0) {
                    var atTop = (window.scrollY || 0) <= 6 && findScrollParentTop(target) <= 6;
                    if (atTop) return;
                }
                try { window.FokkShieldBridge.onPageScrollGesture(direction); } catch (_) {}
            }
            document.addEventListener('touchstart', function(e) {
                if (!e.touches || e.touches.length !== 1) return;
                touchStartX = e.touches[0].clientX;
                touchStartY = e.touches[0].clientY;
                lastTouchY = touchStartY;
                touchDir = 0;
                touchAccum = 0;
                touchHorizontal = false;
            }, { capture: true, passive: true });

            document.addEventListener('touchmove', function(e) {
                if (!e.touches || e.touches.length !== 1) return;
                if (touchHorizontal) return;
                if (e.target && e.target.closest && e.target.closest(
                    'ytm-feed-filter-chip-bar-renderer, ytm-chip-cloud-renderer, .chip-bar-container, [role="tablist"], [role="slider"], input[type="range"]'
                )) return;
                if (window.location.pathname.includes('/shorts') && e.target && e.target.closest && e.target.closest(
                    'ytm-engagement-panel-section-list-renderer, .engagement-panel-container, .engagement-panel-content, ytm-comment-section-renderer, ytm-bottom-sheet-renderer, [role="dialog"]'
                )) return;
                var x = e.touches[0].clientX;
                var y = e.touches[0].clientY;
                var totalDx = Math.abs(x - touchStartX);
                var totalDy = Math.abs(y - touchStartY);
                if (totalDx > 14 && totalDx > totalDy * 1.25) {
                    touchHorizontal = true;
                    touchDir = 0;
                    touchAccum = 0;
                    return;
                }
                var step = lastTouchY - y; // positive = finger moves up = page scrolls down
                lastTouchY = y;
                if (Math.abs(step) > 64) step = step > 0 ? 64 : -64;
                var dir = step > 0 ? 1 : (step < 0 ? -1 : 0);
                if (dir === 0) return;
                if (touchDir === 0) {
                    touchAccum += step;
                    if (Math.abs(touchAccum) < MIN_DIRECTION_STEP) return;
                    touchDir = touchAccum > 0 ? 1 : -1;
                    touchAccum = 0;
                    sendChromeScrollGesture(touchDir, e.target);
                } else if (dir === touchDir) {
                    touchAccum = 0;
                } else {
                    touchAccum += step;
                    if (touchAccum <= -MIN_DIRECTION_STEP && touchDir === 1) {
                        touchDir = -1;
                        touchAccum = 0;
                        sendChromeScrollGesture(-1, e.target);
                    } else if (touchAccum >= MIN_DIRECTION_STEP && touchDir === -1) {
                        touchDir = 1;
                        touchAccum = 0;
                        sendChromeScrollGesture(1, e.target);
                    }
                }
            }, { capture: true, passive: true });

            if (!isYouTube) return;

            var lastYtHref = window.location.href;
            var ytLayoutTimer = null;

            function readSafeTopPx() {
                var html = document.documentElement;
                if (!html) return 0;
                return parseFloat(getComputedStyle(html).getPropertyValue('--fokk-safe-top') || '0') || 0;
            }

            // TrustedHTML-safe SVG chevron (no innerHTML, so YouTube Trusted Types CSP never blocks creation).
            function buildDownChevronSvg() {
                var ns = 'http://www.w3.org/2000/svg';
                var svg = document.createElementNS(ns, 'svg');
                svg.setAttribute('width', '20');
                svg.setAttribute('height', '20');
                svg.setAttribute('viewBox', '0 0 24 24');
                svg.setAttribute('fill', 'none');
                svg.setAttribute('stroke', 'currentColor');
                svg.setAttribute('stroke-width', '2.3');
                svg.setAttribute('stroke-linecap', 'round');
                svg.setAttribute('stroke-linejoin', 'round');
                svg.setAttribute('aria-hidden', 'true');
                var path = document.createElementNS(ns, 'path');
                path.setAttribute('d', 'M6 9l6 6 6-6');
                svg.appendChild(path);
                return svg;
            }

            function isYtPlayerControlsOverlayVisible() {
                try {
                    var playerRoot = document.querySelector('#player-container-id, ytm-player#player-container-id, #movie_player, .html5-video-player');
                    if (!playerRoot) return true;
                    var mobileOverlay = document.getElementById('player-control-overlay') ||
                        playerRoot.querySelector('ytm-custom-control, .player-controls-background-container, .player-controls-content') ||
                        document.querySelector('#player-control-overlay, ytm-custom-control');
                    var hasFadeIn = !!(mobileOverlay && mobileOverlay.classList && mobileOverlay.classList.contains('fadein'));
                    var overlayExplicitlyHidden = false;
                    if (mobileOverlay) {
                        var ocs = getComputedStyle(mobileOverlay);
                        if (mobileOverlay.classList.contains('fadeout') ||
                            mobileOverlay.hasAttribute('hidden') ||
                            mobileOverlay.getAttribute('aria-hidden') === 'true' ||
                            ocs.display === 'none' ||
                            ocs.visibility === 'hidden' ||
                            (!hasFadeIn && parseFloat(ocs.opacity || '1') <= 0.12)) {
                            overlayExplicitlyHidden = true;
                        }
                    }
                    var vid = playerRoot.querySelector('video') || document.querySelector('#player-container-id video, video');
                    if (mobileOverlay) {
                        if (overlayExplicitlyHidden) return false;
                        var controls = mobileOverlay.querySelectorAll(
                            '.player-controls-middle button, .player-controls-top button, .player-controls-bottom button, ' +
                            '.player-controls-content button, ytm-custom-control button, ' +
                            'button[aria-label*="Pause" i], button[aria-label*="Play" i], ' +
                            'button[aria-label*="Seek" i], button[aria-label*="Forward" i], button[aria-label*="Rewind" i], ' +
                            'button[aria-label*="Settings" i], button[aria-label*="Captions" i], [role="button"]'
                        );
                        if (controls.length > 0) {
                            for (var ci = 0; ci < controls.length; ci++) {
                                var cBtn = controls[ci];
                                if (!cBtn || cBtn.id === '__fokk_yt_watch_back') continue;
                                var rect = cBtn.getBoundingClientRect();
                                if (rect.width < 10 || rect.height < 10) continue;
                                var cur = cBtn;
                                var visible = true;
                                while (cur && cur !== playerRoot.parentElement && cur !== document.body) {
                                    if ((cur.hasAttribute && (cur.hasAttribute('hidden') || cur.getAttribute('aria-hidden') === 'true')) ||
                                        (cur.classList && cur.classList.contains('fadeout'))) {
                                        visible = false;
                                        break;
                                    }
                                    var cStyle = getComputedStyle(cur);
                                    if (cStyle.display === 'none' || cStyle.visibility === 'hidden' ||
                                        (!hasFadeIn && parseFloat(cStyle.opacity || '1') <= 0.12)) {
                                        visible = false;
                                        break;
                                    }
                                    cur = cur.parentElement;
                                }
                                if (visible) return true;
                            }
                            return false;
                        }
                        if (hasFadeIn) return true;
                        return !vid || vid.paused || vid.ended;
                    }
                    // Desktop / non-overlay HTML5 player fallback (.ytp-autohide)
                    var moviePlayer = document.getElementById('movie_player') || playerRoot.querySelector('.html5-video-player');
                    if (moviePlayer) {
                        if (moviePlayer.classList.contains('ytp-autohide') || moviePlayer.classList.contains('autohide')) {
                            return false;
                        }
                        var chromeBottom = moviePlayer.querySelector('.ytp-chrome-bottom');
                        if (chromeBottom) {
                            var cbs = getComputedStyle(chromeBottom);
                            if (cbs.display !== 'none' && cbs.visibility !== 'hidden' && parseFloat(cbs.opacity || '1') > 0.12) {
                                return true;
                            }
                        }
                    }
                    return !vid || vid.paused || vid.ended;
                } catch (_) {
                    return true;
                }
            }

            var ytPlayerObs = null;
            var ytOverlayObs = null;
            var ytObservedPlayerRoot = null;
            var ytObservedOverlayRoot = null;
            var ytDocTouchHooked = false;
            var ytHudSyncTimers = [];

            function clearYtHudTimers() {
                while (ytHudSyncTimers.length > 0) {
                    clearTimeout(ytHudSyncTimers.pop());
                }
            }

            function scheduleYtHudSyncBurst() {
                clearYtHudTimers();
                syncWatchBackArrowHudState();
                [20, 90, 180, 320, 550, 900, 1800, 3100, 3800, 4600].forEach(function(delayMs) {
                    ytHudSyncTimers.push(setTimeout(syncWatchBackArrowHudState, delayMs));
                });
            }

            function isPlayerInteractionEvent(ev) {
                try {
                    var t = ev && ev.target;
                    if (t && t.closest) {
                        if (t.closest('#__fokk_yt_watch_back')) return false;
                        if (t.closest('#player-container-id, ytm-player, #player, #movie_player, #player-control-overlay, ytm-custom-control, .html5-video-player')) {
                            return true;
                        }
                    }
                    var player = document.querySelector('#player-container-id, ytm-player#player-container-id, #movie_player');
                    var clientY = (ev && typeof ev.clientY === 'number') ? ev.clientY
                        : (ev && ev.touches && ev.touches[0] ? ev.touches[0].clientY
                        : (ev && ev.changedTouches && ev.changedTouches[0] ? ev.changedTouches[0].clientY : -1));
                    if (player && clientY >= 0) {
                        var pr = player.getBoundingClientRect();
                        if (clientY >= pr.top - 4 && clientY <= pr.bottom + 8) return true;
                    }
                } catch (_) {}
                return false;
            }

            function syncWatchBackArrowHudState() {
                try {
                    var btn = document.getElementById('__fokk_yt_watch_back');
                    if (!btn) return;
                    var path = window.location.pathname || '';
                    var isShorts = path.indexOf('/shorts') === 0;
                    var isWatch = !isShorts && (path === '/watch' || path.indexOf('/watch/') === 0);
                    var inFullscreen = !!(document.fullscreenElement || document.webkitFullscreenElement);
                    if (!isWatch || inFullscreen) {
                        btn.style.display = 'none';
                        btn.style.opacity = '0';
                        btn.style.pointerEvents = 'none';
                        return;
                    }
                    btn.style.display = 'flex';
                    var hudVisible = isYtPlayerControlsOverlayVisible();
                    btn.style.opacity = hudVisible ? '1' : '0';
                    btn.style.pointerEvents = hudVisible ? 'auto' : 'none';
                    btn.style.transform = hudVisible ? 'scale(1)' : 'scale(0.92)';
                } catch (_) {}
            }

            function ensureYtPlayerControlsObserver(isWatch) {
                try {
                    if (!isWatch) {
                        if (ytPlayerObs) {
                            ytPlayerObs.disconnect();
                            ytPlayerObs = null;
                        }
                        if (ytOverlayObs) {
                            ytOverlayObs.disconnect();
                            ytOverlayObs = null;
                        }
                        ytObservedPlayerRoot = null;
                        ytObservedOverlayRoot = null;
                        clearYtHudTimers();
                        return;
                    }
                    if (!ytDocTouchHooked) {
                        ytDocTouchHooked = true;
                        var onDocWatchInteraction = function(ev) {
                            var p = window.location.pathname || '';
                            if (p === '/watch' || p.indexOf('/watch/') === 0) {
                                if (isPlayerInteractionEvent(ev)) {
                                    scheduleYtHudSyncBurst();
                                }
                            }
                        };
                        document.addEventListener('touchstart', onDocWatchInteraction, { capture: true, passive: true });
                        document.addEventListener('touchend', onDocWatchInteraction, { capture: true, passive: true });
                        document.addEventListener('pointerdown', onDocWatchInteraction, { capture: true, passive: true });
                        document.addEventListener('click', onDocWatchInteraction, { capture: true, passive: true });
                    }
                    var playerRoot = document.querySelector('#player-container-id, ytm-player#player-container-id, #movie_player, .html5-video-player');
                    if (playerRoot && playerRoot !== ytObservedPlayerRoot) {
                        if (ytPlayerObs) ytPlayerObs.disconnect();
                        ytObservedPlayerRoot = playerRoot;
                        ytPlayerObs = new MutationObserver(function() {
                            syncWatchBackArrowHudState();
                        });
                        ytPlayerObs.observe(playerRoot, {
                            attributes: true,
                            attributeFilter: ['class', 'style', 'hidden', 'aria-hidden'],
                            childList: true,
                            subtree: true
                        });
                        if (!playerRoot.__fokkHudListenersAttached) {
                            playerRoot.__fokkHudListenersAttached = true;
                            playerRoot.addEventListener('touchstart', scheduleYtHudSyncBurst, { capture: true, passive: true });
                            playerRoot.addEventListener('touchend', scheduleYtHudSyncBurst, { capture: true, passive: true });
                            playerRoot.addEventListener('click', scheduleYtHudSyncBurst, { capture: true, passive: true });
                            playerRoot.addEventListener('transitionstart', syncWatchBackArrowHudState, { capture: true, passive: true });
                            playerRoot.addEventListener('transitionend', syncWatchBackArrowHudState, { capture: true, passive: true });
                        }
                    }
                    var mobileOverlay = document.getElementById('player-control-overlay') ||
                        document.querySelector('ytm-custom-control');
                    if (mobileOverlay && mobileOverlay !== ytObservedOverlayRoot &&
                        (!playerRoot || !playerRoot.contains(mobileOverlay))) {
                        if (ytOverlayObs) ytOverlayObs.disconnect();
                        ytObservedOverlayRoot = mobileOverlay;
                        ytOverlayObs = new MutationObserver(function() {
                            syncWatchBackArrowHudState();
                        });
                        ytOverlayObs.observe(mobileOverlay, {
                            attributes: true,
                            attributeFilter: ['class', 'style', 'hidden', 'aria-hidden'],
                            childList: true,
                            subtree: true
                        });
                    }
                } catch (_) {}
            }

            function ensureWatchBackArrow(show) {
                try {
                    var btn = document.getElementById('__fokk_yt_watch_back');
                    var inFullscreen = !!(document.fullscreenElement || document.webkitFullscreenElement);
                    ensureYtPlayerControlsObserver(show && !inFullscreen);
                    if (!show || inFullscreen) {
                        if (btn) {
                            btn.style.display = 'none';
                            btn.style.opacity = '0';
                            btn.style.pointerEvents = 'none';
                        }
                        return;
                    }
                    if (!btn) {
                        var root = document.body || document.documentElement;
                        if (!root) return;
                        btn = document.createElement('button');
                        btn.id = '__fokk_yt_watch_back';
                        btn.type = 'button';
                        btn.setAttribute('aria-label', 'Back to YouTube Home');
                        btn.style.cssText =
                            'position:fixed;top:calc(var(--fokk-safe-top, 0px) + 10px);left:10px;' +
                            'width:34px;height:34px;border-radius:999px;border:none;padding:0;margin:0;' +
                            'background:rgba(15,15,15,0.42);color:#ffffff;' +
                            'box-shadow:0 2px 8px rgba(0,0,0,0.35);' +
                            'display:flex;align-items:center;justify-content:center;' +
                            'opacity:0;transform:scale(0.92);pointer-events:none;' +
                            'transition:opacity 0.18s ease,transform 0.18s ease;' +
                            'z-index:2147483640;-webkit-tap-highlight-color:transparent;cursor:pointer;';
                        btn.appendChild(buildDownChevronSvg());
                        btn.addEventListener('touchstart', function(ev) {
                            ev.stopPropagation();
                        }, { passive: true });
                        btn.addEventListener('click', function(ev) {
                            ev.preventDefault();
                            ev.stopPropagation();
                            try {
                                document.querySelectorAll('video, audio').forEach(function(m) {
                                    try { m.pause(); } catch (_) {}
                                });
                            } catch (_) {}
                            var homeUrl = ((window.location && window.location.origin) ? window.location.origin : 'https://m.youtube.com') + '/';
                            window.location.assign(homeUrl);
                        });
                        root.appendChild(btn);
                    }
                    syncWatchBackArrowHudState();
                } catch (_) {}
            }

            function clearSingleAdjustedPanel(panel) {
                if (!panel) return;
                if (panel.getAttribute('data-fokk-yt-sheet') === '1') {
                    panel.removeAttribute('data-fokk-yt-sheet');
                    panel.style.removeProperty('position');
                    panel.style.removeProperty('left');
                    panel.style.removeProperty('right');
                    panel.style.removeProperty('width');
                    panel.style.removeProperty('top');
                    panel.style.removeProperty('bottom');
                    panel.style.removeProperty('height');
                    panel.style.removeProperty('max-height');
                    panel.style.removeProperty('margin');
                    panel.style.removeProperty('margin-top');
                    panel.style.removeProperty('transform');
                    panel.style.removeProperty('z-index');
                }
                if (panel.hasAttribute('data-fokk-yt-collapsed-bar')) {
                    panel.removeAttribute('data-fokk-yt-collapsed-bar');
                }
                panel.querySelectorAll('[data-fokk-yt-sheet-inner]').forEach(function(inner) {
                    inner.removeAttribute('data-fokk-yt-sheet-inner');
                    inner.style.removeProperty('max-height');
                    inner.style.removeProperty('height');
                    inner.style.removeProperty('flex');
                });
                panel.querySelectorAll('[data-fokk-yt-sheet-scroll]').forEach(function(sc) {
                    sc.removeAttribute('data-fokk-yt-sheet-scroll');
                    sc.style.removeProperty('padding-bottom');
                });
            }

            function clearShortsAdjustedNodes() {
                try {
                    document.querySelectorAll('[data-fokk-yt-shorts-top]').forEach(function(el) {
                        el.removeAttribute('data-fokk-yt-shorts-top');
                        el.style.removeProperty('top');
                        el.style.removeProperty('padding-top');
                        el.style.removeProperty('margin-top');
                    });
                    document.querySelectorAll('[data-fokk-yt-shorts-bot]').forEach(function(el) {
                        el.removeAttribute('data-fokk-yt-shorts-bot');
                        el.style.removeProperty('padding-bottom');
                        el.style.removeProperty('bottom');
                    });
                } catch (_) {}
            }

            function clearAdjustedPanels() {
                try {
                    document.querySelectorAll('[data-fokk-yt-sheet], [data-fokk-yt-collapsed-bar]').forEach(function(el) {
                        clearSingleAdjustedPanel(el);
                    });
                    document.querySelectorAll('[data-fokk-yt-sticky-chip]').forEach(function(el) {
                        el.removeAttribute('data-fokk-yt-sticky-chip');
                    });
                    document.querySelectorAll('[data-fokk-yt-sheet-scroll]').forEach(function(el) {
                        el.removeAttribute('data-fokk-yt-sheet-scroll');
                        el.style.removeProperty('padding-bottom');
                    });
                } catch (_) {}
            }

            function syncYtSearchBarVisibility(isWatch) {
                try {
                    var html = document.documentElement;
                    if (!html) return;
                    var safeTopPx = readSafeTopPx();
                    var activeInp = null;
                    var allInps = document.querySelectorAll(
                        'input[name="search_query"], input.searchbox-input, ytm-searchbox input, ' +
                        'yt-searchbox input, .mobile-topbar-header input, input[type="search"], [role="combobox"]'
                    );
                    var bestArea = 0;
                    for (var ii = 0; ii < allInps.length; ii++) {
                        var cand = allInps[ii];
                        if (!cand) continue;
                        if (document.activeElement === cand) {
                            activeInp = cand;
                            break;
                        }
                        var cr = cand.getBoundingClientRect();
                        if (cr.width > 10 && cr.height > 10 && cr.width * cr.height > bestArea) {
                            bestArea = cr.width * cr.height;
                            activeInp = cand;
                        }
                    }

                    // Restore previously adjusted suggestion overlays if search closed.
                    document.querySelectorAll('[data-fokk-yt-sug="1"]').forEach(function(s) {
                        if (!activeInp) {
                            s.removeAttribute('data-fokk-yt-sug');
                            s.style.removeProperty('top');
                            s.style.removeProperty('z-index');
                        }
                    });
                    document.querySelectorAll('[data-fokk-yt-search-host="1"]').forEach(function(h) {
                        if (!activeInp || (!h.contains(activeInp) && h !== activeInp)) {
                            h.removeAttribute('data-fokk-yt-search-host');
                            h.style.removeProperty('z-index');
                            h.style.removeProperty('transform');
                            h.style.removeProperty('opacity');
                            h.style.removeProperty('visibility');
                            h.style.removeProperty('overflow');
                            h.style.removeProperty('padding-top');
                            h.style.removeProperty('min-height');
                            h.style.removeProperty('background-color');
                        }
                    });

                    html.classList.toggle('fokk-yt-searching', !!activeInp);
                    if (!activeInp || isWatch) return;

                    var bar = activeInp.closest(
                        '.mobile-topbar-header, ytm-mobile-topbar-renderer, #header-bar, ytm-searchbox, yt-searchbox, header, form'
                    );
                    var topRenderer = activeInp.closest('ytm-mobile-topbar-renderer') || document.querySelector('ytm-mobile-topbar-renderer');
                    var headerBarWrap = activeInp.closest('#header-bar') || document.querySelector('#header-bar');
                    var isDark = html.classList.contains('fokk-yt-dark');
                    var bgHex = isDark ? '#0f0f0f' : '#ffffff';

                    [topRenderer, headerBarWrap, bar].forEach(function(node) {
                        if (!node || !node.style) return;
                        node.setAttribute('data-fokk-yt-search-host', '1');
                        node.style.setProperty('z-index', '2147483635', 'important');
                        node.style.setProperty('transform', 'none', 'important');
                        node.style.setProperty('opacity', '1', 'important');
                        node.style.setProperty('visibility', 'visible', 'important');
                        node.style.setProperty('overflow', 'visible', 'important');
                    });

                    var padTarget = (bar && bar.classList && bar.classList.contains('mobile-topbar-header'))
                        ? bar
                        : (topRenderer || bar);
                    if (padTarget && padTarget.style) {
                        padTarget.style.setProperty('padding-top', safeTopPx + 'px', 'important');
                        padTarget.style.setProperty('min-height', (48 + safeTopPx) + 'px', 'important');
                        padTarget.style.setProperty('background-color', bgHex, 'important');
                    }

                    var hdrRect = (padTarget || bar || activeInp).getBoundingClientRect();
                    var hdrBottom = Math.max(48 + safeTopPx, Math.ceil(hdrRect.bottom));
                    var vw = window.innerWidth || 360;

                    var overlaySet = new Set();
                    document.querySelectorAll(
                        '.sbdd_a, .sbsb_a, ytm-searchbox-suggestions, .ytSearchboxComponentSuggestionsContainer, ' +
                        '[role="listbox"], tp-yt-paper-dialog, ytm-dialog, [class*="suggestions" i]'
                    ).forEach(function(el) { overlaySet.add(el); });

                    if (typeof document.elementsFromPoint === 'function') {
                        [vw * 0.5, vw * 0.2].forEach(function(px) {
                            var probeY = Math.max(4, hdrBottom - 14);
                            var hits = document.elementsFromPoint(px, probeY);
                            for (var hi = 0; hi < hits.length && hi < 8; hi++) {
                                var cur = hits[hi];
                                for (var d = 0; d < 5 && cur && cur !== document.body && cur !== html; d++) {
                                    overlaySet.add(cur);
                                    cur = cur.parentElement;
                                }
                            }
                        });
                    }

                    overlaySet.forEach(function(el) {
                        if (!el || el === html || el === document.body) return;
                        if (el.id && el.id.indexOf('__fokk') === 0) return;
                        if ((padTarget && (el === padTarget || el.contains(padTarget))) ||
                            (bar && (el === bar || el.contains(bar))) ||
                            el.contains(activeInp)) {
                            return;
                        }
                        var cs = getComputedStyle(el);
                        if (cs.display === 'none' || cs.visibility === 'hidden') return;
                        if (cs.position !== 'fixed' && cs.position !== 'absolute') return;
                        var r = el.getBoundingClientRect();
                        if (r.height < 90 || r.width < vw * 0.5) return;
                        if (r.top < hdrBottom - 1) {
                            el.setAttribute('data-fokk-yt-sug', '1');
                            el.style.setProperty('top', hdrBottom + 'px', 'important');
                            el.style.setProperty('z-index', '2147483630', 'important');
                        }
                    });
                } catch (_) {}
            }

            var lastYtPlayerBottom = '';
            var lastYtChipWatchTop = '';
            var lastYtChipTop = '';
            var lastYtChipBaseTop = '';

            function setRootCssIfChanged(html, prop, val, prevRef) {
                if (prevRef === val) return prevRef;
                html.style.setProperty(prop, val);
                return val;
            }

            function syncYtLayoutMetrics(isShorts, isWatch) {
                try {
                    var html = document.documentElement;
                    if (!html) return;
                    var safeTopPx = readSafeTopPx();
                    var vh = window.innerHeight || 0;
                    var vw = window.innerWidth || 360;

                    if (isWatch && !isShorts) {
                        var player = document.querySelector('#player-container-id video, #player-container-id .html5-video-player, #player-container-id, ytm-player#player-container-id');
                        var pr = player ? player.getBoundingClientRect() : null;
                        if (!pr || pr.height < 80) {
                            var playerHost = document.querySelector('#player-container-id, ytm-player#player-container-id');
                            pr = playerHost ? playerHost.getBoundingClientRect() : pr;
                        }
                        // Clamp visible player bottom smoothly down to safeTopPx when the paused player scrolls off-screen,
                        // instead of snapping back to 56.25vw and locking sticky category chips over the comments card.
                        var hasMountedPlayer = !!(pr && pr.height > 80);
                        var chipAnchorTop = hasMountedPlayer ? Math.max(safeTopPx, Math.round(pr.bottom)) : safeTopPx;
                        var expected16x9Bottom = Math.round(vw * 9 / 16 + safeTopPx);
                        var sheetTop = (hasMountedPlayer && pr.bottom > safeTopPx + 80)
                            ? Math.max(safeTopPx, Math.min(Math.floor(pr.bottom), expected16x9Bottom + 24))
                            : expected16x9Bottom;

                        lastYtPlayerBottom = setRootCssIfChanged(html, '--fokk-yt-player-bottom', sheetTop + 'px', lastYtPlayerBottom);
                        lastYtChipWatchTop = setRootCssIfChanged(html, '--fokk-yt-chip-watch-top', chipAnchorTop + 'px', lastYtChipWatchTop);

                        // Mark ONLY the actual sticky/fixed Watch chip bar (never un-stuck in-flow containers whose relative
                        // top: would jump down onto comments/videos!).
                        var chipCandidates = document.querySelectorAll(
                            'ytm-related-chip-cloud-renderer, ytm-chip-cloud-renderer, .related-chips-slot-wrapper, .chip-bar-container'
                        );
                        for (var ci = 0; ci < chipCandidates.length; ci++) {
                            var ch = chipCandidates[ci];
                            if (ch.parentElement && ch.parentElement.closest('[data-fokk-yt-sticky-chip="1"]')) {
                                if (ch.hasAttribute('data-fokk-yt-sticky-chip')) ch.removeAttribute('data-fokk-yt-sticky-chip');
                                continue;
                            }
                            var ccs = getComputedStyle(ch);
                            var isStickyOrFixed = (ccs.position === 'fixed' || ccs.position === 'sticky') &&
                                ccs.display !== 'none' && ccs.visibility !== 'hidden';
                            if (isStickyOrFixed) {
                                if (ch.getAttribute('data-fokk-yt-sticky-chip') !== '1') {
                                    ch.setAttribute('data-fokk-yt-sticky-chip', '1');
                                }
                            } else if (ch.hasAttribute('data-fokk-yt-sticky-chip')) {
                                ch.removeAttribute('data-fokk-yt-sticky-chip');
                            }
                        }

                        // Collect fixed/bottom-sheet overlay candidates AND climb from open ytm-playlist-panel-renderer
                        // into any outer fixed Mix/bottom-sheet wrapper so the sheet always covers cleanly up to playerBottom.
                        var panelSet = new Set();
                        document.querySelectorAll(
                            'ytm-engagement-panel-section-list-renderer, .engagement-panel-container, ytm-playlist-panel-renderer, .watch-playlist-panel, [panel-identifier], ytm-bottom-sheet-renderer, .bottom-sheet-container, [role="dialog"]'
                        ).forEach(function(p) { panelSet.add(p); });
                        document.querySelectorAll('ytm-playlist-panel-renderer, .watch-playlist-panel').forEach(function(pl) {
                            if (pl.closest && pl.closest('ytm-slim-video-metadata-section-renderer, ytm-item-section-renderer')) return;
                            var pCs = getComputedStyle(pl);
                            if (pCs.display === 'none' || pCs.visibility === 'hidden') return;
                            var cur = pl.parentElement;
                            for (var up = 0; up < 6 && cur && cur !== document.body && cur !== document.documentElement; up++) {
                                var tagUp = (cur.tagName || '').toLowerCase();
                                if (tagUp === 'ytm-app' || tagUp === 'ytm-watch-flexy' || tagUp === 'ytm-single-column-watch-next-results-renderer') break;
                                var upCs = getComputedStyle(cur);
                                var upRect = cur.getBoundingClientRect();
                                if (upCs.position === 'fixed') {
                                    if (upRect.top <= 4 && upRect.height >= vh - 8 && cur.firstElementChild) {
                                        var innerDrawer = cur.querySelector('.bottom-sheet-layout, [class*="bottom-sheet" i], ytm-playlist-panel-renderer') || pl.parentElement;
                                        if (innerDrawer && innerDrawer !== cur) panelSet.add(innerDrawer);
                                    } else {
                                        panelSet.add(cur);
                                    }
                                    break;
                                }
                                if (cur.classList && (cur.classList.contains('bottom-sheet-layout') || cur.classList.contains('bottom-sheet-container'))) {
                                    panelSet.add(cur);
                                }
                                cur = cur.parentElement;
                            }
                        });
                        var panels = Array.from(panelSet);
                        for (var i = 0; i < panels.length; i++) {
                            var panel = panels[i];
                            if (panel.closest && panel.closest('ytm-slim-video-metadata-section-renderer')) {
                                clearSingleAdjustedPanel(panel);
                                continue;
                            }
                            if (panel.parentElement && panel.parentElement.closest('ytm-engagement-panel-section-list-renderer, .watch-playlist-panel, [panel-identifier], [data-fokk-yt-sheet="1"]')) {
                                clearSingleAdjustedPanel(panel);
                                continue;
                            }
                            var visAttr = panel.getAttribute('visibility') || '';
                            var isPanelHidden = panel.hasAttribute('hidden') ||
                                visAttr === 'ENGAGEMENT_PANEL_VISIBILITY_HIDDEN' ||
                                visAttr === 'ENGAGEMENT_PANEL_VISIBILITY_MINIMIZED';
                            var cs = getComputedStyle(panel);
                            var rect = panel.getBoundingClientRect();
                            if (isPanelHidden || cs.display === 'none' || cs.visibility === 'hidden') {
                                clearSingleAdjustedPanel(panel);
                                continue;
                            }

                            var isPlaylistPanel = panel.tagName && (panel.tagName.toLowerCase() === 'ytm-playlist-panel-renderer' || panel.classList.contains('watch-playlist-panel'));
                            var isEngagementPanel = (panel.tagName && panel.tagName.toLowerCase().indexOf('engagement-panel') !== -1) ||
                                (panel.classList && panel.classList.contains('engagement-panel-container')) ||
                                visAttr === 'ENGAGEMENT_PANEL_VISIBILITY_EXPANDED';
                            var isBottomSheetNode = (panel.tagName && panel.tagName.toLowerCase().indexOf('bottom-sheet') !== -1) ||
                                (panel.classList && (panel.classList.contains('bottom-sheet-layout') || panel.classList.contains('bottom-sheet-container'))) ||
                                panel.getAttribute('role') === 'dialog';
                            var inFixedOverlay = cs.position === 'fixed' ||
                                (isEngagementPanel && (visAttr === 'ENGAGEMENT_PANEL_VISIBILITY_EXPANDED' || cs.position === 'absolute')) ||
                                (isPlaylistPanel && cs.position === 'absolute' && rect.height > 150);
                            if (!inFixedOverlay && (isBottomSheetNode || isEngagementPanel || isPlaylistPanel)) {
                                var pAnc = panel.parentElement;
                                for (var pa = 0; pa < 5 && pAnc && pAnc !== document.body; pa++) {
                                    var ancPos = getComputedStyle(pAnc).position;
                                    if (ancPos === 'fixed' || (isEngagementPanel && ancPos === 'absolute')) {
                                        inFixedOverlay = true;
                                        break;
                                    }
                                    pAnc = pAnc.parentElement;
                                }
                            }
                            if (!inFixedOverlay) {
                                clearSingleAdjustedPanel(panel);
                                if (isPlaylistPanel && rect.height > 120) {
                                    var plScroller = panel.querySelector('.playlist-items, lazy-list, .watch-playlist-list');
                                    var curHref = window.location.href;
                                    if (plScroller && !plScroller.__fokkPlTouchHooked) {
                                        plScroller.__fokkPlTouchHooked = true;
                                        plScroller.addEventListener('touchstart', function() {
                                            plScroller.setAttribute('data-fokk-pl-user-scrolled', '1');
                                        }, { passive: true });
                                    }
                                    if (plScroller &&
                                        plScroller.getAttribute('data-fokk-pl-top-url') !== curHref &&
                                        plScroller.getAttribute('data-fokk-pl-user-scrolled') !== '1') {
                                        var firstPlItem = plScroller.querySelector('ytm-playlist-panel-video-renderer');
                                        var isFirstSelected = !!(firstPlItem && (firstPlItem.hasAttribute('selected') ||
                                            firstPlItem.getAttribute('aria-selected') === 'true' ||
                                            firstPlItem.querySelector('[selected], [aria-selected="true"]')));
                                        if (isFirstSelected && plScroller.scrollTop > 0 && plScroller.scrollTop < 140) {
                                            plScroller.scrollTop = 0;
                                        }
                                        plScroller.setAttribute('data-fokk-pl-top-url', curHref);
                                    }
                                }
                                continue;
                            }

                            if (rect.height <= 140 && rect.bottom >= vh - 36) {
                                // Collapsed "Next: ..." floating Mix bar — leave compact at bottom, already padded above nav bar.
                                clearSingleAdjustedPanel(panel);
                                continue;
                            }
                            var alreadySheet = panel.getAttribute('data-fokk-yt-sheet') === '1';
                            var isBackdropHostWithChild = isBottomSheetNode &&
                                rect.top <= 4 && rect.height >= (vh - 8) &&
                                !!panel.querySelector('.bottom-sheet-layout, ytm-playlist-panel-renderer');
                            var hasPlaylistOrDrawerContent = isPlaylistPanel ||
                                (panel.tagName && panel.tagName.toLowerCase().indexOf('engagement-panel') !== -1) ||
                                !!panel.querySelector('ytm-playlist-panel-renderer, ytm-engagement-panel-section-list-renderer, .watch-playlist-panel, ytm-comment-thread-renderer, lazy-list');
                            var isExpandedDrawer = !isBackdropHostWithChild && (
                                (hasPlaylistOrDrawerContent && rect.height > 150) ||
                                (rect.height > Math.max(175, vh * 0.42) && rect.top < (vh * 0.85))
                            );
                            if (alreadySheet || isExpandedDrawer) {
                                if (!alreadySheet || Math.abs(Math.round(rect.top) - sheetTop) > 2 || getComputedStyle(panel).position !== 'fixed') {
                                    panel.setAttribute('data-fokk-yt-sheet', '1');
                                    panel.style.setProperty('position', 'fixed', 'important');
                                    panel.style.setProperty('left', '0px', 'important');
                                    panel.style.setProperty('right', '0px', 'important');
                                    panel.style.setProperty('width', '100%', 'important');
                                    panel.style.setProperty('top', sheetTop + 'px', 'important');
                                    panel.style.setProperty('bottom', '0px', 'important');
                                    panel.style.setProperty('height', 'auto', 'important');
                                    panel.style.setProperty('max-height', 'none', 'important');
                                    panel.style.setProperty('margin', '0px', 'important');
                                    panel.style.setProperty('transform', 'none', 'important');
                                    panel.style.setProperty('z-index', '2050', 'important');

                                    panel.querySelectorAll('.bottom-sheet-layout, ytm-playlist-panel-renderer, .engagement-panel-container, ytm-engagement-panel-section-list-renderer').forEach(function(inner) {
                                        inner.setAttribute('data-fokk-yt-sheet-inner', '1');
                                        inner.style.setProperty('max-height', 'none', 'important');
                                        if (getComputedStyle(inner).position !== 'fixed') {
                                            inner.style.setProperty('height', '100%', 'important');
                                        } else {
                                            inner.style.setProperty('height', 'auto', 'important');
                                        }
                                        inner.style.setProperty('flex', '1 1 auto', 'important');
                                    });

                                    var scroller = panel.querySelector(
                                        'lazy-list, .engagement-panel-content, .playlist-items, ' +
                                        '.watch-playlist-list, [class*="scroll" i]'
                                    ) || panel;
                                    scroller.setAttribute('data-fokk-yt-sheet-scroll', '1');
                                    scroller.style.setProperty('padding-bottom', 'max(16px, var(--fokk-safe-bottom, 0px))', 'important');
                                }
                            } else {
                                clearSingleAdjustedPanel(panel);
                            }
                        }
                        clearShortsAdjustedNodes();
                        return;
                    }

                    clearAdjustedPanels();

                    if (isShorts) {
                        var safeBottomPx = readSafeBottomPx();
                        // Dynamic fallback only when Shorts controls STILL collide with status/nav bars after CSS rules
                        var topBtns = document.querySelectorAll(
                            'ytm-reel-player-header-renderer, reel-player-header-renderer, #reel-player-header, .reel-player-header, ytm-shorts-page [aria-label*="Back" i], ytm-reel-player-renderer [aria-label*="Back" i]'
                        );
                        for (var hi = 0; hi < topBtns.length; hi++) {
                            var tb = topBtns[hi];
                            var hostHdr = tb.closest('ytm-reel-player-header-renderer, reel-player-header-renderer, #reel-player-header, .reel-player-header') || tb;
                            if (hostHdr.getAttribute('data-fokk-yt-shorts-top') === '1') continue;
                            if (hostHdr.parentElement && hostHdr.parentElement.closest('[data-fokk-yt-shorts-top="1"]')) continue;
                            var hRect = hostHdr.getBoundingClientRect();
                            var probeBtn = hostHdr.querySelector('[aria-label*="Back" i], button, a') || hostHdr;
                            var pRect = probeBtn.getBoundingClientRect();
                            if (safeTopPx > 0 && hRect.height > 8 && hRect.height < 140 && pRect.height > 8 && pRect.top < safeTopPx + 2) {
                                hostHdr.setAttribute('data-fokk-yt-shorts-top', '1');
                                hostHdr.style.setProperty('padding-top', (safeTopPx + 6) + 'px', 'important');
                            }
                        }
                        var pivotEl = document.querySelector('ytm-pivot-bar-renderer');
                        var pivotVisible = !!(pivotEl && getComputedStyle(pivotEl).display !== 'none' && pivotEl.getBoundingClientRect().height > 20);
                        if (!pivotVisible && safeBottomPx > 0) {
                            var lowProbe = document.querySelectorAll(
                                '.reel-player-overlay-main-content, .reel-player-overlay-actions, ytm-reel-metapanel-view-model, reel-metapanel-view-model, ytm-reel-player-overlay-renderer .overlay-wrapper'
                            );
                            for (var bi = 0; bi < lowProbe.length; bi++) {
                                var bp = lowProbe[bi];
                                if (bp.parentElement && bp.parentElement.closest('[data-fokk-yt-shorts-bot="1"]')) continue;
                                var bcs = getComputedStyle(bp);
                                if (bcs.display === 'none' || bcs.visibility === 'hidden') continue;
                                var br = bp.getBoundingClientRect();
                                if (br.bottom > vh - safeBottomPx - 4 && br.top > 0) {
                                    var targetBotHost = bp.closest('ytm-reel-player-overlay-renderer') || bp;
                                    if (!targetBotHost.getAttribute('data-fokk-yt-shorts-bot')) {
                                        targetBotHost.setAttribute('data-fokk-yt-shorts-bot', '1');
                                        targetBotHost.style.setProperty('padding-bottom', (safeBottomPx + 14) + 'px', 'important');
                                    }
                                }
                            }
                        }
                        return;
                    }
                    clearShortsAdjustedNodes();

                    // Home & Search Results: keep chip bar glued to header bottom via GPU transform (zero layout thrash).
                    var hdr = document.querySelector('.mobile-topbar-header, ytm-mobile-topbar-renderer');
                    var hdrRect = hdr ? hdr.getBoundingClientRect() : null;
                    var hdrBaseH = hdr ? Math.max(48 + safeTopPx, Math.round(hdr.offsetHeight || (hdrRect ? hdrRect.height : 48))) : (48 + safeTopPx);
                    var hdrBottom = hdrRect ? Math.max(safeTopPx, Math.round(hdrRect.bottom)) : hdrBaseH;
                    var chipShift = Math.min(0, Math.max(-(hdrBaseH - safeTopPx), hdrBottom - hdrBaseH));
                    lastYtChipBaseTop = setRootCssIfChanged(html, '--fokk-yt-chip-base-top', hdrBaseH + 'px', lastYtChipBaseTop);
                    lastYtChipTop = setRootCssIfChanged(html, '--fokk-yt-chip-shift', chipShift + 'px', lastYtChipTop);

                    var topbarWrapper = document.querySelector('ytm-mobile-topbar-renderer');
                    var isFixedHdr = !!(hdr && getComputedStyle(hdr).position === 'fixed');
                    if (isFixedHdr && hdr && (window.scrollY || 0) < 4) {
                        var hdrOwnH = Math.max(48 + safeTopPx, Math.round(hdr.offsetHeight || hdrRect.height || 48));
                        var wrapperH = topbarWrapper ? Math.round(topbarWrapper.getBoundingClientRect().height) : 0;
                        var wrapperFixed = !!(topbarWrapper && getComputedStyle(topbarWrapper).position === 'fixed');
                        if (!wrapperFixed && wrapperH >= hdrOwnH - 4) {
                            html.style.setProperty('--fokk-yt-app-pad-top', '0px');
                        } else {
                            var appEl = document.querySelector('ytm-app');
                            var contentEl = document.querySelector(
                                'ytm-search, ytm-browse, .page-container > *:not(ytm-mobile-topbar-renderer):not(#header-bar)'
                            );
                            var curAppPad = appEl ? (parseFloat(getComputedStyle(appEl).paddingTop || '0') || 0) : 0;
                            if (contentEl) {
                                var contentTop = Math.round(contentEl.getBoundingClientRect().top);
                                var desiredAppPad = Math.max(hdrOwnH, Math.round(curAppPad + (hdrOwnH - contentTop)));
                                html.style.setProperty('--fokk-yt-app-pad-top', desiredAppPad + 'px');
                            } else {
                                html.style.setProperty('--fokk-yt-app-pad-top', hdrOwnH + 'px');
                            }
                        }
                    }
                } catch (_) {}
            }

            var lastYtLayoutSyncMs = 0;
            function scheduleYtLayoutSync(immediate) {
                var runNow = function() {
                    ytLayoutTimer = null;
                    lastYtLayoutSyncMs = Date.now();
                    var html = document.documentElement;
                    if (!html) return;
                    var path = window.location.pathname || '';
                    var isShorts = path.indexOf('/shorts') === 0;
                    var isWatch = !isShorts && (path === '/watch' || path.indexOf('/watch/') === 0);
                    ensureWatchBackArrow(isWatch);
                    syncYtLayoutMetrics(isShorts, isWatch);
                    syncYtSearchBarVisibility(isWatch);
                };
                if (immediate) {
                    if (ytLayoutTimer) { clearTimeout(ytLayoutTimer); ytLayoutTimer = null; }
                    requestAnimationFrame(runNow);
                    return;
                }
                if (ytLayoutTimer) return;
                var elapsed = Date.now() - lastYtLayoutSyncMs;
                var delay = elapsed >= 180 ? 40 : (180 - elapsed);
                ytLayoutTimer = setTimeout(function() {
                    requestAnimationFrame(runNow);
                }, delay);
            }

            function syncYtColorSchemeClass() {
                try {
                    var html = document.documentElement;
                    if (!html) return;
                    var path = window.location.pathname || '';
                    var isShorts = path.indexOf('/shorts') === 0;
                    var isWatch = !isShorts && (path === '/watch' || path.indexOf('/watch/') === 0);
                    html.classList.toggle('fokk-yt-shorts', isShorts);
                    html.classList.toggle('fokk-yt-watch', isWatch);
                    var hdr = document.querySelector('.mobile-topbar-header, ytm-mobile-topbar-renderer');
                    var isFixedHdr = !!(hdr && getComputedStyle(hdr).position === 'fixed');
                    html.classList.toggle('fokk-yt-fixed-header', !isShorts && !isWatch && isFixedHdr);
                    var isDark;
                    if (typeof window.__fokkPreferDarkWeb === 'boolean') {
                        isDark = window.__fokkPreferDarkWeb;
                    } else {
                        isDark = html.hasAttribute('dark') ||
                            html.hasAttribute('darker-dark-theme') ||
                            html.getAttribute('dark') === 'true';
                        if (!isDark && document.body) {
                            var bg = getComputedStyle(document.body).backgroundColor || '';
                            var m = bg.match(/rgba?\(\s*(\d+)\s*,\s*(\d+)\s*,\s*(\d+)/i);
                            if (m) {
                                var lum = 0.299 * parseInt(m[1], 10) + 0.587 * parseInt(m[2], 10) + 0.114 * parseInt(m[3], 10);
                                isDark = lum < 128;
                            }
                        }
                    }
                    html.classList.toggle('fokk-yt-dark', isDark);
                    html.classList.toggle('fokk-yt-light', !isDark);
                    ensureWatchBackArrow(isWatch);
                    syncYtLayoutMetrics(isShorts, isWatch);
                    syncYtSearchBarVisibility(isWatch);
                } catch (_) {}
            }
            window.__fokkSyncYtTop = syncYtColorSchemeClass;

            function injectYouTubeGlassStylesheet() {
                if (document.getElementById('__fokk_yt_glass_ui')) return;
                var style = document.createElement('style');
                style.id = '__fokk_yt_glass_ui';
                style.textContent =
                    'html.fokk-yt-dark:not(.fokk-yt-shorts)::before,' +
                    'html.fokk-yt-light:not(.fokk-yt-shorts)::before {' +
                    '  content: "" !important;' +
                    '  position: fixed !important;' +
                    '  top: 0 !important;' +
                    '  left: 0 !important;' +
                    '  right: 0 !important;' +
                    '  height: var(--fokk-safe-top, 0px) !important;' +
                    '  z-index: 2147483640 !important;' +
                    '  pointer-events: none !important;' +
                    '}' +
                    'html.fokk-yt-dark:not(.fokk-yt-shorts)::before { background-color: #0f0f0f !important; }' +
                    'html.fokk-yt-light:not(.fokk-yt-shorts)::before { background-color: #ffffff !important; }' +
                    'html.fokk-yt-fixed-header:not(.fokk-yt-shorts):not(.fokk-yt-watch) ytm-app {' +
                    '  padding-top: var(--fokk-yt-app-pad-top, calc(48px + var(--fokk-safe-top, 0px))) !important;' +
                    '}' +
                    'html:not(.fokk-yt-shorts):not(.fokk-yt-watch) .mobile-topbar-header,' +
                    'html:not(.fokk-yt-shorts):not(.fokk-yt-watch) ytm-mobile-topbar-renderer:not(:has(.mobile-topbar-header)) {' +
                    '  padding-top: var(--fokk-safe-top, 0px) !important;' +
                    '  min-height: calc(48px + var(--fokk-safe-top, 0px)) !important;' +
                    '  height: auto !important;' +
                    '  box-sizing: border-box !important;' +
                    '  transition: transform 0.2s cubic-bezier(0.22, 1, 0.36, 1) !important;' +
                    '}' +
                    'html:not(.fokk-yt-shorts):not(.fokk-yt-watch) ytm-mobile-topbar-renderer[data-mode="searching"],' +
                    'html:not(.fokk-yt-shorts):not(.fokk-yt-watch) ytm-mobile-topbar-renderer:has(input),' +
                    'html:not(.fokk-yt-shorts):not(.fokk-yt-watch) #header-bar:has([data-mode="searching"]),' +
                    'html:not(.fokk-yt-shorts):not(.fokk-yt-watch) #header-bar:has(input),' +
                    'html:not(.fokk-yt-shorts):not(.fokk-yt-watch) .mobile-topbar-header[data-mode="searching"],' +
                    'html:not(.fokk-yt-shorts):not(.fokk-yt-watch) .mobile-topbar-header:has(input),' +
                    'html:not(.fokk-yt-shorts):not(.fokk-yt-watch) ytm-searchbox:has(input),' +
                    'html:not(.fokk-yt-shorts):not(.fokk-yt-watch) yt-searchbox:has(input) {' +
                    '  z-index: 2147483635 !important;' +
                    '  overflow: visible !important;' +
                    '  transform: none !important;' +
                    '  backdrop-filter: none !important;' +
                    '  -webkit-backdrop-filter: none !important;' +
                    '  box-sizing: border-box !important;' +
                    '}' +
                    'html:not(.fokk-yt-shorts):not(.fokk-yt-watch) .sbdd_a,' +
                    'html:not(.fokk-yt-shorts):not(.fokk-yt-watch) .sbsb_a,' +
                    'html:not(.fokk-yt-shorts):not(.fokk-yt-watch) ytm-searchbox-suggestions,' +
                    'html:not(.fokk-yt-shorts):not(.fokk-yt-watch) .ytSearchboxComponentSuggestionsContainer {' +
                    '  top: calc(48px + var(--fokk-safe-top, 0px)) !important;' +
                    '}' +
                    'html:not(.fokk-yt-shorts):not(.fokk-yt-watch) ytm-feed-filter-chip-bar-renderer,' +
                    'html:not(.fokk-yt-shorts):not(.fokk-yt-watch) .chip-bar-container {' +
                    '  top: var(--fokk-yt-chip-base-top, calc(48px + var(--fokk-safe-top, 0px))) !important;' +
                    '  transform: translate3d(0, var(--fokk-yt-chip-shift, 0px), 0) !important;' +
                    '  will-change: transform !important;' +
                    '}' +
                    'html:not(.fokk-yt-shorts):not(.fokk-yt-watch) ytm-feed-filter-chip-bar-renderer .chip-bar-container {' +
                    '  transform: none !important;' +
                    '  will-change: auto !important;' +
                    '}' +
                    'html.fokk-yt-watch {' +
                    '  --ytm-header-height: 0px !important;' +
                    '}' +
                    'html.fokk-yt-watch ytm-mobile-topbar-renderer:not([data-mode="searching"]):not(:has(input:focus)):not(:has(.mobile-topbar-header[data-mode="searching"])),' +
                    'html.fokk-yt-watch .mobile-topbar-header:not([data-mode="searching"]):not(:has(input:focus)),' +
                    'html.fokk-yt-watch #header-bar:not(:has([data-mode="searching"])):not(:has(input:focus)) {' +
                    '  display: none !important;' +
                    '}' +
                    'html.fokk-yt-watch ytm-app {' +
                    '  padding-top: var(--fokk-safe-top, 0px) !important;' +
                    '}' +
                    'html.fokk-yt-watch #player-container-id,' +
                    'html.fokk-yt-watch ytm-player#player-container-id {' +
                    '  top: var(--fokk-safe-top, 0px) !important;' +
                    '  z-index: 2100 !important;' +
                    '  background-color: #000000 !important;' +
                    '}' +
                    'html.fokk-yt-watch #player-container-id video,' +
                    'html.fokk-yt-watch #movie_player video {' +
                    '  opacity: 1 !important;' +
                    '  visibility: visible !important;' +
                    '}' +
                    'html.fokk-yt-shorts ytm-engagement-panel-section-list-renderer[visibility="ENGAGEMENT_PANEL_VISIBILITY_EXPANDED"] .engagement-panel-content,' +
                    'html.fokk-yt-shorts ytm-engagement-panel-section-list-renderer[visibility="ENGAGEMENT_PANEL_VISIBILITY_EXPANDED"] lazy-list,' +
                    'html.fokk-yt-shorts .engagement-panel-container .engagement-panel-content,' +
                    'html.fokk-yt-shorts ytm-comment-section-renderer {' +
                    '  overscroll-behavior-y: contain !important;' +
                    '  touch-action: pan-y !important;' +
                    '  -webkit-overflow-scrolling: touch !important;' +
                    '}' +
                    'html.fokk-yt-watch ytm-engagement-panel-section-list-renderer[visibility="ENGAGEMENT_PANEL_VISIBILITY_EXPANDED"],' +
                    'html.fokk-yt-watch .engagement-panel-container:has(ytm-engagement-panel-section-list-renderer[visibility="ENGAGEMENT_PANEL_VISIBILITY_EXPANDED"]) {' +
                    '  position: fixed !important;' +
                    '  left: 0 !important;' +
                    '  right: 0 !important;' +
                    '  top: var(--fokk-yt-player-bottom, calc(56.25vw + var(--fokk-safe-top, 0px))) !important;' +
                    '  bottom: 0 !important;' +
                    '  height: auto !important;' +
                    '  max-height: none !important;' +
                    '  margin: 0 !important;' +
                    '  transform: none !important;' +
                    '  z-index: 2050 !important;' +
                    '}' +
                    'html.fokk-yt-watch [data-fokk-yt-sticky-chip="1"] {' +
                    '  top: var(--fokk-yt-chip-watch-top, var(--fokk-safe-top, 0px)) !important;' +
                    '  z-index: 6 !important;' +
                    '}' +
                    'html.fokk-yt-dark, html.fokk-yt-dark *, html.fokk-yt-light, html.fokk-yt-light * {' +
                    '  -webkit-tap-highlight-color: transparent !important;' +
                    '}' +
                    'html.fokk-yt-dark ytm-video-with-context-renderer yt-touch-feedback-shape,' +
                    'html.fokk-yt-dark ytm-rich-item-renderer yt-touch-feedback-shape,' +
                    'html.fokk-yt-dark ytm-compact-video-renderer yt-touch-feedback-shape,' +
                    'html.fokk-yt-dark ytm-playlist-panel-video-renderer yt-touch-feedback-shape,' +
                    'html.fokk-yt-dark ytm-reel-item-renderer yt-touch-feedback-shape,' +
                    'html.fokk-yt-dark ytm-shorts-lockup-view-model yt-touch-feedback-shape,' +
                    'html.fokk-yt-dark .yt-spec-touch-feedback-shape__fill,' +
                    'html.fokk-yt-dark tp-yt-paper-ripple,' +
                    'html.fokk-yt-light ytm-video-with-context-renderer yt-touch-feedback-shape,' +
                    'html.fokk-yt-light ytm-rich-item-renderer yt-touch-feedback-shape,' +
                    'html.fokk-yt-light ytm-compact-video-renderer yt-touch-feedback-shape,' +
                    'html.fokk-yt-light ytm-playlist-panel-video-renderer yt-touch-feedback-shape,' +
                    'html.fokk-yt-light ytm-reel-item-renderer yt-touch-feedback-shape,' +
                    'html.fokk-yt-light ytm-shorts-lockup-view-model yt-touch-feedback-shape,' +
                    'html.fokk-yt-light .yt-spec-touch-feedback-shape__fill,' +
                    'html.fokk-yt-light tp-yt-paper-ripple {' +
                    '  display: none !important;' +
                    '  opacity: 0 !important;' +
                    '  transition: none !important;' +
                    '}' +
                    'html.fokk-yt-watch ytm-playlist-panel-renderer:not([data-fokk-yt-sheet="1"]) {' +
                    '  overflow: visible !important;' +
                    '}' +
                    'html.fokk-yt-dark:not(.fokk-yt-watch) .mobile-topbar-header:not([data-mode="searching"]):not(:has(input)) {' +
                    '  background-color: rgba(15, 15, 15, 0.94) !important;' +
                    '  backdrop-filter: none !important;' +
                    '  -webkit-backdrop-filter: none !important;' +
                    '}' +
                    'html.fokk-yt-dark ytm-feed-filter-chip-bar-renderer,' +
                    'html.fokk-yt-dark ytm-related-chip-cloud-renderer,' +
                    'html.fokk-yt-dark .related-chips-slot-wrapper,' +
                    'html.fokk-yt-dark .chip-bar-container,' +
                    'html.fokk-yt-dark ytm-chip-cloud-renderer.sticky,' +
                    'html.fokk-yt-dark.fokk-yt-watch ytm-chip-cloud-renderer {' +
                    '  background-color: #0f0f0f !important;' +
                    '  backdrop-filter: none !important;' +
                    '  -webkit-backdrop-filter: none !important;' +
                    '}' +
                    'html.fokk-yt-dark .mobile-topbar-header[data-mode="searching"],' +
                    'html.fokk-yt-dark .mobile-topbar-header:has(input),' +
                    'html.fokk-yt-dark ytm-searchbox:has(input),' +
                    'html.fokk-yt-dark yt-searchbox:has(input) {' +
                    '  background-color: #0f0f0f !important;' +
                    '}' +
                    'html.fokk-yt-dark ytm-feed-filter-chip-bar-renderer,' +
                    'html.fokk-yt-dark.fokk-yt-watch ytm-related-chip-cloud-renderer {' +
                    '  border-bottom: 0.5px solid rgba(255, 255, 255, 0.08) !important;' +
                    '}' +
                    'html.fokk-yt-dark ytm-chip-cloud-chip-renderer .chip-container {' +
                    '  backdrop-filter: none !important;' +
                    '  -webkit-backdrop-filter: none !important;' +
                    '}' +
                    'html.fokk-yt-dark ytm-pivot-bar-renderer {' +
                    '  background-color: #0f0f0f !important;' +
                    '  backdrop-filter: none !important;' +
                    '  -webkit-backdrop-filter: none !important;' +
                    '  border-top: 0.5px solid rgba(255, 255, 255, 0.10) !important;' +
                    '}' +
                    'html.fokk-yt-light:not(.fokk-yt-watch) .mobile-topbar-header,' +
                    'html.fokk-yt-light:not(.fokk-yt-watch) ytm-mobile-topbar-renderer,' +
                    'html.fokk-yt-light:not(.fokk-yt-watch) #header-bar {' +
                    '  background-color: #ffffff !important;' +
                    '  color: #0f0f0f !important;' +
                    '  backdrop-filter: none !important;' +
                    '  -webkit-backdrop-filter: none !important;' +
                    '}' +
                    'html.fokk-yt-light ytm-slim-video-metadata-section-renderer,' +
                    'html.fokk-yt-light ytm-slim-video-information-renderer,' +
                    'html.fokk-yt-light ytm-slim-video-action-bar-renderer,' +
                    'html.fokk-yt-light ytm-slim-owner-renderer,' +
                    'html.fokk-yt-light .slim-video-metadata-header,' +
                    'html.fokk-yt-light ytm-comments-entry-point-header-renderer,' +
                    'html.fokk-yt-light ytm-watch-metadata,' +
                    'html.fokk-yt-light ytm-item-section-renderer[section-identifier="comment-item-section"] {' +
                    '  background-color: #ffffff !important;' +
                    '  color: #0f0f0f !important;' +
                    '}' +
                    'html.fokk-yt-light ytm-comments-entry-point-teaser-renderer,' +
                    'html.fokk-yt-light .comments-entry-point-teaser-container {' +
                    '  background-color: #f2f2f2 !important;' +
                    '  color: #0f0f0f !important;' +
                    '}' +
                    'html.fokk-yt-light ytm-slim-video-metadata-section-renderer :is(h1, h2, h3, span, p, a, div):not(button):not(button *):not([aria-label*="Subscribe" i]):not([aria-label*="Subscribe" i] *):not([class*="subscribe" i]):not([class*="subscribe" i] *):not([class*="badge" i]) {' +
                    '  color: #0f0f0f !important;' +
                    '}' +
                    'html.fokk-yt-light ytm-chip-cloud-chip-renderer:not([selected]) .chip-container {' +
                    '  background-color: #f2f2f2 !important;' +
                    '  color: #0f0f0f !important;' +
                    '}' +
                    'html.fokk-yt-light ytm-chip-cloud-chip-renderer[selected] .chip-container {' +
                    '  background-color: #0f0f0f !important;' +
                    '  color: #ffffff !important;' +
                    '}' +
                    'html.fokk-yt-light ytm-feed-filter-chip-bar-renderer,' +
                    'html.fokk-yt-light ytm-related-chip-cloud-renderer,' +
                    'html.fokk-yt-light .related-chips-slot-wrapper,' +
                    'html.fokk-yt-light .chip-bar-container,' +
                    'html.fokk-yt-light ytm-chip-cloud-renderer.sticky,' +
                    'html.fokk-yt-light.fokk-yt-watch ytm-chip-cloud-renderer {' +
                    '  background-color: #ffffff !important;' +
                    '  backdrop-filter: none !important;' +
                    '  -webkit-backdrop-filter: none !important;' +
                    '}' +
                    'html.fokk-yt-light .mobile-topbar-header[data-mode="searching"],' +
                    'html.fokk-yt-light .mobile-topbar-header:has(input),' +
                    'html.fokk-yt-light ytm-searchbox:has(input),' +
                    'html.fokk-yt-light yt-searchbox:has(input) {' +
                    '  background-color: #ffffff !important;' +
                    '}' +
                    'html.fokk-yt-light ytm-feed-filter-chip-bar-renderer,' +
                    'html.fokk-yt-light.fokk-yt-watch ytm-related-chip-cloud-renderer {' +
                    '  border-bottom: 0.5px solid rgba(15, 23, 42, 0.08) !important;' +
                    '}' +
                    'html.fokk-yt-light ytm-pivot-bar-renderer {' +
                    '  background-color: #ffffff !important;' +
                    '  backdrop-filter: none !important;' +
                    '  -webkit-backdrop-filter: none !important;' +
                    '  border-top: 0.5px solid rgba(15, 23, 42, 0.09) !important;' +
                    '}' +
                    'html.fokk-yt-shorts * {' +
                    '  -webkit-tap-highlight-color: transparent !important;' +
                    '  -webkit-touch-callout: none !important;' +
                    '}' +
                    'html.fokk-yt-shorts tp-yt-iron-overlay-backdrop:not([opened]),' +
                    'html.fokk-yt-shorts .iron-overlay-backdrop:not(.opened) {' +
                    '  pointer-events: none !important;' +
                    '  opacity: 0 !important;' +
                    '}' +
                    'html.fokk-yt-shorts ytm-reel-player-overlay-renderer,' +
                    'html.fokk-yt-shorts .reel-player-overlay-renderer,' +
                    'html.fokk-yt-shorts ytm-shorts-player-controls,' +
                    'html.fokk-yt-shorts .player-controls-background,' +
                    'html.fokk-yt-shorts .ytp-bezel-text-wrapper {' +
                    '  backdrop-filter: none !important;' +
                    '  -webkit-backdrop-filter: none !important;' +
                    '  background-color: transparent !important;' +
                    '}' +
                    'html.fokk-yt-shorts ytm-reel-player-overlay-renderer::before,' +
                    'html.fokk-yt-shorts .player-controls-background-container,' +
                    'html.fokk-yt-shorts .reel-player-overlay-scrim {' +
                    '  background: transparent !important;' +
                    '  background-image: none !important;' +
                    '}' +
                    'html.fokk-yt-shorts ytm-reel-player-header-renderer,' +
                    'html.fokk-yt-shorts reel-player-header-renderer,' +
                    'html.fokk-yt-shorts #reel-player-header {' +
                    '  padding-top: 6px !important;' +
                    '  box-sizing: border-box !important;' +
                    '}' +
                    'html.fokk-yt-shorts ytm-reel-player-overlay-renderer .reel-player-overlay-main-content,' +
                    'html.fokk-yt-shorts ytm-reel-player-overlay-renderer .reel-player-overlay-actions,' +
                    'html.fokk-yt-shorts .reel-player-overlay-main-content,' +
                    'html.fokk-yt-shorts .reel-player-overlay-actions {' +
                    '  margin-bottom: var(--fokk-safe-bottom, 0px) !important;' +
                    '}' +
                    'html ytm-pivot-bar-renderer {' +
                    '  box-sizing: border-box !important;' +
                    '  left: 0 !important;' +
                    '  right: 0 !important;' +
                    '  bottom: 0 !important;' +
                    '  height: calc(48px + var(--fokk-safe-bottom, 0px)) !important;' +
                    '  min-height: calc(48px + var(--fokk-safe-bottom, 0px)) !important;' +
                    '  padding-bottom: var(--fokk-safe-bottom, 0px) !important;' +
                    '  align-items: center !important;' +
                    '  transition: transform 0.18s cubic-bezier(0.22, 1, 0.36, 1), translate 0.18s cubic-bezier(0.22, 1, 0.36, 1) !important;' +
                    '}' +
                    'html ytm-pivot-bar-renderer ytm-pivot-bar-item-renderer,' +
                    'html ytm-pivot-bar-renderer .pivot-bar-item-tab {' +
                    '  height: 48px !important;' +
                    '  max-height: 48px !important;' +
                    '  display: flex !important;' +
                    '  align-items: center !important;' +
                    '  justify-content: center !important;' +
                    '}' +
                    /* Modern YouTube frosted-glass player controls & Watch page refresh (pure visual CSS, zero DOM tampering) */
                    'html.fokk-yt-watch .player-controls-middle button,' +
                    'html.fokk-yt-watch .player-controls-middle .icon-button {' +
                    '  background-color: rgba(0, 0, 0, 0.36) !important;' +
                    '  backdrop-filter: blur(12px) saturate(135%) !important;' +
                    '  -webkit-backdrop-filter: blur(12px) saturate(135%) !important;' +
                    '  border: 0.5px solid rgba(255, 255, 255, 0.16) !important;' +
                    '  border-radius: 999px !important;' +
                    '  box-shadow: 0 4px 18px rgba(0, 0, 0, 0.24) !important;' +
                    '}' +
                    'html.fokk-yt-watch .player-controls-middle .player-control-play-pause-icon {' +
                    '  min-width: 56px !important;' +
                    '  min-height: 56px !important;' +
                    '}' +
                    'html.fokk-yt-watch .player-controls-top button.icon-button {' +
                    '  background-color: rgba(0, 0, 0, 0.22) !important;' +
                    '  backdrop-filter: blur(8px) !important;' +
                    '  -webkit-backdrop-filter: blur(8px) !important;' +
                    '  border-radius: 999px !important;' +
                    '}' +
                    'html.fokk-yt-watch .player-controls-bottom .time-display,' +
                    'html.fokk-yt-watch .player-controls-bottom .player-time-display {' +
                    '  background-color: rgba(0, 0, 0, 0.42) !important;' +
                    '  backdrop-filter: blur(10px) !important;' +
                    '  -webkit-backdrop-filter: blur(10px) !important;' +
                    '  border: 0.5px solid rgba(255, 255, 255, 0.12) !important;' +
                    '  border-radius: 999px !important;' +
                    '  padding: 3px 10px !important;' +
                    '  font-weight: 500 !important;' +
                    '  font-variant-numeric: tabular-nums !important;' +
                    '}' +
                    'html.fokk-yt-watch .player-controls-bottom button.fullscreen-icon,' +
                    'html.fokk-yt-watch .player-controls-bottom button[aria-label*="fullscreen" i] {' +
                    '  background-color: rgba(0, 0, 0, 0.42) !important;' +
                    '  backdrop-filter: blur(10px) !important;' +
                    '  -webkit-backdrop-filter: blur(10px) !important;' +
                    '  border: 0.5px solid rgba(255, 255, 255, 0.12) !important;' +
                    '  border-radius: 999px !important;' +
                    '}' +
                    'html.fokk-yt-watch .progress-bar-played,' +
                    'html.fokk-yt-watch .ytm-progress-bar-played,' +
                    'html.fokk-yt-watch .ytp-play-progress {' +
                    '  background: linear-gradient(90deg, #ff0033 0%, #ff2b55 100%) !important;' +
                    '}' +
                    'html.fokk-yt-watch .progress-bar-playhead-dot {' +
                    '  background-color: #ff0033 !important;' +
                    '  box-shadow: 0 0 8px rgba(255, 0, 51, 0.55) !important;' +
                    '}' +
                    'html.fokk-yt-watch ytm-slim-video-information-renderer .slim-video-information-title {' +
                    '  font-size: 19px !important;' +
                    '  font-weight: 700 !important;' +
                    '  line-height: 1.26 !important;' +
                    '  letter-spacing: -0.018em !important;' +
                    '}' +
                    'html.fokk-yt-watch .slim-video-information-content .subhead {' +
                    '  font-size: 12.5px !important;' +
                    '  letter-spacing: -0.005em !important;' +
                    '}' +
                    'html.fokk-yt-watch.fokk-yt-light ytm-slim-owner-renderer button:not([aria-label*="Unsubscribe" i]):not([aria-label*="Subscribed" i]),' +
                    'html.fokk-yt-watch.fokk-yt-light ytm-subscribe-button-renderer button:not([aria-label*="Unsubscribe" i]):not([aria-label*="Subscribed" i]) {' +
                    '  background-color: #0f0f0f !important;' +
                    '  color: #ffffff !important;' +
                    '  border-radius: 999px !important;' +
                    '  font-weight: 600 !important;' +
                    '  font-size: 13px !important;' +
                    '  border: none !important;' +
                    '}' +
                    'html.fokk-yt-watch.fokk-yt-dark ytm-slim-owner-renderer button:not([aria-label*="Unsubscribe" i]):not([aria-label*="Subscribed" i]),' +
                    'html.fokk-yt-watch.fokk-yt-dark ytm-subscribe-button-renderer button:not([aria-label*="Unsubscribe" i]):not([aria-label*="Subscribed" i]) {' +
                    '  background-color: #f1f1f1 !important;' +
                    '  color: #0f0f0f !important;' +
                    '  border-radius: 999px !important;' +
                    '  font-weight: 600 !important;' +
                    '  font-size: 13px !important;' +
                    '  border: none !important;' +
                    '}' +
                    'html.fokk-yt-watch ytm-slim-video-action-bar-renderer .yt-spec-button-shape-next--tonal,' +
                    'html.fokk-yt-watch ytm-slim-video-action-bar-renderer .yt-spec-button-shape-next--mono,' +
                    'html.fokk-yt-watch ytm-slim-video-action-bar-renderer button {' +
                    '  background: transparent !important;' +
                    '  background-color: transparent !important;' +
                    '  box-shadow: none !important;' +
                    '  border: none !important;' +
                    '}' +
                    'html.fokk-yt-watch ytm-slim-video-action-bar-renderer {' +
                    '  padding: 2px 10px 6px !important;' +
                    '}' +
                    'html.fokk-yt-watch ytm-comments-entry-point-teaser-renderer,' +
                    'html.fokk-yt-watch .comments-entry-point-teaser-container {' +
                    '  border-radius: 16px !important;' +
                    '  margin: 4px 12px 10px !important;' +
                    '  padding: 10px 14px !important;' +
                    '  box-sizing: border-box !important;' +
                    '}' +
                    'html.fokk-yt-watch.fokk-yt-light ytm-comments-entry-point-teaser-renderer,' +
                    'html.fokk-yt-watch.fokk-yt-light .comments-entry-point-teaser-container {' +
                    '  background-color: #f2f2f2 !important;' +
                    '  border: 0.5px solid rgba(15, 23, 42, 0.05) !important;' +
                    '}' +
                    'html.fokk-yt-watch.fokk-yt-dark ytm-comments-entry-point-teaser-renderer,' +
                    'html.fokk-yt-watch.fokk-yt-dark .comments-entry-point-teaser-container {' +
                    '  background-color: rgba(255, 255, 255, 0.08) !important;' +
                    '  border: 0.5px solid rgba(255, 255, 255, 0.06) !important;' +
                    '}' +
                    'html.fokk-yt-watch .comments-entry-point-teaser-avatar img {' +
                    '  border-radius: 999px !important;' +
                    '}' +
                    'html.fokk-yt-watch ytm-comments-entry-point-header-renderer {' +
                    '  border-radius: 0 !important;' +
                    '  background: transparent !important;' +
                    '}' +
                    'html:not(.fokk-yt-shorts) .media-item-thumbnail-container,' +
                    'html:not(.fokk-yt-shorts) ytm-thumbnail-cover,' +
                    'html:not(.fokk-yt-shorts) .video-thumbnail-container-large {' +
                    '  border-radius: 12px !important;' +
                    '  overflow: hidden !important;' +
                    '}' +
                    'html:not(.fokk-yt-shorts) ytm-thumbnail-overlay-time-status-renderer {' +
                    '  border-radius: 6px !important;' +
                    '  background-color: rgba(0, 0, 0, 0.72) !important;' +
                    '}' +
                    /* Comments drawer & thread items (pure visual CSS, no backdrop-filter on scrolling lists) */
                    'html:not(.fokk-yt-shorts) ytm-engagement-panel-section-list-renderer:not([hidden]):not([visibility="ENGAGEMENT_PANEL_VISIBILITY_HIDDEN"]) {' +
                    '  border-radius: 18px 18px 0 0 !important;' +
                    '  overflow: hidden !important;' +
                    '}' +
                    'html.fokk-yt-light:not(.fokk-yt-shorts) ytm-engagement-panel-section-list-renderer:not([hidden]):not([visibility="ENGAGEMENT_PANEL_VISIBILITY_HIDDEN"]) {' +
                    '  background-color: #ffffff !important;' +
                    '  border-top: 0.5px solid rgba(15, 23, 42, 0.08) !important;' +
                    '}' +
                    'html.fokk-yt-dark:not(.fokk-yt-shorts) ytm-engagement-panel-section-list-renderer:not([hidden]):not([visibility="ENGAGEMENT_PANEL_VISIBILITY_HIDDEN"]) {' +
                    '  background-color: #0f0f0f !important;' +
                    '  border-top: 0.5px solid rgba(255, 255, 255, 0.10) !important;' +
                    '}' +
                    'html:not(.fokk-yt-shorts) ytm-engagement-panel-title-header-renderer {' +
                    '  padding: 10px 14px 8px !important;' +
                    '}' +
                    'html.fokk-yt-light:not(.fokk-yt-shorts) ytm-engagement-panel-title-header-renderer {' +
                    '  background-color: #ffffff !important;' +
                    '  border-bottom: 0.5px solid rgba(15, 23, 42, 0.08) !important;' +
                    '}' +
                    'html.fokk-yt-dark:not(.fokk-yt-shorts) ytm-engagement-panel-title-header-renderer {' +
                    '  background-color: #0f0f0f !important;' +
                    '  border-bottom: 0.5px solid rgba(255, 255, 255, 0.08) !important;' +
                    '}' +
                    'html:not(.fokk-yt-shorts) ytm-comments-header-renderer {' +
                    '  padding: 8px 12px !important;' +
                    '  background: transparent !important;' +
                    '}' +
                    'html:not(.fokk-yt-shorts) ytm-comment-simplebox-renderer,' +
                    'html:not(.fokk-yt-shorts) ytm-comment-simplebox-renderer .comment-simplebox-placeholder {' +
                    '  border-radius: 14px !important;' +
                    '}' +
                    'html.fokk-yt-light:not(.fokk-yt-shorts) ytm-comment-simplebox-renderer .comment-simplebox-placeholder {' +
                    '  background-color: #f2f2f2 !important;' +
                    '}' +
                    'html.fokk-yt-dark:not(.fokk-yt-shorts) ytm-comment-simplebox-renderer .comment-simplebox-placeholder {' +
                    '  background-color: rgba(255, 255, 255, 0.08) !important;' +
                    '}' +
                    'html:not(.fokk-yt-shorts) ytm-comment-thread-renderer {' +
                    '  padding: 2px 0 !important;' +
                    '}' +
                    'html.fokk-yt-light:not(.fokk-yt-shorts) ytm-comment-thread-renderer {' +
                    '  border-bottom: 0.5px solid rgba(15, 23, 42, 0.06) !important;' +
                    '}' +
                    'html.fokk-yt-dark:not(.fokk-yt-shorts) ytm-comment-thread-renderer {' +
                    '  border-bottom: 0.5px solid rgba(255, 255, 255, 0.07) !important;' +
                    '}' +
                    'html:not(.fokk-yt-shorts) ytm-comment-thread-renderer:last-child {' +
                    '  border-bottom: none !important;' +
                    '}' +
                    'html:not(.fokk-yt-shorts) ytm-comment-renderer,' +
                    'html:not(.fokk-yt-shorts) ytm-comment-view-model {' +
                    '  padding: 10px 14px !important;' +
                    '  background: transparent !important;' +
                    '  box-sizing: border-box !important;' +
                    '}' +
                    'html:not(.fokk-yt-shorts) ytm-comment-renderer .comment-content,' +
                    'html:not(.fokk-yt-shorts) ytm-comment-renderer .comment-text,' +
                    'html:not(.fokk-yt-shorts) ytm-comment-view-model .comment-text {' +
                    '  font-size: 13.5px !important;' +
                    '  line-height: 1.42 !important;' +
                    '}' +
                    'html:not(.fokk-yt-shorts) ytm-comment-renderer .comment-icon img,' +
                    'html:not(.fokk-yt-shorts) ytm-comment-renderer ytm-profile-icon img,' +
                    'html:not(.fokk-yt-shorts) ytm-comment-view-model .yt-spec-avatar-shape img {' +
                    '  border-radius: 999px !important;' +
                    '}' +
                    'html:not(.fokk-yt-shorts) ytm-comment-action-buttons-renderer button,' +
                    'html:not(.fokk-yt-shorts) ytm-comment-action-buttons-renderer .yt-spec-button-shape-next {' +
                    '  background: transparent !important;' +
                    '  background-color: transparent !important;' +
                    '  box-shadow: none !important;' +
                    '  border: none !important;' +
                    '}' +
                    'html:not(.fokk-yt-shorts) ytm-comment-replies-renderer button.more-button,' +
                    'html:not(.fokk-yt-shorts) ytm-comment-replies-renderer .comment-replies-toggle-button {' +
                    '  border-radius: 999px !important;' +
                    '  font-weight: 600 !important;' +
                    '  background: transparent !important;' +
                    '}' +
                    /* Playlist panel drawer, rows, header & feed playlist cards (no backdrop-filter) */
                    'html.fokk-yt-watch ytm-playlist-entry-point-renderer {' +
                    '  border-radius: 16px !important;' +
                    '  margin: 6px 12px 10px !important;' +
                    '  overflow: hidden !important;' +
                    '  box-sizing: border-box !important;' +
                    '}' +
                    'html.fokk-yt-watch.fokk-yt-light ytm-playlist-entry-point-renderer {' +
                    '  background-color: #f2f2f2 !important;' +
                    '  border: 0.5px solid rgba(15, 23, 42, 0.05) !important;' +
                    '}' +
                    'html.fokk-yt-watch.fokk-yt-dark ytm-playlist-entry-point-renderer {' +
                    '  background-color: rgba(255, 255, 255, 0.08) !important;' +
                    '  border: 0.5px solid rgba(255, 255, 255, 0.06) !important;' +
                    '}' +
                    'html:not(.fokk-yt-shorts) ytm-playlist-panel-renderer:not([hidden]),' +
                    'html:not(.fokk-yt-shorts) .watch-playlist-panel:not([hidden]) {' +
                    '  border-radius: 16px !important;' +
                    '  margin: 8px 12px 12px !important;' +
                    '  overflow: hidden !important;' +
                    '  box-sizing: border-box !important;' +
                    '}' +
                    'html.fokk-yt-light:not(.fokk-yt-shorts) ytm-playlist-panel-renderer:not([hidden]),' +
                    'html.fokk-yt-light:not(.fokk-yt-shorts) .watch-playlist-panel:not([hidden]) {' +
                    '  background-color: #f7f7f7 !important;' +
                    '  border: 0.5px solid rgba(15, 23, 42, 0.08) !important;' +
                    '}' +
                    'html.fokk-yt-dark:not(.fokk-yt-shorts) ytm-playlist-panel-renderer:not([hidden]),' +
                    'html.fokk-yt-dark:not(.fokk-yt-shorts) .watch-playlist-panel:not([hidden]) {' +
                    '  background-color: #161616 !important;' +
                    '  border: 0.5px solid rgba(255, 255, 255, 0.09) !important;' +
                    '}' +
                    'html:not(.fokk-yt-shorts) ytm-playlist-panel-renderer .header,' +
                    'html:not(.fokk-yt-shorts) .playlist-panel-header {' +
                    '  padding: 12px 14px 10px !important;' +
                    '  background: transparent !important;' +
                    '}' +
                    'html.fokk-yt-light:not(.fokk-yt-shorts) ytm-playlist-panel-renderer .header,' +
                    'html.fokk-yt-light:not(.fokk-yt-shorts) .playlist-panel-header {' +
                    '  border-bottom: 0.5px solid rgba(15, 23, 42, 0.06) !important;' +
                    '}' +
                    'html.fokk-yt-dark:not(.fokk-yt-shorts) ytm-playlist-panel-renderer .header,' +
                    'html.fokk-yt-dark:not(.fokk-yt-shorts) .playlist-panel-header {' +
                    '  border-bottom: 0.5px solid rgba(255, 255, 255, 0.07) !important;' +
                    '}' +
                    'html:not(.fokk-yt-shorts) ytm-playlist-panel-renderer .header .title,' +
                    'html:not(.fokk-yt-shorts) .playlist-panel-header .title {' +
                    '  font-weight: 700 !important;' +
                    '  letter-spacing: -0.012em !important;' +
                    '}' +
                    'html:not(.fokk-yt-shorts) ytm-playlist-panel-video-wrapper-renderer {' +
                    '  background: transparent !important;' +
                    '}' +
                    'html:not(.fokk-yt-shorts) ytm-playlist-panel-video-renderer {' +
                    '  padding: 8px 10px !important;' +
                    '  margin: 2px 6px !important;' +
                    '  border-radius: 12px !important;' +
                    '  background: transparent !important;' +
                    '  box-sizing: border-box !important;' +
                    '}' +
                    'html.fokk-yt-light:not(.fokk-yt-shorts) ytm-playlist-panel-video-renderer[selected],' +
                    'html.fokk-yt-light:not(.fokk-yt-shorts) ytm-playlist-panel-video-renderer.selected {' +
                    '  background-color: rgba(15, 23, 42, 0.07) !important;' +
                    '}' +
                    'html.fokk-yt-dark:not(.fokk-yt-shorts) ytm-playlist-panel-video-renderer[selected],' +
                    'html.fokk-yt-dark:not(.fokk-yt-shorts) ytm-playlist-panel-video-renderer.selected {' +
                    '  background-color: rgba(255, 255, 255, 0.10) !important;' +
                    '}' +
                    'html:not(.fokk-yt-shorts) ytm-playlist-panel-video-renderer .media-item-thumbnail-container,' +
                    'html:not(.fokk-yt-shorts) ytm-playlist-panel-video-renderer ytm-thumbnail-cover,' +
                    'html:not(.fokk-yt-shorts) ytm-playlist-panel-video-renderer img {' +
                    '  border-radius: 8px !important;' +
                    '  overflow: hidden !important;' +
                    '}' +
                    'html:not(.fokk-yt-shorts) ytm-compact-playlist-renderer,' +
                    'html:not(.fokk-yt-shorts) ytm-playlist-renderer,' +
                    'html:not(.fokk-yt-shorts) ytm-playlist-video-renderer {' +
                    '  padding: 8px 12px !important;' +
                    '  box-sizing: border-box !important;' +
                    '}' +
                    'html:not(.fokk-yt-shorts) ytm-compact-playlist-renderer .media-item-thumbnail-container,' +
                    'html:not(.fokk-yt-shorts) ytm-playlist-renderer .media-item-thumbnail-container,' +
                    'html:not(.fokk-yt-shorts) ytm-playlist-video-renderer .media-item-thumbnail-container,' +
                    'html:not(.fokk-yt-shorts) ytm-playlist-thumbnail-renderer,' +
                    'html:not(.fokk-yt-shorts) yt-collections-stack,' +
                    'html:not(.fokk-yt-shorts) .yt-collection-thumbnail-view-model {' +
                    '  border-radius: 12px !important;' +
                    '  overflow: hidden !important;' +
                    '}' +
                    'html:not(.fokk-yt-shorts) .collections-stack-wiz__collection-stack1,' +
                    'html:not(.fokk-yt-shorts) .collections-stack-wiz__collection-stack2,' +
                    'html:not(.fokk-yt-shorts) .ytCollectionsStackCollectionStack1,' +
                    'html:not(.fokk-yt-shorts) .ytCollectionsStackCollectionStack2 {' +
                    '  border-radius: 10px 10px 0 0 !important;' +
                    '}' +
                    'html:not(.fokk-yt-shorts) ytm-playlist-header-renderer {' +
                    '  padding: 12px 14px !important;' +
                    '  box-sizing: border-box !important;' +
                    '}' +
                    'html:not(.fokk-yt-shorts) ytm-playlist-header-renderer .playlist-header-thumbnail,' +
                    'html:not(.fokk-yt-shorts) ytm-playlist-header-renderer .media-item-thumbnail-container {' +
                    '  border-radius: 14px !important;' +
                    '  overflow: hidden !important;' +
                    '}' +
                    'html:not(.fokk-yt-shorts) ytm-playlist-header-renderer button,' +
                    'html:not(.fokk-yt-shorts) ytm-playlist-header-renderer .yt-spec-button-shape-next {' +
                    '  border-radius: 999px !important;' +
                    '}';
                (document.head || document.documentElement).appendChild(style);
            }

            syncYtColorSchemeClass();
            injectYouTubeGlassStylesheet();

            var obs = new MutationObserver(function(mutations) {
                var hrefChanged = window.location.href !== lastYtHref;
                if (hrefChanged) {
                    lastYtHref = window.location.href;
                }
                var themeChanged = false;
                var nonSelfChildChange = false;
                for (var i = 0; i < mutations.length; i++) {
                    var m = mutations[i];
                    if (m.attributeName === 'dark' || m.attributeName === 'darker-dark-theme') {
                        themeChanged = true;
                        break;
                    }
                    if (m.type === 'childList') {
                        var tgt = m.target;
                        if (!tgt || !tgt.id || tgt.id.indexOf('__fokk') !== 0) {
                            nonSelfChildChange = true;
                        }
                    } else if (m.attributeName === 'data-mode') {
                        nonSelfChildChange = true;
                    }
                }
                if (hrefChanged || themeChanged) {
                    syncYtColorSchemeClass();
                } else if (nonSelfChildChange) {
                    var isWatchNow = (window.location.pathname || '').indexOf('/watch') === 0;
                    if (isWatchNow && !document.getElementById('__fokk_yt_watch_back')) {
                        ensureWatchBackArrow(true);
                    }
                    scheduleYtLayoutSync();
                }
            });
            obs.observe(document.documentElement, {
                attributes: true,
                attributeFilter: ['dark', 'darker-dark-theme', 'data-mode'],
                childList: true,
                subtree: true
            });

            var ytChipFollowRaf = 0;
            var ytChipFollowUntil = 0;
            function syncYtHeaderChipFrame() {
                ytChipFollowRaf = 0;
                var html = document.documentElement;
                if (!html || html.classList.contains('fokk-yt-shorts') || html.classList.contains('fokk-yt-watch')) return;
                var hdr = document.querySelector('.mobile-topbar-header, ytm-mobile-topbar-renderer');
                if (hdr) {
                    var safeTopPx = readSafeTopPx();
                    var hdrBaseH = Math.max(48 + safeTopPx, Math.round(hdr.offsetHeight || 48));
                    var hdrBottom = Math.max(safeTopPx, Math.round(hdr.getBoundingClientRect().bottom));
                    var chipShift = Math.min(0, Math.max(-(hdrBaseH - safeTopPx), hdrBottom - hdrBaseH));
                    lastYtChipBaseTop = setRootCssIfChanged(html, '--fokk-yt-chip-base-top', hdrBaseH + 'px', lastYtChipBaseTop);
                    lastYtChipTop = setRootCssIfChanged(html, '--fokk-yt-chip-shift', chipShift + 'px', lastYtChipTop);
                }
                if (Date.now() < ytChipFollowUntil) {
                    ytChipFollowRaf = requestAnimationFrame(syncYtHeaderChipFrame);
                }
            }
            function bumpYtHeaderChipTracker() {
                ytChipFollowUntil = Date.now() + 550;
                if (!ytChipFollowRaf) {
                    ytChipFollowRaf = requestAnimationFrame(syncYtHeaderChipFrame);
                }
            }
            window.addEventListener('scroll', function() {
                bumpYtHeaderChipTracker();
                scheduleYtLayoutSync(false);
            }, { passive: true });
            document.addEventListener('touchmove', bumpYtHeaderChipTracker, { capture: true, passive: true });
            document.addEventListener('transitionstart', function(ev) {
                if (ev.target && ev.target.matches && ev.target.matches('.mobile-topbar-header, ytm-mobile-topbar-renderer')) {
                    bumpYtHeaderChipTracker();
                }
            }, { capture: true, passive: true });
            document.addEventListener('transitionend', function(ev) {
                if (ev.target && ev.target.matches && ev.target.matches('.mobile-topbar-header, ytm-mobile-topbar-renderer')) {
                    syncYtHeaderChipFrame();
                }
            }, { capture: true, passive: true });
            var ytResizeTimer = null;
            window.addEventListener('resize', function() {
                if (ytResizeTimer) clearTimeout(ytResizeTimer);
                ytResizeTimer = setTimeout(function() {
                    ytResizeTimer = null;
                    scheduleYtLayoutSync(false);
                }, 100);
            }, { passive: true });
            document.addEventListener('click', function() {
                setTimeout(function() { scheduleYtLayoutSync(true); }, 60);
                setTimeout(function() { scheduleYtLayoutSync(true); }, 240);
            }, { capture: true, passive: true });
            document.addEventListener('focusin', scheduleYtLayoutSync, { capture: true, passive: true });
            document.addEventListener('input', scheduleYtLayoutSync, { capture: true, passive: true });
            document.addEventListener('playing', scheduleYtHudSyncBurst, { capture: true, passive: true });
            document.addEventListener('play', scheduleYtHudSyncBurst, { capture: true, passive: true });
            document.addEventListener('pause', scheduleYtHudSyncBurst, { capture: true, passive: true });
            document.addEventListener('ended', scheduleYtHudSyncBurst, { capture: true, passive: true });
            document.addEventListener('seeking', scheduleYtHudSyncBurst, { capture: true, passive: true });
            document.addEventListener('seeked', scheduleYtHudSyncBurst, { capture: true, passive: true });
            window.addEventListener('yt-navigate-start', function() {
                document.documentElement.style.removeProperty('--fokk-yt-app-pad-top');
                document.querySelectorAll('[data-fokk-pl-user-scrolled], [data-fokk-pl-top-url]').forEach(function(el) {
                    el.removeAttribute('data-fokk-pl-user-scrolled');
                    el.removeAttribute('data-fokk-pl-top-url');
                });
                syncYtColorSchemeClass();
            }, { passive: true });
            window.addEventListener('yt-navigate-finish', function() {
                syncYtColorSchemeClass();
                setTimeout(syncYtColorSchemeClass, 180);
                window.__fokkScanBottomControls();
            }, { passive: true });
            window.addEventListener('popstate', function() {
                syncYtColorSchemeClass();
                setTimeout(syncYtColorSchemeClass, 180);
                window.__fokkScanBottomControls();
            }, { passive: true });
            document.addEventListener('fullscreenchange', syncYtColorSchemeClass, { passive: true });
            document.addEventListener('webkitfullscreenchange', syncYtColorSchemeClass, { passive: true });

            document.addEventListener('DOMContentLoaded', function() {
                syncYtColorSchemeClass();
                injectYouTubeGlassStylesheet();
                setTimeout(syncYtColorSchemeClass, 250);
                setTimeout(syncYtColorSchemeClass, 800);
                window.__fokkScanBottomControls();
            }, { once: true });
        } catch (_) {}
    })();


    // =========================================================================
    // 2. SPECULATIVE TOUCH DECELERATION & HOVER PRE-WARMER
    // Resolves DNS and warms TCP/TLS before finger clicks link (0ms latency feel)
    // =========================================================================
    try {
        let prewarmedUrls = new Set();
        let hoverTimer = null;

        function checkAndPrewarm(el) {
            if (!el || typeof el.closest !== 'function') return;
            const anchor = el.closest('a[href]');
            if (!anchor) return;
            const href = anchor.href;
            if (!href || !href.startsWith('http') || prewarmedUrls.has(href)) return;
            prewarmedUrls.add(href);
            if (window.FokkShieldBridge && typeof window.FokkShieldBridge.preWarmUrl === 'function') {
                window.FokkShieldBridge.preWarmUrl(href);
            }
        }

        document.addEventListener('touchstart', function(e) {
            if (e.target) checkAndPrewarm(e.target);
        }, { passive: true });

        document.addEventListener('pointerover', function(e) {
            if (hoverTimer) clearTimeout(hoverTimer);
            hoverTimer = setTimeout(() => {
                if (e.target) checkAndPrewarm(e.target);
            }, 60);
        }, { passive: true });
    } catch(e) {}


    // =========================================================================
    // 5. UNIVERSAL VIDEO STREAM SNIFFER
    // Detects HTML5 video streams, HLS .m3u8, MP4, and notifies Android host
    // =========================================================================
    (function installUniversalVideoSniffer() {
        const sniffedUrls = new Set();

        function reportVideoUrl(url) {
            if (!url || typeof url !== 'string') return;
            const pageHost = (window.location.hostname || '').toLowerCase();
            if (pageHost.includes('youtube.com') || pageHost.includes('youtu.be')) return;
            const cleanUrl = url.trim();
            if (!cleanUrl.startsWith('http') || sniffedUrls.has(cleanUrl)) return;
            if (cleanUrl.includes('googlevideo.com') || cleanUrl.includes('youtube.com') || cleanUrl.includes('googleads') || cleanUrl.includes('doubleclick') || cleanUrl.includes('stats/ads')) return;

            const isMedia = cleanUrl.includes('.mp4') || cleanUrl.includes('.m3u8') ||
                            cleanUrl.includes('.webm') || cleanUrl.includes('.mpd') ||
                            cleanUrl.includes('videoplayback') || cleanUrl.includes('/video/');

            if (isMedia) {
                sniffedUrls.add(cleanUrl);
                try {
                    if (window.FokkVideoBridge && typeof window.FokkVideoBridge.onVideoFound === 'function') {
                        window.FokkVideoBridge.onVideoFound(cleanUrl, document.title || 'Video Stream');
                    }
                } catch(e) {}
            }
        }

        try {
            const desc = Object.getOwnPropertyDescriptor(HTMLMediaElement.prototype, 'src');
            if (desc && desc.set) {
                const origSet = desc.set;
                desc.set = function(val) {
                    reportVideoUrl(val);
                    return origSet.call(this, val);
                };
                Object.defineProperty(HTMLMediaElement.prototype, 'src', desc);
            }
        } catch(e) {}

        function scanVideos() {
            if (document.hidden) return;
            document.querySelectorAll('video').forEach(function(v) {
                if (v.src) reportVideoUrl(v.src);
                v.querySelectorAll('source').forEach(function(s) {
                    if (s.src) reportVideoUrl(s.src);
                });
            });
        }

        setInterval(scanVideos, 3000);
        setTimeout(scanVideos, 1200);
        document.addEventListener('visibilitychange', function() {
            if (!document.hidden) scanVideos();
        }, { passive: true });
    })();

    // =========================================================================
    // 6. MX-PLAYER FULLSCREEN WEB VIDEO GESTURES
    // Swipe left 45% = Brightness, Swipe right 45% = Volume, Double-tap = Seek
    // =========================================================================
    (function installVideoGestures() {
        // YouTube mobile already provides native double-tap 10s seek and touch controls.
        // Intercepting touches on YouTube causes double-seeking, audio/video desync, and pause glitches.
        if (window.location.hostname.includes('youtube.com')) return;

        let touchStartX = 0;
        let touchStartY = 0;
        let lastTapTime = 0;
        let activeGestureVideo = null;

        document.addEventListener('touchstart', function(e) {
            const video = e.target.closest('video');
            if (!video) {
                activeGestureVideo = null;
                return;
            }
            activeGestureVideo = video;
            if (e.touches && e.touches.length === 1) {
                const t = e.touches[0];
                touchStartX = t.clientX;
                touchStartY = t.clientY;

                const now = Date.now();
                if (now - lastTapTime < 320) {
                    const rect = video.getBoundingClientRect();
                    const relX = (t.clientX - rect.left) / (rect.width || 1);
                    if (relX < 0.35) {
                        video.currentTime = Math.max(0, video.currentTime - 10);
                        if (window.FokkVideoBridge && typeof window.FokkVideoBridge.onSeekFeedback === 'function') {
                            window.FokkVideoBridge.onSeekFeedback(-10);
                        }
                    } else if (relX > 0.65) {
                        video.currentTime = Math.min(video.duration || 99999, video.currentTime + 10);
                        if (window.FokkVideoBridge && typeof window.FokkVideoBridge.onSeekFeedback === 'function') {
                            window.FokkVideoBridge.onSeekFeedback(10);
                        }
                    } else {
                        if (typeof window.__fokkToggleVideoZoom === 'function') {
                            window.__fokkToggleVideoZoom();
                        }
                    }
                }
                lastTapTime = now;
            }
        }, { passive: true });

        document.addEventListener('touchmove', function(e) {
            if (!activeGestureVideo || !e.touches || e.touches.length !== 1) return;
            const t = e.touches[0];
            const rect = activeGestureVideo.getBoundingClientRect();
            // Leave bottom 24% of player untouched so time-bar / scrubber dragging is completely smooth
            if (t.clientY > rect.top + rect.height * 0.76) return;
            const dy = touchStartY - t.clientY;
            const dx = t.clientX - touchStartX;

            if (Math.abs(dy) > 25 && Math.abs(dy) > Math.abs(dx) * 1.5) {
                const rect = activeGestureVideo.getBoundingClientRect();
                const relX = (touchStartX - rect.left) / (rect.width || 1);
                const deltaPercent = (dy / (rect.height || 300)) * 100;
                touchStartY = t.clientY;

                if (relX < 0.45) {
                    if (window.FokkVideoBridge && typeof window.FokkVideoBridge.adjustBrightness === 'function') {
                        window.FokkVideoBridge.adjustBrightness(deltaPercent);
                    }
                } else if (relX > 0.55) {
                    if (window.FokkVideoBridge && typeof window.FokkVideoBridge.adjustVolume === 'function') {
                        window.FokkVideoBridge.adjustVolume(deltaPercent);
                    }
                }
            }
        }, { passive: true });
    })();

    // =========================================================================
    // HTML5 & YouTube Video Zoom to Fill Engine
    // =========================================================================
    (function installVideoZoomEngine() {
        let isVideoFillActive = false;

        function showInPageZoomBadge(text) {
            try {
                let badge = document.getElementById('__fokk_video_zoom_hud');
                if (!badge) {
                    badge = document.createElement('div');
                    badge.id = '__fokk_video_zoom_hud';
                    badge.style.cssText = 'position:fixed;top:36px;left:50%;transform:translateX(-50%);z-index:2147483647;background:rgba(18,20,24,0.88);color:#fff;padding:8px 18px;border-radius:20px;font-size:13px;font-weight:600;font-family:system-ui,-apple-system,sans-serif;pointer-events:none;transition:opacity 0.25s ease, transform 0.25s ease;box-shadow:0 4px 16px rgba(0,0,0,0.45);border:1px solid rgba(255,255,255,0.15);';
                    (document.body || document.documentElement).appendChild(badge);
                }
                badge.textContent = text;
                badge.style.opacity = '1';
                badge.style.transform = 'translateX(-50%) translateY(0)';
                if (badge.__timer) clearTimeout(badge.__timer);
                badge.__timer = setTimeout(function() {
                    badge.style.opacity = '0';
                    badge.style.transform = 'translateX(-50%) translateY(-6px)';
                }, 1300);
            } catch (_) {}
        }

        window.__fokkToggleVideoZoom = function(forceFill) {
            try {
                if (typeof forceFill === 'boolean') {
                    isVideoFillActive = forceFill;
                } else {
                    isVideoFillActive = !isVideoFillActive;
                }
                const videos = document.querySelectorAll('video');
                videos.forEach(function(vid) {
                    if (isVideoFillActive) {
                        vid.style.setProperty('object-fit', 'cover', 'important');
                        vid.setAttribute('data-fokk-zoomed', 'true');
                    } else {
                        vid.style.setProperty('object-fit', 'contain', 'important');
                        vid.removeAttribute('data-fokk-zoomed');
                    }
                });
                showInPageZoomBadge(isVideoFillActive ? 'Zoomed to fill' : 'Fit to screen');
                return isVideoFillActive;
            } catch (e) {
                return false;
            }
        };

        window.__fokkResetVideoZoom = function() {
            try {
                isVideoFillActive = false;
                const videos = document.querySelectorAll('video[data-fokk-zoomed]');
                videos.forEach(function(vid) {
                    vid.style.setProperty('object-fit', 'contain', 'important');
                    vid.removeAttribute('data-fokk-zoomed');
                });
            } catch (e) {}
        };
    })();

})();

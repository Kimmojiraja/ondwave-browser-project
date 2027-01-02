// Fokk Shield optional browser-side cosmetic filters
(function() {
    'use strict';
    if (window.__fokkshield_loaded) return;
    window.__fokkshield_loaded = true;

    const currentHost = ((window.location && window.location.hostname) || '').toLowerCase();
    const currentHref = ((window.location && window.location.href) || '').toLowerCase();
    const currentPath = ((window.location && window.location.pathname) || '').toLowerCase();
    if (currentHost.includes('webxprt') || currentHost.includes('principledtechnologies') || currentHost.includes('browserbench') ||
        currentHost.includes('speedometer') || currentHost.includes('kraken-benchmark') || currentHost.includes('octane') ||
        currentHost.includes('jetstream') || currentHost.includes('motionmark')) {
        return; // Zero overhead on performance benchmarking suites!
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
        return; // Never tamper with bot-verification, captcha, Meta login, or OAuth frames!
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

    function isInstagramAuthSurface() {
        return (window.location.hostname || '').toLowerCase().includes('instagram.com') && isAnyAuthDomOrPath();
    }

    function hostIs(name) {
        return currentHost === name || currentHost.endsWith('.' + name);
    }
    const href = ((window.location && window.location.href) || '').toLowerCase();
    const isFragileSocialApp = hostIs('x.com') || hostIs('twitter.com') || hostIs('instagram.com') ||
        hostIs('threads.net') || hostIs('facebook.com') || href.includes('//x.com') || href.includes('//twitter.com');
    const isYouTube = hostIs('youtube.com') || hostIs('youtu.be') || currentHost.endsWith('.youtube.com');
    function realDocHidden() {
        return typeof window.__fokk_realDocHidden === 'function' ? !!window.__fokk_realDocHidden() : !!document.hidden;
    }

    // X (Twitter) SPA: Safe CSS + non-destructive display:none hiding for Promoted/Ad tweets.
    // Never mutate React/Relay JSON or remove DOM nodes (which crashes X's virtualizer).
    if (hostIs('x.com') || hostIs('twitter.com') || href.includes('//x.com') || href.includes('//twitter.com')) {
        try {
            const installXCosmetic = function() {
                if (!document.getElementById('fokk-x-cosmetic') && (document.head || document.documentElement)) {
                    const st = document.createElement('style');
                    st.id = 'fokk-x-cosmetic';
                    st.textContent = [
                        'div[data-testid="cellInnerDiv"]:has([data-testid="placementTracking"]) { display: none !important; }',
                        'div[data-testid="UserCell"]:has(path[d$="10H8.996V8h7v7z"]) { display: none !important; }',
                        'div[data-testid="trend"]:has(path[d$="10H8.996V8h7v7z"]) { display: none !important; }',
                        'a[href*="src=promoted_trend_click"], .promoted-account { display: none !important; }'
                    ].join('\n');
                    (document.head || document.documentElement).appendChild(st);
                }
            };
            const hideXAdCells = function() {
                const cells = document.querySelectorAll('div[data-testid="cellInnerDiv"]');
                for (let i = 0; i < cells.length; i++) {
                    const cell = cells[i];
                    if (cell.dataset.fokkAdChecked) continue;
                    const spans = cell.querySelectorAll('span');
                    let isAd = false;
                    for (let j = 0; j < spans.length; j++) {
                        const txt = (spans[j].textContent || '').trim();
                        if ((txt === 'Ad' || txt === 'Promoted') && !spans[j].closest('[data-testid="tweetText"]')) {
                            isAd = true;
                            break;
                        }
                    }
                    if (isAd) {
                        cell.style.setProperty('display', 'none', 'important');
                        cell.dataset.fokkAdChecked = '1';
                    }
                }
            };
            installXCosmetic();
            if (document.readyState === 'loading') {
                document.addEventListener('DOMContentLoaded', function() { installXCosmetic(); hideXAdCells(); }, { once: true });
            } else {
                hideXAdCells();
            }
            let xTimer = null;
            const xObs = new MutationObserver(function() {
                if (xTimer) return;
                xTimer = setTimeout(function() { xTimer = null; hideXAdCells(); }, 250);
            });
            xObs.observe(document.documentElement, { childList: true, subtree: true });
        } catch (_) {}
        return;
    }

    // =========================================================================
    // Dynamic Anti-Fingerprint Cloak: Safe Protections (Non-destructive to bot checkers)
    // Avoids altering Canvas prototypes which triggers Cloudflare/Kasada/PerimeterX bot blocks.
    // =========================================================================
    function installAntiFingerprintCloak() {
        if (window.__fokk_cloak_active) return;
        window.__fokk_cloak_active = true;

        // AudioContext Fingerprint Neutralizer (Safe & Non-intrusive)
        try {
            const AudioCtx = window.AudioContext || window.webkitAudioContext;
            if (AudioCtx && AudioCtx.prototype.createAnalyser) {
                const origCreateAnalyser = AudioCtx.prototype.createAnalyser;
                AudioCtx.prototype.createAnalyser = function() {
                    const analyser = origCreateAnalyser.apply(this, arguments);
                    try {
                        const origGetFloatFreq = analyser.getFloatFrequencyData;
                        if (origGetFloatFreq) {
                            analyser.getFloatFrequencyData = function(array) {
                                origGetFloatFreq.apply(this, arguments);
                                for (let i = 0; i < array.length; i += 16) {
                                    array[i] += 0.00001;
                                }
                            };
                        }
                    } catch(e) {}
                    return analyser;
                };
            }
        } catch(e) {}
    }

    // =========================================================================
    // Main World Defusers: Hooks prototypes (Response.prototype.json, JSON.parse,
    // window.open, XMLHttpRequest) inside the page's actual V8 execution context.
    // =========================================================================
    function installMainWorldDefusers() {
        if (window.__fokk_main_defused) return;
        window.__fokk_main_defused = true;

        // Anti-bot Cloak: clear navigator.webdriver only if true (avoid tampering with userAgentData which breaks Turnstile)
        try {
            if (navigator.webdriver === true) {
                Object.defineProperty(navigator, 'webdriver', {
                    get: function() { return undefined; },
                    configurable: true
                });
            }
        } catch (_) {}

        // 0. Intelligent Popunder & Malicious window.open Defuser (strictly skips YouTube)
        if (!isYouTube) try {
            const POPUNDER_AD_RX = /(?:exoclick|exosrv|exdynsrv|realsrv|magsrv|pemsrv|trafficjunky|juicyads|jads\.co|tsyndicate|popads|popcash|popunder|propellerads|propeller|adsterra|clickadu|clickaine|hilltopads|monetag|syndicate|onclick|directrev|cam4|camsoda|chaturbate|stripchat|strip\.chat|stripst\.|strpst\.|bongacams|admaven|twinred|trafficstars|trafficfactory|traffichaus|plugrush|livejasmin|doublepimp|ad-score|adcash|kadam|rollerads|crakrevenue|crackrevenue|bidgear|galaksion|richads|evadav|mybid|acscdn|adxadserv|flirtify|ocarinaboot|xhamsterlive|xhamstercams|xhspot|xhwide|rockpoint\.|alaska\.xh|brick\.xh|marine\.xh|port7\.xh|rambo\.xh|fido\.xh|valentine\.xh|wonder\.xh|1xbet|parimatch|melbet|mostbet|4rabet|spotpagetype=|spottag)/i;
            const origWindowOpen = window.open;
            window.open = function(url, target, features) {
                if (url && typeof url === 'string' && POPUNDER_AD_RX.test(url)) {
                    console.warn('[Fokk Shield] Disarmed popunder window.open to ad:', url);
                    return null;
                }
                return origWindowOpen.apply(this, arguments);
            };
            // Neutralize invisible full-screen click-hijack ad catcher overlays common on adult/streaming sites
            document.addEventListener('pointerdown', function(ev) {
                try {
                    const t = ev.target;
                    if (!t || !t.tagName || t === document.body || t === document.documentElement) return;
                    const tag = t.tagName.toLowerCase();
                    if (tag === 'video' || tag === 'audio' || tag === 'input' || tag === 'textarea' || tag === 'button' || tag === 'select' || tag === 'label') return;
                    if (t.closest && t.closest('form, [role="dialog"], [role="menu"], [role="button"], nav, header, footer, [class*="player" i], [id*="player" i], [class*="video" i], [id*="video" i]')) return;
                    const cs = getComputedStyle(t);
                    const z = parseInt(cs.zIndex, 10) || 0;
                    if ((cs.position === 'fixed' || cs.position === 'absolute') && z >= 50) {
                        const r = t.getBoundingClientRect();
                        const vw = window.innerWidth || 0;
                        const vh = window.innerHeight || 0;
                        const bg = cs.backgroundColor || '';
                        const isTransparent = parseFloat(cs.opacity || '1') < 0.05 || bg === 'transparent' || bg === 'rgba(0, 0, 0, 0)';
                        const isEmptyCatcher = !t.textContent.trim() && !t.querySelector('video, audio, input, button, img, svg, h1, h2, h3, p');
                        if (vw > 0 && vh > 0 && r.width >= vw * 0.7 && r.height >= vh * 0.7 && isTransparent && isEmptyCatcher) {
                            t.style.setProperty('pointer-events', 'none', 'important');
                            t.style.setProperty('display', 'none', 'important');
                            ev.preventDefault();
                            ev.stopPropagation();
                        }
                    }
                } catch (_) {}
            }, { capture: true, passive: false });
        } catch(e) {}

        // 1. Reddit & Instagram Pre-Emptive Feed Data Sanitizers (zero YouTube API/player tampering)
        // Reddit GraphQL in-flight feed scrubber
        function sanitizeRedditData(data) {
            if (!data || typeof data !== 'object') return false;
            let modified = false;
            function cleanArray(arr, depth) {
                if (!Array.isArray(arr) || depth > 8) return;
                for (let i = arr.length - 1; i >= 0; i--) {
                    const item = arr[i];
                    if (!item || typeof item !== 'object') continue;
                    if (item.is_promoted === true ||
                        item.isPromoted === true ||
                        item.__typename === 'AdPost' ||
                        item.__typename === 'PromotedPost' ||
                        item.adMetadata ||
                        item.adPlacementMetadata ||
                        (item.node && (item.node.is_promoted === true || item.node.__typename === 'AdPost' || item.node.adMetadata)) ||
                        (item.data && (item.data.is_promoted === true || item.data.promoted === true))) {
                        arr.splice(i, 1);
                        modified = true;
                    } else {
                        cleanObject(item, depth + 1);
                    }
                }
            }
            function cleanObject(obj, depth) {
                if (!obj || typeof obj !== 'object' || depth > 8) return;
                for (const key in obj) {
                    if (Object.prototype.hasOwnProperty.call(obj, key)) {
                        const val = obj[key];
                        if (Array.isArray(val)) {
                            cleanArray(val, depth + 1);
                        } else if (val && typeof val === 'object') {
                            cleanObject(val, depth + 1);
                        }
                    }
                }
            }
            try { cleanObject(data, 0); } catch (e) {}
            return modified;
        }

        // X (Twitter) GraphQL timeline: Promoted tweets are handled cleanly via cosmetic CSS and DOM hiding.
        // Mutating GraphQL schema/instructions in-flight desyncs Relay and causes React Error Boundary crashes ("Try again").
        function sanitizeXData(data) {
            return false;
        }

        // 2. Response.prototype.json feed scrubber for social feeds (skip auth/login/bloks payloads)
        try {
            if (window.Response && Response.prototype && Response.prototype.json) {
                const origResponseJson = Response.prototype.json;
                Response.prototype.json = async function() {
                    const data = await origResponseJson.apply(this, arguments);
                    if (data && typeof data === 'object') {
                        const host = (window.location.hostname || '').toLowerCase();
                        const resUrl = (this && typeof this.url === 'string') ? this.url.toLowerCase() : '';
                        const isAuthEndpoint = /\/(?:accounts|login|bloks|checkpoint|challenge|two_factor|consent|fxcal|oauth)/.test(resUrl);
                        if (host.includes('reddit.com')) sanitizeRedditData(data);
                        else if (host.includes('instagram.com') && !isAuthEndpoint && !isInstagramAuthSurface()) sanitizeInstagramData(data);
                    }
                    return data;
                };
            }
        } catch (e) {}

        // Canvas and WebGL noise trips bot checks on social apps and dirties YouTube frames.
        try {
            if (!isFragileSocialApp && !isYouTube && !isAnyAuthDomOrPath()) installAntiFingerprintCloak();
        } catch(e) {}

        // 3. XMLHttpRequest.prototype.response getter (for responseType === 'json')
        try {
            if (window.XMLHttpRequest && XMLHttpRequest.prototype) {
                const origXhrGetter = Object.getOwnPropertyDescriptor(XMLHttpRequest.prototype, 'response')?.get;
                if (origXhrGetter) {
                    Object.defineProperty(XMLHttpRequest.prototype, 'response', {
                        get: function() {
                            const res = origXhrGetter.apply(this);
                            if (this.responseType === 'json' && res && typeof res === 'object') {
                                const host = (window.location.hostname || '').toLowerCase();
                                const targetUrl = (this._fokkTargetUrl || '').toLowerCase();
                                const isAuthEndpoint = /\/(?:accounts|login|bloks|checkpoint|challenge|two_factor|consent|fxcal|oauth)/.test(targetUrl);
                                if (host.includes('reddit.com')) sanitizeRedditData(res);
                                else if (host.includes('instagram.com') && !isAuthEndpoint && !isInstagramAuthSurface()) sanitizeInstagramData(res);
                            }
                            return res;
                        },
                        configurable: true
                    });
                }
            }
        } catch (e) {}

        // Instagram response scrubber (only sets modified=true when ad items were actually removed)
        function sanitizeInstagramData(data) {
            if (!data || typeof data !== 'object') return false;
            if (data.status === 'fail' || data.challenge || data.two_factor_required || data.two_factor_info || data.checkpoint_url) {
                return false;
            }
            let modified = false;
            try {
                // GraphQL timeline connection
                if (data.data && data.data.xdt_api__v1__feed__timeline__connection) {
                    const conn = data.data.xdt_api__v1__feed__timeline__connection;
                    if (Array.isArray(conn.edges)) {
                        const prevLen = conn.edges.length;
                        conn.edges = conn.edges.filter(function(edge) {
                            const node = edge && edge.node;
                            if (!node) return true;
                            if (node.__typename === 'XDTFeedItem' && node.media_or_ad) {
                                return !node.media_or_ad.ad_id && !node.media_or_ad.is_paid_partnership && !node.media_or_ad.sponsored_data;
                            }
                            if (node.is_ad || node.is_sponsored || (node.media_or_ad && node.media_or_ad.ad_id)) return false;
                            return true;
                        });
                        if (conn.edges.length < prevLen) modified = true;
                    }
                }

                // GraphQL stories/reels connection
                if (data.data && data.data.xdt_api__v1__feed__reels_tray__connection) {
                    const conn = data.data.xdt_api__v1__feed__reels_tray__connection;
                    if (Array.isArray(conn.edges)) {
                        const prevLen = conn.edges.length;
                        conn.edges = conn.edges.filter(function(edge) {
                            const node = edge && edge.node;
                            if (!node) return true;
                            if (node.is_ad || (node.media_or_ad && node.media_or_ad.ad_id)) return false;
                            return true;
                        });
                        if (conn.edges.length < prevLen) modified = true;
                    }
                }

                // REST timeline feed items
                if (Array.isArray(data.feed_items)) {
                    const prevLen = data.feed_items.length;
                    data.feed_items = data.feed_items.filter(function(item) {
                        if (item.ad_id || item.is_sponsored || item.sponsored_data) return false;
                        if (item.media_or_ad && (item.media_or_ad.ad_id || item.media_or_ad.sponsored_data || item.media_or_ad.is_paid_partnership)) return false;
                        return true;
                    });
                    if (data.feed_items.length < prevLen) modified = true;
                }

                // REST general items (Protected: preserve Instagram notification / inbox items)
                if (Array.isArray(data.items)) {
                    const prevLen = data.items.length;
                    data.items = data.items.filter(function(item) {
                        if (!item) return true;
                        if (item.story_type !== undefined || item.notification_type !== undefined || item.args !== undefined) {
                            return true;
                        }
                        if (item.ad_id || item.is_sponsored || item.sponsored_data || (item.ad_type && item.ad_type !== '')) return false;
                        if (item.media_or_ad && (item.media_or_ad.ad_id || item.media_or_ad.sponsored_data || item.media_or_ad.is_paid_partnership || (item.media_or_ad.ad_type && item.media_or_ad.ad_type !== ''))) return false;
                        return true;
                    });
                    if (data.items.length < prevLen) modified = true;
                }

                // Injected items (newer Instagram API wraps ads inside injected_items)
                if (Array.isArray(data.injected_items)) {
                    const prevLen = data.injected_items.length;
                    data.injected_items = data.injected_items.filter(function(item) {
                        if (!item) return true;
                        if (item.item_type && item.item_type !== 'media') return false;
                        if (item.ad_id || item.is_sponsored || item.sponsored_data || item.ad_type) return false;
                        return true;
                    });
                    if (data.injected_items.length < prevLen) modified = true;
                }

                // Top-level response with embedded edge containers
                if (data.data) {
                    ['user', 'xdt_api__v1__media__shortcode__web_info', 'xdt_api__v1__media__media_aware_shortcode'].forEach(function(key) {
                        const container = data.data[key];
                        if (container && container.edge_web_feed_timeline) {
                            const edges = container.edge_web_feed_timeline.edges;
                            if (Array.isArray(edges)) {
                                const prevLen = edges.length;
                                container.edge_web_feed_timeline.edges = edges.filter(function(edge) {
                                    const node = edge && edge.node;
                                    if (!node) return true;
                                    if (node.__typename === 'GraphSponsoredUser' || node.__typename === 'XDTAdMedia') return false;
                                    if (node.is_promoted) return false;
                                    if (node.media_or_ad && (node.media_or_ad.ad_id || node.media_or_ad.is_paid_partnership)) return false;
                                    return true;
                                });
                                if (container.edge_web_feed_timeline.edges.length < prevLen) modified = true;
                            }
                        }
                    });
                }
            } catch (e) {}
            return modified;
        }

        // 2. Network Hook: XHR response text interceptor (Response.prototype.json handles fetch in memory)
        if (window.XMLHttpRequest) {
            const origOpen = XMLHttpRequest.prototype.open;
            const origSend = XMLHttpRequest.prototype.send;
            XMLHttpRequest.prototype.open = function(method, url) {
                this._fokkTargetUrl = url;
                return origOpen.apply(this, arguments);
            };
            XMLHttpRequest.prototype.send = function(body) {
                if (this._fokkTargetUrl && typeof this._fokkTargetUrl === 'string') {
                    // YouTube player/navigation responses: do NOT parse+re-serialize XHR bodies.
                    // Reconstructing manifests delays streaming-data delivery and can leave the
                    // player stuck on a blank/buffering screen (same failure mode as fetch/text
                    // reconstruction). Ad data is still defused page-side via JSON.parse and the
                    // XMLHttpRequest.response getter hooks, and ad requests are blocked natively.
                    const isReddit = this._fokkTargetUrl.includes('/api/v2/graphql') ||
                                     this._fokkTargetUrl.includes('gql.reddit.com');
                    if (isReddit) {
                        const self = this;
                        const modifyRedditResponse = function() {
                            if (self.readyState === 4 && self.status === 200) {
                                try {
                                    const data = JSON.parse(self.responseText);
                                    if (sanitizeRedditData(data)) {
                                        const cleaned = JSON.stringify(data);
                                        Object.defineProperty(self, 'responseText', { value: cleaned, configurable: true });
                                        Object.defineProperty(self, 'response', { value: cleaned, configurable: true });
                                    }
                                } catch (e) {}
                            }
                        };
                        this.addEventListener('readystatechange', modifyRedditResponse, { capture: true });
                        this.addEventListener('load', modifyRedditResponse, { capture: true });
                    }

                    const targetLower = (this._fokkTargetUrl || '').toLowerCase();
                    const isIgFeed = !isInstagramAuthSurface() && (
                        targetLower.includes('/api/v1/feed/timeline/') ||
                        targetLower.includes('/api/v1/feed/reels_tray/') ||
                        targetLower.includes('/api/v1/discover/') ||
                        targetLower.includes('/api/v1/clips/') ||
                        targetLower.includes('/api/v1/feed/user/') ||
                        (targetLower.includes('/graphql/query') && window.location.hostname.includes('instagram.com'))
                    );
                    if (isIgFeed) {
                        const self = this;
                        const modifyResponse = function() {
                            if (self.readyState === 4 && self.status === 200) {
                                try {
                                    const rawText = self.responseText;
                                    if (!rawText || (
                                        !rawText.includes('is_sponsored') &&
                                        !rawText.includes('ad_id') &&
                                        !rawText.includes('injected_items') &&
                                        !rawText.includes('sponsored_data') &&
                                        !rawText.includes('XDTAdMedia') &&
                                        !rawText.includes('GraphSponsoredUser')
                                    )) {
                                        return;
                                    }
                                    const data = JSON.parse(rawText);
                                    if (sanitizeInstagramData(data)) {
                                        const cleaned = JSON.stringify(data);
                                        Object.defineProperty(self, 'responseText', { value: cleaned, configurable: true });
                                        Object.defineProperty(self, 'response', { value: cleaned, configurable: true });
                                    }
                                } catch (e) {}
                            }
                        };
                        this.addEventListener('readystatechange', modifyResponse, { capture: true });
                        this.addEventListener('load', modifyResponse, { capture: true });
                    }
                }
                return origSend.apply(this, arguments);
            };
        }
    }

    // Execute directly in current world
    try { installMainWorldDefusers(); } catch (e) {}

    // Bridge into the page's Main World if running in an Isolated World (e.g. Android addDocumentStartJavaScript)
    try {
        const bridgeScript = document.createElement('script');
        bridgeScript.textContent = '(' + installMainWorldDefusers.toString() + ')();';
        const docRoot = document.head || document.documentElement;
        if (docRoot) {
            docRoot.appendChild(bridgeScript);
            bridgeScript.remove();
        } else {
            const bridgeObserver = new MutationObserver(function() {
                const root = document.head || document.documentElement;
                if (root) {
                    bridgeObserver.disconnect();
                    root.appendChild(bridgeScript);
                    bridgeScript.remove();
                }
            });
            bridgeObserver.observe(document, { childList: true, subtree: true });
        }
    } catch (e) {}

    const cosmeticCss = `
        /* Reddit Feed & Comment Ads */
        shreddit-ad-post,
        shreddit-comments-page-ad,
        shreddit-post[ad-unit],
        shreddit-placement,
        div[slot="ad"],
        [data-faceplate-tracking-context*='"promoted":true'],
        div[data-testid="ad-post"],
        div.promotedlink,
        .native-ad-container,

        /* X (Twitter) Promoted Tweets & Trends */
        div[data-testid="cellInnerDiv"]:has([data-testid="placementTracking"]),
        div[data-testid="placementTracking"],
        div[data-testid="UserCell"]:has(path[d$="10H8.996V8h7v7z"]),
        div[data-testid="trend"]:has(path[d$="10H8.996V8h7v7z"]),
        a[href*="src=promoted_trend_click"],
        .promoted-account,
        .promotion,

        /* Instagram Sponsored & App Promo Hiding (article-scoped so layout wrappers are never collapsed) */
        article:has(a[href*="/about/ads"]),
        div[role="article"]:has(a[href*="/about/ads"]),
        article:has([aria-label="Sponsored" i]),
        div[role="article"]:has([aria-label="Sponsored" i]),
        article:has([aria-label="Paid partnership" i]),
        div[role="article"]:has([aria-label="Paid partnership" i]),
        div[data-testid="banner-mobile-app"],

        /* YouTube Mobile Banner/Text Ad Overlays (keep player skip/controls accessible if an ad renders) */
        .ytp-ad-overlay-container,
        .ytp-ad-text-overlay,
        .ytp-ad-image-overlay,

        /* YouTube ad slot & sponsored shelf renderers (all form factors) */
        ytd-ad-slot-renderer,
        ytm-ad-slot-renderer,
        ytd-compact-ad-slot-renderer,
        ytm-compact-ad-slot-renderer,
        ytd-channel-ad-slot-renderer,
        ytd-video-renderer:has(.yt-ad-badge),
        ytm-video-renderer:has(.yt-ad-badge),


        /* News & Media Article Ad Units (strict token-boundary selectors — never substring [class*="ad-"] or aside[class*="ad"],
           which otherwise wipe out head-container, lead-container, read-wrapper, tab-wrap, and reader asides) */
        div[id^="google_ads"],
        div[id^="div-gpt-ad"],
        div[id^="dfp-ad"],
        div[id^="gpt-ad"],
        div[class~="ad-slot"]:not(:has(video)):not(:has(audio)):not(:has(article)):not(:has(h1)),
        div[class~="ad-container"]:not(:has(video)):not(:has(audio)):not(:has(article)):not(:has(h1)),
        div[class~="ad_wrapper"]:not(:has(video)):not(:has(audio)):not(:has(article)):not(:has(h1)),
        div[class~="ad-wrapper"]:not(:has(video)):not(:has(audio)):not(:has(article)):not(:has(h1)),
        div[class~="ad_container"]:not(:has(video)):not(:has(audio)):not(:has(article)):not(:has(h1)),
        div[class~="advertisement"]:not(:has(video)):not(:has(audio)):not(:has(article)):not(:has(h1)),
        div[class~="sponsored-post"]:not(:has(video)):not(:has(article)),
        div[class~="sponsored-content"]:not(:has(video)):not(:has(article)),
        div[class~="sponsored-stories"]:not(:has(video)):not(:has(article)),
        div[class~="taboola"],
        div[id^="taboola"],
        div[class~="outbrain"],
        div[id^="outbrain"],
        .trc_related_container,
        .trc_rbox_div,
        .OUTBRAIN,
        div[data-ad-placeholder]:not(:has(video)),
        div[data-ad-unit-path]:not(:has(video)),
        aside[class~="ad"],
        aside[class~="ad-slot"],
        aside[class~="ad-container"],
        aside[class~="advertisement"],
        div[class~="sticky-ad"]:not(:has(video)):not(:has(h1)),
        div[class~="bottom-ad"]:not(:has(video)):not(:has(h1)),
        div[class~="floating-ad"]:not(:has(video)):not(:has(h1)),
        div[class~="banner-ad"]:not(:has(video)):not(:has(h1)),
        div[class~="native-ad"]:not(:has(video)):not(:has(h1)),
        div[class~="native-ad-container"]:not(:has(video)):not(:has(h1)),
        div[class~="ad-banner"]:not(:has(video)):not(:has(h1)),
        div[aria-label="Advertisement" i]:not(:has(video)):not(:has(article)),
        div[aria-label="Sponsored" i]:not(:has(video)):not(:has(article)),
        #google_vignette,
        div[id^="google-vignette"],
        div[class~="adthrive"],
        div[class~="mediavine"],
        div[id^="ezoic"],
        div[class~="ezoic"],
        amp-ad,
        amp-embed[type="ad"],
        [data-google-query-id]:not(:has(video)):not(:has(article)):not(:has(h1)),
        [data-testid="ad-slot" i]:not(:has(video)):not(:has(article)):not(:has(h1)),
        [class~="gpt-ad" i]:not(:has(video)):not(:has(article)):not(:has(h1)),
        [id^="gpt-ad" i]:not(:has(video)):not(:has(article)):not(:has(h1)),
        [class~="adunit" i]:not(:has(video)):not(:has(article)):not(:has(h1)),
        [class~="ad-unit" i]:not(:has(video)):not(:has(article)):not(:has(h1)),
        [class~="ad_unit" i]:not(:has(video)):not(:has(article)):not(:has(h1)),
        [class~="in-article-ad" i]:not(:has(video)):not(:has(article)),
        [class~="inarticle-ad" i]:not(:has(video)):not(:has(article)),
        [class~="mid-article-ad" i]:not(:has(video)):not(:has(article)),
        [class~="story-ad" i]:not(:has(video)):not(:has(article)),
        [class~="sticky-footer-ad" i]:not(:has(video)),
        [class~="anchor-ad" i]:not(:has(video)),
        [class~="leaderboard-ad" i]:not(:has(video)),
        [class~="open-in-app" i]:not(:has(video)):not(:has(article)),
        [class~="read-in-app" i]:not(:has(video)):not(:has(article)),
        [class~="app-promo" i]:not(:has(video)):not(:has(article)),

        /* Adult Ad Networks, Floating Cam Teasers & Video Overlays */
        div[id*="exoclick"]:not(:has(video)),
        div[class*="exoclick"]:not(:has(video)),
        iframe[src*="exoclick"],
        iframe[src*="syndication.exoclick"],
        iframe[src*="realsrv"],
        iframe[src*="tsyndicate"],
        iframe[src*="trafficjunky"],
        iframe[src*="juicyads"],
        iframe[src*="ero-advertising"],
        div[class*="trafficjunky"]:not(:has(video)),
        div[id*="trafficjunky"]:not(:has(video)),
        div[class*="juicyads"]:not(:has(video)),
        div[id*="juicyads"]:not(:has(video)),
        div[class*="popcash"]:not(:has(video)),
        div[class*="popads"]:not(:has(video)),
        div[id*="adsterra"]:not(:has(video)),
        div[class*="adsterra"]:not(:has(video)),
        iframe[src*="adsterra"],
        div[class~="cam-box"]:not(:has(video)),
        div[class*="chaturbate"]:not(:has(video)),
        div[class*="stripchat"]:not(:has(video)),
        div[class*="bongacams"]:not(:has(video)),
        div[class*="floating-cam"]:not(:has(video)),
        div[id*="floating-cam"]:not(:has(video)),
        div[class~="ad-under-player"]:not(:has(video)),
        div[class~="player-ad-overlay"]:not(:has(video)),
        div[class~="ad-floating-bottom"]:not(:has(video)),
        div[class~="adult-ad"]:not(:has(video)),

        /* Anti-Adblock Walls & Sticky Blur Overlays (strict token-boundary — never ab-wrap / gate-container) */
        div[class~="adblock-modal"],
        div[id^="adblock-modal"],
        div[class~="adblock-dialog"],
        div[id^="adblock-dialog"],
        div[class~="adblock-overlay"],
        div[id^="adblock-overlay"],
        div[class~="adb-overlay"],
        div[class~="anti-adblock"],
        div[id^="anti-adblock"],
        div[class~="ad-blocker-message"],
        div[id^="ad-blocker-message"],
        .adblock-warning,
        .adblock-gate,
        .adblocker-modal,
        #adblock-gate,
        #adblock-notice,
        .admiral-root,
        div[class^="admiral-"],
        .admiral-overlay,
        div[id^="admiral"],
        div[id^="sp_message_container"],
        .sp_veil,
        iframe[id^="sp_message_iframe"],
        .fc-ab-root,
        .fc-dialog-container,
        .fc-whitelist-root,
        div[class~="ad-blocker-wall"],
        div[id^="ad-blocker-wall"],

        /* Generic ad slots & banners (strictly protected to never collide with video players or embeds) */
        body:not([class*="ytm"]):not([id*="yt"]) ins.adsbygoogle,
        body:not([class*="ytm"]):not([id*="yt"]) .adsbygoogle,
        iframe[src*="doubleclick"],
        iframe[src*="googlesyndication"],
        iframe[src*="googleadservices"],
        [data-ad-slot]:not([class*="ytp"]):not([class*="ytm"]):not(:has(video)):not(:has(iframe)),
        [data-ad-unit]:not([class*="ytp"]):not([class*="ytm"]):not(:has(video)):not(:has(iframe)),
        [data-ad-client]:not([class*="ytp"]):not([class*="ytm"]):not(:has(video)):not(:has(iframe)),
        [id^="div-gpt-ad"]:not(:has(video)):not(:has(iframe[src*="youtube"])),
        [id*="-ad-slot"]:not([class*="ytp"]):not(:has(video)),
        #tads,
        #tadsb,

        /* Web-Wide Cookie Consent Banners, Overlays & Prompts */
        #onetrust-consent-sdk,
        #onetrust-banner-sdk,
        .onetrust-pc-dark-filter,
        #CybotCookiebotDialog,
        #CybotCookiebotDialogBodyUnderlay,
        .qc-cmp2-container,
        .qc-cmp-cleanslate,
        .fc-consent-root,
        .cc-window,
        .cc-banner,
        div[class*="cookie-notice"],
        div[class*="cookie_notice"],
        div[class*="CookieNotice"],
        div[class*="cookie-consent"],
        div[class*="cookie_consent"],
        div[class*="CookieConsent"],
        div[class*="cookie-banner"],
        div[class*="cookie_banner"],
        div[class*="CookieBanner"],
        div[class*="cookie-modal"],
        div[data-test-id*="cookie"],
        div[data-testid*="cookie"],
        div[id*="cookie-consent"],
        div[id*="cookie-notice"],
        div[id*="cookie-banner"],
        div[aria-modal="true"]:has(form[action*="consent.google"]),
        form[action*="consent.google"],
        div[class*="consent-banner"],
        div[class*="consent-modal"],
        div[class*="consent-overlay"],
        div[class*="consent_overlay"],
        div[id*="sp_message_container"],

        /* YouTube Web Ads & Sponsored Cards (plain selectors only, always valid) */
        ytm-compact-promoted-item-renderer,
        div.ytm-promoted-sparkles-web-renderer,
        ytm-promoted-sparkles-web-renderer,
        ytm-promoted-sparkles-text-search-web-renderer,
        ytm-companion-ad-renderer,
        ytm-ad-slot-renderer,
        ytd-promoted-sparkles-web-renderer,
        ytd-promoted-video-renderer,
        ytd-display-ad-renderer,
        ytd-banner-promo-renderer,
        ytd-ad-slot-renderer,
        ytd-in-feed-ad-layout-renderer,
        ytd-statement-banner-renderer,
        ytd-primetime-promo-renderer,
        ytd-merch-shelf-renderer,
        ytd-companion-slot-renderer,
        ytm-companion-slot-renderer,
        ytd-action-companion-ad-renderer,
        ytm-ad-overlay-slot-renderer,
        ytm-in-feed-ad-layout-renderer,
        ytm-statement-banner-renderer,
        ad-slot-renderer,
        yt-mealbar-promo-renderer,
        ytd-enforcement-message-view-model,
        #masthead-ad,
        #player-ads,
        .ytp-ad-overlay-container,
        ytd-engagement-panel-section-list-renderer[target-id="engagement-panel-ads"],

        /* YouTube Mobile Topbar Open App Button & Promos */
        ytm-open-app-button,
        .mobile-topbar-header-endpoint:has(ytm-open-app-button),
        c3-material-button[aria-label*="Open App"],
        a.c3-material-button[href*="redirect_app"],
        [aria-label*="Open App"],
        [aria-label*="open app"],
        [aria-label*="Get App"],
        ytm-mealbar-promo-renderer,

        /* YouTube Sponsored Shorts Ads only (preserve organic Shorts, Shelves, and Pivot Bar) */
        ytm-shorts-lockup-view-model:has(.badge-style-type-ad),
        ytm-reel-shelf-renderer:has([aria-label*="Sponsored" i]),
        ytd-reel-shelf-renderer:has([aria-label*="Sponsored" i]),

        /* Anti-App-Nag: Open in App / Get App Banners & Prompts across sites */
        .smartbanner,
        .app-banner,
        .smart-app-banner,
        [class*="smartbanner"],
        [class*="SmartBanner"],
        [id*="smartbanner"],
        [class*="open-in-app"],
        [class*="openInApp"],
        [class*="OpenInApp"],
        [id*="open-in-app"],
        [id*="openInApp"],
        [class*="get-the-app"],
        [class*="getTheApp"],
        [id*="get-app"],
        [id*="getApp"],
        [class*="install-app"],
        [class*="installApp"],
        [class*="app-upsell"],
        [class*="appUpsell"],
        [class*="app-promo"],
        [class*="appPromo"],
        div[data-testid="upsell-banner"],
        div[data-testid="banner-mobile-app"],
        div[class*="MobileAppBanner"],
        div[class*="mobile-app-banner"],
        div[class*="OpenAppBanner"],
        a[href*="spotify.com/download"],
        xpromo-app-selector,
        shreddit-async-loader[bundlename="bottom_sheet"],
        .XPromoPopup,
        reddit-bottom-sheet,
        div[class*="xpromo"],
        .w9hPv,
        .qu-open-in-app,
        .qu-app-banner,
        div[class*="floating-banner"]:has(a[href*="app"]) {
            display: none !important;
        }

        /* YouTube structural ad wrappers. These need :has() (Chrome 105+), so they
           sit in their own rule: an old WebView drops only this rule, never the
           plain ad-slot selectors above. */
        ytm-item-section-renderer:has(ytm-promoted-sparkles-web-renderer) { display: none !important; }
        ytm-item-section-renderer:has(ytm-ad-slot-renderer) { display: none !important; }
        ytm-item-section-renderer:has(ad-slot-renderer) { display: none !important; }
        ytm-item-section-renderer:has(ytm-in-feed-ad-layout-renderer) { display: none !important; }
        ytm-item-section-renderer:has([aria-label*="Sponsored" i]) { display: none !important; }
        ytm-video-with-context-renderer:has([aria-label*="Sponsored" i]) { display: none !important; }
        ytm-video-with-context-renderer:has(.badge-style-type-ad) { display: none !important; }
        ytd-rich-item-renderer:has(ytd-ad-slot-renderer) { display: none !important; }
        ytd-rich-item-renderer:has(ytd-in-feed-ad-layout-renderer) { display: none !important; }
        ytd-rich-item-renderer:has(ytd-promoted-video-renderer) { display: none !important; }
        ytd-rich-item-renderer:has(ytd-display-ad-renderer) { display: none !important; }
        ytd-rich-item-renderer:has([aria-label*="Sponsored" i]) { display: none !important; }
        ytd-rich-item-renderer:has(.badge-style-type-ad) { display: none !important; }
        ytd-video-renderer:has([aria-label*="Sponsored" i]) { display: none !important; }
        ytd-video-renderer:has(.badge-style-type-ad) { display: none !important; }
        ytd-compact-video-renderer:has(.badge-style-type-ad) { display: none !important; }
        ytd-rich-section-renderer:has(ytd-statement-banner-renderer) { display: none !important; }
        ytd-rich-section-renderer:has(ytd-banner-promo-renderer) { display: none !important; }
        ytd-rich-section-renderer:has(ytd-primetime-promo-renderer) { display: none !important; }
        ytd-popup-container:has(yt-mealbar-promo-renderer) { display: none !important; }
        tp-yt-paper-dialog:has(yt-mealbar-promo-renderer) { display: none !important; }
        tp-yt-paper-dialog:has(ytd-enforcement-message-view-model) { display: none !important; }
    `;

    function injectCosmetics() {
        if (document.getElementById('__fokk_cosmetic_style')) return;
        const target = document.head || document.documentElement;
        if (!target) {
            return;
        }
        const style = document.createElement('style');
        style.id = '__fokk_cosmetic_style';
        style.textContent = cosmeticCss;
        target.appendChild(style);
    }

    injectCosmetics();
    if (document.readyState === 'loading') {
        document.addEventListener('DOMContentLoaded', injectCosmetics, { once: true });
        // Also try on readystatechange as soon as documentElement exists
        document.addEventListener('readystatechange', injectCosmetics);
    }

// =========================================================================
    // Cookie Consent Auto-Dismiss & Scrubber (Web-Wide + Ecosia)
    // =========================================================================
    function scrubCookieBanners() {
        const host = window.location.hostname;

        // 1. Ecosia specific cookie consent auto-handling
        if (host.includes('ecosia.org')) {
            const ecosiaButtons = Array.from(document.querySelectorAll('button, a'));
            for (let i = 0; i < ecosiaButtons.length; i++) {
                const text = (ecosiaButtons[i].innerText || ecosiaButtons[i].textContent || '').trim().toLowerCase();
                if (text === 'reject non-essential' || text === 'accept all' || text.includes('reject non-essential')) {
                    try { ecosiaButtons[i].click(); break; } catch (e) {}
                }
            }
            // If banner still present, remove container directly
            document.querySelectorAll('div[data-test-id*="cookie"], div[class*="cookie"], div[class*="consent"], div[role="dialog"]').forEach(function(el) {
                const content = (el.innerText || el.textContent || '').toLowerCase();
                if (content.includes('cookies help us improve') || (content.includes('essential cookies') && content.includes('non-essential cookies'))) {
                    try { el.remove(); } catch (e) { el.style.setProperty('display', 'none', 'important'); }
                }
            });
            if (document.documentElement) document.documentElement.style.overflow = 'auto';
            if (document.body) document.body.style.overflow = 'auto';
        }

        // 2. Comprehensive Cookiebot, OneTrust, Sourcepoint, Didomi, Funding Choices, & CMP banners
        if (isAnyAuthDomOrPath()) return;
        const cmpRemoveSelectors = [
            '#onetrust-consent-sdk', '#onetrust-banner-sdk', '.onetrust-pc-dark-filter', 'div[id*="onetrust"]',
            '#CybotCookiebotDialog', '#CybotCookiebotDialogBodyUnderlay',
            '.qc-cmp2-container', '.qc-cmp-cleanslate', '.qc-cmp-ui-container',
            '.fc-consent-root', '.fc-dialog-container', '.fc-ab-root', '.fc-whitelist-root', '.fc-message-root',
            'div[id^="sp_message_container"]', 'div[class*="sp_message"]', 'iframe[id^="sp_message_iframe"]', '.sp_veil', 'div[id*="sp_message"]',
            '.gu-cmp-banner', 'div[data-component="cmp-banner"]',
            'div[id*="didomi-host"]', 'div[id*="didomi-notice"]', '.didomi-popup-backdrop',
            '.tp-backdrop', '.tp-modal', 'iframe[id^="piano_lightbox"]',
            '.admiral-root', 'div[class*="admiral-"]', '.admiral-overlay',
            'div[id*="truste"]', '.truste_box_overlay',
            'div[id^="cmp-"]', 'div[class*="cmp-modal"]', '.cmp-root', 'div[class*="cookie-modal"]', '.adblock-overlay'
        ];
        document.querySelectorAll(cmpRemoveSelectors.join(', ')).forEach(function(el) {
            if (el && !el.querySelector('video, audio, main, article, form, input[type="password"], [class*="player"]')) {
                try { el.remove(); } catch (e) { el.style.setProperty('display', 'none', 'important'); }
            }
        });

        // 3. Auto-click known CMP reject / accept buttons (scoped to cookie/CMP widgets only)
        const consentSelectors = [
            '#onetrust-reject-all-handler',
            '#onetrust-accept-btn-handler',
            '#CybotCookiebotDialogBodyLevelButtonLevelOptinAllowAll',
            '#CybotCookiebotDialogBodyButtonAccept',
            'button.sp_choice_type_11',
            'button.sp_choice_type_12',
            'button.sp_choice_type_13',
            '#onetrust-consent-sdk button[id*="reject-all"], .qc-cmp2-container button[title="Accept"], .fc-consent-root button[aria-label="Consent"]'
        ];
        for (let i = 0; i < consentSelectors.length; i++) {
            const btn = document.querySelector(consentSelectors[i]);
            if (btn && typeof btn.click === 'function') {
                try { btn.click(); break; } catch (e) {}
            }
        }
        unlockPageScrolling();
    }

    // Cosmetic hiding for YouTube sponsored feed cards (no player API tampering or auto-skipping)

    function scrubYouTubeSponsored() {
        if (!window.location.hostname.includes('youtube.com')) return;

        // 1. Direct YouTube ad containers (cosmetic only)
        document.querySelectorAll(
            'ytd-ad-slot-renderer, ytm-ad-slot-renderer, ad-slot-renderer, ytd-in-feed-ad-layout-renderer, ytm-in-feed-ad-layout-renderer, ' +
            'ytm-promoted-sparkles-web-renderer, ytm-promoted-sparkles-text-search-web-renderer, ' +
            'ytm-promoted-video-renderer, ytm-companion-ad-renderer, ytd-banner-promo-renderer, ' +
            'ytd-promoted-video-renderer, ytd-statement-banner-renderer, ytm-statement-banner-renderer, ytd-primetime-promo-renderer, ' +
            'ytd-merch-shelf-renderer, .ytp-ad-overlay-container, .ytp-ad-text-overlay, .ytp-ad-image-overlay'
        ).forEach(function(el) {
            try {
                const card = el.closest('ytd-rich-item-renderer, ytd-video-renderer, ytm-item-section-renderer, ytm-video-with-context-renderer, ytd-rich-section-renderer') || el;
                card.style.setProperty('display', 'none', 'important');
            } catch (e) {}
        });

        // 2. Targeted Sponsored badge selector for YouTube (without querying all span/div)
        const badges = document.querySelectorAll(
            '.ytm-badge-and-title, ytd-badge-supported-renderer, .badge-style-type-ad, ' +
            '[aria-label*="Sponsored" i], [aria-label*="promoted" i]'
        );
        for (let i = 0; i < badges.length; i++) {
            const b = badges[i];
            const txt = (b.textContent || '').trim().toLowerCase();
            const isSponsoredBadge = txt === 'sponsored' || txt === 'ad' || txt === 'promoted' ||
                                     txt.startsWith('sponsored') || txt.startsWith('ad ·') ||
                                     txt.startsWith('ad •') || txt.startsWith('promoted');
            if (isSponsoredBadge && txt.length < 35) {
                const card = b.closest(
                    'ytd-rich-item-renderer, ytd-video-renderer, ytd-compact-video-renderer, ' +
                    'ytd-ad-slot-renderer, ytd-in-feed-ad-layout-renderer, ' +
                    'ytm-video-with-context-renderer, ytm-item-section-renderer, ytm-compact-video-renderer, ' +
                    'ytm-ad-slot-renderer, ytm-promoted-sparkles-web-renderer, [class*="video-renderer"], [class*="media-item"]'
                );
                if (card) {
                    card.style.setProperty('display', 'none', 'important');
                }
            }
        }
    }

    if (window.location.hostname.includes('youtube.com')) {
        let fokkYtScrubTimer = null;
        let fokkYtNavigating = false;
        let fokkYtNavClearTimer = null;
        try {
            new MutationObserver(function() {
                if (fokkYtScrubTimer || fokkYtNavigating) return;
                fokkYtScrubTimer = setTimeout(function() {
                    fokkYtScrubTimer = null;
                    if (!realDocHidden() && !fokkYtNavigating) scrubYouTubeSponsored();
                }, 350);
            }).observe(document.documentElement, { childList: true, subtree: true });
        } catch (e) {}

        let fokkYtSweepDelay = 800;
        const fokkYtSweepStart = Date.now();
        const fokkYtSweep = function() {
            if (!realDocHidden()) {
                scrubYouTubeSponsored();
            }
            // Slow down after the first 90 s so an idle player stops doing constant work.
            if (Date.now() - fokkYtSweepStart > 90000) fokkYtSweepDelay = 3000;
            setTimeout(fokkYtSweep, fokkYtSweepDelay);
        };
        setTimeout(fokkYtSweep, fokkYtSweepDelay);
        document.addEventListener('visibilitychange', function() {
            if (!realDocHidden()) {
                scrubYouTubeSponsored();
            }
        }, { passive: true });
        const onYtRouteStart = function() {
            fokkYtNavigating = true;
            if (fokkYtNavClearTimer) clearTimeout(fokkYtNavClearTimer);
            fokkYtNavClearTimer = setTimeout(function() { fokkYtNavigating = false; }, 1200);
        };
        const onYtRoute = function() {
            fokkYtNavigating = false;
            if (fokkYtNavClearTimer) { clearTimeout(fokkYtNavClearTimer); fokkYtNavClearTimer = null; }
            scrubYouTubeSponsored();
        };
        window.addEventListener('yt-navigate-start', onYtRouteStart, { capture: true, passive: true });
        window.addEventListener('yt-navigate-finish', onYtRoute, { capture: true, passive: true });
        window.addEventListener('yt-page-data-updated', onYtRoute, { capture: true, passive: true });
        window.addEventListener('popstate', onYtRoute, { capture: true, passive: true });
    }

    // Ad blocking on video/streaming sites uses standard network filtering (shouldInterceptRequest) + cosmetic CSS hiding —
    // never 16x playback manipulation, synthetic ended events, forced currentTime jumps, or fetch/XHR spoofing.

    // =========================================================================
    // Instagram Feed Ad & Sponsored Story Scrubber
    // =========================================================================
    function scrubInstagramAds() {
        if (!window.location.hostname.includes('instagram.com')) return;
        if (isInstagramAuthSurface()) return;

        // Only hide self-contained ad units & sponsored feed articles — never touch atomic Meta wrapper classes
        // (x9f619/x1lliihq/x1i10hfl) or parent containers via closest('div[style*="padding"]'), which break React layout.
        const directAdSelectors = [
            'div[data-bloks-name*="ads_manager"]',
            'div[data-bloks-name*="ig_ad"]',
            'div[data-bloks-name*="ad_unit"]',
            'div[data-ad-id]',
            'div[data-is-sponsored="true"]',
            'div[data-is-ad="true"]',
            'div[data-testid="banner-mobile-app"]',
            'div[class*="MobileAppBanner"]'
        ];
        directAdSelectors.forEach(function(sel) {
            try {
                document.querySelectorAll(sel).forEach(function(el) {
                    try {
                        if (el.querySelector('form, input[type="password"], input[name="username"]')) return;
                        el.style.setProperty('display', 'none', 'important');
                    } catch (e) {}
                });
            } catch (e) {}
        });

        const posts = document.querySelectorAll('article, div[role="article"]');
        posts.forEach(function(post) {
            try {
                if (post.tagName === 'MAIN' || post.tagName === 'BODY' || post.tagName === 'HTML') return;
                if (post.querySelector('form, input[type="password"], input[name="username"]')) return;
                if (post.style.display === 'none') return;

                let isSponsored = false;
                if (post.querySelector('a[href*="/about/ads"], a[href*="about/ads"]')) isSponsored = true;
                if (!isSponsored && post.querySelector(
                    '[aria-label="Sponsored" i], [aria-label="Paid partnership" i], ' +
                    '[aria-label="Gesponsert" i], [aria-label="Publicidad" i], ' +
                    '[aria-label="Patrocinado" i], [aria-label="Sponsorisé" i], ' +
                    'svg[aria-label*="Sponsored" i]'
                )) isSponsored = true;

                if (!isSponsored) {
                    const header = post.querySelector('header');
                    if (header) {
                        const headerLeaves = header.querySelectorAll('span, div');
                        for (let i = 0; i < headerLeaves.length; i++) {
                            const node = headerLeaves[i];
                            if (node.children.length > 0) continue;
                            if (node.closest('a[href]')) continue;
                            const txt = (node.textContent || '').trim().toLowerCase();
                            if (txt === 'sponsored' || txt === 'paid partnership' ||
                                txt === 'gesponsert' || txt === 'publicidad' ||
                                txt === 'patrocinado' || txt === 'sponsorisé' ||
                                txt === 'commandité' || txt === 'ad') {
                                isSponsored = true;
                                break;
                            }
                        }
                    }
                }

                if (isSponsored) {
                    post.style.setProperty('display', 'none', 'important');
                }
            } catch (e) {}
        });

        try {
            document.querySelectorAll('div[role="dialog"]:has(a[href*="/about/ads"])').forEach(function(el) {
                if (!el.querySelector('form, input[type="password"], input[name="username"]')) {
                    el.style.setProperty('display', 'none', 'important');
                }
            });
        } catch (e) {}
    }

    // Leave Instagram Home & Reels layout, bottom bar, and scrolling 100% native (zero DOM/CSS bar hacks).
    // WebView always stays cleanly above Android system navigation, so IG only gets feed ad scrubbing.
    if (window.location.hostname.includes('instagram.com')) {
        function isIgReelsPath() {
            var p = (window.location.pathname || '').toLowerCase();
            return p === '/reel' || p.indexOf('/reel/') === 0 || p.indexOf('/reels') === 0;
        }
        if (!isIgReelsPath()) scrubInstagramAds();
        try {
            var igScrubTimer = null;
            const igObserver = new MutationObserver(function(mutations) {
                if (isIgReelsPath() || igScrubTimer) return;
                for (var i = 0; i < mutations.length; i++) {
                    if (mutations[i].addedNodes && mutations[i].addedNodes.length) {
                        igScrubTimer = setTimeout(function() {
                            igScrubTimer = null;
                            if (!isIgReelsPath()) scrubInstagramAds();
                        }, 900);
                        break;
                    }
                }
            });
            const feedRoot = document.body || document.documentElement;
            if (feedRoot) igObserver.observe(feedRoot, { childList: true, subtree: true });
        } catch (e) {}
    }

    // =========================================================================
    // Brave-Style Pure-CSS Betting, Cam & Adult Ad-Network Banner Hider
    // (Zero MutationObserver DOM thrashing, zero ancestor-parent collapsing,
    //  zero /out/ or /go/ false positives on news links/logos/titles.)
    // =========================================================================
    function scrubThirdPartyBanners() {
        try {
            var host = (window.location.hostname || '').toLowerCase();
            if (!host || host.includes('youtube.com') || host.includes('youtu.be') ||
                host.includes('instagram.com') || host.includes('x.com') ||
                host.includes('twitter.com') || host.includes('facebook.com')) return;

            if (!document.getElementById('fokk-cosmetic-banners')) {
                var style = document.createElement('style');
                style.id = 'fokk-cosmetic-banners';
                style.textContent = [
                    'a[href*="parimatch" i], a[href*="pm-bet" i], a[href*="pmaffiliates" i], a[href*="1xbet" i], a[href*="1x-bet" i], a[href*="1xlite" i],',
                    'a[href*="melbet" i], a[href*="mostbet" i], a[href*="pin-up" i], a[href*="pinupbet" i], a[href*="4rabet" i], a[href*="megapari" i],',
                    'a[href*="linebet" i], a[href*="22bet" i], a[href*="betwinner" i], a[href*="betway" i], a[href*="dafabet" i], a[href*="10cric" i],',
                    'a[href*="stake.com" i], a[href*="bc.game" i], a[href*="bcgame" i], a[href*="roobet" i], a[href*="rollbit" i], a[href*="rajabets" i],',
                    'a[href*="paripesa" i], a[href*="crickex" i], a[href*="jeetbuzz" i], a[href*="baji999" i], a[href*="lotus365" i], a[href*="winbuzz" i],',
                    'a[href*="bet365" i], a[href*="ggbet" i], a[href*="20bet" i], a[href*="leonbet" i], a[href*="vbet" i], a[href*="888casino" i],',
                    'a[href*="chaturbate" i], a[href*="stripchat" i], a[href*="bongacams" i], a[href*="livejasmin" i],',
                    'a[href*="cam4." i], a[href*="camsoda" i], a[href*="myfreecams" i], a[href*="jerkmate" i],',
                    'a[href*="xlovecam" i], a[href*="flirt4free" i], a[href*="imlive" i], a[href*="cams.com" i],',
                    'a[href*="strpst.com" i], a[href*="strpjmp" i], a[href*="xlirdr" i], a[href*="doppiocdn" i], a[href*="mnaspm.com" i], a[href*="rmhfrtnd.com" i],',
                    'a[href*="bngpt.com" i], a[href*="bongacash" i], a[href*="awempire.com" i], a[href*="dditscdn" i],',
                    'a[href*="trafficstars" i], a[href*="traffichaus" i], a[href*="trafficforce" i], a[href*="trafficfactory" i],',
                    'a[href*="crakrevenue" i], a[href*="crackrevenue" i], a[href*="doublepimp" i], a[href*="twinrdengine" i], a[href*="twinrdsrv" i],',
                    'a[href*="realsrv" i], a[href*="magsrv" i], a[href*="pemsrv" i], a[href*="exosrv" i], a[href*="exdynsrv" i],',
                    'a[href*="exoclick" i], a[href*="trafficjunky" i], a[href*="juicyads" i], a[href*="jads.co" i], a[href*="tsyndicate" i],',
                    'a[href*="adtng" i], a[href*="etahub" i], a[href*="adspyglass" i], a[href*="kadam" i], a[href*="adnium" i],',
                    'a[href*="highperformanceformat" i], a[href*="effectivegatecpm" i], a[href*="profitablegatecpm" i], a[href*="topcreativeformat" i],',
                    'a[href*="adxpansion" i], a[href*="eroadvertising" i], a[href*="plugrush" i], a[href*="clickadu" i], a[href*="richads" i], a[href*="evadav" i],',
                    'a[href*="xhamsterlive" i], a[href*="xhamstercams" i], a[href*="cams.xhamster" i], a[href*="live.xhamster" i], a[href*="strip.chat" i], a[href*="stripst." i], a[href*="flirtify" i], a[href*="faphouse.com/live" i],',
                    'a[href*="myavlive" i], a[href*="bngtrak" i], a[href*="adsco.re" i], a[href*="acscdn" i], a[href*="adcash" i], a[href*="optnx" i],',
                    'a[href*="pipaffiliates" i], a[href*="propush" i], a[href*="notix.io" i], a[href*="pushame" i],',
                    'img[src*="strpst.com" i], img[src*="doppiocdn" i], img[src*="mnaspm.com" i], img[src*="rmhfrtnd.com" i], img[src*="mmcdn.com" i],',
                    'img[src*="bngpt.com" i], img[src*="dditscdn" i], img[src*="trafficjunky" i], img[src*="exosrv" i], img[src*="exdynsrv" i],',
                    'img[src*="xhamsterlive" i], img[src*="xhamstercams" i], img[src*="flirtify" i], img[src*="strip.chat" i], img[src*="stripst." i], img[src*="myavlive" i], img[src*="bngtrak" i], img[src*="optnx" i], img[src*="acscdn" i],',
                    'img[src*="realsrv" i], img[src*="magsrv" i], img[src*="pemsrv" i], img[src*="juicyads" i], img[src*="jads.co" i],',
                    'img[src*="adtng" i], img[src*="etahub" i], img[src*="parimatch" i], img[src*="1xbet" i], img[src*="melbet" i],',
                    'img[src*="mostbet" i], img[src*="pinup" i], img[src*="pin-up" i], img[src*="4rabet" i], img[src*="megapari" i],',
                    'img[src*="adsterra" i], img[src*="adspyglass" i], img[src*="crakrevenue" i], img[src*="crackrevenue" i],',
                    'img[alt*="parimatch" i], img[alt*="1xbet" i], img[alt*="melbet" i], img[alt*="mostbet" i], img[alt*="4rabet" i],',
                    'iframe[src*="exoclick" i], iframe[src*="syndication.exoclick" i], iframe[src*="exosrv" i], iframe[src*="exdynsrv" i],',
                    'iframe[src*="trafficjunky" i], iframe[src*="syndication.trafficjunky" i], iframe[src*="realsrv" i],',
                    'iframe[src*="magsrv" i], iframe[src*="pemsrv" i], iframe[src*="juicyads" i], iframe[src*="jads.co" i], iframe[src*="tsyndicate" i],',
                    'iframe[src*="adtng" i], iframe[src*="etahub" i], iframe[src*="adspyglass" i], iframe[src*="kadam" i], iframe[src*="adskeeper" i],',
                    'iframe[src*="popads" i], iframe[src*="popcash" i], iframe[src*="clickadu" i], iframe[src*="propellerads" i],',
                    'iframe[src*="hilltopads" i], iframe[src*="plugrush" i], iframe[src*="a-ads.com" i], iframe[src*="mobicow" i],',
                    'iframe[src*="highperformanceformat" i], iframe[src*="effectivegatecpm" i], iframe[src*="profitablegatecpm" i],',
                    'iframe[src*="stripchat" i], iframe[src*="chaturbate" i], iframe[src*="bongacams" i], iframe[src*="livejasmin" i],',
                    'iframe[src*="xhamsterlive" i], iframe[src*="xhamstercams" i], iframe[src*="cams.xhamster" i], iframe[src*="live.xhamster" i], iframe[src*="flirtify" i], iframe[src*="strip.chat" i], iframe[src*="stripst." i], iframe[src*="myavlive" i], iframe[src*="adsco.re" i], iframe[src*="acscdn" i], iframe[src*="optnx" i], iframe[src*="adcash" i],',
                    'iframe[src*="cam4." i], iframe[src*="camsoda" i], iframe[src*="jerkmate" i], iframe[src*="xlovecam" i],',
                    'iframe[src*="parimatch" i], iframe[src*="1xbet" i], iframe[src*="melbet" i], iframe[src*="mostbet" i],',
                    'ins[data-zoneid]:not(:has(article)):not(:has(h1)):not(:has(main)), ins[class^="eas" i]:not(:has(article)):not(:has(h1)):not(:has(main)), [data-spot-id]:not(:has(article)):not(:has(h1)):not(:has(main)), [data-ad-spot]:not(:has(article)):not(:has(h1)):not(:has(main)), [data-ad-zone]:not(:has(article)):not(:has(h1)):not(:has(main)), [data-exo-id]:not(:has(article)):not(:has(h1)):not(:has(main)),',
                    '.thumb-list-mobile-item--widget, .video-page__layout-ad, #player-sponsor-link, div[data-role="bottom-popup-ads"],',
                    'div[aria-label="Third Party Content"], div[class*="pauseSpotContainer"], div[class*="containerBottomSpot"],',
                    'div[data-role="promo-messages-wrapper"], div[data-nav-item-id="cams"],',
                    '[class*="xhamsterlive" i]:not(:has(video)):not(:has(article)):not(:has(h1)):not(:has(main)), [class*="xhamstercams" i]:not(:has(video)):not(:has(article)):not(:has(h1)):not(:has(main)), [class~="promo-banner" i]:not(:has(video)):not(:has(article)):not(:has(h1)):not(:has(main)),',
                    '[class~="cam-strip" i]:not(:has(video)):not(:has(article)):not(:has(h1)):not(:has(main)), [class~="live-cams" i]:not(:has(video)):not(:has(article)):not(:has(h1)):not(:has(main)), [class~="models-widget" i]:not(:has(video)):not(:has(article)):not(:has(h1)):not(:has(main)),',
                    '[class~="ad-banner" i]:not(:has(video)):not(:has(article)):not(:has(h1)):not(:has(main)), [class~="ts-banner" i]:not(:has(video)):not(:has(article)):not(:has(h1)):not(:has(main)),',
                    '[class~="cam-box" i]:not(:has(video)), [class*="exoclick" i]:not(:has(video)), [class*="trafficjunky" i]:not(:has(video)),',
                    '[class*="floating-cam" i]:not(:has(video)), [id*="floating-cam" i]:not(:has(video)),',
                    '[class*="juicyads" i]:not(:has(video)), [id*="juicyads" i]:not(:has(video)), [class*="exo-native" i]:not(:has(video)),',
                    '[class~="tj-ad" i]:not(:has(video)), [class~="video-ad-banner" i]:not(:has(video)), [class~="under-video-ad" i]:not(:has(video)),',
                    '[id^="under-video-ad" i]:not(:has(video)), [class~="bottom-banner-ad" i]:not(:has(video)), [id^="bottom-banner-ad" i]:not(:has(video)),',
                    '[class~="mobile-footer-ad" i]:not(:has(video)), [class~="betting-banner" i]:not(:has(article)):not(:has(h1)):not(:has(main)), [class~="casino-banner" i]:not(:has(article)):not(:has(h1)):not(:has(main)),',
                    '[class~="ad-strip" i]:not(:has(video)), [class~="sticky-banner-ad" i]:not(:has(video)),',
                    '[class*="preroll-overlay" i]:not(:has(video)), [class*="video-ad-overlay" i]:not(:has(video)), [class*="vast-overlay" i]:not(:has(video)),',
                    '[class*="exo-banner" i]:not(:has(video)), [class*="tj-banner" i]:not(:has(video)), [id*="ts_ad_" i]:not(:has(video)), [class*="ts_ad_" i]:not(:has(video)),',
                    '[data-ad-type]:not(:has(video)):not(:has(article)):not(:has(h1)):not(:has(main)), [data-banner-id]:not(:has(video)):not(:has(article)):not(:has(h1)):not(:has(main)),',
                    'video[src*="preroll" i], video[src*="advideo" i], video[src*="exosrv" i], video[src*="magsrv" i], video[src*="realsrv" i], video[src*="tsyndicate" i],',
                    'ins.adsbygoogle, [data-ad-slot]:not(:has(video)):not(:has(iframe)), [data-ad-unit]:not(:has(video)):not(:has(iframe)),',
                    '[class~="ad-wrap" i]:not(:has(video)):not(:has(article)):not(:has(h1)):not(:has(main)),',
                    '[class~="ad-wrapper" i]:not(:has(video)):not(:has(article)):not(:has(h1)):not(:has(main)),',
                    '[class~="ad-box" i]:not(:has(video)):not(:has(article)):not(:has(h1)):not(:has(main)),',
                    '[class~="spot-banner" i]:not(:has(video)):not(:has(article)):not(:has(h1)):not(:has(main)) {',
                    '  display: none !important;',
                    '  height: 0 !important;',
                    '  min-height: 0 !important;',
                    '  max-height: 0 !important;',
                    '  margin: 0 !important;',
                    '  padding: 0 !important;',
                    '  border: 0 !important;',
                    '  overflow: hidden !important;',
                    '}'
                ].join('\n');
                var cssTarget = document.head || document.documentElement;
                if (cssTarget) {
                    cssTarget.appendChild(style);
                } else if (window.MutationObserver) {
                    var styleBootObs = new MutationObserver(function() {
                        var rt = document.head || document.documentElement;
                        if (rt) {
                            styleBootObs.disconnect();
                            if (!document.getElementById('fokk-cosmetic-banners')) rt.appendChild(style);
                        }
                    });
                    styleBootObs.observe(document, { childList: true, subtree: true });
                }
            }
            var isAdultMirrorDom = /(?:xhamster|xhwebsite|xhplus|xhaccess|xhopen|openxh|xhspot|xhwide|xhtotal|xhtree|xhvid|xhbig|xhofficial|xhbranch|xhchannel|xhdate|xhmoon|xhplanet|xhadult|xhlease|megaxh|fullxh|valuexh|colourxh|galleryxh|seexh|interxh|usbxh|myxh|taoxh|hamsterix|faphouse|pornhub|xvideos|xnxx)/i.test(host) ||
                !!document.querySelector('ul[data-role="header-nav-list"], .thumb-list-mobile, #video_info_container, .layoutPage');
            if (isAdultMirrorDom && !document.getElementById('fokk-cosmetic-adult-mirrors')) {
                var adultStyle = document.createElement('style');
                adultStyle.id = 'fokk-cosmetic-adult-mirrors';
                adultStyle.textContent = [
                    '.thumb-list-mobile > .thumb-list-mobile-item--widget,',
                    '.thumb-list-mobile > li.thumb-list-mobile-item[role="button"],',
                    '.thumb-list-mobile > li[class^="thumbContainer-"],',
                    '.thumb-list-mobile-item:has(> amp-iframe),',
                    '.thumb-list-mobile-item ~ div[class^="container"]:has(div[id^="master_mobile_"]),',
                    'div[class*="banner-container"],',
                    '.main-wrap #video_info_container > aside:has(> iframe),',
                    '#video_info_container > div[class^="container-"]:has(> .dots-loader),',
                    '.layoutPage [data-role^="Fk-"],',
                    '.layoutPage [class*="Fk-"],',
                    'ul[data-role="header-nav-list"] > li[eid1],',
                    'ul[data-role="header-nav-list"] > li[data-role="livesex"],',
                    'div[class*="init"]:has(> div > a[data-role="xhl-link-more-btn"]),',
                    '.subscribe-block__container > div[class^="linkButton-"],',
                    '.video_info + div[class^="container-"],',
                    'div[class*="premium-n-overlay"],',
                    '.top-menu div[data-item] > a[target="_blank"],',
                    'div[class*="ts-init"],',
                    'div[class*="clipstore-bottom"],',
                    'div[class*="widget-section"],',
                    'div[class*="cam-wgt"],',
                    '[class^="yld-pc"],',
                    '.xp-banner-bottom,',
                    '.traffic-stars,',
                    '.video-thumb[class*="__look-like-item"],',
                    '.video-thumb[role="button"],',
                    '.video-view-ads,',
                    '.xplayer > div.xh-helper-hidden + div[class*="-hover-menu"],',
                    'div[class^="thumbContainer"]:empty {',
                    '  display: none !important;',
                    '  height: 0 !important;',
                    '  min-height: 0 !important;',
                    '  margin: 0 !important;',
                    '  padding: 0 !important;',
                    '  overflow: hidden !important;',
                    '}'
                ].join('\n');
                var adultTarget = document.head || document.documentElement;
                if (adultTarget) adultTarget.appendChild(adultStyle);
            }
        } catch (e) {}
    }
    scrubThirdPartyBanners();
    if (document.readyState === 'loading') {
        document.addEventListener('DOMContentLoaded', function() {
            var dh = (window.location.hostname || '').toLowerCase();
            if (!dh || dh.includes('youtube.com') || dh.includes('youtu.be') ||
                dh.includes('instagram.com') || dh.includes('x.com') ||
                dh.includes('twitter.com') || dh.includes('facebook.com') ||
                dh.includes('google.') || dh.includes('bing.com')) return;
            scrubThirdPartyBanners();
            scrubAdultAndStreamingAds();
        }, { once: true });
    }

    // =========================================================================
    // News & Content Site Ad Container Scrubber (pure hide, never .remove() —
    // preserves React/Next.js hydration, headings, titles, logos, and videos)
    // =========================================================================
    function scrubNewsAds() {
        const host = window.location.hostname;
        if (host.includes('youtube.com') || host.includes('youtu.be') ||
            host.includes('instagram.com') || host.includes('x.com') ||
            host.includes('twitter.com') || host.includes('facebook.com')) return;

        const adSelectors = [
            'div[id^="google_ads"]', 'div[id^="div-gpt-ad"]', 'div[id^="dfp-ad"]',
            'div[class~="ad-slot"]', 'div[class~="ad-container"]', 'div[class~="advertisement"]',
            'div[class~="taboola"]', 'div[id^="taboola"]', 'div[class~="outbrain"]', 'div[id^="outbrain"]',
            '.trc_related_container', '.OUTBRAIN', 'aside[class~="ad"]', 'aside[class~="advertisement"]',
            'div[class~="sticky-ad"]', 'div[class~="native-ad"]', 'div[class~="ad-banner"]',
            '#google_vignette', 'div[class~="sponsored-post"]', 'div[class~="sponsored-content"]'
        ];
        try {
            document.querySelectorAll(adSelectors.join(',')).forEach(function(el) {
                if (el.querySelector && el.querySelector(
                    'video, audio, h1, h2, h3, article, main, nav, header, [class*="player"], [id*="player"], [class*="logo"], [aria-label*="logo" i]'
                )) return;
                try {
                    el.style.setProperty('display', 'none', 'important');
                    el.style.setProperty('height', '0px', 'important');
                    el.style.setProperty('min-height', '0px', 'important');
                } catch (e) {}
            });
        } catch (e) {}
    }

    // =========================================================================
    // Anti-App-Nag: In-page app upsell & "Open App" header scrubber
    // =========================================================================
    function scrubAppPromos() {
        const host = window.location.hostname;

        // Universal Open-in-App / SmartBanner scrubber for all websites
        document.querySelectorAll('.smartbanner, .app-banner, .smart-app-banner, [class*="smartbanner" i], [class*="open-in-app" i], [class*="openInApp"], [class*="getTheApp"], [class*="install-app" i]').forEach(function(el) {
            try {
                if (isAnyAuthDomOrPath()) return;
                if (el.querySelector('form, input[type="password"], input[name="username"]')) return;
                el.style.setProperty('display', 'none', 'important');
                if (!host.includes('instagram.com') && !host.includes('facebook.com')) {
                    el.remove();
                }
            } catch (e) {}
        });

        if (host.includes('youtube.com')) {
            document.querySelectorAll('ytm-open-app-button, .mobile-topbar-header-endpoint:has(ytm-open-app-button), [aria-label*="Open App"], [aria-label*="open app"]').forEach(function(el) {
                el.style.setProperty('display', 'none', 'important');
            });
            document.querySelectorAll('ytm-mealbar-promo-renderer, ytm-promoted-sparkles-web-renderer, ytm-ad-slot-renderer').forEach(function(el) {
                try {
                    const parent = el.closest('ytm-item-section-renderer, ytm-compact-promoted-item-renderer') || el;
                    parent.remove();
                } catch (e) {}
            });
        } else if (host.includes('instagram.com')) {
            if (!isInstagramAuthSurface()) {
                // Hide Instagram app banners safely without breaking React reconciler or login forms;
                // feed ad scrubbing runs strictly inside scrubInstagramAds() (never broad innerText regexes).
                document.querySelectorAll('div[data-testid="banner-mobile-app"], div[class*="MobileAppBanner"]').forEach(function(el) {
                    try {
                        if (!el.querySelector('form, input[type="password"], input[name="username"]')) {
                            el.style.setProperty('display', 'none', 'important');
                        }
                    } catch (e) {}
                });
            }
        } else if (host.includes('spotify.com')) {
            try {
                Object.defineProperty(navigator, 'platform', {
                    get: function() { return 'Linux x86_64'; },
                    configurable: true
                });
            } catch (e) {}
            document.querySelectorAll('div[data-testid="upsell-banner"], div[class*="MobileAppBanner"], a[href*="spotify.com/download"]').forEach(function(el) {
                try { el.remove(); } catch (e) {}
            });
        } else if (host.includes('reddit.com')) {
            document.querySelectorAll('xpromo-app-selector, shreddit-async-loader[bundlename="bottom_sheet"], shreddit-ad-post, shreddit-comments-page-ad, [data-faceplate-tracking-context*=\'"promoted":true\'], div[data-testid="ad-post"], div.promotedlink, .native-ad-container').forEach(function(el) {
                try { el.remove(); } catch (e) {}
            });
            if (document.documentElement) document.documentElement.style.overflow = 'auto';
            if (document.body) document.body.style.overflow = 'auto';
        } else if (host.includes('x.com') || host.includes('twitter.com')) {
            // Strictly safe: NEVER mutate cellInnerDiv style or height, preventing React Virtualizer crash
            document.querySelectorAll('[data-testid="placementTracking"], .promoted-account, .promotion').forEach(function(el) {
                try { el.remove(); } catch (e) {}
            });
        }
    }

    // =========================================================================
    // AI result filters for supported search pages
    // =========================================================================

    let isAiFilterEnabled = true;
    window.setAiFilterEnabled = function(enabled) {
        isAiFilterEnabled = !!enabled;
        if (!isAiFilterEnabled) {
            document.querySelectorAll('[data-fokk-ai-hidden]').forEach(function(el) {
                el.style.setProperty('display', '', '');
                el.style.setProperty('height', '', '');
                el.style.setProperty('min-height', '', '');
                el.style.setProperty('margin', '', '');
                el.style.setProperty('padding', '', '');
                el.style.setProperty('visibility', '', '');
                el.style.setProperty('pointer-events', '', '');
            });
            document.querySelectorAll('[data-fokk-aimode-hidden]').forEach(function(el) {
                el.style.setProperty('display', '', '');
            });
        } else {
            scrubAiOverviewsAndWidgets();
        }
    };

    function scrubAiOverviewsAndWidgets() {
        if (!isAiFilterEnabled) return;
        const host = window.location.hostname;
        let selector = '';
        if (host.includes('google.')) {
            selector = '#O26Dg, div[data-attrid*="ai_overview"], div[data-attrid="SGE_Search"], div[aria-label*="AI Overview"]';
        } else if (host.includes('bing.com')) {
            selector = 'cib-serp, #b_copilot';
        }
        if (!selector) return;

        document.querySelectorAll(selector).forEach(function(el) {
            if (el.getAttribute('data-fokk-ai-hidden') === 'true') return;
            el.setAttribute('data-fokk-ai-hidden', 'true');
            el.style.setProperty('display', 'none', 'important');
        });
    }

    function scrubAiContent() {
        try { scrubAiOverviewsAndWidgets(); } catch (e) {}
        // Remove Bing "Open in App" / "Continue Web" banner that appears on bing.com mobile
        try {
            const host = window.location.hostname;
            if (host.includes('bing.com')) {
                document.querySelectorAll(
                    '#b_header_banner, .b_appBanner, [id*="appBanner"], [class*="appBanner"], ' +
                    '[id*="app-banner"], [class*="app-banner"], ' +
                    'div:has(> a[href*="microsoft.com/en-us/bing-app"]), ' +
                    'div:has(> a[href*="bing.com/app"]), ' +
                    'a[href*="bingapp://"], a[href*="bing://"]'
                ).forEach(function(el) {
                    try { el.style.setProperty('display', 'none', 'important'); el.remove(); } catch(e) {}
                });
                // Also hide any top-fixed banners with "Open app" text
                document.querySelectorAll('div[style*="position: fixed"], div[style*="position:fixed"]').forEach(function(el) {
                    try {
                        const txt = (el.innerText || '').toLowerCase();
                        if ((txt.includes('open') && txt.includes('app')) || txt.includes('continue in')) {
                            el.style.setProperty('display', 'none', 'important');
                        }
                    } catch(e) {}
                });
            }
        } catch (e) {}
    }

    // =========================================================================
    // Heuristic AI Blocker: Dynamic Pattern & Overlay Trap Buster
    // =========================================================================
    function unlockPageScrolling() {
        try {
            const host = window.location.hostname;
            if (host.includes('youtube.com') || host.includes('youtu.be') ||
                host.includes('instagram.com') || host.includes('tiktok.com') ||
                host.includes('x.com') || host.includes('twitter.com') ||
                host.includes('reddit.com') || host.includes('open.spotify.com') ||
                host.includes('twitch.tv') || host.includes('discord.com')) return;

            const docEl = document.documentElement;
            const body = document.body;
            if (!docEl) return;

            // 1. Universal strip of common scroll lock and CMP classes from html & body
            const lockClasses = [
                'gu-consent-active', 'sp_message_open', 'sp-message-open', 'has-consent-overlay',
                'didomi-popup-open', 'ot-overlay-open', 'qc-cmp2-ui-open', 'modal-open',
                'no-scroll', 'noscroll', 'overflow-hidden', 'disable-scroll', 'freeze-scroll',
                'is-scroll-locked', 'lock-scroll', 'scroll-locked', 'stop-scrolling',
                'prevent-scroll', 'cmp-open', 'cmp-active', 'fnc-open', 'tp-modal-open'
            ];
            let hadScrollLock = false;
            for (let i = 0; i < lockClasses.length; i++) {
                const c = lockClasses[i];
                if (docEl.classList && docEl.classList.contains(c)) { docEl.classList.remove(c); hadScrollLock = true; }
                if (body && body.classList && body.classList.contains(c)) { body.classList.remove(c); hadScrollLock = true; }
            }

            // 2. Computed style scroll check & unlock only if a CMP/lock was present
            if (hadScrollLock) {
                const docStyle = window.getComputedStyle(docEl);
                if (docStyle.overflowY === 'hidden' || docStyle.overflowY === 'clip' || docStyle.overflow === 'hidden') {
                    docEl.style.setProperty('overflow', 'auto', 'important');
                    docEl.style.setProperty('overflow-y', 'auto', 'important');
                }
                if (body) {
                    const bodyStyle = window.getComputedStyle(body);
                    if (bodyStyle.overflowY === 'hidden' || bodyStyle.overflowY === 'clip' || bodyStyle.overflow === 'hidden' || body.style.overflow === 'hidden' || body.style.overflowY === 'hidden') {
                        body.style.setProperty('overflow', 'auto', 'important');
                        body.style.setProperty('overflow-y', 'auto', 'important');
                    }
                    if (bodyStyle.position === 'fixed' || body.style.position === 'fixed') {
                        body.style.setProperty('position', 'static', 'important');
                    }
                    if (bodyStyle.touchAction === 'none' || body.style.touchAction === 'none') {
                        body.style.setProperty('touch-action', 'auto', 'important');
                    }
                    if (bodyStyle.filter && bodyStyle.filter.includes('blur')) {
                        body.style.setProperty('filter', 'none', 'important');
                    }
                }
            }

            // 4. Universal CMP / Cookie Overlay element removal
            const cmpSelectors = [
                'div[id^="sp_message_container"]', 'div[class*="sp_message"]', 'iframe[id^="sp_message_iframe"]', '.sp_veil', 'div[id*="sp_message"]',
                '.gu-cmp-banner', 'div[data-component="cmp-banner"]',
                '#onetrust-consent-sdk', '#onetrust-banner-sdk', '.onetrust-pc-dark-filter', 'div[id*="onetrust"]',
                'div[id*="didomi-host"]', 'div[id*="didomi-notice"]', '.didomi-popup-backdrop',
                '#CybotCookiebotDialog', '#CybotCookiebotDialogBodyUnderlay',
                '.qc-cmp2-container', '.qc-cmp-cleanslate', '.qc-cmp-ui-container',
                '.fc-consent-root', '.fc-dialog-container', '.fc-ab-root', '.fc-whitelist-root', '.fc-message-root',
                '.tp-backdrop', '.tp-modal', 'iframe[id^="piano_lightbox"]',
                '.admiral-root', 'div[class*="admiral-"]', '.admiral-overlay',
                'div[id*="truste"]', '.truste_box_overlay',
                'div[id^="cmp-"]', 'div[class*="cmp-modal"]', '.cmp-root', 'div[class*="cookie-modal"]', 'div[class*="consent-modal"]', 'div[class*="consent-overlay"]', '.adblock-overlay'
            ];
            document.querySelectorAll(cmpSelectors.join(', ')).forEach(function(el) {
                if (el && !el.querySelector('video, audio, main, article, [class*="player"]')) {
                    el.style.setProperty('display', 'none', 'important');
                    try { el.remove(); } catch (_) {}
                }
            });
        } catch(e) {}
    }

    function defuseGoogleAppPromosAndSpinners() {
        const host = (window.location.hostname || '').toLowerCase();
        // Scope strictly to Google Search surfaces — never Workspace/Gmail/Drive/Accounts/Sign-in
        if (!/^(?:www\.|m\.)?google\.(?:[a-z]{2,3}|co\.[a-z]{2}|com\.[a-z]{2})$/.test(host)) return;
        if (isAnyAuthDomOrPath()) return;
        try {
            // Early CSS suppression of Google Search One-Tap / app promo overlays
            if (!document.getElementById('__fokk_google_style')) {
                const style = document.createElement('style');
                style.id = '__fokk_google_style';
                style.textContent = `
                    #credential_picker_container, #credential_picker_iframe, iframe[src*="smartlock.google.com"],
                    iframe[src*="accounts.google.com/gsi/"], div[id*="g_id_onload"],
                    div[data-component="bottom-sheet"]:not(:has(#islsp)):not(:has([data-ved])),
                    div[class*="app-upsell"], div[class*="promos-container"], div[id*="app-promo"] {
                        display: none !important;
                        visibility: hidden !important;
                        pointer-events: none !important;
                    }
                `;
                (document.head || document.documentElement).appendChild(style);
            }

            // Defuse Google One Tap JS API prompt on Search only (preserve GSI for interactive Sign-In flows)
            if (window.google) {
                window.google.accounts = window.google.accounts || {};
                if (!window.google.accounts.id || !window.google.accounts.id.__fokkDefused) {
                    window.google.accounts.id = {
                        __fokkDefused: true,
                        initialize: function() {},
                        prompt: function() {},
                        renderButton: function() {},
                        disableAutoSelect: function() {},
                        storeCredential: function() {},
                        cancel: function() {}
                    };
                }
            }

            // 1. Google One Tap / credential picker iframes
            const oneTap = document.querySelectorAll('#credential_picker_container, #credential_picker_iframe, iframe[src*="smartlock.google.com"], iframe[src*="accounts.google.com/gsi/"], div[id*="g_id_onload"]');
            oneTap.forEach(function(el) {
                try { el.remove(); } catch(e) {}
            });

            // 2. Google "Get the app" / "Search in the app" / "Stay in browser" bottom sheets
            const appNags = document.querySelectorAll(
                'div[data-component="bottom-sheet"], div[class*="bottom-sheet"], div[class*="app-upsell"], ' +
                'div[id*="app-promo"], div[class*="app-promo"], div[class*="promos-container"], ' +
                'div:has(> a[href*="play.google.com"]), div:has(> div > a[href*="play.google.com"])'
            );
            appNags.forEach(function(el) {
                // NEVER touch search results or image viewer
                if (el.querySelector('img[src*="http"], img[data-src], #islsp, [data-ved]')) return;
                const txt = (el.innerText || el.textContent || '').toLowerCase();
                if (txt.includes('app') || txt.includes('sign in') || txt.includes('stay in browser') || txt.includes('faster') || txt.includes('experience')) {
                    el.style.setProperty('display', 'none', 'important');
                    try { el.remove(); } catch(e) {}
                    unlockPageScrolling();
                }
            });

            // 3. Auto-dismiss ONLY "Stay in browser" / app promo dismiss buttons (never generic dialog buttons)
            document.querySelectorAll('div[data-component="bottom-sheet"] button, div[class*="bottom-sheet"] button, div[class*="app-upsell"] button, a[role="button"]').forEach(function(btn) {
                const bTxt = (btn.innerText || btn.textContent || '').trim().toLowerCase();
                if (bTxt === 'stay in browser' || bTxt === 'no thanks' || bTxt === 'not now') {
                    try { btn.click(); } catch(e) {}
                }
            });

            // 4. Stalled empty bottom sheets stuck on a spinner with no image / no results
            document.querySelectorAll('div[role="dialog"], div[class*="bottom-sheet"], div[class*="dialog"], div[class*="drawer"]').forEach(function(sheet) {
                // Strictly protect legitimate image viewer and results
                if (sheet.querySelector('img[src*="http"], img[data-src], #islsp, [data-ved], article, main')) return;
                const hasSpinner = sheet.querySelector('[role="progressbar"], .g-loading-icon, svg circle, [aria-busy="true"]');
                const hasNoText = (sheet.innerText || '').trim().length === 0;
                const rect = sheet.getBoundingClientRect();
                const isBottomHalf = rect.top > window.innerHeight * 0.3 && rect.height > window.innerHeight * 0.25;
                if (hasSpinner && (hasNoText || sheet.querySelectorAll('button, a').length <= 1) && isBottomHalf) {
                    sheet.style.setProperty('display', 'none', 'important');
                    try { sheet.remove(); } catch(e) {}
                    unlockPageScrolling();
                }
            });

            // 5. Dismiss empty backdrop overlays that lock screen on Google
            document.querySelectorAll('div[class*="backdrop"], div[class*="overlay"], div[jsname="b-d"], div.b-d').forEach(function(bd) {
                if (bd.querySelector('#islsp, [data-ved], img[src*="http"]')) return;
                const rect = bd.getBoundingClientRect();
                if (rect.width > window.innerWidth * 0.8 && rect.height > window.innerHeight * 0.8) {
                    bd.style.setProperty('display', 'none', 'important');
                    try { bd.remove(); } catch(e) {}
                    unlockPageScrolling();
                }
            });

            // 6. Always ensure page is unlocked and scrollable on Google
            unlockPageScrolling();
        } catch(e) {}
    }

    function defuseClickjackingOverlays() {
        if (!isAiFilterEnabled) return;
        unlockPageScrolling();
        const host = (window.location.hostname || '').toLowerCase();
        if (host.includes('youtube.com') || host.includes('instagram.com') ||
            host.includes('google.') || host.includes('bing.com') ||
            host.includes('duckduckgo.com') || host.includes('yahoo.com') ||
            host.includes('ecosia.org') || host.includes('pinterest.com') ||
            host.includes('wikipedia.org') || host.includes('wikimedia.org') ||
            host.includes('flickr.com') || host.includes('unsplash.com') ||
            host.includes('reddit.com') || host.includes('x.com') || host.includes('twitter.com')) {
            return;
        }
        try {
            const vw = window.innerWidth || document.documentElement.clientWidth;
            const vh = window.innerHeight || document.documentElement.clientHeight;
            if (!vw || !vh || !document.body) return;

            // 1. Inspect top-level body children and high z-index elements
            const suspects = document.querySelectorAll('body > div, body > a, [style*="z-index"], [style*="zIndex"], [class*="overlay"], [class*="trap"], [id*="overlay"], [id*="trap"]');
            const limit = Math.min(suspects.length, 40);
            for (let i = 0; i < limit; i++) {
                const el = suspects[i];
                if (!el || el.tagName === 'MAIN' || el.tagName === 'ARTICLE' || el.tagName === 'NAV' || el.tagName === 'VIDEO' || el.tagName === 'IFRAME' || el.id === 'main' || el.id === 'app' || el.id === 'player') continue;
                if (el.querySelector && el.querySelector('video, iframe, img, picture, svg, canvas, figure, [role="img"], [class*="player"], [id*="player"], twitter-tweet, .twitter-tweet, [data-testid="tweet"]')) continue;
                if (el.closest && el.closest('video, .video-player, [class*="player"], [id*="player"], .twitter-tweet, [data-testid="tweet"]')) continue;

                const style = window.getComputedStyle(el);
                const pos = style.position;
                if (pos === 'fixed' || pos === 'absolute') {
                    const zIndex = parseInt(style.zIndex, 10);
                    if (zIndex > 20 || isNaN(zIndex)) {
                        const rect = el.getBoundingClientRect();
                        const coversScreen = rect.width >= vw * 0.65 && rect.height >= vh * 0.65;
                        const isTransparent = style.opacity === '0' || style.backgroundColor === 'rgba(0, 0, 0, 0)' || style.backgroundColor === 'transparent';
                        const hasNoRealContent = el.children.length === 0 || (el.innerText || '').trim().length === 0;

                        if (coversScreen && (isTransparent || (hasNoRealContent && zIndex > 100))) {
                            el.style.setProperty('display', 'none', 'important');
                            el.style.setProperty('pointer-events', 'none', 'important');
                            el.remove();
                            unlockPageScrolling();
                        }
                    }
                }
            }
        } catch(e) {}
    }

    function defuseAntiAdblockModals() {
        const host = (window.location.hostname || '').toLowerCase();
        if (host.includes('google.') || host.includes('bing.com') ||
            host.includes('duckduckgo.com') || host.includes('yahoo.com') ||
            host.includes('ecosia.org') || host.includes('pinterest.com') ||
            host.includes('wikipedia.org') || host.includes('wikimedia.org') ||
            host.includes('youtube.com') || host.includes('instagram.com')) {
            return;
        }
        try {
            const adblockKeywords = [
                'ad blocker', 'adblock', 'ad-block', 'disable your ad', 'turn off your ad',
                'whitelist us', 'please whitelist', 'disable adblocker', 'bloqueur de publicité',
                'werbeblocker', 'desactiva tu bloqueador', 'blocca pubblicità', 'blocking ads',
                'unlock this article', 'stop blocking ads', 'ad-free experience',
                'support free journalism', 'we rely on ads', 'विज्ञापन अवरोधक',
                'welcome to fox news', 'consider disabling your ad blocker',
                'journalism is supported through advertising', 'error: make sure filterlist is'
            ];
            let adblockModalFound = false;
            const modals = document.querySelectorAll(
                'div[role="dialog"], div[class~="adblock-modal"], div[class~="adblock-dialog"], ' +
                'div[class~="adblock-overlay"], div[id^="adblock-"], .fnc-alert-overlay, [class*="fnc-modal"], ' +
                'div[class*="modal"], div[class*="dialog"], div[class*="popup"]'
            );
            modals.forEach(function(modal) {
                // Never hide page chrome, articles, headings, logos, media, or image lightboxes
                if (modal.querySelector && modal.querySelector(
                    'video, audio, img, picture, svg, canvas, figure, h1, article, main, nav, header, [role="img"], [class*="player"]'
                )) return;
                const text = (modal.innerText || modal.textContent || '').toLowerCase();
                if (text.length > 900) return;
                if (adblockKeywords.some(function(k) { return text.includes(k); })) {
                    adblockModalFound = true;
                    modal.style.setProperty('display', 'none', 'important');
                    unlockPageScrolling();
                }
            });
            // Clean modal backdrops ONLY if an ad blocker modal was confirmed present
            if (adblockModalFound) {
                document.querySelectorAll('.modal-backdrop, .overlay-backdrop, .sp_veil').forEach(function(b) {
                    if (!b.querySelector('video, audio, iframe, main, article, img, picture, svg, canvas, figure, [role="img"], [class*="player"]')) {
                        const st = window.getComputedStyle(b);
                        if (st.position === 'fixed' && (parseInt(st.zIndex, 10) > 100 || b.className.includes('backdrop') || b.className.includes('veil'))) {
                            b.style.setProperty('display', 'none', 'important');
                        }
                    }
                });
            }
        } catch(e) {}
    }

    function defuseDeceptiveButtons() {
        try {
            const badTargets = ['exoclick', 'adsterra', 'clickadu', 'trafficjunky', 'propellerads', 'directrev', 'monetag', 'hilltopads', 'juicyads', 'admaven'];
            const anchors = document.querySelectorAll('a[href], button[onclick]');
            anchors.forEach(function(a) {
                const href = (a.href || a.getAttribute('onclick') || '').toLowerCase();
                if (badTargets.some(function(b) { return href.includes(b); })) {
                    a.style.setProperty('display', 'none', 'important');
                }
            });
        } catch(e) {}
    }

    function collapseEmptyAdLabels() {
        try {
            var h = (window.location.hostname || '').toLowerCase();
            if (!h || h.includes('youtube.com') || h.includes('youtu.be') || h.includes('instagram.com') ||
                h.includes('x.com') || h.includes('twitter.com') || h.includes('facebook.com') || h.includes('google.')) return;
            var exactLabels = { 'ad': 1, 'ads': 1, 'advertisement': 1, 'sponsored': 1, 'promoted': 1, 'विज्ञापन': 1, 'anuncio': 1, 'publicité': 1, 'anzeige': 1 };
            var nodes = document.querySelectorAll('div, span, p, small, label, aside');
            var lim = Math.min(nodes.length, 400);
            for (var i = 0; i < lim; i++) {
                var el = nodes[i];
                if (!el || el.children.length > 0) continue;
                var txt = (el.textContent || '').trim().toLowerCase();
                if (!exactLabels[txt]) continue;
                if (el.closest('header, nav, footer, a, button, h1, h2, h3, h4, h5, h6, [class*="logo"], [class*="title"], [class*="headline"], article p, [class*="player"], [id*="player"]')) continue;
                var parent = el.parentElement;
                if (parent && parent !== document.body && parent !== document.documentElement) {
                    var hasRealContent = parent.querySelector && parent.querySelector('a, button, img, svg, video, audio, h1, h2, h3, h4, h5, h6, article, main, header, nav');
                    var pText = (parent.textContent || '').trim().toLowerCase();
                    if (!hasRealContent && pText.length <= 24) {
                        parent.style.setProperty('display', 'none', 'important');
                        continue;
                    }
                }
                el.style.setProperty('display', 'none', 'important');
            }
        } catch(e) {}
    }

    var AD_VIDEO_SRC_RX = /(?:preroll|pre-roll|\/vast|\/vpaid|advideo|ad-video|ad_video|exosrv|magsrv|realsrv|tsyndicate|trafficjunky|juicyads)/i;
    var AD_VIDEO_CONTAINER_RX = /(?:^|[^a-z])(?:preroll|pre-roll|vast|vpaid|ad[-_]?player|video[-_]?ad)(?:$|[^a-z])/i;
    var AD_NODE_HINT_RX = /(?:^|[^a-z])(?:ads?|banners?|promo|preroll|pre-roll|vast|vpaid|cams?|spots?|exo|tj|juicy|sponsor|skip)/i;
    var PLAYER_AD_URL_RX = /(?:exoclick|exosrv|exdynsrv|magsrv|realsrv|pemsrv|tsyndicate|trafficjunky|trafficstars|juicyads|jads\.co|adtng|etahub|adspyglass|crakrevenue|crackrevenue|adsterra|clickadu|propellerads|hilltopads|twinrd|adcash|acscdn|optnx|flirtify|ocarinaboot|rockpoint\.|alaska\.xh|brick\.xh|marine\.xh|port7\.xh|rambo\.xh|fido\.xh|valentine\.xh|xhspot|xhwide|xhamsterlive|xhamstercams|cams\.xhamster|live\.xhamster|stripchat|strip\.chat|stripst\.|strpst\.|doppiocdn|mnaspm|rmhfrtnd|chaturbate|bongacams|bngpt|livejasmin|cam4\.|camsoda|myavlive|xlirdr|parimatch|1xbet|melbet|mostbet|4rabet)/i;
    var PLAYER_AD_TEXT_RX = /\b(?:sponsored|advertisement|skip\s*ad|close\s*ad|watch\s+live|live\s+cams?|free\s+cams?|cam\s+models?|play\s+now)\b/i;

    function isNonYtSocialHost(h) {
        return !!h && !h.includes('youtube.com') && !h.includes('youtu.be') &&
            !h.includes('instagram.com') && !h.includes('x.com') &&
            !h.includes('twitter.com') && !h.includes('facebook.com') &&
            !h.includes('google.') && !h.includes('bing.com');
    }

    function isConfirmedPrerollAdVideo(v) {
        if (!v || v.tagName !== 'VIDEO') return false;
        try {
            var src = (v.currentSrc || v.getAttribute('src') || '').toLowerCase();
            if (src && AD_VIDEO_SRC_RX.test(src)) return true;
            var sources = v.querySelectorAll ? v.querySelectorAll('source[src]') : [];
            for (var si = 0; si < sources.length; si++) {
                var sUrl = (sources[si].getAttribute('src') || '').toLowerCase();
                if (sUrl && AD_VIDEO_SRC_RX.test(sUrl)) return true;
            }
            // Never classify a full-length content video (> 60s) as a pre-roll just because a player shell mentions vast/preroll
            var dur = v.duration;
            if (isFinite(dur) && dur > 60) return false;
            var cur = v;
            for (var depth = 0; cur && cur !== document.body && depth < 5; depth++, cur = cur.parentElement) {
                if (cur.hasAttribute && cur.hasAttribute('data-ad-player')) return true;
                var clsId = ((typeof cur.className === 'string' ? cur.className : '') + ' ' + (cur.id || '')).toLowerCase();
                if (clsId && AD_VIDEO_CONTAINER_RX.test(clsId)) return true;
            }
            if (v.matches && v.matches('[class*="skip-ad" i] ~ video')) return true;
        } catch (_) {}
        return false;
    }

    function restoreVideoAfterAdIfNeeded(v) {
        if (!v || !v._fokkAdNeutralized) return;
        try {
            var prev = v._fokkPreAdState;
            v._fokkAdNeutralized = false;
            delete v._fokkPreAdState;
            if (v.playbackRate >= 8) {
                v.playbackRate = (prev && isFinite(prev.rate) && prev.rate > 0 && prev.rate <= 4) ? prev.rate : 1;
            }
            // Only undo volume=0 if WE zeroed it during the ad; never override a user's own mute toggle
            if (prev && prev.volume > 0.05 && v.volume === 0) {
                v.volume = prev.volume;
            }
            if (prev && prev.muted === false && v.muted === true && !v._fokkUserToggledMute) {
                v.muted = false;
            }
        } catch (_) {}
    }

    function neutralizeAdVideoNow(v) {
        if (!isConfirmedPrerollAdVideo(v)) {
            restoreVideoAfterAdIfNeeded(v);
            return false;
        }
        try {
            if (!v._fokkAdNeutralized) {
                v._fokkAdNeutralized = true;
                v._fokkPreAdState = {
                    muted: !!v.muted,
                    volume: (typeof v.volume === 'number' && isFinite(v.volume)) ? v.volume : 1,
                    rate: (typeof v.playbackRate === 'number' && isFinite(v.playbackRate) && v.playbackRate < 8) ? v.playbackRate : 1
                };
            }
            v.muted = true;
            v.volume = 0;
            v.playbackRate = 16;
            var dur = v.duration;
            if (isFinite(dur) && dur > 0 && dur <= 60) {
                try { v.currentTime = Math.max(0, dur - 0.05); } catch (_) {}
                try { v.dispatchEvent(new Event('ended')); } catch (_) {}
            } else if (v.readyState >= 1) {
                try { v.dispatchEvent(new Event('ended')); } catch (_) {}
            }
            return true;
        } catch (_) {
            return false;
        }
    }

    function hasPlayerControls(el) {
        if (!el || !el.querySelector) return false;
        return !!el.querySelector(
            'video, audio, input[type="range"], [role="slider"], ' +
            'button[aria-label*="play" i], button[aria-label*="pause" i], ' +
            'button[aria-label*="mute" i], button[aria-label*="volume" i], ' +
            'button[aria-label*="fullscreen" i], [class*="progress-bar" i], [class*="seekbar" i]'
        );
    }

    function scrubPlayerOverlayAds() {
        try {
            var h = (window.location.hostname || '').toLowerCase();
            if (!isNonYtSocialHost(h)) return;
            var videos = document.querySelectorAll('video');
            if (!videos.length) return;
            for (var vi = 0; vi < videos.length; vi++) {
                var v = videos[vi];
                var vRect = v.getBoundingClientRect ? v.getBoundingClientRect() : null;
                if (!vRect || vRect.width < 120 || vRect.height < 90) continue;
                var cur = v.parentElement;
                for (var depth = 0; cur && cur !== document.body && cur !== document.documentElement && depth < 4; depth++, cur = cur.parentElement) {
                    var cRect = cur.getBoundingClientRect ? cur.getBoundingClientRect() : null;
                    if (!cRect || cRect.height > window.innerHeight * 1.15) continue;
                    var kids = cur.querySelectorAll('div, aside, section, a, ins, iframe');
                    var lim = Math.min(kids.length, 48);
                    for (var ki = 0; ki < lim; ki++) {
                        var el = kids[ki];
                        if (!el || el === v || (el.contains && el.contains(v))) continue;
                        if (el.getAttribute && el.getAttribute('data-fokk-poad') === '1') continue;
                        if (el.tagName === 'IFRAME') {
                            var ifSrc = (el.getAttribute('src') || '').toLowerCase();
                            if (ifSrc && PLAYER_AD_URL_RX.test(ifSrc)) {
                                el.style.setProperty('display', 'none', 'important');
                                el.style.setProperty('pointer-events', 'none', 'important');
                                el.setAttribute('data-fokk-poad', '1');
                            }
                            continue;
                        }
                        if (el.tagName === 'INS' && (el.hasAttribute('data-zoneid') || /^eas/i.test(el.className || ''))) {
                            el.style.setProperty('display', 'none', 'important');
                            el.style.setProperty('pointer-events', 'none', 'important');
                            el.setAttribute('data-fokk-poad', '1');
                            continue;
                        }
                        var cs = window.getComputedStyle(el);
                        if (!cs || (cs.position !== 'absolute' && cs.position !== 'fixed')) continue;
                        if (cs.display === 'none' || cs.visibility === 'hidden') continue;
                        if (hasPlayerControls(el)) continue;
                        var er = el.getBoundingClientRect();
                        if (er.width < 40 || er.height < 24 || er.height > Math.max(vRect.height * 0.75, 220)) continue;
                        var hasAdAttr = el.hasAttribute('data-spot-id') || el.hasAttribute('data-ad-spot') ||
                            el.hasAttribute('data-ad-zone') || el.hasAttribute('data-exo-id') ||
                            el.hasAttribute('data-vast') || el.hasAttribute('data-ad-overlay');
                        var hasAdLinkOrImg = false;
                        if (!hasAdAttr) {
                            var links = el.tagName === 'A' ? [el] : el.querySelectorAll('a[href], img[src], iframe[src]');
                            for (var li = 0; li < links.length && li < 8; li++) {
                                var targetUrl = (links[li].getAttribute('href') || links[li].getAttribute('src') || '').toLowerCase();
                                if (targetUrl && PLAYER_AD_URL_RX.test(targetUrl)) {
                                    hasAdLinkOrImg = true;
                                    break;
                                }
                            }
                        }
                        var hasAdText = false;
                        if (!hasAdAttr && !hasAdLinkOrImg) {
                            var tLen = (el.textContent || '').trim();
                            if (tLen.length > 0 && tLen.length <= 120 && PLAYER_AD_TEXT_RX.test(tLen)) {
                                hasAdText = true;
                            }
                        }
                        if (hasAdAttr || hasAdLinkOrImg || hasAdText) {
                            el.style.setProperty('display', 'none', 'important');
                            el.style.setProperty('visibility', 'hidden', 'important');
                            el.style.setProperty('pointer-events', 'none', 'important');
                            el.setAttribute('data-fokk-poad', '1');
                        }
                    }
                }
            }
        } catch (_) {}
    }

    function skipNonYouTubePrerollAds() {
        try {
            var h = (window.location.hostname || '').toLowerCase();
            if (!isNonYtSocialHost(h)) return;
            // 1. Click visible "Skip Ad" / "Skip" button inside explicit ad/VAST/preroll player overlays
            var skipBtns = document.querySelectorAll(
                '[class*="skip-ad" i], [class*="skipAd" i], [class*="ad-skip" i], [class*="vast-skip" i], ' +
                '[data-role*="skip-ad" i], [data-testid*="skip-ad" i], button[aria-label*="skip ad" i]'
            );
            for (var i = 0; i < skipBtns.length; i++) {
                var btn = skipBtns[i];
                if (!btn) continue;
                var txt = ((btn.innerText || btn.textContent || '') + ' ' + (btn.getAttribute('aria-label') || '')).toLowerCase();
                if (/skip/.test(txt) && !btn.disabled) {
                    try { btn.click(); } catch (_) {}
                }
            }
            // 2. Mute, accelerate, & finish ONLY confirmed short pre-roll videos wrapped in an ad/VAST node or ad-network src
            var allVideos = document.querySelectorAll('video');
            for (var j = 0; j < allVideos.length; j++) {
                neutralizeAdVideoNow(allVideos[j]);
            }
            scrubPlayerOverlayAds();
        } catch (e) {}
    }

    // Track explicit user mute/volume toggles on non-YT/social videos so our post-ad restore never fights them
    try {
        var hostCap = (window.location.hostname || '').toLowerCase();
        if (isNonYtSocialHost(hostCap)) {
            document.addEventListener('click', function(e) {
                var btn = e && e.target && e.target.closest ? e.target.closest(
                    'button[aria-label*="mute" i], button[aria-label*="volume" i], [class*="mute" i], [class*="volume" i]'
                ) : null;
                if (btn) {
                    var nearVids = document.querySelectorAll('video');
                    for (var mv = 0; mv < nearVids.length; mv++) {
                        nearVids[mv]._fokkUserToggledMute = true;
                    }
                }
            }, true);
            ['loadstart', 'loadedmetadata', 'durationchange', 'play'].forEach(function(evtName) {
                document.addEventListener(evtName, function(e) {
                    if (e && e.target && e.target.tagName === 'VIDEO') {
                        if (neutralizeAdVideoNow(e.target)) skipNonYouTubePrerollAds();
                    }
                }, true);
            });
            // Lightweight overlay sweep ONLY while a video is actively playing (stops cleanly on pause/hidden)
            var activeVideoOverlayTimer = null;
            document.addEventListener('playing', function(e) {
                if (e && e.target && e.target.tagName === 'VIDEO' && !activeVideoOverlayTimer) {
                    scrubPlayerOverlayAds();
                    activeVideoOverlayTimer = setInterval(function() {
                        if (document.hidden) return;
                        var playing = Array.from(document.querySelectorAll('video')).some(function(v) { return !v.paused && !v.ended; });
                        if (!playing) {
                            clearInterval(activeVideoOverlayTimer);
                            activeVideoOverlayTimer = null;
                            return;
                        }
                        scrubPlayerOverlayAds();
                        skipNonYouTubePrerollAds();
                    }, 1000);
                }
            }, true);
        }
    } catch (_) {}

    function scrubAdultAndStreamingAds() {
        try {
            scrubThirdPartyBanners();
            unlockPageScrolling();
            defuseGoogleAppPromosAndSpinners();
            defuseClickjackingOverlays();
            defuseAntiAdblockModals();
            collapseEmptyAdLabels();
            defuseDeceptiveButtons();
            skipNonYouTubePrerollAds();
            function isMainContentPlayerNode(el) {
                return !!(el && el.querySelector && (
                    el.querySelector('video[controls], #player, .xplayer, .html5-video-player, article, h1, main') ||
                    (el.id && /player/i.test(el.id))
                ));
            }
            // Disarm floating cam boxes, sticky video banners, ExoClick ins tags, and single-link cam/ad wrappers
            document.querySelectorAll('ins[data-zoneid], ins[class^="eas" i], [data-spot-id], [data-ad-spot], [class*="cam-box"], [class*="exoclick"], [class*="trafficjunky"], [class*="floating-cam"], [id*="floating-cam"], [class*="juicyads"], [id*="juicyads"], .thumb-list-mobile-item--widget, [class*="pauseSpotContainer"], [class*="containerBottomSpot"], iframe[src*="exoclick"], iframe[src*="syndication.exoclick"], iframe[src*="syndication.trafficjunky"], iframe[src*="realsrv"], iframe[src*="trafficjunky"], iframe[src*="xhamsterlive"], iframe[src*="xhamstercams"], iframe[src*="flirtify"]').forEach(function(el) {
                if (!isMainContentPlayerNode(el)) {
                    el.style.setProperty('display', 'none', 'important');
                    el.style.setProperty('height', '0', 'important');
                    el.style.setProperty('margin', '0', 'important');
                    el.style.setProperty('padding', '0', 'important');
                }
            });
            // Collapse ad tile / wrapper boxes whose ONLY target is an outbound cam/ad link (including muted cam video teasers)
            var adLinks = document.querySelectorAll('a[href*="xhamsterlive" i], a[href*="xhamstercams" i], a[href*="stripchat" i], a[href*="strip.chat" i], a[href*="stripst." i], a[href*="flirtify" i], a[href*="chaturbate" i], a[href*="bongacams" i], a[href*="magsrv" i], a[href*="tsyndicate" i], a[href*="exoclick" i], a[href*="trafficjunky" i], a[href*="juicyads" i]');
            for (var k = 0; k < Math.min(adLinks.length, 80); k++) {
                var a = adLinks[k];
                var card = a && a.closest ? a.closest('li.thumb-list-mobile-item, li[class*="thumbContainer"], div[class*="thumbContainer"], [class*="pauseSpotContainer"], [class*="containerBottomSpot"], div[class*="banner-container"], .thumb-list-mobile-item--widget') : null;
                var wrap = card || (a && a.parentElement);
                if (wrap && wrap !== document.body && wrap !== document.documentElement && !isMainContentPlayerNode(wrap)) {
                    var tag = (wrap.tagName || '').toLowerCase();
                    if (card || ((tag === 'div' || tag === 'aside' || tag === 'section' || tag === 'li') &&
                        !wrap.querySelector('main, article, h1, nav, header') &&
                        wrap.querySelectorAll('a[href]').length <= 3 &&
                        (wrap.textContent || '').trim().length <= 160)) {
                        wrap.style.setProperty('display', 'none', 'important');
                        wrap.style.setProperty('height', '0', 'important');
                        wrap.style.setProperty('margin', '0', 'important');
                        wrap.style.setProperty('padding', '0', 'important');
                    }
                }
            }
        } catch(e) {}
    }

    // =========================================================================
    // MutationObserver for cosmetic cleanup & active checks (debounced to 500ms)
    // =========================================================================
    try {
        const host = window.location.hostname;
        let pendingSweep = false;
        let lastSweepAt = 0;
        let fastAdScheduled = false;
        const observer = new MutationObserver(function(mutations) {
            if (!host.includes('google.') && !host.includes('bing.com') &&
                !host.includes('youtube.com') && !host.includes('instagram.com') &&
                !host.includes('x.com') && !host.includes('twitter.com') && !host.includes('facebook.com')) {
                var sawUrgentAdNode = false;
                for (var mi = 0; mi < mutations.length && !sawUrgentAdNode; mi++) {
                    var added = mutations[mi].addedNodes;
                    if (!added) continue;
                    for (var ai = 0; ai < added.length; ai++) {
                        var nd = added[ai];
                        if (!nd || nd.nodeType !== 1) continue;
                        var tName = nd.tagName;
                        if (tName === 'VIDEO' || tName === 'IFRAME' || tName === 'INS' ||
                            AD_NODE_HINT_RX.test(((typeof nd.className === 'string' ? nd.className : '') + ' ' + (nd.id || '')))) {
                            sawUrgentAdNode = true;
                            break;
                        }
                    }
                }
                if (sawUrgentAdNode && !fastAdScheduled) {
                    fastAdScheduled = true;
                    setTimeout(function() {
                        fastAdScheduled = false;
                        if (document.hidden) return;
                        scrubThirdPartyBanners();
                        skipNonYouTubePrerollAds();
                    }, 30);
                }
            }
            if (pendingSweep) return;
            pendingSweep = true;
            const sinceLast = Date.now() - lastSweepAt;
            const delay = sinceLast < 2400 ? (2400 - sinceLast) : 900;
            setTimeout(function() {
                pendingSweep = false;
                if (document.hidden) return;
                lastSweepAt = Date.now();
                if (host.includes('google.') || host.includes('bing.com')) {
                    scrubAiContent();
                    if (host.includes('google.')) defuseGoogleAppPromosAndSpinners();
                    unlockPageScrolling();
                }
                if (host.includes('youtube.com')) {
                    scrubYouTubeSponsored();
                } else if (host.includes('instagram.com')) {
                    scrubInstagramAds();
                } else if (!host.includes('google.') && !host.includes('bing.com') &&
                    !host.includes('x.com') && !host.includes('twitter.com') && !host.includes('facebook.com')) {
                    // Run lightweight non-destructive cosmetic cleanup even while main video plays
                    scrubThirdPartyBanners();
                    scrubNewsAds();
                    scrubAppPromos();
                    scrubCookieBanners();
                    skipNonYouTubePrerollAds();
                    scrubAdultAndStreamingAds();
                }
                if (typeof window.__fokk_hookMediaPlayback === 'function') document.querySelectorAll('video, audio').forEach(window.__fokk_hookMediaPlayback);
            }, delay);
        });
        observer.observe(document.documentElement, {
            childList: true,
            subtree: true
        });

        if (!host.includes('youtube.com') && !host.includes('youtu.be')) {
            window.addEventListener('load', unlockPageScrolling);
            window.addEventListener('DOMContentLoaded', unlockPageScrolling);
            let cmpPollCount = 0;
            const cmpPollTimer = setInterval(function() {
                unlockPageScrolling();
                if (++cmpPollCount > 6) clearInterval(cmpPollTimer);
            }, 1000);
        }
    } catch (e) {}

    // =========================================================================
    // Access Denied / Akamai Block Instant Auto-Defuser In-Page Banner for Mobile
    // =========================================================================
    function detectAndInjectDefuserBar() {
        try {
            const host = window.location.hostname;
            if (host.includes('youtube.com') || host.includes('youtu.be') || host.includes('google.')) return;
            const title = (document.title || '').toLowerCase();
            const bodyText = document.body ? document.body.innerText.substring(0, 600).toLowerCase() : '';
            const isBlocked = title.includes('access denied') || bodyText.includes('access denied') || bodyText.includes("you don't have permission") || bodyText.includes('errors.edgesuite.net') || title.includes('403 forbidden');
            if (isBlocked && !document.getElementById('fokk-defuser-bar')) {
                const bar = document.createElement('div');
                bar.id = 'fokk-defuser-bar';
                bar.style.cssText = 'position:fixed;top:0;left:0;right:0;background:linear-gradient(90deg,#0a192f,#1e293b);border-bottom:2px solid #00E5FF;color:#fff;padding:10px 14px;display:flex;flex-wrap:wrap;align-items:center;gap:8px;z-index:2147483647;font-family:-apple-system,BlinkMacSystemFont,Segoe UI,sans-serif;font-size:12px;box-shadow:0 4px 20px rgba(0,0,0,0.8);';
                bar.innerHTML = '<div style="display:flex;align-items:center;gap:6px;width:100%;margin-bottom:4px;"><svg width="15" height="15" viewBox="0 0 24 24" fill="none" stroke="#00E5FF" stroke-width="2.5"><polygon points="13 2 3 14 12 14 11 22 21 10 12 10 13 2"/></svg><span style="font-weight:700;color:#00E5FF;">Fokk AI Defuser:</span><span>Publisher CDN access block detected.</span><button id="fokk-btn-dismiss" style="background:transparent;border:1px solid #64748b;color:#cbd5e1;padding:2px 8px;border-radius:4px;font-size:11px;cursor:pointer;margin-left:auto;">✕</button></div><div style="display:flex;gap:6px;flex-wrap:wrap;width:100%;"><button id="fokk-btn-cache" style="background:#00E5FF;color:#0a192f;border:none;padding:6px 12px;border-radius:6px;font-weight:700;font-size:12px;cursor:pointer;flex:1;min-width:110px;">Google Cache</button><button id="fokk-btn-archive" style="background:rgba(255,255,255,0.12);border:1px solid rgba(255,255,255,0.25);color:#fff;padding:6px 12px;border-radius:6px;font-weight:600;font-size:12px;cursor:pointer;flex:1;min-width:110px;">Archive Bypass</button><button id="fokk-btn-search" style="background:rgba(255,255,255,0.12);border:1px solid rgba(255,255,255,0.25);color:#fff;padding:6px 12px;border-radius:6px;font-weight:600;font-size:12px;cursor:pointer;flex:1;min-width:100px;">Find Story</button></div>';
                if (document.body) {
                    document.body.prepend(bar);
                    const btnCache = document.getElementById('fokk-btn-cache');
                    if (btnCache) {
                        btnCache.onclick = function() {
                            window.location.href = 'https://webcache.googleusercontent.com/search?q=cache:' + encodeURIComponent(window.location.href);
                        };
                    }
                    const btnArchive = document.getElementById('fokk-btn-archive');
                    if (btnArchive) {
                        btnArchive.onclick = function() {
                            window.location.href = 'https://web.archive.org/web/' + encodeURIComponent(window.location.href);
                        };
                    }
                    const btnSearch = document.getElementById('fokk-btn-search');
                    if (btnSearch) {
                        btnSearch.onclick = function() {
                            let q = window.location.pathname.split('/').pop().replace(/-\d+$/, '').replace(/-/g, ' ');
                            window.location.href = 'https://www.google.com/search?q=' + encodeURIComponent(q || document.title);
                        };
                    }
                    const btnDismiss = document.getElementById('fokk-btn-dismiss');
                    if (btnDismiss) {
                        btnDismiss.onclick = function() {
                            bar.remove();
                        };
                    }
                }
            }
        } catch (_) {}
    }
    window.addEventListener('load', detectAndInjectDefuserBar);
    setTimeout(detectAndInjectDefuserBar, 600);
    setTimeout(detectAndInjectDefuserBar, 1500);

    function runInitialScrub() {
        const host = window.location.hostname;
        if (host.includes('google.') || host.includes('bing.com')) scrubAiContent();
        if (host.includes('youtube.com')) {
            scrubYouTubeSponsored();
        } else if (host.includes('instagram.com')) {
            scrubInstagramAds();
        } else if (!host.includes('x.com') && !host.includes('twitter.com') && !host.includes('facebook.com')) {
            scrubThirdPartyBanners();
            scrubNewsAds();
            scrubAppPromos();
            scrubCookieBanners();
            scrubAdultAndStreamingAds();
        }
        if (typeof window.__fokk_hookMediaPlayback === 'function') document.querySelectorAll('video, audio').forEach(window.__fokk_hookMediaPlayback);
    }

    // Initial pass on DOMContentLoaded
    if (document.readyState === 'loading') {
        document.addEventListener('DOMContentLoaded', runInitialScrub);
    } else {
        runInitialScrub();
    }

    // Respect standard browser Page Visibility API so protected media & tabs behave natively.

    // =========================================================================
    // 4. SYNTHETIC GHOST FINGERPRINT CLOAKER
    // Injects imperceptible mathematical micro-noise into Canvas, WebGL, and AudioContext
    // =========================================================================
    (function installSyntheticGhostCloaker() {
        if (window.__fokk_ghost_cloaker_enabled === false) return;
        const clHost = ((window.location && window.location.hostname) || '').toLowerCase();
        // Never spoof WebGL/Canvas/Audio on social platforms, auth/SSO/payment hosts, anti-bot gates, or login forms:
        // spoofing a desktop Intel GPU on Android or altering canvas/audio pixels triggers fraud & bot blocks.
        if (clHost.includes('instagram.com') || clHost.includes('facebook.com') || clHost.includes('meta.com') ||
            clHost.includes('threads.net') || clHost.includes('whatsapp.com') ||
            clHost.includes('x.com') || clHost.includes('twitter.com') || clHost.includes('reddit.com') ||
            clHost.includes('youtube.com') || clHost.includes('youtu.be') || clHost.includes('google.') ||
            clHost.includes('apple.com') || clHost.includes('microsoft.') || clHost.includes('live.com') ||
            clHost.includes('office.com') || clHost.includes('paypal.com') || clHost.includes('stripe.com') ||
            clHost.includes('braintreegateway.com') || clHost.includes('adyen.com') ||
            clHost.includes('amazon.') || clHost.includes('yahoo.com') || clHost.includes('spotify.com') ||
            clHost.includes('twitch.tv') || clHost.includes('discord.com') || clHost.includes('github.com') ||
            clHost.includes('gitlab.com') || clHost.includes('openai.com') ||
            clHost.includes('cloudflare.') || clHost.includes('datadome.') || clHost.includes('perimeterx.') ||
            clHost.includes('px-cloud.') || clHost.includes('captcha-delivery.') ||
            isAnyAuthDomOrPath()) {
            return;
        }
        if (window.__fokk_ghost_cloaker_active) return;
        window.__fokk_ghost_cloaker_active = true;

        const sessionNoise = (Math.random() * 0.004) - 0.002;

        // 1. Canvas Fingerprint Cloaking (Subtle micro-noise on 2D canvas reads)
        try {
            if (window.CanvasRenderingContext2D) {
                const origGetImageData = CanvasRenderingContext2D.prototype.getImageData;
                CanvasRenderingContext2D.prototype.getImageData = function(x, y, w, h) {
                    const imageData = origGetImageData.apply(this, arguments);
                    const data = imageData.data;
                    for (let i = 0; i < data.length; i += 48) {
                        if (data[i + 3] > 10) {
                            data[i] = Math.min(255, Math.max(0, data[i] + (i % 3 === 0 ? 1 : -1)));
                        }
                    }
                    return imageData;
                };

                const origToDataURL = HTMLCanvasElement.prototype.toDataURL;
                HTMLCanvasElement.prototype.toDataURL = function(type) {
                    if (this.width > 0 && this.height > 0 && this.width <= 300 && this.height <= 150) {
                        try {
                            const ctx = this.getContext('2d');
                            if (ctx) {
                                const imgData = ctx.getImageData(0, 0, Math.min(this.width, 16), Math.min(this.height, 16));
                                imgData.data[0] = Math.min(255, imgData.data[0] ^ 1);
                                ctx.putImageData(imgData, 0, 0);
                            }
                        } catch(e) {}
                    }
                    return origToDataURL.apply(this, arguments);
                };
            }
        } catch(e) {}

        // 2. AudioContext Frequency Cloaking (omit cross-OS GPU spoofing so mobile UA matches real GPU)
        try {
            if (window.AnalyserNode) {
                const origGetFloatFreq = AnalyserNode.prototype.getFloatFrequencyData;
                AnalyserNode.prototype.getFloatFrequencyData = function(array) {
                    origGetFloatFreq.apply(this, arguments);
                    for (let i = 0; i < array.length; i += 8) {
                        array[i] += sessionNoise;
                    }
                };
            }
        } catch(e) {}

        // 3. Stable hardware profile (hides device-class fingerprint differences without GPU spoofing)
        try {
            Object.defineProperty(navigator, 'hardwareConcurrency', { get: function() { return 4; }, configurable: true });
            Object.defineProperty(navigator, 'deviceMemory', { get: function() { return 4; }, configurable: true });
        } catch(e) {}
        try {
            Object.defineProperty(navigator, 'webdriver', { get: function() { return undefined; }, configurable: true });
        } catch(e) {}
    })();


})();

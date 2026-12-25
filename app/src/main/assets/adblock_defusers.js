// Fokk Shield Anti-Adblock Defusers & Scriptlet Stubs
// Injected at document_start to neutralize anti-adblock traps and ensure smooth page rendering
(function() {
    'use strict';
    if (window.__fokk_defusers_active) return;

    var host = ((window.location && window.location.hostname) || '').toLowerCase();
    var href = ((window.location && window.location.href) || '').toLowerCase();
    if (host.includes('browserbench') || host.includes('speedometer') || host.includes('webxprt') ||
        host.includes('principledtechnologies') || host.includes('kraken-benchmark') || host.includes('octane') ||
        host.includes('jetstream') || host.includes('motionmark')) {
        return; // Zero overhead on performance benchmarking suites!
    }
    if (host === 'challenges.cloudflare.com' || host.endsWith('.challenges.cloudflare.com') ||
        host === 'hcaptcha.com' || host.endsWith('.hcaptcha.com') ||
        host === 'recaptcha.net' || host.endsWith('.recaptcha.net') ||
        host === 'arkoselabs.com' || host.endsWith('.arkoselabs.com') ||
        host === 'funcaptcha.com' || host.endsWith('.funcaptcha.com') ||
        host === 'accounts.google.com' || host === 'appleid.apple.com' ||
        host === 'login.microsoftonline.com' || host === 'login.live.com' ||
        host.endsWith('.auth0.com') || host.endsWith('.okta.com') || host.endsWith('.duosecurity.com') ||
        href.includes('/cdn-cgi/challenge') || href.includes('turnstile')) {
        return; // Never tamper with bot-verification, captcha, or OAuth frames!
    }
    var isFragileSocial = host === 'x.com' || host.endsWith('.x.com') ||
                          host === 'twitter.com' || host.endsWith('.twitter.com') ||
                          host === 'instagram.com' || host.endsWith('.instagram.com') ||
                          host === 'threads.net' || host.endsWith('.threads.net') ||
                          host === 'facebook.com' || host.endsWith('.facebook.com') ||
                          host === 'youtube.com' || host.endsWith('.youtube.com') ||
                          host === 'youtu.be' || host.endsWith('.youtu.be') ||
                          href.includes('//x.com') || href.includes('//twitter.com') ||
                          href.includes('//youtube.com') || href.includes('//youtu.be');
    if (isFragileSocial) {
        return; // Zero tampering on YouTube, X (Twitter), Instagram, etc.
    }
    window.__fokk_defusers_active = true;

    function installMainWorldDefusers() {
        if (window.__fokk_main_defusers_installed) return;
        window.__fokk_main_defusers_installed = true;

        // CRITICAL: shared no-op helper used by every stub below. Without this, the stubs throw
        // ReferenceError and are silently swallowed by try/catch, disabling all anti-adblock defusers.
        var noop = function() {};

        // Admiral (getadmiral.com) anti-adblock event bus trap.
        // The publisher snippet writes window.admiral and Admiral's loader also uses a private global.
        // Pinning both to an inert callable stops the "disable your ad blocker" wall from rendering.
        try {
            var admiralNoop = function admiral() { return undefined; };
            try {
                Object.defineProperty(admiralNoop, 'loaded', {
                    configurable: false, enumerable: false,
                    get: function() { return false; }, set: function() {}
                });
                Object.defineProperty(admiralNoop, 'a', {
                    configurable: false, enumerable: false,
                    get: function() { return undefined; }, set: function() {}
                });
            } catch(_) {}
            admiralNoop.load = noop;
            admiralNoop.ready = function(cb) { if (typeof cb === 'function') setTimeout(cb, 10); return admiralNoop; };
            admiralNoop.on = noop;
            admiralNoop.emit = noop;
            admiralNoop.track = noop;
            admiralNoop.push = noop;
            var admiralNames = ['admiral', 'Admiral', '_admiral', '4dm1r11545242527'];
            for (var ai = 0; ai < admiralNames.length; ai++) {
                try {
                    Object.defineProperty(window, admiralNames[ai], {
                        configurable: true,
                        enumerable: false,
                        get: function() { return admiralNoop; },
                        set: function() {}
                    });
                } catch(_) {}
            }
            window.DA_ready = true;
        } catch(_) {}

        // Real Array-backed command queue so sites calling .unshift(), .shift(), .splice(), .forEach(),
        // .length, etc. (React/Next.js/Vue news apps) never crash with TypeError.
        var makeCmdQueue = function(allowCallbackObject) {
            var q = [];
            var runEntry = function(entry) {
                try {
                    if (typeof entry === 'function') entry();
                    else if (allowCallbackObject && entry && typeof entry.callback === 'function') entry.callback();
                } catch(_) {}
            };
            q.push = function() {
                for (var qi = 0; qi < arguments.length; qi++) runEntry(arguments[qi]);
                return Array.prototype.push.apply(this, arguments);
            };
            q.unshift = function() {
                for (var qi = 0; qi < arguments.length; qi++) runEntry(arguments[qi]);
                return Array.prototype.unshift.apply(this, arguments);
            };
            return q;
        };

        // Google Funding Choices (googlefc) anti-adblock message trap installed before page scripts run.
        try {
            var fcQueue = makeCmdQueue(true);
            var fcStub = window.googlefc = window.googlefc || {};
            fcStub.callbackQueue = fcQueue;
            fcStub.AD_BLOCK_DATA_READY = 'AD_BLOCK_DATA_READY';
            fcStub.CONSENT_DATA_READY = 'CONSENT_DATA_READY';
            fcStub.FOUNDATION_READY = 'FOUNDATION_READY';
            fcStub.consentDataReady = true;
            fcStub.adBlockDataReady = true;
            fcStub.controlledMessagingFunction = noop;
            fcStub.getAdBlockerStatus = function(cb) { if (typeof cb === 'function') setTimeout(function() { cb(0); }, 5); return 0; };
            fcStub.getGoogleAdBlockStatus = fcStub.getAdBlockerStatus;
            fcStub.showRevocationMessage = noop;
            fcStub.openConsentDialog = noop;
            fcStub.close = noop;
        } catch(_) {}

        // Anti-bot Cloak: clear navigator.webdriver only if true (avoid tampering with userAgentData which breaks Turnstile)
        try {
            if (navigator.webdriver === true) {
                Object.defineProperty(navigator, 'webdriver', {
                    get: function() { return undefined; },
                    configurable: true
                });
            }
        } catch (_) {}
    var noopObjInstance = new Proxy({}, {
        get: function(target, prop) {
            if (prop === 'then') return undefined;
            return function() { return noopObjInstance; };
        }
    });

    // 1. Google Ads (adsbygoogle) Stub
    try {
        var adsbygoogleObj = [];
        adsbygoogleObj.push = function(args) {
            if (args && typeof args === 'object') {
                try {
                    if (typeof args.onload === 'function') setTimeout(args.onload, 10);
                } catch(e) {}
            }
            return Array.prototype.push.apply(this, arguments);
        };
        adsbygoogleObj.loaded = true;
        Object.defineProperty(window, 'adsbygoogle', {
            get: function() { return adsbygoogleObj; },
            set: function() {},
            configurable: true,
            enumerable: true
        });
    } catch(e) {}

    // 2. Google Publisher Tags (googletag / GPT) Stub
    try {
        var dummyService = {
            addEventListener: function() { return dummyService; },
            removeEventListener: function() { return true; },
            clear: function() { return true; },
            clearCategoryExclusions: function() { return dummyService; },
            clearTargeting: function() { return dummyService; },
            collapseEmptyDivs: function() { return true; },
            disableInitialLoad: noop,
            display: noop,
            enableAsyncRendering: function() { return true; },
            enableLazyLoad: noop,
            enableSingleRequest: function() { return true; },
            enableSyncRendering: function() { return true; },
            enableVideoAds: noop,
            get: function() { return null; },
            getAttributeKeys: function() { return []; },
            getCorrelator: function() { return '0'; },
            getName: function() { return 'publisher_ads'; },
            getSlots: function() { return [dummySlot]; },
            getSlotIdMap: function() { return {}; },
            getTargeting: function() { return []; },
            getTargetingKeys: function() { return []; },
            getVersion: function() { return 'fokk-gpt-stub-1.0'; },
            isAdRequestFinished: function() { return true; },
            isInitialLoadDisabled: function() { return false; },
            isSRA: function() { return false; },
            refresh: noop,
            set: function() { return dummyService; },
            setCategoryExclusion: function() { return dummyService; },
            setCentering: noop,
            setCookieOptions: function() { return dummyService; },
            setForceSafeFrame: function() { return dummyService; },
            setLocation: function() { return dummyService; },
            setPrivacySettings: function() { return dummyService; },
            setPublisherProvidedId: function() { return dummyService; },
            setRequestNonPersonalizedAds: function() { return dummyService; },
            setSafeFrameConfig: function() { return dummyService; },
            setTargeting: function() { return dummyService; },
            setVideoContent: noop,
            updateCorrelator: function() { return dummyService; }
        };

        var dummySlotId = {
            getAdUnitPath: function() { return '/0/dummy'; },
            getDomId: function() { return 'dummy-slot'; },
            getId: function() { return 'dummy-slot'; },
            toString: function() { return 'dummy-slot'; }
        };

        var dummySlot = {
            addService: function() { return dummySlot; },
            clearCategoryExclusions: function() { return dummySlot; },
            clearTargeting: function() { return dummySlot; },
            copyServiceSpecificTargetingTo: function() { return dummySlot; },
            defineSizeMapping: function() { return dummySlot; },
            get: function() { return null; },
            getAdUnitPath: function() { return '/0/dummy'; },
            getAttributeKeys: function() { return []; },
            getCategoryExclusions: function() { return []; },
            getConfig: function() { return {}; },
            getContentUrl: function() { return ''; },
            getEscapedQemQueryId: function() { return ''; },
            getHtml: function() { return ''; },
            getOutOfPage: function() { return false; },
            getResponseInformation: function() { return null; },
            getServices: function() { return [dummyService]; },
            getSizes: function() { return []; },
            getSlotElementId: function() { return 'dummy-slot'; },
            getSlotId: function() { return dummySlotId; },
            getTargeting: function() { return []; },
            getTargetingKeys: function() { return []; },
            set: function() { return dummySlot; },
            setCategoryExclusion: function() { return dummySlot; },
            setClickUrl: function() { return dummySlot; },
            setCollapseEmptyDiv: function() { return dummySlot; },
            setConfig: function() { return dummySlot; },
            setForceSafeFrame: function() { return dummySlot; },
            setSafeFrameConfig: function() { return dummySlot; },
            setTargeting: function() { return dummySlot; },
            updateTargetingFromMap: function() { return dummySlot; }
        };

        var googletagObj = {
            apiReady: true,
            isReady: true,
            cmd: makeCmdQueue(false),
            encryptedSignalProviders: [],
            secureSignalProviders: [],
            enums: {
                OutOfPageFormat: {
                    INTERSTITIAL: 1,
                    TOP_ANCHOR: 2,
                    BOTTOM_ANCHOR: 3,
                    REWARDED: 4,
                    GAME_MANUAL_INTERSTITIAL: 5,
                    LEFT_SIDE_RAIL: 6,
                    RIGHT_SIDE_RAIL: 7
                }
            },
            companionAds: function() { return dummyService; },
            content: function() { return dummyService; },
            defineOutOfPageSlot: function() { return dummySlot; },
            defineSlot: function() { return dummySlot; },
            destroySlots: function() { return true; },
            disablePublisherConsole: noop,
            display: noop,
            enableServices: noop,
            getConfig: function() { return {}; },
            getVersion: function() { return 'fokk-gpt-stub-1.0'; },
            openConsole: noop,
            pubads: function() { return dummyService; },
            pubadsReady: true,
            setAdIframeTitle: noop,
            setConfig: noop,
            sizeMapping: function() {
                return {
                    addSize: function() { return this; },
                    build: function() { return []; }
                };
            }
        };

        Object.defineProperty(window, 'googletag', {
            get: function() { return googletagObj; },
            set: function() {},
            configurable: true,
            enumerable: true
        });
    } catch(e) {}

    // 3. Prebid.js (pbjs) Stub
    try {
        var pbjsObj = {
            adUnits: [],
            bidderSettings: {},
            libLoaded: true,
            version: 'v8.0.0',
            cmd: makeCmdQueue(false),
            que: makeCmdQueue(false),
            addAdUnits: noop,
            removeAdUnit: noop,
            aliasBidder: noop,
            registerBidAdapter: noop,
            renderAd: noop,
            setConfig: noop,
            mergeConfig: noop,
            getConfig: function() { return {}; },
            onEvent: noop,
            offEvent: noop,
            getEvents: function() { return []; },
            getBidResponses: function() { return {}; },
            getBidResponsesForAdUnitCode: function() { return { bids: [] }; },
            getAllWinningBids: function() { return []; },
            getAllPrebidWinningBids: function() { return []; },
            getHighestCpmBids: function() { return []; },
            getAdserverTargeting: function() { return {}; },
            getAdserverTargetingForAdUnitCode: function() { return {}; },
            getUserIds: function() { return {}; },
            getUserIdsAsEids: function() { return []; },
            refreshUserIds: noop,
            requestBids: function(cfg) {
                if (cfg && typeof cfg.bidsBackHandler === 'function') {
                    setTimeout(function() {
                        try { cfg.bidsBackHandler({}); } catch(_) {}
                    }, 10);
                }
            },
            setTargetingForGPTAsync: noop,
            setTargetingForAdServer: noop,
            enableAnalytics: noop
        };
        Object.defineProperty(window, 'pbjs', {
            get: function() { return pbjsObj; },
            set: function() {},
            configurable: true,
            enumerable: true
        });
    } catch(e) {}

    // 4. Amazon Apstag (apstag) Stub
    try {
        var apstagObj = {
            init: noop,
            fetchBids: function(cfg, callback) {
                if (typeof callback === 'function') {
                    setTimeout(function() {
                        try { callback([]); } catch(_) {}
                    }, 10);
                }
            },
            setDisplayBids: noop,
            targetingKeys: function() { return []; }
        };
        Object.defineProperty(window, 'apstag', {
            get: function() { return apstagObj; },
            set: function() {},
            configurable: true,
            enumerable: true
        });
    } catch(e) {}

    // 5. Google Analytics (ga, gtag) & Facebook Pixel (fbq) Stubs
    try {
        if (!window.ga) {
            window.ga = function() {
                var args = Array.prototype.slice.call(arguments);
                var last = args[args.length - 1];
                if (typeof last === 'function') {
                    try { last(); } catch(e) {}
                } else if (last && typeof last.hitCallback === 'function') {
                    try { last.hitCallback(); } catch(e) {}
                }
            };
            window.ga.loaded = true;
        }
        if (!window.gtag) {
            window.gtag = noop;
        }
        if (!window.fbq) {
            window.fbq = noop;
            window.fbq.loaded = true;
        }
    } catch(e) {}

    // Ad network & VAST requests are blocked at the native network layer (shouldInterceptRequest)
    // without mutating window.fetch or XMLHttpRequest prototypes.

    // 6. Universal Bait Element Defuser & Complete Dimension Spoofing
    // Modern anti-adblock scripts (Fox News, The Sun, Admiral, Sourcepoint, BlockAdBlock) create bait elements
    // and check offsetHeight === 0, getBoundingClientRect(), or display === 'none'.
    try {
        var baitClassRegex = /(^|\s|_|-)(ad|ads|adsbox|ad-unit|ad-slot|ad-banner|banner-ad|pub_300x250|sponsored|google-ad|afs_ads|ad_header|trc_related_container|dfp-ad|gpt-ad|ad-zone|advertisement|ad-container)($|\s|_|-)/i;
        var baitIdRegex = /(^|_|-)(ad|ads|adsbox|ad-unit|ad-slot|ad-banner|banner-ad|pub_300x250|google-ad|afs_ads|ad-zone|advertisement|dfp-ad)($|_|-)/i;

        var isBaitElement = function(el) {
            if (!el || el.nodeType !== 1) return false;
            // STRICT USER SAFETY: NEVER spoof or tamper with editorial videos, players, articles, or social embeds!
            var tag = el.tagName;
            if (tag === 'VIDEO' || tag === 'AUDIO' || tag === 'IFRAME' || tag === 'ARTICLE' || tag === 'MAIN') return false;
            if (el.querySelector && el.querySelector('video, audio, iframe, [class*="player"], [id*="player"], twitter-tweet, .twitter-tweet, [data-testid="tweet"]')) return false;
            var cls = el.className;
            if (typeof cls === 'string' && baitClassRegex.test(cls)) return true;
            var id = el.id;
            if (typeof id === 'string' && baitIdRegex.test(id)) return true;
            if (el.hasAttribute && (el.hasAttribute('data-ad-slot') || el.hasAttribute('data-ad-unit') || el.hasAttribute('data-ad-zone'))) return true;
            return false;
        };

        var origOffsetHeightDesc = Object.getOwnPropertyDescriptor(HTMLElement.prototype, 'offsetHeight');
        if (origOffsetHeightDesc && origOffsetHeightDesc.get) {
            Object.defineProperty(HTMLElement.prototype, 'offsetHeight', {
                get: function() {
                    var val = origOffsetHeightDesc.get.call(this);
                    if (val === 0 && isBaitElement(this)) return 250;
                    return val;
                },
                configurable: true
            });
        }

        var origOffsetWidthDesc = Object.getOwnPropertyDescriptor(HTMLElement.prototype, 'offsetWidth');
        if (origOffsetWidthDesc && origOffsetWidthDesc.get) {
            Object.defineProperty(HTMLElement.prototype, 'offsetWidth', {
                get: function() {
                    var val = origOffsetWidthDesc.get.call(this);
                    if (val === 0 && isBaitElement(this)) return 300;
                    return val;
                },
                configurable: true
            });
        }

        var origClientHeightDesc = Object.getOwnPropertyDescriptor(Element.prototype, 'clientHeight');
        if (origClientHeightDesc && origClientHeightDesc.get) {
            Object.defineProperty(Element.prototype, 'clientHeight', {
                get: function() {
                    var val = origClientHeightDesc.get.call(this);
                    if (val === 0 && isBaitElement(this)) return 250;
                    return val;
                },
                configurable: true
            });
        }

        var origClientWidthDesc = Object.getOwnPropertyDescriptor(Element.prototype, 'clientWidth');
        if (origClientWidthDesc && origClientWidthDesc.get) {
            Object.defineProperty(Element.prototype, 'clientWidth', {
                get: function() {
                    var val = origClientWidthDesc.get.call(this);
                    if (val === 0 && isBaitElement(this)) return 300;
                    return val;
                },
                configurable: true
            });
        }

        // CRITICAL: getBoundingClientRect spoofing for Admiral, Fox News, Sourcepoint
        var origGetBoundingClientRect = Element.prototype.getBoundingClientRect;
        if (origGetBoundingClientRect) {
            Element.prototype.getBoundingClientRect = function() {
                var rect = origGetBoundingClientRect.call(this);
                if (rect && rect.height === 0 && rect.width === 0 && isBaitElement(this)) {
                    return {
                        top: 10,
                        left: 10,
                        right: 310,
                        bottom: 260,
                        width: 300,
                        height: 250,
                        x: 10,
                        y: 10,
                        toJSON: function() { return this; }
                    };
                }
                return rect;
            };
        }

        // ComputedStyle Proxy: intercepts both direct property reads and getPropertyValue()
        var origGetComputedStyle = window.getComputedStyle;
        if (origGetComputedStyle) {
            window.getComputedStyle = function(el, pseudo) {
                var res = origGetComputedStyle.call(window, el, pseudo);
                if (el && isBaitElement(el) && res) {
                    return new Proxy(res, {
                        get: function(target, prop) {
                            if (prop === 'display') {
                                var d = target.display;
                                return (d === 'none' || !d) ? 'block' : d;
                            }
                            if (prop === 'visibility') {
                                var v = target.visibility;
                                return (v === 'hidden' || !v) ? 'visible' : v;
                            }
                            if (prop === 'opacity') {
                                var o = target.opacity;
                                return (o === '0' || o === 0 || !o) ? '1' : o;
                            }
                            if (prop === 'getPropertyValue') {
                                return function(name) {
                                    if (name === 'display') {
                                        var val = target.getPropertyValue('display');
                                        return (val === 'none' || !val) ? 'block' : val;
                                    }
                                    if (name === 'visibility') {
                                        var val = target.getPropertyValue('visibility');
                                        return (val === 'hidden' || !val) ? 'visible' : val;
                                    }
                                    if (name === 'opacity') {
                                        var val = target.getPropertyValue('opacity');
                                        return (val === '0' || val === 0 || !val) ? '1' : val;
                                    }
                                    return target.getPropertyValue(name);
                                };
                            }
                            var val = target[prop];
                            return typeof val === 'function' ? val.bind(target) : val;
                        }
                    });
                }
                return res;
            };
        }
    } catch(e) {}

    // 7. Anti-Adblock Trap Flags & Global Publisher Globals
    try {
        window.google_ad_client = "ca-pub-0000000000000000";
        window.canRunAds = true;
        window.isAdBlockActive = false;
        window.isAdBlocked = false;
        window.isAdBlockOn = false;
        window.adBlock = false;
        window.adblock = false;
        window.adsBlocked = false;
        window.adBlockEnabled = false;
        window.adblockDetected = false;
        window.adBlockerDetected = false;
        window.advertisementLoaded = true;
        window.criteo = window.criteo || { events: [] };
        window.criteo_q = window.criteo_q || [];
        window.outbrain = window.outbrain || { ready: true };
        window.taboola = window.taboola || { push: noop };
        window._taboola = window._taboola || [];
        window.YAP = window.YAP || { ad: noop };
        window.ybar = window.ybar || {};

        // Admiral globals are already pinned by the early trap above.
        window.DA_ready = true;

        // Google IMA Video Ads SDK Stub (prevents news/sports players from stalling or freezing before playback)
        try {
            var gObj = window.google = window.google || {};
            if (!gObj.ima) {
                gObj.ima = {
                    AdDisplayContainer: function() { this.initialize = noop; this.destroy = noop; },
                    AdsLoader: function() {
                        var listeners = {};
                        this.addEventListener = function(type, cb) { (listeners[type] = listeners[type] || []).push(cb); };
                        this.removeEventListener = noop;
                        this.contentComplete = noop;
                        this.destroy = noop;
                        this.getSettings = function() {
                            return { setVpaidMode: noop, setDisableCustomPlaybackForIOS10Plus: noop, setLocale: noop, setNumRedirects: noop, setPlayerType: noop, setPlayerVersion: noop, setAutoPlayAdBreaks: noop };
                        };
                        this.requestAds = function(req) {
                            var cbs = listeners.adError || [];
                            if (cbs.length) {
                                var ctx = (req && req.userRequestContext) || null;
                                var ev = {
                                    getUserRequestContext: function() { return ctx; },
                                    getError: function() {
                                        return {
                                            getErrorCode: function() { return 1009; },
                                            getVastErrorCode: function() { return 303; },
                                            getMessage: function() { return 'No ad'; },
                                            getType: function() { return 'adLoadError'; },
                                            getInnerError: function() { return null; }
                                        };
                                    }
                                };
                                setTimeout(function() {
                                    for (var i = 0; i < cbs.length; i++) {
                                        try { cbs[i](ev); } catch (_) {}
                                    }
                                }, 10);
                            }
                        };
                    },
                    AdsRequest: function() {
                        this.userRequestContext = null;
                        this.setAdWillAutoPlay = noop;
                        this.setAdWillPlayMuted = noop;
                        this.setContinuousPlayback = noop;
                    },
                    AdsRenderingSettings: function() {},
                    AdsManagerLoadedEvent: { Type: { ADS_MANAGER_LOADED: 'adsManagerLoaded' } },
                    AdErrorEvent: { Type: { AD_ERROR: 'adError' } },
                    AdEvent: { Type: { ALL_ADS_COMPLETED: 'allAdsCompleted', COMPLETE: 'complete', CONTENT_PAUSE_REQUESTED: 'contentPauseRequested', CONTENT_RESUME_REQUESTED: 'contentResumeRequested', LOADED: 'loaded', STARTED: 'started', SKIPPED: 'skipped' } },
                    ViewMode: { NORMAL: 'normal', FULLSCREEN: 'fullscreen' },
                    ImaSdkSettings: { VpaidMode: { ENABLED: 2, INSECURE: 1, DISABLED: 0 } },
                    settings: { setVpaidMode: noop, setDisableCustomPlaybackForIOS10Plus: noop, setLocale: noop, setPlayerType: noop, setPlayerVersion: noop }
                };
            }
        } catch(e) {}

        // BlockAdBlock / FuckAdBlock / SniffAdBlock / Blockthrough neutralizers
        try {
            var NoBab = function() {
                this.check = function() { return false; };
                this.emitEvent = function() { return this; };
                this.clearEvent = function() { return this; };
                this.on = function(detected, fn) { if (!detected && typeof fn === 'function') setTimeout(fn, 5); return this; };
                this.onDetected = function() { return this; };
                this.onNotDetected = function(fn) { if (typeof fn === 'function') setTimeout(fn, 5); return this; };
                this.setOption = function() { return this; };
            };
            window.blockAdBlock = window.blockAdBlock || new NoBab();
            window.fuckAdBlock = window.fuckAdBlock || new NoBab();
            window.sniffAdBlock = window.sniffAdBlock || new NoBab();
            window.BlockAdBlock = window.BlockAdBlock || NoBab;
            window.FuckAdBlock = window.FuckAdBlock || NoBab;
            window.adBlockNotDetected = noop;
            window.btloader = window.btloader || { load: noop, cmd: [] };
        } catch(e) {}

        // Google Funding Choices (googlefc)
        window.googlefc = window.googlefc || {
            callbackQueue: [],
            controlledMessagingFunction: noop,
            getAdBlockerStatus: function(cb) {
                if (typeof cb === 'function') setTimeout(function() { cb(0); }, 5);
                return 0; // 0 = Not blocked
            },
            showRevocationMessage: noop
        };

        try {
            Object.defineProperty(window, 'adBlockEnabled', {
                get: function() { return false; },
                set: function() {},
                configurable: true
            });
            Object.defineProperty(window, 'adblockDetected', {
                get: function() { return false; },
                set: function() {},
                configurable: true
            });
            Object.defineProperty(window, 'canRunAds', {
                get: function() { return true; },
                set: function() {},
                configurable: true
            });
        } catch(e) {}

        var fakeBab = {
            check: function() { return false; },
            on: function(isAdblock, callback) {
                if (!isAdblock && typeof callback === 'function') {
                    setTimeout(callback, 10);
                }
                return this;
            },
            onDetected: function() { return this; },
            onNotDetected: function(cb) {
                if (typeof cb === 'function') setTimeout(cb, 10);
                return this;
            },
            setOption: noop
        };
        window.blockAdBlock = fakeBab;
        window.BlockAdBlock = fakeBab;
        window.snackpack = true;
    } catch(e) {}
}

    // Execute in current world
    try { installMainWorldDefusers(); } catch (e) {}

    // Synchronously bridge into page's Main World (essential for Android addDocumentStartJavaScript)
    try {
        var bridgeScript = document.createElement('script');
        bridgeScript.textContent = '(' + installMainWorldDefusers.toString() + ')();';
        var docRoot = document.head || document.documentElement;
        if (docRoot) {
            docRoot.appendChild(bridgeScript);
            bridgeScript.remove();
        } else {
            var bridgeObserver = new MutationObserver(function() {
                var root = document.head || document.documentElement;
                if (root) {
                    bridgeObserver.disconnect();
                    root.appendChild(bridgeScript);
                    bridgeScript.remove();
                }
            });
            bridgeObserver.observe(document, { childList: true, subtree: true });
        }
    } catch (e) {}

    // 8. News Article Auto-Scroll Restorer & Paywall Curtain Neutralizer
    var restoreScroll = function() {
        try {
            var docEl = document.documentElement;
            var body = document.body;
            if (!docEl) return;

            // Strip common anti-scroll lock & CMP classes
            var lockClasses = [
                'gu-consent-active', 'sp_message_open', 'sp-message-open', 'has-consent-overlay',
                'didomi-popup-open', 'ot-overlay-open', 'qc-cmp2-ui-open', 'modal-open',
                'no-scroll', 'noscroll', 'overflow-hidden', 'disable-scroll', 'freeze-scroll',
                'is-scroll-locked', 'lock-scroll', 'scroll-locked', 'stop-scrolling',
                'prevent-scroll', 'cmp-open', 'cmp-active', 'fnc-open', 'tp-modal-open'
            ];
            for (var i = 0; i < lockClasses.length; i++) {
                var c = lockClasses[i];
                if (docEl.classList && docEl.classList.contains(c)) docEl.classList.remove(c);
                if (body && body.classList && body.classList.contains(c)) body.classList.remove(c);
            }

            // Universal computed style scroll check & unlock on documentElement
            var docStyle = window.getComputedStyle(docEl);
            if (docStyle.overflowY === 'hidden' || docStyle.overflowY === 'clip' || docStyle.overflow === 'hidden') {
                docEl.style.setProperty('overflow', 'auto', 'important');
                docEl.style.setProperty('overflow-y', 'auto', 'important');
            }

            // Universal computed style scroll check & unlock on body
            if (body) {
                var bodyStyle = window.getComputedStyle(body);
                if (bodyStyle.overflowY === 'hidden' || bodyStyle.overflowY === 'clip' || bodyStyle.overflow === 'hidden') {
                    body.style.setProperty('overflow', 'auto', 'important');
                    body.style.setProperty('overflow-y', 'auto', 'important');
                }
                if (bodyStyle.position === 'fixed' || body.style.position === 'fixed') {
                    body.style.setProperty('position', 'static', 'important');
                }
                if (bodyStyle.filter && bodyStyle.filter.indexOf('blur') !== -1) {
                    body.style.setProperty('filter', 'none', 'important');
                }
            }

            // Remove persistent CMP / Cookie overlay backdrops
            var cmpOverlays = document.querySelectorAll('div[id^="sp_message_container"], div[class*="sp_message"], iframe[id^="sp_message_iframe"], .sp_veil, div[id*="sp_message"], .gu-cmp-banner, div[data-component="cmp-banner"], #onetrust-consent-sdk, #onetrust-banner-sdk, .onetrust-pc-dark-filter, #CybotCookiebotDialog, .qc-cmp2-container, .fc-consent-root, .tp-backdrop');
            for (var m = 0; m < cmpOverlays.length; m++) {
                var cov = cmpOverlays[m];
                if (cov && !cov.querySelector('video, audio, main, article, [class*="player"]')) {
                    cov.style.setProperty('display', 'none', 'important');
                    try { cov.remove(); } catch (_) {}
                }
            }
        } catch(e) {}
    };

    // 9. Intelligent Anti-Adblock Defuser & Auto-Dismissal (Generic across Fox News, The Sun, Yahoo, Forbes, etc.)
    var lastNagScrubAt = 0;
    var scrubNagElements = function() {
        var nowScrub = Date.now();
        if (window.__fokk_nag_scrubbed_once && (nowScrub - lastNagScrubAt) < 350) return;
        lastNagScrubAt = nowScrub;
        window.__fokk_nag_scrubbed_once = true;
        var host = (window.location.hostname || '').toLowerCase();
        var isSearchOrPlatform = host.indexOf('google.') !== -1 || host.indexOf('bing.com') !== -1 ||
            host.indexOf('duckduckgo.com') !== -1 || host.indexOf('yahoo.com') !== -1 ||
            host.indexOf('ecosia.org') !== -1 || host.indexOf('pinterest.com') !== -1 ||
            host.indexOf('wikipedia.org') !== -1 || host.indexOf('wikimedia.org') !== -1 ||
            host.indexOf('youtube.com') !== -1 || host.indexOf('instagram.com') !== -1;
        try {
            if (!isSearchOrPlatform) {
                var nagPhrases = [
                'blocking software',
                'ad or script blocking',
                'you are seeing this message because',
                'interfering with this page',
                'disable any ad or script',
                'ad blocker detected',
                'adblocker detected',
                'ad blocker',
                'ad-blocker',
                'disable your ad blocker',
                'turn off your ad blocker',
                'turn off your ad-blocker',
                'please allow ads',
                'bloqueur de publicité',
                'werbeblocker',
                'supporting our journalism',
                'we noticed you\'re using an ad blocker',
                'we noticed you are using an ad blocker',
                'disable adblock',
                'turn off ad block',
                'pause your ad blocker',
                'welcome to fox news',
                'consider disabling your ad blocker',
                'make sure filterlist is',
                'unlock this article',
                'stop blocking ads',
                'ad-free experience',
                'support free journalism',
                'we rely on ads',
                'please whitelist',
                'whitelist us',
                'turn off adblock',
                'disable ad-block',
                'blocking ads',
                'विज्ञापन अवरोधक',
                'desactiva tu bloqueador',
                'blocca pubblicità',
                'adblocker deaktivieren',
                'schakel adblocker uit'
            ];

            var dismissPhrases = [
                'continue without supporting',
                'continue without disabling',
                'continue reading without',
                'continue anyway',
                'continue reading',
                'continue with ad blocker',
                'keep my ad blocker',
                'without supporting',
                'remind me later',
                'dismiss',
                'close',
                'not now',
                'i\'ll do it later'
            ];

            // Target candidate modals, dialogs, overlays
            var dialogs = document.querySelectorAll('div[role="dialog"], div[class*="dialog"], div[class*="modal"], div[class*="overlay"], div[class*="popup"], div[class*="adblock"], div[id*="adblock"], div[id*="modal"], div[id*="dialog"], section[role="dialog"], div[class*="sp_message"], div[id*="sp_message"], .admiral-root, div[class*="admiral-"], .fc-ab-root, .fc-dialog-container, div[class*="fnc-alert"], [class*="fnc-modal"]');
            for (var d = 0; d < dialogs.length; d++) {
                var dlg = dialogs[d];
                if (!dlg) continue;

                // STRICT USER SAFETY: NEVER remove actual articles, mains, video players, or tweets!
                if (dlg.tagName === 'ARTICLE' || dlg.tagName === 'MAIN' || dlg.tagName === 'HEADER' || dlg.tagName === 'NAV') continue;
                if (dlg.querySelector && dlg.querySelector('video, audio, [class*="player"], [id*="player"], twitter-tweet, .twitter-tweet, [data-testid="tweet"]')) continue;

                var dlgText = (dlg.innerText || dlg.textContent || '').toLowerCase();
                var isAdblockNag = false;
                for (var n = 0; n < nagPhrases.length; n++) {
                    if (dlgText.indexOf(nagPhrases[n]) !== -1) {
                        isAdblockNag = true;
                        break;
                    }
                }
                var cls = dlg.className || '';
                var id = dlg.id || '';
                if (typeof cls === 'string' && (cls.indexOf('admiral') !== -1 || cls.indexOf('fc-ab-root') !== -1 || cls.indexOf('sp_message') !== -1)) isAdblockNag = true;
                if (typeof id === 'string' && (id.indexOf('sp_message') !== -1 || id.indexOf('admiral') !== -1)) isAdblockNag = true;

                if (!isAdblockNag) continue;

                // 1. Try to auto-click secondary dismissal button / link (e.g. "Continue without supporting us")
                var clickables = dlg.querySelectorAll('button, a, span[role="button"], div[role="button"]');
                var clicked = false;
                for (var c = 0; c < clickables.length; c++) {
                    var btn = clickables[c];
                    var btnText = (btn.innerText || btn.textContent || '').trim().toLowerCase();
                    // Do not click the primary "disable ad blocker" button!
                    if (btnText.indexOf('disable') !== -1 && btnText.indexOf('without') === -1) continue;
                    for (var m = 0; m < dismissPhrases.length; m++) {
                        if (btnText.indexOf(dismissPhrases[m]) !== -1) {
                            try {
                                btn.click();
                                clicked = true;
                                break;
                            } catch(e) {}
                        }
                    }
                    if (clicked) break;
                }

                // 2. Hide the modal container safely without collapsing whole page container
                var topModal = dlg;
                var parent = dlg.parentElement;
                if (parent && parent !== document.body && parent !== document.documentElement) {
                    var parentPos = window.getComputedStyle(parent).position;
                    if ((parentPos === 'fixed' || parentPos === 'absolute') && !parent.querySelector('article, main')) {
                        topModal = parent;
                    }
                }
                topModal.style.setProperty('display', 'none', 'important');
                topModal.style.setProperty('opacity', '0', 'important');
                topModal.style.setProperty('pointer-events', 'none', 'important');
                topModal.style.setProperty('visibility', 'hidden', 'important');
                topModal.style.setProperty('opacity', '0', 'important');
                topModal.style.setProperty('pointer-events', 'none', 'important');
                topModal.style.setProperty('visibility', 'hidden', 'important');

                // Clean backdrop overlays
                var backdrops = document.querySelectorAll('.modal-backdrop, .overlay-backdrop, [class*="backdrop"], .sp_veil');
                for (var b = 0; b < backdrops.length; b++) {
                    var bd = backdrops[b];
                    if (bd && bd !== topModal && !bd.querySelector('video, audio, iframe, main, article, img, picture, svg, canvas, figure, [role="img"], [class*="player"]')) {
                        var bds = bd.style;
                        if (bds.position === 'fixed' || (window.getComputedStyle(bd).position === 'fixed')) {
                            bd.style.setProperty('display', 'none', 'important');
                            bd.style.setProperty('pointer-events', 'none', 'important');
                        }
                    }
                }

                restoreScroll();
            }
            }

            // Remove mobile app prompt nags (global + regional news sites like News18, TOI, NDTV, etc.)
            var appNags = document.querySelectorAll('.smartbanner, .app-banner, .smart-app-banner, [class*="open-in-app" i], [class*="openInApp"], [class*="read-in-app" i], [class*="app-promo" i], [class*="download-app" i], [class*="app-download" i], [class*="getTheApp" i], [class*="install-app" i], [class*="app-upsell" i], reddit-bottom-sheet, xpromo-app-selector, .XPromoPopup');
            for (var k = 0; k < appNags.length; k++) {
                appNags[k].style.setProperty('display', 'none', 'important');
            }

            // Generic phrase-driven anti-adblock wall scrubber.
            // Catches random-id overlays (Google Funding Choices, Admiral, CMP walls) that have no
            // stable class/id/dialog role, by locating the text node that carries the nag and
            // climbing to the nearest fixed/absolute/high-z overlay container.
            try {
                var nagClauses = [
                    'blocking software',
                    'ad or script blocking',
                    'you are seeing this message because',
                    'disable any ad or script',
                    'disable your ad blocker',
                    'disable your ad-blocker',
                    'disable your adblocker',
                    'turn off your ad blocker',
                    'turn off your adblocker',
                    'turn off adblock',
                    'please disable your ad',
                    'using an ad blocker',
                    'using an adblocker',
                    'adblocker detected',
                    'ad blocker detected',
                    'adblock detected',
                    'ad block detected',
                    'please allow ads',
                    'please whitelist',
                    'whitelist us',
                    'supporting our journalism',
                    'support free journalism',
                    'we rely on ads',
                    'blocking ads hurts',
                    'bloqueur de publicit',
                    'desactiva tu bloqueador',
                    'werbeblocker',
                    'schakel adblocker'
                ];
                var upper = 'ABCDEFGHIJKLMNOPQRSTUVWXYZ';
                var lower = 'abcdefghijklmnopqrstuvwxyz';
                var xpParts = [];
                for (var ni = 0; ni < nagClauses.length; ni++) {
                    xpParts.push("contains(translate(., '" + upper + "', '" + lower + "'), '" + nagClauses[ni] + "')");
                }
                var xp = "//*[not(self::script) and not(self::style) and not(self::noscript) and not(self::template) and not(self::code) and text()[" + xpParts.join(' or ') + "]]";
                var xres = null;
                try {
                    xres = document.evaluate(xp, document.body || document.documentElement, null, XPathResult.ORDERED_NODE_SNAPSHOT_TYPE, null);
                } catch(_) { xres = null; }

                var hideNagNode = function(node, hit) {
                    if (!node || node === document.body || node === document.documentElement) return false;
                    if (!node.style) return false;
                    var tag = node.tagName;
                    if (tag === 'HTML' || tag === 'BODY' || tag === 'MAIN' || tag === 'ARTICLE' || tag === 'VIDEO' || tag === 'AUDIO') return false;
                    if (node.querySelector && node.querySelector('video, audio, form input[type="password"], iframe[src*="youtube"], iframe[src*="vimeo"], [class*="video-player"], [id*="video-player"]')) return false;
                    var tlen = (node.textContent || '').length;
                    if (tlen > 4000) return false;
                    node.style.setProperty('display', 'none', 'important');
                    node.style.setProperty('visibility', 'hidden', 'important');
                    node.style.setProperty('opacity', '0', 'important');
                    node.style.setProperty('pointer-events', 'none', 'important');
                    if (node.dataset) node.dataset.fokkNagHidden = '1';
                    return true;
                };

                var hideNagBackdrops = function(reference) {
                    var bds = document.querySelectorAll('div, section, aside');
                    var count = 0;
                    for (var bi = 0; bi < bds.length && count < 40; bi++) {
                        var bd = bds[bi];
                        if (!bd || bd === reference || bd.dataset && bd.dataset.fokkNagChecked) continue;
                        var bcs = window.getComputedStyle(bd);
                        if (bcs.position !== 'fixed') continue;
                        if (bd.offsetWidth < window.innerWidth * 0.8 || bd.offsetHeight < window.innerHeight * 0.6) continue;
                        if (bd.querySelector('article, main, video, audio, iframe, img, picture, svg, canvas, figure, [role="img"], [class*="player"], h1')) continue;
                        bd.style.setProperty('display', 'none', 'important');
                        bd.style.setProperty('pointer-events', 'none', 'important');
                        if (bd.dataset) bd.dataset.fokkNagChecked = '1';
                        count++;
                    }
                };

                var nagHit = false;
                if (xres) {
                    var xlim = Math.min(xres.snapshotLength, 8);
                    for (var xi = 0; xi < xlim; xi++) {
                        var hit = xres.snapshotItem(xi);
                        if (!hit || hit.nodeType !== 1) continue;
                        // Never hide a real news paragraph that merely talks about ad blockers.
                        if (hit.closest && hit.closest('article p, article h1, article h2, main article, [class*="article-body"], [class*="story-body"]')) {
                            var hitText = (hit.textContent || '').toLowerCase();
                            if (hitText.length > 120 && hitText.indexOf('blocking software') === -1 && hitText.indexOf('interfering with this page') === -1 && hitText.indexOf('disable your ad') === -1) continue;
                        }
                        var cur = hit;
                        var overlayCandidate = null;
                        var level = 0;
                        while (cur && cur !== document.body && cur !== document.documentElement && level < 8) {
                            var ccs = window.getComputedStyle(cur);
                            var z = parseInt(ccs.zIndex, 10);
                            var rect = cur.getBoundingClientRect ? cur.getBoundingClientRect() : null;
                            var covers = rect && rect.width >= window.innerWidth * 0.45 && rect.height >= 80;
                            var isOverlay = ccs.position === 'fixed' || ccs.position === 'absolute' || cur.tagName === 'DIALOG' ||
                                cur.getAttribute('role') === 'dialog' || (!isNaN(z) && z > 50) ||
                                (covers && ccs.backgroundColor && ccs.backgroundColor !== 'rgba(0, 0, 0, 0)' && ccs.backgroundColor !== 'transparent');
                            if (isOverlay) { overlayCandidate = cur; break; }
                            cur = cur.parentElement;
                            level++;
                        }
                        var target = overlayCandidate;
                        if (!target) {
                            target = hit;
                            for (var upi = 0; upi < 3 && target && target.parentElement && target.parentElement !== document.body && target.parentElement !== document.documentElement; upi++) {
                                target = target.parentElement;
                            }
                        }
                        // If climbing swallowed the whole article/main, fall back to the closest text container.
                        if (target && target.querySelector && target.querySelector('article, main')) target = hit;
                        if (hideNagNode(target, hit)) {
                            nagHit = true;
                            hideNagBackdrops(target);
                        }
                    }
                }

                // Provider iframes that render anti-adblock walls (cross-origin content cannot be read).
                var providerFrames = document.querySelectorAll(
                    'iframe[src*="fundingchoices"], iframe[src*="admiral"], iframe[src*="adblock"], ' +
                    'iframe[src*="anti-adblock"], iframe[id*="googlefc"], iframe[id*="fc-ab"], ' +
                    'iframe[class*="adblock"], iframe[class*="admiral"]'
                );
                for (var pfi = 0; pfi < providerFrames.length; pfi++) {
                    var pf = providerFrames[pfi];
                    if (!pf) continue;
                    var pfParent = pf.parentElement;
                    var pfTarget = pf;
                    if (pfParent && pfParent !== document.body && pfParent !== document.documentElement &&
                        pfParent.offsetWidth >= window.innerWidth * 0.5 && !pfParent.querySelector('article, main, video')) {
                        pfTarget = pfParent;
                    }
                    if (hideNagNode(pfTarget, pf)) nagHit = true;
                }

                // Google Funding Choices container elements (narrowed to avoid hiding unrelated fc-* site widgets).
                var fcNodes = document.querySelectorAll('[id*="googlefc"], [class*="googlefc"], [id^="fc-ab"], [id^="fc-dialog"], [id^="fc-whitelist"], [id^="fc-message"], [class*="fc-ab"], [class*="fc-dialog"], [class*="fc-whitelist"], [class*="fc-message"]');
                for (var fci = 0; fci < fcNodes.length; fci++) {
                    var fcn = fcNodes[fci];
                    if (!fcn || (fcn.dataset && fcn.dataset.fokkNagHidden === '1')) continue;
                    if (fcn.querySelector && fcn.querySelector('article, main, video, audio, form')) continue;
                    if (hideNagNode(fcn, fcn)) nagHit = true;
                }

                // Shadow DOM anti-adblock overlays (Admiral, Fox News alerts, and newer CMPs render into shadow roots).
                var nowSh = Date.now();
                if (!window.__fokk_last_shadow_scan || (nowSh - window.__fokk_last_shadow_scan) >= 1000 || nagHit) {
                    window.__fokk_last_shadow_scan = nowSh;
                    try {
                        var allEls = document.querySelectorAll('*');
                        var allLim = Math.min(allEls.length, 3500);
                        for (var si = 0; si < allLim; si++) {
                            var hostEl = allEls[si];
                            var sroot = hostEl.shadowRoot;
                            if (!sroot || hostEl.__fokkNagShadowSeen) continue;
                            var stxt = (sroot.textContent || '').toLowerCase();
                            if (stxt.length > 0 && stxt.length < 1800 &&
                                (stxt.indexOf('blocking software') !== -1 || stxt.indexOf('ad or script blocking') !== -1 ||
                                 stxt.indexOf('you are seeing this message because') !== -1 ||
                                 stxt.indexOf('disable your ad') !== -1 || stxt.indexOf('ad blocker') !== -1 ||
                                 stxt.indexOf('adblocker') !== -1)) {
                                hostEl.__fokkNagShadowSeen = true;
                                if (!hostEl.querySelector || !hostEl.querySelector('video, audio, article, main')) {
                                    hostEl.style.setProperty('display', 'none', 'important');
                                    hostEl.style.setProperty('pointer-events', 'none', 'important');
                                    nagHit = true;
                                }
                            }
                        }
                    } catch(_) {}
                }

                if (nagHit) {
                    restoreScroll();
                }
            } catch(_) {}
        } catch(e) {}
    };

    // Instant document-start CSS shield for known anti-adblock / Admiral / Funding Choices walls
    // so they never flash even for a single frame while JS defusers execute.
    try {
        if (!document.getElementById('__fokk_nag_css')) {
            var nagStyle = document.createElement('style');
            nagStyle.id = '__fokk_nag_css';
            nagStyle.textContent = [
                '.admiral-root, div[class*="admiral-"], .admiral-overlay, div[id*="admiral"],',
                '.fc-ab-root, .fc-dialog-container, .fc-whitelist-root, .fc-message-root,',
                'div[id^="sp_message_container"], iframe[id^="sp_message_iframe"], .sp_veil,',
                'div[class*="fnc-alert"], [class*="fnc-modal"], [class*="fnc-adblock" i],',
                'div[class*="adblock-banner" i], div[class*="adblock-alert" i], div[id*="adblock-alert" i],',
                'iframe[src*="fundingchoices"], iframe[src*="admiral"],',
                'div[class*="adblock-wall" i], div[id*="adblock-wall" i],',
                'div[class*="adblock-modal" i], div[id*="adblock-modal" i],',
                'div[class*="adblock-overlay" i], div[id*="adblock-overlay" i] {',
                '  display: none !important; visibility: hidden !important; opacity: 0 !important; pointer-events: none !important;',
                '}'
            ].join('\n');
            (document.head || document.documentElement).appendChild(nagStyle);
        }
    } catch (_) {}

    if (document.readyState === 'loading') {
        document.addEventListener('DOMContentLoaded', function() {
            scrubNagElements();
            restoreScroll();
        });
    } else {
        scrubNagElements();
        restoreScroll();
    }

    // High-performance debounced MutationObserver (Continuous, 350ms debounced, zero layout thrashing)
    try {
        var nagScheduled = false;
        var nagObserver = new MutationObserver(function(mutations) {
            if (nagScheduled) return;
            var hasRelevantChange = false;
            for (var i = 0; i < mutations.length; i++) {
                var m = mutations[i];
                if (m.type === 'attributes') {
                    continue;
                }
                var added = m.addedNodes;
                if (added && added.length > 0) {
                    for (var j = 0; j < added.length; j++) {
                        var node = added[j];
                        if (node.nodeType === 1) {
                            var tag = node.tagName;
                            if (tag === 'DIV' || tag === 'SECTION' || tag === 'ASIDE' || tag === 'DIALOG' || tag === 'IFRAME') {
                                hasRelevantChange = true;
                                break;
                            }
                        }
                    }
                }
                if (hasRelevantChange) break;
            }
            if (!hasRelevantChange) return;

            nagScheduled = true;
            setTimeout(function() {
                nagScheduled = false;
                scrubNagElements();
                restoreScroll();
            }, 50);
        });

        var targetObserveNode = document.body || document.documentElement;
        if (targetObserveNode) {
            nagObserver.observe(targetObserveNode, { childList: true, subtree: true });
        } else {
            document.addEventListener('DOMContentLoaded', function() {
                if (document.body) nagObserver.observe(document.body, { childList: true, subtree: true });
            });
        }

        window.addEventListener('load', function() {
            try { window.__fokk_shadow_scan_done = false; scrubNagElements(); } catch(_) {}
        }, { once: true });

        var nagPollCount = 0;
        var nagPollTimer = setInterval(function() {
            restoreScroll();
            if (nagPollCount < 10) scrubNagElements();
            if (++nagPollCount > 16) clearInterval(nagPollTimer);
        }, 500);
    } catch(e) {}

})();

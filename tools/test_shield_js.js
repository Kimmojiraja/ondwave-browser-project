// Offline checks for shield assets. Runs in CI without Android tooling.
// Verifies JS syntax, the main-world defuser stubs, and that key rules exist.
const fs = require('fs');
const path = require('path');
const vm = require('vm');

const root = path.resolve(__dirname, '..');
const read = (p) => fs.readFileSync(path.join(root, p), 'utf8');
let failures = 0;
function check(name, fn) {
  try {
    fn();
    console.log(`ok - ${name}`);
  } catch (err) {
    failures++;
    console.error(`FAIL - ${name}: ${err.message}`);
  }
}

check('adblock_defusers.js parses', () => {
  new Function(read('app/src/main/assets/adblock_defusers.js'));
});

check('fokk_core_runtime.js parses and owns core UI/scroll hooks', () => {
  const core = read('app/src/main/assets/fokk_core_runtime.js');
  new Function(core);
  for (const token of ['__fokk_core_runtime_loaded', 'setInnerScrollActive', 'markScrollActivity', '__fokk_enter_pip_view', 'installEdgeToEdgeAndDockGuard', '__fokk_yt_glass_ui']) {
    if (!core.includes(token)) throw new Error(`fokk_core_runtime.js missing ${token}`);
  }
});

check('inject_adshield.js parses', () => {
  new Function(read('app/src/main/assets/inject_adshield.js'));
});

check('installMainWorldDefusers installs inert stubs', () => {
  const src = read('app/src/main/assets/adblock_defusers.js');
  const start = src.indexOf('function installMainWorldDefusers');
  if (start < 0) throw new Error('installMainWorldDefusers not found');
  // Find the matching closing brace of the function body.
  let depth = 0, end = -1, started = false;
  for (let i = src.indexOf('{', start); i < src.length; i++) {
    if (src[i] === '{') { depth++; started = true; }
    else if (src[i] === '}') { depth--; if (started && depth === 0) { end = i + 1; break; } }
  }
  if (end < 0) throw new Error('could not find end of installMainWorldDefusers');

  const makeWindow = () => {
    const doc = {
      addEventListener() {},
      createElement() { return { style: {}, setAttribute() {}, appendChild() {} }; },
      documentElement: { appendChild() {} },
      createTreeWalker() { return { nextNode: () => null }; },
      querySelectorAll() { return []; },
      querySelector() { return null; },
      body: { appendChild() {} },
      head: { appendChild() {} }
    };
    return {
      document: doc,
      navigator: { userAgent: 'test' },
      location: { hostname: 'example.com', href: 'https://example.com/' },
      addEventListener() {}, removeEventListener() {},
      setTimeout: () => 0, clearTimeout() {}, setInterval: () => 0, clearInterval() {},
      requestAnimationFrame: () => 0,
      MutationObserver: function () { this.observe = () => {}; this.disconnect = () => {}; },
      performance: { now: () => Date.now() },
      top: null,
      self: null,
      console
    };
  };
  const win = makeWindow();
  win.window = win;
  win.self = win;
  win.top = win;
  const ctx = vm.createContext(win);
  vm.runInContext(`(${src.slice(start, end)})();`, ctx);

  const names = ['adsbygoogle', 'googletag', 'pbjs', 'admiral', 'Admiral', 'blockAdBlock', 'googlefc'];
  for (const n of names) {
    if (win[n] === undefined || win[n] === null) throw new Error(`window.${n} stub missing`);
  }
  for (const n of ['admiral', 'Admiral']) {
    if (typeof win[n] !== 'function') throw new Error(`window.${n} should be callable`);
  }
  if (win.admiral.loaded !== false) throw new Error('admiral.loaded should be false');
  if (win.blockAdBlock.check() !== false) throw new Error('blockAdBlock.check() should return false');
  if (win.adBlockEnabled !== false) throw new Error('adBlockEnabled should be false');
  if (win.canRunAds !== true) throw new Error('canRunAds should be true');
  if (typeof win.googletag.cmd?.push !== 'function') throw new Error('googletag.cmd.push missing');

  // Google Funding Choices callback queue must execute callbacks.
  let called = false;
  if (win.googlefc && win.googlefc.callbackQueue && typeof win.googlefc.callbackQueue.push === 'function') {
    win.googlefc.callbackQueue.push(() => { called = true; });
    if (!called) throw new Error('googlefc.callbackQueue.push did not run callback');
  }
  if (typeof win.googlefc?.getAdBlockerStatus !== 'function') throw new Error('googlefc.getAdBlockerStatus missing');
  if (win.googlefc.getAdBlockerStatus() !== 0) throw new Error('googlefc.getAdBlockerStatus should return 0');
});

check('curated rules include EasyList, EasyPrivacy, Brave and Admiral coverage', () => {
  const rules = read('app/src/main/assets/adblock_rules_curated.txt');
  if (rules.length < 3_000_000) throw new Error('curated rules look truncated');
  if (!rules.includes('foxnews.com##:xpath(')) throw new Error('Fox News cosmetic rule missing');
  if (!/^\|\|doubleclick\.net\^/m.test(rules)) throw new Error('doubleclick network rule missing');
  if (!/admiral/i.test(rules)) throw new Error('Admiral handling missing');
});

check('filter prelude asset exists for auto-updates', () => {
  const prelude = read('app/src/main/assets/adblock_rules_prelude.txt');
  if (!prelude.includes('@@||paypal.com^$important')) throw new Error('payment exception missing from prelude');
  if (prelude.length < 1000) throw new Error('prelude looks empty');
});

check('Kotlin references for auto-update, core runtime separation, DoH & adult fixes exist', () => {
  const app = read('app/src/main/java/com/adshield/app/AdShieldApp.kt');
  if (!app.includes('FilterListUpdater') || !app.includes('isUpdateDue') || !app.includes('braveEngine.reloadFromDisk()')) {
    throw new Error('auto-update is not wired in AdShieldApp');
  }
  if (!app.includes('PROVIDER_ADGUARD')) {
    throw new Error('AdShieldApp should default DoH provider to PROVIDER_ADGUARD');
  }
  const doh = read('app/src/main/java/com/adshield/app/model/DnsOverHttpsEngine.kt');
  if (!doh.includes('https://dns.adguard-dns.com/resolve')) {
    throw new Error('DnsOverHttpsEngine ADGUARD endpoint must use /resolve for JSON DoH');
  }
  const braveEngine = read('app/src/main/java/com/adshield/app/model/BraveAdblockEngine.kt');
  if (!braveEngine.includes('val loaded = instance.loadResources(') || !braveEngine.includes('adblock_rules_prelude.txt')) {
    throw new Error('BraveAdblockEngine should check loadResources and always load prelude rules');
  }
  const updater = read('app/src/main/java/com/adshield/app/model/FilterListUpdater.kt');
  for (const list of ['brave-elc-resources.txt', 'brave-cookie-specific.txt', 'brave-firstparty-cname.txt', 'filters.adtidy.org/extension/ublock/filters/11.txt']) {
    if (!updater.includes(list)) throw new Error(`FilterListUpdater missing ${list}`);
  }
  const prelude = read('app/src/main/assets/adblock_rules_prelude.txt');
  for (const ruleToken of ['.thumb-list-mobile-item--widget', 'xhamster42.*', 'video.flirtify.com', 'set-cookie, popSeen, true']) {
    if (!prelude.includes(ruleToken)) throw new Error(`adblock_rules_prelude.txt missing ${ruleToken}`);
  }
  const activity = read('app/src/main/java/com/adshield/app/ui/MediaHubActivity.kt');
  for (const token of ['PREF_BLOCK_THIRD_PARTY_COOKIES', 'shouldAllowThirdPartyCookies', 'FilterListUpdater.updateNow', 'MIXED_CONTENT_COMPATIBILITY_MODE', 'fokk_core_runtime.js', 'coreRuntimeScript', 'markScrollActivity', '__fokk_docstart_cosmetic_origin', 'isAdultMainHost', 'isFromScriptPopupTab']) {
    if (!activity.includes(token)) throw new Error(`MediaHubActivity missing ${token}`);
  }
  const swipe = read('app/src/main/java/com/adshield/app/ui/FokkSwipeRefreshLayout.kt');
  if (!swipe.includes('116f *') || !swipe.includes('coolingDownNow')) {
    throw new Error('FokkSwipeRefreshLayout missing deliberate pull threshold or ACTION_MOVE scroll check');
  }
  const layout = read('app/src/main/res/layout/sheet_shield_settings.xml');
  for (const id of ['switchThirdPartyCookies', 'switchFilterAutoUpdate', 'rowFilterListUpdate', 'textFilterUpdateStatus']) {
    if (!layout.includes(`@+id/${id}`)) throw new Error(`layout missing ${id}`);
  }
});

check('fokk_core_runtime.js executes nested scroll guard on YouTube panels cleanly', () => {
  const coreSrc = read('app/src/main/assets/fokk_core_runtime.js');
  const bridgeCalls = { active: [], beats: 0 };
  const docListeners = {};
  const winListeners = {};
  const playlistEl = {
    nodeType: 1,
    tagName: 'YTM-PLAYLIST-PANEL-RENDERER',
    id: 'playlist',
    className: 'watch-playlist-panel',
    scrollTop: 0,
    scrollHeight: 600,
    clientHeight: 300,
    scrollWidth: 360,
    isConnected: true,
    attributes: {},
    hasAttribute: () => false,
    getAttribute: () => null,
    closest: () => null,
    getBoundingClientRect: () => ({ top: 260, bottom: 560, height: 300, width: 360 }),
    getRootNode: () => null
  };
  const fakeStyle = { position: 'static', display: 'block', visibility: 'visible', opacity: '1', overflowY: 'auto', overflowX: 'visible' };
  const docEl = {
    nodeType: 1, tagName: 'HTML', style: { setProperty() {}, removeProperty() {}, getPropertyValue: () => '0' },
    classList: { add() {}, remove() {}, toggle() {}, contains: () => false },
    scrollTop: 0, appendChild() {}
  };
  const doc = {
    readyState: 'complete',
    documentElement: docEl,
    body: { nodeType: 1, tagName: 'BODY', style: {}, scrollTop: 0, appendChild() {}, children: [] },
    head: { appendChild() {} },
    cookie: '',
    addEventListener(type, fn) { (docListeners[type] = docListeners[type] || []).push(fn); },
    getElementById: () => null,
    createElement: () => ({ style: {}, setAttribute() {}, appendChild() {}, id: '' }),
    createElementNS: () => ({ style: {}, setAttribute() {}, appendChild() {} }),
    querySelectorAll(sel) {
      if (sel.includes('ytm-playlist-panel-renderer') && sel.includes('ytm-engagement-panel')) return [playlistEl];
      return [];
    },
    querySelector: () => null
  };
  const win = {
    document: doc,
    location: { hostname: 'm.youtube.com', href: 'https://m.youtube.com/watch?v=abc12345678', pathname: '/watch', search: '?v=abc12345678' },
    navigator: { userAgent: 'Mozilla/5.0', mediaSession: {} },
    innerWidth: 360,
    innerHeight: 800,
    scrollY: 0,
    getComputedStyle: () => fakeStyle,
    addEventListener(type, fn) { (winListeners[type] = winListeners[type] || []).push(fn); },
    removeEventListener() {},
    setTimeout: () => 0,
    clearTimeout() {},
    setInterval: () => 0,
    clearInterval() {},
    requestAnimationFrame: () => 0,
    dispatchEvent() {},
    FokkShieldBridge: {
      setInnerScrollActive(val) { bridgeCalls.active.push(val); },
      markScrollActivity() { bridgeCalls.beats++; },
      onPageScrollGesture() {},
      preWarmUrl() {}
    },
    history: { pushState() {}, replaceState() {} },
    Document: { prototype: {} },
    HTMLMediaElement: { prototype: { play() {} } },
    HTMLVideoElement: { prototype: {} },
    Event: function (t) { this.type = t; },
    console
  };
  win.window = win;
  win.self = win;
  win.top = win;
  const ctx = vm.createContext(win);
  vm.runInContext(coreSrc, ctx);
  if (win.__fokk_core_runtime_loaded !== true) throw new Error('core runtime flag not set');
  const touchStarts = docListeners.touchstart || [];
  const scrolls = docListeners.scroll || [];
  if (touchStarts.length === 0 || scrolls.length === 0) throw new Error('nested scroll listeners not registered');
  touchStarts.forEach((fn) => fn({ touches: [{ clientX: 100, clientY: 320 }], target: playlistEl, composedPath: () => [playlistEl, doc.body, docEl] }));
  scrolls.forEach((fn) => fn({ target: playlistEl }));
  if (!bridgeCalls.active.includes(true) || bridgeCalls.beats < 1) {
    throw new Error(`expected nested scroll bridge signals, got ${JSON.stringify(bridgeCalls)}`);
  }
});

check('merge_adblock_resources.js parses', () => {
  const mergeSrc = read('tools/merge_adblock_resources.js');
  new Function(mergeSrc.replace(/^#![^\n]*\n/, ''));
});

check('third-party notices exist', () => {
  const notices = read('THIRD_PARTY_NOTICES.md');
  for (const term of ['MPL-2.0', 'GPL-3.0', 'CC BY-SA 3.0', 'brave/adblock-resources']) {
    if (!notices.includes(term)) throw new Error(`THIRD_PARTY_NOTICES.md missing ${term}`);
  }
});

if (failures > 0) {
  console.error(`${failures} shield check(s) failed`);
  process.exit(1);
}
console.log('All shield checks passed');

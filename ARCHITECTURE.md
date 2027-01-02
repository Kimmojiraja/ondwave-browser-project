# Architecture Overview — ondwave

_Last updated: January 2, 2027_

This document describes how **ondwave** (Android primary release, published by **Fokk Labs**) is structured so users, contributors, and security reviewers can verify every privacy and technical claim against the source code.

---

## High-Level Data Flow

```mermaid
flowchart LR
    User["User on Android"] --> WebView["Android WebView Engine"]
    WebView --> Shield["ondwave Shield\n(adblock-rust JNI, local)"]
    Shield --> Sites["Target Websites\n(HTTPS / HTTP)"]
    User --> Local["Local Sandbox\n(/data/data/com.adshield.app/)"]
    Local --> Vault["Privacy Vault\n(encrypted + biometrics)"]
    Local --> Epoch["ondwave Epoch\n(offline snapshots & monitors)"]
    User -. "Optional DoH" .-> DoH["Selected DNS Resolver\n(HTTPS)"]
    User -. "Optional, user-initiated" .-> Oryn["Oryn AI & Verify Engine"]
    Oryn -. "On-device when supported" .-> OnDev["Local Inference / Rules"]
    Oryn -. "Cloud fallback or BYOK" .-> Cloud["Named LLM & Search Providers\n(via Worker relay or direct key)"]
```

Solid lines represent normal browsing and local storage. Dashed lines occur **only when the user enables or invokes** those features.

---

## Core Subsystems

### 1. Browser Core & Media (`app/src/main/java/com/adshield/app/ui/`)
- Built on Android WebView with multi-tab management, isolated private tabs, dual split screen, offline reader, background audio/video playback, lock-screen media controls, and optional WebTorrent streaming.
- No third-party ad SDKs, analytics SDKs, or user account system.

### 2. ondwave Shield (`libadblock_ffi.so` + `FilterListUpdater`)
- Native Rust filtering powered by **`brave/adblock-rust`** (MPL-2.0) plus declarative community lists (**EasyList**, **EasyPrivacy**, **uAssets**, **Brave lists**, **AdmiraList**).
- Executable scriptlet/redirect resources are merged at **build time** by `tools/merge_adblock_resources.js`.
- Weekly updates fetch declarative `.txt` lists only and can be turned off in Shield Settings.

### 3. Smart-Cloak & Veil Routing
- **Smart-Cloak (free):** Encrypted DNS-over-HTTPS (DoH) plus browser-level TLS ClientHello SNI fragmentation. Runs without `VpnService` and does not affect other apps on the phone.
- **Veil / Custom Proxy / Home-Base:** Routes browser WebViews through a user-configured SOCKS/HTTP proxy, compatible Tor SOCKS endpoint, Cloudflare edge relay, or paired desktop PC on local Wi-Fi. Android does **not** run a system-wide OS VPN tunnel.

### 4. Oryn AI & Zero-Token Verify (`app/src/main/java/com/adshield/app/engine/`)
- **`OndwavePageVerifier.kt`:** Pure-JVM deterministic claim extractor and source verifier. Classifies pages (`OFFICIAL_MEDIA`, `REFERENCE_DOC`, `NEWS_REPORT`, `SOCIAL_PUBLIC_POST`, `GENERAL_WEB`), blocks social-to-social echo laundering, validates source dates against the device clock, checks host hygiene/debunks, and caps external comparison sources at 10.
- **`FokkSearchAggregator.kt`:** Free-first parallel search aggregator (DuckDuckGo HTML/Instant, Google News RSS, Bing News RSS, Wikipedia/Wikidata, Readability4J) with device-clock recency ranking and conservative sliding-window throttling on optional API backups.
- **`OndwaveOpenDataEngine.kt`:** Zero-key structured metadata integrations (Open Library, OpenAlex, MusicBrainz, TVMaze, iTunes Search, SponsorBlock, Wikipedia/Wikidata).
- **`FokkAiEngine.kt`:** Hybrid inference orchestrator supporting local on-device models (when available), user-supplied API keys (BYOK), or the optional Cloudflare Worker relay (`cloudflare-worker/worker.js`) across named providers listed in [PRIVACY.md](PRIVACY.md).

### 5. ondwave Epoch & Pulse
- Local offline page snapshot storage, Myers word-level revision diffs (`OndwaveIntelligenceSuite.kt`), page-change monitoring, and per-page third-party connection inspection.

### 6. Edge Relay (`cloudflare-worker/` & `edge/`)
- Optional Cloudflare Worker relay keeping provider API keys off APKs and applying temporary in-memory per-IP rate limiting without persistent prompt or URL logging.

---

## Key Repository Paths

| Path | Purpose |
| :--- | :--- |
| `app/src/main/java/com/adshield/app/engine/` | Core engines (AI, Verify, Search, Open Data, Adblock, DNS/Routing) |
| `app/src/main/java/com/adshield/app/ui/` | Android browser UI, dialogs, Media Hub, Oryn AI sheet |
| `app/src/main/assets/` | Built-in start page, About, Privacy, Pro/Support, WebTorrent pages |
| `cloudflare-worker/` | Optional AI API relay (no prompt/URL retention) |
| `website/` & `docs/` | Official `ondwave.com` landing page and documentation mirror |
| `desktop/` | Early Alpha desktop shell (Electron) |
| `tools/` | Build-time filter/resource merge utilities |

---

## Build & CI

Releases and unit tests run on GitHub Actions (JDK 17, Android SDK 35, Gradle 8.9+), running Kotlin compilation, `testDirectReleaseUnitTest`, lint checks, R8 minification, and signed APK/AAB assembly.

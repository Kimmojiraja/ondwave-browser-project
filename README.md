<div align="center">

<img src="assets/ondwave_orb_dark.png" width="96" alt="ondwave logo" />

# ondwave

A fast, private Android browser with built-in ad blocking, offline snapshots, and optional source-checked AI — **no ads, no telemetry, no account.**

[![Latest Release](https://img.shields.io/github/v/release/fokk-labs/ondwave?style=flat-square&color=38BDF8&label=Release)](https://github.com/fokk-labs/ondwave/releases/latest)
[![License: Apache 2.0](https://img.shields.io/badge/Android-Apache%202.0-blue?style=flat-square)](LICENSE)
[![License: MIT](https://img.shields.io/badge/Desktop-MIT-slate?style=flat-square)](LICENSE)

[Website](https://ondwave.com) · [Download APK](https://github.com/fokk-labs/ondwave/releases/latest) · [Privacy](PRIVACY.md) · [Security](SECURITY.md) · [Architecture](ARCHITECTURE.md) · [Features](FEATURES.md)

</div>

> **Note:** **ondwave** (published by **Fokk Labs**, `ondwave.com`) is an independent open-source project. It is **not affiliated with Wave Browser** (`wavebrowser.co`) or any ad-supported browser.

---

## Platform Status

| Platform | Status | Download |
| :--- | :--- | :--- |
| **Android (8.0+)** | Active release (`v3.2.26`) | [Latest APK](https://github.com/fokk-labs/ondwave/releases/latest) |
| **Windows / Linux / macOS** | Early Alpha (not daily-driver ready) | [Releases](https://github.com/fokk-labs/ondwave/releases) |

---

## Core Features

* **ondwave Shield** *(formerly Fokk Shield)*: On-device ad, tracker, and pop-up blocking powered by Brave's Rust `adblock-rust` engine and declarative filter lists. No `VpnService` permission required.
* **Smart-Cloak**: Free encrypted DNS-over-HTTPS (DoH) and local browser-level TLS SNI fragmentation.
* **Oryn AI (Optional, User-Initiated)**: Summarize pages and videos, ask follow-up questions, compare tabs, and run multi-source claim verification (`Verify`). See [Privacy & AI Transparency](#privacy--ai-transparency) below.
* **ondwave Epoch & Pulse**: Save offline page snapshots locally, monitor pages for changes, and inspect third-party connections per page.
* **ondwave Halo**: Ambient perimeter lighting for video and music.
* **Vault, Private Tabs & Media Hub**: Local encrypted login/TOTP vault with biometric unlock, isolated private tabs, dual split screen, background playback, and WebTorrent streaming.

See [FEATURES.md](FEATURES.md) for the full feature breakdown.

---

## Privacy & AI Transparency

We believe trust comes from stating exact data boundaries plainly:

* **Stays strictly on your device:** Browsing history, bookmarks, open tabs, private tab data, ondwave Epoch offline snapshots, Privacy Vault encrypted credentials/TOTP codes, ondwave Shield rules/filtering, and local settings.
* **No ondwave telemetry or accounts:** No analytics SDKs, no ad IDs, no browsing-history servers, and no account required to browse or use Pro.
* **Leaves your device only when you trigger network features:**
  * **Standard browsing:** Requests go directly to the websites you open.
  * **Oryn AI (optional):** When you tap Summary, Verify, or ask a question, your prompt and relevant page excerpts or search queries are sent to configured third-party AI and search providers (listed in full in [PRIVACY.md](PRIVACY.md)) — or directly to your own API key (BYOK) when configured. Avoid running cloud AI on sensitive banking, medical, or private pages.
  * **Smart-Cloak (DoH) / News / Filter Updates:** Encrypted DNS queries go to your chosen resolver; news/sports fetch public RSS feeds; weekly filter updates download public declarative `.txt` lists (toggleable off).

Full disclosures: **[PRIVACY.md](PRIVACY.md)** · **[SECURITY.md](SECURITY.md)** · **[ARCHITECTURE.md](ARCHITECTURE.md)** · **[THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md)**

---

## Project Maintenance & Sponsorship

ondwave is currently developed independently under **Fokk Labs** (maintained by Kimmoji Raja) with automated CI builds and community bug reports welcome via GitHub Issues.

Every core feature works free. **ondwave Pro** is optional (\$4.99/month or \$39.99/year, 1 key for 2 devices, no account needed) to raise daily limits and help cover infrastructure and development costs.

* [Report a bug or request a feature](https://github.com/fokk-labs/ondwave/issues)
* [Security disclosures](SECURITY.md)
* [GitHub Sponsors](https://github.com/sponsors/Kimmojiraja)

---

## Build From Source

Requirements: JDK 17, Android SDK 35, Gradle 8.9+.

```bash
git clone https://github.com/fokk-labs/ondwave.git
cd ondwave
./gradlew assembleDebug
```

Desktop Alpha builds live in `desktop/`.

---

## License

* **Android:** Apache License, Version 2.0 ([LICENSE](LICENSE))
* **Desktop:** MIT License ([LICENSE](LICENSE))
* **Third-party notices & filter attributions:** [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md)

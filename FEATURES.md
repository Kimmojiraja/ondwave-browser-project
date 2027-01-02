# ondwave — Feature Guide

_Last updated: January 2, 2027 · Published by Fokk Labs (`ondwave.com`)_

> **Identity note:** ondwave is an independent open-source browser by Fokk Labs — **not affiliated with Wave Browser (`wavebrowser.co`).**

## Oryn AI (Optional, User-Initiated)

* **Page and video summaries:** Summarize long articles, docs, and videos directly from the browser bar.
* **Multi-source Verify:** Deterministic claim splitting, source-origin classification (`Official`, `News`, `Ref`, `Social`, `Opinion`, `Web`), anti-echo protection, risk/debunk checks, and relied-on quote citations.
* **Ask follow-ups & compare tabs:** Ask grounded follow-up questions with live source lookup, or compare 2–5 open tabs side by side.
* **Smart Extract:** One-tap structured cards for prices, specs, dates, and action items.
* **Hybrid AI transparency:** Uses on-device inference where supported; when cloud inference runs, prompts and relevant excerpts go to named third-party providers or your own API key (BYOK). See [PRIVACY.md](PRIVACY.md).

## Smart-Cloak & Veil Routing

* **Smart-Cloak (free):** Encrypted DNS-over-HTTPS (DoH) and browser-level TLS SNI fragmentation at native speed (no `VpnService`).
* **Veil / Custom Proxy / Home-Base:** Optional browser-WebView proxy routing (SOCKS/HTTP, Tor SOCKS, edge relay, or local Wi-Fi desktop pairing). Android does not run a system-wide OS VPN tunnel.

## ondwave Epoch & Pulse

* **Offline snapshots:** Save pages locally with images and read offline.
* **Page monitors & diffs:** Watch pages for changes with word-level revision diffs.
* **Ask My Memory:** Search and ask Oryn AI about pages you saved locally.
* **Pulse:** Inspect and block third-party connections per page.

## ondwave Halo

* **Live perimeter glow:** Follows video and music playback, beats, and artwork.
* **Theater warmth:** 2700K OLED warmth.
* **Beat input:** Tap-to-beat tempo and optional microphone beat input.
* **Scene AI:** One-tap fullscreen scene analysis (uses Oryn AI when invoked).

## Privacy, Vault, and Media

* **ondwave Shield** *(formerly Fokk Shield)*: Blocks ads, trackers, pop-ups, and banners locally on your device using `adblock-rust`.
* **Private tabs:** Isolated local storage directory purged when closed.
* **Privacy Vault:** Logins and TOTP 2FA codes encrypted locally with biometric unlock (encrypted `.fokkvault` backups).
* **Media Hub:** Background audio and video, lock-screen controls, WebTorrent streaming, and Offline Stream & Audio Vault.
* **Browser tools:** Dual split screen, Read Aloud, userscripts, Live Sports bar, downloads with resume, and AMOLED dark/light themes.

---

Documentation: [Privacy Policy](PRIVACY.md) · [Security Policy](SECURITY.md) · [Architecture](ARCHITECTURE.md) · [Third-Party Notices](THIRD_PARTY_NOTICES.md)
Website: [ondwave.com](https://ondwave.com)

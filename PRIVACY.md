# Privacy Policy — ondwave

_Last updated: January 2, 2027_

**ondwave** (published by **Fokk Labs**, [ondwave.com](https://ondwave.com)) is an open-source browser built with clear privacy boundaries: **no account, no ads, no analytics SDKs, and no ondwave browsing-history telemetry servers.**

> **Identity note:** **ondwave** is an independent open-source project by Fokk Labs. It is **not affiliated with Wave Browser** (`wavebrowser.co`).

This policy states plainly **what stays only on your device** and **what leaves your device** when you use optional network features.

---

## 1. Summary: On-Device vs. Network

| Data / Action | Where It Runs | Leaves Your Device? |
| :--- | :--- | :--- |
| History, bookmarks, tabs, tab groups | Local Android sandbox | **No** |
| **ondwave Shield** ad & tracker blocking | Local Rust engine (`adblock-rust`) | **No** |
| **ondwave Epoch** offline snapshots & monitors | Local Android sandbox | **No** |
| **Privacy Vault** logins & TOTP codes | Local encrypted storage + biometrics | **No** |
| Private tab cookies, cache & storage | Isolated local directory (purged on close) | **No** |
| Websites you visit | Standard HTTPS/HTTP | **Yes** — directly to the target site |
| **Oryn AI** (user-initiated) | Hybrid: on-device when supported; otherwise named cloud providers below (or your own API key) | **Yes** — prompt, relevant page excerpts/search queries, and optional image when cloud AI runs |
| **Oryn AI Verify** / live web search | User-initiated search & corroboration queries | **Yes** — extracted claims/search terms sent to public search/open-data feeds or optional fallback APIs |
| **Smart-Cloak (DoH)** | Encrypted DNS-over-HTTPS | **Yes** — domain lookups sent to your chosen DNS resolver |
| News Brief & Live Sports | Public RSS / sports feeds | **Yes** — feed requests for selected region/topics |
| Weekly Filter List Updates | Declarative `.txt` lists | **Yes** — downloads public filter lists every 7 days (can be turned off) |
| Direct APK Update Check *(direct APK only)* | GitHub Releases API | **Yes** — version check only (disabled on Google Play builds) |

---

## 2. Data Stored Only on Your Device

Unless you explicitly export or share it, the following remains inside Android's sandboxed app storage (`/data/data/com.adshield.app/`):

- Browsing history, bookmarks, open tabs, and tab groups
- Saved offline snapshots and page-change monitors (**ondwave Epoch**)
- Encrypted credentials and TOTP 2FA codes (**Privacy Vault**, unlocked with device biometrics or screen lock; backups export as encrypted `.fokkvault` files)
- **ondwave Shield** settings, per-site allowlists, and downloaded filter lists
- Private tab data (isolated locally and purged when closed)

ondwave does **not** operate advertising networks, sell personal data, embed third-party analytics SDKs (such as Firebase Analytics or Crashlytics), or collect browsing-history telemetry.

---

## 3. Third-Party Services Used by Optional Features

### A. Oryn AI (User-Initiated Only)

Oryn AI runs **only when you explicitly ask a question, summarize a page/video, compare tabs, analyze an image, or tap Verify.**

- **When on-device AI is available and enabled:** Prompts are processed locally on supported hardware without calling external LLM APIs.
- **When cloud inference is used:** Your prompt, relevant excerpts of the page you are viewing (and an image only if you explicitly attach/analyze one) may be sent to one of the configured third-party inference providers — either via Fokk Labs' optional **Cloudflare Worker edge relay** (`workers.dev`) or directly using **your own API key (BYOK)**:
  - **Groq** (`api.groq.com`)
  - **Google Gemini** (`generativelanguage.googleapis.com`)
  - **Cerebras** (`api.cerebras.ai`)
  - **NVIDIA NIM** (`integrate.api.nvidia.com`)
  - **Mistral** (`api.mistral.ai`)
  - **Cloudflare Workers AI** (`api.cloudflare.com`)
  - **GitHub Models** (`models.github.ai` / `models.inference.ai.azure.com`)
  - **OpenRouter** (`openrouter.ai`)
  - **Zhipu GLM** (`open.bigmodel.cn`)
- **Edge relay logging:** Fokk Labs' Cloudflare Worker relay is designed not to store prompts, browsing URLs, or response bodies; it applies temporary in-memory per-IP rate limiting solely to prevent abuse.
- **Web search & open-data grounding:** Queries triggered by Oryn AI or Verify may contact public search/open-data services (**DuckDuckGo HTML/Instant**, **Google News RSS**, **Bing News RSS**, **Wikipedia / Wikidata**, **Open Library**, **OpenAlex**, **MusicBrainz**, **TVMaze**, **iTunes Search**, **SponsorBlock**) and, as a strictly rate-limited fallback only when configured, **TinyFish**, **GNews**, **NewsAPI**, or **NewsData**.

> **Recommendation:** Do not use cloud Oryn AI features on pages containing banking details, passwords, government IDs, private emails, or sensitive personal records. Each third-party provider processes requests under its own privacy policy.

### B. Standard Web Browsing & Optional Routing

- **Websites you visit:** Receive standard HTTP/HTTPS requests directly from your device.
- **Smart-Cloak (Encrypted DNS / DoH):** Sends DNS lookups over HTTPS to your chosen resolver (e.g., Cloudflare, Quad9, AdGuard DNS, Control D) instead of plaintext to your ISP.
- **ondwave Veil / Custom Proxy / Home-Base:** Routes traffic only when explicitly enabled. On Android, ondwave applies proxy/relay routing to browser WebViews only — it does **not** install a system-wide VPN or use Android's `VpnService` permission. See [ARCHITECTURE.md](ARCHITECTURE.md) for details.

### C. Filter List Updates & Direct APK Updates

- **ondwave Shield filter updates:** Once every 7 days (or on manual refresh), the app downloads public declarative `.txt` filter lists (EasyList, EasyPrivacy, uAssets, Brave lists, AdmiraList) from their maintainers. No browsing history is sent. You can disable automatic updates in Shield Settings.
- **Direct APK updater:** The direct APK build checks GitHub Releases (`github.com/fokk-labs/ondwave`) for newer versions. This check is disabled on Google Play builds.

---

## 4. Device Permissions

Permissions are requested only when needed:

- **Internet / Network State:** Core browsing and optional network features.
- **Camera / Microphone / Location:** Requested only when a website asks and you explicitly approve (microphone is also used if you opt into Halo beat-reaction).
- **Notifications:** Downloads, Epoch monitor alerts, and foreground media controls.
- **Biometrics:** Optional local lock for Privacy Vault and locked private tabs.
- **Storage (Android 9 and older only):** Saving user-initiated downloads.

ondwave does **not** request Android's `VpnService` permission or inspect traffic from other apps.

---

## 5. Data Retention & Deletion

You can clear cookies, cache, history, saved AI summaries, Epoch snapshots, and site storage at any time inside ondwave settings, or erase all local data by uninstalling the app.

---

## 6. Open Source, Licensing & Contact

- **Android source & license:** Apache License 2.0 ([LICENSE](LICENSE))
- **Desktop source & license:** MIT License ([LICENSE](LICENSE))
- **Third-party attributions:** [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md)
- **Security disclosures:** [SECURITY.md](SECURITY.md)
- **Official repository:** [github.com/fokk-labs/ondwave](https://github.com/fokk-labs/ondwave)
- **Development repository:** [github.com/Kimmojiraja/ondwave-browser-project](https://github.com/Kimmojiraja/ondwave-browser-project)
- **Questions or privacy requests:** Open an issue at [github.com/fokk-labs/ondwave/issues](https://github.com/fokk-labs/ondwave/issues)

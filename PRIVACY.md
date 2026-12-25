# Privacy Policy — ondwave

_Last updated: December 25, 2026_

**ondwave** is built with privacy first: **no account, no ads, no analytics SDKs, and no ondwave telemetry servers.**

This Privacy Policy explains what stays on your device and what is sent over the network when you use specific browser features.

## 1. Data Stored Only on Your Device

Unless you explicitly export or share it, the following data stays locally inside Android's sandboxed app storage (`/data/data/com.adshield.app/`):

- Browsing history, bookmarks, open tabs, and tab groups
- Saved offline snapshots and page monitor records (**ondwave Epoch**)
- Encrypted logins and TOTP 2FA codes (**Privacy Vault**, protected with device biometrics/lock)
- **Fokk Shield** settings, site allowlists, and downloaded filter lists
- Private tab data (isolated in a separate process/directory and purged when closed)

ondwave does **not** operate tracking servers, sell user data, embed third-party advertising SDKs, or collect browsing history telemetry.

## 2. Features That Connect to Third-Party Services

Because ondwave is a web browser with optional AI and news features, certain user-initiated actions send requests directly to third parties:

- **Web browsing:** Websites you visit receive standard HTTP/HTTPS requests directly from your device. Websites set their own privacy policies.
- **Oryn AI (user-initiated):** When you ask a question, summarize a page/video, compare tabs, extract data, or run fact-checking, your prompt and relevant page excerpts or search queries are sent to configured third-party AI inference and web search providers (for example Groq, Google Gemini, Cerebras, NVIDIA, Mistral, Cloudflare Workers AI, GitHub Models, OpenRouter, or search APIs) to generate the response. Do not paste passwords or sensitive personal secrets into AI prompts.
- **News Brief & Live Sports:** Fetches public RSS/news feeds and sports scores directly from publishers and public feed providers for the country/topics you choose.
- **Smart-Cloak (Encrypted DNS / DoH):** When enabled, DNS lookups are sent over HTTPS to your selected DNS resolver (such as Cloudflare, Quad9, or AdGuard DNS) rather than in plaintext to your ISP.
- **Fokk Shield Filter List Updates:** Once every 7 days (or when you tap Update), the app downloads public declarative `.txt` filter lists (EasyList, EasyPrivacy, uAssets, Brave lists, AdmiraList) directly from their maintainers. No browsing history is sent with those requests. You can turn auto-updates off anytime in Shield Settings.
- **Direct App Updates (direct APK build only):** Checks GitHub Releases for newer APK versions. Disabled completely on Google Play builds.

## 3. Device Permissions

Permissions are requested only when a feature needs them:

- **Internet / Network State:** Core browser functionality.
- **Camera / Microphone / Location:** Only requested when a website asks and you explicitly approve inside ondwave.
- **Notifications:** Downloads, page monitor alerts, and foreground media playback controls.
- **Biometrics:** Optional local unlock for Privacy Vault and locked private tabs.
- **Storage (Android 9 and older only):** Saving user-initiated downloads.

ondwave does **not** use Android's `VpnService` permission or inspect/block traffic from other apps on your device.

## 4. Data Retention & Deletion

You can clear cookies, cache, history, saved Epoch pages, and site storage at any time inside ondwave settings, or delete all local data by uninstalling the app.

## 5. Contact & Source Code

ondwave is open-source software (Apache-2.0 for Android, MIT for Desktop). Full third-party attributions are listed in [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md). For privacy questions or bug reports, open an issue in the official repository: [github.com/Kimmojiraja/ondwave-browser-project](https://github.com/Kimmojiraja/ondwave-browser-project).

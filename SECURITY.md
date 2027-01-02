# Security Policy — ondwave

_Last updated: January 2, 2027_

ondwave (published by **Fokk Labs**) takes browser and user security seriously. Because the project is open source and independently maintained, responsible community reports help protect users quickly.

---

## Supported Versions

| Platform / Version | Security Support |
| :--- | :--- |
| **Android `v3.2.x`** | Actively supported |
| **Android `< 3.2`** | Please update to the latest release |
| **Desktop (Windows / Linux / macOS)** | Early Alpha — best-effort fixes only (not recommended for daily sensitive browsing) |

---

## Reporting a Vulnerability

Please **do not** open a public GitHub issue for exploitable security vulnerabilities (e.g., WebView bridge escapes, XSS/intent injection, Vault encryption bypasses, or API key exposure).

Instead, report privately via:
- **GitHub Security Advisories:** [github.com/fokk-labs/ondwave/security/advisories/new](https://github.com/fokk-labs/ondwave/security/advisories/new) (or [development repo](https://github.com/Kimmojiraja/ondwave-browser-project/security/advisories/new))

Include:
1. Affected version (`Settings → About`) and Android OS version.
2. Clear reproduction steps or minimal proof of concept.
3. Expected impact (e.g., local data exposure, spoofing, crash, privilege issue).

We aim to acknowledge reports within **72 hours** and share fix timelines transparently once verified.

---

## Client-Side Security Architecture

- **No `VpnService` / no cross-app inspection:** ondwave operates strictly inside its own browser WebViews and never intercepts traffic from other installed apps.
- **No dynamic executable downloads:** Scriptlet/redirect bundles (`adblock/resources.json`) are merged and packaged at **CI build time**, not fetched at runtime. Weekly updates only download declarative `.txt` filter rules.
- **Sandboxed local storage:** History, bookmarks, Epoch snapshots, and encrypted Vault records live inside `/data/data/com.adshield.app/` with biometric/device-lock gating for the Vault.
- **Private tabs:** Isolated locally in a dedicated directory and purged on tab close.
- **HTTPS-first verification & warnings:** Oryn AI **Verify** checks transport security (`http://` vs `https://`), punycode (`xn--`) lookalike domains, high-abuse TLDs, and scam/debunk signals.
- **Key management honesty:** Direct/open-source builds compiled without server-side secrets require either user-supplied API keys (BYOK) or an external relay (`cloudflare-worker/worker.js`) so keys can stay off APKs. Never commit private signing keys, `.jks` files, or API keys to public forks.

---

## Verifying Releases

All official Android releases are built via GitHub Actions CI from public source and published on [github.com/fokk-labs/ondwave/releases](https://github.com/fokk-labs/ondwave/releases). Prefer installing only from official GitHub Releases or official store listings — **ondwave is unrelated to Wave Browser (`wavebrowser.co`).**

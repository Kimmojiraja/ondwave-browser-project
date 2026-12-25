# Third-Party Notices & Open-Source Attributions

The **ondwave** project (Android & Desktop) is licensed under the **Apache License, Version 2.0** (Android) and **MIT License** (Desktop). See [LICENSE](LICENSE).

In addition to first-party code, the Android browser integrates and/or downloads the following open-source engines, resource bundles, and community-maintained filter lists. All copyrights and trademarks remain the property of their respective authors and maintainers.

## Content Blocking Engine & Scriptlet Resources

| Component | Upstream Project | License | How Used |
| --- | --- | --- | --- |
| `adblock-rust` | [brave/adblock-rust](https://github.com/brave/adblock-rust) | MPL-2.0 | Native Rust filtering engine compiled via `libadblock_ffi.so` |
| `adblock-rs-kt-wrapper` | [mlm-games/adblock-rs-kt-wrapper](https://github.com/mlm-games/adblock-rs-kt-wrapper) | MPL-2.0 | Android JNI bindings and base `resources.json` |
| `adblock-resources` | [brave/adblock-resources](https://github.com/brave/adblock-resources) | MPL-2.0 | Consent-RR cookie banner rejectors and Brave webcompat resources merged at CI build time via `tools/merge_adblock_resources.js` |
| `brave/adblock-lists` | [brave/adblock-lists](https://github.com/brave/adblock-lists) | MPL-2.0 | Brave Android, Cookie, Consent-RR, First-Party, CNAME, Social, Specific, and SugarCoat filter lists |
| uBlock Origin scriptlets & `uAssets` | [gorhill/uBlock](https://github.com/gorhill/uBlock) / [uBlockOrigin/uAssets](https://github.com/uBlockOrigin/uAssets) | GPL-3.0 | Compatible scriptlet/redirect definitions (via `adblock-rs-kt-wrapper` `resources.json`) and community filter lists updated by `FilterListUpdater` |
| EasyList & EasyPrivacy | [easylist/easylist](https://github.com/easylist/easylist) | CC BY-SA 3.0 / GPLv3+ | Community ad and tracker filter lists |
| AdmiraList | [jkrejcha/AdmiraList](https://github.com/jkrejcha/AdmiraList) | Per upstream repository | Anti-adblock domain rules fetched by `FilterListUpdater` |

## Other Key Android Libraries

| Library | License |
| --- | --- |
| AndroidX (`core-ktx`, `appcompat`, `webkit`, `biometric`, `work`, `recyclerview`, `constraintlayout`, `swiperefreshlayout`, `lifecycle`) | Apache-2.0 |
| Material Components for Android | Apache-2.0 |
| Kotlin Coroutines | Apache-2.0 |
| Readability4J (`net.dankito.readability4j`) | Apache-2.0 |
| Jsoup (`org.jsoup:jsoup`) | MIT |

## Notes on Google Play & Client-Side Filtering

- Filtering runs strictly **locally inside the ondwave browser** on web pages requested by the user. ondwave does not modify, inject into, or intercept traffic from other installed apps.
- Executable scriptlet/redirect bundles (`adblock/resources.json`) are packaged at **build time** inside the APK/AAB assets (not downloaded dynamically as executable code at runtime).
- Automatic weekly updates fetch declarative text filter lists only via `FilterListUpdater` and can be toggled off at any time in Shield Settings.

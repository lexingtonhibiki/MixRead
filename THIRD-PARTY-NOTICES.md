# Third-Party Notices

This document lists the licensing status of MixRead's first-party source code, documentation & design corpus, runtime dependencies, build/verification toolchains, bundled literary texts, and bundled offline pronunciation assets.

---

## 1. MixRead First-Party Licensing (`MPL-2.0` + `CC BY-SA 4.0`)

MixRead v3 locks a clear dual-track license boundary:

- **Source Code (`MPL-2.0`)**: All first-party source code in this repository — including the Android 4-module codebase (`:core-mixread`, `:core-source`, `:core-reader`, `:app`), the Lean 4.16.0 formal specification (`formal/MixReadSpec/`), the MV3 browser extension (`extensions/mixread-browser/`), the iOS SwiftUI/SwiftPM codebase (`ios/MixReadApp/`), and repository tooling (`tools/`) — is licensed under the **Mozilla Public License Version 2.0 (`MPL-2.0`)** (see [LICENSE](LICENSE)). Earlier v2 drafts that carried an MIT notice are superseded by `MPL-2.0` in MixRead v3.
- **Documentation & Design Corpus (`CC BY-SA 4.0`)**: All design documents, paradigm treatises, formal architecture specifications, and cognitive/memory model documentation under `docs/` (including `docs/mixread/*.md`) are licensed under the **Creative Commons Attribution-ShareAlike 4.0 International Public License (`CC BY-SA 4.0`)** (see [docs/LICENSE-DOCS](docs/LICENSE-DOCS)). Citation metadata is provided in [CITATION.cff](CITATION.cff).

Clean-room provenance guarantees:

- Zero GPL-2.0 `:modules:rhino` code remains (script sandboxing is implemented directly over MPL-2.0 `org.mozilla:rhino`).
- Zero legacy Legado UI, architecture, or framework code remains.
- Zero legacy WebP background textures from upstream projects remain.

---

## 2. Android Runtime Dependencies

Exact versions match [`gradle/libs.versions.toml`](gradle/libs.versions.toml). Each dependency remains licensed under its own upstream terms:

| Component | Artifact(s) | Version | License |
| --- | --- | --- | --- |
| **Mozilla Rhino** | `org.mozilla:rhino` | `1.8.1` | MPL-2.0 |
| **AndroidX Core / Foundation** | `androidx.core:core-ktx` (`1.19.0`), `androidx.annotation:annotation` (`1.10.0`), `androidx.collection:collection` (`1.6.0`), `androidx.documentfile:documentfile` (`1.1.0`), `androidx.activity:activity-compose` (`1.13.0`), `androidx.lifecycle:lifecycle-runtime-compose` (`2.11.0`) | see left | Apache-2.0 |
| **Jetpack Compose & Material 3** | `androidx.compose:compose-bom` (`2026.09.00`), `animation` / `foundation` / `foundation-layout` / `material-ripple` / `runtime` / `ui` / `ui-text` / `ui-util` (`1.13.0-beta01`), `material3` (`1.5.0-beta01`) | see left | Apache-2.0 |
| **AndroidX Room** | `androidx.room:room-runtime`, `androidx.room:room-ktx`, `androidx.room:room-compiler` | `2.8.5` | Apache-2.0 |
| **Kotlinx Libraries** | `org.jetbrains.kotlinx:kotlinx-coroutines-core` (`1.11.0`), `kotlinx-coroutines-android` (`1.11.0`), `kotlinx-serialization-json` (`1.11.0`) | `1.11.0` | Apache-2.0 |
| **OkHttp** | `com.squareup.okhttp3:okhttp` | `5.5.0` | Apache-2.0 |
| **Jsoup** | `org.jsoup:jsoup` | `1.16.2` | MIT |
| **JsoupXpath** | `cn.wanghaomiao:JsoupXpath` | `2.5.5` | Apache-2.0 |
| **JsonPath** | `com.jayway.jsonpath:json-path` | `3.0.0` | Apache-2.0 |
| **Hutool Crypto** | `cn.hutool:hutool-crypto` | `5.8.22` | MulanPSL-2.0 |

### Build, Formal-Verification & Test-Only Toolchains

The following are used only during compilation, formal proof checking, or automated unit tests and are not shipped as runtime libraries:

- **Android / JVM**: Android Gradle Plugin (`9.4.1`), Kotlin / Compose Compiler / Serialization Plugin (`2.4.20`), KSP (`2.3.12`), `org.jetbrains.kotlinx:kotlinx-coroutines-test` (`1.11.0`) — Apache-2.0; `junit:junit` (`4.13.2`) — EPL-1.0.
- **Browser Extension (`extensions/mixread-browser/`)**: Zero runtime UI frameworks bundled (pure TypeScript compiled to native DOM). Dev/test-only dependencies: `esbuild` (`^0.25.0`, MIT), `happy-dom` (`^17.4.4`, MIT), `typescript` (`^5.8.2`, Apache-2.0), `vitest` (`^3.1.1`, MIT).
- **Formal Specification (`formal/MixReadSpec/`)**: Lean `v4.16.0` (`leanprover/lean4:v4.16.0`, Apache-2.0), pure `Init` core library with **zero Mathlib dependency**.
- **iOS (`ios/MixReadApp/`)**: Pure Swift 5.9+ Foundation & SwiftUI with **zero CocoaPods or third-party Swift package dependencies**.

Transitive dependencies resolved by Gradle or npm (such as the Kotlin standard library and Okio) retain their respective upstream licenses.

---

## 3. Bundled Public-Domain Literary Assets

The bundled Chinese literary texts under `app/src/main/assets/mixread/guxiang.txt` and `app/src/main/assets/mixread/classics/*` (*Guxiang* / 《故乡》, *Romance of the Three Kingdoms* / 《三国演义》, *Journey to the West* / 《西游记》, *Dream of the Red Chamber* / 《红楼梦》) are **public-domain original works** compiled from Chinese Wikisource snapshots.

Because the digitized Wikisource editions carry ShareAlike / GFDL notices, MixRead preserves all required attribution, revision identifiers, checksums, and original license notices in-repo:

- Summary & revision links: [`app/src/main/assets/mixread/SOURCES.md`](app/src/main/assets/mixread/SOURCES.md)
- Machine-readable snapshot provenance: [`app/src/main/assets/mixread/classics/provenance.json`](app/src/main/assets/mixread/classics/provenance.json)
- *Guxiang* (《故乡》): Wikisource fixed revision `2570945` — [CC BY-SA 4.0](https://creativecommons.org/licenses/by-sa/4.0/)
- *Romance of the Three Kingdoms* (《三国演义》): [`about.xhtml`](app/src/main/assets/mixread/classics/sanguo/about.xhtml) · [`contributors.txt`](app/src/main/assets/mixread/classics/sanguo/contributors.txt) — CC BY-SA 3.0 & GFDL
- *Journey to the West* (《西游记》): [`about.xhtml`](app/src/main/assets/mixread/classics/xiyou/about.xhtml) · [`contributors.txt`](app/src/main/assets/mixread/classics/xiyou/contributors.txt) — CC BY-SA 3.0 & GFDL
- *Dream of the Red Chamber* (《红楼梦》): [`about.xhtml`](app/src/main/assets/mixread/classics/honglou/about.xhtml) · [`contributors.txt`](app/src/main/assets/mixread/classics/honglou/contributors.txt) — CC BY-SA 3.0 & GFDL

*(Note: `provenance.json` is retained in the repository for auditability and excluded from the packaged APK by Gradle `ignoreAssetsPatterns`.)*

---

## 4. Bundled Offline Pronunciation Audio

The 153 short recordings under `app/src/main/assets/mixread/pronunciation/en-us/*.mp3` are synthetic US English readings of MixRead's curated core terms.

- Generated offline at build time using **Piper 1.3.0** and the **`en_US-ljspeech-medium`** voice model (pinned commit `cf910fb59f1d79ab3b625a63993a108751c6c25d`), which is trained on the **Public Domain LJ Speech dataset**.
- Neither the Piper engine nor the ONNX voice model is bundled inside the APK.
- Details and regeneration instructions: [`app/src/main/assets/mixread/pronunciation/README.md`](app/src/main/assets/mixread/pronunciation/README.md).

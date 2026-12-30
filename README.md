# MixRead

**稀疏内嵌沉浸式阅读（Selective Inline Immersion）**：放弃容易让人「只看中文、跳过外文」的平行双语对照，在唯一的阅读主干流中只留下少量目标词并附上克制的小字注译——看中文小说、公众号长文或外文技术文档时，让高频目标词以低阻力、高复现的方式自然眼熟。

- **当前正式版**：**MixRead v3.3（`1.1.4-v3` / `versionCode = 32674`）**
- **源码开源协议**：**Mozilla Public License 2.0（`MPL-2.0`）**（[LICENSE](LICENSE)）— MixRead v3 将源代码许可自早期 v2 的 MIT 草案正式演进为 `MPL-2.0`（文件级弱著佐权：鼓励社区将对共享范式核心文件的改进回馈上游，同时保留灵活集成与跨平台分发空间）
- **文档与设计规范协议**：**Creative Commons Attribution-ShareAlike 4.0（`CC BY-SA 4.0`）**（[docs/LICENSE-DOCS](docs/LICENSE-DOCS)）· 学术/工程引用见 [CITATION.cff](CITATION.cff)
- **第三方声明**：[THIRD-PARTY-NOTICES.md](THIRD-PARTY-NOTICES.md)
- **最新下载**：[GitHub Releases (`arm64-v8a`)](https://github.com/lexingtonhibiki/MixRead/releases/latest)
- **应用标识**：`io.mixread.reader`（Android 8.0 / API 26+）· `mixread-v3@mixread.io`（Chrome / Edge / Firefox MV3）· `io.mixread.reader.ios`（iOS 16+ SwiftUI）

---

## 一、下载与签名校验（Android）

请从 [Releases 页面](https://github.com/lexingtonhibiki/MixRead/releases/latest) 下载最新的 **`arm64-v8a`** APK 安装包。

| 校验项 | 值 |
| --- | --- |
| **目标架构** | `arm64-v8a` |
| **永久 RSA-4096 证书 SHA-256** | `c7f4e0edf08ca7efae0c8d26b4f3f4123fbb7b6f07388e836d8d442032313b5a` |

- 所有正式版均使用同一永久 RSA-4096 密钥签名，后续版本可直接原地覆盖升级（Room v1 零迁移无损保留阅读进度、词库、FSRS-5 记忆、书源与订阅）。
- **一键官方检查更新与更新公告**：在「设置 → 检查更新」点击即自动向官方清单检查新版并展示可滚动更新公告，常规升级无需手动填写任何 URL（可选 HTTPS 加速前缀默认折叠）；下载后依次校验 `sizeBytes`、`SHA-256` 与系统 `GET_SIGNING_CERTIFICATES` 永久证书指纹，确认无误再原地安装。

### 公开更新 API（Update API）

无需额外分支，更新清单直接托管于 `main` 分支，并提供 GitHub Releases API 兜底：

- **主更新清单（`official` 通道）**：[`docs/update/official.json`](docs/update/official.json)
  - Raw 地址：`https://raw.githubusercontent.com/lexingtonhibiki/MixRead/main/docs/update/official.json`
- **兜底 Releases API**：`https://api.github.com/repos/lexingtonhibiki/MixRead/releases/latest`

字段规范、镜像前缀与 `versionCode` 单调递增校验见 [UPDATE-API.md](docs/mixread/UPDATE-API.md)。

---

## 二、MixRead v3.3 核心特性

- **Lean 4.16.0 形式化验证基底（12 模块 · 47 定理 · 零 `sorryAx`）**：`formal/MixReadSpec/` 以零 Mathlib 依赖的纯 Lean 4 核心库机检 **12 大模块、47 条核心定理**（零 `sorryAx`、零自定义公理），覆盖六边形无环 DAG、PII 脱敏门控、非重叠匹配与护盾、重排锚点保真、FSRS-5 有限休眠与到期苏醒、复习 FSM、9 态互斥 `ReaderOverlayFsm`、网页 `notranslate` 幂等、AI 网关安全、词汇量评估、50ms 本地 TTS 与整段上下文复核端口、翻页间歇护眼小憩 FSM，以及订阅源安全与有界正文缓存（`FeedSubscriptionSafety`）。
- **轻量化「订阅上一级」与常读文档（零 WebView 膨胀）**：
  - 原生支持 **RSS 2.0 / Atom 1.0 / JSON Feed 1.0/1.1** 解析，粘贴任意博客/专栏文章页 URL 可通过 `<link rel="alternate">` 自动探测上游订阅源，规范 URL 去重并保留已读状态；
  - **诚实的微信公众号指引**：不伪造免登历史列表抓取，明确引导通过自建/可信 WeWe-RSS 或 RSSHub 桥接链接追更，或一键存入纯元数据「常读文档」链接板（`< 200 B`/条）按需提取直读；
  - 正文磁盘缓存严格受 Lean 4 机检的 **`<= 15` 篇有界 LRU 缓存**约束（第 16 篇自动淘汰最早文件），零 Room Schema 迁移、零 WebView 内存膨胀。
- **翻页间歇护眼小憩与排版根因修复**：
  - **翻页边界延迟护眼小憩**：`15/20/25/30/45` 分钟可调，阅读计时到期仅在翻页或滚动自然边界温和插入护眼间页，绝不中途弹窗打断；倒计时归零后呈现基于真实统计的鼓励，随时零阻塞跳过；
  - **排版面板下滑零闪烁（根因修复）**：将 `ReaderStyleSheet` 的纯色温 `RenderEffect`/离屏滤镜固定在外层有界不滚动容器，并同步暖化 `ModalBottomSheet` 容器背景、剥离内层滚动区滤镜与拉伸回弹，彻底消除长面板下滑时的 UI 闪烁与冷白穿帮；`6500K → 2700K` 纯色温调节保持 OLED `#000000` 纯黑。
- **单一阅读主干流与书籍编辑排印**：按密度档位与冷却窗口稀疏嵌入目标词，以微斜体（`-6°`）和亮度感知低对比小字自然区分（零打断视线的鲜艳药丸框），内建中文复合词/表字护盾与代码块隔离。
- **10,082 条离线词库 + 内置词汇量测试**：内置 **`10,082`** 个全局零冲突离线词条 ID（覆盖 `G1–G6` 6 阶核心/扩充词库并永久保留 267 个历史 ID 不可变契约，以及程序员 `domain-tech`、跨境电商 `domain-ecommerce` 与留学学术 `domain-academic` 三大垂直词包），支持 JSON v2 / CSV / TSV / TXT 导入导出；内置 Read-Frog 风格 **Yes/No + 伪词猜词校正词汇量测试**（快速定级 / 精准测算），自动估算词汇量与 CEFR 等级并推荐最佳阅读难度窗口。
- **统一 FSRS-5 记忆调度与有限休眠自动苏醒**：底层全链路统一至 FSRS-5 幂律遗忘曲线；阅读查词卡、学习足迹与刷词测试全面统一「暂缓」语义，进入 `30–365` 天有限休眠并到期自动苏醒为 Stage 2 裸读轻检（显式永久隐藏绝不打扰），**Room v1 零 Schema 迁移无损兼容**。
- **封闭 9 态互斥 `ReaderOverlayFsm`**：阅读器 9 个顶层覆盖态（含护眼小憩间页）严格互斥（`activeCount <= 1`），阅读微收据对全部翻页/滑动/点空白/音量键事件永不阻塞，HUD 返回与干净阅读态系统返回直达书架。
- **50ms `LocalTtsPlugin` 插件槽位与离线发音**：内置 153 条核心离线 `en-US` 发音（Public Domain LJ Speech）并严格隔离 `en-US` / `en-GB`；新增 `LocalTtsPlugin` 可插拔槽位与 `TtsRouter` **50ms 冷启动延迟预算门控**，超时或未就绪瞬时回退内置/系统发音，绝不阻塞查词朗读。
- **离线确定性基底 + 隐私优先可选 BYOK AI**：
  - **Android / iOS**：默认 100% 离线零联网；用户按需配置 OpenAI / DeepSeek / Gemini 或本机回环 Ollama 后，可在查词卡触发 **`AI 语境精讲`**（经 `MixReadAiGateway` + 强制本地 `PiiRedactor` 脱敏 + 有界 LRU 缓存，断网无缝回退离线查词）。
  - **拥抱 AI 的 MV3 浏览器扩展**（Chrome / Edge / Firefox，纯 TypeScript，零 React/Vue）：三模式（Mode A 稀疏替换 / Mode B W3C `notranslate` + 沉浸式翻译协同桥 / Mode C 视口 PII 轻译），并原生集成 **`AI 语境精讲`**、**`AI 辅助稀疏选词`**、**`划词 AI 工具条`** 与 **`FSRS-5 网页词卡复习`**。
- **iOS SwiftPM v3.3 同构与 GitHub Actions `macos-15` CI**：`ios/MixReadApp` 的纯 Foundation `MixReadCore` 与 Lean 4 12 模块不变量 1:1 对齐（含词汇量测试、50ms `TtsRouter`、整段复核端口、护眼小憩 FSM、9 态覆盖层状态机、订阅解析与 15 篇缓存序、更新清单解析），并由 [`.github/workflows/ios-ci.yml`](.github/workflows/ios-ci.yml) 在 `macos-15` 上自动运行 `swift build` 与 `swift test`。
- **公版阅读与网页直读**：内置 4 部维基文库公版名著（共 341 章），支持本地 TXT / EPUB 导入、粘贴微信公众号/网页链接直读与小说站智能探测。

---

## 三、数据与软件分离原则（Data vs. Software Separation Principle）

MixRead v3 在架构与工程门禁上严格区分**软件本体（代码/依赖/DEX/扩展脚本）**与**词库数据（`.json.gz` 词汇资产）**：

1. **词库文件（`.json.gz`）是语言数据，不是软件二进制膨胀**：内置 `10,082` 条离线词条 ID 属于语言知识资产，绝不对词库总字节数或垂直领域词包施加诸如「`<= 200 KB`」或「`<= 35 KB`」之类的人为硬帽。
2. **数据质量的唯一评估维度**：所有内置与垂直词包仅按**真实阅读效果、释义与美式 IPA 音标准确性、全局零 ID 冲突、确定性 GZIP 头部（`1f 8b`）以及有界防炸弹解压安全（`MixReadGzipUtils.decompressBounded`）**进行校验。
3. **软件本体保持极致精简**：Android 端继续坚持 4 模块零循环净室架构、无臃肿 UI 框架、无统计 SDK；浏览器扩展坚持零 React/Vue 原生 DOM 运行时；词库数据则可随语言学质量打磨自由扩充，不被伪软件体积指标绑架。

---

## 四、形式化六边形架构（三端同构）

```mermaid
flowchart LR
    formal["formal/MixReadSpec (Lean 4.16.0)<br/>12 模块 · 47 条机检定理 · 零 sorryAx"]
    coreMixread[":core-mixread (纯 JVM)<br/>FSRS-5 / 10,082 词库 / 词汇量测试 / 50ms TTS & 护眼 FSM"]
    coreSource[":core-source (Android Lib)<br/>OkHttp / Jsoup / Rhino(MPL-2.0) / 公众号直读 / FeedSubscriptionEngine"]
    coreReader[":core-reader (Android Lib)<br/>120Hz 原生 Canvas / 锚点保真 / 色温护眼 / 50ms LocalTtsPlugin"]
    app[":app (Android App)<br/>9 态 ReaderOverlayFsm / FeedSubscriptionStore / 一键官方更新 / Room 8 表"]
    browser["extensions/mixread-browser (MV3)<br/>Mode A/B/C · AI 精讲/选词/工具条 · FSRS 词卡"]
    ios["ios/MixReadApp (SwiftUI / SwiftPM)<br/>MixReadCore v3.3 同构 · macos-15 CI"]

    formal -.->|机检不变量| coreMixread
    formal -.->|机检不变量| coreSource
    formal -.->|机检不变量| browser
    formal -.->|机检不变量| ios
    coreMixread --> coreReader
    coreMixread --> app
    coreSource --> app
    coreReader --> app
```

- **`:core-mixread`**：纯 Kotlin/JVM 零 Android 依赖；包含 CSR 扁平 Aho-Corasick、繁简镜像、复合词与表字护盾、ReDoS 静态防护、统一 FSRS-5 调度与有限休眠苏醒、`PiiRedactor` / `SafeRemoteTranslationGateway`、`TtsRouter`（50ms 延迟预算）与 `ContextualReplacementVetter`、`VocabSizeAssessmentEngine`、`EyeRestReminderFsm`、`MixReadGzipUtils.decompressBounded` 以及 `10,082` 条核心与垂直词包。
- **`:core-source`**：网络与规则解析层（`OkHttp`、`Jsoup`、`JsoupXpath`、`JsonPath`、`Hutool Crypto`、受限 MPL-2.0 `org.mozilla:rhino` 沙箱）、`UrlArticleExtractor`（微信公众号与网页正文提取）、`FeedSubscriptionEngine`（RSS 2.0 / Atom 1.0 / JSON Feed 解析、`<link rel="alternate">` 上游探测与规范去重）、`SmartNovelSourceDetector`、纯 JDK `ZipFile` 本地书解析与 4 部公版名著加载器。
- **`:core-reader`**：零 Compose 原生硬件加速阅读视图（覆盖 / 平移 / 仿真 / 滚动 4 种翻页物理）、并发 3 章预加载与重排锚点保真流水线、亮度感知小字对比度、纯色温护眼与 `LocalTtsPlugin` 50ms 路由语音模块。
- **`:app`**：精简 Material 3 Compose 界面、9 态互斥 `ReaderOverlayFsm`、防闪烁 `ReaderStyleSheet`、翻页间歇 `EyeRestOverlayCard`、`FeedSubscriptionStore`（15 篇有界 LRU 正文缓存，零 WebView / 零 Room 迁移）、一键官方更新与公告弹窗、可选 BYOK `MixReadAiGateway`、Room v1 精确 8 表无损兼容与手动 DI 容器。
- **`extensions/mixread-browser/`**：Chrome / Edge / Firefox MV3 扩展，纯 TypeScript 核心与 Lean 4 契约同构，提供三模式网页阅读与完整可选 AI 增强 + FSRS-5 网页词卡复习。
- **`ios/MixReadApp/`**：Swift 5.9+ SwiftUI + Swift Package（零 CocoaPods），`MixReadCore` 与 v3.3 全部不变量 1:1 对齐，并配置 [`.github/workflows/ios-ci.yml`](.github/workflows/ios-ci.yml) 在 GitHub Actions `macos-15` 上自动运行 `swift build` / `swift test`；**诚实构建边界**：Windows 本机无 Xcode/Swift 工具链，仅在 macOS / `macos-15` CI 上执行 Swift 编译与测试。

---

## 五、文档索引

所有 `docs/` 下的设计文档与范式规范统一遵循 **[CC BY-SA 4.0](docs/LICENSE-DOCS)**：

| 文档 | 内容说明 |
| --- | --- |
| [V3-FORMAL-ARCHITECTURE.md](docs/mixread/V3-FORMAL-ARCHITECTURE.md) | **v3.3 形式化六边形架构规范**（12 模块 47 定理追踪表、订阅与常读架构、数据与软件分离与三端边界） |
| [FSRS-MEMORY-MODEL.md](docs/mixread/FSRS-MEMORY-MODEL.md) | **FSRS-5 记忆调度与有限休眠模型**（数学曲线、到期自动苏醒与 Room v1 零迁移映射） |
| [DESIGN-PHILOSOPHY.md](docs/mixread/DESIGN-PHILOSOPHY.md) | 设计理念：双语对照悖论、五层第一性原理与双向阅读范式 |
| [REVIEW-MECHANISM.md](docs/mixread/REVIEW-MECHANISM.md) | 复习与巩固机制（信号分离、首答唯一调度与零惩罚轻复习） |
| [ANDROID-USE.md](docs/mixread/ANDROID-USE.md) | Android 端使用说明（v3.3 订阅与常读、一键更新公告、护眼小憩与排版、词汇量测试与可选 BYOK AI） |
| [ANDROID-WORDPACKS.md](docs/mixread/ANDROID-WORDPACKS.md) | 词包结构规范（JSON v2 / CSV / TSV / TXT）与自定义词包说明 |
| [UPDATE-API.md](docs/mixread/UPDATE-API.md) | 公开更新清单 API、JSON Schema 与发版校验清单 |
| [CLOUD.md](docs/mixread/CLOUD.md) | 云端/本地构建、发版标签铁律与质量门禁指南（含 `macos-15` iOS CI） |
| [V2-REWRITE-CHECKPOINT.md](docs/mixread/V2-REWRITE-CHECKPOINT.md) | v2 四模块净室重构历史检查点与质量门禁记录 |
| [R16-SOLUTION-DESIGN.md](docs/mixread/R16-SOLUTION-DESIGN.md) | R16 密度校准、6 阶词库分级与衰减方案设计 |
| [THIRD-PARTY-NOTICES.md](THIRD-PARTY-NOTICES.md) | 第三方依赖许可、公版名著来源与离线发音模型声明 |

---

## 六、本地构建与验证

### 1. Lean 4.16.0 形式化证明（`formal/MixReadSpec/`）

```bash
cd formal/MixReadSpec
lake build
lake env lean MixReadSpec.lean
```

### 2. Android 4 模块单元测试与签名打包

环境要求：**JDK 21**、Android SDK **`platforms;android-37.1`** 与 **`build-tools;37.0.0`**。

```bash
# Linux / macOS
./gradlew :core-mixread:test :core-source:testDebugUnitTest :core-reader:testDebugUnitTest :app:testDebugUnitTest

# Windows PowerShell
.\gradlew.bat :core-mixread:test :core-source:testDebugUnitTest :core-reader:testDebugUnitTest :app:testDebugUnitTest
```

构建签名 Release APK（密钥库与密码必须保存在仓库之外）：

```bash
./gradlew :app:assembleRelease -PenableAbiSplits=true \
  -PmixreadSigningProps=/path/to/signing.properties
```

### 3. MV3 浏览器扩展（`extensions/mixread-browser/`）

```bash
cd extensions/mixread-browser
npm install
npm run typecheck
npm test
npm run build
```

### 4. iOS（`ios/MixReadApp/`，仅限 macOS / GitHub Actions `macos-15`）

Windows 宿主不含 Xcode/SwiftUI 工具链；仓库已配置 [`.github/workflows/ios-ci.yml`](.github/workflows/ios-ci.yml) 在 GitHub Actions `macos-15` 上自动运行 `swift build`、`swift test --verbose` 与 `swift build -c release`。本地 macOS 15+ 环境也可直接执行 `swift test` 与 `xcodegen generate && xcodebuild build`，详见 [V3-FORMAL-ARCHITECTURE.md](docs/mixread/V3-FORMAL-ARCHITECTURE.md)。

---

## 七、许可证与免责声明

- **双轨开源许可**：
  - **源代码（`MPL-2.0`）**：MixRead v3 原创源代码遵循 **[Mozilla Public License Version 2.0 (MPL-2.0)](LICENSE)**。相比早期 v2 草案采用的 MIT 许可（已由 v3 正式取代），`MPL-2.0` 提供文件级弱著佐权，既鼓励社区将对共享阅读范式核心文件的改进回馈上游，又允许与其它许可文件及各平台应用商店灵活集成与分发。
  - **文档与设计规范（`CC BY-SA 4.0`）**：`docs/` 目录下的架构规范、阅读范式论述与数学模型遵循 **[Creative Commons Attribution-ShareAlike 4.0](docs/LICENSE-DOCS)**；引用格式见 [CITATION.cff](CITATION.cff)。
  - 第三方库许可、内置公版文学资产与离线发音说明详见 [THIRD-PARTY-NOTICES.md](THIRD-PARTY-NOTICES.md)。
- **本地离线优先与隐私声明**：
  1. MixRead 是一款运行于用户本地设备的可配置阅读与词汇辅助工具，默认完全离线运行，仅内置公版文学作品、核心/垂直词库与离线发音资源，不运营内容服务器，不内置或分发任何第三方商业网站内容或解析规则。
  2. 用户自行导入或配置的第三方解析规则（书源）及所访问的外部网站内容，其合法性、准确性与版权责任均由用户与相应内容托管方承担；所有网络请求由用户设备直接发起。
  3. 仅当用户主动开启并配置可选 BYOK AI / 远端翻译能力时，相关片段才会经本地 `PiiRedactor` 强制脱敏（屏蔽邮箱、手机号、银行卡号与 API 密钥）后发往用户指定的服务端点；API 密钥仅存本机，软件自身不采集、上传或存储用户的阅读正文、书架、浏览记录或词库数据。

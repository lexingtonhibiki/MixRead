# MixRead

**稀疏内嵌沉浸式阅读（Selective Inline Immersion）**：放弃容易让人「只看中文、跳过外文」的平行双语对照，在唯一的阅读主干流中只留下少量目标词并附上克制的小字注译——看中文小说、公众号长文或外文技术文档时，让高频目标词以低阻力、高复现的方式自然眼熟。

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

- 所有正式版均使用同一永久 RSA-4096 密钥签名，后续版本可直接原地覆盖升级（Room v1 零迁移无损保留阅读进度、词库、FSRS-5 记忆与书源）。
- 应用内更新会依次校验 `sizeBytes`、`SHA-256` 与系统 `GET_SIGNING_CERTIFICATES` 指纹。

### 公开更新 API（Update API）

无需额外分支，更新清单直接托管于 `main` 分支，并提供 GitHub Releases API 兜底：

- **主更新清单（`official` 通道）**：[`docs/update/official.json`](docs/update/official.json)
  - Raw 地址：`https://raw.githubusercontent.com/lexingtonhibiki/MixRead/main/docs/update/official.json`
- **兜底 Releases API**：`https://api.github.com/repos/lexingtonhibiki/MixRead/releases/latest`

字段规范、镜像前缀与 `versionCode` 单调递增校验见 [UPDATE-API.md](docs/mixread/UPDATE-API.md)。

---

## 二、MixRead v3 核心特性

- **Lean 4.16.0 形式化验证基底**：`formal/MixReadSpec/` 以零 Mathlib 依赖的纯 Lean 4 核心库机检 **8 大模块、27 条核心定理**（零 `sorry`、零自定义公理），覆盖六边形无环 DAG、PII 脱敏门控、非重叠匹配与护盾、重排锚点保真、FSRS-5 有限休眠与到期苏醒、复习 FSM、8 态互斥 `ReaderOverlayFsm`、网页 `notranslate` 幂等与 AI 网关安全。
- **单一阅读主干流与书籍编辑排印**：按密度档位与冷却窗口稀疏嵌入目标词，以微斜体（`-6°`）和亮度感知低对比小字自然区分（零打断视线的鲜艳药丸框），内建中文复合词/表字护盾与代码块隔离。
- **统一 FSRS-5 记忆调度与有限休眠自动苏醒**：底层全链路统一至 FSRS-5 幂律遗忘曲线；「太简单 · 暂缓复现」进入 `30–365` 天有限休眠，到期自动苏醒为 Stage 2 裸读轻检（显式永久隐藏绝不打扰），配合词库页按分级/词长/字母/已暂缓批量治理，**Room v1 零 Schema 迁移无损兼容**。
- **封闭代数状态机 `ReaderOverlayFsm`**：阅读器 8 个顶层覆盖态严格互斥（`activeCount <= 1`），阅读微收据对全部翻页/滑动/点空白/音量键事件永不阻塞，HUD 返回与干净阅读态系统返回直达书架。
- **离线确定性基底 + 隐私优先可选 BYOK AI**：
  - **Android / iOS**：默认 100% 离线零联网；用户按需配置 OpenAI / DeepSeek / Gemini 或本机回环 Ollama 后，可在查词卡触发 **`AI 语境精讲`**（经 `MixReadAiGateway` + 强制本地 `PiiRedactor` 脱敏 + 有界 LRU 缓存，断网无缝回退离线查词）。
  - **拥抱 AI 的 MV3 浏览器扩展**（Chrome / Edge / Firefox，纯 TypeScript，零 React/Vue）：三模式（Mode A 稀疏替换 / Mode B W3C `notranslate` + 沉浸式翻译协同桥 / Mode C 视口 PII 轻译），并原生集成 **`AI 语境精讲`**、**`AI 辅助稀疏选词`**、**`划词 AI 工具条`** 与 **`FSRS-5 网页词卡复习`**。
- **多阶核心词库 + 三大垂直领域词包**：内置 6 阶（`G1–G6`）核心词库（完整保留 267 个历史 ID 不可变契约）及面向程序员（`domain-tech`）、跨境电商（`domain-ecommerce`）与留学学术（`domain-academic`）的高信噪比离线垂直词包，支持 JSON v2 / CSV / TSV / TXT 导入导出（兼容 BCP-47 语言对）。
- **离线发音、纯色温护眼与公版阅读**：内置 153 条核心离线 `en-US` 发音（Public Domain LJ Speech）并严格隔离 `en-US` / `en-GB`；`6500K → 2700K` 纯色温护眼保持 OLED `#000000` 纯黑；内置 4 部维基文库公版名著（共 341 章），支持本地 TXT / EPUB 导入、粘贴微信公众号/网页链接直读与小说站智能探测。

---

## 三、数据与软件分离原则（Data vs. Software Separation Principle）

MixRead v3 在架构与工程门禁上严格区分**软件本体（代码/依赖/DEX/扩展脚本）**与**词库数据（`.json.gz` 词汇资产）**：

1. **词库文件（`.json.gz`）是语言数据，不是软件二进制膨胀**：绝不对词库总字节数或垂直领域词包施加诸如「`<= 200 KB`」或「`<= 35 KB`」之类的人为硬帽。
2. **数据质量的唯一评估维度**：所有内置与垂直词包仅按**真实阅读效果、释义与美式 IPA 音标准确性、全局零 ID 冲突、确定性 GZIP 头部（`1f 8b`）以及有界防炸弹解压安全（`MixReadGzipUtils.decompressBounded`）**进行校验。
3. **软件本体保持极致精简**：Android 端继续坚持 4 模块零循环净室架构、无臃肿 UI 框架、无统计 SDK；浏览器扩展坚持零 React/Vue 原生 DOM 运行时；词库数据则可随语言学质量打磨自由扩充，不被伪软件体积指标绑架。

---

## 四、形式化六边形架构（三端同构）

```mermaid
flowchart LR
    formal["formal/MixReadSpec (Lean 4.16.0)<br/>8 模块 · 27 条机检定理 · 零 sorry"]
    coreMixread[":core-mixread (纯 JVM)<br/>FSRS-5 / 端口与 PII 门控 / CSR 自动机 / 词包"]
    coreSource[":core-source (Android Lib)<br/>OkHttp / Jsoup / Rhino(MPL-2.0) / 公众号直读"]
    coreReader[":core-reader (Android Lib)<br/>120Hz 原生 Canvas / 锚点保真 / 色温护眼 / TTS"]
    app[":app (Android App)<br/>ReaderOverlayFsm / MixReadAiGateway / Room 8 表"]
    browser["extensions/mixread-browser (MV3)<br/>Mode A/B/C · AI 精讲/选词/工具条 · FSRS 词卡"]
    ios["ios/MixReadApp (SwiftUI / SwiftPM)<br/>MixReadCore 同构 · macos-15 验证"]

    formal -.->|机检不变量| coreMixread
    formal -.->|机检不变量| browser
    formal -.->|机检不变量| ios
    coreMixread --> coreReader
    coreMixread --> app
    coreSource --> app
    coreReader --> app
```

- **`:core-mixread`**：纯 Kotlin/JVM 零 Android 依赖；包含 CSR 扁平 Aho-Corasick、繁简镜像、复合词与表字护盾、ReDoS 静态防护、统一 FSRS-5 调度与有限休眠苏醒、`PiiRedactor` / `SafeRemoteTranslationGateway`、`MixReadGzipUtils.decompressBounded` 以及核心与垂直词包。
- **`:core-source`**：网络与规则解析层（`OkHttp`、`Jsoup`、`JsoupXpath`、`JsonPath`、`Hutool Crypto`、受限 MPL-2.0 `org.mozilla:rhino` 沙箱）、`UrlArticleExtractor`（微信公众号与网页正文提取）、`SmartNovelSourceDetector`、纯 JDK `ZipFile` 本地书解析与 4 部公版名著加载器。
- **`:core-reader`**：零 Compose 原生硬件加速阅读视图（覆盖 / 平移 / 仿真 / 滚动 4 种翻页物理）、并发 3 章预加载与重排锚点保真流水线、亮度感知小字对比度与纯色温护眼。
- **`:app`**：精简 Material 3 Compose 界面、8 态互斥 `ReaderOverlayFsm`、可选 BYOK `MixReadAiGateway`、Room v1 精确 8 表无损兼容、手动 DI 容器与三重校验应用内更新器。
- **`extensions/mixread-browser/`**：Chrome / Edge / Firefox MV3 扩展，纯 TypeScript 核心与 Lean 4 契约同构，提供三模式网页阅读与完整可选 AI 增强 + FSRS-5 网页词卡复习。
- **`ios/MixReadApp/`**：Swift 5.9+ SwiftUI + Swift Package 蓝图（零 CocoaPods），`MixReadCore` 与三端不变量 1:1 对齐；**诚实构建边界**：须在 macOS / GitHub Actions `macos-15` 上使用 Xcode 16+ 编译与运行 `swift test`。

---

## 五、文档索引

所有 `docs/` 下的设计文档与范式规范统一遵循 **[CC BY-SA 4.0](docs/LICENSE-DOCS)**：

| 文档 | 内容说明 |
| --- | --- |
| [V3-FORMAL-ARCHITECTURE.md](docs/mixread/V3-FORMAL-ARCHITECTURE.md) | **v3 形式化六边形架构规范**（8 模块 27 定理追踪表、数据与软件分离、AI 网关与三端边界） |
| [FSRS-MEMORY-MODEL.md](docs/mixread/FSRS-MEMORY-MODEL.md) | **FSRS-5 记忆调度与有限休眠模型**（数学曲线、到期自动苏醒与 Room v1 零迁移映射） |
| [DESIGN-PHILOSOPHY.md](docs/mixread/DESIGN-PHILOSOPHY.md) | 设计理念：双语对照悖论、五层第一性原理与双向阅读范式 |
| [REVIEW-MECHANISM.md](docs/mixread/REVIEW-MECHANISM.md) | 复习与巩固机制（信号分离、首答唯一调度与零惩罚轻复习） |
| [ANDROID-USE.md](docs/mixread/ANDROID-USE.md) | Android 端使用说明（v3 交互、有限休眠、可选 BYOK AI 语境精讲与书源） |
| [ANDROID-WORDPACKS.md](docs/mixread/ANDROID-WORDPACKS.md) | 词包结构规范（JSON v2 / CSV / TSV / TXT）与自定义词包说明 |
| [UPDATE-API.md](docs/mixread/UPDATE-API.md) | 公开更新清单 API、JSON Schema 与发版校验清单 |
| [CLOUD.md](docs/mixread/CLOUD.md) | 云端/本地构建与校验指南（含数据与软件分离门禁及历史检查点索引） |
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

Windows 宿主不含 Xcode/SwiftUI 工具链，iOS 端验证须在 macOS 15+ 环境执行 `swift test` 与 `xcodegen generate && xcodebuild build`，详见 [V3-FORMAL-ARCHITECTURE.md](docs/mixread/V3-FORMAL-ARCHITECTURE.md)。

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

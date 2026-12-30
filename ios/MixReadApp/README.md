# MixRead iOS（SwiftUI + Swift Package）

本目录是 **MixRead v3.3** 的 iOS 端原生代码库（`iOS 16+` / `Swift 5.9+`，零 CocoaPods / 零 WebView 膨胀），与 `formal/MixReadSpec/` 中的 12 个 Lean 4 形式化模块、Android 端及浏览器扩展保持 **1:1 同构设计**。

> **诚实构建边界声明**：本套代码在 **Windows** 主机上编写并完成了静态语法与契约审查，并通过 `.github/workflows/ios-ci.yml` 接入 GitHub Actions **`macos-15`** runner 自动执行 `swift build`、`swift test --verbose` 与 `swift build -c release` 验证。

## 目录结构

```text
ios/MixReadApp/
├── Package.swift                             # Swift 5.9+ 包清单（iOS 16+ / macOS 13+）
├── project.yml                               # XcodeGen 工程描述（io.mixread.reader.ios，v3.3.0）
├── Sources/MixReadCore/                      # 纯 Foundation 内核（零 UIKit/SwiftUI/WebKit 依赖）
│   ├── Fsrs5Scheduler.swift                  # FSRS-5 幂律遗忘曲线、30..365d 有限休眠、到期自动唤醒、补练不变性
│   ├── ReaderOverlayFsm.swift                # 9 态互斥阅读浮层 FSM（含护眼小憩间页、非阻塞小票、hudBack 直退、防并发串词）
│   ├── EyeRestReminderFsm.swift              # 翻页边界延迟护眼小憩 FSM（绝不页中打断、倒计时归零后才展示鼓励、非阻塞跳过）
│   ├── VocabAssessmentBank.swift             # 6 级 G1–G6 180 真词 + 45 伪词离线校准题库
│   ├── VocabSizeAssessmentEngine.swift       # Yes/No + 伪词猜词校正（fa >= 0.40 失效判定、<= 20,000 上界、1..6 推荐区间）
│   ├── PortContracts.swift                   # 50ms 本地神经 TTS 预算路由（TtsRouter）+ 全段语境复核门控（ContextualVettingGateway）
│   ├── FeedSubscriptionEngine.swift          # 纯 Foundation RSS 2.0 / Atom 1.0 / JSON Feed 解析、<link rel="alternate"> 探测、微信诚实边界、<= 15 篇 LRU 正文缓存
│   ├── AppUpdateChecker.swift                # 对齐 docs/update/official.json 的一键官方更新清单解析、versionCode 防降级与更新日志摘要
│   ├── MixReadAiGateway.swift                # 可选 BYOK/本地 Ollama 语境精讲网关（默认离线、强制 PII 脱敏、128 项 LRU）
│   ├── SparseMatcher.swift                   # O(N) Trie 非重叠匹配 + ProtectedSpan + 复合词/表字盾牌
│   ├── MixReadPorts.swift                    # 六边形端口 + PiiRedactor + SafeRemoteTranslationGateway
│   ├── UrlArticleExtractor.swift             # 微信公众号(#activity-name/#js_name/#js_content)与通用网页提取
│   ├── ReviewSessionFsm.swift                # 非阻塞阅读小票、hudBack 直退、+1 补练封顶、零惩罚跳过
│   ├── RelayoutPaginator.swift               # 字符锚点分页与重排保位（RelayoutAnchorPreservation）
│   ├── EyeCareColorTemp.swift                # 6500K→2700K 纯乘法色温（OLED 纯黑保真）+ WCAG 注音策略
│   └── StarterLexicon.swift                  # 离线内置词包（核心/技术/电商/学术）与公版示例文本
├── App/                                      # SwiftUI 原生阅读器界面（iOS 16+，零 WKWebView）
│   ├── MixReadApp.swift                      # @main 入口、状态存储（含订阅/缓存/词量/更新）、AVSpeechSynthesizer 严格口音隔离
│   ├── BookshelfView.swift                   # 书架网格 + 词汇量测算入口 + 一键官方更新公告 +「粘贴网址」对话框
│   ├── FeedSubscriptionsView.swift           # 双标签页「上游订阅 + 常读文档」、微信 RSS 桥接诚实提示、15 篇正文缓存
│   ├── VocabSizeTestView.swift               # 无泄密词汇量测算视图（快速 36 词 / 精准 75 词 + G1–G6 掌握度图 + 一键应用区间）
│   ├── EyeRestInterstitialView.swift         # 翻页边界柔和护眼小憩间页（呼吸倒计时环 + 归零鼓励卡片 + 非阻塞跳过）
│   ├── ReaderView.swift                      # -6° 微斜体 + 轻声小字注音 + 纯色温护眼 + 护眼小憩 + 锚点保位 + 暂缓复现
│   ├── WordpackManagerView.swift             # 词库排序（默认/按分级/按词长/按字母 A–Z/已暂缓）
│   └── StudyQuizView.swift                   # 原地揭晓 + +1 组末补练 + 按需展开原句 + 独立发音开关
└── Tests/MixReadCoreTests/
    └── MixReadCoreTests.swift                # 对应 12 个 Lean 4 模块定理的 41 项 XCTest 单元测试套件
```

## Lean 4 形式化定理 1:1 映射

| Lean 4 模块 / 定理 | Swift 实现 | XCTest 验证方法 |
|---|---|---|
| `FsrsMemory.lean`（5 定理） | `Fsrs5Scheduler` | `testFsrsRetrievabilityMonotoneDecreasing` 等 5 项 |
| `ReaderOverlayFsm.lean`（9 态互斥 + 非阻塞小票 + 护眼间页） | `ReaderOverlayFsm.reduce(_:_:)` | `testReaderOverlayFsmMutualExclusionNonBlockingReceiptAndHudBack`、`testReaderOverlayFsmNineStateEyeRestTransitionsAndRaceSafety` |
| `EyeRestFsm.lean`（边界延迟 + 倒计时归零鼓励 + 非阻塞跳过） | `EyeRestReminderFsm` | `testEyeRestNeverInterruptsMidPageAndTriggersStrictlyAtBoundary`、`testEyeRestEncouragementStrictlyAtCountdownZero`、`testEyeRestSkipIncrementsCounterAndResetsNonBlocking` |
| `VocabAssessment.lean`（猜词校正 + 高误报失效 + 20,000 上界 + 1..6 区间） | `VocabSizeAssessmentEngine` + `VocabAssessmentBank` | `testVocabAssessmentBankIntegrityAndDeterministicSession` 等 4 项 |
| `PortContracts.lean`（50ms TTS 路由 + 全段语境复核离线回退） | `TtsRouter` + `ContextualVettingGateway` | `testTtsRouterSelectsFastReadyPluginWithinBudget` 等 4 项 |
| `FeedSubscriptionSafety.lean`（安全协议 + 15 篇 LRU + 去重保已读 + 自动探测） | `FeedSubscriptionEngine` + `BoundedBodyCacheOrder` | `testFeedSubscriptionParsersRss2Atom1AndJsonFeed11` 等 5 项 |
| `AiGatewaySafety.lean`（PII 脱敏 + 回环校验 + 128 项 LRU + 离线回退） | `MixReadAiGateway` | `testAiGatewayPiiRedactionBeforeRemoteDispatchForOpenAiAndGemini` 等 3 项 |
| `HexagonalDag.lean` / `MatcherSafety.lean` / `ReviewSessionFsm.lean` / `RelayoutAnchor.lean` | `MixReadPorts` / `SparseMatcher` / `ReviewSessionFsm` / `RelayoutPaginator` | 对应全套单元测试 |
| `docs/update/official.json` 契约 | `AppUpdateChecker` | `testAppUpdateCheckerDecodesOfficialJsonSchema` 等 3 项 |

## 在 macOS 上构建与测试

### 1. 运行纯 Swift 核心包单测（无需 XcodeGen）

```bash
cd ios/MixReadApp
swift build
swift test --verbose
swift build -c release
```

### 2. 生成 Xcode 工程并在 iOS 模拟器构建 / 测试

```bash
cd ios/MixReadApp
brew install xcodegen
xcodegen generate
xcodebuild test \
  -project MixReadApp.xcodeproj \
  -scheme MixReadApp \
  -destination 'platform=iOS Simulator,name=iPhone 16'
```

### 3. GitHub Actions `macos-15` CI

仓库已内置 [`.github/workflows/ios-ci.yml`](../../.github/workflows/ios-ci.yml)，在推送到 `main` / `v3-formal`、发起 PR 或手动触发 `workflow_dispatch` 时自动在 **`macos-15`** runner 上运行 `swift build`、`swift test --verbose` 与 `swift build -c release`。

# MixRead iOS（SwiftUI + Swift Package）

本目录是 **MixRead v3** 的 iOS 端原生代码库（`iOS 16+` / `Swift 5.9+`，零 CocoaPods 膨胀），与 `formal/MixReadSpec/` 中的 Lean 4 形式化契约、Android 端及浏览器扩展保持 **1:1 同构设计**。

> **诚实构建边界声明**：本套代码在 **Windows** 主机上编写并完成了静态语法与契约审查。Windows 环境无法安装 Xcode 工具链，因此**尚未在 Windows 上运行 `swift test` 或 `xcodebuild`**；请在 macOS（本地或 GitHub Actions `macos-15` runner）上执行下文命令完成编译与单元测试验证。

## 目录结构

```text
ios/MixReadApp/
├── Package.swift                             # Swift 5.9+ 包清单（iOS 16+ / macOS 13+）
├── project.yml                               # XcodeGen 工程描述（io.mixread.reader.ios）
├── Sources/MixReadCore/                      # 纯 Foundation 内核（零 UIKit/SwiftUI 依赖）
│   ├── Fsrs5Scheduler.swift                  # FSRS-5 幂律遗忘曲线、30..365d 有限休眠、到期自动唤醒、补练不变性
│   ├── ReaderOverlayFsm.swift                # 8 态互斥阅读浮层 FSM（非阻塞小票、hudBack 直退、防并发串词）
│   ├── MixReadAiGateway.swift                # 可选 BYOK/本地 Ollama 语境精讲网关（默认离线、强制 PII 脱敏、128 项 LRU）
│   ├── SparseMatcher.swift                   # O(N) Trie 非重叠匹配 + ProtectedSpan + 复合词/表字盾牌
│   ├── MixReadPorts.swift                    # 六边形端口 + PiiRedactor + SafeRemoteTranslationGateway
│   ├── UrlArticleExtractor.swift             # 微信公众号(#activity-name/#js_name/#js_content)与通用网页提取
│   ├── ReviewSessionFsm.swift                # 非阻塞阅读小票、hudBack 直退、+1 补练封顶、零惩罚跳过
│   ├── RelayoutPaginator.swift               # 字符锚点分页与重排保位（RelayoutAnchorPreservation）
│   ├── EyeCareColorTemp.swift                # 6500K→2700K 纯乘法色温（OLED 纯黑保真）+ WCAG 注音策略
│   └── StarterLexicon.swift                  # 离线内置词包（核心/技术/电商/学术）与公版示例文本
├── App/                                      # SwiftUI 原生阅读器界面（iOS 16+）
│   ├── MixReadApp.swift                      # @main 入口、状态存储、AVSpeechSynthesizer 严格口音隔离
│   ├── BookshelfView.swift                   # 书架网格 + 「粘贴网址」公众号/文章直读对话框
│   ├── ReaderView.swift                      # -6° 微斜体 + 轻声小字注音 + 纯色温护眼 + 锚点保位 + 暂缓复现
│   ├── WordpackManagerView.swift             # 词库排序（默认/按分级/按词长/按字母 A–Z/已暂缓）
│   └── StudyQuizView.swift                   # 原地揭晓 + +1 组末补练 + 按需展开原句 + 独立发音开关
└── Tests/MixReadCoreTests/
    └── MixReadCoreTests.swift                # 对应 Lean 4 定理的 XCTest 单元测试套件
```

## Lean 4 形式化定理 1:1 映射

| Lean 4 定理 | Swift 实现 | XCTest 验证方法 |
|---|---|---|
| `retrievability_monotone_decreasing` | `Fsrs5Scheduler.retrievability` / `retrievabilityPermille` | `testFsrsRetrievabilityMonotoneDecreasing` |
| `easy_defer_finite_dormancy` | `Fsrs5Scheduler.deferAsTooEasy`（严格 `30...365` 天） | `testFsrsEasyDeferFiniteDormancy30To365Days` |
| `reinforcement_never_upgrades_mastery` | `Fsrs5Scheduler.review(..., isReinforcement: true)` | `testFsrsReinforcementNeverUpgradesMastery` |
| `floor_exclusion_reversible` | `Fsrs5Scheduler.setVisibility` + `restoreActive` | `testFsrsFloorExclusionReversible` |
| `dormant_word_wakes_on_expiry` / `easy_defer_eventually_wakes` | `Fsrs5Scheduler.shouldWakeDormant` + `wakeIfDormancyExpired` | `testFsrsShouldWakeDormantAndUserSuppressedNeverAutoWakes` |
| `overlay_mutual_exclusion` / `receipt_never_blocks_any_reading_event` / `hud_back_always_exits_to_bookshelf` / `system_back_from_clean_exits` / `invitation_banner_only_in_clean_reading` | `ReaderOverlayFsm.reduce(_:_:)` / `activeCount` / `canShowInvitationBanner` | `testReaderOverlayFsmMutualExclusionNonBlockingReceiptAndHudBack`、`testReaderOverlayFsmStaleTokenIdGuardForAsyncAiUpdate` |
| `remote_ai_dispatch_always_redacts_pii` / `ai_failure_never_blocks_reading` / `bounded_lru_cache_invariant` | `MixReadAiGateway` / `BoundedLruCache` / `isLoopbackURL` | `testAiGatewayPiiRedactionBeforeRemoteDispatchForOpenAiAndGemini`、`testAiGatewayLoopbackCheckAndOllamaLocalRouting`、`testAiGatewayBoundedLruCacheAndOfflineFallback` |
| `architecture_is_acyclic` / `core_independent_of_platforms` | `HexagonalModule.allowedDependency` | `testHexagonalArchitectureAcyclicAndCoreIndependent` |
| `remote_translation_requires_pii_redaction` | `PiiRedactor` + `SafeRemoteTranslationGateway` | `testPiiRedactorRoundtripAndGatewayNeverLeaksRawPii` |
| `selected_disjoint_and_sorted` / `selected_never_intersects_protected` / `selected_respects_cap` | `SparseMatcher.selectSpans` + `CompoundAndCodeShield` | `testSelectSpansDisjointSortedCapAndProtected`、`testSparseMatcherCompoundCourtesyAndCodeShields` |
| `receipt_non_blocking_universal` / `hud_back_exits_to_bookshelf` | `ReviewSessionFsm.stepState` | `testReceiptNonBlockingUniversalAndHudBackDirectExit` |
| `reinforcement_queue_bounded` / `skip_zero_penalty` | `StudyQuizSession` | `testReinforcementQueueBoundedAndSkipZeroPenalty` |
| `relayout_preserves_anchor` | `RelayoutPaginator.resolvePageForAnchor` | `testRelayoutPreservesAnchorAcrossFontAndDormancyChanges` |

## 在 macOS 上构建与测试

### 1. 运行纯 Swift 核心包单测（无需 XcodeGen）

```bash
cd ios/MixReadApp
swift test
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

如需在 Xcode 界面中直接运行到真机或模拟器：

```bash
open ios/MixReadApp/MixReadApp.xcodeproj
```

### 3. GitHub Actions `macos-15` CI 参考配置

可将以下作业添加到 `.github/workflows/ios-ci.yml`：

```yaml
name: iOS MixReadCore & App CI

on:
  push:
    paths: ['ios/MixReadApp/**']
  pull_request:
    paths: ['ios/MixReadApp/**']

jobs:
  ios-verify:
    runs-on: macos-15
    defaults:
      run:
        working-directory: ios/MixReadApp
    steps:
      - uses: actions/checkout@v4
      - name: Run MixReadCore SwiftPM unit tests
        run: swift test --enable-code-coverage
      - name: Install XcodeGen and generate Xcode project
        run: |
          brew install xcodegen
          xcodegen generate
      - name: Build iOS App for Simulator (unsigned)
        run: |
          xcodebuild build \
            -project MixReadApp.xcodeproj \
            -scheme MixReadApp \
            -destination 'generic/platform=iOS Simulator' \
            CODE_SIGNING_ALLOWED=NO
```

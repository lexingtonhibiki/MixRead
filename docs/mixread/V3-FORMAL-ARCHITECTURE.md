# MixRead v3 形式化架构规范（Formal-Verification Hexagonal Architecture）

> **许可协议**：CC BY-SA 4.0（详见 [../LICENSE-DOCS](../LICENSE-DOCS)）  
> **引用信息**：见仓库根目录 [CITATION.cff](../../CITATION.cff)  
> **前置阅读**：[DESIGN-PHILOSOPHY.md](DESIGN-PHILOSOPHY.md)（稀疏内嵌第一性原理）· [REVIEW-MECHANISM.md](REVIEW-MECHANISM.md)（信号分离与轻复习闭环）· [FSRS-MEMORY-MODEL.md](FSRS-MEMORY-MODEL.md)（FSRS-5 记忆与有限休眠模型）

---

## 0. 架构总纲

MixRead v3 不是对 v2 的零散补丁叠加，而是一次由**形式化不变量先行**驱动的跨端架构收敛：

1. **先证明再实现**：用零 Mathlib 依赖的纯 **Lean 4**（`formal/MixReadSpec/`）对架构无环性、PII 脱敏门控、非重叠匹配与保护区隔离、重排锚点保真、FSRS-5 有限休眠与补练安全、非阻塞阅读收据状态机及网页 `notranslate` 幂等性建立机检定理（零 `sorry`、零 `admit`、零自定义 `axiom`）。
2. **端口隔离、三端同构**：通过六边形端口与适配器（Hexagonal Ports & Adapters）把纯算法域与 Android / Browser / iOS 平台壳彻底解耦，确保同一条阅读心流原则在手机长篇阅读与桌面办公场景下具备完全一致的行为边界。
3. **离线确定性基底 + 隐私优先可选增强**：核心阅读与匹配链路坚持**零 LLM 依赖、O(N) 低 CPU、100% 本地离线可运行**；当用户显式开启浏览器按需轻译（Mode C）或 BYOK 语境注解时，强制经过本地 `PiiRedactor` 脱敏门控，杜绝原始敏感信息离开用户设备。

---

## 一、用户画像与核心阅读场景

MixRead v3 服务两类高度互补、均以「持续消耗真实长文」为核心日常的读者群体：

### 画像 ①：移动端中文长篇小说 / 微信公众号 / 工作资料阅读者

- **高频内容形态**：
  - 长篇网络小说、公版文学名著（内置 4 部维基文库公版名著共 341 章，及本地 TXT / EPUB 导入）；
  - **微信公众号长文**（`mp.weixin.qq.com` 粘贴网址直读，自动提取标题、公众号名与正文并清洗脚本/尾部二维码促销）及公开网页文章；
  - 行业研报、长篇技术专栏与个人工作资料。
- **核心诉求**：
  - 通勤、午休与睡前连续阅读 30–90 分钟，**心流绝不能被弹窗背词、炫目高亮或重排跳回第 1 页打断**；
  - 睡前 OLED 屏纯黑护眼与连续色温调节（`6500K → 2700K`，`#000000` 保持严格纯黑）；
  - **低门槛内容接入**：手机上复制一条公众号或网页链接粘贴即可直接阅读，或自动探测小说站目录/正文选择器生成可调试书源。
- **对应端与模式**：Android App（`:app` + `:core-reader` + `:core-source`）与 iOS App（`ios/MixReadApp`），主打 **模式 A（正向稀疏替换 `zh → target`）** + FSRS-5 有限休眠轻复习。

### 画像 ②：桌面办公族（三大高价值垂直场景）

桌面端用户每天在 Chrome / Edge / Firefox 中高强度阅读外文网页，但往往因为工作时效压力开启浏览器整页翻译或双语对照插件，陷入「只看中文译文行、高频外文词零记忆」的**双语对照悖论**。MixRead v3 桌面浏览器扩展面向三类核心职业场景提供垂直深度词包与三模式引擎：

| 垂直场景 | 典型阅读材料 | 痛点 | v3 垂直词包与高频目标词样例 |
| --- | --- | --- | --- |
| **程序员 · 技术文档** | 官方 Docs、API Reference、RFC、GitHub Issues/PR、工程架构博客 | 整页翻译把专业术语一起翻烂；普通划词/替换插件误改 `<code>`/`<pre>`、`camelCase` 与 URL | `domain-tech`（≥120 词）：`idempotent`、`backpressure`、`contention`、`reconcile`、`latency`、`invariant`、`observability`、`sharding`、`circuit breaker` |
| **跨境电商 · 选品与运营** | Amazon / Shopify Listing、海外竞品评论、供应链与物流合规文档 | 熟悉日常口语但反复卡在材质、履约、转化与售后专业表达，写作/选品词穷 | `domain-ecommerce`（≥100 词）：`ergonomic`、`breathable`、`fulfillment`、`chargeback`、`conversion`、`procurement`、`hypoallergenic`、`merchandising`、`tariff` |
| **留学生 · 论文与学术写作** | arXiv / IEEE / ACM / Nature 网页文献、导师批注与学术讨论 | 读懂大意却记不住高频学术论证动词与限定词，写论文时只能退回基础词 | `domain-academic`（≥100 词）：`mitigate`、`corroborate`、`ubiquitous`、`discrepancy`、`empirical`、`substantiate`、`paradigm`、`rigorous`、`extrapolate` |

> **词包叠架构设计**：上述三大垂直领域词包（`domain-tech.json.gz` / `domain-ecommerce.json.gz` / `domain-academic.json.gz`，总压缩体积 `<= 35 KB`，100% 本地离线内置）与内置 6 阶 5,877 词核心词库正交共存，支持在 Android、浏览器扩展与 iOS 端按需勾选叠加，零 ID 冲突且严格保留 267 条历史旧词条 ID 不可变契约。

---

## 二、竞品对照与正交护城河（实事求是）

MixRead 不做「贬低同行」式营销，而是从第一性原理出发，客观承认现有成熟产品的优势生态，明确界定 MixRead 的**正交护城河**（互补生态位）：

### 1. 关键参照产品分析

- **Diglot Weave（1968, Robbins Burling）**：最早系统提出在母语叙事文本中逐步织入目标语词汇的语言学教学范式，是 MixRead 的直接思想先驱。其局限在于早期仅依赖静态人工改写教材，无法自动处理真实动态中文网页/长篇网文中的词边界保护、复合词误拆、冷却配额与个性化记忆衰减。
- **Toucan**：现代浏览器「母语网页内嵌替换」的开创性产品，验证了碎片浏览中自然曝光外语词的产品假设。但 Toucan 偏向英语母语者学欧语系的通用场景，对中文复杂语素边界、表字人名/固定搭配防护、英文文档反向留词不译以及移动离线长篇阅读引擎并未做底层深耕。
- **WordDrip**：同样切入网页内嵌替换，但在长文阅读心流上暴露出两类典型工程痛点：
  1. **鲜艳蓝色药丸框（high-saturation pill badge）**：高饱和色块与圆角边框在正文行间制造强烈的视觉中断（saccade interruption），把流畅的文字阅读打碎成一个个「待点击按钮」；
  2. **词组拆词与语境误伤**：面对中文复合词或专名时容易发生局部拆词替换（如把 `水平` 中的 `水`、`出口` 中的 `出` 或古典表字 `字长生` 中的 `长生` 错误切出替换），破坏原句语义。MixRead 在内核级通过 `MixReadCompoundShield` + `ProtectedSpan` 从根源拦截。
- **Read Frog（陪读蛙）**：**必须实事求是承认其已建立起的强大产品优势**——累计 **24 万+ 安装、2 万+ 周活**，拥有成熟的 AI 精读工作台、双语对照、PDF 与学术网页深度解析以及活跃的用户社区，是重度 AI 辅助精读与深度学习工作流的优秀代表。MixRead 不试图在「重型 AI 精读工作台」赛道与其正面内卷，而是精准切入与其完全正交的**「零打扰长文心流 + 确定性离线基底」**生态位（用户完全可以精读论文用 Read Frog，日常读网文/公众号/高速浏览技术文档用 MixRead，甚至用 MixRead Mode B 协同双语翻译）。
- **Fluent Tab**：以浏览器新标签页与轻量高频触发切入，上手成本极低，但缺乏长篇连续阅读下的跨单元冷却窗口、四阶段脚手架衰减与多端一致的 FSRS-5 记忆调度。
- **Open Immersive Translate**：开源沉浸式翻译领域的重要标杆，其 **BYOK（自带密钥）多模型适配**与**本地隐私脱敏**架构思想极具参考价值。MixRead v3 明确致敬并借鉴了这一设计哲学，将其进一步收敛为经 Lean 4 形式化证明的 `PiiRedactor` + `SafeRemoteTranslationGateway` 强类型门控，且严格限定为可选增强能力。
- **OWT（轻量网页单词翻译类方案）**：注重低侵入与轻量体验，但普遍缺乏形式化不变量保障、英文文档 `notranslate` 协同桥、FSRS-5 有限休眠闭环以及 Android/iOS 原生离线阅读器。
- **Glint**：通过网页高亮与渐进提示辅助外语浏览；MixRead 在此维度上更强调**唯一阅读主干流、去装饰的书籍编辑排印**以及从阅读到微复习的一体化离线闭环。

### 2. 多维能力对比矩阵

| 维度 | Diglot Weave (1968) | Toucan / WordDrip | Read Frog（陪读蛙） | Open Immersive Translate | **MixRead v3** |
| --- | --- | --- | --- | --- | --- |
| **核心定位** | 静态教材教学法 | 网页内嵌换词 | 重度 AI / PDF 精读工作台（24 万+ 安装、2 万周活） | 开源 BYOK 双语沉浸翻译 | **低阻力稀疏内嵌心流阅读 + 形式化内核** |
| **基础阅读 CPU / 延迟** | 静态无算力 | 轻—中 | 依赖 AI/LLM 推理与较重前端栈 | 依赖翻译/LLM 接口 | **零 LLM 确定性 O(N)**（Android `2.36 ms`/万字，扩展 `< 3 ms`、`< 150 KB`） |
| **排印风格** | 纸书排版 | WordDrip 鲜艳蓝色药丸框打断停顿 | 双语对照 / AI 侧栏工作台 | 双语段落对照 | **微斜体 `-6°` + 继承 `currentColor` 低对比小字，零药丸框** |
| **浏览交互哲学** | 直接读 | 多依赖悬停看释义 | 主动精读/AI 问答 | 扫读双语 | **视线先行、不悬停可细读**（余光小字兜底，悬停/点查仅展开深信息） |
| **英文技术文档协同** | 无 | 弱 | 双语 / AI 精读 | 整页双语翻译 | **W3C `notranslate` + `ImmersiveTranslateBridge`（Mode B）+ 视口 PII 轻译（Mode C）** |
| **移动端离线长篇阅读** | 纸书 | 无 | 非主战场 | 非主战场 | **120Hz 原生 Canvas + 纯色温 OLED 护眼 + 公众号/网页直读 + TXT/EPUB** |
| **记忆调度与防误伤** | 人工固定 | 简单词表/存在拆词风险 | AI 辅助记忆 | 无内建词汇间隔调度 | **FSRS-5 有限休眠（30–365 天）+ Lean 4 机检不变量 + 复合词/代码护盾** |

### 3. MixRead v3 的六大正交护城河

1. **零 LLM 确定性 O(N) 低 CPU 基底**：不把用户的每一次滚屏、翻页绑定到云端大模型 API 延迟或 Token 账单；核心匹配基于确定性扁平 Aho-Corasick / Trie，断网照常满速运行。
2. **微斜体 `-6°` + 低对比小字编辑排印**：用出版物级的微斜体（`skewX(-6deg)` / 可切换真斜体）配合 WCAG 亮度感知低对比小字（深底直设 `0.76f / 0.55f`，禁二次 alpha 叠乘）区分外文词，彻底告别打断视线的鲜艳蓝色药丸框。
3. **视线先行的不悬停可细读体验**：读者眼球沿着唯一阅读主干流自然推进即可同时完成「目标词形暴露 + 余光小字理解」，无需像查字典一样反复挪动鼠标悬停；只有真正想听音标发音、看 FSRS 稳定度或点「太简单 · 暂缓复现」时才交互。
4. **W3C `notranslate` + 沉浸式翻译协同桥**：面对英文技术文档，不仅兼容 Chrome / Edge 原生整页翻译，更内置 `ImmersiveTranslateBridge`（监听 `.immersive-translate-target-inner` / `[data-immersive-translate-walked]` + `requestIdleCallback` 防抖 + 幂等守卫），避免双包裹与 CPU 抖动。
5. **纯离线长篇网文 / 公众号直读**：在手机端提供 120Hz 硬件加速阅读视图、纯色温护眼、3 章并发预加载、粘贴微信公众号/网页直读与小说站智能探测，让每天 1 小时通勤/睡前阅读成为高频自然曝光主阵地。
6. **垂直领域深度词包**：内置面向程序员、跨境电商与留学学术写作的三大离线高信噪比垂直词包，且全端共享开放 JSON v2 / CSV / TSV / TXT 自定义词包协议。

---

## 三、六边形端口与适配器规范（Hexagonal Architecture）

MixRead v3 严格按照 **4 层无环有向图（DAG）** 组织依赖方向，并由 `HexagonalDag.lean` 机检验证：**内层永不反向依赖任何平台壳**。

```mermaid
flowchart TD
    subgraph L3["Rank 3 - 平台适配器与 UI 层 (Platforms)"]
        PA["PlatformAndroid: :core-source / :core-reader / :app"]
        PB["PlatformBrowser: extensions/mixread-browser MV3"]
        PI["PlatformIos: ios/MixReadApp SwiftUI"]
    end

    subgraph L2["Rank 2 - 端口契约与隐私门控层 (CorePorts)"]
        PORTS["CorePorts: Translation / Tts / ContentExtractor / Lexicon / MemoryScheduler"]
        GW["SafeRemoteTranslationGateway (强制 PiiRedactor 本地脱敏与还原)"]
        PORTS --- GW
    end

    subgraph L1["Rank 1 - 纯算法内核层 (Pure Core)"]
        CL["CoreLexicon (6 阶核心 + 3 垂直词包)"]
        CF["CoreFsrs (FSRS-5 遗忘与有限休眠)"]
        CM["CoreMatcher (O(N) 自动机 + 复合词与代码护盾)"]
        CE["CoreExtractor (公众号与文章结构抽象)"]
    end

    subgraph L0["Rank 0 - 领域值对象层 (CoreDomain)"]
        CD["CoreDomain: LanguagePair / LexicalTier(1..6) / TextSpan / WordVisibilityStatus"]
    end

    PA --> PORTS
    PB --> PORTS
    PI --> PORTS
    PA --> CL
    PA --> CF
    PA --> CM
    PB --> CL
    PB --> CF
    PB --> CM
    PI --> CL
    PI --> CF
    PI --> CM
    PORTS --> CL
    PORTS --> CF
    PORTS --> CM
    PORTS --> CE
    CL --> CD
    CF --> CD
    CM --> CD
    CE --> CD
```

### 核心领域值对象与端口契约明细

| 契约 / 端口 | 职责与冻结语义 | 多端适配器实现 |
| --- | --- | --- |
| **`LanguagePair(source, target)`** | 通用 BCP-47 两两语言对值对象（如 `zh→en`、`en→ja`、`ja→zh`）。当前重点打磨 `zh→en`，但词包 Schema、匹配边界守卫、TTS 路由与 FSRS 状态均按 `(source, target)` 参数化，**结构上零阻碍扩展至 `en↔ja↔zh` 及任意语言对**。 | Kotlin `io.mixread.core.ports.LanguagePair`；TS `src/core/types.ts`；Swift `MixReadPorts.swift` |
| **`LexicalTier(1..6)`** | 通用 6 阶词汇难度标尺（`1` 最基础高频 → `6` 高阶专业/学术），与具体国家考试名解耦；支撑全局门槛过滤（`vocabFloor`）与词库管理页「按分级」排序。 | Kotlin `LexicalTier`（映射内置 5,877 词 `G1–G6` 及垂直词包）；TS `LexicalTier`；Swift `LexicalTier` |
| **`TranslationPort` + 强制 `PiiRedactor`（`SafeRemoteTranslationGateway`）** | `TranslationPort` 抽象本地/远端翻译引擎（`providerId`、`isLocal`、`translate(request)`）。`PiiRedactor` 在本地正则捕获邮箱、国内/国际手机号、13–19 位银行卡号、密钥/API Token（`sk-...`、`ghp_...`、`github_pat_...`、`AIza...`）并替换为可逆占位符 `[[MIXREAD_PII_i]]`。**`SafeRemoteTranslationGateway` 是所有 `isLocal == false` 远程调用的唯一合法出站门控**：出站前必先 `redact()`，回包后再 `restore()`，确保原始 PII 永不离端。 | Kotlin `MixReadPorts.kt`；Browser `src/core/piiRedactor.ts` + `src/core/ports.ts`（Google Free / Chrome Built-in AI `window.translation` / BYOK OpenAI·DeepSeek·Anthropic·Gemini / 本机 Ollama 回环）；Swift `MixReadPorts.swift` |
| **`TtsPort`** | 本地离线优先语音接口（`providerId`、`isLocal`、`supportedLocales`、`speak(text, locale, rate)`）。默认 100% 走离线音频/系统引擎并严格隔离 `en-US` 与 `en-GB`（`en-GB` 绝不回退内置 `en-US` MP3）；同时预留可选云端/BYOK TTS 适配器槽位，未显式配置绝不静默联网。 | Android `MixReadSpeech` / `MixReadSpeechPolicy`（153 条离线 MP3 + 系统离线 TTS）；Browser Web Speech API + 可选 BYOK TTS Hook；iOS `AVSpeechSynthesizer` |
| **`ContentExtractorPort`** | 将外部网页或粘贴网址规整为离线可读 `ExtractedDocument` / `ExtractedWebArticle`：① 识别 `mp.weixin.qq.com` 微信公众号文章（提取 `#activity-name`、`#js_name`/`.rich_media_meta_nickname`、`#js_content` 并清洗脚本、样式与尾部二维码促销）；② 通用 Readability 正文打分（移除导航/侧栏/评论/广告，按字数、标点密度与链接密度惩罚选取正文）；③ 小说站智能探测（`SmartNovelSourceDetector` 自动识别目录容器与正文选择器并生成可调试 `BookSource`）。 | Android `:core-source` `UrlArticleExtractor` + `SmartNovelSourceDetector`；iOS `MixReadCore/UrlArticleExtractor.swift`（纯 Foundation 零外部依赖） |
| **`LexiconPort`** | 统一词库加载、合并、优先级覆盖（用户规则 > 用户词包 > 垂直词包 > 核心内置）与 ReDoS 静态安全校验；支持 JSON v2 / CSV / TSV / TXT 导入导出。 | Android `MixReadLexicon` + `MixReadCustomPackParser`；Browser `src/core/lexicon.ts`；iOS `MixReadCore` |
| **`MemorySchedulerPort`（FSRS-5）** | 统一间隔重复与有限休眠调度接口，暴露 `retrievability`、`review(..., isReinforcement)`、`deferAsTooEasy`、`dormancyDaysRemaining`；数学细节见 [FSRS-MEMORY-MODEL.md](FSRS-MEMORY-MODEL.md)。 | Kotlin `Fsrs5Scheduler.kt`；TS `src/core/fsrs5.ts`；Swift `Fsrs5Scheduler.swift` |

---

## 四、穷举业务状态机与 Lean 4 形式化定理追踪表

### 1. 远程翻译 PII 脱敏门控状态机（`HexagonalDag.lean`）

```mermaid
stateDiagram-v2
    [*] --> Raw: "用户输入/网页原文"
    Raw --> Redacted: "RedactPii（本地 PiiRedactor 脱敏）"
    Redacted --> DispatchedRemote: "SendRemote（经 SafeRemoteTranslationGateway 出站）"
    DispatchedRemote --> Restored: "RestorePii（本地还原占位符）"
    Restored --> [*]
```

> **核心不变量**：`Raw` 状态不存在通往 `DispatchedRemote` 的转移边；Lean 4 定理 `remote_translation_requires_pii_redaction` 机检证明所有可达的 `DispatchedRemote` 状态必满足 `piiRedacted = true`。

### 2. 阅读与轻复习生命周期状态机（`ReviewSessionFsm.lean`）

```mermaid
stateDiagram-v2
    [*] --> Reading
    Reading --> QuietPending: "深夜护眼色温 <= 3500K 达阈值"
    Reading --> Invited: "有效前台静读达 30 分钟"
    Reading --> ExitedToBookshelf: "hudBack / exitToBookshelf"
    QuietPending --> Receipt: "退回书架时展示今夜小结"
    Invited --> Reading: "翻 2 页 / 12s 自动淡出 / skip（零惩罚）"
    Invited --> Reviewing: "acceptInvite（进入 3–5 题轻回顾）"
    Invited --> ExitedToBookshelf: "hudBack（直返书架，不困在菜单）"
    Reviewing --> Reviewing: "hitAnswer / missAnswer（单词最多 +1 次组末补练）"
    Reviewing --> Receipt: "completeReview / skip（零惩罚）"
    Receipt --> Reading: "pageTurn / blankTap / tokenTap / swipe / volumeKey（全域非阻塞退场）"
    Receipt --> ExitedToBookshelf: "hudBack / exitToBookshelf"
    ExitedToBookshelf --> [*]
```

### 3. Lean 4 形式化定理全量追踪表（6 模块 · 17 条核心定理 + 补充引理）

形式化规范工程位于 `formal/MixReadSpec/`，基于纯 Lean 4 核心库（`Init` / `Nat` / `List` / `Bool` / `Option` / `Prop`，**零 Mathlib 依赖**，秒级完成 `lake build`），严守 **零 `sorry` · 零 `admit` · 零自定义 `axiom`**，并通过根入口 `formal/MixReadSpec/MixReadSpec.lean` 的 `#print axioms` 输出公理足迹审计。

| # | Lean 4 模块（`formal/MixReadSpec/MixReadSpec/`） | 定理名称 | 形式化不变量语义 | Android（Kotlin）实现与单测 | Browser（TypeScript）实现与单测 | iOS（Swift）实现与单测 |
| --- | --- | --- | --- | --- | --- | --- |
| 1 | `HexagonalDag.lean` | `architecture_is_acyclic` | 模块依赖传递闭包无环（`∀ m, ¬ Path m m`） | `settings.gradle.kts` 四模块单向 DAG；`:core-mixread` 零 Android 依赖 | `src/core/*` 单向被 `src/content/*`、`src/popup/*`、`src/options/*` 依赖 | `Package.swift` `MixReadCore` 零 UIKit/SwiftUI 依赖 |
| 2 | `HexagonalDag.lean` | `core_independent_of_platforms` | 任意 Core 层模块永不依赖 Platform 层模块 | `core-mixread/build.gradle.kts`（纯 JVM 插件） | `extensions/mixread-browser/src/core/`（纯 TS，可脱离 DOM 在 Node/Vitest 运行） | `ios/MixReadApp/Sources/MixReadCore/`（纯 Foundation，可脱离 UI 运行） |
| 3 | `HexagonalDag.lean` | `remote_translation_requires_pii_redaction` | 任意可达的远端翻译出站状态均已完成本地 PII 脱敏 | `core-mixread/.../ports/MixReadPorts.kt`（`SafeRemoteTranslationGateway`）<br/>单测：`MixReadPortsTest.kt` | `src/core/piiRedactor.ts` + `src/core/ports.ts`<br/>单测：`tests/*.test.ts`（PII roundtrip & gateway guard） | `Sources/MixReadCore/MixReadPorts.swift`<br/>单测：`MixReadCoreTests.swift` |
| 4 | `MatcherSafety.lean` | `selected_disjoint_and_sorted` | 贪心选词结果严格有序且满足两两不重叠与最小间距 `a.stop + minGap ≤ b.start` | `MixReadCompiledMatcher.kt` + `MixReadChapterPlanner.kt`<br/>单测：`MixReadEngineTest.kt` | `src/core/matcher.ts`<br/>单测：`tests/*.test.ts` | `Sources/MixReadCore/SparseMatcher.swift`<br/>单测：`MixReadCoreTests.swift` |
| 5 | `MatcherSafety.lean` | `selected_never_intersects_protected` | 选中替换区间与任意受保护区间（引号/复合词/表字/代码块/URL）严格不相交 | `MixReadCompoundShield.kt` + `MixReadQuoteScanner.kt`<br/>单测：`MixReadEngineTest.kt`、`MixReadPortsTest.kt` | `src/core/matcher.ts`（`ProtectedSpan` + 中文复合词/表字护盾）<br/>单测：`tests/*.test.ts` | `Sources/MixReadCore/SparseMatcher.swift`<br/>单测：`MixReadCoreTests.swift` |
| 6 | `MatcherSafety.lean` | `selected_respects_cap` | 单单元最终替换词数严格不超密度上限 `length ≤ cap` | `MixReadDensityPolicy.kt` + `MixReadChapterPlanner.kt`<br/>单测：`MixReadEngineTest.kt` | `src/core/matcher.ts`<br/>单测：`tests/*.test.ts` | `Sources/MixReadCore/SparseMatcher.swift`<br/>单测：`MixReadCoreTests.swift` |
| 7 | `RelayoutAnchor.lean` | `relayout_preserves_anchor` | 对任意合法无空洞分页与有效偏移 `anchor < totalLen`，重排解析页码必命中包含 `anchor` 的页（根治「暂缓/调字号跳回第 1 页」缺陷） | `ChapterWindowPipeline.kt` + `ReaderActivity.kt`<br/>单测：`RelayoutAnchorPreservationTest.kt` | N/A（流式 DOM 原位变更不分页） | `App/ReaderView.swift`（`anchorCharOffset` 保真）<br/>单测：`MixReadCoreTests.swift` |
| 8 | `FsrsMemory.lean` | `easy_defer_finite_dormancy` | 「太简单 · 暂缓复现」必置状态为 `.dormant` 且休眠间隔严格落于 `[30, 365]` 天（绝非永久删除） | `Fsrs5Scheduler.kt` + `ReaderActivity.kt`<br/>单测：`Fsrs5SchedulerTest.kt` | `src/core/fsrs5.ts` + `src/content/hoverCard.ts`<br/>单测：`tests/*.test.ts` | `Sources/MixReadCore/Fsrs5Scheduler.swift`<br/>单测：`MixReadCoreTests.swift` |
| 9 | `FsrsMemory.lean` | `reinforcement_never_upgrades_mastery` | `isReinforcement = true` 的组末补练恒等返回原记忆状态，绝不洗白首错或抬高连对/稳定性 | `Fsrs5Scheduler.kt` + `MixReadReviewPolicy.kt`<br/>单测：`Fsrs5SchedulerTest.kt`、`MixReadReviewPolicyTest.kt` | `src/core/fsrs5.ts`<br/>单测：`tests/*.test.ts` | `Sources/MixReadCore/Fsrs5Scheduler.swift`<br/>单测：`MixReadCoreTests.swift` |
| 10 | `FsrsMemory.lean` | `floor_exclusion_reversible` | 词库门槛屏蔽（`.floorExcluded`）后恢复 `.active` 完整保留历史 `stabilityDays` / `difficulty` / `streak` | `Fsrs5Scheduler.kt` + `MixReadPackPreviewSheet.kt`<br/>单测：`Fsrs5SchedulerTest.kt` | `src/core/fsrs5.ts` + `src/options/options.ts`<br/>单测：`tests/*.test.ts` | `Sources/MixReadCore/Fsrs5Scheduler.swift` + `WordpackManagerView.swift`<br/>单测：`MixReadCoreTests.swift` |
| 11 | `FsrsMemory.lean` | `retrievability_monotone_decreasing` | 对任意 `S > 0` 与 `t₁ ≤ t₂`，回忆概率单调非增（遗忘曲线无反常回升） | `Fsrs5Scheduler.kt`（FSRS-5 幂律曲线）<br/>单测：`Fsrs5SchedulerTest.kt` | `src/core/fsrs5.ts`<br/>单测：`tests/*.test.ts` | `Sources/MixReadCore/Fsrs5Scheduler.swift`<br/>单测：`MixReadCoreTests.swift` |
| 12 | `ReviewSessionFsm.lean` | `receipt_non_blocking_universal` | 任意阅读/导航事件（翻页、点空白、点词、滑动、音量键）均可即时关闭微收据，绝不锁屏阻断 | `ReaderActivity.kt` + `MixReadReaderOverlays.kt`<br/>单测：`AppE2eContractTest.kt` | N/A（网页无模态阅读收据） | `Sources/MixReadCore/ReviewSessionFsm.swift` + `ReaderView.swift`<br/>单测：`MixReadCoreTests.swift` |
| 13 | `ReviewSessionFsm.lean` | `hud_back_exits_to_bookshelf` | 阅读态与邀请态下点击 HUD 返回按钮直达书架，不陷入多层幽灵菜单 | `ReaderActivity.kt`<br/>单测：`AppE2eContractTest.kt` | N/A | `Sources/MixReadCore/ReviewSessionFsm.swift`<br/>单测：`MixReadCoreTests.swift` |
| 14 | `ReviewSessionFsm.lean` | `reinforcement_queue_bounded` | 单轮补练总题量严格有界：`initialSize + reinforcedCount ≤ 2 * initialSize`（杜绝无限补练死循环） | `MixReadReviewPolicy.kt` + `StudySwipeQuizEngine.kt`<br/>单测：`MixReadReviewPolicyTest.kt`、`StudySwipeQuizEngineTest.kt` | N/A（按需卡片单次巩固） | `Sources/MixReadCore/ReviewSessionFsm.swift` + `StudyQuizView.swift`<br/>单测：`MixReadCoreTests.swift` |
| 15 | `ReviewSessionFsm.lean` | `skip_zero_penalty` | 跳过/退出复习绝不修改任何未答词的记忆状态（绝对零惩罚） | `MixReadSessionTracker.kt` + `StudySwipeQuizEngine.kt`<br/>单测：`MixReadSessionTrackerTest.kt`、`StudySwipeQuizEngineTest.kt` | `src/core/fsrs5.ts`（忽略不改状态） | `Sources/MixReadCore/ReviewSessionFsm.swift`<br/>单测：`MixReadCoreTests.swift` |
| 16 | `DualModeWeb.lean` | `code_nodes_invariant` | 代码块与交互节点（`CODE`/`PRE`/`KBD`/`SAMP`/`INPUT`/`TEXTAREA`/`SVG`/`MATH`/`contenteditable`）在 A/B/C 三模式下严格保持原样不动 | N/A（纯文本章节引擎） | `src/content/processor.ts` + `src/core/matcher.ts`<br/>单测：`tests/*.test.ts` | N/A |
| 17 | `DualModeWeb.lean` | `notranslate_wrap_idempotent` | Mode B `notranslate` 包裹满足严格幂等 `applyKeep(applyKeep(n)) = applyKeep(n)`，配合 `MutationObserver` 绝不双包裹 | N/A | `src/content/processor.ts`（`ImmersiveTranslateBridge`）<br/>单测：`tests/*.test.ts` | N/A |

> **补充引理**：`DualModeWeb.lean` 同时证明了 `process_list_preserves_length`（`(nodes.map (processNode mode)).length = nodes.length`），保证对节点列表的批量扫描不会增删或丢失文档节点结构。

---

## 五、三端目录与诚实构建边界

### 1. 仓库目录总览

```text
MixRead/
├── formal/MixReadSpec/                  # Lean 4 形式化规范工程（零 Mathlib，纯 Init 内核）
│   ├── lakefile.toml                    # MixReadSpec 包声明
│   ├── lean-toolchain                   # 锁定 Lean 4 工具链版本
│   ├── MixReadSpec.lean                 # 根模块入口 + #print axioms 公理足迹审计
│   └── MixReadSpec/                     # 6 个机检模块（HexagonalDag / MatcherSafety / RelayoutAnchor / FsrsMemory / ReviewSessionFsm / DualModeWeb）
├── core-mixread/                        # Android 纯 JVM 领域内核（FSRS-5 / Ports / Aho-Corasick / CompoundShield / 6 阶+3 垂直词包）
├── core-source/                         # Android 数据源层（OkHttp / Jsoup / MIT Rhino 1.8.1 沙箱 / UrlArticleExtractor / SmartNovelSourceDetector / 本地书与公版名著）
├── core-reader/                         # Android 阅读渲染引擎（120Hz 原生 Canvas / 色温护眼 / ChapterWindowPipeline 锚点保真 / 离线 TTS）
├── app/                                 # Android Material 3 应用壳（Room v1 8 表无损兼容 / 粘贴网址直读 / 词库 5 维排序 / 轻复习与微收据）
├── extensions/mixread-browser/          # MV3 浏览器扩展（Chrome / Edge / Firefox；纯 TS + esbuild + Vitest，< 150 KB 产物，零 React/Vue）
│   ├── manifest.json                    # MV3 + browser_specific_settings.gecko
│   ├── src/core/                        # 与 Lean 4 同构的纯核心（types / matcher / fsrs5 / piiRedactor / ports / lexicon）
│   ├── src/content/                     # Mode A/B/C 处理器、ImmersiveTranslateBridge、零 innerHTML 悬停卡、微斜体编辑排印 CSS
│   ├── src/background/ · popup/ · options/
│   └── tests/                           # Vitest 单元测试套件
├── ios/MixReadApp/                      # iOS SwiftUI + Swift Package（零 CocoaPods，io.mixread.reader.ios）
│   ├── Package.swift · project.yml      # Swift 5.9+（iOS 16+ / macOS 13+）+ XcodeGen 描述
│   ├── Sources/MixReadCore/             # 纯 Swift 核心（Fsrs5Scheduler / SparseMatcher / MixReadPorts / UrlArticleExtractor / ReviewSessionFsm）
│   ├── App/                             # SwiftUI 视图（BookshelfView / ReaderView / WordpackManagerView / StudyQuizView）
│   └── Tests/MixReadCoreTests/          # XCTest 不变量单测
├── tools/                               # 词包构建脚本（build-mixread-wordpacks.py / build-vertical-packs.py）与测试工具
├── docs/                                # 架构与设计文档（统一 CC BY-SA 4.0，见 docs/LICENSE-DOCS）
├── CITATION.cff                         # 学术与工程引用元数据（CFF 1.2.0）
└── LICENSE                              # 源代码许可文件（v2 既有 MIT；v3 公开前最终协议见第六节）
```

### 2. 各端验证命令与诚实构建边界（Honest Build Boundary）

| 目标子系统 | Windows 本机可执行验证 | 验证命令 | 诚实边界说明 |
| --- | --- | --- | --- |
| **Lean 4 形式化证明**（`formal/MixReadSpec/`） | **可完整验证** | `lake build`（在 `formal/MixReadSpec/` 下，依赖已配置的 `elan` 工具链） | 全机检通过即代表 6 模块 17+ 定理零 `sorry` 成立 |
| **Android 4 模块**（`:core-mixread` / `:core-source` / `:core-reader` / `:app`） | **可完整验证** | `.\gradlew.bat :core-mixread:test :core-source:testDebugUnitTest :core-reader:testDebugUnitTest :app:testDebugUnitTest` | 需要 JDK 21 与 Android SDK `platforms;android-37.1`；Release 签名密钥存放在仓库之外 |
| **Browser Extension**（`extensions/mixread-browser/`） | **可完整验证** | `npm test` 与 `npm run build`（产出 Chrome/Edge/Firefox 可加载 `dist/`） | 完整覆盖核心算法与 DOM 桥接单元测试；真实商店打包审核需目标浏览器加载实测 |
| **iOS App**（`ios/MixReadApp/`） | **无法在 Windows 本机编译或运行测试** | 须在 **macOS** 或 **GitHub Actions `macos-15`** 执行（见下） | **明确声明**：Windows 平台不存在 Apple Xcode、`xcodebuild` 与 iOS SwiftUI/UIKit SDK，本机绝不宣称已完成 iOS 编译通过；仅保证源码与 Lean 4 契约及 Swift 5.9+ 语法规范对齐 |

#### iOS macOS 本机与 GitHub Actions `macos-15` 验证指南

在 macOS 15+（安装 Xcode 16+ 与 [XcodeGen](https://github.com/yonaskolb/XcodeGen)）环境下执行：

```bash
cd ios/MixReadApp

# 1. 运行纯 Swift 核心层 XCTest（覆盖 FSRS-5、PII 脱敏、匹配护盾、公众号提取、复习 FSM）
swift test

# 2. 从 project.yml 生成 Xcode 工程并运行 iOS 模拟器测试/构建
xcodegen generate
xcodebuild build \
  -project MixReadApp.xcodeproj \
  -scheme MixReadApp \
  -destination 'generic/platform=iOS Simulator' \
  CODE_SIGNING_ALLOWED=NO
```

GitHub Actions 推荐配置（`runs-on: macos-15`）：

```yaml
jobs:
  ios-verify:
    runs-on: macos-15
    steps:
      - uses: actions/checkout@v4
      - name: Run MixReadCore SwiftPM tests
        working-directory: ios/MixReadApp
        run: swift test
      - name: Generate Xcode project and build for iOS Simulator
        working-directory: ios/MixReadApp
        run: |
          brew install xcodegen
          xcodegen generate
          xcodebuild build \
            -project MixReadApp.xcodeproj \
            -scheme MixReadApp \
            -destination 'generic/platform=iOS Simulator' \
            CODE_SIGNING_ALLOWED=NO
```

---

## 六、代码协议与文档协议决策注记

为避免开源社区对「设计文档协议」与「源代码协议」产生混淆，v3 采取明确的双轨声明：

### 1. 文档协议：已锁定 **CC BY-SA 4.0**

- `docs/` 目录下全部设计文档、范式论述、架构规范与数学模型（含本文、`FSRS-MEMORY-MODEL.md`、`DESIGN-PHILOSOPHY.md`、`REVIEW-MECHANISM.md` 等）统一遵循 **Creative Commons Attribution-ShareAlike 4.0 International（CC BY-SA 4.0）**，完整条款见 [../LICENSE-DOCS](../LICENSE-DOCS)。
- 署名与学术/工程引用格式见仓库根目录 [CITATION.cff](../../CITATION.cff)。
- 目标：鼓励阅读范式与形式化架构思想被公开讨论、引用与演进，同时要求基于本文档的衍生规范在署名后以相同自由协议回馈社区。

### 2. 代码协议：待维护者最终拍板（当前 v3 暂存本地 `v3-formal` 分支）

仓库既有公开基线（v2）在根目录 [LICENSE](../../LICENSE) 下采用 MIT 协议；随着 v3 引入形式化规范、三端完整实现与垂直领域词库，**所有 v3 增量改动目前暂存于本地 `v3-formal` 分支**，在公开发布 v3 之前由项目维护者就以下三个主流候选代码协议做最终拍板：

| 候选协议 | 权利边界与著佐权强度 | 对 MixRead v3 的核心利弊评估 |
| --- | --- | --- |
| **MPL-2.0**（推荐重点评估） | **文件级弱著佐权**：修改原有源码文件必须按 MPL-2.0 开源；新增独立文件可与专有或其它协议代码组合 | 既能有效防止核心算法（FSRS-5 引擎、匹配护盾、形式化实现）被简单换皮闭源，又不阻碍企业/插件生态合作与 **iOS App Store 正常上架**；且与本项目 `:core-source` 已依赖的 `org.mozilla:rhino`（MPL-2.0）天然同构。 |
| **GPL-3.0** | **项目级强著佐权**：任何分发衍生作品整体必须以 GPL-3.0 开源 | 提供最强的防闭源套壳护城河；但 **GPL-3.0 与 Apple App Store 分发条款存在已知法律摩擦**（App Store DRM/附加限制与 GPLv3 第 7 条冲突），若未来计划官方上架 iOS App Store，须配合维护者独有版权双许可或显式 App Store 例外条款。 |
| **Apache-2.0** | **宽松许可 + 显式专利授权**：允许闭源商用，同时明确授予专利许可与商标使用边界 | 比 MIT 法律完备度更高，极利于作为开放标准被社区和商业工具广泛集成；但对核心源码的闭源套壳不具备强制回馈约束。 |

> 在维护者完成 v3 代码协议最终决策并更新根目录 `LICENSE` 之前，任何外部引用或二次开发应以仓库根目录当前 `LICENSE` 及 `docs/LICENSE-DOCS` 的明示边界为准。

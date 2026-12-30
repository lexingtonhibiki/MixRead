# MixRead v3.3 形式化架构规范（Formal-Verification Hexagonal Architecture）

> **当前版本**：MixRead v3.3（`1.1.4-v3` / `versionCode = 32674`）  
> **文档许可协议**：CC BY-SA 4.0（详见 [../LICENSE-DOCS](../LICENSE-DOCS)）  
> **源代码许可协议**：MPL-2.0（详见 [../../LICENSE](../../LICENSE)，v3 已由早期 v2 MIT 草案正式升级为 MPL-2.0）  
> **引用信息**：见仓库根目录 [CITATION.cff](../../CITATION.cff)（`license: [MPL-2.0, CC-BY-SA-4.0]`）  
> **前置阅读**：[DESIGN-PHILOSOPHY.md](DESIGN-PHILOSOPHY.md)（稀疏内嵌第一性原理）· [REVIEW-MECHANISM.md](REVIEW-MECHANISM.md)（信号分离与轻复习闭环）· [FSRS-MEMORY-MODEL.md](FSRS-MEMORY-MODEL.md)（FSRS-5 记忆与有限休眠自动苏醒模型）

---

## 0. 架构总纲与 v3.3 核心架构跃迁

MixRead v3.3 是一次由**形式化不变量先行**驱动的跨端架构收敛，围绕六大核心跃迁构建：

1. **先证明再实现（Lean 4.16.0 · 12 模块 · 47 条机检定理）**：用零 Mathlib 依赖的纯 **Lean 4.16.0**（`formal/MixReadSpec/`）对架构无环性、PII 脱敏门控、非重叠匹配与保护区隔离、重排锚点保真、FSRS-5 有限休眠与到期自动苏醒、复习 FSM、9 态互斥 `ReaderOverlayFsm`、网页 `notranslate` 幂等、AI 网关安全、Yes/No + 伪词词汇量评估、50ms 本地 TTS 与整段上下文复核端口、翻页间歇护眼小憩 FSM，以及订阅源协议安全与 15 篇有界正文缓存建立机检定理（零 `sorryAx`、零 `admit`、零自定义 `axiom`）。
2. **封闭 9 态互斥覆盖层状态机（`ReaderOverlayFsm`）与翻页间歇护眼**：以封闭的 9 态互斥代数类型驱动阅读器顶层覆盖态（`cleanReading` / `hudVisible` / `wordLookup` / `lightReview` / `readingReceipt` / `styleSheet` / `tocSheet` / `mixReadSheet` / `eyeRestInterstitial`），配合边界延迟的 `EyeRestReminderFsm`（阅读中途绝不打断，翻页边界插入纸感护眼间页）与防闪烁 `ReaderStyleSheet` 渲染层分离，从类型与渲染层双重根治状态竞态与 UI 闪烁。
3. **统一 FSRS-5 调度与有限休眠自动苏醒**：将主复习评级（`MixReadReviewPolicy.grade()`）、章节规划（`MixReadChapterPlanner` / `MixReadScaffoldingPolicy`）与词汇足迹治理全面统一至 `Fsrs5Scheduler`，实现 `30–365` 天有限休眠到期自动苏醒为 Stage 2 裸读轻检，同时确保显式永久抑制（`USER_SUPPRESSED`）永不自动打扰，并保持 Android Room v1 零 Schema 迁移无损兼容。
4. **轻量化「订阅上一级」与常读文档（零 WebView、零 Room 迁移）**：通过 `:core-source` `FeedSubscriptionEngine` 与 `:app` `FeedSubscriptionStore` 实现 RSS 2.0 / Atom 1.0 / JSON Feed 解析、`<link rel="alternate">` 上游源探测、规范 URL 去重、诚实微信公众号桥接引导、纯元数据常读链接板与 Lean 4 证明的 `<= 15` 篇有界 LRU 正文磁盘缓存。
5. **离线确定性基底 + 可插拔 50ms 本地语音/复核端口 + 隐私优先可选 BYOK AI**：
   - 核心阅读与匹配链路坚持**零 LLM 依赖、O(N) 低 CPU、100% 本地离线可运行**，内置 **`10,082`** 条离线词库 ID 与 Yes/No + 伪词词汇量评估；
   - 新增 **50ms `LocalTtsPlugin` / `TtsRouter`** 与 **`ContextualReplacementVetter` / `ContextualVettingGateway`** 端口契约，慢插件或离线态 100% 无感回退；
   - **Android / iOS**：查词卡支持按需开启的可选 BYOK **`AI 语境精讲`**（`MixReadAiGateway` + 强制本地 `PiiRedactor` / `SafeRemoteTranslationGateway` + 有界 LRU 缓存 + 断网完全回退离线，默认关闭零静默联网）；
   - **AI 拥抱型浏览器扩展（MV3）**：在保持零 React/Vue 轻量化与离线 O(N) 内核基础上，原生提供 **`AI 语境精讲`**、**`AI 辅助稀疏选词`**、**`划词 AI 工具条`** 与 **`FSRS-5 网页词卡复习`**，全部远程请求受同一 PII 脱敏门控与断网离线回退保障。
6. **数据与软件分离原则（Data vs. Software Separation Principle）**：明确区分「软件运行时体积」与「语言词库数据（`.json.gz`）」，拒绝以伪软件体积上限扼杀词库质量（详见第三节）。

---

## 一、用户画像与核心阅读场景

MixRead v3 服务两类高度互补、均以「持续消耗真实长文」为核心日常的读者群体：

### 画像 ①：移动端中文长篇小说 / 微信公众号 / 工作资料阅读者

- **高频内容形态**：
  - 长篇网络小说、公版文学名著（内置 4 部维基文库公版名著共 341 章，及本地 TXT / EPUB 导入）；
  - **微信公众号长文**（`mp.weixin.qq.com` 粘贴网址直读，自动提取标题、公众号名与正文并清洗脚本/尾部二维码促销）及公开网页文章；
  - 行业研报、长篇技术专栏与个人工作资料。
- **核心诉求**：
  - 通勤、午休与睡前连续阅读 30–90 分钟，**心流绝不能被弹窗背词、炫目高亮、多重遮罩冲突或重排跳回第 1 页打断**；
  - 睡前 OLED 屏纯黑护眼与连续色温调节（`6500K → 2700K`，`#000000` 保持严格纯黑）；
  - **低门槛内容接入与按需深解**：手机上复制一条公众号或网页链接粘贴即读；遇难词时默认瞬时离线查词，配置 BYOK/本地 Ollama 后可一键展开「AI 语境精讲」。
- **对应端与模式**：Android App（`:app` + `:core-reader` + `:core-source`）与 iOS App（`ios/MixReadApp`），主打 **模式 A（正向稀疏替换 `zh → target`）** + 统一 FSRS-5 有限休眠轻复习。

### 画像 ②：桌面办公族（三大高价值垂直场景 + 拥抱 AI 的网页学习闭环）

桌面端用户每天在 Chrome / Edge / Firefox 中高强度阅读中英文网页，但往往因为工作时效压力开启浏览器整页翻译或双语对照插件，陷入「只看中文译文行、高频外文词零记忆」的**双语对照悖论**。MixRead v3 桌面浏览器扩展面向三类核心职业场景提供离线垂直深度词包、三模式引擎与可选 AI 学习闭环：

| 垂直场景 | 典型阅读材料 | 痛点 | v3 垂直词包与高频目标词样例 |
| --- | --- | --- | --- |
| **程序员 · 技术文档** | 官方 Docs、API Reference、RFC、GitHub Issues/PR、工程架构博客 | 整页翻译把专业术语一起翻烂；普通划词/替换插件误改 `<code>`/`<pre>`、`camelCase` 与 URL | `domain-tech`（`>= 240` 词）：`idempotent`、`backpressure`、`contention`、`reconcile`、`observability`、`sharding`、`quorum`、`quantization`、`circuit breaker` |
| **跨境电商 · 选品与运营** | Amazon / Shopify Listing、海外竞品评论、供应链与物流合规文档 | 熟悉日常口语但反复卡在材质、履约、归因、转化与售后专业表达，写作/选品词穷 | `domain-ecommerce`（`>= 200` 词）：`ergonomic`、`fulfillment`、`chargeback`、`conversion`、`attribution`、`landed cost`、`replenishment`、`merchandising`、`tariff` |
| **留学生 · 论文与学术写作** | arXiv / IEEE / ACM / Nature 网页文献、导师批注与学术讨论 | 读懂大意却记不住高频学术论证动词、统计方法与限定词，写论文时只能退回基础词 | `domain-academic`（`>= 200` 词）：`mitigate`、`corroborate`、`ablation`、`confounding`、`empirical`、`substantiate`、`reproducibility`、`asymptotic`、`extrapolate` |

#### 浏览器扩展 v3 AI 增强闭环（离线内核 + 可选 AI 乘数）

| 能力 | 模块实现 | 隐私与离线保障 |
| --- | --- | --- |
| **AI 语境精讲** | `src/core/aiEngine.ts`（`aiWordDeepDive`）+ 悬停卡展开 | 给出结合当前段落的 `contextMeaning`、`nuance`、`etymology`、`domainTip`；强制 `PiiRedactor` 脱敏 + 有界 LRU 缓存（`MAX_AI_CACHE_ENTRIES = 200`） |
| **AI 辅助稀疏选词** | `src/core/aiSparseSelector.ts`（`ViewportAiSparseQueue`、`sanitizeAiSparseCandidates`） | 按视口分批（每批最多 3 段、每段最多 3 词）推荐领域高价值词，严格校验原文匹配、非重叠及代码/URL 隔离；断网自动降级离线词库 |
| **划词 AI 工具条** | `src/core/aiEngine.ts`（`aiAnalyzeSentence`）+ 轻量原生 DOM 浮条 | 选中网页难句即时获得结构拆解、核心术语提炼，并支持一键加入本地自定义词表（`ADD_CUSTOM_TERM`） |
| **FSRS-5 网页词卡复习** | `src/core/reviewDeck.ts`（`buildReviewDeck` / `gradeReviewCard` / `skipReviewDeck`） | 从真实网页偶遇记录（`ENCOUNTERS`）自动抽取 3–5 词原句轻复习，严格满足上限 `+1` 补练安全、补练不洗白 FSRS 与零惩罚跳过 |

---

## 二、竞品对照与正交护城河（实事求是）

MixRead 不做「贬低同行」式营销，而是从第一性原理出发，客观承认现有成熟产品的优势生态，明确界定 MixRead 的**正交护城河**（互补生态位）：

### 1. 关键参照产品分析

- **Diglot Weave（1968, Robbins Burling）**：最早系统提出在母语叙事文本中逐步织入目标语词汇的语言学教学范式，是 MixRead 的直接思想先驱。其局限在于早期仅依赖静态人工改写教材，无法自动处理真实动态中文网页/长篇网文中的词边界保护、复合词误拆、冷却配额与个性化记忆衰减。
- **Toucan**：现代浏览器「母语网页内嵌替换」的开创性产品，验证了碎片浏览中自然曝光外语词的产品假设。但 Toucan 偏向英语母语者学欧语系的通用场景，对中文复杂语素边界、表字人名/固定搭配防护、英文文档反向留词不译以及移动离线长篇阅读引擎并未做底层深耕。
- **WordDrip**：同样切入网页内嵌替换，但在长文阅读心流上暴露出两类典型工程痛点：
  1. **鲜艳蓝色药丸框（high-saturation pill badge）**：高饱和色块与圆角边框在正文行间制造强烈的视觉中断（saccade interruption），把流畅的文字阅读打碎成一个个「待点击按钮」；
  2. **词组拆词与语境误伤**：面对中文复合词或专名时容易发生局部拆词替换（如把 `水平` 中的 `水`、`出口` 中的 `出` 或古典表字 `字长生` 中的 `长生` 错误切出替换），破坏原句语义。MixRead 在内核级通过 `MixReadCompoundShield` + `ProtectedSpan` 从根源拦截。
- **Read Frog（陪读蛙）**：**必须实事求是承认其已建立起的强大产品优势**——累计 **24 万+ 安装、2 万+ 周活**，拥有成熟的 AI 精读工作台、双语对照、PDF 与学术网页深度解析以及活跃的用户社区，是重度 AI 辅助精读与深度学习工作流的优秀代表。MixRead 不试图在「重型 AI 精读工作台」赛道与其正面内卷，而是精准切入与其完全正交的**「零打扰长文心流 + 确定性离线基底 + 隐私可控轻量 AI 增强」**生态位（用户完全可以精读论文用 Read Frog，日常读网文/公众号/高速浏览技术文档用 MixRead，甚至用 MixRead Mode B 协同双语翻译）。
- **Fluent Tab**：以浏览器新标签页与轻量高频触发切入，上手成本极低，但缺乏长篇连续阅读下的跨单元冷却窗口、四阶段脚手架衰减与多端一致的 FSRS-5 记忆调度。
- **Open Immersive Translate**：开源沉浸式翻译领域的重要标杆，其 **BYOK（自带密钥）多模型适配**与**本地隐私脱敏**架构思想极具参考价值。MixRead v3 明确致敬并借鉴了这一设计哲学，将其进一步收敛为经 Lean 4.16.0 形式化证明的 `PiiRedactor` + `SafeRemoteTranslationGateway` + `AiGatewaySafety` 强类型门控，且严格限定为可选增强能力。
- **OWT（轻量网页单词翻译类方案）**：注重低侵入与轻量体验，但普遍缺乏形式化不变量保障、英文文档 `notranslate` 协同桥、FSRS-5 有限休眠闭环以及 Android/iOS 原生离线阅读器。
- **Glint**：通过网页高亮与渐进提示辅助外语浏览；MixRead 在此维度上更强调**唯一阅读主干流、去装饰的书籍编辑排印**以及从阅读到微复习的一体化离线闭环。

### 2. 多维能力对比矩阵

| 维度 | Diglot Weave (1968) | Toucan / WordDrip | Read Frog（陪读蛙） | Open Immersive Translate | **MixRead v3** |
| --- | --- | --- | --- | --- | --- |
| **核心定位** | 静态教材教学法 | 网页内嵌换词 | 重度 AI / PDF 精读工作台（24 万+ 安装、2 万周活） | 开源 BYOK 双语沉浸翻译 | **低阻力稀疏内嵌心流阅读 + 形式化内核 + 隐私可控可选 AI** |
| **基础阅读 CPU / 延迟** | 静态无算力 | 轻—中 | 依赖 AI/LLM 推理与较重前端栈 | 依赖翻译/LLM 接口 | **零 LLM 确定性 O(N)**（离线内核零网络阻塞，AI 仅按需异步增强且断网无感回退） |
| **排印风格** | 纸书排版 | WordDrip 鲜艳蓝色药丸框打断停顿 | 双语对照 / AI 侧栏工作台 | 双语段落对照 | **微斜体 `-6°` + 继承 `currentColor` 低对比小字，零药丸框** |
| **浏览交互哲学** | 直接读 | 多依赖悬停看释义 | 主动精读/AI 问答 | 扫读双语 | **视线先行、不悬停可细读**（余光小字兜底，点查/划词按需展开 AI 精讲） |
| **英文技术文档协同** | 无 | 弱 | 双语 / AI 精读 | 整页双语翻译 | **W3C `notranslate` + `ImmersiveTranslateBridge`（Mode B）+ 视口 PII 轻译（Mode C）+ AI 稀疏选词/划词工具条** |
| **移动端离线长篇阅读** | 纸书 | 无 | 非主战场 | 非主战场 | **120Hz 原生 Canvas + 9 态互斥 `ReaderOverlayFsm` + 翻页间歇护眼小憩 + 零 WebView 订阅常读 + 纯色温 OLED 护眼 + 可选 BYOK AI 精讲** |
| **记忆调度与防误伤** | 人工固定 | 简单词表/存在拆词风险 | AI 辅助记忆 | 无内建词汇间隔调度 | **统一 FSRS-5 有限休眠（30–365 天到期自动苏醒）+ Lean 4.16.0（12 模块 47 定理）+ 10,082 离线词库 + 复合词/代码护盾** |

---

## 三、数据与软件分离原则（Data vs. Software Separation Principle）

MixRead v3 将**软件工程本体**与**语言词库数据**在架构、单测门禁与打包审计上彻底解耦：

1. **词库文件（`.json.gz`）是数据，不是软件二进制膨胀**：
   - 内置 **`10,082`** 个全局零冲突离线词条 ID（涵盖 6 阶核心/扩充词库与 `domain-tech.json.gz` / `domain-ecommerce.json.gz` / `domain-academic.json.gz` 等垂直领域词包），承载高密度语言学知识（中文触发词、目标外文词、精确释义、词性与真实美式 IPA `/.../`）。
   - **严禁对 `.json.gz` 词库数据施加诸如 `<= 200 KB` 或 `<= 35 KB` 的人为字节数硬上限**。软件体积控制作用于代码架构（零臃肿 UI 框架、零遥测 SDK、零重复依赖、纯原生渲染），绝不应通过阉割词库覆盖率与释义准确度来换取虚假的 KB 指标。
2. **词库数据的五大刚性质量门禁**：
   - **真实阅读有效性**：高频高信噪比，中文触发词避开破坏成语/复合词的歧义单字陷阱；
   - **释义与 IPA 准确度**：100% 非空有效 `source` / `target` / `meaning` / `pos` / 美式 IPA `reading` 与合法难度阶 `tier ∈ 1..6`；
   - **全局零 ID 冲突**：跨 `CuratedWords`、基础词包与全部垂直领域词包保证 0 重复 ID，且永久锁定 267 条历史核心词 ID 不可变契约；
   - **确定性 GZIP 封装**：固定 `mtime = 0`、标准 GZIP 魔数头（`1f 8b`），确保跨平台可重现构建；
   - **有界防炸弹解压安全**：所有 `.json.gz` 均经 `MixReadGzipUtils.decompressBounded` 解压校验（严格限制单文件压缩与解压后字节上界，防范恶意 zip-bomb 内存耗尽）。

---

## 四、六边形端口与适配器规范（Hexagonal Architecture）

MixRead v3 严格按照 **4 层无环有向图（DAG）** 组织依赖方向，并由 `HexagonalDag.lean` 机检验证：**内层永不反向依赖任何平台壳**。

```mermaid
flowchart TD
    subgraph L3["Rank 3 - 平台适配器与 UI 层 (Platforms)"]
        PA["PlatformAndroid: :core-source (FeedSubscriptionEngine) / :core-reader / :app (9 态 ReaderOverlayFsm + FeedSubscriptionStore + MixReadAiGateway)"]
        PB["PlatformBrowser: extensions/mixread-browser MV3 (AI 精讲/选词/工具条/FSRS 词卡)"]
        PI["PlatformIos: ios/MixReadApp SwiftUI (v3.3 MixReadCore 同构 + macos-15 CI)"]
    end

    subgraph L2["Rank 2 - 端口契约与隐私安全门控层 (CorePorts)"]
        PORTS["CorePorts: Translation / Tts (50ms TtsRouter) / ContextualVetter / ContentExtractor / Lexicon / MemoryScheduler"]
        GW["SafeRemoteTranslationGateway + AiGatewaySafety (强制 PiiRedactor 脱敏 + 有界 LRU + 离线回退)"]
        PORTS --- GW
    end

    subgraph L1["Rank 1 - 纯算法内核层 (Pure Core)"]
        CL["CoreLexicon (10,082 离线 ID + 6 阶核心与 3 垂直词包 + MixReadGzipUtils.decompressBounded)"]
        CF["CoreFsrs (统一 FSRS-5 有限休眠 + VocabAssessment + EyeRestFsm)"]
        CM["CoreMatcher (O(N) 自动机 + 复合词与代码护盾)"]
        CE["CoreExtractor (公众号提取与 FeedSubscriptionSafety 抽象)"]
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

### 核心领域值对象、端口契约与安全门控明细

| 契约 / 组件 | 职责与冻结语义 | 多端适配器实现 |
| --- | --- | --- |
| **`LanguagePair(source, target)`** | 通用 BCP-47 两两语言对值对象（如 `zh→en`、`en→ja`、`ja→zh`）。词包 Schema、匹配边界守卫、TTS 路由与 FSRS 状态均按 `(source, target)` 参数化，结构上零阻碍扩展至任意语言对。 | Kotlin `io.mixread.core.ports.LanguagePair`；TS `src/core/types.ts`；Swift `MixReadPorts.swift` |
| **`LexicalTier(1..6)`** | 通用 6 阶词汇难度标尺（`1` 最基础高频 → `6` 高阶专业/学术），支撑全局门槛过滤（`vocabFloor`）与词库页「按分级」排序。 | Kotlin `LexicalTier`；TS `LexicalTier`；Swift `LexicalTier` |
| **`TranslationPort` + `PiiRedactor` + `SafeRemoteTranslationGateway`** | `PiiRedactor` 本地捕获邮箱、国内/国际手机号、13–19 位银行卡号、API 密钥（`sk-...`、`ghp_...`、`github_pat_...`、`AIza...`、`AKIA...`）并替换为可逆占位符 `[[MIXREAD_PII_i]]`。**`SafeRemoteTranslationGateway` 是所有非本地远程调用的唯一合法出站门控**：出站前必先 `redact()`，回包后本地 `restore()`。 | Kotlin `MixReadPorts.kt`；Browser `src/core/piiRedactor.ts` + `src/core/ports.ts`；Swift `MixReadPorts.swift` |
| **`MixReadAiGateway` / `aiEngine.ts`** | 可选 BYOK AI 语境增强网关（默认关闭）：① 先查有界 LRU 缓存（Android/iOS `128` 条，Browser `200` 条）；② 本机回环端点（严格校验 `localhost` / `127.0.0.1` / `::1`）直连本地 Ollama；③ 远程 BYOK（OpenAI / DeepSeek / OpenRouter / Anthropic / Gemini）强制经 `SafeRemoteTranslationGateway` + `PiiRedactor`；④ 网络异常/配置缺失/JSON 异常 100% 优雅降级，永不阻塞阅读。 | Android `app/.../data/ai/MixReadAiGateway.kt`；Browser `src/core/aiEngine.ts` + `src/core/aiSparseSelector.ts`；iOS `Sources/MixReadCore/MixReadAiGateway.swift` |
| **`ReaderOverlayFsm`** | 封闭 9 态互斥阅读器覆盖层状态机（`CleanReading`、`HudVisible`、`WordLookup`、`LightReview`、`ReadingReceipt`、`StyleSheet`、`TocSheet`、`MixReadSheet`、`EyeRestInterstitial`），统一收敛全部手势、返回键、微收据关闭、护眼小憩与异步 AI 回包（带 `tokenId` 防竞态校验）。 | Android `app/.../ui/reader/ReaderOverlayFsm.kt`；iOS `Sources/MixReadCore/ReaderOverlayFsm.swift` |
| **`TtsPort` + `LocalTtsPlugin` / `TtsRouter`** | 本地离线优先语音接口，严格隔离 `en-US` 与 `en-GB`（`en-GB` 绝不回退内置 `en-US` MP3）；v3.2 引入 `LocalTtsPlugin` 可插拔槽位与 `TtsRouter` **50ms 冷启动预算**门控（超出 50ms 或未就绪瞬时回退系统/内置发音，绝不卡顿）。 | Kotlin `MixReadPorts.kt` + `MixReadSpeech.kt`；Browser Web Speech API；iOS `PortContracts.swift` + `AVSpeechSynthesizer` |
| **`ContextualReplacementVetter` / `ContextualVettingGateway`** | 整段上下文复核端口：一次接收完整段落及全部候选替换，给出 `Keep` / `Drop` / `RefineGloss` 裁决，严格保持密度上限、受保护区不变量与离线原样直通回退。 | Kotlin `MixReadPorts.kt`；iOS `PortContracts.swift` |
| **`VocabSizeAssessmentEngine`** | Read-Frog 风格 Yes/No + 伪词猜词校正评估引擎（快速定级 36 题 / 精准测算 75 题），以 High-Threshold 校正公式估计 `0..20,000` 词汇量、判定高误报失真并输出 `[floor, ceil] ⊆ [1, 6]` 推荐窗口。 | Kotlin `VocabSizeAssessmentEngine.kt` + `VocabAssessmentBank.kt`；iOS `VocabSizeAssessmentEngine.swift` + `VocabAssessmentBank.swift` |
| **`EyeRestReminderFsm`** | 翻页间歇护眼小憩纯状态机：阅读计时到期仅置 `.pendingBoundary` 绝不中途弹窗，在下一次自然翻页边界转入 `.resting` 倒计时，归零后方允许展示 `.restCompleteEncouragement`，跳过立即归零并计次。 | Kotlin `EyeRestReminderFsm.kt` + `EyeRestOverlayCard.kt`；iOS `EyeRestReminderFsm.swift` + `EyeRestInterstitialView.swift` |
| **`ContentExtractorPort` + `FeedSubscriptionEngine` + `FeedSubscriptionStore`** | 正文提取（`UrlArticleExtractor`，含公众号清洗、Cloudflare 邮箱占位符与装饰分隔线净化）+ v3.3 轻量化「订阅上一级」引擎与有界存储（详见下方 4.1 节）。 | Android `:core-source` `UrlArticleExtractor` / `FeedSubscriptionEngine` + `:app` `FeedSubscriptionStore`；iOS `UrlArticleExtractor.swift` / `FeedSubscriptionEngine.swift` |
| **`LexiconPort` + `MixReadGzipUtils`** | 统一词库加载（`10,082` 离线 ID）、优先级合并、ReDoS 静态安全校验与 `MixReadGzipUtils.decompressBounded` 防炸弹解压。 | Android `MixReadLexicon` + `MixReadGzipUtils`；Browser `src/core/lexicon.ts`；iOS `MixReadCore` |
| **`MemorySchedulerPort`（统一 FSRS-5）** | 统一间隔重复调度、有限休眠（`30–365` 天）与到期自动苏醒（`shouldWakeDormant` / `wakeIfDormancyExpired`）；数学与 Room v1 零迁移映射见 [FSRS-MEMORY-MODEL.md](FSRS-MEMORY-MODEL.md)。 | Kotlin `Fsrs5Scheduler.kt` + `MixReadReviewPolicy.kt` + `MixReadChapterPlanner.kt`；TS `src/core/fsrs5.ts` + `src/core/reviewDeck.ts`；Swift `Fsrs5Scheduler.swift` |

### 4.1 v3.3 轻量化订阅与常读架构（`FeedSubscriptionEngine` + `FeedSubscriptionStore`）

为解决读者追更独立博客、技术周刊与常读文档时的痛点，同时拒绝引入重型内嵌浏览器或无限增长的本地数据库，MixRead v3.3 采用**解析/存储解耦 + 零 WebView + 零 Room Schema 迁移 + Lean 4 机检有界缓存**架构：

1. **解析与上游探测层 — `:core-source` `FeedSubscriptionEngine`**（零新增第三方依赖，仅复用既有 `OkHttp` + `Jsoup` XML/HTML 解析器 + `kotlinx.serialization.json`）：
   - **协议安全白名单（`isSafeFeedUrl`）**：严格仅接受 `http` / `https` 且 host 非空的 URL，拒绝 `file:`、`javascript:`、`data:` 等非法协议（对应 `safe_feed_url_requires_http`）。
   - **三格式订阅解析（`parseFeed`）**：统一支持 **RSS 2.0**、**Atom 1.0** 与 **JSON Feed 1.0/1.1**；通过 Jsoup XML 解析器处理 `<link>` 相对路径解析与摘要 HTML 清洗（上限 `MAX_SUMMARY_CHARS = 140`，单源默认保留 `DEFAULT_MAX_ITEMS = 30` 条）。
   - **上游 `<link rel="alternate">` 自动发现（`discoverUpstreamFeedsFromHtml`）**：粘贴普通博客/文档文章页时，自动扫描 `application/rss+xml`、`application/atom+xml`、`application/feed+json` 等链接并解析相对 `href`，全部结果经 `isSafeFeedUrl` 过滤（对应 `discover_returns_safe_feed_only`）。
   - **诚实的微信公众号边界**：`discoverOrFetchUpstream` 优先检测 `UrlArticleExtractor.isWeChatOfficialUrl(url)`，命中后直接返回 `UpstreamDiscoveryResult.WeChatBridgeHint`，诚实告知微信公众号无公开免登列表接口，引导使用 WeWe-RSS / RSSHub 桥接源或存为常读链接。
   - **规范 URL 去重合并（`canonicalizeItemUrl` / `mergeFeedItems`）**：去除 `#fragment` 与常见追踪参数（`utm_*`、`spm`、`from`、`isappinstalled`、`chksm`、`scene`），以稳定 SHA-256 前缀生成条目 ID，新条目按首次出现顺序前插、已有条目严格保留 `isRead` 状态且全局无重复（对应 `dedup_merge_preserves_nodup`）。
   - **纯函数有界缓存序（`BoundedBodyCacheOrder`）**：默认容量 `DEFAULT_MAX_CAP = 15`，每次写入将最新键提升至队首并精确返回被淘汰键集合（对应 `bounded_body_cache_invariant` 与 `bounded_body_cache_contains_latest`）。
2. **原子存储与有界缓存层 — `:app` `FeedSubscriptionStore`**（**零 Room DB 迁移**）：
   - 订阅源元数据（`FeedSubscription`）与常读文档链接板（`PinnedReadLink`，每条仅存标题、链接与分类标签，`< 200 B`）经临时文件 + 原子重命名持久化至 `filesDir/mixread/feeds_v1.json`。
   - 文章正文按需经 `UrlArticleExtractor` 提取后写入 `filesDir/mixread/feed_body_cache/`，由 `BoundedBodyCacheOrder` 强制约束硬上限 **`MAX_CACHED_BODIES = 15` 篇**；写入第 16 篇时立即从磁盘删除被淘汰文件，并清理任何孤儿缓存文件。
   - 打开订阅或常读文章直接通过受控阅读入口启动原生 `ReaderActivity`（完整享受稀疏英文内嵌、FSRS-5 查词与纯色温护眼），绝不向书架批量灌入一次性废弃书籍，且全链路 **ZERO WebView**。
3. **跨端同构**：iOS 端 `Sources/MixReadCore/FeedSubscriptionEngine.swift` 以纯 `Foundation`（`XMLParser` + `JSONDecoder`）实现完全等价的协议白名单、三格式解析、`<link rel="alternate">` 探测、微信边界提示、规范去重与 15 篇 `BoundedBodyCacheOrder`。

---

## 五、核心业务状态机与 Lean 4.16.0 全量定理追踪表

### 1. 远程翻译与 AI 网关 PII 脱敏门控（`HexagonalDag.lean` & `AiGatewaySafety.lean`）

```mermaid
stateDiagram-v2
    [*] --> CheckEnabled: "AiRequest"
    CheckEnabled --> OfflineFastPath: "aiEnabled == false"
    CheckEnabled --> CacheHit: "hasCacheHit == true（有界 LRU）"
    CheckEnabled --> LocalLoopbackLlm: "isLocalEndpoint == true（127.0.0.1 / localhost）"
    CheckEnabled --> RedactPii: "远程 BYOK（isLocalEndpoint == false）"
    RedactPii --> RemoteByokLlm: "piiRedacted := true（强制脱敏）"
    LocalLoopbackLlm --> Enriched: "networkOk == true"
    LocalLoopbackLlm --> OfflineFallback: "networkOk == false"
    RemoteByokLlm --> Enriched: "networkOk == true（本地还原占位符）"
    RemoteByokLlm --> OfflineFallback: "networkOk == false"
    OfflineFastPath --> OfflineFallback
    CacheHit --> Enriched
    Enriched --> [*]
    OfflineFallback --> [*]
```

> **核心不变量**：`remote_translation_requires_pii_redaction` 与 `remote_ai_dispatch_always_redacts_pii` 机检证明任何远程出站路径必满足 `piiRedacted = true`；`ai_failure_never_blocks_reading` 机检证明即使 `networkOk = false`，阅读主界面始终 `readingUnblocked = true`。

### 2. 封闭 9 态互斥阅读器覆盖层状态机（`ReaderOverlayFsm.lean`）

```mermaid
stateDiagram-v2
    [*] --> CleanReading
    CleanReading --> HudVisible: "tapCenter（showSystemBars）"
    CleanReading --> WordLookup: "tapToken"
    CleanReading --> LightReview: "openReview"
    CleanReading --> ReadingReceipt: "showReceipt"
    CleanReading --> StyleSheet: "openStyle"
    CleanReading --> TocSheet: "openToc"
    CleanReading --> MixReadSheet: "openMixRead"
    CleanReading --> EyeRestInterstitial: "openEyeRest（page boundary）"
    CleanReading --> [*]: "hudBack / systemBack（exitToBookshelf）"

    HudVisible --> CleanReading: "tapCenter / pageTurn / swipe / volumeKey / systemBack / dismiss（hideSystemBars）"
    HudVisible --> [*]: "hudBack（exitToBookshelf）"

    WordLookup --> CleanReading: "tapCenter / pageTurn / swipe / volumeKey / systemBack / dismiss（clearTokenSelection）"
    ReadingReceipt --> CleanReading: "任意阅读/导航事件（dismissReceiptTracker）"
    ReadingReceipt --> [*]: "hudBack（exitToBookshelf）"
    LightReview --> ReadingReceipt: "showReceipt"
    LightReview --> CleanReading: "hudBack / systemBack / dismiss"
    EyeRestInterstitial --> ReadingReceipt: "showReceipt"
    EyeRestInterstitial --> CleanReading: "hudBack / systemBack / dismiss"
    StyleSheet --> CleanReading: "hudBack / systemBack / dismiss"
    TocSheet --> CleanReading: "hudBack / systemBack / dismiss"
    MixReadSheet --> CleanReading: "hudBack / systemBack / dismiss"
```

> **核心不变量**：任意时刻最多仅 1 个覆盖层活跃（`overlay_mutual_exclusion`，9 态全覆盖），且安静的复习邀请条仅允许在 `CleanReading` 展示（`invitation_banner_only_in_clean_reading`）。

### 3. Lean 4.16.0 形式化定理全量追踪表（12 模块 · 47 条机检定理）

形式化规范工程位于 `formal/MixReadSpec/`，锁定工具链 **`leanprover/lean4:v4.16.0`**，基于纯 Lean 4 核心库（`Init` / `Nat` / `List` / `Bool` / `Option` / `Prop`，**零 Mathlib 依赖**），严守 **零 `sorryAx` · 零 `admit` · 零自定义 `axiom`**。全部 47 条定理均在根模块 [`formal/MixReadSpec/MixReadSpec.lean`](../../formal/MixReadSpec/MixReadSpec.lean) 中执行 `#print axioms` 审计：

| # | Lean 4.16.0 模块（`formal/MixReadSpec/MixReadSpec/`） | 定理名称（`#print axioms` 全覆盖） | 形式化不变量语义 | Android（Kotlin）实现与单测 | Browser（TypeScript）实现与单测 | iOS（Swift）实现与单测 |
| --- | --- | --- | --- | --- | --- | --- |
| 1 | `HexagonalDag.lean` | `architecture_is_acyclic` | 模块依赖传递闭包严格无环（`∀ m, ¬ Path m m`） | `settings.gradle.kts` 四模块单向 DAG；`:core-mixread` 零 Android 依赖 | `src/core/*` 单向被 `content`/`popup`/`options` 依赖 | `Package.swift` `MixReadCore` 零 UIKit/SwiftUI 依赖 |
| 2 | `HexagonalDag.lean` | `core_independent_of_platforms` | 任意 Core 层模块（Rank 0..2）永不依赖 Platform 层模块（Rank 3） | `core-mixread/build.gradle.kts`（纯 JVM） | `extensions/mixread-browser/src/core/`（纯 TS，脱离 DOM 可测） | `ios/MixReadApp/Sources/MixReadCore/`（纯 Foundation） |
| 3 | `HexagonalDag.lean` | `remote_translation_requires_pii_redaction` | 任意可达的 `DispatchedRemote` 状态必满足 `piiRedacted = true` | `MixReadPorts.kt`（`SafeRemoteTranslationGateway`）<br/>单测：`MixReadPortsTest.kt` | `src/core/piiRedactor.ts` + `src/core/ports.ts`<br/>单测：`piiRedactor.test.ts`、`ports.test.ts` | `MixReadPorts.swift`<br/>单测：`MixReadCoreTests.swift` |
| 4 | `MatcherSafety.lean` | `selected_respects_cap` | 单单元最终选中替换词数严格不超密度上限 `length ≤ cap` | `MixReadDensityPolicy.kt` + `MixReadChapterPlanner.kt`<br/>单测：`MixReadEngineTest.kt` | `src/core/matcher.ts`<br/>单测：`matcher.test.ts` | `SparseMatcher.swift`<br/>单测：`MixReadCoreTests.swift` |
| 5 | `MatcherSafety.lean` | `selected_never_intersects_protected` | 选中替换区间与任意受保护区间（引号/复合词/表字/代码块/URL）严格不相交 | `MixReadCompoundShield.kt` + `MixReadQuoteScanner.kt`<br/>单测：`MixReadEngineTest.kt`、`MixReadPortsTest.kt` | `src/core/matcher.ts`（`ProtectedSpan` + 复合词/表字护盾）<br/>单测：`matcher.test.ts` | `SparseMatcher.swift`<br/>单测：`MixReadCoreTests.swift` |
| 6 | `MatcherSafety.lean` | `selected_disjoint_and_sorted` | 贪心选词结果严格有序且两两不重叠、满足最小间距 `a.stop + minGap ≤ b.start` | `MixReadCompiledMatcher.kt` + `MixReadChapterPlanner.kt`<br/>单测：`MixReadEngineTest.kt` | `src/core/matcher.ts`<br/>单测：`matcher.test.ts` | `SparseMatcher.swift`<br/>单测：`MixReadCoreTests.swift` |
| 7 | `RelayoutAnchor.lean` | `relayout_preserves_anchor` | 对任意合法无空洞分页与有效偏移 `anchor < totalLen`，重排解析页码必命中包含 `anchor` 的页 | `ChapterWindowPipeline.kt` + `ReaderActivity.kt`<br/>单测：`RelayoutAnchorPreservationTest.kt` | N/A（流式 DOM 原位变更不分页） | `RelayoutPaginator.swift` + `ReaderView.swift`<br/>单测：`MixReadCoreTests.swift` |
| 8 | `FsrsMemory.lean` | `easy_defer_finite_dormancy` | 「太简单 · 暂缓复现」必置状态为 `.dormant` 且休眠间隔严格落于 `[30, 365]` 天 | `Fsrs5Scheduler.kt` + `ReaderActivity.kt`<br/>单测：`Fsrs5SchedulerTest.kt` | `src/core/fsrs5.ts` + `src/content/hoverCard.ts`<br/>单测：`fsrs5.test.ts` | `Fsrs5Scheduler.swift`<br/>单测：`MixReadCoreTests.swift` |
| 9 | `FsrsMemory.lean` | `reinforcement_never_upgrades_mastery` | `isReinforcement = true` 的组末补练恒等返回原状态，绝不洗白首错或抬高稳定性 | `Fsrs5Scheduler.kt` + `MixReadReviewPolicy.kt`<br/>单测：`Fsrs5SchedulerTest.kt`、`MixReadReviewPolicyTest.kt` | `src/core/fsrs5.ts` + `src/core/reviewDeck.ts`<br/>单测：`fsrs5.test.ts`、`reviewDeck.test.ts` | `Fsrs5Scheduler.swift`<br/>单测：`MixReadCoreTests.swift` |
| 10 | `FsrsMemory.lean` | `floor_exclusion_reversible` | 词库门槛屏蔽（`.floorExcluded`）后恢复 `.active` 完整无损保留 `stabilityDays` / `difficulty` / `streak` | `Fsrs5Scheduler.kt` + `MixReadPackPreviewSheet.kt`<br/>单测：`Fsrs5SchedulerTest.kt` | `src/core/fsrs5.ts` + `src/options/options.ts`<br/>单测：`fsrs5.test.ts` | `Fsrs5Scheduler.swift` + `WordpackManagerView.swift`<br/>单测：`MixReadCoreTests.swift` |
| 11 | `FsrsMemory.lean` | `retrievability_monotone_decreasing` | 对任意 `S > 0` 与 `t₁ ≤ t₂`，回忆提取概率单调非增（遗忘曲线无反常回升） | `Fsrs5Scheduler.kt`（FSRS-5 幂律曲线）<br/>单测：`Fsrs5SchedulerTest.kt` | `src/core/fsrs5.ts`<br/>单测：`fsrs5.test.ts` | `Fsrs5Scheduler.swift`<br/>单测：`MixReadCoreTests.swift` |
| 12 | `FsrsMemory.lean` | `dormant_word_wakes_on_expiry` | 有限休眠词（`.dormant`）在 `nowDay ≥ dueDay` 时自动苏醒为 `.active`（Stage 2 裸读轻检）；永久抑制（`.userSuppressed`）对任意 `nowDay` 永不自动苏醒 | `MixReadChapterPlanner.kt` + `MixReadScaffoldingPolicy.kt` + `MixReadReviewPolicy.kt`<br/>单测：`FsrsDormancyWakeupTest.kt`、`MixReadReviewPolicyTest.kt` | `src/core/fsrs5.ts` + `src/core/reviewDeck.ts`<br/>单测：`fsrs5.test.ts`、`reviewDeck.test.ts` | `Fsrs5Scheduler.swift`（`shouldWakeDormant` / `wakeIfDormancyExpired`）<br/>单测：`MixReadCoreTests.swift` |
| 13 | `ReviewSessionFsm.lean` | `receipt_non_blocking_universal` | 任意阅读/导航事件（翻页、点空白、点词、滑动、音量键）均可即时关闭微收据 | `ReaderActivity.kt` + `MixReadReaderOverlays.kt`<br/>单测：`AppE2eContractTest.kt` | N/A（网页无模态阅读收据） | `ReviewSessionFsm.swift` + `ReaderView.swift`<br/>单测：`MixReadCoreTests.swift` |
| 14 | `ReviewSessionFsm.lean` | `hud_back_exits_to_bookshelf` | 阅读态与邀请态下点击 HUD 返回直达书架，不陷入多层幽灵菜单 | `ReaderActivity.kt`<br/>单测：`AppE2eContractTest.kt` | N/A | `ReviewSessionFsm.swift`<br/>单测：`MixReadCoreTests.swift` |
| 15 | `ReviewSessionFsm.lean` | `reinforcement_queue_bounded` | 单轮补练总题量严格有界：`initialSize + reinforcedCount ≤ 2 * initialSize` | `MixReadReviewPolicy.kt` + `StudySwipeQuizEngine.kt`<br/>单测：`MixReadReviewPolicyTest.kt`、`StudySwipeQuizEngineTest.kt` | `src/core/reviewDeck.ts`（单轮单词至多 `+1` 补练）<br/>单测：`reviewDeck.test.ts` | `ReviewSessionFsm.swift` + `StudyQuizView.swift`<br/>单测：`MixReadCoreTests.swift` |
| 16 | `ReviewSessionFsm.lean` | `skip_zero_penalty` | 跳过/退出复习绝不修改任何未答词记忆状态（绝对零惩罚） | `MixReadSessionTracker.kt` + `StudySwipeQuizEngine.kt`<br/>单测：`MixReadSessionTrackerTest.kt`、`StudySwipeQuizEngineTest.kt` | `src/core/reviewDeck.ts`（`skipReviewDeck`）<br/>单测：`reviewDeck.test.ts` | `ReviewSessionFsm.swift`<br/>单测：`MixReadCoreTests.swift` |
| 17 | `DualModeWeb.lean` | `code_nodes_invariant` | 代码块与交互节点（`CODE`/`PRE`/`KBD`/`SAMP`/`INPUT`/`TEXTAREA`/`SVG`/`MATH`/`contenteditable`）在 A/B/C 三模式下严格保持原样 | N/A（纯文本章节引擎） | `src/content/processor.ts` + `src/core/matcher.ts`<br/>单测：`processor.test.ts`、`matcher.test.ts` | N/A |
| 18 | `DualModeWeb.lean` | `notranslate_wrap_idempotent` | Mode B `notranslate` 包裹满足严格幂等 `applyKeep(applyKeep(n)) = applyKeep(n)`，配合 `MutationObserver` 绝不双包裹 | N/A | `src/content/processor.ts`（`ImmersiveTranslateBridge`）<br/>单测：`processor.test.ts` | N/A |
| 19 | `DualModeWeb.lean` | `process_list_preserves_length` | 对节点列表执行 `processNode` 严格保持节点总数不变（不误删、不误增 DOM 节点） | N/A | `src/content/processor.ts`<br/>单测：`processor.test.ts` | N/A |
| 20 | `ReaderOverlayFsm.lean` | `overlay_mutual_exclusion` | 9 个顶层覆盖态（含 `EyeRestInterstitial`）严格互斥：`activeCount s ≤ 1` 且 `activeCount s = 0 ↔ s = .cleanReading` | `ReaderOverlayFsm.kt` + `ReaderActivity.kt`<br/>单测：`ReaderOverlayFsmTest.kt` | N/A（单悬停卡/浮条模式） | `ReaderOverlayFsm.swift` + `ReaderView.swift`<br/>单测：`MixReadCoreTests.swift` |
| 21 | `ReaderOverlayFsm.lean` | `receipt_never_blocks_any_reading_event` | 所有阅读、导航、关闭与开面板事件均立即退出 `.readingReceipt` 并派发 `.dismissReceiptTracker` | `ReaderOverlayFsm.kt` + `ReaderActivity.kt`<br/>单测：`ReaderOverlayFsmTest.kt` | N/A | `ReaderOverlayFsm.swift` + `ReaderView.swift`<br/>单测：`MixReadCoreTests.swift` |
| 22 | `ReaderOverlayFsm.lean` | `hud_back_always_exits_to_bookshelf` | `.hudVisible` 下触发 `.hudBack` 恒转入 `(.cleanReading, .exitToBookshelf)` | `ReaderOverlayFsm.kt` + `ReaderActivity.kt`<br/>单测：`ReaderOverlayFsmTest.kt` | N/A | `ReaderOverlayFsm.swift`<br/>单测：`MixReadCoreTests.swift` |
| 23 | `ReaderOverlayFsm.lean` | `system_back_from_clean_exits` | `.cleanReading` 下系统返回直退书架；其余 8 态下系统返回均收敛回 `.cleanReading` 并清理状态 | `ReaderOverlayFsm.kt` + `ReaderActivity.kt`<br/>单测：`ReaderOverlayFsmTest.kt` | N/A | `ReaderOverlayFsm.swift`<br/>单测：`MixReadCoreTests.swift` |
| 24 | `ReaderOverlayFsm.lean` | `invitation_banner_only_in_clean_reading` | 安静复习邀请横幅严格仅允许在 `.cleanReading` 态显示，永不与 HUD/查词/面板/收据/护眼页重叠 | `ReaderOverlayFsm.kt` + `ReaderActivity.kt`<br/>单测：`ReaderOverlayFsmTest.kt` | N/A | `ReaderOverlayFsm.swift`<br/>单测：`MixReadCoreTests.swift` |
| 25 | `AiGatewaySafety.lean` | `remote_ai_dispatch_always_redacts_pii` | 任何路由至 `.remoteByokLlm` 的 AI 请求必已完成本地 PII 脱敏（`piiRedacted = true`）且必为非回环端点 | `MixReadAiGateway.kt` + `MixReadPorts.kt`<br/>单测：`MixReadAiGatewayTest.kt` | `src/core/aiEngine.ts` + `src/core/piiRedactor.ts`<br/>单测：`aiEngine.test.ts` | `MixReadAiGateway.swift`<br/>单测：`MixReadCoreTests.swift` |
| 26 | `AiGatewaySafety.lean` | `ai_failure_never_blocks_reading` | 断网或端点故障（`networkOk = false`）时，缓存未命中一律优雅回退 `.offlineFallback`，全部路径恒保持 `readingUnblocked = true` | `MixReadAiGateway.kt` + `MixReadWordLookupCard.kt`<br/>单测：`MixReadAiGatewayTest.kt` | `src/core/aiEngine.ts` + `src/core/aiSparseSelector.ts`<br/>单测：`aiEngine.test.ts` | `MixReadAiGateway.swift` + `ReaderView.swift`<br/>单测：`MixReadCoreTests.swift` |
| 27 | `AiGatewaySafety.lean` | `bounded_lru_cache_invariant` | 对任意容量 `maxEntries`、已有缓存与插入项，`lruInsert` 结果长度严格满足 `length ≤ maxEntries` | `MixReadAiGateway.kt`（`MAX_CACHE_ENTRIES = 128`）<br/>单测：`MixReadAiGatewayTest.kt` | `src/core/aiEngine.ts`（`MAX_AI_CACHE_ENTRIES = 200`）<br/>单测：`aiEngine.test.ts` | `MixReadAiGateway.swift`（`maxEntries = 128`）<br/>单测：`MixReadCoreTests.swift` |
| 28 | `VocabAssessment.lean` | `guess_corrected_rate_bounded` | 任意命中率 `h` 与伪词误报率 `f`，Abbott 猜词校正率千分值恒满足 `guessCorrectedRate h f ≤ 1000` | `VocabSizeAssessmentEngine.kt`<br/>单测：`VocabSizeAssessmentEngineTest.kt` | 规划中（复用 `LexicalTier`） | `VocabSizeAssessmentEngine.swift`<br/>单测：`MixReadCoreTests.swift` |
| 29 | `VocabAssessment.lean` | `high_false_alarm_invalidates` | 当存在伪词且误报超过半数（`2 * fakeYes > fakeTotal`）时，评估可靠性严格判为 `false` | `VocabSizeAssessmentEngine.kt`<br/>单测：`VocabSizeAssessmentEngineTest.kt` | 规划中 | `VocabSizeAssessmentEngine.swift`<br/>单测：`MixReadCoreTests.swift` |
| 30 | `VocabAssessment.lean` | `estimate_bounded_by_corpus` | 跨 6 阶频段加权估算的词汇量恒不超过语料总容量 `20,000` | `VocabSizeAssessmentEngine.kt`<br/>单测：`VocabSizeAssessmentEngineTest.kt` | 规划中 | `VocabSizeAssessmentEngine.swift`<br/>单测：`MixReadCoreTests.swift` |
| 31 | `VocabAssessment.lean` | `recommended_window_valid` | 任意可靠性标志与连续掌握阶数下，推荐阅读窗口 `(fl, cl)` 恒满足 `1 ≤ fl ≤ cl ≤ 6` | `VocabSizeAssessmentEngine.kt`<br/>单测：`VocabSizeAssessmentEngineTest.kt` | 规划中 | `VocabSizeAssessmentEngine.swift`<br/>单测：`MixReadCoreTests.swift` |
| 32 | `PortContracts.lean` | `tts_never_blocks_on_slow_plugin` | 本地神经 TTS 插件冷启动延迟 `coldStartMs > maxBudgetMs`（默认 `50ms`）时，路由恒立即回退 `.systemOs` | `MixReadPorts.kt`（`TtsRouter`）+ `MixReadSpeech.kt`<br/>单测：`PortContractsTest.kt`、`MixReadSpeechRouterTest.kt` | N/A（Web Speech API） | `PortContracts.swift`（`TtsRouter`）<br/>单测：`MixReadCoreTests.swift` |
| 33 | `PortContracts.lean` | `tts_routing_is_total` | 任意偏好、就绪态与延迟参数下，TTS 路由恒为全函数且立即发声（`spoke = true`） | `MixReadPorts.kt` + `MixReadSpeech.kt`<br/>单测：`PortContractsTest.kt`、`MixReadSpeechRouterTest.kt` | N/A | `PortContracts.swift`<br/>单测：`MixReadCoreTests.swift` |
| 34 | `PortContracts.lean` | `tts_fast_plugin_selected_within_budget` | 当本地神经插件就绪且 `coldStartMs ≤ maxBudgetMs`（`≤ 50ms`）时，精准选中 `.localNeuralPlugin` | `MixReadPorts.kt` + `MixReadSpeech.kt`<br/>单测：`PortContractsTest.kt`、`MixReadSpeechRouterTest.kt` | N/A | `PortContracts.swift`<br/>单测：`MixReadCoreTests.swift` |
| 35 | `PortContracts.lean` | `vetter_preserves_cap` | 整段上下文复核无论在线或离线回退，输出词数恒满足 `length ≤ candidates.length`（不突破密度上限） | `MixReadPorts.kt`（`ContextualVettingGateway`）<br/>单测：`PortContractsTest.kt` | 规划中（现有视口 AI 选词另经上限校验） | `PortContracts.swift`（`ContextualVettingGateway`）<br/>单测：`MixReadCoreTests.swift` |
| 36 | `PortContracts.lean` | `vetter_preserves_protected_invariance` | 上游候选满足的任意保护/安全谓词 `safe`（如护盾与非重叠），经复核后对全部输出仍严格成立 | `MixReadPorts.kt`（`ContextualVettingGateway`）<br/>单测：`PortContractsTest.kt` | 规划中 | `PortContracts.swift`<br/>单测：`MixReadCoreTests.swift` |
| 37 | `PortContracts.lean` | `vetter_offline_fallback_exact` | 本地 SLM 不可用（`false`）时，复核器原样返回输入候选列表，零改动零阻塞 | `MixReadPorts.kt`（`ContextualVettingGateway`）<br/>单测：`PortContractsTest.kt` | 规划中 | `PortContracts.swift`<br/>单测：`MixReadCoreTests.swift` |
| 38 | `EyeRestFsm.lean` | `timer_expiry_never_interrupts_mid_page` | 从 `.reading` 推进计时仅可停留 `.reading` 或置为 `.pendingBoundary`，绝不在页内中途跃迁至休息态 | `EyeRestReminderFsm.kt` + `ReaderActivity.kt`<br/>单测：`EyeRestReminderFsmTest.kt` | N/A（移动端长读定时） | `EyeRestReminderFsm.swift`<br/>单测：`MixReadCoreTests.swift` |
| 39 | `EyeRestFsm.lean` | `encouragement_only_after_countdown_zero` | 温和鼓励卡片仅当且仅当 FSM 处于 `.restCompleteEncouragement` 时允许展示 | `EyeRestReminderFsm.kt` + `EyeRestOverlayCard.kt`<br/>单测：`EyeRestReminderFsmTest.kt` | N/A | `EyeRestReminderFsm.swift` + `EyeRestInterstitialView.swift`<br/>单测：`MixReadCoreTests.swift` |
| 40 | `EyeRestFsm.lean` | `rest_tick_completes_iff_final` | 从 `.resting r` 走时一秒进入 `.restCompleteEncouragement` 当且仅当 `r ≤ 1`（倒计时归零） | `EyeRestReminderFsm.kt`<br/>单测：`EyeRestReminderFsmTest.kt` | N/A | `EyeRestReminderFsm.swift`<br/>单测：`MixReadCoreTests.swift` |
| 41 | `EyeRestFsm.lean` | `skip_increments_counter_and_resets_non_blocking` | 跳过护眼小憩恒无阻塞回到 `.reading`，将 `elapsedReadSec` 归零并将 `skipsToday` 递增 1 | `EyeRestReminderFsm.kt` + `ReaderActivity.kt`<br/>单测：`EyeRestReminderFsmTest.kt` | N/A | `EyeRestReminderFsm.swift`<br/>单测：`MixReadCoreTests.swift` |
| 42 | `EyeRestFsm.lean` | `page_boundary_triggers_rest_only_when_pending` | 自然翻页边界仅在 `.pendingBoundary` 时触发 `.resting restDurationSec`，在 `.reading` 时保持原状 | `EyeRestReminderFsm.kt` + `ReaderActivity.kt`<br/>单测：`EyeRestReminderFsmTest.kt` | N/A | `EyeRestReminderFsm.swift`<br/>单测：`MixReadCoreTests.swift` |
| 43 | `FeedSubscriptionSafety.lean` | `safe_feed_url_requires_http` | 凡通过 `isSafeFeedUrl` 的订阅 URL 协议必严格为 `.http` 或 `.https`，全面拦截 `file:`/`javascript:`/`data:` | `FeedSubscriptionEngine.kt`<br/>单测：`FeedSubscriptionEngineTest.kt` | N/A（原生阅读器订阅） | `FeedSubscriptionEngine.swift`<br/>单测：`MixReadCoreTests.swift` |
| 44 | `FeedSubscriptionSafety.lean` | `bounded_body_cache_invariant` | 对任意容量 `maxCap`（默认 `15`）、已有缓存与新键，`cachePut` 后长度恒满足 `≤ maxCap` | `BoundedBodyCacheOrder` + `FeedSubscriptionStore.kt`<br/>单测：`FeedSubscriptionEngineTest.kt`、`FeedSubscriptionStoreTest.kt` | N/A | `FeedSubscriptionEngine.swift`（`BoundedBodyCacheOrder`）<br/>单测：`MixReadCoreTests.swift` |
| 45 | `FeedSubscriptionSafety.lean` | `bounded_body_cache_contains_latest` | 当 `0 < maxCap` 时，最近写入的文章键必定存在于 `cachePut maxCap cache key` 中（最新即读保真） | `BoundedBodyCacheOrder` + `FeedSubscriptionStore.kt`<br/>单测：`FeedSubscriptionEngineTest.kt`、`FeedSubscriptionStoreTest.kt` | N/A | `FeedSubscriptionEngine.swift`<br/>单测：`MixReadCoreTests.swift` |
| 46 | `FeedSubscriptionSafety.lean` | `dedup_merge_preserves_nodup` | 若既有列表无重复（`existing.Nodup`），规范 URL 去重合并 `mergeFeedItems` 后恒保持 `Nodup` 且新条目前插保序 | `FeedSubscriptionEngine.kt` + `FeedSubscriptionStore.kt`<br/>单测：`FeedSubscriptionEngineTest.kt`、`FeedSubscriptionStoreTest.kt` | N/A | `FeedSubscriptionEngine.swift`<br/>单测：`MixReadCoreTests.swift` |
| 47 | `FeedSubscriptionSafety.lean` | `discover_returns_safe_feed_only` | 上游 `<link rel="alternate">` 自动发现若返回 `some s`，必严格满足 `isSafeFeedUrl s = true` | `FeedSubscriptionEngine.kt`（`discoverUpstreamFeedsFromHtml`）<br/>单测：`FeedSubscriptionEngineTest.kt` | N/A | `FeedSubscriptionEngine.swift`<br/>单测：`MixReadCoreTests.swift` |

> **公理审计结论**：执行 `lake clean && lake build && lake env lean MixReadSpec.lean` 后，全部 **12 模块 · 47 条核心定理**及若干辅助推论（如 `easy_defer_eventually_wakes`、`reduce_preserves_mutual_exclusion`、`network_outage_cache_or_fallback`）仅依赖 Lean 4 标准内置公理（`propext` / `Quot.sound` 或无公理），**零 `sorryAx`、零自定义公理**。

---

## 六、三端目录与诚实构建边界

### 1. 仓库目录总览

```text
MixRead/
├── .github/workflows/ios-ci.yml         # GitHub Actions macos-15 自动执行 iOS MixReadCore SwiftPM 构建与测试
├── formal/MixReadSpec/                  # Lean 4.16.0 形式化规范工程（零 Mathlib，纯 Init 内核）
│   ├── lakefile.toml                    # MixReadSpec 包声明
│   ├── lean-toolchain                   # 锁定 leanprover/lean4:v4.16.0
│   ├── MixReadSpec.lean                 # 根入口 + 47 条核心定理 #print axioms 公理足迹审计
│   └── MixReadSpec/                     # 12 个机检模块（HexagonalDag / MatcherSafety / RelayoutAnchor / FsrsMemory / ReviewSessionFsm / DualModeWeb / ReaderOverlayFsm / AiGatewaySafety / VocabAssessment / PortContracts / EyeRestFsm / FeedSubscriptionSafety）
├── core-mixread/                        # Android 纯 JVM 领域内核（统一 FSRS-5 与到期苏醒 / Ports & PiiRedactor / 50ms TtsRouter & Vetter / VocabSizeAssessmentEngine / EyeRestReminderFsm / Aho-Corasick / CompoundShield / MixReadGzipUtils.decompressBounded / 10,082 离线词库）
├── core-source/                         # Android 数据源层（OkHttp / Jsoup / MPL-2.0 org.mozilla:rhino 1.8.1 沙箱 / UrlArticleExtractor / FeedSubscriptionEngine / SmartNovelSourceDetector / 本地书与公版名著）
├── core-reader/                         # Android 阅读渲染引擎（120Hz 原生 Canvas / 色温护眼 / ChapterWindowPipeline 锚点保真 / 离线发音与 50ms LocalTtsPlugin 路由）
├── app/                                 # Android Material 3 应用壳（9 态互斥 ReaderOverlayFsm / 防闪烁 ReaderStyleSheet / EyeRestOverlayCard / FeedSubscriptionStore & FeedSubscriptionsScreen / 一键官方更新与公告 / 可选 BYOK MixReadAiGateway / Room v1 8 表零迁移无损兼容）
├── extensions/mixread-browser/          # MV3 浏览器扩展（Chrome / Edge / Firefox；纯 TS + esbuild + Vitest，零 React/Vue）
│   ├── manifest.json                    # MV3 + browser_specific_settings.gecko
│   ├── src/core/                        # 与 Lean 4 同构纯核心（types / matcher / fsrs5 / piiRedactor / ports / lexicon / aiEngine / aiSparseSelector / reviewDeck）
│   ├── src/content/                     # Mode A/B/C 处理器、ImmersiveTranslateBridge、AI 语境精讲悬停卡、划词 AI 工具条、微斜体编辑排印 CSS
│   ├── src/background/ · popup/ · options/
│   └── tests/                           # Vitest 单元测试套件（含 aiEngine.test.ts、reviewDeck.test.ts）
├── ios/MixReadApp/                      # iOS SwiftUI + Swift Package（零 CocoaPods，io.mixread.reader.ios）
│   ├── Package.swift · project.yml      # Swift 5.9+（iOS 16+ / macOS 13+）+ XcodeGen 描述
│   ├── Sources/MixReadCore/             # 纯 Foundation 核心（Fsrs5Scheduler / SparseMatcher / MixReadPorts / PortContracts / VocabSizeAssessmentEngine / EyeRestReminderFsm / FeedSubscriptionEngine / AppUpdateChecker / UrlArticleExtractor / ReviewSessionFsm / ReaderOverlayFsm / MixReadAiGateway / RelayoutPaginator）
│   ├── App/                             # SwiftUI 视图（BookshelfView / ReaderView / WordpackManagerView / StudyQuizView / VocabSizeTestView / EyeRestInterstitialView / FeedSubscriptionsView）
│   └── Tests/MixReadCoreTests/          # XCTest 不变量单测
├── tools/                               # 词包确定性构建脚本（build-mixread-wordpacks.py / build-vertical-packs.py）与词源 TSV
├── docs/                                # 架构与设计文档（统一 CC BY-SA 4.0，见 docs/LICENSE-DOCS）
├── CITATION.cff                         # 学术与工程引用元数据（CFF 1.2.0，license: [MPL-2.0, CC-BY-SA-4.0]）
└── LICENSE                              # 源代码许可文件（Mozilla Public License Version 2.0 / MPL-2.0）
```

### 2. 各端验证命令与诚实构建边界（Honest Build Boundary）

| 目标子系统 | Windows 本机可执行验证 | 验证命令 | 诚实边界说明 |
| --- | --- | --- | --- |
| **Lean 4.16.0 形式化证明**（`formal/MixReadSpec/`） | **可完整验证** | `lake clean && lake build && lake env lean MixReadSpec.lean` | 全机检通过即代表 **12 模块 47 条核心定理**零 `sorryAx`、零自定义公理成立 |
| **Android 4 模块**（`:core-mixread` / `:core-source` / `:core-reader` / `:app`） | **可完整验证** | `.\gradlew.bat :core-mixread:test :core-source:testDebugUnitTest :core-reader:testDebugUnitTest :app:testDebugUnitTest` | 需要 JDK 21 与 Android SDK `platforms;android-37.1`；Release 签名密钥存放在仓库之外 |
| **垂直词包质量与防炸弹校验**（`tools/`） | **可完整验证** | `python tools/build-vertical-packs.py --check-only` | 校验零全局 ID 冲突、IPA/释义完整性、确定性 gzip 头与有界解压安全（零人为 200 KB 上限） |
| **Browser Extension**（`extensions/mixread-browser/`） | **可完整验证** | `npm run typecheck`、`npm test` 与 `npm run build` | 完整覆盖核心算法、AI 网关/PII 脱敏、FSRS 词卡与 DOM 桥接单元测试；真实商店打包审核需目标浏览器加载实测 |
| **iOS App**（`ios/MixReadApp/`） | **不可在 Windows 本机编译；由 `.github/workflows/ios-ci.yml` 在 `macos-15` 自动验证 SwiftPM** | macOS 本机执行 `swift test` / `xcodebuild`，云端由 `.github/workflows/ios-ci.yml` 自动触发 | **明确声明**：Windows 平台不存在 Apple Xcode、`xcodebuild` 与 iOS SwiftUI/UIKit SDK；云端 `macos-15` CI 覆盖 `MixReadCore` 的 `swift build` / `swift test --verbose` / `swift build -c release`，完整 SwiftUI App 打包与真机调试仍须在 macOS + Xcode 16+ 上执行 |

#### iOS macOS 本机与 GitHub Actions `macos-15` 验证指南

仓库已内置 [`.github/workflows/ios-ci.yml`](../../.github/workflows/ios-ci.yml)，在 `main` / `v3-formal` 分支推送、PR 或手动触发时自动于 **`macos-15`** 运行 `swift build`、`swift test --verbose` 与 `swift build -c release`。在 macOS 15+ 本机（安装 Xcode 16+ 与 [XcodeGen](https://github.com/yonaskolb/XcodeGen)）也可执行完整模拟器构建：

```bash
cd ios/MixReadApp

# 1. 运行纯 Foundation 核心层 XCTest（覆盖 12 模块对应 Swift 契约）
swift test --verbose

# 2. 从 project.yml 生成 Xcode 工程并运行 iOS 模拟器构建
xcodegen generate
xcodebuild build \
  -project MixReadApp.xcodeproj \
  -scheme MixReadApp \
  -destination 'generic/platform=iOS Simulator' \
  CODE_SIGNING_ALLOWED=NO
```

---

## 七、双轨开源许可定稿（MPL-2.0 + CC BY-SA 4.0）

MixRead v3 正式锁定**源代码与文档双轨开源许可**，在所有端与元数据文件中保持严格一致：

### 1. 源代码许可：已锁定 **Mozilla Public License Version 2.0（`MPL-2.0`）**

- 仓库根目录 [LICENSE](../../LICENSE) 包含完整未经修改的 Mozilla 官方 **MPL-2.0** 协议文本，覆盖全部第一方源代码（Android 4 模块、Lean 4.16.0 形式化规范、MV3 浏览器扩展、iOS SwiftUI/SwiftPM 代码及构建脚本）。
- **版本演进说明**：早期 v2 草案曾采用 MIT 许可，现已在 MixRead v3 中正式升级并由 **`MPL-2.0`** 取代。
- **选择 `MPL-2.0` 的工程与生态考量**：
  1. **文件级弱著佐权**：对既有 MixRead 源码文件（FSRS-5 引擎、复合词/代码护盾、形式化规范、PII 脱敏门控、状态机实现）的改进须按 `MPL-2.0` 回馈开源，防止核心范式被简单闭源套壳；
  2. **灵活集成与跨平台分发**：新增独立文件可与其它协议代码自由组合形成 Larger Work，天然兼容 **Apple iOS App Store** 与 Chrome/Edge/Firefox 扩展商店分发条款，无 GPLv3 商店条款摩擦；
  3. **依赖生态同构**：与 `:core-source` 脚本沙箱所依赖的 `org.mozilla:rhino`（`MPL-2.0`）许可体系完全一致。

### 2. 文档与设计规范许可：已锁定 **Creative Commons Attribution-ShareAlike 4.0（`CC BY-SA 4.0`）**

- `docs/` 目录下全部设计文档、阅读范式论述、架构规范与数学模型（含本文、`FSRS-MEMORY-MODEL.md`、`DESIGN-PHILOSOPHY.md`、`REVIEW-MECHANISM.md`、`ANDROID-USE.md`、`CLOUD.md` 等）统一遵循 **CC BY-SA 4.0**，完整条款见 [../LICENSE-DOCS](../LICENSE-DOCS)。
- 署名与引用元数据统一记录于根目录 [CITATION.cff](../../CITATION.cff)（`license: [MPL-2.0, CC-BY-SA-4.0]`）。

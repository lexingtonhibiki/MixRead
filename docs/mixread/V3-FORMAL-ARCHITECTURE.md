# MixRead v3 形式化架构规范（Formal-Verification Hexagonal Architecture）

> **文档许可协议**：CC BY-SA 4.0（详见 [../LICENSE-DOCS](../LICENSE-DOCS)）  
> **源代码许可协议**：MPL-2.0（详见 [../../LICENSE](../../LICENSE)，v3 已由早期 v2 MIT 草案正式升级为 MPL-2.0）  
> **引用信息**：见仓库根目录 [CITATION.cff](../../CITATION.cff)（`license: [MPL-2.0, CC-BY-SA-4.0]`）  
> **前置阅读**：[DESIGN-PHILOSOPHY.md](DESIGN-PHILOSOPHY.md)（稀疏内嵌第一性原理）· [REVIEW-MECHANISM.md](REVIEW-MECHANISM.md)（信号分离与轻复习闭环）· [FSRS-MEMORY-MODEL.md](FSRS-MEMORY-MODEL.md)（FSRS-5 记忆与有限休眠自动苏醒模型）

---

## 0. 架构总纲与 v3 核心架构跃迁

MixRead v3 不是对 v2 的零散补丁叠加，而是一次由**形式化不变量先行**驱动的跨端架构收敛，围绕五大核心跃迁构建：

1. **先证明再实现（Lean 4.16.0 · 8 模块 · 27 条机检定理）**：用零 Mathlib 依赖的纯 **Lean 4.16.0**（`formal/MixReadSpec/`）对架构无环性、PII 脱敏门控、非重叠匹配与保护区隔离、重排锚点保真、FSRS-5 有限休眠与到期自动苏醒、复习 FSM、8 态互斥 `ReaderOverlayFsm`、网页 `notranslate` 幂等及 AI 网关安全与有界缓存建立机检定理（零 `sorryAx`、零 `admit`、零自定义 `axiom`）。
2. **封闭代数覆盖层状态机（`ReaderOverlayFsm`）**：彻底淘汰易冲突的多布尔 UI 开关，以封闭的 8 态互斥代数类型驱动阅读器顶层覆盖态（`cleanReading` / `hudVisible` / `wordLookup` / `lightReview` / `readingReceipt` / `styleSheet` / `tocSheet` / `mixReadSheet`），从类型层面根治状态竞态与收据卡死。
3. **统一 FSRS-5 调度与有限休眠自动苏醒**：将主复习评级（`MixReadReviewPolicy.grade()`）与章节规划（`MixReadChapterPlanner` / `MixReadScaffoldingPolicy`）全面统一至 `Fsrs5Scheduler`，实现 `30–365` 天有限休眠到期自动苏醒为 Stage 2 裸读轻检，同时确保显式永久抑制（`USER_SUPPRESSED`）永不自动打扰，并保持 Android Room v1 零 Schema 迁移无损兼容。
4. **离线确定性基底 + 隐私优先可选 BYOK AI 增强**：
   - 核心阅读与匹配链路坚持**零 LLM 依赖、O(N) 低 CPU、100% 本地离线可运行**；
   - **Android / iOS**：查词卡支持按需开启的可选 BYOK **`AI 语境精讲`**（`MixReadAiGateway` + 强制本地 `PiiRedactor` / `SafeRemoteTranslationGateway` + 有界 LRU 缓存 + 断网完全回退离线，默认关闭零静默联网）；
   - **AI 拥抱型浏览器扩展（MV3）**：在保持零 React/Vue 轻量化与离线 O(N) 内核基础上，原生提供 **`AI 语境精讲`**、**`AI 辅助稀疏选词`**、**`划词 AI 工具条`** 与 **`FSRS-5 网页词卡复习`**，全部远程请求受同一 PII 脱敏门控与断网离线回退保障。
5. **数据与软件分离原则（Data vs. Software Separation Principle）**：明确区分「软件运行时体积」与「语言词库数据（`.json.gz`）」，拒绝以伪软件体积上限扼杀词库质量（详见第三节）。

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
| **移动端离线长篇阅读** | 纸书 | 无 | 非主战场 | 非主战场 | **120Hz 原生 Canvas + 8 态互斥 `ReaderOverlayFsm` + 纯色温 OLED 护眼 + 公众号直读 + 可选 BYOK AI 精讲** |
| **记忆调度与防误伤** | 人工固定 | 简单词表/存在拆词风险 | AI 辅助记忆 | 无内建词汇间隔调度 | **统一 FSRS-5 有限休眠（30–365 天到期自动苏醒）+ Lean 4.16.0（8 模块 27 定理）+ 复合词/代码护盾** |

---

## 三、数据与软件分离原则（Data vs. Software Separation Principle）

MixRead v3 将**软件工程本体**与**语言词库数据**在架构、单测门禁与打包审计上彻底解耦：

1. **词库文件（`.json.gz`）是数据，不是软件二进制膨胀**：
   - 内置 6 阶核心词库与 `domain-tech.json.gz` / `domain-ecommerce.json.gz` / `domain-academic.json.gz` 等垂直领域词包承载的是高密度语言学知识（中文触发词、目标外文词、精确释义、词性与真实美式 IPA `/.../`）。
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
        PA["PlatformAndroid: :core-source / :core-reader / :app (ReaderOverlayFsm + MixReadAiGateway)"]
        PB["PlatformBrowser: extensions/mixread-browser MV3 (AI 精讲/选词/工具条/FSRS 词卡)"]
        PI["PlatformIos: ios/MixReadApp SwiftUI (ReaderOverlayFsm + MixReadAiGateway)"]
    end

    subgraph L2["Rank 2 - 端口契约与隐私安全门控层 (CorePorts)"]
        PORTS["CorePorts: Translation / Tts / ContentExtractor / Lexicon / MemoryScheduler"]
        GW["SafeRemoteTranslationGateway + AiGatewaySafety (强制 PiiRedactor 脱敏 + 有界 LRU + 离线回退)"]
        PORTS --- GW
    end

    subgraph L1["Rank 1 - 纯算法内核层 (Pure Core)"]
        CL["CoreLexicon (6 阶核心 + 3 垂直词包 + MixReadGzipUtils.decompressBounded)"]
        CF["CoreFsrs (统一 FSRS-5 遗忘曲线 + 有限休眠到期自动苏醒)"]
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

### 核心领域值对象、端口契约与安全门控明细

| 契约 / 组件 | 职责与冻结语义 | 多端适配器实现 |
| --- | --- | --- |
| **`LanguagePair(source, target)`** | 通用 BCP-47 两两语言对值对象（如 `zh→en`、`en→ja`、`ja→zh`）。词包 Schema、匹配边界守卫、TTS 路由与 FSRS 状态均按 `(source, target)` 参数化，结构上零阻碍扩展至任意语言对。 | Kotlin `io.mixread.core.ports.LanguagePair`；TS `src/core/types.ts`；Swift `MixReadPorts.swift` |
| **`LexicalTier(1..6)`** | 通用 6 阶词汇难度标尺（`1` 最基础高频 → `6` 高阶专业/学术），支撑全局门槛过滤（`vocabFloor`）与词库页「按分级」排序。 | Kotlin `LexicalTier`；TS `LexicalTier`；Swift `LexicalTier` |
| **`TranslationPort` + `PiiRedactor` + `SafeRemoteTranslationGateway`** | `PiiRedactor` 本地捕获邮箱、国内/国际手机号、13–19 位银行卡号、API 密钥（`sk-...`、`ghp_...`、`github_pat_...`、`AIza...`、`AKIA...`）并替换为可逆占位符 `[[MIXREAD_PII_i]]`。**`SafeRemoteTranslationGateway` 是所有非本地远程调用的唯一合法出站门控**：出站前必先 `redact()`，回包后本地 `restore()`。 | Kotlin `MixReadPorts.kt`；Browser `src/core/piiRedactor.ts` + `src/core/ports.ts`；Swift `MixReadPorts.swift` |
| **`MixReadAiGateway` / `aiEngine.ts`** | 可选 BYOK AI 语境增强网关（默认关闭）：① 先查有界 LRU 缓存（Android/iOS `128` 条，Browser `200` 条）；② 本机回环端点（严格校验 `localhost` / `127.0.0.1` / `::1`）直连本地 Ollama；③ 远程 BYOK（OpenAI / DeepSeek / OpenRouter / Anthropic / Gemini）强制经 `SafeRemoteTranslationGateway` + `PiiRedactor`；④ 网络异常/配置缺失/JSON 异常 100% 优雅降级，永不阻塞阅读。 | Android `app/.../data/ai/MixReadAiGateway.kt`；Browser `src/core/aiEngine.ts` + `src/core/aiSparseSelector.ts`；iOS `Sources/MixReadCore/MixReadAiGateway.swift` |
| **`ReaderOverlayFsm`** | 封闭 8 态互斥阅读器覆盖层状态机（`CleanReading`、`HudVisible`、`WordLookup`、`LightReview`、`ReadingReceipt`、`StyleSheet`、`TocSheet`、`MixReadSheet`），统一收敛全部手势、返回键、微收据关闭与异步 AI 回包（带 `tokenId` 防竞态校验）。 | Android `app/.../ui/reader/ReaderOverlayFsm.kt`；iOS `Sources/MixReadCore/ReaderOverlayFsm.swift` |
| **`TtsPort`** | 本地离线优先语音接口，严格隔离 `en-US` 与 `en-GB`（`en-GB` 绝不回退内置 `en-US` MP3），未显式配置云端适配器绝不静默联网。 | Android `MixReadSpeech` / `MixReadSpeechPolicy`；Browser Web Speech API；iOS `AVSpeechSynthesizer` |
| **`ContentExtractorPort`** | 提取 `mp.weixin.qq.com` 微信公众号正文、通用 Readability 网页文章与小说站智能目录/正文选择器（`SmartNovelSourceDetector`）。 | Android `:core-source` `UrlArticleExtractor` + `SmartNovelSourceDetector`；iOS `UrlArticleExtractor.swift` |
| **`LexiconPort` + `MixReadGzipUtils`** | 统一词库加载、优先级合并、ReDoS 静态安全校验与 `MixReadGzipUtils.decompressBounded` 防炸弹解压。 | Android `MixReadLexicon` + `MixReadGzipUtils`；Browser `src/core/lexicon.ts`；iOS `MixReadCore` |
| **`MemorySchedulerPort`（统一 FSRS-5）** | 统一间隔重复调度、有限休眠（`30–365` 天）与到期自动苏醒（`shouldWakeDormant` / `wakeIfDormancyExpired`）；数学与 Room v1 零迁移映射见 [FSRS-MEMORY-MODEL.md](FSRS-MEMORY-MODEL.md)。 | Kotlin `Fsrs5Scheduler.kt` + `MixReadReviewPolicy.kt` + `MixReadChapterPlanner.kt`；TS `src/core/fsrs5.ts` + `src/core/reviewDeck.ts`；Swift `Fsrs5Scheduler.swift` |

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

### 2. 封闭 8 态互斥阅读器覆盖层状态机（`ReaderOverlayFsm.lean`）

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
    CleanReading --> [*]: "hudBack / systemBack（exitToBookshelf）"

    HudVisible --> CleanReading: "tapCenter / pageTurn / swipe / volumeKey / systemBack / dismiss（hideSystemBars）"
    HudVisible --> [*]: "hudBack（exitToBookshelf）"

    WordLookup --> CleanReading: "tapCenter / pageTurn / swipe / volumeKey / systemBack / dismiss（clearTokenSelection）"
    ReadingReceipt --> CleanReading: "任意阅读/导航事件（dismissReceiptTracker）"
    ReadingReceipt --> [*]: "hudBack（exitToBookshelf）"
    LightReview --> ReadingReceipt: "showReceipt"
    LightReview --> CleanReading: "hudBack / systemBack / dismiss"
    StyleSheet --> CleanReading: "hudBack / systemBack / dismiss"
    TocSheet --> CleanReading: "hudBack / systemBack / dismiss"
    MixReadSheet --> CleanReading: "hudBack / systemBack / dismiss"
```

> **核心不变量**：任意时刻最多仅 1 个覆盖层活跃（`overlay_mutual_exclusion`），且安静的复习邀请条仅允许在 `CleanReading` 展示（`invitation_banner_only_in_clean_reading`）。

### 3. Lean 4.16.0 形式化定理全量追踪表（8 模块 · 27 条机检定理）

形式化规范工程位于 `formal/MixReadSpec/`，锁定工具链 **`leanprover/lean4:v4.16.0`**，基于纯 Lean 4 核心库（`Init` / `Nat` / `List` / `Bool` / `Option` / `Prop`，**零 Mathlib 依赖**），严守 **零 `sorryAx` · 零 `admit` · 零自定义 `axiom`**。全部 27 条定理均在根模块 [`formal/MixReadSpec/MixReadSpec.lean`](../../formal/MixReadSpec/MixReadSpec.lean) 中执行 `#print axioms` 审计：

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
| 20 | `ReaderOverlayFsm.lean` | `overlay_mutual_exclusion` | 8 个顶层覆盖态严格互斥：`activeCount s ≤ 1` 且 `activeCount s = 0 ↔ s = .cleanReading` | `ReaderOverlayFsm.kt` + `ReaderActivity.kt`<br/>单测：`ReaderOverlayFsmTest.kt` | N/A（单悬停卡/浮条模式） | `ReaderOverlayFsm.swift` + `ReaderView.swift`<br/>单测：`MixReadCoreTests.swift` |
| 21 | `ReaderOverlayFsm.lean` | `receipt_never_blocks_any_reading_event` | 所有阅读、导航、关闭与开面板事件均立即退出 `.readingReceipt` 并派发 `.dismissReceiptTracker` | `ReaderOverlayFsm.kt` + `ReaderActivity.kt`<br/>单测：`ReaderOverlayFsmTest.kt` | N/A | `ReaderOverlayFsm.swift` + `ReaderView.swift`<br/>单测：`MixReadCoreTests.swift` |
| 22 | `ReaderOverlayFsm.lean` | `hud_back_always_exits_to_bookshelf` | `.hudVisible` 下触发 `.hudBack` 恒转入 `(.cleanReading, .exitToBookshelf)` | `ReaderOverlayFsm.kt` + `ReaderActivity.kt`<br/>单测：`ReaderOverlayFsmTest.kt` | N/A | `ReaderOverlayFsm.swift`<br/>单测：`MixReadCoreTests.swift` |
| 23 | `ReaderOverlayFsm.lean` | `system_back_from_clean_exits` | `.cleanReading` 下系统返回直退书架；其余 7 态下系统返回均收敛回 `.cleanReading` 并清理状态 | `ReaderOverlayFsm.kt` + `ReaderActivity.kt`<br/>单测：`ReaderOverlayFsmTest.kt` | N/A | `ReaderOverlayFsm.swift`<br/>单测：`MixReadCoreTests.swift` |
| 24 | `ReaderOverlayFsm.lean` | `invitation_banner_only_in_clean_reading` | 安静复习邀请横幅严格仅允许在 `.cleanReading` 态显示，永不与 HUD/查词/面板/收据重叠 | `ReaderOverlayFsm.kt` + `ReaderActivity.kt`<br/>单测：`ReaderOverlayFsmTest.kt` | N/A | `ReaderOverlayFsm.swift`<br/>单测：`MixReadCoreTests.swift` |
| 25 | `AiGatewaySafety.lean` | `remote_ai_dispatch_always_redacts_pii` | 任何路由至 `.remoteByokLlm` 的 AI 请求必已完成本地 PII 脱敏（`piiRedacted = true`）且必为非回环端点 | `MixReadAiGateway.kt` + `MixReadPorts.kt`<br/>单测：`MixReadAiGatewayTest.kt` | `src/core/aiEngine.ts` + `src/core/piiRedactor.ts`<br/>单测：`aiEngine.test.ts` | `MixReadAiGateway.swift`<br/>单测：`MixReadCoreTests.swift` |
| 26 | `AiGatewaySafety.lean` | `ai_failure_never_blocks_reading` | 断网或端点故障（`networkOk = false`）时，缓存未命中一律优雅回退 `.offlineFallback`，全部路径恒保持 `readingUnblocked = true` | `MixReadAiGateway.kt` + `MixReadWordLookupCard.kt`<br/>单测：`MixReadAiGatewayTest.kt` | `src/core/aiEngine.ts` + `src/core/aiSparseSelector.ts`<br/>单测：`aiEngine.test.ts` | `MixReadAiGateway.swift` + `ReaderView.swift`<br/>单测：`MixReadCoreTests.swift` |
| 27 | `AiGatewaySafety.lean` | `bounded_lru_cache_invariant` | 对任意容量 `maxEntries`、已有缓存与插入项，`lruInsert` 结果长度严格满足 `length ≤ maxEntries` | `MixReadAiGateway.kt`（`MAX_CACHE_ENTRIES = 128`）<br/>单测：`MixReadAiGatewayTest.kt` | `src/core/aiEngine.ts`（`MAX_AI_CACHE_ENTRIES = 200`）<br/>单测：`aiEngine.test.ts` | `MixReadAiGateway.swift`（`maxEntries = 128`）<br/>单测：`MixReadCoreTests.swift` |

> **公理审计结论**：执行 `lake clean && lake build && lake env lean MixReadSpec.lean` 后，全部 27 条核心定理及若干辅助推论（如 `easy_defer_eventually_wakes`、`reduce_preserves_mutual_exclusion`、`network_outage_cache_or_fallback`）仅依赖 Lean 4 标准内置公理（`propext` / `Quot.sound` 或无公理），**零 `sorryAx`、零自定义公理**。

---

## 六、三端目录与诚实构建边界

### 1. 仓库目录总览

```text
MixRead/
├── formal/MixReadSpec/                  # Lean 4.16.0 形式化规范工程（零 Mathlib，纯 Init 内核）
│   ├── lakefile.toml                    # MixReadSpec 包声明
│   ├── lean-toolchain                   # 锁定 leanprover/lean4:v4.16.0
│   ├── MixReadSpec.lean                 # 根入口 + 27 条核心定理 #print axioms 公理足迹审计
│   └── MixReadSpec/                     # 8 个机检模块（HexagonalDag / MatcherSafety / RelayoutAnchor / FsrsMemory / ReviewSessionFsm / DualModeWeb / ReaderOverlayFsm / AiGatewaySafety）
├── core-mixread/                        # Android 纯 JVM 领域内核（统一 FSRS-5 与到期苏醒 / Ports & PiiRedactor / Aho-Corasick / CompoundShield / MixReadGzipUtils.decompressBounded / 核心与三大垂直词包）
├── core-source/                         # Android 数据源层（OkHttp / Jsoup / MPL-2.0 org.mozilla:rhino 1.8.1 沙箱 / UrlArticleExtractor / SmartNovelSourceDetector / 本地书与公版名著）
├── core-reader/                         # Android 阅读渲染引擎（120Hz 原生 Canvas / 色温护眼 / ChapterWindowPipeline 锚点保真 / 离线 TTS）
├── app/                                 # Android Material 3 应用壳（8 态互斥 ReaderOverlayFsm / 可选 BYOK MixReadAiGateway / Room v1 8 表零迁移无损兼容 / 粘贴网址直读 / 词库 5 维排序）
├── extensions/mixread-browser/          # MV3 浏览器扩展（Chrome / Edge / Firefox；纯 TS + esbuild + Vitest，零 React/Vue）
│   ├── manifest.json                    # MV3 + browser_specific_settings.gecko
│   ├── src/core/                        # 与 Lean 4 同构纯核心（types / matcher / fsrs5 / piiRedactor / ports / lexicon / aiEngine / aiSparseSelector / reviewDeck）
│   ├── src/content/                     # Mode A/B/C 处理器、ImmersiveTranslateBridge、AI 语境精讲悬停卡、划词 AI 工具条、微斜体编辑排印 CSS
│   ├── src/background/ · popup/ · options/
│   └── tests/                           # Vitest 单元测试套件（含 aiEngine.test.ts、reviewDeck.test.ts）
├── ios/MixReadApp/                      # iOS SwiftUI + Swift Package（零 CocoaPods，io.mixread.reader.ios）
│   ├── Package.swift · project.yml      # Swift 5.9+（iOS 16+ / macOS 13+）+ XcodeGen 描述
│   ├── Sources/MixReadCore/             # 纯 Swift 核心（Fsrs5Scheduler / SparseMatcher / MixReadPorts / UrlArticleExtractor / ReviewSessionFsm / ReaderOverlayFsm / MixReadAiGateway / RelayoutPaginator）
│   ├── App/                             # SwiftUI 视图（BookshelfView / ReaderView / WordpackManagerView / StudyQuizView）
│   └── Tests/MixReadCoreTests/          # XCTest 不变量单测
├── tools/                               # 词包确定性构建脚本（build-mixread-wordpacks.py / build-vertical-packs.py）与词源 TSV
├── docs/                                # 架构与设计文档（统一 CC BY-SA 4.0，见 docs/LICENSE-DOCS）
├── CITATION.cff                         # 学术与工程引用元数据（CFF 1.2.0，license: [MPL-2.0, CC-BY-SA-4.0]）
└── LICENSE                              # 源代码许可文件（Mozilla Public License Version 2.0 / MPL-2.0）
```

### 2. 各端验证命令与诚实构建边界（Honest Build Boundary）

| 目标子系统 | Windows 本机可执行验证 | 验证命令 | 诚实边界说明 |
| --- | --- | --- | --- |
| **Lean 4.16.0 形式化证明**（`formal/MixReadSpec/`） | **可完整验证** | `lake clean && lake build && lake env lean MixReadSpec.lean` | 全机检通过即代表 8 模块 27 条核心定理零 `sorryAx`、零自定义公理成立 |
| **Android 4 模块**（`:core-mixread` / `:core-source` / `:core-reader` / `:app`） | **可完整验证** | `.\gradlew.bat :core-mixread:test :core-source:testDebugUnitTest :core-reader:testDebugUnitTest :app:testDebugUnitTest` | 需要 JDK 21 与 Android SDK `platforms;android-37.1`；Release 签名密钥存放在仓库之外 |
| **垂直词包质量与防炸弹校验**（`tools/`） | **可完整验证** | `python tools/build-vertical-packs.py --check-only` | 校验零全局 ID 冲突、IPA/释义完整性、确定性 gzip 头与有界解压安全（零人为 200 KB 上限） |
| **Browser Extension**（`extensions/mixread-browser/`） | **可完整验证** | `npm run typecheck`、`npm test` 与 `npm run build` | 完整覆盖核心算法、AI 网关/PII 脱敏、FSRS 词卡与 DOM 桥接单元测试；真实商店打包审核需目标浏览器加载实测 |
| **iOS App**（`ios/MixReadApp/`） | **无法在 Windows 本机编译或运行测试** | 须在 **macOS** 或 **GitHub Actions `macos-15`** 执行（见下） | **明确声明**：Windows 平台不存在 Apple Xcode、`xcodebuild` 与 iOS SwiftUI/UIKit SDK，本机绝不宣称已完成 iOS 编译通过；仅保证源码与 Lean 4 契约及 Swift 5.9+ 语法规范对齐 |

#### iOS macOS 本机与 GitHub Actions `macos-15` 验证指南

在 macOS 15+（安装 Xcode 16+ 与 [XcodeGen](https://github.com/yonaskolb/XcodeGen)）环境下执行：

```bash
cd ios/MixReadApp

# 1. 运行纯 Swift 核心层 XCTest（覆盖 FSRS-5 休眠苏醒、PII 脱敏、ReaderOverlayFsm、MixReadAiGateway、匹配护盾、公众号提取）
swift test

# 2. 从 project.yml 生成 Xcode 工程并运行 iOS 模拟器构建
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

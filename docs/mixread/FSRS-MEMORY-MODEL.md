# MixRead v3 FSRS-5 记忆调度与有限休眠模型

> **文档许可协议**：CC BY-SA 4.0（详见 [../LICENSE-DOCS](../LICENSE-DOCS)）  
> **源代码许可协议**：MPL-2.0（详见 [../../LICENSE](../../LICENSE)）  
> **配套架构文档**：[V3-FORMAL-ARCHITECTURE.md](V3-FORMAL-ARCHITECTURE.md) · [REVIEW-MECHANISM.md](REVIEW-MECHANISM.md)

---

## 一、演进动因：为什么从 v2 固定倍增升级到 v3 统一 FSRS-5？

MixRead `1.0.4-v2` 采用极简指数阶梯（首次答对 `1` 天起步，连对翻倍至 `30` 天上限；答错 `10` 分钟后到期）并配合「**太简单 · 不再出现**」（永久 `muted = true`）。在长时间真实阅读中，这套简化策略暴露出两类结构性缺陷：

1. **永久静音的不可逆记忆盲区**：读小说时随手点下「太简单」往往代表「此刻很眼熟」，不代表半年后在脱离小说语境的技术文档或考试里依然稳固。永久拉黑不仅无法校正误点，还让本该进入超长间隔抽检的词永久脱离记忆曲线。
2. **「短期眼熟暂缓」与「低阶基础词清理」职责混为一谈**：像 `boy`、`girl`、`cat` 这类小学基础词，本应通过**词库门槛（`vocabFloor`）或词库管理批量排序**成片处理，而不是逼着用户在看小说时逐词点击静音。

因此，MixRead v3 将全链路底层记忆调度统一升级为 **FSRS-5（Free Spaced Repetition Scheduler v5）幂律遗忘模型**（Android `MixReadReviewPolicy.grade()`、`MixReadChapterPlanner` 与 `MixReadScaffoldingPolicy` 均统一驱动自 `Fsrs5Scheduler`，Browser `reviewDeck.ts` 与 iOS `Fsrs5Scheduler.swift` 完全同构），并明确拆分「正文有限休眠（到期自动苏醒）」与「词库管理永久抑制/门槛治理」两大职责。

---

## 二、FSRS-5 幂律遗忘曲线与核心参数

### 1. 幂律遗忘方程

MixRead v3 在三端核心（Kotlin `Fsrs5Scheduler.kt` / TypeScript `fsrs5.ts` / Swift `Fsrs5Scheduler.swift`）统一采用 FSRS-5 标准幂律遗忘曲线（纯文本形式：`R(t, S) = (1 + FACTOR * t / S)^(-0.5)`，其中 `FACTOR = 19/81`、`DECAY = -0.5`）：

$$R(t, S) = \left(1 + \text{FACTOR} \cdot \frac{t}{S}\right)^{\text{DECAY}}$$

其中冻结常量如下：

| 常量 | 精确值 | 说明 |
| --- | --- | --- |
| `DECAY` | `-0.5` | FSRS-5 标准幂律衰减指数（相对指数曲线更能拟合人类长尾记忆保持率） |
| `FACTOR` | `19/81`（浮点 `19.0 / 81.0` $\approx 0.2345679$） | 校准系数，使 $t = S$ 时精确命中 $R = 0.90$ |
| `RETRIEVABILITY_TARGET` | `0.90` | 目标回忆提取率（90%） |
| `DAY_MILLIS` | `86,400,000 ms` | 一天毫秒数 |
| `MIN_EASY_DORMANCY_DAYS` | `30` | 「太简单 · 暂缓复现」最短有限休眠天数 |
| `MAX_EASY_DORMANCY_DAYS` | `365` | 「太简单 · 暂缓复现」最长有限休眠天数 |

### 2. 关键数学性质

1. **边界归一性**：当经过天数 $t = 0$ 时，$R(0, S) = (1 + 0)^{-0.5} = 1.0$。
2. **稳定性 $S$ 的精确物理含义**：当 $t = S$ 时，
   $$R(S, S) = \left(1 + \frac{19}{81}\right)^{-0.5} = \left(\frac{100}{81}\right)^{-0.5} = \frac{9}{10} = 0.90$$
   因此，稳定性 `stabilityDays`（$S$）直接等于**该词回忆概率自然衰减到 90% 所需的天数**。反解目标保持率 $R_{\text{target}}$ 对应的最佳复习间隔：
   $$I(S, R_{\text{target}}) = \frac{S}{\text{FACTOR}} \left(R_{\text{target}}^{1/\text{DECAY}} - 1\right) \implies I(S, 0.90) = S$$
3. **严格单调递减性**：对任意 $S > 0$ 与 $0 \le t_1 \le t_2$，恒有
   $$0 < R(t_2, S) \le R(t_1, S) \le 1$$
   随流逝时间增长，可提取概率绝不反常上升。

### 3. 四档评分与状态转移

三端冻结四档评分枚举 `FsrsRating`：

| 评分 | 枚举值 | 首次学习初始稳定性 $S_0$（天） | 语义与调度行为 |
| --- | --- | --- | --- |
| **`AGAIN`** | `1` | `0.4` | 没想起 / 选错：`lapses + 1`，难度上调（上限 `10.0`），稳定性按遗忘回退公式收缩，短时重新安排巩固 |
| **`HARD`** | `2` | `1.6` | 勉强想起：难度微升，稳定性温和增长 |
| **`GOOD`** | `3` | `3.2` | 正常想起：标准稳定性增长，随低难度与低 $R$（接近到期时成功回忆的间隔效应）获得更高增益 |
| **`EASY`** | `4` | `15.6` | 毫不费力：难度下调（下限 `1.0`），给予额外易度加权并拉开间隔 |

- **难度边界不变式**：所有路径均强制夹紧 `difficulty ∈ [1.0, 10.0]`；
- **状态数据结构**（以 Kotlin 冻结契约 `io.mixread.core.fsrs.FsrsCardState` 为基准，TS/Swift 同构）：
  - `stabilityDays: Double`（默认 `0.0`，未复习前）
  - `difficulty: Double`（默认 `5.0`，区间 `[1.0, 10.0]`）
  - `reps: Int`（累计有效首答次数）
  - `lapses: Int`（累计遗忘次数）
  - `lastReviewMillis: Long`
  - `dueMillis: Long`
  - `status: WordVisibilityStatus`（`ACTIVE` / `DORMANT` / `FLOOR_EXCLUDED` / `USER_SUPPRESSED`）

---

## 三、整数缩放 Lean 4.16.0 形式化对应模型（`FsrsMemory.lean`）

浮点运算（IEEE-754 `Float` / `Double`）的舍入细节极易污染形式化证明内核，或被迫引入未经验证的浮点公理。为此，`formal/MixReadSpec/MixReadSpec/FsrsMemory.lean` 采用纯自然数（`Nat`）构建**零浮点、零 Mathlib 依赖**的整数千分比代理模型：

```lean
def retrievabilityPermille (stabilityDays elapsedDays : Nat) : Nat :=
  (1000 * stabilityDays) / (stabilityDays + elapsedDays)
```

### 1. 代理模型与真实 FSRS-5 曲线的序同构性

设无量纲时间比 $x = t / S \ge 0$：
- 真实运行时曲线：$R(x) = \left(1 + \frac{19}{81} x\right)^{-0.5}$
- Lean 4 连续原型：$\tilde{R}(x) = \frac{1}{1 + x}$，离散缩放后取整得 $\lfloor 1000 \cdot \tilde{R}(x) \rfloor = \lfloor \frac{1000 S}{S + t} \rfloor$

两者在 $x \in [0, +\infty)$ 上满足完全一致的结构特征：
1. 起点均为 $1$（`retrievabilityPermille S 0 = 1000`）；
2. 均关于 $x = t / S$ **严格单调递减**且恒正有界；
3. 当 $t \to \infty$ 时均单调收敛至 $0$。

### 2. 有限休眠到期苏醒形式化语义（`shouldWakeDormant` / `wakeIfDormancyExpired`）

为在内核层杜绝「有限休眠词被永久遗忘」或「显式永久静音词意外复活」两类反向缺陷，`FsrsMemory.lean` 定义了纯判定与唤醒函数：

```lean
def shouldWakeDormant (s : CardState) (nowDay : Nat) : Bool :=
  match s.status with
  | .dormant        => decide (s.dueDay ≤ nowDay)
  | .userSuppressed => false
  | .active         => false
  | .floorExcluded  => false

def wakeIfDormancyExpired (s : CardState) (nowDay : Nat) : CardState :=
  if shouldWakeDormant s nowDay then restoreActive s else s
```

因此，Lean 4.16.0 机检定理与三端数值单测形成**双层验证闭环**：
- **Lean 4.16.0 机检证明**（`FsrsMemory.lean`，5 条核心定理 + 推论全覆盖所有自然数输入空间，零 `sorryAx`）：
  1. `easy_defer_finite_dormancy`：`(deferAsTooEasy s nowDay).status = .dormant ∧ 30 ≤ intervalDays ∧ intervalDays ≤ 365`
  2. `reinforcement_never_upgrades_mastery`：`grade s r nowDay true = s`
  3. `floor_exclusion_reversible`：屏蔽为 `.floorExcluded` 后 `restoreActive` 完整保留 `stabilityDays` / `difficulty` / `streak` 且恢复 `.active`
  4. `retrievability_monotone_decreasing`：`∀ S t₁ t₂, 0 < S → t₁ ≤ t₂ → retrievabilityPermille S t₂ ≤ retrievabilityPermille S t₁`
  5. `dormant_word_wakes_on_expiry`：`.dormant` 词条在 `s.dueDay ≤ nowDay` 时必触发 `shouldWakeDormant = true` 且 `wakeIfDormancyExpired` 恢复 `.active`；`.userSuppressed` 词条对任意 `nowDay` 恒不自动苏醒（推论 `easy_defer_eventually_wakes` 进一步证明经 `deferAsTooEasy` 暂缓的词在 `startDay + 365` 前必自动苏醒）。
- **三端数值与唤醒单测**（`Fsrs5SchedulerTest.kt`、`FsrsDormancyWakeupTest.kt`、`MixReadReviewPolicyTest.kt` / `fsrs5.test.ts`、`reviewDeck.test.ts` / `MixReadCoreTests.swift`）：对真实 `Double` 幂律公式验证 `R(0, S) == 1.0`、`R(S, S) ≈ 0.90`、单调性、`[30, 365]` 休眠区间边界、到期自动苏醒为 Stage 2 裸读与永久静音零唤醒。

---

## 四、职责分离：正文「太简单 · 暂缓复现」vs 词库管理排序治理

v3 最重要的交互与建模决策之一，是将「**阅读当下觉得太简单**」与「**系统性清理低于自身水平的基础词**」彻底解耦：

### 1. 正文查词卡 / 复习卡：「太简单 · 暂缓复现」（有限休眠 `30–365` 天）

- **交互文案升级**：查词卡按钮由 v2 的 `太简单 · 不再出现` 统一改为 **`太简单 · 暂缓复现`**；处于暂缓状态的恢复按钮统一为 **`恢复出现`**。
- **有限休眠计算（`Fsrs5Scheduler.deferAsTooEasy`）**：
  - 不再把词永久删除或拉黑；
  - 将 `status` 置为 `WordVisibilityStatus.DORMANT`，根据该词既有 `stabilityDays` 与 `reps` 计算休眠间隔，首次暂缓约 **45 天**，随历史巩固记录平滑增长，严格夹紧在 **`[30, 365]` 天** 之间；
  - 落盘后向读者展示一句轻柔、无阻塞的反馈提示：**`已暂缓 X 天，遗忘前再轻检`**（其中 `X = Fsrs5Scheduler.dormancyDaysRemaining(state, nowMs) >= 1`）。
- **休眠期内与到期后的完整生命周期（`MixReadChapterPlanner` + `MixReadScaffoldingPolicy`）**：
  - **休眠期内**（`nowMs < dueMillis`）：`WordMatchState.isDormantAt(nowMs) == true`，不占用正文稀疏替换配额，把宝贵的 3%–5% 替换预算让给更值得眼熟的新词；
  - **到期苏醒后**（`nowMs >= dueMillis` 且 `dueMillis ∈ [1, Long.MAX_VALUE)`）：`WordMatchState.isDormancyExpiredAt(nowMs) == true`，自动进入候选池并以 **Stage 2 裸读抽检**（纯外文词形，无中文小字、无下划线，但点击可查词/发声）轻柔复现：
    - 若读者顺畅读过未点击，或轻复习顺利答对，代表确实已内化，`MixReadReviewPolicy.grade()` 通过 `Fsrs5Scheduler.review` 将 `muted` 归位并继续按 FSRS-5 推远下一次间隔；
    - 若读者意外卡壳并点击查词（`justTapped == true`），则立即回落至 `Stage 0` 重新建立记忆锚点。

### 2. 词库管理页：「分级 / 词长 / 字母 / 已暂缓」批量治理基础词

面对小学/初中基础超短词（如 `boy`、`girl`、`cat`、`dog`、`sun`）以及用户希望集中审视的暂缓词，v3 在三端词库管理界面（Android `MixReadPackPreviewSheet` / Browser `options` / iOS `WordpackManagerView`）提供统一排序与筛选视图：

| 排序芯片 | 核心使用场景 | 解决的问题 |
| --- | --- | --- |
| **`默认`** | 保持词包原始策展顺序（保留 267 个历史 ID 稳定顺序） | 日常浏览词包构成 |
| **`按分级`** | 按 `LexicalTier(1..6)` 从低到高分组呈现 | 配合全局 `vocabFloor` 门槛一键跳过整阶（如整阶屏蔽 `G1`），对应可逆状态 `FLOOR_EXCLUDED` |
| **`按词长`** | 按目标外文词字符长度升序排列（3 字母短词最前） | **一秒定位 `boy` / `girl` / `cat` 等极短小学基础词**，集中批处理而非在小说里逐个打地鼠 |
| **`按字母 A–Z`** | 字典序快速定位指定词条 | 精确查找与核对特定单词状态 |
| **`已暂缓`** | 集中展示所有处于 `DORMANT`（及历史静音）状态的词条及剩余休眠天数 | 随时审阅暂缓列表，一键点击「恢复出现」立刻重新激活 |

### 3. 四态可见性模型与职责矩阵

| `WordVisibilityStatus` | 触发入口 | 正文是否替换 | 到期是否自动轻检 | 历史 FSRS 数据（`S / D / streak`） | 恢复方式 |
| --- | --- | --- | --- | --- | --- |
| **`ACTIVE`** | 默认初始 / 恢复出现 | 是（按 Stage 0–3 脚手架与冷却配额） | 正常参与 FSRS 调度 | 正常更新 | — |
| **`DORMANT`** | 正文/卡片点击「太简单 · 暂缓复现」 | 休眠期内否；到期后自动苏醒为 Stage 2 裸读抽检 | **是**（`30–365` 天后自动到期，定理 `dormant_word_wakes_on_expiry` 保证） | **完整保留并提升稳定性** | 到期自动轻检，或词库页点「恢复出现」 |
| **`FLOOR_EXCLUDED`** | 调高全局词库门槛（如跳过 `G1`） | 否 | 否（门槛外静默） | **严格冻结保留**（`floor_exclusion_reversible` 定理保证） | 调低门槛即刻无损恢复 `ACTIVE` |
| **`USER_SUPPRESSED`** | 词库管理页显式长期隐藏 / v2 遗留永久 `muted` 记录 | 否 | **永不自动苏醒**（`dormant_word_wakes_on_expiry` 定理保证） | **完整保留，永不删除** | 词库页「已暂缓/已隐藏」视图一键恢复 `ACTIVE` |

---

## 五、首答唯一调度、补练安全与零惩罚不变量

沿袭 [REVIEW-MECHANISM.md](REVIEW-MECHANISM.md) 的信号分离铁律，并在 v3 中经 `FsrsMemory.lean` 与 `ReviewSessionFsm.lean` 双重形式化锁定，同步落地于 Android 轻复习、刷词卡片、Browser Extension `FSRS-5 网页词卡复习`（`src/core/reviewDeck.ts`）与 iOS `StudyQuizView`：

1. **首答唯一调度**：每个复习词条在单轮轻回顾中的**第一次正式作答**（四选一 / 闪卡 / 没想起）是更新 FSRS-5 `stabilityDays`、`difficulty`、`reps`、`lapses`、`dueMillis` 的唯一信号源；`MixReadReviewPolicy.grade()` 统一委托 `Fsrs5Scheduler.review(...)` 计算下一次间隔并保持 `attemptId` 幂等。
2. **补练绝不洗白首错（`reinforcement_never_upgrades_mastery`）**：
   - 首答选错或点「没想起」后，卡片原地揭晓正确释义与加粗原句，并把该词以 `isReinforcement = true` 追加到本轮队尾做一次即时巩固；
   - 当用户随后答对这条补练题时，`Fsrs5Scheduler.review(current, rating, nowMillis, isReinforcement = true)` **必须逐字段恒等返回 `current`**——绝不把刚触发的 `AGAIN` 遗忘回退洗白成 `GOOD`，也绝不额外增加 `reps` 或拉长间隔；
   - 若补练仍错，只再次温和展示原句，**绝不二次入队**，从而满足 `reinforcement_queue_bounded`（单轮总题数严格 `≤ 2 * initialSize`）。
3. **跳过绝对零惩罚（`skip_zero_penalty`）**：随时点击「先回去读」、翻走 `2` 页、`12s` 忽略丝带或按返回键退出，对所有未作答词条的 `FsrsCardState` 与词状态映射执行**零写入**，只归档正向鼓励的阅读微收据。

---

## 六、无损兼容 v2 `muted` 字段的零 Schema 迁移设计

MixRead Android 已上线稳定的 Room v1 8 表数据库（`app/src/main/kotlin/io/mixread/app/data/db/MixReadEntities.kt`）。为了保障老用户原地覆盖升级 **零迁移崩溃、零历史进度丢失**，v3 在 `WordStateEntity` 上实现了**零 Schema 版本号变更（仍为 Room v1）的完全无损兼容**：

### 1. Room v1 `word_states` 既有列复用映射

`WordStateEntity` 已天然具备所需全部物理列：`muted: Boolean`、`familiar: Boolean`、`stage: Int`、`dueMillis: Long`、`intervalMillis: Long`、`streak: Int`、`lastReviewedMillis: Long`、`exposures: Int`、`correct: Int`、`masteredAtMillis: Long`。

| 业务状态 | `muted` | `dueMillis` | `intervalMillis` | `stage` / `familiar` | 运行时解释与行为 |
| --- | --- | --- | --- | --- | --- |
| **正常学习词（`ACTIVE`）** | `false` | 实际下次到期时间（或 `Long.MAX_VALUE` 未首答） | FSRS 间隔毫秒数 | `stage ∈ 0..3` | 正常按统一 FSRS-5 与脚手架阶段展示 |
| **v3 有限休眠（`DORMANT`）** | `true` | `nowMs + intervalMillis`（严格 `∈ [1, Long.MAX_VALUE)`） | `[30, 365] * DAY_MILLIS` | `stage = 3`, `familiar = true` | `isDormantAt(nowMs)` 为真时跳过替换；`isDormancyExpiredAt(nowMs)` 为真时自动苏醒为 **Stage 2 裸读** 抽检 |
| **v2 遗留永久静音（`USER_SUPPRESSED`）** | `true` | `Long.MAX_VALUE`（或 `<= 0L`） | `0L` | 保留原值 | `isExplicitlySuppressed() == true`，升级后识别为显式永久静音，永不自动苏醒；词库页「已暂缓」分组可见并支持一键「恢复出现」 |
| **用户点击「恢复出现」** | `false` | `nowMs` | **保留原值**（不清零历史稳定性） | **保留 `exposures`/`correct`/`streak`/`footprint`** | 立即重新进入 `ACTIVE` 候选池 |

### 2. 跨端与备份序列化互操作

- **Android `WordStateEntity` ↔ `FsrsCardState` 适配器**：
  - 读取时从 `intervalMillis / DAY_MILLIS` 推导当前 `stabilityDays` 估算基准，结合 `muted` 与 `dueMillis ∈ [1, Long.MAX_VALUE)` 精确还原 `WordVisibilityStatus`（`ACTIVE` / `DORMANT` / `USER_SUPPRESSED`）；
  - 写入 `deferAsTooEasy` 或 `MixReadReviewPolicy.grade()` 结果时同步回填 `dueMillis`、`intervalMillis`、`lastReviewedMillis = nowMs`、`familiar`、`muted` 与 `stage`；
- **Browser Extension（`chrome.storage.local` + `reviewDeck.ts`）与 iOS（`MixReadCore`）**：原生持久化完整 `FsrsCardState`（含显式 `status`、`stabilityDays`、`difficulty`、`reps`、`lapses`、`dueMillis`），并在导入 v2 备份快照（仅含 `muted: true`）时自动按上表规则无损映射，确保三端词库与学习资产长期可迁移、永不锁死。

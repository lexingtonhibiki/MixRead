# MixRead R16 整体解决方案设计书

> **文档状态**：Phase 1 只读调研与架构定稿（本轮**零修改生产代码**）
> **基线**：`r15-swarm`（`8570740` / `versionCode = 32650` / `0.6.0-r15` / `arm64-v8a` `21,731,589 B`）
> **实证来源**：RMX3700（`48320230`，Android 16，`arm64-v8a`）真机 R15 实屏截图 + 真实网文《面壁者，但元婴期》30 章缓存（`147,325` 字 / `121,118` 汉字）+ 仓库源码逐行核验 + R14/R15 架构护栏基线。

---

## 执行摘要（五大问题与根治路径总览）

| 编号 | 用户痛点 / 目标 | 第一性原理核心根因 | R16 最小根治方案 | 棘轮 / 契约影响 |
| --- | --- | --- | --- | --- |
| **①** | 红框截图引导页错位 + 遮挡 + `MixR / ead` 换行 | **`OnboardingScreen.kt:374-404` `FlowRow` 漏传 `itemVerticalAlignment = Alignment.Bottom`**（中文漂浮在芯片顶部）；`ReadBookMenuBar` 首屏提示压末行；`hintSpacingPx`/首行 `clipRect`/斜体右宽/下划线 `0.12em`；背景方块内宽仅 `28dp` | `FlowRow` 补 `itemVerticalAlignment = Alignment.Bottom`（3 行根治）；提示条移至安全区；统一基线/`linePadTopPx`；下划线改 `max(0.16em, descent*0.72)`；`StyleCard` 放宽至 `56dp` 单行 | `ReadBookViewModel` **0 行**，DAO **0 增** |
| **②** | 夜间模式下正文变了，但小字解释像没变色 | **非硬编码黑色**，而是 `ReaderCanvasSurface.kt:3024` 写死低透明度 `0.58f * hintOpacity`（纯黑底 `FADED` 仅 `#2D2D2D` / **CR `1.52`**，几乎隐形）；叠加冷启首切 `appliedDarkTheme` 竞态与 `remapThemeColors` 精确等值漏洞 | 深浅背景亮度感知分档直设 alpha（夜间 `FULL=0.76f / CR 5.54`、`FADED=0.55f / CR 3.29`、下划线 `0.42f`）；初始化 `appliedDarkTheme`；切日夜递增代际取消旧排版 | 零扩 `ThemeSettings` 69 键，零改 `MixReadSettings` |
| **③** | 「较密阶段仍不够密」+ `boy/girl` 等小学词纯噪音 | **双重根因**：① 四重门控天花板（引号 `-30.6%` / `cap=15` `-23.6%` / `unique` `-18.0%` / `spacing=6` `-11.3%`）；② **现行 `difficultyMax` 只有上限没有下限**，高阶用户仍被基础词刷屏并抢占宝贵密度名额 | 引号分级解锁 + 密度重标定为 **`0.68% / 2.06% / 4.41% / 9.49%`**；新增 **6 阶自然分级（`G1–G6`）+「我的词汇起点」下限静音基础词**（配「太简单」一键永久拉黑）；Track A 扩至 ~6,117 词（`~163–196 KB`）+ Track B 8 个按需包 | 267 旧 ID 不可变，`vocab_floor_tier` 独立存键 |
| **④** | 希望渐进暴露 + 默认 **30 分钟**轻复习 + 时间记录与鼓励 | 现行默认 `8 min`（`1..30` 上限锁死在 Backup v1/v2）、无会话作用域（复习抽全局词而非刚读的词）、`pendingWords > 100` 潜在超限、跳过递增惩罚冷却、无收据总结、无裸读衰减与深夜护眼静默 | 「阅读微收据 × 本 30 分钟遇见词 × 四阶段脚手架衰减 × 书签丝带轻邀请」闭环（支持 10–60 min / 零惩罚跳过 / 原句回放 / ≤3500K 静音延后 / 词汇足迹） | `MixReadBackupSnapshot` v1/v2 零破坏，`session_journal.json` 独立落盘 |
| **⑤** | 后续更新不丢书源/规则/书架/自定义词包且**极简无感** | 6 处仍硬编码上游 `HapeLee/legado-with-MD3`；`SemVer` `"r10"<"r9"` 误判；`DownloadManager` 零校验；`AppConst` 证书过期；`.gitignore` 缺密钥忽略。**日常升级绝不应让用户导出 ZIP 再卸载重装！** | **回归 Android 原生原地覆盖更新**（同 `applicationId` + 唯一永久 RSA-4096 Release Keystore + `versionCode` 递增 + 非破坏兼容 = 点一次「更新」自动 100% 保留全部数据）；切 `lexingtonhibiki/MixRead` + 后台 SHA-256 校验直装；本地 ZIP 仅退居「换机备份」 | `MixReadBackupSnapshot` v1/v2 零破坏，新增 `:verifyReleaseSigningFingerprint` 守门 |
| **⑥** | 设置与隐私过于臃肿（如「私密书籍」对主画像无意义） | `PrivateConfigScreen.kt` 10 项保险柜式锁/宽限秒数开关与 `ConfigNavScreen.kt` 13 项平铺设置是上游 Legado 历史包袱，不符合「老书虫 + 学生/上班族」核心心智 | **奥卡姆剃刀三原则减法**：默认全部书籍可见、撤出主设置曝光，13 项收敛为 **6 项核心设置** + **1 屏人话隐私声明**；底层保留 `legado.db` v131 `isPrivate` 列保零破坏兼容 | `legado.db` v131 零迁移，旧备份无损 |

---

## 一、缺陷①：排版错位、底部遮挡与 UI 换行微瑕

> **截图核验说明**：用户已补发引导页红框实屏截图（对应下方第 0 项，**100% 实锤代码根因**）；以下同时保留 R15 实屏截图（`r15_02_guxiang.png` / `r15_04_theme.png`）与正文渲染管线的全部根因。

### 1.1 精确代码根因清单

0. **引导页示例句中文与两行词芯片垂直错位（用户红框截图 100% 实锤）**
   - 位置：`app/src/main/java/io/legado/app/feature/onboarding/OnboardingScreen.kt:374-404`。
   - 现象：`"我冒了"`、`", 回到别了二十年的"`、`"去。"` 漂浮在两行词芯片（`严寒/bitter cold`、`故乡/hometown`）的顶部，而不是与英文词基线对齐。
   - 精确根因：代码写了 `FlowRow(verticalArrangement = Arrangement.spacedBy(6.dp, Alignment.Bottom))`，**误把 `verticalArrangement`（控制多行整体在容器内的垂直分布）当成了单行内元素对齐**，漏传 **`itemVerticalAlignment = Alignment.Bottom`**（Compose `FlowRow` 行内默认值为 `Alignment.Top`）。
   - 最小优雅修复（3 行根治，零副作用）：为 `FlowRow` 补上 `itemVerticalAlignment = Alignment.Bottom`，并给普通中文 `AppText` 补 `padding(bottom = 2.dp)` 对齐芯片内英文底边（长期也可切为 `InlineTextContent` + `PlaceholderVerticalAlign.TextBottom` 获得像素级字体基线对齐）。
1. **首次阅读提示胶囊压住末行正文（实屏确认）**
   - 位置：`ReadBookMenuBar.kt:145, 373`（`reader_first_read_mixread_tip`）。
   - 现象：`r15_02_guxiang.png` 底部提示条直接遮盖末行「出来了，接着便飞出了八岁的侄儿宏儿。」。
   - 修复：移至顶部状态栏下方轻量悬浮，或锚定在 `footer` 上方独立安全区，不侵入正文绘制矩形。
2. **窄列缩放时 `hintSpacingPx` 与 `fallbackBaseline` 口径分裂**
   - 位置：`ReaderChapterBlockMeasurer.kt:217-225, 378-387, 414`、`ReaderPaginator.kt:820`。
   - 根因：`chapterHintBand` / `chapterHintSpacing` 取**全章最大值**，而超宽 token 缩字号后按缩小字号重算 `hintSpacingPx`；同时 `ReaderPaginator.kt:820` 把全章最大 `chapterHintBand` 叠加到段落 `fallbackBaseline`，导致只要本章含 1 个混排词，全章普通行间距都被抬高或局部错位。
   - 修复：将 `hintSpacingPx` 与 `fallbackBaseline` 改为**单行 / 单 token 实测口径**，消除全章最大值污染。
3. **行内大图 / `<sup>` / `<sub>` 混合基线与 `clipRect` 裁切首行小字顶部**
   - 位置：`ReaderPaginator.kt:839`、`ReaderCanvasSurface.kt:2884`。
   - 根因：`lineBaselineOffset = lineAscent + (actualLineHeight - textLineHeight) / 2f` 下移基线时 `bounds.top` 仍留在 `y`；同时 `native.clipRect(contentClip)` 在首行叠加 `hintScale = 0.60f` + `hintSpacingEm = 0.25f` 且 `linePadTopPx == 0` 时会直接裁掉上标小字顶部。
   - 修复：将超出 `contentTopPx` 的首行上标高度纳入 `linePadTopPx` 安全余量，并同步校正混合基线行的 `bounds`。
4. **斜体测量漏算右倾溢出 & 下划线横穿字母下伸部**
   - 位置：`AndroidReaderTextShaper.kt:85`、`ReaderCanvasSurface.kt:3005, 3013, 3044`。
   - 根因：测宽未计入 `textSkewX = -0.25f` 的右侧溢出，英文主体与小字分别按不同宽基准居中导致微偏；下划线固定画在 `baselinePx + 0.12f * textSize`，直接横穿 `g / j / p / q / y` 下伸部（约 `0.21–0.24em`）。
   - 修复：斜体右宽补 `abs(textSkewX) * textSize * 0.25f`；下划线移至 `baselinePx + max(0.16f * textSize, descent * 0.72f)`。
5. **两端对齐 `Coalesced` 字距接缝微跳**
   - 位置：`ReaderPage.kt:555-558`、`ReaderCanvasSurface.kt:2277`。
   - 根因：中文正文使用 `letterSpacing = gap / textSize` 与 `x - gap * 0.5f`，当 `abs(gap) > 0.08f` 时紧邻 `Single` 英文 token 前后产生 1–2px 视觉接缝偏移。
   - 修复：在 `Single` 英文 token 两侧对齐边界做对称补偿或将两端对齐间隙平滑收窄。
6. **背景预设方块 `"MixR / ead"` 换行微瑕（实屏确认）**
   - 位置：`GlobalThemePage.kt:521, 541, 545`（`StyleCard`）。
   - 根因：固定 `width(44.dp)`（L521）减左右 `padding(horizontal = 8.dp)`（L545）仅剩 **`28.dp`** 内宽，`maxLines = 2`（L541）将 7 字符 `"MixRead"` 强行折行。
   - 修复：`width(56.dp)` + `padding(horizontal = 4.dp)`（内宽 `48.dp`）+ `maxLines = 1, softWrap = false, textAlign = TextAlign.Center, overflow = TextOverflow.Ellipsis`。

---

## 二、缺陷②：夜间模式下「正文变了，但小字解释没变色」

> **核验诚实说明**：源码中**不存在**给 `hintPaint` 硬编码黑色/深灰的 Bug；`ReaderCanvasSurface.kt:3019-3024` 每次 `hintPaint.set(bodyPaint)` 均已继承 `bodyPaint.color`。用户体感「小字没变色」来自以下三重叠加效应：

### 2.1 WCAG 2.1 实测根因：单一低透明度导致夜间 `FADED` 几乎隐形

- 位置：`ReaderCanvasSurface.kt:3011, 3024`（写死小字 `0.58f * hintOpacity`、下划线 `0.30f`）；`ReaderPage.kt:230-270`（`ReaderElement.Text` 无独立 `hintColorArgb`）。
- 对照 `readConfig.json` 默认主题实测对比度（CR）：

| 主题与状态 | 前景色 | 背景色 | 正文 CR | 现行小字实际色 / Alpha | 现行 CR | **R16 拟定 Alpha → 色 / CR** |
| --- | --- | --- | ---: | --- | ---: | --- |
| `MixRead` 浅色 `FULL` | `#30352F` | `#F7F5F0` | 11.50 | `#848680` (`0.58f`) | 3.38 | `0.62f`（舒适微退，不抢主干） |
| `MixRead` 浅色 `FADED` | `#30352F` | `#F7F5F0` | 11.50 | `#C3C3BE` (`0.261f`) | 1.62 | `0.42f`（柔和淡出但仍可辨） |
| **`MixRead` 夜间 `FULL`** | `#ADADAD` | `#000000` | 9.36 | `#646464` (`0.58f`) | **3.55** *(低于 AA 4.5)* | **`0.76f` → `#838383` / CR `5.54` ≥ AA** |
| **`MixRead` 夜间 `FADED`** | `#ADADAD` | `#000000` | 9.36 | `#2D2D2D` (`0.261f`) | **1.52** *(几乎隐形！)* | **`0.55f` → `#5F5F5F` / CR `3.29`** |
| `预设 2` 夜间 `FADED` | — | 深底 | — | — | **1.92** | 直接采用分档 Alpha |
| `预设 1` 夜间 `FADED` | — | 深底 | — | — | **2.12** | 直接采用分档 Alpha |

> **关键约束**：夜间 `FADED` 必须**直接赋值 `0.55f`**，**严禁**再与 `0.76f` 相乘（`0.76 × 0.55 = 0.418`，纯黑底 CR 会跌回 `2.30`）。夜间下划线 alpha 同步由 `0.30f` 提至 `0.42f`。

### 2.2 日夜切换竞态与色源分裂修复

1. **冷启首次切日夜竞态**：`ReadStyleDelegate.kt:329` + `ReadBookController.kt:2009-2017`。`toggleDayNight()` 先同步改写了 `ReadSessionState.isDarkThemeOverride` 且未发 `ReloadContent`/`RelayoutContent`；当 `appliedDarkTheme == null` 时，`onAppThemeChanged()` 读到新模式导致 `oldTextColor == newTextColor`，直接跳过 `remapThemeColors`。
   - **修复**：首次页发布时即初始化 `appliedDarkTheme`，并在 `toggleDayNight()` 显式携带 `sourceIsDark`。
2. **`remapThemeColors` 精确等值漏洞与在途分页未取消**：`ReaderPageColorTransform.kt:25-39` 仅当 `colorArgb == oldBodyArgb` 才替换（叠加 HTML/高亮色哪怕差 1 位就漏转），且 `ReadBookController.kt:2039` 未取消在途旧色 `paginationSession`。
   - **修复**：切日夜递增/取消旧 `paginationGeneration`，`ScrollPageGraphicsLayerCache.Key`（`ScrollPageDrawCache.kt:120-133`）纳入背景亮度与 hint alpha 档位确保必失效；长期演进可在 `ReaderElement.Text` 增加可选 `hintColorArgb`。
3. **预览卡与画布色源对齐**：`MixReadScreen.kt:679-680` 当前使用 `LegadoTheme.colorScheme.onSurfaceVariant`，应与画布亮度感知策略保持同口径。

---

## 三、根因③：「较密阶段仍不够密」与模块化词包矩阵

### 3.1 真实网文 30 章量化漏斗（RMX3700《面壁者，但元婴期》）

样本：**30 章 / `147,325` 字 / `121,118` 汉字 / 估算 `~71,246` 词**（引号占比 **`31.4%`**，`21/30` 章含未闭合非 ASCII 引号；单章剖析取用户当前第 575 章 `00607`，`4,166` 汉字）。脚本留存于 scratch（可复现）。

**R15 `d=4`（最密档，`all-5` 3,019 词，L4）逐层流失漏斗：**

```text
原始词库命中:         10,567  (87.2 / 千汉字)
  ├─ 引号屏蔽 killed_quote:     -3,231  (-30.6%!)
  └─ 语境守卫 killed_ctx_guard:   -322  (-3.0%)
= 合格候选 eligible:   7,014  (57.9 / 千汉字)
  ├─ 单元上限 killed_cap(15):   -1,654  (-23.6%!)
  ├─ 单元禁复 killed_unique:    -1,261  (-18.0%!)
  ├─ 字间距 killed_spacing(6):    -792  (-11.3%!)
  └─ 重叠/冷却:                   -123  (-1.8%)
= 最终入选:            3,184  (26.29 / 千汉字 | 5.46% 字 | 4.47% 词)
```

- **当前第 575 章 `00607` 实测**：R15 `d=1 L1 core` 仅 **24 词（0.98%）**；`d=4 L4 core` 仅 **81 词（3.31%）**；`d=4 L4 all-5` 仅 **89 词（3.63%）**。
- **反直觉实证（单纯堆词库无法突破密度瓶颈）**：在 R15 `d=4 L4` 下，`core-novel`（2,323 词）→ `all-5`（3,019 词，词量 **+30%**），原始命中飙升 **`+33.0%`（7,946 → 10,567）**，**但最终入选仅增 `+4.5%`（3,047 → 3,184）**！新增 2,621 次命中几乎全被四重天花板吃掉。
- **现行词库真实原始字符覆盖率**（贪心最长匹配，未计门控）：
  - 《面壁者，但元婴期》30 章：`core-novel` L1 **`10.50%`** → L1–4 **`13.10%`** → 全 5 包 **`17.47%`**（启用 `novel-genre` 单项 `+2,567` 次 / `+32.9%`）。
  - 《故乡》：全 5 包 **`12.13%`**；《红楼梦》10 回：**`5.90%`**；《西游记》10 回：**`4.39%`**；《三国演义》10 回：**`3.21%`**。
- **额外发现**：简体网文中混有繁体 `後` `340` 次（如 `随後:56`）、`隨` `2` 次（需确认 `MixReadTradSimp` 均覆盖，并考虑异体 `矽基`）。

### 3.2 第一性原理引擎重标定（对话引号分级解锁 + 密度校准）

- **引号策略**：`d=1` 全屏蔽（初学者零惊扰角色台词）；`d=2 / d=3 / d=4` 切至 **`title-and-short`**——恒定保护 `《》`/`〈〉` 书名号与 `≤6` 字短引号（防人名/外号/口癖误伤），**解锁长对话正文**（显著拉平高对话章方差）。
- **四档重标定实测**（不增删 `MixReadSettings` 字段，文案同步由 `极轻/轻度/适中/较密` 校准为 **`极轻 / 适中 / 较密 / 密集`**）：

| 档位 | R16 参数 `(cap/650字, minSpacing, cooldown, quote, allowRepeat)` | 30 章 `all-5` 实测（词% / 字% / 千字词，单章区间） | `00607` 第 575 章实测 | 较 R15 |
| --- | --- | --- | --- | --- |
| **`d=1` 极轻** | `(2, 18, 900, all, no)` | **`0.68%`** / `0.87%` / `4.02` (`0.60%–0.96%`) | 16 词 (`0.65%`) | 更温和入门 |
| **`d=2` 适中** | `(6, 12, 450, title+short≤6, no)` | **`2.06%`** / `2.66%` / `12.15` (`1.95%–2.73%`) | 50 词 (`2.04%`) | 拉平对话章下限 |
| **`d=3` 较密** | `(13, 8, 240, title+short≤6, no)` | **`4.41%`** / `5.44%` / `25.95` (`4.18%–5.03%`) | 106 词 (`4.33%`) | **逼近原 `d=4` 体感** |
| **`d=4` 密集** | `(30, 4, 60, title+short≤6, allow-repeat)` | **`9.49%`** / `11.45%` / `55.85` (`8.68%–10.15%`) | **231 词 (`9.43%`)** | **2.60×**（`core` 亦达 `8.55%`） |

> 补充：① `d=4` 允许单元内重复时仍保留 `cooldown=60` 防相邻句机械刷屏，且熟词不霸占名额；② 可另增独立开关「允许替换对话引号」（置独立 `mixread_settings` 键或 `mixread_extras.json`，不破 Backup v1/v2）；③ 建议默认 `difficultyMax` 由 `1` 调优为 `2`（仍保持与 `densityLevel` 完全独立可调）。

### 3.3 模块化词包矩阵（双轨：内置 ~6,117 词 + 按需 ~15,800 词）

**三大真实高频盲区**：
1. **通用高频 27 词（+2,530 命中 / +4.18% 覆盖）**：`文明:500 人类:328 自己:198 思想:168 可以:148 知道:121 甚至:83 世界:72 整个:70 无法:56 进行:54 时候:53 指挥:52 一样:50 直接:49 重新:48 干扰:47 登陆:47 全部:46 信息:45 任何:43 一切:43 战场:43 模型:43 应该:41 理论:41 工作:41` + `V一V/VV` 缩写（如 `点点头:30`）。
2. **硬科幻/军事 17 词（+1,304 命中 / +2.37% 覆盖）**：`物质:123 光速:122 纤维:114 联邦:104 碳基:97 电磁:74 军队:72 神明:70 银河系:69 太阳系:69 集群:61 反物质:47 物理:46 纪元:44 超光速:33 破壁:123 小宇宙:36`。*(仅补齐以上 44 词，原始覆盖即可由 **`17.47% → ~24.0%`**。)*
3. **古白话盲区（红楼/三国/西游）**：`菩萨:106 夫人:89 今日:88 二人:83 天下:79 龙王:78 祖师:69 天王:66 大王:57 先生:54 心中:53 门外:48 众人:47 次日:47 一时:46 兄弟:46 商议:44 大喜:43 老爷:42 丫头:41 闻言:40`。

> **架构容量核实**：`MixReadLexicon.kt:476-477` 实测上限为 `MAX_COMPRESSED_BYTES = 1_048_576`（1 MiB）、`MAX_RAW_BYTES = 2_097_152`（2 MiB）。按 `gzip -9` 实测 `33.39 B/词`（`raw 170.1 B/词`），6,000 词单 JSON 虽约 `1.02 MB` 仍在 2 MiB 解压上限内，**但为控制冷启内存与单包校验耗时，强制规定每片 `<= 2,500` 词（单文件 raw ≤ 430 KB）**；若后续超 10,000 词再切紧凑 `.tsv.gz`（`28.02 B/词`，解压内存降 **2.82×**）。

| 轨道 | Pack ID | 规模（去重增量） | 预计 `gz9`（JSON v2 / TSV） | 定位与交付方式 |
| --- | --- | ---: | ---: | --- |
| **A 内置（冻结）** | `legacy` (`CuratedWords` + 3 JSON) | **267** | `5.8 KB` *(+153 MP3 498 KB)* | **全部 267 旧 ID 绝对不可变**，保复习与音频 1:1 契约 |
| **A 内置（默认开）** | `novel-core-ext`（2 片，每片 ≤2,500） | **2,154 → 4,300** | `~138 KB` / `~114 KB` | 补高频 2/3 字通用词、`V一V` 动作与 ~600 古白话桥接词 |
| **A 内置（默认开/可选）** | `office-tech` *(源 TSV 已就绪)* | **117 → 450** | `~15 KB` / `~12 KB` | 收编 `tools/wordpack-sources/office_01_tech_workplace.tsv` 并扩研发/职场词 |
| **A 内置（可选）** | `novel-genre` | **608 → 1,100** | `~37 KB` / `~31 KB` | 扩硬科幻/宇宙学/军事 + 仙侠/悬疑高频词 |
| **Track A 小计** | **随 APK 安装（`ct=0` STORED）** | **~6,117** | **`~196 KB` / `~163 KB`** | **严格 ≤ 200 KB 词包预算** |
| **B 按需下载/导入** | `cet4-core` | ~2,600 | `~85 KB` / `~70 KB` | 独立替代僵硬的旧 38 词 `exam-practice`（不改旧 ID），全 `word-boundary` |
| **B 按需下载/导入** | `cet6-plus` | ~2,000 | `~66 KB` / `~54 KB` | 相对 CET-4 增量去重 |
| **B 按需下载/导入** | `kaoyan-academic` | ~2,500 | `~82 KB` / `~68 KB` | 相对 CET-6 增量去重 |
| **B 按需下载/导入** | `ielts-toefl` | ~3,500 | `~115 KB` / `~95 KB` | 相对考研增量去重 |
| **B 按需下载/导入** | `urban-workplace` | ~1,200 | `~40 KB` / `~33 KB` | 商战 / 金融 / 法律 / 职场 |
| **B 按需下载/导入** | `xianxia-wuxia-pro` | ~1,500 | `~50 KB` / `~41 KB` | 深度修真 / 庙堂 / 武学 |
| **B 按需下载/导入** | `scifi-mystery-pro` | ~1,500 | `~50 KB` / `~41 KB` | 天体物理 / 赛博 / 刑侦 |
| **B 按需下载/导入** | `classical-bridge` | ~1,000 | `~33 KB` / `~27 KB` | 明清白话 / 古典叙事 |
| **Track B 小计** | GitHub Releases `packs-index.json` | **~15,800** | **`~521 KB` / `~429 KB`（0 APK 增量）** | SHA-256 校验 + `MixReadCustomPackStore` 原子落盘（装完 100% 离线，与扩展共用 JSON v2） |
| **全矩阵总计** | **12 包** | **~21,900** | APK 仅 **`~163–196 KB`** | 全零版权风险，原创义项 + CMU Pronouncing Dict（BSD-2）校验全非空 IPA |

- **零新增 MP3**：153 条内置 `en-us/*.mp3` 保持冻结；其余 ~21,700 词走设备离线 TTS（`en-US`/`en-GB` 双口音路由，`en-GB` 绝不误播美式 MP3）；schema v2 可选新增 `ipaUk`（向后兼容）供英式学习者显示 RP 音标。
- **容上限微调**：引入 Track B 后，将 `MixReadCustomPackStore` 的「最多 20 包」放宽至 `30` 包即可。

### 3.4 第一性原理词汇分级制度：引入 `$i+1$` 水平起点下限，消灭 `boy/girl` 纯噪音

**现行缺陷根因**：当前引擎只有**上限** `level <= difficultyMax`、**没有下限**。对于高中已稳、四六级备考的学生或上班族来说，即使调到 `L4`，`boy`/`girl`/`now`/`water`/`day` 等早已刻进肌肉记忆的词依然会反复弹出——它们既是**纯视觉噪音**，又**白白挤占宝贵的密度名额**。

**第一性原理解法（Krashen `$i+1$` 输入假说）**：阅读中应该出现的词，永远落在 **`[你的水平下限, 你的挑战上限]`** 这条黄金学习带里。既不要让你满屏查字典崩溃，也绝不拿小学词汇浪费你的注意力。

1. **内部 6 阶自然学习阶梯（纯元数据，零改旧 ID）**：
   - `G1 启蒙/小学`（~600 词：`boy` / `girl` / `water` / `day` / `good` 等）
   - `G2 初中`（~1,200 词）
   - `G3 高中`（~1,800 词）
   - `G4 四级 CET-4`（~2,200 词）
   - `G5 六级 / 考研`（~2,500 词）
   - `G6 雅思 / 托福 / 专业术语`（~3,500+ 词）
2. **极简前台 UI（主界面只需点一次「我的词汇起点」）**：
   - 绝不把 6 阶滑块和十几个子包堆在主界面劝退用户。主界面仅提供 **4 选 1 单选芯片**：
     - `从基础开始`（显示 `G1–G6`）
     - `高中已稳`（**自动静音 `G1–G2`**，从 `G3` 开始替换）
     - `四级已稳`（**自动静音 `G1–G3`**，从 `G4` 开始替换）
     - `六级已稳`（**自动静音 `G1–G4`**，从 `G5` 开始替换）
   - 只有在展开「**高级筛选**」时，才提供精确双端区间 `[下限 Gx .. 上限 Gy]` 与细粒度词包/子领域开关（都市职场、玄幻修仙、硬科幻、古白话等）。
3. **个体微调闭环（解决“每个人掌握的词不完全按考纲走”）**：
   - 词卡底部保留极轻一键按钮：**「太简单 · 不再出现」**（立即加入静默集，不占用密度配额，也不计入考试题库）；
   - 隐式自适应建议：连续 3 个 30 分钟会话内若「主动点查率 `< 5%` 且回顾认识率 `>= 85%`」，仅在阅读微收据底部轻提示一句 *「最近这一阶你读得很顺，要把起点往上调一档吗？」*（绝不私自修改用户设置）。
4. **零破坏契约落点**：
   - **全部 267 条旧词条 ID 绝对不可变**，仅在词包元数据补齐可选 `tier: 1..6`；
   - **`vocab_floor_tier`**（默认 `1` 兼容老用户，新用户引导页一键自选起点）独立存入 `mixread_settings`（同 Wave 2 `english_accent` 模式），**零改 `MixReadSettings` 字段**，100% 守住 `MixReadBackupSnapshot` v1/v2 严格 round-trip。
   - **配合密度重标定**：静音 `G1–G2` 后腾出的名额会**自动被 `G3–G5` 高价值新词填满**，同时解决“不够密”和“全是小学词没意思”两个痛点！

---

## 四、核心体验④：渐进式阅读暴露 × 默认 30 分钟轻复习卡片 × 时间记录与有温度鼓励体系

> **设计哲学**：把复习从「打断阅读的小测验」重构为「**一本书读了半小时，合上书签时顺手整理刚遇见的 3–5 个词**」。严守四条心理学准则：**心流优先（绝不在句中弹窗）**、**真实间隔效应（只考刚遇过的真语境）**、**自决理论 SDT（完全自主、零惩罚跳过）**、**反打卡反焦虑（没有连胜断签红点、肯定每一次有效阅读）**。

### 4.1 现状盘点（精确位置）与 6 个关键痛点

1. **周期过短且上限被备份锁死**：`MixReadSettings.kt:61, 86` 与 `MixReadBackupSnapshot.kt:36, 68` 双重硬编码 `reviewMinutes = 8`、`in 1..30`（无法设 45/60 分钟）。
2. **复习词与本段阅读脱节**：`MixReadViewModel.kt:692-709`（`startReviewNow`）拉取全局 `wordStates`，而非「刚才 30 分钟实际遇见/查过的词」；且 `OpenWord`（主动点查）不写入 `pendingWords`。
3. **潜在备份超限隐患**：`MixReadViewModel.kt:559, 593` 对 `pendingWords` 无上限裁剪，但 `MixReadBackupSnapshot.kt:47` 严格校验 **`pendingWords.size <= 100`**——高密度连续阅读 30 分钟（`d=4` 约 230 词/章）必超限导致 `encode()` 抛错！
4. **顶部打断 + 惩罚性冷却**：`MixReadScreen.kt:166-190` 邀请条悬浮于 `TopCenter` 且固定 12s；`deferReviewInvitation`（`MixReadViewModel.kt:682`）仍递增 `skipCount` 并把冷却拉长到 10/20/30/40 min。
5. **结束无收据、无温度**：`MixReadViewModel.kt:859` 清空队列后卡片直接消失，既不总结本次阅读时长，也不肯定自然暴露与跳过阅读的成就。
6. **无脚手架衰减、无深夜护眼协同**：`ReaderMixReadTransformer.kt:10` 已有 `hintOpacity` 字段，但尚未按单字熟悉度驱动「初见 → 淡化 → 裸读 → 让位」；也未读取 `EyeCareColorTemp` 实效色温，在深夜深暖态（≤3500K）自动保持安静。

### 4.2 完整核心体验设计

#### A. 默认 30 分钟周期（10–60 分钟可调 / 可跳过 / 可关闭）
- **计时口径**：复用 `MixReadPageTracker` 的真实有效前台阅读时长（忽略 `<4s` 快速翻页与后台挂起，按视口重叠度与字符阅读代价分配，上限 `effectiveSeconds <= 3600.0` 正好容纳 60 分钟）。
- **触发时机**：仅当 `effectiveSessionSeconds >= reviewMinutes * 60` **且** 处于 **章末过渡 / 自然翻页边界**（且 `uiQuiet == true`、未开词卡/设置/菜单）时才轻柔浮现。
- **书签丝带式邀请条**（替换原 `TopCenter` 胶囊，下沉至阅读器底部安全区上方单行轻量丝带，高度 `40dp`、`focusable = false`、`dismissOnBackPress = false`）：
  - 文案示例：*「已安静读完 30 分钟 · 遇见 48 词，顺手回顾 4 个？」*
  - 操作：**`回看 1 分钟`**（主动作） / **`继续读`**（零惩罚：重置下一周期计时或软延后，**不增加 `skipCount`、不清空本段统计、不扣任何分**）；翻 2 页或静置 12s 自动淡出并静默归档为「可随时在学习页回看的本段微收据」。
- **深夜护眼静默协同**：读取当前生效护眼色温（`EyeProtectionPreviewState` / `ThemeSettings`）。若处于深暖模式（**`kelvin <= 3500K`**）且非用户手动打开，阅读器内**自动静音且不浮现邀请条**，仅在用户退出阅读器返回书架时，于底部轻呈一张温和的 **「今夜阅读小结」微卡**（可一键晚安收起，零强打扰）。

#### B. 会话作用域「本 30 分钟遇见词」轻复习（60 秒完成）
- **数据源（双通道精准捕获）**：建立有界环形会话缓冲 `sessionEncounters`（最多保留 64 个不重复词，按**主动查词 `OpenWord` > 刚进入 `due` > 本段高频复现 > 新词**优先排序），每条记录 `{ wordId, bookKey, bookTitle, chapterTitle, snippet, seenAtMillis, tapped, encounterCount }`。
- **精选 3–5 词**（`targetSize = 3..5`，默认 4；若本段新词少于 3 个但有查词，1 词也允许开启超轻回看，不再硬卡 `eligible.size < 3`）。
- **三种超轻交互形态**（60 秒内完成，顶部细进度条 + 右上角随时 **`回原行`** 退回原位置）：
  1. **原句语境回放卡（核心差异化）**：直接引用刚才小说里出现的那半句原话（目标词高亮），让大脑在**真实记忆锚点**里瞬时提取词义，避免孤立词表背诵。
  2. **一秒闪卡**（「认识」/「还模糊」两键，默认推荐，零选择疲劳）↔ **轻四选一**（沿用 `MixReadReviewPolicy` O(1) 同词性干扰项，修复错题不再强制阻塞 `correction` 循环，改为展示原句 + 发音 + 「记住啦」继续）。
  3. **听音辨词**（可选芯片，严格遵循当前 `en-US` / `en-GB` 英语口音与 `ja-JP` 等非英语路由；`reviewVoice` 关闭或深夜 ≤3500K 时默认静音需点播）。

#### C. 时间记录与有温度的「阅读微收据（Reading Receipt）」鼓励体系
- 无论是**完成 3–5 词轻复习**，还是**点「继续读」跳过测验**，均生成一张极克制、纸质感、无红点无榜单的 **「阅读微收据」**（完成复习即时呈现，跳过则静默落入学习页时间轴）：
  ```text
  ┌────────────────────────────────────────────┐
  │  阅读微收据 · 第 575 章                     │
  │  刚才安静读了 31 分钟（约 4,166 字）         │
  │  自然遇见 48 词次 · 新眼熟 6 · 巩固 3        │
  │  「顺手又记住 3 个老朋友，这一章没白读。」    │
  │  [回到正文]                   [收进学习记录] │
  └────────────────────────────────────────────┘
  ```
- **反焦虑文案池原则**：严格禁用「断签」「落后」「未达标」「再接再厉惩罚」等焦虑词；跳过复习时文案改为 *「这 30 分钟你已经自然遇见了 48 次外文词，读得开心最重要。」*；支持导出/回看按日聚合的阅读时间轴（打通 `ReadRecordOverviewScreen` / `LearningStatsHubScreen`）。

#### D. 四阶段渐进脚手架衰减 + 词汇足迹

利用 `ReaderMixReadTransformer.kt:10` **已有的 `hintOpacity` / `hint` 字段**，零重构渲染管线即可落地四阶段衰减：

| 阶段 | 进入条件（参考阈值） | 正文视觉形态 | 配额与复现策略 | 对应心理阶段 |
| --- | --- | --- | --- | --- |
| **Stage 0 · 初见** | `exposures == 0` 或刚查词/答错 | 英文 + 清晰小字（浅色 `0.62f` / 夜间 `0.76f`）+ 微下划线 | 正常配额 | 建立字形-语境初联结 |
| **Stage 1 · 眼熟** | `exposures >= 2` 或 `streak == 1` | 英文 + 柔和淡化小字（浅色 `0.42f` / 夜间 `0.55f`）+ 极淡下划线 | 正常配额（略降优先级） | 余光兜底，视线优先看英文 |
| **Stage 2 · 裸读** | `streak >= 2` 或标为「眼熟」但尚未退役 | **纯英文融入正文（`hint = null`，无下划线，点击仍可查义发音）** | 降低出现频率（`cooldown × 2`） | 脱离脚手架，真正母语化直读 |
| **Stage 3 · 隐退让位** | `streak >= 4` 且跨越 ≥7 天 | 不再主动替换，**把宝贵配额让给新词**（偶尔超低频回访抽查） | 仅在回访抽查窗口入选 | 词库滚动向前，自然扩词 |

- **温柔自适应密度建议**：仅在最近连续 3 个 30 分钟会话内，「主动点查率 < 5% 且自评认识 ≥ 85%」时，在微收据底部给出一行可忽略建议：*「这一档已经读得很顺了，要试试稍微密一点吗？」*（绝不自动替用户改档）。
- **词汇足迹（First-Encounter Footprint）**：在词卡与学习页词本里记录每个词**首次相遇的书名、章节名与当时那半句原话**（如 *「初见于《面壁者，但元婴期》· 第 575 章」*），赋予枯燥词汇以个人阅读记忆。

### 4.3 状态机、数据模型与零破坏存储策略

```mermaid
stateDiagram-v2
    [*] --> Reading: 有效前台阅读 (MixReadPageTracker)
    Reading --> Reading: 记录曝光词 & OpenWord 查词 -> sessionEncounters (有界≤64)
    Reading --> QuietSummaryPending: 达标(默认30min) 且 护眼色温≤3500K
    QuietSummaryPending --> NightReceipt: 退回书架
    Reading --> Invited: 达标(默认30min) 且 章末/翻页边界 且 uiQuiet
    Invited --> Reviewing: 点击「回看 1 分钟」
    Invited --> Reading: 点击「继续读」/ 翻2页 / 12s淡出 (零惩罚, 归档微收据)
    Reviewing --> Reading: 随时点击「回原行」
    Reviewing --> Receipt: 完成 3–5 词回看 (原句卡 / 闪卡 / 四选一 / 听音)
    Receipt --> Reading: 回到正文 (重置下一 30min 周期)
    NightReceipt --> [*]
```

- **新增轻量纯 Kotlin 模型（均独立成文件，零塞入 `ReadBookViewModel.kt`）**：
  - `MixReadSessionEncounter`：`wordId`, `bookKey`, `chapterTitle`, `snippet`, `seenAtMillis`, `tapped`, `encounterCount`（`max = 64`，彻底消除 `pendingWords > 100` 风险）。
  - `MixReadReadingReceipt`：`receiptId`, `endedAtMillis`, `bookTitle`, `chapterTitle`, `effectiveSeconds`, `hanziCount`, `encounterCount`, `newFamiliarCount`, `reviewedCount`, `skippedQuiz: Boolean`, `nightQuiet: Boolean`（保留最近 60 条）。
  - `MixReadWordFootprint`：`firstBookTitle`, `firstChapterTitle`, `firstSnippet`（仅在首次相遇写入一次，极省空间）。
- **持久化与备份兼容策略（双方案，推荐分步执行）**：
  - **推荐（零破坏过渡 → 完整 v3）**：
    - **Step 1（R16 首波，零碰 `MixReadBackupSnapshot` v1/v2）**：将 `sessionEncounters` / `recentReceipts` / `wordFootprints` / `reviewCycleMinutesExt (10..60)` / `quotePolicyMode` 存为独立 JSON 文件 `<filesDir>/mixread/session_journal.json` 及独立 `mixread_settings` 键（同 Wave 2 `english_accent` 模式），并由方案⑤的 **`mixread_extras.json`** 纳入本机备份；`MixReadSettings.reviewMinutes` 向后镜像 `coerceIn(1, 30)` 保持 v1/v2 备份 100% 严格 round-trip 通过；同时在 `MixReadViewModel.kt:593` 给 `pendingWords` 补齐 `.takeLast(100)` 硬裁剪修掉既有潜伏 Bug！
    - **Step 2（可选演进）**：若未来需要将所有字段并入单一 `mixread.json`，升 `MixReadBackupSnapshot.VERSION = 3` 并保留 `SnapshotV1` + `SnapshotV2` 严格全等校验升级路径。
- **棘轮合规落点**：新逻辑下沉至 `MixReadSessionTracker.kt`、`MixReadReceiptStore.kt`、`MixReadScaffoldingPolicy.kt`、`MixReadReceiptSheet.kt`（均位于 `feature/mixread/` 与 `data/mixread/`），**`ReadBookViewModel.kt` 0 行改动（维持 `2,747 / 2,748`）**，`ReadBookController.kt` DAO 维持 `3`，`MainNavGraph.kt` DAO 维持 `2`。

---

## 五、架构方案⑤：极简无感原地覆盖更新 + 长期签名治理（砍掉用户侧 ZIP 导出流程）

> **第一性原理纠偏**：用户**绝不关心什么 ZIP 备份、导出来导进去、卸载重装**。用户唯一想要的是：**点一下「更新」→ 装完打开 → 书源、替换规则、书架进度、自定义词包和所有设置 100% 原样都在**。
>
> 在 Android 体系下，达成这件事的最优雅方案不是做一套复杂的“升级前导出 ZIP 弹窗”，而是严格守住 4 条原生铁律：**`同一 applicationId` + `同一永久 Release Keystore` + `单调递增 versionCode` + `非破坏 Room/文件兼容` = 系统原地覆盖安装自动无损保留 100% 用户数据**。

### 5.1 现状 5 大真实阻碍（精确位置）

1. **6 处硬编码上游仓库 `HapeLee/legado-with-MD3`**：`AppUpdateGitHub.kt:25-28`、`AboutScreen.kt:151,157,178`、`MiuixAboutScreen.kt:398`、`res/values/non_translat.xml:8`。
2. **证书指纹过期 + 废弃 API**：`AppConst.kt:31-34` 仍为上游证书导致恒为 `AppVariant.UNKNOWN`；`L82-86` 使用 API 28+ 废弃的 `GET_SIGNATURES`（应迁 `GET_SIGNING_CERTIFICATES` + `signingCertificateHistory`）。
3. **版本判定反向误判 Bug**：`AppUpdateGitHub.kt:197-205,247-262` 只用 `tag_name` 跑 `SemVer.parse`（不比 `versionCode`），非纯数字预发布段字典序出现 **`"r10" < "r9"`**，无 `X.Y.Z` 标签直接抛错；`MainActivity.kt:995` 按 `VERSION_NAME` 查 `tags/$tag` 亦易 404。
4. **下载安装链零校验**：`DownloadService.kt:100-108` 走系统 `DownloadManager` 写入公共 `Downloads/`，**无 SHA-256、无防降级、无签名预检**，且动态注册 `RECEIVER_EXPORTED`（L52）；`ContextExtensions.kt:415` `openFileUri()` 未先校验 `canRequestPackageInstalls()`（Android 8+ 静默失败）；`AppReleaseInfo.kt:90` 硬要求 `vnd.android.package-archive`（漏选 `octet-stream` 上传包）。
5. **签名漂移与密钥风险**：`app/build.gradle.kts:40-53,59` 无预期指纹门禁（R14 `3a74a0a3...03a7` vs R15 临时 `d6c59280...3ae92`），`versionCode` 存 `COMMIT_NUMBER` 与硬编码 `32650` 双源倒退风险；`.gitignore` 未显式忽略 `*.jks`/`*.keystore`/`*.p12`/`signing.properties`。

### 5.2 极简 3 步无感原地更新设计

1. **检查新版（零打扰，全部 6 处切至 `lexingtonhibiki/MixRead`）**：
   - 清单 `mixread-update.json` / `{official,beta}.json`：`schemaVersion`, `channel`, `tagName`, `versionName`, **`versionCode`（唯一权威递增判据）**, `minAndroidSdk`, `signingCertSha256[]`, `notes`, `assets[]` (`abi`, `fileName`, `downloadUrl`, `sizeBytes`, `sha256`)，兼附 `sha256.txt` 兜底。
   - 支持可选 `https://` 镜像前缀（因强校验 `SHA-256` 与证书指纹，镜像无法投毒）；`AppReleaseInfo.kt` 补 `.apk` + `octet-stream` 兜底；冷启不自动弹窗（`ProcessStartupUpdateCheckGate` 默认 `false`）。
2. **后台静默下载 + 内部强校验（对用户完全透明）**：
   - OkHttp 流式下载至应用私有 `cacheDir/updates/<name>.part`（支持 `Range` 续传、启动清 >7 天残包，复用 `res/xml/file_paths.xml` `<cache-path>` + `AppConst.authority` `FileProvider`）。
   - 后台自动完成 `sizeBytes` → `SHA-256` → `GET_SIGNING_CERTIFICATES` 三重校验（核对 `packageName == io.mixread.reader`、`longVersionCode > current` 防降级、与当前已装证书一致）。任何失败静默删包并给出一句清爽重试提示。
3. **直接唤起系统原地覆盖安装（用户零 ZIP 操作）**：
   - 校验通过直接检测 `canRequestPackageInstalls()`（未授权跳系统开关）并调起安装器，**系统自动 100% 保留全部书源、替换规则、书架进度、自定义词包与独立设置键（含 `english_accent`、`vocab_floor_tier`、`session_journal.json`）**。
   - **极少数异常兜底（不打扰日常用户）**：若在开发者内测期遇到历史测试包签名不一致，系统侧不可能原地覆盖，此时才在内部错误态给出一句明确说明，不再把「导出/导入 ZIP」塞进日常更新流程。
   - 原有「本地备份 ZIP」安静退居 **`设置 → 换机备份`**（仅在换新手机时使用，补入可选 `mixread_extras.json` 确保连同 `english_accent` / `vocab_floor_tier` 一并带走，严守 `MixReadBackupSnapshot` v1/v2 零破坏）。

### 5.3 工程侧护栏（把复杂性留在开发者侧，把极简留给用户）

1. **单一长期 Release Keystore 治理**：生成 RSA-4096（有效期 25–30 年）永久正式 Keystore，离线双份冷备 + GitHub Actions Encrypted Secrets 注入；`.gitignore` 显式补 `*.jks`、`*.keystore`、`*.p12`、`signing.properties`。
2. **Gradle 指纹防漂移门禁**：`app/build.gradle.kts` 新增 `:verifyReleaseSigningFingerprint`（打包证书必须等于公开常量 `expectedReleaseCertSha256`，本地调试包须显式传 `-PallowEphemeralSigning=true` 并禁发正式通道）；`versionCode` 统一单源递增。**R16 定为唯一永久签名锚点，R17+ 起永远同签无缝覆盖**（`enableV3Signing=true` 支持未来 `apksigner rotate` 无缝轮换）。
3. **Room 非破坏迁移护栏 & 自动化验证脚本**：严禁扩 `fallbackToDestructiveMigrationFrom` 至 `>=10`；未来 `132+` 必须随附 `schemas/<ver>.json` + 显式 `Migration`/`AutoMigration`（minSdk 26 禁 `DROP COLUMN`）；发布前由 `tools/verify-upgrade-preservation.ps1` 自动执行同签 `adb install -r` 并比对 `books`、`book_sources`、`replace_rules`、`readRecord*`、`files/mixread/packs/` 与 `mixread_settings.xml` 逐表指纹完全一致。

---

## 六、第一性原理做减法：围绕「老书虫 + 学生/上班族」精简隐私与设置树

> **用户画像真相**：MixRead 的核心用户是**想沉浸看小说顺便高效扩词的老书虫、学生与上班族**。上游 Legado 留下的保险柜式「私密书籍 / 多级解锁范围 / 后台宽限秒数」和 13 项平铺杂项设置，属于极低频小众功能，**摆在主设置里只会制造认知摩擦、冲淡产品心智**。

### 6.1 源码现状审计

- `app/src/main/java/io/legado/app/ui/config/privateConfig/PrivateConfigScreen.kt`：平铺了 **10 项隐私/保险柜控件**（私密功能总开关、本地密码、指纹解锁、进分组验证、开书验证、启动验证、解锁范围下拉、后台宽限秒数下拉、通知权限、后台保活权限）。
- `app/src/main/java/io/legado/app/ui/config/ConfigNavScreen.kt`：主设置页平铺 **13 个入口**（语言、主题、其他、阅读、MixRead、朗读、封面、下载缓存、备份恢复、AI、翻译、隐私、实验室），高频核心与低频工程开关混排。

### 6.2 三原则克制减法方案（清爽、不极端、零数据破坏）

1. **默认全部书籍直接可见，隐私页回归「1 屏人话声明」**：
   - 把 `私密书籍`、`进分组验证`、`后台宽限秒数` 等 **8 个保险柜式开关全部撤出主设置与日常交互**，默认用户打开 App 就是看自己的全部书。
   - **「隐私」页只保留最清爽的三件事**：① 一段大白话承诺（无广告、无行为追踪、书源/自定义词库/阅读记录 100% 留在本机）；② 权限跳转快捷入口（仅通知与后台保活，按需使用）；③ 完整隐私政策与开源免责声明。
2. **主设置页 13 项收敛为 6 项核心分组**（围绕「读得舒服 + 学得轻松」）：
   1. **阅读与护眼**（排版、翻页、色温护眼）
   2. **MixRead 学词**（词汇起点 `G1–G6`、密度、30 分钟轻复习、英/美式口音、自定义词库与规则导入）
   3. **主题与外观**（日/夜主题、字体、背景）
   4. **书源与本地书**（书源管理、本地 TXT/EPUB 导入、替换净化）
   5. **换机备份**（仅换新机时使用，不绑架日常更新）
   6. **更新与隐私说明**（检查更新、1 屏隐私说明、关于）
   *(低频的上游工具如朗读多角色/AI/翻译/WebDAV/实验室/旧下载缓存，统一收入可折叠的「高级 / 兼容工具」二级入口，**既保老用户退路，又不污染主界面**。)*
3. **底层零破坏兼容 + 奥卡姆剃刀准入门禁**：
   - **保留 `legado.db` v131 `books.isPrivate` 列不动**（避免破坏 Room schema 与历史备份兼容）；对极少数历史已设过私密标记的旧备份，安全放行或仅在最深「高级/兼容」区提供解除入口。
   - **新功能准入门禁**：凡是超过 80% 目标用户（老书虫/学生/上班族）不会主动去调的开关，一律不进主设置页与阅读器首屏菜单。

---

## 七、R16 分波次实施路线图、棘轮预算与验收门禁

### 7.1 分波次落地顺序（每波独立可测、零碰撞所有权）

| 波次 | 目标 | 主责模块 / 拟独占文件 | 风险等级 |
| --- | --- | --- | --- |
| **Wave 1 · 止痛修复与分级/密度立见效** | 缺陷①（**首修 `OnboardingScreen.kt:374` `itemVerticalAlignment`** + 其余 5 处排版/遮挡/`MixR / ead`）+ 缺陷②（夜间小字亮度感知 alpha + `appliedDarkTheme` 竞态）+ 根因③引擎重标定（引号分级解锁 + `0.68%/2.06%/4.41%/9.49%` + **`G1–G6` 词汇起点下限 `vocab_floor_tier`** + 修 `pendingWords.takeLast(100)` + 补 `.gitattributes`） | `eyecare-ui`（`OnboardingScreen.kt`, `ReadBookMenuBar.kt`, `ReaderChapterBlockMeasurer.kt`, `ReaderPaginator.kt`, `AndroidReaderTextShaper.kt`, `ReaderCanvasSurface.kt`, `ReaderPageColorTransform.kt`, `ScrollPageDrawCache.kt`, `ReadStyleDelegate.kt`, `ReadBookController.kt` [DAO=3], `GlobalThemePage.kt`）+ `matcher-perf`（`MixReadEngine.kt`, `MixReadChapterPlanner.kt`, `MixReadCompiledMatcher.kt`）+ `vocab-curator`（合入 `office_01_tech_workplace.tsv` 与 44 个高频盲区 + 标注 `tier: 1..6` + Track A 分片 `<=2,500`/片） | 低–中 |
| **Wave 2 · 30 分钟轻复习 × 微收据 × 四阶段衰减 + 设置减法** | 默认 30 min（10–60 可调）、会话作用域 `sessionEncounters`、底部书签丝带邀请条、原句回放/闪卡/四选一/听音、阅读微收据、四阶段脚手架衰减、词汇足迹、≤3500K 深夜静默小结 + **`ConfigNavScreen` 13→6 减法 & 隐私页清爽化** | `arch-reviewer` / 新模块（`MixReadSessionTracker.kt`, `MixReadReceiptStore.kt`, `MixReadScaffoldingPolicy.kt`, `MixReadReceiptSheet.kt`, `MixReadViewModel.kt`, `MixReadScreen.kt`, `MixReadContract.kt`, `ReaderMixReadTransformer.kt`, `ReadRecordOverviewScreen.kt`, `ConfigNavScreen.kt`, `PrivateConfigScreen.kt`） | 中 |
| **Wave 3 · 极简无感原地覆盖更新与长期签名锚点** | 切 `lexingtonhibiki/MixRead`、`ApkUpdateInstaller` 后台三重校验直接唤起原地覆盖安装（零用户侧 ZIP 弹窗）、RSA-4096 长期 Keystore 锚点与 `:verifyReleaseSigningFingerprint`、`mixread_extras.json` 仅供换机备份、`verify-upgrade-preservation.ps1` | `custom-import`（`AppUpdateGitHub.kt`, `AppReleaseInfo.kt`, `AppConst.kt`, `ApkUpdateInstaller.kt`, `MixReadUpdateManifest.kt`, `UpdateDialog.kt`, `About*`, `Backup.kt`, `Restore.kt`, `MixReadExtrasBackup.kt`, `app/build.gradle.kts`, `.gitignore`, `tools/verify-upgrade-preservation.ps1`） | 中（需用户保管长期 Keystore） |
| **Wave 4 · Track B 按需词包商店** | GitHub Releases `packs-index.json` + 8 个按需词包（~15,800 词，0 APK 增量，全含 `tier: 1..6`）+ 客户端浏览/下载/SHA-256 校验/原子落盘（`MixReadCustomPackStore` 放宽至 30 包） | `vocab-curator`（8 个按需包与构建脚本）+ `custom-import`（下载入口接入 `MixReadCustomPackSheet.kt`） | 低 |

### 7.2 全程硬性棘轮与验收门禁（绝不可突破）

1. **架构棘轮**：`:verifyConfigArchitecture` PASS；`ReadBookViewModel.kt <= 2,748` 行（维持 `2,747`）；`ReadBookController.kt` `appDb.*Dao == 3`；`MainNavGraph.kt` DAO `== 2`；`ThemeSettings` 69 键棘轮完好；`MixReadBackupSnapshot.kt` v1/v2 严格 round-trip 全通。
2. **数据与资源契约**：267 旧词条 ID 绝对不可变；153 个 `assets/mixread/pronunciation/en-us/*.mp3` 严格 `ct=0` STORED 且 1:1 匹配 `CuratedWords.kt`；`legado.db` 保持 v131（含保留 `isPrivate` 列，或 `132+` 显式迁移回归通过）；`proguard-rules.pro` 保留 `Log.i` 供 `ReaderFirstFrame`；`projectVersionName` 严格纯 `X.Y.Z`。
3. **专项量化验收指标**：
   - 排版与夜间小字：引导页截图复核中文与英文基线对齐；补 WCAG 对比度纯 JVM 单测（夜间 `FULL >= 4.5:1`、`FADED >= 3.0:1`）+ RMX3700 浅/夜间实屏截图复核（`MixRead` 不折行、末行零遮挡、切日夜即时生效）。
   - 密度与词汇分级：《面壁者，但元婴期》30 章仿真达标 `d=1 ~0.7% / d=2 ~2.1% / d=3 ~4.4% / d=4 ~9.5%`；切换 `四级已稳` 后 `G1–G3`（如 `boy/girl/now/water`）出现率为 **`0`**；Track A 随包总增量 `<= 200 KB`；单文件 ≤ 2,500 词；10k 字章节 AC 匹配耗时 `< 5 ms`。
   - 30 分钟轻复习：单测覆盖 10–60 min 边界、零惩罚跳过、会话词优先于全局词、`pendingWords <= 100`、`<= 3500K` 深夜静音、四阶段 `hintOpacity`/`hint=null` 衰减、`session_journal.json` 与 `mixread_extras.json` 往返无损。
   - 更新与设置减法：单测覆盖 `versionCode` 判定（消灭 `"r10"<"r9"`）、`SHA-256` 篡改拒装、防降级；真机同签 `adb install -r` 通过 `verify-upgrade-preservation.ps1` 逐表指纹一致；主设置收敛至 6 项核心入口且默认无私密书籍拦截。
   - 全量门禁：补 `.gitattributes` 后 `:app:testAppDebugUnitTest` 达成 **0 失败 / 0 跳过**；`:app:lintVitalAppRelease` **0 错误 / 0 警告**；R8 Release `arm64-v8a` 分包核验 `ReaderFirstFrame` 存活且 `AndroidRuntime:E == 0`。

---

## 附录：RMX3700 R9 → R15 实证与风险备忘

- **真机基准（RMX3700 `48320230`，Android 16）**：R15 `arm64-v8a` `21,731,589 B`（`20.72 MB`，较 R14 净省 `9.68 MB`），首次冷启 `693 ms`，恢复 2,380 书源后冷启 `415 ms`，《故乡》首帧 `loading 104.10 ms` / `content 287.42 ms`，0 `AndroidRuntime:E`。
- **备份位置**：全量 R9 备份位于仓库外 `E:\DevTools\MixReadArtifacts\rmx3700-r9-backup\`（`merged/legado_merged.db` v131 `integrity_check=ok`、`export/bookSource_rmx3700_r9.json` 2,380 条 SHA-256 `25c1c069...f069`）。
- **未覆盖待验证项**：`en-GB` 真实扬声器听感、RMX3700 120Hz `gfxinfo` 量化、API 26–30 `BlendMode.Modulate` 实屏观感、Chrome/Edge 实载 MV3 插件配合整页翻译体验（扩展位于独立分支 `feat/browser-extension`）。

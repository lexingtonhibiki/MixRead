# MixRead Android R15 检查点（`r15-swarm`）

- **基线来源**：`main` / Tag `r14-preview`（`5334d88`，`versionCode = 32649`，`0.6.0-r14`）
- **当前分支**：`r15-swarm`（`versionCode = 32650`，`projectVersionName = "0.6.0"`，`versionName = "0.6.0-r15"`）
- **目标**：在不破坏任何 R14 硬性数据契约与架构棘轮的前提下，一次闭环交付四大用户诉求：
  1. 追加默认英文词库，并从根因修复中文小说英文替换命中不足；
  2. 新增纯色温护眼模式（仅调显示色温、保真 OLED 纯黑、支持连续拖拽实时预览）；
  3. 支持用户导入自定义词库与多语言替换规则（含日语 `ja` 模板、JSON v2 / CSV / TSV / TXT、SAF 与剪贴板）；
  4. 落实零核心功能退化的 A 层 APK 瘦身与分包，并量化 B 层可选深度瘦身空间供后续决策。

---

## 一、本轮交付总览

### 1. 默认英文词库扩容（267 → 3,029 条）
- **严格保留既有契约**：`CuratedWords.kt`（153 条）、`wordpacks.json` / `novel-daily.json` / `exam-practice.json`（114 条）与 153 个 `assets/mixread/pronunciation/en-us/*.mp3` **0 修改**；全部 267 条旧词条 ID 完好无损。
- **新增两份确定性 `gzip -9` schema v2 词包**（置于 `app/src/main/resources/mixread/`，已登记 `manifest.json`，APK 内 `ct=0` STORED 未二次压缩）：
  - `novel-core-ext.json.gz`（`bundle: "base"`，默认归入 `core-novel`）：**2,154 条**（L1=1,197 / L2=730 / L3=215 / L4=12；`word-boundary` 2,131 + `completed-action` 23；`raw=366,527 B` → **`gz9=72,057 B`**）。
  - `novel-genre-ext.json.gz`（`bundle: "optional"`，`packId: "novel-genre"`，玄幻/仙侠/古风/科幻/悬疑高频词）：**608 条**（L1=154 / L2=351 / L3=103；`raw=105,369 B` → **`gz9=22,677 B`**）。
- **体积与质量**：新增词条全部含规范美式 IPA `phonetic`、与 267 旧 ID/旧词面零冲突；总增量 **`94,734 B (92.5 KB)`**（远低于 `<= 250 KB` 预算）。可复现生成源放在 APK 外部 `tools/wordpack-sources/` 与 `tools/build-mixread-wordpacks.py`。
- **内置公有领域小说原始子串覆盖对比**（未计语境/引号/冷却）：
  - 《故乡》（5,065 字）：L1 `17 词/27 次 (1/188 字)` → **`106 词/211 次 (1/24 字)`**（7.8×）
  - 《红楼梦》1–3 回（22,620 字）：L1 `4 词/9 次 (1/2,513 字)` → **`113 词/302 次 (1/75 字)`**（33.6×）
  - 《三国演义》1–3 回（15,580 字）：L1 `0` → **`50 词/85 次 (1/183 字)`**
  - 《西游记》1–3 回（21,484 字）：L1 `0` → **`92 词/150 次 (1/143 字)`**

### 2. 替换引擎根因修复与多语言规则架构
- **定位并修复 7 类根因**：默认门控锁死 64% 词库、低密度配额与熟词双倍扣额打满单元、长冷却窗口、强语境白名单误杀、**未闭合非 ASCII 引号吞噬整章 Bug**（现加换行/空行与 160 字封口，`sliceUnits` 加 `MAX_PROTECTED_EXTEND_CHARS=1400`）、繁简转换顺序失配（新增 828 对 1:1 BMP 等长镜像）、**先占坑后淘汰 Bug**（现仅在正式选中时写 `occupied`）。
- **架构落地**：
  - 新增 `MixReadRule.kt`（统一纯 Kotlin 模型 + `MixReadRegexSafety` 线性时间栈式 ReDoS 校验器，拒绝嵌套量词、分组内分支重复与反向引用/环视）与 `MixReadCompiledMatcher.kt`（CSR 扁平原始数组 Aho-Corasick O(N+Z) 单遍匹配 + 零正则开销隔离通道）。
  - `MixReadEngine.kt` 移除双份 `HashMap<Char, TrieNode>` 与 `triesByDomain`；`MixReadDensityPolicy` 调优为 `caps=[0,3,6,10,15]`、`spacings=[18,18,12,9,6]`、`cooldowns=[900,650,450,300]`，熟词 `cost=1`。
  - `MixReadChapterPlanner.kt` 与 `ReaderMixReadPlanner.kt` 收敛为有界 LRU(`max=2`) 缓存并接入 `MixReadLexicon.rulesForPacks(...)`。
  - `MixReadReviewPolicy.kt` 改为基于 `externalRevision` 的 O(1) 缓存并支持非 `general/technical` 自定义语言兜底干扰项。
- **单测实测微基准**（`MixReadMultilingualMatcherTest`）：2,800 条规则 / 2,787 AC 节点 / 构建 **`7.11 ms`** / 10,008 字章节中位匹配 **`2.36 ms`**。

### 3. 自定义词库与多语言替换规则导入
- **纯 Kotlin 解析器** `MixReadCustomPackParser.kt`（共享 `MixReadGzipUtils` BOM `>=3` 严格剥除 + GZIP `<=1 MiB -> <=2 MiB` 限量解压）：支持 **JSON v2/v1**、**RFC-4180 CSV/TSV**（2/3/4 列及自动表头识别）、**纯文本规则**（`->` / `→` / `=` / `\t` 与 `#`/`//` 注释）；按 `source` 去重保留后者、输出 1-based 错误行号与冲突提示、复用 `MixReadRegexSafety`。
- **独立原子存储** `MixReadCustomPackStore.kt`：`<filesDir>/mixread/packs/<packId>.json` 写 `.tmp` → flush/sync → `MixReadLexicon.decode(..., isExternal = true)` 校验 → 原子替换；上限 20 包 / 5,000 条；支持单条词条/规则启停、删除、分享与可选本机备份条目 `mixread_custom_packs.json`（`Backup.kt`/`Restore.kt`，**零修改 `MixReadBackupSnapshot.kt` v1/v2**）。
- **UI 闭环** `MixReadCustomPackSheet.kt`（挂于 `MixReadSettingsSheet` 内，零改 `MainNavGraph.kt`）：SAF 导入、剪贴板粘贴、文本框编辑、BCP-47 语言对切换芯片、预览确认、**内置原创日语 `ja` 示例词库与替换规则模板**（一键填入/导入并切 `zh-ja` 试读）、导出 JSON / 分享 / 删除确认。
- **TTS 全链路透传**：`MixReadLexicon.ttsLocaleForWordId` 透传至 `MixReadViewModel`、`ReadBookRouteScreen`、`ReadBookController`（DAO 维持 3）、`ConfigNavScreen`、`ReadRecordOverviewScreen`。

### 4. 纯色温护眼模式（方案 A：零扩键）
- **物理模型** `EyeCareColorTemp.kt`：Tanner Helland 双精度黑体曲线 + D65 (`6500K`) 归一化，对角矩阵 `diag(1.0, g(K), b(K), 1.0)`、零平移偏移；线性映射 `0..100 ↔ 6500K..2700K`（`0 → 6500K` 严格单位矩阵，消除旧 `0→1` 绿降 6% / 蓝降 11% 突跳 Bug）；**OLED `#000000` 乘算后严格保持 `#000000`**；不修改系统或窗口亮度、不修改主题色。
- **渲染与交互**：
  - `EyeProtectionRootContainer` 隔离实时拖拽预览重组域（`EyeProtectionPreviewState`）；API 31+ 走 `graphicsLayer { colorFilter }`（`RenderEffect`），API 26–30 走 `CompositingStrategy.Offscreen` + `BlendMode.Modulate`（防透明像素染橙）。
  - `EyeCareControls.kt`：`EyeCareDragController` 拖拽实时预览并在 DataStore 回流追平（或 500ms 兜底 / 离场）后清理预览态防瞬时闪烁；阅读器底栏「主题」面板 **`GlobalThemePage.kt`** 直接内嵌开关 + 连续拖拽 Kelvin 滑块 + 预设（`6500K / 5000K / 4000K / 3000K`）+ 「更多」直达 `EyeProtectionConfigSheet.kt`（Sheet 自身按真实生效态同步套用滤镜）；同步更新 `ThemeConfigScreen.kt`。
  - 复用 `ThemeSettings` 既有 6 键（严守 69 键棘轮）。

### 5. APK 深度瘦身（A 层已落地）
- `app/build.gradle.kts` 落实：
  - **A1** ABI splits（`armeabi-v7a` + `arm64-v8a`，`isUniversalApk = false`）+ `jniLibs.excludes` 剔除 `x86`/`x86_64`；
  - **A2** `androidResources.localeFilters` 精确保留 `zh` / `zh-rCN` / `zh-rTW` / `zh-rHK` / `b+zh+Hant` / `en`（96 → 6 语言区）；
  - **A4** 14 张 `assets/bg/*.jpg` 转 WebP q=70 原分辨率（`-694,965 B` / `-67.6%`），并在 `ReaderTextBackgroundLoader.kt` 与 `HighlightRuleAssetTransfer.kt` 加 `.jpg/.jpeg → .webp` 旧路径回退；
  - **A6** `packaging.resources.excludes` 补齐 `META-INF/**/LICENSE*`、`META-INF/**/*.kotlin_module`、`META-INF/native-image/**`、`META-INF/**/verification.properties`、`DebugProbesKt.bin`（**保留 `META-INF/services/**` 与 `dtd/` 86 KB**）；
  - **A7** 清理 `assets/web/uploadBook/index.html` 误保存的浏览器插件垃圾与 92 KB Soleil base64 woff2 字体；
  - **A8** `ignoreAssetsPatterns` 剔除无运行时引用的 `provenance.json` / `updateLog.md` / `pronunciation/README.md`（保留仓库文件与 CC BY-SA 署名）；
  - **依赖与 R8 裁剪**：移除死依赖 Firebase（`FirebaseManager.kt` 改 no-op 桩）、移除 13 项零引用依赖与 Compose M2（显式补回缺失的传递依赖 `androidx.documentfile:1.1.0`）、删 `proguard-rules.pro` 过宽 `org.mozilla.javascript.**` keep 恢复 Rhino 5 子包排除、收窄 `mixread`/`data.mixread` 至 `@Serializable`（保留 `Log.i`、`hutool`、`JsExtensions`、65 Room 实体）。

---

## 二、门禁验证与 R14 vs R15 APK 对账

### 1. 门禁结果（Windows E 盘同盘工具链：Temurin JDK 21 + Android SDK 37.1 + Gradle 9.8.0）
| 门禁 | 命令 | 结果 |
|---|---|---|
| 架构护栏 | `.\gradlew.bat :verifyConfigArchitecture` | **PASS**（26.8s） |
| 单元测试 | `.\gradlew.bat :app:testAppDebugUnitTest` | **333 类 / 1,851 项：1,850 PASS / 1 Windows CRLF 环境项 / 0 错误 / 0 跳过**（较 R14 +4 类 / +31 项；全部新增与修改相关测试 100% PASS） |
| Release Lint | `.\gradlew.bat :app:lintVitalAppRelease` | **PASS（0 错误 / 0 警告）** |
| R8 Release 构建 | `.\gradlew.bat :app:assembleAppRelease` | **PASS（`apksigner verify` V3.0 通过）** |

- **硬性棘轮 0 改动核验**：`ReadBookViewModel.kt`（2,747 / 2,748 行）、`MainNavGraph.kt`（DAO=2）、`ReadBookController.kt`（DAO=3，仅增 `targetLocale` 默认参数）、`MixReadBackupSnapshot.kt` v1/v2、`MixReadSettings.kt`、`ThemeSettings.kt`（69 键）、`AppDatabase.kt` / `legado.db` v131（65 实体 + 1 视图）、`CuratedWords.kt` + 3 旧 JSON + 153 MP3 均完好无损。

### 2. R14 vs R15 Release APK 字节级对账
| 产物 | 总字节 | 体积 | 较 R14 | DEX（未压缩 / 压缩） | `ReaderFirstFrame` (`Log.i`) | SHA-256 |
|---|---:|---:|---:|---|---|---|
| **R14**（4-ABI 通用包） | `31,884,542` | **30.41 MB** | 基线 | 4（`27,722,148` / `12,610,551`） | True | `1cc73a0e...3902fb` |
| **R15 `arm64-v8a`** | **`21,714,741`** | **20.71 MB** | **`-9.70 MB` (`-31.9%`)** | 4（`26,184,136` / `12,049,091`） | **True** | `038ba028...3718` |
| **R15 `armeabi-v7a`** | **`21,254,559`** | **20.27 MB** | **`-10.14 MB` (`-33.3%`)** | 4（`26,184,136` / `12,049,091`） | **True** | `eeaec1a1...dcf2` |

关键分类变化（R14 → R15 `arm64-v8a`）：`lib/x86+x86_64+armv7` `-6,418,600 B`、`resources.arsc` `-2,108,592 B`（-60.8%，保留 6 语言区含 `zh-Hant`）、`assets/bg/` `-694,965 B`（-67.6%）、`classes*.dex` `-561,460 B`（未压缩 `-1,538,012 B`）、`ZIP/Sig` `-184,177 B`、`*.proto` `-103,174 B`、`uploadBook/` `-78,456 B`、`META-INF/` `-48,916 B`、`classics/` `-35,712 B`、`res/` `-26,734 B`、`mixread/` 词包 **`+94,766 B`**（+2,762 条新词，`.json.gz` 与 153 个 `.mp3` 全 `ct=0`）。

---

## 三、未动用与待用户决策项（可选进一步瘦身）

1. **零功能退化候选项（本轮未开）**：
   - A3 `packaging.jniLibs.useLegacyPackaging = true`：arm64 下载体积可再降 **`-1.08 MB`**（`20.71 MB → ~19.6 MB`），代价是安装后解压多占闪存约 2 MB。
   - A5 三大名著改按书 solid `gzip-9` 归档：再降 **`-0.29 MB`**（`~19.3 MB`）。
   - 剥离 `desugar_jdk_libs_nio` 试验：可消除 `5,556 B` 的 `classes4.dex`（4→3 DEX）。
2. **B 层功能取舍项（本轮严格未删，供用户决策）**：
   - B1 移除内置三大名著（保留联网按需抓维基文库 + 《故乡》试读）：`-3.00 MB`
   - B2 移除 `libarchive`（放弃 rar/7z，保留 zip/epub）：arm64 `-1.94 MB`
   - B3 移除内嵌 Web 服务（Ktor + `assets/web/`）：`-1.0~1.6 MB`
   - B4 移除 `miuix`（回退 Material 3）：`-0.5~1.5 MB`
   - B5 精简 `assets/bg/` 至 1–2 张：`-0.30 MB`（WebP 后）
   - B6 移除 `quick-chinese-transfer-core` 简繁转换：`-0.5~0.6 MB`
   - B7 移除 `zxing-lite` 相机扫码：`-0.35~0.7 MB`
   - B8 统一 Glide 至 Coil 3：`-0.25~0.6 MB`
   - B9 移除 `media3` 在线音频播放：`-0.25~0.6 MB`
   - B10 移除 153 条离线 Piper MP3（改全走系统 TTS）：`-0.48 MB`
   - B11 移除 Cronet HTTP/3：`-0.3~0.6 MB`
   - B12 移除 Markwon（改用 `intellij-markdown`）：`-0.1~0.25 MB`

---

## 四、R15-Wave2 追加交付：第一性原理范式 · 浏览器办公插件 · 双端英/美式口音

### 1. 第一性原理设计理念文档与导航
- 新增 [DESIGN-PHILOSOPHY.md](DESIGN-PHILOSOPHY.md)：系统剖析「双语对照悖论」、五层第一性原理根因（最小认知阻力律、认知负荷崖、强制微接触机制、脚手架衰减、真实语境锚定与自然间隔复现）、统一双向阅读范式（正向 `zh-to-target` 与反向 `en-doc-keep`）、6 大场景应用矩阵（移动小说、浏览器办公文档、视频/播客字幕重构、IDE/知识库/PDF、IM/邮件/RSS、跨学科专业术语/古汉语/日语假名等通用框架）及双端工程原则。
- 更新 `README.md` 顶部导航（保留全部既有 `Legado with MD3` 介绍与免责声明逐字无损）。

### 2. Android 端英/美式英语口音自选（`en-US` / `en-GB`）
- `MixReadRepository` 在 `mixread_settings` 新增独立键 `english_accent`（默认 `"en-US"`，合法值 `"en-US"` / `"en-GB"`），通过 `MixReadEnglishAccentStore` 接口衔接 `MixReadViewModel`（**零改动** `MixReadSettings.kt`、`MixReadBackupSnapshot.kt` v1/v2、`ReadBookViewModel.kt` 2,747 行、`MainNavGraph.kt` DAO=2、`ReadBookController.kt` DAO=3）。
- `MixReadLocaleMapper` 与 `MixReadLexicon.ttsLocaleForWordId` 仅对英语应用所选口音，`ja`/`ko`/`fr` 不受影响；`MixReadSpeech` 严格隔离 `en-us`/`en-gb` 资源目录（`en-GB` **绝不误播内置美式 MP3**），并支持缺失精确离线包时优雅降级至同语言最高质量离线语音。
- `MixReadSettingsSheet` 提供一键可见的「美式 (US)」/「英式 (UK)」切换与试听按钮（示例词 `schedule`）；新增 `MixReadEnglishAccentTest.kt`。

### 3. MixRead 浏览器 MV3 办公扩展（已拆至独立分支 `feat/browser-extension`）
- **分支策略**：完整 MV3 原型、双端同源词库与测试已封存在 `feat/browser-extension` 分支（`8570740`，`extensions/mixread-browser/`）；`r15-swarm` 已移除该目录，100% 聚焦 Android 阅读器。
- **双端同源词库（留存于 `feat/browser-extension`）**：修改 `tools/build-mixread-wordpacks.py` 并新增 `tools/wordpack-sources/office_01_tech_workplace.tsv`（保留在当前分支供后续导出复用），曾导出 `builtin-en.json`（**3,146 条**：267 旧 + 2,762 R15 + **117 条 `office-tech` 办公技术词**）与 `starter-ja.json`。
- **纯 JS 核心引擎**（零 npm 依赖，`src/core/{matcher,parser,speech}.js` + `tests/core.test.mjs`）：支持模式 A（中文网页内嵌外文）、**模式 B `en-doc-keep`（英文文档标记 W3C `translate="no" class="notranslate"` 留词不译 + 小字中文注译，协同浏览器整页翻译/沉浸式翻译，避开 `camelCase`/`snake_case`/URL/邮箱，支持词形归并）**、`auto` 自动切换、栈式 ReDoS 防护、JSON/CSV/TSV/TXT 解析、`en-US`/`en-GB` 口音路由；修复了 `MutationObserver` 防抖丢批与用户规则 `bb`/`ba` 默认 `unconstrained` 忽略问题。
- **Popup / Options UI 与图标**：开关/站点开关/模式/密度/难度/小字样式/英美口音切换+试听/词包勾选/自定义导入导出/日语模板一键加载/已熟词汇管理/Pillow 16·48·128 图标。

### 4. Wave 2 实测验证结果与最新 Release APK
- `node --test extensions/mixread-browser/tests/core.test.mjs`：**9/9 PASS**（`0.2s`；实测 3,168 规则 × 10,780 字英文文档 `3.08 ms` / 89 命中）。
- `.\gradlew.bat :verifyConfigArchitecture`：**PASS**（`6.6s`）。
- 14 类受影响 Android 单测（含 `MixReadEnglishAccentTest` 与全部 MixRead/护眼/备份/护栏类）：**14/14 类，114/114 项 PASS**（`257.5s`）。
- `.\gradlew.bat :app:lintVitalAppRelease`：**PASS（0 错误 / 0 警告）**（`311.7s`）。
- `.\gradlew.bat :app:assembleAppRelease`：**PASS（`apksigner verify` V3.0 通过）**（`206.5s`）：
  - `arm64-v8a`：**`21,731,589 B` (`20.72 MB`)**（较 Wave 1 `+16,848 B`，较 R14 **`-9.68 MB` / `-31.8%`**；SHA-256 `777748e08774c687a1d39dfd2ef2d979c70346d77825eb0ce229584d209816bc`）
  - `armeabi-v7a`：**`21,271,419 B` (`20.29 MB`)**（较 Wave 1 `+16,860 B`，较 R14 **`-10.12 MB` / `-33.3%`**；SHA-256 `4a1d0acd87b221d9673ecb5ec207ff3bbda6bdd43442e0252a4b6b0bae0d55a2`）
  - 4 DEX（未压缩 `26,188,960 B` / 压缩 `12,052,079 B`），`ReaderFirstFrame` (`Log.i`) 存活，`lib/arm64-v8a` 无 `x86*`，`.json.gz` 与 153 `.mp3` 全 `ct=0`，`META-INF/services/` 7 项与 `dtd/` 50 项完好。

---

## 五、诚实边界说明

1. **Windows CRLF 单测环境项**：`WikisourceClassicsTest.everyClassicChapterMatchesItsPinnedOfflineText` 因本机 `core.autocrlf=true` 检出写入 `\r`（`sanguo/001.txt` HEAD `14,266 B` vs disk `14,291 B`）失败；无代码回归，建议后续补 `.gitattributes`（`*.txt text eol=lf`）并复跑至全绿。
2. **未连接 Android 真机与未手动装入 Chrome/Edge**：尚未在 OPD2407 / PMS110 实机验收冷启首帧、120Hz 滚动与连续拖拽色温帧率、API 26–30 `BlendMode.Modulate` 实屏观感、`en-GB` TTS 听感，以及真实 Chrome/Edge 加载扩展配合整页翻译的端到端视觉验收。
3. **Wave 2 未重跑无关全量 334 类单测**：仅重跑 14 类受影响 MixRead/口音/备份/护栏类（114/114 全通）；Wave 1 全量基线为 333 类 / 1,851 项（1,850 PASS + 1 Windows CRLF 环境项）。
4. **临时签名**：R15 验证包由仓库外临时 debug keystore（`E:\DevTools\Downloads\mixread-r15-debug.keystore`）签名，与 R14 公开签名不同；真机覆盖前需先备份数据再卸载重装，正式内测请使用独立长期 keystore。
5. **轻微构建观察项**：1 条无害 Manifest 警告（已移除 Firebase 留下的 `FirebaseInitProvider` remove 标记）；5 个根目录 `META-INF/*.kotlin_module`（797 B）未被 `META-INF/**/*.kotlin_module` 匹配，影响可忽略。

# MixRead Android v2 重构检查点（`v2-rewrite`）

> 检查点日期：2026-12-29
> 分支：`main`（MIT 净室开源根提交；原多分支历史已完整离线备份至 `E:\DevTools\MixReadBackups\mixread-legacy-full.bundle`）
> 应用标识：`applicationId = io.mixread.reader` · `versionCode = 32666`（`> 32665 > 32664 > 32663 > 32662 > 32661 > 32660 > 32649`）· `versionName = 1.0.5-v2` · `projectVersionName = 1.0.5`
> 开源许可：**MIT**（详见根目录 `LICENSE` 与 `THIRD-PARTY-NOTICES.md`）· 公开更新接口：[`UPDATE-API.md`](UPDATE-API.md)

---

## 一、重构定位与 4 模块架构

彻底摒除原 `legado-with-MD3`（约 35 万行代码、65 表数据库、Koin 600+ 绑定、`libarchive-jni.so`、`miuix`、`Ktor`、Glide、Markwon、ZXing、Cronet、Media3、Gson、`material-icons-extended`），参照「程序猿小说」极简冷启动与原生 Canvas 理念完成净室重写，形成严格零循环的 4 模块 + `:modules:rhino` 依赖 DAG：

- **`:core-mixread`（纯 JVM）**：零工程/Android 依赖。承载 5,877 词 6 阶词库（`G1–G6`）、267 旧 ID 不可变契约、`en-US`/`en-GB` 隔离映射、CSR Aho-Corasick + 875 对 1:1 繁简镜像 + 栈式 ReDoS 防护、R16 校准 4 档密度策略、四阶段衰减（`Stage 0–3`）、30 分钟轻复习与纸感微收据、自定义词包解析（JSON v2/v1、CSV/TSV、TXT、内置日语 `ja` 模板）、旧版 `MixReadBackupSnapshot` v1/v2 兼容。
- **`:modules:rhino`（保留原样，35 源文件）**：`cx.isInterpretedMode = true` 兼容 Legado JS 规则。
- **`:core-source`（Android Lib → `:modules:rhino`）**：零依赖 `:core-mixread`/`:core-reader`/Compose/Gson/Koin/libarchive。承载 `OkHttp` + CookieStore 网关、`AnalyzeRule`/`AnalyzeUrl`/`JsExtensions`（`Hutool` + `Rhino` + `Jsoup` + `JsoupXpath` + `JsonPath`）、33 列 `BookSource`（纯 `kotlinx.serialization.json`）、并发流式 `MixReadWebBook`、ReDoS 防护 `ContentPurifier`、4 本内置公版名著 `WikisourceClassics`（341 章）、纯 JDK `ZipFile` + 流式分块零 `libarchive` 的 `TxtBookParser`/`EpubBookParser`/`LocalBookImporter`。
- **`:core-reader`（Android Lib → `:core-mixread`，零 Compose、零 `:core-source`）**：120Hz 原生硬件加速 `MixReadPageView`（`COVER`/`SLIDE`/`CURL`/`SCROLL` 4 翻页物理 + 6 槽 `RenderNode`/`Bitmap` 缓存 + `onDraw` 热路径零分配）、纯 Kotlin `MixReadPaginator`（每行独立 `hintBandPx`、严格居中对齐、下伸避让、两端对齐零接缝）、亮度感知 WCAG 夜间小字对比度（`MixReadHintStylePolicy`）、Tanner Helland + D65 连续色温护眼（`6500K→2700K`，`EyeCareViewEffect` 零改亮度、OLED `#000000` 保真）、并发 3 章预加载流水线 `ChapterWindowPipeline`（`cur`/`cur+1`/`cur-1` + LRU 5 + `generation` 取消 + `ChapterDiskCache` 兼容旧 `book_cache/*.nb` + `Log.i("ReaderFirstFrame")`）、`MixReadSpeech`（`en-US`/`en-GB` 严格隔离 + `≤3500K` `quietMode`）。
- **`:app`（Android App → 三模块）**：纯 Material 3（纸感绿 / 暖白 / OLED 纯黑）+ 29 个手绘 `MixReadIcons`；极简 `MixReadApp.onCreate`（`< 1 ms` 仅持惰性容器）；Room v1 精确 8 表（`books`、`book_sources`、`chapters`、`bookmarks`、`purify_rules`、`word_states`、`reading_receipts`、`daily_stats`，无 `isPrivate` 列）；手动 DI `MixReadAppContainer`；`MixReadUpdater`（指向 `lexingtonhibiki/MixRead`，`versionCode` 递增 + SHA-256 + `GET_SIGNING_CERTIFICATES` 三重校验）；已按反馈彻底移除失效的 ZIP 换机备份与恢复入口。

---

## 二、归档产物与永久 RSA-4096 签名

归档目录：`E:\DevTools\MixReadArtifacts\v2\`（严禁入库）：

| 产物 | 精确字节 | 体积 | SHA-256 |
|---|---:|---:|---|
| `MixRead-Android-1.0.5-v2-arm64-v8a.apk` | `6,823,837` | `6.51 MB` | `c4a1b9d16fbe2aa653fd8919a59bf0ec7c66611163b0aac9b484ce9d9a7acb2e` |
| `v1.0.5-v2-sha256.txt` | — | — | 仅发布 `arm64-v8a` APK 与校验文件（不含 `armeabi-v7a`） |

- **签名方案**：`apksigner verify` 通过（`V2=true`, `V3=true`, `APKSIGNER_EXIT=0`），`:verifyReleaseSigningFingerprint` 双包校验通过。
- **证书信息**：`CN=MixRead, O=MixRead, C=CN` · PKCS12 · **RSA-4096** · `SHA384withRSA` · 有效期 `2026-12-29` 至 `2056-12-21`。
- **证书公钥 SHA-256**：`c7f4e0edf08ca7efae0c8d26b4f3f4123fbb7b6f07388e836d8d442032313b5a`

> [!CAUTION]
> **请务必立即对 `E:\DevTools\Signing\mixread-release.jks` 与 `signing.properties` 做离线加密备份**（密钥库已隔离在 Git 之外，一旦丢失将无法原地覆盖升级 v2 用户）。
> **升级提示**：因 R15 使用临时签名、v2 启用永久 RSA-4096 签名，从 R15 过渡到 v2 需**先备份书源/阅读进度，再执行一次干净卸载重装**；从 v2 升至 v3+ 即可永久无感原地覆盖升级。

---

## 三、三代字节级体量对比（R14 → R15 → MixRead v2 `arm64-v8a`）

| 维度 | R14 基线 (4-ABI) | R15 (`arm64-v8a`) | **MixRead v2 (`arm64-v8a`)** | 较 R14 变化 |
|---|---:|---:|---:|---:|
| **APK 总体积** | `30.41 MB` (`31,884,542 B`) | `20.71 MB` (`21,714,741 B`) | **`7.16 MB` (`7,504,730 B`)** | **`-23.25 MB` (-76.46%)** |
| **条目数 / 未压缩总计** | 1,671 / `53.18 MB` | 1,531 / `41.82 MB` | **614 / `14.65 MB`** | -1,057 条 / -72.46% |
| **DEX 数量 / 压 / 未压** | 4 / `12.03` / `26.44 MB` | 4 / `11.49` / `24.98 MB` | **1 / `2.84` / `6.04 MB`** | **4→1 DEX / -76.4% / -77.2%** |
| **`assets/mixread/classics/`** | `3.04 MB` (347) | `3.01 MB` (346) | **`3.01 MB` (`3,154,489 B`, 346 条)** | 完整保留（除名著仅 `4.15 MB`） |
| **`pronunciation/en-us/*.mp3`** | `487 KB` (154) | `487 KB` (153, `ct=0`) | **`487 KB` (`498,326 B`, 153 全 `ct=0`)** | 完整保留（除名著+MP3 仅 `3.67 MB`） |
| **`assets/bg/*.webp`** | `1,004 KB` (14 JPG) | `326 KB` (14 WebP) | **`326 KB` (`333,540 B`, 14 WebP `ct=0`)** | -67.57% |
| **`mixread/` 词包** | `5.9 KB` (267 词) | `100.6 KB` (3,029 词) | **`195.6 KB` (`200,295 B`, 5,877 词 6 阶)** | **22× 词量**（4 `.gz` 全 `ct=0` = `192,812 B`） |
| **`resources.arsc`** | `3.31 MB` (96 区) | `1.30 MB` (6 区) | **`14.3 KB` (`14,648 B`, 4 区)** | **-99.58%** |
| **`lib/<abi>/*.so`** | `8.11 MB` (20) | `1.99 MB` (5) | **`9.7 KB` (`9,952 B`, 仅 1 个)** | **-99.88%**（`armv7`: `7,224 B`） |
| **`res/`** | `387 KB` (861) | `361 KB` (818) | **`824 B` (3 XML)** | **-99.79%**（`mixread_icon`/`file_paths`/`network_security_config`） |
| **`ReaderFirstFrame` (`Log.i`)** | 存活 | 存活 | **存活于 `classes.dex`** | — |
| **禁用库残留** | — | — | **全 `0`**（无 `libarchive`/`Koin`/`Miuix`/`Cronet`/`Firebase`/`ZXing`/`Glide`/`Markwon`/`Ktor`/`Coil3`/`material-icons-extended`/Gson 实现类） | — |

---

## 四、质量门禁结果（全部实跑通过，`1.0.5-v2 / 32666`）

- **全量 JUnit**：**34/34 类 · 196/196 项 · 100% PASS（0 失败 / 0 错误 / 0 跳过）**
  - `:core-mixread:test`：8/8 类，61/61 项
  - `:core-source:testDebugUnitTest`：8/8 类，38/38 项（**在全新 MIT 净室 Rhino 1.8.1 沙箱下直接通过 `2,380/2,380` 真实书源往返兼容测试、0 skipped**；`WikisourceClassicsTest` 全 341 章 PASS）
  - `:core-reader:testDebugUnitTest`：9/9 类，57/57 项
  - `:app:testDebugUnitTest`：9/9 类，40/40 项（新增 `MixReadUpdaterTest` 7 项，校验 `docs/update/official.json` schema 与 3 步校验逻辑）
- **`:app:lintVitalRelease`**：**PASS**，`lint-results-release.txt` 为 **`No issues found.`（0 错误 / 0 警告）**。
- **静态产物核验**：`600` 条目，**单 DEX (`classes.dex`)**，`WEBP = []`，`ASSETS_BG = []`，`arm64-v8a` APK 体积降至 **`6.51 MB` (`6,823,837 B`)**，较 R14 `30.41 MB` 累计缩减 **`-78.6%`**。
- **词库体量与覆盖率**：`5,877` 唯一词条（4 个 `.json.gz` + raw `tier-map.json` = `197,966 B` / `193.3 KB ≤ 200 KB`）；《面壁者，但元婴期》30 章原始子串覆盖率 **`34.02%`**（49/49 盲区词全补齐；仅 G3–G6 为 `6.79%`）；公版名著：`故乡 22.95%` / `红楼梦 11.63%` / `三国演义 7.76%` / `西游记 10.18%`。

### `1.0.0-v2 (32660)` → `1.0.1-v2 (32661)` 真机反馈迭代
1. **「说不出口 → exit」防拆词**：扩充 `exit-door` 的 `bb`/`ba` 边界，并新增 O(N) `MixReadCompoundShield.kt`（约 140 条 3–4 字固定搭配/成语，仅拦严格短于固定搭配的内部拆词，不误杀用户完整规则）。
2. **高密度稳定唤出菜单**：`MixReadPageView` 新增顶部 `>= 48dp` / 底部 `>= 44dp` 页眉页脚安全唤出带（优先于词点击），`tokenTouchSlopPx` 收紧至 `4dp`。
3. **查词卡可读性与大喇叭**：`MixReadWordLookupCard` 去掉原句中文斜体并居中加粗被翻译原词，喇叭放大至 `54dp` 圆角色调块（图标 `30dp`）；复习卡同步放大至 `44dp` 并在揭晓后加粗原词。
4. **上下滑翻页**：覆盖/平移/仿真模式支持上滑下一页、下滑上一页（与点击查词严格隔离）。
5. **真实词包规模与严格并集**：重构 `MixReadLexicon` 语义视图（底层 267 旧 ID 契约不变）：**小说核心 `4,558`**、**四六级 · 考研进阶 `2,210`**（G4–G6 + 原备考包）、**日常高频 `3,721`**（G1–G3 + 原日常包，合并冗余碎片包）、**题材高频 `911`**、**职场与技术 `320`**（`310` 扩展 + `10` 原技术词）；多选词包严格取并集。
6. **词包「看词」预览**：新增 `MixReadPackPreviewSheet.kt`（搜索、G1–G6 数量筛选、低于起点/已忽略标记、单条试听），接入混读面板与自定义词库页。
7. **真机安装与验收状态**：已在 `RMX3700`（`48320230`）上由 `1.0.0-v2 (32660)` 同签原地覆盖升级至 `1.0.2-v2 (32662)`（`firstInstallTime` 不变、阅读进度保留），并完成冷启、首帧、视觉交互、手势、120Hz `gfxinfo`、`meminfo` 与 0 崩溃实测（详见第七节）。

### `1.0.1-v2 (32661)` → `1.0.2-v2 (32662)` 精修
1. **英文轻斜体与即时开关**：`MixReadLayoutConfig.DEFAULT_ITALIC_SKEW_X` 由 `-0.25f` 调整为 `-0.12f`；在 `MixReadPrefs` / `ReaderStyleSheet` 新增 `token_italic` 开关（默认开，关闭即直立正体并立刻重排）。
2. **自定义上下滑手势**：参考微信读书等主流中文阅读器，`MixReadPageView` 解耦为 `onVerticalSwipeUp` / `onVerticalSwipeDown` 回调；非滚动模式下上滑/下滑各自支持 5 选 1 动作（`无操作` / `翻下一页` / `翻上一页` / `添加/取消书签` / `唤出菜单`），默认**上滑翻下一页、下滑添加/取消书签**。
3. **左手模式**：`TapZonePolicy.classify(x, width, leftHandMode)` 与「排版与护眼 → 手势与握持」支持单手点击热区镜像（左手模式：左 1/3 下一页、中 1/3 菜单、右 1/3 上一页，页眉/页脚安全唤出带始终生效）。

### `1.0.2-v2 (32662)` → `1.0.3-v2 (32664)` 实机反馈迭代与 E2E 闭环
1. **搜索框遮挡修复与全屏 insets 加固**：`BookSearchScreen.kt` 补齐 `statusBarsPadding()` / `navigationBarsPadding()` / `imePadding()`（详情弹窗同步补 `navigationBarsPadding()`）；`SourceManageScreen`、`PurifyRuleManageScreen`、`CustomPackManagerScreen` 补齐 `navigationBarsPadding()` / `imePadding()`。
2. **阅读器页眉页脚与右上角书签丝带**：时间与电量移至顶部右侧，已加书签页在顶部最右侧绘制绯红书签丝带（`#C85A48` 浅底 / `#E07A68` 深底）；底部仅保留页码（左）与全书占比（右）；`OLED 黑` / `青灰夜` 预设联动 `isDark = true`。
3. **起点式垂直滑物理反馈（零 Toast）**：`MixReadPageView.kt` 新增 `VerticalGestureMode` + `VerticalGesturePhysics` 阻尼橡皮筋下拉（实时显现「下拉/松手添加或取消书签」槽位与触感震动）与纵向翻页跟手/回弹；移除 `toggleBookmark()` 气泡弹窗。真机 E2E-03 捕获并根治了早期小位移下 `centerY.coerceIn` 空区间崩溃（`32663 → 32664`）。
4. **口音选项收敛至 `zh → en`**：新增 `MixReadLocaleMapper.isChineseToEnglishPair`（支持 BCP-47 区域子标签）；「英语口音」仅在目标语言为中→英时展示，切至 `中 → 日语` 自动隐藏。
5. **自愿轻测百词斩式刷词卡片**：新增 `StudySwipeQuizEngine.kt`（纯 JVM）与全屏 `StudySwipeQuizSheet.kt`（避免与 BottomSheet 拖动冲突），接入「学习」页：优先抽选已遇词并附带掩码/揭晓加粗的小说原句片段（无足迹词兜底内置公版名著），支持左滑还不熟、右滑太简单自动静音及 4 选 1 释义。
6. **本地不入库书源与移除 ZIP 备份**：2,380 条真实书源复制到 `local-fixtures/bookSource_rmx3700_r9.json`（`.gitignore` 屏蔽）；彻底移除 `DeviceMigrationBackup` 及「我的 → 换机备份与恢复」ZIP 入口（APK 再瘦身约 `16 KB`）。
7. **自动化 E2E 回归体系**：新增 `tools/e2e_rmx3700.py`（7 条端到端路径 + `0 AndroidRuntime:E` 硬断言）与 `AppE2eContractTest.kt`。

### `1.0.3-v2 (32664)` → `1.0.4-v2 (32665)` Swarm 并行迭代（交互根治与复习卡升级）
1. **阅读器 HUD `<` 返回书架双根因修复**：
   - `ReaderActivity.handleBackAction()` 移除 `hudState.visible` 仅关闭 HUD 的分支（点空白页已用于关闭 HUD 回到阅读），HUD 展开时按系统返回键直接退出至书架；`finishWithSessionFlush()` 在 `isTaskRoot` 时拉起 `MainActivity` 兜底。
   - `ReaderHudOverlay.kt` 为顶栏/底栏 `Surface` 补齐显式 pointer 拦截（`clickable` 空回调），杜绝点击栏内空白穿透到下层 `onDismiss`；左上角 `<` 扩至 `56dp × 52dp` 贴左热区（`contentDescription = "返回书架"`）。
2. **阅读微收据去模态阻塞**：`MixReadReadingReceiptCard` 内部消费点击并附提示「轻点空白或翻页即可继续」；`ReaderActivity` 在 `handlePageTurn`、`toggleHud`、`handleTokenTapped`、`dispatchSwipeAction`、音量键及各 HUD 菜单入口统一调用 `dismissReceipt()`，任意外部事件即刻无痛退场。书架晚安小结在切换底部标签或打开书籍时自动消费。
3. **复习卡机制第一性原理升级（选择性采纳 `2026-10` 网页/扩展设计）**：
   - **已采纳**：① 首答唯一决定调度（`gradeReinforcementSafe` / `applyDecision(isReinforcement = true)` 绝不洗白首错或抬高连对）；② 答错/左滑「没想起」**不再直接飞走丢弃**，先原地揭晓释义+加粗原句+可选重读，并最多追加 **`+1` 次组末补练**（无无限循环）；③ **渐进语境褪去**：未熟词默认展示裁剪至 `<= 90` 字符的单句掩码原句（中英文智能空格修复 `又粗又笨 moreover 开裂`），已熟词默认隐藏原句并提供「查看原句」按需展开，揭晓后始终展示加粗原词；④ 卡内「发音开 / 静音」独立开关（默认本地离线语音，遵守夜间静默，零隐藏远程音频）；⑤ 保留「太简单 · 以后不现」显式静音按钮与纯自报答对解耦。
   - **未照搬（结合手机长篇阅读取舍）**：保留 `30` 分钟（`10–60` 可调）底部丝带轻邀请而非 `8` 分钟强打扰；保留轻柔「下一张」而非强制答对才能放行的阻塞循环。
4. **E2E 回归锁定**：`tools/e2e_rmx3700.py` 扩展至 **`E2E-01` ~ `E2E-09` + `CRASH`**，新增 `E2E-08`（HUD `<` 与系统返回直退书架）及 `E2E-09`（「没想起」原地揭晓、`12→13 (+1)` 补练队列、发音开关）。

### `1.0.4-v2 (32665)` → `1.0.5-v2 (32666)` MIT 净室开源与公开更新接口
1. **彻底去除 GPL-2.0 `:modules:rhino`**：删除原 `modules/rhino/` 全部 36 个文件，基于 MPL-2.0 `org.mozilla:rhino:1.8.1` 净室重写 MIT 沙箱封装（`RhinoSandbox.kt` + `RhinoRuntime.kt`），保留 `isInterpretedMode = true`、ES6、指令预算、类白/黑名单与协程取消，`2,380/2,380` 真实书源测试全通。
2. **去除 14 张旧版 WebP 纹理与多余文档**：移除 `app/src/main/assets/bg/`，保留 6 色并新增原创 `淡砂暖` / `深海夜` 2 套纯色预设；APK 再瘦身 `-697 KB` 至 **`6.51 MB` (`6,823,837 B`)**（包内 `WEBP = []`）。同步删除 `docs/mixread/competitor/` 及旧版 Legado 文档/脚本。
3. **切换 MIT 许可与第三方声明**：`LICENSE` 替换为标准 MIT（`Copyright (c) 2026 lexingtonhibiki`），新增 `THIRD-PARTY-NOTICES.md`，重写公开版 `README.md` 与 `ANDROID-USE.md`，修正 `ANDROID-WORDPACKS.md` 路径死链。
4. **开放零额外分支更新接口**：`MixReadUpdater` 默认读取 `https://raw.githubusercontent.com/lexingtonhibiki/MixRead/main/docs/update/official.json`（失败回退公开 GitHub Releases API `/releases/latest`），新增 [`UPDATE-API.md`](UPDATE-API.md) 与 `MixReadUpdaterTest.kt`。
5. **真机状态说明**：`1.0.5-v2 (32666)` 已通过 `adb install -r` 无损覆盖安装至 `RMX3700`（`firstInstallTime` 未变）；安装后 USB 瞬断导致本轮 `e2e_rmx3700.py` 未复跑（下述 `10/10` 为上一版 `1.0.4-v2 (32665)` 同设备实测数据）。

---

## 五、已解决的用户痛点清单

1. **引导页红框错位**：`OnboardingScreen.kt` 改用 `FlowRow(itemVerticalAlignment = Alignment.Bottom)` + `padding(bottom = 3.dp)`，底边齐平。
2. **夜间模式小字不清晰**：根因系 `0.58f * hintOpacity` 叠乘导致深底 CR 跌至 `1.52`。改为亮度感知直设 alpha：浅底 `0.62f/0.42f/0.30f`，OLED 深底 `0.76f/0.55f/0.42f`（严禁二次相乘），`Stage 2/3` 隐去 hint 与下划线仍保留点击热区。
3. **预设方块折行（`"MixR / ead"`）**：`ReaderStyleSheet.kt` 改为 `width(60.dp)` + `maxLines = 1, softWrap = false` 单行居中。
4. **密档仍不够密 & 基础噪音词**：扩充至 `5,877` 词并校准 R16 `d=1..4` 密度（`0.68% / 2.06% / 4.41% / 9.49%`）；新增 6 阶 `G1–G6` 与「我的词汇起点」下限静音 `boy/girl` 等噪音词，并支持词卡「太简单 · 不再出现」。
5. **护眼模式**：仅调色温（Tanner Helland + D65，`6500K→2700K`，连续拖拽实时预览，零改亮度，OLED `#000000` 保真）。
6. **轻复习与微收据**：默认 `30` 分钟（`10–60` 可调、可关）、`40dp` 底部书签丝带轻邀请（零惩罚跳过 / 翻 2 页 / `12s` 自动淡出）、原句回放/一秒闪卡/四选一/听音复习、深夜 `≤3500K` 自动静默攒「今夜阅读小结」。
7. **极简设置与更新**：移除「私密书籍」保险柜 UI；设置收敛为 6 大板块 + 1 屏人话隐私说明；同签名日常更新绝不弹备份 ZIP。
8. **英/美口音**：`en-US` / `en-GB` 双口音设置与试听，音频严格隔离（`en-GB` 绝不回退 `en-us/*.mp3`）。

---

## 六、诚实边界与后续优化点（非阻塞）

1. **已解决项与轻微非阻塞排版观察**：
   - `OLED 黑` / `青灰夜` 预设联动夜间模式、搜索框状态栏遮挡、ZIP 冗余备份及 `zh-ja` 下隐藏英语口音均已在 `1.0.3-v2 (32664)` 中修复并经真机 E2E 复核通过。
   - 个别英文短语落在行尾时偶发中文标点行首换行（如《故乡》`, 颈上套…`）；极少数多义词在近代白话语境存在语义偏差（如《故乡》`仿佛年纪` → `as if`），均属非阻塞微调项。（刷词卡掩码中英文智能空格已在 `1.0.4-v2` 修复。）
   - 尚未在真机上复测：2,380 书源联网导入及《面壁者，但元婴期》联网抓取、`30` 分钟轻复习丝带自然触发、以及 `speed-profile` 编译态基准（本次冷启与帧率均为装包后原生 `status=verify` 态）。
2. **启动图标自适应蒙版**：当前 `AndroidManifest.xml` 直引扁平矢量 `@drawable/mixread_icon`（`res/GJ.xml`，`465 B`）；在 Android 8–17 桌面上系统可能套白底方框。后续可将 `mixread_icon` 封装为独立 `<adaptive-icon>`（避免误切回旧 Legado 的 `mipmap-*/ic_launcher*.webp`）。
3. **微瘦身余量（~37 KB）**：`app/build.gradle.kts` 尚未排除 `META-INF/CHANGES`（jsoup changelog，28.1 KB）与 `META-INF/README.md`（1.5 KB）；Rhino 法语消息 `Messages_fr.properties` 约 7.1 KB。
4. **R8 无害告警 1 条**：`JakartaJsonProvider.wrap` 来自 `json-path:3.0.0` 可选 SPI（运行时默认走 `json-smart`，`mapping.txt` 中 Gson 实现类数为 `0`）。
5. **公版名著 CRLF**：检出工作树中 3 部曲仍残留旧检出 CRLF（`11,900` 个 CR，约 1–2 KB，不影响阅读）；待下次维护窗口统一 `git add --renormalize`。
6. **`lint` 开关备注**：`app/build.gradle.kts` 当前 `abortOnError = false`（已由独立复读 `lint-results-release.txt` 确认为 `No issues found.`）。

---

## 七、`RMX3700 (48320230)` · `1.0.4-v2 (32665)` 实机全链路 E2E 验收报告

- **测试设备与环境**：realme GT Neo5 SE（`RMX3700` / `RE585F`，Android 16 / ColorOS 16，Override `1080×2414` / `408 dpi`，120Hz 刷新率），ART 编译态 **`arm64: [status=verify] [reason=install]`**。
- **同签原地覆盖升级**：`1.0.3-v2 (32664) → 1.0.4-v2 (32665)`，`adb install -r` 直接 `Success`（`lastUpdateTime = 2026-12-29 19:30:08`），`firstInstallTime` 保持 `2026-12-29 17:27:03` 不变。
- **自动化 E2E 执行**：`python tools/e2e_rmx3700.py --serial 48320230` → **`ALL 10 E2E CHECKS PASSED`**（退出码 `0`）：
  - **`E2E-01`（书架冷启）**：`TotalTime = 341 ms`，`statusBarHeight = 120 px`，`bookshelfTop = 165 px`。
  - **`E2E-02`（搜索框遮挡回归锁）**：`backTop = 188 px`，`editTop = 146 px >= statusBar 120 px`。
  - **`E2E-03`（页眉页脚 / 书签丝带 / 垂直手势）**：《故乡》`phase=loading 85.95 ms` / `phase=content 191.60 ms`（`cacheSource=disk`）；下滑阻尼往返 `添加书签 → 取消书签 → 添加书签`（零 Toast，右上角绯红书签丝带可见）；上滑翻页 `3 / 11 → 4 / 11`。
  - **`E2E-07`（120Hz 帧率与内存）**：16 次横滑+上滑混合翻页 `690` 帧，卡顿 **`13/690 (1.88%)`**，**`P95 = 10 ms`，`P99 = 17 ms`，`Missed Vsync = 0`**；`TOTAL PSS = 75.81 MB`（`77,626 KB`，`RSS = 246,884 KB`，Swap `1 KB`）。
  - **`E2E-08`（HUD `<` 与系统返回直退书架）**：召唤 HUD 后点左上角 `<` 以及按系统返回键，均直接回到 `MainActivity` 且「书架」可见。
  - **`E2E-04`（口音显隐）**：`zh-en` 显示「英语口音」；导入日语 `ja` 模板切至 `中 → 日语` 后自动隐藏；测试词包已清理。
  - **`E2E-05`（刷词卡片测试）**：成功打开 `1/12` 全屏卡片，掩码原句中英文智能空格生效（`却又粗又笨 moreover 开裂`），错选后揭晓绿/红高亮、加粗原词 `**而且**` 及 `1/13` 补练计数。
  - **`E2E-09`（「没想起」原地揭晓 + 组末补练）**：点击 `← 没想起` 后停留在第 `1` 题未飞走，牌组 `12 → 13 (+1)`，「发音开」可见，显示加粗原词 `**从头**`、「本组末尾再轻练 1 次」与「下一张 →」。
  - **`E2E-06`（移除 ZIP 备份）**：「我的」页面无 `换机备份` / `备份 ZIP` 文案，书源与更新入口完整。
  - **`CRASH`**：全链路 `logcat -d -s AndroidRuntime:E` **`0` 崩溃**。
- **对比记录**：较 `1.0.3-v2 (32664)` 基线（冷启 `312 ms`、16 次翻页卡顿 `3.53%` / `P95 12 ms` / `P99 20 ms` / `PSS 76.96 MB`），本轮卡顿率降至 `1.88%`、`P95` 降至 `10 ms`、`P99` 降至 `17 ms`、`PSS` 降至 `75.81 MB`，核心指标进一步改善。

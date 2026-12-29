# MixRead Android R14 检查点与接力文档

## 1. 检查点元数据

| 项目 | 值 |
| --- | --- |
| **Git Tag / Release** | `r14-preview`（[GitHub Release](https://github.com/lexingtonhibiki/MixRead/releases/tag/r14-preview)） |
| **版本** | `0.6.0-r14`（`versionCode = 32649`，`applicationId = io.mixread.reader`） |
| **本地源仓库 `main` 提交** | `e71ef65`（基于 R13 `353905c`） |
| **云端 `mixread-cloud/main` 代码提交** | `d2b90ce`（cherry-pick 自 `e71ef65`，`app/` 与 `modules/` 零差异） |
| **R14 签名 R8 Release APK** | `MixRead-Android-0.6.0-r14.apk` · `31,884,542 B`（**30.41 MB**）· **4 DEX** · `27,722,148 B`（**26.44 MB** 未压缩 DEX） |
| **APK SHA-256** | `1CC73A0EA3821293F87C3CEA1BDF046B8D180E954A01FE16F042F40DEB3902FB` |
| **GPL-3.0 源码归档** | `MixRead-Android-0.6.0-r14-source.zip` · `15,877,406 B`（3,291 个源码文件哈希核验） |
| **源码归档 SHA-256** | `7DDAE832ED5D56664D39E29CB750B6134C1956C15C6DE0B0667166170181881D` |
| **公开签名证书（V3.0）** | `C=US, O=Android, CN=Android Debug` · SHA-256 `3a74a0a37c2c97d6e06d31ee6e1b9d15dfd897edec038104a65bd727383c03a7`（与 R13 一致） |
| **较 R13 静态体量变化** | APK `78.58 MB → 30.41 MB`（**-61.3%**）· DEX `34 → 4`（**-88.2%**）· 未压缩 DEX `166.56 MB → 26.44 MB`（**-84.1%**） |

### 质量门禁结果

- `:app:verifyConfigArchitecture`：**PASSED**
- `:app:lintVitalAppRelease`：**PASSED**（`0 errors, 0 warnings`）
- `:app:testAppDebugUnitTest`：**329 个测试类 / 1,820 项单测一次全通（0 失败 / 0 错误 / 0 跳过）**
- R8 Release 实机运行（PMS110 & OPD2407）：**0 `AndroidRuntime:E` / ProGuard / R8 崩溃**

---

## 2. 真机同条件前后实测对比

### A. OPD2407 平板（Android 16，2800×2000 横屏，真实个人资料）

> 条件：电池温度 **21.4–22.8°C**，真实书库（4 本书 / **2,380 条书源** / 1,971 章），缓存章《大明：天天死谏，老朱都破防了》`第20章`，MixRead 开启，每项 **N=5 取中位数**，滚动沿用 R13 原版 **3 轮 × 8 次 250ms 交替上下滑** 口径。

| 指标（中位数） | R13 基线 (`verify`, 21.4–21.8°C) | R14 Debug (`verify`, 22.0–22.3°C) | R14 签名 R8 (`verify`, 22.3–22.6°C) | R14 签名 R8 (`speed-profile`, 22.7–22.8°C) | R14 R8 (`speed-profile`) vs R13 |
| --- | ---: | ---: | ---: | ---: | --- |
| **桌面冷启 → 书架 (`TotalTime`)** | 1,963 ms | 818 ms | 293 ms | **217 ms** | **-88.9%（9.05×）** |
| **直达正文冷启 `TotalTime`** | 566 ms | 825 ms *(真实首帧)* | 235 ms | **195 ms** | **-65.5%（2.90×）** |
| **冷启 → 阅读占位 (`phase=loading`)** | 1,016.59 ms | 980.48 ms | 321.16 ms | **270.40 ms** | **-73.4%（3.76×）** |
| **冷启 → 正文可读 (`phase=content`)** | 2,065.33 ms | 1,503.00 ms | 441.40 ms | **351.07 ms** | **-83.0%（5.88×）** |
| **同任务切回 (`topResumedActivity`)** | 302 ms (5/5 无损) | 316 ms (5/5) | 339 ms (5/5) | **310 ms** (5/5) | 5/5 进程/Activity/锚点一致 |
| **2800×2000 滚动 `gfxinfo`（3×8 次 250ms）** | 8.81% (43/488, 9 丢 Vsync), P50 15 / P90 21 / P95 40 / P99 69 ms | 6.12% (0 丢 Vsync), P50 16 / P90 18 / P95 19 / P99 38 ms | 2.99% (0 丢 Vsync), P50 13 / P90 17 / P95 19 / P99 25 ms | **2.23%** (12/538, **0 丢 Vsync**), **P50 13 / P90 16 / P95 19 / P99 24 ms** | **卡顿 -74.7%，P95 -52.5%，P99 -65.2%** |
| **2800×2000 分页 `gfxinfo`（1×16 次 200ms：R13 滑动 vs R14 覆盖）** | 9.66% (23/238), P50 16 / P90 26 / P95 30 / P99 38 ms | 6.90%, P50 15 / P90 18 / P95 20 / P99 53 ms | 5.64% (0 丢 Vsync), P50 13 / P90 16 / P95 18 / P99 21 ms | **2.64%** (7/265, **0 丢 Vsync**), **P50 12 / P90 14 / P95 18 / P99 29 ms** | **卡顿 -72.7%，P90 -46.2%，P95 -40.0%** |

### B. OnePlus PMS110 手机（Android 17，1080×2354 @ 120Hz）

> 条件：电池温度 **23.5–25.0°C**，离线多章样本《三国演义》（120 章），每项 **N=5 取中位数**。

| 指标（中位数） | R13 基线 (`verify`) | R14 Debug (`verify`) | R14 签名 R8 (`verify`) | R14 签名 R8 (`speed-profile`) | R14 R8 (`speed-profile`) vs R13 |
| --- | ---: | ---: | ---: | ---: | --- |
| **桌面冷启 → 书架 (`TotalTime`)** | 805 ms | 415 ms | 166 ms | **131 ms** | **-83.7%（6.15×）** |
| **直达正文冷启 `TotalTime`（混排开）** | 260 ms *(空隐私门控帧)* | 464 ms *(真实首帧)* | 136 ms | **114 ms** | **-56.2%（2.28×）** |
| **冷启 → 阅读占位 (`phase=loading`)** | 589.63 ms | 649.97 ms | 291.21 ms | **265.64 ms** | **-55.0%** |
| **冷启 → 正文可读 (`phase=content`，混排开)** | 1,059.46 ms | 1,135.59 ms | 326.45 ms | **290.33 ms** | **-72.6%（3.65×）** |
| **冷启 → 正文可读 (`phase=content`，混排关)** | 964.76 ms | 1,060.22 ms | 334.07 ms | — | **-65.4%（混排零额外耗时）** |
| **同任务切回 (`topResumedActivity`)** | 265 ms (5/5) | 261 ms (5/5) | 260 ms (5/5) | **267 ms** (5/5) | 5/5 进程/Activity/锚点一致 |
| **120Hz 分页（16 次跨章 `gfxinfo`）** | 5.83% (30/515), P50 8 / P95 16 / P99 26 ms | 3.35%, P50 6 / P95 13 / P99 24 ms | 1.72% (0 丢 Vsync), P50 5 / P95 11 / P99 21 ms | **1.19%** (9/757, **0 丢 Vsync**), **P50 5 / P90 6 / P95 8 / P99 13 ms** | **卡顿 -79.6%，P95 < 8.33ms** |
| **120Hz 滚动（16 次跨章 `gfxinfo`）** | 1.82% (16/878), P50 5 / P95 9 / P99 23 ms | 1.92%, P50 5 / P95 8 / P99 18 ms | 0.22% (2/909, 0 丢 Vsync), P50 5 / P95 5 / P99 12 ms | **0.11%** (1/908, **0 丢 Vsync, 0 慢 UI**), **P50/90/95 = 5 ms, P99 9 ms** | **卡顿 -94.0%，P95 = 5 ms** |
| **首次安装冷启引导 (`WelcomeActivity`)** | 1,087 ms | — | — | **147 ms** | **-86.5%（7.4×）** |

> 补充：OPD2407 升级前后通过 `run-as` 核验 `PRAGMA quick_check = ok`，4 本书精确章/位置指纹、`2,380` 条书源指纹（`027e9506...`）、1,971 章目录、`readConfig.json` 与 `mixread_settings.xml`（含原有 7 个学习中/待复习词）**逐字节一致**。

---

## 3. 五大重构主线与关键文件地图

1. **冷启动、加载流水线与 R8 裁剪**
   - 根因：R12 全量 AOT 仅提速 ~300ms，主因是同步主线程阻塞（`ShortCuts` IPC、`RhinoTopLevel`、`AppDatabase.onOpen` 18 SQL 扫 2,380 书源、`PrivateReadGate` 阻塞首帧、`Coroutine.async` 主线程跳板、`delay(80)`、836 文件 `listFiles()`、`beyondViewportPageCount = 4`、双 Compose 文件关联页）与 34 DEX 未裁剪调试包。
   - 关键文件：`App.kt`、`ReaderProvider.kt`、`modules/rhino/.../RhinoScriptEngine.kt`、`AppDatabase.kt`、`MainActivity.kt`、`MainNavGraph.kt`、`PrivateReadGate.kt`、`ReadBookLoadDelegate.kt`、`ReadBook.kt`、`ReadBookViewModel.kt`、`ContentProcessor.kt`、`FileAssociationActivity.kt`、`ReaderFirstFrame.kt`、`app/build.gradle.kts`、`app/proguard-rules.pro`。
2. **翻页物理连续性与 120Hz 零卡顿渲染**
   - 根因：覆盖（Cover=0）被静默改写为平移并从选择器隐藏；滚动模式开着 `textBottomJustify`、插全屏空白提示页、硬重置 `scrollOffset=0f`、顶栏冻结跳变；分页丢弃松手速度、单帧 `touchSlop` 误判取消、仿真中段翻转及 44.8MB GPU 回读；全屏 `.layerBackdrop` 常开（吃掉 16ms P50）、逐字 JNI `drawText`（~1,400 次/页）、绘制期分配 `Paint`/`measureText`/`Brush`、离屏层随分钟/电量失效。
   - 关键文件：`Book.kt`、`ReaderPageTransition.kt`、`PageCurlGeometry.kt`、`ReaderScrollState.kt`、`ReaderPage.kt`、`ReaderPageContentClip.kt`、`ReaderChapterBlockMeasurer.kt`、`ReaderPaginator.kt`、`LegacyReaderChapterPaginator.kt`、`ReaderPageNavigator.kt`、`ScrollPageDrawCache.kt`、`ReaderCanvasSurface.kt`、`ReadBookController.kt`、`ReadBookRouteScreen.kt`。
3. **MixRead 混排核心解耦与词包扩展**
   - 根因：单个 `level` 同时锁死难度与密度（1 档锁死四六级包 79%、小说日常包 76%）；双遍引号扫描、`Map<Word, Context>` 查找、全书 `contentKey` 拼入 `wordStates` 导致缓存失效。
   - 关键文件：`MixReadSettings.kt`、`MixReadRepository.kt`、`MixReadBackupSnapshot.kt`、`MixReadLexicon.kt`、`MixReadEngine.kt`、`MixReadChapterPlanner.kt`、`CuratedWords.kt`、`MixReadSpeech.kt`、`resources/mixread/{manifest,wordpacks,novel-daily,exam-practice}.json`。
   - 能力：彻底解耦 `densityLevel` / `difficultyMax` / 多选 `enabledPackIds`；保留全部 267 条既有词条 ID 并补全 267/267 IPA 音标；支持 schema v1/v2、BCP-47 语言对与 `<filesDir>/mixread/packs/*.json` 本机扩展包。
4. **非阻塞轻复习邀请与统一学习统计**
   - 根因：达标直接弹 160–300dp 阻塞式题卡、劫持返回键并自动播报；曝光跟踪放在 Compose `remember` 且未按视口重叠度加权；阅读统计与词汇/复习彻底割裂。
   - 关键文件：`MixReadPageTracker.kt`、`MixReadContract.kt`、`MixReadReviewPolicy.kt`、`MixReadViewModel.kt`、`MixReadScreen.kt`、`GetReadRecordOverviewUseCase.kt`、`ReadRecordOverviewViewModel.kt`、`ReadRecordOverviewScreen.kt`、`res/values*/strings_mixread.xml`。
   - 能力：单行非阻塞 `INVITED` 邀请条（忽略并继续读/翻 2 页或 12s 自动淡出，保留计时与记录）；即改即生效混读面板；统一 `学习` Tab（`LearningStatsHubScreen`）+ 阅读器顶栏一键进入并无损返回原处。
5. **首屏「一眼续读」、2 步发现与安静外壳**
   - 关键文件：`MainDestination.kt`、`MainScreen.kt`、`AppShellSettings.kt`、`FeatureSettingsRepositories.kt`、`BookshelfScreen.kt`、`MyScreen.kt`、`OnboardingScreen.kt`、`MixReadSampleBookImporter.kt`、`WelcomeActivity.kt`、`ReadSettingsRepository.kt`、`ReadBookMenuBar*.kt`、`ReadButtonConfigDelegate.kt`、`PageAnimConfigSheet.kt`、`GlobalThemePage.kt`、`ReaderMoreActionsSheet.kt`。
   - 能力：默认 3 Tab（**书架 / 学习 / 我的**，`beyondViewportPageCount = 0`，旧 Tab 可选保留）；书架置顶「继续阅读」主卡 + 空态一键试读《故乡》；1 页交互欢迎引导 2 步完成混排查词；单行实底顶栏 + 5 键带文字底栏（目录 / 混读 / 夜间 / 排版 / 听书）+ 恢复覆盖翻页选项与 3 列点击热区。

---

## 4. 硬性数据兼容契约（严禁破坏）

1. **包名与版本**：`applicationId = "io.mixread.reader"`，`namespace = "io.legado.app"`，后续版本 `versionCode >= 32649`。
2. **Room 数据库 (`databases/legado.db`, v131)**：65 张实体表 + `BookSourcePart` 视图。禁止对 `>= 10` 执行破坏性迁移；若新增字段/表须升至 `132+` 并附显式 `Migration` 或 `AutoMigration`，确保 `books`、`book_sources`（2,380 条）、`chapters`、`readRecord*`、`book_groups`、`bookmarks` 等完整无损。
3. **正文缓存与阅读位置**：保留 `<externalFiles>/book_cache/<sanitizedName.take(9)+md5_16(bookUrl)>/<"%05d-%s.nb".format(index, md5_16(title))>` 命名规则及 `books.durChapterIndex`/`durChapterPos`。
4. **MixRead 偏好与备份**：保留 `shared_prefs/mixread_settings.xml` 原有键并向后镜像写入 `level`/`domain`；`MixReadBackupSnapshot` **必须同时兼容 `version = 1`（严格旧版校验）与 `version = 2`（解耦字段 + `partialPageSeconds` + `dailyStats`）**。
5. **267 条词条 ID 不可变**：`CuratedWords` 153 条无前缀 ID + JSON 114 条 `<packId>:<entryId>`，若释义变更须分配新 ID，不可复用或改名。

---

## 5. 架构护栏与已知陷阱

- **`verifyConfigArchitecture` 棘轮**：
  - `ReadBookViewModel.kt` 行数上限 `<= 2,748`（当前 `2,747` 行，新增逻辑务必下沉至独立 Delegate/UseCase）；
  - `ReadBookController.kt` 中 `appDb.*Dao` 引用数精确等于 `3`（通过 Repository 访问）；
  - `MainNavGraph.kt` 中 DAO 引用数精确等于 `2`。
- **`LocalConfig.isFirstOpenApp` 是破坏性 getter**：首次读取会立刻写入 `firstOpen = false`，只读预判必须使用 `LocalConfig.getBoolean("firstOpen", true)`（R14 已在 `MainActivity.kt:371` 修复）。
- **R8 与 `ReaderFirstFrame`**：`proguard-rules.pro` 只裁剪 `Log.v/d`，保留 `Log.i`，以确保 Release 下 `setprop log.tag.ReaderFirstFrame INFO` 仍可用。
- **`projectVersionName` 正则约束**：`tools/package-android.py` 要求 `app/build.gradle.kts` 中 `val projectVersionName = "X.Y.Z"` 为纯数字三段式（后缀通过 `versionName` 拼接）。
- **Windows 跨盘 KSP 问题**：仓库与 `GRADLE_USER_HOME` 跨盘会导致 Glide KSP 失败，请保持同盘或同步镜像构建。
- **`appRelease` Baseline Profile 仍为上游旧档案**：`app/src/appRelease/generated/baselineProfiles/baseline-prof.txt` 仍源自上游 `io.legato.kazusa` 且不含 `mixread` 路径，后续有余力时是高杠杆优化点。

---

## 6. 内测后建议的高杠杆演进方向

1. **收集并按根因分诊内测反馈**：覆盖（Cover）/仿真/滚动跨章手感、长篇连续阅读发热与掉电、不同密度/难度/词包组合在网文与古文上的替换质量、非阻塞复习邀请的触发时机与文案克制度。
2. **生成 MixRead 专属 Baseline / Startup Profile**：将 `BaselineProfileGenerator.kt` 默认目标改为 `io.mixread.reader`，分离首屏启动路径与混排翻页热路径，进一步压缩首次安装后的冷启与 P99。
3. **长时阅读内存与功耗剖析**：补测 30 分钟连续翻页/滚动、后台保活与大书（>1000 章）跨章切换的 PSS/电池/帧率衰减。
4. **独立发布签名治理 & 词包扩容**：建立外置安全管理的内测/正式签名 Keystore，并按需扩充四六级、技术英语及未来第二语言词包（已有 schema v2 + BCP-47 基础，所有词包需核实来源与再分发许可）。
5. **可选结构瘦身**：评估继续剥离未使用的重量依赖（如 `material-icons-extended`、双 UI/图片库残留等）以进一步缩小安装包并缩短冷启。

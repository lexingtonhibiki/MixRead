# MixRead Android 使用说明

> **当前版本**：MixRead Android v3（`1.1.0-v3` / `versionCode = 32670`）  
> **许可协议**：源代码采用 **Mozilla Public License 2.0（`MPL-2.0`）**（详见 [LICENSE](../../LICENSE)，v3 已取代早期 v2 MIT 草案）；本文档遵循 **CC BY-SA 4.0**（详见 [../LICENSE-DOCS](../LICENSE-DOCS)）；第三方依赖与公版资产见 [THIRD-PARTY-NOTICES.md](../../THIRD-PARTY-NOTICES.md)。  
> **相关文档**：[v3 形式化架构](V3-FORMAL-ARCHITECTURE.md) · [FSRS-5 记忆与有限休眠](FSRS-MEMORY-MODEL.md) · [设计理念](DESIGN-PHILOSOPHY.md) · [复习机制](REVIEW-MECHANISM.md) · [词包规范](ANDROID-WORDPACKS.md) · [公开更新接口](UPDATE-API.md)

## 快速上手

1. 安装最新 **`arm64-v8a`** 正式版 APK（支持 Android 8.0 / API 26+，使用永久 RSA-4096 密钥签名，支持从 v2 原地覆盖无损升级，Room v1 零迁移保留全部阅读与学习进度）。
2. 首屏一步选择「我的词汇起点」（如四级/六级起点，可逆跳过基础阶噪音词），可直接点开内置《故乡》试读或进入书架。
3. **内置公版名著**（离线即开即读，共 341 章）：《故乡》《三国演义》《西游记》《红楼梦》。来源与署名见 [SOURCES.md](../../app/src/main/assets/mixread/SOURCES.md)。
4. **导入本地书与粘贴网址直读**：
   - 书架右上角支持导入本地 `TXT` / `EPUB`；
   - 支持**粘贴微信公众号文章（`mp.weixin.qq.com`）或公开网页链接直读**，自动抽取正文并清洗尾部广告脚本。
5. **书源与搜书**：「我的 → 书源与净化规则」支持导入兼容格式的书源 JSON 与小说站智能探测（`local-fixtures/` 下的测试书源不随仓库分发）；启用书源后点击书架右上角搜索图标并发流式搜书。

## 阅读与交互

- **8 态互斥覆盖层状态机（`ReaderOverlayFsm`）**：阅读器将干净阅读、顶底 HUD、查词卡、轻复习、阅读微收据、排版/目录/混排面板收敛为严格互斥的单一状态机，彻底消除多重弹层叠加冲突；安静的复习邀请条仅在干净阅读态浮出。
- **轻点空白正文 / 页眉页脚安全带**：唤出或关闭阅读 HUD 菜单。
- **左上角 `<`（HUD 展开时）或干净阅读态系统返回键**：直接退出阅读器回到书架；其它弹层展开时按系统返回键一键收起回到干净阅读态。
- **上下滑动（非滚动模式）**：可自定义 5 种动作，默认**上滑翻下一页、下滑添加/取消书签**（带阻尼回弹与触感反馈，右上角显示绯红书签丝带，无气泡弹窗）。
- **左手模式**：「排版护眼 → 手势与握持」支持点击热区镜像（左下一页 / 中菜单 / 右上一页）。
- **纯色温护眼**：「排版护眼」支持 `6500K → 2700K` 连续拖拽实时预览，仅调显示色温，**OLED 纯黑 `#000000` 保持严格纯黑**，不篡改系统亮度。
- **混排、查词与可选 BYOK AI 语境精讲**：
  - 4 档密度可调，支持轻斜体开关、6 阶核心词汇范围（`G1–G6`）+ 三大垂直领域词包（程序员技术文档 / 跨境电商 / 留学学术）严格并集，且切换字号/暂缓词条后通过锚点保真（`RelayoutAnchor`）锁定当前阅读偏移绝不跳回第 1 页。
  - 点击英文词展开底部查词卡（原句中文加粗原词、`54dp` 朗读按钮、初遇足迹与 FSRS-5 **「太简单 · 暂缓复现」**——进入 `30–365` 天有限休眠，到期自动以 Stage 2 裸读轻检苏醒；可在词库管理页按默认/分级/词长/字母/已暂缓一键「恢复出现」）。
  - **可选 BYOK「AI 语境精讲」**：默认完全关闭、零静默联网。在「设置 → AI 语境助手（可选 BYOK）」配置 OpenAI / DeepSeek / Gemini 或本机回环 Ollama 后，查词卡提供「AI 语境精讲」芯片，按上下文解析词义、语境细微差别与词源；所有远程请求强制先经本地 `PiiRedactor` 脱敏（屏蔽邮箱、手机号、银行卡号与密钥），并具备 128 条有界 LRU 缓存与断网自动回退离线能力。
  - 英语口音（`en-US` / `en-GB` 严格隔离）仅在 `zh → en` 模式下显示；导入日语等其他语言词包后自动隐藏。音频来源见 [pronunciation/README.md](../../app/src/main/assets/mixread/pronunciation/README.md)。

## 统一 FSRS-5 轻复习与「刷词卡片测试」

- 完整机制详见 [REVIEW-MECHANISM.md](REVIEW-MECHANISM.md) 与 [FSRS-MEMORY-MODEL.md](FSRS-MEMORY-MODEL.md)。
- **阅读内轻复习**：默认每 **30 分钟**有效前台静读（`10–60` 分钟可调、可关）在翻页边界浮出 `40dp` 书签丝带邀请，零惩罚跳过；深夜护眼（`<= 3500K`）自动静默并在退回书架时展示「今夜阅读小结」。
- **阅读微收据**：轻点任意空白、翻页、滑动、音量键或菜单入口即刻关闭，绝不阻塞阅读。
- **学习页刷词卡片测试**：完全自愿。底层统一使用 FSRS-5 幂律调度；左滑/点「← 没想起」或选错会原地揭晓释义与加粗原句，并最多在队尾追加 `1` 次组末补练（补练严格不洗白首错 FSRS 记录）；已熟词默认隐藏原句按需展开；顶栏提供「发音开 / 静音」独立开关。

## 数据隐私与更新

- 默认 100% 本地离线运行：书架、进度、书源、自定义词包与学习记录均保存在本机，无广告、无遥测上报、无隐蔽云同步；可选 AI 密钥仅存本机，远程请求必先本地 PII 脱敏。
- 同签名（永久 RSA-4096 公钥指纹 `c7f4e0ed…313b5a`）日常更新直接原地覆盖安装，100% 保留数据。
- 更新检查走公开清单 `docs/update/official.json`（回退公开 GitHub Releases API），详见 [UPDATE-API.md](UPDATE-API.md)。

## 构建与测试

使用 JDK 21、Android SDK `platforms;android-37.1` 与仓库自带 Gradle 包装器：

```powershell
.\gradlew.bat :core-mixread:test :core-source:testDebugUnitTest :core-reader:testDebugUnitTest :app:testDebugUnitTest
.\gradlew.bat :app:lintVitalRelease :app:assembleRelease
```

# MixRead Android 使用说明

> **当前版本**：MixRead Android v2（`1.0.5-v2` / `versionCode = 32666`，**MIT 开源许可**，详见 [LICENSE](../../LICENSE) 与 [THIRD-PARTY-NOTICES.md](../../THIRD-PARTY-NOTICES.md)）。
> **相关文档**：[设计理念](DESIGN-PHILOSOPHY.md) · [复习机制](REVIEW-MECHANISM.md) · [词包规范](ANDROID-WORDPACKS.md) · [公开更新接口](UPDATE-API.md) · [v2 检查点](V2-REWRITE-CHECKPOINT.md)

## 快速上手

1. 安装 `MixRead-Android-1.0.5-v2-arm64-v8a.apk`（仅 `arm64-v8a`，支持 Android 8.0+）。
2. 首屏一步选择「我的词汇起点」（如四级/六级起点，自动静音 `boy/girl` 等基础噪音词），可直接点开内置《故乡》试读或进入书架。
3. **内置公版名著**（离线即开即读，共 341 章）：《故乡》《三国演义》《西游记》《红楼梦》。来源与署名见 [SOURCES.md](../../app/src/main/assets/mixread/SOURCES.md)。
4. **导入本地书**：书架右上角导入按钮支持本地 `TXT` / `EPUB`。
5. **书源与搜书**：「我的 → 书源与净化规则」支持导入兼容格式的书源 JSON（`local-fixtures/` 下的测试书源不随仓库分发）；启用书源后点击书架右上角搜索图标并发流式搜书。

## 阅读与交互

- **轻点空白正文 / 页眉页脚安全带**：唤出或关闭阅读菜单。
- **左上角 `<` / 系统返回键（菜单展开时）**：直接退出阅读器回到书架。
- **上下滑动（非滚动模式）**：可自定义 5 种动作，默认**上滑翻下一页、下滑添加/取消书签**（带阻尼回弹与触感反馈，右上角显示绯红书签丝带，无气泡弹窗）。
- **左手模式**：「排版护眼 → 手势与握持」支持点击热区镜像（左下一页 / 中菜单 / 右上一页）。
- **纯色温护眼**：「排版护眼」支持 `6500K → 2700K` 连续拖拽实时预览，仅调显示色温，**OLED 纯黑 `#000000` 保持严格纯黑**，不篡改系统亮度。
- **混排与查词**：
  - 4 档密度可调，支持轻斜体（`-0.12f`）开关与 6 阶词汇范围（`G1–G6`）+ 多词包严格并集。
  - 点击英文词展开底部查词卡（原句中文加粗原词、`54dp` 朗读按钮、初遇足迹、「太简单 · 不再出现」静音）。
  - 英语口音（`en-US` / `en-GB` 隔离）仅在 `zh → en` 模式下显示；导入日语等其他语言词包后自动隐藏。音频来源见 [pronunciation/README.md](../../app/src/main/assets/mixread/pronunciation/README.md)。

## 轻复习与「刷词卡片测试」

- 完整机制详见 [REVIEW-MECHANISM.md](REVIEW-MECHANISM.md)。
- **阅读内轻复习**：默认每 **30 分钟**有效前台静读（`10–60` 分钟可调、可关）在翻页边界浮出 `40dp` 书签丝带邀请，零惩罚跳过；深夜护眼（`<= 3500K`）自动静默并在退回书架时展示「今夜阅读小结」。
- **阅读微收据**：轻点任意空白、翻页、音量键或菜单入口即刻关闭，绝不阻塞阅读。
- **学习页刷词卡片测试**：完全自愿。左滑/点「← 没想起」或选错会原地揭晓释义与加粗原句，并最多在队尾追加 `1` 次组末补练；已熟词默认隐藏原句按需展开；顶栏提供「发音开 / 静音」独立开关。

## 数据隐私与更新

- 书架、进度、书源、自定义词包与学习记录均保存在本机，无广告、无遥测上报、无云备份。
- 已移除冗余 ZIP 换机备份入口；同签名（永久 RSA-4096 公钥指纹 `c7f4e0ed…313b5a`）日常更新直接原地覆盖安装，100% 保留数据。
- 更新检查走公开清单 `docs/update/official.json`（回退公开 GitHub Releases API），详见 [UPDATE-API.md](UPDATE-API.md)。

## 构建与测试

使用 JDK 21、Android SDK `37.1` 与仓库自带 Gradle 包装器：

```powershell
.\gradlew.bat :core-mixread:test :core-source:testDebugUnitTest :core-reader:testDebugUnitTest :app:testDebugUnitTest
.\gradlew.bat :app:lintVitalRelease :app:assembleRelease
```

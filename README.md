# MixRead

**稀疏内嵌沉浸式阅读（Selective Inline Immersion）**：放弃容易让人「只看中文、跳过外文」的平行双语对照，在唯一的阅读主干流中只留下少量目标词并附上克制的小字注译——看中文小说或长文时，让高频目标词以低阻力、高复现的方式自然眼熟。

- **开源协议**：MIT License（[LICENSE](LICENSE)）· 第三方声明见 [THIRD-PARTY-NOTICES.md](THIRD-PARTY-NOTICES.md)
- **最新下载**：[GitHub Releases (`arm64-v8a`)](https://github.com/lexingtonhibiki/MixRead/releases/latest)
- **应用标识**：`io.mixread.reader`（Android 8.0 / API 26+）

---

## 一、下载与签名校验

请从 [Releases 页面](https://github.com/lexingtonhibiki/MixRead/releases/latest) 下载最新的 **`arm64-v8a`** APK 安装包。

| 校验项 | 值 |
| --- | --- |
| **目标架构** | `arm64-v8a` |
| **永久 RSA-4096 证书 SHA-256** | `c7f4e0edf08ca7efae0c8d26b4f3f4123fbb7b6f07388e836d8d442032313b5a` |

- 所有正式版均使用同一永久 RSA-4096 密钥签名，后续版本可直接原地覆盖升级（保留阅读进度、词库与书源）。
- 应用内更新会依次校验 `sizeBytes`、`SHA-256` 与系统 `GET_SIGNING_CERTIFICATES` 指纹。

### 公开更新 API（Update API）

无需额外分支，更新清单直接托管于 `main` 分支，并提供 GitHub Releases API 兜底：

- **主更新清单（`official` 通道）**：[`docs/update/official.json`](docs/update/official.json)
  - Raw 地址：`https://raw.githubusercontent.com/lexingtonhibiki/MixRead/main/docs/update/official.json`
- **兜底 Releases API**：`https://api.github.com/repos/lexingtonhibiki/MixRead/releases/latest`

字段规范、镜像前缀与 `versionCode` 单调递增校验见 [UPDATE-API.md](docs/mixread/UPDATE-API.md)。

---

## 二、核心特性

- **单一阅读主干流**：按密度档位与冷却窗口控制目标词出现频率，提供行内小字、脚手架淡出与原句语境锚定，不打断心流。
- **内置词库与多语言词包**：内置 **5,877 词、6 阶分级（`G1–G6`）** 核心词库（保留 267 个历史 ID 不可变契约），支持自定义词包导入导出（JSON v2 / CSV / TSV / TXT，兼容 BCP-47 语言对）。
- **离线发音与口音隔离**：内置 153 条核心离线 `en-US` 发音音频（基于 Public Domain LJ Speech 语音集合成），中→英支持 `en-US` / `en-GB` 切换并严格隔离音频回退。
- **纯显示色温护眼**：连续色温曲线（`6500K → 2700K`，Tanner Helland + D65 归一化），零修改系统亮度，OLED 纯黑 `#000000` 保持纯黑。
- **非阻塞轻复习与微收据**：默认 30 分钟轻邀请（可调/可关）、首答唯一决定调度、答错原地揭晓并最多 `+1` 次组末补练、渐进语境褪去。
- **本地离线优先**：内置 4 部维基文库公版名著（《故乡》《三国演义》《西游记》《红楼梦》共 341 章），支持本地 TXT / EPUB 导入；无任何统计 SDK 或隐藏遥测。

---

## 三、洁净室 4 模块架构

MixRead v2 采用严格零循环的 4 模块净室架构：**单 DEX、约 7 MB**，零 GPL-2.0 `:modules:rhino` 代码（脚本沙箱直接基于 MPL-2.0 `org.mozilla:rhino` 构建），零臃肿第三方 UI 框架。

```mermaid
flowchart LR
    coreMixread[":core-mixread (纯 JVM)<br/>5,877 词 / 6 阶 / CSR 自动机 / 复习引擎"]
    coreSource[":core-source (Android Lib)<br/>OkHttp / Jsoup / Rhino 沙箱 / 名著 / 本地书"]
    coreReader[":core-reader (Android Lib)<br/>120Hz 原生 Canvas / 排版 / 色温护眼 / TTS"]
    app[":app (Android App)<br/>Material 3 Compose / Room 8 表 / 更新器"]

    coreMixread --> coreReader
    coreMixread --> app
    coreSource --> app
    coreReader --> app
```

- **`:core-mixread`**：纯 Kotlin/JVM 零 Android 依赖；包含 CSR 扁平 Aho-Corasick、875 对 1:1 繁简镜像、线性栈式 ReDoS 防护、密度策略、四阶段衰减与复习调度。
- **`:core-source`**：网络与规则解析层（`OkHttp`、`Jsoup`、`JsoupXpath`、`JsonPath`、`Hutool Crypto`、受限 `org.mozilla:rhino` 沙箱）、纯 JDK `ZipFile` 本地书解析与 4 部公版名著加载器。
- **`:core-reader`**：零 Compose 原生硬件加速阅读视图（覆盖 / 平移 / 仿真 / 滚动 4 种翻页物理）、并发 3 章预加载流水线、亮度感知小字对比度与纯色温护眼。
- **`:app`**：精简 Material 3 界面、Room v1 精确 8 表、手动依赖注入容器与三重校验应用内更新器。

---

## 四、文档索引

| 文档 | 内容说明 |
| --- | --- |
| [DESIGN-PHILOSOPHY.md](docs/mixread/DESIGN-PHILOSOPHY.md) | 设计理念：双语对照悖论、五层第一性原理与双向阅读范式 |
| [REVIEW-MECHANISM.md](docs/mixread/REVIEW-MECHANISM.md) | 复习与巩固机制（第一性原理定稿） |
| [UPDATE-API.md](docs/mixread/UPDATE-API.md) | 公开更新清单 API、JSON Schema 与发版校验清单 |
| [R16-SOLUTION-DESIGN.md](docs/mixread/R16-SOLUTION-DESIGN.md) | R16 密度校准、6 阶词库分级与衰减方案设计 |
| [V2-REWRITE-CHECKPOINT.md](docs/mixread/V2-REWRITE-CHECKPOINT.md) | v2 四模块净室重构检查点、体量对比与质量门禁记录 |
| [ANDROID-USE.md](docs/mixread/ANDROID-USE.md) | Android 端使用指南 |
| [ANDROID-WORDPACKS.md](docs/mixread/ANDROID-WORDPACKS.md) | 词包结构规范（JSON v2 / CSV / TSV / TXT）与扩展说明 |
| [THIRD-PARTY-NOTICES.md](THIRD-PARTY-NOTICES.md) | 第三方依赖许可、公版名著来源与离线发音模型声明 |

---

## 五、本地构建与测试

环境要求：**JDK 21**、Android SDK **`platforms;android-37.1`** 与 **`build-tools;37.0.0`**。

运行全模块单元测试：

```bash
# Linux / macOS
./gradlew :core-mixread:test :core-source:testDebugUnitTest :core-reader:testDebugUnitTest :app:testDebugUnitTest

# Windows PowerShell
.\gradlew.bat :core-mixread:test :core-source:testDebugUnitTest :core-reader:testDebugUnitTest :app:testDebugUnitTest
```

构建签名 Release APK（密钥库与密码必须保存在仓库之外）：

```bash
./gradlew :app:assembleRelease -PenableAbiSplits=true \
  -PmixreadSigningProps=/path/to/signing.properties
```

---

## 六、后续路线图（v3 展望）

- 面向 **v3 形式化验证架构（Formal-Verification Architecture）** 演进：将核心匹配、边界守卫、冷却配额、四阶段衰减与复习调度等关键不变量抽离为可机检规范，配合属性测试与状态机验证持续降低回归风险。

---

## 七、许可证与免责声明

- **许可证**：MixRead 原创源代码遵循 [MIT License](LICENSE)。第三方库许可、内置公版文学资产与离线发音说明详见 [THIRD-PARTY-NOTICES.md](THIRD-PARTY-NOTICES.md)。
- **本地可配置阅读器声明**：
  1. MixRead 是一款运行于用户本地设备的可配置阅读与词汇辅助工具，默认仅内置公版文学作品、核心词库与离线发音资源，不运营内容服务器，不内置或分发任何第三方商业网站内容或解析规则。
  2. 用户自行导入或配置的第三方解析规则（书源）及所访问的外部网站内容，其合法性、准确性与版权责任均由用户与相应内容托管方承担；所有网络请求由用户设备直接发起。
  3. 本软件不采集、上传或存储用户的阅读正文、书架、浏览记录或词库数据。

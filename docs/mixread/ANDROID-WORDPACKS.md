# Android 词包

点正文中央，进入「混合阅读」。关着时点「开启混合阅读」即可应用当前档位。设置里的下划线例句可以试点，正文同样可以点词查义和发音。

- **小说核心（`core-novel`）**：包含既有内置词表（`CuratedWords` + [wordpacks.json](../../core-mixread/src/main/resources/mixread/wordpacks.json)）以及默认启用的高压缩核心扩展 [novel-core-ext.json.gz](../../core-mixread/src/main/resources/mixread/novel-core-ext.json.gz)（覆盖情绪、动作、对话、感官、环境、时间逻辑与现代都市高频词，L1/L2 充沛）。
- **小说日常（`novel-daily`）**：在默认词表上加常见物品和动作，例如「她拿出一把钥匙，打开了门。」。
- **四六级备考（`exam-practice`）**：在默认词表上加自编的常见备考词及小说语境。
- **题材高频（`novel-genre`）**：可选包 [novel-genre-ext.json.gz](../../core-mixread/src/main/resources/mixread/novel-genre-ext.json.gz)，包含玄幻/仙侠/古风与科幻/悬疑推理常用词，按需开启，避免日常文误伤。
- **技术术语（`technical`）**：软件与工程语境下的常见专业词汇。

既有 153 条 `CuratedWords` 词条配有随包美式英语离线音频（`assets/mixread/pronunciation/en-us/*.mp3`，`openFd()` 读取，必须保持未压缩 `STORED`）；其余词包新增词均使用设备英语/目标语言离线 TTS 发音，避免音频随词库线性膨胀。

## 给二开者

Android 通过 [manifest.json](../../core-mixread/src/main/resources/mixread/manifest.json) 发现全部内置词包（`core-mixread/src/main/resources/mixread/`，由 JVM `getResourceAsStream` 读取，支持无 `Context` 的纯单测）：

- `bundle: "base"`：随「小说核心」默认启用（`wordpacks.json`、`novel-core-ext.json.gz`）。
- `bundle: "optional"`：通过 `packId` 作为独立可选词包按需勾选（`novel-daily.json`、`exam-practice.json`、`novel-genre-ext.json.gz`）。
- 用户本机扩展包目录：`<filesDir>/mixread/packs/`（JSON v2，亦支持导入 CSV/TSV/TXT/`.gz`）。

同一个词条 ID（`CuratedWords` 为无前缀 ID；词包为 `<packId>:<entryId>`）供正文、词卡、学习进度和复习使用。**既有 267 条旧词条 ID 绝对不可改名或删除**；若语义发生变化，请为新义项分配新 ID。

### Schema 版本与字段契约

- `schemaVersion: 1`：严格限定 `zh` → `en`，`domain` 仅限 `general` / `technical`（保留向后兼容）。
- `schemaVersion: 2`：支持任意合法 BCP-47 `sourceLanguage` / `targetLanguage`（二者不可相同），`domain` 最长 48 字符，可选 `displayName` / `description` / `tags` 及可选替换规则 `rules`。
- 每条 `entries` 填写 `id`（`[a-z0-9][a-z0-9-]{0,47}`）、`source`、`target`、`meaning`、`partOfSpeech`、`level`（1–4）、`context` 及美式 IPA `phonetic`（内置英文词库强制非空）。
- 支持的语境模式：
  - `completed-action`（v1/v2）：用于 L3+ `短语`，检查叙述句前缀与末尾，避开条件/否定结构。
  - `anchored`（v1/v2）：需要 `before`、`after` 两组相邻锚点（各 1–16 项），每边至少命中一个。
  - `word-boundary`（v2）：默认通用高效模式，通过可选负向列表 `blockBefore` / `blockAfter` 拦截专名、固定搭配与歧义子串。
  - `noun`、`one-item`、`modifier`、`quality`、`manner`（v2）：对应结构化叙述语境守卫。

### 离线生成与压缩规范

- 扩展词库可读 TSV 源码置于仓库 APK 资源目录**之外**的 `tools/wordpack-sources/`（严禁放进 `app/src/main/resources/` 以免打进 APK）。
- 运行 `python tools/build-mixread-wordpacks.py` 会自动校验 267 条旧 ID 与旧词面零冲突、字段与 IPA 合规、确定性 `gzip -9` 输出（`mtime=0`）至 `core-mixread/src/main/resources/mixread/*.json.gz`、核对总压缩增量 ≤ 250 KB，并打印真实公有领域小说（《故乡》《红楼梦》《三国演义》《西游记》）覆盖率对照。
- 压缩包读取须走限量 `GZIPInputStream`（单包解压上限 2 MiB，防 zip bomb）。

引入外部考试词表或词典数据时，必须核对来源与再分发许可；本项目内置扩容词表为原创/通用高频常用词整理，无受限词典源。新增目标语言时须同时验证匹配规则、提示、发音语言（BCP-47 `targetLocale`）与复习记录隔离。

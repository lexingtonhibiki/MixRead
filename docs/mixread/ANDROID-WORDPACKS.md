# Android 词包

点正文中央，进入「混合阅读」。关着时点「开启混合阅读」即可应用当前档位。设置里的下划线例句可以试点，正文同样可以点词查义和发音。

- 「小说（默认）」适合低密度阅读，例如「她按下门铃，然后站到一旁。」中的 `doorbell`。三级开始替换部分叙事动作。
- 「小说日常」在默认词表上加常见物品和动作，例如「她拿出一把钥匙，打开了门。」。
- 「四六级备考」在默认词表上加自编的常见备考词及小说语境。
- 「技术」优先在技术语境识别术语。实际命中受原文、档位、保护词及语境约束。

新增词的发音使用设备英语离线语音。

## 给二开者

Android 从 [wordpacks.json](../android/legado-md3/app/src/main/resources/mixread/wordpacks.json) 读取默认扩展。两个可选扩展分别在 [novel-daily.json](../android/legado-md3/app/src/main/resources/mixread/novel-daily.json) 和 [exam-practice.json](../android/legado-md3/app/src/main/resources/mixread/exam-practice.json)。同一个词条 ID 供正文、词卡、学习进度和复习使用。修改词包后重新构建 APK，布局会按新的词包内容版本更新。保留词包 ID 和词条 ID 可以沿用旧学习记录。含义改了就为新义项分配新的 ID。

- 每个包填写 `schemaVersion`、`id`、`version`、`sourceLanguage`、`targetLanguage`、`domain` 和 `entries`。当前宿主支持 schema 1、中文 `zh` → 英文 `en`，词表分为 `general` 和 `technical`。
- 每条填写 `id`、`source`、`target`、`meaning`、`partOfSpeech`、`level`（1–4）和 `context`。如有音标可填 `phonetic`。存储用的词条 ID 是「包 ID:词条 ID」。
- `completed-action` 用于三级或更高档的通用动作短语。它会检查叙述句前缀和短语末尾，避开条件、否定等若干已知结构。例子和反例可以在 [MixReadContextGuardTest.kt](../android/legado-md3/app/src/test/java/io/legado/app/mixread/MixReadContextGuardTest.kt) 中补充。
- `anchored` 需要 `before`、`after` 两组相邻锚点，每边至少命中一个。可把标点放进 `after`。审核正反例时应包含专名、固定搭配和同形异义词。

引入考试大纲词表或牛津词典时，需要核对数据来源和再分发许可，逐条匹配中文义项并补充可用语境。通用词遇到歧义时应保留中文。支持新语言时要同时验证匹配规则、提示、发音语言和复习记录的隔离。当前词包随 APK 安装。

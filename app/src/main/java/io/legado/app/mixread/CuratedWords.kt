package io.legado.app.mixread

internal sealed interface NarrativeContext {
    data class Noun(
        val classifiers: List<String>,
        val anchors: List<String>,
        val location: Boolean,
        val afterModifier: Boolean,
    ) : NarrativeContext

    data object OneItem : NarrativeContext
    data class Modifier(val heads: List<String>) : NarrativeContext
    data object Quality : NarrativeContext
    data class Manner(val actions: List<String>) : NarrativeContext
    data object PastAction : NarrativeContext
    data class Anchored(val before: List<String>, val after: List<String>) : NarrativeContext
}

/** Offline vocabulary seeded from the prototype wordpacks, with guarded Android narrative entries. */
object CuratedWords {
    const val PACK_VERSION = "mixread-curated-android-0.3"

    private data class NarrativeEntry(val word: Word, val context: NarrativeContext)

    private fun noun(
        id: String, zh: String, en: String, phonetic: String, vararg classifiers: String,
        anchors: List<String> = emptyList(), location: Boolean = false, afterModifier: Boolean = true,
    ) = NarrativeEntry(
        Word(id, zh, en, "n.", zh, phonetic, 1, "general"),
        NarrativeContext.Noun(classifiers.asList(), anchors, location, afterModifier),
    )

    private fun item(id: String, zh: String, en: String, phonetic: String) =
        NarrativeEntry(Word(id, zh, en, "名词短语", zh, phonetic, 2, "general"), NarrativeContext.OneItem)

    private fun modifier(id: String, zh: String, en: String, phonetic: String, vararg heads: String) =
        NarrativeEntry(Word(id, zh, en, "adj.", zh, phonetic, 1, "general"), NarrativeContext.Modifier(heads.asList()))

    private fun quality(id: String, zh: String, en: String, phonetic: String) =
        NarrativeEntry(Word(id, zh, en, "adj.", zh, phonetic, 2, "general"), NarrativeContext.Quality)

    private fun manner(id: String, zh: String, en: String, phonetic: String, vararg actions: String) =
        NarrativeEntry(Word(id, zh, en, "adv.", zh, phonetic, 2, "general"), NarrativeContext.Manner(actions.asList()))

    private fun past(id: String, zh: String, en: String, phonetic: String) =
        NarrativeEntry(Word(id, zh, en, "短语", zh, phonetic, 3, "general"), NarrativeContext.PastAction)

    private val narrativeEntries = listOf(
        noun("kitchen", "厨房", "kitchen", "/ˈkɪtʃən/", "间", "个", anchors = listOf("进了", "走进", "回到"), location = true),
        noun("cabin", "船舱", "cabin", "/ˈkæbɪn/", "间", "个", anchors = listOf("吹进", "走进", "钻进", "回到"), location = true),
        noun("hallway", "走廊", "hallway", "/ˈhɔlweɪ/", "条", "段", anchors = listOf("穿过", "走过", "走进", "经过"), location = true),
        noun("staircase", "楼梯", "staircase", "/ˈsterkeɪs/", "段", "条", "处", anchors = listOf("走上", "走下", "走到", "沿着", "爬上", "登上"), location = true),
        noun("handrail", "扶手", "handrail", "/ˈhændreɪl/", "根", "段", anchors = listOf("抓住", "扶着", "握住", "抓紧", "观察"), location = true),
        noun("windowsill", "窗台", "windowsill", "/ˈwɪndoʊsɪl/", "个", "处", anchors = listOf("擦拭", "擦了", "查看", "靠近"), location = true),
        noun("window-frame", "窗框", "window frame", "/ˈwɪndoʊ freɪm/", "个", anchors = listOf("沿着", "擦拭", "擦了", "修理"), location = true),
        noun("doorframe", "门框", "doorframe", "/ˈdɔrfreɪm/", "个", anchors = listOf("沿着", "扶着", "抓住", "拍了拍", "摸了摸"), location = true),
        noun("threshold", "门槛", "threshold", "/ˈθreʃhoʊld/", anchors = listOf("跨过", "跨上", "迈过", "越过", "漫到", "绊在", "踩到", "坐在"), afterModifier = false),
        noun("latch", "门闩", "latch", "/lætʃ/", "根", "道", anchors = listOf("拉开", "插上", "拉上", "扣上", "拨开")),
        noun("bookshelf", "书架", "bookshelf", "/ˈbʊkʃelf/", "座", "排", "个", anchors = listOf("摆上", "擦拭", "靠近"), location = true),
        noun("drawer", "抽屉", "drawer", "/drɔr/", "个", "层", anchors = listOf("拉开", "打开", "关上", "合上", "推回"), location = true),
        noun("cupboard", "橱柜", "cupboard", "/ˈkʌbərd/", "个", "组", anchors = listOf("打开", "关上", "靠着"), location = true),
        noun("wardrobe", "衣柜", "wardrobe", "/ˈwɔrdroʊb/", "个", anchors = listOf("打开", "关上", "推开"), location = true),
        noun("storage-room", "储物室", "storage room", "/ˈstɔrɪdʒ rum/", "间", anchors = listOf("进入", "走进", "关在"), location = true),
        noun("warehouse", "仓库", "warehouse", "/ˈwerhaʊs/", "座", "间", "个", anchors = listOf("进入", "走进", "关在"), location = true),
        noun("furniture", "家具", "furniture", "/ˈfɜrnɪtʃər/", "件", "套", anchors = listOf("添置", "购置", "搬动", "搬运", "收拾")),
        noun("luggage", "行李", "luggage", "/ˈlʌɡɪdʒ/", "件", anchors = listOf("收拾", "收拾些", "托运", "整理", "提着", "搬运", "拿上")),
        noun("lantern", "灯笼", "lantern", "/ˈlæntərn/", "盏", "个", "排", anchors = listOf("挂着", "提着", "点亮", "取下")),
        noun("flashlight", "手电筒", "flashlight", "/ˈflæʃlaɪt/", "支", "把", "只", "个", anchors = listOf("打开", "关掉", "拿出", "掏出", "拿起", "举起")),
        noun("lampshade", "灯罩", "lampshade", "/ˈlæmpʃeɪd/", "个", "只", anchors = listOf("掀开", "取下", "罩上")),
        noun("felt-hat", "毡帽", "felt hat", "/felt hæt/", "顶", anchors = listOf("一顶小", "一顶破", "戴着小", "戴了顶", "戴着顶")),
        noun("round-face", "圆脸", "round face", "/raʊnd feɪs/", "张", anchors = listOf("长着", "胖乎乎的")),
        noun("scarf", "围巾", "scarf", "/skɑrf/", "条", "块", anchors = listOf("戴上", "围着", "摘下", "解开")),
        noun("gloves", "手套", "gloves", "/ɡlʌvz/", "双", "对", "副", anchors = listOf("戴着", "戴上", "脱下", "摘下", "摘掉"), afterModifier = false),
        noun("boots", "靴子", "boots", "/buts/", "双", "对", anchors = listOf("穿上", "换上", "脱下", "穿着"), afterModifier = false),
        noun("pocket", "口袋", "pocket", "/ˈpɑkɪt/", "个", anchors = listOf("外套", "裤子", "上衣", "衬衫", "伸进", "掏出"), location = true),
        noun("cuff", "袖口", "cuff", "/kʌf/", "个", anchors = listOf("卷起", "挽起", "用", "握住", "擦了擦"), location = true),
        noun("collar", "衣领", "collar", "/ˈkɑlər/", anchors = listOf("拉了拉", "竖起", "翻开", "拽住", "掀起"), location = true),
        noun("rope", "绳子", "rope", "/roʊp/", "根", "段", "截", anchors = listOf("抓住", "拉住", "握住", "松开", "解开")),
        noun("crack", "裂缝", "crack", "/kræk/", "条", "道", "处", anchors = listOf("填上", "封住", "补好", "发现"), location = true),
        noun("scratch", "划痕", "scratch", "/skrætʃ/", "条", "道", "处", anchors = listOf("刮出", "划出", "留下", "擦掉")),
        noun("footprint", "脚印", "footprint", "/ˈfʊtprɪnt/", "个", "枚", "串", anchors = listOf("留下", "循着", "顺着", "辨认", "跟着")),
        noun("stain", "污渍", "stain", "/steɪn/", "片", "块", "处", anchors = listOf("洗掉", "洗去", "擦去", "去掉", "擦掉")),
        noun("hinge", "铰链", "hinge", "/hɪndʒ/", "个", "枚", "副", anchors = listOf("拆下", "卸下", "修好", "装上", "打开")),
        noun("mailbox", "信箱", "mailbox", "/ˈmeɪlbɑks/", "只", "个", anchors = listOf("打开", "走向", "走到", "跑向"), location = true),
        noun("notebook", "笔记本", "notebook", "/ˈnoʊtbʊk/", "本", anchors = listOf("翻开", "合上", "写在", "记在", "手写的", "纸质"), afterModifier = false),
        noun("receipt", "收据", "receipt", "/rɪˈsit/", "张", "份", anchors = listOf("开了", "开出", "签了", "签好", "递过", "撕掉")),
        noun("ticket-stub", "票根", "ticket stub", "/ˈtɪkɪt stʌb/", "张", "枚", anchors = listOf("撕下", "留下", "夹着", "褪色")),
        noun("calendar", "日历", "calendar", "/ˈkæləndər/", "本", "张", "个", anchors = listOf("看了看", "翻到", "翻开", "挂着"), location = true),
        noun("dial", "表盘", "dial", "/ˈdaɪəl/", "个", "只", anchors = listOf("转动", "看向", "看着", "看了眼", "铜制"), location = true),
        noun("recording", "录音", "recording", "/rɪˈkɔrdɪŋ/", "段", "份", anchors = listOf("播放了", "播放", "听完", "重听", "听了"), location = true, afterModifier = false),
        noun("tape", "录音带", "tape", "/teɪp/", "盘", "卷", "盒", anchors = listOf("放入", "取出", "播放")),
        noun("paper", "纸张", "paper", "/ˈpeɪpər/", "摞", "叠", "沓", anchors = listOf("所有", "这些", "取出", "整理", "翻动", "取来的")),
        noun("texture", "纹理", "texture", "/ˈtekstʃər/", anchors = listOf("看清", "摸到", "表面的", "木头的", "布料的", "皮革的"), location = true),
        noun("wrinkles", "皱纹", "wrinkles", "/ˈrɪŋkəlz/", anchors = listOf("许多", "很多", "几道", "布满了", "布满", "长满了", "刻着许多", "密密的"), afterModifier = false),
        noun("beard", "胡子", "beard", "/bɪrd/", anchors = listOf("花白的", "下巴上的", "满脸的", "留着长", "满下巴的"), afterModifier = false),
        noun("shadow", "影子", "shadow", "/ˈʃædoʊ/", "道", "团", "个", anchors = listOf("投下", "投出", "形成", "看见", "看清", "盯着")),
        noun("reflection", "倒影", "reflection", "/rɪˈflekʃən/", "个", "道", anchors = listOf("投下", "看见", "看着", "映着"), location = true),
        noun("silhouette", "剪影", "silhouette", "/ˌsɪluˈet/", "幅", "道", "个", anchors = listOf("映出", "映着", "勾勒出", "看见")),
        noun("mist", "薄雾", "mist", "/mɪst/", "层", "片", "团", anchors = listOf("浮着", "飘着", "笼罩着", "笼着"), location = true),
        noun("breeze", "微风", "breeze", "/briz/", "阵", "缕", anchors = listOf("吹来", "拂过", "迎着", "伴着"), location = true),
        noun("rainwater", "雨水", "rainwater", "/ˈreɪnwɔtər/", anchors = listOf("接住", "积了", "积着", "存着", "收集", "清澈的", "盛着")),
        noun("puddle", "水坑", "puddle", "/ˈpʌdəl/", "个", "处", "片", anchors = listOf("跨过", "踩过", "踩进", "踏进", "绕过"), location = true),
        noun("moonlight", "月光", "moonlight", "/ˈmunlaɪt/", "束", "缕", "片", anchors = listOf("借着", "映着", "洒下", "借助"), location = true),
        noun("soil", "泥土", "soil", "/sɔɪl/", "层", "堆", "块", anchors = listOf("松软的", "挖开", "刨开", "湿润的", "散落的"), location = true),
        noun("tide", "潮水", "tide", "/taɪd/", anchors = listOf("上涨的", "退去的", "涌来的", "等到", "海边的")),
        noun("seashells", "贝壳", "seashells", "/ˈsiʃelz/", anchors = listOf("许多", "好些", "不少", "一堆", "一包", "几片", "几枚", "几只", "五色的", "各色的"), afterModifier = false),

        item("a-coat", "一件外套", "a coat", "/ə koʊt/"),
        item("a-blanket", "一条毯子", "a blanket", "/ə ˈblæŋkɪt/"),
        item("a-chair", "一把椅子", "a chair", "/ə tʃer/"),
        item("an-umbrella", "一把雨伞", "an umbrella", "/ən ʌmˈbrelə/"),
        item("a-key", "一把钥匙", "a key", "/ə ki/"),
        item("a-photo", "一张照片", "a photo", "/ə ˈfoʊtoʊ/"),
        item("a-teacup", "一只茶杯", "a teacup", "/ə ˈtikʌp/"),
        item("a-pillow", "一个枕头", "a pillow", "/ə ˈpɪloʊ/"),
        item("a-cardboard-box", "一个纸箱", "a cardboard box", "/ə ˈkɑrdbɔrd bɑks/"),

        modifier("dim", "昏暗的", "dim", "/dɪm/", "灯光", "光线", "房间", "楼道", "走廊", "客厅", "屋子", "街道", "巷子"),
        modifier("damp", "潮湿的", "damp", "/dæmp/", "纸", "纸页", "纸张", "空气", "角落", "地面", "衣服", "泥土", "墙面", "房间"),
        modifier("fragile", "脆弱的", "fragile", "/ˈfrædʒəl/", "纸张", "纸页", "玻璃", "器皿", "结构", "零件", "外壳", "薄膜"),
        modifier("sharp", "尖锐的", "sharp", "/ʃɑrp/", "碎石", "石片", "刀尖", "刀刃", "棱角", "金属片", "响声", "声音", "叫声"),
        modifier("rusty", "生锈的", "rusty", "/ˈrʌsti/", "铁门", "铁链", "铁锁", "钥匙", "螺丝", "钢管", "铁钉", "门轴", "锁头", "刀片"),
        modifier("loose", "松动的", "loose", "/lus/", "螺丝", "钉子", "石砖", "木板", "地板", "把手", "石块", "门轴", "牙齿"),
        modifier("steep", "陡峭的", "steep", "/stip/", "山坡", "台阶", "山路", "坡道", "斜坡", "悬崖", "山崖"),
        modifier("moist", "湿润的", "moist", "/mɔɪst/", "泥土", "土壤", "空气", "嘴唇", "指尖", "手心", "眼眶"),
        modifier("blurry", "模糊的", "blurry", "/ˈblɜri/", "照片", "影像", "字迹", "轮廓", "倒影", "画面", "景象", "灯影", "风景"),
        modifier("vague", "含糊的", "vague", "/veɪɡ/", "回答", "答复", "表述", "说法", "解释", "印象", "描述", "记忆", "措辞", "定义", "条件"),
        modifier("vivid", "生动的", "vivid", "/ˈvɪvɪd/", "故事", "描写", "描述", "画面", "记忆", "例子", "比喻", "形象", "细节"),
        modifier("stiff", "僵硬的", "stiff", "/stɪf/", "手指", "手臂", "脖子", "肩膀", "动作", "姿势", "四肢", "身体", "笑容", "表情"),
        modifier("unfamiliar", "陌生的", "unfamiliar", "/ˌʌnfəˈmɪljər/", "地方", "街道", "声音", "面孔", "气味", "城市", "环境", "文字", "语言", "身影"),
        modifier("foggy", "雾蒙蒙的", "foggy", "/ˈfɑɡi/", "街道", "街景", "山谷", "河面", "清晨", "早晨", "天空"),

        quality("fierce", "凶猛", "fierce", "/fɪrs/"),
        quality("awkward", "尴尬", "awkward", "/ˈɔkwərd/"),
        quality("uneasy", "不安", "uneasy", "/ʌnˈizi/"),
        quality("exhausted", "疲惫", "exhausted", "/ɪɡˈzɔstɪd/"),
        quality("reluctant", "不情愿", "reluctant", "/rɪˈlʌktənt/"),
        quality("curious", "好奇", "curious", "/ˈkjʊriəs/"),
        quality("shy", "害羞", "shy", "/ʃaɪ/"),
        quality("spacious", "宽敞", "spacious", "/ˈspeɪʃəs/"),

        manner("quietly", "悄悄地", "quietly", "/ˈkwaɪətli/", "走", "溜", "推", "拉", "打开", "关上", "靠近", "离开", "躲", "进", "退", "说", "问", "传", "递"),
        manner("gently", "轻轻地", "gently", "/ˈdʒentli/", "走", "敲", "推", "拍", "碰", "按", "放", "递", "抚", "拉", "摸", "掀", "捏", "吹", "摇"),
        manner("carefully", "仔细地", "carefully", "/ˈkerfəli/", "看", "读", "听", "擦", "擦拭", "确认", "核对", "检查", "观察", "收", "翻", "辨认", "整理", "放"),
        manner("slowly", "慢慢地", "slowly", "/ˈsloʊli/", "走", "转", "抬", "起", "爬", "退", "停", "靠近", "离开", "前进", "拉", "推", "升", "落", "坐", "喝"),
        manner("hurriedly", "匆匆地", "hurriedly", "/ˈhɜridli/", "走", "跑", "赶", "离开", "跨", "穿", "塞", "收", "合", "推", "吃", "离去"),
        manner("silently", "默默地", "silently", "/ˈsaɪləntli/", "站", "坐", "走", "看", "听", "收拾", "收起", "忍受", "等待", "盯", "退", "离开"),
        manner("suddenly", "忽然", "suddenly", "/ˈsʌdənli/", "看见", "听见", "听到", "想起", "想到", "发现", "问道", "问起", "停下", "响起", "转身", "闪出", "笑了", "哭了", "明白", "意识到", "意识到了"),
        manner("abruptly", "猛地", "abruptly", "/əˈbrʌptli/", "停下", "停住", "转身", "回头", "站起", "坐起", "抬头", "推开", "拉开"),

        past("nodded", "点了点头", "nodded", "/ˈnɑdɪd/"),
        past("frowned", "皱了皱眉", "frowned", "/fraʊnd/"),
        past("sighed", "叹了口气", "sighed", "/saɪd/"),
        past("paused", "停顿了一下", "paused briefly", "/pɔzd ˈbrifli/"),
        past("paused-in-surprise", "愣了一下", "paused in surprise", "/pɔzd ɪn sərˈpraɪz/"),
        past("step-back", "后退了一步", "took a step back", "/tʊk ə step bæk/"),
        past("knocked-twice", "敲了两下门", "knocked twice on the door", "/nɑkt twaɪs ɑn ðə dɔr/"),
        past("glanced-back", "回头看了一眼", "glanced back", "/ɡlænst bæk/"),
        past("gasped", "倒吸了一口气", "gasped", "/ɡæspt/"),
    )

    internal val narrativeContexts = narrativeEntries.associate { it.word to it.context }

    val entries: List<Word> = listOf(
        Word("hesitation", "迟疑", "hesitation", "n.", "迟疑", "/ˌhezɪˈteɪʃən/", 1, "general"),
        Word("cautiously", "小心翼翼", "with caution", "短语", "小心翼翼", "", 1, "general"),
        Word("silent", "寂静", "silence", "n.", "寂静", "/ˈsaɪləns/", 1, "general"),
        Word("trace", "痕迹", "trace", "n.", "痕迹", "/treɪs/", 1, "general"),
        Word("familiar", "熟悉的", "familiar", "adj.", "熟悉的", "/fəˈmɪljər/", 1, "general"),
        Word("faint", "微弱的", "faint", "adj.", "微弱的", "/feɪnt/", 1, "general"),
        Word("steady", "平稳的", "steady", "adj.", "平稳的", "/ˈstedi/", 1, "general"),
        Word("narrow", "狭窄的", "narrow", "adj.", "狭窄的", "/ˈnæroʊ/", 1, "general"),
        Word("dust", "灰尘", "dust", "n.", "灰尘", "/dʌst/", 1, "general"),
        Word("clue", "线索", "clue", "n.", "线索", "/kluː/", 1, "general"),
        Word("patient", "耐心", "patience", "n.", "耐心；忍耐力", "/ˈpeɪʃəns/", 1, "general"),
        Word("relief", "松了口气", "breathed a sigh of relief", "短语", "松了口气", "", 2, "general"),
        Word("gradually", "渐渐", "gradually", "adv.", "渐渐", "/ˈɡrædʒuəli/", 2, "general"),
        Word("observe", "观察", "observe", "v.", "观察", "/əbˈzɜrv/", 2, "general"),
        Word("confirm", "确认", "confirm", "v.", "确认", "/kənˈfɜrm/", 2, "general"),
        Word("temporary", "临时的", "temporary", "adj.", "临时的", "/ˈtempəˌreri/", 2, "general"),
        Word("hidden", "隐藏的", "hidden", "adj.", "隐藏的", "/ˈhɪdən/", 2, "general"),
        Word("approach", "靠近", "approach", "v.", "靠近", "/əˈproʊtʃ/", 2, "general"),
        Word("restore", "恢复", "restore", "v.", "恢复", "/rɪˈstɔr/", 2, "general"),
        Word("incomplete", "不完整的", "incomplete", "adj.", "不完整的", "/ˌɪnkəmˈplit/", 2, "general"),
        Word("atlast", "终于明白了", "finally understood", "短语", "终于明白了", "", 3, "general"),
        Word("runout", "耗尽了", "ran out of", "短语", "耗尽了", "", 3, "general"),
        Word("giveup", "放弃了", "gave up", "短语", "放弃了", "", 3, "general"),
        Word("inorder", "井然有序", "in order", "短语", "井然有序", "", 3, "general"),
        Word("unexpected", "出乎意料", "unexpected", "adj.", "出乎意料", "/ˌʌnɪkˈspektɪd/", 3, "general"),
        Word("intact", "完好无损", "intact", "adj.", "完好无损", "/ɪnˈtækt/", 3, "general"),
        Word("depend", "取决于", "depends on", "短语", "取决于", "", 3, "general"),
        Word("calm", "别着急。", "Take your time.", "句子", "别着急。", "", 4, "general"),
        Word("ready", "一切都准备好了。", "Everything is ready.", "句子", "一切都准备好了。", "", 4, "general"),
        Word("queue", "队列", "queue", "n.", "队列", "", 1, "technical"),
        Word("recursion", "递归", "recursion", "n.", "递归", "", 1, "technical"),
        Word("pointer", "指针", "pointer", "n.", "指针", "", 1, "technical"),
        Word("cache", "缓存", "cache", "n.", "缓存", "", 1, "technical"),
        Word("thread", "线程", "thread", "n.", "线程", "", 2, "technical"),
        Word("dependency", "依赖项", "dependency", "n.", "依赖项", "", 2, "technical"),
        Word("callback", "回调函数", "callback", "n.", "回调函数", "", 3, "technical"),
        Word("immutable", "不可变的", "immutable", "adj.", "不可变的", "", 3, "technical"),
        Word("fallback", "回退方案", "fallback", "n.", "回退方案", "", 3, "technical"),
        Word("timeout", "超时", "timeout", "n.", "超时", "", 2, "technical"),
        Word("bitter-cold", "严寒", "bitter cold", "短语", "严寒；刺骨的寒冷", "/ˈbɪtər koʊld/", 1, "general"),
        Word("bleak", "萧索的", "bleak", "adj.", "萧索的；荒凉的", "/blik/", 1, "general"),
        Word("envelope", "信封", "envelope", "n.", "信封", "/ˈenvəloʊp/", 1, "general"),
        Word("counter", "柜台", "counter", "n.", "柜台", "/ˈkaʊntər/", 1, "general"),
        Word("footsteps", "脚步声", "footsteps", "n.", "脚步声", "/ˈfʊtsteps/", 1, "general"),
        Word("handwriting", "字迹", "handwriting", "n.", "手写的字迹", "/ˈhændˌraɪtɪŋ/", 1, "general"),
        Word("faded", "褪色的", "faded", "adj.", "褪色的", "/ˈfeɪdɪd/", 1, "general"),
        Word("stayed-silent", "沉默了一会儿", "stayed silent for a moment", "短语", "沉默了一会儿", "/steɪd ˈsaɪlənt fər ə ˈmoʊmənt/", 2, "general"),
    ) + narrativeEntries.map { it.word }
}

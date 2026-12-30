package io.mixread.core.engine

import io.mixread.core.model.MixReadRule
import io.mixread.core.model.MixReadRuleOrigin

/**
 * Lightweight O(N) Chinese fixed-expression, everyday-compound, and classical courtesy/personal-name shield.
 *
 * Uses a single lazily compiled flat CSR [MixReadCompiledMatcher] for idioms & lexicalized compounds
 * (e.g. `说不出口`, `小心翼翼`, `水平`, `出口`, `出手`, `出面`, `长生不老`, `天长地久`, `山水`, `风雨`)
 * plus an O(N) zero-allocation scanner for classical Chinese courtesy/personal name patterns
 * (`字[一-龥]{1,2}` / `名[一-龥]{1,2}`, e.g. `字长生`, `字云长`, `字玄德`, `名羽`).
 *
 * Core invariant: callers MUST only suppress matches strictly shorter than an enclosing
 * shield span (`shieldStart <= start && end <= shieldEnd && (end - start) < (shieldEnd - shieldStart)`),
 * so explicit rules targeting the whole compound or expression (e.g. `出口 -> exit`, `说不出口 -> hard to say`)
 * keep matching cleanly while split fragments (e.g. `水` inside `水平`, `长生` inside `字长生`) are blocked.
 */
object MixReadCompoundShield {
    private val PHRASES: Array<String> = arrayOf(
        // 3-4 character idioms & verb-complement expressions
        "说不出口", "讲不出口", "吐不出口", "开不了口", "难以出口", "脱口而出", "破口大骂",
        "口是心非", "哑口无言", "说不出话", "听不进去", "看不下去", "想不明白", "说不清楚",
        "搞不清楚", "分不清楚", "拿不定主意", "不由自主", "不可思议", "迫不及待", "情不自禁",
        "理所当然", "不知所措", "毫不在意", "毫不犹豫", "实事求是", "大惊小怪", "半信半疑",
        "一模一样", "千奇百怪", "小心翼翼", "格格不入", "一干二净", "无影无踪", "不知不觉",
        "莫名其妙", "理直气壮", "不以为然", "自言自语", "全神贯注", "目不转睛", "哭笑不得",
        "一举一动", "一举两得", "大吃一惊", "不约而同", "不由分说", "顺理成章", "名副其实",
        "一清二楚", "无济于事", "无动于衷", "无可奈何", "天翻地覆", "惊天动地", "恍然大悟",
        "不计其数", "应有尽有", "显而易见", "前所未有", "微不足道", "一目了然", "不甘示弱",
        "一如既往", "意想不到", "出乎意料", "出人意料", "千钧一发", "势不可挡", "不屈不挠",
        "同归于尽", "斩钉截铁", "心灰意冷", "欣喜若狂", "提心吊胆", "忐忑不安", "瞠目结舌",
        "面面相觑", "手足无措", "无能为力", "雪中送炭", "落井下石", "半途而废", "事半功倍",
        "水落石出", "真相大白", "一网打尽", "卷土重来", "东山再起", "孤注一掷", "破釜沉舟",
        "背水一战", "声东击西", "防不胜防", "一筹莫展", "走投无路", "绝处逢生", "死里逃生",
        "化险为夷", "转危为安", "九死一生", "千辛万苦", "日夜兼程", "马不停蹄", "全力以赴",
        "筋疲力尽", "精疲力竭", "气喘吁吁", "咬牙切齿", "怒火中烧", "暴跳如雷", "气急败坏",
        "痛不欲生", "悲痛欲绝", "泪流满面", "泣不成声", "喜出望外", "眉开眼笑", "兴高采烈",
        "得意洋洋", "受宠若惊", "垂头丧气", "魂不守舍", "心不在焉", "坐立不安", "心急如焚",
        "如坐针毡", "望眼欲穿", "拭目以待", "严阵以待", "一触即发", "刻不容缓", "迫在眉睫",
        "燃眉之急", "当务之急", "十万火急", "无话可说", "一言难尽", "一本正经", "画蛇添足",
        "实话实说", "心神不宁", "无精打采", "灰心丧气", "不言而喻", "言外之意",
        // Split-prone 4-character idioms
        "长生不老", "天长地久", "山清水秀", "山穷水尽", "跋山涉水", "游山玩水", "高山流水",
        "细水长流", "杯水车薪", "如鱼得水", "顺水推舟", "水深火热", "水泄不通", "水土不服",
        "滴水不漏", "车水马龙", "落花流水", "行云流水", "风雨无阻", "风雨同舟", "风调雨顺",
        "风和日丽", "风平浪静", "风起云涌", "风餐露宿", "风吹草动", "风尘仆仆", "风驰电掣",
        "狂风暴雨", "腥风血雨", "满城风雨", "呼风唤雨", "暴风骤雨", "和风细雨", "出口成章",
        "出口伤人", "出口成脏", "矢口否认", "信口开河", "口若悬河", "守口如瓶", "缄口不言",
        "绝口不提", "赞不绝口", "异口同声", "出手不凡", "出手阔绰", "袖手旁观", "束手无策",
        "束手就擒", "手忙脚乱", "手舞足蹈", "手到擒来", "得心应手", "措手不及", "爱不释手",
        "白手起家", "赤手空拳", "大打出手", "举手之劳", "面红耳赤", "面不改色", "面目全非",
        "面如土色", "面面俱到", "网开一面", "独当一面", "四面八方", "四面楚歌", "素未谋面",
        "洗心革面", "改头换面", "满面春风", "春风满面", "语重心长", "意味深长", "来日方长",
        "源远流长", "地老天荒", "天经地义", "天涯海角", "天南地北", "天罗地网", "天马行空",
        "天衣无缝", "天壤之别", "欢天喜地", "冰天雪地", "昏天黑地", "铺天盖地", "改天换地",
        "翻天覆地", "脚踏实地", "出生入死", "起死回生", "贪生怕死", "舍生忘死", "同生共死",
        "劫后余生", "无中生有", "栩栩如生",
        // Everyday 2-character lexicalized compounds (guard 1-char splits while allowing 2-char rules)
        "水平", "出口", "出手", "出面", "山水", "风雨",
        "水果", "水准", "水手", "水晶", "水泥", "水墨", "水银", "水军", "水货", "水土",
        "风水", "薪水", "香水", "墨水", "汗水", "泪水", "露水", "药水", "胶水", "污水",
        "洪水", "泉水", "海水", "河水", "湖水", "江水", "溪水", "雨水", "雪水", "冰水",
        "开水", "冷水", "热水", "温水", "淡水", "盐水", "糖水", "汽水", "酒水", "缩水",
        "放水", "潜水", "跳水", "落水", "排水", "供水", "缺水", "停水",
        "出发", "出现", "出来", "出去", "出门", "出事", "出色", "出身", "出生", "出众",
        "出奇", "出神", "出气", "出汗", "出血", "出卖", "出差", "出局", "出名", "出彩",
        "出格", "出头", "出丑", "出路", "出息", "出境", "出国", "出院", "出征", "出山", "出马",
        "入口", "门口", "窗口", "路口", "借口", "胃口", "口味", "口气", "口吻", "口碑",
        "口才", "口令", "口号", "口音", "口语", "口径", "口岸", "口袋",
        "手套", "手机", "手段", "手法", "手续", "手艺", "手腕", "手脚", "手心", "手背",
        "手掌", "手指", "手臂", "手下", "手头", "手气", "手势", "手工", "手稿", "手册",
        "手术", "助手", "对手", "高手", "新手", "老手", "杀手", "凶手", "帮手", "猎手",
        "棋手", "歌手", "选手", "骑手", "舵手", "枪手", "推手", "黑手", "分手", "握手",
        "牵手", "举手", "招手", "挥手", "摆手", "拍手", "插手", "联手", "携手", "顺手",
        "随手", "动手", "入手", "着手", "收手", "住手", "放手", "松手", "失手", "得手", "棘手", "拿手",
        "面子", "面貌", "面容", "面孔", "面具", "面纱", "面色", "面向", "面对", "面临",
        "面积", "面谈", "面试", "面熟", "面粉", "面条", "面包", "表面", "里面", "外面",
        "上面", "下面", "前面", "后面", "正面", "反面", "侧面", "背面", "对面", "迎面",
        "当面", "片面", "全面", "体面", "局面", "场面", "画面", "界面", "版面", "封面",
        "桌面", "地面", "墙面", "水面", "海面", "路面", "店面", "门面", "世面", "情面", "脸面",
        "山河", "山川", "山谷", "山峰", "山坡", "山顶", "山脚", "山腰", "山路", "山洞",
        "山林", "山村", "山寨", "山庄", "火山", "冰山", "假山", "靠山", "江山", "高山", "深山", "荒山", "青山",
        "风景", "风光", "风格", "风度", "风采", "风姿", "风韵", "风情", "风俗", "风尚",
        "风气", "风潮", "风波", "风浪", "风声", "风向", "风口", "风头", "风险", "风范",
        "风骨", "风雅", "风趣", "风流", "风尘", "风沙", "风雪", "风暴", "风霜", "风云",
        "风雷", "风车", "风筝", "风扇", "风衣", "风味", "台风", "飓风", "微风", "清风",
        "寒风", "冷风", "暖风", "春风", "秋风", "北风", "南风", "东风", "西风", "狂风", "旋风", "威风", "顺风", "逆风",
        "雨滴", "雨点", "雨丝", "雨幕", "雨伞", "雨衣", "雨季", "暴雨", "大雨", "小雨",
        "细雨", "阵雨", "雷雨", "骤雨", "春雨", "秋雨", "梅雨", "烟雨",
        "长生", "生长", "成长", "生活", "生命", "生存", "生产", "生意", "生动", "生疏",
        "生气", "生病", "生死", "生平", "生涯", "生机", "生态", "生物", "生理", "生日",
        "学生", "先生", "医生", "人生", "一生", "半生", "余生", "终生", "平生", "此生",
        "今生", "前生", "来生", "天生", "野生", "陌生", "新生", "重生", "发生", "产生",
        "诞生", "逃生", "求生", "谋生", "养生", "卫生", "男生", "女生", "书生", "众生", "苍生", "民生",
        "天地", "天下", "天空", "天气", "天堂", "天真", "天才", "天分", "天赋", "天性",
        "天然", "天灾", "天命", "天意", "天机", "天涯", "天边", "天际", "天色", "天亮",
        "天黑", "天明", "明天", "今天", "昨天", "每天", "整天", "半天", "白天", "春天",
        "夏天", "秋天", "冬天", "晴天", "阴天", "雨天", "雪天", "蓝天", "苍天", "上天", "老天",
    )

    private val matcher: MixReadCompiledMatcher by lazy(LazyThreadSafetyMode.PUBLICATION) {
        val uniquePhrases = PHRASES.distinct()
        val rules = Array(uniquePhrases.size) { i ->
            val phrase = uniquePhrases[i]
            MixReadRule(
                id = "shield:$i",
                source = phrase,
                target = phrase,
                origin = MixReadRuleOrigin.BUILTIN,
                level = 1,
                tier = 1,
                unconstrained = true,
            )
        }
        MixReadCompiledMatcher(rules)
    }

    /**
     * Scans [normalizedText] once in O(N + Z) and returns packed `(start shl 32) or (end and 0xFFFFFFFFL)`
     * spans to avoid allocating `IntRange` objects.
     */
    fun findShieldSpans(normalizedText: String): LongArray {
        if (normalizedText.length < 2) return EMPTY_SPANS
        val compiled = matcher
        var buffer: LongArray? = null
        var count = 0

        fun appendSpan(start: Int, end: Int) {
            val packed = (start.toLong() shl 32) or (end.toLong() and 0xFFFFFFFFL)
            var arr = buffer
            if (arr == null) {
                arr = LongArray(8)
                buffer = arr
            } else if (count == arr.size) {
                arr = arr.copyOf(arr.size * 2)
                buffer = arr
            }
            arr[count++] = packed
        }

        compiled.scan(
            rawText = normalizedText,
            normalizedText = normalizedText,
            rangeStart = 0,
            rangeEnd = normalizedText.length,
            blocked = BooleanArray(normalizedText.length),
        ) { start, end, _ ->
            appendSpan(start, end)
        }

        scanClassicalNameSpans(normalizedText) { start, end ->
            appendSpan(start, end)
        }

        val result = buffer ?: return EMPTY_SPANS
        return if (count == result.size) result else result.copyOf(count)
    }

    /**
     * Returns `true` iff `[start, end)` is strictly shorter than an enclosing shield span.
     */
    fun isStrictlyInsideShield(spans: LongArray, start: Int, end: Int): Boolean {
        val matchLen = end - start
        for (i in spans.indices) {
            val packed = spans[i]
            val sStart = (packed ushr 32).toInt()
            val sEnd = packed.toInt()
            if (sStart <= start && end <= sEnd && matchLen < (sEnd - sStart)) {
                return true
            }
        }
        return false
    }

    /**
     * Zero-allocation O(N) detector for classical Chinese courtesy and personal name tokens
     * (`字[一-龥]{1,2}` / `名[一-龥]{1,2}`, e.g. `字长生`, `字云长`, `字玄德`, `名羽`, `名备`).
     *
     * Guards left/right boundaries and lexical compounds carefully so modern prose such as
     * `名字`, `字迹`, `著名作家`, `一名男孩`, `文字线索`, `名单` is never falsely shielded.
     */
    private inline fun scanClassicalNameSpans(
        text: String,
        emit: (start: Int, end: Int) -> Unit,
    ) {
        val len = text.length
        var i = 0
        while (i < len - 1) {
            val marker = text[i]
            if (marker != '字' && marker != '名') {
                i++
                continue
            }
            val prev = if (i > 0) text[i - 1] else '\u0000'
            val leftOk = if (marker == '字') {
                isValidCourtesyLeft(text, i, prev)
            } else {
                isValidPersonalNameLeft(text, i, prev)
            }
            if (!leftOk) {
                i++
                continue
            }

            val c1 = text[i + 1]
            if (!isHanzi(c1) || c1 in PARTICLE_STOP_CHARS) {
                i++
                continue
            }

            val c2 = if (i + 2 < len) text[i + 2] else '\u0000'
            val c3 = if (i + 3 < len) text[i + 3] else '\u0000'

            val canMatchOne = isValidNameRight(marker, c2)
            val canMatchTwo = isHanzi(c2) &&
                c2 !in TAIL_PARTICLE_STOP_CHARS &&
                isValidNameRight(marker, c3)

            val matchedEnd = when {
                canMatchOne && !isNonNameCompound(marker, c1, '\u0000') -> i + 2
                canMatchTwo && !isNonNameCompound(marker, c1, c2) -> i + 3
                else -> -1
            }

            if (matchedEnd > i) {
                emit(i, matchedEnd)
                i = matchedEnd
            } else {
                i++
            }
        }
    }

    private fun isValidCourtesyLeft(text: String, index: Int, prev: Char): Boolean {
        if (index == 0 || isClauseBoundary(prev)) return true
        if (prev == '小') {
            return index == 1 || isClauseBoundary(text[index - 2]) || text[index - 2] in "他她其"
        }
        if (prev == '本' || prev == '表' || prev == '又') return true
        return isHanzi(prev) && prev !in NON_COURTESY_ZI_PREFIX
    }

    private fun isValidPersonalNameLeft(text: String, index: Int, prev: Char): Boolean {
        if (index == 0 || isClauseBoundary(prev)) return true
        // Classical `姓X名Y` or compound surname `姓XX名Y` (excludes `姓名` where prev == '姓').
        if (index >= 2 && text[index - 2] == '姓' && isHanzi(prev)) return true
        if (index >= 3 && text[index - 3] == '姓' && isHanzi(text[index - 2]) && isHanzi(prev)) return true
        return prev in PERSONAL_NAME_LEFT_PREFIXES
    }

    private fun isValidNameRight(marker: Char, after: Char): Boolean {
        if (after == '\u0000' || isClauseBoundary(after)) return true
        if (marker == '名' && (after == '字' || after == '号' || after == '也' || after == '者')) return true
        if (marker == '字' && (after == '号' || after == '也' || after == '者' || after == '焉' || after == '矣')) return true
        return false
    }

    private fun isNonNameCompound(marker: Char, c1: Char, c2: Char): Boolean {
        if (marker == '字') {
            if (c1 in NON_NAME_ZI_SECOND_CHARS) return true
            if (c2 != '\u0000' && c1 == '太' && c2 in MODERN_TAI_ADJECTIVES) return true
            return false
        }
        return c1 in NON_NAME_MING_SECOND_CHARS
    }

    private fun isHanzi(ch: Char): Boolean = ch in '\u4E00'..'\u9FFF'

    private fun isClauseBoundary(ch: Char): Boolean =
        ch.isWhitespace() || ch in CLAUSE_BOUNDARY_CHARS

    private val EMPTY_SPANS = LongArray(0)

    private const val CLAUSE_BOUNDARY_CHARS =
        "，。！？、；：…—·,.!?;:（）()【】《》〈〉“”‘’「」『』\"'/"

    private const val PARTICLE_STOP_CHARS =
        "的是了着过呢吗吧啊呀哦嗯啦嘛呗很更最都也就才还只又不在有为和或把将被让给向从到比按由这那哪谁啥什几每各某该此可会能要应须必得"

    private const val TAIL_PARTICLE_STOP_CHARS =
        "的了着过呢吗吧啊呀哦嗯啦嘛呗们"

    private const val MODERN_TAI_ADJECTIVES =
        "大小淡浅暗密乱丑细粗轻重少多长短高矮宽窄深好坏新旧"

    // Characters before `字` that form ordinary prose words/phrases rather than `<Person>字<CourtesyName>`.
    private const val NON_COURTESY_ZI_PREFIX =
        "汉文生写识认打签刻题练习查错别数名大铅活草楷篆隶繁简" +
            "十零一二两三四五六七八九百千万几多少单双只片逐咬拆测排校印填拼组造删换添加减缺漏落留存藏带含有无没非不未莫勿" +
            "看读念吐说讲问听见闻知懂记背抄录译解释注标点圈画描临摹" +
            "满全半每该此这那个的之为以用从把将对给让被在于与和或很太更最都也还才就便已曾要能会可应须必得像如似成作叫称谓曰"

    // Explicit characters allowed directly before `名` to introduce a personal name.
    private const val PERSONAL_NAME_LEFT_PREFIXES =
        "本原又改取起赐乳小真初幼其她他子女儿孙兄弟妹童"

    // Second characters forming common `字X` words (e.g. `字迹`, `字典`, `字母`, `字符`, `字体`, `字眼`).
    private const val NON_NAME_ZI_SECOND_CHARS =
        "迹典母符体数句眼面义音形画帖条据谜号样幕节库里盘模根调序源辈纸字头尾词段串组集表汇块距宽色重"

    // Second characters forming common `名X` words (e.g. `名字`, `名称`, `名单`, `名片`, `名声`, `名气`).
    private const val NON_NAME_MING_SECOND_CHARS =
        "字称单片声誉气额义利贵胜著画医校牌次堂目人士流门望节分册号录言句篇作曲菜茶酒山城花师将词宿伶家手角爵副正存落列扬满震噪不实驹马犬剑刀器品产优特店企模嘴导演侦捕刹寺园楼亭塔桥湖川泉瀑石木竹药方瓷砚墨笔纸琴谱局战役案论训谚联诗赋帖碑印钞表车包烟厨点吃汤果种苗姓讳刺状头位教理辩物"
}

package io.legado.app.mixread

data class Word(
    val id: String,
    val zh: String,
    val en: String,
    val pos: String,
    val meaning: String,
    val phonetic: String,
    val level: Int,
    val domain: String,
)

/** Every offset is a UTF-16 String index; end offsets are exclusive. */
data class Match(
    val originalStart: Int,
    val originalEnd: Int,
    val displayStart: Int,
    val displayEnd: Int,
    val word: Word,
)

data class MixResult(val text: String, val matches: List<Match>) {
    /** Hit-testing must use the final display text, after replacement. */
    fun matchAt(displayOffset: Int): Match? = matches.firstOrNull {
        displayOffset >= it.displayStart && displayOffset < it.displayEnd
    }
}

/** Persist this snapshot locally in the host; calling mix() never mutates it. */
data class WordState(
    val exposures: Int = 0,
    val correct: Int = 0,
    val familiar: Boolean = false,
    val dueMillis: Long = Long.MAX_VALUE,
) {
    init {
        require(exposures >= 0 && correct >= 0) { "Learning counts must be nonnegative" }
    }
}

enum class HintStage { FULL, FADED, HIDDEN }

/** Presentation policy only. The host chooses how to draw Chinese hints. */
data class HintState(val stage: HintStage, val chinese: String, val opacity: Float)

object HintPolicy {
    fun forWord(word: Word, state: WordState? = null, enabled: Boolean = true): HintState {
        val stage = when {
            !enabled || state?.familiar == true -> HintStage.HIDDEN
            state != null && state.exposures >= 3 && state.correct >= 2 -> HintStage.HIDDEN
            state != null && state.exposures >= 2 -> HintStage.FADED
            else -> HintStage.FULL
        }
        return HintState(stage, word.zh, when (stage) {
            HintStage.FULL -> 1f
            HintStage.FADED -> 0.45f
            HintStage.HIDDEN -> 0f
        })
    }

    /** The host must decide whether time on page qualified as real exposure. */
    fun recordQualifiedExposure(state: WordState = WordState()): WordState =
        state.copy(exposures = if (state.exposures == Int.MAX_VALUE) Int.MAX_VALUE else state.exposures + 1)
}

/**
 * Exact, offline phrase replacement, intended for one reading page at a time.
 * No Android, networking, speech, persistence, rendering, or level advancement.
 */
class MixReadEngine(words: List<Word> = MixReadLexicon.baseEntries) {
    init {
        require(words.map { it.id }.distinct().size == words.size) { "Word IDs must be unique" }
        require(words.all { it.id.isNotBlank() && it.zh.isNotEmpty() && it.en.isNotEmpty() && it.level in 1..4 }) {
            "Words require an ID, Chinese/English surface and level 1..4"
        }
    }

    private val wordsByDomainAndInitial = words.groupBy(Word::domain)
        .mapValues { (_, entries) -> entries.groupBy { it.zh.first() } }
    private val contexts = words.mapNotNull { word ->
        MixReadLexicon.contextFor(word)?.let { word to it }
    }.toMap()

    fun mix(
        text: String,
        level: Int = 1,
        protectedWords: Collection<String> = emptyList(),
        domain: String = "general",
        states: Map<String, WordState> = emptyMap(),
        nowMillis: Long = System.currentTimeMillis(),
        minSpacing: Int = 14,
    ): MixResult {
        require(level in 1..4) { "MixRead level must be 1..4" }
        require(domain == "general" || domain == "technical") { "Unknown domain: $domain" }
        require(minSpacing >= 0) { "Minimum spacing must be nonnegative" }
        if (text.isEmpty()) return MixResult(text, emptyList())

        val blocked = BooleanArray(text.length)
        quotedRanges(text).forEach { block(blocked, it.first, it.second) }
        protectedWords.filter { it.isNotBlank() }.distinct().forEach { surface ->
            occurrences(text, surface) { start -> block(blocked, start, start + surface.length) }
        }

        val candidates = ArrayList<Candidate>()
        val wordsByInitial = wordsByDomainAndInitial[domain].orEmpty()
        for (start in text.indices) {
            if (blocked[start]) continue
            val wordsAtStart = wordsByInitial[text[start]] ?: continue
            for (word in wordsAtStart) {
                if (word.level > level || !text.startsWith(word.zh, start)) continue
                val end = start + word.zh.length
                if ((start until end).none { blocked[it] } && fitsKnownContext(text, start, end, word)) {
                    candidates.add(Candidate(start, end, word))
                }
            }
        }
        // Resolve every overlap before priority/spacing, so a shorter phrase can
        // never win solely because it is due, occurs first or has a lower ID.
        candidates.sortWith(compareByDescending<Candidate> { it.end - it.start }
            .thenBy { it.start }.thenBy { it.word.id })
        val occupied = BooleanArray(text.length)
        val longest = ArrayList<Candidate>()
        for (candidate in candidates) {
            if ((candidate.start until candidate.end).none { occupied[it] }) {
                longest.add(candidate)
                block(occupied, candidate.start, candidate.end)
            }
        }
        longest.sortWith(compareBy<Candidate> { priority(states[it.word.id], nowMillis) }
            .thenBy { it.start }.thenBy { it.word.id })

        val cap = intArrayOf(0, 2, 4, 7, 10)[level]
        val selected = ArrayList<Candidate>()
        val unique = HashSet<String>()
        var densityUsed = 0
        for (candidate in longest) {
            // Familiar words consume twice the budget: conservative reduced
            // density without a random skip or implicit increase of level.
            val cost = if (states[candidate.word.id]?.familiar == true) 2 else 1
            if (densityUsed + cost > cap || candidate.word.id in unique) continue
            if (selected.any { kotlin.math.abs(it.start - candidate.start) < minSpacing }) continue
            selected.add(candidate)
            unique.add(candidate.word.id)
            densityUsed += cost
            if (densityUsed == cap) break
        }
        selected.sortBy { it.start }

        // Build once from immutable original offsets. Never replace against an
        // already modified String, where each English phrase shifts later hits.
        val output = StringBuilder(text.length)
        val matches = ArrayList<Match>(selected.size)
        var sourceAt = 0
        for (candidate in selected) {
            output.append(text, sourceAt, candidate.start)
            val displayStart = output.length
            output.append(candidate.word.en)
            matches.add(Match(candidate.start, candidate.end, displayStart, output.length, candidate.word))
            sourceAt = candidate.end
        }
        output.append(text, sourceAt, text.length)
        return MixResult(output.toString(), matches.toList())
    }

    private data class Candidate(val start: Int, val end: Int, val word: Word)

    /** Allow the listed senses in familiar constructions using the original text offsets. */
    private fun fitsKnownContext(text: String, start: Int, end: Int, word: Word): Boolean {
        fun beforeAny(phrases: Iterable<String>) = phrases.any { text.startsWith(it, start - it.length) }
        fun afterAny(phrases: Iterable<String>) = phrases.any { text.startsWith(it, end) }
        fun before(vararg phrases: String) = beforeAny(phrases.asList())
        fun after(vararg phrases: String) = afterAny(phrases.asList())
        fun boundary(index: Int) = text.getOrNull(index)?.let {
            it.isWhitespace() || it in "，。！？、；：…—,.!?;:（）()【】《》〈〉“”‘’「」『』\""
        } ?: true
        fun nounEnd() = boundary(end) || after("的", "和", "与", "也", "都", "却", "又", "才", "让", "使", "被")
        fun followedByHead(heads: Iterable<String>) = heads.any { head ->
            val afterHead = end + head.length
            text.startsWith(head, end) && (boundary(afterHead) ||
                text[afterHead] in "的和与里内上下面边旁前后时在有给让")
        }
        fun followedByLocation(vararg locations: String) = locations.any { location ->
            val afterLocation = end + location.length
            text.startsWith(location, end) && (boundary(afterLocation) ||
                text[afterLocation] in "有无放摆堆站坐贴挂压夹装传写是的只也都还又才正没留拿取往走伸抽翻")
        }

        when (val context = contexts[word]) {
            is NarrativeContext.Noun -> {
                val location = followedByLocation("里面", "里头", "上面", "下面", "前面", "后面", "边上", "旁边",
                    "里", "内", "中", "上", "下", "前", "后", "外", "旁", "边")
                val anchored = beforeAny(context.classifiers) || beforeAny(context.anchors) ||
                    (context.afterModifier && before("的"))
                return (anchored && (nounEnd() || location)) || (context.location && location)
            }
            NarrativeContext.OneItem -> {
                // Replacing the classifier and noun together is safe only for an indefinite singular.
                val numeralPrefix = text.getOrNull(start - 1)?.let {
                    it.isDigit() || it in "第每这這那另同任上下逐零〇一二三四五六七八九十百千万两兩幺亿億壹贰叁"
                } ?: false
                return !numeralPrefix && (nounEnd() || after("给了", "给她", "给他", "给我", "递给", "放在", "放进", "塞进", "夹进"))
            }
            is NarrativeContext.Modifier -> return followedByHead(context.heads)
            NarrativeContext.Quality -> return before("很", "太", "十分", "非常", "格外", "颇为", "相当", "异常", "有些",
                "显得", "看起来", "感觉", "感到", "觉得", "变得", "更", "不太", "并不") &&
                (boundary(end) || after("的", "得", "起来"))
            is NarrativeContext.Manner -> return afterAny(context.actions) && !before("太", "很", "过于", "有些", "非常")
            is NarrativeContext.Anchored -> return beforeAny(context.before) && afterAny(context.after)
            NarrativeContext.PastAction -> {
                val sentenceStart = text.lastIndexOfAny(charArrayOf('。', '！', '？', '；', '.', '!', '?', '\n', '\r'), start - 1) + 1
                val prefix = text.substring(sentenceStart, start)
                return prefix.any(Char::isLetter) &&
                    pastActionBlockers.none { it in prefix } &&
                    !before("请", "请先", "先", "得", "想", "要", "能", "等", "向", "往", "朝") &&
                    (boundary(end) || after("才", "便", "就", "又", "再"))
            }
            null -> Unit
        }

        return when {
            word.pos == "句子" && word.zh in listOf("别着急。", "一切都准备好了。") ->
                text.take(start).trimEnd(' ', '\t', '\u3000').lastOrNull() in listOf(null, '\n', '\r', '。', '！', '？', '.', '!', '?')
            word.zh == "耐心" && word.en == "patience" && word.pos == "n." ->
                (before("保持", "失去", "失去了", "需要", "考验", "缺乏", "耗尽", "有", "一点", "一点儿", "足够的") &&
                    nounEnd()) || (boundary(start - 1) && after("是", "能", "可以"))
            word.zh == "迟疑" && word.en == "hesitation" && word.pos == "n." ->
                before("一丝", "一点", "她的", "他的", "我的", "自己的", "短暂的", "片刻的", "看出", "察觉", "消除", "没有") &&
                    nounEnd()
            word.zh == "寂静" && word.en == "silence" && word.pos == "n." ->
                (before("打破", "打破了", "恢复", "恢复了", "保持", "陷入", "陷入了", "一片", "一阵", "短暂的", "片刻的", "长久的") &&
                    nounEnd() && !after("的")) || (boundary(start - 1) && after("被"))
            word.zh == "观察" && word.en == "observe" && word.pos == "v." ->
                followedByHead(listOf("四周", "周围", "扶手", "窗台", "窗外", "每扇窗", "树枝", "水面", "灯光", "天空", "云层", "环境", "反应", "动作", "变化", "样本", "情况"))
            word.zh == "严寒" && word.en == "bitter cold" ->
                before("冒着", "冒了", "顶着", "忍受", "抵御") && (nounEnd() || after("赶路", "走", "回", "前行", "跋涉"))
            word.zh == "萧索的" && word.en == "bleak" ->
                followedByHead(listOf("荒村", "村庄", "街景", "街道", "田野", "冬日景象"))
            word.zh == "信封" && word.en == "envelope" ->
                (before("拆开", "打开", "拿出", "取出", "撕开", "放进", "收起", "一个", "这个", "那只", "那封") && nounEnd()) ||
                    followedByLocation("里面", "里", "内") || (before("把", "将") && after("翻", "拆", "打开", "夹", "撕"))
            word.zh == "柜台" && word.en == "counter" ->
                (before("一张", "一个", "有个", "大", "小", "木制的", "在", "靠着", "走到", "挪到", "站到", "搬来") && nounEnd()) ||
                    followedByLocation("上面", "下面", "前面", "后面", "里面", "外面", "上", "下", "前", "后", "里", "外", "旁", "边")
            word.zh == "脚步声" && word.en == "footsteps" ->
                before("听见", "听到", "传来", "响起", "没有", "一阵", "只有") &&
                    (nounEnd() || after("越来越", "慢慢", "忽然", "突然", "从", "传来", "消失"))
            word.zh == "字迹" && word.en == "handwriting" ->
                (before("认出", "认得", "辨认", "辨出", "上的", "里的", "她的", "他的", "父亲的") && nounEnd()) ||
                    after("大多模糊", "有些模糊", "已经模糊", "渐渐清楚", "已经渐渐清楚", "不太清楚", "是", "清楚", "模糊", "潦草")
            word.zh == "褪色的" && word.en == "faded" ->
                followedByHead(listOf("渡船时刻表", "时刻表", "照片", "票根", "信纸", "布条", "墨迹", "海报"))
            word.zh == "沉默了一会儿" && word.en == "stayed silent for a moment" -> {
                val clausePrefix = text.substring((start - 12).coerceAtLeast(0), start)
                    .takeLastWhile { it !in "，。！？、；：\n\r" }
                listOf("如果", "要是", "假如", "没有", "并未", "不曾", "不是").none { it in clausePrefix } &&
                    (boundary(end) || after("才", "又", "就"))
            }
            else -> true
        }
    }

    private companion object {
        val pastActionBlockers = listOf("如果", "假如", "要是", "倘若", "一旦", "即使", "无论", "假设", "除非", "是否", "或许", "也许",
            "没能", "没有", "并未", "不曾", "可能", "好像", "仿佛", "未必", "请先", "应该", "必须", "需要", "试着", "可以", "不能",
            "不会", "不妨", "记得", "等他", "等她", "等我", "等你", "等到")
    }

    private fun priority(state: WordState?, nowMillis: Long): Int = when {
        state == null || state.exposures == 0 -> 1
        state.dueMillis <= nowMillis -> 0
        state.familiar -> 3
        else -> 2
    }

    private fun occurrences(text: String, surface: String, consume: (Int) -> Unit) {
        var at = text.indexOf(surface)
        while (at >= 0) {
            consume(at)
            at = text.indexOf(surface, at + 1)
        }
    }

    private fun block(mask: BooleanArray, start: Int, end: Int) {
        for (index in start until end) mask[index] = true
    }

    private fun quotedRanges(text: String): List<Pair<Int, Int>> {
        val result = ArrayList<Pair<Int, Int>>()
        for ((open, close) in listOf('“' to '”', '「' to '」', '『' to '』', '‘' to '’', '"' to '"', '《' to '》', '〈' to '〉')) {
            var at = 0
            while (at < text.length) {
                if (text[at] != open || (open == '"' && escaped(text, at))) {
                    at++
                    continue
                }
                val start = at++
                var depth = 1
                while (at < text.length) {
                    // Plain double quotes do not carry across paragraph lines.
                    if (open == '"' && (text[at] == '\n' || text[at] == '\r')) break
                    if (open != close && text[at] == open) depth++
                    if (text[at] == close && (close != '"' || !escaped(text, at))) {
                        depth--
                        if (depth == 0) { at++; break }
                    }
                    at++
                }
                // An unmatched opening quote protects the remaining text (or
                // the rest of this line for plain double quotes).
                result.add(start to at)
            }
        }
        return result
    }

    private fun escaped(text: String, index: Int): Boolean {
        var slashes = 0
        var at = index - 1
        while (at >= 0 && text[at] == '\\') { slashes++; at-- }
        return slashes % 2 == 1
    }
}

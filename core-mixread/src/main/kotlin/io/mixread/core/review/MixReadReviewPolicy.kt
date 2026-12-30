package io.mixread.core.review

import io.mixread.core.fsrs.Fsrs5Scheduler
import io.mixread.core.fsrs.FsrsCardState
import io.mixread.core.fsrs.FsrsRating
import io.mixread.core.fsrs.WordVisibilityStatus
import kotlin.math.max

/**
 * Pure JVM session-scoped review selector, O(1) cached distractor builder, context replay
 * card generator, and non-blocking grading policy.
 */
object MixReadReviewPolicy {
    const val DEFAULT_REVIEW_MINUTES = MixReadReviewConstants.DEFAULT_REVIEW_MINUTES
    const val MIN_REVIEW_MINUTES = MixReadReviewConstants.MIN_REVIEW_MINUTES
    const val MAX_REVIEW_MINUTES = MixReadReviewConstants.MAX_REVIEW_MINUTES
    const val GROUP_SIZE = MixReadReviewConstants.DEFAULT_TARGET_REVIEW_SIZE
    const val MIN_GROUP_SIZE = MixReadReviewConstants.MIN_TARGET_REVIEW_SIZE
    const val MAX_GROUP_SIZE = MixReadReviewConstants.MAX_TARGET_REVIEW_SIZE
    const val SPEED_LIMIT = MixReadReviewConstants.SPEED_LIMIT_CHARS_PER_SECOND
    const val MIN_WORD_VISIBLE_SECONDS = MixReadReviewConstants.MIN_WORD_VISIBLE_SECONDS
    const val MIN_PARTIAL_PERSIST_SECONDS = MixReadReviewConstants.MIN_QUALIFIED_DWELL_SECONDS
    const val DAY = MixReadReviewConstants.DAY_MILLIS
    const val INVITATION_AUTO_HIDE_MILLIS = MixReadReviewConstants.INVITATION_AUTO_HIDE_MILLIS
    const val INVITATION_IGNORE_PAGE_TURNS = MixReadReviewConstants.INVITATION_IGNORE_PAGE_TURNS

    const val GENTLE_MISS_NOTE = "没关系，看看原句和发音，记住啦就继续。"
    const val GENTLE_HIT_NOTE = "记住了，继续安心读吧。"

    /** Priority order: active lookup > due word > higher encounter count > new word > most recent > id. */
    val encounterPriorityComparator: Comparator<SessionEncounter> = Comparator { a, b ->
        when {
            a.tapped != b.tapped -> if (a.tapped) -1 else 1
            a.isDue != b.isDue -> if (a.isDue) -1 else 1
            a.encounterCount != b.encounterCount -> b.encounterCount.compareTo(a.encounterCount)
            a.isNew != b.isNew -> if (a.isNew) -1 else 1
            a.seenAtMillis != b.seenAtMillis -> b.seenAtMillis.compareTo(a.seenAtMillis)
            else -> a.wordId.compareTo(b.wordId)
        }
    }

    fun qualificationSeconds(chars: Int): Double =
        max(MixReadReviewConstants.MIN_QUALIFIED_DWELL_SECONDS, chars / SPEED_LIMIT)

    fun qualifiedPage(chars: Int, seconds: Double): Boolean =
        chars > 0 && seconds.isFinite() && seconds >= qualificationSeconds(chars)

    /**
     * Selects 3..5 words strictly from the current session's encountered buffer.
     * If fewer than 3 words are eligible, an ultra-light 1..2 word recap is still allowed
     * whenever the reader actively tapped at least one word.
     */
    fun selectSessionReviewItems(
        encounters: List<SessionEncounter>,
        targetSize: Int = DEFAULT_GROUP_SIZE_FALLBACK,
        mutedWordIds: Set<String> = emptySet(),
        preferredMode: MixReadReviewMode = MixReadReviewMode.CONTEXT_REPLAY,
        attemptIdPrefix: String = "session",
        nowMillis: Long = 0L,
    ): List<MixReadReviewItem> {
        val eligible = encounters
            .filter { it.wordId !in mutedWordIds }
            .distinctBy { it.wordId }
            .sortedWith(encounterPriorityComparator)
        if (eligible.isEmpty()) return emptyList()

        val clampedTarget = MixReadReviewConstants.normalizeTargetReviewSize(targetSize)
        val selected = when {
            eligible.size >= MIN_GROUP_SIZE -> eligible.take(clampedTarget)
            eligible.any { it.tapped } -> eligible
            else -> emptyList()
        }
        return selected.mapIndexed { index, encounter ->
            MixReadReviewItem(
                attemptId = "$attemptIdPrefix:$nowMillis:$index:${encounter.wordId}",
                wordId = encounter.wordId,
                context = encounter.snippet,
                bookTitle = encounter.bookTitle,
                chapterTitle = encounter.chapterTitle,
                mode = preferredMode,
                tapped = encounter.tapped,
                contextOffset = encounter.contextOffset,
            )
        }
    }

    private const val DEFAULT_GROUP_SIZE_FALLBACK = MixReadReviewConstants.DEFAULT_TARGET_REVIEW_SIZE

    /**
     * Builds at most one gentle end-of-round reinforcement item for a missed word.
     * Returns `null` if [missed] is already a reinforcement item or [missed.wordId]
     * is already in [reinforcedWordIds].
     */
    fun createReinforcementItem(
        missed: MixReadReviewItem,
        reinforcedWordIds: Set<String>,
    ): MixReadReviewItem? {
        if (missed.isReinforcement || missed.wordId in reinforcedWordIds) return null
        return missed.copy(
            attemptId = "${missed.attemptId}:recheck",
            isReinforcement = true,
            familiar = false,
        )
    }

    /**
     * Non-blocking FSRS-5 grading update. Idempotent per [attemptId].
     * Delegates scheduling to [Fsrs5Scheduler.review], restores woken dormant words to active
     * visibility (`muted = false`), and schedules a soft retry on misses without any forced loop.
     */
    fun grade(
        current: MixReadWordProgress,
        known: Boolean,
        attemptId: String,
        nowMillis: Long,
    ): MixReadWordProgress {
        if (attemptId.isNotBlank() && current.lastReviewAttemptId == attemptId) return current
        val fsrsState = FsrsCardState(
            stabilityDays = if (current.intervalMillis > 0L) {
                current.intervalMillis.toDouble() / Fsrs5Scheduler.DAY_MILLIS.toDouble()
            } else {
                0.0
            },
            reps = if (current.muted && current.intervalMillis >= DAY) {
                maxOf(current.streak, 1)
            } else {
                current.streak.coerceAtLeast(0)
            },
            lapses = (current.exposures - current.correct).coerceAtLeast(0),
            lastReviewMillis = current.lastReviewedMillis.coerceAtLeast(0L),
            dueMillis = if (current.dueMillis == Long.MAX_VALUE) 0L else current.dueMillis.coerceAtLeast(0L),
            status = if (current.muted) WordVisibilityStatus.DORMANT else WordVisibilityStatus.ACTIVE,
        )
        val nextFsrs = Fsrs5Scheduler.review(
            current = fsrsState,
            rating = if (known) FsrsRating.GOOD else FsrsRating.AGAIN,
            nowMillis = nowMillis,
            isReinforcement = false,
        )
        val streak = if (known) (current.streak + 1).coerceAtMost(1000) else 0
        val interval = if (known) {
            (nextFsrs.dueMillis - nowMillis).coerceAtLeast(DAY)
        } else {
            MixReadReviewConstants.RETRY_DELAY_MILLIS
        }
        val dueMillis = if (nowMillis > Long.MAX_VALUE - interval) Long.MAX_VALUE else nowMillis + interval
        val familiar = known && streak >= MixReadScaffoldingPolicy.STAGE_2_MIN_STREAK
        val masteredAt = when {
            familiar && current.masteredAtMillis > 0L -> current.masteredAtMillis
            familiar -> nowMillis
            else -> 0L
        }
        val safeFirstSeen = if (current.firstSeenMillis > 0L) current.firstSeenMillis else nowMillis
        return current.copy(
            correct = if (known && current.correct < Int.MAX_VALUE) current.correct + 1 else current.correct,
            streak = streak,
            intervalMillis = interval,
            dueMillis = dueMillis,
            familiar = familiar,
            muted = false,
            lastReviewAttemptId = attemptId,
            lastReviewAttemptCorrect = known,
            firstSeenMillis = safeFirstSeen,
            lastReviewedMillis = nowMillis,
            masteredAtMillis = masteredAt,
        )
    }

    /**
     * First-answer-only grading wrapper: reinforcement attempts return [current] unchanged
     * so they never erase a miss or upgrade streak, familiarity, or scheduling interval.
     */
    fun gradeReinforcementSafe(
        current: MixReadWordProgress,
        known: Boolean,
        attemptId: String,
        nowMillis: Long,
        isReinforcement: Boolean,
    ): MixReadWordProgress {
        if (isReinforcement) return current
        return grade(
            current = current,
            known = known,
            attemptId = attemptId,
            nowMillis = nowMillis,
        )
    }

    /** Transitions a card to the gentle revealed state with no blocking correction loop. */
    fun revealCard(card: MixReadReviewCard, known: Boolean): MixReadReviewCard = card.copy(
        phase = MixReadReviewConstants.PHASE_REVEALED,
        answeredCorrect = known,
        encouragementNote = if (known) GENTLE_HIT_NOTE else GENTLE_MISS_NOTE,
    )

    private data class QuizOverride(val answer: String, val distractors: List<String>)

    // Curated legacy overrides preserved verbatim for deterministic answer quality.
    private val overrides: Map<String, QuizOverride> = mapOf(
        "hesitation" to QuizOverride("迟疑；犹豫", listOf("惊讶", "决定", "承诺")),
        "cautiously" to QuizOverride("小心翼翼地；谨慎地", listOf("突然地", "公开地", "熟练地")),
        "silent" to QuizOverride("寂静；无声", listOf("噪声", "回声", "节奏")),
        "trace" to QuizOverride("痕迹；踪迹", listOf("原因", "目标", "边界")),
        "familiar" to QuizOverride("熟悉的", listOf("陌生的", "危险的", "昂贵的")),
        "faint" to QuizOverride("微弱的；不明显的", listOf("明亮的", "坚硬的", "宽阔的")),
        "steady" to QuizOverride("平稳的；稳定的", listOf("松散的", "尖锐的", "遥远的")),
        "narrow" to QuizOverride("狭窄的", listOf("深的", "柔软的", "整洁的")),
        "dust" to QuizOverride("灰尘", listOf("水汽", "油渍", "碎石")),
        "clue" to QuizOverride("线索；提示", listOf("结论", "规则", "借口")),
        "patient" to QuizOverride("耐心；忍耐力", listOf("疼痛", "信心", "注意力")),
        "relief" to QuizOverride("松了一口气；如释重负", listOf("感到困惑", "变得愤怒", "陷入沉默")),
        "gradually" to QuizOverride("渐渐地；逐步地", listOf("立刻", "偶尔", "故意地")),
        "observe" to QuizOverride("观察；留意", listOf("建造", "猜测", "拒绝")),
        "confirm" to QuizOverride("确认；证实", listOf("否认", "隐藏", "推迟")),
        "temporary" to QuizOverride("临时的；暂时的", listOf("永久的", "私人的", "复杂的")),
        "hidden" to QuizOverride("隐藏的；看不见的", listOf("公开的", "损坏的", "空着的")),
        "approach" to QuizOverride("靠近；接近", listOf("离开", "旋转", "停留")),
        "restore" to QuizOverride("恢复；修复", listOf("拆除", "搬运", "测量")),
        "incomplete" to QuizOverride("不完整的；未完成的", listOf("准确的", "安全的", "多余的")),
        "atlast" to QuizOverride("终于明白了", listOf("起初感到困惑", "与此同时离开了", "偶然发现了")),
        "runout" to QuizOverride("（某物）用完了；耗尽了", listOf("补充了某物", "分配了某物", "收集了某物")),
        "giveup" to QuizOverride("放弃了；不再尝试", listOf("继续了下去", "承认了错误", "提醒了别人")),
        "inorder" to QuizOverride("井然有序；有条理", listOf("彼此分开", "暂时可用", "完全相同")),
        "unexpected" to QuizOverride("出乎意料的", listOf("预先安排的", "容易理解的", "广为人知的")),
        "intact" to QuizOverride("完好无损的；未受损的", listOf("已经打开的", "部分缺失的", "尚未完成的")),
        "depend" to QuizOverride("取决于；依赖于（某事）", listOf("反对某事", "属于某人", "包含某物")),
        "calm" to QuizOverride("别着急；慢慢来", listOf("请保持安静", "赶快离开", "小心脚下")),
        "ready" to QuizOverride("一切都准备好了", listOf("一切都结束了", "一切都变了", "一切都丢了")),
        "queue" to QuizOverride("队列；排队序列", listOf("树形结构", "数据表", "网络协议")),
        "recursion" to QuizOverride("递归；函数调用自身", listOf("并行执行", "数据压缩", "错误恢复")),
        "pointer" to QuizOverride("指针；指向数据位置的引用", listOf("整数计数值", "文本标签", "排序规则")),
        "cache" to QuizOverride("缓存；临时存放的数据", listOf("源代码", "访问权限", "日志记录")),
        "thread" to QuizOverride("线程；程序中的执行路径", listOf("文件目录", "存储设备", "用户界面")),
        "dependency" to QuizOverride("依赖项；运行所需的组件", listOf("输出结果", "错误提示", "版本说明")),
        "callback" to QuizOverride("回调函数；稍后被调用的函数", listOf("循环语句", "数据类型", "配置文件")),
        "immutable" to QuizOverride("不可变的；创建后不能修改的", listOf("可重复使用的", "自动生成的", "暂时保存的")),
        "fallback" to QuizOverride("备用方案；失败时采用的替代方案", listOf("默认输入值", "最终输出结果", "后台运行任务")),
        "timeout" to QuizOverride("超时；等待时间已到", listOf("连接成功", "任务完成", "权限不足")),
        "bitter-cold" to QuizOverride("严寒；刺骨的寒冷", listOf("酷热；炎热的天气", "温暖；和煦的天气", "凉爽；微凉的天气")),
        "bleak" to QuizOverride("萧索的；荒凉的", listOf("繁华的；热闹的", "温馨的；舒适的", "明朗的；充满希望的")),
        "cabin" to QuizOverride("船舱", listOf("甲板", "船头", "船尾")),
        "wrinkles" to QuizOverride("皱纹", listOf("雀斑", "疤痕", "胡须")),
        "blurry" to QuizOverride("模糊的", listOf("清晰的", "明亮的", "褪色的")),
    )

    private val sparsePools: Map<Pair<String, String>, List<String>> = mapOf(
        ("technical" to "adj.") to listOf("可变的", "可复制的", "可排序的", "可删除的"),
        ("general" to "句子") to listOf("请稍等一下。", "一切都结束了。", "请保持安静。", "我们马上离开。"),
        ("general" to "v.") to listOf("拒绝", "等待", "搬运", "测量"),
        ("general" to "adv.") to listOf("偶尔", "故意地", "立即", "反复地"),
        ("general" to "名词短语") to listOf("一张桌子", "一盏台灯", "一面镜子", "一本笔记本"),
        ("general" to "短语") to listOf("转过身去", "走到门口", "停了下来", "抬起了头"),
        ("general" to "adj.") to listOf("宽阔的", "柔软的", "明亮的", "沉重的"),
        ("general" to "n.") to listOf("窗户", "桌子", "墙壁", "地板"),
        ("technical" to "n.") to listOf("数据表", "网络协议", "文件目录", "配置文件"),
    )

    private val genericFallbackDistractors: List<String> =
        listOf("平静", "明亮", "清楚", "缓慢", "短暂", "遥远", "沉重")

    /** Pre-indexed O(1) distractor lookup snapshot keyed by lexicon revision. */
    class DistractorIndex internal constructor(
        val revision: Int,
        internal val byDomainPos: Map<Pair<String, String>, List<Pair<String, String>>>,
        internal val byDomain: Map<String, List<Pair<String, String>>>,
    ) {
        fun buildDistractors(
            wordId: String,
            domain: String,
            pos: String,
            answer: String,
            overrideDistractors: List<String> = emptyList(),
        ): List<String> {
            val samePos = byDomainPos[domain to pos].orEmpty()
            val sameDomain = byDomain[domain].orEmpty()
            val pool = if (samePos.size >= 4) samePos else sameDomain
            val filtered = pool.filter { it.first != wordId && it.second != answer }.map { it.second }
            val shift = if (filtered.isEmpty()) 0 else wordId.hashCode().and(Int.MAX_VALUE) % filtered.size
            val rotated = if (filtered.isEmpty()) {
                emptyList()
            } else {
                filtered.drop(shift) + filtered.take(shift)
            }
            val sparse = sparsePools[domain to pos]
                ?: if (domain != "technical") sparsePools["general" to pos] else null
            return (overrideDistractors + rotated + sparse.orEmpty() + genericFallbackDistractors)
                .filter { it.isNotBlank() && it != answer }
                .distinct()
                .take(3)
        }
    }

    @Volatile
    private var cachedIndex: DistractorIndex? = null

    /** Returns a cached O(1) distractor index rebuilt only when [revision] changes. */
    fun distractorIndex(entries: List<ReviewWordEntry>, revision: Int): DistractorIndex {
        val existing = cachedIndex
        if (existing != null && existing.revision == revision) return existing
        return buildDistractorIndex(entries, revision).also { cachedIndex = it }
    }

    /** Builds a fresh [DistractorIndex] directly without mutating the process-wide cache. */
    fun buildDistractorIndex(entries: List<ReviewWordEntry>, revision: Int = 0): DistractorIndex {
        val byDomainPos = HashMap<Pair<String, String>, ArrayList<Pair<String, String>>>()
        val byDomain = HashMap<String, ArrayList<Pair<String, String>>>()
        for (entry in entries) {
            if (entry.meaning.isBlank()) continue
            byDomainPos.getOrPut(entry.domain to entry.pos) { ArrayList() }.add(entry.id to entry.meaning)
            byDomain.getOrPut(entry.domain) { ArrayList() }.add(entry.id to entry.meaning)
        }
        return DistractorIndex(
            revision = revision,
            byDomainPos = byDomainPos.mapValues { (_, list) ->
                list.sortedBy { it.first }.distinctBy { it.second }
            },
            byDomain = byDomain.mapValues { (_, list) ->
                list.sortedBy { it.first }.distinctBy { it.second }
            },
        )
    }

    /** Clears cached distractor buckets (useful for tests or full lexicon reloads). */
    fun clearDistractorCache() {
        cachedIndex = null
    }

    /**
     * Builds a review card supporting context replay, one-second flashcard,
     * O(1) cached light 4-choice quiz, and listening recall.
     */
    fun buildCard(
        item: MixReadReviewItem,
        word: ReviewWordEntry,
        index: DistractorIndex,
        reviewVoiceEnabled: Boolean = true,
        nightQuiet: Boolean = false,
        footprint: MixReadWordFootprint? = null,
        familiar: Boolean = false,
    ): MixReadReviewCard {
        val override = overrides[word.id]
        val answer = override?.answer ?: word.meaning.ifBlank { word.source }
        val (snippet, highlightStart, highlightEnd) = extractContextHighlight(
            rawContext = item.context,
            source = word.source,
            target = word.target,
            contextOffset = item.contextOffset,
        )
        val options = when (item.mode) {
            MixReadReviewMode.FLASHCARD -> emptyList()
            MixReadReviewMode.CONTEXT_REPLAY,
            MixReadReviewMode.QUIZ_4,
            MixReadReviewMode.LISTENING,
            -> {
                val distractors = index.buildDistractors(
                    wordId = word.id,
                    domain = word.domain,
                    pos = word.pos,
                    answer = answer,
                    overrideDistractors = override?.distractors.orEmpty(),
                )
                if (distractors.size != 3) {
                    emptyList()
                } else {
                    val raw = distractors.mapIndexed { i, meaning ->
                        MixReadReviewOption(
                            optionId = "${word.id}:distractor:$i",
                            meaning = meaning,
                            isCorrect = false,
                        )
                    } + MixReadReviewOption(
                        optionId = word.id,
                        meaning = answer,
                        isCorrect = true,
                    )
                    val shift = item.attemptId.hashCode().and(Int.MAX_VALUE) % raw.size
                    raw.drop(shift) + raw.take(shift)
                }
            }
        }
        return MixReadReviewCard(
            attemptId = item.attemptId,
            wordId = word.id,
            target = word.target,
            source = word.source,
            reading = word.reading,
            ipaUk = word.ipaUk,
            correctMeaning = answer,
            contextSnippet = snippet,
            highlightStart = highlightStart,
            highlightEnd = highlightEnd,
            bookTitle = item.bookTitle,
            chapterTitle = item.chapterTitle,
            mode = item.mode,
            options = options,
            phase = MixReadReviewConstants.PHASE_QUESTION,
            answeredCorrect = null,
            tapped = item.tapped,
            audioEnabled = reviewVoiceEnabled && !nightQuiet,
            footprint = footprint,
            isReinforcement = item.isReinforcement,
            familiar = familiar || item.familiar,
        )
    }

    /** Extracts a focused sentence snippet and locates the target/source highlight span inside it. */
    fun extractContextHighlight(
        rawContext: String,
        source: String,
        target: String,
        contextOffset: Int? = null,
        maxSnippetChars: Int = 90,
    ): Triple<String, Int, Int> {
        val cleaned = rawContext.trim()
        if (cleaned.isEmpty()) return Triple("", -1, -1)

        val anchorOffset = when {
            contextOffset != null && contextOffset in cleaned.indices -> contextOffset
            source.isNotEmpty() -> cleaned.indexOf(source)
            else -> -1
        }.let { found ->
            when {
                found >= 0 -> found
                target.isNotEmpty() -> cleaned.indexOf(target, ignoreCase = true)
                else -> -1
            }
        }

        val sentence = if (anchorOffset >= 0) {
            var start = anchorOffset
            while (start > 0 && cleaned[start - 1] !in SENTENCE_BREAKS) start--
            val anchorLen = when {
                source.isNotEmpty() && cleaned.startsWith(source, anchorOffset) -> source.length
                target.isNotEmpty() && cleaned.startsWith(target, anchorOffset, ignoreCase = true) -> target.length
                else -> 1
            }
            var end = (anchorOffset + anchorLen).coerceAtMost(cleaned.length)
            while (end < cleaned.length && cleaned[end] !in SENTENCE_BREAKS) end++
            if (end < cleaned.length && cleaned[end] in TERMINAL_PUNCTUATION) end++
            val slice = cleaned.substring(start, end).trim()
            if (slice.length <= maxSnippetChars) {
                slice
            } else {
                val rel = (anchorOffset - start).coerceAtLeast(0)
                val half = maxSnippetChars / 2
                val windowStart = (rel - half).coerceIn(0, (slice.length - maxSnippetChars).coerceAtLeast(0))
                val windowEnd = (windowStart + maxSnippetChars).coerceAtMost(slice.length)
                slice.substring(windowStart, windowEnd).trim()
            }
        } else {
            if (cleaned.length <= maxSnippetChars) cleaned else cleaned.take(maxSnippetChars).trim()
        }

        val targetIdx = if (target.isNotEmpty()) sentence.indexOf(target, ignoreCase = true) else -1
        if (targetIdx >= 0) return Triple(sentence, targetIdx, targetIdx + target.length)
        val sourceIdx = if (source.isNotEmpty()) sentence.indexOf(source) else -1
        if (sourceIdx >= 0) return Triple(sentence, sourceIdx, sourceIdx + source.length)
        return Triple(sentence, -1, -1)
    }

    private val SENTENCE_BREAKS = setOf('。', '！', '？', '!', '?', '；', ';', '\n', '\r')
    private val TERMINAL_PUNCTUATION = setOf('。', '！', '？', '!', '?')
}

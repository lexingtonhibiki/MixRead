package io.legado.app.feature.mixread

import io.legado.app.domain.mixread.MixReadReviewProgress
import io.legado.app.domain.mixread.MixReadWordState
import io.legado.app.mixread.MixReadLexicon
import kotlinx.collections.immutable.toImmutableList
import kotlin.math.max

internal object MixReadReviewPolicy {
    const val MAX_PAGE_KEYS = 256
    const val GROUP_SIZE = 3
    const val SPEED_LIMIT = 15.0
    const val MIN_WORD_VISIBLE_SECONDS = 2.0
    const val DAY = 86_400_000L

    fun qualificationSeconds(chars: Int): Double = max(4.0, chars / SPEED_LIMIT)

    fun qualifiedPage(chars: Int, seconds: Double): Boolean = chars > 0 &&
        seconds.isFinite() && seconds >= qualificationSeconds(chars)

    fun grade(
        current: MixReadWordState,
        known: Boolean,
        attemptId: String,
        nowMillis: Long,
        remedial: Boolean = false,
    ): MixReadWordState {
        if (current.lastReviewAttemptId == attemptId) return current
        // Remedial recall reinforces the previous failure; it cannot immediately
        // undo that failed grade or turn the word into a familiar one.
        if (remedial) return current.copy(
            dueMillis = nowMillis + 600_000L,
            lastReviewAttemptId = attemptId,
            lastReviewAttemptCorrect = known,
            familiar = if (known) current.familiar else false,
        )
        val streak = if (known) (current.streak + 1).coerceAtMost(1000) else 0
        val interval = if (known) max(DAY, current.intervalMillis.coerceAtMost(30 * DAY) * 2) else 600_000L
        return current.copy(
            correct = if (known && current.correct < Int.MAX_VALUE) current.correct + 1 else current.correct,
            streak = streak,
            intervalMillis = interval,
            dueMillis = nowMillis + interval,
            familiar = known && streak >= 2,
            lastReviewAttemptId = attemptId,
            lastReviewAttemptCorrect = known,
        )
    }

    private data class QuizOverride(val answer: String, val distractors: List<String>)
    // The shared review options are manually curated; retain their answer overrides.
    private val overrides = mapOf(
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
        // Encountered as facial lines and an indistinct view, respectively.
        "wrinkles" to QuizOverride("皱纹", listOf("雀斑", "疤痕", "胡须")),
        "blurry" to QuizOverride("模糊的", listOf("清晰的", "明亮的", "褪色的")),
    )

    // Sparse categories still need meaningful choices when their wordpack has fewer
    // than three peers. Existing curated choices always take precedence.
    private val sparsePools = mapOf(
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

    fun card(progress: MixReadReviewProgress): MixReadReviewCard? {
        val word = MixReadLexicon.byId[progress.item.wordId] ?: return null
        val override = overrides[word.id]
        val answer = override?.answer ?: word.meaning
        val candidates = MixReadLexicon.entries.filter {
            it.domain == word.domain && it.pos == word.pos && it.id != word.id && it.meaning != answer
        }.distinctBy { it.meaning }.sortedBy { it.id }
        val shiftByWord = if (candidates.isEmpty()) 0 else word.id.hashCode().and(Int.MAX_VALUE) % candidates.size
        val fallback = candidates.drop(shiftByWord) + candidates.take(shiftByWord)
        val distractors = (override?.distractors.orEmpty() + fallback.map { it.meaning } +
            sparsePools[word.domain to word.pos].orEmpty())
            .filter { it != answer }.distinct().take(3)
        if (distractors.size != 3) return null
        val options = (distractors.mapIndexed { index, meaning ->
            MixReadReviewOption("${word.id}:distractor:$index", meaning)
        } + MixReadReviewOption(word.id, answer)).toMutableList()
        // Deterministic rotation survives a skipped session/process recreation.
        val shift = progress.item.attemptId.hashCode().and(Int.MAX_VALUE) % 4
        val ordered = options.drop(shift) + options.take(shift)
        return MixReadReviewCard(
            attemptId = progress.item.attemptId, wordId = word.id, english = word.en,
            correctMeaning = answer,
            context = mixReadContext(progress.item.context, word.zh, word.en),
            options = ordered.toImmutableList(), phase = progress.phase,
            answeredCorrect = progress.answeredCorrect, remedial = progress.item.remedial,
        )
    }
}

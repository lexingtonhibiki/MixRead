package io.legado.app.mixread

import org.junit.Test

class MixReadContextGuardTest {
    @Test fun knownNonNounUsesRetainChinese() = runChecks()

    @Test
    fun newNarrativeActionsRespectCompletedAndConditionalContexts() {
        val engine = MixReadEngine()
        for ((id, text) in listOf(
            "novel-actions:shrugged" to "她耸了耸肩，继续往前走。",
            "novel-actions:took-deep-breath" to "他深吸了一口气，推开门。",
        )) {
            check(engine.mix(text, level = 3, minSpacing = 0).matches.any { it.word.id == id }) { text }
        }
        for ((id, text) in listOf(
            "novel-actions:shrugged" to "如果她耸了耸肩，就换个话题。",
            "novel-actions:took-deep-breath" to "要是他深吸了一口气，再开始讲述也不迟。",
        )) {
            check(engine.mix(text, level = 3, minSpacing = 0).matches.none { it.word.id == id }) { text }
        }
    }

    @Test
    fun narrativeGrammarKeepsTheOriginalOutsideKnownUses() {
        val engine = MixReadEngine()
        for ((id, text) in listOf(
            "silent" to "几房的人已经搬走了，所以很寂静。",
            "patient" to "她耐心等水分散去。",
            "hesitation" to "她迟疑了一下，又看看门口。",
            "observe" to "记录写着观察时间。",
            "silent" to "他合上了《打破寂静》。",
            "observe" to "这是一组观察值。",
        )) {
            val result = engine.mix(text, level = 2, minSpacing = 0)
            check(result.matches.none { it.word.id == id }) { "$text -> ${result.text}" }
        }
        for ((id, text) in listOf(
            "patient" to "这样的等待也需要耐心。",
            "hesitation" to "她掩饰着一丝迟疑。",
            "silent" to "楼里只剩一阵短暂的寂静。",
            "observe" to "她仔细观察四周。",
        )) {
            val result = engine.mix(text, level = 2, minSpacing = 0)
            check(result.matches.single().word.id == id) { "$text -> ${result.text}" }
        }
    }

    @Test
    fun narrativeWordsRequireTheirOwnContextAndCompletePhrases() {
        val engine = MixReadEngine()
        for ((id, text) in listOf(
            "bitter-cold" to "我冒了严寒，继续赶路。",
            "bleak" to "萧索的荒村里没有灯。",
            "envelope" to "信封里只有一张纸。",
            "counter" to "他把纸放在柜台上。",
            "footsteps" to "门外传来一阵脚步声。",
            "handwriting" to "纸上的字迹已经模糊。",
            "faded" to "她拿起褪色的照片。",
            "stayed-silent" to "她沉默了一会儿，才开口。",
        )) {
            val result = engine.mix(text, level = 2, minSpacing = 0)
            check(result.matches.any { it.word.id == id }) { "$text -> ${result.text}" }
        }
        for ((id, text) in listOf(
            "bitter-cold" to "这里属于严寒地区。",
            "bleak" to "她正在重读《萧索的荒村》。",
            "envelope" to "他拆开信封纸。",
            "counter" to "张柜台上楼了。",
            "footsteps" to "录音文件只有一段脚步声波形。",
            "handwriting" to "纸上的字迹识别结果不准确。",
            "faded" to "那是褪色的照片馆。",
            "stayed-silent" to "如果她沉默了一会儿，先别催她。",
        )) {
            val result = engine.mix(text, level = 2, minSpacing = 0)
            check(result.matches.none { it.word.id == id }) { "$text -> ${result.text}" }
        }
        val name = "他在信封里找到了旧票。"
        check(engine.mix(name, protectedWords = listOf("信封")).text == name)
        val levelOne = engine.mix("她沉默了一会儿，才开口。", level = 1)
        check(levelOne.matches.none { it.word.id == "stayed-silent" })
    }

    @Test
    fun expandedVocabularyUsesConcreteNounAndAdjectiveContexts() {
        val engine = MixReadEngine()
        for ((original, english) in listOf(
            "她从厨房里走了出来。" to "kitchen",
            "他合上那本纸质笔记本。" to "notebook",
            "她迈过门槛，拿了灯。" to "threshold",
            "桌上摊着一张照片。" to "a photo",
            "她把一张照片夹进相册。" to "a photo",
            "她借给他一把雨伞。" to "an umbrella",
            "他走进昏暗的房间。" to "dim",
            "她显得不安。" to "uneasy",
            "他忽然停下。" to "suddenly",
        )) {
            check(engine.mix(original, level = 2, minSpacing = 0).matches.any { it.word.en == english }) { original }
        }
        for ((original, id) in listOf(
            "他们采购厨房用具。" to "kitchen",
            "他打开了笔记本电脑。" to "notebook",
            "入学的门槛很高。" to "threshold",
            "桌上摆着一个纸箱盖。" to "a-cardboard-box",
            "桌上摊着十一张照片。" to "a-photo",
            "这是第一张照片。" to "a-photo",
            "请看下一张照片。" to "a-photo",
            "快换掉这只手套。" to "gloves",
            "她重读《昏暗的房间》。" to "dim",
            "他成了昏暗的灯光师。" to "dim",
            "这件事造成不安。" to "uneasy",
        )) {
            check(engine.mix(original, level = 2, minSpacing = 0).matches.none { it.word.id == id }) { original }
        }
    }

    @Test
    fun completedActionPhrasesAvoidQuotedAndHypotheticalUses() {
        val engine = MixReadEngine()
        for ((original, english) in listOf(
            "她点了点头，走进门。" to "nodded",
            "他叹了口气，继续往前走。" to "sighed",
            "她回头看了一眼。" to "glanced back",
        )) {
            check(engine.mix(original, level = 3, minSpacing = 0).matches.any { it.word.en == english }) { original }
            check(engine.mix(original, level = 2, minSpacing = 0).matches.none { it.word.en == english }) { original }
        }
        for (original in listOf(
            "如果坐在那扇雕花的旧窗户旁边的女孩点了点头，我们就出发。",
            "要是没有听清，而她恰好点了点头，那就重新说明。",
            "等她点了点头再走。",
            "她说：『她点了点头。』",
        )) {
            check(engine.mix(original, level = 3, minSpacing = 0).matches.none { it.word.id == "nodded" }) { original }
        }
        val protected = "他回头看了一眼。"
        check(engine.mix(protected, level = 4, protectedWords = listOf("看了一眼")).text == protected)
        val directional = "她往后退了一步。"
        check(engine.mix(directional, level = 3).text == directional)
    }

    @Test
    fun wholeSentenceTranslationRequiresAStandaloneSentence() {
        val engine = MixReadEngine()
        check(engine.mix("她关好门。别着急。", level = 4).matches.single().word.id == "calm")
        val conditional = "如果已经找到表盘，就别着急。"
        check(engine.mix(conditional, level = 4).text == conditional)
    }

    companion object {
        /** Plain Kotlin entry point also exercised against an isolated old engine. */
        fun runChecks() {
            val engine = MixReadEngine()
            for (original in listOf(
                "耐心地观察", "林禾迟疑片刻", "林禾迟疑了片刻", "她迟疑着", "她迟疑地看着他",
                "四周寂静下来", "四周寂静了下来", "寂静的夜里", "寂静地等着",
            )) {
                val result = engine.mix(original, level = 1, minSpacing = 0)
                check(result.text == original && result.matches.isEmpty()) {
                    "Known non-noun use must retain Chinese: $original -> ${result.text}"
                }
            }
            for ((original, english) in listOf(
                "保持耐心" to "patience", "她的迟疑" to "hesitation", "打破寂静" to "silence",
            )) {
                val result = engine.mix(original, minSpacing = 0)
                check(result.matches.single().word.en == english)
                check(english in result.text)
            }

            // Invalid early occurrences must not consume uniqueness/density or win
            // a due-word slot over the later valid noun. Emoji offsets remain UTF-16.
            val original = "😀耐心地等待，她保持耐心。林禾迟疑片刻，她的迟疑。四周寂静下来，他打破寂静。"
            val states = mapOf("patient" to WordState(exposures = 1, dueMillis = 0))
            val result = engine.mix(original, level = 4, states = states, nowMillis = 1, minSpacing = 0)
            check(result.matches.size == 3)
            for ((zh, prefix) in listOf("耐心" to "保持", "迟疑" to "她的", "寂静" to "打破")) {
                val match = result.matches.single { it.word.zh == zh }
                check(match.originalStart == original.indexOf(prefix + zh) + prefix.length)
                check(original.substring(match.originalStart, match.originalEnd) == zh)
                check(result.text.substring(match.displayStart, match.displayEnd) == match.word.en)
                check(result.matchAt(match.displayStart) == match)
            }
            val restored = StringBuilder()
            var displayAt = 0
            for (match in result.matches) {
                restored.append(result.text, displayAt, match.displayStart).append(match.word.zh)
                displayAt = match.displayEnd
            }
            restored.append(result.text, displayAt, result.text.length)
            check(restored.toString() == original)
            check(states["patient"] == WordState(exposures = 1, dueMillis = 0))

            // A caller-provided adjective is outside the three curated noun mappings.
            val adjective = Word("custom-patient", "耐心", "patient", "adj.", "耐心的", "", 1, "general")
            check(MixReadEngine(listOf(adjective)).mix("耐心地观察").text == "patient地观察")
        }
    }
}

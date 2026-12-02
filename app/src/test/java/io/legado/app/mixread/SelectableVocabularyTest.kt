package io.legado.app.mixread

import io.legado.app.domain.mixread.MixReadReviewItem
import io.legado.app.domain.mixread.MixReadReviewProgress
import io.legado.app.feature.mixread.MixReadReviewPolicy
import io.legado.app.feature.reader.core.source.ReaderMixReadPlanner
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SelectableVocabularyTest {
    private fun plan(text: String, vocabulary: String, hints: Boolean = true) =
        ReaderMixReadPlanner.plan(text, 1, hints, emptyList(), vocabulary)

    @Test
    fun eachExtensionIsSelectedOnlyByItsOwnVocabulary() {
        val daily = "她拿出一把钥匙，打开了门。"
        val exam = "他犯了一个错误，随后道歉。"
        val dailyMatch = plan(daily, "novel-daily").single { it.tokenId == "novel-daily:a-key" }
        val examMatch = plan(exam, "exam-practice").single { it.tokenId == "exam-practice:a-mistake" }

        assertEquals("一把钥匙", daily.substring(dailyMatch.originalStart, dailyMatch.originalEnd))
        assertEquals("一个错误", exam.substring(examMatch.originalStart, examMatch.originalEnd))
        for (other in listOf("general", "technical", "exam-practice")) {
            assertFalse(plan(daily, other).any { it.tokenId == dailyMatch.tokenId })
        }
        for (other in listOf("general", "technical", "novel-daily")) {
            assertFalse(plan(exam, other).any { it.tokenId == examMatch.tokenId })
        }
        assertFalse(plan("她看到钥匙孔，推开门。", "novel-daily").any { it.tokenId == dailyMatch.tokenId })
    }

    @Test
    fun selectedWordKeepsHintAndReviewIdentity() {
        val text = "她拿出一把钥匙，打开了门。"
        val withHint = plan(text, "novel-daily").single { it.tokenId == "novel-daily:a-key" }
        val withoutHint = plan(text, "novel-daily", hints = false).single { it.tokenId == withHint.tokenId }
        assertEquals("一把钥匙", withHint.hint)
        assertEquals(null, withoutHint.hint)
        val card = MixReadReviewPolicy.card(MixReadReviewProgress(
            item = MixReadReviewItem("selected-word", withHint.tokenId, text),
        ))
        assertNotNull(card)
        assertEquals("一把钥匙", card?.correctMeaning)
        assertEquals(withHint.value, card?.english)
    }

    @Test
    fun legacyGeneralAndTechnicalKeepTheirExistingWords() {
        val general = "她按下门铃，然后站到一旁。"
        val technical = "程序把任务放入队列。"
        assertTrue(plan(general, "general").any { it.value == "doorbell" })
        assertTrue(plan(technical, "technical").any { it.tokenId == "queue" })
        assertFalse(plan(technical, "general").any { it.tokenId == "queue" })
        assertEquals(plan(general, "general"), plan(general, "unknown-vocabulary"))
    }
}

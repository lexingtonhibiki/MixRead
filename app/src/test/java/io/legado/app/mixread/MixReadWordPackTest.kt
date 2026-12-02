package io.legado.app.mixread

import io.legado.app.domain.mixread.MixReadReviewItem
import io.legado.app.domain.mixread.MixReadReviewProgress
import io.legado.app.feature.mixread.MixReadReviewPolicy
import io.legado.app.feature.reader.core.source.ReaderMixReadPlanner
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class MixReadWordPackTest {
    @Test
    fun lowDensityPackRequiresBothAnchorsAndKeepsDialogue() {
        fun plan(content: String) =
            ReaderMixReadPlanner.plan(content, 1, true, emptyList(), "general")
        assertEquals("doorbell", plan("她按下门铃，然后站到一旁。").single().value)
        assertTrue(plan("她按下门铃开关。").isEmpty())
        assertTrue(plan("她等待门铃，然后站到一旁。").isEmpty())
        assertTrue(plan("“她按下门铃，然后站到一旁。”").isEmpty())
    }

    @Test
    fun packagedWordUsesTheSameIdInReadingAndReview() {
        val content = "她耸了耸肩，继续往前走。"
        fun plan(level: Int, domain: String) =
            ReaderMixReadPlanner.plan(content, level, true, emptyList(), domain)
        assertTrue(plan(2, "general").isEmpty())
        assertTrue(plan(3, "technical").isEmpty())

        val replacement = plan(3, "general").single()
        assertEquals("novel-actions:shrugged", replacement.tokenId)
        assertEquals("shrugged", replacement.value)
        assertEquals("耸了耸肩", content.substring(replacement.originalStart, replacement.originalEnd))
        val card = MixReadReviewPolicy.card(MixReadReviewProgress(
            item = MixReadReviewItem("pack-word", replacement.tokenId, content),
        ))
        assertNotNull(card)
        assertEquals("耸了耸肩", card?.correctMeaning)
        assertEquals("shrugged", card?.english)
    }

    @Test
    fun packSchemaRejectsUnimplementedLanguageAndDuplicateIds() {
        val pack = """{"schemaVersion":1,"id":"sample","version":1,
            "sourceLanguage":"zh","targetLanguage":"en","domain":"general","entries":[{
            "id":"took-a-breath","source":"吸了口气","target":"took a breath","level":3,
            "partOfSpeech":"短语","meaning":"吸了口气","context":"completed-action"}]}"""
        assertEquals("sample:took-a-breath", MixReadLexicon.decode("[$pack]".encodeToByteArray()).contexts.keys.single().id)
        assertThrows(IllegalArgumentException::class.java) {
            MixReadLexicon.decode("[$pack,$pack]".encodeToByteArray())
        }
        assertThrows(IllegalArgumentException::class.java) {
            MixReadLexicon.decode("[${pack.replace("\"en\"", "\"ja\"")}]".encodeToByteArray())
        }
    }
}

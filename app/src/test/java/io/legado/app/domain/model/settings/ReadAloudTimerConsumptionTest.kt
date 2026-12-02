package io.legado.app.domain.model.settings

import org.junit.Assert.assertEquals
import org.junit.Test

class ReadAloudTimerConsumptionTest {
    private val armed = ReadAloudSettings(
        timerMode = ReadAloudTimerMode.Chapter.storageValue,
        timerChapters = 3,
        timerRevision = "selection-a",
    )

    @Test fun naturalCompletionPersistsRemainingQuotaAndEventuallyCloses() {
        val afterFirst = consumeChapterTimerSetting(armed, "selection-a", 3, 2)
        val afterSecond = consumeChapterTimerSetting(afterFirst, "selection-a", 2, 1)
        val exhausted = consumeChapterTimerSetting(afterSecond, "selection-a", 1, 0)
        assertEquals(2, afterFirst.timerChapters)
        assertEquals(1, afterSecond.timerChapters)
        assertEquals(0, exhausted.timerChapters)
        assertEquals("selection-a", exhausted.timerRevision)
    }

    @Test fun staleCompletionCannotEraseSameValueReselection() {
        val reselected = armed.copy(timerRevision = "selection-b")
        assertEquals(reselected, consumeChapterTimerSetting(reselected, "selection-a", 3, 2))
        val rearmedOne = armed.copy(timerChapters = 1, timerRevision = "selection-b")
        assertEquals(rearmedOne, consumeChapterTimerSetting(rearmedOne, "selection-a", 1, 0))
    }

    @Test fun laterModeOrAlreadyConsumedQuotaIsNotChanged() {
        val minute = armed.copy(timerMode = ReadAloudTimerMode.Minute.storageValue, ttsTimer = 5)
        assertEquals(minute, consumeChapterTimerSetting(minute, "selection-a", 3, 2))
        val alreadyAdvanced = armed.copy(timerChapters = 2)
        assertEquals(alreadyAdvanced, consumeChapterTimerSetting(alreadyAdvanced, "selection-a", 3, 2))
    }

    @Test fun migratedBlankRevisionStillConsumesExistingQuota() {
        val legacy = armed.copy(timerChapters = 1, timerRevision = "")
        assertEquals(0, consumeChapterTimerSetting(legacy, "", 1, 0).timerChapters)
    }
    @Test fun naturalMinuteExpiryClearsOnlyMatchingSelection() {
        val minute = ReadAloudSettings(
            timerMode = ReadAloudTimerMode.Minute.storageValue,
            ttsTimer = 1,
            timerRevision = "selection-a",
            finishCurrentChapterAfterTimer = true,
        )
        val consumed = consumeMinuteTimerSetting(minute, "selection-a")
        assertEquals(0, consumed.ttsTimer)
        assertEquals(true, consumed.finishCurrentChapterAfterTimer)
        val reselected = minute.copy(timerRevision = "selection-b")
        assertEquals(reselected, consumeMinuteTimerSetting(reselected, "selection-a"))
        val chapter = minute.copy(timerMode = ReadAloudTimerMode.Chapter.storageValue, timerChapters = 1)
        assertEquals(chapter, consumeMinuteTimerSetting(chapter, "selection-a"))
        val legacy = minute.copy(timerRevision = "")
        assertEquals(0, consumeMinuteTimerSetting(legacy, "").ttsTimer)
    }
}

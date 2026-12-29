package io.mixread.core.backup

import io.mixread.core.model.MixReadDailyStat
import io.mixread.core.model.MixReadPackIds
import io.mixread.core.model.MixReadReviewItem
import io.mixread.core.model.MixReadReviewProgress
import io.mixread.core.model.MixReadReviewState
import io.mixread.core.model.MixReadSettings
import io.mixread.core.model.MixReadWordState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class MixReadBackupSnapshotTest {
    @get:Rule
    val directory = TemporaryFolder()

    private val snapshot = MixReadBackupSnapshot(
        version = MixReadBackupSnapshot.VERSION,
        settings = MixReadSettings(
            level = 2,
            protectedWords = setOf("方宁", "南城"),
            hintScale = 0.55f,
            hintSpacingEm = 0.18f,
            reviewVoice = false,
            densityLevel = 2,
            difficultyMax = 4,
            enabledPackIds = setOf(MixReadPackIds.CORE_NOVEL, MixReadPackIds.EXAM_PRACTICE),
        ).normalized(),
        wordStates = mapOf(
            "patience" to MixReadWordState(
                exposures = 5,
                lastReviewAttemptId = "session:patience",
                lastReviewAttemptCorrect = false,
                lastExposurePageKey = "chapter:page",
                firstSeenMillis = 1000L,
                lastReviewedMillis = 2000L,
            ),
        ),
        reviewState = MixReadReviewState(
            current = MixReadReviewProgress(
                item = MixReadReviewItem("session:patience", "patience", "她还有耐心。"),
                phase = "correction",
                answeredCorrect = false,
            ),
            queue = listOf(MixReadReviewItem("session:glance", "glance", remedial = true)),
            pendingWords = mapOf("patience" to "她还有耐心。"),
            effectiveSeconds = 12.5,
            creditedPageKeys = listOf("chapter:page"),
            lastPromptAtMillis = 1200L,
            promptCooldownUntilMillis = 601200L,
            skipCount = 1,
            completed = 1,
            total = 3,
            partialPageSeconds = mapOf("chapter:partial" to 18.5),
            invitationCooldownUntilMillis = 301200L,
        ),
        dailyStats = mapOf(
            "2026-12-24" to MixReadDailyStat(
                newWords = 3,
                exposures = 8,
                reviewsAttempted = 3,
                reviewsCorrect = 2,
                sessionsCompleted = 1,
            ),
        ),
    )

    @Test
    fun roundTripKeepsReviewProgressAndUnchangedDueSentinel() {
        val encoded = snapshot.encode()
        assertEquals(-1, encoded.indexOf("english_accent"))
        assertEquals(-1, encoded.indexOf("vocab_floor_tier"))
        File(directory.root, MixReadBackupSnapshot.FILE_NAME).writeText(encoded)

        assertEquals(snapshot, MixReadBackupSnapshot.readFrom(directory.root))
        assertEquals(Long.MAX_VALUE, snapshot.wordStates.getValue("patience").dueMillis)
    }

    @Test
    fun legacyV1BackupRestoresAndMigratesLosslessly() {
        val legacyV1 = """
            {
              "version": 1,
              "settings": {
                "enabled": true,
                "level": 3,
                "hints": true,
                "autoSpeak": false,
                "protectedWords": ["方宁"],
                "domain": "exam-practice",
                "reviewEnabled": true,
                "reviewVoice": false,
                "reviewMinutes": 10,
                "hintScale": 0.45,
                "hintSpacingEm": 0.05
              },
              "wordStates": {
                "patience": {
                  "exposures": 4,
                  "correct": 2,
                  "familiar": true,
                  "dueMillis": 9223372036854775807,
                  "streak": 2,
                  "intervalMillis": 172800000,
                  "lastReviewAttemptId": "a1",
                  "lastReviewAttemptCorrect": true,
                  "lastExposurePageKey": "p1"
                }
              },
              "reviewState": {
                "queue": [],
                "current": null,
                "pendingWords": {"patience": "她保持耐心。"},
                "effectiveSeconds": 45.0,
                "creditedPageKeys": ["p1"],
                "lastPromptAtMillis": 100,
                "promptCooldownUntilMillis": 200,
                "skipCount": 1,
                "completed": 0,
                "total": 0
              }
            }
        """.trimIndent()
        File(directory.root, MixReadBackupSnapshot.FILE_NAME).writeText(legacyV1)

        val restored = checkNotNull(MixReadBackupSnapshot.readFrom(directory.root))
        assertEquals(MixReadBackupSnapshot.VERSION, restored.version)
        assertEquals(3, restored.settings.densityLevel)
        assertEquals(3, restored.settings.difficultyMax)
        assertEquals(setOf(MixReadPackIds.CORE_NOVEL, MixReadPackIds.EXAM_PRACTICE), restored.settings.enabledPackIds)
        assertEquals(MixReadPackIds.DEFAULT_LANGUAGE_PAIR, restored.settings.languagePair)
        assertEquals(4, restored.wordStates.getValue("patience").exposures)
        assertTrue(restored.wordStates.getValue("patience").familiar)
        assertEquals(Long.MAX_VALUE, restored.wordStates.getValue("patience").dueMillis)
        assertEquals(45.0, restored.reviewState.effectiveSeconds, 0.0)
    }

    @Test
    fun legacyArchiveWithNoMixReadEntryHasNoSnapshot() {
        assertNull(MixReadBackupSnapshot.readFrom(directory.root))
    }

    @Test
    fun rejectsTruncatedUnknownOverflowAndOutOfRangeWithoutLeakingPassage() {
        val file = File(directory.root, MixReadBackupSnapshot.FILE_NAME)
        val complete = snapshot.encode()
        val invalid = listOf(
            complete.dropLast(1),
            complete.replace("\"version\":2", "\"version\":99"),
            complete.replace("\"enabled\":true,", ""),
            complete.replace("\"reviewState\":{", "\"reviewState\":{\"unknown\":false,"),
            complete.replace("\"skipCount\":1", "\"skipCount\":-1"),
            complete.replace("\"reviewMinutes\":8", "\"reviewMinutes\":31"),
            complete.replace("9223372036854775807", "9223372036854775808"),
            "{\"secret\":\"绝密正文不应泄漏\"",
        )
        invalid.forEach { content ->
            file.writeText(content)
            val ex = assertThrows(IllegalArgumentException::class.java) {
                MixReadBackupSnapshot.readFrom(directory.root)
            }
            assertEquals("MixRead 备份文件损坏或版本不受支持", ex.message)
        }
    }
}

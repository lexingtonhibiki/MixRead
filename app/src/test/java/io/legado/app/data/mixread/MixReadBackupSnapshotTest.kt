package io.legado.app.data.mixread

import io.legado.app.domain.mixread.MixReadReviewItem
import io.legado.app.domain.mixread.MixReadReviewProgress
import io.legado.app.domain.mixread.MixReadReviewState
import io.legado.app.domain.mixread.MixReadSettings
import io.legado.app.domain.mixread.MixReadWordState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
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
            level = 3,
            protectedWords = setOf("方宁", "南城"),
            hintScale = 0.55f,
            hintSpacingEm = 0.18f,
            reviewVoice = false,
        ),
        wordStates = mapOf(
            "patience" to MixReadWordState(
                exposures = 5,
                lastReviewAttemptId = "session:patience",
                lastReviewAttemptCorrect = false,
                lastExposurePageKey = "chapter:page",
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
        ),
    )

    @Test
    fun roundTripKeepsReviewProgressAndUnchangedDueSentinel() {
        File(directory.root, MixReadBackupSnapshot.FILE_NAME).writeText(snapshot.encode())

        assertEquals(snapshot, MixReadBackupSnapshot.readFrom(directory.root))
        assertEquals(Long.MAX_VALUE, snapshot.wordStates.getValue("patience").dueMillis)
    }

    @Test
    fun legacyArchiveWithNoMixReadEntryHasNoSnapshot() {
        assertNull(MixReadBackupSnapshot.readFrom(directory.root))
    }

    @Test
    fun rejectsTruncatedPartialAndUnsupportedSnapshots() {
        val file = File(directory.root, MixReadBackupSnapshot.FILE_NAME)
        val complete = snapshot.encode()
        val invalid = listOf(
            complete.dropLast(1),
            complete.replace("\"version\":1", "\"version\":2"),
            complete.replace("\"enabled\":true,", ""),
            complete.replace("\"reviewState\":{", "\"reviewState\":{\"unknown\":false,"),
            complete.replace("\"skipCount\":1", "\"skipCount\":-1"),
            complete.replace("9223372036854775807", "9223372036854775808"),
        )
        invalid.forEach { content ->
            file.writeText(content)
            assertThrows(IllegalArgumentException::class.java) {
                MixReadBackupSnapshot.readFrom(directory.root)
            }
        }
    }
}

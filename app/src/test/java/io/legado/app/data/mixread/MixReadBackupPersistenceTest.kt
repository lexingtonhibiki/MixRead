package io.legado.app.data.mixread

import android.app.Application
import android.content.Context
import android.net.Uri
import io.legado.app.domain.mixread.MixReadReviewItem
import io.legado.app.domain.mixread.MixReadReviewProgress
import io.legado.app.domain.mixread.MixReadReviewState
import io.legado.app.domain.mixread.MixReadSettings
import io.legado.app.domain.mixread.MixReadWordState
import io.legado.app.help.storage.Restore
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import splitties.init.injectAsAppCtx
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34])
class MixReadBackupPersistenceTest {
    @Test
    fun restoresAllLocalDataAndRejectsInvalidZipEntryBeforeChangingIt() = runBlocking {
        val app = RuntimeEnvironment.getApplication()
        app.injectAsAppCtx()
        val preferences = app.getSharedPreferences("mixread_settings", Context.MODE_PRIVATE)
        val settings = MixReadSettings(level = 4, hintScale = 0.55f, reviewMinutes = 3)
        val words = mapOf("patience" to MixReadWordState(exposures = 2, lastExposurePageKey = "last-page"))
        val review = MixReadReviewState(
            current = MixReadReviewProgress(MixReadReviewItem("attempt", "patience", "她还有耐心。")),
            pendingWords = mapOf("patience" to "她还有耐心。"),
            skipCount = 1,
            total = 1,
            promptCooldownUntilMillis = 600_000,
        )

        MixReadRepository.update { settings }
        words.forEach { (id, state) -> MixReadRepository.updateWordState(id) { state } }
        MixReadRepository.updateReviewState { review }
        val folder = File(app.cacheDir, "mixread-backup-test").apply { mkdirs() }
        val snapshotFile = File(folder, MixReadBackupSnapshot.FILE_NAME)
        snapshotFile.writeText(MixReadRepository.exportBackup())
        val saved = preferences.all.toMap()

        MixReadRepository.update { MixReadSettings() }
        MixReadRepository.updateWordState("newer") { MixReadWordState(exposures = 1) }
        MixReadRepository.updateReviewState { MixReadReviewState() }
        MixReadRepository.restoreBackup(checkNotNull(MixReadBackupSnapshot.readFrom(folder)))

        assertEquals(settings, MixReadRepository.settings.value)
        assertEquals(words, MixReadRepository.wordStates.value)
        assertEquals(review, MixReadRepository.reviewState.value)
        assertEquals(saved, preferences.all)

        val badZip = File(folder, "broken.zip")
        ZipOutputStream(badZip.outputStream()).use { zip ->
            zip.putNextEntry(ZipEntry(MixReadBackupSnapshot.FILE_NAME))
            zip.write("{\"version\":1,\"reviewState\":{}}".toByteArray())
            zip.closeEntry()
        }
        val error = runCatching { Restore.restore(app, Uri.fromFile(badZip)) }.exceptionOrNull()
        assertTrue(error is IllegalArgumentException && error.message.orEmpty().contains("MixRead"))
        assertEquals(settings, MixReadRepository.settings.value)
        assertEquals(words, MixReadRepository.wordStates.value)
        assertEquals(review, MixReadRepository.reviewState.value)
        assertEquals(saved, preferences.all)
    }
}

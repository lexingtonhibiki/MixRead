package io.legado.app.help.storage

import org.junit.Assert.assertEquals
import org.junit.Test

class AutoBackupModeTest {
    @Test
    fun respectsAllModesWithWebDavReady() {
        for (mode in listOf("local", "both", "webdav")) {
            assertEquals(mode, resolveAutoBackupMode(mode, webDavReady = true))
        }
    }

    @Test
    fun keepsAutomaticBackupsLocalWhenWebDavIsUnavailable() {
        for (mode in listOf("local", "both", "webdav")) {
            assertEquals("local", resolveAutoBackupMode(mode, webDavReady = false))
        }
    }
}

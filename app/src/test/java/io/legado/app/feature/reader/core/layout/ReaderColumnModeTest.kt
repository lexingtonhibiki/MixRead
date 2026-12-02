package io.legado.app.feature.reader.core.layout

import io.legado.app.domain.model.settings.ReadSettings
import org.junit.Assert.assertEquals
import org.junit.Test

class ReaderColumnModeTest {
    @Test
    fun modesPreserveForcedLandscapeAndTabletRules() {
        assertEquals(1, ReaderColumnMode.SINGLE.columnCount(1600, 900, true, false))
        assertEquals(2, ReaderColumnMode.DOUBLE.columnCount(900, 1600, false, true))
        assertEquals(1, ReaderColumnMode.LANDSCAPE.columnCount(900, 1600, true, false))
        assertEquals(2, ReaderColumnMode.LANDSCAPE.columnCount(1600, 900, false, false))
        assertEquals(1, ReaderColumnMode.LANDSCAPE.columnCount(1600, 900, false, true))
        assertEquals(2, ReaderColumnMode.LANDSCAPE_OR_TABLET.columnCount(900, 1600, true, false))
        assertEquals(1, ReaderColumnMode.LANDSCAPE_OR_TABLET.columnCount(900, 1600, true, true))
        assertEquals(ReaderColumnMode.LANDSCAPE_OR_TABLET, ReaderColumnMode.fromPreference("3"))
        assertEquals(ReaderColumnMode.SINGLE, ReaderColumnMode.fromPreference("0"))
        assertEquals(ReaderColumnMode.SINGLE, ReaderColumnMode.fromPreference("unknown"))
    }

    @Test
    fun defaultAdaptsToViewportInsteadOfDeviceTypeOrOrientation() {
        val mode = ReaderColumnMode.fromPreference(ReadSettings().doubleHorizontalPage)
        assertEquals(ReaderColumnMode.ADAPTIVE, mode)
        assertEquals(1, mode.columnCount(839, 650, false, false, adaptiveMinWidthPx = 840))
        assertEquals(2, mode.columnCount(840, 1100, false, false, adaptiveMinWidthPx = 840))
        assertEquals(1, mode.columnCount(600, 1100, true, false, adaptiveMinWidthPx = 840))
        assertEquals(1, mode.columnCount(1120, 800, true, true, adaptiveMinWidthPx = 840))
        assertEquals(1, mode.columnCount(1120, 800, true, false, adaptiveMinWidthPx = 1200))
        assertEquals(1, mode.columnCount(1120, 800, true, false))
    }
}

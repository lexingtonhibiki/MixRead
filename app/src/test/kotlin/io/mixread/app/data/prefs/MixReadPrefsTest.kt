package io.mixread.app.data.prefs

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MixReadPrefsTest {

    private class FakeKeyValueStore : MixReadKeyValueStore {
        private val data = linkedMapOf<String, Any>()

        override fun getBoolean(key: String, defaultValue: Boolean): Boolean =
            data[key] as? Boolean ?: defaultValue

        override fun getInt(key: String, defaultValue: Int): Int =
            data[key] as? Int ?: defaultValue

        override fun getFloat(key: String, defaultValue: Float): Float =
            data[key] as? Float ?: defaultValue

        override fun getString(key: String, defaultValue: String): String =
            data[key] as? String ?: defaultValue

        @Suppress("UNCHECKED_CAST")
        override fun getStringSet(key: String, defaultValue: Set<String>): Set<String> =
            (data[key] as? Set<String>)?.toSet() ?: defaultValue

        override fun edit(block: MixReadKeyValueEditor.() -> Unit) {
            object : MixReadKeyValueEditor {
                override fun putBoolean(key: String, value: Boolean) { data[key] = value }
                override fun putInt(key: String, value: Int) { data[key] = value }
                override fun putFloat(key: String, value: Float) { data[key] = value }
                override fun putString(key: String, value: String) { data[key] = value }
                override fun putStringSet(key: String, value: Set<String>) { data[key] = value.toSet() }
                override fun remove(key: String) { data.remove(key) }
                override fun clear() { data.clear() }
            }.block()
        }
    }

    @Test
    fun defaultsMatchR16Spec() {
        val prefs = MixReadPrefs(FakeKeyValueStore())
        val s = prefs.current
        assertFalse(s.onboardingDone)
        assertTrue(s.mixreadEnabled)
        assertEquals(2, s.densityLevel)
        assertEquals(1, s.vocabFloorTier)
        assertEquals(6, s.vocabCeilingTier)
        assertEquals("zh-en", s.languagePair)
        assertEquals(MixReadPrefs.DEFAULT_ENABLED_PACKS, s.enabledPacks)
        assertTrue(s.hintsEnabled)
        assertEquals("en-US", s.englishAccent)
        assertFalse(s.autoSpeak)
        assertEquals(30, s.reviewMinutes)
        assertTrue(s.reviewEnabled)
        assertTrue(s.reviewVoice)
        assertTrue(s.protectedWords.isEmpty())
        assertEquals("auto", s.quotePolicy)
        assertEquals(19f, s.fontSizeSp, 0.001f)
        assertEquals(1.6f, s.lineSpacingEm, 0.001f)
        assertEquals("cover", s.pageTurnMode)
        assertEquals("mixread_paper", s.themeId)
        assertFalse(s.isDark)
        assertEquals("", s.bgAsset)
        assertFalse(s.eyeCareEnabled)
        assertEquals(6500, s.eyeCareKelvin)
        assertEquals("", s.updateMirrorUrl)
        assertTrue(s.tokenItalic)
        assertFalse(s.leftHandMode)
        assertEquals(MixReadPrefs.SWIPE_ACTION_NEXT_PAGE, s.swipeUpAction)
        assertEquals(MixReadPrefs.SWIPE_ACTION_TOGGLE_BOOKMARK, s.swipeDownAction)
    }

    @Test
    fun clampsAndNormalizesAllBoundedValues() {
        val store = FakeKeyValueStore()
        val prefs = MixReadPrefs(store)

        prefs.densityLevel = 99
        assertEquals(4, prefs.densityLevel)
        prefs.densityLevel = -3
        assertEquals(1, prefs.densityLevel)

        prefs.reviewMinutes = 5
        assertEquals(10, prefs.reviewMinutes)
        prefs.reviewMinutes = 120
        assertEquals(60, prefs.reviewMinutes)

        prefs.vocabFloorTier = 5
        prefs.vocabCeilingTier = 2
        // Setting ceiling below floor clamps floor down so floor <= ceiling always holds.
        assertEquals(2, prefs.vocabFloorTier)
        assertEquals(2, prefs.vocabCeilingTier)
        prefs.vocabFloorTier = 4
        assertEquals(4, prefs.vocabFloorTier)
        assertEquals(4, prefs.vocabCeilingTier)

        prefs.eyeCareKelvin = 1000
        assertEquals(2700, prefs.eyeCareKelvin)
        prefs.eyeCareKelvin = 9999
        assertEquals(6500, prefs.eyeCareKelvin)

        prefs.englishAccent = "en_uk"
        assertEquals("en-GB", prefs.englishAccent)
        prefs.englishAccent = "invalid"
        assertEquals("en-US", prefs.englishAccent)

        prefs.fontSizeSp = Float.NaN
        assertEquals(MixReadPrefs.DEFAULT_FONT_SIZE_SP, prefs.fontSizeSp, 0.001f)
        prefs.lineSpacingEm = Float.POSITIVE_INFINITY
        assertEquals(MixReadPrefs.DEFAULT_LINE_SPACING_EM, prefs.lineSpacingEm, 0.001f)

        prefs.updateMirrorUrl = "http://insecure.example.com"
        assertEquals("", prefs.updateMirrorUrl)
        prefs.updateMirrorUrl = "https://mirror.example.com/gh/"
        assertEquals("https://mirror.example.com/gh", prefs.updateMirrorUrl)

        prefs.pageTurnMode = "CURL"
        assertEquals("curl", prefs.pageTurnMode)
        prefs.pageTurnMode = "unknown"
        assertEquals("cover", prefs.pageTurnMode)

        prefs.enabledPacks = setOf("  ", "")
        assertEquals(MixReadPrefs.DEFAULT_ENABLED_PACKS, prefs.enabledPacks)

        prefs.tokenItalic = false
        assertFalse(prefs.tokenItalic)
        prefs.leftHandMode = true
        assertTrue(prefs.leftHandMode)
        prefs.swipeUpAction = "OPEN_MENU"
        assertEquals(MixReadPrefs.SWIPE_ACTION_OPEN_MENU, prefs.swipeUpAction)
        prefs.swipeUpAction = "bogus"
        assertEquals(MixReadPrefs.SWIPE_ACTION_NEXT_PAGE, prefs.swipeUpAction)
        prefs.swipeDownAction = "prev_page"
        assertEquals(MixReadPrefs.SWIPE_ACTION_PREV_PAGE, prefs.swipeDownAction)
        prefs.swipeDownAction = "invalid"
        assertEquals(MixReadPrefs.SWIPE_ACTION_TOGGLE_BOOKMARK, prefs.swipeDownAction)

        // Reloading from backing store preserves every persisted field.
        val reloaded = MixReadPrefs(store)
        assertEquals(prefs.current, reloaded.current)
    }

    @Test
    fun stateFlowEmitsUpdates() {
        val prefs = MixReadPrefs(FakeKeyValueStore())
        prefs.reviewMinutes = 45
        prefs.eyeCareEnabled = true
        prefs.eyeCareKelvin = 3500
        assertEquals(45, prefs.state.value.reviewMinutes)
        assertTrue(prefs.state.value.eyeCareEnabled)
        assertEquals(3500, prefs.state.value.eyeCareKelvin)
    }
}

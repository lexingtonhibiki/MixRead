package io.legado.app.data.mixread

import android.app.Application
import android.content.Context
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import splitties.init.injectAsAppCtx

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34])
class MixReadHintSettingsPersistenceTest {
    @Test fun storedHintAppearanceIsReadAndUpdatesCommitNormalizedFloats() = runBlocking {
        val application = RuntimeEnvironment.getApplication()
        application.injectAsAppCtx()
        val preferences = application.getSharedPreferences("mixread_settings", Context.MODE_PRIVATE)
        check(preferences.edit().clear()
            .putFloat("hint_scale", 0.55f)
            .putFloat("hint_spacing_em", 0.18f)
            .commit())

        assertEquals(0.55f, MixReadRepository.currentSettings.hintScale, 0.0001f)
        assertEquals(0.18f, MixReadRepository.currentSettings.hintSpacingEm, 0.0001f)

        MixReadRepository.update { it.copy(hintScale = 0.60f, hintSpacingEm = 0.25f) }
        assertEquals(0.60f, preferences.getFloat("hint_scale", -1f), 0.0001f)
        assertEquals(0.25f, preferences.getFloat("hint_spacing_em", -1f), 0.0001f)

        MixReadRepository.update { it.copy(hintScale = Float.NaN, hintSpacingEm = Float.POSITIVE_INFINITY) }
        assertEquals(0.40f, MixReadRepository.currentSettings.hintScale, 0.0001f)
        assertEquals(0.02f, MixReadRepository.currentSettings.hintSpacingEm, 0.0001f)
        assertEquals(0.40f, preferences.getFloat("hint_scale", -1f), 0.0001f)
        assertEquals(0.02f, preferences.getFloat("hint_spacing_em", -1f), 0.0001f)
    }
}

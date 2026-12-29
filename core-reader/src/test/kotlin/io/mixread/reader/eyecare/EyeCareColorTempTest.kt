package io.mixread.reader.eyecare

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class EyeCareColorTempTest {

    private val identity = floatArrayOf(
        1f, 0f, 0f, 0f, 0f,
        0f, 1f, 0f, 0f, 0f,
        0f, 0f, 1f, 0f, 0f,
        0f, 0f, 0f, 1f, 0f,
    )

    @Test
    fun `6500K and intensity 0 produce strict identity matrix`() {
        assertEquals(6500, EyeCareColorTemp.kelvinForIntensity(0))
        assertEquals(2700, EyeCareColorTemp.kelvinForIntensity(100))
        assertTrue(EyeCareColorTemp.isIdentityKelvin(6500))
        assertFalse(EyeCareColorTemp.isIdentityKelvin(6499))

        assertArrayEquals(identity, EyeCareColorTemp.matrixValuesForKelvin(6500), 0f)
        assertArrayEquals(identity, EyeCareColorTemp.matrixValuesForIntensity(0), 0f)

        val scratch = FloatArray(20) { 99f }
        EyeCareColorTemp.writeMatrixValuesForKelvin(6500, scratch)
        assertArrayEquals(identity, scratch, 0f)
    }

    @Test
    fun `writeMatrixValuesForKelvin matches allocating matrixValuesForKelvin across full range`() {
        val scratch = FloatArray(20)
        for (kelvin in 6500 downTo 2700 step 37) {
            EyeCareColorTemp.writeMatrixValuesForKelvin(kelvin, scratch)
            assertArrayEquals(EyeCareColorTemp.matrixValuesForKelvin(kelvin), scratch, 0f)
        }
    }

    @Test
    fun `blackbody curve is strictly monotonic decreasing in G and B from 6500K to 2700K`() {
        var prevG = Float.MAX_VALUE
        var prevB = Float.MAX_VALUE
        for (kelvin in 6500 downTo 2700) {
            val gains = EyeCareColorTemp.rgbGainsForKelvin(kelvin)
            assertEquals("R must remain 1.0 at ${kelvin}K", 1f, gains[0], 0f)
            assertTrue("G finite and in (0,1] at ${kelvin}K", gains[1].isFinite() && gains[1] > 0f && gains[1] <= 1f)
            assertTrue("B finite and in (0,1] at ${kelvin}K", gains[2].isFinite() && gains[2] > 0f && gains[2] <= 1f)
            assertTrue("G must strictly decrease at ${kelvin}K", gains[1] < prevG)
            assertTrue("B must strictly decrease at ${kelvin}K", gains[2] < prevB)
            prevG = gains[1]
            prevB = gains[2]
        }

        // Regression against legacy 0->1 cliff jump (was ~6% G / ~11% B)
        val m0 = EyeCareColorTemp.matrixValuesForIntensity(0)
        val m1 = EyeCareColorTemp.matrixValuesForIntensity(1)
        assertTrue("0->1 green jump too large: ${m0[6] - m1[6]}", m0[6] - m1[6] < 0.01f)
        assertTrue("0->1 blue jump too large: ${m0[12] - m1[12]}", m0[12] - m1[12] < 0.01f)
    }

    @Test
    fun `OLED pure black and transparent pixels stay strictly unchanged at all temperatures`() {
        val pureBlack = 0xFF000000.toInt()
        val transparent = 0x00000000
        listOf(6500, 6000, 5000, 4000, 3500, 3000, 2700).forEach { kelvin ->
            val matrix = EyeCareColorTemp.matrixValuesForKelvin(kelvin)
            assertEquals("R offset must be 0", 0f, matrix[4], 0f)
            assertEquals("G offset must be 0", 0f, matrix[9], 0f)
            assertEquals("B offset must be 0", 0f, matrix[14], 0f)
            assertEquals("A offset must be 0", 0f, matrix[19], 0f)
            assertEquals("OLED black tainted at ${kelvin}K", pureBlack, EyeCareColorTemp.applyMatrixToArgb(pureBlack, matrix))
            assertEquals("Transparent tainted at ${kelvin}K", transparent, EyeCareColorTemp.applyMatrixToArgb(transparent, matrix))

            val tint = EyeCareColorTemp.multiplyTintArgbForKelvin(kelvin)
            assertEquals(0xFF, (tint ushr 24) and 0xFF)
            assertEquals(0xFF, (tint ushr 16) and 0xFF)
        }

        val warmedWhite = EyeCareColorTemp.applyMatrixToArgb(
            0xFFFFFFFF.toInt(),
            EyeCareColorTemp.matrixValuesForKelvin(3000),
        )
        val r = (warmedWhite ushr 16) and 0xFF
        val g = (warmedWhite ushr 8) and 0xFF
        val b = warmedWhite and 0xFF
        assertEquals(255, r)
        assertTrue("Expected R > G > B at 3000K, got ($r,$g,$b)", g in (b + 1) until r)
    }

    @Test
    fun `boundary NaN and Infinity clamping stays safe`() {
        assertEquals(6500, EyeCareColorTemp.clampKelvin(Int.MAX_VALUE))
        assertEquals(2700, EyeCareColorTemp.clampKelvin(Int.MIN_VALUE))
        assertEquals(6500, EyeCareColorTemp.clampKelvin(Float.NaN))
        assertEquals(6500, EyeCareColorTemp.clampKelvin(Float.POSITIVE_INFINITY))
        assertEquals(2700, EyeCareColorTemp.clampKelvin(Float.NEGATIVE_INFINITY))
        assertEquals(6500, EyeCareColorTemp.clampKelvin(Double.NaN))
        assertEquals(6500, EyeCareColorTemp.clampKelvin(Double.POSITIVE_INFINITY))
        assertEquals(2700, EyeCareColorTemp.clampKelvin(Double.NEGATIVE_INFINITY))
        assertEquals(0, EyeCareColorTemp.clampIntensity(-50))
        assertEquals(100, EyeCareColorTemp.clampIntensity(250))

        EyeCareColorTemp.presets.forEach { preset ->
            val roundTripped = EyeCareColorTemp.kelvinForIntensity(EyeCareColorTemp.intensityForKelvin(preset.kelvin))
            val matches = EyeCareColorTemp.presets.filter { EyeCareColorTemp.isPresetSelected(roundTripped, it) }
            assertEquals(listOf(preset), matches)
        }
    }

    @Test
    fun `live preview priority and late-night quiet threshold at 3500K`() {
        EyeProtectionPreviewState.clear()
        assertNull(EyeCareColorTemp.resolveEffectiveKelvin(enabled = false, intensity = 50))
        assertNull(EyeCareColorTemp.resolveEffectiveKelvin(enabled = true, intensity = 0))
        assertEquals(4600, EyeCareColorTemp.resolveEffectiveKelvin(enabled = true, intensity = 50))
        assertEquals(3200, EyeCareColorTemp.resolveEffectiveKelvin(enabled = false, intensity = 0, previewKelvin = 3200))
        assertNull(EyeCareColorTemp.resolveEffectiveKelvin(enabled = true, intensity = 80, previewKelvin = 6500))

        assertEquals(3500, EyeCareColorTemp.resolveEffectiveKelvinFromKelvin(enabled = true, persistedKelvin = 3500, previewKelvin = null))
        assertNull(EyeCareColorTemp.resolveEffectiveKelvinFromKelvin(enabled = false, persistedKelvin = 3000, previewKelvin = null))

        assertFalse(EyeCareColorTemp.isNightQuietKelvin(null))
        assertFalse(EyeCareColorTemp.isNightQuietKelvin(3501))
        assertTrue(EyeCareColorTemp.isNightQuietKelvin(3500))
        assertTrue(EyeCareColorTemp.isNightQuietKelvin(2700))

        EyeProtectionPreviewState.update(1000)
        assertEquals(2700, EyeProtectionPreviewState.previewKelvin.value)
        EyeProtectionPreviewState.update(9000)
        assertEquals(6500, EyeProtectionPreviewState.previewKelvin.value)
        EyeProtectionPreviewState.update(Float.NaN)
        assertEquals(6500, EyeProtectionPreviewState.previewKelvin.value)
        EyeProtectionPreviewState.clear()
        assertNull(EyeProtectionPreviewState.previewKelvin.value)
    }

    @Test
    fun `EyeCareViewEffect tracks effective kelvin and night quiet state`() {
        EyeProtectionPreviewState.clear()
        EyeCareViewEffect.updatePersistedKelvin(enabled = false, kelvin = 3000)
        assertNull(EyeCareViewEffect.currentEffectiveKelvin())
        assertFalse(EyeCareViewEffect.isNightQuietActive())

        EyeCareViewEffect.updatePersistedKelvin(enabled = true, kelvin = 3400)
        assertEquals(3400, EyeCareViewEffect.currentEffectiveKelvin())
        assertTrue(EyeCareViewEffect.isNightQuietActive())

        // Live preview overrides persisted state without touching persisted kelvin
        EyeProtectionPreviewState.update(5000)
        assertEquals(5000, EyeCareViewEffect.currentEffectiveKelvin())
        assertFalse(EyeCareViewEffect.isNightQuietActive())

        EyeProtectionPreviewState.clear()
        assertEquals(3400, EyeCareViewEffect.currentEffectiveKelvin())
        EyeCareViewEffect.updatePersistedKelvin(enabled = false, kelvin = EyeCareColorTemp.MAX_KELVIN)
    }
}

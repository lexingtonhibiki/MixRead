package io.mixread.reader.layout

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MixReadHintStylePolicyTest {
    private val oledBlack = 0xFF000000.toInt()
    private val darkText = 0xFFADADAD.toInt()
    private val lightPaper = 0xFFF7F5F0.toInt()
    private val lightText = 0xFF30352F.toInt()

    @Test
    fun `dark oled black meets WCAG AA for stage 0 and 3_0 for stage 1 without double multiplication`() {
        val stage0 = MixReadHintStylePolicy.resolve(MixReadHintStylePolicy.STAGE_INTRO, oledBlack)
        assertTrue(stage0.isDarkBackground)
        assertTrue(stage0.showHint)
        assertEquals(0.76f, stage0.hintAlpha, 1e-6f)
        assertTrue(stage0.showUnderline)
        assertEquals(0.42f, stage0.underlineAlpha, 1e-6f)

        val stage0Color = MixReadHintStylePolicy.blendOver(darkText, oledBlack, stage0.hintAlpha)
        assertEquals(0xFF838383.toInt(), stage0Color)
        val stage0Cr = MixReadHintStylePolicy.contrastRatio(stage0Color, oledBlack)
        assertTrue("Expected stage 0 dark CR >= 4.5, got $stage0Cr", stage0Cr >= 4.5)
        assertEquals(5.54, stage0Cr, 0.02)

        val stage1 = MixReadHintStylePolicy.resolve(MixReadHintStylePolicy.STAGE_FAMILIAR, oledBlack)
        assertTrue(stage1.isDarkBackground)
        assertTrue(stage1.showHint)
        // Must be direct 0.55f, never 0.76f * 0.55f (= 0.418f)
        assertEquals(0.55f, stage1.hintAlpha, 1e-6f)
        assertTrue(stage1.showUnderline)
        assertEquals(0.42f, stage1.underlineAlpha, 1e-6f)

        val stage1Color = MixReadHintStylePolicy.blendOver(darkText, oledBlack, stage1.hintAlpha)
        assertEquals(0xFF5F5F5F.toInt(), stage1Color)
        val stage1Cr = MixReadHintStylePolicy.contrastRatio(stage1Color, oledBlack)
        assertTrue("Expected stage 1 dark CR >= 3.0, got $stage1Cr", stage1Cr >= 3.0)
        assertEquals(3.29, stage1Cr, 0.02)
    }

    @Test
    fun `light background uses gentle direct alphas`() {
        val stage0 = MixReadHintStylePolicy.resolve(MixReadHintStylePolicy.STAGE_INTRO, lightPaper)
        assertFalse(stage0.isDarkBackground)
        assertTrue(stage0.showHint)
        assertEquals(0.62f, stage0.hintAlpha, 1e-6f)
        assertTrue(stage0.showUnderline)
        assertEquals(0.30f, stage0.underlineAlpha, 1e-6f)

        val stage1 = MixReadHintStylePolicy.resolve(MixReadHintStylePolicy.STAGE_FAMILIAR, lightPaper)
        assertFalse(stage1.isDarkBackground)
        assertTrue(stage1.showHint)
        assertEquals(0.42f, stage1.hintAlpha, 1e-6f)
        assertTrue(stage1.showUnderline)
        assertEquals(0.30f, stage1.underlineAlpha, 1e-6f)

        // Ensure hintColorArgb preserves RGB channels and applies only direct alpha.
        val expectedAlpha = kotlin.math.round(0.62f * 255f).toInt()
        val expectedArgb = (lightText and 0x00FFFFFF) or (expectedAlpha shl 24)
        assertEquals(expectedArgb, stage0.hintColorArgb(lightText))
    }

    @Test
    fun `stage 2 bare read and stage 3 retired hide hint and underline`() {
        for (bg in listOf(oledBlack, lightPaper)) {
            for (stage in listOf(MixReadHintStylePolicy.STAGE_BARE_READ, MixReadHintStylePolicy.STAGE_RETIRED, 5)) {
                val style = MixReadHintStylePolicy.resolve(stage, bg)
                assertFalse(style.showHint)
                assertEquals(0f, style.hintAlpha, 1e-6f)
                assertFalse(style.showUnderline)
                assertEquals(0f, style.underlineAlpha, 1e-6f)
            }
        }
    }

    @Test
    fun `hints disabled suppresses hint and underline regardless of stage`() {
        val style = MixReadHintStylePolicy.resolve(
            stage = MixReadHintStylePolicy.STAGE_INTRO,
            bgArgb = oledBlack,
            hintsEnabled = false,
        )
        assertFalse(style.showHint)
        assertEquals(0f, style.hintAlpha, 1e-6f)
        assertFalse(style.showUnderline)
        assertEquals(0f, style.underlineAlpha, 1e-6f)
    }

    @Test
    fun `luminance detection classifies common reading themes accurately`() {
        assertTrue(MixReadHintStylePolicy.isDarkBackground(0xFF000000.toInt()))
        assertTrue(MixReadHintStylePolicy.isDarkBackground(0xFF121212.toInt()))
        assertTrue(MixReadHintStylePolicy.isDarkBackground(0xFF1E1E1E.toInt()))
        assertTrue(MixReadHintStylePolicy.isDarkBackground(0xFF2B2B2B.toInt()))

        assertFalse(MixReadHintStylePolicy.isDarkBackground(0xFFF7F5F0.toInt()))
        assertFalse(MixReadHintStylePolicy.isDarkBackground(0xFFCCE8CF.toInt()))
        assertFalse(MixReadHintStylePolicy.isDarkBackground(0xFFE8DFC8.toInt()))
        assertFalse(MixReadHintStylePolicy.isDarkBackground(0xFFFFFFFF.toInt()))
    }
}

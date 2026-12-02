package io.legado.app.data.repository

import io.legado.app.help.config.ReadBookConfig
import io.legado.app.utils.GSON
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test

class MixReadStyleUpgradeTest {
    private val replacement = ReadBookConfig.Config(name = "MixRead", lineSpacingExtra = 12)

    @Test fun untouchedPreviewIsUpgradedIncludingSerializedDefaults() {
        val json = javaClass.getResource("/mixread/read-config-03.json")!!.readText()
        val saved = GSON.fromJson(json, ReadBookConfig.Config::class.java)
        assertEquals(MixReadStyleUpgrade.preview03, saved)
        assertSame(replacement, MixReadStyleUpgrade.upgrade(saved, replacement))
    }

    @Test fun personalTypographyAndOtherThemesArePreserved() {
        val original = MixReadStyleUpgrade.preview03
        listOf(
            original.copy(textSize = 19),
            original.copy(paddingLeft = 23),
            original.copy(lineSpacingExtra = 11),
            original.copy(textFont = "/personal-font.ttf"),
            original.copy(bgStr = "#FFFFFF"),
            original.copy(name = "我的排版"),
            replacement,
        ).forEach { custom ->
            assertSame(custom, MixReadStyleUpgrade.upgrade(custom, replacement))
        }
    }
}

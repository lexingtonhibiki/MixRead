package io.legado.app.platform.mixread

import io.legado.app.mixread.CuratedWords
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class MixReadPronunciationAssetsTest {
    @Test
    fun allCuratedEnglishTermsHaveBundledPronunciation() {
        val names = CuratedWords.entries
            .groupBy { mixReadPronunciationSlug(it.en) }
        assertTrue(names.keys.none(String::isEmpty))
        assertTrue(names.values.all { entries -> entries.map { it.en }.distinct().size == 1 })

        val audio = File("src/main/assets/mixread/pronunciation/en-us")
            .listFiles { file -> file.extension == "mp3" }
            .orEmpty()
        assertEquals(names.keys, audio.map { it.nameWithoutExtension }.toSet())
        assertTrue(audio.all { it.length() >= 256 })
    }
}

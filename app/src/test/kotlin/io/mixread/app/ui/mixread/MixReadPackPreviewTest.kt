package io.mixread.app.ui.mixread

import io.mixread.core.model.MixReadRule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MixReadPackPreviewTest {
    private val sampleRules = listOf(
        MixReadRule(id = "p:boy", source = "男孩", target = "boy", gloss = "少年", tier = 1),
        MixReadRule(id = "p:threshold", source = "门槛", target = "threshold", gloss = "界限；阈值", tier = 4),
        MixReadRule(id = "p:coroutine", source = "协程", target = "coroutine", gloss = "轻量线程", tier = 6),
    )

    @Test
    fun emptyQueryAndNullTierReturnsAll() {
        assertEquals(sampleRules, filterPackPreviewRules(sampleRules, "", null))
        assertEquals(sampleRules, filterPackPreviewRules(sampleRules, "   ", null))
    }

    @Test
    fun filtersCaseInsensitivelyBySourceTargetAndGloss() {
        assertEquals(listOf("p:boy"), filterPackPreviewRules(sampleRules, "男孩", null).map { it.id })
        assertEquals(listOf("p:threshold"), filterPackPreviewRules(sampleRules, "THRESH", null).map { it.id })
        assertEquals(listOf("p:coroutine"), filterPackPreviewRules(sampleRules, "轻量", null).map { it.id })
    }

    @Test
    fun combinesTierFilterAndQuery() {
        assertEquals(listOf("p:threshold"), filterPackPreviewRules(sampleRules, "", 4).map { it.id })
        assertEquals(listOf("p:coroutine"), filterPackPreviewRules(sampleRules, "线程", 6).map { it.id })
        assertTrue(filterPackPreviewRules(sampleRules, "threshold", 1).isEmpty())
    }
}

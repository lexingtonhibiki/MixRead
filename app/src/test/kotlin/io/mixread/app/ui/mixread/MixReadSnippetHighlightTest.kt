package io.mixread.app.ui.mixread

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class MixReadSnippetHighlightTest {

    @Test
    fun findsSingleWordOccurrence() {
        val snippet = "那个男孩拿起了桌上的旧信封。"
        val range = findSnippetHighlightRange(snippet, "男孩")
        assertEquals(2..3, range)
        assertEquals("男孩", snippet.substring(range!!))
    }

    @Test
    fun choosesOccurrenceClosestToSnippetCenterWhenRepeated() {
        val snippet = "出口很窄，沿着光走终于看到出口，大家向出口跑去"
        val range = findSnippetHighlightRange(snippet, "出口")
        assertEquals(13..14, range)
        assertEquals("出口", snippet.substring(range!!))
    }

    @Test
    fun returnsNullForBlankOrMissingInputs() {
        assertNull(findSnippetHighlightRange("", "男孩"))
        assertNull(findSnippetHighlightRange("男孩拿起了信封", ""))
        assertNull(findSnippetHighlightRange("男孩拿起了信封", "   "))
        assertNull(findSnippetHighlightRange("男孩拿起了信封", "女孩"))
    }
}

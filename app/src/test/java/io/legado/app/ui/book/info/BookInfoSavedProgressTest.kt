package io.legado.app.ui.book.info

import io.legado.app.data.entities.Book
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class BookInfoSavedProgressTest {
    @Test
    fun existingCopyUsesItsOwnProgressInsteadOfSameTitleSibling() = runBlocking {
        val draft = Book(bookUrl = "active", name = "Book", author = "Author")
        val active = draft.copy(durChapterIndex = 607, durChapterPos = 42, durChapterTitle = "chapter 608")
        var nameLookup = false
        copySavedBookProgress(draft, { if (it == "active") active else null }, { _, _ ->
            nameLookup = true
            draft.copy(bookUrl = "stale", durChapterIndex = 0)
        })
        assertEquals(607, draft.durChapterIndex)
        assertEquals(42, draft.durChapterPos)
        assertEquals("chapter 608", draft.durChapterTitle)
        assertFalse(nameLookup)
    }

    @Test
    fun unsavedCopyRetainsLegacyNameAuthorFallback() = runBlocking {
        val draft = Book(bookUrl = "new", name = "Book", author = "Author")
        val old = draft.copy(bookUrl = "old", durChapterIndex = 8, durChapterPos = 12, durChapterTitle = "chapter 9")
        copySavedBookProgress(draft, { null }, { name, author ->
            if (name == "Book" && author == "Author") old else null
        })
        assertEquals(8, draft.durChapterIndex)
        assertEquals(12, draft.durChapterPos)
        assertEquals("chapter 9", draft.durChapterTitle)
    }

    @Test
    fun noSavedCopyLeavesDraftProgressUntouched() = runBlocking {
        val draft = Book(bookUrl = "new", durChapterIndex = 5, durChapterPos = 10, durChapterTitle = "chapter 6")
        copySavedBookProgress(draft, { null }, { _, _ -> null })
        assertEquals(5, draft.durChapterIndex)
        assertEquals(10, draft.durChapterPos)
        assertEquals("chapter 6", draft.durChapterTitle)
    }
}

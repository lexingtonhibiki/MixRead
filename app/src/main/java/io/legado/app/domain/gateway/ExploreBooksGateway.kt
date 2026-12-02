package io.legado.app.domain.gateway

import io.legado.app.data.entities.BookSource
import io.legado.app.data.entities.SearchBook

interface ExploreBooksGateway {
    suspend fun getBookSource(sourceUrl: String): BookSource?
    fun canPaginate(bookSource: BookSource, url: String): Boolean = true
    suspend fun exploreBooks(
        bookSource: BookSource,
        url: String,
        page: Int,
        key: String? = null
    ): List<SearchBook>
    suspend fun saveSearchBooks(books: List<SearchBook>)
}

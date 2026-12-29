package io.mixread.app.data.repository

import io.mixread.app.data.db.BookSourceDao
import io.mixread.app.data.db.BookSourceEntity
import kotlinx.coroutines.flow.Flow

/**
 * 33-field BookSource repository capable of storing and querying 2,380+ sources smoothly.
 */
class BookSourceRepository(
    private val bookSourceDao: BookSourceDao,
) {
    fun observeAll(): Flow<List<BookSourceEntity>> = bookSourceDao.observeAll()

    suspend fun getAll(): List<BookSourceEntity> = bookSourceDao.getAll()

    suspend fun getEnabled(): List<BookSourceEntity> = bookSourceDao.getEnabled()

    suspend fun getEnabledExplore(): List<BookSourceEntity> = bookSourceDao.getEnabledExplore()

    suspend fun findByUrl(url: String): BookSourceEntity? = bookSourceDao.findByUrl(url)

    suspend fun count(): Int = bookSourceDao.count()

    suspend fun countEnabled(): Int = bookSourceDao.countEnabled()

    suspend fun upsert(source: BookSourceEntity) {
        bookSourceDao.upsert(source)
    }

    suspend fun upsertAll(sources: List<BookSourceEntity>) {
        if (sources.isNotEmpty()) {
            sources.chunked(UPSERT_CHUNK_SIZE).forEach { chunk ->
                bookSourceDao.upsertAll(chunk)
            }
        }
    }

    suspend fun setEnabled(url: String, enabled: Boolean) {
        bookSourceDao.setEnabled(url, enabled)
    }

    suspend fun updateRespondTime(url: String, respondTimeMs: Long) {
        bookSourceDao.updateRespondTime(url, respondTimeMs.coerceAtLeast(0L))
    }

    suspend fun deleteByUrl(url: String) {
        bookSourceDao.deleteByUrl(url)
    }

    companion object {
        // Chunk large imports (e.g., 2,380 sources) to keep SQLite bind parameters well under limits.
        private const val UPSERT_CHUNK_SIZE = 250
    }
}

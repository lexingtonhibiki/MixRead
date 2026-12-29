package io.mixread.app.ui.search

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Bounded concurrent streaming search runner designed for 2,380+ enabled book sources.
 *
 * - Runs at most [maxConcurrency] sources in parallel (default 16) so sockets/CPU never saturate.
 * - Enforces [perSourceTimeoutMs] per source so slow/dead sources never stall fast results.
 * - Emits incremental snapshots sorted by response latency ascending.
 * - Cancels cleanly when the collector cancels or a new search supersedes it.
 */
data class SearchSourceTarget(
    val sourceUrl: String,
    val sourceName: String,
    val knownRespondTimeMs: Long = 180_000L,
)

data class SearchBatchEvent(
    val searchedCount: Int,
    val totalSources: Int,
    val newResults: List<SearchResultItem>,
    val fastestLatencyMs: Long? = null,
)

class ConcurrentBookSearcher(
    private val maxConcurrency: Int = DEFAULT_MAX_CONCURRENCY,
    private val perSourceTimeoutMs: Long = DEFAULT_PER_SOURCE_TIMEOUT_MS,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) {
    /**
     * Streams search results across [sources]. Fastest/historically responsive sources are
     * dispatched first; failures on individual sources are isolated and never abort the stream.
     */
    fun searchStream(
        query: String,
        sources: List<SearchSourceTarget>,
        executeSource: suspend (source: SearchSourceTarget, query: String) -> List<SearchResultItem>,
    ): Flow<SearchBatchEvent> = channelFlow {
        val trimmed = query.trim()
        if (trimmed.isEmpty() || sources.isEmpty()) {
            send(
                SearchBatchEvent(
                    searchedCount = 0,
                    totalSources = sources.size,
                    newResults = emptyList(),
                ),
            )
            return@channelFlow
        }

        // Dispatch historically faster sources first for snappy time-to-first-result.
        val ordered = sources.sortedBy { it.knownRespondTimeMs }
        val semaphore = Semaphore(maxConcurrency.coerceIn(1, 32))
        val events = Channel<Pair<List<SearchResultItem>, Long?>>(capacity = Channel.UNLIMITED)

        coroutineScope {
            val emitter = async {
                var done = 0
                for ((items, latency) in events) {
                    done++
                    send(
                        SearchBatchEvent(
                            searchedCount = done,
                            totalSources = ordered.size,
                            newResults = items,
                            fastestLatencyMs = latency,
                        ),
                    )
                }
            }

            ordered.map { target ->
                async {
                    semaphore.withPermit {
                        val startedNanos = System.nanoTime()
                        val outcome = try {
                            withTimeoutOrNull(perSourceTimeoutMs) {
                                executeSource(target, trimmed)
                            }
                        } catch (ce: CancellationException) {
                            throw ce
                        } catch (_: Throwable) {
                            null
                        }
                        val elapsedMs = ((System.nanoTime() - startedNanos) / 1_000_000L)
                            .coerceAtLeast(1L)
                        val stamped = outcome.orEmpty().map { item ->
                            if (item.respondTimeMs > 0L) item else item.copy(respondTimeMs = elapsedMs)
                        }
                        events.send(stamped to if (outcome != null) elapsedMs else null)
                    }
                }
            }.awaitAll()
            events.close()
            emitter.await()
        }
    }.flowOn(ioDispatcher)

    companion object {
        const val DEFAULT_MAX_CONCURRENCY = 16
        const val DEFAULT_PER_SOURCE_TIMEOUT_MS = 8_000L

        /**
         * Deduplicates results by normalized `(sourceUrl, bookUrl)` while sorting by
         * response speed ascending.
         */
        fun mergeSorted(
            existing: List<SearchResultItem>,
            incoming: List<SearchResultItem>,
            maxItems: Int = 500,
        ): List<SearchResultItem> {
            if (incoming.isEmpty()) return existing
            val byKey = LinkedHashMap<String, SearchResultItem>(existing.size + incoming.size)
            for (item in existing) {
                byKey[item.id] = item
            }
            for (item in incoming) {
                val prev = byKey[item.id]
                if (prev == null || item.respondTimeMs < prev.respondTimeMs) {
                    byKey[item.id] = item
                }
            }
            return byKey.values
                .sortedWith(
                    compareBy<SearchResultItem> { it.respondTimeMs }
                        .thenBy { it.name },
                )
                .take(maxItems)
        }
    }
}

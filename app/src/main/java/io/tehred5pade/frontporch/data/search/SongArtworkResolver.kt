package io.tehred5pade.frontporch.data.search

import android.os.SystemClock
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import java.util.concurrent.ConcurrentHashMap

/**
 * Resolves artwork for curated song recommendations.
 *
 * AI-generated radio tracks have no trustworthy artwork URL, so their cover is looked up
 * through the same live YouTube search the player uses. Results are cached per query for
 * the lifetime of the process, which keeps scrolling and revisiting a genre cheap.
 */
object SongArtworkResolver {

    private data class Cached(val url: String?, val at: Long)

    private val cache = ConcurrentHashMap<String, Cached>()
    private val concurrencyLimit = Semaphore(2)
    private const val FAILURE_TTL_MS = 30_000L

    suspend fun resolve(
        searchRepo: YouTubeSearchRepository,
        searchQuery: String,
        fallback: String? = null
    ): String? {
        val key = searchQuery.trim().lowercase()
        val cached = cache[key]
        if (cached != null && (cached.url != null ||
            SystemClock.elapsedRealtime() - cached.at < FAILURE_TTL_MS)
        ) {
            return cached.url
        }

        val resolved = concurrencyLimit.withPermit {
            runCatching { searchRepo.searchFirstPage(searchQuery) }
                .getOrNull()
                ?.items
                ?.filterIsInstance<YouTubeSearchResult.Video>()
                ?.firstNotNullOfOrNull { video -> video.thumbnailUrl.takeIf { it.isNotBlank() } }
                ?: fallback?.takeIf { it.isNotBlank() }
        }
        cache[key] = Cached(resolved, SystemClock.elapsedRealtime())
        return resolved
    }
}

package io.tehred5pade.frontporch.data.search

import android.net.Uri
import android.os.SystemClock
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap

/**
 * Resolves high-resolution album artwork for music tracks.
 *
 * First attempts to fetch high-definition (600x600 / 1000x1000) album artwork from Apple Music
 * via the public iTunes Search API. If unavailable, falls back to YouTube search thumbnails.
 */
object SongArtworkResolver {

    private data class Cached(val url: String?, val at: Long)

    private val cache = ConcurrentHashMap<String, Cached>()
    private val concurrencyLimit = Semaphore(4)
    private const val FAILURE_TTL_MS = 60_000L

    /**
     * Resolves high-res album artwork from Apple Music (iTunes Search API), falling back
     * to YouTube Music or existing fallback artwork if Apple Music has no match.
     */
    suspend fun fetchAppleMusicArtwork(
        okHttpClient: OkHttpClient,
        title: String,
        artist: String,
        sizePx: Int = 800
    ): String? = withContext(Dispatchers.IO) {
        val cleanTitle = cleanSearchTerm(title)
        val cleanArtist = cleanSearchTerm(artist)
        if (cleanTitle.isBlank()) return@withContext null
        val query = "$cleanTitle $cleanArtist".trim()
        val key = "apple:${query.lowercase()}"

        val cached = cache[key]
        if (cached != null && (cached.url != null || SystemClock.elapsedRealtime() - cached.at < FAILURE_TTL_MS)) {
            return@withContext cached.url
        }

        val resolved = concurrencyLimit.withPermit {
            runCatching {
                val url = "https://itunes.apple.com/search?term=${Uri.encode(query)}&entity=song&limit=1"
                val request = Request.Builder()
                    .url(url)
                    .header("User-Agent", "FrontPorch/1.0 (https://github.com/)")
                    .build()

                okHttpClient.newCall(request).execute().use { response ->
                    if (!response.isSuccessful) return@use null
                    val json = JSONObject(response.body?.string().orEmpty())
                    val results = json.optJSONArray("results") ?: return@use null
                    if (results.length() == 0) return@use null

                    val item = results.optJSONObject(0) ?: return@use null
                    val rawArtwork = item.optString("artworkUrl100").takeIf { it.isNotBlank() }
                        ?: item.optString("artworkUrl60").takeIf { it.isNotBlank() }
                        ?: return@use null

                    // Upgrade Apple Music artwork resolution from 100x100 to 800x800
                    rawArtwork.replace("100x100bb", "${sizePx}x${sizePx}bb")
                        .replace("60x60bb", "${sizePx}x${sizePx}bb")
                }
            }.getOrNull()
        }

        cache[key] = Cached(resolved, SystemClock.elapsedRealtime())
        return@withContext resolved
    }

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

    private fun cleanSearchTerm(value: String): String {
        return value
            .replace(Regex("\\s*\\((?i)(official|lyrics?|audio|video|hd|hq|remaster(ed)?|visualizer|music video|live|feat\\.?[^)]*)\\)"), "")
            .replace(Regex("\\s*\\[(?i)(official|lyrics?|audio|video|hd|hq|remaster(ed)?|visualizer|music video|live|feat\\.?[^]]*)\\]"), "")
            .replace(Regex("(?i)\\s*(official|lyrics?|audio|music)\\s+video\\s*$"), "")
            .replace(Regex("(?i)\\s+feat\\.?\\s+.*$"), "")
            .trim()
    }
}

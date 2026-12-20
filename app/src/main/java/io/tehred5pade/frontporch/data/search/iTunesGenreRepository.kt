package io.tehred5pade.frontporch.data.search

import android.net.Uri
import android.util.Log
import io.tehred5pade.frontporch.data.ai.RadioTrack
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap

/**
 * Service that fetches real top songs for music genres from iTunes Search API and
 * preloads them in the background so they are ready instantly when clicked.
 */
object iTunesGenreRepository {

    private const val TAG = "iTunesGenreRepository"
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val genreCache = ConcurrentHashMap<String, List<RadioTrack>>()

    private val _preloadedState = MutableStateFlow<Map<String, List<RadioTrack>>>(emptyMap())
    val preloadedState: StateFlow<Map<String, List<RadioTrack>>> = _preloadedState.asStateFlow()

    /**
     * Start background preloading for all genres the user has added.
     * Runs asynchronously when the app opens or Music tab loads.
     */
    fun preloadGenres(okHttpClient: OkHttpClient, genres: List<String>) {
        if (genres.isEmpty()) return
        scope.launch {
            genres.forEach { genre ->
                val key = genre.trim().lowercase()
                if (!genreCache.containsKey(key)) {
                    val tracks = fetchTopSongsForGenre(okHttpClient, genre, limit = 50)
                    if (tracks.isNotEmpty()) {
                        genreCache[key] = tracks
                        _preloadedState.value = genreCache.toMap()
                    }
                }
            }
        }
    }

    /**
     * Synchronously returns preloaded songs for [genre] from in-memory cache if available.
     */
    fun getPreloadedSongsForGenre(genre: String): List<RadioTrack> {
        val key = genre.trim().lowercase()
        return genreCache[key].orEmpty()
    }

    /**
     * Gets the songs for a genre, either from in-memory preloaded cache or fetches live from iTunes API.
     */
    suspend fun getSongsForGenre(
        okHttpClient: OkHttpClient,
        genre: String,
        limit: Int = 50
    ): List<RadioTrack> = withContext(Dispatchers.IO) {
        val key = genre.trim().lowercase()
        val cached = genreCache[key]
        if (!cached.isNullOrEmpty()) {
            return@withContext cached
        }

        val fetched = fetchTopSongsForGenre(okHttpClient, genre, limit)
        if (fetched.isNotEmpty()) {
            genreCache[key] = fetched
            _preloadedState.value = genreCache.toMap()
        }
        return@withContext fetched
    }

    /**
     * Queries iTunes Search API for top songs matching [genre].
     */
    private fun fetchTopSongsForGenre(
        okHttpClient: OkHttpClient,
        genre: String,
        limit: Int = 50
    ): List<RadioTrack> {
        val cleanGenre = genre.trim()
        if (cleanGenre.isBlank()) return emptyList()

        return runCatching {
            val url = "https://itunes.apple.com/search?term=${Uri.encode(cleanGenre)}&entity=song&limit=$limit"
            val request = Request.Builder()
                .url(url)
                .header("User-Agent", "FrontPorch/1.0 (https://github.com/)")
                .build()

            okHttpClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful) return@use emptyList()
                val jsonText = response.body?.string().orEmpty()
                if (jsonText.isBlank()) return@use emptyList()

                val json = JSONObject(jsonText)
                val results = json.optJSONArray("results") ?: return@use emptyList()

                val tracks = mutableListOf<RadioTrack>()
                for (i in 0 until results.length()) {
                    val item = results.optJSONObject(i) ?: continue
                    val trackName = item.optString("trackName").trim()
                    val artistName = item.optString("artistName").trim()
                    if (trackName.isBlank() || artistName.isBlank()) continue

                    val rawArtwork = item.optString("artworkUrl100")
                        .ifBlank { item.optString("artworkUrl60") }

                    val highResArtwork = if (rawArtwork.isNotBlank()) {
                        rawArtwork.replace("100x100bb", "600x600bb")
                            .replace("60x60bb", "600x600bb")
                    } else {
                        "https://i.ytimg.com/vi/34Na4j8AVgA/mqdefault.jpg"
                    }

                    tracks.add(
                        RadioTrack(
                            title = trackName,
                            artist = artistName,
                            reason = "Top $cleanGenre song",
                            searchQuery = "$trackName $artistName",
                            thumbnailUrl = highResArtwork
                        )
                    )
                }
                tracks.distinctBy { "${it.title.lowercase()}:${it.artist.lowercase()}" }
            }
        }.getOrElse {
            runCatching { Log.w(TAG, "Failed to fetch iTunes top songs for genre: $cleanGenre", it) }
            emptyList()
        }
    }
}

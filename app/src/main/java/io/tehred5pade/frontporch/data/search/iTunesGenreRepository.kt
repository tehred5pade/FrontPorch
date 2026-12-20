package io.tehred5pade.frontporch.data.search

import android.util.Log
import io.tehred5pade.frontporch.data.ai.RadioTrack
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.net.URLEncoder
import java.text.Normalizer
import java.util.concurrent.ConcurrentHashMap

/**
 * Fetches the Apple Music Top 100 songs for a genre.
 *
 * The chart itself comes from Apple's public iTunes RSS Top Songs feed
 * (`/us/rss/topsongs/limit=100/genre=<id>/json`), which ranks songs per genre:
 * Country is genre 6, Rock is genre 21, Pop is 14, and so on. Opening a genre
 * tile therefore loads that genre's own chart — Country shows the Country
 * Top 100, Rock shows the Rock Top 100.
 *
 * Apple's feed sometimes returns fewer than 100 entries for a genre (Hip-Hop
 * currently returns 24), so a short chart is topped up to 100 with songs from
 * the iTunes Search API filtered to the same genre (`attribute=genreTerm` +
 * a `primaryGenreName` match), appended after the charted songs so chart
 * order is preserved. Genres with no Apple chart (custom genres, "Decades")
 * are served entirely from that genre-filtered search; an overall chart is
 * never substituted and mislabelled as a genre.
 */
object iTunesGenreRepository {

    private const val TAG = "iTunesGenreRepository"
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val genreCache = ConcurrentHashMap<String, List<RadioTrack>>()

    /** Keys whose fetch ran to completion, even if Apple returned < 100 songs. */
    private val settledKeys = ConcurrentHashMap.newKeySet<String>()

    /** In-flight fetches by genre key, so the preload and a genre tap share one request. */
    private val inFlight = ConcurrentHashMap<String, Deferred<List<RadioTrack>>>()

    private val _preloadedState = MutableStateFlow<Map<String, List<RadioTrack>>>(emptyMap())
    val preloadedState: StateFlow<Map<String, List<RadioTrack>>> = _preloadedState.asStateFlow()

    // android.util.Log is a stub that throws in local unit tests; never let
    // logging mask the real failure (or crash a caller) anywhere here.
    private fun logWarn(message: String, error: Throwable) {
        runCatching { Log.w(TAG, message, error) }
    }

    private fun cacheKey(genre: String): String = genre.trim().lowercase()

    private fun putInCache(key: String, tracks: List<RadioTrack>) {
        genreCache[key] = tracks
        _preloadedState.value = genreCache.toMap()
    }

    /** Lowercases and strips diacritics so "Reguetón" / "Música Mexicana" match plain forms. */
    internal fun normalize(value: String): String {
        val withoutMarks = Normalizer.normalize(value.trim().lowercase(), Normalizer.Form.NFD)
            .replace(Regex("\\p{M}+"), "")
        return withoutMarks.replace(Regex("\\s+"), " ").trim()
    }

    /**
     * Catalogue genres that are variants of a charted parent genre (regional
     * Pop/Rock/Hip-Hop). They have no RSS chart of their own, and inheriting
     * the parent's US chart would show the wrong songs — they are served from
     * genre-filtered search with per-genre accepted primaries instead.
     */
    private val searchOnlyGenres = setOf(
        "brazilian hip-hop", "brazilian pop", "brazilian rock", "c-pop", "cantopop",
        "classic rock", "deutschpop", "french pop", "hard rock", "j-hip-hop", "j-rock",
        "mandopop", "pop italiano", "rock y alternativo", "spanish pop", "spanish rock",
        "t-pop"
    )

    /**
     * Maps a genre name to its iTunes genre id for the Apple Top Songs RSS feed,
     * or 0 for the overall chart, or null when Apple has no chart for the name
     * (catalogue variants and other genres — served from genre-filtered
     * search instead, see [catalogSearchAccepted]).
     *
     * Matching is contains-based (after normalization) for core genres:
     * "Indie and alternative" → 20, "Soundtracks & musicals" → 16,
     * "Christian & Gospel" → 22, "Alternative Rock" → 20 rather than Rock.
     */
    internal fun genreIdForName(genre: String): Int? {
        val clean = normalize(genre)
        if (clean.isBlank()) return null
        // J-Pop's chart is the Japan storefront (see fetchChartTracks); it
        // must not fall through to the US Pop chart via contains("pop").
        if (isJapanesePop(genre)) return null
        if (clean in searchOnlyGenres) return null
        return when {
            clean in setOf("top 100", "top charts", "hits", "all", "overall") -> 0
            clean.contains("k-pop") || clean == "kpop" -> 51
            clean.contains("hip-hop") || clean.contains("hip hop") ||
                clean == "rap" || clean == "trap" -> 18
            clean.contains("r&b") || clean.contains("rhythm") || clean.contains("soul") -> 15
            clean.contains("christian") || clean.contains("gospel") -> 22
            clean.contains("soundtrack") || clean.contains("musical") ||
                clean.contains("film") -> 16
            clean.contains("anime") -> 29
            clean.contains("metal") -> 1153
            clean.contains("electronic") || clean.contains("dance") ||
                clean == "edm" || clean == "dj mixes" || clean == "dj" -> 17
            clean.contains("alternative") || clean.contains("indie") || clean == "alt" -> 20
            clean.contains("pop latino") || clean.contains("latin") ||
                clean.contains("reggaeton") || clean.contains("regueton") ||
                clean.contains("urbano") -> 12
            clean.contains("classical") -> 5
            clean.contains("jazz") -> 11
            clean.contains("country") || clean.contains("americana") -> 6
            clean.contains("blues") -> 2
            clean.contains("folk") -> 1289
            clean.contains("reggae") -> 24
            clean.contains("rock") -> 21
            clean.contains("pop") -> 14
            else -> null
        }
    }

    /**
     * Accepted `primaryGenreName`s for catalogue genres served from search
     * (no RSS chart), keyed by normalized genre name. Null when the generic
     * name-match rules below should decide. Verified against Apple's Search
     * API: many catalogue genres are languages/styles that search result
     * primaries don't distinguish, so for those the search relevance order
     * itself is the genre signal and every result is accepted.
     */
    private fun catalogSearchAccepted(cleanGenre: String, primary: String): Boolean? {
        return when (cleanGenre) {
            "acoustic", "afrikaans", "canadian", "deutschpop", "first nations australia",
            "flamenco", "indian independent", "indonesian music", "live music",
            "malaysian music", "musica catalana", "original pilipino music", "pop italiano",
            "punjabi", "t-pop", "thai music", "vietnamese music" -> true
            "african" -> primary.contains("afro") || primary == "african"
            "brazilian hip-hop", "j-hip-hop", "french rap", "deutschrap", "rap italiano" ->
                primary.contains("hip-hop") || primary.contains("hip hop") || primary == "rap"
            "brazilian pop" -> primary == "brazilian"
            "brazilian rock" -> primary == "brazilian" || primary == "rock"
            "c-pop" -> primary == "mandopop" || primary.contains("cantopop")
            "cantopop" -> primary.contains("cantopop")
            "classic rock" -> primary == "rock" || primary == "hard rock"
            "family" -> primary.contains("children") || primary == "soundtrack"
            "kids" -> primary.contains("children")
            "french pop" -> primary == "french pop"
            "hard rock" -> primary == "hard rock"
            "j-rock" -> primary == "rock"
            "japanese music" -> primary == "j-pop"
            "kannada" -> primary == "kannada" || primary == "regional indian"
            "kayokyoku" -> primary == "kayokyoku" || primary == "j-pop"
            "mandopop" -> primary == "mandopop"
            "mizrahi" -> primary == "israeli"
            "musique francophone" -> primary == "french pop"
            "punk" -> primary == "punk" || primary == "alternative" ||
                primary == "rock" || primary == "hard rock"
            "samba" -> primary == "samba" || primary == "pagode" || primary == "brazilian"
            "sanat" -> primary.contains("turkish")
            "schlager" -> primary == "german pop"
            "spanish pop" -> primary == "pop latino"
            "spanish rock", "rock y alternativo" -> primary == "rock y alternativo"
            "worldwide" -> primary == "worldwide"
            else -> null
        }
    }

    /** J-Pop has no US-store chart; its chart is the Japan storefront's overall Top Songs. */
    internal fun isJapanesePop(genre: String): Boolean {
        val clean = normalize(genre)
        return clean == "j-pop" || clean == "jpop" || clean == "japanese pop"
    }

    /**
     * Whether an iTunes Search result's `primaryGenreName` counts as [genre]
     * for topping a chart up to 100. Search by genre term is loosely matched
     * by Apple (a "Rock" search is mostly Alternative/Pop results), so results
     * are filtered through here before they may join a genre's Top 100.
     */
    internal fun isPrimaryGenreMatch(primaryGenreName: String, genreId: Int?, genre: String): Boolean {
        val primary = normalize(primaryGenreName)
        if (primary.isBlank()) return false
        if (genreId == 0) return true
        val accepted = when (genreId) {
            14 -> primary == "pop"
            21 -> primary == "rock" || primary == "hard rock"
            20 -> primary == "alternative" || primary == "rock" || primary == "hard rock"
            6 -> primary == "country" || primary == "americana"
            18 -> primary.contains("hip-hop") || primary.contains("hip hop") || primary == "rap"
            15 -> primary.contains("r&b")
            17 -> primary == "dance" || primary == "electronic"
            22 -> primary == "christian" || primary == "gospel"
            5 -> primary.contains("classical")
            11 -> primary == "jazz"
            1153 -> primary.contains("metal") || primary == "hard rock"
            12 -> primary.contains("latin") || primary.contains("urbano") ||
                primary.contains("mexicana") || primary.contains("tropical")
            16 -> primary == "soundtrack" || primary == "musicals" || primary == "musical"
            24 -> primary.contains("reggae")
            1289 -> primary == "folk" || primary == "contemporary folk" ||
                primary == "singer/songwriter"
            2 -> primary == "blues"
            51 -> primary == "k-pop"
            29 -> primary == "anime"
            else -> null
        }
        if (accepted != null) return accepted
        if (genreId == null) {
            catalogSearchAccepted(normalize(genre), primary)?.let { return it }
        }
        if (genreId == null && isJapanesePop(genre)) return primary == "j-pop"
        // Custom genre with no chart id: accept on a name match either way
        // round, or a shared significant token ("Afrobeats" ↔ "Afrobeats").
        val wanted = normalize(genre)
        if (primary == wanted || primary.contains(wanted) || wanted.contains(primary)) return true
        val wantedTokens = wanted.split(Regex("[^a-z0-9]+")).filter { it.length > 2 }.toSet()
        val primaryTokens = primary.split(Regex("[^a-z0-9]+")).filter { it.length > 2 }.toSet()
        return wantedTokens.intersect(primaryTokens).isNotEmpty()
    }

    /**
     * Start background preloading for all genres the user has added, in
     * parallel, so a genre's Top 100 is usually cached before it is tapped.
     * Runs when the app opens and when the Music tab's genre list changes.
     */
    fun preloadGenres(okHttpClient: OkHttpClient, genres: List<String>) {
        if (genres.isEmpty()) return
        scope.launch {
            genres
                .filter { genreCache[cacheKey(it)].isNullOrEmpty() }
                .map { genre ->
                    async {
                        runCatching { getSongsForGenre(okHttpClient, genre, limit = TOP_100) }
                    }
                }
                .awaitAll()
        }
    }

    /**
     * Synchronously returns preloaded songs for [genre] from in-memory cache if available.
     */
    fun getPreloadedSongsForGenre(genre: String): List<RadioTrack> {
        return genreCache[cacheKey(genre)].orEmpty()
    }

    /**
     * Gets the Top 100 songs for [genre] (up to [limit]) from Apple Music:
     * the genre's chart from the iTunes RSS feed, topped up to 100 from
     * genre-filtered iTunes Search when Apple returns a short chart.
     * Concurrent calls for the same genre share a single fetch.
     */
    suspend fun getSongsForGenre(
        okHttpClient: OkHttpClient,
        genre: String,
        limit: Int = TOP_100
    ): List<RadioTrack> {
        val key = cacheKey(genre)
        if (key.isBlank()) return emptyList()
        val target = limit.coerceIn(1, TOP_100)

        genreCache[key]?.let { cached ->
            if (cached.isNotEmpty() && (cached.size >= target || key in settledKeys)) {
                return cached.take(target)
            }
        }

        val deferred = inFlight.computeIfAbsent(key) {
            scope.async(Dispatchers.IO) { fetchTopSongsForGenre(okHttpClient, genre, target) }
        }
        try {
            val fetched = deferred.await().take(target)
            if (fetched.isNotEmpty()) {
                putInCache(key, fetched)
                // The fetch ran both Apple sources to exhaustion, so a short
                // result (< target) is still complete for this session.
                settledKeys.add(key)
            }
            return fetched
        } catch (error: Throwable) {
            if (error is kotlinx.coroutines.CancellationException) throw error
            logWarn("Failed to fetch Top 100 for genre: $genre", error)
            return genreCache[key].orEmpty().take(target)
        } finally {
            inFlight.remove(key, deferred)
        }
    }

    /**
     * Fetches [target] songs for [genre]: Apple chart first (genre RSS feed),
     * then genre-filtered search results to fill any shortfall.
     */
    private fun fetchTopSongsForGenre(
        okHttpClient: OkHttpClient,
        genre: String,
        target: Int
    ): List<RadioTrack> {
        val cleanGenre = genre.trim()
        if (cleanGenre.isBlank()) return emptyList()

        val genreId = genreIdForName(cleanGenre)
        val chartTracks = fetchChartTracks(okHttpClient, cleanGenre, genreId, target)
        if (chartTracks.size >= target) return chartTracks.take(target)

        val supplements = fetchGenreSearchTracks(
            okHttpClient = okHttpClient,
            genre = cleanGenre,
            genreId = genreId,
            existing = chartTracks,
            needed = target - chartTracks.size
        )
        return (chartTracks + supplements).take(target)
    }

    /** The chart portion: genre RSS feed, overall feed for id 0, Japan feed for J-Pop. */
    private fun fetchChartTracks(
        okHttpClient: OkHttpClient,
        genre: String,
        genreId: Int?,
        target: Int
    ): List<RadioTrack> {
        val rssUrl = when {
            isJapanesePop(genre) ->
                "https://itunes.apple.com/jp/rss/topsongs/limit=$target/json"
            genreId != null && genreId > 0 ->
                "https://itunes.apple.com/us/rss/topsongs/limit=$target/genre=$genreId/json"
            genreId == 0 ->
                "https://itunes.apple.com/us/rss/topsongs/limit=$target/json"
            else -> return emptyList()
        }
        return runCatching {
            val request = Request.Builder()
                .url(rssUrl)
                .header("User-Agent", "FrontPorch/1.0")
                .build()
            okHttpClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful) return@use emptyList()
                parseRssTopSongs(response.body?.string().orEmpty(), genre)
            }
        }.getOrElse {
            logWarn("Apple Top Songs RSS failed for genre: $genre", it)
            emptyList()
        }
    }

    /** Genre-filtered search used to top a short chart up to 100 (or as a custom genre's whole list). */
    private fun fetchGenreSearchTracks(
        okHttpClient: OkHttpClient,
        genre: String,
        genreId: Int?,
        existing: List<RadioTrack>,
        needed: Int
    ): List<RadioTrack> {
        if (needed <= 0) return emptyList()
        return runCatching {
            // URLEncoder (java.net), not android.net.Uri: works identically on
            // device and in local unit tests, where android stubs throw.
            val url = "https://itunes.apple.com/search?term=${URLEncoder.encode(genre, "UTF-8")}" +
                "&entity=song&attribute=genreTerm&limit=200"
            val request = Request.Builder()
                .url(url)
                .header("User-Agent", "FrontPorch/1.0")
                .build()
            okHttpClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful) return@use emptyList()
                parseSearchSongs(
                    jsonText = response.body?.string().orEmpty(),
                    genre = genre,
                    isMatch = { primary -> isPrimaryGenreMatch(primary, genreId, genre) }
                )
            }
        }.getOrElse {
            logWarn("iTunes genre search failed for genre: $genre", it)
            emptyList()
        }.let { found ->
            val seen = existing.mapTo(mutableSetOf()) { trackKey(it.title, it.artist) }
            found.filter { seen.add(trackKey(it.title, it.artist)) }.take(needed)
        }
    }

    private fun trackKey(title: String, artist: String): String =
        "${title.trim().lowercase()}:${artist.trim().lowercase()}"

    private fun upgradeArtwork(rawArtwork: String): String? {
        if (rawArtwork.isBlank()) return null
        return rawArtwork
            .replace("170x170bb", "600x600bb")
            .replace("100x100bb", "600x600bb")
            .replace("60x60bb", "600x600bb")
            .replace("55x55bb", "600x600bb")
    }

    /**
     * Parses an iTunes RSS Top Songs JSON feed, preserving chart order.
     * Tracks without artwork keep a null thumbnail (never a placeholder
     * YouTube thumbnail, which would resolve playback to the wrong video).
     */
    internal fun parseRssTopSongs(jsonText: String, genre: String): List<RadioTrack> {
        if (jsonText.isBlank()) return emptyList()
        val feed = JSONObject(jsonText).optJSONObject("feed") ?: return emptyList()
        val entries = feed.optJSONArray("entry") ?: return emptyList()

        val tracks = mutableListOf<RadioTrack>()
        for (i in 0 until entries.length()) {
            val entry = entries.optJSONObject(i) ?: continue
            val trackName = entry.optJSONObject("im:name")?.optString("label")?.trim().orEmpty()
            val artistName = entry.optJSONObject("im:artist")?.optString("label")?.trim().orEmpty()
            if (trackName.isBlank() || artistName.isBlank()) continue

            val images = entry.optJSONArray("im:image")
            val rawArtwork = if (images != null && images.length() > 0) {
                images.optJSONObject(images.length() - 1)?.optString("label").orEmpty()
            } else {
                ""
            }

            tracks.add(
                RadioTrack(
                    title = trackName,
                    artist = artistName,
                    reason = "Top 100 $genre song",
                    searchQuery = "$trackName $artistName",
                    thumbnailUrl = upgradeArtwork(rawArtwork)
                )
            )
        }
        return tracks.distinctBy { trackKey(it.title, it.artist) }
    }

    /**
     * Parses iTunes Search JSON, keeping only results whose primary genre
     * matches (per [isMatch]) and preserving Apple's result order.
     */
    internal fun parseSearchSongs(
        jsonText: String,
        genre: String,
        isMatch: (primaryGenreName: String) -> Boolean
    ): List<RadioTrack> {
        if (jsonText.isBlank()) return emptyList()
        val results = JSONObject(jsonText).optJSONArray("results") ?: return emptyList()

        val tracks = mutableListOf<RadioTrack>()
        for (i in 0 until results.length()) {
            val item = results.optJSONObject(i) ?: continue
            if (!isMatch(item.optString("primaryGenreName"))) continue
            val trackName = item.optString("trackName").trim()
            val artistName = item.optString("artistName").trim()
            if (trackName.isBlank() || artistName.isBlank()) continue

            val rawArtwork = item.optString("artworkUrl100")
                .ifBlank { item.optString("artworkUrl60") }

            tracks.add(
                RadioTrack(
                    title = trackName,
                    artist = artistName,
                    reason = "Top 100 $genre song",
                    searchQuery = "$trackName $artistName",
                    thumbnailUrl = upgradeArtwork(rawArtwork)
                )
            )
        }
        return tracks.distinctBy { trackKey(it.title, it.artist) }
    }

    /** Clears the in-memory cache (used by tests). */
    internal fun clearCacheForTest() {
        genreCache.clear()
        settledKeys.clear()
        inFlight.clear()
        _preloadedState.value = emptyMap()
    }

    const val TOP_100 = 100
}

package io.tehred5pade.frontporch.data.search

import android.content.Context
import android.net.Uri
import android.util.Log
import androidx.compose.ui.graphics.Color
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.time.YearMonth
import java.util.concurrent.ConcurrentHashMap

data class UnsplashGenreImageData(
    val imageUrl: String,
    val mainColorHex: String,
    val monthFetched: String
) {
    val mainColor: Color
        get() = parseHexColor(mainColorHex, defaultColor = Color(0xFF222222))

    val inverseColor: Color
        get() = invertColor(mainColor)

    companion object {
        fun parseHexColor(hex: String, defaultColor: Color): Color {
            return try {
                val cleanHex = hex.trim().removePrefix("#")
                val colorInt = when (cleanHex.length) {
                    6 -> (0xFF000000 or cleanHex.toLong(16)).toInt()
                    8 -> cleanHex.toLong(16).toInt()
                    else -> return defaultColor
                }
                Color(colorInt)
            } catch (e: Exception) {
                defaultColor
            }
        }

        fun invertColor(mainColor: Color): Color {
            val invR = 1f - mainColor.red
            val invG = 1f - mainColor.green
            val invB = 1f - mainColor.blue

            val invLuminance = 0.299f * invR + 0.587f * invG + 0.114f * invB
            val mainLuminance = 0.299f * mainColor.red + 0.587f * mainColor.green + 0.114f * mainColor.blue

            return if (kotlin.math.abs(invLuminance - mainLuminance) < 0.35f) {
                if (mainLuminance > 0.5f) Color(0xFF101010) else Color(0xFFFAFAFA)
            } else {
                Color(invR, invG, invB, 1f)
            }
        }
    }
}

object UnsplashGenreRepository {
    private const val TAG = "UnsplashGenreRepo"
    private const val PREFS_NAME = "unsplash_genre_images_v2"
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** Optional Unsplash Access Key / Client ID. */
    var unsplashClientId: String = ""

    private val genreCache = ConcurrentHashMap<String, UnsplashGenreImageData>()
    private val _genreImagesState = MutableStateFlow<Map<String, UnsplashGenreImageData>>(emptyMap())
    val genreImagesState: StateFlow<Map<String, UnsplashGenreImageData>> = _genreImagesState.asStateFlow()

    fun clearCache(context: Context) {
        genreCache.clear()
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit().clear().apply()
        _genreImagesState.value = emptyMap()
    }

    private fun cacheKey(genre: String): String = genre.trim().lowercase()

    /** Gets the current calendar month key, e.g. "2026-12" */
    fun getCurrentMonthKey(): String {
        return try {
            YearMonth.now().toString()
        } catch (e: Throwable) {
            val cal = java.util.Calendar.getInstance()
            "${cal.get(java.util.Calendar.YEAR)}-${cal.get(java.util.Calendar.MONTH) + 1}"
        }
    }

    /** Fallback curated Unsplash landscape images and main color hexes for standard genres. */
    private val FALLBACK_MAP = mapOf(
        "acoustic" to UnsplashGenreImageData("https://images.unsplash.com/photo-1510915361894-db8b60106cb1?auto=format&fit=crop&w=800&q=80", "#2E2218", ""),
        "african" to UnsplashGenreImageData("https://images.unsplash.com/photo-1516450360452-9312f5e86fc7?auto=format&fit=crop&w=800&q=80", "#3B2314", ""),
        "alternative" to UnsplashGenreImageData("https://images.unsplash.com/photo-1464375117522-1311d6a5b81f?auto=format&fit=crop&w=800&q=80", "#1D261C", ""),
        "americana" to UnsplashGenreImageData("https://images.unsplash.com/photo-1525201548942-d8732f6617a0?auto=format&fit=crop&w=800&q=80", "#33251A", ""),
        "anime" to UnsplashGenreImageData("https://images.unsplash.com/photo-1578632767115-351597cf2477?auto=format&fit=crop&w=800&q=80", "#2A1B3D", ""),
        "blues" to UnsplashGenreImageData("https://images.unsplash.com/photo-1511192336575-5a79af67a629?auto=format&fit=crop&w=800&q=80", "#192338", ""),
        "brazilian hip-hop" to UnsplashGenreImageData("https://images.unsplash.com/photo-1509198397868-475647b2a1e5?auto=format&fit=crop&w=800&q=80", "#1C2833", ""),
        "brazilian pop" to UnsplashGenreImageData("https://images.unsplash.com/photo-1514525253161-7a46d19cd819?auto=format&fit=crop&w=800&q=80", "#331838", ""),
        "brazilian rock" to UnsplashGenreImageData("https://images.unsplash.com/photo-1498038432885-c6f3f1b912ee?auto=format&fit=crop&w=800&q=80", "#2B1D18", ""),
        "cantopop" to UnsplashGenreImageData("https://images.unsplash.com/photo-1508700115892-45ecd05ae2ad?auto=format&fit=crop&w=800&q=80", "#1F1A2A", ""),
        "christian" to UnsplashGenreImageData("https://images.unsplash.com/photo-1445985543470-41fba5c3144a?auto=format&fit=crop&w=800&q=80", "#2C2B29", ""),
        "classical" to UnsplashGenreImageData("https://images.unsplash.com/photo-1520523839897-bd0b52f945a0?auto=format&fit=crop&w=800&q=80", "#1E1B18", ""),
        "classic rock" to UnsplashGenreImageData("https://images.unsplash.com/photo-1465847899084-d164df4dedc6?auto=format&fit=crop&w=800&q=80", "#281C16", ""),
        "country" to UnsplashGenreImageData("https://images.unsplash.com/photo-1506157786151-b8491531f063?auto=format&fit=crop&w=800&q=80", "#38281B", ""),
        "dance" to UnsplashGenreImageData("https://images.unsplash.com/photo-1470225620780-dba8ba36b745?auto=format&fit=crop&w=800&q=80", "#3D1445", ""),
        "dj mixes" to UnsplashGenreImageData("https://images.unsplash.com/photo-1598387993441-a364f854c3e1?auto=format&fit=crop&w=800&q=80", "#17182B", ""),
        "electronic" to UnsplashGenreImageData("https://images.unsplash.com/photo-1518609878373-06d740f60d8b?auto=format&fit=crop&w=800&q=80", "#121C2B", ""),
        "family" to UnsplashGenreImageData("https://images.unsplash.com/photo-1502086223501-7ea6ecd79368?auto=format&fit=crop&w=800&q=80", "#1B2B20", ""),
        "gospel" to UnsplashGenreImageData("https://images.unsplash.com/photo-1519671482749-fd09be7ccebf?auto=format&fit=crop&w=800&q=80", "#2A251D", ""),
        "hard rock" to UnsplashGenreImageData("https://images.unsplash.com/photo-1511671782779-c97d3d27a1d4?auto=format&fit=crop&w=800&q=80", "#1C161E", ""),
        "hip-hop" to UnsplashGenreImageData("https://images.unsplash.com/photo-1511671782779-c97d3d27a1d4?auto=format&fit=crop&w=800&q=80", "#201B2B", ""),
        "holiday" to UnsplashGenreImageData("https://images.unsplash.com/photo-1512389142860-9c449e58a543?auto=format&fit=crop&w=800&q=80", "#331518", ""),
        "hörspiele" to UnsplashGenreImageData("https://images.unsplash.com/photo-1478737270239-2f02b77fc618?auto=format&fit=crop&w=800&q=80", "#1D232A", ""),
        "jazz" to UnsplashGenreImageData("https://images.unsplash.com/photo-1415201364774-f6f0bb35f28f?auto=format&fit=crop&w=800&q=80", "#1C1826", ""),
        "kids" to UnsplashGenreImageData("https://images.unsplash.com/photo-1536440136628-849c177e76a1?auto=format&fit=crop&w=800&q=80", "#162E3B", ""),
        "metal" to UnsplashGenreImageData("https://images.unsplash.com/photo-1563841930606-67e2bce48b78?auto=format&fit=crop&w=800&q=80", "#15151A", ""),
        "pop" to UnsplashGenreImageData("https://images.unsplash.com/photo-1526478806334-5fd488fcaabc?auto=format&fit=crop&w=800&q=80", "#3D1B36", ""),
        "punk" to UnsplashGenreImageData("https://images.unsplash.com/photo-1460723237483-7a6dc9d0b212?auto=format&fit=crop&w=800&q=80", "#2B181B", ""),
        "r&b" to UnsplashGenreImageData("https://images.unsplash.com/photo-1516223725307-6f76b9ec8742?auto=format&fit=crop&w=800&q=80", "#1D1C2E", ""),
        "reggae" to UnsplashGenreImageData("https://images.unsplash.com/photo-1501386761578-eac5c94b800a?auto=format&fit=crop&w=800&q=80", "#2B2516", ""),
        "rock" to UnsplashGenreImageData("https://images.unsplash.com/photo-1511735111819-9a3f7709049c?auto=format&fit=crop&w=800&q=80", "#2D1C19", ""),
        "samba" to UnsplashGenreImageData("https://images.unsplash.com/photo-1541872703-74c5e44368f9?auto=format&fit=crop&w=800&q=80", "#3B2C16", ""),
        "soul/funk" to UnsplashGenreImageData("https://images.unsplash.com/photo-1514525253161-7a46d19cd819?auto=format&fit=crop&w=800&q=80", "#2B1B26", ""),
        "spanish pop" to UnsplashGenreImageData("https://images.unsplash.com/photo-1533174072545-7a4b6ad7a6c3?auto=format&fit=crop&w=800&q=80", "#3B1C28", ""),
        "worldwide" to UnsplashGenreImageData("https://images.unsplash.com/photo-1488521787991-ed7bbaae773c?auto=format&fit=crop&w=800&q=80", "#1B2A36", "")
    )

    fun getFallback(genre: String): UnsplashGenreImageData {
        val key = cacheKey(genre)
        return FALLBACK_MAP[key] ?: UnsplashGenreImageData(
            imageUrl = "https://images.unsplash.com/photo-1511671782779-c97d3d27a1d4",
            mainColorHex = "#1E1E1E",
            monthFetched = ""
        )
    }

    /**
     * Initializes genre image cache from persistent storage and triggers a background fetch
     * for any genre whose cached image was fetched in a previous calendar month.
     */
    fun loadOrRefreshGenres(context: Context, okHttpClient: OkHttpClient, genres: List<String>) {
        if (genres.isEmpty()) return

        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val currentMonth = getCurrentMonthKey()
        val toFetch = mutableListOf<String>()

        for (genre in genres) {
            val key = cacheKey(genre)
            val storedUrl = prefs.getString("img_$key", null)
            val storedColor = prefs.getString("color_$key", null)
            val storedMonth = prefs.getString("month_$key", null)

            val fallback = getFallback(genre)
            val currentData = if (!storedUrl.isNullOrBlank() && !storedColor.isNullOrBlank()) {
                UnsplashGenreImageData(storedUrl, storedColor, storedMonth.orEmpty())
            } else {
                fallback
            }

            genreCache[key] = currentData

            // Needs automatic monthly refresh if stored month differs from current calendar month
            if (storedMonth != currentMonth) {
                toFetch.add(genre)
            }
        }

        _genreImagesState.value = genreCache.toMap()

        if (toFetch.isNotEmpty()) {
            scope.launch {
                for (genre in toFetch) {
                    fetchGenreImageFromUnsplash(context, okHttpClient, genre, currentMonth)
                }
            }
        }
    }

    private suspend fun fetchGenreImageFromUnsplash(
        context: Context,
        okHttpClient: OkHttpClient,
        genre: String,
        currentMonth: String
    ) {
        val key = cacheKey(genre)
        val query = "$genre music"
        val encodedQuery = Uri.encode(query)

        // Unsplash API endpoint: search photos by relevance, landscape view, limit 1
        var url = "https://api.unsplash.com/search/photos?query=$encodedQuery&orientation=landscape&order_by=relevant&per_page=1"
        if (unsplashClientId.isNotBlank()) {
            url += "&client_id=$unsplashClientId"
        }

        try {
            val requestBuilder = Request.Builder().url(url)
            if (unsplashClientId.isNotBlank()) {
                requestBuilder.header("Authorization", "Client-ID $unsplashClientId")
            }
            requestBuilder.header("User-Agent", "FrontPorch/1.0 (Android; Unsplash Search)")

            val request = requestBuilder.build()
            okHttpClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    Log.w(TAG, "Unsplash API HTTP status ${response.code} for genre $genre")
                    return
                }

                val bodyStr = response.body?.string().orEmpty()
                val json = JSONObject(bodyStr)
                val results = json.optJSONArray("results") ?: return
                if (results.length() == 0) return

                val firstPhoto = results.optJSONObject(0) ?: return
                val urlsObj = firstPhoto.optJSONObject("urls") ?: return

                val imgUrl = urlsObj.optString("regular").ifBlank { urlsObj.optString("small") }
                if (imgUrl.isBlank()) return

                val mainColorHex = firstPhoto.optString("color").ifBlank { "#1E1E1E" }

                val newData = UnsplashGenreImageData(imgUrl, mainColorHex, currentMonth)
                genreCache[key] = newData

                // Persist to SharedPreferences with current month stamp
                val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                prefs.edit()
                    .putString("img_$key", imgUrl)
                    .putString("color_$key", mainColorHex)
                    .putString("month_$key", currentMonth)
                    .apply()

                _genreImagesState.value = genreCache.toMap()
                Log.d(TAG, "Successfully refreshed Unsplash image for $genre ($currentMonth)")
            }
        } catch (e: Exception) {
            Log.w(TAG, "Failed to fetch Unsplash image for genre $genre: ${e.message}")
        }
    }
}

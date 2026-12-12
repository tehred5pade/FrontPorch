package io.tehred5pade.frontporch.data.ai

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject

data class RadioTrack(
    val title: String,
    val artist: String,
    val reason: String,
    val searchQuery: String,
    val thumbnailUrl: String? = null,
    val videoId: String? = null
) {
    val resolvedVideoId: String
        get() {
            if (!videoId.isNullOrBlank()) return videoId
            val thumb = thumbnailUrl.orEmpty()
            if (thumb.contains("ytimg.com/vi/")) {
                val extracted = thumb.substringAfter("ytimg.com/vi/").substringBefore('/')
                if (extracted.isNotBlank() && extracted.length >= 10) return extracted
            }
            return ""
        }
}

object GeminiRadioService {
    // Prefer the models named in Settings, then fall back to widely available Gemini models.
    // Model IDs vary by API version/account, so we try several candidates.
    private val MODEL_CANDIDATES = listOf(
        "gemini-3.5-flash-lite",
        "gemini-3.5-flash-lite-preview",
        "gemini-3.1-flash-lite",
        "gemini-3.1-flash-lite-preview",
        "gemini-2.5-flash-lite",
        "gemini-2.5-flash",
        "gemini-2.0-flash-lite",
        "gemini-2.0-flash",
        "gemini-1.5-flash",
        "gemini-1.5-flash-latest",
        "gemini-1.5-flash-8b",
        "gemini-1.5-pro"
    )
    @Volatile private var lastWorkingModel: String? = null

    /**
     * Gemini model IDs change often, so the service walks a short candidate list. Without a
     * total budget, a stalled connection could multiply a per-request timeout by every model
     * and leave AI Radio blank for minutes. Stop cycling once this much wall time is spent.
     */
    private const val MODEL_TRY_DEADLINE_MS = 18_000L

    suspend fun generateRadioStation(
        okHttpClient: OkHttpClient,
        apiKey: String,
        likedSongs: Set<String>,
        dislikedSongs: Set<String>,
        recentSongs: Set<String> = emptySet(),
        count: Int = 20
    ): Result<List<RadioTrack>> = withContext(Dispatchers.IO) {
        if (apiKey.isBlank()) {
            return@withContext Result.failure(IllegalArgumentException("Gemini API key is missing. Add it in Settings > Gemini AI."))
        }
        val liked = likedSongs.take(40)
        val disliked = dislikedSongs.take(40)
        val recent = recentSongs.take(40)
        val prompt = buildString {
            append("You are an expert music radio curator for YouTube Music.\n")
            append("Build a personalized AI radio station for this specific user.\n")
            if (liked.isNotEmpty()) {
                append("User LIKED these songs (main taste signal): ${liked.joinToString(", ")}\n")
                append("Recommend songs with similar artists, genres, mood, era, and energy to the liked songs.\n")
            }
            if (disliked.isNotEmpty()) {
                append("User DISLIKED these songs (do NOT recommend these or very similar songs/artists/styles): ${disliked.joinToString(", ")}\n")
            }
            if (recent.isNotEmpty()) {
                append("Recently played (avoid repeats): ${recent.joinToString(", ")}\n")
            }
            if (liked.isEmpty() && recent.isEmpty()) {
                append("No likes yet; pick a varied popular starter mix.\n")
            } else if (liked.isEmpty()) {
                append("No likes yet; use recently played as the taste signal.\n")
            }
            append("Generate exactly ${count.coerceIn(1, 40)} recommended songs for the next radio batch.\n")
            append("Do not repeat any liked/disliked/recent song.\n")
            append("Return ONLY a valid JSON array of objects with keys: title, artist, reason, searchQuery, thumbnailUrl.\n")
            append("searchQuery must be a good YouTube Music search query like \"<title> <artist> official audio\".\n")
            append("thumbnailUrl must be an empty string. Return pure JSON only.")
        }

        val jsonBody = JSONObject().apply {
            put("contents", JSONArray().put(
                JSONObject().put("parts", JSONArray().put(
                    JSONObject().put("text", prompt)
                ))
            ))
            put("generationConfig", JSONObject().apply {
                put("temperature", 0.8)
                put("responseMimeType", "application/json")
            })
        }

        val requestBody = jsonBody.toString().toRequestBody("application/json; charset=utf-8".toMediaType())
        val deadlineAtNanos = System.nanoTime() + MODEL_TRY_DEADLINE_MS * 1_000_000L
        var lastError: Exception? = null
        val tried = mutableListOf<String>()
        val candidates = buildList {
            lastWorkingModel?.let { add(it) }
            addAll(MODEL_CANDIDATES.filter { it != lastWorkingModel })
        }
        for (model in candidates) {
            if (tried.isNotEmpty() && System.nanoTime() > deadlineAtNanos) break
            tried += model
            val url = "https://generativelanguage.googleapis.com/v1beta/models/$model:generateContent?key=${apiKey.trim()}"
            val request = Request.Builder().url(url).post(requestBody).build()
            val result = runCatching {
                okHttpClient.newCall(request).execute().use { response ->
                    val responseString = response.body?.string().orEmpty()
                    if (!response.isSuccessful) {
                        throw RuntimeException("Gemini API error (${response.code}) using $model: ${responseString.take(300)}")
                    }
                    parseTracks(responseString)
                }
            }
            if (result.isSuccess) {
                lastWorkingModel = model
                return@withContext result
            }
            val err = result.exceptionOrNull() as? Exception ?: Exception(result.exceptionOrNull()?.message ?: "Unknown error")
            lastError = err
            val msg = err.message.orEmpty()
            val authOrQuota = msg.contains("(401)") || msg.contains("(403)") || msg.contains("(429)") ||
                msg.contains("API key not valid", ignoreCase = true) ||
                msg.contains("API_KEY_INVALID", ignoreCase = true) ||
                msg.contains("PERMISSION_DENIED", ignoreCase = true) ||
                msg.contains("RESOURCE_EXHAUSTED", ignoreCase = true)
            if (authOrQuota) return@withContext Result.failure(err)
            // For 400/404/model-mismatch, try the next model candidate.
        }
        val msg = lastError?.message ?: "Gemini request failed"
        Result.failure(RuntimeException("$msg (tried: ${tried.joinToString()})"))

    }

    private fun parseTracks(responseString: String): List<RadioTrack> {
        val jsonResponse = JSONObject(responseString)
        val candidates = jsonResponse.optJSONArray("candidates") ?: throw RuntimeException("No candidates returned")
        if (candidates.length() == 0) throw RuntimeException("Empty candidates")
        val content = candidates.getJSONObject(0).optJSONObject("content")
        val parts = content?.optJSONArray("parts") ?: throw RuntimeException("No parts returned")
        if (parts.length() == 0) throw RuntimeException("Empty parts")
        var rawText = parts.getJSONObject(0).optString("text", "[]").trim()

        // Clean markdown code blocks if present
        if (rawText.startsWith("```json")) {
            rawText = rawText.removePrefix("```json").removeSuffix("```").trim()
        } else if (rawText.startsWith("```")) {
            rawText = rawText.removePrefix("```").removeSuffix("```").trim()
        }

        val jsonArray = JSONArray(rawText)
        val tracks = mutableListOf<RadioTrack>()
        for (i in 0 until jsonArray.length()) {
            val obj = jsonArray.getJSONObject(i)
            val title = obj.optString("title", "").trim()
            val artist = obj.optString("artist", "").trim()
            if (title.isBlank() && artist.isBlank()) continue
            val reason = obj.optString("reason", "Curated by AI Radio")
            val searchQuery = obj.optString("searchQuery", "$title $artist").trim().ifBlank { "$title $artist" }
            val thumbnailUrl = obj.optString("thumbnailUrl", "").takeIf { it.isNotBlank() }
            tracks.add(RadioTrack(title.ifBlank { "Unknown Track" }, artist.ifBlank { "Unknown Artist" }, reason, searchQuery, thumbnailUrl))
        }
        if (tracks.isEmpty()) throw RuntimeException("Gemini returned no songs")
        return tracks
    }

    suspend fun generateGenreStation(
        okHttpClient: OkHttpClient,
        apiKey: String,
        genre: String
    ): Result<List<RadioTrack>> = withContext(Dispatchers.IO) {
        if (apiKey.isBlank()) {
            return@withContext Result.failure(IllegalArgumentException("Gemini API key is missing."))
        }
        val prompt = buildString {
            append("You are an expert music radio curator for YouTube Music.\n")
            append("Generate a comprehensive list of 40 top recommended songs / tracks specifically for the music genre: '$genre'.\n")
            append("Return ONLY a valid JSON array of objects with these exact keys: 'title', 'artist', 'reason', 'searchQuery', 'thumbnailUrl'.\n")
            append("Return NO markdown formatting other than pure JSON array if possible.")
        }

        val jsonBody = JSONObject().apply {
            put("contents", JSONArray().put(
                JSONObject().put("parts", JSONArray().put(
                    JSONObject().put("text", prompt)
                ))
            ))
            put("generationConfig", JSONObject().put("temperature", 0.7))
        }

        val requestBody = jsonBody.toString().toRequestBody("application/json; charset=utf-8".toMediaType())

        val deadlineAtNanos = System.nanoTime() + MODEL_TRY_DEADLINE_MS * 1_000_000L
        var lastError: Exception? = null
        val tried = mutableListOf<String>()
        val candidates = buildList {
            lastWorkingModel?.let { add(it) }
            addAll(MODEL_CANDIDATES.filter { it != lastWorkingModel })
        }
        for (model in candidates) {
            if (tried.isNotEmpty() && System.nanoTime() > deadlineAtNanos) break
            tried += model
            val url = "https://generativelanguage.googleapis.com/v1beta/models/$model:generateContent?key=${apiKey.trim()}"
            val request = Request.Builder().url(url).post(requestBody).build()
            val result = runCatching {
                okHttpClient.newCall(request).execute().use { response ->
                    val responseString = response.body?.string().orEmpty()
                    if (!response.isSuccessful) {
                        throw RuntimeException("Gemini API error (${response.code}) using $model: ${responseString.take(300)}")
                    }
                    parseTracks(responseString)
                }
            }
            if (result.isSuccess) return@withContext result
            val err = result.exceptionOrNull() as? Exception ?: Exception(result.exceptionOrNull()?.message ?: "Unknown error")
            lastError = err
            val msg = err.message.orEmpty()
            val fatal = msg.contains("(400)") || msg.contains("(401)") || msg.contains("(403)") || msg.contains("(429)")
            val modelMissing = msg.contains("(404)") || msg.contains("not found", ignoreCase = true) || msg.contains("not supported", ignoreCase = true)
            if (fatal && !modelMissing) return@withContext Result.failure(err)
        }
        Result.failure(RuntimeException((lastError?.message ?: "Gemini request failed") + " (tried: ${tried.joinToString()})"))
    }
}

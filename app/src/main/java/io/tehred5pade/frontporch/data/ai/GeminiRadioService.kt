package io.tehred5pade.frontporch.data.ai

import io.tehred5pade.frontporch.data.prefs.SongFeedback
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
    private val MODEL_CANDIDATES = listOf(
        "gemini-4-helium-minimal",
        "gemini-helium",
        "gemini-2.5-flash",
        "gemini-2.5-flash-lite",
        "gemini-2.0-flash",
        "gemini-2.0-flash-lite",
        "gemini-1.5-flash",
        "gemini-1.5-flash-latest",
        "gemini-1.5-pro"
    )
    @Volatile private var lastWorkingModel: String? = null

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
        val recent = recentSongs.take(90)

        val prompt = buildString {
            append("Recommend ${count.coerceIn(1, 40)} real songs I will probably like.\n\n")
            if (liked.isNotEmpty()) {
                append("LIKED:\n")
                liked.forEach { append("- $it\n") }
                append("\n")
            }
            if (disliked.isNotEmpty()) {
                append("DISLIKED (avoid similar vibes/artists):\n")
                disliked.forEach { append("- $it\n") }
                append("\n")
            }
            if (recent.isNotEmpty()) {
                append("ALREADY HEARD (do not suggest):\n")
                recent.forEach { append("- $it\n") }
                append("\n")
            }
            if (liked.isEmpty() && recent.isEmpty()) {
                append("No likes yet; pick a varied popular starter mix.\n")
            }
            append("HARD UNIQUENESS RULES (most important):\n")
            append("- Every recommended song must be a completely different song from every other song in your reply, and from every ALREADY HEARD, LIKED and DISLIKED entry.\n")
            append("- Never repeat the same song in a different version: no covers, no same title performed by a different singer, and no live, acoustic, remix, remastered, karaoke, instrumental, sped-up or slowed-down version of a song already listed.\n")
            append("- The same title counts as the same song even when the artist differs. If a favourite song is famous, list it once only, by its best-known original artist.\n")
            append("- Prefer a wide spread of different songs (and artists) over several versions of one song.\n\n")
            append("Return a list of recommended songs with title, artist, reason, and searchQuery (\"<title> <artist> official audio\").")
        }

        // Try /v1beta/interactions endpoint first with structured response schema
        val interactionsBody = JSONObject().apply {
            put("model", lastWorkingModel ?: "gemini-4-helium-minimal")
            put("input", prompt)
            put("generation_config", JSONObject().apply {
                put("thinking_level", "minimal")
            })
            put("response_format", JSONObject().apply {
                put("type", "text")
                put("mime_type", "application/json")
                put("schema", JSONObject().apply {
                    put("type", "object")
                    put("properties", JSONObject().apply {
                        put("songs", JSONObject().apply {
                            put("type", "array")
                            put("items", JSONObject().apply {
                                put("type", "object")
                                put("properties", JSONObject().apply {
                                    put("title", JSONObject().put("type", "string"))
                                    put("artist", JSONObject().put("type", "string"))
                                    put("reason", JSONObject().put("type", "string"))
                                    put("searchQuery", JSONObject().put("type", "string"))
                                })
                                put("required", JSONArray().put("title").put("artist").put("reason").put("searchQuery"))
                            })
                        })
                    })
                    put("required", JSONArray().put("songs"))
                })
            })
        }

        val interactionsRequest = Request.Builder()
            .url("https://generativelanguage.googleapis.com/v1beta/interactions")
            .header("x-goog-api-key", apiKey.trim())
            .post(interactionsBody.toString().toRequestBody("application/json; charset=utf-8".toMediaType()))
            .build()

        val interactionsResult = runCatching {
            okHttpClient.newCall(interactionsRequest).execute().use { response ->
                val bodyText = response.body?.string().orEmpty()
                if (response.isSuccessful) {
                    parseTracks(bodyText)
                } else {
                    null
                }
            }
        }.getOrNull()

        if (!interactionsResult.isNullOrEmpty()) {
            return@withContext Result.success(interactionsResult)
        }

        // Fallback to /v1beta/models/$model:generateContent endpoint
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
        }
        val msg = lastError?.message ?: "Gemini request failed"
        Result.failure(RuntimeException("$msg (tried: ${tried.joinToString()})"))
    }

    internal fun parseTracks(responseString: String): List<RadioTrack> {
        val jsonResponse = JSONObject(responseString)

        val rawText = when {
            jsonResponse.has("candidates") -> {
                val candidates = jsonResponse.optJSONArray("candidates") ?: throw RuntimeException("No candidates returned")
                if (candidates.length() == 0) throw RuntimeException("Empty candidates")
                val content = candidates.getJSONObject(0).optJSONObject("content")
                val parts = content?.optJSONArray("parts") ?: throw RuntimeException("No parts returned")
                if (parts.length() == 0) throw RuntimeException("Empty parts")
                parts.getJSONObject(0).optString("text", "[]").trim()
            }
            jsonResponse.has("outputs") -> {
                val outputs = jsonResponse.optJSONArray("outputs") ?: throw RuntimeException("No outputs returned")
                if (outputs.length() == 0) throw RuntimeException("Empty outputs")
                outputs.getJSONObject(0).optString("text", "[]").trim()
            }
            jsonResponse.has("songs") -> {
                jsonResponse.toString()
            }
            else -> responseString.trim()
        }

        var cleanText = rawText
        if (cleanText.startsWith("```json")) {
            cleanText = cleanText.removePrefix("```json").removeSuffix("```").trim()
        } else if (cleanText.startsWith("```")) {
            cleanText = cleanText.removePrefix("```").removeSuffix("```").trim()
        }

        val jsonArray = if (cleanText.startsWith("[")) {
            JSONArray(cleanText)
        } else if (cleanText.startsWith("{")) {
            val obj = JSONObject(cleanText)
            obj.optJSONArray("songs") ?: obj.optJSONArray("tracks") ?: JSONArray()
        } else {
            JSONArray()
        }

        val tracks = mutableListOf<RadioTrack>()
        for (i in 0 until jsonArray.length()) {
            val obj = jsonArray.getJSONObject(i)
            val title = obj.optString("title", "").ifBlank { obj.optString("trackName", "") }.trim()
            val artist = obj.optString("artist", "").ifBlank { obj.optString("artistName", "") }.trim()
            if (title.isBlank() && artist.isBlank()) continue
            val reason = obj.optString("reason", "Curated by AI Radio")
            val searchQuery = obj.optString("searchQuery", "$title $artist").trim().ifBlank { "$title $artist" }
            val thumbnailUrl = obj.optString("thumbnailUrl", "").takeIf { it.isNotBlank() }
            tracks.add(RadioTrack(title.ifBlank { "Unknown Track" }, artist.ifBlank { "Unknown Artist" }, reason, searchQuery, thumbnailUrl))
        }
        if (tracks.isEmpty()) throw RuntimeException("Gemini returned no songs")
        // Defence in depth against the model ignoring the uniqueness rules:
        // keep only the first occurrence of each underlying song, however it
        // is performed ("Hallelujah" by Cohen, Buckley and Pentatonix is one
        // song, heard once).
        val seenSongTitles = mutableSetOf<String>()
        return tracks.filter { track ->
            val keys = SongFeedback.titleKeyCandidates(track.title, track.artist)
            if (keys.isEmpty()) {
                true
            } else if (keys.any { it in seenSongTitles }) {
                false
            } else {
                seenSongTitles.addAll(keys)
                true
            }
        }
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
            append("Every song must be a completely different song: never repeat the same title by a different singer, and never include covers or live/acoustic/remix/remastered/karaoke versions of a song already listed. The same title counts as the same song even when the artist differs.\n")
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

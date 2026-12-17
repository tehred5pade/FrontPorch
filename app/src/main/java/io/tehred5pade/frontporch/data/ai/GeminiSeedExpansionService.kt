package io.tehred5pade.frontporch.data.ai

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject

object GeminiSeedExpansionService {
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
    private const val MODEL_TRY_DEADLINE_MS = 15_000L

    /**
     * Runs a one-time AI call to expand a broad seed topic (e.g. "cars") into 10 specific,
     * low-spam niche phrases (e.g. "exhaust sound check", "engine rebuild timelapse", "dyno pull").
     */
    suspend fun expandSeedTopic(
        okHttpClient: OkHttpClient,
        apiKey: String,
        seedTopic: String
    ): Result<List<String>> = withContext(Dispatchers.IO) {
        val cleanTopic = seedTopic.trim().lowercase()
        if (cleanTopic.isBlank()) {
            return@withContext Result.failure(IllegalArgumentException("Seed topic is blank"))
        }
        if (apiKey.isBlank()) {
            return@withContext Result.failure(IllegalArgumentException("Gemini API key is missing."))
        }

        val prompt = buildString {
            append("You are an expert YouTube content curator.\n")
            append("The user selected the seed topic '$cleanTopic' for YouTube Shorts recommendations.\n")
            append("Broad seed topics attract low-quality clickbait spam.\n")
            append("Expand this topic into 10 specific, highly-focused, low-spam niche search phrases for YouTube Shorts.\n")
            append("For example, for 'cars', generate phrases like 'exhaust sound check', 'engine rebuild timelapse', 'dyno pull', 'manual shift POV'.\n")
            append("Avoid generic single-word traps like 'cars', 'funny', 'viral', 'trending'.\n")
            append("Return ONLY a valid JSON array of 10 strings. No markdown formatting, pure JSON string array only.")
        }

        val jsonBody = JSONObject().apply {
            put("contents", JSONArray().put(
                JSONObject().put("parts", JSONArray().put(
                    JSONObject().put("text", prompt)
                ))
            ))
            put("generationConfig", JSONObject().apply {
                put("temperature", 0.7)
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
                    parsePhrases(responseString)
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
                msg.contains("PERMISSION_DENIED", ignoreCase = true) ||
                msg.contains("RESOURCE_EXHAUSTED", ignoreCase = true)
            if (authOrQuota) return@withContext Result.failure(err)
        }
        Result.failure(RuntimeException((lastError?.message ?: "Gemini expansion failed") + " (tried: ${tried.joinToString()})"))
    }

    private fun parsePhrases(responseString: String): List<String> {
        val jsonResponse = JSONObject(responseString)
        val candidates = jsonResponse.optJSONArray("candidates") ?: throw RuntimeException("No candidates returned")
        if (candidates.length() == 0) throw RuntimeException("Empty candidates")
        val content = candidates.getJSONObject(0).optJSONObject("content")
        val parts = content?.optJSONArray("parts") ?: throw RuntimeException("No parts returned")
        if (parts.length() == 0) throw RuntimeException("Empty parts")
        var rawText = parts.getJSONObject(0).optString("text", "[]").trim()

        if (rawText.startsWith("```json")) {
            rawText = rawText.removePrefix("```json").removeSuffix("```").trim()
        } else if (rawText.startsWith("```")) {
            rawText = rawText.removePrefix("```").removeSuffix("```").trim()
        }

        val jsonArray = JSONArray(rawText)
        val phrases = mutableListOf<String>()
        for (i in 0 until jsonArray.length()) {
            val phrase = jsonArray.getString(i).trim().lowercase()
            if (phrase.isNotBlank() && phrase !in phrases) {
                phrases.add(phrase)
            }
        }
        if (phrases.isEmpty()) throw RuntimeException("Gemini returned empty phrases")
        return phrases
    }
}

package io.tehred5pade.frontporch.auto

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.net.URLEncoder

class OsmSpeedLimitRepository(private val httpClient: OkHttpClient) {

    private var lastQueryMs = 0L
    private var cachedLimitMph: Int? = null

    suspend fun getSpeedLimitMph(lat: Double, lon: Double): Int? = withContext(Dispatchers.IO) {
        if (lat == 0.0 && lon == 0.0) return@withContext cachedLimitMph
        val now = System.currentTimeMillis()
        if (now - lastQueryMs < 12_000L) return@withContext cachedLimitMph
        lastQueryMs = now

        val query = """[out:json][timeout:5];way(around:25,$lat,$lon)["maxspeed"];out tags 1;"""
        val url = "https://overpass-api.de/api/interpreter?data=" + URLEncoder.encode(query, "UTF-8")

        runCatching {
            httpClient.newCall(Request.Builder().url(url).build()).execute().use { response ->
                if (!response.isSuccessful) return@use cachedLimitMph
                val elements = JSONObject(response.body?.string().orEmpty())
                    .optJSONArray("elements") ?: return@use cachedLimitMph

                if (elements.length() > 0) {
                    val rawMaxSpeed = elements.getJSONObject(0)
                        .optJSONObject("tags")
                        ?.optString("maxspeed")
                        .orEmpty()
                    // Handles "55 mph", "65", or converts "80" (km/h) if needed
                    val digits = Regex("""\d+""").find(rawMaxSpeed)?.value?.toIntOrNull()
                    if (digits != null) {
                        cachedLimitMph = if (rawMaxSpeed.contains("mph", ignoreCase = true) || digits <= 85) {
                            digits
                        } else {
                            (digits * 0.621371).toInt()
                        }
                    }
                }
                cachedLimitMph
            }
        }.getOrDefault(cachedLimitMph)
    }
}

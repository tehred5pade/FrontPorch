package io.tehred5pade.frontporch.auto

import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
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

        // The public Overpass endpoint rejects generic library User-Agents with
        // 406 (verified on-device: OkHttp's default UA never populated a limit),
        // and periodically returns 502 at capacity — hence an identifying UA,
        // short backoff retries, and the kumi.systems mirror as fallback.
        val query = """[out:json][timeout:5];way(around:25,$lat,$lon)["maxspeed"];out tags 1;"""
        val encoded = URLEncoder.encode(query, "UTF-8")
        val endpoints = listOf(
            "https://overpass-api.de/api/interpreter?data=$encoded",
            "https://overpass.kumi.systems/api/interpreter?data=$encoded"
        )

        for ((endpointIndex, url) in endpoints.withIndex()) {
            repeat(2) { attempt ->
                val parsed = runCatching {
                    httpClient.newCall(
                        Request.Builder()
                            .url(url)
                            .header(
                                "User-Agent",
                                "FrontPorch/0.4.1 (io.tehred5pade.frontporch; speed-limit lookup)"
                            )
                            .build()
                    ).execute().use { response ->
                        if (!response.isSuccessful) {
                            Log.w(
                                TAG,
                                "Overpass HTTP ${response.code} (endpoint $endpointIndex, attempt $attempt)"
                            )
                            return@use null
                        }
                        parseLimitMph(response.body?.string().orEmpty())
                    }
                }.onFailure { error ->
                    Log.w(TAG, "Overpass request failed (attempt $attempt)", error)
                }.getOrNull()

                if (parsed != null) {
                    cachedLimitMph = parsed
                    return@withContext parsed
                }
                // Back off before retrying / falling through to the mirror.
                delay(if (attempt == 0) 1_500L else 3_000L)
            }
        }
        cachedLimitMph
    }

    private fun parseLimitMph(body: String): Int? {
        val elements = runCatching { JSONObject(body) }.getOrNull()
            ?.optJSONArray("elements") ?: return null
        if (elements.length() == 0) return null
        val rawMaxSpeed = elements.getJSONObject(0)
            .optJSONObject("tags")
            ?.optString("maxspeed")
            .orEmpty()
        val digits = Regex("""\d+""").find(rawMaxSpeed)?.value?.toIntOrNull() ?: return null
        // OSM stores km/h unless suffixed, but US mappers commonly tag plain
        // numbers meaning mph — mirror the previous heuristic for those.
        return if (rawMaxSpeed.contains("mph", ignoreCase = true) || digits <= 85) {
            digits
        } else {
            (digits * 0.621371).toInt()
        }
    }

    private companion object {
        const val TAG = "OsmSpeedLimit"
    }
}

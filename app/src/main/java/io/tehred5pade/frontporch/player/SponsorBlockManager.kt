package io.tehred5pade.frontporch.player

import android.os.Handler
import android.os.Looper
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.PlayerMessage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import java.net.URLEncoder
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

enum class SponsorCategory(val apiKey: String, val displayLabel: String) {
    SPONSOR("sponsor", "Sponsor"),
    SELF_PROMO("selfpromo", "Self-Promo"),
    INTERACTION("interaction", "Subscribe Reminder"),
    INTRO("intro", "Intro"),
    OUTRO("outro", "Outro"),
    PREVIEW("preview", "Preview / Recap")
}

data class SkipSegment(
    val uuid: String,
    val category: SponsorCategory,
    val startMs: Long,
    val endMs: Long
)

class SponsorBlockRepository(
    private val httpClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(6, TimeUnit.SECONDS)
        .readTimeout(6, TimeUnit.SECONDS)
        .build()
) {
    /**
     * Queries SponsorBlock using only the first 4 hex characters of the video ID's SHA-256 hash
     * so the exact video being watched is never sent to the server.
     */
    suspend fun fetchSkipSegments(
        videoId: String,
        enabledCategories: Set<SponsorCategory> = setOf(
            SponsorCategory.SPONSOR,
            SponsorCategory.SELF_PROMO,
            SponsorCategory.INTERACTION,
            SponsorCategory.INTRO,
            SponsorCategory.OUTRO
        )
    ): List<SkipSegment> = withContext(Dispatchers.IO) {
        if (videoId.isBlank() || enabledCategories.isEmpty()) return@withContext emptyList()

        val hashPrefix = sha256Hex(videoId).take(4)
        val categoriesJson = JSONArray(enabledCategories.map { it.apiKey }).toString()
        val encodedCategories = URLEncoder.encode(categoriesJson, "UTF-8")
        val url = "https://sponsor.ajay.app/api/skipSegments/$hashPrefix?categories=$encodedCategories"

        try {
            val request = Request.Builder()
                .url(url)
                .header("User-Agent", "FrontPorch-Android")
                .build()

            httpClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful) return@withContext emptyList()
                val body = response.body?.string() ?: return@withContext emptyList()
                val resultsArray = JSONArray(body)

                val matchedSegments = mutableListOf<SkipSegment>()
                for (i in 0 until resultsArray.length()) {
                    val videoEntry = resultsArray.getJSONObject(i)
                    if (videoEntry.optString("videoID") != videoId) continue

                    val segmentsArray = videoEntry.optJSONArray("segments") ?: continue
                    for (j in 0 until segmentsArray.length()) {
                        val segObj = segmentsArray.getJSONObject(j)
                        val span = segObj.optJSONArray("segment") ?: continue
                        if (span.length() < 2) continue

                        val startMs = (span.getDouble(0) * 1000.0).toLong()
                        val endMs = (span.getDouble(1) * 1000.0).toLong()
                        val categoryKey = segObj.optString("category")
                        val category = SponsorCategory.entries.firstOrNull { it.apiKey == categoryKey }
                            ?: continue

                        if (endMs > startMs + 300L) {
                            matchedSegments += SkipSegment(
                                uuid = segObj.optString("UUID"),
                                category = category,
                                startMs = startMs,
                                endMs = endMs
                            )
                        }
                    }
                }
                mergeOverlappingSegments(matchedSegments)
            }
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            emptyList()
        }
    }

    /**
     * Merges back-to-back or overlapping segments (e.g., an intro immediately followed by a sponsor read)
     * into a single smooth seek jump.
     */
    private fun mergeOverlappingSegments(segments: List<SkipSegment>): List<SkipSegment> {
        if (segments.size <= 1) return segments.sortedBy { it.startMs }
        val sorted = segments.sortedBy { it.startMs }
        val merged = mutableListOf<SkipSegment>()

        var current = sorted.first()
        for (i in 1 until sorted.size) {
            val next = sorted[i]
            if (next.startMs <= current.endMs + 500L) {
                current = current.copy(endMs = maxOf(current.endMs, next.endMs))
            } else {
                merged += current
                current = next
            }
        }
        merged += current
        return merged
    }

    private fun sha256Hex(input: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(input.toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }
    }
}

/**
 * Attaches frame-accurate Media3 PlayerMessage triggers to ExoPlayer so playback
 * jumps automatically past SponsorBlock segments without polling loops.
 */
class SponsorBlockPlayerController(
    private val player: ExoPlayer,
    private val onSegmentSkipped: ((SkipSegment) -> Unit)? = null
) {
    private val mainHandler = Handler(Looper.getMainLooper())
    private val activeMessages = mutableListOf<PlayerMessage>()
    private var currentSegments: List<SkipSegment> = emptyList()

    /**
     * Call whenever a new video loads with the list returned by [SponsorBlockRepository.fetchSkipSegments].
     */
    fun attachSegments(segments: List<SkipSegment>) {
        clear()
        currentSegments = segments
        if (segments.isEmpty()) return

        for (segment in segments) {
            val message = player.createMessage { _, payload ->
                val target = payload as SkipSegment
                // Only seek if we are still inside the sponsor window
                if (player.currentPosition in (target.startMs - 250L)..(target.endMs - 200L)) {
                    player.seekTo(target.endMs)
                    onSegmentSkipped?.invoke(target)
                }
            }
                .setLooper(Looper.getMainLooper())
                .setPosition(segment.startMs)
                .setPayload(segment)
                .setDeleteAfterDelivery(false) // Keep alive in case the user rewinds earlier in the video
                .send()

            activeMessages += message
        }

        // If playback already started inside an opening intro/sponsor (e.g., 0:00..0:15), skip immediately
        val initialPos = player.currentPosition
        segments.firstOrNull { initialPos in it.startMs until (it.endMs - 250L) }?.let { openingSeg ->
            mainHandler.post {
                player.seekTo(openingSeg.endMs)
                onSegmentSkipped?.invoke(openingSeg)
            }
        }
    }

    /**
     * Optional helper for your Compose VideoSeekBar to draw colored markers on the scrubber timeline.
     */
    fun getLoadedSegments(): List<SkipSegment> = currentSegments

    fun clear() {
        activeMessages.forEach { runCatching { it.cancel() } }
        activeMessages.clear()
        currentSegments = emptyList()
    }
}

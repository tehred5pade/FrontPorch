package io.tehred5pade.frontporch.data.ryd

import android.content.SharedPreferences
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.io.IOException
import java.net.URLEncoder
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.max

/**
 * Public statistics returned by Return YouTube Dislike for one video.
 *
 * Both counts can be estimates maintained by RYD; they are intentionally kept as [Long]
 * because popular videos exceed the range represented comfortably by a 32-bit count.
 */
data class ReturnYouTubeDislikeStats(
    val videoId: String,
    val likes: Long,
    val dislikes: Long,
    val rating: Double = 0.0,
    val viewCount: Long = 0L,
    val deleted: Boolean = false
)

class ReturnYouTubeDislikeException(
    message: String,
    val status: Int? = null,
    cause: Throwable? = null
) : IOException(message, cause)

/**
 * Solver for the proof-of-work puzzles used by both RYD registration and vote confirmation.
 *
 * The challenge is 16 bytes. A candidate consists of a four-byte counter followed by those
 * bytes; its SHA-512 digest must contain at least `difficulty` leading zero bits. Only the
 * first four bytes are sent back, Base64 encoded, exactly as the reference clients do.
 */
internal object ReturnYouTubeDislikePuzzle {
    private const val MAX_SUPPORTED_DIFFICULTY = 24

    fun solve(challengeBase64: String, difficulty: Int): String? {
        if (difficulty !in 0..MAX_SUPPORTED_DIFFICULTY) {
            throw ReturnYouTubeDislikeException("Invalid Return YouTube Dislike puzzle difficulty: $difficulty")
        }

        val challenge = try {
            Base64.getDecoder().decode(challengeBase64)
        } catch (error: IllegalArgumentException) {
            throw ReturnYouTubeDislikeException("Invalid Return YouTube Dislike puzzle challenge", cause = error)
        }
        if (challenge.size != 16) {
            throw ReturnYouTubeDislikeException("Invalid Return YouTube Dislike puzzle challenge length")
        }

        val buffer = ByteArray(20)
        challenge.copyInto(buffer, destinationOffset = 4)
        val counterBuffer = ByteBuffer.wrap(buffer).order(ByteOrder.LITTLE_ENDIAN)
        val digest = MessageDigest.getInstance("SHA-512")
        val maxAttempts = (1L shl difficulty) * 3L

        for (counter in 0 until maxAttempts) {
            counterBuffer.position(0)
            counterBuffer.putInt(counter.toInt())
            val hash = digest.digest(buffer)
            if (countLeadingZeroBits(hash, difficulty) >= difficulty) {
                return Base64.getEncoder().encodeToString(buffer.copyOfRange(0, 4))
            }
        }
        return null
    }

    internal fun countLeadingZeroBits(bytes: ByteArray, limit: Int = Int.MAX_VALUE): Int {
        var zeroes = 0
        for (byte in bytes) {
            val value = byte.toInt() and 0xff
            if (value == 0) {
                zeroes += 8
            } else {
                zeroes += Integer.numberOfLeadingZeros(value) - 24
                break
            }
            if (zeroes >= limit) break
        }
        return zeroes
    }
}

internal fun formatReturnYouTubeDislikeCount(value: Long?): String {
    if (value == null) return "—"
    val safeValue = max(value, 0L)

    fun scaled(unit: Long, suffix: String): String {
        val formatted = String.format(Locale.US, "%.1f", safeValue.toDouble() / unit.toDouble())
        return formatted.removeSuffix(".0") + suffix
    }

    return when {
        safeValue >= 1_000_000_000L -> scaled(1_000_000_000L, "B")
        safeValue >= 1_000_000L -> scaled(1_000_000L, "M")
        safeValue >= 1_000L -> scaled(1_000L, "K")
        else -> safeValue.toString()
    }
}

/** Applies a vote transition to known counts without letting either count go negative. */
internal fun adjustedReturnYouTubeDislikeCounts(
    likes: Long?,
    dislikes: Long?,
    fromVote: Int,
    toVote: Int
): Pair<Long?, Long?> {
    val safeFrom = fromVote.coerceIn(-1, 1)
    val safeTo = toVote.coerceIn(-1, 1)
    if (safeFrom == safeTo) return likes to dislikes

    val likeDelta = (if (safeTo == 1) 1L else 0L) - (if (safeFrom == 1) 1L else 0L)
    val dislikeDelta = (if (safeTo == -1) 1L else 0L) - (if (safeFrom == -1) 1L else 0L)
    return likes?.let { max(0L, it + likeDelta) } to
        dislikes?.let { max(0L, it + dislikeDelta) }
}

internal fun parseStoredReturnYouTubeVotes(entries: Set<String>): Map<String, Int> {
    val result = HashMap<String, Int>()
    for (entry in entries) {
        val parts = entry.split(":")
        if (parts.size != 2) continue
        val videoId = parts[0]
        val value = parts[1].toIntOrNull() ?: continue
        if (ReturnYouTubeDislikeClient.isValidVideoId(videoId) && value in -1..1 && value != 0) {
            result[videoId] = value
        }
    }
    return result
}

internal fun encodeStoredReturnYouTubeVotes(votes: Map<String, Int>): Set<String> =
    votes.entries
        .filter { (_, value) -> value in -1..1 && value != 0 }
        .map { (videoId, value) -> "$videoId:$value" }
        .toSet()

/**
 * Minimal Return YouTube Dislike client.
 *
 * Registration creates a random, anonymous user ID. It is never derived from a Google or
 * YouTube account. The ID and the user's locally recorded votes are persisted in the
 * supplied preferences so toggling a vote off/on sends the correct RYD value (0/1/-1).
 */
class ReturnYouTubeDislikeClient(
    private val okHttpClient: OkHttpClient,
    private val preferences: SharedPreferences,
    private val clientVersion: String = "",
    private val clientKind: String = "android",
    private val baseUrl: String = DEFAULT_BASE_URL
) {
    private val registrationMutex = Mutex()
    private val voteMutexes = ConcurrentHashMap<String, Mutex>()
    private val secureRandom = SecureRandom()

    suspend fun fetchStats(videoId: String): ReturnYouTubeDislikeStats {
        requireValidVideoId(videoId)
        val path = "/votes?videoId=${encodeQueryValue(videoId)}"
        val response = execute(getRequest(path))
        if (response.code == 404) {
            throw ReturnYouTubeDislikeException("No Return YouTube Dislike data for $videoId", status = 404)
        }
        if (!response.isSuccessful) {
            throw ReturnYouTubeDislikeException("RYD stats request failed", status = response.code)
        }

        val json = parseJsonObject(response.body, "RYD stats")
        return ReturnYouTubeDislikeStats(
            videoId = json.optString("id", videoId).ifBlank { videoId },
            likes = max(0L, json.optLong("likes", 0L)),
            dislikes = max(0L, json.optLong("dislikes", 0L)),
            rating = json.optDouble("rating", 0.0),
            viewCount = max(0L, json.optLong("viewCount", 0L)),
            deleted = json.optBoolean("deleted", false)
        )
    }

    fun storedVote(videoId: String): Int {
        if (!isValidVideoId(videoId)) return 0
        return synchronized(preferences) { parseStoredVotesLocked()[videoId] ?: 0 }
    }

    /**
     * Sends a confirmed vote to RYD. [value] must be 1 (like), -1 (dislike), or 0 (clear).
     * Returns the confirmed value after it has been persisted locally.
     */
    suspend fun submitVote(
        videoId: String,
        value: Int,
        playbackPosition: Int? = null
    ): Int {
        requireValidVideoId(videoId)
        require(value in -1..1) { "RYD vote value must be -1, 0, or 1" }
        val mutex = voteMutexes.getOrPut(videoId) { Mutex() }
        return mutex.withLock {
            performVote(
                videoId = videoId,
                value = value,
                playbackPosition = normalizePlaybackPosition(playbackPosition),
                allowAuthenticationRetry = true
            )
        }
    }

    suspend fun ensureRegistered(force: Boolean = false): String {
        if (!force) {
            loadConfirmedUserId()?.let { return it }
        }

        return registrationMutex.withLock {
            if (!force) {
                loadConfirmedUserId()?.let { return@withLock it }
            } else {
                clearCredentialLocked(clearVotes = true)
            }

            val userId = generateUserId()
            repeat(REGISTRATION_PUZZLE_ATTEMPTS) {
                val path = "/puzzle/registration?userId=${encodeQueryValue(userId)}"
                val puzzleResponse = execute(getRequest(path))
                if (!puzzleResponse.isSuccessful) {
                    throw ReturnYouTubeDislikeException(
                        "RYD registration puzzle request failed",
                        status = puzzleResponse.code
                    )
                }

                val puzzle = parsePuzzle(puzzleResponse.body)
                val solution = ReturnYouTubeDislikePuzzle.solve(puzzle.challenge, puzzle.difficulty)
                    ?: return@repeat

                val confirmationResponse = execute(
                    postJsonRequest(
                        path = path,
                        body = JSONObject().put("solution", solution)
                    )
                )
                if (!confirmationResponse.isSuccessful) {
                    throw ReturnYouTubeDislikeException(
                        "RYD registration confirmation failed",
                        status = confirmationResponse.code
                    )
                }
                if (!isConfirmedTrue(confirmationResponse.body)) {
                    throw ReturnYouTubeDislikeException("RYD registration was not confirmed")
                }

                saveConfirmedUserIdLocked(userId)
                return@withLock userId
            }

            throw ReturnYouTubeDislikeException("Unable to solve the RYD registration puzzle")
        }
    }

    private suspend fun performVote(
        videoId: String,
        value: Int,
        playbackPosition: Int?,
        allowAuthenticationRetry: Boolean
    ): Int {
        var userId = ensureRegistered()

        repeat(VOTE_PUZZLE_ATTEMPTS) {
            val voteBody = JSONObject().apply {
                put("userId", userId)
                put("videoId", videoId)
                put("value", value)
                playbackPosition?.let { put("playbackPosition", it) }
                clientVersion.takeIf { it.isNotBlank() }?.let { put("clientVersion", it) }
                clientKind.takeIf { it.isNotBlank() }?.let { put("clientKind", it) }
            }
            val voteResponse = execute(postJsonRequest("/interact/vote", voteBody))
            if (voteResponse.code == 401) {
                if (!allowAuthenticationRetry) {
                    throw ReturnYouTubeDislikeException("RYD vote was unauthorized", status = 401)
                }
                userId = ensureRegistered(force = true)
                return performVote(videoId, value, playbackPosition, allowAuthenticationRetry = false)
            }
            if (!voteResponse.isSuccessful) {
                throw ReturnYouTubeDislikeException("RYD vote submission failed", status = voteResponse.code)
            }

            val puzzle = parsePuzzle(voteResponse.body)
            val solution = ReturnYouTubeDislikePuzzle.solve(puzzle.challenge, puzzle.difficulty)
                ?: return@repeat

            val confirmBody = JSONObject().apply {
                put("solution", solution)
                put("userId", userId)
                put("videoId", videoId)
            }
            val confirmationResponse = execute(postJsonRequest("/interact/confirmVote", confirmBody))
            if (confirmationResponse.code == 401) {
                if (!allowAuthenticationRetry) {
                    throw ReturnYouTubeDislikeException("RYD vote confirmation was unauthorized", status = 401)
                }
                userId = ensureRegistered(force = true)
                return performVote(videoId, value, playbackPosition, allowAuthenticationRetry = false)
            }
            if (!confirmationResponse.isSuccessful) {
                throw ReturnYouTubeDislikeException(
                    "RYD vote confirmation failed",
                    status = confirmationResponse.code
                )
            }
            if (!isConfirmedTrue(confirmationResponse.body)) {
                throw ReturnYouTubeDislikeException("RYD vote was not confirmed")
            }

            storeVoteLocked(videoId, value)
            return value
        }

        throw ReturnYouTubeDislikeException("Unable to solve the RYD vote puzzle")
    }

    private fun generateUserId(): String = buildString(USER_ID_LENGTH) {
        repeat(USER_ID_LENGTH) {
            append(USER_ID_CHARSET[secureRandom.nextInt(USER_ID_CHARSET.length)])
        }
    }

    private fun loadConfirmedUserId(): String? = synchronized(preferences) {
        if (!preferences.getBoolean(KEY_REGISTRATION_CONFIRMED, false)) return@synchronized null
        preferences.getString(KEY_USER_ID, null)
            ?.takeIf { it.length == USER_ID_LENGTH && it.all { char -> char in USER_ID_CHARSET } }
    }

    private fun saveConfirmedUserIdLocked(userId: String) {
        synchronized(preferences) {
            preferences.edit()
                .putString(KEY_USER_ID, userId)
                .putBoolean(KEY_REGISTRATION_CONFIRMED, true)
                .apply()
        }
    }

    private fun clearCredentialLocked(clearVotes: Boolean) {
        synchronized(preferences) {
            val editor = preferences.edit()
                .remove(KEY_USER_ID)
                .putBoolean(KEY_REGISTRATION_CONFIRMED, false)
            if (clearVotes) editor.remove(KEY_VOTES)
            editor.apply()
        }
    }

    private fun storeVoteLocked(videoId: String, value: Int) {
        synchronized(preferences) {
            val votes = parseStoredVotesLocked().toMutableMap()
            if (value == 0) {
                votes.remove(videoId)
            } else {
                votes[videoId] = value
            }
            preferences.edit()
                .putStringSet(KEY_VOTES, encodeStoredReturnYouTubeVotes(votes))
                .apply()
        }
    }

    private fun parseStoredVotesLocked(): Map<String, Int> =
        parseStoredReturnYouTubeVotes(preferences.getStringSet(KEY_VOTES, emptySet()).orEmpty())

    private suspend fun execute(request: Request): HttpResponse = withContext(Dispatchers.IO) {
        okHttpClient.newCall(request).execute().use { response ->
            HttpResponse(
                code = response.code,
                body = response.body?.string().orEmpty()
            )
        }
    }

    private fun getRequest(path: String): Request = baseRequest(path)
        .header("Accept", "application/json")
        .get()
        .build()

    private fun postJsonRequest(path: String, body: JSONObject): Request = baseRequest(path)
        .header("Accept", "application/json")
        .post(body.toString().toRequestBody(JSON_MEDIA_TYPE))
        .build()

    private fun baseRequest(path: String): Request.Builder = Request.Builder()
        .url("${normalizedBaseUrl()}$path")
        .header("User-Agent", userAgent())

    private fun normalizedBaseUrl(): String = baseUrl.trim().trimEnd('/')

    private fun userAgent(): String {
        val version = clientVersion.trim()
        return if (version.isBlank()) {
            "FrontPorch-Android"
        } else {
            "FrontPorch-Android/$version"
        }
    }

    private fun parseJsonObject(body: String, operation: String): JSONObject = try {
        JSONObject(body)
    } catch (error: Exception) {
        throw ReturnYouTubeDislikeException("$operation returned invalid JSON", cause = error)
    }

    private fun parsePuzzle(body: String): Puzzle {
        val json = parseJsonObject(body, "RYD puzzle")
        val challenge = json.optString("challenge").takeIf { it.isNotBlank() && it != "null" }
            ?: throw ReturnYouTubeDislikeException("RYD puzzle is missing its challenge")
        if (!json.has("difficulty")) {
            throw ReturnYouTubeDislikeException("RYD puzzle is missing its difficulty")
        }
        return Puzzle(
            challenge = challenge,
            difficulty = json.optInt("difficulty", -1)
        )
    }

    private fun isConfirmedTrue(body: String): Boolean = body.trim().equals("true", ignoreCase = true)

    private fun normalizePlaybackPosition(value: Int?): Int? =
        value?.takeIf { it in 0..MAX_PLAYBACK_POSITION }

    private fun requireValidVideoId(videoId: String) {
        require(isValidVideoId(videoId)) { "Invalid YouTube video ID: $videoId" }
    }

    private fun encodeQueryValue(value: String): String = URLEncoder.encode(value, Charsets.UTF_8.name())

    private data class HttpResponse(val code: Int, val body: String) {
        val isSuccessful: Boolean get() = code in 200..299
    }

    private data class Puzzle(val challenge: String, val difficulty: Int)

    companion object {
        const val DEFAULT_BASE_URL = "https://returnyoutubedislikeapi.com"

        private const val USER_ID_LENGTH = 36
        private const val REGISTRATION_PUZZLE_ATTEMPTS = 2
        private const val VOTE_PUZZLE_ATTEMPTS = 3
        private const val MAX_PLAYBACK_POSITION = 2_147_483_646
        private const val USER_ID_CHARSET = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789"
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()

        private const val KEY_USER_ID = "user_id"
        private const val KEY_REGISTRATION_CONFIRMED = "registration_confirmed"
        private const val KEY_VOTES = "votes"

        private val VIDEO_ID_REGEX = Regex("^[A-Za-z0-9_-]{11}$")

        fun isValidVideoId(videoId: String): Boolean = VIDEO_ID_REGEX.matches(videoId)
    }
}

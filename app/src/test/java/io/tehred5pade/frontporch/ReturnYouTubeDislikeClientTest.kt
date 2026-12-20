package io.tehred5pade.frontporch

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.tehred5pade.frontporch.data.ryd.ReturnYouTubeDislikeClient
import io.tehred5pade.frontporch.data.ryd.ReturnYouTubeDislikePuzzle
import io.tehred5pade.frontporch.data.ryd.adjustedReturnYouTubeDislikeCounts
import io.tehred5pade.frontporch.data.ryd.encodeStoredReturnYouTubeVotes
import io.tehred5pade.frontporch.data.ryd.formatReturnYouTubeDislikeCount
import io.tehred5pade.frontporch.data.ryd.parseStoredReturnYouTubeVotes
import kotlinx.coroutines.runBlocking
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.security.MessageDigest
import java.util.Base64

@RunWith(AndroidJUnit4::class)
class ReturnYouTubeDislikeClientTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val preferences = context.getSharedPreferences("ryd_client_test", Context.MODE_PRIVATE)
    private val challengeBytes = ByteArray(16) { (it + 1).toByte() }
    private val challengeBase64: String = Base64.getEncoder().encodeToString(challengeBytes)

    @Before
    fun setUp() {
        preferences.edit().clear().commit()
    }

    @Test
    fun puzzleSolverReturnsCounterWithRequiredLeadingZeroBits() {
        val difficulty = 8
        val solution = ReturnYouTubeDislikePuzzle.solve(challengeBase64, difficulty)
        assertNotNull(solution)

        val counter = Base64.getDecoder().decode(solution)
        assertEquals(4, counter.size)
        val candidate = counter + challengeBytes
        val hash = MessageDigest.getInstance("SHA-512").digest(candidate)
        assertTrue(ReturnYouTubeDislikePuzzle.countLeadingZeroBits(hash, difficulty) >= difficulty)
    }

    @Test
    fun leadingZeroBitCounterMatchesKnownBytes() {
        assertEquals(8, ReturnYouTubeDislikePuzzle.countLeadingZeroBits(byteArrayOf(0)))
        assertEquals(7, ReturnYouTubeDislikePuzzle.countLeadingZeroBits(byteArrayOf(1)))
        assertEquals(4, ReturnYouTubeDislikePuzzle.countLeadingZeroBits(byteArrayOf(0x08)))
        assertEquals(15, ReturnYouTubeDislikePuzzle.countLeadingZeroBits(byteArrayOf(0, 0x01)))
    }

    @Test
    fun countFormatterUsesCompactSuffixes() {
        assertEquals("—", formatReturnYouTubeDislikeCount(null))
        assertEquals("0", formatReturnYouTubeDislikeCount(0))
        assertEquals("999", formatReturnYouTubeDislikeCount(999))
        assertEquals("1K", formatReturnYouTubeDislikeCount(1_000))
        assertEquals("1.5K", formatReturnYouTubeDislikeCount(1_500))
        assertEquals("1M", formatReturnYouTubeDislikeCount(1_000_000))
        assertEquals("1.3M", formatReturnYouTubeDislikeCount(1_250_000))
        assertEquals("2.5B", formatReturnYouTubeDislikeCount(2_500_000_000L))
    }

    @Test
    fun voteTransitionsAdjustCountsAndClampAtZero() {
        assertEquals(101L to 50L, adjustedReturnYouTubeDislikeCounts(100, 50, 0, 1))
        assertEquals(100L to 51L, adjustedReturnYouTubeDislikeCounts(101, 50, 1, -1))
        assertEquals(100L to 50L, adjustedReturnYouTubeDislikeCounts(100, 51, -1, 0))
        assertEquals(0L to 1L, adjustedReturnYouTubeDislikeCounts(0, 0, 1, -1))
        assertEquals(null to null, adjustedReturnYouTubeDislikeCounts(null, null, 0, 1))
    }

    @Test
    fun storedVoteEncodingIgnoresZeroAndInvalidEntries() {
        val parsed = parseStoredReturnYouTubeVotes(
            setOf(
                "dQw4w9WgXcQ:1",
                "abcdefghijk:-1",
                "bad-id:1",
                "12345678901:0",
                "12345678902:2",
                "not-a-vote"
            )
        )
        assertEquals(mapOf("dQw4w9WgXcQ" to 1, "abcdefghijk" to -1), parsed)
        assertEquals(setOf("dQw4w9WgXcQ:1"), encodeStoredReturnYouTubeVotes(mapOf("dQw4w9WgXcQ" to 1)))
    }

    @Test
    fun fetchStatsParsesRydResponse() = runBlocking {
        val client = ReturnYouTubeDislikeClient(
            okHttpClient = fakeRydClient(),
            preferences = preferences,
            clientVersion = "test",
            baseUrl = "https://example.test"
        )

        val stats = client.fetchStats("dQw4w9WgXcQ")
        assertEquals(19_584_025L, stats.likes)
        assertEquals(524_023L, stats.dislikes)
        assertEquals(1_848_078_610L, stats.viewCount)
    }

    @Test
    fun submitVoteRegistersSolvesVotePuzzleAndPersistsVote() = runBlocking {
        val requests = mutableListOf<Pair<String, String>>()
        val client = ReturnYouTubeDislikeClient(
            okHttpClient = fakeRydClient(requests),
            preferences = preferences,
            clientVersion = "test-version",
            baseUrl = "https://example.test"
        )

        val confirmed = client.submitVote("dQw4w9WgXcQ", -1, playbackPosition = 42)

        assertEquals(-1, confirmed)
        assertEquals(-1, client.storedVote("dQw4w9WgXcQ"))
        assertEquals(true, preferences.getBoolean("registration_confirmed", false))
        assertEquals(36, preferences.getString("user_id", null)?.length)
        assertEquals(
            listOf(
                "GET /puzzle/registration",
                "POST /puzzle/registration",
                "POST /interact/vote",
                "POST /interact/confirmVote"
            ),
            requests.map { (request, _) -> request }
        )

        val registrationSolution = JSONObject(requests[1].second).getString("solution")
        val voteBody = JSONObject(requests[2].second)
        val userId = voteBody.getString("userId")
        assertEquals("dQw4w9WgXcQ", voteBody.getString("videoId"))
        assertEquals(-1, voteBody.getInt("value"))
        assertEquals(42, voteBody.getInt("playbackPosition"))
        assertEquals("test-version", voteBody.getString("clientVersion"))
        assertEquals("android", voteBody.getString("clientKind"))

        val confirmBody = JSONObject(requests[3].second)
        assertEquals(userId, confirmBody.getString("userId"))
        assertEquals("dQw4w9WgXcQ", confirmBody.getString("videoId"))
        assertSolutionSolvesPuzzle(registrationSolution)
        assertSolutionSolvesPuzzle(confirmBody.getString("solution"))
    }

    private fun assertSolutionSolvesPuzzle(solutionBase64: String) {
        val counter = Base64.getDecoder().decode(solutionBase64)
        val hash = MessageDigest.getInstance("SHA-512").digest(counter + challengeBytes)
        assertTrue(ReturnYouTubeDislikePuzzle.countLeadingZeroBits(hash, 4) >= 4)
    }

    private fun fakeRydClient(recordedRequests: MutableList<Pair<String, String>>? = null): OkHttpClient =
        OkHttpClient.Builder()
            .addInterceptor(FakeRydInterceptor(recordedRequests))
            .build()

    private inner class FakeRydInterceptor(
        private val recordedRequests: MutableList<Pair<String, String>>?
    ) : Interceptor {
        override fun intercept(chain: Interceptor.Chain): Response {
            val request = chain.request()
            val path = request.url.encodedPath
            val body = request.bodyText()
            recordedRequests?.add("${request.method} $path" to body)

            val responseBody = when {
                request.method == "GET" && path == "/votes" -> """
                    {
                      "id":"dQw4w9WgXcQ",
                      "likes":19584025,
                      "dislikes":524023,
                      "rating":4.895758553987935,
                      "viewCount":1848078610,
                      "deleted":false
                    }
                """.trimIndent()

                request.method == "GET" && path == "/puzzle/registration" -> puzzleJson()
                request.method == "POST" && path == "/puzzle/registration" -> "true"
                request.method == "POST" && path == "/interact/vote" -> puzzleJson()
                request.method == "POST" && path == "/interact/confirmVote" -> "true"
                else -> return jsonResponse(request, 404, "{}")
            }

            return jsonResponse(request, 200, responseBody)
        }

        private fun puzzleJson(): String = JSONObject()
            .put("challenge", challengeBase64)
            .put("solution", JSONObject.NULL)
            .put("difficulty", 4)
            .toString()

        private fun jsonResponse(request: Request, code: Int, body: String): Response =
            Response.Builder()
                .request(request)
                .protocol(Protocol.HTTP_1_1)
                .code(code)
                .message(if (code == 200) "OK" else "Error")
                .body(body.toResponseBody("application/json".toMediaType()))
                .build()
    }

    private fun Request.bodyText(): String {
        val body = body ?: return ""
        val buffer = Buffer()
        body.writeTo(buffer)
        return buffer.readUtf8()
    }
}

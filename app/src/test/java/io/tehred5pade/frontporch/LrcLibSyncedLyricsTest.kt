package io.tehred5pade.frontporch

import androidx.test.ext.junit.runners.AndroidJUnit4
import io.tehred5pade.frontporch.data.lyrics.LrcLibLyricsClient
import io.tehred5pade.frontporch.data.lyrics.SyncedLyricLine
import io.tehred5pade.frontporch.data.lyrics.SyncedLyricWord
import io.tehred5pade.frontporch.data.lyrics.SyncedLyricsParser
import kotlinx.coroutines.runBlocking
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class LrcLibSyncedLyricsTest {

    @Test
    fun parseLrcHandlesOffsetMultipleTimestampsAndEnhancedWords() {
        val lines = SyncedLyricsParser.parseLrc(
            """
            [ti:Test Song]
            [offset:+100]
            [00:01.5][00:05.00] <00:01.50>Hello <00:02.00>world
            [00:03.25] Next line
            """.trimIndent()
        )

        assertEquals(3, lines.size)
        assertEquals(1_600L, lines[0].startMs)
        assertEquals(3_350L, lines[0].endMs)
        assertEquals("Hello world", lines[0].text)
        assertEquals(listOf("Hello ", "world"), lines[0].words.map { it.text })
        assertEquals(listOf(1_600L, 2_100L), lines[0].words.map { it.startMs })
        assertEquals("Next line", lines[1].text)
        assertEquals(5_100L, lines[2].startMs)
        assertEquals("Hello world", lines[2].text)
    }

    @Test
    fun parseLyricsFileHandlesQuotedWordsAndTimings() {
        val lines = SyncedLyricsParser.parseLyricsFile(
            """
            version: '1.0'
            metadata:
              title: Test Song
            lines:
            - text: I've been here
              start_ms: 1000
              end_ms: 2200
              words:
              - text: 'I''ve '
                start_ms: 1000
              - text: 'been '
                start_ms: 1400
              - text: here
                start_ms: 1800
            - text: Second line
              start_ms: 3000
              end_ms: 4100
              words:
              - text: 'Second '
                start_ms: 3050
              - text: line
                start_ms: 3500
            """.trimIndent()
        )

        assertEquals(2, lines.size)
        assertEquals("I've been here", lines[0].text)
        assertEquals(1_000L, lines[0].startMs)
        assertEquals(2_200L, lines[0].endMs)
        assertEquals(listOf("I've ", "been ", "here"), lines[0].words.map { it.text })
        assertEquals(listOf(1_000L, 1_400L, 1_800L), lines[0].words.map { it.startMs })
        assertEquals(2_200L, lines[0].words.last().endMs)
        assertEquals("Second line", lines[1].text)
    }

    @Test
    fun activeIndexesUseBinarySearchBoundaries() {
        val lines = listOf(
            SyncedLyricLine(1_000, 2_000, "one"),
            SyncedLyricLine(2_000, 3_500, "two"),
            SyncedLyricLine(3_500, 5_000, "three")
        )
        assertEquals(-1, SyncedLyricsParser.activeLineIndex(lines, 999))
        assertEquals(0, SyncedLyricsParser.activeLineIndex(lines, 1_000))
        assertEquals(1, SyncedLyricsParser.activeLineIndex(lines, 3_499))
        assertEquals(2, SyncedLyricsParser.activeLineIndex(lines, 9_000))

        val words = listOf(
            SyncedLyricWord("one ", 1_000, 1_500),
            SyncedLyricWord("two", 1_500, 2_000)
        )
        assertEquals(-1, SyncedLyricsParser.activeWordIndex(words, 999))
        assertEquals(0, SyncedLyricsParser.activeWordIndex(words, 1_499))
        assertEquals(1, SyncedLyricsParser.activeWordIndex(words, 1_500))
    }

    @Test
    fun estimatedWordsDistributeAcrossLineAndPreserveText() {
        val line = SyncedLyricLine(
            startMs = 1_000,
            endMs = 4_000,
            text = "one two three"
        )
        val words = SyncedLyricsParser.estimatedWords(line)

        assertEquals("one two three", words.joinToString("") { it.text })
        assertEquals(1_000L, words[0].startMs)
        assertEquals(1_923L, words[1].startMs)
        assertEquals(2_846L, words[2].startMs)
        assertEquals(4_000L, words.last().endMs)
    }

    @Test
    fun recordParserPrefersLyricsFileWordSyncAndHandlesPlainAndInstrumental() {
        val client = testClient()

        val wordSynced = client.lyricsFromRecord(
            JSONObject()
                .put("trackName", "Song")
                .put("artistName", "Artist")
                .put("duration", 200)
                .put("hasWordSync", true)
                .put("syncedLyrics", "[00:01.00] Hello world")
                .put("lyricsfile", wordSyncedLyricsFile())
        )
        assertTrue(wordSynced.hasWordSync)
        assertEquals(listOf("Hello ", "world"), wordSynced.lines.single().words.map { it.text })

        val plain = client.lyricsFromRecord(
            JSONObject()
                .put("trackName", "Plain Song")
                .put("plainLyrics", "Only plain lyrics")
                .put("syncedLyrics", JSONObject.NULL)
        )
        assertTrue(plain.lines.isEmpty())
        assertEquals("Only plain lyrics", plain.plainText)

        val instrumental = client.lyricsFromRecord(
            JSONObject()
                .put("trackName", "Instrumental Song")
                .put("instrumental", true)
                .put("plainLyrics", JSONObject.NULL)
                .put("syncedLyrics", JSONObject.NULL)
        )
        assertTrue(instrumental.instrumental)
        assertTrue(instrumental.lines.isEmpty())
    }

    @Test
    fun fetchUsesExactEndpointWithCleanedMetadataDurationAndUserAgent() = runBlocking {
        val recorded = mutableListOf<RecordedRequest>()
        val client = testClient(
            OkHttpClient.Builder()
                .addInterceptor(FakeLrcLibInterceptor(recorded))
                .build()
        )

        val lyrics = client.fetch(
            title = "Song (Official Video)",
            artist = "Artist - Topic",
            durationSeconds = 200
        )

        assertEquals("Song", lyrics?.trackName)
        assertTrue(lyrics?.hasWordSync == true)
        assertEquals("Hello world", lyrics?.lines?.single()?.text)
        assertEquals(1, recorded.size)
        assertEquals("/api/get", recorded.single().path)
        assertEquals("Song", recorded.single().query["track_name"])
        assertEquals("Artist", recorded.single().query["artist_name"])
        assertEquals("200", recorded.single().query["duration"])
        assertEquals(LrcLibLyricsClient.DEFAULT_USER_AGENT, recorded.single().userAgent)
    }

    @Test
    fun fetchSearchFallbackChoosesSyncedDurationMatchOverPlainWrongVersion() = runBlocking {
        val recorded = mutableListOf<RecordedRequest>()
        val client = testClient(
            OkHttpClient.Builder()
                .addInterceptor(FakeLrcLibInterceptor(recorded, exactNotFound = true))
                .build()
        )

        val lyrics = client.fetch(
            title = "Song",
            artist = "Artist",
            durationSeconds = 200
        )

        assertEquals("Song", lyrics?.trackName)
        assertTrue(lyrics?.hasSyncedLyrics == true)
        assertTrue(recorded.any { it.path == "/api/search" })
    }

    @Test
    fun fetchStopsAfterRateLimitResponse() = runBlocking {
        val recorded = mutableListOf<RecordedRequest>()
        val client = testClient(
            OkHttpClient.Builder()
                .addInterceptor(FakeLrcLibInterceptor(recorded, rateLimited = true))
                .build()
        )

        val lyrics = client.fetch(
            title = "Song",
            artist = "Artist",
            durationSeconds = 200
        )

        assertNull(lyrics)
        assertEquals(1, recorded.size)
    }

    @Test
    fun fetchReturnsNullForBlankTitleWithoutRequesting() = runBlocking {
        val recorded = mutableListOf<RecordedRequest>()
        val client = testClient(
            OkHttpClient.Builder()
                .addInterceptor(FakeLrcLibInterceptor(recorded))
                .build()
        )

        assertNull(client.fetch(title = " ", artist = "Artist"))
        assertTrue(recorded.isEmpty())
    }

    private fun testClient(httpClient: OkHttpClient = OkHttpClient()): LrcLibLyricsClient =
        LrcLibLyricsClient(
            okHttpClient = httpClient,
            baseUrl = "https://example.test",
            requestDelayMs = 0L
        )

    private fun wordSyncedLyricsFile(): String =
        """
        version: '1.0'
        metadata:
          title: Song
          artist: Artist
          duration_ms: 200000
          instrumental: false
        lines:
        - text: Hello world
          start_ms: 1000
          end_ms: 2000
          words:
          - text: 'Hello '
            start_ms: 1000
          - text: world
            start_ms: 1500
        """.trimIndent()

    private fun exactRecordJson(): String = JSONObject()
        .put("id", 123)
        .put("trackName", "Song")
        .put("artistName", "Artist")
        .put("albumName", "Album")
        .put("duration", 200)
        .put("instrumental", false)
        .put("hasWordSync", true)
        .put("plainLyrics", "Hello world")
        .put("syncedLyrics", "[00:01.00] Hello world")
        .put("lyricsfile", wordSyncedLyricsFile())
        .toString()

    private fun searchResultsJson(): String {
        val wrong = JSONObject()
            .put("id", 1)
            .put("trackName", "Song (Karaoke Version)")
            .put("artistName", "Artist")
            .put("duration", 300)
            .put("instrumental", false)
            .put("hasWordSync", false)
            .put("plainLyrics", "Wrong plain lyrics")
            .put("syncedLyrics", JSONObject.NULL)
        val correct = JSONObject(exactRecordJson())
        return JSONArray().put(wrong).put(correct).toString()
    }

    private data class RecordedRequest(
        val method: String,
        val path: String,
        val query: Map<String, String>,
        val userAgent: String?
    )

    private inner class FakeLrcLibInterceptor(
        private val recorded: MutableList<RecordedRequest>,
        private val exactNotFound: Boolean = false,
        private val rateLimited: Boolean = false
    ) : Interceptor {
        override fun intercept(chain: Interceptor.Chain): Response {
            val request = chain.request()
            recorded += RecordedRequest(
                method = request.method,
                path = request.url.encodedPath,
                query = request.url.queryParameterNames.associateWith { name ->
                    request.url.queryParameter(name).orEmpty()
                },
                userAgent = request.header("User-Agent")
            )

            if (rateLimited) {
                return response(request, 429, """{"message":"slow down"}""")
                    .newBuilder()
                    .header("Retry-After", "30")
                    .build()
            }

            return when {
                request.url.encodedPath == "/api/get" && !exactNotFound ->
                    response(request, 200, exactRecordJson())

                request.url.encodedPath == "/api/get" ->
                    response(request, 404, """{"message":"not found"}""")

                request.url.encodedPath == "/api/search" ->
                    response(request, 200, searchResultsJson())

                else -> response(request, 404, "{}")
            }
        }

        private fun response(request: Request, code: Int, body: String): Response =
            Response.Builder()
                .request(request)
                .protocol(Protocol.HTTP_1_1)
                .code(code)
                .message(if (code == 200) "OK" else "Error")
                .body(body.toResponseBody("application/json".toMediaType()))
                .build()
    }
}

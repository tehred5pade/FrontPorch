package io.tehred5pade.frontporch

import androidx.test.ext.junit.runners.AndroidJUnit4
import io.tehred5pade.frontporch.data.db.SubscriptionEntity
import io.tehred5pade.frontporch.data.innertube.SubscriptionFeedService
import kotlinx.coroutines.runBlocking
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Regression test for Kyle Hill's channel Shorts returning empty: YouTube now
 * serves the shorts playlist browse in the new elementRenderer format
 * (videoWithContextModel), which the legacy renderer parser extracted as zero
 * items. The fixture is a trimmed capture of the real browse response.
 */
@RunWith(AndroidJUnit4::class)
class SubscriptionFeedServiceShortsParseTest {

    private fun fakeClient(body: String): OkHttpClient = OkHttpClient.Builder()
        .addInterceptor { chain ->
            val request = chain.request()
            Response.Builder()
                .request(request)
                .protocol(Protocol.HTTP_1_1)
                .code(200)
                .message("OK")
                .body(body.toResponseBody("application/json".toMediaType()))
                .build()
        }
        .build()

    @Test
    fun channelShortsPageParsesElementRendererFormat() = runBlocking {
        val fixture = javaClass.getResource("/kyle_shorts_browse_fixture.json")!!
            .readText()
        val service = SubscriptionFeedService(fakeClient(fixture))
        val sub = SubscriptionEntity(channelId = "UC7yF9tV4xWEMZkel7q8La_w", name = "Kyle Hill")

        val page = service.fetchChannelShortsPage(sub, continuation = null).getOrThrow()

        assertEquals(1, page.items.size)
        val item = page.items[0]
        assertEquals("qOAl1KYNYu0", item.videoId)
        assertTrue(item.title.startsWith("I too am building a drone"))
        assertTrue(item.isShort)
        assertEquals(20, item.durationSeconds)
        assertTrue("views parsed: ${item.views}", item.views > 0L)
        assertEquals("PAGE2_TOKEN", page.nextContinuation)
    }

    @Test
    fun channelShortsPageStillParsesLegacyPlaylistRenderer() = runBlocking {
        val legacy = """
            {"contents":{"playlistVideoListRenderer":{"contents":[
              {"playlistVideoRenderer":{
                "videoId":"abcDEF12345",
                "title":{"runs":[{"text":"Legacy short title"}]},
                "lengthSeconds":42,
                "publishedTimeText":{"simpleText":"3 days ago"},
                "thumbnailMoving":{"some":1}
              }}
            ],"continuations":[{"nextContinuationData":{"continuation":"LEGACY_TOKEN"}}]}}}
        """.trimIndent()
        val service = SubscriptionFeedService(fakeClient(legacy))
        val sub = SubscriptionEntity(channelId = "UC7yF9tV4xWEMZkel7q8La_w", name = "Kyle Hill")

        val page = service.fetchChannelShortsPage(sub, continuation = null).getOrThrow()

        assertEquals(1, page.items.size)
        assertEquals("abcDEF12345", page.items[0].videoId)
        assertEquals("Legacy short title", page.items[0].title)
        assertTrue(page.items[0].isShort)
        assertEquals("LEGACY_TOKEN", page.nextContinuation)
    }
}

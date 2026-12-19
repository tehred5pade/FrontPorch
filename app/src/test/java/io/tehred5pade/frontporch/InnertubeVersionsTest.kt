package io.tehred5pade.frontporch

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.tehred5pade.frontporch.extractor.InnertubeVersions
import kotlinx.coroutines.runBlocking
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class InnertubeVersionsTest {

    private val context: Context = ApplicationProvider.getApplicationContext()

    private val cannedBasePy = """
        INNERTUBE_CLIENTS = {
            'web': {
                'INNERTUBE_CONTEXT': {
                    'client': {
                        'clientName': 'WEB',
                        'clientVersion': '2.20990101.00.00',
                    },
                },
            },
            'android': {
                'INNERTUBE_CONTEXT': {
                    'client': {
                        'clientName': 'ANDROID',
                        'clientVersion': '99.1.2',
                        'userAgent': 'com.google.android.youtube/99.1.2 (Linux; U; Android 15) gzip',
                    },
                },
            },
            'android_vr': {
                'INNERTUBE_CONTEXT': {
                    'client': {
                        'clientName': 'ANDROID_VR',
                        'clientVersion': '9.87.65',
                    },
                },
            },
            'ios': {
                'INNERTUBE_CONTEXT': {
                    'client': {
                        'clientName': 'IOS',
                        'clientVersion': '88.7.6',
                    },
                },
            },
            'mweb': {
                'INNERTUBE_CONTEXT': {
                    'client': {
                        'clientName': 'MWEB',
                        'clientVersion': '2.20990101.05.00',
                    },
                },
            },
            'tv': {
                'INNERTUBE_CONTEXT': {
                    'client': {
                        'clientName': 'TVHTML5',
                        'clientVersion': '7.20990101.00.00',
                    },
                },
            },
        }
    """.trimIndent()

    private val cannedYoutubeHtml = """<html><script>ytcfg.set({"INNERTUBE_CLIENT_VERSION":"2.20990102.00.00"})</script></html>"""

    private fun fakeClient(): OkHttpClient = OkHttpClient.Builder()
        .addInterceptor { chain ->
            val request: Request = chain.request()
            val body = when {
                request.url.host == "raw.githubusercontent.com" -> cannedBasePy
                request.url.host == "www.youtube.com" -> cannedYoutubeHtml
                else -> return@addInterceptor chain.proceed(request)
            }
            Response.Builder()
                .request(request)
                .protocol(Protocol.HTTP_1_1)
                .code(200)
                .message("OK")
                .body(body.toResponseBody("text/plain".toMediaType()))
                .build()
        }
        .build()

    @Before
    fun setUp() {
        context.getSharedPreferences("auto_innertube_versions", Context.MODE_PRIVATE)
            .edit().clear().commit()
        InnertubeVersions.init(context)
    }

    @Test
    fun extractClientVersionParsesYtDlpDict() {
        assertEquals("9.87.65", InnertubeVersions.extractClientVersion(cannedBasePy, "android_vr"))
        assertEquals("88.7.6", InnertubeVersions.extractClientVersion(cannedBasePy, "ios"))
        assertEquals("99.1.2", InnertubeVersions.extractClientVersion(cannedBasePy, "android"))
        assertEquals("7.20990101.00.00", InnertubeVersions.extractClientVersion(cannedBasePy, "tv"))
    }

    @Test
    fun checkForUpdatesScrapesPersistsAndReportsChanges() = runBlocking {
        val before = InnertubeVersions.currentMap()
        val summary = InnertubeVersions.checkForUpdates(context, fakeClient(), force = true).getOrThrow()

        assertEquals("9.87.65", summary.current["vr"])
        assertEquals("88.7.6", summary.current["ios"])
        assertEquals("99.1.2", summary.current["android"])
        assertEquals("2.20990102.00.00", summary.current["web"])
        assertEquals("2.20990101.05.00", summary.current["mweb"])
        assertEquals("7.20990101.00.00", summary.current["tv"])
        assertEquals("9.87.65", summary.changed["vr"])
        assertEquals("2.20990102.00.00", summary.changed["web"])
        assertTrue(summary.lastScrapeMs > 0L)

        // In-memory values and prefs both updated; a fresh init keeps them.
        assertEquals("9.87.65", InnertubeVersions.vr)
        val prefs = context.getSharedPreferences("auto_innertube_versions", Context.MODE_PRIVATE)
        assertEquals("88.7.6", prefs.getString("ios", null))

        // Second forced check with same sources: nothing changes.
        val again = InnertubeVersions.checkForUpdates(context, fakeClient(), force = true).getOrThrow()
        assertTrue(again.changed.isEmpty())

        // Unforced check is throttled by the 12h window.
        val throttled = InnertubeVersions.checkForUpdates(context, fakeClient(), force = false).getOrThrow()
        assertTrue(throttled.skipped)
        assertEquals(before["vr"] != null, true)
    }
}

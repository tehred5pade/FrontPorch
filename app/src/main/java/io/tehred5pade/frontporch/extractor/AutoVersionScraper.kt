package io.tehred5pade.frontporch.extractor

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request

class AutoVersionScraper(
    context: Context,
    private val httpClient: OkHttpClient,
    private val resolver: ResilientStreamResolver
) {
    private val prefs = context.getSharedPreferences("auto_innertube_versions", Context.MODE_PRIVATE)

    // Official yt-dlp YouTube base extractor (updated within hours of any YouTube breakage)
    private val ytDlpBaseUrl =
        "https://raw.githubusercontent.com/yt-dlp/yt-dlp/master/yt_dlp/extractor/youtube/_base.py"

    init {
        applyCachedVersions()
    }

    suspend fun autoUpdateVersions(force: Boolean = false) = withContext(Dispatchers.IO) {
        val lastCheck = prefs.getLong("last_scrape_ms", 0L)
        if (!force && System.currentTimeMillis() - lastCheck < 12 * 60 * 60 * 1000L) return@withContext

        // 1. Scrape current ANDROID_VR, IOS, and ANDROID versions from yt-dlp's live repo
        val ytDlpBody = fetchUrlText(ytDlpBaseUrl)
        if (!ytDlpBody.isNullOrBlank()) {
            val vrVer = extractYtDlpClientVersion(ytDlpBody, "android_vr")
            val iosVer = extractYtDlpClientVersion(ytDlpBody, "ios")
            val androidVer = extractYtDlpClientVersion(ytDlpBody, "android")

            prefs.edit().apply {
                vrVer?.let { putString("vr", it) }
                iosVer?.let { putString("ios", it) }
                androidVer?.let { putString("android", it) }
                putLong("last_scrape_ms", System.currentTimeMillis())
                apply()
            }
        }

        // 2. Also scrape YouTube's live WEB client version directly from youtube.com
        val ytHtml = fetchUrlText("https://www.youtube.com/")
        if (!ytHtml.isNullOrBlank()) {
            val liveWebVer = Regex(""""INNERTUBE_CLIENT_VERSION"\s*:\s*"([^"]+)"""")
                .find(ytHtml)?.groupValues?.getOrNull(1)
            if (!liveWebVer.isNullOrBlank()) {
                prefs.edit().putString("web", liveWebVer).apply()
            }
        }

        applyCachedVersions()
    }

    /**
     * Parses yt-dlp's INNERTUBE_CLIENTS dictionary for a given client key
     * (e.g., 'android_vr', 'ios', 'android') to grab its 'clientVersion'.
     */
    private fun extractYtDlpClientVersion(source: String, clientKey: String): String? {
        val pattern = Regex(
            """['"]$clientKey['"]\s*:\s*\{[^}]*?['"]clientVersion['"]\s*:\s*['"]([^'"]+)['"]""",
            RegexOption.DOT_MATCHES_ALL
        )
        return pattern.find(source)?.groupValues?.getOrNull(1)
    }

    private fun fetchUrlText(url: String): String? = runCatching {
        val req = Request.Builder()
            .url(url)
            .header("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36")
            .build()
        httpClient.newCall(req).execute().use { res ->
            if (res.isSuccessful) res.body?.string() else null
        }
    }.getOrNull()

    private fun applyCachedVersions() {
        prefs.getString("vr", null)?.let { resolver.vrClientVersion = it }
        prefs.getString("ios", null)?.let { resolver.iosClientVersion = it }
        prefs.getString("android", null)?.let { resolver.androidClientVersion = it }
        prefs.getString("web", null)?.let { resolver.webClientVersion = it }
    }
}

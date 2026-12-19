package io.tehred5pade.frontporch.extractor

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Single source of truth for Innertube client versions used by every playback
 * path (Shorts direct, long-form Innertube tier, downloads, music fast path,
 * metadata/search/feed services).
 *
 * YouTube bot-gates stale clients with LOGIN_REQUIRED responses, so versions
 * are persisted in SharedPreferences and refreshed from yt-dlp's live repo
 * (updated within hours of YouTube breakage) plus youtube.com's live WEB
 * version. [init] loads persisted values at process start; [checkForUpdates]
 * re-scrapes (throttled, single-flight) and updates both prefs and the
 * in-memory values every resolver reads.
 */
object InnertubeVersions {

    private const val PREFS_NAME = "auto_innertube_versions"
    private const val THROTTLE_MS = 12L * 60L * 60L * 1000L

    // Defaults track yt-dlp's INNERTUBE_CLIENTS.
    @Volatile var vr: String = "1.65.10"
    @Volatile var ios: String = "21.26.4"
    @Volatile var android: String = "21.26.364"
    @Volatile var web: String = "2.20260708.00.00"
    @Volatile var mweb: String = "2.20260708.05.00"
    @Volatile var tv: String = "7.20260707.07.00"

    @Volatile var lastScrapeMs: Long = 0L
        private set

    private val checkInFlight = AtomicBoolean(false)

    data class Summary(
        /** Versions that changed during this check (key = prefs key). */
        val changed: Map<String, String>,
        /** Effective versions after the check. */
        val current: Map<String, String>,
        val skipped: Boolean,
        val lastScrapeMs: Long
    )

    fun init(context: Context) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.getString("vr", null)?.let { vr = it }
        prefs.getString("ios", null)?.let { ios = it }
        prefs.getString("android", null)?.let { android = it }
        prefs.getString("web", null)?.let { web = it }
        prefs.getString("mweb", null)?.let { mweb = it }
        prefs.getString("tv", null)?.let { tv = it }
        lastScrapeMs = prefs.getLong("last_scrape_ms", 0L)
    }

    fun currentMap(): Map<String, String> = linkedMapOf(
        "vr" to vr,
        "ios" to ios,
        "android" to android,
        "web" to web,
        "mweb" to mweb,
        "tv" to tv
    )

    /**
     * Scrapes current client versions from yt-dlp's live repo and youtube.com,
     * persists them, and updates the in-memory values. Throttled to one check
     * per 12h unless [force]. Safe to call concurrently; duplicate calls while
     * a check is running return a skipped summary immediately.
     */
    suspend fun checkForUpdates(
        context: Context,
        httpClient: OkHttpClient,
        force: Boolean = false
    ): Result<Summary> = withContext(Dispatchers.IO) {
        init(context)
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val last = prefs.getLong("last_scrape_ms", 0L)
        if (!force && last > 0L && System.currentTimeMillis() - last < THROTTLE_MS) {
            return@withContext Result.success(
                Summary(changed = emptyMap(), current = currentMap(), skipped = true, lastScrapeMs = last)
            )
        }
        if (!checkInFlight.compareAndSet(false, true)) {
            return@withContext Result.success(
                Summary(changed = emptyMap(), current = currentMap(), skipped = true, lastScrapeMs = lastScrapeMs)
            )
        }
        try {
            val bounded = httpClient.newBuilder()
                .connectTimeout(5, TimeUnit.SECONDS)
                .callTimeout(10, TimeUnit.SECONDS)
                .build()
            val previous = currentMap()

            val scraped = LinkedHashMap<String, String>()
            val ytDlpBody = fetchUrlText(bounded, YT_DLP_BASE_URL)
            if (!ytDlpBody.isNullOrBlank()) {
                extractClientVersion(ytDlpBody, "android_vr")?.let { scraped["vr"] = it }
                extractClientVersion(ytDlpBody, "ios")?.let { scraped["ios"] = it }
                extractClientVersion(ytDlpBody, "android")?.let { scraped["android"] = it }
                extractClientVersion(ytDlpBody, "mweb")?.let { scraped["mweb"] = it }
                extractClientVersion(ytDlpBody, "tv")?.let { scraped["tv"] = it }
            }
            val ytHtml = fetchUrlText(bounded, "https://www.youtube.com/")
            if (!ytHtml.isNullOrBlank()) {
                Regex(""""INNERTUBE_CLIENT_VERSION"\s*:\s*"([^"]+)"""")
                    .find(ytHtml)?.groupValues?.getOrNull(1)
                    ?.takeIf { it.isNotBlank() }
                    ?.let { scraped["web"] = it }
            }

            if (scraped.isEmpty()) {
                return@withContext Result.failure(
                    IOException("Could not reach version sources (yt-dlp / youtube.com)")
                )
            }

            val now = System.currentTimeMillis()
            prefs.edit().apply {
                scraped.forEach { (key, value) -> putString(key, value) }
                putLong("last_scrape_ms", now)
                apply()
            }
            applyScraped(scraped)
            lastScrapeMs = now

            val changed = scraped.filter { (key, value) -> previous[key] != value }
            Result.success(
                Summary(changed = changed, current = currentMap(), skipped = false, lastScrapeMs = now)
            )
        } finally {
            checkInFlight.set(false)
        }
    }

    private fun applyScraped(scraped: Map<String, String>) {
        scraped["vr"]?.let { vr = it }
        scraped["ios"]?.let { ios = it }
        scraped["android"]?.let { android = it }
        scraped["web"]?.let { web = it }
        scraped["mweb"]?.let { mweb = it }
        scraped["tv"]?.let { tv = it }
    }

    private const val YT_DLP_BASE_URL =
        "https://raw.githubusercontent.com/yt-dlp/yt-dlp/master/yt_dlp/extractor/youtube/_base.py"

    /** Parses yt-dlp's INNERTUBE_CLIENTS dict for one client's clientVersion. */
    internal fun extractClientVersion(source: String, clientKey: String): String? {
        val pattern = Regex(
            """['"]$clientKey['"]\s*:\s*\{[^}]*?['"]clientVersion['"]\s*:\s*['"]([^'"]+)['"]""",
            RegexOption.DOT_MATCHES_ALL
        )
        return pattern.find(source)?.groupValues?.getOrNull(1)
    }

    private fun fetchUrlText(client: OkHttpClient, url: String): String? = runCatching {
        val req = Request.Builder()
            .url(url)
            .header("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36")
            .build()
        client.newCall(req).execute().use { res ->
            if (res.isSuccessful) res.body?.string() else null
        }
    }.getOrNull()
}

package io.tehred5pade.frontporch.extractor

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient

/**
 * Bridges the shared [InnertubeVersions] checker to a [ResilientStreamResolver]
 * instance: after a scrape, copies the persisted versions into that resolver's
 * fields. The scraping/persistence itself lives in [InnertubeVersions] so the
 * Settings "check for updated fallbacks" action and every other playback path
 * share one implementation and one prefs file.
 */
class AutoVersionScraper(
    context: Context,
    private val httpClient: OkHttpClient,
    private val resolver: ResilientStreamResolver
) {
    private val appContext = context.applicationContext
    private val prefs = appContext.getSharedPreferences("auto_innertube_versions", Context.MODE_PRIVATE)

    init {
        applyCachedVersions()
    }

    suspend fun autoUpdateVersions(force: Boolean = false) = withContext(Dispatchers.IO) {
        InnertubeVersions.checkForUpdates(appContext, httpClient, force)
        applyCachedVersions()
    }

    private fun applyCachedVersions() {
        prefs.getString("vr", null)?.let { resolver.vrClientVersion = it }
        prefs.getString("ios", null)?.let { resolver.iosClientVersion = it }
        prefs.getString("android", null)?.let { resolver.androidClientVersion = it }
        prefs.getString("web", null)?.let { resolver.webClientVersion = it }
        prefs.getString("tv", null)?.let { resolver.tvClientVersion = it }
    }
}

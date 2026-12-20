package io.tehred5pade.frontporch.data.download

import android.content.Context
import android.net.Uri

class DownloadSettingsStore(context: Context) {
    private val prefs = context.getSharedPreferences("frontporch_download_prefs", Context.MODE_PRIVATE)

    fun getCustomFolderUri(): Uri? = null

    fun setCustomFolderUri(uri: Uri?) {}

    fun getSortNewestFirst(): Boolean {
        return prefs.getBoolean("sort_newest_first", false)
    }

    fun setSortNewestFirst(newestFirst: Boolean) {
        prefs.edit().putBoolean("sort_newest_first", newestFirst).apply()
    }

    fun getConcurrentDownloads(): Int {
        return prefs.getInt("concurrent_downloads", 4).coerceIn(1, 8)
    }

    fun setConcurrentDownloads(count: Int) {
        prefs.edit().putInt("concurrent_downloads", count.coerceIn(1, 8)).apply()
    }

    fun getEmbedMetadataEnabled(): Boolean {
        return prefs.getBoolean("embed_metadata", true)
    }

    fun setEmbedMetadataEnabled(enabled: Boolean) {
        prefs.edit().putBoolean("embed_metadata", enabled).apply()
    }

    fun getDownloadCaptionsEnabled(): Boolean {
        return prefs.getBoolean("download_captions", true)
    }

    fun setDownloadCaptionsEnabled(enabled: Boolean) {
        prefs.edit().putBoolean("download_captions", enabled).apply()
    }

    fun getDisplayFolderPath(): String {
        return "App Storage (Internal)"
    }
}

package io.tehred5pade.frontporch.subscriptions

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.widget.Toast
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.BufferedReader
import java.io.File
import java.io.InputStream
import java.io.InputStreamReader

data class ImportedChannel(
    val channelId: String,
    val channelName: String,
    val channelUrl: String
)

data class ChannelSyncMeta(
    val channelId: String,
    val channelName: String
)

class SubscriptionFeedGenerator(
    private val context: Context
) {
    private val mainHandler = Handler(Looper.getMainLooper())

    /**
     * Parses a Google Takeout `subscriptions.csv` stream.
     * Expected columns: Channel Id,Channel Url,Channel Title
     */
    fun parseGoogleTakeoutCsv(inputStream: InputStream): List<ImportedChannel> {
        val imported = mutableListOf<ImportedChannel>()
        BufferedReader(InputStreamReader(inputStream, Charsets.UTF_8)).useLines { lines ->
            lines.drop(1).forEach { rawLine ->
                if (rawLine.isBlank()) return@forEach
                val cols = parseCsvLine(rawLine)
                val channelId = cols.getOrNull(0)?.trim().orEmpty()
                val channelUrl = cols.getOrNull(1)?.trim().orEmpty()
                val channelName = cols.getOrNull(2)?.trim().orEmpty().ifBlank { channelId }

                if (channelId.startsWith("UC") && channelId.length >= 20) {
                    imported += ImportedChannel(
                        channelId = channelId,
                        channelName = channelName,
                        channelUrl = channelUrl.ifBlank { "https://www.youtube.com/channel/$channelId" }
                    )
                }
            }
        }
        return imported.distinctBy { it.channelId }
    }

    /**
     * Parses a NewPipe `subscriptions.json` export stream.
     * Expected structure: { "app_version": "...", "subscriptions": [ { "service_id": 0, "url": "...", "name": "..." } ] }
     */
    fun parseNewPipeJson(inputStream: InputStream): List<ImportedChannel> {
        val rawJson = inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
        val root = JSONObject(rawJson)
        val subsArray = root.optJSONArray("subscriptions") ?: return emptyList()
        val imported = mutableListOf<ImportedChannel>()

        for (i in 0 until subsArray.length()) {
            val item = subsArray.optJSONObject(i) ?: continue
            // service_id 0 is YouTube in NewPipe exports
            if (item.has("service_id") && item.optInt("service_id", 0) != 0) continue

            val url = item.optString("url").trim()
            val name = item.optString("name").trim()
            val channelId = extractChannelIdFromUrl(url)

            if (channelId.isNotBlank()) {
                imported += ImportedChannel(
                    channelId = channelId,
                    channelName = name.ifBlank { channelId },
                    channelUrl = url.ifBlank { "https://www.youtube.com/channel/$channelId" }
                )
            }
        }
        return imported.distinctBy { it.channelId }
    }

    /**
     * Auto-updates the on-device OPML file from the latest Room subscription list
     * and displays a bottom Toast message.
     */
    suspend fun updateOnDeviceOpmlFeed(
        channels: List<ChannelSyncMeta>,
        notifyUser: Boolean = true
    ): File = withContext(Dispatchers.IO) {
        if (notifyUser) {
            showBottomToast("Updating feed generator...")
        }

        val opmlContent = buildString {
            appendLine("""<?xml version="1.0" encoding="UTF-8"?>""")
            appendLine("""<opml version="1.1">""")
            appendLine("""  <head>""")
            appendLine("""    <title>Front Porch Subscriptions</title>""")
            appendLine("""  </head>""")
            appendLine("""  <body>""")
            appendLine("""    <outline text="YouTube Subscriptions" title="YouTube Subscriptions">""")
            for (channel in channels.sortedBy { it.channelName.lowercase() }) {
                val safeTitle = escapeXml(channel.channelName)
                val xmlUrl = "https://www.youtube.com/feeds/videos.xml?channel_id=${channel.channelId}"
                val htmlUrl = "https://www.youtube.com/channel/${channel.channelId}"
                appendLine(
                    """      <outline text="$safeTitle" title="$safeTitle" type="rss" xmlUrl="$xmlUrl" htmlUrl="$htmlUrl" />"""
                )
            }
            appendLine("""    </outline>""")
            appendLine("""  </body>""")
            appendLine("""</opml>""")
        }

        // Write atomically via temp file rename so readers never see a half-written OPML file
        val targetFile = File(context.filesDir, "frontporch_subscriptions.opml")
        val tempFile = File(context.filesDir, "frontporch_subscriptions.opml.tmp")
        tempFile.writeText(opmlContent, Charsets.UTF_8)
        if (targetFile.exists()) targetFile.delete()
        tempFile.renameTo(targetFile)

        targetFile
    }

    fun getOpmlFile(): File = File(context.filesDir, "frontporch_subscriptions.opml")

    private fun showBottomToast(message: String) {
        mainHandler.post {
            Toast.makeText(context.applicationContext, message, Toast.LENGTH_SHORT).show()
        }
    }

    private fun extractChannelIdFromUrl(url: String): String =
        Regex("""/channel/(UC[a-zA-Z0-9_-]{20,})""")
            .find(url)?.groupValues?.getOrNull(1).orEmpty()

    private fun parseCsvLine(line: String): List<String> {
        val result = mutableListOf<String>()
        val current = StringBuilder()
        var inQuotes = false
        for (ch in line) {
            when {
                ch == '"' -> inQuotes = !inQuotes
                ch == ',' && !inQuotes -> {
                    result += current.toString()
                    current.clear()
                }
                else -> current.append(ch)
            }
        }
        result += current.toString()
        return result
    }

    private fun escapeXml(input: String): String = input
        .replace("&", "&amp;")
        .replace("\"", "&quot;")
        .replace("'", "&apos;")
        .replace("<", "&lt;")
        .replace(">", "&gt;")
}

package io.tehred5pade.frontporch.data.importexport

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.net.Uri
import io.tehred5pade.frontporch.data.db.SubscriptionEntity
import io.tehred5pade.frontporch.data.playlist.Playlist
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.util.zip.ZipInputStream

/** Everything the user can get out of a NewPipe export or a Google Takeout archive. */
data class SubscriptionImportResult(
    val channels: List<SubscriptionEntity> = emptyList(),
    val playlists: List<Playlist> = emptyList()
)

/** Counts used by the Settings UI to report what was imported. */
data class ImportCounts(val channels: Int, val playlists: Int)

object NewPipeSubscriptionImporter {

    private val channelIdRegex = Regex("""(?:/channel/|/c/|^)(UC[a-zA-Z0-9_-]{22})""")

    // Google also includes these system playlists in Takeout; they are not user playlists.
    private val systemPlaylistFiles = setOf("likes.json", "watch_later.json", "favorites.json")

    suspend fun importFromUri(context: Context, uri: Uri): Result<SubscriptionImportResult> =
        withContext(Dispatchers.IO) {
            runCatching {
                val mimeType = context.contentResolver.getType(uri).orEmpty()
                val fileName = uri.lastPathSegment.orEmpty().lowercase()

                val result = if (mimeType.contains("zip") || fileName.endsWith(".zip")) {
                    parseFromZipBackup(context, uri)
                } else {
                    val rawText = context.contentResolver.openInputStream(uri)
                        ?.bufferedReader()
                        ?.use { it.readText() }
                        ?: error("Unable to read selected file")
                    parseSingleFile(rawText, fileName)
                }

                if (result.channels.isEmpty() && result.playlists.isEmpty()) {
                    error("No YouTube channels or playlists found in the selected file.")
                }
                result
            }
        }

    /** A single selected file: a subscriptions CSV/JSON or a Takeout playlist file. */
    private fun parseSingleFile(rawText: String, fileName: String): SubscriptionImportResult {
        val channels = parseFromRawText(rawText)
        val trimmed = rawText.trimStart('\uFEFF', ' ', '\n', '\r', '\t')
        val looksLikePlaylistFile = fileName.contains("playlist") ||
            trimmed.startsWith("[") ||
            (fileName.endsWith(".csv") && channels.isEmpty())

        if (!looksLikePlaylistFile) return SubscriptionImportResult(channels = channels)

        val name = fileName.substringBeforeLast('.', fileName).replace('_', ' ')
        return SubscriptionImportResult(
            channels = channels,
            playlists = parsePlaylistsFromText(trimmed, name)
        )
    }

    private fun parsePlaylistsFromText(rawText: String, fileName: String): List<Playlist> {
        val name = playlistNameFromPath(fileName)
        return when {
            rawText.startsWith("{") -> TakeoutPlaylistImporter.parsePlaylistsJson(rawText)
            rawText.startsWith("[") -> TakeoutPlaylistImporter.parseLegacyPlaylistJson(rawText, name)
            else -> TakeoutPlaylistImporter.parsePlaylistCsv(rawText, name)
        }
    }

    fun parseFromRawText(rawText: String): List<SubscriptionEntity> {
        val imported = SubscriptionImporter.parseSubscriptionsFile(rawText)
        if (imported.isNotEmpty()) {
            return imported.map {
                SubscriptionEntity(
                    channelId = it.channelId,
                    name = it.title,
                    url = "https://www.youtube.com/channel/${it.channelId}"
                )
            }
        }
        return parseFromJson(rawText)
    }

    fun parseFromJson(jsonText: String): List<SubscriptionEntity> {
        val result = mutableListOf<SubscriptionEntity>()
        runCatching {
            val root = JSONObject(jsonText)
            val subsArray = root.optJSONArray("subscriptions") ?: return@runCatching
            for (i in 0 until subsArray.length()) {
                val item = subsArray.optJSONObject(i) ?: continue
                if (item.optInt("service_id", 0) != 0) continue

                val url = item.optString("url")
                val name = item.optString("name").ifBlank { "Subscribed Channel" }
                val channelId = channelIdRegex.find(url)?.groupValues?.getOrNull(1) ?: continue

                result.add(
                    SubscriptionEntity(
                        channelId = channelId,
                        name = name,
                        url = "https://www.youtube.com/channel/$channelId"
                    )
                )
            }
        }

        if (result.isEmpty()) {
            val subObjectRegex = Regex("""\{[^{}]*"service_id"\s*:\s*0[^{}]*\}""")
            val urlRegex = Regex(""""url"\s*:\s*"([^"]+)"""" )
            val nameRegex = Regex(""""name"\s*:\s*"([^"]+)"""" )

            subObjectRegex.findAll(jsonText).forEach { match ->
                val block = match.value
                val url = urlRegex.find(block)?.groupValues?.getOrNull(1).orEmpty()
                val name = nameRegex.find(block)?.groupValues?.getOrNull(1).orEmpty().ifBlank { "Subscribed Channel" }
                val channelId = channelIdRegex.find(url)?.groupValues?.getOrNull(1) ?: return@forEach

                result.add(
                    SubscriptionEntity(
                        channelId = channelId,
                        name = name,
                        url = "https://www.youtube.com/channel/$channelId"
                    )
                )
            }
        }

        return result.distinctBy { it.channelId }
    }

    private fun parseFromZipBackup(context: Context, uri: Uri): SubscriptionImportResult {
        val tempDbFile = File(context.cacheDir, "temp_newpipe_import.db")
        val channels = mutableListOf<SubscriptionEntity>()
        val playlists = mutableListOf<Playlist>()
        var foundDb = false
        try {
            context.contentResolver.openInputStream(uri)?.use { input ->
                ZipInputStream(input).use { zip ->
                    var entry = zip.nextEntry
                    while (entry != null) {
                        val path = entry.name
                        val lower = path.lowercase()
                        when {
                            lower.endsWith("newpipe.db") -> {
                                tempDbFile.outputStream().use { out -> zip.copyTo(out) }
                                foundDb = true
                            }

                            lower.endsWith(".json") -> {
                                val json = zip.readBytes().toString(Charsets.UTF_8)
                                val file = path.substringAfterLast('/')
                                when {
                                    file.equals("playlists.json", ignoreCase = true) ->
                                        playlists.addAll(TakeoutPlaylistImporter.parsePlaylistsJson(json))

                                    lower.contains("/playlists/") && file.lowercase() !in systemPlaylistFiles ->
                                        playlists.addAll(
                                            TakeoutPlaylistImporter.parseLegacyPlaylistJson(
                                                json,
                                                playlistNameFromPath(path)
                                            )
                                        )

                                    else -> channels.addAll(parseFromJson(json))
                                }
                            }

                            lower.endsWith(".csv") -> {
                                val csv = zip.readBytes().toString(Charsets.UTF_8)
                                when {
                                    lower.contains("subscriptions") -> channels.addAll(parseFromRawText(csv))
                                    lower.contains("playlist") -> playlists.addAll(
                                        TakeoutPlaylistImporter.parsePlaylistCsv(csv, playlistNameFromPath(path))
                                    )
                                }
                            }
                        }
                        entry = zip.nextEntry
                    }
                }
            }

            if (foundDb) {
                SQLiteDatabase.openDatabase(tempDbFile.path, null, SQLiteDatabase.OPEN_READONLY).use { db ->
                    db.rawQuery(
                        "SELECT url, name FROM subscriptions WHERE service_id = 0",
                        null
                    ).use { cursor ->
                        while (cursor.moveToNext()) {
                            val url = cursor.getString(0).orEmpty()
                            val name = cursor.getString(1).orEmpty().ifBlank { "Subscribed Channel" }
                            val channelId = channelIdRegex.find(url)?.groupValues?.getOrNull(1) ?: continue
                            channels.add(SubscriptionEntity(channelId = channelId, name = name, url = url))
                        }
                    }
                }
            }

            return SubscriptionImportResult(
                channels = channels.distinctBy { it.channelId },
                playlists = playlists.distinctBy { it.id.ifBlank { it.name } }
            )
        } finally {
            tempDbFile.delete()
        }
    }

    private fun playlistNameFromPath(path: String): String =
        path.substringAfterLast('/').substringBeforeLast('.').replace('_', ' ').trim()
}

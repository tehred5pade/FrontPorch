package io.tehred5pade.frontporch.data.importexport

import io.tehred5pade.frontporch.data.playlist.Playlist
import io.tehred5pade.frontporch.data.playlist.PlaylistEntry
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/**
 * Parses the playlist data contained in a Google Takeout "YouTube and YouTube Music" export.
 * Both the modern playlists.json format and the older one-file-per-playlist JSON/CSV exports
 * are supported.
 */
object TakeoutPlaylistImporter {

    private val videoIdRegex = Regex("^[a-zA-Z0-9_-]{11}$")
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    /** Modern Takeout export: { "playlists": [ { "playlistId", "title", "videoIds" } ] }. */
    fun parsePlaylistsJson(rawText: String): List<Playlist> {
        val element = runCatching { json.parseToJsonElement(trim(rawText)) }.getOrNull() ?: return emptyList()
        val array = when (element) {
            is JsonObject -> element.arrayField("playlists") ?: element.arrayField("items")
            is JsonArray -> element
            else -> null
        } ?: return emptyList()

        return buildList {
            for (item in array) {
                (item as? JsonObject)?.let { playlistFromObject(it) }?.let(::add)
            }
        }.distinctBy { it.id.ifBlank { it.name } }
    }

    /** Legacy Takeout export: a JSON array of video objects; the file name is the playlist name. */
    fun parseLegacyPlaylistJson(rawText: String, playlistName: String): List<Playlist> {
        val element = runCatching { json.parseToJsonElement(trim(rawText)) }.getOrNull() ?: return emptyList()
        val entries = mutableListOf<PlaylistEntry>()
        when (element) {
            is JsonArray -> addVideoDetails(element, entries)
            is JsonObject -> playlistFromObject(element)?.let { entries.addAll(it.entries) }
            else -> Unit
        }
        if (entries.isEmpty()) return emptyList()

        val name = playlistName.ifBlank { "Imported playlist" }
        return listOf(Playlist(id = name, name = name, entries = entries.distinctBy { it.videoId }))
    }

    /** Legacy Takeout export: one CSV per playlist with the video ID in the first column. */
    fun parsePlaylistCsv(rawText: String, playlistName: String): List<Playlist> {
        val entries = rawText.lineSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .mapNotNull { line -> extractVideoId(line.substringBefore(','))?.let { PlaylistEntry(it, "", "") } }
            .toList()
            .distinctBy { it.videoId }

        if (entries.isEmpty()) return emptyList()
        val name = playlistName.ifBlank { "Imported playlist" }
        return listOf(Playlist(id = name, name = name, entries = entries))
    }

    private fun playlistFromObject(obj: JsonObject): Playlist? {
        val id = obj.stringField("playlistId")
            .ifBlank { obj.stringField("id") }
            .ifBlank { obj.stringField("playlist_id") }

        val name = obj.stringField("title")
            .ifBlank { obj.stringField("name") }
            .ifBlank { obj.objectField("snippet")?.stringField("title").orEmpty() }
            .ifBlank { id }
        if (name.isBlank()) return null

        val entries = mutableListOf<PlaylistEntry>()

        obj.arrayField("videoIds")?.forEach { value ->
            extractVideoId(value.asStringOrNull().orEmpty())?.let {
                entries.add(PlaylistEntry(videoId = it, title = "", channelName = ""))
            }
        }

        // Some exports carry richer metadata alongside (or instead of) the bare IDs.
        listOf("videos", "videoDetails", "items").forEach { key ->
            obj.arrayField(key)?.let { addVideoDetails(it, entries) }
        }

        return Playlist(
            id = id.ifBlank { name },
            name = name,
            entries = entries.distinctBy { it.videoId }
        )
    }

    private fun addVideoDetails(array: JsonArray, entries: MutableList<PlaylistEntry>) {
        for (value in array) {
            val detail = when (value) {
                is JsonObject -> value
                is JsonPrimitive -> JsonObject(mapOf("videoId" to value))
                else -> continue
            }
            val snippet = detail.objectField("snippet")
            val videoId = extractVideoId(
                detail.stringField("videoId")
                    .ifBlank { snippet?.objectField("resourceId")?.stringField("videoId").orEmpty() }
                    .ifBlank { detail.stringField("contentId") }
            ) ?: continue

            val title = detail.stringField("title")
                .ifBlank { snippet?.stringField("title").orEmpty() }
                .ifBlank { detail.objectField("title")?.stringField("content").orEmpty() }
            val channelName = detail.stringField("channelName")
                .ifBlank { detail.stringField("channelTitle") }
                .ifBlank { snippet?.stringField("channelTitle").orEmpty() }
                .ifBlank { detail.objectField("channel")?.stringField("title").orEmpty() }
            val thumbnailUrl = detail.stringField("thumbnailUrl")
                .ifBlank { detail.objectField("thumbnail")?.stringField("url").orEmpty() }
                .ifBlank { null }

            val index = entries.indexOfFirst { it.videoId == videoId }
            if (index >= 0) {
                val existing = entries[index]
                entries[index] = existing.copy(
                    title = existing.title.ifBlank { title },
                    channelName = existing.channelName.ifBlank { channelName },
                    thumbnailUrl = existing.thumbnailUrl ?: thumbnailUrl
                )
            } else {
                entries.add(
                    PlaylistEntry(
                        videoId = videoId,
                        title = title,
                        channelName = channelName,
                        thumbnailUrl = thumbnailUrl
                    )
                )
            }
        }
    }

    private fun extractVideoId(raw: String): String? {
        val value = raw.trim().trim('"').ifBlank { return null }
        if (videoIdRegex.matches(value)) return value

        // Tolerate full watch/share URLs in the export.
        val watchMarker = "v="
        val watchIndex = value.indexOf(watchMarker)
        if (watchIndex >= 0) {
            val id = value.substring(watchIndex + watchMarker.length).substringBefore('&').substringBefore('#')
            if (videoIdRegex.matches(id)) return id
        }
        val shortIndex = value.indexOf("youtu.be/")
        if (shortIndex >= 0) {
            val id = value.substring(shortIndex + "youtu.be/".length).substringBefore('?').substringBefore('/')
            if (videoIdRegex.matches(id)) return id
        }
        return null
    }

    private fun JsonElement?.asStringOrNull(): String? = (this as? JsonPrimitive)?.contentOrNull

    private fun JsonObject.stringField(name: String): String = this[name].asStringOrNull().orEmpty()


    private fun JsonObject.objectField(name: String): JsonObject? = this[name] as? JsonObject

    private fun JsonObject.arrayField(name: String): JsonArray? = this[name] as? JsonArray

    private fun trim(raw: String): String {
        val trimmed = raw.trimStart('\uFEFF', ' ', '\n', '\r', '\t')
        return if (trimmed.isBlank()) "" else trimmed
    }
}

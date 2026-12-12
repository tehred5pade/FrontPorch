package io.tehred5pade.frontporch.data.prefs

import io.tehred5pade.frontporch.data.ai.RadioTrack
import org.json.JSONArray
import org.json.JSONObject

const val CONTINUE_LISTENING_SIZE = 10

/** Serializes the ordered Continue Listening queue for DataStore and Android Auto. */
fun encodeTracks(tracks: List<RadioTrack>): String {
    val array = JSONArray()
    tracks.take(CONTINUE_LISTENING_SIZE).forEach { track ->
        array.put(JSONObject().apply {
            put("title", track.title)
            put("artist", track.artist)
            put("reason", track.reason)
            put("searchQuery", track.searchQuery)
            put("thumbnailUrl", track.thumbnailUrl.orEmpty())
            put("videoId", track.videoId.orEmpty())
        })
    }
    return array.toString()
}

fun decodeTracks(json: String): List<RadioTrack> {
    if (json.isBlank()) return emptyList()
    return runCatching {
        val array = JSONArray(json)
        (0 until array.length()).mapNotNull { index ->
            val obj = array.optJSONObject(index) ?: return@mapNotNull null
            val title = obj.optString("title")
            if (title.isBlank()) return@mapNotNull null
            RadioTrack(
                title = title,
                artist = obj.optString("artist"),
                reason = obj.optString("reason"),
                searchQuery = obj.optString("searchQuery"),
                thumbnailUrl = obj.optString("thumbnailUrl").takeIf { it.isNotBlank() },
                videoId = obj.optString("videoId").takeIf { it.isNotBlank() }
            )
        }
    }.getOrDefault(emptyList())
}

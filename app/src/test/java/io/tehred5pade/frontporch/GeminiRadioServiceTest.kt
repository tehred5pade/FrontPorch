package io.tehred5pade.frontporch

import io.tehred5pade.frontporch.data.ai.GeminiRadioService
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Test

class GeminiRadioServiceTest {

    private fun generateContentResponse(songs: JSONArray): String {
        val text = songs.toString()
        return JSONObject()
            .put(
                "candidates",
                JSONArray().put(
                    JSONObject().put(
                        "content",
                        JSONObject().put(
                            "parts",
                            JSONArray().put(JSONObject().put("text", text))
                        )
                    )
                )
            )
            .toString()
    }

    private fun song(title: String, artist: String): JSONObject = JSONObject()
        .put("title", title)
        .put("artist", artist)
        .put("reason", "test")
        .put("searchQuery", "$title $artist official audio")

    @Test
    fun parseTracksKeepsOnlyFirstVersionOfEachSong() {
        val songs = JSONArray()
            .put(song("Hallelujah", "Leonard Cohen"))
            .put(song("Hallelujah", "Pentatonix"))
            .put(song("Hallelujah (Live)", "Jeff Buckley"))
            .put(song("Halo", "Beyoncé"))
            .put(song("Halo (Acoustic)", "Some Cover Band"))

        val tracks = GeminiRadioService.parseTracks(generateContentResponse(songs))

        // Same song by different singers (and live/acoustic versions) collapse
        // to the first occurrence; genuinely different songs are kept.
        assertEquals(
            listOf("Hallelujah" to "Leonard Cohen", "Halo" to "Beyoncé"),
            tracks.map { it.title to it.artist }
        )
    }

    @Test
    fun parseTracksCollapsesLiveAndRemasterVariantsOfSameSong() {
        val songs = JSONArray()
            .put(song("Hallelujah", "Leonard Cohen"))
            .put(song("Hallelujah - Live at Royal Albert Hall", "Jeff Buckley"))
            .put(song("Hallelujah - Remastered 2009", "Leonard Cohen"))
            .put(song("Halo", "Beyoncé"))
            .put(song("Halo Live in Concert", "Beyoncé"))

        val tracks = GeminiRadioService.parseTracks(generateContentResponse(songs))

        assertEquals(
            listOf("Hallelujah" to "Leonard Cohen", "Halo" to "Beyoncé"),
            tracks.map { it.title to it.artist }
        )
    }

    @Test
    fun parseTracksKeepsDistinctSongsInOrder() {
        val songs = JSONArray()
            .put(song("Blinding Lights", "The Weeknd"))
            .put(song("Levitating", "Dua Lipa"))
            .put(song("As It Was", "Harry Styles"))

        val tracks = GeminiRadioService.parseTracks(generateContentResponse(songs))

        assertEquals(
            listOf("Blinding Lights", "Levitating", "As It Was"),
            tracks.map { it.title }
        )
    }
}

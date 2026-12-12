package io.example.frontporch

import io.tehred5pade.frontporch.data.importexport.TakeoutPlaylistImporter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TakeoutPlaylistImporterTest {

    @Test
    fun parsePlaylistsJson_modernFormat_withVideoDetails() {
        val json = """
            {
              "playlists": [
                {
                  "playlistId": "PL1234567890abcdef",
                  "title": "Favorites",
                  "videoIds": ["dQw4w9WgXcQ", "xvFZjo5PgG0"],
                  "videoDetails": [
                    {"videoId": "dQw4w9WgXcQ", "title": "Never Gonna Give You Up", "channelName": "Rick Astley"}
                  ]
                },
                {
                  "playlistId": "PLabcdef1234567890",
                  "title": "Watch later list",
                  "videoIds": ["aabbccddeef"]
                }
              ]
            }
        """.trimIndent()

        val result = TakeoutPlaylistImporter.parsePlaylistsJson(json)

        assertEquals(2, result.size)
        assertEquals("PL1234567890abcdef", result[0].id)
        assertEquals("Favorites", result[0].name)
        assertEquals(2, result[0].entries.size)
        assertEquals("dQw4w9WgXcQ", result[0].entries[0].videoId)
        assertEquals("Never Gonna Give You Up", result[0].entries[0].title)
        assertEquals("Rick Astley", result[0].entries[0].channelName)
        assertEquals("", result[0].entries[1].title)
        assertEquals("Watch later list", result[1].name)
        assertEquals(1, result[1].entries.size)
    }

    @Test
    fun parseLegacyPlaylistJson_usesFileNameAsPlaylistName() {
        val json = """
            [
              {"snippet": {"title": "First", "resourceId": {"videoId": "dQw4w9WgXcQ"}, "channelTitle": "Channel A"}},
              {"snippet": {"title": "Second", "resourceId": {"videoId": "xvFZjo5PgG0"}}}
            ]
        """.trimIndent()

        val result = TakeoutPlaylistImporter.parseLegacyPlaylistJson(json, "My playlist")

        assertEquals(1, result.size)
        assertEquals("My playlist", result[0].name)
        assertEquals(2, result[0].entries.size)
        assertEquals("First", result[0].entries[0].title)
        assertEquals("Channel A", result[0].entries[0].channelName)
    }

    @Test
    fun parsePlaylistCsv_readsFirstColumnAsVideoId() {
        val csv = """
            videoId,timeAdded
            dQw4w9WgXcQ,2024-01-01T00:00:00Z
            https://www.youtube.com/watch?v=xvFZjo5PgG0,2024-01-02T00:00:00Z
        """.trimIndent()

        val result = TakeoutPlaylistImporter.parsePlaylistCsv(csv, "Road trip")

        assertEquals(1, result.size)
        assertEquals("Road trip", result[0].name)
        assertEquals(2, result[0].entries.size)
        assertEquals("dQw4w9WgXcQ", result[0].entries[0].videoId)
        assertEquals("xvFZjo5PgG0", result[0].entries[1].videoId)
    }

    @Test
    fun parsePlaylistsJson_ignoresInvalidVideoIds() {
        val json = """
            {"playlists": [{"playlistId": "PL1", "title": "Test", "videoIds": ["not-a-video-id", "dQw4w9WgXcQ"]}]}
        """.trimIndent()

        val result = TakeoutPlaylistImporter.parsePlaylistsJson(json)

        assertEquals(1, result.size)
        assertEquals(1, result[0].entries.size)
        assertTrue(result[0].entries[0].videoId == "dQw4w9WgXcQ")
    }
}

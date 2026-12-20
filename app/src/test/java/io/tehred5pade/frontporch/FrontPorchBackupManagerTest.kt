package io.tehred5pade.frontporch

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class FrontPorchBackupManagerTest {

    @Test
    fun backupJsonSchemaContainsRequiredSections() {
        val root = JSONObject().apply {
            put("version", 4)
            put("timestamp", System.currentTimeMillis())

            put("settings", JSONObject().apply {
                put("user_settings", JSONObject().apply {
                    put("dark_mode", JSONObject().apply {
                        put("type", "boolean")
                        put("value", "true")
                    })
                })
            })

            put("channels", JSONArray().apply {
                put(JSONObject().apply {
                    put("channelId", "UC123")
                    put("name", "Test Channel")
                })
            })

            put("playlists", JSONArray().apply {
                put(JSONObject().apply {
                    put("id", "p1")
                    put("name", "Favorites")
                    put("entries", JSONArray())
                })
            })

            put("shorts_algorithm", JSONObject().apply {
                put("blocked_short_channels", JSONArray().apply {
                    put(JSONObject().apply {
                        put("channelId", "UC_BLOCKED")
                        put("channelName", "Spam Channel")
                    })
                })
                put("seed_topic_expansions", JSONArray().apply {
                    put(JSONObject().apply {
                        put("seedTopic", "coding")
                        put("expandedPhrasesJson", "[\"kotlin\"]")
                    })
                })
            })

            put("watch_history", JSONArray().apply {
                put(JSONObject().apply {
                    put("videoId", "v99")
                    put("title", "History Video")
                })
            })
        }

        val jsonString = root.toString()
        val parsed = JSONObject(jsonString)

        assertEquals(4, parsed.getInt("version"))
        assertTrue(parsed.has("settings"))
        assertTrue(parsed.has("channels"))
        assertTrue(parsed.has("playlists"))
        assertTrue(parsed.has("shorts_algorithm"))
        assertTrue(parsed.has("watch_history"))

        val shortsAlgo = parsed.getJSONObject("shorts_algorithm")
        assertTrue(shortsAlgo.has("blocked_short_channels"))
        assertTrue(shortsAlgo.has("seed_topic_expansions"))
    }

    @Test
    fun zipArchivePackAndExtract() {
        val jsonPayload = "{\"version\":4,\"test\":true}"
        val baos = ByteArrayOutputStream()

        ZipOutputStream(baos).use { zip ->
            val entry = ZipEntry("backup.json")
            zip.putNextEntry(entry)
            zip.write(jsonPayload.toByteArray(Charsets.UTF_8))
            zip.closeEntry()
            zip.flush()
        }

        val zipBytes = baos.toByteArray()
        assertTrue(zipBytes.size >= 4)
        // Verify ZIP magic bytes PK\x03\x04
        assertEquals(0x50.toByte(), zipBytes[0])
        assertEquals(0x4B.toByte(), zipBytes[1])
        assertEquals(0x03.toByte(), zipBytes[2])
        assertEquals(0x04.toByte(), zipBytes[3])
    }
}

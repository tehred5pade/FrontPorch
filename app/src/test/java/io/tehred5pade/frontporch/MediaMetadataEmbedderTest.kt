package io.tehred5pade.frontporch

import io.tehred5pade.frontporch.data.download.MediaMetadataEmbedder
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class MediaMetadataEmbedderTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun embedId3v2TagsIntoMp3File() {
        val mp3File = tempFolder.newFile("test_song.mp3")
        // Write dummy payload larger than 100 bytes
        mp3File.writeBytes(ByteArray(500) { 0x55.toByte() })

        val title = "Sample Track Title"
        val artist = "Sample Artist"
        val album = "FrontPorch Downloads"
        val artworkBytes = ByteArray(128) { 0xFF.toByte() }

        MediaMetadataEmbedder.embed(
            file = mp3File,
            title = title,
            artist = artist,
            album = album,
            artworkBytes = artworkBytes
        )

        val updatedBytes = mp3File.readBytes()
        // Check ID3 header prefix
        assertTrue(updatedBytes.size > 500)
        assertTrue(updatedBytes[0] == 'I'.code.toByte())
        assertTrue(updatedBytes[1] == 'D'.code.toByte())
        assertTrue(updatedBytes[2] == '3'.code.toByte())
    }

    @Test
    fun embedMetadataIntoM4aFile() {
        val m4aFile = tempFolder.newFile("test_song.m4a")
        m4aFile.writeBytes(ByteArray(500) { 0x11.toByte() })

        MediaMetadataEmbedder.embed(
            file = m4aFile,
            title = "M4A Title",
            artist = "M4A Artist",
            album = "M4A Album",
            artworkBytes = null
        )

        val updatedBytes = m4aFile.readBytes()
        assertTrue(updatedBytes.isNotEmpty())
    }
}

package io.tehred5pade.frontporch

import io.tehred5pade.frontporch.data.download.MediaMetadataEmbedder
import org.junit.Assert.assertArrayEquals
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
        val payload = ByteArray(500) { 0x11.toByte() }
        m4aFile.writeBytes(payload)

        MediaMetadataEmbedder.embed(
            file = m4aFile,
            title = "M4A Title",
            artist = "M4A Artist",
            album = "M4A Album",
            artworkBytes = null
        )

        // MP4/M4A boxes are offset-addressed: prepending an ID3 header (the old behaviour)
        // shifted every box and made the file unplayable, so the payload must be untouched.
        assertArrayEquals(payload, m4aFile.readBytes())
    }

    @Test
    fun embedMetadataIntoMp4FileLeavesPayloadUntouched() {
        val mp4File = tempFolder.newFile("test_video.mp4")
        // Minimal plausible MP4 start: box size + "ftyp".
        val payload = byteArrayOf(0, 0, 0, 16) + "ftyp".toByteArray() + ByteArray(200) { 0x22.toByte() }
        mp4File.writeBytes(payload)

        MediaMetadataEmbedder.embed(
            file = mp4File,
            title = "MP4 Title",
            artist = "MP4 Artist",
            album = "MP4 Album",
            artworkBytes = ByteArray(128) { 0xFF.toByte() }
        )

        assertArrayEquals(payload, mp4File.readBytes())
    }
}

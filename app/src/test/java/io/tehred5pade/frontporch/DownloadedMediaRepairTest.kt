package io.tehred5pade.frontporch

import io.tehred5pade.frontporch.util.stripLeadingId3Tag
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class DownloadedMediaRepairTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    /** 10-byte ID3v2.3 header + 5 frame bytes ("HELLO"), i.e. a 15-byte tag. */
    private fun id3Prefix(): ByteArray =
        byteArrayOf('I'.code.toByte(), 'D'.code.toByte(), '3'.code.toByte(), 3, 0, 0, 0, 0, 0, 5) +
            "HELLO".toByteArray(Charsets.ISO_8859_1)

    /** Minimal plausible MP4 payload: one ftyp box followed by filler samples. */
    private fun mp4Payload(): ByteArray =
        byteArrayOf(0, 0, 0, 16) + "ftyp".toByteArray(Charsets.US_ASCII) +
            "mp42".toByteArray(Charsets.US_ASCII) + ByteArray(256) { 0x33.toByte() }

    @Test
    fun stripLeadingId3TagRepairsCorruptedMp4() {
        val file = tempFolder.newFile("corrupt.mp4")
        val payload = mp4Payload()
        file.writeBytes(id3Prefix() + payload)

        assertTrue(stripLeadingId3Tag(file))
        assertArrayEquals(payload, file.readBytes())
    }

    @Test
    fun stripLeadingId3TagLeavesHealthyMp4Alone() {
        val file = tempFolder.newFile("healthy.mp4")
        val payload = mp4Payload()
        file.writeBytes(payload)

        assertFalse(stripLeadingId3Tag(file))
        assertArrayEquals(payload, file.readBytes())
    }

    @Test
    fun stripLeadingId3TagLeavesMp3Alone() {
        val file = tempFolder.newFile("song.mp3")
        val payload = id3Prefix() + ByteArray(256) { 0x55.toByte() }
        file.writeBytes(payload)

        // ID3 is legitimate in MP3 containers; the repair must never touch them.
        assertFalse(stripLeadingId3Tag(file))
        assertArrayEquals(payload, file.readBytes())
    }

    @Test
    fun stripLeadingId3TagLeavesFileWithImplausiblePayloadAlone() {
        val file = tempFolder.newFile("unknown.mp4")
        // ID3 prefix followed by bytes that are neither an MP4 box nor WebM EBML.
        val payload = id3Prefix() + ByteArray(256) { 0x00.toByte() }
        file.writeBytes(payload)

        assertFalse(stripLeadingId3Tag(file))
        assertArrayEquals(payload, file.readBytes())
    }
}

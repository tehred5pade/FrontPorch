package io.tehred5pade.frontporch.data.download

import android.util.Log
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.RandomAccessFile

/**
 * Embedded Metadata Writer for downloaded audio files.
 * Supports ID3v2.3 tags for MP3 files only.
 *
 * MP4/M4A/WebM downloads must never get an ID3 header prepended: MP4 boxes are addressed by
 * absolute offset from the start of the file, so shifting the payload by the tag length makes
 * the first box unfindable and the file unplayable (black screen / parser error in ExoPlayer
 * and MediaExtractor). Metadata for those containers would have to be written into the
 * moov/udta/meta/ilst atoms instead. Until that exists, embedding into them is a no-op and the
 * app's own downloads database carries the title/artist/artwork.
 */
object MediaMetadataEmbedder {

    private const val TAG = "MediaMetadataEmbedder"

    fun embed(
        file: File,
        title: String,
        artist: String,
        album: String = "FrontPorch Downloads",
        artworkBytes: ByteArray? = null
    ) {
        if (!file.exists() || file.length() < 100L) return

        runCatching {
            val name = file.name.lowercase()
            when {
                name.endsWith(".mp3") -> embedId3v2(file, title, artist, album, artworkBytes)
                // Everything else the downloader produces (.m4a, .mp4, and the "_out.mp4"
                // temp file that can actually hold WebM) is an offset-addressed container.
                // Prepending ID3 corrupts it (see class doc), so leave the payload untouched.
                else -> embedMp4Metadata(file, title, artist, album, artworkBytes)
            }
        }.onFailure {
            Log.w(TAG, "Failed to embed metadata in ${file.name}", it)
        }
    }

    /** Embeds ID3v2.3 metadata header at the beginning of the file. */
    private fun embedId3v2(
        file: File,
        title: String,
        artist: String,
        album: String,
        artworkBytes: ByteArray?
    ) {
        val framesStream = ByteArrayOutputStream()

        // TIT2 - Title
        writeId3Frame(framesStream, "TIT2", encodeString(title))
        // TPE1 - Artist
        writeId3Frame(framesStream, "TPE1", encodeString(artist))
        // TALB - Album
        writeId3Frame(framesStream, "TALB", encodeString(album))

        // APIC - Attached Picture (Artwork)
        if (artworkBytes != null && artworkBytes.isNotEmpty()) {
            val apicStream = ByteArrayOutputStream()
            apicStream.write(0) // Text encoding ISO-8859-1
            val isPng = artworkBytes.size > 8 && artworkBytes[0] == 0x89.toByte() && artworkBytes[1] == 'P'.code.toByte()
            val mime = if (isPng) "image/png" else "image/jpeg"
            apicStream.write(mime.toByteArray(Charsets.ISO_8859_1))
            apicStream.write(0) // Null terminator for MIME
            apicStream.write(3) // Picture type: Front Cover
            apicStream.write(0) // Description null terminator
            apicStream.write(artworkBytes)

            writeId3Frame(framesStream, "APIC", apicStream.toByteArray())
        }

        val frameBytes = framesStream.toByteArray()
        val tagSize = frameBytes.size

        val header = ByteArrayOutputStream()
        header.write("ID3".toByteArray(Charsets.ISO_8859_1))
        header.write(3) // Version ID3v2.3
        header.write(0) // Revision
        header.write(0) // Flags
        header.write(encodeSyncsafeInt(tagSize))
        header.write(frameBytes)

        val newHeaderBytes = header.toByteArray()

        // Prepend new ID3 tag header to file
        val existingData = file.readBytes()
        val startOffset = if (existingData.size >= 10 &&
            existingData[0] == 'I'.code.toByte() &&
            existingData[1] == 'D'.code.toByte() &&
            existingData[2] == '3'.code.toByte()
        ) {
            val oldSize = decodeSyncsafeInt(existingData, 6) + 10
            oldSize.coerceAtMost(existingData.size)
        } else {
            0
        }

        file.outputStream().use { out ->
            out.write(newHeaderBytes)
            out.write(existingData, startOffset, existingData.size - startOffset)
        }
    }

    private fun writeId3Frame(out: ByteArrayOutputStream, frameId: String, data: ByteArray) {
        if (data.isEmpty()) return
        out.write(frameId.toByteArray(Charsets.ISO_8859_1))
        // 4 bytes size
        val size = data.size
        out.write((size shr 24 and 0xFF))
        out.write((size shr 16 and 0xFF))
        out.write((size shr 8 and 0xFF))
        out.write((size and 0xFF))
        // 2 bytes flags
        out.write(0)
        out.write(0)
        // Payload
        out.write(data)
    }

    private fun encodeString(str: String): ByteArray {
        val stream = ByteArrayOutputStream()
        stream.write(1) // UTF-16 with BOM
        stream.write(0xFE) // BOM
        stream.write(0xFF)
        stream.write(str.toByteArray(Charsets.UTF_16BE))
        return stream.toByteArray()
    }

    private fun encodeSyncsafeInt(value: Int): ByteArray {
        return byteArrayOf(
            ((value shr 21) and 0x7F).toByte(),
            ((value shr 14) and 0x7F).toByte(),
            ((value shr 7) and 0x7F).toByte(),
            (value and 0x7F).toByte()
        )
    }

    private fun decodeSyncsafeInt(data: ByteArray, offset: Int): Int {
        val b0 = data[offset].toInt() and 0x7F
        val b1 = data[offset + 1].toInt() and 0x7F
        val b2 = data[offset + 2].toInt() and 0x7F
        val b3 = data[offset + 3].toInt() and 0x7F
        return (b0 shl 21) or (b1 shl 14) or (b2 shl 7) or b3
    }

    /**
     * MP4/M4A/WebM metadata would belong in the container's own metadata atoms
     * (moov/udta/meta/ilst for MP4) — rewriting those safely is not implemented yet, so this
     * intentionally does nothing. The previous implementation prepended an ID3v2 header here,
     * which shifted every box offset and made downloaded videos fail to play at all.
     */
    private fun embedMp4Metadata(
        file: File,
        title: String,
        artist: String,
        album: String,
        artworkBytes: ByteArray?
    ) = Unit
}

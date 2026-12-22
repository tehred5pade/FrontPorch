package io.tehred5pade.frontporch.util

import android.content.Context
import android.net.Uri
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStream

/**
 * Resolves a stored download reference into a [Uri] ExoPlayer can open.
 *
 * Downloads used to be handed off through MediaStore/SAF and stored as `content://` URIs, which
 * ExoPlayer plays natively. After the in-app download-location picker was removed, saves go
 * straight into the app's own directories and the stored value is a bare absolute filesystem
 * path (e.g. `/data/user/0/.../files/FrontPorch/video.mp4`).
 *
 * `Uri.parse` on a bare path produces a *scheme-less* Uri, which the media stack cannot resolve
 * as a file source; those must become `file://` URIs before being handed to ExoPlayer. Storing
 * or resolving them raw is what left downloaded videos failing with extractor-level errors after
 * the picker removal.
 */
fun resolveDownloadedMediaUri(path: String?): Uri {
    if (path.isNullOrBlank()) return Uri.EMPTY
    // An absolute filesystem path may contain a colon (for example podcast downloads are
    // stored as `podcast_<id>::<uuid>.mp3`). Uri.parse treats everything before the first
    // colon as a scheme, which turned these into a bogus `scheme=/data/...` Uri that the
    // media stack then routed to the HTTP data source. Check the raw path first so every
    // absolute path is always treated as a file, regardless of its characters.
    if (path.startsWith("/")) return Uri.fromFile(File(path))
    val parsed = runCatching { Uri.parse(path) }.getOrNull() ?: return Uri.EMPTY
    return parsed
}

/**
 * Whether a stored download still has a backing media file.
 *
 * Android Auto Backup restores the app database but not the (often multi-gigabyte) media in
 * the app-specific external files directory, so after a reinstall the downloads list can hold
 * rows whose files are gone. Handing those to ExoPlayer yields a black screen and an
 * `ERROR_CODE_IO_FILE_NOT_FOUND`, so callers use this to prune them / fall back to streaming.
 *
 * `content://` references are assumed valid here; a provider that has gone away reports its
 * own error through ExoPlayer.
 */
fun isDownloadedMediaAvailable(path: String?): Boolean {
    if (path.isNullOrBlank()) return false
    val parsed = runCatching { Uri.parse(path) }.getOrNull()
    val file = when {
        parsed?.scheme == "content" -> return true
        parsed?.scheme == "file" -> parsed.path?.let(::File)
        path.startsWith("/") -> File(path)
        else -> null
    } ?: return false
    return file.exists() && file.length() > 0L
}

// ---------------------------------------------------------------------------
// Repair for downloads written by the pre-fix metadata embedder.
//
// That embedder prepended an ID3v2 header to MP4/M4A (and WebM-in-a-.mp4) files. MP4 boxes
// are addressed by absolute offset, so the shifted payload no longer parses: ExoPlayer and
// MediaExtractor both reject the file even though every sample is present. Stripping the
// leading tag restores the exact byte stream the muxer produced. The repair is idempotent —
// a healthy file does not start with "ID3" followed by a plausible MP4/WebM payload — and it
// only ever rewrites after the stripped copy has been written in full to a temp file.
// ---------------------------------------------------------------------------

private val mp4BoxTypes = setOf(
    "ftyp", "moov", "mdat", "free", "skip", "styp", "wide", "pnot", "meta", "udta"
)

/** Total length (header + frames + optional footer) of the ID3v2 tag at [header], or -1. */
private fun id3TagLength(header: ByteArray): Long {
    if (header.size < 10) return -1L
    if (header[0] != 'I'.code.toByte() || header[1] != 'D'.code.toByte() || header[2] != '3'.code.toByte()) {
        return -1L
    }
    val size = ((header[6].toInt() and 0x7F) shl 21) or
        ((header[7].toInt() and 0x7F) shl 14) or
        ((header[8].toInt() and 0x7F) shl 7) or
        (header[9].toInt() and 0x7F)
    // Header flag 0x10: a 10-byte footer follows the frames.
    val footer = if (header[5].toInt() and 0x10 != 0) 10L else 0L
    return 10L + size + footer
}

/** True when the bytes at [offset] start a plausible MP4 box or a WebM EBML segment. */
private fun startsWithPlayablePayload(bytes: ByteArray, offset: Int): Boolean {
    if (bytes.size - offset < 8) return false
    // WebM/Matroska EBML magic.
    if (bytes[offset] == 0x1A.toByte() && bytes[offset + 1] == 0x45.toByte() &&
        bytes[offset + 2] == 0xDF.toByte() && bytes[offset + 3] == 0xA3.toByte()
    ) {
        return true
    }
    // MP4 box: 4-byte big-endian size (>= 8) followed by a known box type.
    val boxSize = ((bytes[offset].toInt() and 0xFF) shl 24) or
        ((bytes[offset + 1].toInt() and 0xFF) shl 16) or
        ((bytes[offset + 2].toInt() and 0xFF) shl 8) or
        (bytes[offset + 3].toInt() and 0xFF)
    if (boxSize < 8) return false
    val type = String(bytes, offset + 4, 4, Charsets.US_ASCII)
    return type in mp4BoxTypes
}

/** Reads up to [count] bytes from [input] into a fresh array; shorter only at EOF. */
private fun readUpTo(input: InputStream, count: Int): ByteArray {
    val buffer = ByteArray(count)
    var read = 0
    while (read < count) {
        val n = input.read(buffer, read, count - read)
        if (n < 0) break
        read += n
    }
    return if (read == count) buffer else buffer.copyOf(read)
}

private fun skipFully(input: InputStream, count: Long) {
    var remaining = count
    while (remaining > 0) {
        val skipped = input.skip(remaining)
        if (skipped > 0) {
            remaining -= skipped
        } else {
            // skip() may legally return 0; consume one byte so we always make progress.
            if (input.read() < 0) return
            remaining--
        }
    }
}

/**
 * Strips a leading ID3v2 tag from an MP4/M4A/WebM [file] in place. Returns true when the file
 * was repaired. Does nothing (returns false) for healthy files, for .mp3 files (where ID3 is
 * legitimate), and for anything whose payload after the tag is not a plausible MP4/WebM start.
 * Blocking IO — call off the main thread.
 */
fun stripLeadingId3Tag(file: File): Boolean {
    val name = file.name.lowercase()
    if (name.endsWith(".mp3")) return false
    if (!file.exists() || file.length() <= 18L) return false

    val tagLength = FileInputStream(file).use { input ->
        val headerTarget = readUpTo(input, 10)
        val tagLength = id3TagLength(headerTarget)
        if (tagLength <= 0L || tagLength >= file.length()) return false
        if (tagLength > Int.MAX_VALUE) return false
        // Peek at the payload right after the tag without disturbing a 2 MB+ file.
        skipFully(input, tagLength - headerTarget.size)
        val payloadStart = readUpTo(input, 8)
        if (!startsWithPlayablePayload(payloadStart, 0)) return false
        tagLength
    } ?: return false

    val tempFile = File(file.parentFile ?: file.absoluteFile.parentFile, "${file.name}.repair_tmp")
    try {
        FileInputStream(file).use { input ->
            skipFully(input, tagLength)
            FileOutputStream(tempFile).use { output ->
                input.copyTo(output, bufferSize = 256 * 1024)
            }
        }
        val expectedLength = file.length() - tagLength
        if (tempFile.length() != expectedLength || expectedLength <= 0L) {
            tempFile.delete()
            return false
        }
        // Only now that the stripped copy is complete, swap it in.
        val originalLength = file.length()
        file.delete()
        if (!tempFile.renameTo(file)) {
            tempFile.copyTo(file, overwrite = true, bufferSize = 256 * 1024)
            tempFile.delete()
            if (file.length() != originalLength - tagLength) return false
        }
        return true
    } catch (e: Exception) {
        runCatching { tempFile.delete() }
        return false
    }
}

/**
 * Repairs a stored download reference ([path] may be a bare absolute path, a `file://` path,
 * or a `content://` SAF uri) by stripping a bogus leading ID3 tag. No-ops for http(s) urls,
 * missing files, and healthy media. Returns true when a repair was written. Blocking IO —
 * call off the main thread.
 */
fun repairDownloadedMediaFile(context: Context, path: String?): Boolean {
    if (path.isNullOrBlank()) return false

    // Bare absolute path (the overwhelmingly common case for video downloads).
    if (path.startsWith("/")) return stripLeadingId3Tag(File(path))

    val uri = runCatching { Uri.parse(path) }.getOrNull() ?: return false
    return when (uri.scheme) {
        "file" -> uri.path?.let { stripLeadingId3Tag(File(it)) } ?: false
        "content" -> stripLeadingId3TagFromContent(context, uri)
        else -> false
    }
}

private fun stripLeadingId3TagFromContent(context: Context, uri: Uri): Boolean {
    val resolver = context.contentResolver
    val tempFile = File(context.cacheDir, "download_repair_${System.nanoTime()}.tmp")
    try {
        val input = resolver.openInputStream(uri) ?: return false
        input.use {
            val header = readUpTo(it, 10)
            val tagLength = id3TagLength(header)
            if (tagLength <= 0L || tagLength > 16L * 1024 * 1024) return false
            // Read the bytes right after the tag to confirm this really is shifted MP4/WebM
            // payload and not a legitimate file that happens to start with an ID3 tag.
            val prefix = ByteArray(tagLength.toInt() + 8)
            System.arraycopy(header, 0, prefix, 0, header.size)
            var prefixRead = header.size
            while (prefixRead < prefix.size) {
                val n = it.read(prefix, prefixRead, prefix.size - prefixRead)
                if (n < 0) break
                prefixRead += n
            }
            if (prefixRead < prefix.size || !startsWithPlayablePayload(prefix, prefix.size - 8)) {
                return false
            }
            FileOutputStream(tempFile).use { output ->
                it.copyTo(output, bufferSize = 256 * 1024)
            }
        }
        if (tempFile.length() <= 0L) return false
        // The stripped copy is complete in temp; only now truncate-and-rewrite the provider file.
        resolver.openOutputStream(uri, "wt")?.use { output ->
            tempFile.inputStream().use { input -> input.copyTo(output, bufferSize = 256 * 1024) }
        } ?: return false
        return true
    } catch (e: Exception) {
        return false
    } finally {
        runCatching { tempFile.delete() }
    }
}

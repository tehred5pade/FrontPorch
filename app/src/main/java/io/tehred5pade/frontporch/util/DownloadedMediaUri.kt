package io.tehred5pade.frontporch.util

import android.net.Uri
import java.io.File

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

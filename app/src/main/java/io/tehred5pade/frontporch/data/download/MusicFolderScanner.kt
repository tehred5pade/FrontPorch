package io.tehred5pade.frontporch.data.download

import android.content.Context
import android.net.Uri
import android.os.Environment
import androidx.documentfile.provider.DocumentFile
import io.tehred5pade.frontporch.data.local.DownloadedVideoDao
import io.tehred5pade.frontporch.data.local.DownloadedVideoEntity
import io.tehred5pade.frontporch.data.search.SongArtworkResolver
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream

object MusicFolderScanner {

    suspend fun scanAndImport(
        context: Context,
        dao: DownloadedVideoDao,
        okHttpClient: OkHttpClient,
        customTreeUri: String?
    ) = withContext(Dispatchers.IO) {
        val audioExtensions = listOf("m4a", "mp3", "aac")
        val filesToProcess = mutableListOf<Triple<String, Long, String?>>() // path, size, name

        // 1. Scan custom folder URI if provided
        if (!customTreeUri.isNullOrBlank()) {
            runCatching {
                val uri = Uri.parse(customTreeUri)
                val docDir = DocumentFile.fromTreeUri(context, uri)
                docDir?.listFiles()?.forEach { file ->
                    val name = file.name.orEmpty()
                    val ext = name.substringAfterLast('.', "").lowercase()
                    if (file.isFile && ext in audioExtensions) {
                        // Resolve actual file path if possible or URI string
                        // DocumentFile content URI can be read by ExoPlayer
                        val uriString = file.uri.toString()
                        filesToProcess.add(Triple(uriString, file.length(), name))
                    }
                }
            }
        }

        // 2. Scan default FrontPorch download directories
        val defaultDirs = listOfNotNull(
            context.getExternalFilesDir(Environment.DIRECTORY_MOVIES)?.let { File(it, "FrontPorch") },
            context.getExternalFilesDir(Environment.DIRECTORY_MUSIC)?.let { File(it, "FrontPorch") },
            File(context.filesDir, "FrontPorch")
        )

        for (dir in defaultDirs) {
            if (dir.exists() && dir.isDirectory) {
                dir.listFiles()?.forEach { file ->
                    val name = file.name
                    val ext = name.substringAfterLast('.', "").lowercase()
                    if (file.isFile && ext in audioExtensions) {
                        filesToProcess.add(Triple(file.absolutePath, file.length(), name))
                    }
                }
            }
        }

        val thumbsDir = File(context.filesDir, "download_thumbs").apply { mkdirs() }

        for ((filePath, fileSize, fileName) in filesToProcess) {
            if (fileName.isNullOrBlank()) continue
            val cleanName = fileName.substringBeforeLast('.')
            val videoId = "local_music_${cleanName.hashCode()}_$fileSize"

            // Check if already in DB
            val existing = dao.getDownloadedVideo(videoId)
            if (existing != null) continue

            // Parse title & artist
            val parts = cleanName.split(" - ", limit = 2)
            val artist: String
            val title: String
            if (parts.size == 2) {
                artist = parts[0].trim()
                title = parts[1].trim()
            } else {
                artist = "Local Music"
                title = cleanName.trim()
            }

            // Resolve Apple iTunes Artwork
            var localThumbnailPath: String? = null
            runCatching {
                val artworkUrl = SongArtworkResolver.fetchAppleMusicArtwork(okHttpClient, title, artist, 800)
                if (!artworkUrl.isNullOrBlank()) {
                    val request = Request.Builder().url(artworkUrl).build()
                    okHttpClient.newCall(request).execute().use { response ->
                        if (response.isSuccessful) {
                            val bytes = response.body?.bytes()
                            if (bytes != null && bytes.isNotEmpty()) {
                                val thumbFile = File(thumbsDir, "$videoId.jpg")
                                FileOutputStream(thumbFile).use { it.write(bytes) }
                                localThumbnailPath = thumbFile.absolutePath
                            }
                        }
                    }
                }
            }

            val entity = DownloadedVideoEntity(
                videoId = videoId,
                title = title.ifBlank { cleanName },
                channelName = artist,
                localVideoPath = filePath,
                localThumbnailPath = localThumbnailPath,
                fileSizeBytes = fileSize,
                downloadedAtMs = System.currentTimeMillis()
            )
            dao.upsert(entity)
        }
    }
}

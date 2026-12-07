package io.tehred5pade.frontporch.ui.feed

import android.graphics.BitmapFactory
import android.util.LruCache
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request

object ThumbnailMemoryCache {
    private val cache = LruCache<String, ImageBitmap>(120)
    fun get(key: String): ImageBitmap? = cache.get(key)
    fun put(key: String, bmp: ImageBitmap) {
        cache.put(key, bmp)
    }
}

@Composable
fun YouTubeThumbnail(
    videoId: String,
    contentDescription: String,
    okHttpClient: OkHttpClient,
    modifier: Modifier = Modifier,
    thumbnailUrl: String? = null
) {
    val suppliedUrl = thumbnailUrl?.takeIf { it.isNotBlank() }
    val cacheKey = remember(videoId, suppliedUrl) { suppliedUrl ?: "id:$videoId" }

    // Use the real URL from the search response first. YouTube's Short artwork is often a
    // portrait "oar" image that does not exist at the generic hqdefault path.
    val candidateUrls = remember(videoId, suppliedUrl) {
        val extractedId = suppliedUrl
            ?.let { url -> Regex("/vi/([^/]+)/").find(url)?.groupValues?.getOrNull(1) }
            ?.takeIf { it.isNotBlank() }
            ?: videoId

        buildList {
            suppliedUrl?.let { add(it) }
            if (extractedId.isNotBlank()) {
                add("https://i.ytimg.com/vi/$extractedId/hqdefault.jpg")
                add("https://i.ytimg.com/vi/$extractedId/mqdefault.jpg")
                add("https://img.youtube.com/vi/$extractedId/0.jpg")
            }
        }.distinct()
    }

    var bitmap by remember(cacheKey) { mutableStateOf(ThumbnailMemoryCache.get(cacheKey)) }

    LaunchedEffect(cacheKey, candidateUrls) {
        if (bitmap != null || candidateUrls.isEmpty()) return@LaunchedEffect

        val loaded = withContext(Dispatchers.IO) {
            for (url in candidateUrls) {
                val bytes = runCatching {
                    val req = Request.Builder()
                        .url(url)
                        .header("User-Agent", "Mozilla/5.0 (Linux; Android 15)")
                        .get()
                        .build()
                    okHttpClient.newCall(req).execute().use { resp ->
                        if (resp.isSuccessful) resp.body?.bytes() else null
                    }
                }.getOrNull()

                if (bytes != null && bytes.isNotEmpty()) {
                    val boundsOpts = BitmapFactory.Options().apply {
                        inJustDecodeBounds = true
                    }
                    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, boundsOpts)

                    val maxTargetSize = 480
                    var sampleSize = 1
                    if (boundsOpts.outHeight > maxTargetSize || boundsOpts.outWidth > maxTargetSize) {
                        val halfHeight = boundsOpts.outHeight / 2
                        val halfWidth = boundsOpts.outWidth / 2
                        while ((halfHeight / sampleSize) >= maxTargetSize && (halfWidth / sampleSize) >= maxTargetSize) {
                            sampleSize *= 2
                        }
                    }

                    val decodeOpts = BitmapFactory.Options().apply {
                        inSampleSize = sampleSize
                        inPreferredConfig = android.graphics.Bitmap.Config.RGB_565
                    }
                    val decoded = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, decodeOpts)
                    if (decoded != null) return@withContext decoded.asImageBitmap()
                }
            }
            null
        }

        if (loaded != null) {
            ThumbnailMemoryCache.put(cacheKey, loaded)
            bitmap = loaded
        }
    }

    Box(
        modifier = modifier.background(MaterialTheme.colorScheme.surfaceVariant),
        contentAlignment = Alignment.Center
    ) {
        val currentBitmap = bitmap
        if (currentBitmap != null) {
            Image(
                bitmap = currentBitmap,
                contentDescription = contentDescription,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
            )
        } else {
            Icon(
                imageVector = Icons.Filled.PlayArrow,
                contentDescription = null,
                modifier = Modifier.size(28.dp),
                tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.45f)
            )
        }
    }
}

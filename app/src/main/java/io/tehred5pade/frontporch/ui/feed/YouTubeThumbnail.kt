package io.tehred5pade.frontporch.ui.feed

import android.content.Context
import android.graphics.BitmapFactory
import android.os.SystemClock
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
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.Cache
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

object ThumbnailMemoryCache {
    private val cache = LruCache<String, ImageBitmap>(120)
    private val failedUntil = HashMap<String, Long>()
    fun get(key: String): ImageBitmap? = cache.get(key)
    fun put(key: String, bmp: ImageBitmap) {
        cache.put(key, bmp)
    }

    /** Avoid hammering hosts for artwork that does not exist (or while they are throttling). */
    fun isFailing(key: String): Boolean {
        val until = synchronized(failedUntil) { failedUntil[key] } ?: return false
        return SystemClock.elapsedRealtime() < until
    }

    fun markFailed(key: String) {
        synchronized(failedUntil) { failedUntil[key] = SystemClock.elapsedRealtime() + 30_000L }
    }
}

/**
 * Thumbnails live on disk across launches. The memory LRU alone meant every cold start
 * re-downloaded every visible image, which made the feed black for seconds at a time.
 */
object ThumbnailDiskCache {
    @Volatile
    private var client: OkHttpClient? = null

    fun get(context: Context): OkHttpClient = client ?: synchronized(this) {
        client ?: run {
            val builder = OkHttpClient.Builder()
                .connectTimeout(5, TimeUnit.SECONDS)
                .readTimeout(10, TimeUnit.SECONDS)
                .callTimeout(15, TimeUnit.SECONDS)
                .addNetworkInterceptor { chain ->
                    val response = chain.proceed(chain.request())
                    if (response.isSuccessful && response.body != null) {
                        response.newBuilder()
                            .removeHeader("Pragma")
                            .header("Cache-Control", "public, max-age=2592000")
                            .build()
                    } else {
                        response
                    }
                }
            runCatching {
                val dir = File(context.applicationContext.cacheDir, "fp_thumbnails").apply { mkdirs() }
                builder.cache(Cache(dir, 64L * 1024L * 1024L))
            }
            builder.build().also { client = it }
        }
    }

    /** Warm the disk/memory caches before the rows are composed. */
    suspend fun prefetch(context: Context, urls: List<String>) = withContext(Dispatchers.IO) {
        val client = get(context)
        val permits = Semaphore(4)
        coroutineScope {
            urls.distinct().take(24).map { url ->
                async {
                    permits.withPermit {
                        runCatching {
                            client.newCall(Request.Builder().url(url).get().build()).execute().use { response ->
                                if (response.isSuccessful) response.body?.bytes()
                            }
                        }
                    }
                }
            }.awaitAll()
        }
        Unit
    }
}

@Composable
@Suppress("UNUSED_PARAMETER")
fun YouTubeThumbnail(
    videoId: String,
    contentDescription: String,
    okHttpClient: OkHttpClient,
    modifier: Modifier = Modifier,
    thumbnailUrl: String? = null
) {
    val suppliedUrl = thumbnailUrl?.takeIf { it.isNotBlank() }
    val cacheKey = remember(videoId, suppliedUrl) { suppliedUrl ?: "id:$videoId" }
    val context = LocalContext.current
    // Dedicated client with a persistent disk cache: after the first launch these images
    // come straight from disk instead of the network. Fall back to the app client if the
    // cache client is unhealthy so thumbnails never go permanently blank.
    val fallbackClient = remember(okHttpClient) {
        okHttpClient.newBuilder()
            .connectTimeout(5, TimeUnit.SECONDS)
            .readTimeout(10, TimeUnit.SECONDS)
            .callTimeout(15, TimeUnit.SECONDS)
            .build()
    }
    val diskClient = remember { runCatching { ThumbnailDiskCache.get(context.applicationContext) }.getOrNull() ?: fallbackClient }
    val activeCall = remember { AtomicReference<Call?>(null) }
    DisposableEffect(cacheKey) {
        onDispose {
            activeCall.getAndSet(null)?.cancel()
        }
    }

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
            }
        }.distinct()
    }

    var bitmap by remember(cacheKey) { mutableStateOf(ThumbnailMemoryCache.get(cacheKey)) }

    LaunchedEffect(cacheKey, candidateUrls) {
        // Cap retries (max 3) so failed/missing thumbnails don't spin background network loops.
        var attempts = 0
        while (bitmap == null && candidateUrls.isNotEmpty() && attempts < 3) {
            attempts++
            if (ThumbnailMemoryCache.isFailing(cacheKey)) {
                if (attempts >= 3) break
                delay(5_000L)
                continue
            }

            val loaded = withContext(Dispatchers.IO) {
                fun fetchBytes(client: OkHttpClient, url: String): ByteArray? = runCatching {
                    val req = Request.Builder()
                        .url(url)
                        .header("User-Agent", "Mozilla/5.0 (Linux; Android 15)")
                        .get()
                        .build()
                    val call = client.newCall(req)
                    activeCall.set(call)
                    val result = call.execute().use { resp ->
                        if (resp.isSuccessful) resp.body?.bytes() else null
                    }
                    activeCall.compareAndSet(call, null)
                    result
                }.getOrNull()

                for (url in candidateUrls) {
                    val bytes = fetchBytes(diskClient, url) ?: fetchBytes(fallbackClient, url)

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
                break
            } else {
                ThumbnailMemoryCache.markFailed(cacheKey)
                delay(30_000L)
            }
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

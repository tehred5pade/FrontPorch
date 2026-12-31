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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import io.tehred5pade.frontporch.FrontPorchApp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import okhttp3.Cache
import okhttp3.Call
import okhttp3.Callback
import okhttp3.ConnectionPool
import okhttp3.Dispatcher
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume

private const val THUMBNAIL_USER_AGENT =
    "Mozilla/5.0 (Linux; Android 15; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/134.0.0.0 Mobile Safari/537.36"

internal object ThumbnailUrlCandidates {
    private val videoIdFromUrlRegex = Regex("/vi/([^/]+)/")

    fun build(videoId: String, suppliedUrl: String? = null): List<String> {
        val cleanSupplied = suppliedUrl?.trim()?.takeIf { it.isNotEmpty() }
        val extractedId = cleanSupplied
            ?.let { url -> videoIdFromUrlRegex.find(url)?.groupValues?.getOrNull(1) }
            ?.takeIf { it.isNotBlank() }
            ?: videoId.trim()

        return buildList {
            cleanSupplied?.let { add(it) }
            if (extractedId.isNotEmpty()) {
                add("https://i.ytimg.com/vi/$extractedId/hqdefault.jpg")
                add("https://i.ytimg.com/vi/$extractedId/mqdefault.jpg")
                add("https://img.youtube.com/vi/$extractedId/0.jpg")
            }
        }.distinct()
    }

    fun primaryUrl(videoId: String, suppliedUrl: String? = null): String? =
        build(videoId, suppliedUrl).firstOrNull()
}

internal class ThumbnailFailureTracker(
    private val clockMs: () -> Long = { SystemClock.elapsedRealtime() }
) {
    private data class FailureEntry(val failures: Int, val failedUntilMs: Long)

    private val entries = HashMap<String, FailureEntry>()

    fun remainingCooldownMs(key: String): Long {
        val now = clockMs()
        synchronized(entries) {
            val entry = entries[key] ?: return 0L
            val remaining = entry.failedUntilMs - now
            return if (remaining > 0L) remaining else 0L
        }
    }

    fun isFailing(key: String): Boolean = remainingCooldownMs(key) > 0L

    fun recordFailure(key: String): Long {
        val now = clockMs()
        synchronized(entries) {
            val failures = (entries[key]?.failures ?: 0) + 1
            val backoffMs = when (failures) {
                1 -> 3_000L
                2 -> 8_000L
                else -> 15_000L
            }
            entries[key] = FailureEntry(failures = failures, failedUntilMs = now + backoffMs)
            return backoffMs
        }
    }

    fun clear(key: String) {
        synchronized(entries) {
            entries.remove(key)
        }
    }
}

/**
 * Retries thumbnail loading up to [maxAttempts] real fetch attempts without burning attempts
 * while waiting out an existing failure cooldown, and never records a failure when cancelled.
 */
internal suspend fun <T> loadThumbnailWithRetry(
    cacheKey: String,
    failureTracker: ThumbnailFailureTracker,
    maxAttempts: Int = 3,
    delayFn: suspend (Long) -> Unit = { delay(it) },
    fetch: suspend () -> T?
): T? {
    var attempts = 0
    while (attempts < maxAttempts) {
        currentCoroutineContext().ensureActive()
        val cooldownMs = failureTracker.remainingCooldownMs(cacheKey)
        if (cooldownMs > 0L) {
            delayFn(cooldownMs)
            continue
        }

        val loaded = try {
            fetch()
        } catch (cancelled: CancellationException) {
            throw cancelled
        }

        if (loaded != null) {
            failureTracker.clear(cacheKey)
            return loaded
        }

        currentCoroutineContext().ensureActive()
        attempts++
        val backoffMs = failureTracker.recordFailure(cacheKey)
        if (attempts < maxAttempts) {
            delayFn(backoffMs)
        }
    }
    return null
}

object ThumbnailMemoryCache {
    private val cache = LruCache<String, ImageBitmap>(160)
    internal val failureTracker = ThumbnailFailureTracker()

    fun get(key: String): ImageBitmap? = cache.get(key)

    fun put(key: String, bmp: ImageBitmap) {
        failureTracker.clear(key)
        cache.put(key, bmp)
    }

    /** Avoid hammering hosts for artwork that does not exist (or while they are throttling). */
    fun isFailing(key: String): Boolean = failureTracker.isFailing(key)

    fun markFailed(key: String) {
        failureTracker.recordFailure(key)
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
            val appContext = context.applicationContext
            val builder = OkHttpClient.Builder()
                .connectionPool(ConnectionPool(16, 2, TimeUnit.MINUTES))
                .dispatcher(
                    Dispatcher().apply {
                        maxRequests = 32
                        maxRequestsPerHost = 12
                    }
                )
                .connectTimeout(10, TimeUnit.SECONDS)
                .readTimeout(15, TimeUnit.SECONDS)
                .callTimeout(20, TimeUnit.SECONDS)
                .retryOnConnectionFailure(true)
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
            (appContext as? FrontPorchApp)?.globalProxySelector?.let { selector ->
                builder.proxySelector(selector)
            }
            runCatching {
                val dir = File(appContext.cacheDir, "fp_thumbnails").apply { mkdirs() }
                builder.cache(Cache(dir, 64L * 1024L * 1024L))
            }
            builder.build().also { client = it }
        }
    }

    /** Warm the disk cache before the rows are composed. */
    suspend fun prefetch(context: Context, urls: List<String>) = withContext(Dispatchers.IO) {
        val client = get(context)
        val permits = Semaphore(6)
        coroutineScope {
            urls.distinct().take(24).map { url ->
                async {
                    permits.withPermit {
                        try {
                            val req = Request.Builder()
                                .url(url)
                                .header("User-Agent", THUMBNAIL_USER_AGENT)
                                .get()
                                .build()
                            client.newCall(req).awaitBytesOrNull()
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (_: Throwable) {
                            null
                        }
                    }
                }
            }.awaitAll()
        }
        Unit
    }
}

private suspend fun Call.awaitBytesOrNull(): ByteArray? = suspendCancellableCoroutine { cont ->
    cont.invokeOnCancellation {
        runCatching { cancel() }
    }
    enqueue(object : Callback {
        override fun onFailure(call: Call, e: IOException) {
            if (!cont.isActive) return
            if (call.isCanceled()) {
                cont.cancel(CancellationException("Thumbnail request cancelled", e))
            } else {
                cont.resume(null)
            }
        }

        override fun onResponse(call: Call, response: Response) {
            val bytes = try {
                response.use { resp ->
                    if (resp.isSuccessful) resp.body?.bytes() else null
                }
            } catch (e: IOException) {
                if (call.isCanceled() || !cont.isActive) {
                    if (cont.isActive) cont.cancel(CancellationException("Thumbnail read cancelled", e))
                    return
                }
                null
            }
            if (cont.isActive) {
                cont.resume(bytes)
            }
        }
    })
}

private fun decodeScaledThumbnail(bytes: ByteArray): ImageBitmap? {
    if (bytes.isEmpty()) return null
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
    return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, decodeOpts)?.asImageBitmap()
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
    // Prefer the dedicated image client (larger per-host pool, isolated from RSS/API bursts)
    // and persistent disk cache so thumbnails never stall behind feed refreshes.
    val fallbackClient = remember(context, okHttpClient) {
        (context.applicationContext as? FrontPorchApp)?.imageHttpClient ?: okHttpClient
    }
    val diskClient = remember(context, fallbackClient) {
        runCatching { ThumbnailDiskCache.get(context.applicationContext) }.getOrNull() ?: fallbackClient
    }

    // Use the real URL from the search response first. YouTube's Short artwork is often a
    // portrait "oar" image that does not exist at the generic hqdefault path.
    val candidateUrls = remember(videoId, suppliedUrl) {
        ThumbnailUrlCandidates.build(videoId = videoId, suppliedUrl = suppliedUrl)
    }

    var bitmap by remember(cacheKey) { mutableStateOf(ThumbnailMemoryCache.get(cacheKey)) }

    LaunchedEffect(cacheKey, candidateUrls) {
        if (bitmap != null || candidateUrls.isEmpty()) return@LaunchedEffect
        val loaded = loadThumbnailWithRetry(
            cacheKey = cacheKey,
            failureTracker = ThumbnailMemoryCache.failureTracker,
            maxAttempts = 3
        ) {
            for (url in candidateUrls) {
                currentCoroutineContext().ensureActive()
                val req = Request.Builder()
                    .url(url)
                    .header("User-Agent", THUMBNAIL_USER_AGENT)
                    .get()
                    .build()
                val bytes = diskClient.newCall(req).awaitBytesOrNull()
                    ?: if (fallbackClient !== diskClient) {
                        fallbackClient.newCall(req).awaitBytesOrNull()
                    } else {
                        null
                    }
                if (bytes != null && bytes.isNotEmpty()) {
                    val decoded = withContext(Dispatchers.IO) { decodeScaledThumbnail(bytes) }
                    if (decoded != null) return@loadThumbnailWithRetry decoded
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

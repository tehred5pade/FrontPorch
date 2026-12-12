package io.tehred5pade.frontporch.data.innertube

import android.util.Log
import io.tehred5pade.frontporch.data.util.ShortsAudio
import io.tehred5pade.frontporch.ui.models.ShortItem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLDecoder

/**
 * The audio a Short uses, resolved from YouTube's Shorts audio-pivot panel.
 *
 * The Shorts feed itself (channel Shorts tabs and the recommendation pool) does not carry audio
 * metadata. The only place YouTube exposes the real track plus the list of Shorts that use it is
 * the audio-pivot panel on the Shorts watch page. The mobile watch page is small and contains a
 * `browseEndpoint` for that panel; browsing it returns the panel header (song + artist) and the
 * exact same-audio Shorts grid, which is what desktop YouTube shows when you tap the sound.
 */
data class ShortsAudioPivot(
    val title: String,
    val artist: String?,
    val shorts: List<ShortItem>,
    /** Continuation token for the next same-audio Shorts page, when YouTube has more. */
    val nextContinuation: String? = null
) {
    /**
     * "Lovesick • CHAERYEONG" when the artist is known, otherwise just the track title.
     *
     * The pivot header reuses the Short's own title for creator-owned audio, so [shortTitle] is
     * used to recognise that case and keep the familiar "Original Sound - @creator" label instead
     * of dumping a hashtag-filled Short title into the sound row.
     */
    fun displayTitle(shortTitle: String? = null): String {
        val cleanTitle = title.trim()
        val cleanArtist = artist?.trim().orEmpty()
        val short = shortTitle?.trim().orEmpty()
        val isCreatorOriginal = cleanTitle.contains('#') ||
            (short.isNotEmpty() && cleanTitle.equals(short, ignoreCase = true))
        if (isCreatorOriginal) {
            return if (cleanArtist.isBlank()) {
                ShortsAudio.ORIGINAL_SOUND_LABEL
            } else {
                "${ShortsAudio.ORIGINAL_SOUND_LABEL} - $cleanArtist"
            }
        }
        return if (cleanArtist.isBlank()) cleanTitle else "$cleanTitle • $cleanArtist"
    }
}

private const val AUDIO_PIVOT_BROWSE_ID = "FEsfv_audio_pivot"
private const val AUDIO_PIVOT_PANEL_TAG = "engagement-panel-shorts-audio-pivot"
private const val MOBILE_SHORTS_PAGE = "https://m.youtube.com/shorts/"
private const val DESKTOP_SHORTS_PAGE = "https://www.youtube.com/shorts/"
private const val YOUTUBE_BROWSE_URL = "https://www.youtube.com/youtubei/v1/browse?prettyPrint=false"
private const val MOBILE_CLIENT_VERSION = "2.20250224.01.00"
private const val DESKTOP_CLIENT_VERSION = "2.20250224.01.00"
private const val ANDROID_CLIENT_VERSION = "20.10.38"
private const val AUDIO_LOG_TAG = "FRONTPORCH_AUDIO"

private const val MOBILE_USER_AGENT =
    "Mozilla/5.0 (Linux; Android 15; Pixel 8) AppleWebKit/537.36 " +
        "(KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"
private const val DESKTOP_USER_AGENT =
    "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 " +
        "(KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"
private const val ANDROID_USER_AGENT =
    "com.google.android.youtube/$ANDROID_CLIENT_VERSION (Linux; U; Android 15; en_US) gzip"

private val VIDEO_ID_REGEX = Regex("""^[a-zA-Z0-9_-]{11}$""")
private val JSON_MEDIA_TYPE = "application/json".toMediaType()

/** One InnerTube client/grid shape YouTube may answer the audio-pivot browse with. */
private data class PivotClient(
    val name: String,
    val version: String,
    val userAgent: String,
    val clientId: String,
    val androidSdk: Int? = null
)

// Mobile web returns the small "shortsLockupViewModel" grid. The Android client (the same one
// the Shorts feed uses, so it is not bot-gated on the same networks) returns the "pivotItem"
// grid. Web is the final fallback for continuation-token responses.
private val MWEB_CLIENT = PivotClient("MWEB", MOBILE_CLIENT_VERSION, MOBILE_USER_AGENT, "2")
private val ANDROID_CLIENT =
    PivotClient("ANDROID", ANDROID_CLIENT_VERSION, ANDROID_USER_AGENT, "3", androidSdk = 35)
private val WEB_CLIENT = PivotClient("WEB", DESKTOP_CLIENT_VERSION, DESKTOP_USER_AGENT, "1")

/** Re-tapping the same sound should not re-download the watch page. */
private val pivotCache = java.util.concurrent.ConcurrentHashMap<String, ShortsAudioPivot>()

/** Scrolling fast must not pile up dozens of full watch-page downloads at once. */
private val pivotSemaphore = kotlinx.coroutines.sync.Semaphore(2)

/**
 * Resolves the audio pivot for [videoId]: the real track title/artist and the Shorts that use it.
 *
 * Returns null when YouTube does not expose an audio pivot (for example a region/consent page or
 * a network block); callers should fall back to a plain audio search in that case.
 */
suspend fun fetchShortsAudioPivot(
    okHttpClient: OkHttpClient,
    videoId: String
): ShortsAudioPivot? = withContext(Dispatchers.IO) {
    if (!VIDEO_ID_REGEX.matches(videoId)) return@withContext null
    pivotCache[videoId]?.let { return@withContext it }

    pivotSemaphore.withPermit {
        pivotCache[videoId]?.let { return@withContext it }

        // Mobile first: its watch page is ~4x smaller than desktop and still exposes the pivot
        // params, which matters when resolving audio for every Short that scrolls into view.
        val mobileParams = fetchMobileAudioPivotParams(okHttpClient, videoId)
        val desktopParams = if (mobileParams == null) {
            fetchDesktopAudioPivotParams(okHttpClient, videoId)
        } else {
            null
        }
        val pivotRequest = mobileParams ?: desktopParams ?: run {
            Log.w(AUDIO_LOG_TAG, "pivot $videoId: no audio-pivot params in mobile or desktop page")
            return@withContext null
        }

        fetchAudioPivotGrid(okHttpClient, pivotRequest)?.also { pivot ->
            pivotCache[videoId] = pivot
            Log.d(
                AUDIO_LOG_TAG,
                "pivot $videoId: \"${pivot.title}\" artist=${pivot.artist} shorts=${pivot.shorts.size} next=${pivot.nextContinuation?.take(24)}"
            )
        } ?: run {
            Log.w(AUDIO_LOG_TAG, "pivot $videoId: browse responses had no usable grid")
            null
        }
    }
}

private fun fetchMobileAudioPivotParams(
    okHttpClient: OkHttpClient,
    videoId: String
): AudioPivotRequest? {
    val body = fetchShortsPage(okHttpClient, "$MOBILE_SHORTS_PAGE$videoId", MOBILE_USER_AGENT)
        ?: return null
    val params = extractMobileAudioPivotParams(body) ?: return null
    return AudioPivotRequest(browseId = AUDIO_PIVOT_BROWSE_ID, params = params)
}

/**
 * Desktop fallback: the desktop page exposes the pivot as a continuation token on the
 * `engagement-panel-shorts-audio-pivot` panel instead of a `browseId`/`params` pair.
 */
private fun fetchDesktopAudioPivotParams(
    okHttpClient: OkHttpClient,
    videoId: String
): AudioPivotRequest? {
    val body = fetchShortsPage(okHttpClient, "$DESKTOP_SHORTS_PAGE$videoId", DESKTOP_USER_AGENT)
        ?: return null
    val continuation = extractDesktopAudioPivotContinuation(body) ?: return null
    return AudioPivotRequest(continuation = continuation)
}

private fun fetchShortsPage(
    okHttpClient: OkHttpClient,
    url: String,
    userAgent: String
): String? = runCatching {
    val request = Request.Builder()
        .url(url)
        .header("User-Agent", userAgent)
        .header("Accept", "text/html,application/xhtml+xml")
        .header("Accept-Language", "en-US,en;q=0.9")
        .get()
        .build()
    okHttpClient.newCall(request).execute().use { response ->
        if (response.isSuccessful) response.body?.string() else null
    }
}.getOrNull()

private data class AudioPivotRequest(
    val browseId: String? = null,
    val params: String? = null,
    val continuation: String? = null
)

private fun fetchAudioPivotGrid(
    okHttpClient: OkHttpClient,
    pivot: AudioPivotRequest
): ShortsAudioPivot? {
    val isContinuation = pivot.continuation != null
    // The continuation token came from the desktop page, so keep it on the matching WEB client.
    // Params-based pivots are tried through every client shape until one parses.
    val clients = if (isContinuation) {
        listOf(WEB_CLIENT)
    } else {
        listOf(MWEB_CLIENT, ANDROID_CLIENT, WEB_CLIENT)
    }

    for (client in clients) {
        val payload = JSONObject().apply {
            put("context", JSONObject().put("client", JSONObject().apply {
                put("clientName", client.name)
                put("clientVersion", client.version)
                put("hl", "en")
                put("gl", "US")
                client.androidSdk?.let { put("androidSdkVersion", it) }
            }))
            if (isContinuation) {
                put("continuation", pivot.continuation)
            } else {
                put("browseId", pivot.browseId ?: AUDIO_PIVOT_BROWSE_ID)
                pivot.params?.let { put("params", it) }
            }
        }

        val body = runCatching {
            val request = Request.Builder()
                .url(YOUTUBE_BROWSE_URL)
                .header("User-Agent", client.userAgent)
                .header("X-YouTube-Client-Name", client.clientId)
                .header("X-YouTube-Client-Version", client.version)
                .header("Content-Type", "application/json")
                .post(payload.toString().toRequestBody(JSON_MEDIA_TYPE))
                .build()
            okHttpClient.newCall(request).execute().use { response ->
                if (response.isSuccessful) response.body?.string() else null
            }
        }.getOrNull()

        if (body.isNullOrBlank()) {
            Log.d(AUDIO_LOG_TAG, "pivot browse ${client.name}: empty/error response")
            continue
        }
        val parsed = parseAudioPivotGrid(body)
        if (parsed != null) {
            Log.d(AUDIO_LOG_TAG, "pivot browse ${client.name}: ${parsed.shorts.size} shorts")
            return parsed
        }
        Log.d(AUDIO_LOG_TAG, "pivot browse ${client.name}: unusable body (${body.length} chars)")
    }
    return null
}

/**
 * Fetches the next page of the same audio's Shorts grid using a continuation token previously
 * returned by [fetchShortsAudioPivot]'s pivot. Lets the user reach the full "top shorts" list of
 * an audio instead of only the first page YouTube hands back.
 */
suspend fun fetchShortsAudioPivotContinuation(
    okHttpClient: OkHttpClient,
    continuation: String
): ShortsAudioPivot? = withContext(Dispatchers.IO) {
    fetchAudioPivotGrid(okHttpClient, AudioPivotRequest(continuation = continuation))
}

/**
 * Extracts the audio-pivot `browseEndpoint.params` from the mobile Shorts watch page.
 *
 * The mobile page embeds its initial data as a JS string where quotes and punctuation are
 * `\xNN`-escaped, so the document is normalised before matching the `browseId`/`params` pair.
 */
internal fun extractMobileAudioPivotParams(html: String): String? {
    if (html.isBlank()) return null
    val normalized = unescapeJavaScriptString(html)
    val forward = Regex(
        """"browseId"\s*:\s*"${Regex.escape(AUDIO_PIVOT_BROWSE_ID)}"\s*,\s*"params"\s*:\s*"([^"]+)""""
    ).find(normalized)?.groupValues?.getOrNull(1)
    val reverse = Regex(
        """"params"\s*:\s*"([^"]+)"\s*,\s*"browseId"\s*:\s*"${Regex.escape(AUDIO_PIVOT_BROWSE_ID)}""""
    ).find(normalized)?.groupValues?.getOrNull(1)
    return (forward ?: reverse)?.let(::decodeUrlComponent)
}

/**
 * Extracts the continuation token for the audio-pivot panel from the desktop Shorts page.
 * Kept as a fallback for networks where the mobile page is unavailable.
 */
internal fun extractDesktopAudioPivotContinuation(html: String): String? {
    if (html.isBlank()) return null
    val start = html.indexOf("var ytInitialData = ")
    if (start < 0) return null
    val jsonStart = html.indexOf('{', start)
    if (jsonStart < 0) return null
    val jsonEnd = findMatchingBrace(html, jsonStart) ?: return null
    val root = runCatching { JSONObject(html.substring(jsonStart, jsonEnd + 1)) }.getOrNull()
        ?: return null

    val panels = root.optJSONArray("engagementPanels") ?: return null
    for (index in 0 until panels.length()) {
        val section = panels.optJSONObject(index)
            ?.optJSONObject("engagementPanelSectionListRenderer")
            ?: continue
        val tag = section.optJSONObject("identifier")?.optString("tag").orEmpty()
        if (tag != AUDIO_PIVOT_PANEL_TAG) continue
        val content = section.optJSONObject("content") ?: continue
        findContinuationToken(content)?.let { return it }
    }
    return null
}

/** Parses the audio-pivot browse response into the panel header and its Shorts grid. */
internal fun parseAudioPivotGrid(rawJson: String): ShortsAudioPivot? {
    if (rawJson.isBlank()) return null
    val root = runCatching { JSONObject(rawJson) }.getOrNull() ?: return null

    val pageHeader = root.optJSONObject("header")?.optJSONObject("pageHeaderRenderer")
    val title = pageHeader?.optString("pageTitle")?.takeIf { it.isNotBlank() }
        ?: pageHeader?.optJSONObject("content")
            ?.optJSONObject("pageHeaderViewModel")
            ?.optJSONObject("title")
            ?.optJSONObject("dynamicTextViewModel")
            ?.optJSONObject("text")
            ?.optString("content")
            ?.takeIf { it.isNotBlank() }
        ?: return null

    val artist = firstHeaderArtist(pageHeader)
    val shorts = mutableListOf<ShortItem>()
    val seen = mutableSetOf<String>()
    // Walk only the payload sections that hold the grid (contents for params-based browses,
    // onResponseReceivedActions for continuations). Falling back to the whole root covers any
    // future shape without paying the cost of scanning multi-megabyte client config.
    collectAudioPivotShorts(root.opt("contents"), shorts, seen)
    collectAudioPivotShorts(root.opt("onResponseReceivedActions"), shorts, seen)
    if (shorts.isEmpty()) collectAudioPivotShorts(root, shorts, seen)
    val nextContinuation = findContinuationToken(root)

    // Keep returning the header even when the grid shape was unexpected: the sound label still
    // needs the real track, and the grid screen can fall back to an audio search on empty.
    return ShortsAudioPivot(
        title = title.trim(),
        artist = artist?.trim()?.takeIf { it.isNotBlank() },
        shorts = shorts,
        nextContinuation = nextContinuation
    )
}

/** Matches the pivot's Short-count metadata ("6.5K Shorts"), which is not an artist. */
private val AUDIO_COUNT_REGEX = Regex("""^\d[\d.,]*\s*[KMB]?\s+Shorts?$""", RegexOption.IGNORE_CASE)

/** Both mobile and Android grid entries use this entity-id prefix for one Short. */
private const val SHORT_ENTITY_PREFIX = "shorts-shelf-item-"

/** Strips the ", 1.8M views - play Short" suffix YouTube appends to a lockup's accessibility label. */
private val SHORT_ACCESSIBILITY_SUFFIX = Regex(
    """,\s*[\d.,]+\s*(?:[KMB]|million|thousand|billion)?\s*views?\s*-\s*play\s+Short$""",
    RegexOption.IGNORE_CASE
)

/**
 * Captures the view-count in a lockup's accessibility label, e.g. for
 * "Mood: Dance mode ON #youtube, 1.8M views - play Short" it yields
 * ("1.8", "M") for the number and unit.
 */
private val SHORT_VIEWS_REGEX = Regex(
    """,\s*([\d.,]+)\s*([KMB]?|million|thousand|billion)\s*views?""",
    RegexOption.IGNORE_CASE
)

private fun firstHeaderArtist(pageHeader: JSONObject?): String? {
    // The metadata container sits directly under pageHeaderViewModel on mobile/web, but the
    // Android client nests it under elementRenderer -> newElement -> model -> youtubeModel ->
    // viewModel -> pageHeaderViewModel. Finding the container generically covers both shapes.
    val metadata = findFirstObject(pageHeader, "contentMetadataViewModel") ?: return null
    val rows = metadata.optJSONArray("metadataRows") ?: return null

    // The artist is the avatar stack's label ("CHAERYEONG"). Plain text parts are usually just
    // the Short count ("6.5K Shorts"), which must never be shown as the artist.
    for (rowIndex in 0 until rows.length()) {
        val parts = rows.optJSONObject(rowIndex)?.optJSONArray("metadataParts") ?: continue
        for (partIndex in 0 until parts.length()) {
            val avatarText = parts.optJSONObject(partIndex)
                ?.optJSONObject("avatarStack")
                ?.optJSONObject("avatarStackViewModel")
                ?.optJSONObject("text")
                ?.optString("content")
                ?.takeIf { it.isNotBlank() }
            if (avatarText != null) return avatarText
        }
    }

    for (rowIndex in 0 until rows.length()) {
        val parts = rows.optJSONObject(rowIndex)?.optJSONArray("metadataParts") ?: continue
        for (partIndex in 0 until parts.length()) {
            val text = parts.optJSONObject(partIndex)
                ?.optJSONObject("text")
                ?.optString("content")
                ?.takeIf { it.isNotBlank() && !AUDIO_COUNT_REGEX.matches(it.trim()) }
            if (text != null) return text
        }
    }
    return null
}

/** Depth-first lookup for the first object stored under [key], regardless of nesting shape. */
private fun findFirstObject(node: Any?, key: String): JSONObject? {
    when (node) {
        is JSONObject -> {
            node.optJSONObject(key)?.let { return it }
            val keys = node.keys()
            while (keys.hasNext()) {
                findFirstObject(node.get(keys.next()), key)?.let { return it }
            }
        }
        is JSONArray -> {
            for (index in 0 until node.length()) {
                findFirstObject(node.opt(index), key)?.let { return it }
            }
        }
    }
    return null
}

/**
 * Collects Shorts using this audio from either grid shape:
 *  - mobile/web `shortsLockupViewModel`
 *  - Android `pivotItem`
 *
 * Both end up as an object carrying an `entityId` of `shorts-shelf-item-<videoId>` plus an
 * `onTap` reel endpoint, so matching on that instead of the wrapper key survives shape changes.
 */
private fun collectAudioPivotShorts(
    node: Any?,
    out: MutableList<ShortItem>,
    seen: MutableSet<String>
) {
    when (node) {
        is JSONObject -> {
            val entityId = node.optString("entityId")
            val endpoint = node.optJSONObject("onTap")
                ?.optJSONObject("innertubeCommand")
                ?.optJSONObject("reelWatchEndpoint")
            val isShortEntry = endpoint != null && (
                entityId.startsWith(SHORT_ENTITY_PREFIX) ||
                    (node.has("accessibilityText") && node.has("thumbnailViewModel"))
                )
            if (isShortEntry) {
                val videoId = endpoint?.optString("videoId").orEmpty()
                if (VIDEO_ID_REGEX.matches(videoId) && seen.add(videoId)) {
                    val accessibility = node.optString("accessibilityText").orEmpty()
                    val shortTitle = accessibility
                        .replace(SHORT_ACCESSIBILITY_SUFFIX, "")
                        .trim()
                        .ifBlank { "Short" }
                    val overlayViews = (
            node.optJSONObject("overlayMetadata")
                ?.optJSONObject("secondaryText")
                ?.optString("content")
                ?.trim()
                ?.takeIf { it.isNotBlank() }
            ?: overlayViewsFromAccessibility(accessibility)
            )
                    out.add(
                        ShortItem(
                            id = videoId,
                            title = shortTitle,
                            channelTitle = "",
                            isShortForm = true,
                            overlayViews = overlayViews
                        )
                    )
                }
            }
            val keys = node.keys()
            while (keys.hasNext()) {
                collectAudioPivotShorts(node.get(keys.next()), out, seen)
            }
        }
        is JSONArray -> {
            for (index in 0 until node.length()) {
                collectAudioPivotShorts(node.opt(index), out, seen)
            }
        }
    }
}

/**
 * Pulls the "1.8M views" overlay text out of a lockup's accessibility label
 * (e.g. "Mood: Dance mode ON #youtube, 1.8M views - play Short").
 */
private fun overlayViewsFromAccessibility(accessibility: String): String? {
    val match = SHORT_VIEWS_REGEX.find(accessibility) ?: return null
    val number = match.groupValues[1].trim()
    val unit = match.groupValues[2].trim().uppercase()
    val normalized = if (unit.isNotBlank()) "$number$unit" else number
    return normalized.takeIf { it.isNotBlank() }
}

private fun findContinuationToken(node: Any?): String? {
    when (node) {
        is JSONObject -> {
            val token = node.optJSONObject("continuationCommand")
                ?.optString("token")
                ?.takeIf { it.isNotBlank() }
            if (token != null) return token
            // Newer responses wrap the token in a "continuations" list whose entry carries a
            // "nextContinuationData" object holding the token under "continuation".
            val continuations = node.optJSONArray("continuations")
            if (continuations != null) {
                for (index in 0 until continuations.length()) {
                    val next = continuations.optJSONObject(index)?.optJSONObject("nextContinuationData")
                    next?.optString("continuation")?.takeIf { it.isNotBlank() }?.let { return it }
                }
            }
            val keys = node.keys()
            while (keys.hasNext()) {
                findContinuationToken(node.get(keys.next()))?.let { return it }
            }
        }
        is JSONArray -> {
            for (index in 0 until node.length()) {
                findContinuationToken(node.opt(index))?.let { return it }
            }
        }
    }
    return null
}

/** Returns the index of the `}` that closes the object starting at [start], ignoring strings. */
private fun findMatchingBrace(text: String, start: Int): Int? {
    var depth = 0
    var inString = false
    var escaped = false
    for (index in start until text.length) {
        val char = text[index]
        if (inString) {
            when {
                escaped -> escaped = false
                char == '\\' -> escaped = true
                char == '"' -> inString = false
            }
            continue
        }
        when (char) {
            '"' -> inString = true
            '{' -> depth += 1
            '}' -> {
                depth -= 1
                if (depth == 0) return index
            }
        }
    }
    return null
}

private fun decodeUrlComponent(value: String): String =
    runCatching { URLDecoder.decode(value, "UTF-8") }.getOrDefault(value)

/**
 * Converts the `\xNN`/`\uNNNN`/`\/` escapes YouTube uses in embedded JS strings back to plain
 * text so the pivot URL can be matched with a normal JSON-style regex.
 */
private fun unescapeJavaScriptString(value: String): String {
    if (!value.contains("\\x") && !value.contains("\\/")) return value
    val out = StringBuilder(value.length)
    var index = 0
    while (index < value.length) {
        val char = value[index]
        if (char == '\\' && index + 1 < value.length) {
            when (val next = value[index + 1]) {
                'x' -> {
                    val code = value.substringOrNull(index + 2, index + 4)?.toIntOrNull(16)
                    if (code != null) {
                        out.append(code.toChar())
                        index += 4
                        continue
                    }
                }
                'u' -> {
                    val code = value.substringOrNull(index + 2, index + 6)?.toIntOrNull(16)
                    if (code != null) {
                        out.append(code.toChar())
                        index += 6
                        continue
                    }
                }
                '/', '\\', '"', '\'' -> {
                    out.append(next)
                    index += 2
                    continue
                }
                'n' -> {
                    out.append('\n')
                    index += 2
                    continue
                }
                't' -> {
                    out.append('\t')
                    index += 2
                    continue
                }
            }
        }
        out.append(char)
        index += 1
    }
    return out.toString()
}

private fun String.substringOrNull(start: Int, end: Int): String? =
    if (start >= 0 && end <= length && start < end) substring(start, end) else null

package io.tehred5pade.frontporch.auto

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * The video the user currently has open in Front Porch.
 *
 * [PlaybackSessionHolder] only covers the offline and WebView players, so the main online
 * ExoPlayer path cannot be discovered from the car process by reading it. MainActivity
 * publishes the active video here instead, and the Car App Library screen follows this
 * flow to put the same video on the head unit.
 */
data class CarVideoInfo(
    val videoId: String,
    val title: String,
    val channelName: String,
    val startAtMs: Long = 0L,
    val isPodcast: Boolean = false,
    val localVideoPath: String? = null,
    val mediaUrl: String? = null,
    val description: String? = null,
    val isCarInitiated: Boolean = false
)

object CarVideoBridge {

    private const val PREFS_NAME = "car_video_bridge"
    private const val KEY_ID = "video_id"
    private const val KEY_TITLE = "title"
    private const val KEY_CHANNEL = "channel"
    private const val KEY_START = "start_at_ms"
    private const val KEY_PODCAST = "is_podcast"
    private const val KEY_LOCAL = "local_path"
    private const val KEY_MEDIA = "media_url"
    private const val KEY_DESCRIPTION = "description"
    private const val KEY_CAR_INITIATED = "is_car_initiated"

    private val _current = MutableStateFlow<CarVideoInfo?>(null)
    val current: StateFlow<CarVideoInfo?> = _current.asStateFlow()

    /**
     * Set by MainActivity. The car screen calls this before it starts its own player so the
     * phone does not keep playing the same audio underneath the head-unit stream.
     */
    @Volatile
    var onPausePhonePlayback: (() -> Unit)? = null

    fun publish(context: Context?, info: CarVideoInfo?) {
        _current.value = info
        if (context != null && info != null && !info.isPodcast && info.videoId.isNotBlank()) {
            persist(context.applicationContext, info)
        }
    }

    /** Last video published, used so the car can offer "Resume last" without the app open. */
    fun lastKnown(context: Context): CarVideoInfo? {
        val prefs = prefs(context.applicationContext)
        val videoId = prefs.getString(KEY_ID, null)?.takeIf { it.isNotBlank() } ?: return null
        return CarVideoInfo(
            videoId = videoId,
            title = prefs.getString(KEY_TITLE, "").orEmpty(),
            channelName = prefs.getString(KEY_CHANNEL, "").orEmpty(),
            startAtMs = prefs.getLong(KEY_START, 0L),
            isPodcast = prefs.getBoolean(KEY_PODCAST, false),
            localVideoPath = prefs.getString(KEY_LOCAL, null),
            mediaUrl = prefs.getString(KEY_MEDIA, null),
            description = prefs.getString(KEY_DESCRIPTION, null),
            isCarInitiated = prefs.getBoolean(KEY_CAR_INITIATED, false)
        )
    }

    fun clearLast(context: Context) {
        prefs(context.applicationContext).edit().clear().apply()
        _current.value = null
    }

    private fun persist(context: Context, info: CarVideoInfo) {
        prefs(context).edit()
            .putString(KEY_ID, info.videoId)
            .putString(KEY_TITLE, info.title)
            .putString(KEY_CHANNEL, info.channelName)
            .putLong(KEY_START, info.startAtMs)
            .putBoolean(KEY_PODCAST, info.isPodcast)
            .putString(KEY_LOCAL, info.localVideoPath)
            .putString(KEY_MEDIA, info.mediaUrl)
            .putString(KEY_DESCRIPTION, info.description)
            .putBoolean(KEY_CAR_INITIATED, info.isCarInitiated)
            .apply()
    }

    private fun prefs(context: Context): SharedPreferences =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
}

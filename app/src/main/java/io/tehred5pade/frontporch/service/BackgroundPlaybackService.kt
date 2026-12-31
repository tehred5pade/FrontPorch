package io.tehred5pade.frontporch.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import androidx.core.content.ContextCompat
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.util.Log
import android.view.View
import android.widget.RemoteViews
import android.support.v4.media.MediaMetadataCompat
import android.support.v4.media.session.MediaSessionCompat
import android.support.v4.media.session.PlaybackStateCompat
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.media.session.MediaButtonReceiver
import io.tehred5pade.frontporch.MainActivity
import io.tehred5pade.frontporch.R
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import io.tehred5pade.frontporch.FrontPorchApp
import io.tehred5pade.frontporch.data.prefs.SongFeedback
import io.tehred5pade.frontporch.data.prefs.UserSettingsRepository
import io.tehred5pade.frontporch.ui.theme.AppBackgroundTheme
import io.tehred5pade.frontporch.ui.theme.AppHighlightColor
import io.tehred5pade.frontporch.ui.theme.ThemePreferences
import io.tehred5pade.frontporch.util.isTvDevice
import kotlin.math.roundToInt
import okhttp3.Request

class BackgroundPlaybackService : Service() {

    companion object {
        // v5: fresh LOW-importance channel (v4 was HIGH). A channel's importance is
        // locked at first creation, so bumping the id is the only way to fix a
        // channel the user disabled while debugging the broken notification.
        const val CHANNEL_ID = "frontporch_media_playback_v5"
        const val NOTIFICATION_ID = 4102
        const val ACTION_PREV = "io.tehred5pade.frontporch.ACTION_PREV"
        const val ACTION_REWIND_10 = "io.tehred5pade.frontporch.ACTION_REWIND_10"
        const val ACTION_TOGGLE_PLAY = "io.tehred5pade.frontporch.ACTION_TOGGLE_PLAY"
        const val ACTION_FORWARD_10 = "io.tehred5pade.frontporch.ACTION_FORWARD_10"
        const val ACTION_NEXT = "io.tehred5pade.frontporch.ACTION_NEXT"
        const val ACTION_LIKE = "io.tehred5pade.frontporch.ACTION_LIKE"
        const val ACTION_DISLIKE = "io.tehred5pade.frontporch.ACTION_DISLIKE"
        const val ACTION_STOP = "io.tehred5pade.frontporch.ACTION_STOP"
    }

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    // Read fresh on every notification build so a highlight-color change in
    // Settings repaints the progress bar without waiting for a track change.
    private val themePrefs by lazy { ThemePreferences(applicationContext) }
    private lateinit var mediaSession: MediaSessionCompat

    private var cachedArtworkVideoId: String? = null
    private var cachedArtworkBitmap: Bitmap? = null

    // Derived from cachedArtworkBitmap for the frosted notification backdrop;
    // keyed by video + light/dark because the scrim baked into it depends on both.
    private var cachedBlurVideoId: String? = null
    private var cachedBlurNight: Boolean? = null
    private var cachedBlurBitmap: Bitmap? = null

    /** True once startForeground has succeeded; later updates go through notify(). */
    private var foregroundStarted = false

    /**
     * Everything visible in the notification that can change while the video stays
     * the same. Comparing only videoId + isPlaying (as before) left Prev/Next
     * frozen as Rewind/Forward, because hasPrevious/hasNext arrive via
     * updateProgress() after attach and never triggered a repost.
     */
    private data class PostedSnapshot(
        val videoId: String,
        val title: String,
        val channelName: String,
        val isPlaying: Boolean,
        val positionSec: Long,
        val durationSec: Long,
        val hasPrevious: Boolean,
        val hasNext: Boolean,
        val artwork: Bitmap?,
        val kind: PlaybackSessionHolder.PlaybackKind,
        val isLiked: Boolean,
        val isDisliked: Boolean,
        val highlight: AppHighlightColor
    )

    private var lastPosted: PostedSnapshot? = null

    private var lastSessionActions: Long = -1L

    private val isTvDevice by lazy { applicationContext.isTvDevice() }

    private fun snapshotOf(meta: PlaybackSessionHolder.NowPlayingMeta, artwork: Bitmap?) =
        PostedSnapshot(
            meta.videoId, meta.title, meta.channelName, meta.isPlaying,
            // Android TV does not display the notification progress bar; skipping 1 Hz
            // RemoteViews/bitmap rebuilds avoids unnecessary main-thread allocations during playback.
            if (isTvDevice) 0L else meta.positionMs / 1_000L,
            meta.durationMs / 1_000L,
            meta.hasPrevious, meta.hasNext, artwork,
            meta.kind, meta.isLiked, meta.isDisliked,
            themePrefs.getHighlightColor()
        )

    private fun formatPlaybackTime(ms: Long): String {
        val totalSec = ms.coerceAtLeast(0L) / 1_000L
        val hours = totalSec / 3_600L
        val minutes = (totalSec % 3_600L) / 60L
        val seconds = totalSec % 60L
        return if (hours > 0) {
            "%d:%02d:%02d".format(java.util.Locale.US, hours, minutes, seconds)
        } else {
            "%d:%02d".format(java.util.Locale.US, minutes, seconds)
        }
    }

    private lateinit var audioManager: AudioManager
    private var audioFocusRequest: AudioFocusRequest? = null
    private var audioFocusGranted = false

    // Keeps the CPU (and media decoding) alive while something is playing. Without this the
    // device dozes roughly 30s after the screen turns off, which stalls Chromium/ExoPlayer's
    // decoder and silently cuts audio — the reported Bluetooth-headphone and Android Auto
    // symptom. It is tied to playback, not to the notification, so pausing releases it.
    private var playbackWakeLock: PowerManager.WakeLock? = null

    private val audioFocusListener = AudioManager.OnAudioFocusChangeListener { focusChange ->
        when (focusChange) {
            // Never pause the video on focus loss. Chromium requests its own focus
            // for the <video> track, so pausing here stopped playback mid-video and
            // it never resumed. Keep the player running; only adjust volume.
            AudioManager.AUDIOFOCUS_LOSS,
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> {
                audioFocusGranted = false
                restorePlaybackVolume()
            }

            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK -> {
                PlaybackSessionHolder.activeWebView?.evaluateJavascript(
                    "(function(){ var v=document.querySelector('video'); if(v) v.volume = 0.25; })();",
                    null
                )
                PlaybackSessionHolder.activeExoPlayer?.volume = 0.25f
            }

            AudioManager.AUDIOFOCUS_GAIN -> {
                audioFocusGranted = true
                restorePlaybackVolume()
            }
        }
    }

    private fun restorePlaybackVolume() {
        PlaybackSessionHolder.activeWebView?.evaluateJavascript(
            PlaybackSessionHolder.ENSURE_AUDIO_JS,
            null
        )
        PlaybackSessionHolder.activeExoPlayer?.volume = 1.0f
    }

    private fun requestMediaAudioFocus(): Boolean {
        // ExoPlayer (configured with setAudioAttributes handleAudioFocus=true) and Chromium
        // manage audio focus for media playback natively. Requesting focus manually here
        // steals focus from the active player and causes ExoPlayer/WebView to immediately pause.
        if (PlaybackSessionHolder.activeExoPlayer != null || PlaybackSessionHolder.activeWebView != null) return true
        if (audioFocusGranted) return true
        if (!::audioManager.isInitialized) {
            audioManager = getSystemService(AudioManager::class.java)
        }
        val granted = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val attrs = AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_MOVIE)
                .build()
            val req = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
                .setAudioAttributes(attrs)
                .setOnAudioFocusChangeListener(audioFocusListener)
                .build()
            audioFocusRequest = req
            audioManager.requestAudioFocus(req) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        } else {
            @Suppress("DEPRECATION")
            audioManager.requestAudioFocus(
                audioFocusListener,
                AudioManager.STREAM_MUSIC,
                AudioManager.AUDIOFOCUS_GAIN
            ) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        }
        audioFocusGranted = granted
        return granted
    }

    override fun onCreate() {
        super.onCreate()
        ensureNotificationChannel()
        PlaybackSessionHolder.onRequestAudioFocus = { requestMediaAudioFocus() }
        requestMediaAudioFocus()

        mediaSession = MediaSessionCompat(this, "FrontPorchMediaSession").apply {
            setCallback(object : MediaSessionCompat.Callback() {
                override fun onPlay() {
                    requestMediaAudioFocus()
                    PlaybackSessionHolder.setPlaying(true)
                }

                override fun onPause() {
                    PlaybackSessionHolder.setPlaying(false)
                }

                override fun onSeekTo(pos: Long) {
                    PlaybackSessionHolder.seekTo(pos)
                }

                override fun onSkipToPrevious() {
                    Log.d("FP_PLAYBACK", "session onSkipToPrevious meta=${PlaybackSessionHolder.nowPlaying.value?.videoId} handler=${PlaybackSessionHolder.onSkipPrevious != null}")
                    // Never gate on the hasPrevious snapshot: while the screen is
                    // locked that snapshot can lag the real queue, which turned
                    // Prev/Next into a 10s seek until recomposition on unlock.
                    // The registered handler decides what a queue boundary means;
                    // the seek fallback only applies when no handler is registered.
                    val handler = PlaybackSessionHolder.onSkipPrevious
                    if (handler != null) {
                        handler.invoke()
                    } else {
                        PlaybackSessionHolder.seekRelative(-10_000L)
                    }
                }

                override fun onSkipToNext() {
                    Log.d("FP_PLAYBACK", "session onSkipToNext meta=${PlaybackSessionHolder.nowPlaying.value?.videoId} hasNext=${PlaybackSessionHolder.nowPlaying.value?.hasNext} handler=${PlaybackSessionHolder.onSkipNext != null}")
                    val handler = PlaybackSessionHolder.onSkipNext
                    if (handler != null) {
                        handler.invoke()
                    } else {
                        PlaybackSessionHolder.seekRelative(10_000L)
                    }
                }

                override fun onRewind() {
                    PlaybackSessionHolder.seekRelative(-10_000L)
                }

                override fun onFastForward() {
                    PlaybackSessionHolder.seekRelative(10_000L)
                }

                override fun onStop() {
                    PlaybackSessionHolder.stopFromExternal()
                    releasePlaybackWakeLock()
                    stopForegroundAndSelf()
                }

            })
            isActive = true
        }

        serviceScope.launch {
            PlaybackSessionHolder.nowPlaying.collect { meta ->
                if (meta == null) {
                    lastPosted = null
                    foregroundStarted = false
                    releasePlaybackWakeLock()
                    stopForegroundAndSelf()
                } else {
                    // Hold the CPU awake for the entire active playback session so track
                    // transitions, background stream resolution, and AI radio refills don't
                    // freeze when the screen is off or app is in background.
                    acquirePlaybackWakeLock()
                    if (cachedArtworkVideoId != meta.videoId) {
                        cachedArtworkVideoId = meta.videoId
                        cachedArtworkBitmap = null
                        loadArtworkAsync(meta)
                    }
                    syncMediaSession(meta, cachedArtworkBitmap)

                    // Repost when anything in the notification changes (track, play/pause
                    // icon, Prev/Next availability, artwork), not just on track change.
                    val snapshot = snapshotOf(meta, cachedArtworkBitmap)
                    if (!foregroundStarted || snapshot != lastPosted) {
                        postOrUpdateNotification(meta, cachedArtworkBitmap, snapshot)
                    }
                }
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        MediaButtonReceiver.handleIntent(mediaSession, intent)

        // startForegroundService() contract: startForeground must be called promptly
        // (within a few seconds) or the system throws
        // ForegroundServiceDidNotStartInTimeException and kills the process. Post
        // synchronously here instead of relying on the collector coroutine below,
        // which is only guaranteed to run on its next emission. If nowPlaying is
        // momentarily null (service recreated by an action), post a placeholder;
        // the collector stops the service if playback really is gone.
        if (intent?.action != ACTION_STOP && !foregroundStarted) {
            val meta = PlaybackSessionHolder.nowPlaying.value
            if (meta != null) {
                syncMediaSession(meta, cachedArtworkBitmap)
                postOrUpdateNotification(meta, cachedArtworkBitmap)
            } else {
                postOrUpdateNotification(
                    PlaybackSessionHolder.NowPlayingMeta(
                        videoId = "",
                        title = "Front Porch",
                        channelName = "Starting playback",
                        isPlaying = true
                    ),
                    null
                )
            }
        }

        when (intent?.action) {
            ACTION_PREV -> PlaybackSessionHolder.onSkipPrevious?.invoke()
            ACTION_REWIND_10 -> PlaybackSessionHolder.seekRelative(-10_000L)
            ACTION_TOGGLE_PLAY -> PlaybackSessionHolder.togglePlayPause()
            ACTION_FORWARD_10 -> PlaybackSessionHolder.seekRelative(10_000L)
            ACTION_NEXT -> PlaybackSessionHolder.onSkipNext?.invoke()
            ACTION_LIKE -> toggleFeedback(like = true)
            ACTION_DISLIKE -> toggleFeedback(like = false)
            ACTION_STOP -> {
                PlaybackSessionHolder.stopFromExternal()
                releasePlaybackWakeLock()
                stopForegroundAndSelf()
                return START_NOT_STICKY
            }
            else -> {
                PlaybackSessionHolder.nowPlaying.value?.let { meta ->
                    syncMediaSession(meta, cachedArtworkBitmap)
                    postOrUpdateNotification(meta, cachedArtworkBitmap)
                }
            }
        }
        return START_STICKY
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        if (PlaybackSessionHolder.nowPlaying.value == null) {
            releasePlaybackWakeLock()
            stopForegroundAndSelf()
        }
        super.onTaskRemoved(rootIntent)
    }

    override fun onDestroy() {
        foregroundStarted = false
        lastPosted = null
        mediaSession.isActive = false
        mediaSession.release()
        releasePlaybackWakeLock()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            audioFocusRequest?.let { request ->
                if (::audioManager.isInitialized) {
                    audioManager.abandonAudioFocusRequest(request)
                }
            }
        } else {
            @Suppress("DEPRECATION")
            if (::audioManager.isInitialized) {
                audioManager.abandonAudioFocus(audioFocusListener)
            }
        }
        audioFocusGranted = false
        PlaybackSessionHolder.onRequestAudioFocus = null
        serviceScope.cancel()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun loadArtworkAsync(meta: PlaybackSessionHolder.NowPlayingMeta) {
        serviceScope.launch(Dispatchers.IO) {
            val app = application as? FrontPorchApp
            val bmp = runCatching {
                val req = Request.Builder()
                    .url("https://i.ytimg.com/vi/${meta.videoId}/hqdefault.jpg")
                    .build()
                val client = app?.okHttpClient ?: return@runCatching null
                client.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) return@use null
                    resp.body?.byteStream()?.use { stream -> BitmapFactory.decodeStream(stream) }
                }
            }.getOrNull()

            if (bmp != null && cachedArtworkVideoId == meta.videoId) {
                withContext(Dispatchers.Main.immediate) {
                    cachedArtworkBitmap = bmp
                    PlaybackSessionHolder.nowPlaying.value?.let { latest ->
                        syncMediaSession(latest, bmp)
                        postOrUpdateNotification(latest, bmp)
                    }
                }
            }
        }
    }

    private fun syncMediaSession(
        meta: PlaybackSessionHolder.NowPlayingMeta,
        artwork: Bitmap?
    ) {
        // System UI only renders/animates the media scrubber when duration is positive.
        val safeDurationMs = if (meta.durationMs > 0L) meta.durationMs else 1_000L
        val metadataBuilder = MediaMetadataCompat.Builder()
            .putString(MediaMetadataCompat.METADATA_KEY_MEDIA_ID, meta.videoId)
            .putString(MediaMetadataCompat.METADATA_KEY_TITLE, meta.title.ifBlank { "Playing video" })
            .putString(MediaMetadataCompat.METADATA_KEY_DISPLAY_TITLE, meta.title.ifBlank { "Playing video" })
            .putString(MediaMetadataCompat.METADATA_KEY_ARTIST, meta.channelName)
            .putString(MediaMetadataCompat.METADATA_KEY_DISPLAY_SUBTITLE, meta.channelName)
            .putLong(MediaMetadataCompat.METADATA_KEY_DURATION, safeDurationMs)

        if (artwork != null) {
            metadataBuilder.putBitmap(MediaMetadataCompat.METADATA_KEY_ALBUM_ART, artwork)
            metadataBuilder.putBitmap(MediaMetadataCompat.METADATA_KEY_DISPLAY_ICON, artwork)
        }
        mediaSession.setMetadata(metadataBuilder.build())

        var actions = PlaybackStateCompat.ACTION_PLAY or
            PlaybackStateCompat.ACTION_PAUSE or
            PlaybackStateCompat.ACTION_PLAY_PAUSE or
            PlaybackStateCompat.ACTION_SEEK_TO or
            PlaybackStateCompat.ACTION_REWIND or
            PlaybackStateCompat.ACTION_FAST_FORWARD or
            PlaybackStateCompat.ACTION_STOP

        if (meta.hasPrevious) actions = actions or PlaybackStateCompat.ACTION_SKIP_TO_PREVIOUS
        if (meta.hasNext) actions = actions or PlaybackStateCompat.ACTION_SKIP_TO_NEXT
        if (actions != lastSessionActions) {
            lastSessionActions = actions
            Log.d("FP_PLAYBACK", "session actions=$actions prev=${meta.hasPrevious} next=${meta.hasNext} id=${meta.videoId}")
        }

        val state = if (meta.isPlaying) PlaybackStateCompat.STATE_PLAYING else PlaybackStateCompat.STATE_PAUSED
        val stateBuilder = PlaybackStateCompat.Builder()
            .setActions(actions)
            .setState(state, meta.positionMs, if (meta.isPlaying) 1.0f else 0.0f)

        mediaSession.setPlaybackState(stateBuilder.build())
    }

    /**
     * First call goes through startForeground (which also posts the notification);
     * later updates use NotificationManager.notify() on the same id, like
     * DownloadForegroundService. Re-calling startForeground on every progress
     * tick is a needless binder round trip, and posting a second notify() right
     * after startForeground (the old code) just posted the same notification twice.
     */
    private fun postOrUpdateNotification(
        meta: PlaybackSessionHolder.NowPlayingMeta,
        artwork: Bitmap?,
        snapshot: PostedSnapshot = snapshotOf(meta, artwork)
    ) {
        val notification = buildMediaNotification(meta, artwork)
        try {
            if (!foregroundStarted) {
                ServiceCompat.startForeground(
                    this,
                    NOTIFICATION_ID,
                    notification,
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                        ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
                    } else {
                        0
                    }
                )
                foregroundStarted = true
            } else {
                getSystemService(NotificationManager::class.java)?.notify(NOTIFICATION_ID, notification)
            }
            lastPosted = snapshot
        } catch (e: Exception) {
            Log.e("BackgroundPlaybackService", "Failed to post media notification", e)
        }
    }

    private fun buildMediaNotification(
        meta: PlaybackSessionHolder.NowPlayingMeta,
        artwork: Bitmap?
    ): Notification {
        val openAppIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java).apply {
                // NEW_TASK is required for activity intents sent from a Service context.
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or
                    Intent.FLAG_ACTIVITY_SINGLE_TOP or
                    Intent.FLAG_ACTIVITY_CLEAR_TOP
                putExtra("resume_video_id", meta.videoId)
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val builder = NotificationCompat.Builder(this, CHANNEL_ID)
            // Monochrome vector stat icon. This used to be R.mipmap.ic_launcher,
            // which resolves to the adaptive-icon XML on API 26+: invalid as a
            // small icon, so the notification rendered blank or was dropped.
            .setSmallIcon(R.drawable.ic_stat_frontporch)
            // No thumbnail on notifications.
            .setLargeIcon(null as Bitmap?)
            .setContentTitle(meta.title.ifBlank { "Playing video" })
            .setContentText(meta.channelName)
            .setContentIntent(openAppIntent)
            .setDeleteIntent(servicePendingIntent(ACTION_STOP, 99))
            .setOngoing(meta.isPlaying)
            .setOnlyAlertOnce(true)
            .setShowWhen(false)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setCategory(NotificationCompat.CATEGORY_TRANSPORT)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)

        if (meta.hasPrevious) {
            builder.addAction(R.drawable.ic_media_previous, "Previous", servicePendingIntent(ACTION_PREV, 101))
        }
        builder.addAction(R.drawable.ic_media_rewind, "Rewind", servicePendingIntent(ACTION_REWIND_10, 102))
        val playPauseIcon = if (meta.isPlaying) R.drawable.ic_media_pause else R.drawable.ic_media_play
        val playPauseLabel = if (meta.isPlaying) "Pause" else "Play"
        builder.addAction(playPauseIcon, playPauseLabel, servicePendingIntent(ACTION_TOGGLE_PLAY, 103))
        builder.addAction(R.drawable.ic_media_forward, "Fast Forward", servicePendingIntent(ACTION_FORWARD_10, 104))
        if (meta.hasNext) {
            builder.addAction(R.drawable.ic_media_next, "Next", servicePendingIntent(ACTION_NEXT, 105))
        }

        // Collapsed-notification progress line (the expanded big-content view has
        // its own bar below). Indeterminate while the duration is still unknown.
        val durationSec = (meta.durationMs / 1_000L).toInt()
        val positionSec = (meta.positionMs / 1_000L).toInt()
        if (durationSec > 0) {
            builder.setProgress(durationSec, positionSec.coerceIn(0, durationSec), false)
        } else {
            builder.setProgress(100, 0, true)
        }

        // Show in the shade immediately instead of being deferred by the system
        // (the default for targetSdk 31+ foreground services).
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            builder.setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
        }

        // Deliberately NO MediaStyle: a MediaStyle notification (with or without a
        // session token — both verified on-device) is "promoted" by the system:
        // removed from the shade rows and shown only as a QS/quick-controls media
        // player. On this Samsung (QS media bar disabled) and on Android 17
        // builds with the known invisible-QS-player bug, that left the user with
        // no visible notification at all, even though NotificationManager held
        // the record (verified via dumpsys + screenshots on SM-S948U1). A plain
        // notification always renders in the shade; the still-active
        // MediaSessionCompat session continues to drive QS/lock-screen media
        // discovery, Bluetooth controls and Android Auto.
        //
        // Expanded controls are a custom RemoteViews layout rather than platform
        // actions: Samsung/AOSP render at most 3 plain actions inline, but the
        // per-kind rows need up to 7 buttons (music like/dislike included).
        val collapsedViews = buildExpandedRemoteViews(meta, artwork, isExpanded = false)
        val expandedViews = buildExpandedRemoteViews(meta, artwork, isExpanded = true)
        builder.setCustomContentView(collapsedViews)
        builder.setCustomBigContentView(expandedViews)

        builder.setLargeIcon(artwork)
        return builder.build()
    }

    /**
     * Per-kind controls:
     *  - VIDEO (single): rewind, play/pause, fast-forward; no artwork thumbnail.
     *  - VIDEO (playlist, i.e. a queue exists): previous, rewind, play/pause,
     *    fast-forward, next.
     *  - MUSIC: dislike, previous, rewind, play/pause, fast-forward, next, like.
     *  - PODCAST: previous, rewind, play/pause, fast-forward, next.
     * Previous/next slots hide when that direction has no track.
     */
    private fun buildExpandedRemoteViews(
        meta: PlaybackSessionHolder.NowPlayingMeta,
        artwork: Bitmap?,
        isExpanded: Boolean = true
    ): RemoteViews {
        val isSamsung = Build.MANUFACTURER.equals("samsung", ignoreCase = true)
        val layoutRes = when {
            isExpanded && isSamsung -> R.layout.notification_media_expanded_samsung
            isExpanded -> R.layout.notification_media_expanded
            isSamsung -> R.layout.notification_media_collapsed_samsung
            else -> R.layout.notification_media_collapsed
        }
        val views = RemoteViews(packageName, layoutRes)
        val night = (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES
        val bgRes = if (night) R.drawable.notification_frosted_bg else R.drawable.notification_frosted_bg_light
        views.setInt(R.id.media_root, "setBackgroundResource", bgRes)
        val titleColor = if (night) 0xFFFFFFFF.toInt() else 0xDE000000.toInt()
        val subtitleColor = if (night) 0xB3FFFFFF.toInt() else 0x8A000000.toInt()
        val iconTint = if (night) 0xFFFFFFFF.toInt() else 0xFF000000.toInt()
        val (likedColor, dislikedColor, unselectedColor) = feedbackColors()

        val isMusic = meta.kind == PlaybackSessionHolder.PlaybackKind.MUSIC
        val isPodcast = meta.kind == PlaybackSessionHolder.PlaybackKind.PODCAST
        val isVideo = !isMusic && !isPodcast

        if (isExpanded) {
            runCatching { views.setViewVisibility(R.id.text_container, View.VISIBLE) }
            views.setViewVisibility(R.id.expanded_title, View.VISIBLE)
            views.setViewVisibility(R.id.expanded_subtitle, View.VISIBLE)
            views.setTextViewText(
                R.id.expanded_title,
                meta.title.ifBlank { "Front Porch" }
            )
            views.setTextViewText(R.id.expanded_subtitle, meta.channelName)
            views.setTextColor(R.id.expanded_title, titleColor)
            views.setTextColor(R.id.expanded_subtitle, subtitleColor)
        } else {
            runCatching { views.setViewVisibility(R.id.text_container, View.GONE) }
            views.setViewVisibility(R.id.expanded_title, View.GONE)
            views.setViewVisibility(R.id.expanded_subtitle, View.GONE)
        }

        // Playback progress row (present in both collapsed and expanded views under controls)
        runCatching {
            val durationSec = (meta.durationMs / 1_000L).toInt()
            views.setViewVisibility(R.id.expanded_progress_row, View.VISIBLE)
            views.setTextViewText(R.id.expanded_elapsed, formatPlaybackTime(meta.positionMs))
            views.setTextColor(R.id.expanded_elapsed, subtitleColor)
            views.setTextViewText(
                R.id.expanded_remaining,
                if (durationSec > 0) "-" + formatPlaybackTime(meta.durationMs - meta.positionMs) else "--:--"
            )
            views.setTextColor(R.id.expanded_remaining, subtitleColor)
            views.setImageViewBitmap(
                R.id.expanded_progress,
                progressBitmap(meta, themePrefs.getHighlightColor())
            )
        }

        // Thumbnails and artwork backgrounds are hidden for all notifications.
        views.setViewVisibility(R.id.expanded_art, View.GONE)
        views.setViewVisibility(R.id.expanded_bg, View.GONE)

        // Dislike is ALWAYS GONE in notifications
        views.setViewVisibility(R.id.btn_dislike, View.GONE)

        // Previous / Next buttons:
        // - Single Video, Single Song, and Podcast: GONE.
        // - Video Playlist and Music Playlist/Radio: VISIBLE if hasPrevious / hasNext.
        val showPrev = meta.hasPrevious && (isMusic || isVideo)
        val showNext = meta.hasNext && (isMusic || isVideo)
        views.setViewVisibility(R.id.btn_prev, if (showPrev) View.VISIBLE else View.GONE)
        views.setViewVisibility(R.id.btn_next, if (showNext) View.VISIBLE else View.GONE)

        // Heart (Like) button:
        // ONLY VISIBLE for Music streams (both Music playlist/radio and Music single song).
        // GONE for YouTube video streams and podcasts.
        views.setViewVisibility(R.id.btn_like, if (isMusic) View.VISIBLE else View.GONE)

        views.setImageViewResource(
            R.id.btn_playpause,
            if (meta.isPlaying) R.drawable.ic_media_pause else R.drawable.ic_media_play
        )
        views.setContentDescription(
            R.id.btn_playpause,
            if (meta.isPlaying) "Pause" else "Play"
        )

        // Transport icons tinted for the current shade theme. Like/dislike use
        // the exact in-app tints (see feedbackColors) so the feedback state is
        // readable at a glance — the previous dim-vs-full alpha was not.
        views.setImageViewBitmap(R.id.btn_prev, createTintedBitmap(R.drawable.ic_media_previous, iconTint))
        views.setImageViewBitmap(R.id.btn_rew, createTintedBitmap(R.drawable.ic_media_rewind, iconTint))
        views.setImageViewBitmap(
            R.id.btn_playpause,
            createTintedBitmap(if (meta.isPlaying) R.drawable.ic_media_pause else R.drawable.ic_media_play, iconTint)
        )
        views.setImageViewBitmap(R.id.btn_ff, createTintedBitmap(R.drawable.ic_media_forward, iconTint))
        views.setImageViewBitmap(R.id.btn_next, createTintedBitmap(R.drawable.ic_media_next, iconTint))

        val likedTint = if (meta.isLiked) likedColor else unselectedColor
        val dislikedTint = if (meta.isDisliked) dislikedColor else unselectedColor
        views.setImageViewBitmap(R.id.btn_like, createTintedBitmap(R.drawable.ic_media_like, likedTint))
        views.setImageViewBitmap(R.id.btn_dislike, createTintedBitmap(R.drawable.ic_media_dislike, dislikedTint))

        val openAppIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or
                    Intent.FLAG_ACTIVITY_SINGLE_TOP or
                    Intent.FLAG_ACTIVITY_CLEAR_TOP
                putExtra("resume_video_id", meta.videoId)
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        views.setOnClickPendingIntent(R.id.media_root, openAppIntent)
        views.setOnClickPendingIntent(R.id.expanded_title, openAppIntent)
        views.setOnClickPendingIntent(R.id.expanded_subtitle, openAppIntent)

        views.setOnClickPendingIntent(R.id.btn_dislike, servicePendingIntent(ACTION_DISLIKE, 8))
        views.setOnClickPendingIntent(R.id.btn_prev, servicePendingIntent(ACTION_PREV, 1))
        views.setOnClickPendingIntent(R.id.btn_rew, servicePendingIntent(ACTION_REWIND_10, 2))
        views.setOnClickPendingIntent(R.id.btn_playpause, servicePendingIntent(ACTION_TOGGLE_PLAY, 3))
        views.setOnClickPendingIntent(R.id.btn_ff, servicePendingIntent(ACTION_FORWARD_10, 5))
        views.setOnClickPendingIntent(R.id.btn_next, servicePendingIntent(ACTION_NEXT, 4))
        views.setOnClickPendingIntent(R.id.btn_like, servicePendingIntent(ACTION_LIKE, 7))
        return views
    }

    private fun createTintedBitmap(drawableResId: Int, colorInt: Int): Bitmap {
        val drawable = ContextCompat.getDrawable(this, drawableResId)?.mutate()
            ?: return Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888)
        drawable.colorFilter = PorterDuffColorFilter(colorInt, PorterDuff.Mode.SRC_IN)
        val w = drawable.intrinsicWidth.coerceAtLeast(1)
        val h = drawable.intrinsicHeight.coerceAtLeast(1)
        val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        drawable.setBounds(0, 0, canvas.width, canvas.height)
        drawable.draw(canvas)
        return bitmap
    }

    /**
     * Blurred, scrimmed copy of the track artwork for the frosted notification
     * backdrop. Downscaling to a tiny bitmap and scaling back up with filtering
     * gives a smooth blur cheaply; the white/black scrim (by shade light/dark)
     * keeps the dark-on-light / light-on-dark text readable over any artwork.
     * Kept at 240px wide: it's a background blur, and RemoteViews bitmaps are
     * parceled to SystemUI, so smaller is safer.
     */
    private fun blurredBackground(
        meta: PlaybackSessionHolder.NowPlayingMeta,
        artwork: Bitmap?,
        night: Boolean
    ): Bitmap? {
        if (artwork == null || meta.videoId.isBlank()) return null
        cachedBlurBitmap?.let {
            if (cachedBlurVideoId == meta.videoId && cachedBlurNight == night) return it
        }
        val targetW = 240
        val targetH = (targetW.toFloat() * artwork.height / artwork.width)
            .roundToInt().coerceAtLeast(1)
        val smallW = 36
        val smallH = (smallW.toFloat() * artwork.height / artwork.width)
            .roundToInt().coerceAtLeast(1)
        val small = Bitmap.createScaledBitmap(artwork, smallW, smallH, true)
        val blurred = Bitmap.createScaledBitmap(small, targetW, targetH, true)
        val mutable = if (blurred.isMutable) blurred
            else blurred.copy(Bitmap.Config.ARGB_8888, true)
        Canvas(mutable).drawRect(
            0f, 0f, targetW.toFloat(), targetH.toFloat(),
            Paint().apply {
                color = if (night) {
                    android.graphics.Color.argb(150, 0, 0, 0)
                } else {
                    android.graphics.Color.argb(175, 255, 255, 255)
                }
            }
        )
        cachedBlurVideoId = meta.videoId
        cachedBlurNight = night
        cachedBlurBitmap = mutable
        return mutable
    }

    private fun accentColorArgb(highlight: AppHighlightColor): Int {
        val c = highlight.color
        return android.graphics.Color.rgb(
            (c.red * 255f).roundToInt(),
            (c.green * 255f).roundToInt(),
            (c.blue * 255f).roundToInt()
        )
    }

    private fun lightenColor(argb: Int, amount: Float): Int {
        fun lift(channel: Int) = channel + ((255 - channel) * amount).roundToInt()
        return android.graphics.Color.rgb(
            lift(android.graphics.Color.red(argb)),
            lift(android.graphics.Color.green(argb)),
            lift(android.graphics.Color.blue(argb))
        )
    }

    /**
     * The expanded notification's progress bar as a bitmap: grey track, lighter
     * tint up to the buffered position, solid user accent up to the playhead.
     * Unknown duration draws a static centered segment (a real indeterminate
     * animation isn't possible in RemoteViews, and duration normally lands
     * within the first second or two).
     */
    private fun progressBitmap(
        meta: PlaybackSessionHolder.NowPlayingMeta,
        highlight: AppHighlightColor
    ): Bitmap {
        val width = 720
        val height = 12
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val radius = height / 2f
        val accentArgb = accentColorArgb(highlight)
        val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = android.graphics.Color.argb(77, 128, 128, 128)
        }
        canvas.drawRoundRect(0f, 0f, width.toFloat(), height.toFloat(), radius, radius, trackPaint)

        val bufferedPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = lightenColor(accentArgb, 0.55f)
        }
        val durationMs = meta.durationMs
        if (durationMs > 0L) {
            val bufferedFrac = (meta.bufferedMs.toFloat() / durationMs).coerceIn(0f, 1f)
            val playedFrac = (meta.positionMs.toFloat() / durationMs).coerceIn(0f, 1f)
            if (bufferedFrac > playedFrac) {
                canvas.drawRoundRect(
                    0f, 0f, width * bufferedFrac, height.toFloat(),
                    radius, radius, bufferedPaint
                )
            }
            if (playedFrac > 0f) {
                val playedPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = accentArgb }
                canvas.drawRoundRect(
                    0f, 0f, width * playedFrac, height.toFloat(),
                    radius, radius, playedPaint
                )
            }
        } else {
            canvas.drawRoundRect(
                width * 0.38f, 0f, width * 0.62f, height.toFloat(),
                radius, radius, bufferedPaint
            )
        }
        return bitmap
    }

    /**
     * Like/dislike tints mirroring the in-app player exactly (PodcastPlayerOverlay):
     * liked = hardcoded heart red #FA243C, disliked = colorScheme.error, idle =
     * colorScheme.onSurfaceVariant. The app's colorSchemeFor() does not override
     * error, so it is the Material3 baseline (dark #FFB4AB / light #BA1A1A);
     * onSurfaceVariant comes from the active background palette in Theme.kt,
     * resolved through the same ThemePreferences the UI uses.
     */
    private fun feedbackColors(): Triple<Int, Int, Int> {
        val systemDark = (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES
        val theme = themePrefs
            .getBackgroundTheme()
            .resolved(systemDark)
        val unselected = when (theme) {
            AppBackgroundTheme.SOFT_IVORY -> 0xFF5C5143.toInt()
            AppBackgroundTheme.DARK -> 0xFFB8C1D6.toInt()
            AppBackgroundTheme.AMOLED -> 0xFFB0B5C0.toInt()
            else -> 0xFF434C63.toInt() // LIGHT; SYSTEM is resolved away above
        }
        val disliked = if (theme.isDark) 0xFFFFB4AB.toInt() else 0xFFBA1A1A.toInt()
        return Triple(0xFFFA243C.toInt(), disliked, unselected)
    }

    /**
     * Notification like/dislike, handled here rather than via MainActivity's
     * callbacks: those depend on composition state that doesn't refresh while
     * the activity is stopped, so the thumb tint stayed stale after a
     * notification tap. Reading the persisted settings fresh and updating the
     * holder directly makes the toggle + repaint deterministic in any state.
     * Mirrors the in-app semantics (repository setters clear the opposite set).
     */
    private fun toggleFeedback(like: Boolean) {
        val meta = PlaybackSessionHolder.nowPlaying.value ?: return
        if (meta.kind != PlaybackSessionHolder.PlaybackKind.MUSIC) return
        serviceScope.launch {
            try {
            val repository = UserSettingsRepository(applicationContext)
            val settings = repository.settingsFlow.first()
            val stillCurrent = PlaybackSessionHolder.nowPlaying.value?.videoId == meta.videoId
            if (like) {
                val nowLiked = !SongFeedback.isLiked(
                    settings.likedSongIds, meta.title, meta.channelName, meta.videoId
                )
                repository.setSongLiked(meta.title, meta.channelName, meta.videoId, nowLiked)
                if (stillCurrent) {
                    PlaybackSessionHolder.updateFeedbackState(
                        isLiked = nowLiked,
                        isDisliked = false
                    )
                }
            } else {
                val nowDisliked = !SongFeedback.isDisliked(
                    settings.dislikedSongIds, meta.title, meta.channelName, meta.videoId
                )
                repository.setSongDisliked(meta.title, meta.channelName, meta.videoId, nowDisliked)
                if (stillCurrent) {
                    PlaybackSessionHolder.updateFeedbackState(
                        isLiked = false,
                        isDisliked = nowDisliked
                    )
                }
            }
            } catch (e: Exception) {
                Log.e("BackgroundPlaybackService", "Feedback toggle failed", e)
            }
        }
    }

    private fun servicePendingIntent(action: String, requestCode: Int): PendingIntent {
        val intent = Intent(this, BackgroundPlaybackService::class.java).apply {
            this.action = action
        }
        return PendingIntent.getService(
            this,
            requestCode,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    private fun stopForegroundAndSelf() {
        foregroundStarted = false
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun acquirePlaybackWakeLock() {
        val lock = playbackWakeLock ?: run {
            val powerManager = getSystemService(Context.POWER_SERVICE) as? PowerManager
                ?: return
            powerManager.newWakeLock(
                PowerManager.PARTIAL_WAKE_LOCK,
                "FrontPorch:PlaybackWakeLock"
            ).apply {
                setReferenceCounted(false)
            }.also { playbackWakeLock = it }
        }
        if (!lock.isHeld) {
            // Safety timeout (30 mins) prevents indefinite battery drain if service stalls
            runCatching { lock.acquire(30 * 60 * 1000L) }
        }
    }

    private fun releasePlaybackWakeLock() {
        playbackWakeLock?.let { lock ->
            if (lock.isHeld) runCatching { lock.release() }
        }
        playbackWakeLock = null
    }

    private fun ensureNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            // LOW, like every other media notification: steady in the shade and on
            // the lock screen, no heads-up peek, no badge.
            val channel = NotificationChannel(
                CHANNEL_ID,
                "Media Playback Controls",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Lock screen and notification panel media player"
                setShowBadge(false)
                setSound(null, null)
            }
            getSystemService(NotificationManager::class.java)?.createNotificationChannel(channel)
        }
    }
}

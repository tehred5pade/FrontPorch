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
import io.tehred5pade.frontporch.ui.theme.ThemePreferences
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
    private lateinit var mediaSession: MediaSessionCompat

    private var cachedArtworkVideoId: String? = null
    private var cachedArtworkBitmap: Bitmap? = null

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
        val hasPrevious: Boolean,
        val hasNext: Boolean,
        val artwork: Bitmap?,
        val kind: PlaybackSessionHolder.PlaybackKind,
        val isLiked: Boolean,
        val isDisliked: Boolean
    )

    private var lastPosted: PostedSnapshot? = null

    private fun snapshotOf(meta: PlaybackSessionHolder.NowPlayingMeta, artwork: Bitmap?) =
        PostedSnapshot(
            meta.videoId, meta.title, meta.channelName, meta.isPlaying,
            meta.hasPrevious, meta.hasNext, artwork,
            meta.kind, meta.isLiked, meta.isDisliked
        )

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
                    if (PlaybackSessionHolder.nowPlaying.value?.hasPrevious == true) {
                        PlaybackSessionHolder.onSkipPrevious?.invoke()
                    } else {
                        PlaybackSessionHolder.seekRelative(-10_000L)
                    }
                }

                override fun onSkipToNext() {
                    if (PlaybackSessionHolder.nowPlaying.value?.hasNext == true) {
                        PlaybackSessionHolder.onSkipNext?.invoke()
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
                    PlaybackSessionHolder.stopAndReleaseAll()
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
                PlaybackSessionHolder.stopAndReleaseAll()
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
            // No thumbnail for videos; artwork is for music/podcast rows only.
            .setLargeIcon(
                if (meta.kind == PlaybackSessionHolder.PlaybackKind.VIDEO) null else artwork
            )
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
        builder.setCustomBigContentView(buildExpandedRemoteViews(meta, artwork))

        return builder.build()
    }

    /**
     * Per-kind expanded controls:
     *  - VIDEO (single): rewind, play/pause, fast-forward; no artwork thumbnail.
     *  - VIDEO (playlist, i.e. a queue exists): previous, rewind, play/pause,
     *    fast-forward, next.
     *  - MUSIC: dislike, previous, rewind, play/pause, fast-forward, next, like.
     *  - PODCAST: previous, rewind, play/pause, fast-forward, next.
     * Previous/next slots hide when that direction has no track.
     */
    private fun buildExpandedRemoteViews(
        meta: PlaybackSessionHolder.NowPlayingMeta,
        artwork: Bitmap?
    ): RemoteViews {
        // Samsung insets expanded custom content to the title column (after the
        // header icon), so a centered row lands ~28dp right of screen center
        // (measured on-device: Play slot center 818px vs screen 720px). The
        // Samsung layout variant compensates with negative start padding.
        val layoutRes = if (Build.MANUFACTURER.equals("samsung", ignoreCase = true)) {
            R.layout.notification_media_expanded_samsung
        } else {
            R.layout.notification_media_expanded
        }
        val views = RemoteViews(packageName, layoutRes)
        val night = (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES
        val titleColor = if (night) 0xFFFFFFFF.toInt() else 0xDE000000.toInt()
        val subtitleColor = if (night) 0xB3FFFFFF.toInt() else 0x8A000000.toInt()
        val iconTint = if (night) 0xFFFFFFFF.toInt() else 0xFF000000.toInt()
        val (likedColor, dislikedColor, unselectedColor) = feedbackColors()

        views.setTextViewText(
            R.id.expanded_title,
            meta.title.ifBlank { "Playing video" }
        )
        views.setTextViewText(R.id.expanded_subtitle, meta.channelName)
        views.setTextColor(R.id.expanded_title, titleColor)
        views.setTextColor(R.id.expanded_subtitle, subtitleColor)

        val showArtwork = meta.kind != PlaybackSessionHolder.PlaybackKind.VIDEO && artwork != null
        if (showArtwork) {
            views.setViewVisibility(R.id.expanded_art, View.VISIBLE)
            views.setImageViewBitmap(R.id.expanded_art, artwork)
        } else {
            views.setViewVisibility(R.id.expanded_art, View.GONE)
        }

        val isMusic = meta.kind == PlaybackSessionHolder.PlaybackKind.MUSIC
        views.setViewVisibility(R.id.btn_dislike, if (isMusic) View.VISIBLE else View.GONE)
        views.setViewVisibility(R.id.btn_like, if (isMusic) View.VISIBLE else View.GONE)
        views.setViewVisibility(R.id.btn_prev, if (meta.hasPrevious) View.VISIBLE else View.GONE)
        views.setViewVisibility(R.id.btn_next, if (meta.hasNext) View.VISIBLE else View.GONE)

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
        listOf(R.id.btn_prev, R.id.btn_rew, R.id.btn_ff, R.id.btn_next)
            .forEach { views.setInt(it, "setColorFilter", iconTint) }
        views.setInt(R.id.btn_playpause, "setColorFilter", iconTint)
        views.setInt(
            R.id.btn_like,
            "setColorFilter",
            if (meta.isLiked) likedColor else unselectedColor
        )
        views.setInt(
            R.id.btn_dislike,
            "setColorFilter",
            if (meta.isDisliked) dislikedColor else unselectedColor
        )

        views.setOnClickPendingIntent(R.id.btn_dislike, servicePendingIntent(ACTION_DISLIKE, 8))
        views.setOnClickPendingIntent(R.id.btn_prev, servicePendingIntent(ACTION_PREV, 1))
        views.setOnClickPendingIntent(R.id.btn_rew, servicePendingIntent(ACTION_REWIND_10, 2))
        views.setOnClickPendingIntent(R.id.btn_playpause, servicePendingIntent(ACTION_TOGGLE_PLAY, 3))
        views.setOnClickPendingIntent(R.id.btn_ff, servicePendingIntent(ACTION_FORWARD_10, 5))
        views.setOnClickPendingIntent(R.id.btn_next, servicePendingIntent(ACTION_NEXT, 4))
        views.setOnClickPendingIntent(R.id.btn_like, servicePendingIntent(ACTION_LIKE, 7))
        return views
    }

    /**
     * Like/dislike tints mirroring the in-app player exactly (PodcastPlayerOverlay):
     * liked = hardcoded green, disliked = colorScheme.error, idle =
     * colorScheme.onSurfaceVariant. The app's colorSchemeFor() does not override
     * error, so it is the Material3 baseline (dark #FFB4AB / light #BA1A1A);
     * onSurfaceVariant comes from the active background palette in Theme.kt,
     * resolved through the same ThemePreferences the UI uses.
     */
    private fun feedbackColors(): Triple<Int, Int, Int> {
        val systemDark = (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES
        val theme = ThemePreferences(applicationContext)
            .getBackgroundTheme()
            .resolved(systemDark)
        val unselected = when (theme) {
            AppBackgroundTheme.SOFT_IVORY -> 0xFF5C5143.toInt()
            AppBackgroundTheme.DARK -> 0xFFB8C1D6.toInt()
            AppBackgroundTheme.AMOLED -> 0xFFB0B5C0.toInt()
            else -> 0xFF434C63.toInt() // LIGHT; SYSTEM is resolved away above
        }
        val disliked = if (theme.isDark) 0xFFFFB4AB.toInt() else 0xFFBA1A1A.toInt()
        return Triple(0xFF4CAF50.toInt(), disliked, unselected)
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
            runCatching { lock.acquire() }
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

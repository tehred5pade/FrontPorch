package io.tehred5pade.frontporch.service

import android.content.Context
import android.content.Intent
import androidx.core.content.ContextCompat
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import io.tehred5pade.frontporch.auto.FrontPorchMediaService
import io.tehred5pade.frontporch.ui.player.BackgroundWebView
import io.tehred5pade.frontporch.ui.player.WebViewPool
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

object PlaybackSessionHolder {
    /**
     * YouTube's mobile player starts muted for autoplay. Setting the DOM video's
     * `muted` flag alone is overridden by the player's own state, so we also call
     * its internal unMute/setVolume API. This is safe to run repeatedly and does
     * not touch the (CSS-hidden) unmute button, so it cannot flicker.
     */
    const val ENSURE_AUDIO_JS = """
    (function() {
        var mp = document.getElementById('movie_player');
        if (mp) {
            try { if (typeof mp.unMute === 'function') mp.unMute(); } catch (e) {}
            try { if (typeof mp.setVolume === 'function') mp.setVolume(100); } catch (e) {}
        }
        var v = document.querySelector('video.html5-main-video') || document.querySelector('video');
        if (v) { v.muted = false; v.volume = 1.0; }
    })();
    """

    /** Drives which controls the playback notification shows. */
    enum class PlaybackKind { VIDEO, MUSIC, PODCAST }

    data class NowPlayingMeta(
        val videoId: String,
        val title: String,
        val channelName: String,
        val isPlaying: Boolean,
        val positionMs: Long = 0L,
        val durationMs: Long = 0L,
        /** How much of the track is buffered; drives the lighter buffered shade on the notification bar. */
        val bufferedMs: Long = 0L,
        val hasPrevious: Boolean = false,
        val hasNext: Boolean = false,
        val kind: PlaybackKind = PlaybackKind.VIDEO,
        val isLiked: Boolean = false,
        val isDisliked: Boolean = false
    )

    private val _nowPlaying = MutableStateFlow<NowPlayingMeta?>(null)
    val nowPlaying: StateFlow<NowPlayingMeta?> = _nowPlaying.asStateFlow()

    var activeWebView: BackgroundWebView? = null
    private var activeWebViewLease: Long = 0L
    var activeExoPlayer: ExoPlayer? = null

    /**
     * Prepared next-track player used for gapless/crossfade transitions. The music
     * overlay owns (and releases) it; the holder only points at it so background
     * auto-advance can play it directly instead of also swapping the outgoing
     * player to the same track, which would double the audio.
     */
    var standbyExoPlayer: ExoPlayer? = null
    var standbyVideoId: String? = null

    // Players that already carry the overlay's main listener. Standby
    // players built outside the overlay (background prefetch) use this to
    // tell whether they still need a listener installed before background
    // auto-advance adopts them; without one, STATE_ENDED on a
    // background-adopted standby silently stops playback at track end.
    private val playersWithMainListener: MutableSet<ExoPlayer> =
        java.util.Collections.synchronizedSet(
            java.util.Collections.newSetFromMap(java.util.WeakHashMap<ExoPlayer, Boolean>())
        )

    /** Returns true only the first time [player] is marked. */
    fun tryMarkPlayerWithMainListener(player: ExoPlayer): Boolean =
        playersWithMainListener.add(player)

    fun setStandbyPlayer(player: ExoPlayer?, videoId: String?) {
        standbyExoPlayer = player
        standbyVideoId = videoId
    }

    fun clearStandbyPlayer(player: ExoPlayer? = null) {
        if (player == null || standbyExoPlayer === player) {
            standbyExoPlayer = null
            standbyVideoId = null
        }
    }

    /**
     * True while at least one activity is started. When this flips to false the Compose
     * composition can stop producing frames, so music auto-advance must drive the ExoPlayer
     * directly instead of swapping the media item through a recomposition.
     */
    @Volatile
    var isAppForeground: Boolean = true

    // Registered by MainActivity / PlaybackQueueController for notification Prev/Next taps
    var onSkipPrevious: (() -> Unit)? = null
    var onSkipNext: (() -> Unit)? = null
    var onSeekToMs: ((Long) -> Unit)? = null
    // Registered by MainActivity for lockscreen like/dislike (thumbs up/down) taps
    var onLikeCurrent: (() -> Unit)? = null
    var onDislikeCurrent: (() -> Unit)? = null
    var onRequestAudioFocus: (() -> Unit)? = null
    // Registered by MainActivity so an external stop (notification swipe / media
    // session stop) also clears the in-app player UI instead of leaving a zombie
    // mini-player holding a stopped player.
    var onStoppedExternally: (() -> Unit)? = null

    /**
     * Registered by the in-app video player for the online ExoPlayer path, which is not
     * attached to this holder. Used when car playback starts so the phone goes quiet.
     */
    var onPauseForExternalPlayback: (() -> Unit)? = null

    fun attachWebPlayer(
        context: Context,
        webView: BackgroundWebView,
        videoId: String,
        title: String,
        channelName: String,
        hasPrevious: Boolean = false,
        hasNext: Boolean = false
    ) {
        if (activeWebView !== webView) {
            releaseWebViewOnly()
        }
        stopExoPlayerOnly()
        activeWebView = webView
        activeWebViewLease = webView.leaseId
        _nowPlaying.value = NowPlayingMeta(
            videoId = videoId,
            title = title,
            channelName = channelName,
            isPlaying = true,
            hasPrevious = hasPrevious,
            hasNext = hasNext,
            kind = PlaybackKind.VIDEO
        )
        startForegroundService(context)
    }

    fun attachOfflinePlayer(
        context: Context,
        exoPlayer: ExoPlayer,
        videoId: String,
        title: String,
        channelName: String,
        kind: PlaybackKind = PlaybackKind.VIDEO,
        isLiked: Boolean = false,
        isDisliked: Boolean = false,
        hasPrevious: Boolean = false,
        hasNext: Boolean = false
    ) {
        releaseWebViewOnly()
        if (activeExoPlayer !== exoPlayer) {
            stopExoPlayerOnly()
        }
        activeExoPlayer = exoPlayer
        val existing = _nowPlaying.value
        val finalLiked = if (existing?.videoId == videoId && (existing.isLiked || existing.isDisliked)) existing.isLiked else isLiked
        val finalDisliked = if (existing?.videoId == videoId && (existing.isLiked || existing.isDisliked)) existing.isDisliked else isDisliked
        val finalHasPrevious = if (existing != null && existing.videoId == videoId && existing.hasPrevious) true else hasPrevious
        val finalHasNext = if (existing != null && existing.videoId == videoId && existing.hasNext) true else hasNext
        _nowPlaying.value = NowPlayingMeta(
            videoId = videoId,
            title = title,
            channelName = channelName,
            isPlaying = true,
            kind = kind,
            isLiked = finalLiked,
            isDisliked = finalDisliked,
            hasPrevious = finalHasPrevious,
            hasNext = finalHasNext
        )
        FrontPorchMediaService.instance?.attachPlayer(exoPlayer, title, channelName)
        startForegroundService(context)
    }

    fun updatePlayState(isPlaying: Boolean) {
        _nowPlaying.value = _nowPlaying.value?.copy(isPlaying = isPlaying)
    }

    fun updateProgress(
        positionMs: Long,
        durationMs: Long,
        hasPrevious: Boolean,
        hasNext: Boolean,
        bufferedMs: Long = 0L
    ) {
        val current = _nowPlaying.value ?: return
        _nowPlaying.value = current.copy(
            positionMs = positionMs.coerceAtLeast(0L),
            durationMs = durationMs.coerceAtLeast(0L),
            bufferedMs = bufferedMs.coerceAtLeast(0L),
            // Bounds only widen within one track. Player overlays feed these from
            // composition-captured refs, which go stale while the activity is
            // stopped (screen locked): the progress loop keeps publishing the
            // previous track's values and stripped Next/Previous from the
            // lock-screen player until recomposition on unlock. attach* /
            // updateNowPlaying set the exact bounds for each new track.
            hasPrevious = current.hasPrevious || hasPrevious,
            hasNext = current.hasNext || hasNext
        )
    }

    /**
     * Updates the notification/lock-screen metadata in place, used when the next track starts
     * while the UI is in the background and no recomposition happens.
     */
    fun updateNowPlaying(
        videoId: String,
        title: String,
        channelName: String,
        kind: PlaybackKind,
        isLiked: Boolean = false,
        isDisliked: Boolean = false,
        hasPrevious: Boolean = false,
        hasNext: Boolean = false
    ) {
        _nowPlaying.value = NowPlayingMeta(
            videoId = videoId,
            title = title,
            channelName = channelName,
            isPlaying = true,
            kind = kind,
            isLiked = isLiked,
            isDisliked = isDisliked,
            hasPrevious = hasPrevious,
            hasNext = hasNext
        )
    }

    /** Reflects the current track's like/dislike state in the notification (music). */
    fun updateFeedbackState(isLiked: Boolean, isDisliked: Boolean) {
        val current = _nowPlaying.value ?: return
        if (current.isLiked == isLiked && current.isDisliked == isDisliked) return
        _nowPlaying.value = current.copy(isLiked = isLiked, isDisliked = isDisliked)
    }

    fun togglePlayPause() {
        val current = _nowPlaying.value ?: return
        setPlaying(!current.isPlaying)
    }

    fun setPlaying(play: Boolean) {
        updatePlayState(play)
        if (play) {
            onRequestAudioFocus?.invoke()
        }
        activeExoPlayer?.let { player ->
            runCatching {
                if (play) {
                    // play() alone is a no-op in STATE_IDLE (after an error or a stop):
                    // the current item must be prepared again before it can play.
                    if (player.playbackState == Player.STATE_IDLE && player.mediaItemCount > 0) {
                        player.prepare()
                    }
                    player.play()
                } else {
                    player.pause()
                }
            }
        }
        activeWebView?.let { wv ->
            if (play) {
                wv.keepAliveInBackground = true
                wv.onResume()
                wv.resumeTimers()
                wv.evaluateJavascript(ENSURE_AUDIO_JS, null)
                wv.evaluateJavascript(
                    """
                    (function() {
                        var v = document.querySelector('video.html5-main-video') || document.querySelector('video');
                        if (!v) return;
                        var p = v.play();
                        if (p && typeof p.catch === 'function') {
                            p.catch(function() {
                                var mp = document.getElementById('movie_player');
                                if (mp && typeof mp.playVideo === 'function') mp.playVideo();
                            });
                        }
                    })();
                    """.trimIndent(),
                    null
                )
            } else {
                wv.evaluateJavascript(
                    "(function(){ var v=document.querySelector('video.html5-main-video') || document.querySelector('video'); if(v) v.pause(); })();",
                    null
                )
            }
        }
    }

    fun seekTo(positionMs: Long) {
        val clampedMs = positionMs.coerceAtLeast(0L)
        val current = _nowPlaying.value
        if (current != null) {
            _nowPlaying.value = current.copy(positionMs = clampedMs)
        }
        activeExoPlayer?.seekTo(clampedMs)
        val targetSec = clampedMs / 1000.0
        activeWebView?.evaluateJavascript(
            """
            (function() {
                var mp = document.getElementById('movie_player');
                if (mp && typeof mp.seekTo === 'function') mp.seekTo($targetSec, true);
                var v = document.querySelector('video.html5-main-video') || document.querySelector('video');
                if (v && isFinite(v.duration)) v.currentTime = $targetSec;
            })();
            """.trimIndent(),
            null
        )
        onSeekToMs?.invoke(clampedMs)
    }

    fun seekRelative(deltaMs: Long) {
        val current = _nowPlaying.value ?: return
        val maxDur = if (current.durationMs > 0L) current.durationMs else Long.MAX_VALUE
        seekTo((current.positionMs + deltaMs).coerceIn(0L, maxDur))
    }

    fun stopAndReleaseAll() {
        _nowPlaying.value = null
        releaseWebViewOnly()
        stopExoPlayerOnly()
        standbyExoPlayer?.let { standby ->
            runCatching { standby.stop() }
            runCatching { standby.clearMediaItems() }
        }
        standbyExoPlayer = null
        standbyVideoId = null
    }

    /**
     * Stops playback because of an external command (notification dismissed, media
     * session stop). Also notifies MainActivity so the player overlay is torn down;
     * otherwise it stays composed holding a stopped player whose play button does
     * nothing, which read as "music is broken until force-close".
     */
    fun stopFromExternal() {
        stopAndReleaseAll()
        onStoppedExternally?.invoke()
    }

    private fun releaseWebViewOnly() {
        val wv = activeWebView ?: return
        val lease = activeWebViewLease
        // Detach the holder before recycling so callbacks triggered by the WebView
        // teardown cannot release the same instance a second time.
        activeWebView = null
        activeWebViewLease = 0L
        wv.keepAliveInBackground = false
        WebViewPool.recycle(wv, lease)
    }

    /**
     * Stops (but does NOT release) the held ExoPlayer. The holder is not the owner:
     * the player belongs to PodcastPlayerOverlay / DownloadsScreen / the car media
     * service, each of which releases it when it is disposed. Releasing it here
     * while the owner still references and reuses the same instance left a dead
     * player behind — every later play attempt silently no-opped until the
     * process was force-closed and a fresh player was built.
     */
    private fun stopExoPlayerOnly() {
        val player = activeExoPlayer ?: return
        activeExoPlayer = null
        runCatching { player.stop() }
        runCatching { player.clearMediaItems() }
        FrontPorchMediaService.instance?.detachSharedPlayer(player)
    }

    private fun startForegroundService(context: Context) {
        val intent = Intent(context.applicationContext, BackgroundPlaybackService::class.java)
        // A rejected start (e.g. background-start restrictions on a background
        // auto-advance) must not crash playback; the notification is best-effort.
        runCatching {
            ContextCompat.startForegroundService(context.applicationContext, intent)
        }.onFailure {
            android.util.Log.w("PlaybackSessionHolder", "Failed to start playback service", it)
        }
    }

    fun playViaMediaController(context: Context, mediaItem: androidx.media3.common.MediaItem, resumeMs: Long) {
        val appContext = context.applicationContext
        val token = androidx.media3.session.SessionToken(
            appContext,
            android.content.ComponentName(appContext, FrontPorchMediaService::class.java)
        )
        val controllerFuture = androidx.media3.session.MediaController.Builder(appContext, token).buildAsync()
        controllerFuture.addListener({
            runCatching {
                val controller = controllerFuture.get()
                controller.setMediaItem(mediaItem)
                if (resumeMs > 0L) controller.seekTo(resumeMs)
                controller.prepare()
                controller.play()
            }
        }, androidx.core.content.ContextCompat.getMainExecutor(appContext))
    }
}

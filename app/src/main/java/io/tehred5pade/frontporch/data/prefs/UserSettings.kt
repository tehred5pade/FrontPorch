package io.tehred5pade.frontporch.data.prefs

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStoreFile
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

enum class MinimizeBehavior { NONE, BACKGROUND_PLAYER, POPUP_PLAYER }
enum class GestureAction { BRIGHTNESS, VOLUME, NONE }
enum class StoryboardQuality { LOW, HIGH }
enum class AutoplayMode { ALWAYS, NEVER }

/** Audio-only quality tiers for YouTube Music streaming (video quality does not apply). */
enum class MusicQuality(val label: String, val description: String, val maxBitrateKbps: Int) {
    DATA_SAVER("Data Saver", "About 48 kbps", 64),
    NORMAL("Normal", "About 128 kbps", 160),
    HIGH("High", "Best available (up to 256 kbps)", Int.MAX_VALUE)
}

enum class ShortRepeatCooldown(val label: String, val durationMs: Long) {
    ALLOW_ANYTIME("Allow Repeats", 0L),
    ONE_DAY("Once per Day", 24L * 60 * 60 * 1000),
    SEVEN_DAYS("Once per Week", 7L * 24 * 60 * 60 * 1000),
    THIRTY_DAYS("Once per Month", 30L * 24 * 60 * 60 * 1000),
    NEVER("Never Repeat", Long.MAX_VALUE)
}

private val DEFAULT_ENABLED_TABS = setOf(
    "SUBSCRIPTIONS", "TRENDING", "DOWNLOADS", "SHORTS", "SEARCH", "MUSIC", "MUSIC_DOWNLOADS", "PODCASTS"
)

data class UserSettings(
    val mobileStreamMaxHeight: Int = 480,
    val mobileStreamTargetFps: Int = 0,
    val wifiStreamMaxHeight: Int = 2160,
    val wifiStreamTargetFps: Int = 0,
    val mobileDownloadMaxHeight: Int = 480,
    val mobileDownloadTargetFps: Int = 0,
    val wifiDownloadMaxHeight: Int = 1080,
    val wifiDownloadTargetFps: Int = 0,
    val allowAv1: Boolean = true,
    val preferOriginalAudio: Boolean = true,
    val pipEnabled: Boolean = true,
    val backgroundPlayEnabled: Boolean = true,
    val minimizeBehavior: MinimizeBehavior = MinimizeBehavior.POPUP_PLAYER,
    val autoFullscreen: Boolean = false,
    val pinVideoWhileScrolling: Boolean = true,
    val autoplayMode: AutoplayMode = AutoplayMode.ALWAYS,
    val storyboardQuality: StoryboardQuality = StoryboardQuality.HIGH,
    val leftSwipeGesture: GestureAction = GestureAction.BRIGHTNESS,
    val rightSwipeGesture: GestureAction = GestureAction.VOLUME,
    val swipeToSeekEnabled: Boolean = true,
    val fastSeekDoubleTapEnabled: Boolean = true,
    val videoDownloadTreeUri: String? = null,
    val audioDownloadTreeUri: String? = null,
    val commentOnlyAuthCookie: String? = null,
    val watchHistoryEnabled: Boolean = true,
    val resumePlaybackEnabled: Boolean = true,
    val rememberListPositions: Boolean = true,
    val searchHistoryEnabled: Boolean = true,
    val showComments: Boolean = true,
    val sponsorBlockEnabled: Boolean = true,
    val returnYouTubeDislikeEnabled: Boolean = true,
    val selectedCategoryIds: Set<String> = emptySet(),
    val customCategories: Set<String> = emptySet(), // stored as "id::label::seedQuery"
    val repeatCooldown: ShortRepeatCooldown = ShortRepeatCooldown.SEVEN_DAYS,
    val seenShortsTimestamps: Map<String, Long> = emptyMap(),
    val preferredAudioLanguage: String = "en",
    val allowHighResContent: Boolean = true,
    val playerGesturesEnabled: Boolean = false,
    val speedOverlayEnabled: Boolean = false,
    val enabledTabs: Set<String> = DEFAULT_ENABLED_TABS,
    val autoDeleteUnavailableDownloads: Boolean = true,
    val geminiApiKey: String? = null,
    val geminiApiUsageCount: Int = 0,
    val geminiApiUsageDate: String = "",
    val podcastAutoRefreshEnabled: Boolean = true,
    val podcastAutoDownloadEnabled: Boolean = false,
    val hidePlayedPodcastEpisodes: Boolean = false,
    val playedPodcastEpisodeIds: Set<String> = emptySet(),
    val enabledTrendingCategories: Set<String> = setOf(
        "NEWS", "SPORTS", "AUTOMOTIVE", "TECHNOLOGY", "GAMING",
        "HEALTH", "SCIENCE", "MUSIC", "MOVIES_SHOWS", "LIVE_STREAM"
    ),
    val sbSkipCategories: Set<String> = setOf("sponsor", "selfpromo", "interaction", "intro", "outro"),
    // Short feedback is stored as "videoId|channelId|L|D" entries so a channel's dislike
    // count can be derived without a separate database migration.
    val likedShortIds: Set<String> = emptySet(),
    val likedShortChannelIds: Set<String> = emptySet(),
    val dislikedShortIds: Set<String> = emptySet(),
    val dislikedShortChannelCounts: Map<String, Int> = emptyMap(),
    val blockedShortChannelIds: Set<String> = emptySet(),
    val manualSeedChannels: Set<String> = emptySet(),
    // Genres added to the Music tab, chosen only from MusicGenreCatalog.
    // Hiding a genre removes it from this list; the genre stays in the
    // catalogue on the phone and can be re-added. A fresh install starts with
    // no genres shown (the Music tab offers to add some); version 0 means the
    // user has not made an explicit choice yet.
    val musicGenres: List<String> = emptyList(),
    val musicGenreCatalogVersion: Int = 0,
    val likedSongIds: Set<String> = emptySet(),
    val dislikedSongIds: Set<String> = emptySet(),
    val wifiMusicQuality: MusicQuality = MusicQuality.HIGH,
    val mobileMusicQuality: MusicQuality = MusicQuality.NORMAL,
    val wifiMusicDownloadQuality: MusicQuality = MusicQuality.HIGH,
    val mobileMusicDownloadQuality: MusicQuality = MusicQuality.HIGH,
    val gaplessPlaybackEnabled: Boolean = true,
    val crossfadeEnabled: Boolean = true,
    val crossfadeDurationSeconds: Int = 2,
    val audioNormalizationEnabled: Boolean = false,
    val lastPlayedSongIds: List<String> = emptyList(),
    // Ordered (most-recent-first) normalized song-title keys actually played,
    // used to block same-title repeats in AI radio for at least 50 songs.
    val recentPlayedTitleKeys: List<String> = emptyList(),
    // Full context for the most recent music playback so Continue Listening can resume
    // from the same playlist or genre instead of showing a fixed recommendation list.
    val lastPlayedSongTitle: String? = null,
    val lastPlayedSongArtist: String? = null,
    val lastPlayedSongVideoId: String? = null,
    val lastPlayedSongThumbnailUrl: String? = null,
    val lastPlayedSourceType: String = "",
    val lastPlayedSourceId: String? = null,
    val lastPlayedSongPosition: Int = -1,
    // The ordered Continue Listening queue is persisted so it survives an app restart
    // instead of being re-derived from the same static recommendation list every launch.
    val continueListeningTracksJson: String = "",
    val continueListeningSourceType: String = "",
    val continueListeningSourceId: String = "",
    val continueListeningSourceSize: Int = 0
)

internal data class ParsedShortFeedback(
    val likedIds: Set<String>,
    val likedChannelIds: Set<String>,
    val dislikedIds: Set<String>,
    val dislikedChannelCounts: Map<String, Int>,
    val blockedChannelIds: Set<String>
)

internal fun parseShortFeedback(raw: Set<String>): ParsedShortFeedback {
    val likedIds = HashSet<String>()
    val likedChannelIds = HashSet<String>()
    val dislikedIds = HashSet<String>()
    val dislikedCounts = HashMap<String, Int>()
    for (entry in raw) {
        val parts = entry.split("|")
        if (parts.size != 3) continue
        val (videoId, channelId, flag) = parts
        when (flag) {
            "L" -> {
                likedIds.add(videoId)
                if (channelId.isNotBlank()) likedChannelIds.add(channelId)
            }
            "D" -> {
                dislikedIds.add(videoId)
                if (channelId.isNotBlank()) {
                    dislikedCounts[channelId] = (dislikedCounts[channelId] ?: 0) + 1
                }
            }
        }
    }
    return ParsedShortFeedback(
        likedIds = likedIds,
        likedChannelIds = likedChannelIds,
        dislikedIds = dislikedIds,
        dislikedChannelCounts = dislikedCounts,
        // Two dislikes block a creator only when that creator has never been liked. A single
        // Like keeps the channel in scope even if two other Shorts were disliked.
        blockedChannelIds = dislikedCounts
            .filter { (channelId, count) -> count >= 2 && channelId !in likedChannelIds }
            .keys
            .toSet()
    )
}

object UserSettingsDataStore {
    @Volatile
    private var INSTANCE: DataStore<Preferences>? = null

    fun getInstance(context: Context): DataStore<Preferences> {
        return INSTANCE ?: synchronized(this) {
            INSTANCE ?: PreferenceDataStoreFactory.create(
                produceFile = { context.applicationContext.preferencesDataStoreFile("user_settings") }
            ).also { INSTANCE = it }
        }
    }
}

class UserSettingsRepository(private val context: Context) {
    private object PreferencesKeys {
        val MOBILE_STREAM_HEIGHT = intPreferencesKey("mobile_stream_height")
        val MOBILE_STREAM_FPS = intPreferencesKey("mobile_stream_fps")
        val WIFI_STREAM_HEIGHT = intPreferencesKey("wifi_stream_height")
        val WIFI_STREAM_FPS = intPreferencesKey("wifi_stream_fps")
        val MOBILE_DOWNLOAD_HEIGHT = intPreferencesKey("mobile_download_height")
        val MOBILE_DOWNLOAD_FPS = intPreferencesKey("mobile_download_fps")
        val WIFI_DOWNLOAD_HEIGHT = intPreferencesKey("wifi_download_height")
        val WIFI_DOWNLOAD_FPS = intPreferencesKey("wifi_download_fps")
        val ALLOW_AV1 = booleanPreferencesKey("allow_av1")
        val PREFER_ORIGINAL_AUDIO = booleanPreferencesKey("prefer_original_audio")
        val PIP_ENABLED = booleanPreferencesKey("pip_enabled")
        val BACKGROUND_PLAY = booleanPreferencesKey("background_play")
        val MINIMIZE_BEHAVIOR = stringPreferencesKey("minimize_behavior")
        val SPONSOR_BLOCK_ENABLED = booleanPreferencesKey("sponsor_block_enabled")
        val RETURN_YOUTUBE_DISLIKE_ENABLED = booleanPreferencesKey("return_youtube_dislike_enabled")
        val SELECTED_CATEGORIES = stringSetPreferencesKey("selected_category_ids")
        val CUSTOM_CATEGORIES = stringSetPreferencesKey("custom_categories")
        val REPEAT_COOLDOWN = stringPreferencesKey("shorts_repeat_cooldown")
        val SEEN_SHORTS = stringSetPreferencesKey("seen_shorts_timestamps")
        val VIDEO_DOWNLOAD_URI = stringPreferencesKey("video_download_uri")
        val AUDIO_DOWNLOAD_URI = stringPreferencesKey("audio_download_uri")
        val WATCH_HISTORY = booleanPreferencesKey("watch_history")
        val PREFERRED_AUDIO_LANGUAGE = stringPreferencesKey("preferred_audio_language")
        val ALLOW_HIGH_RES_CONTENT = booleanPreferencesKey("allow_high_res_content")
        // Older builds stored this as a download-only key; keep reading it during migration.
        val ALLOW_HIGH_RES_DOWNLOADS_LEGACY = booleanPreferencesKey("allow_high_res_downloads")
        val PLAYER_GESTURES_ENABLED = booleanPreferencesKey("player_gestures_enabled")
        val SPEED_OVERLAY_ENABLED = booleanPreferencesKey("speed_overlay_enabled")
        val AUTO_DELETE_UNAVAILABLE_DOWNLOADS = booleanPreferencesKey("auto_delete_unavailable_downloads")
        val SHORT_FEEDBACK = stringSetPreferencesKey("short_feedback")
        val BLOCKED_SHORT_CHANNELS = stringSetPreferencesKey("blocked_short_channels")
        val ENABLED_TABS = stringSetPreferencesKey("enabled_tabs")
        val ENABLED_TRENDING_CATEGORIES = stringSetPreferencesKey("enabled_trending_categories")
        val GEMINI_API_KEY = stringPreferencesKey("gemini_api_key")
        val GEMINI_API_USAGE_COUNT = intPreferencesKey("gemini_api_usage_count")
        val GEMINI_API_USAGE_DATE = stringPreferencesKey("gemini_api_usage_date")
        val MUSIC_TAB_ADDED = booleanPreferencesKey("music_tab_added")
        val PODCAST_AUTO_REFRESH = booleanPreferencesKey("podcast_auto_refresh")
        val PODCAST_AUTO_DOWNLOAD = booleanPreferencesKey("podcast_auto_download")
        val PODCAST_TAB_ADDED = booleanPreferencesKey("podcast_tab_added")
        val MUSIC_DOWNLOADS_TAB_ADDED = booleanPreferencesKey("music_downloads_tab_added")
        val HIDE_PLAYED_PODCAST_EPISODES = booleanPreferencesKey("hide_played_podcast_episodes")
        val PLAYED_PODCAST_EPISODES = stringSetPreferencesKey("played_podcast_episodes")
        val MANUAL_SEED_CHANNELS = stringSetPreferencesKey("manual_seed_channels")
        val MUSIC_GENRES = stringSetPreferencesKey("music_genres")
        val MUSIC_GENRE_CATALOG_VERSION = intPreferencesKey("music_genre_catalog_version")
        val LIKED_SONG_IDS = stringSetPreferencesKey("liked_song_ids")
        val DISLIKED_SONG_IDS = stringSetPreferencesKey("disliked_song_ids")
        val WIFI_MUSIC_QUALITY = stringPreferencesKey("wifi_music_quality")
        val MOBILE_MUSIC_QUALITY = stringPreferencesKey("mobile_music_quality")
        val WIFI_MUSIC_DOWNLOAD_QUALITY = stringPreferencesKey("wifi_music_download_quality")
        val MOBILE_MUSIC_DOWNLOAD_QUALITY = stringPreferencesKey("mobile_music_download_quality")
        val GAPLESS_PLAYBACK_ENABLED = booleanPreferencesKey("gapless_playback_enabled")
        val CROSSFADE_ENABLED = booleanPreferencesKey("crossfade_enabled")
        val CROSSFADE_DURATION_SECONDS = intPreferencesKey("crossfade_duration_seconds")
    val AUDIO_NORMALIZATION_ENABLED = booleanPreferencesKey("audio_normalization_enabled")
        val LAST_PLAYED_SONG_IDS = stringSetPreferencesKey("last_played_song_ids")
    val RECENT_PLAYED_TITLE_KEYS = stringPreferencesKey("recent_played_title_keys_v1")
    const val TITLE_KEY_SEPARATOR = "\u001F"
        val LAST_PLAYED_SONG_TITLE = stringPreferencesKey("last_played_song_title")
        val LAST_PLAYED_SONG_ARTIST = stringPreferencesKey("last_played_song_artist")
        val LAST_PLAYED_SONG_VIDEO_ID = stringPreferencesKey("last_played_song_video_id")
        val LAST_PLAYED_SONG_THUMBNAIL_URL = stringPreferencesKey("last_played_song_thumbnail_url")
        val LAST_PLAYED_SOURCE_TYPE = stringPreferencesKey("last_played_source_type")
        val LAST_PLAYED_SOURCE_ID = stringPreferencesKey("last_played_source_id")
        val LAST_PLAYED_SONG_POSITION = intPreferencesKey("last_played_song_position")
        val CONTINUE_LISTENING_TRACKS = stringPreferencesKey("continue_listening_tracks")
        val CONTINUE_LISTENING_SOURCE_TYPE = stringPreferencesKey("continue_listening_source_type")
        val CONTINUE_LISTENING_SOURCE_ID = stringPreferencesKey("continue_listening_source_id")
        val CONTINUE_LISTENING_SOURCE_SIZE = intPreferencesKey("continue_listening_source_size")
    }

    val settingsFlow: Flow<UserSettings> = UserSettingsDataStore.getInstance(context).data.map { prefs ->
        val cooldownName = prefs[PreferencesKeys.REPEAT_COOLDOWN] ?: ShortRepeatCooldown.SEVEN_DAYS.name
        val cooldown = runCatching { ShortRepeatCooldown.valueOf(cooldownName) }.getOrDefault(ShortRepeatCooldown.SEVEN_DAYS)
        val seenMap = (prefs[PreferencesKeys.SEEN_SHORTS] ?: emptySet()).mapNotNull { entry ->
            val parts = entry.split(":")
            if (parts.size == 2) parts[0] to (parts[1].toLongOrNull() ?: 0L) else null
        }.toMap()
        val feedback = parseShortFeedback(prefs[PreferencesKeys.SHORT_FEEDBACK] ?: emptySet())

        UserSettings(
            mobileStreamMaxHeight = prefs[PreferencesKeys.MOBILE_STREAM_HEIGHT] ?: 480,
            mobileStreamTargetFps = prefs[PreferencesKeys.MOBILE_STREAM_FPS] ?: 0,
            wifiStreamMaxHeight = prefs[PreferencesKeys.WIFI_STREAM_HEIGHT] ?: 2160,
            wifiStreamTargetFps = prefs[PreferencesKeys.WIFI_STREAM_FPS] ?: 0,
            mobileDownloadMaxHeight = prefs[PreferencesKeys.MOBILE_DOWNLOAD_HEIGHT] ?: 480,
            mobileDownloadTargetFps = prefs[PreferencesKeys.MOBILE_DOWNLOAD_FPS] ?: 0,
            wifiDownloadMaxHeight = prefs[PreferencesKeys.WIFI_DOWNLOAD_HEIGHT] ?: 1080,
            wifiDownloadTargetFps = prefs[PreferencesKeys.WIFI_DOWNLOAD_FPS] ?: 0,
            allowAv1 = prefs[PreferencesKeys.ALLOW_AV1] ?: true,
            preferOriginalAudio = prefs[PreferencesKeys.PREFER_ORIGINAL_AUDIO] ?: true,
            pipEnabled = prefs[PreferencesKeys.PIP_ENABLED] ?: true,
            backgroundPlayEnabled = prefs[PreferencesKeys.BACKGROUND_PLAY] ?: true,
            minimizeBehavior = prefs[PreferencesKeys.MINIMIZE_BEHAVIOR]?.let { runCatching { MinimizeBehavior.valueOf(it) }.getOrNull() } ?: MinimizeBehavior.POPUP_PLAYER,
            sponsorBlockEnabled = prefs[PreferencesKeys.SPONSOR_BLOCK_ENABLED] ?: true,
            returnYouTubeDislikeEnabled = prefs[PreferencesKeys.RETURN_YOUTUBE_DISLIKE_ENABLED] ?: true,
            selectedCategoryIds = prefs[PreferencesKeys.SELECTED_CATEGORIES] ?: emptySet(),
            customCategories = prefs[PreferencesKeys.CUSTOM_CATEGORIES] ?: emptySet(),
            repeatCooldown = cooldown,
            seenShortsTimestamps = seenMap,
            videoDownloadTreeUri = prefs[PreferencesKeys.VIDEO_DOWNLOAD_URI],
            audioDownloadTreeUri = prefs[PreferencesKeys.AUDIO_DOWNLOAD_URI],
            watchHistoryEnabled = prefs[PreferencesKeys.WATCH_HISTORY] ?: true,
            preferredAudioLanguage = prefs[PreferencesKeys.PREFERRED_AUDIO_LANGUAGE] ?: "en",
            allowHighResContent = prefs[PreferencesKeys.ALLOW_HIGH_RES_CONTENT]
                ?: prefs[PreferencesKeys.ALLOW_HIGH_RES_DOWNLOADS_LEGACY]
                ?: true,
            playerGesturesEnabled = prefs[PreferencesKeys.PLAYER_GESTURES_ENABLED] ?: false,
            speedOverlayEnabled = prefs[PreferencesKeys.SPEED_OVERLAY_ENABLED] ?: false,
            enabledTabs = prefs[PreferencesKeys.ENABLED_TABS] ?: DEFAULT_ENABLED_TABS,
            autoDeleteUnavailableDownloads = prefs[PreferencesKeys.AUTO_DELETE_UNAVAILABLE_DOWNLOADS] ?: true,
            geminiApiKey = prefs[PreferencesKeys.GEMINI_API_KEY],
            geminiApiUsageCount = prefs[PreferencesKeys.GEMINI_API_USAGE_COUNT] ?: 0,
            geminiApiUsageDate = prefs[PreferencesKeys.GEMINI_API_USAGE_DATE] ?: "",
            podcastAutoRefreshEnabled = prefs[PreferencesKeys.PODCAST_AUTO_REFRESH] ?: true,
            podcastAutoDownloadEnabled = prefs[PreferencesKeys.PODCAST_AUTO_DOWNLOAD] ?: false,
            hidePlayedPodcastEpisodes = prefs[PreferencesKeys.HIDE_PLAYED_PODCAST_EPISODES] ?: false,
            playedPodcastEpisodeIds = prefs[PreferencesKeys.PLAYED_PODCAST_EPISODES] ?: emptySet(),
            enabledTrendingCategories = prefs[PreferencesKeys.ENABLED_TRENDING_CATEGORIES] ?: setOf(
                "NEWS", "SPORTS", "AUTOMOTIVE", "TECHNOLOGY", "GAMING",
                "HEALTH", "SCIENCE", "MUSIC", "MOVIES_SHOWS", "LIVE_STREAM"
            ),
            likedShortIds = feedback.likedIds,
            likedShortChannelIds = feedback.likedChannelIds,
            dislikedShortIds = feedback.dislikedIds,
            dislikedShortChannelCounts = feedback.dislikedChannelCounts,
            blockedShortChannelIds = feedback.blockedChannelIds + (prefs[PreferencesKeys.BLOCKED_SHORT_CHANNELS] ?: emptySet()),
            manualSeedChannels = prefs[PreferencesKeys.MANUAL_SEED_CHANNELS] ?: emptySet(),
            // Only catalogue genres survive, in catalogue order. Never configured
            // (fresh install) and "every genre hidden" both read as empty here: an
            // empty stored set is indistinguishable from an absent one in DataStore,
            // so both must mean "show none" — defaulting an empty/absent set to the
            // whole catalogue made hiding the last genre resurrect all of them.
            musicGenres = MusicGenreCatalog.visibleInCatalogOrder(
                prefs[PreferencesKeys.MUSIC_GENRES].orEmpty()
            ),
            musicGenreCatalogVersion = prefs[PreferencesKeys.MUSIC_GENRE_CATALOG_VERSION] ?: 0,
            likedSongIds = prefs[PreferencesKeys.LIKED_SONG_IDS] ?: emptySet(),
            dislikedSongIds = prefs[PreferencesKeys.DISLIKED_SONG_IDS] ?: emptySet(),
            wifiMusicQuality = prefs[PreferencesKeys.WIFI_MUSIC_QUALITY]
                ?.let { runCatching { MusicQuality.valueOf(it) }.getOrNull() }
                ?: MusicQuality.HIGH,
            mobileMusicQuality = prefs[PreferencesKeys.MOBILE_MUSIC_QUALITY]
                ?.let { runCatching { MusicQuality.valueOf(it) }.getOrNull() }
                ?: MusicQuality.NORMAL,
            wifiMusicDownloadQuality = prefs[PreferencesKeys.WIFI_MUSIC_DOWNLOAD_QUALITY]
                ?.let { runCatching { MusicQuality.valueOf(it) }.getOrNull() }
                ?: MusicQuality.HIGH,
            mobileMusicDownloadQuality = prefs[PreferencesKeys.MOBILE_MUSIC_DOWNLOAD_QUALITY]
                ?.let { runCatching { MusicQuality.valueOf(it) }.getOrNull() }
                ?: MusicQuality.HIGH,
            gaplessPlaybackEnabled = prefs[PreferencesKeys.GAPLESS_PLAYBACK_ENABLED] ?: true,
            crossfadeEnabled = prefs[PreferencesKeys.CROSSFADE_ENABLED] ?: true,
            crossfadeDurationSeconds = (prefs[PreferencesKeys.CROSSFADE_DURATION_SECONDS] ?: 2)
                .coerceIn(0, 30),
            audioNormalizationEnabled = prefs[PreferencesKeys.AUDIO_NORMALIZATION_ENABLED] ?: false,
            lastPlayedSongIds = prefs[PreferencesKeys.LAST_PLAYED_SONG_IDS]?.toList() ?: emptyList(),
            recentPlayedTitleKeys = prefs[PreferencesKeys.RECENT_PLAYED_TITLE_KEYS]
                ?.split(PreferencesKeys.TITLE_KEY_SEPARATOR)
                ?.filter { it.isNotBlank() }
                ?: prefs[PreferencesKeys.LAST_PLAYED_SONG_IDS]?.mapNotNull {
                    SongFeedback.songTitleKey(it).takeIf { key -> key.isNotBlank() }
                } ?: emptyList(),
            lastPlayedSongTitle = prefs[PreferencesKeys.LAST_PLAYED_SONG_TITLE],
            lastPlayedSongArtist = prefs[PreferencesKeys.LAST_PLAYED_SONG_ARTIST],
            lastPlayedSongVideoId = prefs[PreferencesKeys.LAST_PLAYED_SONG_VIDEO_ID],
            lastPlayedSongThumbnailUrl = prefs[PreferencesKeys.LAST_PLAYED_SONG_THUMBNAIL_URL],
            lastPlayedSourceType = prefs[PreferencesKeys.LAST_PLAYED_SOURCE_TYPE] ?: "",
            lastPlayedSourceId = prefs[PreferencesKeys.LAST_PLAYED_SOURCE_ID],
            lastPlayedSongPosition = prefs[PreferencesKeys.LAST_PLAYED_SONG_POSITION] ?: -1,
            continueListeningTracksJson = prefs[PreferencesKeys.CONTINUE_LISTENING_TRACKS] ?: "",
            continueListeningSourceType = prefs[PreferencesKeys.CONTINUE_LISTENING_SOURCE_TYPE] ?: "",
            continueListeningSourceId = prefs[PreferencesKeys.CONTINUE_LISTENING_SOURCE_ID] ?: "",
            continueListeningSourceSize = prefs[PreferencesKeys.CONTINUE_LISTENING_SOURCE_SIZE] ?: 0
        )
    }

    suspend fun updateMusicGenres(genres: List<String>) {
        UserSettingsDataStore.getInstance(context).edit {
            it[PreferencesKeys.MUSIC_GENRES] =
                MusicGenreCatalog.visibleInCatalogOrder(genres).toSet()
            it[PreferencesKeys.MUSIC_GENRE_CATALOG_VERSION] = MusicGenreCatalog.CATALOG_VERSION
        }
    }

    suspend fun replaceMusicGenresWithCatalog() {
        UserSettingsDataStore.getInstance(context).edit {
            it[PreferencesKeys.MUSIC_GENRES] = MusicGenreCatalog.ALL.toSet()
            it[PreferencesKeys.MUSIC_GENRE_CATALOG_VERSION] = MusicGenreCatalog.CATALOG_VERSION
        }
    }

    /**
     * Adds [genre] to the Music tab ([added] = true) or hides it (false).
     * Hiding never deletes the genre — it stays in [MusicGenreCatalog] on the
     * phone, simply not visible. Non-catalogue names are ignored.
     */
    suspend fun setMusicGenreAdded(genre: String, added: Boolean) {
        if (!MusicGenreCatalog.isCatalogGenre(genre)) return
        UserSettingsDataStore.getInstance(context).edit { prefs ->
            // Absent storage means "no explicit choice yet", which reads as no genres
            // shown — NOT the whole catalogue. Basing an add on the catalogue here
            // resurfaced every hidden genre the first time one was re-added after
            // hiding them all.
            val stored = prefs[PreferencesKeys.MUSIC_GENRES]
            val current = stored.orEmpty().toMutableSet()
            if (added) current.add(genre) else current.remove(genre)
            prefs[PreferencesKeys.MUSIC_GENRES] = current
            prefs[PreferencesKeys.MUSIC_GENRE_CATALOG_VERSION] = MusicGenreCatalog.CATALOG_VERSION
        }
    }

    suspend fun setSongLiked(
        title: String,
        artist: String? = null,
        videoId: String? = null,
        liked: Boolean
    ) {
        val storageKeys = SongFeedback.storageKeys(title, artist, videoId)
        if (storageKeys.isEmpty()) return
        UserSettingsDataStore.getInstance(context).edit { prefs ->
            val likedSet = (prefs[PreferencesKeys.LIKED_SONG_IDS] ?: emptySet()).toMutableSet()
            val dislikedSet = (prefs[PreferencesKeys.DISLIKED_SONG_IDS] ?: emptySet()).toMutableSet()
            likedSet.removeAll { SongFeedback.entryMatches(it, title, artist, videoId) }
            dislikedSet.removeAll { SongFeedback.entryMatches(it, title, artist, videoId) }
            if (liked) likedSet.addAll(storageKeys)
            prefs[PreferencesKeys.LIKED_SONG_IDS] = likedSet
            prefs[PreferencesKeys.DISLIKED_SONG_IDS] = dislikedSet
        }
    }

    suspend fun setSongDisliked(
        title: String,
        artist: String? = null,
        videoId: String? = null,
        disliked: Boolean
    ) {
        val storageKeys = SongFeedback.storageKeys(title, artist, videoId)
        if (storageKeys.isEmpty()) return
        UserSettingsDataStore.getInstance(context).edit { prefs ->
            val likedSet = (prefs[PreferencesKeys.LIKED_SONG_IDS] ?: emptySet()).toMutableSet()
            val dislikedSet = (prefs[PreferencesKeys.DISLIKED_SONG_IDS] ?: emptySet()).toMutableSet()
            likedSet.removeAll { SongFeedback.entryMatches(it, title, artist, videoId) }
            dislikedSet.removeAll { SongFeedback.entryMatches(it, title, artist, videoId) }
            if (disliked) dislikedSet.addAll(storageKeys)
            prefs[PreferencesKeys.LIKED_SONG_IDS] = likedSet
            prefs[PreferencesKeys.DISLIKED_SONG_IDS] = dislikedSet
        }
    }

    suspend fun clearAllLikedSongs() {
        UserSettingsDataStore.getInstance(context).edit { prefs ->
            prefs[PreferencesKeys.LIKED_SONG_IDS] = emptySet()
            prefs[PreferencesKeys.DISLIKED_SONG_IDS] = emptySet()
        }
    }

    /** Backwards-compatible entry points used by older call sites. */
    suspend fun toggleLikeSong(songId: String, liked: Boolean) {
        setSongLiked(songId, liked = liked)
    }

    suspend fun toggleDislikeSong(songId: String, disliked: Boolean) {
        setSongDisliked(songId, disliked = disliked)
    }

    suspend fun recordPlayedSong(songId: String) {
        if (songId.isBlank()) return
        UserSettingsDataStore.getInstance(context).edit { prefs ->
            val existing = (prefs[PreferencesKeys.LAST_PLAYED_SONG_IDS] ?: emptySet()).toMutableList()
            existing.remove(songId)
            existing.add(0, songId)
            // Keep last 50
            if (existing.size > 50) {
                existing.subList(50, existing.size).clear()
            }
            prefs[PreferencesKeys.LAST_PLAYED_SONG_IDS] = existing.toSet()
        }
    }

    /**
     * Prepends [keys] (normalized title keys for a played song) to the ordered
     * recently-played title history, capped at 300 keys so a title stays
     * blocked for well over 50 subsequent songs.
     */
    suspend fun recordPlayedTitleKeys(keys: Collection<String>) {
        val fresh = keys.filter { it.isNotBlank() }.distinct()
        if (fresh.isEmpty()) return
        UserSettingsDataStore.getInstance(context).edit { prefs ->
            val existing = prefs[PreferencesKeys.RECENT_PLAYED_TITLE_KEYS]
                ?.split(PreferencesKeys.TITLE_KEY_SEPARATOR)
                ?.filter { it.isNotBlank() }
                ?: emptyList()
            val merged = (fresh + existing).distinct().take(300)
            prefs[PreferencesKeys.RECENT_PLAYED_TITLE_KEYS] =
                merged.joinToString(PreferencesKeys.TITLE_KEY_SEPARATOR)
        }
    }

    /**
     * Records the last played song together with where it came from. Continue Listening uses
     * this to put that song first and continue through the same playlist or genre.
     */
    suspend fun recordMusicPlayback(
        title: String,
        artist: String,
        videoId: String,
        thumbnailUrl: String?,
        sourceType: String = "",
        sourceId: String? = null,
        position: Int = -1
    ) {
        if (title.isBlank()) return
        recordPlayedSong(title)
        UserSettingsDataStore.getInstance(context).edit { prefs ->
            prefs[PreferencesKeys.LAST_PLAYED_SONG_TITLE] = title
            prefs[PreferencesKeys.LAST_PLAYED_SONG_ARTIST] = artist
            prefs[PreferencesKeys.LAST_PLAYED_SONG_VIDEO_ID] = videoId
            if (thumbnailUrl.isNullOrBlank()) {
                prefs.remove(PreferencesKeys.LAST_PLAYED_SONG_THUMBNAIL_URL)
            } else {
                prefs[PreferencesKeys.LAST_PLAYED_SONG_THUMBNAIL_URL] = thumbnailUrl
            }
            // Only genre/playlist sources drive Continue Listening; don't overwrite with search/radio/etc.
            val isContinueSource = (sourceType == "genre" || sourceType == "playlist") && !sourceId.isNullOrBlank()
            if (isContinueSource) {
                prefs[PreferencesKeys.LAST_PLAYED_SOURCE_TYPE] = sourceType
                prefs[PreferencesKeys.LAST_PLAYED_SOURCE_ID] = sourceId
                prefs[PreferencesKeys.LAST_PLAYED_SONG_POSITION] = position
            }
        }
    }

    suspend fun saveContinueListening(
        tracksJson: String,
        sourceType: String,
        sourceId: String,
        sourceSize: Int
    ) {
        UserSettingsDataStore.getInstance(context).edit { prefs ->
            prefs[PreferencesKeys.CONTINUE_LISTENING_TRACKS] = tracksJson
            prefs[PreferencesKeys.CONTINUE_LISTENING_SOURCE_TYPE] = sourceType
            prefs[PreferencesKeys.CONTINUE_LISTENING_SOURCE_ID] = sourceId
            prefs[PreferencesKeys.CONTINUE_LISTENING_SOURCE_SIZE] = sourceSize
        }
    }

    suspend fun updateEnabledTabs(tabs: Set<String>) {
        UserSettingsDataStore.getInstance(context).edit {
            it[PreferencesKeys.ENABLED_TABS] = tabs + "SETTINGS"
        }
    }

    suspend fun updateGeminiApiKey(key: String) {
        UserSettingsDataStore.getInstance(context).edit { prefs ->
            prefs[PreferencesKeys.GEMINI_API_KEY] = key.trim()
        }
    }

    suspend fun incrementGeminiApiUsage() {
        val today = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US).format(java.util.Date())
        UserSettingsDataStore.getInstance(context).edit { prefs ->
            val currentDate = prefs[PreferencesKeys.GEMINI_API_USAGE_DATE] ?: ""
            if (currentDate == today) {
                val currentCount = prefs[PreferencesKeys.GEMINI_API_USAGE_COUNT] ?: 0
                prefs[PreferencesKeys.GEMINI_API_USAGE_COUNT] = currentCount + 1
            } else {
                prefs[PreferencesKeys.GEMINI_API_USAGE_DATE] = today
                prefs[PreferencesKeys.GEMINI_API_USAGE_COUNT] = 1
            }
        }
    }

    /** Adds the new Music tab once for installs that saved tabs before it existed. */
    suspend fun addMusicTabIfMissing() {
        UserSettingsDataStore.getInstance(context).edit { prefs ->
            if (prefs[PreferencesKeys.MUSIC_TAB_ADDED] != true) {
                prefs[PreferencesKeys.ENABLED_TABS] =
                    (prefs[PreferencesKeys.ENABLED_TABS] ?: DEFAULT_ENABLED_TABS) + "MUSIC"
                prefs[PreferencesKeys.MUSIC_TAB_ADDED] = true
            }
        }
    }

    /**
     * Adds the Music Downloads tab once for installs that saved tabs before it
     * existed (only when Downloads itself is enabled, matching the original
     * intent). Flag-guarded like the Music/Podcasts migrations above — the
     * previous read-side fixup in the settings flow re-added the tab on every
     * emission, making it impossible to hide from Settings.
     */
    suspend fun addMusicDownloadsTabIfMissing() {
        UserSettingsDataStore.getInstance(context).edit { prefs ->
            if (prefs[PreferencesKeys.MUSIC_DOWNLOADS_TAB_ADDED] != true) {
                val current = prefs[PreferencesKeys.ENABLED_TABS] ?: DEFAULT_ENABLED_TABS
                if ("DOWNLOADS" in current) {
                    prefs[PreferencesKeys.ENABLED_TABS] = current + "MUSIC_DOWNLOADS"
                }
                prefs[PreferencesKeys.MUSIC_DOWNLOADS_TAB_ADDED] = true
            }
        }
    }

    /** Adds the new Podcasts tab once for installs that saved tabs before it existed. */
    suspend fun addPodcastTabIfMissing() {
        UserSettingsDataStore.getInstance(context).edit { prefs ->
            if (prefs[PreferencesKeys.PODCAST_TAB_ADDED] != true) {
                prefs[PreferencesKeys.ENABLED_TABS] =
                    (prefs[PreferencesKeys.ENABLED_TABS] ?: DEFAULT_ENABLED_TABS) + "PODCASTS"
                prefs[PreferencesKeys.PODCAST_TAB_ADDED] = true
            }
        }
    }

    suspend fun updatePodcastAutoRefresh(enabled: Boolean) {
        UserSettingsDataStore.getInstance(context).edit {
            it[PreferencesKeys.PODCAST_AUTO_REFRESH] = enabled
        }
    }

    suspend fun updatePodcastAutoDownload(enabled: Boolean) {
        UserSettingsDataStore.getInstance(context).edit {
            it[PreferencesKeys.PODCAST_AUTO_DOWNLOAD] = enabled
        }
    }

    suspend fun updateAutoDeleteUnavailableDownloads(enabled: Boolean) {
        UserSettingsDataStore.getInstance(context).edit {
            it[PreferencesKeys.AUTO_DELETE_UNAVAILABLE_DOWNLOADS] = enabled
        }
    }

    /** Persists the hide/show-played toggle so it survives an app restart. */
    suspend fun toggleHidePlayedPodcastEpisodes() {
        UserSettingsDataStore.getInstance(context).edit { prefs ->
            prefs[PreferencesKeys.HIDE_PLAYED_PODCAST_EPISODES] =
                !(prefs[PreferencesKeys.HIDE_PLAYED_PODCAST_EPISODES] ?: false)
        }
    }

    /** Marks episodes as played in DataStore because completed watch progress resets to zero. */
    suspend fun markPodcastEpisodePlayed(episodeId: String) {
        if (episodeId.isBlank()) return
        UserSettingsDataStore.getInstance(context).edit { prefs ->
            val existing = prefs[PreferencesKeys.PLAYED_PODCAST_EPISODES] ?: emptySet()
            prefs[PreferencesKeys.PLAYED_PODCAST_EPISODES] = existing + episodeId
        }
    }

    suspend fun markPodcastEpisodesPlayed(episodeIds: Collection<String>) {
        val cleanIds = episodeIds.filter { it.isNotBlank() }.toSet()
        if (cleanIds.isEmpty()) return
        UserSettingsDataStore.getInstance(context).edit { prefs ->
            val existing = prefs[PreferencesKeys.PLAYED_PODCAST_EPISODES] ?: emptySet()
            prefs[PreferencesKeys.PLAYED_PODCAST_EPISODES] = existing + cleanIds
        }
    }

    suspend fun updateEnabledTrendingCategories(categories: Set<String>) {
        UserSettingsDataStore.getInstance(context).edit { it[PreferencesKeys.ENABLED_TRENDING_CATEGORIES] = categories }
    }

    suspend fun updatePlayerGesturesEnabled(enabled: Boolean) {
        UserSettingsDataStore.getInstance(context).edit { it[PreferencesKeys.PLAYER_GESTURES_ENABLED] = enabled }
    }

    suspend fun updateSpeedOverlayEnabled(enabled: Boolean) {
        UserSettingsDataStore.getInstance(context).edit { it[PreferencesKeys.SPEED_OVERLAY_ENABLED] = enabled }
    }

    suspend fun updatePreferredAudioLanguage(languageCode: String) {
        UserSettingsDataStore.getInstance(context).edit { it[PreferencesKeys.PREFERRED_AUDIO_LANGUAGE] = languageCode }
    }

    suspend fun updateWifiMusicQuality(quality: MusicQuality) {
        UserSettingsDataStore.getInstance(context).edit { it[PreferencesKeys.WIFI_MUSIC_QUALITY] = quality.name }
    }

    suspend fun updateMobileMusicQuality(quality: MusicQuality) {
        UserSettingsDataStore.getInstance(context).edit { it[PreferencesKeys.MOBILE_MUSIC_QUALITY] = quality.name }
    }

    suspend fun updateWifiMusicDownloadQuality(quality: MusicQuality) {
        UserSettingsDataStore.getInstance(context).edit { it[PreferencesKeys.WIFI_MUSIC_DOWNLOAD_QUALITY] = quality.name }
    }

    suspend fun updateMobileMusicDownloadQuality(quality: MusicQuality) {
        UserSettingsDataStore.getInstance(context).edit { it[PreferencesKeys.MOBILE_MUSIC_DOWNLOAD_QUALITY] = quality.name }
    }

    suspend fun updateAudioNormalizationEnabled(enabled: Boolean) {
        UserSettingsDataStore.getInstance(context).edit { it[PreferencesKeys.AUDIO_NORMALIZATION_ENABLED] = enabled }
    }

    suspend fun updateGaplessPlaybackEnabled(enabled: Boolean) {
        UserSettingsDataStore.getInstance(context).edit { it[PreferencesKeys.GAPLESS_PLAYBACK_ENABLED] = enabled }
    }

    suspend fun updateCrossfadeEnabled(enabled: Boolean) {
        UserSettingsDataStore.getInstance(context).edit { it[PreferencesKeys.CROSSFADE_ENABLED] = enabled }
    }

    suspend fun updateCrossfadeDurationSeconds(seconds: Int) {
        UserSettingsDataStore.getInstance(context).edit {
            it[PreferencesKeys.CROSSFADE_DURATION_SECONDS] = seconds.coerceIn(0, 30)
        }
    }

    /**
     * Turns 2K/4K off for both streaming and downloads. Stored caps above 1080p are clamped so
     * an older preference cannot keep selecting high-res content after the toggle is disabled.
     */
    suspend fun updateAllowHighResContent(enabled: Boolean) {
        UserSettingsDataStore.getInstance(context).edit { prefs ->
            prefs[PreferencesKeys.ALLOW_HIGH_RES_CONTENT] = enabled
            prefs[PreferencesKeys.ALLOW_HIGH_RES_DOWNLOADS_LEGACY] = enabled
            if (!enabled) {
                listOf(
                    PreferencesKeys.WIFI_STREAM_HEIGHT,
                    PreferencesKeys.MOBILE_STREAM_HEIGHT,
                    PreferencesKeys.WIFI_DOWNLOAD_HEIGHT,
                    PreferencesKeys.MOBILE_DOWNLOAD_HEIGHT
                ).forEach { key ->
                    if ((prefs[key] ?: 0) > 1080) prefs[key] = 1080
                }
            }
        }
    }

    suspend fun updateWifiStreamHeight(height: Int) {
        UserSettingsDataStore.getInstance(context).edit { it[PreferencesKeys.WIFI_STREAM_HEIGHT] = height }
    }

    suspend fun updateMobileStreamHeight(height: Int) {
        UserSettingsDataStore.getInstance(context).edit { it[PreferencesKeys.MOBILE_STREAM_HEIGHT] = height }
    }

    suspend fun updateWifiStreamTargetFps(fps: Int) {
        UserSettingsDataStore.getInstance(context).edit { it[PreferencesKeys.WIFI_STREAM_FPS] = fps }
    }

    suspend fun updateMobileStreamTargetFps(fps: Int) {
        UserSettingsDataStore.getInstance(context).edit { it[PreferencesKeys.MOBILE_STREAM_FPS] = fps }
    }

    suspend fun updateWifiDownloadHeight(height: Int) {
        UserSettingsDataStore.getInstance(context).edit { it[PreferencesKeys.WIFI_DOWNLOAD_HEIGHT] = height }
    }

    suspend fun updateWifiDownloadTargetFps(fps: Int) {
        UserSettingsDataStore.getInstance(context).edit { it[PreferencesKeys.WIFI_DOWNLOAD_FPS] = fps }
    }

    suspend fun updateMobileDownloadHeight(height: Int) {
        UserSettingsDataStore.getInstance(context).edit { it[PreferencesKeys.MOBILE_DOWNLOAD_HEIGHT] = height }
    }

    suspend fun updateMobileDownloadTargetFps(fps: Int) {
        UserSettingsDataStore.getInstance(context).edit { it[PreferencesKeys.MOBILE_DOWNLOAD_FPS] = fps }
    }

    suspend fun updateSponsorBlock(enabled: Boolean) {
        UserSettingsDataStore.getInstance(context).edit { it[PreferencesKeys.SPONSOR_BLOCK_ENABLED] = enabled }
    }

    suspend fun updateReturnYouTubeDislikeEnabled(enabled: Boolean) {
        UserSettingsDataStore.getInstance(context).edit {
            it[PreferencesKeys.RETURN_YOUTUBE_DISLIKE_ENABLED] = enabled
        }
    }

    suspend fun updateSelectedCategories(categoryIds: Set<String>) {
        UserSettingsDataStore.getInstance(context).edit { it[PreferencesKeys.SELECTED_CATEGORIES] = categoryIds }
    }

    suspend fun updateCustomCategories(customs: Set<String>) {
        UserSettingsDataStore.getInstance(context).edit { it[PreferencesKeys.CUSTOM_CATEGORIES] = customs }
    }

    suspend fun updateRepeatCooldown(cooldown: ShortRepeatCooldown) {
        UserSettingsDataStore.getInstance(context).edit { it[PreferencesKeys.REPEAT_COOLDOWN] = cooldown.name }
    }

    suspend fun recordShortViewed(videoId: String) {
        val now = System.currentTimeMillis()
        val cutoff = now - (60L * 24 * 60 * 60 * 1000) // Keep 60 days of history
        UserSettingsDataStore.getInstance(context).edit { prefs ->
            val existing = (prefs[PreferencesKeys.SEEN_SHORTS] ?: emptySet())
                .filter { entry ->
                    val ts = entry.substringAfter(":", "0").toLongOrNull() ?: 0L
                    val id = entry.substringBefore(":")
                    id != videoId && ts > cutoff
                }
                .toMutableSet()
            existing.add("$videoId:$now")
            prefs[PreferencesKeys.SEEN_SHORTS] = existing
        }
    }

    /** Records a like/dislike, replacing any previous feedback for the same Short. */
    suspend fun setShortFeedback(videoId: String, channelId: String, liked: Boolean) {
        UserSettingsDataStore.getInstance(context).edit { prefs ->
            val existing = (prefs[PreferencesKeys.SHORT_FEEDBACK] ?: emptySet()).toMutableSet()
            existing.removeAll { it.startsWith("$videoId|") }
            existing.add("$videoId|$channelId|${if (liked) "L" else "D"}")
            prefs[PreferencesKeys.SHORT_FEEDBACK] = existing
        }
    }

    /**
     * Fills in a creator ID that was missing when the like/dislike was first recorded. The
     * derived blocked-channel list needs this before a second dislike can block the creator.
     */
    suspend fun updateShortFeedbackChannel(videoId: String, channelId: String) {
        val cleanChannelId = channelId.trim()
        if (videoId.isBlank() || cleanChannelId.isBlank()) return
        UserSettingsDataStore.getInstance(context).edit { prefs ->
            val entries = (prefs[PreferencesKeys.SHORT_FEEDBACK] ?: emptySet()).toMutableSet()
            val existing = entries.firstOrNull { it.startsWith("$videoId|") } ?: return@edit
            val flag = existing.substringAfterLast("|", "")
            if (flag != "L" && flag != "D") return@edit
            entries.remove(existing)
            entries.add("$videoId|$cleanChannelId|$flag")
            prefs[PreferencesKeys.SHORT_FEEDBACK] = entries
        }
    }

    suspend fun clearShortFeedback(videoId: String) {
        UserSettingsDataStore.getInstance(context).edit { prefs ->
            prefs[PreferencesKeys.SHORT_FEEDBACK] = (prefs[PreferencesKeys.SHORT_FEEDBACK] ?: emptySet())
                .filterNot { it.startsWith("$videoId|") }.toSet()
        }
    }

    /** Removes every Short like/dislike, including the derived blocked-channel counts. */
    suspend fun clearAllShortFeedback() {
        UserSettingsDataStore.getInstance(context).edit { prefs ->
            prefs.remove(PreferencesKeys.SHORT_FEEDBACK)
        }
    }

    /** Adds a Shorts-tab channel to the explicit block list so it stops appearing in feeds. */
    suspend fun blockShortChannel(channelId: String) {
        UserSettingsDataStore.getInstance(context).edit { prefs ->
            val existing = prefs[PreferencesKeys.BLOCKED_SHORT_CHANNELS] ?: emptySet()
            if (channelId.isBlank() || channelId in existing) return@edit
            prefs[PreferencesKeys.BLOCKED_SHORT_CHANNELS] = existing + channelId
        }
    }

    /** Removes a channel from the explicit Shorts-tab block list. */
    suspend fun unblockShortChannel(channelId: String) {
        UserSettingsDataStore.getInstance(context).edit { prefs ->
            val existing = prefs[PreferencesKeys.BLOCKED_SHORT_CHANNELS] ?: emptySet()
            if (channelId.isBlank()) return@edit
            prefs[PreferencesKeys.BLOCKED_SHORT_CHANNELS] = existing - channelId
        }
    }

    /** Clears every explicit Shorts-tab channel block. */
    suspend fun clearShortBlockedChannels() {
        UserSettingsDataStore.getInstance(context).edit { prefs ->
            prefs.remove(PreferencesKeys.BLOCKED_SHORT_CHANNELS)
        }
    }

    /**
     * Persists the custom download folders. A null argument leaves that folder unchanged; a
     * blank string clears it (downloads fall back to app storage). This backs both the Video
     * Download Folder and the Music Download Folder pickers in Settings.
     */
    suspend fun updateDownloadUris(videoUri: String?, audioUri: String?) {
        UserSettingsDataStore.getInstance(context).edit { prefs ->
            if (videoUri != null) {
                if (videoUri.isBlank()) prefs.remove(PreferencesKeys.VIDEO_DOWNLOAD_URI)
                else prefs[PreferencesKeys.VIDEO_DOWNLOAD_URI] = videoUri
            }
            if (audioUri != null) {
                if (audioUri.isBlank()) prefs.remove(PreferencesKeys.AUDIO_DOWNLOAD_URI)
                else prefs[PreferencesKeys.AUDIO_DOWNLOAD_URI] = audioUri
            }
        }
    }

    suspend fun addManualSeedChannel(channelId: String, channelTitle: String, handle: String) {
        val cleanId = channelId.trim()
        if (cleanId.isBlank()) return
        UserSettingsDataStore.getInstance(context).edit { prefs ->
            val existing = prefs[PreferencesKeys.MANUAL_SEED_CHANNELS] ?: emptySet()
            val filtered = existing.filterNot { it.startsWith("$cleanId|") }.toSet()
            prefs[PreferencesKeys.MANUAL_SEED_CHANNELS] = filtered + "$cleanId|$channelTitle|$handle"
        }
    }

    suspend fun removeManualSeedChannel(channelId: String) {
        val cleanId = channelId.trim()
        if (cleanId.isBlank()) return
        UserSettingsDataStore.getInstance(context).edit { prefs ->
            val existing = prefs[PreferencesKeys.MANUAL_SEED_CHANNELS] ?: emptySet()
            prefs[PreferencesKeys.MANUAL_SEED_CHANNELS] = existing.filterNot { it.startsWith("$cleanId|") }.toSet()
        }
    }
}

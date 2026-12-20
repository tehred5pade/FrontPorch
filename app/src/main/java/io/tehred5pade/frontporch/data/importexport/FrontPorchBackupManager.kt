package io.tehred5pade.frontporch.data.importexport

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.doublePreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import io.tehred5pade.frontporch.data.db.PodcastSubscriptionEntity
import io.tehred5pade.frontporch.data.db.SubscriptionDao
import io.tehred5pade.frontporch.data.db.SubscriptionEntity
import io.tehred5pade.frontporch.data.local.AffinityScoreEntity
import io.tehred5pade.frontporch.data.local.BlockedShortChannelEntity
import io.tehred5pade.frontporch.data.local.ChannelAffinityEntity
import io.tehred5pade.frontporch.data.local.ChannelWeightEntity
import io.tehred5pade.frontporch.data.local.DownloadedVideoEntity
import io.tehred5pade.frontporch.data.local.FrontPorchDatabase
import io.tehred5pade.frontporch.data.local.SeedTopicExpansionEntity
import io.tehred5pade.frontporch.data.local.SeedTopicWeightEntity
import io.tehred5pade.frontporch.data.local.SeenShortEntity
import io.tehred5pade.frontporch.data.local.ShortFeedbackEntity
import io.tehred5pade.frontporch.data.local.TagAffinityEntity
import io.tehred5pade.frontporch.data.local.WatchHistoryEntity
import io.tehred5pade.frontporch.data.playlist.Playlist
import io.tehred5pade.frontporch.data.playlist.PlaylistEntry
import io.tehred5pade.frontporch.data.playlist.PlaylistStore
import io.tehred5pade.frontporch.data.prefs.UserSettingsDataStore
import io.tehred5pade.frontporch.data.sponsorblock.SponsorBlockPreferences
import io.tehred5pade.frontporch.shorts.PoolChannelEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.InputStream
import java.io.OutputStream
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

data class ImportSummary(
    val channelsImported: Int,
    val podcastsImported: Int,
    val playlistsImported: Int,
    val algorithmEntriesImported: Int,
    val historyEntriesImported: Int,
    val settingsRestored: Boolean
)

object FrontPorchBackupManager {

    suspend fun exportBackup(
        context: Context,
        db: FrontPorchDatabase,
        subscriptionDao: SubscriptionDao,
        playlistStore: PlaylistStore
    ): String = withContext(Dispatchers.IO) {
        val root = JSONObject()
        root.put("version", 4)
        root.put("timestamp", System.currentTimeMillis())

        // 1. Settings (DataStore & SharedPreferences with typed values)
        val settingsObj = JSONObject()
        val dataStorePrefs = UserSettingsDataStore.getInstance(context).data.first()
        val dsMap = JSONObject()
        dataStorePrefs.asMap().forEach { (key, value) ->
            if (value != null) {
                val entryObj = JSONObject().apply {
                    put("type", when (value) {
                        is Boolean -> "boolean"
                        is Int -> "int"
                        is Long -> "long"
                        is Float -> "float"
                        is Double -> "double"
                        is Set<*> -> "stringSet"
                        else -> "string"
                    })
                    put("value", when (value) {
                        is Set<*> -> JSONArray(value.toList())
                        else -> value.toString()
                    })
                }
                dsMap.put(key.name, entryObj)
            }
        }
        settingsObj.put("user_settings", dsMap)

        val prefsNames = listOf(
            "frontporch_download_prefs",
            "frontporch_sponsorblock_prefs",
            "frontporch_theme_prefs",
            "frontporch_download_settings",
            "frontporch_updater_prefs"
        )
        val spObj = JSONObject()
        for (name in prefsNames) {
            val sp = context.getSharedPreferences(name, Context.MODE_PRIVATE)
            val spContent = JSONObject()
            sp.all.forEach { (k, v) ->
                if (v != null) {
                    val entryObj = JSONObject().apply {
                        put("type", when (v) {
                            is Boolean -> "boolean"
                            is Int -> "int"
                            is Long -> "long"
                            is Float -> "float"
                            is Set<*> -> "stringSet"
                            else -> "string"
                        })
                        put("value", when (v) {
                            is Set<*> -> JSONArray(v.toList())
                            else -> v.toString()
                        })
                    }
                    spContent.put(k, entryObj)
                }
            }
            spObj.put(name, spContent)
        }
        settingsObj.put("shared_preferences", spObj)
        root.put("settings", settingsObj)

        // 2. Channels (YouTube Subscriptions)
        val subscriptions = subscriptionDao.getAllOnce()
        val channelsArray = JSONArray()
        subscriptions.forEach { sub ->
            channelsArray.put(
                JSONObject().apply {
                    put("channelId", sub.channelId)
                    put("name", sub.name)
                    put("url", sub.url)
                    put("importedAt", sub.importedAt)
                    put("thumbnailUrl", sub.thumbnailUrl)
                    put("subscriberCountText", sub.subscriberCountText)
                }
            )
        }
        root.put("channels", channelsArray)

        // 2.5. Podcasts (Subscribed Podcasts)
        val podcastDao = db.podcastDao()
        val podcasts = podcastDao.getSubscriptionsOnce()
        val podcastsArray = JSONArray()
        podcasts.forEach { pod ->
            podcastsArray.put(
                JSONObject().apply {
                    put("podcastId", pod.podcastId)
                    put("title", pod.title)
                    put("author", pod.author)
                    put("artworkUrl", pod.artworkUrl)
                    put("feedUrl", pod.feedUrl)
                    put("description", pod.description)
                    put("mediaType", pod.mediaType)
                    put("subscribedAt", pod.subscribedAt)
                    put("lastRefreshedAt", pod.lastRefreshedAt)
                }
            )
        }
        root.put("podcasts", podcastsArray)

        // 3. Playlists
        val playlists = playlistStore.playlists.first()
        val playlistsArray = JSONArray()
        playlists.forEach { playlist ->
            val entriesArray = JSONArray()
            playlist.entries.forEach { entry ->
                entriesArray.put(
                    JSONObject().apply {
                        put("videoId", entry.videoId)
                        put("title", entry.title)
                        put("channelName", entry.channelName)
                        put("localVideoPath", entry.localVideoPath)
                        put("localThumbnailPath", entry.localThumbnailPath)
                        put("thumbnailUrl", entry.thumbnailUrl)
                    }
                )
            }
            playlistsArray.put(
                JSONObject().apply {
                    put("id", playlist.id)
                    put("name", playlist.name)
                    put("entries", entriesArray)
                }
            )
        }
        root.put("playlists", playlistsArray)

        // 4. YouTube Shorts Algorithm Data (Seed/Block lists, Feedback, Affinities, Pool Channels)
        val recommendationDao = db.recommendationDao()
        val algoObj = JSONObject()

        val feedbackList = recommendationDao.getAllFeedback()
        val feedbackArray = JSONArray()
        feedbackList.forEach { f ->
            feedbackArray.put(
                JSONObject().apply {
                    put("videoId", f.videoId)
                    put("channelId", f.channelId)
                    put("channelName", f.channelName)
                    put("title", f.title)
                    put("tags", f.tags)
                    put("feedbackType", f.feedbackType)
                    put("timestamp", f.timestamp)
                }
            )
        }
        algoObj.put("feedback", feedbackArray)

        val channelAffinities = recommendationDao.getAllChannelAffinities()
        val caArray = JSONArray()
        channelAffinities.forEach { ca ->
            caArray.put(
                JSONObject().apply {
                    put("channelId", ca.channelId)
                    put("channelName", ca.channelName)
                    put("score", ca.score.toDouble())
                    put("lastUpdated", ca.lastUpdated)
                }
            )
        }
        algoObj.put("channel_affinities", caArray)

        val tagAffinities = recommendationDao.getAllTagAffinities()
        val taArray = JSONArray()
        tagAffinities.forEach { ta ->
            taArray.put(
                JSONObject().apply {
                    put("tag", ta.tag)
                    put("score", ta.score.toDouble())
                    put("lastUpdated", ta.lastUpdated)
                }
            )
        }
        algoObj.put("tag_affinities", taArray)

        val affinityScores = recommendationDao.getAllAffinities()
        val asArray = JSONArray()
        affinityScores.forEach { a ->
            asArray.put(
                JSONObject().apply {
                    put("affinityKey", a.affinityKey)
                    put("type", a.type)
                    put("label", a.label)
                    put("score", a.score)
                    put("dislikeCount", a.dislikeCount)
                    put("muted", a.muted)
                    put("lastUpdated", a.lastUpdated)
                }
            )
        }
        algoObj.put("affinity_scores", asArray)

        val seenShorts = recommendationDao.getAllSeen()
        val seenArray = JSONArray()
        seenShorts.forEach { s ->
            seenArray.put(
                JSONObject().apply {
                    put("videoId", s.videoId)
                    put("timestamp", s.timestamp)
                    put("completionPercent", s.completionPercent)
                    put("implicitApplied", s.implicitApplied)
                }
            )
        }
        algoObj.put("seen_shorts", seenArray)

        val channelWeights = recommendationDao.getAllChannelWeights()
        val cwArray = JSONArray()
        channelWeights.forEach { cw ->
            cwArray.put(
                JSONObject().apply {
                    put("channelId", cw.channelId)
                    put("channelName", cw.channelName)
                    put("weight", cw.weight)
                    put("fullWatchCount", cw.fullWatchCount)
                    put("lastUpdated", cw.lastUpdated)
                }
            )
        }
        algoObj.put("shorts_channel_weights", cwArray)

        val topicWeights = recommendationDao.getAllSeedTopicWeights()
        val twArray = JSONArray()
        topicWeights.forEach { tw ->
            twArray.put(
                JSONObject().apply {
                    put("topic", tw.topic)
                    put("weight", tw.weight)
                    put("fullWatchCount", tw.fullWatchCount)
                    put("quickSwipeCount", tw.quickSwipeCount)
                    put("lastUpdated", tw.lastUpdated)
                }
            )
        }
        algoObj.put("shorts_seed_topic_weights", twArray)

        val seedExpansions = recommendationDao.getAllSeedExpansions()
        val seArray = JSONArray()
        seedExpansions.forEach { se ->
            seArray.put(
                JSONObject().apply {
                    put("seedTopic", se.seedTopic)
                    put("expandedPhrasesJson", se.expandedPhrasesJson)
                    put("createdAt", se.createdAt)
                }
            )
        }
        algoObj.put("seed_topic_expansions", seArray)

        val blockedChannels = recommendationDao.getBlockedChannels()
        val bcArray = JSONArray()
        blockedChannels.forEach { bc ->
            bcArray.put(
                JSONObject().apply {
                    put("channelId", bc.channelId)
                    put("channelName", bc.channelName)
                    put("blockedAt", bc.blockedAt)
                }
            )
        }
        algoObj.put("blocked_short_channels", bcArray)

        val poolChannels = db.twoHopShortsDao().getActivePoolChannels()
        val pcArray = JSONArray()
        poolChannels.forEach { pc ->
            pcArray.put(
                JSONObject().apply {
                    put("channelUrl", pc.channelUrl)
                    put("channelName", pc.channelName)
                    put("sourceTier", pc.sourceTier)
                    put("discoveredViaChannelUrl", pc.discoveredViaChannelUrl.orEmpty())
                    put("poolWeight", pc.poolWeight)
                    put("dislikeCount", pc.dislikeCount)
                    put("lastFetchedMs", pc.lastFetchedMs)
                }
            )
        }
        algoObj.put("shorts_pool_channels", pcArray)

        root.put("shorts_algorithm", algoObj)

        // 5. Watch / Playback History
        val historyList = db.watchHistoryDao().getHistoryOnce()
        val historyArray = JSONArray()
        historyList.forEach { h ->
            historyArray.put(
                JSONObject().apply {
                    put("videoId", h.videoId)
                    put("title", h.title)
                    put("channelTitle", h.channelTitle)
                    put("thumbnailUrl", h.thumbnailUrl)
                    put("duration", h.duration)
                    put("playbackPosition", h.playbackPosition)
                    put("watchedTimestamp", h.watchedTimestamp)
                }
            )
        }
        root.put("watch_history", historyArray)

        // 6. Downloaded Media Library Index
        val downloadedList = db.downloadedVideoDao().getAllDownloadedVideosOnce()
        val downloadedArray = JSONArray()
        downloadedList.forEach { dv ->
            downloadedArray.put(
                JSONObject().apply {
                    put("videoId", dv.videoId)
                    put("title", dv.title)
                    put("channelName", dv.channelName)
                    put("localVideoPath", dv.localVideoPath)
                    put("localThumbnailPath", dv.localThumbnailPath.orEmpty())
                    put("fileSizeBytes", dv.fileSizeBytes)
                    put("downloadedAtMs", dv.downloadedAtMs)
                    put("durationSeconds", dv.durationSeconds)
                    put("isShort", dv.isShort)
                    put("isWatched", dv.isWatched)
                }
            )
        }
        root.put("downloaded_videos", downloadedArray)

        return@withContext root.toString(2)
    }

    suspend fun exportBackupZip(
        context: Context,
        db: FrontPorchDatabase,
        subscriptionDao: SubscriptionDao,
        playlistStore: PlaylistStore,
        outputStream: OutputStream
    ) = withContext(Dispatchers.IO) {
        val jsonText = exportBackup(context, db, subscriptionDao, playlistStore)
        ZipOutputStream(outputStream).use { zip ->
            val entry = ZipEntry("backup.json")
            zip.putNextEntry(entry)
            zip.write(jsonText.toByteArray(Charsets.UTF_8))
            zip.closeEntry()
            zip.flush()
        }
    }

    suspend fun importBackupFromStream(
        context: Context,
        db: FrontPorchDatabase,
        subscriptionDao: SubscriptionDao,
        playlistStore: PlaylistStore,
        inputStream: InputStream
    ): Result<ImportSummary> = withContext(Dispatchers.IO) {
        runCatching {
            val bytes = inputStream.readBytes()
            val isZip = bytes.size >= 4 &&
                bytes[0] == 0x50.toByte() && bytes[1] == 0x4B.toByte() &&
                bytes[2] == 0x03.toByte() && bytes[3] == 0x04.toByte()

            val jsonText = if (isZip) {
                var extractedJson: String? = null
                ZipInputStream(bytes.inputStream()).use { zip ->
                    while (true) {
                        val entry = zip.nextEntry ?: break
                        if (entry.name.endsWith(".json", ignoreCase = true)) {
                            extractedJson = zip.bufferedReader(Charsets.UTF_8).readText()
                            break
                        }
                    }
                }
                extractedJson ?: error("No backup.json found inside the ZIP archive")
            } else {
                bytes.toString(Charsets.UTF_8)
            }

            importBackup(context, db, subscriptionDao, playlistStore, jsonText).getOrThrow()
        }
    }

    suspend fun importBackup(
        context: Context,
        db: FrontPorchDatabase,
        subscriptionDao: SubscriptionDao,
        playlistStore: PlaylistStore,
        jsonString: String
    ): Result<ImportSummary> = withContext(Dispatchers.IO) {
        runCatching {
            val root = JSONObject(jsonString)

            // 1. Restore / Merge Settings
            var settingsRestored = false
            val settingsObj = root.optJSONObject("settings")
            if (settingsObj != null) {
                val dsMap = settingsObj.optJSONObject("user_settings")
                if (dsMap != null) {
                    UserSettingsDataStore.getInstance(context).edit { prefs ->
                        val keys = dsMap.keys()
                        while (keys.hasNext()) {
                            val keyName = keys.next()
                            val entryObj = dsMap.optJSONObject(keyName)
                            if (entryObj != null) {
                                val type = entryObj.optString("type", "string")
                                val rawVal = entryObj.opt("value") ?: continue
                                when (type) {
                                    "boolean" -> {
                                        val b = rawVal.toString().toBooleanStrictOrNull() ?: continue
                                        prefs[booleanPreferencesKey(keyName)] = b
                                    }
                                    "int" -> {
                                        val i = rawVal.toString().toIntOrNull() ?: continue
                                        prefs[intPreferencesKey(keyName)] = i
                                    }
                                    "long" -> {
                                        val l = rawVal.toString().toLongOrNull() ?: continue
                                        prefs[longPreferencesKey(keyName)] = l
                                    }
                                    "float" -> {
                                        val f = rawVal.toString().toFloatOrNull() ?: continue
                                        prefs[floatPreferencesKey(keyName)] = f
                                    }
                                    "double" -> {
                                        val d = rawVal.toString().toDoubleOrNull() ?: continue
                                        prefs[doublePreferencesKey(keyName)] = d
                                    }
                                    "stringSet" -> {
                                        val arr = entryObj.optJSONArray("value")
                                        val set = mutableSetOf<String>()
                                        if (arr != null) {
                                            for (i in 0 until arr.length()) {
                                                set.add(arr.optString(i))
                                            }
                                        }
                                        prefs[stringSetPreferencesKey(keyName)] = set
                                    }
                                    else -> {
                                        prefs[stringPreferencesKey(keyName)] = rawVal.toString()
                                    }
                                }
                            } else {
                                prefs[stringPreferencesKey(keyName)] = dsMap.optString(keyName)
                            }
                        }
                    }
                }

                val spObj = settingsObj.optJSONObject("shared_preferences")
                if (spObj != null) {
                    val spKeys = spObj.keys()
                    while (spKeys.hasNext()) {
                        val prefsName = spKeys.next()
                        val content = spObj.optJSONObject(prefsName) ?: continue
                        val prefs = context.getSharedPreferences(prefsName, Context.MODE_PRIVATE)
                        val editor = prefs.edit()
                        val contentKeys = content.keys()
                        while (contentKeys.hasNext()) {
                            val k = contentKeys.next()
                            val entryObj = content.optJSONObject(k)
                            if (entryObj != null) {
                                val type = entryObj.optString("type", "string")
                                val rawVal = entryObj.opt("value") ?: continue
                                when (type) {
                                    "boolean" -> editor.putBoolean(k, rawVal.toString().toBoolean())
                                    "int" -> editor.putInt(k, rawVal.toString().toIntOrNull() ?: 0)
                                    "long" -> editor.putLong(k, rawVal.toString().toLongOrNull() ?: 0L)
                                    "float" -> editor.putFloat(k, rawVal.toString().toFloatOrNull() ?: 0f)
                                    "stringSet" -> {
                                        val arr = entryObj.optJSONArray("value")
                                        val set = mutableSetOf<String>()
                                        if (arr != null) {
                                            for (i in 0 until arr.length()) {
                                                set.add(arr.optString(i))
                                            }
                                        }
                                        editor.putStringSet(k, set)
                                    }
                                    else -> editor.putString(k, rawVal.toString())
                                }
                            } else {
                                editor.putString(k, content.optString(k))
                            }
                        }
                        editor.apply()
                    }
                    SponsorBlockPreferences.init(context)
                }
                settingsRestored = true
            }

            // 2. Merge / Add Channels (YouTube Subscriptions)
            var channelsCount = 0
            val channelsArray = root.optJSONArray("channels")
            if (channelsArray != null) {
                val subList = buildList {
                    for (i in 0 until channelsArray.length()) {
                        val obj = channelsArray.optJSONObject(i) ?: continue
                        val channelId = obj.optString("channelId")
                        val name = obj.optString("name")
                        if (channelId.isBlank() || name.isBlank()) continue
                        add(
                            SubscriptionEntity(
                                channelId = channelId,
                                name = name,
                                url = obj.optString("url", "https://www.youtube.com/channel/$channelId"),
                                importedAt = obj.optLong("importedAt", System.currentTimeMillis()),
                                thumbnailUrl = obj.optString("thumbnailUrl", ""),
                                subscriberCountText = obj.optString("subscriberCountText", "")
                            )
                        )
                    }
                }
                if (subList.isNotEmpty()) {
                    subscriptionDao.insertAll(subList)
                    channelsCount = subList.size
                }
            }

            // 2.5. Merge / Add Podcasts
            var podcastsCount = 0
            val podcastsArray = root.optJSONArray("podcasts") ?: root.optJSONArray("podcast_subscriptions")
            if (podcastsArray != null) {
                val podcastDao = db.podcastDao()
                for (i in 0 until podcastsArray.length()) {
                    val obj = podcastsArray.optJSONObject(i) ?: continue
                    val podcastId = obj.optString("podcastId").ifBlank { obj.optString("id") }
                    val title = obj.optString("title").ifBlank { obj.optString("name") }
                    if (podcastId.isBlank() || title.isBlank()) continue
                    podcastDao.upsertSubscription(
                        PodcastSubscriptionEntity(
                            podcastId = podcastId,
                            title = title,
                            author = obj.optString("author", obj.optString("channelName", "")),
                            artworkUrl = obj.optString("artworkUrl", obj.optString("thumbnailUrl", "")),
                            feedUrl = obj.optString("feedUrl", obj.optString("url", "")),
                            description = obj.optString("description", ""),
                            mediaType = obj.optString("mediaType", "AUDIO"),
                            subscribedAt = obj.optLong("subscribedAt", System.currentTimeMillis()),
                            lastRefreshedAt = obj.optLong("lastRefreshedAt", 0L)
                        )
                    )
                    podcastsCount++
                }
            }

            // 3. Merge Playlists
            var playlistsCount = 0
            val playlistsArray = root.optJSONArray("playlists")
            if (playlistsArray != null) {
                val imported = buildList {
                    for (i in 0 until playlistsArray.length()) {
                        val obj = playlistsArray.optJSONObject(i) ?: continue
                        val id = obj.optString("id").ifBlank { UUID.randomUUID().toString() }
                        val name = obj.optString("name")
                        if (name.isBlank()) continue
                        val entryArr = obj.optJSONArray("entries") ?: JSONArray()
                        val entries = buildList {
                            for (j in 0 until entryArr.length()) {
                                val entryObj = entryArr.optJSONObject(j) ?: continue
                                val videoId = entryObj.optString("videoId")
                                if (videoId.isBlank()) continue
                                add(
                                    PlaylistEntry(
                                        videoId = videoId,
                                        title = entryObj.optString("title"),
                                        channelName = entryObj.optString("channelName"),
                                        localVideoPath = entryObj.optString("localVideoPath").ifBlank { null },
                                        localThumbnailPath = entryObj.optString("localThumbnailPath").ifBlank { null },
                                        thumbnailUrl = entryObj.optString("thumbnailUrl").ifBlank { null }
                                    )
                                )
                            }
                        }
                        add(Playlist(id, name, entries))
                    }
                }
                playlistsCount = playlistStore.mergeImported(imported)
            }

            // 4. Merge Shorts Algorithm & Seed/Block Lists
            var algoCount = 0
            val recommendationDao = db.recommendationDao()
            val algoObj = root.optJSONObject("shorts_algorithm")
            if (algoObj != null) {
                val feedbackArr = algoObj.optJSONArray("feedback")
                if (feedbackArr != null) {
                    for (i in 0 until feedbackArr.length()) {
                        val obj = feedbackArr.optJSONObject(i) ?: continue
                        val videoId = obj.optString("videoId")
                        if (videoId.isBlank()) continue
                        recommendationDao.insertFeedback(
                            ShortFeedbackEntity(
                                videoId = videoId,
                                channelId = obj.optString("channelId"),
                                channelName = obj.optString("channelName"),
                                title = obj.optString("title"),
                                tags = obj.optString("tags"),
                                feedbackType = obj.optString("feedbackType", "LIKE"),
                                timestamp = obj.optLong("timestamp", System.currentTimeMillis())
                            )
                        )
                        algoCount++
                    }
                }

                val caArr = algoObj.optJSONArray("channel_affinities")
                if (caArr != null) {
                    for (i in 0 until caArr.length()) {
                        val obj = caArr.optJSONObject(i) ?: continue
                        val channelId = obj.optString("channelId")
                        if (channelId.isBlank()) continue
                        recommendationDao.upsertChannelAffinity(
                            ChannelAffinityEntity(
                                channelId = channelId,
                                channelName = obj.optString("channelName"),
                                score = obj.optDouble("score", 3.0).toFloat(),
                                lastUpdated = obj.optLong("lastUpdated", System.currentTimeMillis())
                            )
                        )
                        algoCount++
                    }
                }

                val taArr = algoObj.optJSONArray("tag_affinities")
                if (taArr != null) {
                    for (i in 0 until taArr.length()) {
                        val obj = taArr.optJSONObject(i) ?: continue
                        val tag = obj.optString("tag")
                        if (tag.isBlank()) continue
                        recommendationDao.upsertTagAffinity(
                            TagAffinityEntity(
                                tag = tag,
                                score = obj.optDouble("score", 0.0).toFloat(),
                                lastUpdated = obj.optLong("lastUpdated", System.currentTimeMillis())
                            )
                        )
                        algoCount++
                    }
                }

                val asArr = algoObj.optJSONArray("affinity_scores")
                if (asArr != null) {
                    for (i in 0 until asArr.length()) {
                        val obj = asArr.optJSONObject(i) ?: continue
                        val key = obj.optString("affinityKey")
                        if (key.isBlank()) continue
                        recommendationDao.upsertAffinity(
                            AffinityScoreEntity(
                                affinityKey = key,
                                type = obj.optString("type", "CHANNEL"),
                                label = obj.optString("label", ""),
                                score = obj.optDouble("score", 0.0),
                                dislikeCount = obj.optInt("dislikeCount", 0),
                                muted = obj.optBoolean("muted", false),
                                lastUpdated = obj.optLong("lastUpdated", System.currentTimeMillis())
                            )
                        )
                        algoCount++
                    }
                }

                val seenArr = algoObj.optJSONArray("seen_shorts")
                if (seenArr != null) {
                    for (i in 0 until seenArr.length()) {
                        val obj = seenArr.optJSONObject(i) ?: continue
                        val videoId = obj.optString("videoId")
                        if (videoId.isBlank()) continue
                        recommendationDao.insertSeen(
                            SeenShortEntity(
                                videoId = videoId,
                                timestamp = obj.optLong("timestamp", System.currentTimeMillis()),
                                completionPercent = obj.optDouble("completionPercent", 0.0),
                                implicitApplied = obj.optBoolean("implicitApplied", false)
                            )
                        )
                        algoCount++
                    }
                }

                val cwArr = algoObj.optJSONArray("shorts_channel_weights")
                if (cwArr != null) {
                    for (i in 0 until cwArr.length()) {
                        val obj = cwArr.optJSONObject(i) ?: continue
                        val channelId = obj.optString("channelId")
                        if (channelId.isBlank()) continue
                        recommendationDao.upsertChannelWeight(
                            ChannelWeightEntity(
                                channelId = channelId,
                                channelName = obj.optString("channelName"),
                                weight = obj.optDouble("weight", 1.0),
                                fullWatchCount = obj.optInt("fullWatchCount", 0),
                                lastUpdated = obj.optLong("lastUpdated", System.currentTimeMillis())
                            )
                        )
                        algoCount++
                    }
                }

                val twArr = algoObj.optJSONArray("shorts_seed_topic_weights")
                if (twArr != null) {
                    for (i in 0 until twArr.length()) {
                        val obj = twArr.optJSONObject(i) ?: continue
                        val topic = obj.optString("topic")
                        if (topic.isBlank()) continue
                        recommendationDao.upsertSeedTopicWeight(
                            SeedTopicWeightEntity(
                                topic = topic,
                                weight = obj.optDouble("weight", 1.0),
                                fullWatchCount = obj.optInt("fullWatchCount", 0),
                                quickSwipeCount = obj.optInt("quickSwipeCount", 0),
                                lastUpdated = obj.optLong("lastUpdated", System.currentTimeMillis())
                            )
                        )
                        algoCount++
                    }
                }

                val seArr = algoObj.optJSONArray("seed_topic_expansions")
                if (seArr != null) {
                    for (i in 0 until seArr.length()) {
                        val obj = seArr.optJSONObject(i) ?: continue
                        val topic = obj.optString("seedTopic")
                        if (topic.isBlank()) continue
                        recommendationDao.upsertSeedExpansion(
                            SeedTopicExpansionEntity(
                                seedTopic = topic,
                                expandedPhrasesJson = obj.optString("expandedPhrasesJson", "[]"),
                                createdAt = obj.optLong("createdAt", System.currentTimeMillis())
                            )
                        )
                        algoCount++
                    }
                }

                val bcArr = algoObj.optJSONArray("blocked_short_channels")
                if (bcArr != null) {
                    for (i in 0 until bcArr.length()) {
                        val obj = bcArr.optJSONObject(i) ?: continue
                        val channelId = obj.optString("channelId")
                        if (channelId.isBlank()) continue
                        recommendationDao.insertBlockedChannel(
                            BlockedShortChannelEntity(
                                channelId = channelId,
                                channelName = obj.optString("channelName"),
                                blockedAt = obj.optLong("blockedAt", System.currentTimeMillis())
                            )
                        )
                        algoCount++
                    }
                }

                val pcArr = algoObj.optJSONArray("shorts_pool_channels")
                if (pcArr != null) {
                    val twoHopDao = db.twoHopShortsDao()
                    for (i in 0 until pcArr.length()) {
                        val obj = pcArr.optJSONObject(i) ?: continue
                        val channelUrl = obj.optString("channelUrl")
                        if (channelUrl.isBlank()) continue
                        twoHopDao.upsertChannel(
                            PoolChannelEntity(
                                channelUrl = channelUrl,
                                channelName = obj.optString("channelName"),
                                sourceTier = obj.optInt("sourceTier", 1),
                                discoveredViaChannelUrl = obj.optString("discoveredViaChannelUrl").takeIf { it.isNotBlank() },
                                poolWeight = obj.optDouble("poolWeight", 1.0),
                                dislikeCount = obj.optInt("dislikeCount", 0),
                                lastFetchedMs = obj.optLong("lastFetchedMs", System.currentTimeMillis())
                            )
                        )
                        algoCount++
                    }
                }
            }

            // 5. Merge Watch / Playback History
            var historyCount = 0
            val historyArr = root.optJSONArray("watch_history")
            if (historyArr != null) {
                val watchDao = db.watchHistoryDao()
                for (i in 0 until historyArr.length()) {
                    val obj = historyArr.optJSONObject(i) ?: continue
                    val videoId = obj.optString("videoId")
                    if (videoId.isBlank()) continue
                    watchDao.insertHistory(
                        WatchHistoryEntity(
                            videoId = videoId,
                            title = obj.optString("title"),
                            channelTitle = obj.optString("channelTitle"),
                            thumbnailUrl = obj.optString("thumbnailUrl"),
                            duration = obj.optLong("duration", 0L),
                            playbackPosition = obj.optLong("playbackPosition", 0L),
                            watchedTimestamp = obj.optLong("watchedTimestamp", System.currentTimeMillis())
                        )
                    )
                    historyCount++
                }
            }

            // 6. Merge Downloaded Media Library Index
            val downloadedArr = root.optJSONArray("downloaded_videos")
            if (downloadedArr != null) {
                val downloadedDao = db.downloadedVideoDao()
                for (i in 0 until downloadedArr.length()) {
                    val obj = downloadedArr.optJSONObject(i) ?: continue
                    val videoId = obj.optString("videoId")
                    if (videoId.isBlank()) continue
                    downloadedDao.upsert(
                        DownloadedVideoEntity(
                            videoId = videoId,
                            title = obj.optString("title"),
                            channelName = obj.optString("channelName"),
                            localVideoPath = obj.optString("localVideoPath"),
                            localThumbnailPath = obj.optString("localThumbnailPath").takeIf { it.isNotBlank() },
                            fileSizeBytes = obj.optLong("fileSizeBytes", 0L),
                            downloadedAtMs = obj.optLong("downloadedAtMs", System.currentTimeMillis()),
                            durationSeconds = obj.optInt("durationSeconds", 0),
                            isShort = obj.optBoolean("isShort", false),
                            isWatched = obj.optBoolean("isWatched", false)
                        )
                    )
                }
            }

            ImportSummary(
                channelsImported = channelsCount,
                podcastsImported = podcastsCount,
                playlistsImported = playlistsCount,
                algorithmEntriesImported = algoCount,
                historyEntriesImported = historyCount,
                settingsRestored = settingsRestored
            )
        }
    }
}

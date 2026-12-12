package io.tehred5pade.frontporch.subscriptions

import io.tehred5pade.frontporch.data.db.SubscriptionDao
import io.tehred5pade.frontporch.data.db.SubscriptionEntity
import java.io.InputStream

class SubscriptionRepository(
    private val subscriptionDao: SubscriptionDao,
    private val feedGenerator: SubscriptionFeedGenerator
) {
    /**
     * Imports either a Google Takeout CSV or NewPipe JSON file, saves to Room,
     * and regenerates the on-device OPML feed with a bottom Toast.
     */
    suspend fun importSubscriptions(
        fileName: String,
        inputStream: InputStream
    ): Int {
        val parsed = if (fileName.endsWith(".json", ignoreCase = true)) {
            feedGenerator.parseNewPipeJson(inputStream)
        } else {
            feedGenerator.parseGoogleTakeoutCsv(inputStream)
        }

        if (parsed.isNotEmpty()) {
            val entities = parsed.map {
                SubscriptionEntity(
                    channelId = it.channelId,
                    name = it.channelName,
                    url = it.channelUrl
                )
            }
            subscriptionDao.insertAll(entities)
            val allChannels = subscriptionDao.getAllOnce().map { ChannelSyncMeta(it.channelId, it.name) }
            feedGenerator.updateOnDeviceOpmlFeed(allChannels, notifyUser = true)
        }
        return parsed.size
    }

    /**
     * Subscribes to a channel and auto-updates the on-device OPML feed generator.
     */
    suspend fun subscribe(channelId: String, channelName: String) {
        subscriptionDao.insertSubscription(
            SubscriptionEntity(
                channelId = channelId,
                name = channelName,
                url = "https://www.youtube.com/channel/$channelId"
            )
        )
        val allChannels = subscriptionDao.getAllOnce().map { ChannelSyncMeta(it.channelId, it.name) }
        feedGenerator.updateOnDeviceOpmlFeed(allChannels, notifyUser = true)
    }

    /**
     * Unsubscribes from a channel and auto-updates the on-device OPML feed generator.
     */
    suspend fun unsubscribe(channelId: String) {
        subscriptionDao.deleteSubscription(channelId)
        val allChannels = subscriptionDao.getAllOnce().map { ChannelSyncMeta(it.channelId, it.name) }
        feedGenerator.updateOnDeviceOpmlFeed(allChannels, notifyUser = true)
    }
}

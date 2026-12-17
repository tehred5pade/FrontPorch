package io.tehred5pade.frontporch

import io.tehred5pade.frontporch.data.util.ShortCandidate
import io.tehred5pade.frontporch.data.util.isLikelySpam
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ShortSpamFilterTest {

    private fun candidate(
        title: String = "A perfectly normal short",
        channelId: String = "UC123",
        viewCount: Long? = 100_000L,
        durationSeconds: Int? = 30
    ) = ShortCandidate(
        videoId = "vid1234567",
        title = title,
        channelId = channelId,
        viewCount = viewCount,
        durationSeconds = durationSeconds
    )

    @Test
    fun `normal short passes`() {
        assertFalse(isLikelySpam(candidate(), emptySet(), emptyMap(), isSubscribed = false))
    }

    @Test
    fun `blocked channel is spam`() {
        assertTrue(
            isLikelySpam(
                candidate(channelId = "UCblocked"),
                blockedChannels = setOf("UCblocked"),
                recentChannelCounts = emptyMap(),
                isSubscribed = true
            )
        )
    }

    @Test
    fun `channel flood cap at two recent`() {
        val counts = mapOf("UC123" to 2)
        assertTrue(isLikelySpam(candidate(), emptySet(), counts, isSubscribed = false))
        assertFalse(
            isLikelySpam(candidate(), emptySet(), mapOf("UC123" to 1), isSubscribed = false)
        )
    }

    @Test
    fun `duration bounds`() {
        assertTrue(isLikelySpam(candidate(durationSeconds = 6), emptySet(), emptyMap(), false))
        assertTrue(isLikelySpam(candidate(durationSeconds = 181), emptySet(), emptyMap(), false))
        assertFalse(isLikelySpam(candidate(durationSeconds = 7), emptySet(), emptyMap(), false))
        assertFalse(isLikelySpam(candidate(durationSeconds = 180), emptySet(), emptyMap(), false))
        // Unknown duration is not penalized.
        assertFalse(isLikelySpam(candidate(durationSeconds = null), emptySet(), emptyMap(), false))
    }

    @Test
    fun `view gate skips subscribed exemption`() {
        assertTrue(isLikelySpam(candidate(viewCount = 14_999L), emptySet(), emptyMap(), false))
        assertFalse(isLikelySpam(candidate(viewCount = 14_999L), emptySet(), emptyMap(), true))
        assertFalse(isLikelySpam(candidate(viewCount = 15_000L), emptySet(), emptyMap(), false))
        // Unknown views are not penalized.
        assertFalse(isLikelySpam(candidate(viewCount = null), emptySet(), emptyMap(), false))
    }

    @Test
    fun `hashtag stuffing`() {
        assertTrue(
            isLikelySpam(
                candidate(title = "check this #shorts #viral #fyp #trending"),
                emptySet(), emptyMap(), false
            )
        )
        assertFalse(
            isLikelySpam(
                candidate(title = "check this #shorts #viral #fyp"),
                emptySet(), emptyMap(), false
            )
        )
    }

    @Test
    fun `all caps bait`() {
        assertTrue(
            isLikelySpam(
                candidate(title = "YOU WONT BELIEVE THIS ONE"),
                emptySet(), emptyMap(), false
            )
        )
        assertFalse(
            isLikelySpam(
                candidate(title = "You Wont Believe This One"),
                emptySet(), emptyMap(), false
            )
        )
    }
}

package io.tehred5pade.frontporch

import io.tehred5pade.frontporch.ui.feed.ThumbnailFailureTracker
import io.tehred5pade.frontporch.ui.feed.ThumbnailUrlCandidates
import io.tehred5pade.frontporch.ui.feed.loadThumbnailWithRetry
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class YouTubeThumbnailRetryTest {

    @Test
    fun cancelledFetchDoesNotMarkThumbnailAsFailing() = runBlocking {
        var nowMs = 1_000L
        val tracker = ThumbnailFailureTracker(clockMs = { nowMs })

        var threwCancel = false
        try {
            loadThumbnailWithRetry<String>(
                cacheKey = "id:abc12345678",
                failureTracker = tracker,
                delayFn = { ms -> nowMs += ms }
            ) {
                throw CancellationException("Scrolled off screen")
            }
        } catch (_: CancellationException) {
            threwCancel = true
        }

        assertTrue("CancellationException must propagate", threwCancel)
        assertFalse("Cancelled fetch must not put key into failure cooldown", tracker.isFailing("id:abc12345678"))
        assertEquals(0L, tracker.remainingCooldownMs("id:abc12345678"))
    }

    @Test
    fun existingCooldownDoesNotConsumeRetryAttempts() = runBlocking {
        var nowMs = 10_000L
        val tracker = ThumbnailFailureTracker(clockMs = { nowMs })
        // Put key in cooldown as if an earlier attempt had failed.
        val initialBackoff = tracker.recordFailure("id:vid1")
        assertTrue(initialBackoff > 0L)
        assertTrue(tracker.isFailing("id:vid1"))

        var fetchCount = 0
        val delays = mutableListOf<Long>()
        val result = loadThumbnailWithRetry(
            cacheKey = "id:vid1",
            failureTracker = tracker,
            maxAttempts = 3,
            delayFn = { ms ->
                delays.add(ms)
                nowMs += ms
            }
        ) {
            fetchCount++
            if (fetchCount == 1) "decoded-bitmap" else null
        }

        assertEquals("decoded-bitmap", result)
        assertEquals("Should wait out cooldown and then perform a real fetch", 1, fetchCount)
        assertEquals(listOf(initialBackoff), delays)
        assertFalse("Success must clear failure cooldown", tracker.isFailing("id:vid1"))
    }

    @Test
    fun transientFailureRetriesAndRecovers() = runBlocking {
        var nowMs = 5_000L
        val tracker = ThumbnailFailureTracker(clockMs = { nowMs })

        var fetchCount = 0
        val result = loadThumbnailWithRetry(
            cacheKey = "id:vid2",
            failureTracker = tracker,
            maxAttempts = 3,
            delayFn = { ms -> nowMs += ms }
        ) {
            fetchCount++
            if (fetchCount < 3) null else "recovered"
        }

        assertEquals("recovered", result)
        assertEquals(3, fetchCount)
        assertFalse(tracker.isFailing("id:vid2"))
    }

    @Test
    fun persistentFailureCapsAtMaxAttemptsWithBackoff() = runBlocking {
        var nowMs = 0L
        val tracker = ThumbnailFailureTracker(clockMs = { nowMs })
        val delays = mutableListOf<Long>()

        var fetchCount = 0
        val result = loadThumbnailWithRetry<String>(
            cacheKey = "id:missing",
            failureTracker = tracker,
            maxAttempts = 3,
            delayFn = { ms ->
                delays.add(ms)
                nowMs += ms
            }
        ) {
            fetchCount++
            null
        }

        assertNull(result)
        assertEquals(3, fetchCount)
        assertEquals(listOf(3_000L, 8_000L), delays)
        assertTrue(tracker.isFailing("id:missing"))
    }

    @Test
    fun candidateUrlsIncludeFallbacksAndMatchPrefetchPrimaryUrl() {
        val videoId = "dQw4w9WgXcQ"
        val candidates = ThumbnailUrlCandidates.build(videoId = videoId, suppliedUrl = null)
        assertEquals(
            listOf(
                "https://i.ytimg.com/vi/dQw4w9WgXcQ/hqdefault.jpg",
                "https://i.ytimg.com/vi/dQw4w9WgXcQ/mqdefault.jpg",
                "https://img.youtube.com/vi/dQw4w9WgXcQ/0.jpg"
            ),
            candidates
        )
        assertEquals(candidates.first(), ThumbnailUrlCandidates.primaryUrl(videoId))

        val withSupplied = ThumbnailUrlCandidates.build(
            videoId = videoId,
            suppliedUrl = "https://i.ytimg.com/vi/dQw4w9WgXcQ/oar2.jpg"
        )
        assertEquals("https://i.ytimg.com/vi/dQw4w9WgXcQ/oar2.jpg", withSupplied.first())
        assertTrue(withSupplied.contains("https://i.ytimg.com/vi/dQw4w9WgXcQ/hqdefault.jpg"))
    }
}

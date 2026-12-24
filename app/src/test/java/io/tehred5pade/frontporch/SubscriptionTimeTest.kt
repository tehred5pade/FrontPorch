package io.tehred5pade.frontporch

import io.tehred5pade.frontporch.data.innertube.SubscriptionFeedService
import io.tehred5pade.frontporch.data.innertube.formatRelativeTime
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Test

class SubscriptionTimeTest {

    private fun agoMs(value: Long, unitMs: Long): Long =
        System.currentTimeMillis() - value * unitMs

    @Test
    fun relativeTimeUsesWeeksMonthsYears() {
        val now = System.currentTimeMillis()
        assertEquals("1m ago", formatRelativeTime(now - 30_000L))
        assertEquals("1h ago", formatRelativeTime(agoMs(1, 3_600_000L)))
        assertEquals("3d ago", formatRelativeTime(agoMs(3, 86_400_000L)))
        assertEquals("1w ago", formatRelativeTime(agoMs(10, 86_400_000L)))
        assertEquals("3w ago", formatRelativeTime(agoMs(27, 86_400_000L)))
        assertEquals("1mo ago", formatRelativeTime(agoMs(45, 86_400_000L)))
        assertEquals("1y ago", formatRelativeTime(agoMs(400, 86_400_000L)))
        assertEquals("2y ago", formatRelativeTime(agoMs(800, 86_400_000L)))
        assertEquals("", formatRelativeTime(0L))
        assertEquals("", formatRelativeTime(now + 3_600_000L))
    }

    @Test
    fun accessibilityDurationIgnoresTitleNumbers() {
        val service = SubscriptionFeedService(OkHttpClient())
        assertEquals(
            22 * 60 + 48,
            service.parseAccessibilityDuration(
                "10 Minutes of Prayer - 22 minutes, 48 seconds - Some Channel - 1M views - 3 days ago - play video"
            )
        )
        assertEquals(
            3600 + 2 * 60 + 3,
            service.parseAccessibilityDuration(
                "Title - 1 hour, 2 minutes, 3 seconds - Chan - 5 views - 1 hour ago - play video"
            )
        )
        assertEquals(22 * 60 + 48, service.parseAccessibilityDuration("22 minutes, 48 seconds"))
        assertEquals(0, service.parseAccessibilityDuration(""))
    }
}

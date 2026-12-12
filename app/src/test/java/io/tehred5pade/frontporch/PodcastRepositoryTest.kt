package io.tehred5pade.frontporch

import io.tehred5pade.frontporch.data.podcast.ApplePodcastRepository
import io.tehred5pade.frontporch.data.podcast.PodcastEpisode
import io.tehred5pade.frontporch.data.podcast.PodcastMediaFilter
import io.tehred5pade.frontporch.data.podcast.PodcastMediaType
import io.tehred5pade.frontporch.data.podcast.PodcastUpdateScheduler
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Calendar
import java.util.TimeZone

class PodcastRepositoryTest {

    @Test
    fun parseDurationMs_hoursMinutesSeconds() {
        assertEquals(45_000L, ApplePodcastRepository.parseDurationMs("45"))
        assertEquals(1_025_000L, ApplePodcastRepository.parseDurationMs("17:05"))
        assertEquals(3_723_000L, ApplePodcastRepository.parseDurationMs("01:02:03"))
        assertEquals(0L, ApplePodcastRepository.parseDurationMs("not-a-duration"))
    }

    @Test
    fun podcastMediaType_fromEpisodeMimeTypes() {
        val episodes = listOf(
            episode("audio-1", "audio/mpeg"),
            episode("audio-2", "audio/mp4")
        )
        assertEquals(PodcastMediaType.AUDIO, ApplePodcastRepository.podcastMediaType(episodes))

        val videoOnly = listOf(episode("video-1", "video/mp4"))
        assertEquals(PodcastMediaType.VIDEO, ApplePodcastRepository.podcastMediaType(videoOnly))

        val mixed = episodes + episode("video-2", "video/mp4")
        assertEquals(PodcastMediaType.MIXED, ApplePodcastRepository.podcastMediaType(mixed))
        assertEquals(PodcastMediaType.UNKNOWN, ApplePodcastRepository.podcastMediaType(emptyList()))
    }

    @Test
    fun mediaFilter_hidesOppositeMediaType() {
        assertTrue(PodcastMediaFilter.AUDIO_ONLY.matches(PodcastMediaType.AUDIO))
        assertTrue(PodcastMediaFilter.AUDIO_ONLY.matches(PodcastMediaType.MIXED))
        assertFalse(PodcastMediaFilter.AUDIO_ONLY.matches(PodcastMediaType.VIDEO))
        assertTrue(PodcastMediaFilter.VIDEO_ONLY.matches(PodcastMediaType.VIDEO))
        assertTrue(PodcastMediaFilter.VIDEO_ONLY.matches(PodcastMediaType.MIXED))
        assertFalse(PodcastMediaFilter.VIDEO_ONLY.matches(PodcastMediaType.AUDIO))
        assertFalse(PodcastMediaFilter.AUDIO_ONLY.matches(PodcastMediaType.UNKNOWN))
        assertFalse(PodcastMediaFilter.VIDEO_ONLY.matches(PodcastMediaType.UNKNOWN))
        assertTrue(PodcastMediaFilter.ALL.matches(PodcastMediaType.MIXED))
    }

    @Test
    fun nextNoonOrMidnight_returnsFollowingNoonOrMidnight() {
        val utc = TimeZone.getTimeZone("UTC")

        assertEquals(utc(2026, 1, 1, 12, 0), PodcastUpdateScheduler.nextNoonOrMidnight(utc(2026, 1, 1, 9, 30), utc))
        assertEquals(utc(2026, 1, 2, 0, 0), PodcastUpdateScheduler.nextNoonOrMidnight(utc(2026, 1, 1, 13, 30), utc))
        assertEquals(utc(2026, 1, 2, 0, 0), PodcastUpdateScheduler.nextNoonOrMidnight(utc(2026, 1, 1, 12, 0), utc))
        assertEquals(utc(2026, 1, 1, 12, 0), PodcastUpdateScheduler.nextNoonOrMidnight(utc(2026, 1, 1, 0, 0), utc))
    }



    private fun episode(id: String, mimeType: String) = PodcastEpisode(
        id = id,
        podcastId = "podcast",
        podcastTitle = "Podcast",
        title = "Episode",
        description = "",
        publishedAt = 0L,
        durationMs = 0L,
        mediaUrl = "https://example.com/$id",
        mimeType = mimeType,
        artworkUrl = ""
    )

    private fun utc(year: Int, month: Int, day: Int, hour: Int, minute: Int): Long =
        Calendar.getInstance(TimeZone.getTimeZone("UTC")).apply {
            clear()
            set(year, month - 1, day, hour, minute, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis
}

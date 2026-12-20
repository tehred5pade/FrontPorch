package io.tehred5pade.frontporch

import io.tehred5pade.frontporch.data.prefs.SongFeedback
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SongFeedbackTest {

    @Test
    fun matchesDecoratedTitleVariants() {
        val disliked = SongFeedback.storageKeys("Blinding Lights", "The Weeknd")
        assertTrue(
            SongFeedback.isDisliked(
                disliked,
                "Blinding Lights (Official Music Video)",
                "The Weeknd"
            )
        )
        assertTrue(
            SongFeedback.isDisliked(
                disliked,
                "Blinding Lights [Lyrics]",
                "The Weeknd - Topic"
            )
        )
    }

    @Test
    fun matchesLegacyTitleOnlyEntries() {
        assertTrue(SongFeedback.isDisliked(setOf("Blinding Lights"), "Blinding Lights", "The Weeknd"))
        assertFalse(SongFeedback.isDisliked(setOf("Blinding Lights"), "Save Your Tears", "The Weeknd"))
    }

    @Test
    fun matchesVideoIdEvenWhenTitlesDiffer() {
        val disliked = SongFeedback.storageKeys("Some Live Version", "Artist", "dQw4w9WgXcQ")
        assertTrue(SongFeedback.isDisliked(disliked, "Totally Different Title", "Someone", "dQw4w9WgXcQ"))
        assertFalse(SongFeedback.isDisliked(disliked, "Totally Different Title", "Someone", "abc123"))
    }

    @Test
    fun stripsFeaturingAndPunctuation() {
        val disliked = SongFeedback.storageKeys("Song, Part 2", "Artist feat. Friend")
        assertTrue(SongFeedback.isDisliked(disliked, "Song Part 2", "Artist"))
    }

    @Test
    fun removingByTitleOnlyDropsStoredVideoId() {
        val stored = SongFeedback.storageKeys("Way Maker", "Sinach", "w2phovkp7xo")
        // A list row only knows the title/artist, not the resolved video id.
        val remaining = stored.filterNot { SongFeedback.entryMatches(it, "Way Maker", "Sinach", null) }
        assertTrue(remaining.isEmpty())
        assertFalse(
            SongFeedback.isDisliked(remaining.toSet(), "Way Maker", "Sinach", "w2phovkp7xo")
        )
    }

    @Test
    fun songTitleKeyIgnoresPerformer() {
        // The same song sung by different singers is one song for radio.
        val cohen = SongFeedback.songTitleKey("Hallelujah", "Leonard Cohen")
        assertEquals(cohen, SongFeedback.songTitleKey("Hallelujah", "Pentatonix"))
        assertEquals(cohen, SongFeedback.songTitleKey("Hallelujah", "Jeff Buckley"))
        assertEquals("hallelujah", cohen)
    }

    @Test
    fun songTitleKeyIgnoresVersionDecorAndDashFormats() {
        val expected = SongFeedback.songTitleKey("Hallelujah", "Leonard Cohen")
        assertEquals(expected, SongFeedback.songTitleKey("Hallelujah (Live)", "Jeff Buckley"))
        assertEquals(expected, SongFeedback.songTitleKey("Hallelujah - Acoustic Version", "Pentatonix"))
        assertEquals(expected, SongFeedback.songTitleKey("Hallelujah - Pentatonix (Official Music Video)", "Pentatonix"))
        assertEquals(expected, SongFeedback.songTitleKey("Pentatonix - Hallelujah", "Pentatonix"))
        assertEquals(expected, SongFeedback.songTitleKey("Hallelujah (Official Audio)", "Leonard Cohen"))
        assertEquals(
            SongFeedback.songTitleKey("Blinding Lights", "The Weeknd"),
            SongFeedback.songTitleKey("The Weeknd - Blinding Lights", "TheWeekndVEVO")
        )
    }

    @Test
    fun songTitleKeyKeepsDifferentSongsDifferent() {
        assertNotEquals(
            SongFeedback.songTitleKey("Hallelujah", "Leonard Cohen"),
            SongFeedback.songTitleKey("Halo", "Beyoncé")
        )
        // "Live" is only stripped as a trailing version word, not a title word.
        assertEquals("live forever", SongFeedback.songTitleKey("Live Forever", "Oasis"))
        assertEquals("stayin alive", SongFeedback.songTitleKey("Stayin' Alive", "Bee Gees"))
    }

    @Test
    fun compositeEntryStillBlocksSameVideoWithDifferentTitle() {
        val stored = SongFeedback.storageKeys("Official Audio", "Artist", "abc123")
        assertTrue(SongFeedback.isDisliked(stored, "A Remix Title", "Other", "abc123"))
    }
}

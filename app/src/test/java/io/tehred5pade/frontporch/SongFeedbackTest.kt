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
    fun songTitleKeyIgnoresVersionSegmentsWithTrailingWords() {
        // Real variant titles keep adding words after the version word; trailing-only
        // stripping let these through as "different" songs and radio replayed them.
        val expected = SongFeedback.songTitleKey("Hallelujah", "Leonard Cohen")
        assertEquals(expected, SongFeedback.songTitleKey("Hallelujah - Live at Royal Albert Hall", "Jeff Buckley"))
        assertEquals(expected, SongFeedback.songTitleKey("Hallelujah - Live from BBC Radio 1", "Pentatonix"))
        assertEquals(expected, SongFeedback.songTitleKey("Hallelujah Live in Concert", "Jeff Buckley"))
        assertEquals(expected, SongFeedback.songTitleKey("Hallelujah - Remastered 2009", "Leonard Cohen"))
        assertEquals(expected, SongFeedback.songTitleKey("Hallelujah | Acoustic Session", "Pentatonix"))
        assertEquals(expected, SongFeedback.songTitleKey("Hallelujah - Live Cover", "Some Cover Band"))
        assertEquals(expected, SongFeedback.songTitleKey("Hallelujah 2011", "Leonard Cohen"))
    }

    @Test
    fun isVersionVariantFlagsVersionTitlesOnly() {
        assertTrue(SongFeedback.isVersionVariant("Hallelujah (Live)"))
        assertTrue(SongFeedback.isVersionVariant("Jeff Buckley - Hallelujah (Official Live Video)"))
        assertTrue(SongFeedback.isVersionVariant("Hallelujah - Acoustic"))
        assertFalse(SongFeedback.isVersionVariant("Hallelujah"))
        assertFalse(SongFeedback.isVersionVariant("Live Forever"))
        assertFalse(SongFeedback.isVersionVariant("Stayin' Alive"))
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
        // "Cover" mid-title is part of this title, not a version segment.
        assertEquals(
            "under cover of darkness",
            SongFeedback.songTitleKey("Under Cover of Darkness", "The Strokes")
        )
    }

    @Test
    fun titleKeyCandidatesMatchAcrossFormats() {
        // A stored played entry is a bare YouTube title with no artist field; its
        // no-artist key ("the weeknd blinding lights") never equalled the resolved
        // song key ("blinding lights"), so radio re-queued versions of played songs.
        val played = SongFeedback.titleKeyCandidates("The Weeknd - Blinding Lights (Official Music Video)")
        assertTrue(played.intersect(SongFeedback.titleKeyCandidates("Blinding Lights", "The Weeknd")).isNotEmpty())
        assertTrue(played.intersect(SongFeedback.titleKeyCandidates("Blinding Lights (Acoustic)", "Other Singer")).isNotEmpty())
        assertTrue(played.intersect(SongFeedback.titleKeyCandidates("Save Your Tears", "The Weeknd")).isEmpty())
        // Composite storage entries have the video-id suffix stripped.
        val composite = SongFeedback.titleKeyCandidates("blinding lights the weeknd|yt:dQw4w9WgXcQ")
        assertTrue(composite.contains("blinding lights the weeknd"))
    }

    @Test
    fun songTitleKeyHandlesPipeColonByAndGluedArtistFormats() {
        assertEquals("hallelujah", SongFeedback.songTitleKey("Hallelujah | Pentatonix", "Pentatonix"))
        assertEquals("hallelujah", SongFeedback.songTitleKey("Pentatonix: Hallelujah", "Pentatonix"))
        assertEquals("love story", SongFeedback.songTitleKey("Love Story by Taylor Swift", "Taylor Swift"))
        assertEquals("golden", SongFeedback.songTitleKey("Harry Styles Golden", "Harry Styles"))
        assertEquals("golden", SongFeedback.songTitleKey("Golden HarryStylesVEVO", "Harry Styles"))
        assertEquals("stand by me", SongFeedback.songTitleKey("Stand By Me", "Ben E. King"))
        assertEquals("live forever", SongFeedback.songTitleKey("Live Forever", "Oasis"))
    }

    @Test
    fun titleKeyCandidatesMatchAcrossPipeFormats() {
        val played = SongFeedback.titleKeyCandidates("Hallelujah | Pentatonix", "Pentatonix")
        assertTrue(played.contains("hallelujah"))
        assertTrue(
            played.intersect(SongFeedback.titleKeyCandidates("Hallelujah", "Leonard Cohen")).isNotEmpty()
        )
    }

    @Test
    fun compositeEntryStillBlocksSameVideoWithDifferentTitle() {
        val stored = SongFeedback.storageKeys("Official Audio", "Artist", "abc123")
        assertTrue(SongFeedback.isDisliked(stored, "A Remix Title", "Other", "abc123"))
    }

    @Test
    fun hasEverLikedArtistMatchesArtistInLikedSongs() {
        val likedSongs = SongFeedback.storageKeys("Blinding Lights", "The Weeknd")
        val cleanArtist = SongFeedback.normalize("The Weeknd")
        val hasLiked = likedSongs.any { entry ->
            val cleanEntry = SongFeedback.normalize(entry)
            cleanEntry.contains(cleanArtist) || SongFeedback.entryMatches(entry, title = "", artist = "The Weeknd")
        }
        assertTrue(hasLiked)
    }

    @Test
    fun hasEverLikedArtistReturnsFalseForUnlikedArtist() {
        val likedSongs = SongFeedback.storageKeys("Blinding Lights", "The Weeknd")
        val cleanArtist = SongFeedback.normalize("Drake")
        val hasLiked = likedSongs.any { entry ->
            val cleanEntry = SongFeedback.normalize(entry)
            cleanEntry.contains(cleanArtist) || SongFeedback.entryMatches(entry, title = "", artist = "Drake")
        }
        assertFalse(hasLiked)
    }
}

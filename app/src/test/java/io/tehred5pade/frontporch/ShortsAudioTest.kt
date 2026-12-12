package io.tehred5pade.frontporch

import io.tehred5pade.frontporch.data.util.ShortsAudio
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ShortsAudioTest {

    @Test
    fun namedAudioTrackIsSearchedByTrack() {
        assertEquals("Midnight City #shorts", ShortsAudio.buildAudioSearchQuery("Midnight City"))
        assertEquals("Midnight City #shorts", ShortsAudio.buildAudioSearchQuery("  \"Midnight City\"  "))
        // Resolved pivots append the artist with a bullet; it must not leak into the query.
        assertEquals("Midnight City #shorts", ShortsAudio.buildAudioSearchQuery("Midnight City • M83"))
        assertTrue(ShortsAudio.isOriginalAudio("Midnight City") == false)
    }

    @Test
    fun originalAudioIsSearchedByOwningCreator() {
        assertTrue(ShortsAudio.isOriginalAudio("Original Sound - @Creator"))
        assertTrue(ShortsAudio.isOriginalAudio("Sound by @Artist"))
        assertEquals("Creator #shorts", ShortsAudio.buildAudioSearchQuery("Original Sound - @Creator"))
        assertEquals("Artist #shorts", ShortsAudio.buildAudioSearchQuery("Sound by @Artist"))
    }

    @Test
    fun emptyAudioFallsBackToGenericShortsQuery() {
        assertEquals("shorts", ShortsAudio.buildAudioSearchQuery(null))
        assertEquals("shorts", ShortsAudio.buildAudioSearchQuery("   "))
        assertFalse(ShortsAudio.isOriginalAudio(null))
        assertFalse(ShortsAudio.isOriginalAudio(""))
    }

    @Test
    fun originalAudioWithoutHandleKeepsWholeLabel() {
        assertNull(ShortsAudio.originalAudioCreator("Original Sound"))
        assertEquals("Original Sound #shorts", ShortsAudio.buildAudioSearchQuery("Original Sound"))
    }

    @Test
    fun displayFallsBackToCreatorOriginalOnlyWithoutAudioTitle() {
        assertEquals("Midnight City", ShortsAudio.displayAudioTitle("Midnight City", "@Creator"))
        assertEquals("Original Sound - @Creator", ShortsAudio.displayAudioTitle(null, "@Creator"))
        assertEquals("Original Sound - Creator", ShortsAudio.displayAudioTitle(null, "   "))
    }

    @Test
    fun resolutionIsNeededUntilARealTrackIsKnown() {
        assertTrue(ShortsAudio.needsResolution(null, "Some Short"))
        assertTrue(ShortsAudio.needsResolution("   ", "Some Short"))
        assertTrue(ShortsAudio.needsResolution("Original Sound - @Creator", "Some Short"))
        assertTrue(ShortsAudio.needsResolution("Sound by @Creator", "Some Short"))
        // The feed extractor can mistake the Short's own title for the track.
        assertTrue(ShortsAudio.needsResolution("Some Short", "Some Short"))
        assertFalse(ShortsAudio.needsResolution("Midnight City", "Some Short"))
    }
}

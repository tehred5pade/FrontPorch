package io.tehred5pade.frontporch

import io.tehred5pade.frontporch.data.innertube.ShortsAudioPivot
import io.tehred5pade.frontporch.data.innertube.extractMobileAudioPivotParams
import io.tehred5pade.frontporch.data.innertube.parseAudioPivotGrid
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ShortsAudioPivotTest {

    @Test
    fun extractsPivotParamsFromEscapedMobilePage() {
        // The mobile Shorts page embeds its initial data with \xNN escapes; the pivot button is a
        // browseEndpoint for FEsfv_audio_pivot whose params identify the audio + source Short.
        val html = """
            <script>var ytInitialData = '\x7b\x22onClickCommand\x22:\x7b\x22innertubeCommand\x22:
            \x7b\x22browseEndpoint\x22:\x7b\x22browseId\x22:\x22FEsfv_audio_pivot\x22,
            \x22params\x22:\x228gVNCkASMQoLbThma0hZVEFGU3cSC204ZmtIWVRBRlN3%3D\x22\x7d\x7d\x7d';</script>
        """.trimIndent()

        assertEquals(
            "8gVNCkASMQoLbThma0hZVEFGU3cSC204ZmtIWVRBRlN3=",
            extractMobileAudioPivotParams(html)
        )
    }

    @Test
    fun extractsPivotParamsFromPlainDesktopStyleJson() {
        val html = """{"browseId":"FEsfv_audio_pivot","params":"abc%3D%3D"}"""

        assertEquals("abc==", extractMobileAudioPivotParams(html))
    }

    @Test
    fun returnsNullWhenPageHasNoAudioPivot() {
        val html = """<html><body>Sign in to confirm you're not a bot</body></html>"""

        assertNull(extractMobileAudioPivotParams(html))
    }

    @Test
    fun displayTitleIncludesArtistWhenPresent() {
        val pivot = ShortsAudioPivot(
            title = "Lovesick",
            artist = "CHAERYEONG",
            shorts = emptyList()
        )

        assertEquals("Lovesick • CHAERYEONG", pivot.displayTitle())
    }

    @Test
    fun displayTitleFallsBackToTrackOnly() {
        val pivot = ShortsAudioPivot(
            title = "Lovesick",
            artist = "  ",
            shorts = emptyList()
        )

        assertEquals("Lovesick", pivot.displayTitle())
    }

    @Test
    fun creatorOwnedPivotKeepsOriginalSoundLabel() {
        // For original audio YouTube's pivot header is the Short's own (hashtag heavy) title.
        val pivot = ShortsAudioPivot(
            title = "He outsmarted his mom... #shorts #comedy",
            artist = "@ItsLouisAyy",
            shorts = emptyList()
        )

        assertEquals("Original Sound - @ItsLouisAyy", pivot.displayTitle())
        assertEquals(
            "Original Sound - @ItsLouisAyy",
            pivot.displayTitle("He outsmarted his mom... #shorts #comedy")
        )
    }

    @Test
    fun namedTrackPivotIgnoresTheShortTitle() {
        val pivot = ShortsAudioPivot(
            title = "STEREO LOVE FUNK",
            artist = "@CotneusProd",
            shorts = emptyList()
        )

        assertEquals("STEREO LOVE FUNK • @CotneusProd", pivot.displayTitle("my dance #shorts"))
    }

    @Test
    fun parsesMobileWebPivotGrid() {
        val json = """
            {
              "header": { "pageHeaderRenderer": {
                "pageTitle": "STEREO LOVE FUNK",
                "content": { "pageHeaderViewModel": { "metadata": {
                  "contentMetadataViewModel": { "metadataRows": [
                    { "metadataParts": [
                      { "avatarStack": { "avatarStackViewModel": { "text": { "content": "@CotneusProd" } } } }
                    ] }
                  ] }
                } } }
              } },
              "contents": { "shortsLockupViewModel": {
                "entityId": "shorts-shelf-item-y8TuqS5gdPA",
                "accessibilityText": "Mood: Dance mode ON #dance, 1.8 million views - play Short",
                "onTap": { "innertubeCommand": { "reelWatchEndpoint": { "videoId": "y8TuqS5gdPA" } } },
                "thumbnailViewModel": {}
              } }
            }
        """.trimIndent()

        val pivot = parseAudioPivotGrid(json)

        assertEquals("STEREO LOVE FUNK", pivot?.title)
        assertEquals("@CotneusProd", pivot?.artist)
        assertEquals(1, pivot?.shorts?.size)
        assertEquals("Mood: Dance mode ON #dance", pivot?.shorts?.first()?.title)
    }

    @Test
    fun parsesAndroidPivotItemGrid() {
        // The Android client nests the header metadata under elementRenderer and names grid
        // entries "pivotItem"; this is the shape that made the old parser return zero Shorts.
        val json = """
            {
              "header": { "pageHeaderRenderer": {
                "pageTitle": "STEREO LOVE FUNK",
                "content": { "elementRenderer": { "newElement": { "model": { "youtubeModel": {
                  "viewModel": { "pageHeaderViewModel": { "metadata": {
                    "contentMetadataViewModel": { "metadataRows": [
                      { "metadataParts": [
                        { "avatarStack": { "avatarStackViewModel": { "text": { "content": "@CotneusProd" } } } }
                      ] }
                    ] }
                  } } }
                } } } } }
              } },
              "contents": { "pivotItem": {
                "entityId": "shorts-shelf-item-y8TuqS5gdPA",
                "accessibilityText": "Mood: Dance mode ON #dance, 1.8 million views - play Short",
                "onTap": { "innertubeCommand": { "reelWatchEndpoint": { "videoId": "y8TuqS5gdPA" } } }
              } }
            }
        """.trimIndent()

        val pivot = parseAudioPivotGrid(json)

        assertEquals("STEREO LOVE FUNK", pivot?.title)
        assertEquals("@CotneusProd", pivot?.artist)
        assertEquals(listOf("y8TuqS5gdPA"), pivot?.shorts?.map { it.id })
    }

    @Test
    fun keepsHeaderWhenGridShapeIsUnknown() {
        val json = """
            { "header": { "pageHeaderRenderer": { "pageTitle": "Ordinary" } } }
        """.trimIndent()

        val pivot = parseAudioPivotGrid(json)

        assertEquals("Ordinary", pivot?.title)
        assertEquals(0, pivot?.shorts?.size)
    }
}

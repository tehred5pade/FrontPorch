package io.tehred5pade.frontporch

import androidx.compose.ui.graphics.Color
import io.tehred5pade.frontporch.data.prefs.MusicGenreCatalog
import io.tehred5pade.frontporch.data.search.UnsplashGenreImageData
import io.tehred5pade.frontporch.data.search.UnsplashGenreRepository
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UnsplashGenreRepositoryTest {

    @Test
    fun currentMonthKeyFormat() {
        val monthKey = UnsplashGenreRepository.getCurrentMonthKey()
        assertTrue("Month key should match YYYY-MM format: $monthKey", monthKey.matches(Regex("\\d{4}-\\d{1,2}")))
    }

    @Test
    fun fallbacksExistForAllCatalogueGenres() {
        for (genre in MusicGenreCatalog.ALL) {
            val fallback = UnsplashGenreRepository.getFallback(genre)
            assertNotNull("Fallback should exist for $genre", fallback)
            assertTrue("Fallback image URL should be from unsplash for $genre", fallback.imageUrl.contains("unsplash"))
            assertTrue("Fallback main color hex should start with # for $genre", fallback.mainColorHex.startsWith("#"))
        }
    }

    @Test
    fun hexColorParsingAndInversion() {
        val mainColorHex = "#000000"
        val parsedMain = UnsplashGenreImageData.parseHexColor(mainColorHex, Color.Gray)
        val inverted = UnsplashGenreImageData.invertColor(parsedMain)

        assertEquals(Color.Black, parsedMain)
        assertEquals(Color.White, inverted)
    }

    @Test
    fun inverseColorProvidesHighContrast() {
        val darkRed = UnsplashGenreImageData.parseHexColor("#8B0000", Color.Red)
        val invDarkRed = UnsplashGenreImageData.invertColor(darkRed)

        assertNotEquals(darkRed, invDarkRed)
        assertTrue(invDarkRed.red > 0.5f || invDarkRed.green > 0.5f || invDarkRed.blue > 0.5f)
    }
}

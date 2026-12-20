package io.tehred5pade.frontporch

import io.tehred5pade.frontporch.data.prefs.MusicGenreCatalog
import io.tehred5pade.frontporch.data.prefs.UserSettings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MusicGenreCatalogTest {

    @Test
    fun catalogueIsAppleGenreListWithoutNonGenres() {
        // Apple's Browse by Genre page lists 97 entries; the 7 that are
        // playlists/programmes rather than genres are excluded, and the
        // regional/language variants were removed at the user's request,
        // leaving the 35 core genres below.
        assertEquals(35, MusicGenreCatalog.ALL.size)
        assertEquals(MusicGenreCatalog.ALL.size, MusicGenreCatalog.ALL.toSet().size)

        assertTrue(MusicGenreCatalog.isCatalogGenre("Country"))
        assertTrue(MusicGenreCatalog.isCatalogGenre("Rock"))
        assertTrue(MusicGenreCatalog.isCatalogGenre("Brazilian Pop"))
        assertTrue(MusicGenreCatalog.isCatalogGenre("Cantopop"))

        // Removed at the user's request: no longer in the catalogue, so they
        // can neither be added nor shown even if a stored list contains them.
        assertFalse(MusicGenreCatalog.isCatalogGenre("Afrobeats"))
        assertFalse(MusicGenreCatalog.isCatalogGenre("K-Pop"))
        assertFalse(MusicGenreCatalog.isCatalogGenre("Latin"))
        assertFalse(MusicGenreCatalog.isCatalogGenre("J-Pop"))
        assertFalse(MusicGenreCatalog.isCatalogGenre("French Pop"))
        assertFalse(MusicGenreCatalog.isCatalogGenre("Bollywood"))
        assertFalse(MusicGenreCatalog.isCatalogGenre("Film, TV & Stage"))

        assertFalse(MusicGenreCatalog.isCatalogGenre("Alpha Women"))
        assertFalse(MusicGenreCatalog.isCatalogGenre("Apple Music Radio"))
        assertFalse(MusicGenreCatalog.isCatalogGenre("Up Next"))
        assertFalse(MusicGenreCatalog.isCatalogGenre("Hits"))
    }

    @Test
    fun oldFreeFormAndDefaultGenresAreNotInCatalogue() {
        // Fresh start: names from the old free-text dialog / old defaults do
        // not carry over unless they are catalogue genres under their
        // Apple name.
        assertFalse(MusicGenreCatalog.isCatalogGenre("Decades"))
        assertFalse(MusicGenreCatalog.isCatalogGenre("Folk"))
        assertFalse(MusicGenreCatalog.isCatalogGenre("Indie and alternative"))
        assertFalse(MusicGenreCatalog.isCatalogGenre("Soundtracks & musicals"))
        assertFalse(MusicGenreCatalog.isCatalogGenre("My Custom Genre"))
    }

    @Test
    fun visibleInCatalogOrderFiltersAndOrders() {
        assertEquals(
            listOf("Country", "Pop", "Rock"),
            MusicGenreCatalog.visibleInCatalogOrder(listOf("Rock", "Decades", "Pop", "Country", "Custom"))
        )
        assertEquals(
            emptyList<String>(),
            MusicGenreCatalog.visibleInCatalogOrder(listOf("Decades", "Folk"))
        )
    }

    @Test
    fun freshInstallStartsWithNoGenresVisible() {
        val settings = UserSettings()
        assertEquals(emptyList<String>(), settings.musicGenres)
        assertEquals(0, settings.musicGenreCatalogVersion)
    }
}

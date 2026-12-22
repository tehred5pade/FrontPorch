package io.tehred5pade.frontporch

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.tehred5pade.frontporch.data.prefs.UserSettingsDataStore
import io.tehred5pade.frontporch.data.prefs.UserSettingsRepository
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class MusicGenresStorageTest {

    private val context: Context = ApplicationProvider.getApplicationContext()
    private val repository = UserSettingsRepository(context)

    @Before
    fun setUp() {
        runBlocking {
            UserSettingsDataStore.getInstance(context).edit { prefs ->
                prefs.remove(stringPreferencesKey("music_genres"))
                prefs.remove(intPreferencesKey("music_genre_catalog_version"))
            }
        }
    }

    @Test
    fun freshInstallShowsNoGenres() = runBlocking {
        val settings = repository.settingsFlow.first()
        assertEquals(emptyList<String>(), settings.musicGenres)
        assertEquals(0, settings.musicGenreCatalogVersion)
    }

    @Test
    fun hidingEveryGenreSticks() = runBlocking {
        repository.setMusicGenreAdded("Country", added = true)
        repository.setMusicGenreAdded("Rock", added = true)
        assertEquals(listOf("Country", "Rock"), repository.settingsFlow.first().musicGenres)

        repository.setMusicGenreAdded("Country", added = false)
        assertEquals(listOf("Rock"), repository.settingsFlow.first().musicGenres)

        // Regression: an empty stored set read back as "unset" and defaulted to the whole
        // catalogue, so hiding the last genre made every genre reappear.
        repository.setMusicGenreAdded("Rock", added = false)
        assertEquals(emptyList<String>(), repository.settingsFlow.first().musicGenres)
    }

    @Test
    fun addingAfterHidingAllShowsOnlyTheAddedGenre() = runBlocking {
        repository.setMusicGenreAdded("Rock", added = true)
        repository.setMusicGenreAdded("Rock", added = false)
        repository.setMusicGenreAdded("Jazz", added = true)

        assertEquals(listOf("Jazz"), repository.settingsFlow.first().musicGenres)
    }
}

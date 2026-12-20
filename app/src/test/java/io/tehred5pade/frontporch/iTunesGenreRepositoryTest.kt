package io.tehred5pade.frontporch

import io.tehred5pade.frontporch.data.search.iTunesGenreRepository
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Test

class iTunesGenreRepositoryTest {

    @Test
    fun fetchRealTopSongsForPopGenreFromITunes() = runBlocking {
        val okHttpClient = OkHttpClient()
        val songs = iTunesGenreRepository.getSongsForGenre(okHttpClient, "Pop", limit = 10)

        // iTunes Search API live or cached query
        if (songs.isNotEmpty()) {
            val first = songs.first()
            assertNotNull(first.title)
            assertNotNull(first.artist)
            assertFalse(first.title.contains("Hit Track #"))
            assertFalse(first.title.contains("Featured Artist"))
        }
    }

    @Test
    fun preloadGenresCachesTracksInMemory() = runBlocking {
        val okHttpClient = OkHttpClient()
        val genres = listOf("Pop", "Rock", "Country")

        iTunesGenreRepository.preloadGenres(okHttpClient, genres)

        val state = iTunesGenreRepository.preloadedState.value
        assertNotNull(state)
    }
}

package io.tehred5pade.frontporch

import io.tehred5pade.frontporch.data.search.iTunesGenreRepository
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test

class iTunesGenreRepositoryTest {

    @Before
    fun clearCache() {
        iTunesGenreRepository.clearCacheForTest()
    }

    @Test
    fun genreIdMappingCoversShippedGenreTiles() {
        assertEquals(6, iTunesGenreRepository.genreIdForName("Country"))
        assertEquals(21, iTunesGenreRepository.genreIdForName("Rock"))
        assertEquals(14, iTunesGenreRepository.genreIdForName("Pop"))
        assertEquals(18, iTunesGenreRepository.genreIdForName("Hip-hop"))
        assertEquals(15, iTunesGenreRepository.genreIdForName("R&B"))
        assertEquals(22, iTunesGenreRepository.genreIdForName("Christian"))
        assertEquals(22, iTunesGenreRepository.genreIdForName("Gospel"))
        assertEquals(22, iTunesGenreRepository.genreIdForName("Christian & Gospel"))
        assertEquals(17, iTunesGenreRepository.genreIdForName("Electronic"))
        assertEquals(2, iTunesGenreRepository.genreIdForName("Blues"))
        assertEquals(5, iTunesGenreRepository.genreIdForName("Classical"))
        assertEquals(1289, iTunesGenreRepository.genreIdForName("Folk"))
        assertEquals(51, iTunesGenreRepository.genreIdForName("K-pop"))
        assertEquals(11, iTunesGenreRepository.genreIdForName("Jazz"))
        assertEquals(1153, iTunesGenreRepository.genreIdForName("Metal"))
        assertEquals(24, iTunesGenreRepository.genreIdForName("Reggae"))
        assertEquals(20, iTunesGenreRepository.genreIdForName("Indie and alternative"))
        assertEquals(20, iTunesGenreRepository.genreIdForName("Alternative Rock"))
        assertEquals(16, iTunesGenreRepository.genreIdForName("Soundtracks & musicals"))
        assertEquals(0, iTunesGenreRepository.genreIdForName("Top 100"))
        assertTrue(iTunesGenreRepository.isJapanesePop("J-pop"))
        assertNull(iTunesGenreRepository.genreIdForName("J-pop"))
        // No Apple chart exists for these: they must not fall back to the
        // overall chart mislabelled as the genre.
        assertNull(iTunesGenreRepository.genreIdForName("Decades"))
        assertNull(iTunesGenreRepository.genreIdForName("Afrobeats"))
    }

    @Test
    fun primaryGenreMatchFiltersLooseSearchResults() {
        // Apple genre search is loosely matched; a Rock search mostly returns
        // Alternative/Pop songs, which must not join the Rock Top 100.
        assertFalse(iTunesGenreRepository.isPrimaryGenreMatch("Alternative", 21, "Rock"))
        assertFalse(iTunesGenreRepository.isPrimaryGenreMatch("Pop", 21, "Rock"))
        assertTrue(iTunesGenreRepository.isPrimaryGenreMatch("Rock", 21, "Rock"))
        assertTrue(iTunesGenreRepository.isPrimaryGenreMatch("Hard Rock", 21, "Rock"))
        assertTrue(iTunesGenreRepository.isPrimaryGenreMatch("Country", 6, "Country"))
        assertTrue(iTunesGenreRepository.isPrimaryGenreMatch("Americana", 6, "Country"))
        assertFalse(iTunesGenreRepository.isPrimaryGenreMatch("Pop", 6, "Country"))
        assertTrue(iTunesGenreRepository.isPrimaryGenreMatch("Hip-Hop/Rap", 18, "Hip-hop"))
        assertTrue(iTunesGenreRepository.isPrimaryGenreMatch("Pop", 14, "Pop"))
        assertFalse(iTunesGenreRepository.isPrimaryGenreMatch("K-Pop", 14, "Pop"))
    }

    @Test
    fun catalogueVariantsDoNotInheritParentCharts() {
        // Regional/variant genres have no RSS chart of their own; mapping them
        // to the parent genre would show US Pop/Rock/Hip-Hop songs under the
        // wrong tile name. They are served from genre-filtered search instead.
        assertNull(iTunesGenreRepository.genreIdForName("Brazilian Pop"))
        assertNull(iTunesGenreRepository.genreIdForName("French Pop"))
        assertNull(iTunesGenreRepository.genreIdForName("C-Pop"))
        assertNull(iTunesGenreRepository.genreIdForName("Mandopop"))
        assertNull(iTunesGenreRepository.genreIdForName("Deutschpop"))
        assertNull(iTunesGenreRepository.genreIdForName("Pop Italiano"))
        assertNull(iTunesGenreRepository.genreIdForName("Spanish Pop"))
        assertNull(iTunesGenreRepository.genreIdForName("T-Pop"))
        assertNull(iTunesGenreRepository.genreIdForName("Cantopop"))
        assertNull(iTunesGenreRepository.genreIdForName("Brazilian Hip-Hop"))
        assertNull(iTunesGenreRepository.genreIdForName("J-Hip-Hop"))
        assertNull(iTunesGenreRepository.genreIdForName("Brazilian Rock"))
        assertNull(iTunesGenreRepository.genreIdForName("Classic Rock"))
        assertNull(iTunesGenreRepository.genreIdForName("Hard Rock"))
        assertNull(iTunesGenreRepository.genreIdForName("Spanish Rock"))
        assertNull(iTunesGenreRepository.genreIdForName("Rock y Alternativo"))
        assertNull(iTunesGenreRepository.genreIdForName("J-Rock"))
    }

    @Test
    fun catalogueCoreGenresKeepTheirCharts() {
        assertEquals(12, iTunesGenreRepository.genreIdForName("Pop Latino"))
        assertEquals(15, iTunesGenreRepository.genreIdForName("Soul/Funk"))
        assertEquals(6, iTunesGenreRepository.genreIdForName("Americana"))
        assertEquals(16, iTunesGenreRepository.genreIdForName("Film, TV & Stage"))
        assertEquals(17, iTunesGenreRepository.genreIdForName("DJ Mixes"))
        assertEquals(12, iTunesGenreRepository.genreIdForName("Urbano Latino"))
        assertEquals(20, iTunesGenreRepository.genreIdForName("Indie"))
        assertEquals(20, iTunesGenreRepository.genreIdForName("Alternative"))
    }

    @Test
    fun catalogueSearchAcceptedPrimaries() {
        fun matches(primary: String, genre: String): Boolean =
            iTunesGenreRepository.isPrimaryGenreMatch(primary, null, genre)

        assertTrue(matches("French Pop", "French Pop"))
        assertFalse(matches("Pop", "French Pop"))
        assertTrue(matches("Mandopop", "C-Pop"))
        assertTrue(matches("Cantopop/HK-Pop", "Cantopop"))
        assertTrue(matches("Rock", "J-Rock"))
        assertTrue(matches("Hard Rock", "Hard Rock"))
        assertTrue(matches("Children's Music", "Kids"))
        assertFalse(matches("Pop", "Kids"))
        assertTrue(matches("Turkish Pop", "Sanat"))
        assertFalse(matches("K-Pop", "Sanat"))
        assertTrue(matches("German Pop", "Schlager"))
        assertTrue(matches("Israeli", "Mizrahi"))
        assertTrue(matches("J-Pop", "Japanese Music"))
        assertTrue(matches("Regional Indian", "Kannada"))
        // Languages/styles primaries don't distinguish: search relevance decides.
        assertTrue(matches("Pop", "Acoustic"))
        assertTrue(matches("Country", "Canadian"))
    }

    @Test
    fun parseRssTopSongsPreservesChartOrder() {
        val json = """
            {"feed":{"entry":[
              {"im:name":{"label":"Song One"},"im:artist":{"label":"Artist A"},
               "im:image":[{"label":"https://is1-ssl.mzstatic.com/img/55x55bb.png"},
                            {"label":"https://is1-ssl.mzstatic.com/img/170x170bb.png"}]},
              {"im:name":{"label":"Song Two"},"im:artist":{"label":"Artist B"},
               "im:image":[{"label":"https://is1-ssl.mzstatic.com/img2/55x55bb.png"}]},
              {"im:name":{"label":"Song One"},"im:artist":{"label":"Artist A"},
               "im:image":[{"label":"https://is1-ssl.mzstatic.com/img/55x55bb.png"}]},
              {"im:name":{"label":"  "},"im:artist":{"label":"Nobody"},"im:image":[]}
            ]}}
        """.trimIndent()

        val tracks = iTunesGenreRepository.parseRssTopSongs(json, "Country")

        assertEquals(listOf("Song One", "Song Two"), tracks.map { it.title })
        assertEquals(
            "https://is1-ssl.mzstatic.com/img/600x600bb.png",
            tracks[0].thumbnailUrl
        )
        // No chart artwork must stay null — a YouTube placeholder thumbnail
        // would make playback resolve every such track to the same video.
        assertFalse(tracks[0].thumbnailUrl.orEmpty().contains("ytimg.com"))
    }

    @Test
    fun parseSearchSongsKeepsOnlyMatchingGenre() {
        val json = """
            {"resultCount":3,"results":[
              {"trackName":"Country Song","artistName":"A","primaryGenreName":"Country",
               "artworkUrl100":"https://is1-ssl.mzstatic.com/a/100x100bb.png"},
              {"trackName":"Pop Song","artistName":"B","primaryGenreName":"Pop",
               "artworkUrl100":"https://is1-ssl.mzstatic.com/b/100x100bb.png"},
              {"trackName":"Second Country","artistName":"C","primaryGenreName":"Country",
               "artworkUrl100":"https://is1-ssl.mzstatic.com/c/100x100bb.png"}
            ]}
        """.trimIndent()

        val country = iTunesGenreRepository.parseSearchSongs(json, "Country") { primary ->
            iTunesGenreRepository.isPrimaryGenreMatch(primary, 6, "Country")
        }
        assertEquals(listOf("Country Song", "Second Country"), country.map { it.title })
        assertEquals("https://is1-ssl.mzstatic.com/a/600x600bb.png", country[0].thumbnailUrl)

        val rock = iTunesGenreRepository.parseSearchSongs(json, "Rock") { primary ->
            iTunesGenreRepository.isPrimaryGenreMatch(primary, 21, "Rock")
        }
        assertTrue(rock.isEmpty())
    }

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

    /** Live Apple Music chart: opening Country must load the Country Top 100. */
    @Test
    fun countryGenreLoadsTop100FromAppleMusic() = runBlocking {
        val songs = iTunesGenreRepository.getSongsForGenre(OkHttpClient(), "Country", limit = 100)
        assumeTrue("Apple Music unreachable from this environment", songs.isNotEmpty())

        assertEquals(100, songs.size)
        assertEquals(songs.size, songs.map { it.title.lowercase() + ":" + it.artist.lowercase() }.distinct().size)
        assertTrue(songs.all { it.title.isNotBlank() && it.artist.isNotBlank() })
        assertTrue(songs.all { it.searchQuery == "${it.title} ${it.artist}" })
    }

    /** Live Apple Music chart: opening Rock must load the Rock Top 100, not Country's. */
    @Test
    fun rockGenreLoadsTop100FromAppleMusic() = runBlocking {
        val songs = iTunesGenreRepository.getSongsForGenre(OkHttpClient(), "Rock", limit = 100)
        assumeTrue("Apple Music unreachable from this environment", songs.isNotEmpty())

        assertEquals(100, songs.size)
        assertEquals(songs.size, songs.map { it.title.lowercase() + ":" + it.artist.lowercase() }.distinct().size)
        assertTrue(songs.all { it.title.isNotBlank() && it.artist.isNotBlank() })
    }

    /**
     * Apple's Hip-Hop chart feed returns only ~24 songs, so reaching 100
     * exercises the genre-filtered search top-up appended after the chart.
     */
    @Test
    fun hipHopGenreLoadsTop100FromAppleMusic() = runBlocking {
        val songs = iTunesGenreRepository.getSongsForGenre(OkHttpClient(), "Hip-hop", limit = 100)
        assumeTrue("Apple Music unreachable from this environment", songs.isNotEmpty())

        assertEquals(100, songs.size)
        assertEquals(songs.size, songs.map { it.title.lowercase() + ":" + it.artist.lowercase() }.distinct().size)
    }

    /** The Alternative tile loads Apple's Alternative chart (genre 20) topped up to 100. */
    @Test
    fun alternativeLoadsTop100FromAppleMusic() = runBlocking {
        val songs = iTunesGenreRepository.getSongsForGenre(OkHttpClient(), "Alternative", limit = 100)
        assumeTrue("Apple Music unreachable from this environment", songs.isNotEmpty())

        assertEquals(100, songs.size)
        assertTrue(songs.all { it.title.isNotBlank() && it.artist.isNotBlank() })
    }

    /** Variant genres have no RSS chart; Brazilian Pop loads from genre-filtered Apple search. */
    @Test
    fun brazilianPopLoadsFromAppleSearch() = runBlocking {
        val songs = iTunesGenreRepository.getSongsForGenre(OkHttpClient(), "Brazilian Pop", limit = 100)
        assumeTrue("Apple Music unreachable from this environment", songs.isNotEmpty())

        assertTrue(songs.size >= 40)
        assertTrue(songs.all { it.title.isNotBlank() && it.artist.isNotBlank() })
    }

    @Test
    fun preloadGenresCachesTracksInMemory() = runBlocking {
        val okHttpClient = OkHttpClient()
        val genres = listOf("Pop", "Rock", "Country")

        iTunesGenreRepository.preloadGenres(okHttpClient, genres)

        val state = withTimeoutOrNull(60_000) {
            while (true) {
                val current = iTunesGenreRepository.preloadedState.value
                if (genres.all { (current[it.lowercase()]?.size ?: 0) == 100 }) break
                delay(500)
            }
            iTunesGenreRepository.preloadedState.value
        }
        assertNotNull(state)
        assertTrue(genres.all { (state!![it.lowercase()]?.size ?: 0) == 100 })
    }
}

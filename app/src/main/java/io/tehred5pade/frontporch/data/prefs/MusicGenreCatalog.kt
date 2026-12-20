package io.tehred5pade.frontporch.data.prefs

/**
 * The fixed set of genres the app knows about, taken from Apple's
 * "Browse by Genre" list (https://music.apple.com/us/room/6456176470) and
 * curated down to the genres offered in the picker.
 *
 * Users cannot type their own genres. Every catalogue genre can be added to
 * the Music tab or hidden from it; hiding only removes it from the visible
 * list — the genre itself always remains in this catalogue on the phone and
 * can be re-added at any time.
 *
 * Entries from Apple's page that are not genres and have no genre chart are
 * excluded: "Alpha Women", "Behind the Songs", "Apple Music Radio", "Hits",
 * "Pride", "Sing" and "Up Next" (curated playlists/programmes).
 */
object MusicGenreCatalog {

    /** Bump when the stored-genre meaning changes so old choices are replaced. */
    const val CATALOG_VERSION = 1

    /** All genres, in Apple's listing order. */
    val ALL: List<String> = listOf(
        "Acoustic",
        "African",
        "Alternative",
        "Americana",
        "Anime",
        "Blues",
        "Brazilian Hip-Hop",
        "Brazilian Pop",
        "Brazilian Rock",
        "Cantopop",
        "Christian",
        "Classical",
        "Classic Rock",
        "Country",
        "Dance",
        "DJ Mixes",
        "Electronic",
        "Family",
        "Gospel",
        "Hard Rock",
        "Hip-Hop",
        "Holiday",
        "Hörspiele",
        "Jazz",
        "Kids",
        "Metal",
        "Pop",
        "Punk",
        "R&B",
        "Reggae",
        "Rock",
        "Samba",
        "Soul/Funk",
        "Spanish Pop",
        "Worldwide"
    )

    private val allSet: Set<String> = ALL.toSet()

    fun isCatalogGenre(genre: String): Boolean = genre in allSet

    /** Genres from [visible] that are in the catalogue, in catalogue order. */
    fun visibleInCatalogOrder(visible: Collection<String>): List<String> {
        val visibleSet = visible.toSet()
        return ALL.filter { it in visibleSet }
    }
}

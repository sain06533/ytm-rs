package io.github.ytmrs.android.core

/** Something that can sit in a shelf or a search result. */
sealed interface Entry

data class Track(
    val videoId: String,
    val title: String,
    val artists: List<String>,
    val album: String? = null,
    val durationSec: Int? = null,
    val thumb: String? = null,
) : Entry {
    val artistLine: String get() = artists.joinToString(", ")
}

enum class CardKind { SONG, ALBUM, PLAYLIST, ARTIST }

/** An album, playlist or artist tile (or a song shown as a tile). */
data class Card(
    val kind: CardKind,
    val title: String,
    val subtitle: String,
    val thumb: String?,
    val browseId: String?,
    val videoId: String?,
    val playlistId: String?,
) : Entry

data class Shelf(val title: String, val entries: List<Entry>)

data class HomePage(val shelves: List<Shelf>, val continuation: String?)

data class SearchPage(val entries: List<Entry>, val continuation: String?)

data class CollectionPage(
    val id: String,
    val isAlbum: Boolean,
    val title: String,
    val subtitle: String,
    val thumb: String?,
    val description: String?,
    val tracks: List<Track>,
    val continuation: String?,
    /** The id to save it to the library with (an album's `OLAK5uy_…`, a playlist's `PL…`). */
    val playlistId: String? = null,
    /** An album's artist, as its header credits them. */
    val artist: String? = null,
)

data class ArtistPage(
    val id: String,
    val name: String,
    val thumb: String?,
    val description: String?,
    val top: List<Track>,
    val shelves: List<Shelf>,
    val radioPlaylistId: String?,
)

data class LyricLine(val startMs: Long, val text: String)

/** [synced] lyrics have a start time per line; plain ones have startMs = -1. [source] names where they came from. */
data class Lyrics(val lines: List<LyricLine>, val synced: Boolean, val source: String? = null)

enum class SearchFilter(val label: String, val params: String) {
    SONGS("Songs", "EgWKAQIIAWoQEAMQBBAJEAoQBRAREBAQFQ%3D%3D"),
    ALBUMS("Albums", "EgWKAQIYAWoQEAMQBBAJEAoQBRAREBAQFQ%3D%3D"),
    ARTISTS("Artists", "EgWKAQIgAWoQEAMQBBAJEAoQBRAREBAQFQ%3D%3D"),
    PLAYLISTS("Playlists", "EgeKAQQoADgBahIQAxAEEAkQDhAKEAUQERAQEBU%3D"),
    VIDEOS("Videos", "EgWKAQIQAWoQEAMQBBAJEAoQBRAREBAQFQ%3D%3D"),
}

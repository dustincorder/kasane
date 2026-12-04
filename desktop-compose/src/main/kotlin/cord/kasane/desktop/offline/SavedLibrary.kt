package cord.kasane.desktop.offline

import cord.kasane.music.model.Track

/** An album slice of the saved collection — its own mini-playlist in the browser. */
data class SavedAlbum(val title: String, val artist: String, val tracks: List<Track>)

/** An artist slice: albums first, tracks without an album kept as plain songs. */
data class SavedArtist(val name: String, val albums: List<SavedAlbum>, val singles: List<Track>) {
    val tracks: List<Track> get() = albums.flatMap { it.tracks } + singles
}

/** A genre slice built from enriched metadata — only genres with at least one track exist. */
data class SavedGenre(val name: String, val tracks: List<Track>)

/**
 * Apple Music-style grouping of the saved collection for the offline library browser.
 * Pure presentation logic over [Track] fields — no I/O, no catalog access.
 */
object SavedLibrary {
    const val UNKNOWN_ARTIST = "Unknown artist"
    const val UNKNOWN_ALBUM = "Unknown album"

    /** Artists sorted by display name; each carries its albums (sorted) and albumless songs. */
    fun artists(tracks: List<Track>): List<SavedArtist> =
        tracks.groupBy { artistKey(it.artist) }
            .map { (_, bucket) ->
                val name = bucket.first().artist.trim().ifBlank { UNKNOWN_ARTIST }
                val albums = albumGroups(bucket, includeUnknown = false)
                val singles = bucket.filter { it.album.isNullOrBlank() }
                SavedArtist(name, albums, singles)
            }
            .sortedBy { it.name.lowercase() }

    /** Every album across the collection; one title shared by two artists stays two albums. */
    fun albums(tracks: List<Track>): List<SavedAlbum> =
        albumGroups(tracks, includeUnknown = true)

    /** Genres sorted by name; a track lands under each of its genres, unenriched tracks nowhere. */
    fun genres(tracks: List<Track>, genresById: Map<String, List<String>>): List<SavedGenre> =
        tracks.flatMap { track ->
            (genresById[track.id] ?: emptyList()).map { it.trim() to track }
        }
            .filter { it.first.isNotBlank() }
            .groupBy({ it.first.lowercase() }, { it.second to it.first })
            .map { (_, entries) -> SavedGenre(entries.first().second, entries.map { it.first }) }
            .sortedBy { it.name.lowercase() }

    private fun albumGroups(tracks: List<Track>, includeUnknown: Boolean): List<SavedAlbum> =
        tracks.groupBy { albumKey(it) to artistKey(it.artist) }
            .mapNotNull { (key, bucket) ->
                val title = bucket.first().album?.trim().orEmpty().ifBlank { UNKNOWN_ALBUM }
                if (!includeUnknown && title == UNKNOWN_ALBUM) null
                else SavedAlbum(title, bucket.first().artist.trim().ifBlank { UNKNOWN_ARTIST }, bucket)
            }
            .sortedBy { it.title.lowercase() }

    private fun artistKey(artist: String) = artist.trim().lowercase().ifBlank { UNKNOWN_ARTIST.lowercase() }
    private fun albumKey(track: Track) = track.album?.trim()?.lowercase()?.ifBlank { UNKNOWN_ALBUM.lowercase() } ?: UNKNOWN_ALBUM.lowercase()
}

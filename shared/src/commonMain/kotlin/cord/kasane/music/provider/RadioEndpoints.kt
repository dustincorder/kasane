package cord.kasane.music.provider

/** The radio a YouTube Music item starts: its own `watchEndpoint` playlist (RDAMVM…, RDTMAK…, RDEM…, RDQM…) and params. */
data class RadioSeed(val playlistId: String, val params: String?)

/**
 * Radio endpoints seen on catalog items, by video id, so tapping an item starts the radio YouTube Music attached to it
 * instead of a synthesized one. Memory-only, bounded, copy-on-write: a lost race only means one item falls back to the
 * seed's automix radio. Only true radio playlists (`RDAMVM`, `RDTMAK`, `RDEM`, `RDQM`) are kept; editorial playlists
 * (`RDCLAK…`) and collection endpoints are excluded so they never hijack song radio.
 */
object RadioEndpoints {
    private const val LIMIT = 512
    private val ALLOWED_PREFIXES = listOf("RDAMVM", "RDTMAK", "RDEM", "RDQM")
    @kotlin.concurrent.Volatile private var seeds: Map<String, RadioSeed> = emptyMap()

    fun isAllowedRadioPlaylist(playlistId: String?): Boolean =
        playlistId != null && !playlistId.startsWith("RDCLAK") && ALLOWED_PREFIXES.any { playlistId.startsWith(it) }

    fun remember(videoId: String, playlistId: String?, params: String?) {
        if (!isAllowedRadioPlaylist(playlistId) || videoId.isBlank()) return
        val seed = RadioSeed(playlistId!!, params?.takeIf { it.isNotBlank() })
        val current = seeds
        if (current[videoId] == seed) return
        seeds = (if (current.size >= LIMIT) current.entries.drop(LIMIT / 4).associate { it.key to it.value } else current) + (videoId to seed)
    }

    fun get(videoId: String): RadioSeed? = seeds[videoId]
    fun clear() { seeds = emptyMap() }
}

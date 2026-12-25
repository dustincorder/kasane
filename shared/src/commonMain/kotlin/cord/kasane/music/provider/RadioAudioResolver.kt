package cord.kasane.music.provider

import cord.kasane.music.model.CatalogItem
import cord.kasane.music.model.CatalogKind
import cord.kasane.music.model.CatalogShelf
import cord.kasane.music.model.Track
import kotlinx.coroutines.CancellationException
import kotlin.math.abs

/** Pure matching helpers for preferring official audio tracks over UGC/OMV uploads in radio queues. */
object RadioAudioMatcher {
    val VIDEO_TYPES = setOf("MUSIC_VIDEO_TYPE_UGC", "MUSIC_VIDEO_TYPE_OMV", "MUSIC_VIDEO_TYPE_OFFICIAL_SOURCE_MUSIC")

    private val HASHTAGS = Regex("#[^\\s#]+")
    private val PAREN_NOISE = Regex(
        """(?i)\s*[\(\[【「][^)\]】」]*(?:official|music\s*video|m\s*/\s*v|\bmv\b|lyric|audio|visualiz|slowed|reverb|sped\s*up|nightcore|tiktok|tik\s*tok|edit|remix\s*version|\bhd\b|\b4k\b|full\s*ver|short\s*ver|extended|color\s*coded|sub\s*esp|eng\s*sub|romaji|live)[^)\]】」]*[\)\]】」]"""
    )
    private val PIPE_TAIL = Regex("""\s*\|.*$""")
    private val NOISE_WORDS = Regex("""(?i)\b(?:official|music|video|mv|audio|lyrics?|visualizer|slowed|reverb|sped|tiktok|hd|4k)\b""")
    private val NON_ALNUM = Regex("""[^\p{L}\p{N}]+""")
    private val STOP_TOKENS = setOf("the", "a", "an", "of", "and", "or", "in", "on", "to", "for", "feat", "ft", "ver", "version")

    fun isVideoTrack(track: Track): Boolean = track.videoType in VIDEO_TYPES

    fun isVideoItem(item: CatalogItem): Boolean = item.kind == CatalogKind.VIDEO || item.videoType in VIDEO_TYPES

    fun cleanTitle(raw: String): String =
        raw.replace(PIPE_TAIL, "")
            .replace(PAREN_NOISE, "")
            .replace(HASHTAGS, "")
            .replace(NON_ALNUM, " ")
            .trim()
            .replace(Regex("\\s+"), " ")

    fun cleanSearchQuery(track: Track): String {
        val title = cleanTitle(track.title).ifBlank { track.title.trim() }
        val artist = track.artist.substringBefore('•').substringBefore(',').trim()
        val normTitle = title.lowercase()
        val normArtist = artist.lowercase()
        return if (normArtist.isNotBlank() && normArtist !in normTitle) "$title $artist" else title
    }

    private fun tokens(value: String): Set<String> =
        value.lowercase()
            .replace(NON_ALNUM, " ")
            .split(' ')
            .asSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() && it !in STOP_TOKENS }
            .filter { !NOISE_WORDS.matches(it) }
            .toSet()

    private fun stripLeadingArtist(title: String, artist: String): String {
        val dash = title.indexOf(" - ")
        if (dash <= 0) return title
        val prefix = title.substring(0, dash).trim().lowercase()
        val normArtist = artist.trim().lowercase()
        return if (normArtist.isNotBlank() && (prefix == normArtist || prefix in normArtist || normArtist in prefix)) {
            title.substring(dash + 3).trim()
        } else title
    }

    fun matchesOfficialAudio(video: Track, candidate: CatalogItem): Boolean {
        if (candidate.kind != CatalogKind.SONG || candidate.id.isBlank()) return false
        if (candidate.videoType in VIDEO_TYPES) return false
        if (video.durationSeconds > 10.0 && candidate.durationSeconds > 10.0) {
            val tolerance = maxOf(35.0, video.durationSeconds * 0.25)
            if (abs(candidate.durationSeconds - video.durationSeconds) > tolerance) return false
        }
        val candTitleTokens = tokens(cleanTitle(candidate.title))
        if (candTitleTokens.isEmpty()) return false
        val rawTitleClean = cleanTitle(video.title)
        val strippedTitleClean = cleanTitle(stripLeadingArtist(video.title, video.artist))
        val videoTitleTokens = tokens(strippedTitleClean).ifEmpty { tokens(rawTitleClean) }
        val allVideoTokens = tokens(rawTitleClean)
        val overlap = maxOf(containment(candTitleTokens, videoTitleTokens), containment(candTitleTokens, allVideoTokens))
        if (overlap < 0.55) return false

        val candArtist = candidate.subtitle.lowercase().replace(NON_ALNUM, " ").trim()
        val videoArtist = video.artist.substringBefore('•').lowercase().replace(NON_ALNUM, " ").trim()
        val artistMatches = when {
            candArtist.isBlank() -> false
            videoArtist.isNotBlank() && (candArtist in videoArtist || videoArtist in candArtist) -> true
            else -> {
                val candArtistTokens = tokens(candArtist)
                val videoArtistTokens = tokens(videoArtist)
                val rawTitleTokens = tokens(video.title)
                (videoArtistTokens.isNotEmpty() && containment(candArtistTokens, videoArtistTokens) >= 0.5) ||
                    (candArtistTokens.isNotEmpty() && containment(candArtistTokens, rawTitleTokens) >= 0.6)
            }
        }
        return artistMatches
    }

    private fun containment(a: Set<String>, b: Set<String>): Double {
        if (a.isEmpty() || b.isEmpty()) return 0.0
        val shorter = minOf(a.size, b.size)
        return a.intersect(b).size.toDouble() / shorter.toDouble()
    }
}

/**
 * Experimental radio filter: hides UGC/OMV video rows and replaces matched ones with official song entries.
 * Bounded copy-on-write RAM cache avoids repeating song searches across continuation pages or replays.
 */
class RadioAudioResolver(
    private val searchSongs: suspend (String) -> List<CatalogItem>,
    private val maxLookupsPerPage: Int = 6,
    private val minAudioTracks: Int = 3,
) {
    @kotlin.concurrent.Volatile private var cache: Map<String, Track?> = emptyMap()

    suspend fun resolve(tracks: List<Track>, seedId: String? = null): List<Track> {
        if (tracks.isEmpty()) return tracks
        val seedTrack = seedId?.let { id -> tracks.firstOrNull { it.id == id } }
        val resolvedAudio = mutableListOf<Track>()
        val seenIds = mutableSetOf<String>()
        seedId?.let(seenIds::add)
        var lookups = 0

        for (track in tracks) {
            if (track.id == seedId) continue
            if (!RadioAudioMatcher.isVideoTrack(track)) {
                if (seenIds.add(track.id)) resolvedAudio += track
                continue
            }
            val currentCache = cache
            val matched = if (currentCache.containsKey(track.id)) {
                currentCache[track.id]
            } else if (lookups < maxLookupsPerPage) {
                lookups++
                val query = RadioAudioMatcher.cleanSearchQuery(track)
                val candidates = try {
                    searchSongs(query)
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    null
                }
                if (candidates != null) {
                    val found = candidates.firstOrNull { RadioAudioMatcher.matchesOfficialAudio(track, it) }?.track()
                    remember(track.id, found)
                    found
                } else null
            } else null

            if (matched != null && seenIds.add(matched.id)) resolvedAudio += matched
        }

        if (resolvedAudio.size >= minAudioTracks) {
            return (listOfNotNull(seedTrack) + resolvedAudio).distinctBy { it.id }
        }

        val seedArtist = seedTrack?.artist?.substringBefore('•')?.trim()?.lowercase().orEmpty()
        val fallbackRemaining = tracks
            .filter { it.id != seedId && it.id !in seenIds }
            .sortedByDescending { seedArtist.isNotBlank() && it.artist.trim().lowercase().contains(seedArtist) }
        return (listOfNotNull(seedTrack) + resolvedAudio + fallbackRemaining).distinctBy { it.id }
    }

    /** Auto-switches a single video track (OMV/UGC) to its official song version when a confident
     *  match exists; falls back to [track] unchanged for non-video, local, offline or unmatched tracks. */
    suspend fun resolveTrack(track: Track): Track {
        if (track.isLocal || !RadioAudioMatcher.isVideoTrack(track)) return track
        val currentCache = cache
        if (currentCache.containsKey(track.id)) return currentCache[track.id] ?: track
        val query = RadioAudioMatcher.cleanSearchQuery(track)
        val candidates = try {
            searchSongs(query)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            return track
        }
        val found = candidates.firstOrNull { RadioAudioMatcher.matchesOfficialAudio(track, it) }?.track()
        remember(track.id, found)
        return found ?: track
    }

    /** Non-null replacements currently in the bounded RAM cache (instant reuse across tab switches). */
    fun cachedReplacements(): Map<String, Track> =
        cache.mapNotNull { (videoId, track) -> track?.let { videoId to it } }.toMap()

    /**
     * Sequentially resolves official song replacements for video/OMV/UGC items on Home shelves
     * (skipping dedicated video-only non-grid shelves). Capped at [maxLookups] uncached searches
     * per call to avoid request bursts; invokes [onUpdate] as matches arrive.
     */
    suspend fun resolveHomeVideos(
        shelves: List<CatalogShelf>,
        maxLookups: Int = 8,
        onUpdate: (Map<String, Track>) -> Unit = {},
    ): Map<String, Track> {
        val candidates = buildList {
            val seen = mutableSetOf<String>()
            for (shelf in shelves) {
                val videoOnlyNonGrid = !shelf.grid && shelf.items.isNotEmpty() &&
                    shelf.items.all(RadioAudioMatcher::isVideoItem)
                if (videoOnlyNonGrid) continue
                for (item in shelf.items) {
                    if (item.id.isNotBlank() && RadioAudioMatcher.isVideoItem(item) && seen.add(item.id)) {
                        add(item)
                    }
                }
            }
        }
        if (candidates.isEmpty()) return emptyMap()
        val resolved = mutableMapOf<String, Track>()
        val currentCache = cache
        for (item in candidates) {
            currentCache[item.id]?.let { resolved[item.id] = it }
        }
        if (resolved.isNotEmpty()) onUpdate(resolved.toMap())

        var lookups = 0
        for (item in candidates) {
            if (cache.containsKey(item.id)) continue
            if (lookups >= maxLookups) break
            lookups++
            val baseTrack = item.track()?.let { t ->
                if (t.videoType in RadioAudioMatcher.VIDEO_TYPES) t else t.copy(videoType = "MUSIC_VIDEO_TYPE_OMV")
            } ?: Track(
                id = item.id,
                title = item.title,
                artist = item.subtitle,
                album = item.album,
                durationSeconds = item.durationSeconds,
                thumbnailUri = item.artwork,
                videoType = item.videoType ?: "MUSIC_VIDEO_TYPE_OMV",
                isExplicit = item.isExplicit,
            )
            val swapped = resolveTrack(baseTrack)
            if (swapped.id != item.id) {
                resolved[item.id] = swapped
                onUpdate(resolved.toMap())
            }
        }
        return resolved.toMap()
    }

    private fun remember(videoId: String, track: Track?) {
        val current = cache
        cache = (if (current.size >= LIMIT) current.entries.drop(LIMIT / 4).associate { it.key to it.value } else current) + (videoId to track)
    }

    fun clear() {
        cache = emptyMap()
    }

    private companion object {
        const val LIMIT = 256
    }
}

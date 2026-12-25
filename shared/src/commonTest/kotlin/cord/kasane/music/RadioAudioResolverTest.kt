package cord.kasane.music

import cord.kasane.music.model.CatalogItem
import cord.kasane.music.model.CatalogKind
import cord.kasane.music.model.Track
import cord.kasane.music.provider.RadioAudioMatcher
import cord.kasane.music.provider.RadioAudioResolver
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class RadioAudioResolverTest {
    private fun songItem(
        id: String,
        title: String,
        artist: String,
        duration: Double = 180.0,
        videoType: String? = "MUSIC_VIDEO_TYPE_ATV",
    ) = CatalogItem(id, CatalogKind.SONG, title, artist, durationSeconds = duration, videoType = videoType)

    @Test fun cleanTitleStripsNoiseAndPreservesUnicode() {
        assertEquals("Louise", RadioAudioMatcher.cleanTitle("Louise (Official Music Video) #indie | HD"))
        assertEquals("ピース いよわ", RadioAudioMatcher.cleanTitle("ピース / いよわ 【MV】 🎄"))
        assertEquals("Аполлинария", RadioAudioMatcher.cleanTitle("Аполлинария (Official Video)"))
    }

    @Test fun matchesOfficialAudioRejectsVideoTypesAndDurationMismatches() {
        val video = Track("v1", "TV Girl - Lovers Rock (Official Music Video)", "SomeUploader", durationSeconds = 214.0, videoType = "MUSIC_VIDEO_TYPE_UGC")
        assertTrue(RadioAudioMatcher.matchesOfficialAudio(video, songItem("a1", "Lovers Rock", "TV Girl", duration = 213.0)))
        assertFalse(RadioAudioMatcher.matchesOfficialAudio(video, songItem("a2", "Lovers Rock", "TV Girl", duration = 213.0, videoType = "MUSIC_VIDEO_TYPE_OMV")))
        assertFalse(RadioAudioMatcher.matchesOfficialAudio(video, songItem("a3", "Lovers Rock", "TV Girl", duration = 420.0)))
    }

    @Test fun resolverSwapsMatchedVideosHidesUnmatchedAndCachesLookups() = runTest {
        val queries = mutableListOf<String>()
        val resolver = RadioAudioResolver(
            searchSongs = { q ->
                queries += q
                when {
                    q.contains("Lovers Rock", ignoreCase = true) -> listOf(songItem("audio-lovers", "Lovers Rock", "TV Girl", 213.0))
                    else -> emptyList()
                }
            },
            maxLookupsPerPage = 6,
            minAudioTracks = 3,
        )
        val seed = Track("seed", "Seed Song", "Artist S", durationSeconds = 180.0, videoType = "MUSIC_VIDEO_TYPE_UGC")
        val tracks = listOf(
            seed,
            Track("a-orig-1", "Track One", "Artist A", durationSeconds = 180.0, videoType = "MUSIC_VIDEO_TYPE_ATV"),
            Track("a-orig-2", "Track Two", "Artist B", durationSeconds = 180.0, videoType = "MUSIC_VIDEO_TYPE_ATV"),
            Track("v-match", "Lovers Rock (Official Video)", "TV Girl", durationSeconds = 214.0, videoType = "MUSIC_VIDEO_TYPE_OMV"),
            Track("v-junk", "meme sound #tiktok", "RandomChannel", durationSeconds = 120.0, videoType = "MUSIC_VIDEO_TYPE_UGC"),
        )
        val first = resolver.resolve(tracks, seedId = seed.id)
        assertEquals(listOf("seed", "a-orig-1", "a-orig-2", "audio-lovers"), first.map { it.id })
        assertEquals(2, queries.size)

        // Second call hits the cache and does zero extra searches.
        val second = resolver.resolve(tracks, seedId = seed.id)
        assertEquals(first.map { it.id }, second.map { it.id })
        assertEquals(2, queries.size)
    }

    @Test fun resolverKeepsFallbackOrderWhenRadioHasFewOfficialTracks() = runTest {
        val resolver = RadioAudioResolver(searchSongs = { emptyList() }, minAudioTracks = 3)
        val seed = Track("seed", "Scoutmaster OST: Brand New Day", "BLits Games", durationSeconds = 120.0, videoType = "MUSIC_VIDEO_TYPE_UGC")
        val other = Track("other", "Random Meme", "OtherGuy", durationSeconds = 120.0, videoType = "MUSIC_VIDEO_TYPE_UGC")
        val sameArtist = Track("same", "Scoutmaster OST: Sunset Stroll", "BLits Games", durationSeconds = 120.0, videoType = "MUSIC_VIDEO_TYPE_UGC")
        val out = resolver.resolve(listOf(seed, other, sameArtist), seedId = seed.id)
        assertEquals(listOf("seed", "same", "other"), out.map { it.id })
    }

    @Test fun resolverCapsSearchLookupsPerPage() = runTest {
        var calls = 0
        val resolver = RadioAudioResolver(
            searchSongs = { calls++; emptyList() },
            maxLookupsPerPage = 2,
            minAudioTracks = 3,
        )
        val tracks = (1..5).map { Track("v$it", "Video $it", "Uploader $it", durationSeconds = 120.0, videoType = "MUSIC_VIDEO_TYPE_UGC") }
        resolver.resolve(tracks, seedId = null)
        assertEquals(2, calls)
    }

    @Test fun isVideoItemDetectsVideoKindAndUgcOmv() {
        assertTrue(RadioAudioMatcher.isVideoItem(CatalogItem("v1", CatalogKind.VIDEO, "Clip", "Artist")))
        assertTrue(RadioAudioMatcher.isVideoItem(songItem("v2", "Clip", "Artist", videoType = "MUSIC_VIDEO_TYPE_OMV")))
        assertTrue(RadioAudioMatcher.isVideoItem(songItem("v3", "Upload", "User", videoType = "MUSIC_VIDEO_TYPE_UGC")))
        assertFalse(RadioAudioMatcher.isVideoItem(songItem("a1", "Song", "Artist", videoType = "MUSIC_VIDEO_TYPE_ATV")))
        assertFalse(RadioAudioMatcher.isVideoItem(CatalogItem("al1", CatalogKind.ALBUM, "Album", "Artist")))
        assertFalse(RadioAudioMatcher.isVideoItem(CatalogItem("pl1", CatalogKind.PLAYLIST, "Mix", "YouTube")))
    }

    @Test fun resolveTrackSwitchesMatchedVideoAndCachesLookup() = runTest {
        var calls = 0
        val resolver = RadioAudioResolver(searchSongs = {
            calls++
            listOf(songItem("atv-1", "Lovers Rock", "TV Girl", duration = 213.0))
        })
        val video = Track("v1", "TV Girl - Lovers Rock (Official Music Video)", "TV Girl", durationSeconds = 214.0, videoType = "MUSIC_VIDEO_TYPE_OMV")
        val first = resolver.resolveTrack(video)
        assertEquals("atv-1", first.id)
        assertEquals(1, calls)
        // Second call hits RAM cache with zero extra searches.
        assertEquals("atv-1", resolver.resolveTrack(video).id)
        assertEquals(1, calls)

        // Official ATV and local tracks never trigger search.
        val atv = Track("atv-2", "Song", "Artist", durationSeconds = 180.0, videoType = "MUSIC_VIDEO_TYPE_ATV")
        val local = Track("local:1", "Local", "Artist", durationSeconds = 180.0, isLocal = true, videoType = "MUSIC_VIDEO_TYPE_UGC")
        assertEquals("atv-2", resolver.resolveTrack(atv).id)
        assertEquals("local:1", resolver.resolveTrack(local).id)
        assertEquals(1, calls)

        // Unmatched video returns original track unchanged.
        val unmatched = Track("v-none", "Unknown OST Track", "Unknown", durationSeconds = 120.0, videoType = "MUSIC_VIDEO_TYPE_UGC")
        assertEquals("v-none", resolver.resolveTrack(unmatched).id)
        assertEquals(2, calls)
    }

    @Test fun resolveHomeVideosReplacesGridAndMixedSkipsVideoOnlyShelvesAndCapsLookups() = runTest {
        var calls = 0
        val resolver = RadioAudioResolver(searchSongs = { query ->
            calls++
            when {
                query.contains("Lovers Rock", ignoreCase = true) ->
                    listOf(songItem("atv-lr", "Lovers Rock", "TV Girl", duration = 213.0))
                else -> emptyList()
            }
        })
        val shelves = listOf(
            cord.kasane.music.model.CatalogShelf(
                "Speed dial",
                listOf(
                    songItem("v-lr", "TV Girl - Lovers Rock (Official Video)", "TV Girl", duration = 214.0, videoType = "MUSIC_VIDEO_TYPE_OMV"),
                    songItem("v-un1", "Unknown One", "Nobody", duration = 150.0, videoType = "MUSIC_VIDEO_TYPE_UGC"),
                    songItem("v-un2", "Unknown Two", "Nobody", duration = 150.0, videoType = "MUSIC_VIDEO_TYPE_UGC"),
                ),
                grid = true,
            ),
            cord.kasane.music.model.CatalogShelf(
                "Music videos",
                listOf(CatalogItem("clip-1", CatalogKind.VIDEO, "Pure Video", "Artist")),
            ),
        )
        val updates = mutableListOf<Map<String, Track>>()
        val first = resolver.resolveHomeVideos(shelves, maxLookups = 2) { updates += it }
        assertEquals(2, calls, "must respect maxLookups cap and skip dedicated video-only shelf")
        assertEquals("atv-lr", first["v-lr"]?.id)
        assertTrue(updates.isNotEmpty())
        assertEquals("atv-lr", resolver.cachedReplacements()["v-lr"]?.id)

        // Second pass reuses cache without repeating already-resolved lookups.
        resolver.resolveHomeVideos(shelves, maxLookups = 0)
        assertEquals(2, calls)
    }
}

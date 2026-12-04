package cord.kasane.music.lyrics

import kotlin.test.*
import kotlinx.coroutines.runBlocking

class LyricsResolutionTest {

    private val store = object : LyricsStore {
        val map = mutableMapOf<String, StoredLyrics>()
        override suspend fun stored(trackId: String) = map[trackId]
        override suspend fun put(trackId: String, entry: StoredLyrics) { map[trackId] = entry }
        override suspend fun setOffset(trackId: String, offsetMs: Long) { map[trackId] = map.getValue(trackId).copy(offsetMs = offsetMs) }
        override suspend fun setChoice(trackId: String, entry: StoredLyrics) { map[trackId] = entry }
    }
    private val noHttp = LyricsHttpTransport { _, _ -> null }

    private fun provider(id: String, result: LyricsCandidate?) = object : LyricsProvider {
        override val id = id; override val label = id
        override suspend fun fetch(q: LyricsQuery, http: LyricsHttpTransport) = result
    }
    private val failing = object : LyricsProvider {
        override val id = "broken"; override val label = "B"
        override suspend fun fetch(q: LyricsQuery, http: LyricsHttpTransport): LyricsCandidate? = throw java.io.IOException("offline")
    }

    @Test fun absentWhenEveryProviderAnswersEmpty() = runBlocking {
        val resolver = LyricsResolver(listOf(provider("a", null), provider("b", null)), store)
        assertEquals(LyricsResolution.Absent, resolver.resolveState(LyricsQuery("id", "T", "A"), noHttp))
    }

    @Test fun unavailableWhenAProviderFailedAndNothingFound() = runBlocking {
        val resolver = LyricsResolver(listOf(provider("a", null), failing), store)
        assertTrue(resolver.resolveState(LyricsQuery("id", "T", "A"), noHttp) is LyricsResolution.Unavailable)
    }

    @Test fun foundStillWinsOverProviderFailures() = runBlocking {
        val hit = LyricsCandidate("good", "G", null, null, null, null, null, "plain", "words\nhere")
        val resolver = LyricsResolver(listOf(failing, provider("good", hit)), store)
        val resolution = resolver.resolveState(LyricsQuery("id", "T", "A"), noHttp)
        assertEquals("good", (resolution as LyricsResolution.Found).document.providerId)
    }

    @Test fun lrclibFallsBackToAlbumLessGet() = runBlocking {
        var requested = mutableListOf<String>()
        val entry = """{"id":7,"trackName":"Song","artistName":"Artist","duration":200.0,"syncedLyrics":"[00:01.00]hi"}"""
        val http = LyricsHttpTransport { url, _ ->
            requested += url
            when {
                "album_name=" in url -> null // the album-specific tuple misses
                "/api/get" in url -> entry
                else -> null
            }
        }
        val candidate = LrcLibProvider().fetch(
            LyricsQuery("id", "Song", "Artist", album = "Different Album", durationMs = 200_000), http)
        assertEquals("7", candidate?.sourceRef)
        assertTrue(requested.any { "album_name=" in it } && requested.any { "album_name=" !in it && "/api/get" in it })
    }

    @Test fun lrclibSearchFallbackNeedsSameRecordingAndCloseDuration() = runBlocking {
        val list = """[
            {"id":3,"trackName":"Song (Live)","artistName":"Artist","duration":410.0,"syncedLyrics":"[00:01.00]c"},
            {"id":1,"trackName":"Song (feat. Y)","artistName":"Artist","duration":203.0,"syncedLyrics":"[00:01.00]a"},
            {"id":2,"trackName":"Song","artistName":"Other Act","duration":200.0,"syncedLyrics":"[00:01.00]b"}
        ]""".trimIndent()
        val http = LyricsHttpTransport { url, _ -> if ("/api/search" in url) list else null }
        val candidate = LrcLibProvider().fetch(
            LyricsQuery("id", "Song", "Artist", album = "X", durationMs = 200_000), http)
        // The live cut is too far off the track's duration; the same-recording remix wins instead.
        assertEquals("1", candidate?.sourceRef)
    }

    @Test fun lrclibSearchFallbackRejectsDifferentArtist() = runBlocking {
        val list = """[{"id":2,"trackName":"Song","artistName":"Other Act","duration":200.0,"syncedLyrics":"[00:01.00]b"}]"""
        val http = LyricsHttpTransport { url, _ -> if ("/api/search" in url) list else null }
        assertNull(LrcLibProvider().fetch(LyricsQuery("id", "Song", "Artist", durationMs = 200_000), http))
    }

    @Test fun chosenSourcePersistsAndWinsReResolution() = runBlocking {
        // A provider that would also answer — the stored pick must short-circuit it.
        val wouldAnswer = provider("auto", LyricsCandidate("auto", "A", "r9", null, null, null, null,
            "lrc", "[00:01.00]auto"))
        val resolver = LyricsResolver(listOf(wouldAnswer), store)
        resolver.choose("id", LyricsCandidate("picked", "P", "ref1", "Song", "Artist", null, null,
            "lrc", "[00:01.00]chosen line"))
        assertTrue(store.map["id"]!!.userPicked)
        val found = resolver.resolveState(LyricsQuery("id", "Song", "Artist"), noHttp)
            as LyricsResolution.Found
        assertEquals("picked", found.document.providerId)
        assertEquals("ref1", found.document.sourceRef)
    }

    @Test fun brokenStoreDoesNotKillProviderResolution() = runBlocking {
        // Regression: a throwing store (dead schema/disk) used to abort resolve before any
        // provider was asked — every track reported Unavailable despite a healthy network.
        val deadStore = object : LyricsStore {
            override suspend fun stored(trackId: String): StoredLyrics? = throw IllegalStateException("no such column")
            override suspend fun put(trackId: String, entry: StoredLyrics) = throw IllegalStateException("readonly")
            override suspend fun setOffset(trackId: String, offsetMs: Long) {}
            override suspend fun setChoice(trackId: String, entry: StoredLyrics) {}
        }
        val errors = mutableListOf<String>()
        val hit = LyricsCandidate("good", "G", null, null, null, null, null, "plain", "words\nhere")
        val resolver = LyricsResolver(listOf(provider("good", hit)), deadStore,
            onError = { m, _ -> errors += m })
        val resolution = resolver.resolveState(LyricsQuery("id", "T", "A"), noHttp)
        assertEquals("good", (resolution as LyricsResolution.Found).document.providerId)
        assertTrue(errors.any { "store read" in it } && errors.any { "store write" in it })
    }

    @Test fun providerFailuresReachTheErrorSink() = runBlocking {
        val errors = mutableListOf<String>()
        val resolver = LyricsResolver(listOf(failing), store, onError = { m, _ -> errors += m })
        resolver.resolveState(LyricsQuery("id", "T", "A"), noHttp)
        assertTrue(errors.any { "broken" in it && "fetch failed" in it })
    }

    @Test fun joinedWordsKeepsInlineWhitespaceVerbatim() {
        // Real LyricsPlus syllabus shape: letter-grained syllables, spaces live inside
        // word-final segments — a space-per-segment join would render "Н а с с то бой".
        val syllables = listOf("Н", "а", "с ", "с ", "т", "о", "б", "о", "й ", "н", "е ")
            .mapIndexed { i, t -> LyricWord(t, i * 40L, i * 40L + 40) }
        assertEquals("Нас с тобой не ", joinedWords(syllables))
        // Bare-word sources carry no whitespace anywhere — space is the right separator.
        val words = listOf("word", "by", "word").mapIndexed { i, t -> LyricWord(t, i * 100L, i * 100L + 100) }
        assertEquals("word by word", joinedWords(words))
    }

    @Test fun wordHitEarlyExitsWithoutWaitingForStalledProviders() = runBlocking {
        // A stalled provider must not add its latency to the pick: a WORD hit cancels
        // the rest. fetchTimeoutMs is huge here — only the early exit keeps this fast.
        val stalled = object : LyricsProvider {
            override val id = "stalled"; override val label = "S"
            override suspend fun fetch(q: LyricsQuery, http: LyricsHttpTransport): LyricsCandidate? {
                kotlinx.coroutines.delay(60_000); return null }
        }
        val wordHit = provider("wordy", LyricsCandidate("wordy", "W", null, null, null, null, null,
            "lrc", "[00:01.00]<00:01.00>word <00:02.00>sync", syncHint = LyricsSyncKind.WORD))
        val resolver = LyricsResolver(listOf(stalled, wordHit), store, fetchTimeoutMs = 60_000)
        val t0 = System.currentTimeMillis()
        val resolution = resolver.resolveState(LyricsQuery("id", "T", "A"), noHttp)
        assertTrue(resolution is LyricsResolution.Found)
        assertTrue(System.currentTimeMillis() - t0 < 10_000, "resolve waited for the stalled provider")
    }

    @Test fun providerTimeoutCountsAsFailure() = runBlocking {
        val slow = object : LyricsProvider {
            override val id = "slow"; override val label = "S"
            override suspend fun fetch(q: LyricsQuery, http: LyricsHttpTransport): LyricsCandidate? {
                kotlinx.coroutines.delay(500); return null }
        }
        val errors = mutableListOf<String>()
        val resolver = LyricsResolver(listOf(slow), store, fetchTimeoutMs = 50,
            onError = { m, _ -> errors += m })
        assertTrue(resolver.resolveState(LyricsQuery("id", "T", "A"), noHttp) is LyricsResolution.Unavailable)
        assertTrue(errors.any { "timed out" in it })
    }

    @Test fun relaxedPassSurfacesTitleOnlyHitsFlaggedUncertain() = runBlocking {
        // Same song, differently-credited artist ("Егор Крид" vs "Egor Kreed") — strict
        // drops it on the artist gate, the resolver's relaxed second pass keeps it flagged.
        val hit = LyricsCandidate("p", "P", "1", "Song", "Other Act", null, null, "plain", "lyric")
        val honorRelaxed = object : LyricsProvider {
            override val id = "p"; override val label = "P"
            override suspend fun search(q: LyricsQuery, http: LyricsHttpTransport) =
                LyricsMatch.relevant(q, listOf(hit))
            override suspend fun fetch(q: LyricsQuery, http: LyricsHttpTransport) = null
        }
        val resolver = LyricsResolver(listOf(honorRelaxed), store)
        val cands = resolver.candidates(LyricsQuery("id", "Song", "Artist"), noHttp)
        assertEquals(1, cands.size)
        assertTrue(cands[0].first.uncertain)
    }

    @Test fun normalizationCollapsesFeaturingAndDescriptors() {
        assertEquals("monster", LyricsMatch.normalize("MONSTER (feat. GUMI)"))
        assertEquals("title", LyricsMatch.coreTitle("Title (Live) [Remastered]"))
        assertTrue(LyricsMatch.artistsOverlap("Daft Punk feat. Pharrell", "Daft Punk"))
        assertTrue(LyricsMatch.sameRecording("Title (feat. X)", "Artist", "Title", "artist & friends"))
        assertTrue(LyricsMatch.durationClose(201_000, 200_000))
        assertTrue(!LyricsMatch.durationClose(210_000, 200_000))
    }
}

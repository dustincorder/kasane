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

    @Test fun fullLineLyricsBeatFastOneLineWordStub() = runBlocking {
        val fullLrc = (1..10).joinToString("\n") { i -> "[00:%02d.00]line %d".format(java.util.Locale.ROOT, i * 3, i) }
        val fullLineProvider = object : LyricsProvider {
            override val id = "full-line"; override val label = "Full"
            override val supportedSyncKinds = setOf(LyricsSyncKind.LINE)
            override suspend fun fetch(query: LyricsQuery, http: LyricsHttpTransport): LyricsCandidate? {
                kotlinx.coroutines.delay(120)
                return LyricsCandidate(id, label, "f1", "iPod Touch", "Ninajirachi", null, 196_000L, "lrc", fullLrc)
            }
        }
        val stubWordProvider = object : LyricsProvider {
            override val id = "stub-word"; override val label = "Stub"
            override val supportedSyncKinds = setOf(LyricsSyncKind.WORD, LyricsSyncKind.LINE)
            override suspend fun fetch(query: LyricsQuery, http: LyricsHttpTransport): LyricsCandidate =
                LyricsCandidate(id, label, "s1", "iPod Touch", "Ninajirachi", null, 196_000L,
                    "lrc", "[00:06.00]<00:06.00>It <00:06.40>sounds <00:06.80>like", syncHint = LyricsSyncKind.WORD)
        }
        val resolver = LyricsResolver(listOf(fullLineProvider, stubWordProvider), store)
        val resolution = resolver.resolveState(LyricsQuery("ipod", "iPod Touch", "Ninajirachi", durationMs = 196_000L), noHttp)
        assertTrue(resolution is LyricsResolution.Found)
        assertEquals("full-line", resolution.document.providerId)
        assertEquals(10, resolution.document.lines.size)
    }

    @Test fun higherPriorityWordProviderWinsWithinGraceWindow() = runBlocking {
        val fullWordLrc = (1..5).joinToString("\n") { i ->
            val s = i * 5
            "[00:%02d.00]<00:%02d.00>one <00:%02d.50>two".format(java.util.Locale.ROOT, s, s, s)
        }
        val highPriority = object : LyricsProvider {
            override val id = "high-word"; override val label = "High"
            override val supportedSyncKinds = setOf(LyricsSyncKind.WORD, LyricsSyncKind.LINE)
            override suspend fun fetch(query: LyricsQuery, http: LyricsHttpTransport): LyricsCandidate {
                kotlinx.coroutines.delay(100)
                return LyricsCandidate(id, label, "h1", "Song", "Artist", null, 196_000L,
                    "lrc", fullWordLrc, syncHint = LyricsSyncKind.WORD)
            }
        }
        val lowPriority = object : LyricsProvider {
            override val id = "low-word"; override val label = "Low"
            override val supportedSyncKinds = setOf(LyricsSyncKind.WORD, LyricsSyncKind.LINE)
            override suspend fun fetch(query: LyricsQuery, http: LyricsHttpTransport): LyricsCandidate =
                LyricsCandidate(id, label, "l1", "Song", "Artist", null, 196_000L,
                    "lrc", fullWordLrc, syncHint = LyricsSyncKind.WORD)
        }
        val resolver = LyricsResolver(listOf(highPriority, lowPriority), store, earlyExitGraceMs = 500)
        val resolution = resolver.resolveState(LyricsQuery("ipod2", "Song", "Artist", durationMs = 196_000L), noHttp)
        assertTrue(resolution is LyricsResolution.Found)
        assertEquals("high-word", resolution.document.providerId)
    }

    @Test fun singleLineStubStillReturnedWhenAllOtherProvidersEmpty() = runBlocking {
        val stubWordProvider = object : LyricsProvider {
            override val id = "only-stub"; override val label = "Stub"
            override val supportedSyncKinds = setOf(LyricsSyncKind.WORD)
            override suspend fun fetch(query: LyricsQuery, http: LyricsHttpTransport): LyricsCandidate =
                LyricsCandidate(id, label, "s1", "iPod Touch", "Ninajirachi", null, 196_000L,
                    "lrc", "[00:06.00]<00:06.00>It <00:06.40>sounds <00:06.80>like", syncHint = LyricsSyncKind.WORD)
        }
        val resolver = LyricsResolver(listOf(stubWordProvider, provider("empty", null)), store)
        val resolution = resolver.resolveState(LyricsQuery("ipod3", "iPod Touch", "Ninajirachi", durationMs = 196_000L), noHttp)
        assertTrue(resolution is LyricsResolution.Found)
        assertEquals("only-stub", resolution.document.providerId)
    }

    @Test fun degenerateLyricsFileFallsBackToLineSync() {
        val yaml = """
            version: '1.0'
            metadata:
              title: Bed Chem
              artist: Sabrina Carpenter
            lines:
            - text: I was in a sheer dress the day that we met
              start_ms: 10600
              end_ms: 13140
              words:
              - text: 'I '
                start_ms: 10600
              - text: 'was '
                start_ms: 12384
              - text: 'in '
                start_ms: 12479
              - text: 'a '
                start_ms: 12575
              - text: 'sheer '
                start_ms: 12595
              - text: 'dress '
                start_ms: 12686
              - text: 'the '
                start_ms: 12929
              - text: 'day '
                start_ms: 13039
              - text: 'that '
                start_ms: 13065
              - text: 'we '
                start_ms: 13099
              - text: met
                start_ms: 13126
        """.trimIndent()
        val doc = LyricsFileParser.parse(yaml, "lrclib")!!
        assertEquals(LyricsSyncKind.LINE, doc.syncKind)
        assertTrue(doc.lines[0].words.isEmpty())
        assertEquals(10_600L, doc.lines[0].startMs)
    }

    @Test fun explicitWordEndTimingBeatsStartOnlyWordTiming() = runBlocking {
        val startOnlyYaml = """
            version: '1.0'
            lines:
            - text: One two three four
              start_ms: 1000
              end_ms: 3000
              words:
              - text: 'One '
                start_ms: 1000
              - text: 'two '
                start_ms: 1500
              - text: 'three '
                start_ms: 2000
              - text: four
                start_ms: 2500
            - text: Five six seven eight
              start_ms: 4000
              end_ms: 6000
            - text: Nine ten eleven twelve
              start_ms: 7000
              end_ms: 9000
            - text: End of verse now
              start_ms: 10000
              end_ms: 12000
        """.trimIndent()
        val explicitTtml = """
            <tt itunes:timing="Word"><body><div>
              <p begin="00:01.000" end="00:03.000"><span begin="00:01.000" end="00:01.400">One </span><span begin="00:01.500" end="00:02.000">two</span></p>
              <p begin="00:04.000" end="00:06.000"><span begin="00:04.000" end="00:05.000">Three</span></p>
              <p begin="00:07.000" end="00:09.000"><span begin="00:07.000" end="00:08.000">Four</span></p>
              <p begin="00:10.000" end="00:12.000"><span begin="00:10.000" end="00:11.000">Five</span></p>
            </div></body></tt>
        """.trimIndent()
        val startOnlyProvider = object : LyricsProvider {
            override val id = "lrclib"; override val label = "LRCLIB"
            override val supportedSyncKinds = setOf(LyricsSyncKind.WORD, LyricsSyncKind.LINE)
            override suspend fun fetch(query: LyricsQuery, http: LyricsHttpTransport) =
                LyricsCandidate(id, label, "l1", "Song", "Artist", null, 120_000L, "lyricsfile", startOnlyYaml, syncHint = LyricsSyncKind.WORD)
        }
        val ttmlProvider = object : LyricsProvider {
            override val id = "unison"; override val label = "Unison"
            override val supportedSyncKinds = setOf(LyricsSyncKind.WORD, LyricsSyncKind.LINE)
            override suspend fun fetch(query: LyricsQuery, http: LyricsHttpTransport): LyricsCandidate {
                kotlinx.coroutines.delay(80)
                return LyricsCandidate(id, label, "u1", "Song", "Artist", null, 120_000L, "ttml", explicitTtml, syncHint = LyricsSyncKind.WORD)
            }
        }
        val resolver = LyricsResolver(listOf(startOnlyProvider, ttmlProvider), store, earlyExitGraceMs = 500)
        val res = resolver.resolveState(LyricsQuery("exp-end", "Song", "Artist", durationMs = 120_000L), noHttp)
        assertTrue(res is LyricsResolution.Found)
        assertEquals("unison", res.document.providerId)
    }
}


class LyricsTimeScaleTest {

    private val store = object : LyricsStore {
        val map = mutableMapOf<String, StoredLyrics>()
        override suspend fun stored(trackId: String) = map[trackId]
        override suspend fun put(trackId: String, entry: StoredLyrics) { map[trackId] = entry }
        override suspend fun setOffset(trackId: String, offsetMs: Long) { map[trackId] = map.getValue(trackId).copy(offsetMs = offsetMs) }
        override suspend fun setChoice(trackId: String, entry: StoredLyrics) { map[trackId] = entry }
    }
    private val noHttp = LyricsHttpTransport { _, _ -> null }

    private fun lrc(secondStamps: List<Double>): String =
        secondStamps.mapIndexed { i, t -> "[%02d:%05.2f]line %d".format(java.util.Locale.ROOT, (t / 60).toInt(), t % 60, i) }
            .joinToString("\n")

    private fun candidate(durationMs: Long?, payload: String) = LyricsCandidate(
        "lrclib", "LRCLIB", "ref", "Нежная", "Диана Гурцкая", null, durationMs, "lrc", payload)

    @Test fun speedUpTrackGetsOriginalTimingScaledLinearly() = runBlocking {
        // The owner's case: lyrics pressed against the 208s original, the track is a 177s speed-up.
        val payload = lrc(listOf(11.86, 20.0, 100.0, 200.0))
        val hit = candidate(208_000, payload)
        val resolver = LyricsResolver(listOf(object : LyricsProvider {
            override val id = "lrclib"; override val label = "L"
            override suspend fun fetch(q: LyricsQuery, http: LyricsHttpTransport) = hit
        }), store)
        val doc = (resolver.resolveState(
            LyricsQuery("id", "Нежная (Speed Up)", "Диана Гурцкая", durationMs = 177_000), noHttp)
                as LyricsResolution.Found).document
        assertTrue(doc.timeScaled, "scaled document must carry the honest provenance flag")
        val ratio = 177.0 / 208.0
        assertEquals(11.86 * ratio * 1000, doc.lines[0].startMs.toDouble(), 300.0)
        assertEquals(200.0 * ratio * 1000, doc.lines[3].startMs.toDouble(), 600.0)
        // The lag is linear in the original: at the last line the unscaled error would have
        // been ~30s (a couple of lines); after scaling the residual is sub-line.
        assertEquals(200.0 * ratio, doc.lines[3].startMs / 1000.0, 0.6)
    }

    @Test fun scalingIsSkippedWhenDurationsMatch() = runBlocking {
        val payload = lrc(listOf(10.0, 50.0))
        val hit = candidate(200_000, payload)
        val resolver = LyricsResolver(listOf(object : LyricsProvider {
            override val id = "lrclib"; override val label = "L"
            override suspend fun fetch(q: LyricsQuery, http: LyricsHttpTransport) = hit
        }), store)
        val doc = (resolver.resolveState(
            LyricsQuery("id2", "Song", "Artist", durationMs = 198_000), noHttp)
                as LyricsResolution.Found).document
        assertFalse(doc.timeScaled)
        assertEquals(10_000, doc.lines[0].startMs)
    }

    @Test fun scalingIsSkippedOutsideSpeedEditBand() = runBlocking {
        // A 410s live cut against a 200s studio track is a different performance —
        // uniform scaling would be a lie, the timing must stay untouched.
        val payload = lrc(listOf(10.0, 50.0))
        val hit = candidate(410_000, payload)
        val resolver = LyricsResolver(listOf(object : LyricsProvider {
            override val id = "lrclib"; override val label = "L"
            override suspend fun fetch(q: LyricsQuery, http: LyricsHttpTransport) = hit
        }), store)
        val doc = (resolver.resolveState(
            LyricsQuery("id3", "Song", "Artist", durationMs = 200_000), noHttp)
                as LyricsResolution.Found).document
        assertFalse(doc.timeScaled)
        assertEquals(10_000, doc.lines[0].startMs)
    }

    @Test fun storedLyricsRescaleOfflineFromPersistedProviderDuration() = runBlocking {
        // Restart path: no provider involved, the stored record must still rescale —
        // this is why providerDurationMs is persisted rather than recomputed.
        val payload = lrc(listOf(11.86, 100.0))
        store.map["id4"] = StoredLyrics("lrclib", "ref", "lrc", payload, providerDurationMs = 208_000)
        val resolver = LyricsResolver(emptyList(), store)
        val doc = (resolver.resolveState(
            LyricsQuery("id4", "Нежная (Speed Up)", "Диана Гурцкая", durationMs = 177_000), noHttp)
                as LyricsResolution.Found).document
        assertTrue(doc.timeScaled)
        val ratio = 177.0 / 208.0
        assertEquals(100.0 * ratio * 1000, doc.lines[1].startMs.toDouble(), 500.0)
    }

    @Test fun lrclibPlainStrictHitDoesNotShortCircuitSyncedSearchHit() = runBlocking {
        // Exact-tuple records for speed-up pressings are typically plain-only; the synced
        // original-length entry must still win so scaling can do its work.
        val strictPlain = """{"id":9,"trackName":"Нежная (Speed Up)","artistName":"Диана Гурцкая","duration":177.0,"plainLyrics":"words"}"""
        val searchList = """[
            {"id":5,"trackName":"Нежная","artistName":"Диана Гурцкая","duration":208.0,"syncedLyrics":"[00:11.86]one\n[01:40.00]two"}
        ]""".trimIndent()
        val http = LyricsHttpTransport { url, _ ->
            when {
                "/api/get" in url -> strictPlain
                "/api/search" in url -> searchList
                else -> null
            }
        }
        val candidate = LrcLibProvider().fetch(
            LyricsQuery("id5", "Нежная (Speed Up)", "Диана Гурцкая", durationMs = 177_000), http)
        assertEquals("5", candidate?.sourceRef, "synced original-length entry must beat the plain strict hit")
        assertEquals(LyricsSyncKind.LINE, candidate?.syncHint)
    }

    @Test fun syncRichnessOutranksDurationCloseness() {
        val query = LyricsQuery("id6", "Нежная (Speed Up)", "Диана Гурцкая", durationMs = 177_000)
        val plainExact = LyricsCandidate("lrclib", "L", "p", "Нежная (Speed Up)", "Диана Гурцкая", null,
            177_000, "plain", "words", syncHint = LyricsSyncKind.PLAIN)
        val syncedOriginal = LyricsCandidate("lrclib", "L", "s", "Нежная", "Диана Гурцкая", null,
            208_000, "lrc", "[00:11.86]one", syncHint = LyricsSyncKind.LINE)
        val ranked = LyricsMatch.relevant(query, listOf(plainExact, syncedOriginal))
        assertEquals("s", ranked.first().sourceRef,
            "a synced entry scalable into place must outrank duration-exact plain text")
    }

    @Test fun scaledTimingLinesUpWithPlaybackPosition() = runBlocking {
        // End-to-end at the highlight layer: a line sung at 100s in the original lands
        // at 100*ratio in the speed-up — activeLine must hit it at the scaled position.
        val payload = lrc(listOf(20.0, 100.0, 150.0))
        val hit = candidate(208_000, payload)
        val resolver = LyricsResolver(listOf(object : LyricsProvider {
            override val id = "lrclib"; override val label = "L"
            override suspend fun fetch(q: LyricsQuery, http: LyricsHttpTransport) = hit
        }), store)
        val doc = (resolver.resolveState(
            LyricsQuery("id7", "Нежная (Speed Up)", "Диана Гурцкая", durationMs = 177_000), noHttp)
                as LyricsResolution.Found).document
        val ratio = 177.0 / 208.0
        val atScaledSecondLine = (100.0 * ratio * 1000).toLong() + 500
        assertEquals(1, LyricsSync.activeLine(doc, atScaledSecondLine))
    }
}

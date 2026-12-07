package cord.kasane.music.lyrics

import kotlin.test.*
import kotlinx.coroutines.runBlocking

/**
 * Provider tests against synthetic payloads shaped like the real live responses
 * captured 2026-11 (Manchild/Sabrina, Driving with my Darling/And One,
 * Санта Лючия/Quest Pistols Show).
 */
class LyricsProvidersTest {

    private val noHttp = LyricsHttpTransport { _, _ -> null }

    // ---------- LyricsMatch ----------

    @Test fun versionTagsReadBracketedMarkers() {
        assertEquals(emptySet(), LyricsMatch.versionTags("Driving With My Darling"))
        assertEquals(setOf("remix"), LyricsMatch.versionTags("Driving With My Darling (Radiomix)"))
        assertEquals(setOf("instrumental"), LyricsMatch.versionTags("Driving With My Darling (instrumental)"))
        // "(Official Lyric Video)" carries no version marker — same recording.
        assertEquals(emptySet(), LyricsMatch.versionTags("Manchild (Official Lyric Video)"))
        assertTrue(LyricsMatch.versionsCompatible("Song (Live)", "Song (Live at Wembley)") ==
            (LyricsMatch.versionTags("Song (Live)") == LyricsMatch.versionTags("Song (Live at Wembley)")))
        assertFalse(LyricsMatch.versionsCompatible("Song", "Song (Live)"))
    }

    @Test fun relevantDropsForeignTracksAndKeepsVersionsApart() {
        val q = LyricsQuery("id", "Driving with my Darling", "And One", durationMs = 180_000)
        fun c(title: String, artist: String, dur: Long?) =
            LyricsCandidate("lrclib", "LRCLIB", title, title, artist, null, dur, "lrc", "x", LyricsSyncKind.LINE)
        val hits = listOf(
            c("Driving With My Darling (instrumental)", "And One", 180_000),
            c("Driving With My Darling (Radiomix)", "And One", 183_000),
            c("Driving With My Darling", "And One", 180_000),
            c("Santa Lucia", "Some Tenor", 208_000),
            c("Driving With My Darling", "Cover Band", 181_000))
        val picked = LyricsMatch.relevant(q, hits)
        assertEquals(listOf("Driving With My Darling"), picked.map { it.title })
        // Relaxation: only the radiomix exists — it still surfaces (same recording, different cut).
        val relaxed = LyricsMatch.relevant(q, listOf(c("Driving With My Darling (Radiomix)", "And One", 183_000)))
        assertEquals(1, relaxed.size)
    }

    // ---------- LRCLIB ----------

    private fun lrclibEntry(id: Int, track: String, artist: String, dur: Double,
        lrc: String = "[00:01.00]la", wordSync: Boolean = false, lyricsFile: String? = null): String {
        val sb = StringBuilder("{\"id\":$id,\"trackName\":").append(jsonStr(track))
            .append(",\"artistName\":").append(jsonStr(artist))
            .append(",\"duration\":$dur,\"hasWordSync\":$wordSync,\"syncedLyrics\":").append(jsonStr(lrc))
            .append(",\"plainLyrics\":\"words\"")
        if (lyricsFile != null) sb.append(",\"lyricsfile\":").append(jsonStr(lyricsFile))
        return sb.append("}").toString()
    }

    @Test fun lrclibSearchFallsThroughToBroadArtistQuery() = runBlocking {
        // The Санта Лючия case: structured params and the composite `q` both answer
        // empty for multi-word Cyrillic titles, while the track sits in the artist-only hits.
        val artistHits = """[
            ${lrclibEntry(7, "Мокрая", "Quest Pistols Show", 236.0)},
            ${lrclibEntry(8, "Санта Лючия", "Quest Pistols Show", 208.194)},
            ${lrclibEntry(9, "Ты так красива", "Quest Pistols Show", 197.0)}
        ]"""
        var requested = mutableListOf<String>()
        val http = LyricsHttpTransport { url, _ ->
            requested += url
            when {
                "/api/search" in url && "artist_name" in url -> "[]"          // structured miss
                "/api/search" in url && "track_name" in url -> "[]"
                "/api/search" in url && "%D0" in url -> "[]"                  // composite q (Cyrillic title) miss
                "/api/search" in url -> artistHits                            // artist-only hit
                else -> null
            }
        }
        val out = LrcLibProvider().search(LyricsQuery("id", "Санта Лючия", "Quest Pistols Show", durationMs = 208_000), http)
        assertEquals(listOf("8"), out.map { it.sourceRef })
        assertTrue(requested.size >= 3, "expected the query chain to reach the artist-only variant: $requested")
    }

    @Test fun lrclibSearchReturnsOnlyRelevantCandidates() = runBlocking {
        val list = """[
            ${lrclibEntry(1, "Driving With My Darling", "And One", 180.0)},
            ${lrclibEntry(2, "Driving With My Darling (Radiomix)", "And One", 183.0)},
            ${lrclibEntry(3, "Driving With My Darling (instrumental)", "And One", 180.0)},
            ${lrclibEntry(4, "Sweet Darling", "Someone Else", 180.0)}
        ]"""
        val http = LyricsHttpTransport { url, _ -> if ("/api/search" in url) list else null }
        val out = LrcLibProvider().search(
            LyricsQuery("id", "Driving with my Darling", "And One", durationMs = 180_000), http)
        assertEquals(listOf("1"), out.map { it.sourceRef })
    }

    @Test fun lrclibPrefersLyricsfileWhenWordSyncAvailable() = runBlocking {
        val lf = "version: \"1.0\"\nlines:\n- text: \"Hi \"\n  start_ms: 10\n  end_ms: 90\n" +
            "  words:\n  - text: \"Hi \"\n    start_ms: 10\n    end_ms: 90\n"
        val entry = lrclibEntry(5, "Song", "Artist", 200.0, wordSync = true, lyricsFile = lf)
        val http = LyricsHttpTransport { url, _ -> if ("/api/get" in url) entry else null }
        val c = LrcLibProvider().fetch(LyricsQuery("id", "Song", "Artist", durationMs = 200_000), http)!!
        assertEquals("lyricsfile", c.rawFormat)
        assertEquals(LyricsSyncKind.WORD, c.syncHint)
        val doc = LyricsResolver(listOf(LrcLibProvider()), FakeStore()).parse(c)!!
        assertEquals(LyricsSyncKind.WORD, doc.syncKind)
        assertEquals(10, doc.lines[0].words[0].startMs)
    }

    // ---------- lyricsfile YAML ----------

    @Test fun lyricsFileParsesWordTimingAndMetadata() {
        val yaml = """version: "1.0"
metadata:
  title: Manchild
  artist: Sabrina Carpenter
  album: Manchild
  duration_ms: 213645
lines:
- text: "Oh, boy "
  start_ms: 2151
  end_ms: 3040
  words:
  - text: "Oh, "
    start_ms: 2151
    end_ms: 2412
  - text: "boy "
    start_ms: 2412
    end_ms: 3040
- text: "Said you're "
  start_ms: 10426
  end_ms: 12478
  words:
  - text: "Said "
    start_ms: 10426
    end_ms: 10759
"""
        val doc = LyricsFileParser.parse(yaml, "lrclib")!!
        assertEquals(LyricsSyncKind.WORD, doc.syncKind)
        assertEquals("Manchild", doc.title)
        assertEquals(2, doc.lines.size)
        assertEquals(listOf("Oh, ", "boy "), doc.lines[0].words.map { it.text })
        assertEquals(2412, doc.lines[0].words[1].startMs)
        assertEquals(3040, doc.lines[0].words[1].endMs)
    }

    // ---------- Unison ----------

    @Test fun unisonVideoIdHitReturnsAttributedTtml() = runBlocking {
        val ttml = "<tt itunes:timing=\"Word\"><body><div><p begin=\"1.0s\" end=\"2.0s\">hi</p></div></body></tt>"
        val body = """{"success":true,"data":{"id":1,"videoId":"vid1","song":"Manchild","artist":"Sabrina Carpenter",
            "duration":213,"format":"ttml","language":"en","syncType":"richsync","confidence":"low",
            "submitter":{"displayName":"kustine"},"lyrics":${jsonStr(ttml)}}}"""
        val http = LyricsHttpTransport { url, _ -> if ("/lyrics?v=vid1" in url) body else null }
        val c = UnisonProvider().fetch(LyricsQuery("vid1", "Manchild", "Sabrina Carpenter", durationMs = 213_000), http)!!
        assertEquals("ttml", c.rawFormat)
        assertEquals("en", c.language)
        assertEquals("Lyrics from Unison — kustine", c.attribution)
    }

    @Test fun unisonSearchRejectsFuzzyForeignHits() = runBlocking {
        // Live: "Санта Лючия Quest Pistols" returned only unrelated fuzzy hits —
        // the picker must show none of them.
        val hits = """{"success":true,"data":[
            {"videoId":"a","song":"BODY THE PISTOL","artist":"femtanyl","duration":159,"format":"ttml","syncType":"richsync"},
            {"videoId":"b","song":"Pistolet","artist":"Sentino","duration":181,"format":"ttml","syncType":"richsync"}
        ]}"""
        val http = LyricsHttpTransport { url, _ -> if ("/lyrics/search" in url) hits else null }
        assertTrue(UnisonProvider().search(
            LyricsQuery("id", "Санта Лючия", "Quest Pistols Show", durationMs = 208_000), http).isEmpty())
    }

    // ---------- lrc.red ----------

    @Test fun lrcRedPicksTheRightHitBelowTheTopScore() = runBlocking {
        // Live: match.json ranked "The Middle of Starting Over" (5.099) above
        // "Manchild" (5.074) — strict matching, not provider order, decides.
        val match = """{"hits":[
            {"isrc":"USHR11435422","title":"The Middle of Starting Over","artist":"Sabrina Carpenter","duration":212.76,"score":5.099},
            {"isrc":"USUM72504354","title":"Manchild","artist":"Sabrina Carpenter","duration":213.64,"score":5.074}
        ]}"""
        var sawUa = false
        val http = LyricsHttpTransport { url, headers ->
            if (headers["User-Agent"]?.contains("Kasane") == true) sawUa = true
            when {
                "/match.json" in url -> match
                "USUM72504354.ttml" in url -> "<tt><body><div><p begin=\"1s\" end=\"2s\">hi</p></div></body></tt>"
                else -> null
            }
        }
        val out = LrcRedProvider().search(
            LyricsQuery("id", "Manchild", "Sabrina Carpenter", durationMs = 213_645), http)
        assertEquals(listOf("USUM72504354"), out.map { it.sourceRef })
        assertEquals("lrc.red", out[0].attribution)
        assertTrue(sawUa, "lrc.red requires an identifying User-Agent on every request")
    }

    // ---------- LyricsPlus ----------

    private val lyricsPlusBody = """{
        "type": "Word",
        "metadata": "{'source': 'QQ Music', 'songWriters': []}",
        "lyrics": [
            {"time": 565, "duration": 564, "text": "Jack Antonoff", "element": {"singer": "v1"},
             "syllabus": [{"time": 565, "duration": 94, "text": "Jack "}, {"time": 659, "duration": 94, "text": "Antonoff"}]},
            {"time": 2447, "duration": 536, "text": "Oh boy", "element": {"singer": "v1"},
             "syllabus": [{"time": 2447, "duration": 152, "text": "Oh "}, {"time": 2599, "duration": 384, "text": "boy"}]}
        ]}"""

    @Test fun lyricsPlusParsesSyllabusIntoSyllableDoc() = runBlocking {
        val http = LyricsHttpTransport { url, _ ->
            if ("/v2/lyrics/get" in url && url.contains("lyricsplus.prjktla")) lyricsPlusBody else null
        }
        val c = LyricsPlusProvider().fetch(
            LyricsQuery("id", "Manchild", "Sabrina Carpenter", durationMs = 213_645), http)!!
        assertEquals(LyricsSyncKind.SYLLABLE, c.syncHint)
        assertEquals("LyricsPlus (QQ Music)", c.attribution)
        val doc = LyricsResolver(listOf(LyricsPlusProvider()), FakeStore()).parse(c)!!
        assertEquals(LyricsSyncKind.SYLLABLE, doc.syncKind)
        assertEquals("v1", doc.lines[0].agent)
        assertEquals(2, doc.lines[1].words.size)
        assertEquals(2599 + 384, doc.lines[1].words[1].endMs)
    }

    @Test fun lyricsPlusWalksMirrorsUntilOneAnswers() = runBlocking {
        var tried = mutableListOf<String>()
        val http = LyricsHttpTransport { url, _ ->
            tried += url
            if (url.contains("atomix.one")) lyricsPlusBody else null
        }
        val c = LyricsPlusProvider().fetch(LyricsQuery("id", "Manchild", "Sabrina Carpenter"), http)
        assertNotNull(c)
        assertTrue(tried.size >= 2 && tried.any { it.contains("atomix.one") },
            "dead mirrors must be walked past before the answering one: $tried")
    }

    // ---------- NetEase ----------

    @Test fun netEaseMergesLrcWithTranslationAndRomanization() = runBlocking {
        val search = """{"result":{"songs":[{"id":2052050964,"name":"Санта Лючия","duration":208194,
            "artists":[{"name":"Quest Pistols Show"}],"album":{"name":"Звук"}},
            {"id":1,"name":"Санта Лючия (DEALSHOT Remix)","duration":300484,"artists":[{"name":"Quest Pistols"}]}]}}"""
        val lyric = """{"lrc":{"lyric":"[00:10.00]Санта Лючия\n[00:20.00]вторая строка"},
            "tlyric":{"lyric":"[00:10.00]Santa Lucia\n[00:20.00]second line"},
            "romalrc":{"lyric":"[00:10.00]Santa Lyuchiya"}}"""
        val http = LyricsHttpTransport { url, _ ->
            when {
                "api/search/get" in url -> search
                "api/song/lyric?id=2052050964" in url -> lyric
                else -> null
            }
        }
        val out = NetEaseProvider().search(
            LyricsQuery("id", "Санта Лючия", "Quest Pistols Show", durationMs = 208_000), http)
        assertEquals(listOf("2052050964"), out.map { it.sourceRef })
        val doc = LyricsResolver(listOf(NetEaseProvider()), FakeStore()).parse(out[0])!!
        assertEquals("Santa Lucia", doc.lines[0].translatedText)
        assertEquals("Santa Lyuchiya", doc.lines[0].romanizedText)
        assertNull(doc.lines[1].romanizedText, "missing aux lines stay null, never invented")
    }

    // ---------- helpers ----------

    private class FakeStore : LyricsStore {
        override suspend fun stored(trackId: String) = null
        override suspend fun put(trackId: String, entry: StoredLyrics) {}
        override suspend fun setOffset(trackId: String, offsetMs: Long) {}
        override suspend fun setChoice(trackId: String, entry: StoredLyrics) {}
    }

    private fun jsonStr(s: String) = "\"" + s.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", "\\n") + "\""
}

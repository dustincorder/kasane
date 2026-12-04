package cord.kasane.music.lyrics

import kotlin.test.*
import kotlinx.coroutines.runBlocking

class LyricsDedupRatingTest {

    private val store = object : LyricsStore {
        val map = mutableMapOf<String, StoredLyrics>()
        override suspend fun stored(trackId: String) = map[trackId]
        override suspend fun put(trackId: String, entry: StoredLyrics) { map[trackId] = entry }
        override suspend fun setOffset(trackId: String, offsetMs: Long) { map[trackId] = map.getValue(trackId).copy(offsetMs = offsetMs) }
        override suspend fun setChoice(trackId: String, entry: StoredLyrics) { map[trackId] = entry }
    }
    private val noHttp = LyricsHttpTransport { _, _ -> null }
    private val query = LyricsQuery("id", "Song", "Artist", durationMs = 200_000)

    private fun provider(id: String, label: String, vararg results: LyricsCandidate) = object : LyricsProvider {
        override val id = id; override val label = label
        override suspend fun fetch(q: LyricsQuery, http: LyricsHttpTransport) = results.firstOrNull()
        override suspend fun search(q: LyricsQuery, http: LyricsHttpTransport) = results.toList()
    }

    private fun lrcCandidate(id: String, label: String, payload: String, title: String? = null) =
        LyricsCandidate(id, label, sourceRef = "r", title = title, artist = "Artist", album = null,
            durationMs = 200_000, rawFormat = "lrc", rawPayload = payload)

    private fun parsedCandidate(id: String, label: String, doc: LyricsDocument) =
        LyricsCandidate(id, label, sourceRef = "r", title = null, artist = "A", album = null,
            durationMs = null, rawFormat = "lrc", rawPayload = "x").also { it.parsed = doc }

    // --- TTML whitespace -----------------------------------------------------

    // Verbatim line shape from a real Unison (Apple-word TTML) response — Manchild,
    // "You said your phone was broken": word spans separated by whitespace text nodes on <p>.
    private val unisonTtml = """<tt xmlns="http://www.w3.org/ns/ttml" xmlns:itunes="http://music.apple.com/lyric-ttml-internal" xmlns:ttm="http://www.w3.org/ns/ttml#metadata" itunes:timing="Word"><body dur="3:33.646"><div><p begin="10.426" end="12.478" itunes:key="L2" ttm:agent="v1"><span begin="10.426" end="10.759">You</span> <span begin="10.759" end="11.215">said</span> <span begin="11.215" end="11.414">your</span> <span begin="11.414" end="11.783">phone</span> <span begin="11.783" end="12.033">was</span> <span begin="12.033" end="12.478">broken</span></p></div></body></tt>"""

    @Test fun ttmlWordLinesKeepInterWordWhitespace() {
        val doc = TtmlParser.parse(unisonTtml, "unison", "x")!!
        val line = doc.lines.single()
        assertEquals("You said your phone was broken", line.text)
        assertEquals(LyricsSyncKind.WORD, doc.syncKind)
        assertEquals("You ", line.words.first().text)
        assertEquals("broken", line.words.last().text)
    }

    @Test fun ttmlNestedElementsKeepOrderedText() {
        // <span> wrapped in <a>/<em>-style inline elements still emits words in document order.
        val ttml = """<tt xmlns="http://www.w3.org/ns/ttml" xmlns:itunes="http://music.apple.com/lyric-ttml-internal" itunes:timing="Word"><body><div><p begin="1.0" end="3.0"><span begin="1.0" end="1.5">Hello</span> <span begin="1.5" end="2.0"><b>big</b></span> <span begin="2.0" end="3.0">world</span></p></div></body></tt>"""
        val line = TtmlParser.parse(ttml, "p", null)!!.lines.single()
        assertEquals("Hello big world", line.text)
    }

    // --- dedup ----------------------------------------------------------------

    @Test fun identicalRecordsFromDifferentProvidersMergeIntoOne() = runBlocking {
        val lrc = "[00:10.00]same line\n[00:20.00]second"
        val resolver = LyricsResolver(listOf(
            provider("a", "LRCLIB", lrcCandidate("a", "LRCLIB", lrc)),
            provider("b", "NetEase", lrcCandidate("b", "NetEase", lrc)),
        ), store)
        val results = resolver.candidates(query, noHttp)
        assertEquals(1, results.size)
        assertEquals("a", results[0].first.providerId)
        assertEquals(listOf("NetEase"), results[0].first.mergedSources)
    }

    @Test fun differentTimingKeepsRecordsSeparate() = runBlocking {
        val resolver = LyricsResolver(listOf(
            provider("a", "A", lrcCandidate("a", "A", "[00:10.00]line one\n[00:20.00]line two")),
            provider("b", "B", lrcCandidate("b", "B", "[00:11.00]line one\n[00:21.00]line two")),
        ), store)
        assertEquals(2, resolver.candidates(query, noHttp).size)
    }

    @Test fun representativePrefersRicherSyncKind() = runBlocking {
        val lines = listOf(LyricLine(1000, 2000, "same text"))
        val lineDoc = LyricsDocument(lines, LyricsSyncKind.LINE, "a")
        val wordDoc = LyricsDocument(
            listOf(LyricLine(1000, 2000, "same text",
                words = listOf(LyricWord("same", 1000, 1400), LyricWord("text", 1400, 2000)))),
            LyricsSyncKind.WORD, "b")
        val resolver = LyricsResolver(listOf(
            provider("a", "A", parsedCandidate("a", "A", lineDoc)),
            provider("b", "B", parsedCandidate("b", "B", wordDoc)),
        ), store)
        val results = resolver.candidates(query, noHttp)
        assertEquals(1, results.size)
        assertEquals("b", results[0].first.providerId)
        assertEquals(listOf("A"), results[0].first.mergedSources)
    }

    @Test fun unparseableRecordsNeverMergeAcrossProviders() = runBlocking {
        val bad = LyricsCandidate("a", "A", "r1", "T", "A", null, null, "yaml-broken", "!!!")
        val bad2 = LyricsCandidate("b", "B", "r2", "T", "A", null, null, "yaml-broken", "!!!")
        val resolver = LyricsResolver(listOf(provider("a", "A", bad), provider("b", "B", bad2)), store)
        assertEquals(2, resolver.candidates(query, noHttp).size)
    }

    // --- Explicit / Clean / Unknown ------------------------------------------

    @Test fun titleMarkersClassifyReleaseVariant() {
        assertEquals(LyricsContentRating.CLEAN, LyricsRating.classifyTitle("Song (Clean Version)"))
        assertEquals(LyricsContentRating.CLEAN, LyricsRating.classifyTitle("Song [Censored]"))
        assertEquals(LyricsContentRating.EXPLICIT, LyricsRating.classifyTitle("Song (Explicit)"))
        assertEquals(LyricsContentRating.UNKNOWN, LyricsRating.classifyTitle("Song (Live)"))
        assertEquals(LyricsContentRating.UNKNOWN, LyricsRating.classifyTitle(null))
    }

    @Test fun textEvidenceNeedsAtLeastTwoHits() {
        assertEquals(LyricsContentRating.CLEAN,
            LyricsRating.classifyText("f**k the line\nand sh*t happens"))
        assertEquals(LyricsContentRating.EXPLICIT,
            LyricsRating.classifyText("fuck the line\nand shit happens"))
        assertEquals(LyricsContentRating.UNKNOWN, LyricsRating.classifyText("one fuck in a verse"))
        assertEquals(LyricsContentRating.UNKNOWN, LyricsRating.classifyText("totally innocent words"))
    }

    @Test fun cleanAndExplicitVariantsStaySeparateCandidates() = runBlocking {
        val resolver = LyricsResolver(listOf(
            provider("a", "A", lrcCandidate("a", "A", "[00:10.00]f**k the line\n[00:20.00]sh*t happens")),
            provider("b", "B", lrcCandidate("b", "B", "[00:10.00]fuck the line\n[00:20.00]shit happens")),
        ), store)
        val results = resolver.candidates(query, noHttp)
        assertEquals(2, results.size)
        val byProvider = results.associate { it.first.providerId to it.first.contentRating }
        assertEquals(LyricsContentRating.CLEAN, byProvider["a"])
        assertEquals(LyricsContentRating.EXPLICIT, byProvider["b"])
    }

    // --- translations off by default -------------------------------------------

    @Test fun translationParsesButStaysHiddenUntilEnabled() {
        val ttml = """<tt xmlns="http://www.w3.org/ns/ttml" xmlns:ttm="http://www.w3.org/ns/ttml#metadata"><body><div><p begin="1.0" end="2.0">line<span ttm:role="x-translation">перевод</span></p></div></body></tt>"""
        val doc = TtmlParser.parse(ttml, "p", null)!!
        assertEquals("перевод", doc.lines.single().translatedText)
        assertFalse(doc.showTranslations)
        assertTrue(doc.copy(showTranslations = true).showTranslations)
    }
}

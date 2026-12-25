package cord.kasane.music.lyrics

import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class StanzaProviderTest {
    private val sampleJson = """
        {
          "trackId": "dQw4w9WgXcQ",
          "title": "Bed Chem",
          "artist": "Sabrina Carpenter",
          "album": "Short n' Sweet",
          "durationMs": 171000,
          "provider": "owner",
          "provenance": "manual",
          "offsetMs": 150,
          "revision": 2,
          "syncKind": "WORD",
          "hasBackgroundVocals": true,
          "lines": [
            {
              "text": "Only the best",
              "startMs": 1000,
              "endMs": 3200,
              "isBackground": false,
              "words": [
                {"text": "Only ", "startMs": 1000, "endMs": 1400, "isBackground": false},
                {"text": "the ", "startMs": 1400, "endMs": 1700, "isBackground": false},
                {"text": "best", "startMs": 1700, "endMs": 2200, "isBackground": false}
              ],
              "backgroundText": "best, best",
              "backgroundWords": [
                {"text": "best, ", "startMs": 2250, "endMs": 2700, "isBackground": true},
                {"text": "best", "startMs": 2750, "endMs": 3200, "isBackground": true}
              ]
            },
            {
              "text": "You know it",
              "startMs": 3300,
              "endMs": 4500,
              "isBackground": true,
              "words": [],
              "backgroundWords": [],
              "backgroundText": ""
            }
          ]
        }
    """.trimIndent()

    private class MemoryStore : LyricsStore {
        private val map = mutableMapOf<String, StoredLyrics>()
        override suspend fun stored(trackId: String) = map[trackId]
        override suspend fun put(trackId: String, entry: StoredLyrics) { map[trackId] = entry }
        override suspend fun setOffset(trackId: String, offsetMs: Long) {
            map[trackId]?.let { map[trackId] = it.copy(offsetMs = offsetMs) }
        }
        override suspend fun setChoice(trackId: String, entry: StoredLyrics) { map[trackId] = entry }
    }

    private class FakeProvider(
        override val id: String,
        override val label: String,
        private val doc: LyricsCandidate?,
    ) : LyricsProvider {
        override val supportedSyncKinds = setOf(LyricsSyncKind.WORD, LyricsSyncKind.LINE, LyricsSyncKind.PLAIN)
        override suspend fun fetch(query: LyricsQuery, http: LyricsHttpTransport) = doc
    }

    @Test fun parsesWordSyncAndBothBackgroundVocalTypes() {
        val doc = assertNotNull(StanzaParser.parse(sampleJson))
        assertEquals("stanza", doc.providerId)
        assertEquals(LyricsSyncKind.WORD, doc.syncKind)
        assertEquals(150L, doc.offsetMs)
        assertEquals(2, doc.lines.size)
        assertEquals(3, doc.lines[0].words.size)
        assertEquals("best, best", doc.lines[0].backgroundText)
        assertEquals(2, doc.lines[0].backgroundWords.size)
        assertTrue(doc.lines[1].isBackground)
    }

    @Test fun fetchReturnsNullOn404AndInvalidId() = runBlocking {
        val provider = StanzaProvider("https://stanza.example")
        val http404 = LyricsHttpTransport { _, _ -> null }
        assertNull(provider.fetch(LyricsQuery("dQw4w9WgXcQ", "Title", "Artist"), http404))
        assertNull(provider.fetch(LyricsQuery("bad", "Title", "Artist"), http404))
    }

    @Test fun stanzaIsListedFirstButDefersToRealProviderOnTie() = runBlocking {
        val stanza = StanzaProvider("https://stanza.example")
        val realCandidate = LyricsCandidate(
            providerId = "amll",
            providerLabel = "AMLL",
            sourceRef = "real1",
            title = "Bed Chem",
            artist = "Sabrina Carpenter",
            album = null,
            durationMs = 171000,
            rawFormat = "stanza",
            rawPayload = sampleJson,
            syncHint = LyricsSyncKind.WORD,
        )
        val real = FakeProvider("amll", "AMLL", realCandidate)
        val http = LyricsHttpTransport { url, _ ->
            if (url.contains("/v1/lyrics/dQw4w9WgXcQ")) sampleJson else null
        }

        val resolverBoth = LyricsResolver(listOf(stanza, real), MemoryStore())
        val query = LyricsQuery("dQw4w9WgXcQ", "Bed Chem", "Sabrina Carpenter", durationMs = 171000)
        val auto = resolverBoth.resolveState(query, http)
        assertTrue(auto is LyricsResolution.Found)
        assertEquals("amll", auto.document.providerId)

        // When real provider has nothing, Stanza serves the lyrics cleanly.
        val resolverOnlyStanza = LyricsResolver(listOf(stanza, FakeProvider("amll", "AMLL", null)), MemoryStore())
        val fallback = resolverOnlyStanza.resolveState(query, http)
        assertTrue(fallback is LyricsResolution.Found)
        assertEquals("stanza", fallback.document.providerId)
    }

    @Test fun detectsConfirmedNoLyricsFromTrackSummary() = runBlocking {
        val stanza = StanzaProvider("https://stanza.example")
        val httpNoLyrics = LyricsHttpTransport { url, _ ->
            if (url == "https://stanza.example/v1/tracks/dQw4w9WgXcQ") {
                """{"trackId":"dQw4w9WgXcQ","status":"no_lyrics","markedAt":"2026-12-25 22:17:11"}"""
            } else {
                null
            }
        }
        assertTrue(stanza.isConfirmedNoLyrics("dQw4w9WgXcQ", httpNoLyrics))
        val http404 = LyricsHttpTransport { _, _ -> null }
        kotlin.test.assertFalse(stanza.isConfirmedNoLyrics("dQw4w9WgXcQ", http404))
    }
}

package cord.kasane.music.lyrics

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull

/** lrclib.net — free synchronized-lyrics API, no auth. `/api/get` needs an exact
 *  (artist, title, album?, duration?) tuple; `/api/search` powers the manual picker.
 *  Since the lyricsfile rollout records may carry `hasWordSync` + `lyricsfile`
 *  (per-word YAML) — preferred over plain synced LRC when present.
 *
 *  Search quirks measured against the live API (2026-11): every form is capped at
 *  20 entries, no paging; the free-text `q` is a fragile composite match that misses
 *  multi-word Cyrillic titles ("Quest Pistols Show Санта Лючия" → 0 hits for a track
 *  that exists), and `track_name` is a prefix-ish match that also fails multi-word
 *  Cyrillic. The query chain below covers the observed gaps; strict filtering then
 *  keeps only this recording. */
class LrcLibProvider(private val baseUrl: String = "https://lrclib.net") : LyricsProvider {
    override val id = "lrclib"
    override val label = "LRCLIB"
    override val supportedSyncKinds = setOf(LyricsSyncKind.WORD, LyricsSyncKind.LINE, LyricsSyncKind.PLAIN)

    private val json = Json { ignoreUnknownKeys = true }

    override suspend fun fetch(query: LyricsQuery, http: LyricsHttpTransport): LyricsCandidate? {
        // The strict tuple first — YouTube album naming often differs from LRCLIB's
        // ("Album - Single", deluxe tags), so the album-less variant is the next attempt.
        val strict = strictGet(query, http, includeAlbum = true)
            ?: if (query.album != null) strictGet(query, http, includeAlbum = false) else null
        // A strict hit with real timing is the most reliable answer possible — exact tuple
        // AND exact duration. A plain-only strict hit is NOT terminal: the search index may
        // hold a synced entry pressed against a different-length master (speed-up edits
        // typically carry plain-only records of their own), which rescaling puts in place.
        if (strict != null && strict.syncHint != LyricsSyncKind.PLAIN) return strict
        val found = search(query, http).firstOrNull()
        return found ?: strict
    }

    private suspend fun strictGet(query: LyricsQuery, http: LyricsHttpTransport, includeAlbum: Boolean): LyricsCandidate? {
        val url = buildString {
            append("$baseUrl/api/get?track_name=").append(enc(query.title))
            append("&artist_name=").append(enc(query.artist))
            if (includeAlbum) query.album?.let { append("&album_name=").append(enc(it)) }
            query.durationMs?.takeIf { it > 0 }?.let { append("&duration=").append(it / 1000) }
        }
        val body = http.get(url) ?: return null
        val entry = json.parseToJsonElement(body) as? JsonObject ?: return null
        return entry.toCandidate()
    }

    override suspend fun search(query: LyricsQuery, http: LyricsHttpTransport): List<LyricsCandidate> {
        val raw = LinkedHashMap<String, LyricsCandidate>()
        suspend fun run(url: String): Boolean {
            val body = http.get(url) ?: return false
            val list = json.parseToJsonElement(body) as? JsonArray ?: return false
            for (item in list) {
                val candidate = (item as? JsonObject)?.toCandidate() ?: continue
                raw.putIfAbsent(candidate.sourceRef ?: "${candidate.title}|${candidate.artist}", candidate)
            }
            return LyricsMatch.relevant(query, raw.values.toList()).isNotEmpty()
        }
        // Structured params are the most precise when they work; the composite `q`
        // catches records the structured form misses; a bare-artist `q` is the last
        // resort for the multi-word-title cases where both of the above answer empty.
        if (query.artist.isNotBlank()) {
            run("$baseUrl/api/search?track_name=${enc(query.title)}&artist_name=${enc(query.artist)}")
        }
        run("$baseUrl/api/search?q=" + enc(listOfNotNull(
            query.artist.takeIf { it.isNotBlank() }, query.title).joinToString(" ")))
        if (raw.isEmpty() || !LyricsMatch.relevant(query, raw.values.toList()).any {
                LyricsMatch.versionsCompatible(query.title, it.title.orEmpty()) &&
                    LyricsMatch.durationClose(it.durationMs, query.durationMs)
            }) {
            if (query.artist.isNotBlank()) run("$baseUrl/api/search?q=" + enc(query.artist))
            else run("$baseUrl/api/search?q=" + enc(query.title))
        }
        return LyricsMatch.relevant(query, raw.values.toList(), limit = 10)
    }

    private fun JsonObject.toCandidate(): LyricsCandidate? {
        val lyricsFile = this["lyricsfile"]?.jsonPrimitive?.content?.takeIf { it.isNotBlank() }
        val wordSynced = this["hasWordSync"]?.jsonPrimitive?.booleanOrNull == true && lyricsFile != null
        val synced = this["syncedLyrics"]?.jsonPrimitive?.content?.takeIf { it.isNotBlank() }
        val plain = this["plainLyrics"]?.jsonPrimitive?.content?.takeIf { it.isNotBlank() }
        val (format, payload, hint) = when {
            wordSynced -> Triple("lyricsfile", lyricsFile!!, LyricsSyncKind.WORD)
            synced != null -> Triple("lrc", synced, LyricsSyncKind.LINE)
            plain != null -> Triple("plain", plain, LyricsSyncKind.PLAIN)
            else -> return null
        }
        return LyricsCandidate(id, label, sourceRef = this["id"]?.jsonPrimitive?.longOrNull?.toString(),
            title = this["trackName"]?.jsonPrimitive?.content,
            artist = this["artistName"]?.jsonPrimitive?.content,
            album = this["albumName"]?.jsonPrimitive?.content,
            durationMs = this["duration"]?.jsonPrimitive?.doubleOrNull?.let { (it * 1000).toLong() },
            rawFormat = format, rawPayload = payload, syncHint = hint)
    }

    private fun enc(value: String) = urlEncode(value)
}

/** RFC 3986 query-component encoding, multiplatform (java.net is not in commonMain).
 *  Only ASCII unreserved chars pass through — a byte like 0xD0 is a letter ('Ð') as a
 *  char but still just a UTF-8 fragment here and MUST stay percent-encoded, otherwise
 *  every Cyrillic artist/title reaches the API as mojibake. */
internal fun urlEncode(value: String): String {
    val out = StringBuilder()
    for (b in value.encodeToByteArray()) {
        val c = b.toInt() and 0xFF
        if (c in 0x30..0x39 || c in 0x41..0x5A || c in 0x61..0x7A ||
            c == 0x2D || c == 0x5F || c == 0x2E || c == 0x7E) out.append(c.toChar())
        else out.append('%').append(c.toString(16).uppercase().padStart(2, '0'))
    }
    return out.toString()
}

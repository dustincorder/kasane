package cord.kasane.music.lyrics

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonPrimitive

/**
 * lrc.red — Apple-Music-grade TTML (line/word/syllable timing, agents, background
 * vocals, song parts) keyed by ISRC. `match.json` ranks fuzzy title/artist/duration
 * hits — its top score is not necessarily the right song, so candidates still go
 * through the shared strict filter. Terms: an identifying User-Agent is required
 * on every request and lrc.red must be credited in the UI ([attribution]).
 */
class LrcRedProvider(
    private val baseUrl: String = "https://lrc.red",
    private val userAgent: String = "Kasane/1.0 (+https://github.com/dustincorder/kasane)",
) : LyricsProvider {
    override val id = "lrc-red"
    override val label = "lrc.red"
    override val supportedSyncKinds = setOf(LyricsSyncKind.WORD, LyricsSyncKind.LINE)

    private val json = Json { ignoreUnknownKeys = true }
    private val headers get() = mapOf("User-Agent" to userAgent)

    override suspend fun fetch(query: LyricsQuery, http: LyricsHttpTransport): LyricsCandidate? =
        search(query, http).firstOrNull()

    override suspend fun search(query: LyricsQuery, http: LyricsHttpTransport): List<LyricsCandidate> {
        val url = buildString {
            append("$baseUrl/match.json?title=").append(urlEncode(query.title))
            if (query.artist.isNotBlank()) append("&artist=").append(urlEncode(query.artist))
            query.durationMs?.takeIf { it > 0 }?.let { append("&duration=").append(it / 1000.0) }
        }
        val body = http.get(url, headers) ?: return emptyList()
        val hits = ((json.parseToJsonElement(body) as? JsonObject)?.get("hits") as? JsonArray)
            .orEmpty().mapNotNull { it as? JsonObject }
        val hitsAsCandidates = hits.map { hit ->
            LyricsCandidate(id, label, sourceRef = hit["isrc"]?.jsonPrimitive?.content,
                title = hit["title"]?.jsonPrimitive?.content,
                artist = hit["artist"]?.jsonPrimitive?.content,
                album = hit["album"]?.jsonPrimitive?.content,
                durationMs = hit["duration"]?.jsonPrimitive?.doubleOrNull?.let { (it * 1000).toLong() },
                rawFormat = "ttml", rawPayload = "", syncHint = LyricsSyncKind.WORD,
                attribution = "lrc.red")
        }
        return LyricsMatch.relevant(query, hitsAsCandidates, limit = 5).mapNotNull { hit ->
            val isrc = hit.sourceRef ?: return@mapNotNull null
            val ttml = http.get("$baseUrl/s/$isrc.ttml", headers) ?: return@mapNotNull null
            hit.copy(rawPayload = ttml)
        }
    }
}

package cord.kasane.music.lyrics

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull

/**
 * Unison (unison.betterlyrics.org) — community lyrics keyed by YouTube video id,
 * which makes `fetch` a direct hit for us (our track ids are YouTube videoIds).
 * Terms of use: display "Lyrics from Unison" plus the submitter's name — carried
 * through [LyricsCandidate.attribution]/[LyricsDocument.attribution]. Read-only:
 * submitting/voting needs signatures we don't implement.
 */
class UnisonProvider(private val baseUrl: String = "https://unison.betterlyrics.org") : LyricsProvider {
    override val id = "unison"
    override val label = "Unison"
    override val supportedSyncKinds = setOf(LyricsSyncKind.WORD, LyricsSyncKind.LINE, LyricsSyncKind.PLAIN)

    private val json = Json { ignoreUnknownKeys = true }

    override suspend fun fetch(query: LyricsQuery, http: LyricsHttpTransport): LyricsCandidate? {
        record(http.get("$baseUrl/lyrics?v=" + urlEncode(query.trackId)))?.let { return it }
        val url = buildString {
            append("$baseUrl/lyrics?song=").append(urlEncode(query.title))
            append("&artist=").append(urlEncode(query.artist))
            query.durationMs?.takeIf { it > 0 }?.let { append("&duration=").append(it / 1000) }
            query.album?.let { append("&album=").append(urlEncode(it)) }
        }
        return record(http.get(url))
    }

    override suspend fun search(query: LyricsQuery, http: LyricsHttpTransport): List<LyricsCandidate> {
        val q = listOfNotNull(query.artist.takeIf { it.isNotBlank() }, query.title).joinToString(" ")
        val body = http.get("$baseUrl/lyrics/search?q=" + urlEncode(q)) ?: return emptyList()
        val data = (json.parseToJsonElement(body) as? JsonObject)?.get("data") as? JsonArray
            ?: return emptyList()
        // Hits carry metadata only — the payload is fetched per accepted candidate.
        val hits = data.mapNotNull { it as? JsonObject }
            .filter {
                val t = it["song"]?.jsonPrimitive?.content.orEmpty()
                LyricsMatch.sameRecording(query.title, query.artist,
                    t, it["artist"]?.jsonPrimitive?.content) ||
                    (query.relaxed && (LyricsMatch.normalize(t) == LyricsMatch.normalize(query.title) ||
                        LyricsMatch.coreTitle(t) == LyricsMatch.coreTitle(query.title)))
            }
            .filter { query.relaxed || LyricsMatch.durationClose(
                it["duration"]?.jsonPrimitive?.longOrNull?.let { d -> d * 1000 },
                query.durationMs, toleranceMs = 10_000) }
            .take(5)
        return hits.mapNotNull { hit ->
            val videoId = hit["videoId"]?.jsonPrimitive?.content ?: return@mapNotNull null
            record(http.get("$baseUrl/lyrics?v=" + urlEncode(videoId)), hit)
        }
    }

    /** `{success,data{...}}` — the record's `lyrics` field holds TTML/LRC/plain per `format`. */
    private fun record(body: String?, hitMeta: JsonObject? = null): LyricsCandidate? {
        val data = ((body ?: return null).let { json.parseToJsonElement(it) as? JsonObject })
            ?.takeIf { it["success"]?.jsonPrimitive?.booleanOrNull == true }?.get("data") as? JsonObject
            ?: return null
        val format = data["format"]?.jsonPrimitive?.content?.lowercase()
        val payload = data["lyrics"]?.jsonPrimitive?.content?.takeIf { it.isNotBlank() } ?: return null
        val submitter = (data["submitter"] as? JsonObject)?.get("displayName")?.jsonPrimitive?.content
        return LyricsCandidate(id, label,
            sourceRef = data["videoId"]?.jsonPrimitive?.content ?: data["id"]?.jsonPrimitive?.longOrNull?.toString(),
            title = data["song"]?.jsonPrimitive?.content,
            artist = data["artist"]?.jsonPrimitive?.content,
            album = null,
            durationMs = data["duration"]?.jsonPrimitive?.doubleOrNull?.let { (it * 1000).toLong() }
                ?: hitMeta?.get("duration")?.jsonPrimitive?.longOrNull?.let { it * 1000 },
            rawFormat = when (format) { "ttml" -> "ttml"; "lrc" -> "lrc"; else -> "plain" },
            rawPayload = payload,
            syncHint = when (data["syncType"]?.jsonPrimitive?.content?.lowercase() ?: hitMeta?.get("syncType")?.jsonPrimitive?.content?.lowercase()) {
                "richsync", "word" -> LyricsSyncKind.WORD
                "synced", "line" -> LyricsSyncKind.LINE
                else -> LyricsSyncKind.PLAIN
            },
            language = data["language"]?.jsonPrimitive?.content ?: hitMeta?.get("language")?.jsonPrimitive?.content,
            attribution = "Lyrics from Unison" + submitter?.let { " — $it" }.orEmpty())
    }
}

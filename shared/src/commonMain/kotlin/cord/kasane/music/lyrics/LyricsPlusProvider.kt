package cord.kasane.music.lyrics

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull

/**
 * LyricsPlus (YouLy+ backend) — aggregator over Apple/Musixmatch/Spotify/QQ.
 * `/v2/lyrics/get` returns one winner document: `type` Word (per-syllable `syllabus`
 * timing → [LyricsSyncKind.SYLLABLE]) or Line. Community mirrors; we walk them in
 * order until one answers — no auth needed. The upstream source is reported in
 * `metadata.source` and surfaced as [attribution] ("QQ Music", "Apple Music", ...).
 */
class LyricsPlusProvider(
    private val mirrors: List<String> = listOf(
        "https://lyricsplus.prjktla.my.id",
        "https://binimum.org",
        "https://atomix.one",
        "https://prjktla.workers.dev",
    ),
) : LyricsProvider {
    override val id = "lyricsplus"
    override val label = "LyricsPlus"
    override val supportedSyncKinds = setOf(LyricsSyncKind.SYLLABLE, LyricsSyncKind.LINE)

    private val json = Json { ignoreUnknownKeys = true }

    override suspend fun fetch(query: LyricsQuery, http: LyricsHttpTransport): LyricsCandidate? {
        val suffix = buildString {
            append("/v2/lyrics/get?title=").append(urlEncode(query.title))
            if (query.artist.isNotBlank()) append("&artist=").append(urlEncode(query.artist))
            query.album?.let { append("&album=").append(urlEncode(it)) }
            query.durationMs?.takeIf { it > 0 }?.let { append("&duration=").append(it / 1000.0) }
        }
        for (mirror in mirrors) {
            val body = try { http.get(mirror + suffix) } catch (e: kotlinx.coroutines.CancellationException) { throw e }
                catch (_: Exception) { continue } ?: continue
            val obj = json.parseToJsonElement(body) as? JsonObject ?: continue
            val lines = obj["lyrics"] as? JsonArray
            if (lines == null || lines.isEmpty()) continue
            return LyricsCandidate(id, label,
                sourceRef = obj["isrc"]?.jsonPrimitive?.content,
                title = query.title, artist = query.artist, album = query.album,
                durationMs = query.durationMs,
                rawFormat = "lyricsplus", rawPayload = body,
                syncHint = if (obj["type"]?.jsonPrimitive?.content.equals("Word", ignoreCase = true))
                    LyricsSyncKind.SYLLABLE else LyricsSyncKind.LINE,
                attribution = LyricsPlusParser.sourceOf(body)?.let { "LyricsPlus ($it)" })
        }
        return null
    }
}

/** `lyrics[]` rows carry ms `time`/`duration` and a `syllabus` of per-syllable words. */
object LyricsPlusParser {
    private val json = Json { ignoreUnknownKeys = true }
    private val SOURCE = Regex("'source':\\s*'([^']*)'")

    /** `metadata` is a Python-dict string, not JSON — pull the upstream source name out. */
    fun sourceOf(raw: String): String? = SOURCE.find(raw)?.groupValues?.get(1)?.takeIf { it.isNotBlank() }

    fun parse(raw: String, providerId: String, sourceRef: String? = null,
              title: String? = null, artist: String? = null, album: String? = null,
              attribution: String? = null, language: String? = null): LyricsDocument? {
        val obj = json.parseToJsonElement(raw) as? JsonObject ?: return null
        val rows = obj["lyrics"] as? JsonArray ?: return null
        val lines = mutableListOf<LyricLine>()
        for (row in rows) {
            val line = row as? JsonObject ?: continue
            val start = line["time"]?.jsonPrimitive?.doubleOrNull?.toLong() ?: continue
            val dur = line["duration"]?.jsonPrimitive?.doubleOrNull?.toLong() ?: 0L
            val words = (line["syllabus"] as? JsonArray).orEmpty().mapNotNull { w ->
                val s = (w as? JsonObject) ?: return@mapNotNull null
                val ws = s["time"]?.jsonPrimitive?.doubleOrNull?.toLong() ?: return@mapNotNull null
                val wd = s["duration"]?.jsonPrimitive?.doubleOrNull?.toLong() ?: 0L
                LyricWord(s["text"]?.jsonPrimitive?.content.orEmpty(), ws, ws + wd)
            }
            val text = line["text"]?.jsonPrimitive?.content?.trim()
                ?: words.joinToString("") { it.text }.trim()
            val agent = (line["element"] as? JsonObject)?.get("singer")?.jsonPrimitive?.content
            lines += LyricLine(start, start + dur, text, words, agent = agent?.takeIf { it.isNotBlank() })
        }
        if (lines.isEmpty()) return null
        lines.sortBy { it.startMs }
        val kind = if (obj["type"]?.jsonPrimitive?.content.equals("Word", ignoreCase = true)
            && lines.any { it.words.isNotEmpty() }) LyricsSyncKind.SYLLABLE else LyricsSyncKind.LINE
        return LyricsDocument(LrcParser.boundLineEnds(lines), kind, providerId, sourceRef,
            attribution = attribution ?: sourceOf(raw)?.let { "LyricsPlus ($it)" },
            title = title, artist = artist, album = album, language = language)
    }
}

package cord.kasane.music.lyrics

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put

/**
 * NetEase Cloud Music — public endpoints, no key. `api/search/get` finds the song,
 * `api/song/lyric` returns `lrc` (timed lines), `tlyric` (a translation, often
 * Chinese even for Western tracks), `romalrc` (romanization) and sometimes `yrc`
 * (char-level word sync — not consumed yet, the format is a separate parser).
 * The three line-timed layers share timestamps and are merged into one LINE doc.
 * Best coverage on the Chinese catalogue; translations are the unique value.
 */
class NetEaseProvider(private val baseUrl: String = "https://music.163.com") : LyricsProvider {
    override val id = "netease"
    override val label = "NetEase"
    override val supportedSyncKinds = setOf(LyricsSyncKind.LINE, LyricsSyncKind.PLAIN)

    private val json = Json { ignoreUnknownKeys = true }

    override suspend fun fetch(query: LyricsQuery, http: LyricsHttpTransport): LyricsCandidate? =
        search(query, http).firstOrNull()

    override suspend fun search(query: LyricsQuery, http: LyricsHttpTransport): List<LyricsCandidate> {
        val q = listOfNotNull(query.artist.takeIf { it.isNotBlank() }, query.title).joinToString(" ")
        val body = http.get("$baseUrl/api/search/get?s=${urlEncode(q)}&type=1&limit=10") ?: return emptyList()
        val songs = ((json.parseToJsonElement(body) as? JsonObject)
            ?.get("result") as? JsonObject)?.get("songs") as? JsonArray ?: return emptyList()
        val hits = songs.mapNotNull { s ->
            val song = s as? JsonObject ?: return@mapNotNull null
            val artists = (song["artists"] as? JsonArray).orEmpty()
                .mapNotNull { (it as? JsonObject)?.get("name")?.jsonPrimitive?.content }
            LyricsCandidate(id, label, sourceRef = song["id"]?.jsonPrimitive?.longOrNull?.toString(),
                title = song["name"]?.jsonPrimitive?.content,
                artist = artists.joinToString(" & ").takeIf { it.isNotBlank() },
                album = (song["album"] as? JsonObject)?.get("name")?.jsonPrimitive?.content,
                durationMs = song["duration"]?.jsonPrimitive?.longOrNull,
                rawFormat = "netease", rawPayload = "", syncHint = LyricsSyncKind.LINE,
                attribution = "NetEase")
        }
        return LyricsMatch.relevant(query, hits, limit = 5).mapNotNull { hit ->
            val id = hit.sourceRef ?: return@mapNotNull null
            val lyr = http.get("$baseUrl/api/song/lyric?id=$id&lv=1&kv=1&tv=-1&yv=1&rv=1") ?: return@mapNotNull null
            val payload = NetEaseLyricsParser.pack(lyr) ?: return@mapNotNull null
            hit.copy(rawPayload = payload)
        }
    }
}

/**
 * NetEase lyric payload: JSON `{lrc, tlyric, romalrc}` of LRC text, merged by equal
 * line timestamps into one LINE document — `tlyric` lands on `translatedText`,
 * `romalrc` on `romanizedText`. `yrc` (char-level sync) is fetched but not yet used.
 */
object NetEaseLyricsParser {
    private val json = Json { ignoreUnknownKeys = true }
    private val LINE_TAG = Regex("""\[(\d{1,2}):(\d{1,2})(?:\.(\d{1,3}))?\]""")

    /** Extracts the three LRC layers from the raw API body; null when nothing usable. */
    fun pack(apiBody: String): String? {
        val obj = json.parseToJsonElement(apiBody) as? JsonObject ?: return null
        fun layer(key: String) = (obj[key] as? JsonObject)?.get("lyric")?.jsonPrimitive?.content
            ?.takeIf { it.isNotBlank() }
        val lrc = layer("lrc"); val tlyric = layer("tlyric"); val romalrc = layer("romalrc")
        if (lrc == null && tlyric == null) return null
        return buildJsonObject {
            put("lrc", lrc ?: "")
            tlyric?.let { put("tlyric", it) }
            romalrc?.let { put("romalrc", it) }
        }.toString()
    }

    fun parse(raw: String, providerId: String, sourceRef: String? = null,
              title: String? = null, artist: String? = null, album: String? = null,
              attribution: String? = null, language: String? = null): LyricsDocument? {
        val obj = json.parseToJsonElement(raw) as? JsonObject ?: return null
        val lrc = obj["lrc"]?.jsonPrimitive?.content.orEmpty()
        val main = LrcParser.parse(lrc, providerId, sourceRef, title, artist, album) ?: return null
        fun aux(key: String): Map<Long, String> {
            val text = obj[key]?.jsonPrimitive?.content ?: return emptyMap()
            val out = LinkedHashMap<Long, String>()
            for (row in text.lineSequence()) {
                val m = LINE_TAG.find(row.trim()) ?: continue
                val mm = m.groupValues[1].toLongOrNull() ?: continue
                val ss = m.groupValues[2].toLongOrNull() ?: continue
                val xx = (m.groupValues.getOrNull(3) ?: "").let { if (it.isBlank()) 0L else it.padEnd(3, '0').take(3).toLongOrNull() ?: 0L }
                val t = row.trim().substring(m.range.last + 1).trim()
                if (t.isNotEmpty()) out[mm * 60_000 + ss * 1_000 + xx] = t
            }
            return out
        }
        val translations = aux("tlyric"); val romanizations = aux("romalrc")
        if (translations.isEmpty() && romanizations.isEmpty()) {
            return main.copy(attribution = attribution, language = language)
        }
        val merged = main.lines.map { line ->
            line.copy(translatedText = translations[line.startMs] ?: line.translatedText,
                romanizedText = romanizations[line.startMs] ?: line.romanizedText)
        }
        return main.copy(lines = merged, attribution = attribution, language = language)
    }
}

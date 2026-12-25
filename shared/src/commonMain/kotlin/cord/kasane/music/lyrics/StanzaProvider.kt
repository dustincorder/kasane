package cord.kasane.music.lyrics

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull

/** Parses Stanza's published JSON lyrics format (edge/src/schema.ts) into [LyricsDocument]. */
object StanzaParser {
    private val json = Json { ignoreUnknownKeys = true }

    fun parse(
        payload: String,
        providerId: String = "stanza",
        sourceRef: String? = null,
        fallbackTitle: String? = null,
        fallbackArtist: String? = null,
        fallbackAlbum: String? = null,
        fallbackAttribution: String? = null,
    ): LyricsDocument? {
        val root = runCatching { json.parseToJsonElement(payload).jsonObject }.getOrNull() ?: return null
        val rawLines = root["lines"] as? JsonArray ?: return null
        val lines = rawLines.mapNotNull { el -> parseLine(el as? JsonObject ?: return@mapNotNull null) }
        if (lines.none { !it.isInstrumentalBreak }) return null
        val hasWords = lines.any { it.words.isNotEmpty() || it.backgroundWords.isNotEmpty() }
        val hasTiming = lines.any { it.startMs > 0L || it.endMs > it.startMs }
        val declared = root["syncKind"]?.jsonPrimitive?.contentOrNull?.uppercase()?.let {
            runCatching { LyricsSyncKind.valueOf(it) }.getOrNull()
        }
        val syncKind = when {
            hasWords -> if (declared == LyricsSyncKind.SYLLABLE) LyricsSyncKind.SYLLABLE else LyricsSyncKind.WORD
            hasTiming -> LyricsSyncKind.LINE
            else -> LyricsSyncKind.PLAIN
        }
        return LyricsDocument(
            lines = LyricBackgroundVocals.normalize(lines),
            syncKind = syncKind,
            providerId = providerId,
            sourceRef = sourceRef ?: root["trackId"]?.jsonPrimitive?.contentOrNull,
            attribution = fallbackAttribution ?: root["provider"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() } ?: "Stanza",
            title = root["title"]?.jsonPrimitive?.contentOrNull ?: fallbackTitle,
            artist = root["artist"]?.jsonPrimitive?.contentOrNull ?: fallbackArtist,
            album = root["album"]?.jsonPrimitive?.contentOrNull ?: fallbackAlbum,
            offsetMs = root["offsetMs"]?.jsonPrimitive?.longOrNull ?: 0L,
        )
    }

    private fun parseLine(obj: JsonObject): LyricLine? {
        val text = obj["text"]?.jsonPrimitive?.contentOrNull ?: return null
        val startMs = obj["startMs"]?.jsonPrimitive?.longOrNull ?: 0L
        val endMs = obj["endMs"]?.jsonPrimitive?.longOrNull ?: startMs
        val isBg = obj["isBackground"]?.jsonPrimitive?.booleanOrNull ?: false
        val words = parseWords(obj["words"] as? JsonArray, defaultBg = isBg)
        val bgWords = parseWords(obj["backgroundWords"] as? JsonArray, defaultBg = true)
        val bgText = obj["backgroundText"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
        return LyricLine(
            startMs = startMs,
            endMs = endMs,
            text = text,
            words = words,
            isBackground = isBg,
            backgroundText = bgText,
            backgroundWords = bgWords,
        )
    }

    private fun parseWords(arr: JsonArray?, defaultBg: Boolean): List<LyricWord> {
        if (arr == null || arr.isEmpty()) return emptyList()
        return arr.mapNotNull { el ->
            val obj = el as? JsonObject ?: return@mapNotNull null
            val text = obj["text"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
            val startMs = obj["startMs"]?.jsonPrimitive?.longOrNull ?: return@mapNotNull null
            val endMs = obj["endMs"]?.jsonPrimitive?.longOrNull ?: return@mapNotNull null
            if (endMs <= startMs) return@mapNotNull null
            LyricWord(
                text = text,
                startMs = startMs,
                endMs = endMs,
                isBackground = obj["isBackground"]?.jsonPrimitive?.booleanOrNull ?: defaultBg,
            )
        }
    }
}

/**
 * Stanza lyrics database provider.
 *
 * Queried first and listed first in manual Sources, returning null cleanly on 404 ("no lyrics")
 * so fallback to upstream providers is immediate. While Stanza is in testing, [preferOtherOnTie]
 * is true so AUTO resolution prefers established upstream providers when both return usable lyrics
 * of equal sync precision; manual selection and tracks missing elsewhere use Stanza directly.
 */
class StanzaProvider(
    baseUrl: String = DEFAULT_BASE_URL,
) : LyricsProvider {
    private val normalizedBase = baseUrl.trim().trimEnd('/')
    override val id = "stanza"
    override val label = "Stanza"
    override val supportedSyncKinds = setOf(
        LyricsSyncKind.PLAIN,
        LyricsSyncKind.LINE,
        LyricsSyncKind.WORD,
        LyricsSyncKind.SYLLABLE,
    )
    override val preferOtherOnTie: Boolean = true

    /** Checks Stanza's track summary endpoint for an explicit owner-confirmed `status: "no_lyrics"` mark. */
    suspend fun isConfirmedNoLyrics(trackId: String, http: LyricsHttpTransport): Boolean {
        if (normalizedBase.isEmpty() || !VIDEO_ID_REGEX.matches(trackId)) return false
        val body = runCatching { http.get("$normalizedBase/v1/tracks/$trackId", emptyMap()) }.getOrNull() ?: return false
        return runCatching {
            Json.parseToJsonElement(body).jsonObject["status"]?.jsonPrimitive?.contentOrNull == "no_lyrics"
        }.getOrDefault(false)
    }

    override suspend fun fetch(query: LyricsQuery, http: LyricsHttpTransport): LyricsCandidate? {
        if (normalizedBase.isEmpty() || !VIDEO_ID_REGEX.matches(query.trackId)) return null
        val url = "$normalizedBase/v1/lyrics/${query.trackId}?format=json"
        val body = http.get(url, emptyMap()) ?: return null
        val doc = StanzaParser.parse(body, providerId = id, sourceRef = query.trackId, fallbackTitle = query.title, fallbackArtist = query.artist, fallbackAlbum = query.album) ?: return null
        return LyricsCandidate(
            providerId = id,
            providerLabel = label,
            sourceRef = query.trackId,
            title = doc.title ?: query.title,
            artist = doc.artist ?: query.artist,
            album = doc.album ?: query.album,
            durationMs = query.durationMs,
            rawFormat = "stanza",
            rawPayload = body,
            syncHint = doc.syncKind,
            attribution = "Stanza",
        ).also { it.parsed = doc }
    }

    companion object {
        const val DEFAULT_BASE_URL = "https://stanza-api.biryuknikita842.workers.dev"
        private val VIDEO_ID_REGEX = Regex("^[A-Za-z0-9_-]{11}$")
    }
}

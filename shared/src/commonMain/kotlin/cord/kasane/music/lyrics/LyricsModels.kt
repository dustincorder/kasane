package cord.kasane.music.lyrics

import kotlinx.serialization.Serializable

/** How precisely the timing in a lyrics document can drive playback highlighting.
 *  Declaration order is also the quality order used by the resolver. A provider that
 *  ships no timings at all is PLAIN — timing is never fabricated. */
enum class LyricsSyncKind { PLAIN, LINE, WORD, SYLLABLE }

/** Evidence-based release variant of a lyrics record; UNKNOWN is the honest default. */
enum class LyricsContentRating { UNKNOWN, EXPLICIT, CLEAN }

@Serializable
data class LyricWord(val text: String, val startMs: Long, val endMs: Long, val isBackground: Boolean = false)

@Serializable
data class LyricLine(
    val startMs: Long,
    val endMs: Long,
    val text: String,
    /** Word-level timing when the source provides it; empty for line-synced and plain lyrics. */
    val words: List<LyricWord> = emptyList(),
    val agent: String? = null,
    val isBackground: Boolean = false,
    val translatedText: String? = null,
    val romanizedText: String? = null,
    val backgroundText: String? = null,
    val backgroundWords: List<LyricWord> = emptyList(),
) {
    val isInstrumentalBreak: Boolean
        get() = text.isBlank() && words.isEmpty() && backgroundText.isNullOrBlank() && backgroundWords.isEmpty()
}

/** A parsed lyrics document: the only shape UI and storage ever see. */
@Serializable
data class LyricsDocument(
    val lines: List<LyricLine>,
    val syncKind: LyricsSyncKind,
    /** Id of the [LyricsProvider] that produced it ("lrclib", "ytmusic", "amll-db", "user", ...). */
    val providerId: String,
    /** Provider-side identifier of the record (for manual selection & attribution links). */
    val sourceRef: String? = null,
    /** Source attribution ("LRCLIB", "Musixmatch", "Apple Music", "user upload"). */
    val attribution: String? = null,
    val title: String? = null,
    val artist: String? = null,
    val album: String? = null,
    /** User-applied timing correction, milliseconds; positive shifts lyrics later. */
    val offsetMs: Long = 0,
    /** BCP-47-ish language code when the provider reports one ("en", "ru"); null when unknown. */
    val language: String? = null,
    /** Classified release variant — see [LyricsContentRating]; UNKNOWN unless evidence exists. */
    val contentRating: LyricsContentRating = LyricsContentRating.UNKNOWN,
    /** Translations/romanizations render only when the user opted in — OFF by default. */
    val showTranslations: Boolean = false,
    /** True when line/word timestamps were uniformly rescaled because the provider's record
     *  targets a different-length recording (sped-up/slowed edits). Honest provenance: the
     *  timing is derived, not measured — the UI may badge it and the user offset still applies. */
    val timeScaled: Boolean = false,
) {
    val usable: Boolean get() = lines.any { !it.isInstrumentalBreak }
    val hasTiming: Boolean get() = syncKind != LyricsSyncKind.PLAIN
    /** All line texts joined — used by content classification, never for rendering. */
    val plainText: String get() = lines.joinToString("\n") { line ->
        if (line.backgroundText.isNullOrBlank()) line.text else "${line.text} (${line.backgroundText})"
    }
}

/** One result a provider can offer for a track — includes the raw payload for offline storage. */
data class LyricsCandidate(
    val providerId: String,
    val providerLabel: String,
    val sourceRef: String?,
    val title: String?, val artist: String?, val album: String?, val durationMs: Long?,
    /** Provider-native payload (LRC / enhanced LRC / TTML / lyricsfile-YAML / JSON). Parsed lazily. */
    val rawFormat: String,
    val rawPayload: String,
    /** Sync precision the provider claims for this record, before parsing the payload. */
    val syncHint: LyricsSyncKind? = null,
    /** Language code when the provider reports one. */
    val language: String? = null,
    /** Credit the provider's terms require us to show ("Unison — submitted by X", "lrc.red"). */
    val attribution: String? = null,
    /** Classified release variant — see [LyricsContentRating]; UNKNOWN unless evidence exists. */
    val contentRating: LyricsContentRating = LyricsContentRating.UNKNOWN,
    /** Other provider labels whose records collapsed into this candidate (identical content). */
    val mergedSources: List<String> = emptyList(),
    /** Relaxed-match hit surfaced only because strict matching found nothing — UI badges it. */
    val uncertain: Boolean = false,
) {
    var parsed: LyricsDocument? = null
}

/** Identity of a track for lyrics lookup; exact ids beat fuzzy matching every time. */
data class LyricsQuery(
    val trackId: String,
    val title: String,
    val artist: String,
    val album: String? = null,
    val durationMs: Long? = null,
    val isrc: String? = null,
    /** Internal plumbing: the resolver's second-chance pass relaxes provider-side
     *  matching (title-only hits, artist gate off). Strict queries never set this. */
    val relaxed: Boolean = false,
)

/**
 * Minimum HTTP a lyrics provider needs; both clients bind this to their existing client.
 * Contract: `null` means the resource is absent (404/empty); real failures (network, 5xx)
 * throw, so callers can tell "no lyrics exist" apart from "could not check".
 */
fun interface LyricsHttpTransport {
    suspend fun get(url: String, headers: Map<String, String>): String?
}
suspend fun LyricsHttpTransport.get(url: String): String? = get(url, emptyMap())

interface LyricsProvider {
    val id: String
    val label: String
    /** Best match for automatic fetch; null when the provider has nothing usable. */
    suspend fun fetch(query: LyricsQuery, http: LyricsHttpTransport): LyricsCandidate?
    /** All matches for the manual source picker; default reuses [fetch]. */
    suspend fun search(query: LyricsQuery, http: LyricsHttpTransport): List<LyricsCandidate> =
        listOfNotNull(fetch(query, http))

    val supportedSyncKinds: Set<LyricsSyncKind> get() = setOf(LyricsSyncKind.LINE, LyricsSyncKind.PLAIN)
    /** When true, AUTO resolution prefers other usable providers on equal sync precision (used while testing new sources). */
    val preferOtherOnTie: Boolean get() = false
}

/** Persistence boundary: Android Room today, Compose Desktop JSON/file store via the same contract. */
interface LyricsStore {
    suspend fun stored(trackId: String): StoredLyrics?
    suspend fun put(trackId: String, entry: StoredLyrics)
    suspend fun setOffset(trackId: String, offsetMs: Long)
    suspend fun setChoice(trackId: String, entry: StoredLyrics)
}

/**
 * Outcome of an automatic lookup, split for the UI: "nothing exists" (all reachable providers
 * answered empty) is not "could not check" (at least one provider errored — retriable).
 */
sealed interface LyricsResolution {
    /** A usable document was found (and persisted by the resolver). */
    data class Found(val document: LyricsDocument) : LyricsResolution
    /** Every reachable provider answered and none had usable lyrics for this track. */
    data object Absent : LyricsResolution
    /** No usable lyrics AND at least one provider failed — a retry may still find them. */
    data class Unavailable(val detail: String? = null) : LyricsResolution
}

/** Full lyrics-pane lifecycle for UI state machines: idle → loading → one terminal state. */
sealed interface LyricsState {
    data object Idle : LyricsState
    data object Loading : LyricsState
    data class Ready(val document: LyricsDocument) : LyricsState
    data object Absent : LyricsState
    /** Providers could not be checked — show "try again", not "no lyrics". */
    data class Unavailable(val detail: String? = null) : LyricsState
}

/** What a client stores per track: the raw payload plus the user's selection and offset. */
data class StoredLyrics(
    val providerId: String,
    val sourceRef: String? = null,
    val rawFormat: String,
    val rawPayload: String,
    val offsetMs: Long = 0,
    val fetchedAtMs: Long = 0,
    /** True when the user picked this source manually — never auto-replaced by a better provider. */
    val userPicked: Boolean = false,
    /** Duration of the recording the provider's timing targets, when the provider reports one.
     *  Persisted so a speed-up/slow-down rescale survives offline reloads — the raw payload
     *  itself carries no recording length. */
    val providerDurationMs: Long? = null,
)

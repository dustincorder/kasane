package cord.kasane.music.diagnostics

/**
 * Non-fatal playback error reporting: the user hits "Can't play this song", the app keeps
 * running, and without this nothing anywhere records why. Two channels, both consent-gated
 * by the call site:
 *
 * 1. `DiagLog` — lands in the rotating local log when the diagnostics opt-in is on (and on
 *    stderr always, like every other log line). The message is redacted before writing:
 *    stream URLs carry signed parameters, resolver errors can echo them.
 * 2. [sink] — a platform-wired uploader (Sentry/GlitchTip on desktop). Null means local
 *    logging only. The sink receives only structured, already-safe fields — never the raw
 *    error text, which may embed signed URLs; the redacted message goes as the event body.
 *
 * The track id is a YouTube video id — public content metadata, not personal data — and is
 * included as a structured tag so the owner can name the exact broken track in a report.
 */
object PlaybackErrorReporter {

    enum class Stage(val key: String) {
        /** Stream resolution failed — InnerTube/verified/offline chain produced nothing playable. */
        RESOLVE("resolve"),
        /** The engine rejected or dropped the stream after a successful resolve. */
        STREAM("stream"),
        /** Decoder-level failure inside the engine. */
        DECODE("decode"),
        /** YouTube cut the guest stream after its first part. */
        CUT_OFF("cut_off"),
    }

    @Volatile
    var sink: ((PlaybackError) -> Unit)? = null

    data class PlaybackError(
        val stage: Stage,
        val trackId: String,
        /** Redacted, secret-free error text — safe to persist and upload. */
        val message: String,
        val timestampMs: Long = System.currentTimeMillis(),
    )

    fun report(stage: Stage, trackId: String, rawMessage: String) {
        val error = PlaybackError(stage, trackId, Redactor.redact(rawMessage).take(500))
        DiagLog.w("PlaybackError", "stage=${stage.key} track=$trackId: ${error.message}")
        runCatching { sink?.invoke(error) }
    }
}

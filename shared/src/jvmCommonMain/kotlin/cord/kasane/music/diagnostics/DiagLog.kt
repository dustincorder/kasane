package cord.kasane.music.diagnostics

/** Severity for a diagnostics log line. */
enum class DiagLevel { DEBUG, INFO, WARN, ERROR }

/** A log line consumer — platform decides where lines land (file sink, stderr, Logcat). */
interface DiagSink {
    fun log(level: DiagLevel, tag: String, message: String, throwable: Throwable?)
}

object StdErrSink : DiagSink {
    override fun log(level: DiagLevel, tag: String, message: String, throwable: Throwable?) {
        System.err.println(DiagLog.formatLine(level, tag, message))
        throwable?.printStackTrace()
    }
}

/**
 * Process-wide diagnostics logger. Library code calls `DiagLog.d/i/w/e`; platforms attach
 * sinks (`RotatingFileLogSink` under the diagnostics opt-in, `StdErrSink` always).
 * Never log secrets, listening history (track names/ids, queue), account content or device
 * ids — messages pass [Redactor] once before any sink sees them.
 */
object DiagLog {
    @Volatile var minLevel: DiagLevel = DiagLevel.INFO
    private val sinks = java.util.concurrent.CopyOnWriteArrayList<DiagSink>()

    fun install(sink: DiagSink) {
        if (sinks.none { it === sink }) sinks += sink
    }

    fun uninstall(sink: DiagSink) {
        sinks -= sink
    }

    fun uninstallAll() {
        sinks.clear()
    }

    fun log(level: DiagLevel, tag: String, message: String, throwable: Throwable? = null) {
        if (level < minLevel) return
        // Single scrub point: no sink ever sees a message with a token, cookie, path or id in it.
        val clean = Redactor.redact(message)
        for (sink in sinks) runCatching { sink.log(level, tag, clean, throwable) }
    }

    fun d(tag: String, msg: String) = log(DiagLevel.DEBUG, tag, msg)
    fun i(tag: String, msg: String) = log(DiagLevel.INFO, tag, msg)
    fun w(tag: String, msg: String, tr: Throwable? = null) = log(DiagLevel.WARN, tag, msg, tr)
    fun e(tag: String, msg: String, tr: Throwable? = null) = log(DiagLevel.ERROR, tag, msg, tr)

    /** `2026-11-25T12:00:00.123Z WARN  tag — message` */
    internal fun formatLine(level: DiagLevel, tag: String, message: String): String {
        val t = java.time.Instant.ofEpochMilli(System.currentTimeMillis()).toString()
        return "$t ${level.name.padEnd(5)} $tag — $message"
    }
}

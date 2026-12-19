package cord.kasane.music.diagnostics

import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

/**
 * Sentry ingestion DSN: `https://<publicKey>@<host>/<projectId>`. Parsed from a build-config
 * property — never hardcoded; an absent/empty property leaves the uploader disabled.
 */
data class SentryDsn(val publicKey: String, val host: String, val projectId: String,
    /** Production DSNs are https-only; tests point the client at plain-http mock servers. */
    internal val scheme: String = "https") {
    val envelopeUrl: String get() = "$scheme://$host/api/$projectId/envelope/"

    companion object {
        fun parse(dsn: String): SentryDsn? {
            val m = Regex("""^https://([0-9a-f]+)@([\w.-]+)/(\d+)$""").matchEntire(dsn.trim())
                ?: return null
            return SentryDsn(m.groupValues[1], m.groupValues[2], m.groupValues[3])
        }
    }
}

/**
 * Minimal hand-rolled Sentry envelope uploader on the shared OkHttp stack.
 *
 * Why not the official SDK: `io.sentry:sentry` pulls ~1.5 MB of JVM-only machinery
 * (its own transport, integrations, breadcrumbs) while we need exactly one envelope POST,
 * and the shared module already owns OkHttp. The envelope format is Sentry's stable public
 * ingestion API — one JSON header line, one item-header line, one event payload.
 */
class SentryClient(private val http: OkHttpClient, private val dsn: SentryDsn) {

    /** Returns true when the crash was accepted (HTTP 2xx). Never throws. */
    fun send(crash: CrashRecord): Boolean = runCatching {
        val eventId = java.util.UUID.randomUUID().toString().replace("-", "")
        val header = """{"event_id":"$eventId","dsn":"${dsn.envelopeUrl}",""" +
            """"sdk":{"name":"kasane.diagnostics","version":"${crash.app.version}"}}"""
        val event = eventJson(eventId, crash)
        val itemHeader = """{"type":"event","length":${event.toByteArray(Charsets.UTF_8).size}}"""
        val body = "$header\n$itemHeader\n$event".toRequestBody("application/x-sentry-envelope".toMediaType())
        val req = Request.Builder().url(dsn.envelopeUrl).post(body)
            .header("X-Sentry-Auth",
                "Sentry sentry_version=7, sentry_key=${dsn.publicKey}, sentry_client=kasane/${crash.app.version}")
            .build()
        http.newCall(req).execute().use { it.isSuccessful }
    }.getOrDefault(false)

    /**
     * Non-fatal error event — playback failures and friends. No stacktrace (there usually
     * is none worth grouping by); grouping happens on type+stage tags and the message.
     * Everything in [tags] and [message] must already be secret-free — the caller passes
     * structured fields and redacted text, this method changes nothing.
     */
    fun sendError(type: String, message: String, tags: Map<String, String>, app: DiagnosticsInfo): Boolean = runCatching {
        val eventId = java.util.UUID.randomUUID().toString().replace("-", "")
        val header = """{"event_id":"$eventId","dsn":"${dsn.envelopeUrl}",""" +
            """"sdk":{"name":"kasane.diagnostics","version":"${app.version}"}}"""
        val tagsJson = (tags + mapOf("channel" to app.channel, "platform" to app.platform))
            .entries.joinToString(",") { (k, v) -> "${jsonStr(k)}:${jsonStr(v)}" }
        val event = """{"event_id":"$eventId","timestamp":"${java.time.Instant.ofEpochMilli(System.currentTimeMillis())}",""" +
            """"platform":"java","level":"error","release":"${app.appName}@${app.version}",""" +
            """"tags":{$tagsJson},""" +
            """"contexts":{"os":{"name":${jsonStr(app.osName)},"version":${jsonStr(app.osVersion)}},""" +
            """"app":{"app_name":${jsonStr(app.appName)},"app_version":${jsonStr(app.version)}}},""" +
            """"exception":{"values":[{"type":${jsonStr(type)},"value":${jsonStr(message)}}]}}"""
        val itemHeader = """{"type":"event","length":${event.toByteArray(Charsets.UTF_8).size}}"""
        val body = "$header\n$itemHeader\n$event".toRequestBody("application/x-sentry-envelope".toMediaType())
        val req = Request.Builder().url(dsn.envelopeUrl).post(body)
            .header("X-Sentry-Auth",
                "Sentry sentry_version=7, sentry_key=${dsn.publicKey}, sentry_client=kasane/${app.version}")
            .build()
        http.newCall(req).execute().use { it.isSuccessful }
    }.getOrDefault(false)

    /**
     * Uploads a redacted diagnostic log tail as an info-level Sentry/GlitchTip event.
     * Defense-in-depth: always redacts and bounds [logs] to 48 KB before sending.
     */
    fun sendLogs(logs: String, app: DiagnosticsInfo, note: String? = null): Boolean = runCatching {
        val redacted = Redactor.redact(logs)
        val rawBytes = redacted.toByteArray(Charsets.UTF_8)
        val maxBytes = 48 * 1024
        val truncated = rawBytes.size > maxBytes
        val tail = if (!truncated) {
            redacted
        } else {
            var start = rawBytes.size - maxBytes
            while (start < rawBytes.size && (rawBytes[start].toInt() and 0xC0) == 0x80) start++
            String(rawBytes, start, rawBytes.size - start, Charsets.UTF_8)
        }
        val tailBytes = tail.toByteArray(Charsets.UTF_8).size
        val eventId = java.util.UUID.randomUUID().toString().replace("-", "")
        val header = """{"event_id":"$eventId","dsn":"${dsn.envelopeUrl}",""" +
            """"sdk":{"name":"kasane.diagnostics","version":"${app.version}"}}"""
        val summary = buildString {
            append("Kasane diagnostic log report (${app.channel}/${app.platform})")
            note?.takeIf { it.isNotBlank() }?.let { append(": ").append(Redactor.redact(it)) }
        }
        val event = """{"event_id":"$eventId","timestamp":"${java.time.Instant.ofEpochMilli(System.currentTimeMillis())}",""" +
            """"platform":"java","level":"info","release":"${app.appName}@${app.version}",""" +
            """"message":${jsonStr(summary)},""" +
            """"tags":{"channel":${jsonStr(app.channel)},"platform":${jsonStr(app.platform)},"kind":"diagnostic_log"},""" +
            """"contexts":{"os":{"name":${jsonStr(app.osName)},"version":${jsonStr(app.osVersion)}},""" +
            """"app":{"app_name":${jsonStr(app.appName)},"app_version":${jsonStr(app.version)}}},""" +
            """"extra":{"log_tail":${jsonStr(tail)},"truncated":$truncated,"bytes":$tailBytes}}"""
        val itemHeader = """{"type":"event","length":${event.toByteArray(Charsets.UTF_8).size}}"""
        val body = "$header\n$itemHeader\n$event".toRequestBody("application/x-sentry-envelope".toMediaType())
        val req = Request.Builder().url(dsn.envelopeUrl).post(body)
            .header("X-Sentry-Auth",
                "Sentry sentry_version=7, sentry_key=${dsn.publicKey}, sentry_client=kasane/${app.version}")
            .build()
        http.newCall(req).execute().use { it.isSuccessful }
    }.getOrDefault(false)

    private fun eventJson(eventId: String, crash: CrashRecord): String {
        val frames = parseFrames(crash.stacktrace)
        val framesJson = frames.joinToString(",") { f ->
            """{"function":${jsonStr(f.function)},"module":${jsonStr(f.module)},"filename":${jsonStr(f.filename)},"lineno":${f.lineno},"in_app":true}"""
        }
        return """{"event_id":"$eventId","timestamp":"${java.time.Instant.ofEpochMilli(crash.timestampMs)}",""" +
            """"platform":"java","level":"fatal","release":"${crash.app.appName}@${crash.app.version}",""" +
            """"tags":{"channel":${jsonStr(crash.app.channel)},"platform":${jsonStr(crash.app.platform)},"thread":${jsonStr(crash.threadName)}},""" +
            """"contexts":{"os":{"name":${jsonStr(crash.app.osName)},"version":${jsonStr(crash.app.osVersion)}},""" +
            """"app":{"app_name":${jsonStr(crash.app.appName)},"app_version":${jsonStr(crash.app.version)}}},""" +
            """"exception":{"values":[{"type":${jsonStr(crash.exceptionClass)},"value":${jsonStr(crash.message ?: "")},""" +
            """"stacktrace":{"frames":[$framesJson]}}]}}"""
    }

    private data class Frame(val module: String, val function: String, val filename: String, val lineno: Int)

    /** `at pkg.Class.method(File.java:123)` lines → Sentry frames (oldest first). */
    private fun parseFrames(stacktrace: String): List<Frame> {
        val re = Regex("""^\s*at ([\w.$]+)\.([\w$<>]+)\(([\w.$]+):(\d+)\)\s*$""")
        return stacktrace.lineSequence()
            .mapNotNull { re.matchEntire(it)?.let { m ->
                Frame(m.groupValues[1], m.groupValues[2], m.groupValues[3], m.groupValues[4].toInt())
            } }
            .toList().reversed()
    }

    private fun jsonStr(s: String): String = buildString(s.length + 2) {
        append('"')
        for (c in s) when (c) {
            '"' -> append("\\\""); '\\' -> append("\\\\")
            '\n' -> append("\\n"); '\r' -> append("\\r"); '\t' -> append("\\t")
            else -> if (c < ' ') append("\\u%04x".format(c.code)) else append(c)
        }
        append('"')
    }
}

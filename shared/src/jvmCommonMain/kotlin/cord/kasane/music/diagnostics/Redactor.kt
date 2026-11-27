package cord.kasane.music.diagnostics

/**
 * Scrubs secrets and identifying paths out of any text that may leave the machine —
 * log lines, crash stacktraces, exported settings. Applied to every bundle entry.
 * Patterns: credentials in `key=value`/`"key":"v"`/header form, bearer tokens, cookies,
 * Sentry DSNs, signed-stream parameters, e-mail addresses, user home paths.
 */
object Redactor {

    private val secretKeys = listOf(
        "sapisid", "sapisidhash", "apisid", "hsid", "ssid", "sid", "secure-3psid", "secure-1psid",
        "access_token", "refresh_token", "id_token", "auth_token", "visitor_data", "visitordata",
        "po_token", "potoken", "pot", "sig", "signature", "ip", "cookie", "set-cookie",
        "authorization", "x-goog-authuser", "api_key", "apikey", "secret", "password", "token",
        // Listening history and device identity must never persist in a diagnostic file —
        // these scrub the `key=value`/`"k":"v"` forms; free-text titles are the call site's duty.
        "videoid", "trackid", "deviceid", "device_id", "peerid", "peer_id", "playlistid",
        "channelid", "queue",
    )

    private val keyAlternation = secretKeys.joinToString("|") { Regex.escape(it) }

    // `name=value` / `name: value` — query strings, headers, serialized config.
    private val kvPattern = Regex(
        """(?i)\b($keyAlternation)(\s*[=:]\s*|"?\s*[:=]\s*"?)([^\s"',;}{]{4,})"""
    )

    // JSON `"name":"value"` — captured above too, kept separate to preserve the quotes cleanly.
    private val jsonKvPattern = Regex(
        """(?i)("(?:$keyAlternation)"\s*:\s*")([^"]{4,})(")"""
    )

    private val bearerPattern = Regex("""(?i)\b(bearer\s+)[A-Za-z0-9._~+/=-]{8,}""")
    private val sapisidHashPattern = Regex("""(?i)\b(sapisidhash\s+)\S+""")
    private val cookieHeaderPattern = Regex("""(?i)\b((?:cookie|set-cookie)\s*[:=]\s*)[^\n]{4,}""")
    private val dsnPattern = Regex("""(https?://)[0-9a-f]{16,}(@)""")
    private val emailPattern = Regex("""\b[\w.+-]+@[\w-]+\.[\w.]+\b""")
    private val homeUnixPattern = Regex("""/home/[^/\s:]+""")
    private val homeMacPattern = Regex("""/Users/[^/\s:]+""")
    private val homeWinPattern = Regex("""(?i)[A-Z]:\\Users\\[^\\\s:]+""")

    fun redact(text: String): String {
        var out = text
        // Value-shaped secrets first: `Authorization: Bearer <tok>` must lose the token
        // before the kv pass consumes "Bearer" as the header's value.
        out = bearerPattern.replace(out) { it.groupValues[1] + "<redacted>" }
        out = sapisidHashPattern.replace(out) { it.groupValues[1] + "<redacted>" }
        out = cookieHeaderPattern.replace(out) { it.groupValues[1] + "<redacted>" }
        out = jsonKvPattern.replace(out) { it.groupValues[1] + "<redacted>" + it.groupValues[3] }
        out = kvPattern.replace(out) { it.groupValues[1] + it.groupValues[2] + "<redacted>" }
        out = dsnPattern.replace(out) { it.groupValues[1] + "<key>" + it.groupValues[2] }
        out = emailPattern.replace(out, "<email>")
        out = homeUnixPattern.replace(out, "~")
        out = homeMacPattern.replace(out, "~")
        out = homeWinPattern.replace(out, "~")
        return out
    }
}

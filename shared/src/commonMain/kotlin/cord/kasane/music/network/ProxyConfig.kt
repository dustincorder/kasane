package cord.kasane.music.network

import kotlinx.serialization.Serializable

@Serializable
enum class ProxyMode(val key: String) {
    DIRECT("direct"),
    HTTP("http"),
    SOCKS5("socks5"),
    SING_BOX("singbox");

    companion object {
        fun fromKey(key: String?): ProxyMode = entries.firstOrNull { it.key == key } ?: DIRECT
    }
}

@Serializable
enum class ProxyScope(val key: String) {
    /** Route all external Kasane requests (catalog, artwork, streams, updates, scrobbling) via proxy. */
    ALL("all"),
    /** Route YouTube / Google media domains via proxy; keep lyrics, MusicBrainz and GitHub direct. */
    YOUTUBE_ONLY("youtube_only"),
    /** Route InnerTube API & pages via proxy, while keeping googlevideo.com audio streams direct. */
    API_ONLY("api_only");

    companion object {
        fun fromKey(key: String?): ProxyScope = entries.firstOrNull { it.key == key } ?: ALL
    }
}

/**
 * Per-app proxy configuration (HTTP or SOCKS5). Localhost, link-local, `.local`, and private LAN
 * addresses are always bypassed so Kasane Connect and the desktop local stream proxy never break.
 */
@Serializable
data class ProxyConfig(
    val mode: ProxyMode = ProxyMode.DIRECT,
    val host: String = "",
    val port: Int = 10808,
    val username: String = "",
    val password: String = "",
    val scope: ProxyScope = ProxyScope.ALL,
    val bypassHosts: String = "",
    val singBoxProfile: String = "",
    val singBoxLocalPort: Int = 20808,
    val singBoxCustomBinary: String = "",
) {
    val isActive: Boolean
        get() = when (mode) {
            ProxyMode.DIRECT -> false
            ProxyMode.HTTP, ProxyMode.SOCKS5 -> host.trim().isNotEmpty() && port in 1..65535
            ProxyMode.SING_BOX -> singBoxProfile.trim().isNotEmpty() && singBoxLocalPort in 1024..65535
        }

    fun sanitized(): ProxyConfig = copy(
        host = host.trim(),
        port = if (port in 1..65535) port else 10808,
        username = username.trim(),
        bypassHosts = bypassHosts.trim(),
        singBoxProfile = singBoxProfile.trim(),
        singBoxLocalPort = if (singBoxLocalPort in 1024..65535) singBoxLocalPort else 20808,
        singBoxCustomBinary = singBoxCustomBinary.trim(),
    )

    fun shouldProxyHost(rawHost: String?): Boolean {
        val h = rawHost?.trim()?.lowercase()?.trimEnd('.') ?: return false
        if (h.isEmpty() || isAlwaysBypassedHost(h)) return false
        if (matchesBypassRules(h, bypassHosts)) return false
        return when (scope) {
            ProxyScope.ALL -> true
            ProxyScope.YOUTUBE_ONLY -> YOUTUBE_DOMAINS.any { matchesDomain(h, it) }
            ProxyScope.API_ONLY -> !matchesDomain(h, "googlevideo.com")
        }
    }

    companion object {
        val XRAY_LOCAL = ProxyConfig(mode = ProxyMode.SOCKS5, host = "127.0.0.1", port = 10808)
        val MIHOMO_LOCAL = ProxyConfig(mode = ProxyMode.HTTP, host = "127.0.0.1", port = 7890)
        val SINGBOX_LOCAL = ProxyConfig(mode = ProxyMode.SOCKS5, host = "127.0.0.1", port = 2080)
        val QWDTT_LOCAL = ProxyConfig(mode = ProxyMode.SOCKS5, host = "127.0.0.1", port = 1080)

        private val YOUTUBE_DOMAINS = listOf(
            "youtube.com",
            "youtu.be",
            "googlevideo.com",
            "ytimg.com",
            "ggpht.com",
            "googleapis.com",
        )

        /** Parses `http://[user:pass@]host:port` or `socks5://[user:pass@]host:port`. */
        fun parseProxyUri(
            raw: String,
            scope: ProxyScope = ProxyScope.ALL,
            bypassHosts: String = "",
        ): ProxyConfig? {
            val trimmed = raw.trim()
            if (trimmed.isEmpty()) return null
            val schemeIdx = trimmed.indexOf("://")
            val scheme = if (schemeIdx > 0) trimmed.substring(0, schemeIdx).lowercase() else "socks5"
            val mode = when (scheme) {
                "http", "https" -> ProxyMode.HTTP
                "socks5", "socks5h", "socks" -> ProxyMode.SOCKS5
                else -> return null
            }
            var authority = if (schemeIdx > 0) trimmed.substring(schemeIdx + 3) else trimmed
            val slashIdx = authority.indexOf('/')
            if (slashIdx >= 0) authority = authority.substring(0, slashIdx)
            val atIdx = authority.lastIndexOf('@')
            var user = ""
            var pass = ""
            val hostPort = if (atIdx >= 0) {
                val creds = authority.substring(0, atIdx)
                val colon = creds.indexOf(':')
                if (colon >= 0) {
                    user = creds.substring(0, colon)
                    pass = creds.substring(colon + 1)
                } else {
                    user = creds
                }
                authority.substring(atIdx + 1)
            } else authority

            val (host, port) = if (hostPort.startsWith("[")) {
                val close = hostPort.indexOf(']')
                if (close < 0) return null
                val h = hostPort.substring(1, close).trim()
                val rest = hostPort.substring(close + 1)
                val p = if (rest.startsWith(":")) rest.drop(1).toIntOrNull() else null
                h to (p ?: defaultPort(mode))
            } else {
                val colon = hostPort.lastIndexOf(':')
                if (colon > 0) {
                    val p = hostPort.substring(colon + 1).toIntOrNull() ?: return null
                    hostPort.substring(0, colon).trim() to p
                } else {
                    hostPort.trim() to defaultPort(mode)
                }
            }
            if (host.isEmpty() || port !in 1..65535) return null
            return ProxyConfig(
                mode = mode,
                host = host,
                port = port,
                username = user,
                password = pass,
                scope = scope,
                bypassHosts = bypassHosts.trim(),
            )
        }

        private fun defaultPort(mode: ProxyMode): Int = when (mode) {
            ProxyMode.HTTP -> 7890
            ProxyMode.SOCKS5, ProxyMode.DIRECT -> 10808
            ProxyMode.SING_BOX -> 20808
        }

        private fun matchesDomain(host: String, domain: String): Boolean =
            host == domain || host.endsWith(".$domain")

        private fun matchesBypassRules(host: String, rules: String): Boolean {
            if (rules.isBlank()) return false
            for (token in rules.split(',', ';', '\n', ' ')) {
                val rule = token.trim().lowercase().removePrefix("*.").removePrefix(".").trimEnd('.')
                if (rule.isNotEmpty() && matchesDomain(host, rule)) return true
            }
            return false
        }

        private fun isAlwaysBypassedHost(host: String): Boolean {
            if (host == "localhost" || host == "::1" || host == "[::1]" || host == "0.0.0.0" || host.endsWith(".local")) {
                return true
            }
            val octets = host.split('.')
            if (octets.size == 4) {
                val a = octets[0].toIntOrNull() ?: return false
                val b = octets[1].toIntOrNull() ?: return false
                val c = octets[2].toIntOrNull() ?: return false
                val d = octets[3].toIntOrNull() ?: return false
                if (a !in 0..255 || b !in 0..255 || c !in 0..255 || d !in 0..255) return false
                if (a == 127 || a == 10) return true
                if (a == 192 && b == 168) return true
                if (a == 172 && b in 16..31) return true
                if (a == 169 && b == 254) return true
            }
            return false
        }
    }
}

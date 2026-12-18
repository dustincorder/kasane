package cord.kasane.music.network

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

sealed class SingBoxBuildResult {
    data class Success(
        val configJson: String,
        val outboundSummary: String,
        val localPort: Int,
    ) : SingBoxBuildResult()

    data class Error(val message: String) : SingBoxBuildResult()
}

/**
 * Parses share links (`vless://`, `hysteria2://`, `hy2://`, `tuic://`, `trojan://`, `ss://`,
 * `vmess://`, `anytls://`) or raw sing-box JSON (full config or single outbound) into a modern
 * sing-box 1.12–1.14 configuration with a loopback `mixed` inbound and Kasane's routing rules.
 */
object SingBoxConfigBuilder {
    private val jsonPretty = Json {
        prettyPrint = true
        ignoreUnknownKeys = true
    }

    private val YOUTUBE_DOMAINS = listOf(
        "youtube.com",
        "youtu.be",
        "googlevideo.com",
        "ytimg.com",
        "ggpht.com",
        "googleapis.com",
    )

    private val URI_SECRET_REGEX = Regex(
        """(?i)(vless|hy2|hysteria2|tuic|trojan|ss|vmess|anytls)://[^\s"']+"""
    )
    private val UUID_REGEX = Regex(
        """(?i)\b[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}\b"""
    )
    private val JSON_SECRET_REGEX = Regex(
        """(?i)("(?:password|uuid|public_key|short_id|private_key|pre_shared_key|token|auth_str|obfs-password)"\s*:\s*")[^"]*(")"""
    )

    fun redactSingBoxOutput(raw: String): String {
        var text = raw.replace(URI_SECRET_REGEX) { "${it.groupValues[1].lowercase()}://<redacted>" }
        text = text.replace(UUID_REGEX, "<uuid>")
        text = text.replace(JSON_SECRET_REGEX, "$1<redacted>$2")
        return text
    }

    fun buildConfig(
        profile: String,
        localPort: Int = 20808,
        scope: ProxyScope = ProxyScope.ALL,
        bypassHosts: String = "",
    ): SingBoxBuildResult {
        val trimmed = profile.trim()
        if (trimmed.isEmpty()) {
            return SingBoxBuildResult.Error("Paste a sing-box share URI or JSON config.")
        }
        val safePort = if (localPort in 1024..65535) localPort else 20808

        if (trimmed.startsWith("{")) {
            return buildFromRawJson(trimmed, safePort, scope, bypassHosts)
        }

        val schemeIdx = trimmed.indexOf("://")
        if (schemeIdx <= 0) {
            return SingBoxBuildResult.Error(
                "Unsupported format. Paste a vless://, hy2://, tuic://, trojan://, ss://, vmess://, anytls:// link or JSON."
            )
        }
        val scheme = trimmed.substring(0, schemeIdx).lowercase()
        val parsed = when (scheme) {
            "vless" -> parseVless(trimmed)
            "hysteria2", "hy2" -> parseHysteria2(trimmed)
            "tuic" -> parseTuic(trimmed)
            "trojan" -> parseTrojan(trimmed)
            "ss" -> parseShadowsocks(trimmed)
            "vmess" -> parseVmess(trimmed)
            "anytls" -> parseAnyTls(trimmed)
            else -> return SingBoxBuildResult.Error("Unsupported protocol: $scheme://")
        }

        return parsed.fold(
            onSuccess = { (outbound, summary) ->
                val fullConfig = wrapOutbound(outbound, safePort, scope, bypassHosts)
                SingBoxBuildResult.Success(
                    configJson = jsonPretty.encodeToString(JsonObject.serializer(), fullConfig),
                    outboundSummary = summary,
                    localPort = safePort,
                )
            },
            onFailure = { err ->
                SingBoxBuildResult.Error(err.message ?: "Invalid $scheme:// link.")
            },
        )
    }

    private fun buildFromRawJson(
        raw: String,
        localPort: Int,
        scope: ProxyScope,
        bypassHosts: String,
    ): SingBoxBuildResult {
        val root = runCatching { Json.parseToJsonElement(raw).jsonObject }.getOrElse {
            return SingBoxBuildResult.Error("Invalid JSON: ${it.message ?: "syntax error"}")
        }

        val outbounds = root["outbounds"] as? JsonArray
        if (outbounds != null) {
            if (outbounds.isEmpty()) {
                return SingBoxBuildResult.Error("JSON config has an empty 'outbounds' array.")
            }
            val existingInbounds = (root["inbounds"] as? JsonArray)?.toList().orEmpty()
            var effectivePort: Int? = null
            for (elem in existingInbounds) {
                val obj = elem as? JsonObject ?: continue
                val type = obj["type"]?.jsonPrimitive?.content?.lowercase() ?: continue
                if (type in setOf("mixed", "socks", "http")) {
                    val listen = obj["listen"]?.jsonPrimitive?.content
                    val port = obj["listen_port"]?.jsonPrimitive?.intOrNull
                    if ((listen == null || listen == "127.0.0.1" || listen == "::1") && port != null && port in 1024..65535) {
                        effectivePort = port
                        break
                    }
                }
            }
            val finalPort = effectivePort ?: localPort
            val finalInbounds = if (effectivePort != null) {
                JsonArray(existingInbounds)
            } else {
                JsonArray(listOf(mixedInbound(finalPort)) + existingInbounds)
            }
            val merged = buildJsonObject {
                if ("log" !in root) {
                    put("log", defaultLog())
                }
                for ((k, v) in root) {
                    if (k != "inbounds") put(k, v)
                }
                put("inbounds", finalInbounds)
            }
            return SingBoxBuildResult.Success(
                configJson = jsonPretty.encodeToString(JsonObject.serializer(), merged),
                outboundSummary = "Custom JSON config (${outbounds.size} outbound(s))",
                localPort = finalPort,
            )
        }

        val outboundType = root["type"]?.jsonPrimitive?.content?.trim().orEmpty()
        if (outboundType.isNotEmpty()) {
            val tagged = buildJsonObject {
                for ((k, v) in root) {
                    if (k != "tag") put(k, v)
                }
                put("tag", "proxy")
            }
            val wrapped = wrapOutbound(tagged, localPort, scope, bypassHosts)
            return SingBoxBuildResult.Success(
                configJson = jsonPretty.encodeToString(JsonObject.serializer(), wrapped),
                outboundSummary = "Custom JSON outbound ($outboundType)",
                localPort = localPort,
            )
        }

        return SingBoxBuildResult.Error("JSON must be a sing-box config ('outbounds') or a single outbound ('type').")
    }

    private fun defaultLog(): JsonObject = buildJsonObject {
        put("level", "warn")
        put("timestamp", false)
    }

    private fun mixedInbound(port: Int): JsonObject = buildJsonObject {
        put("type", "mixed")
        put("tag", "kasane-in")
        put("listen", "127.0.0.1")
        put("listen_port", port)
    }

    private fun wrapOutbound(
        proxyOutbound: JsonObject,
        localPort: Int,
        scope: ProxyScope,
        bypassHosts: String,
    ): JsonObject {
        val bypassList = bypassHosts.split(',', ';', '\n', ' ')
            .map { it.trim().lowercase().removePrefix("*.").removePrefix(".").trimEnd('.') }
            .filter { it.isNotEmpty() }
            .distinct()

        val rules = buildJsonArray {
            add(buildJsonObject { put("action", "sniff") })
            add(buildJsonObject {
                put("ip_is_private", true)
                put("outbound", "direct")
            })
            if (bypassList.isNotEmpty()) {
                add(buildJsonObject {
                    put("domain_suffix", JsonArray(bypassList.map(::JsonPrimitive)))
                    put("outbound", "direct")
                })
            }
            when (scope) {
                ProxyScope.ALL -> Unit
                ProxyScope.YOUTUBE_ONLY -> add(buildJsonObject {
                    put("domain_suffix", JsonArray(YOUTUBE_DOMAINS.map(::JsonPrimitive)))
                    put("outbound", "proxy")
                })
                ProxyScope.API_ONLY -> add(buildJsonObject {
                    put("domain_suffix", JsonArray(listOf(JsonPrimitive("googlevideo.com"))))
                    put("outbound", "direct")
                })
            }
        }

        val finalOutbound = if (scope == ProxyScope.YOUTUBE_ONLY) "direct" else "proxy"

        return buildJsonObject {
            put("log", defaultLog())
            put("inbounds", buildJsonArray { add(mixedInbound(localPort)) })
            put("outbounds", buildJsonArray {
                add(proxyOutbound)
                add(buildJsonObject {
                    put("type", "direct")
                    put("tag", "direct")
                })
            })
            put("route", buildJsonObject {
                put("auto_detect_interface", true)
                put("final", finalOutbound)
                put("rules", rules)
            })
        }
    }

    private data class ParsedUri(
        val userInfo: String,
        val host: String,
        val port: Int,
        val query: Map<String, String>,
        val fragment: String,
    )

    private fun parseStandardUri(raw: String, defaultPort: Int): Result<ParsedUri> {
        val schemeIdx = raw.indexOf("://")
        if (schemeIdx <= 0) return Result.failure(IllegalArgumentException("Missing URI scheme."))
        var rest = raw.substring(schemeIdx + 3)
        val hashIdx = rest.indexOf('#')
        val fragment = if (hashIdx >= 0) {
            val f = percentDecode(rest.substring(hashIdx + 1))
            rest = rest.substring(0, hashIdx)
            f
        } else ""

        val qIdx = rest.indexOf('?')
        val queryStr = if (qIdx >= 0) {
            val q = rest.substring(qIdx + 1)
            rest = rest.substring(0, qIdx)
            q
        } else ""

        val slashIdx = rest.indexOf('/')
        if (slashIdx >= 0) rest = rest.substring(0, slashIdx)

        val atIdx = rest.lastIndexOf('@')
        if (atIdx <= 0) return Result.failure(IllegalArgumentException("Missing credentials or user ID before '@'."))
        val userInfo = percentDecode(rest.substring(0, atIdx))
        val hostPort = rest.substring(atIdx + 1).trim()
        val (host, port) = parseHostPort(hostPort, defaultPort)
            ?: return Result.failure(IllegalArgumentException("Invalid server host or port."))

        val query = LinkedHashMap<String, String>()
        if (queryStr.isNotEmpty()) {
            for (pair in queryStr.split('&')) {
                if (pair.isEmpty()) continue
                val eq = pair.indexOf('=')
                if (eq > 0) {
                    val k = percentDecode(pair.substring(0, eq))
                    val v = percentDecode(pair.substring(eq + 1))
                    query[k] = v
                } else {
                    query[percentDecode(pair)] = ""
                }
            }
        }
        return Result.success(ParsedUri(userInfo, host, port, query, fragment))
    }

    private fun parseHostPort(raw: String, defaultPort: Int): Pair<String, Int>? {
        if (raw.isEmpty()) return null
        return if (raw.startsWith("[")) {
            val close = raw.indexOf(']')
            if (close <= 1) return null
            val host = raw.substring(1, close).trim()
            val tail = raw.substring(close + 1)
            val port = if (tail.startsWith(":")) tail.drop(1).toIntOrNull() else defaultPort
            if (host.isEmpty() || port == null || port !in 1..65535) null else host to port
        } else {
            val colon = raw.lastIndexOf(':')
            if (colon > 0) {
                val host = raw.substring(0, colon).trim()
                val port = raw.substring(colon + 1).toIntOrNull() ?: return null
                if (host.isEmpty() || port !in 1..65535) null else host to port
            } else {
                raw.trim() to defaultPort
            }
        }
    }

    private fun buildTlsObject(
        enabled: Boolean,
        sni: String?,
        fp: String?,
        alpn: String?,
        insecure: Boolean,
        realityPubKey: String? = null,
        realityShortId: String? = null,
        disableSni: Boolean = false,
    ): JsonObject? {
        if (!enabled) return null
        return buildJsonObject {
            put("enabled", true)
            if (disableSni) put("disable_sni", true)
            if (!sni.isNullOrBlank()) put("server_name", sni.trim())
            if (insecure) put("insecure", true)
            val alpnList = alpn?.split(',')?.map { it.trim() }?.filter { it.isNotEmpty() }.orEmpty()
            if (alpnList.isNotEmpty()) {
                put("alpn", JsonArray(alpnList.map(::JsonPrimitive)))
            }
            if (!fp.isNullOrBlank()) {
                put("utls", buildJsonObject {
                    put("enabled", true)
                    put("fingerprint", fp.trim())
                })
            }
            if (!realityPubKey.isNullOrBlank()) {
                put("reality", buildJsonObject {
                    put("enabled", true)
                    put("public_key", realityPubKey.trim())
                    if (!realityShortId.isNullOrBlank()) {
                        put("short_id", realityShortId.trim())
                    }
                })
            }
        }
    }

    private fun buildTransportObject(
        type: String,
        host: String?,
        path: String?,
        serviceName: String?,
    ): JsonObject? {
        return when (type.lowercase()) {
            "", "tcp", "raw" -> null
            "ws" -> buildJsonObject {
                put("type", "ws")
                if (!path.isNullOrBlank()) put("path", path)
                if (!host.isNullOrBlank()) {
                    put("headers", buildJsonObject { put("Host", host.trim()) })
                }
            }
            "grpc" -> buildJsonObject {
                put("type", "grpc")
                if (!serviceName.isNullOrBlank()) put("service_name", serviceName.trim())
            }
            "httpupgrade" -> buildJsonObject {
                put("type", "httpupgrade")
                if (!host.isNullOrBlank()) put("host", host.trim())
                if (!path.isNullOrBlank()) put("path", path)
            }
            "http", "h2" -> buildJsonObject {
                put("type", "http")
                if (!host.isNullOrBlank()) {
                    put("host", JsonArray(host.split(',').map { it.trim() }.filter { it.isNotEmpty() }.map(::JsonPrimitive)))
                }
                if (!path.isNullOrBlank()) put("path", path)
            }
            else -> null
        }
    }

    private fun parseVless(raw: String): Result<Pair<JsonObject, String>> {
        val u = parseStandardUri(raw, 443).getOrElse { return Result.failure(it) }
        if (u.userInfo.isBlank()) return Result.failure(IllegalArgumentException("VLESS link is missing UUID."))
        val security = (u.query["security"] ?: "none").lowercase()
        val transportType = (u.query["type"] ?: "tcp").lowercase()
        val tlsObj = when (security) {
            "reality" -> buildTlsObject(
                enabled = true,
                sni = u.query["sni"] ?: u.query["servername"] ?: u.host,
                fp = u.query["fp"] ?: "chrome",
                alpn = u.query["alpn"],
                insecure = isTruthy(u.query["allowInsecure"] ?: u.query["insecure"]),
                realityPubKey = u.query["pbk"]
                    ?: return Result.failure(IllegalArgumentException("VLESS Reality link is missing 'pbk' public key.")),
                realityShortId = u.query["sid"],
            )
            "tls" -> buildTlsObject(
                enabled = true,
                sni = u.query["sni"] ?: u.query["servername"] ?: u.host,
                fp = u.query["fp"],
                alpn = u.query["alpn"],
                insecure = isTruthy(u.query["allowInsecure"] ?: u.query["insecure"]),
            )
            else -> null
        }
        val transportObj = buildTransportObject(
            type = transportType,
            host = u.query["host"],
            path = u.query["path"],
            serviceName = u.query["serviceName"] ?: u.query["service_name"],
        )
        val flow = u.query["flow"]?.takeIf { it.isNotBlank() }
        val outbound = buildJsonObject {
            put("type", "vless")
            put("tag", "proxy")
            put("server", u.host)
            put("server_port", u.port)
            put("uuid", u.userInfo)
            if (flow != null) put("flow", flow)
            if (tlsObj != null) put("tls", tlsObj)
            if (transportObj != null) put("transport", transportObj)
        }
        val protoDetail = buildList {
            if (security != "none") add(security.uppercase())
            if (transportType != "tcp") add(transportType.uppercase())
        }.joinToString(" + ").ifEmpty { "TCP" }
        return Result.success(outbound to "VLESS ($protoDetail) · ${u.host}:${u.port}")
    }

    private fun parseHysteria2(raw: String): Result<Pair<JsonObject, String>> {
        val u = parseStandardUri(raw, 443).getOrElse { return Result.failure(it) }
        if (u.userInfo.isBlank()) return Result.failure(IllegalArgumentException("Hysteria2 link is missing password."))
        val tlsObj = buildTlsObject(
            enabled = true,
            sni = u.query["sni"] ?: u.host,
            fp = null,
            alpn = u.query["alpn"] ?: "h3",
            insecure = isTruthy(u.query["insecure"] ?: u.query["allowInsecure"]),
        )!!
        val obfsType = u.query["obfs"]?.trim()?.lowercase()
        val obfsPass = u.query["obfs-password"] ?: u.query["obfs_password"]
        val mport = u.query["mport"]?.trim()?.takeIf { it.isNotEmpty() }
        val upMbps = u.query["upmbps"]?.toIntOrNull()
        val downMbps = u.query["downmbps"]?.toIntOrNull()

        val outbound = buildJsonObject {
            put("type", "hysteria2")
            put("tag", "proxy")
            put("server", u.host)
            if (mport != null) {
                val ports = mport.split(',').map { it.trim().replace('-', ':') }.filter { it.isNotEmpty() }
                if (ports.isNotEmpty()) put("server_ports", JsonArray(ports.map(::JsonPrimitive)))
            } else {
                put("server_port", u.port)
            }
            if (upMbps != null && upMbps > 0) put("up_mbps", upMbps)
            if (downMbps != null && downMbps > 0) put("down_mbps", downMbps)
            if (obfsType == "salamander" && !obfsPass.isNullOrBlank()) {
                put("obfs", buildJsonObject {
                    put("type", "salamander")
                    put("password", obfsPass)
                })
            }
            put("password", u.userInfo)
            put("tls", tlsObj)
        }
        return Result.success(outbound to "Hysteria2 · ${u.host}:${u.port}")
    }

    private fun parseTuic(raw: String): Result<Pair<JsonObject, String>> {
        val u = parseStandardUri(raw, 443).getOrElse { return Result.failure(it) }
        val colon = u.userInfo.indexOf(':')
        val uuid = if (colon >= 0) u.userInfo.substring(0, colon) else u.userInfo
        val password = if (colon >= 0) u.userInfo.substring(colon + 1) else ""
        if (uuid.isBlank()) return Result.failure(IllegalArgumentException("TUIC link is missing UUID."))
        val tlsObj = buildTlsObject(
            enabled = true,
            sni = u.query["sni"] ?: u.host,
            fp = null,
            alpn = u.query["alpn"] ?: "h3",
            insecure = isTruthy(u.query["allow_insecure"] ?: u.query["allowInsecure"] ?: u.query["insecure"]),
            disableSni = isTruthy(u.query["disable_sni"]),
        )!!
        val cc = u.query["congestion_control"]?.takeIf { it.isNotBlank() } ?: "bbr"
        val relay = u.query["udp_relay_mode"]?.takeIf { it.isNotBlank() } ?: "native"
        val outbound = buildJsonObject {
            put("type", "tuic")
            put("tag", "proxy")
            put("server", u.host)
            put("server_port", u.port)
            put("uuid", uuid)
            if (password.isNotEmpty()) put("password", password)
            put("congestion_control", cc)
            put("udp_relay_mode", relay)
            put("tls", tlsObj)
        }
        return Result.success(outbound to "TUIC ($cc) · ${u.host}:${u.port}")
    }

    private fun parseTrojan(raw: String): Result<Pair<JsonObject, String>> {
        val u = parseStandardUri(raw, 443).getOrElse { return Result.failure(it) }
        if (u.userInfo.isBlank()) return Result.failure(IllegalArgumentException("Trojan link is missing password."))
        val security = (u.query["security"] ?: "tls").lowercase()
        val transportType = (u.query["type"] ?: "tcp").lowercase()
        val tlsObj = when (security) {
            "none" -> null
            "reality" -> buildTlsObject(
                enabled = true,
                sni = u.query["sni"] ?: u.host,
                fp = u.query["fp"] ?: "chrome",
                alpn = u.query["alpn"],
                insecure = isTruthy(u.query["allowInsecure"] ?: u.query["insecure"]),
                realityPubKey = u.query["pbk"]
                    ?: return Result.failure(IllegalArgumentException("Trojan Reality link is missing 'pbk'.")),
                realityShortId = u.query["sid"],
            )
            else -> buildTlsObject(
                enabled = true,
                sni = u.query["sni"] ?: u.host,
                fp = u.query["fp"],
                alpn = u.query["alpn"],
                insecure = isTruthy(u.query["allowInsecure"] ?: u.query["insecure"]),
            )
        }
        val transportObj = buildTransportObject(
            type = transportType,
            host = u.query["host"],
            path = u.query["path"],
            serviceName = u.query["serviceName"] ?: u.query["service_name"],
        )
        val outbound = buildJsonObject {
            put("type", "trojan")
            put("tag", "proxy")
            put("server", u.host)
            put("server_port", u.port)
            put("password", u.userInfo)
            if (tlsObj != null) put("tls", tlsObj)
            if (transportObj != null) put("transport", transportObj)
        }
        return Result.success(outbound to "Trojan · ${u.host}:${u.port}")
    }

    private fun parseAnyTls(raw: String): Result<Pair<JsonObject, String>> {
        val u = parseStandardUri(raw, 443).getOrElse { return Result.failure(it) }
        if (u.userInfo.isBlank()) return Result.failure(IllegalArgumentException("AnyTLS link is missing password."))
        val tlsObj = buildTlsObject(
            enabled = true,
            sni = u.query["sni"] ?: u.host,
            fp = u.query["fp"] ?: "chrome",
            alpn = u.query["alpn"],
            insecure = isTruthy(u.query["insecure"] ?: u.query["allowInsecure"]),
        )!!
        val outbound = buildJsonObject {
            put("type", "anytls")
            put("tag", "proxy")
            put("server", u.host)
            put("server_port", u.port)
            put("password", u.userInfo)
            put("tls", tlsObj)
        }
        return Result.success(outbound to "AnyTLS · ${u.host}:${u.port}")
    }

    private fun parseShadowsocks(raw: String): Result<Pair<JsonObject, String>> {
        var rest = raw.substring("ss://".length)
        val hashIdx = rest.indexOf('#')
        if (hashIdx >= 0) rest = rest.substring(0, hashIdx)
        val qIdx = rest.indexOf('?')
        if (qIdx >= 0) rest = rest.substring(0, qIdx)

        val method: String
        val password: String
        val host: String
        val port: Int

        val atIdx = rest.lastIndexOf('@')
        if (atIdx >= 0) {
            val credPart = percentDecode(rest.substring(0, atIdx))
            val decodedCreds = if (':' in credPart) credPart else decodeBase64Utf8(credPart)
                ?: return Result.failure(IllegalArgumentException("Invalid Shadowsocks credentials."))
            val colon = decodedCreds.indexOf(':')
            if (colon <= 0) return Result.failure(IllegalArgumentException("Invalid Shadowsocks method:password."))
            method = decodedCreds.substring(0, colon)
            password = decodedCreds.substring(colon + 1)
            val hp = parseHostPort(rest.substring(atIdx + 1), 8388)
                ?: return Result.failure(IllegalArgumentException("Invalid Shadowsocks server host/port."))
            host = hp.first
            port = hp.second
        } else {
            val decoded = decodeBase64Utf8(rest)
                ?: return Result.failure(IllegalArgumentException("Invalid base64 Shadowsocks link."))
            val innerAt = decoded.lastIndexOf('@')
            if (innerAt <= 0) return Result.failure(IllegalArgumentException("Invalid Shadowsocks link format."))
            val creds = decoded.substring(0, innerAt)
            val colon = creds.indexOf(':')
            if (colon <= 0) return Result.failure(IllegalArgumentException("Invalid Shadowsocks method:password."))
            method = creds.substring(0, colon)
            password = creds.substring(colon + 1)
            val hp = parseHostPort(decoded.substring(innerAt + 1), 8388)
                ?: return Result.failure(IllegalArgumentException("Invalid Shadowsocks server host/port."))
            host = hp.first
            port = hp.second
        }

        val outbound = buildJsonObject {
            put("type", "shadowsocks")
            put("tag", "proxy")
            put("server", host)
            put("server_port", port)
            put("method", method)
            put("password", password)
        }
        return Result.success(outbound to "Shadowsocks ($method) · $host:$port")
    }

    private fun parseVmess(raw: String): Result<Pair<JsonObject, String>> {
        val payload = raw.substring("vmess://".length).trim()
        val decoded = decodeBase64Utf8(payload)
            ?: return Result.failure(IllegalArgumentException("Invalid base64 VMess link."))
        val obj = runCatching { Json.parseToJsonElement(decoded).jsonObject }.getOrElse {
            return Result.failure(IllegalArgumentException("Invalid VMess JSON payload."))
        }
        val host = obj["add"]?.jsonPrimitive?.content?.trim().orEmpty()
        val port = obj["port"]?.jsonPrimitive?.intOrNull
            ?: obj["port"]?.jsonPrimitive?.content?.toIntOrNull()
            ?: 443
        val uuid = obj["id"]?.jsonPrimitive?.content?.trim().orEmpty()
        if (host.isEmpty() || uuid.isEmpty() || port !in 1..65535) {
            return Result.failure(IllegalArgumentException("VMess link is missing server, port or UUID."))
        }
        val alterId = obj["aid"]?.jsonPrimitive?.intOrNull
            ?: obj["aid"]?.jsonPrimitive?.content?.toIntOrNull()
            ?: 0
        val security = obj["scy"]?.jsonPrimitive?.content?.takeIf { it.isNotBlank() } ?: "auto"
        val net = obj["net"]?.jsonPrimitive?.content?.lowercase() ?: "tcp"
        val tlsEnabled = obj["tls"]?.jsonPrimitive?.content?.equals("tls", ignoreCase = true) == true
        val tlsObj = buildTlsObject(
            enabled = tlsEnabled,
            sni = obj["sni"]?.jsonPrimitive?.content?.takeIf { it.isNotBlank() } ?: host,
            fp = obj["fp"]?.jsonPrimitive?.content,
            alpn = obj["alpn"]?.jsonPrimitive?.content,
            insecure = false,
        )
        val transportObj = buildTransportObject(
            type = net,
            host = obj["host"]?.jsonPrimitive?.content,
            path = obj["path"]?.jsonPrimitive?.content,
            serviceName = obj["path"]?.jsonPrimitive?.content,
        )
        val outbound = buildJsonObject {
            put("type", "vmess")
            put("tag", "proxy")
            put("server", host)
            put("server_port", port)
            put("uuid", uuid)
            put("security", security)
            put("alter_id", alterId)
            if (tlsObj != null) put("tls", tlsObj)
            if (transportObj != null) put("transport", transportObj)
        }
        return Result.success(outbound to "VMess ($net) · $host:$port")
    }

    private fun isTruthy(v: String?): Boolean {
        val s = v?.trim()?.lowercase() ?: return false
        return s == "1" || s == "true" || s == "yes"
    }

    internal fun percentDecode(input: String): String {
        if ('%' !in input && '+' !in input) return input
        val bytes = ByteArray(input.length)
        var outLen = 0
        var i = 0
        while (i < input.length) {
            val ch = input[i]
            if (ch == '%' && i + 2 < input.length) {
                val hi = hexDigit(input[i + 1])
                val lo = hexDigit(input[i + 2])
                if (hi >= 0 && lo >= 0) {
                    bytes[outLen++] = ((hi shl 4) or lo).toByte()
                    i += 3
                    continue
                }
            }
            if (ch == '+') {
                bytes[outLen++] = ' '.code.toByte()
                i++
            } else {
                val chunk = ch.toString().encodeToByteArray()
                for (b in chunk) {
                    if (outLen < bytes.size) bytes[outLen++] = b
                }
                i++
            }
        }
        return bytes.decodeToString(0, outLen)
    }

    private fun hexDigit(c: Char): Int = when (c) {
        in '0'..'9' -> c - '0'
        in 'a'..'f' -> c - 'a' + 10
        in 'A'..'F' -> c - 'A' + 10
        else -> -1
    }

    internal fun decodeBase64Utf8(raw: String): String? {
        val clean = raw.trim().replace('-', '+').replace('_', '/').filterNot(Char::isWhitespace)
        if (clean.isEmpty()) return null
        val padded = when (clean.length % 4) {
            0 -> clean
            2 -> "$clean=="
            3 -> "$clean="
            else -> return null
        }
        val out = ByteArray((padded.length / 4) * 3)
        var outIdx = 0
        var i = 0
        while (i < padded.length) {
            val c0 = b64Val(padded[i])
            val c1 = b64Val(padded[i + 1])
            val c2 = if (padded[i + 2] == '=') -2 else b64Val(padded[i + 2])
            val c3 = if (padded[i + 3] == '=') -2 else b64Val(padded[i + 3])
            if (c0 < 0 || c1 < 0 || c2 == -1 || c3 == -1) return null
            val triple = (c0 shl 18) or (c1 shl 12) or
                ((if (c2 >= 0) c2 else 0) shl 6) or
                (if (c3 >= 0) c3 else 0)
            out[outIdx++] = ((triple shr 16) and 0xFF).toByte()
            if (c2 >= 0) out[outIdx++] = ((triple shr 8) and 0xFF).toByte()
            if (c3 >= 0) out[outIdx++] = (triple and 0xFF).toByte()
            i += 4
        }
        return out.decodeToString(0, outIdx)
    }

    private fun b64Val(c: Char): Int = when (c) {
        in 'A'..'Z' -> c - 'A'
        in 'a'..'z' -> c - 'a' + 26
        in '0'..'9' -> c - '0' + 52
        '+' -> 62
        '/' -> 63
        else -> -1
    }
}

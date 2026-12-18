package cord.kasane.music.network

import cord.kasane.music.provider.awaitResponse
import okhttp3.Credentials
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.net.Authenticator
import java.net.InetSocketAddress
import java.net.PasswordAuthentication
import java.net.Proxy
import java.net.ProxySelector
import java.net.SocketAddress
import java.net.URI
import java.util.concurrent.TimeUnit

/**
 * Dynamic JVM [ProxySelector] driven by live [ProxyConfig] state so changing proxy settings
 * takes effect immediately on new connections without recreating the shared [OkHttpClient].
 */
class DynamicProxySelector(
    private val config: () -> ProxyConfig,
) : ProxySelector() {
    override fun select(uri: URI?): List<Proxy> {
        val cfg = config().sanitized()
        if (!cfg.isActive) return NO_PROXY_LIST
        val host = uri?.host ?: return NO_PROXY_LIST
        if (!cfg.shouldProxyHost(host)) return NO_PROXY_LIST
        val type = when (cfg.mode) {
            ProxyMode.DIRECT -> return NO_PROXY_LIST
            ProxyMode.HTTP -> Proxy.Type.HTTP
            ProxyMode.SOCKS5 -> Proxy.Type.SOCKS
        }
        return listOf(Proxy(type, InetSocketAddress.createUnresolved(cfg.host, cfg.port)))
    }

    override fun connectFailed(uri: URI?, sa: SocketAddress?, ioe: IOException?) {
        // Callers surface connection errors directly; nothing to swallow or cache here.
    }

    private companion object {
        val NO_PROXY_LIST = listOf(Proxy.NO_PROXY)
    }
}

/** HTTP 407 Proxy-Authenticate handler for the active [ProxyConfig]. */
fun dynamicProxyAuthenticator(config: () -> ProxyConfig): okhttp3.Authenticator =
    okhttp3.Authenticator { _, response ->
        val cfg = config().sanitized()
        if (cfg.mode != ProxyMode.HTTP || cfg.username.isEmpty()) return@Authenticator null
        if (response.request.header("Proxy-Authorization") != null) return@Authenticator null
        response.request.newBuilder()
            .header("Proxy-Authorization", Credentials.basic(cfg.username, cfg.password))
            .build()
    }

/**
 * Installs a process-wide JVM [Authenticator] for SOCKS5 proxy credentials matching the active
 * [ProxyConfig]. Only responds to [Authenticator.RequestorType.PROXY] for the configured host/port.
 */
fun installSocksAuthenticator(config: () -> ProxyConfig) {
    Authenticator.setDefault(object : Authenticator() {
        override fun getPasswordAuthentication(): PasswordAuthentication? {
            if (requestorType != RequestorType.PROXY) return null
            val cfg = config().sanitized()
            if (cfg.mode != ProxyMode.SOCKS5 || cfg.username.isEmpty()) return null
            if (requestingPort != cfg.port) return null
            val hostMatch = requestingHost.equals(cfg.host, ignoreCase = true) ||
                requestingSite?.hostAddress.equals(cfg.host, ignoreCase = true)
            if (!hostMatch) return null
            return PasswordAuthentication(cfg.username, cfg.password.toCharArray())
        }
    })
}

fun OkHttpClient.Builder.applyDynamicProxy(config: () -> ProxyConfig): OkHttpClient.Builder =
    proxySelector(DynamicProxySelector(config))
        .proxyAuthenticator(dynamicProxyAuthenticator(config))

data class ProxyProbeResult(
    val ok: Boolean,
    val summary: String,
)

/**
 * Verifies [config] against [probeUrl] using a short-lived client derived from [baseClient]
 * without mutating the application-wide client or logging credentials.
 */
suspend fun testProxyConnection(
    baseClient: OkHttpClient,
    config: ProxyConfig,
    probeUrl: String = "https://music.youtube.com/generate_204",
): ProxyProbeResult {
    val clean = config.sanitized()
    if (clean.mode != ProxyMode.DIRECT && !clean.isActive) {
        return ProxyProbeResult(false, "Enter a valid proxy host and port (1–65535).")
    }
    val probeClient = baseClient.newBuilder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(10, TimeUnit.SECONDS)
        .applyDynamicProxy { clean }
        .build()
    installSocksAuthenticator { clean }
    val startMs = System.currentTimeMillis()
    return try {
        val req = Request.Builder().url(probeUrl).head().build()
        probeClient.newCall(req).awaitResponse().use { res ->
            val ms = System.currentTimeMillis() - startMs
            if (res.code in 200..399) {
                val via = if (clean.mode == ProxyMode.DIRECT) "direct" else "${clean.mode.key}://${clean.host}:${clean.port}"
                ProxyProbeResult(true, "Connected via $via (HTTP ${res.code}, ${ms} ms).")
            } else {
                ProxyProbeResult(false, "Server returned HTTP ${res.code}.")
            }
        }
    } catch (e: kotlinx.coroutines.CancellationException) {
        throw e
    } catch (e: Exception) {
        ProxyProbeResult(false, e.message?.takeIf { it.isNotBlank() } ?: e.javaClass.simpleName)
    }
}

package cord.kasane.music.network

import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.URI
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ProxyConfigTest {

    @Test fun alwaysBypassesLocalhostAndPrivateLanHosts() {
        val cfg = ProxyConfig(mode = ProxyMode.SOCKS5, host = "127.0.0.1", port = 10808, scope = ProxyScope.ALL)
        assertFalse(cfg.shouldProxyHost("localhost"))
        assertFalse(cfg.shouldProxyHost("127.0.0.1"))
        assertFalse(cfg.shouldProxyHost("127.0.1.1"))
        assertFalse(cfg.shouldProxyHost("::1"))
        assertFalse(cfg.shouldProxyHost("192.168.1.25"))
        assertFalse(cfg.shouldProxyHost("10.0.0.5"))
        assertFalse(cfg.shouldProxyHost("172.16.0.1"))
        assertFalse(cfg.shouldProxyHost("speaker.local"))
        assertTrue(cfg.shouldProxyHost("music.youtube.com"))
    }

    @Test fun scopesControlYouTubeAndStreamRouting() {
        val ytOnly = ProxyConfig(mode = ProxyMode.HTTP, host = "127.0.0.1", port = 7890, scope = ProxyScope.YOUTUBE_ONLY)
        assertTrue(ytOnly.shouldProxyHost("music.youtube.com"))
        assertTrue(ytOnly.shouldProxyHost("rr1---sn-4g5e6nsz.googlevideo.com"))
        assertTrue(ytOnly.shouldProxyHost("i.ytimg.com"))
        assertFalse(ytOnly.shouldProxyHost("api.github.com"))
        assertFalse(ytOnly.shouldProxyHost("lrclib.net"))

        val apiOnly = ProxyConfig(mode = ProxyMode.HTTP, host = "127.0.0.1", port = 7890, scope = ProxyScope.API_ONLY)
        assertTrue(apiOnly.shouldProxyHost("music.youtube.com"))
        assertTrue(apiOnly.shouldProxyHost("www.youtube.com"))
        assertFalse(apiOnly.shouldProxyHost("rr1---sn-4g5e6nsz.googlevideo.com"))
    }

    @Test fun customBypassDomainsMatchExactAndSubdomains() {
        val cfg = ProxyConfig(
            mode = ProxyMode.SOCKS5,
            host = "127.0.0.1",
            port = 10808,
            bypassHosts = "github.com, *.lrclib.net",
        )
        assertFalse(cfg.shouldProxyHost("github.com"))
        assertFalse(cfg.shouldProxyHost("api.github.com"))
        assertFalse(cfg.shouldProxyHost("lrclib.net"))
        assertFalse(cfg.shouldProxyHost("v1.lrclib.net"))
        assertTrue(cfg.shouldProxyHost("music.youtube.com"))
    }

    @Test fun parseProxyUriHandlesHttpAndSocks5WithOptionalAuth() {
        val socks = ProxyConfig.parseProxyUri("socks5://alice:s3cr3t@127.0.0.1:10808")
        assertNotNull(socks)
        assertEquals(ProxyMode.SOCKS5, socks.mode)
        assertEquals("127.0.0.1", socks.host)
        assertEquals(10808, socks.port)
        assertEquals("alice", socks.username)
        assertEquals("s3cr3t", socks.password)

        val http = ProxyConfig.parseProxyUri("http://proxy.example.org:8080")
        assertNotNull(http)
        assertEquals(ProxyMode.HTTP, http.mode)
        assertEquals("proxy.example.org", http.host)
        assertEquals(8080, http.port)

        assertNull(ProxyConfig.parseProxyUri("ftp://127.0.0.1:21"))
        assertNull(ProxyConfig.parseProxyUri(""))
    }

    @Test fun dynamicProxySelectorReturnsUnresolvedProxyAddressAndHonorsBypass() {
        var current = ProxyConfig(mode = ProxyMode.SOCKS5, host = "proxy.example.org", port = 10808)
        val selector = DynamicProxySelector { current }

        val proxied = selector.select(URI("https://music.youtube.com/")).single()
        assertEquals(Proxy.Type.SOCKS, proxied.type())
        val addr = proxied.address() as InetSocketAddress
        assertTrue(addr.isUnresolved)
        assertEquals("proxy.example.org", addr.hostString)
        assertEquals(10808, addr.port)

        assertEquals(Proxy.NO_PROXY, selector.select(URI("http://127.0.0.1:8080/")).single())

        current = current.copy(mode = ProxyMode.DIRECT)
        assertEquals(Proxy.NO_PROXY, selector.select(URI("https://music.youtube.com/")).single())
    }

    @Test fun okHttpRoutesThroughConfiguredHttpProxy() = runBlocking {
        MockWebServer().use { proxyServer ->
            proxyServer.enqueue(MockResponse().setResponseCode(204))
            proxyServer.start()

            val cfg = ProxyConfig(
                mode = ProxyMode.HTTP,
                host = "127.0.0.1",
                port = proxyServer.port,
                scope = ProxyScope.ALL,
            )
            val client = OkHttpClient.Builder()
                .applyDynamicProxy { cfg }
                .build()

            client.newCall(Request.Builder().url("http://music.youtube.com/generate_204").build()).execute().use { res ->
                assertEquals(204, res.code)
            }
            val recorded = proxyServer.takeRequest()
            assertTrue(recorded.requestLine.contains("music.youtube.com"))
        }
    }

    @Test fun singBoxModeRoutesFailClosedToLocalSocksAndRespectsScope() {
        var activePort: Int? = null
        val cfg = ProxyConfig(
            mode = ProxyMode.SING_BOX,
            singBoxProfile = "vless://11111111-2222-3333-4444-555555555555@edge.example.com:443?security=tls",
            singBoxLocalPort = 20808,
            scope = ProxyScope.YOUTUBE_ONLY,
        )
        val selector = DynamicProxySelector({ cfg }, { activePort })

        // Even before activePort is published, fail-closed routes to singBoxLocalPort (never direct).
        val pending = selector.select(URI("https://music.youtube.com/")).single()
        assertEquals(Proxy.Type.SOCKS, pending.type())
        assertEquals(20808, (pending.address() as InetSocketAddress).port)

        // Once sing-box binds a dynamic/custom inbound port, selector follows it.
        activePort = 21999
        val running = selector.select(URI("https://music.youtube.com/")).single()
        assertEquals(21999, (running.address() as InetSocketAddress).port)

        // Scope & LAN bypass still apply.
        assertEquals(Proxy.NO_PROXY, selector.select(URI("https://api.github.com/")).single())
        assertEquals(Proxy.NO_PROXY, selector.select(URI("http://127.0.0.1:8080/")).single())
        assertEquals(1080, ProxyConfig.QWDTT_LOCAL.port)
    }
}

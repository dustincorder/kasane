package cord.kasane.music.analysis

import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import kotlin.io.path.createTempDirectory
import kotlin.test.*

class AnalysisDownloadTest {
    @Test fun `complete input is decoded once and ephemeral file removed`() {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setBody("audio-bytes")); server.start()
            val dir = createTempDirectory("analysis-input-test").toFile()
            try {
                var decoded = 0
                val ok = AnalysisDownload(OkHttpClient(), dir).decode(
                    AnalysisDownload.Source(server.url("/audio").toString(), "KasaneTest"), { false }) {
                    decoded++; assertEquals("audio-bytes", it.readText()); true
                }
                assertTrue(ok); assertEquals(1, decoded)
                assertEquals("KasaneTest", server.takeRequest().getHeader("User-Agent"))
                assertTrue(dir.listFiles().isNullOrEmpty())
            } finally { dir.deleteRecursively() }
        }
    }
    @Test fun `size budget and cancellation reject before decode`() {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setHeader("Content-Length", AnalysisDownload.MAX_BYTES + 1)); server.start()
            val dir = createTempDirectory("analysis-input-test").toFile()
            try {
                val downloader = AnalysisDownload(OkHttpClient(), dir)
                val source = AnalysisDownload.Source(server.url("/large").toString())
                assertFalse(downloader.decode(source, { false }) { fail("oversize decoded") })
                assertFalse(downloader.decode(source, { true }) { fail("cancelled decoded") })
                assertTrue(dir.listFiles().isNullOrEmpty())
            } finally { dir.deleteRecursively() }
        }
    }
}

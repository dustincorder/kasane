package cord.kasane.music

import cord.kasane.music.provider.ArtworkDownload
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.*
import kotlin.test.*

class ArtworkDownloadTest {
    @Test fun `invalid or oversized replacement keeps published cover and URI changes with bytes`() {
        val root = kotlin.io.path.createTempDirectory().toFile()
        val server = MockWebServer();server.start()
        try {
            val http = OkHttpClient()
            server.enqueue(MockResponse().setBody("first-image"))
            val first = assertNotNull(ArtworkDownload.save(http,server.url("/art").toString(),root,"abcdefghijk") { it.toString(Charsets.UTF_8).endsWith("image") })
            server.enqueue(MockResponse().setBody("not an image"))
            assertNull(ArtworkDownload.save(http,server.url("/art").toString(),root,"abcdefghijk") { false })
            assertEquals("first-image",first.readText())
            server.enqueue(MockResponse().setHeader("Content-Length",ArtworkDownload.MAX_BYTES+1))
            assertNull(ArtworkDownload.save(http,server.url("/art").toString(),root,"abcdefghijk") { true })
            assertEquals("first-image",first.readText())
            server.enqueue(MockResponse().setBody("second-image"))
            val next = assertNotNull(ArtworkDownload.save(http,server.url("/art").toString(),root,"abcdefghijk") { true })
            assertNotEquals(first.toURI(),next.toURI())
            assertTrue(first.isFile)
            assertEquals("second-image",next.readText())
        } finally { server.shutdown();root.deleteRecursively() }
    }
}

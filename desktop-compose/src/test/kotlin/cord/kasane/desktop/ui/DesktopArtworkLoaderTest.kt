package cord.kasane.desktop.ui

import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okio.Buffer
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.util.concurrent.TimeUnit
import javax.imageio.ImageIO
import kotlin.test.Test
import kotlin.test.assertNotNull

class DesktopArtworkLoaderTest {
    private fun tinyPng(): ByteArray {
        val img = BufferedImage(4, 4, BufferedImage.TYPE_INT_ARGB)
        img.setRGB(0, 0, 0xFF8AB6F9.toInt())
        val out = ByteArrayOutputStream()
        ImageIO.write(img, "png", out)
        return out.toByteArray()
    }

    @Test
    fun cancellingFirstCallerDoesNotPoisonSubsequentLoad() = runBlocking<Unit> {
        val png = tinyPng()
        MockWebServer().use { server ->
            server.enqueue(
                MockResponse()
                    .setBody(Buffer().write(png))
                    .setBodyDelay(180, TimeUnit.MILLISECONDS),
            )
            server.enqueue(MockResponse().setBody(Buffer().write(png)))
            server.start()
            val url = server.url("/cover.png").toString()
            val loader = DesktopArtworkLoader(OkHttpClient())

            val first = async { loader.load(url) }
            delay(30)
            first.cancel()

            val second = loader.load(url)
            assertNotNull(second, "Second load must resolve instead of hanging on a cancelled inflight entry")
        }
    }
}

package cord.kasane.desktop.ui

import androidx.compose.ui.graphics.toPixelMap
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
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class DesktopArtworkLoaderTest {
    private fun pngOf(width: Int, height: Int, pixel: (Int, Int) -> Int): ByteArray {
        val img = BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB)
        for (y in 0 until height) {
            for (x in 0 until width) {
                img.setRGB(x, y, pixel(x, y))
            }
        }
        val out = ByteArrayOutputStream()
        ImageIO.write(img, "png", out)
        return out.toByteArray()
    }

    private fun tinyPng(): ByteArray = pngOf(4, 4) { x, y -> if (x == 0 && y == 0) 0xFF8AB6F9.toInt() else 0 }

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

    @Test
    fun downscalesWithMipmapsInsteadOfAliasing() = runBlocking<Unit> {
        val stripes = pngOf(512, 512) { x, _ -> if (x % 2 == 0) 0xFF000000.toInt() else 0xFFFFFFFF.toInt() }
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setBody(Buffer().write(stripes)))
            server.start()
            val url = server.url("/stripes.png").toString()
            val loader = DesktopArtworkLoader(OkHttpClient())

            val bitmap = assertNotNull(loader.loadAny(listOf(url), targetPx = 64))
            assertEquals(64, bitmap.width)
            assertEquals(64, bitmap.height)
            val pixels = bitmap.toPixelMap()
            val lumas = (16 until 48).map { x -> pixels[x, 32].red }
            val avg = lumas.average()
            assertTrue(
                avg in 0.35..0.65 && lumas.all { it in 0.25f..0.75f },
                "Expected mipmapped mid-gray average, got avg=$avg range=${lumas.min()}..${lumas.max()}",
            )
        }
    }

    @Test
    fun downscalePreservesAspectRatioWithFillScale() = runBlocking<Unit> {
        val wide = pngOf(640, 360) { _, _ -> 0xFF336699.toInt() }
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setBody(Buffer().write(wide)))
            server.start()
            val url = server.url("/wide.png").toString()
            val loader = DesktopArtworkLoader(OkHttpClient())

            val bitmap = assertNotNull(loader.loadAny(listOf(url), targetPx = 120))
            assertEquals(213, bitmap.width)
            assertEquals(120, bitmap.height)
        }
    }

    @Test
    fun placeholderRejectionUsesOriginalSourceDimensions() = runBlocking<Unit> {
        val placeholder = pngOf(120, 90) { _, _ -> 0xFFFF0000.toInt() }
        val full = pngOf(400, 400) { _, _ -> 0xFF00FF00.toInt() }
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setBody(Buffer().write(placeholder)))
            server.enqueue(MockResponse().setBody(Buffer().write(full)))
            server.start()
            val first = server.url("/maxresdefault.jpg").toString()
            val fallback = server.url("/hqdefault.jpg").toString()
            val loader = DesktopArtworkLoader(OkHttpClient())

            val bitmap = assertNotNull(loader.loadAny(listOf(first, fallback), targetPx = 44))
            assertEquals(44, bitmap.width)
            assertEquals(44, bitmap.height)
            val center = bitmap.toPixelMap()[22, 22]
            assertTrue(center.green > 0.8f && center.red < 0.2f, "Expected fallback green cover, got $center")
        }
    }
}

package cord.kasane.studio

import androidx.compose.runtime.Composable
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.unit.Density
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Image
import java.io.File
import kotlin.math.abs

/** Golden-image harness: renders a composable offscreen with Skia and compares it with `src/jvmTest/resources/golden/<name>.png`. */
object GoldenImages {
    private val updating get() = System.getProperty("studio.updateGoldens") == "true"

    private fun goldenDir(): File {
        var dir: File? = File(System.getProperty("user.dir")).absoluteFile
        while (dir != null && !File(dir, "src/commonMain").exists()) dir = dir.parentFile
        return checkNotNull(dir) { "studio root not found" }.resolve("src/jvmTest/resources/golden")
    }

    fun render(width: Int, height: Int, density: Float = 2f, content: @Composable () -> Unit): ByteArray {
        val scene = ImageComposeScene((width * density).toInt(), (height * density).toInt(), Density(density), content = content)
        try {
            // Let the bundled font and every effect settle before the frame that is kept.
            var t = 0L
            val end = System.currentTimeMillis() + 1800
            while (System.currentTimeMillis() < end) { scene.render(t); t += 16_000_000; Thread.sleep(16) }
            return checkNotNull(scene.render(t).encodeToData(EncodedImageFormat.PNG)) { "PNG encode failed" }.bytes
        } finally { scene.close() }
    }

    private fun pixels(png: ByteArray): Triple<Int, Int, ByteArray> {
        val img = Image.makeFromEncoded(png)
        val bmp = Bitmap().also { it.allocN32Pixels(img.width, img.height) }
        img.readPixels(bmp)
        return Triple(img.width, img.height, bmp.readPixels() ?: ByteArray(0))
    }

    /** Returns null when the images match within tolerance, otherwise a description. */
    fun diff(expected: ByteArray, actual: ByteArray, perChannel: Int = 6, maxBadFraction: Double = 0.002): String? {
        val (w1, h1, a) = pixels(expected); val (w2, h2, b) = pixels(actual)
        if (w1 != w2 || h1 != h2) return "size ${w2}x$h2 differs from golden ${w1}x$h1"
        var bad = 0L
        for (i in a.indices) if (abs((a[i].toInt() and 0xFF) - (b[i].toInt() and 0xFF)) > perChannel) bad++
        val fraction = bad.toDouble() / a.size
        return if (fraction > maxBadFraction) "%.3f %% of channel values differ".format(fraction * 100) else null
    }

    fun assertMatches(name: String, actual: ByteArray) {
        val file = goldenDir().resolve("$name.png")
        if (updating || !file.exists()) {
            file.parentFile.mkdirs(); file.writeBytes(actual)
            if (!updating) error("golden $name.png did not exist and was created; review it and re-run (or pass -Dstudio.updateGoldens=true)")
            return
        }
        val problem = diff(file.readBytes(), actual)
        if (problem != null) {
            val out = File(file.parentFile.parentFile.parentFile.parentFile, "build/golden-actual").also { it.mkdirs() }.resolve("$name.png")
            out.writeBytes(actual)
            error("golden $name differs: $problem (actual written to ${out.path})")
        }
    }
}

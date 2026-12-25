package cord.kasane.studio

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Alignment
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Density
import cord.kasane.studio.brand.StudioWipeText
import cord.kasane.studio.brand.wipeLineFractions
import cord.kasane.studio.brand.wipeLineRect
import cord.kasane.studio.theme.Studio
import cord.kasane.studio.theme.StudioTheme
import cord.kasane.studio.theme.StudioThemeMode
import org.jetbrains.skia.Bitmap
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class WipeGeometryTest {
    @Test fun wholeLinesFillBeforeTheCurrentLine() {
        assertEquals(listOf(1f, 0.5f, 0f), wipeLineFractions(lineCount = 3, progress = 0.5f))
    }

    @Test fun zeroAndFullProgressAreExact() {
        assertEquals(listOf(0f, 0f), wipeLineFractions(2, 0f))
        assertEquals(listOf(1f, 1f), wipeLineFractions(2, 1f))
    }

    @Test fun progressIsClampedAndNanIsEmpty() {
        assertEquals(listOf(1f), wipeLineFractions(1, 7f))
        assertEquals(listOf(0f), wipeLineFractions(1, -2f))
        assertEquals(listOf(0f), wipeLineFractions(1, Float.NaN))
    }

    @Test fun noLinesMeansNoFill() {
        assertEquals(emptyList(), wipeLineFractions(0, 0.5f))
    }

    @Test fun leftToRightFillsFromTheLeftEdgeOfTheLine() {
        val r = wipeLineRect(left = 10f, right = 110f, top = 0f, bottom = 20f, fraction = 0.25f, rtl = false)
        assertEquals(listOf(10f, 0f, 35f, 20f), listOf(r.left, r.top, r.right, r.bottom))
    }

    @Test fun rightToLeftFillsFromTheRightEdgeOfTheLine() {
        val r = wipeLineRect(left = 10f, right = 110f, top = 0f, bottom = 20f, fraction = 0.25f, rtl = true)
        assertEquals(listOf(85f, 0f, 110f, 20f), listOf(r.left, r.top, r.right, r.bottom))
    }

    @Test fun sungRegionHasNoWhiteAntiAliasingHalo() {
        val width = 320
        val height = 64
        val scene = ImageComposeScene(width, height, Density(2f)) {
            StudioTheme(StudioThemeMode.Dark) {
                Box(Modifier.fillMaxSize().background(Color.Black), contentAlignment = Alignment.CenterStart) {
                    StudioWipeText(
                        "Hero (Extended Version)",
                        Studio.type.title,
                        fraction = 0.75f,
                        base = Color.White,
                        fill = Color(0xFFFF4870),
                    )
                }
            }
        }
        try {
            // Render twice so onTextLayout is populated for the disjoint clip paths.
            scene.render(0L).close()
            val image = scene.render(16_000_000L)
            val bitmap = Bitmap.makeFromImage(image)
            try {
                var sungPixels = 0
                var whiteFringePixels = 0
                val maxX = (width * 0.45f).toInt()
                for (y in 0 until height) {
                    for (x in 0 until maxX) {
                        val argb = bitmap.getColor(x, y)
                        val r = (argb ushr 16) and 0xFF
                        val g = (argb ushr 8) and 0xFF
                        if (r > 40) {
                            sungPixels++
                            if (g > r * 0.65) whiteFringePixels++
                        } else if (g > 40) {
                            whiteFringePixels++
                        }
                    }
                }
                assertTrue(sungPixels > 20, "expected sung glyph pixels in left region, got $sungPixels")
                assertEquals(0, whiteFringePixels, "found $whiteFringePixels white-halo fringe pixels in sung region")
            } finally {
                bitmap.close()
                image.close()
            }
        } finally {
            scene.close()
        }
    }
}

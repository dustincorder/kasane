package cord.kasane.desktop.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.unit.Density
import org.jetbrains.skia.Bitmap
import androidx.compose.ui.graphics.vector.VectorPath
import cord.kasane.studio.icons.KasaneIcons
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

@OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
class KasaneIconsTest {

    @Test fun settingsFilledUsesSingleEvenOddPathForCenterHole() {
        val root = KasaneIcons.SettingsFilled.root
        assertEquals(1, root.size, "SettingsFilled must combine outer gear and inner hole into one EvenOdd path")
        val path = root[0] as VectorPath
        assertEquals(PathFillType.EvenOdd, path.pathFillType)
    }

    @Test fun searchFilledIsSolidDiscWithHeavyRoundHandle() {
        val paths = KasaneIcons.SearchFilled.root.map { it as VectorPath }
        assertEquals(2, paths.size)
        assertNotNull(paths[0].fill)
        assertEquals(2.6f, paths[1].strokeLineWidth)
        assertTrue(paths[1].strokeLineWidth > (KasaneIcons.Search.root[0] as VectorPath).strokeLineWidth)
    }

    @Test fun libraryFilledIsSolid() {
        assertTrue(KasaneIcons.LibraryFilled.root.all { (it as VectorPath).fill != null })
    }

    @Test fun settingsFilledRendersGearWithAHoleInTheCentre() {
        val size = 48
        val scene = ImageComposeScene(size, size, Density(1f)) {
            Image(rememberVectorPainter(KasaneIcons.SettingsFilled), null, Modifier.fillMaxSize(), colorFilter = ColorFilter.tint(Color.White))
        }
        val bitmap = Bitmap.makeFromImage(scene.render(0L))
        scene.close()
        fun alpha(x: Int, y: Int) = (bitmap.getColor(x, y) ushr 24) and 0xFF
        assertTrue(alpha(24, 24) < 8, "centre must be a hole, alpha=${alpha(24, 24)}")
        assertTrue(alpha(24, 13) > 240, "ring body must be solid, alpha=${alpha(24, 13)}")
    }
}

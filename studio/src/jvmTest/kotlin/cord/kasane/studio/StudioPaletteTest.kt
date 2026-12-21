package cord.kasane.studio

import androidx.compose.ui.graphics.Color
import cord.kasane.studio.theme.StudioContrast
import cord.kasane.studio.theme.StudioThemeMode
import cord.kasane.studio.theme.accentFromSeed
import cord.kasane.studio.theme.studioColors
import kotlin.test.Test
import kotlin.test.assertTrue

class StudioPaletteTest {
    private fun assertText(name: String, fg: Color, bg: Color, min: Double = 4.5) {
        val r = StudioContrast.ratio(fg, bg)
        assertTrue(r >= min, "$name contrast ${"%.2f".format(r)} < $min")
    }

    @Test fun everyThemeKeepsTextReadableOnEverySurface() {
        for (mode in StudioThemeMode.entries) {
            val c = studioColors(mode)
            for ((sname, bg) in listOf("ground" to c.ground, "raised" to c.raised, "control" to c.control)) {
                assertText("$mode inkPrimary on $sname", c.inkPrimary, bg, 7.0)
                assertText("$mode inkBody on $sname", c.inkBody, bg, 7.0)
                assertText("$mode inkSecondary on $sname", c.inkSecondary, bg)
            }
        }
    }

    @Test fun brandRolesMeetContrastRules() {
        for (mode in StudioThemeMode.entries) {
            val c = studioColors(mode)
            assertText("$mode sung on ground", c.sung, c.ground)
            assertText("$mode sung on wipeTint", c.sung, c.wipeTint)
            assertText("$mode voice2 on ground", c.voice2, c.ground)
            assertText("$mode white on fill", Color.White, c.fill)
            assertText("$mode paperInk on paper", c.paperInk, c.paper, 7.0)
            assertText("$mode error on ground", c.error, c.ground)
        }
    }

    @Test fun faintInkIsDecorativeButStillVisible() {
        for (mode in StudioThemeMode.entries) {
            val c = studioColors(mode)
            assertText("$mode inkFaint on ground", c.inkFaint, c.ground, 2.9)
        }
    }

    @Test fun amoledGroundIsPureBlackAndSurfacesStayVisible() {
        val c = studioColors(StudioThemeMode.Amoled)
        assertTrue(c.ground == Color.Black && c.stage == Color.Black)
        assertTrue(StudioContrast.ratio(c.control, c.ground) > 1.05, "controls vanish on AMOLED")
        assertTrue(StudioContrast.ratio(c.line, c.ground) > 1.2, "hairlines vanish on AMOLED")
    }

    @Test fun customSeedsAreAdjustedUntilTheyMeetTheLimits() {
        val seeds = listOf(0xFFDF2B52, 0xFF4F8BE8, 0xFFFFD60A, 0xFF1B5E20, 0xFF6200EE, 0xFF808080, 0xFFFFFFFF, 0xFF000000)
        for (mode in StudioThemeMode.entries) {
            val base = studioColors(mode)
            for (seed in seeds) {
                val a = accentFromSeed(seed.toInt(), mode, base)
                assertText("$mode seed ${seed.toString(16)} sung", a.sung, base.ground)
                assertText("$mode seed ${seed.toString(16)} white on fill", Color.White, a.fill)
                assertText("$mode seed ${seed.toString(16)} voice2", a.voice2, base.ground)
            }
        }
    }

    @Test fun presetsMatchTheDocumentedValues() {
        val dark = studioColors(StudioThemeMode.Dark)
        assertTrue(dark.ground == Color(0xFF0A0A13) && dark.sung == Color(0xFFFF4870) && dark.fill == Color(0xFFD42A52))
        val light = studioColors(StudioThemeMode.Light)
        assertTrue(light.ground == Color(0xFFF6F5F9) && light.sung == Color(0xFFC8203F) && light.paper == Color(0xFF15131C))
    }
}

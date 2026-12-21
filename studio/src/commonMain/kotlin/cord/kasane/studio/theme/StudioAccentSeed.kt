package cord.kasane.studio.theme

import androidx.compose.ui.graphics.Color
import com.materialkolor.hct.Hct

/**
 * Reduces any seed colour (Monet, wallpaper, user choice) to the three accent roles. HCT only: tone is moved until the
 * documented contrast limits hold, so a seed that cannot meet them is adjusted, never accepted as is.
 */
fun accentFromSeed(seedArgb: Int, mode: StudioThemeMode, base: StudioColors = studioColors(mode)): StudioAccent {
    val seed = Hct.fromInt(seedArgb)
    val chroma = seed.chroma.coerceIn(36.0, 84.0).let { if (seed.chroma < 8.0) seed.chroma + 12.0 else it }
    val wipe = Color(Hct.from(seed.hue, 24.0, if (mode.dark) 12.0 else 94.0).toInt())

    fun toneFor(hue: Double, ch: Double, start: Double, step: Double, ok: (Color) -> Boolean): Color {
        var tone = start
        while (true) {
            val col = Color(Hct.from(hue, ch, tone).toInt())
            if (ok(col) || tone <= 3.0 || tone >= 97.0) return col
            tone += step
        }
    }
    val towardsInk = if (mode.dark) 1.5 else -1.5
    val sung = toneFor(seed.hue, chroma, if (mode.dark) 66.0 else 46.0, towardsInk) {
        StudioContrast.ratio(it, base.ground) >= 4.6 && StudioContrast.ratio(it, wipe) >= 4.6
    }
    val fill = toneFor(seed.hue, chroma.coerceAtLeast(52.0), 52.0, -1.5) { StudioContrast.ratio(Color.White, it) >= 4.6 }
    val voiceHue = (seed.hue + 240.0) % 360.0
    val voice2 = toneFor(voiceHue, 60.0, if (mode.dark) 68.0 else 46.0, towardsInk) { StudioContrast.ratio(it, base.ground) >= 4.6 }
    return StudioAccent(sung, fill, voice2, wipe)
}

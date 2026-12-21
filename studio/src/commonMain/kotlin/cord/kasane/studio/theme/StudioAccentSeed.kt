package cord.kasane.studio.theme

import androidx.compose.ui.graphics.Color
import com.materialkolor.hct.Hct

/**
 * Reduces any seed colour (Monet, wallpaper, user choice) to the three accent roles. HCT only: tone is moved until the
 * documented contrast limits hold, so a seed that cannot meet them is adjusted, never accepted as is.
 */
/** How a user-chosen seed is turned into accent roles (the former Monet styles). */
enum class AccentStyle { Vibrant, Tonal, Expressive, Fidelity, Neutral }

fun accentFromSeed(seedArgb: Int, mode: StudioThemeMode, base: StudioColors = studioColors(mode), style: AccentStyle = AccentStyle.Vibrant): StudioAccent {
    val seed = Hct.fromInt(seedArgb)
    val baseChroma = seed.chroma.coerceIn(36.0, 84.0).let { if (seed.chroma < 8.0) seed.chroma + 12.0 else it }
    val hue = if (style == AccentStyle.Expressive) (seed.hue + 240.0) % 360.0 else seed.hue
    val chroma = when (style) {
        AccentStyle.Vibrant -> baseChroma
        AccentStyle.Tonal -> baseChroma.coerceAtMost(40.0)
        AccentStyle.Expressive -> baseChroma.coerceAtLeast(60.0)
        AccentStyle.Fidelity -> seed.chroma.coerceIn(12.0, 100.0)
        AccentStyle.Neutral -> 10.0
    }
    val wipe = Color(Hct.from(hue, 24.0, if (mode.dark) 12.0 else 94.0).toInt())

    fun toneFor(hue: Double, ch: Double, start: Double, step: Double, ok: (Color) -> Boolean): Color {
        var tone = start
        while (true) {
            val col = Color(Hct.from(hue, ch, tone).toInt())
            if (ok(col) || tone <= 3.0 || tone >= 97.0) return col
            tone += step
        }
    }
    val towardsInk = if (mode.dark) 1.5 else -1.5
    val sung = toneFor(hue, chroma, if (mode.dark) 58.0 else 46.0, towardsInk) {
        StudioContrast.ratio(it, base.ground) >= 4.6 && StudioContrast.ratio(it, wipe) >= 4.6
    }
    val fill = toneFor(hue, chroma.coerceAtLeast(if (style == AccentStyle.Neutral) 10.0 else 52.0), 52.0, -1.5) { StudioContrast.ratio(Color.White, it) >= 4.6 }
    val voiceHue = (hue + (if (style == AccentStyle.Expressive) 135.0 else 240.0)) % 360.0
    val voice2 = toneFor(voiceHue, 60.0, if (mode.dark) 68.0 else 46.0, towardsInk) { StudioContrast.ratio(it, base.ground) >= 4.6 }
    return StudioAccent(sung, fill, voice2, wipe)
}

/** Hue in degrees (0..360) of an ARGB colour, for tinting surfaces. */
fun seedHue(argb: Int): Double = Hct.fromInt(argb).hue

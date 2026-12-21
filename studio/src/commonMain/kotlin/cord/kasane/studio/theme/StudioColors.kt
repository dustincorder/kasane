package cord.kasane.studio.theme

import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb

enum class StudioThemeMode(val dark: Boolean) { Dark(true), Light(false), Amoled(true) }

/** The accent roles of one channel or user choice, for one theme mode. */
@Immutable
data class StudioAccent(val sung: Color, val fill: Color, val voice2: Color, val wipeTint: Color)

/**
 * Kasane Studio 2.0 colour roles. The ramp keeps its meaning across themes: stage, ground, raised, control, track, line,
 * lineStrong, then four inks. Components read roles, never hex values.
 */
@Immutable
data class StudioColors(
    val mode: StudioThemeMode,
    val stage: Color, val ground: Color, val raised: Color, val control: Color, val track: Color, val line: Color, val lineStrong: Color,
    val inkFaint: Color, val inkSecondary: Color, val inkBody: Color, val inkPrimary: Color,
    val sung: Color, val fill: Color, val voice2: Color, val paper: Color, val paperInk: Color, val wipeTint: Color,
    val error: Color, val scrim: Color,
) {
    val dark: Boolean get() = mode.dark
    fun withAccent(a: StudioAccent) = copy(sung = a.sung, fill = a.fill, voice2 = a.voice2, wipeTint = a.wipeTint)

    companion object {
        /** Dark with the stable accent: the value a composition sees before any StudioTheme is provided. */
        val Default: StudioColors by lazy { studioColors(StudioThemeMode.Dark) }
    }
}

private fun c(v: Long) = Color(v)

object StudioAccents {
    private val tetoDark = StudioAccent(c(0xFFFF4870), c(0xFFD42A52), c(0xFF5C9DFF), c(0xFF2A1124))
    private val tetoLight = StudioAccent(c(0xFFC8203F), c(0xFFD42A52), c(0xFF2A62D8), c(0xFFFBE4EB))
    private val nightlyDark = StudioAccent(c(0xFF7FAEFF), c(0xFF2F6BD0), c(0xFFFF8FA8), c(0xFF0F1D36))
    private val nightlyLight = StudioAccent(c(0xFF1F57C4), c(0xFF2F6BD0), c(0xFFC8203F), c(0xFFE3ECFB))

    /** Stable channel: Teto Red (seed #DF2B52). */
    fun tetoRed(mode: StudioThemeMode) = if (mode.dark) tetoDark else tetoLight
    /** Nightly channel: Nightly Blue (seed #4F8BE8); Teto Red becomes the second voice. */
    fun nightlyBlue(mode: StudioThemeMode) = if (mode.dark) nightlyDark else nightlyLight
}

private val darkRamp = listOf(0xFF06060C, 0xFF0A0A13, 0xFF10101C, 0xFF171726, 0xFF1F1F31, 0xFF2A2A40, 0xFF3F3F58, 0xFF5E5E78, 0xFF8A8AA2, 0xFFBDBDCC, 0xFFF3F2F8)
private val amoledRamp = listOf(0xFF000000, 0xFF000000, 0xFF0A0A0F, 0xFF14141C, 0xFF1C1C28, 0xFF292938, 0xFF3F3F58, 0xFF5E5E78, 0xFF8A8AA2, 0xFFBDBDCC, 0xFFF3F2F8)
private val lightRamp = listOf(0xFFFFFFFF, 0xFFF6F5F9, 0xFFFFFFFF, 0xFFECEBF2, 0xFFE1E0EA, 0xFFD0CFDC, 0xFFB4B3C4, 0xFF8D8CA0, 0xFF5E5D74, 0xFF3B3A4E, 0xFF14131C)

/** Documented palette (docs/design-system.md §1) with the stable-channel accent. */
fun studioColors(mode: StudioThemeMode, accent: StudioAccent = StudioAccents.tetoRed(mode), tintHue: Double? = null): StudioColors {
    val r = when (mode) { StudioThemeMode.Dark -> darkRamp; StudioThemeMode.Amoled -> amoledRamp; StudioThemeMode.Light -> lightRamp }.mapIndexed { i, v -> if (i <= 6) tinted(Color(v), tintHue) else Color(v) }
    return StudioColors(
        mode = mode,
        stage = r[0], ground = r[1], raised = r[2], control = r[3], track = r[4], line = r[5], lineStrong = r[6],
        inkFaint = r[7], inkSecondary = r[8], inkBody = r[9], inkPrimary = r[10],
        sung = accent.sung, fill = accent.fill, voice2 = accent.voice2,
        paper = if (mode.dark) c(0xFFF2EEE4) else c(0xFF15131C), paperInk = if (mode.dark) c(0xFF15120F) else c(0xFFF6F5F9),
        wipeTint = accent.wipeTint,
        error = if (mode.dark) c(0xFFFF6B7A) else c(0xFFB3261E),
        scrim = Color(0x99000000),
    )
}

/** "Tint surfaces": the neutral ramp leans a few chroma points towards the accent hue; pure black stays black. */
private fun tinted(c: Color, hue: Double?): Color {
    if (hue == null || c == Color.Black || c == Color.White) return c
    val src = com.materialkolor.hct.Hct.fromInt(c.toArgb())
    return Color(com.materialkolor.hct.Hct.from(hue, minOf(src.chroma + 4.0, 9.0), src.tone).toInt())
}

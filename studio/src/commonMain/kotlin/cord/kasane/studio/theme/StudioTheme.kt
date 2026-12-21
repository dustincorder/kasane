package cord.kasane.studio.theme

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import cord.kasane.studio.compat.LocalLegacyColors
import cord.kasane.studio.compat.LocalLegacyTypography
import cord.kasane.studio.compat.buildLegacyTypography
import cord.kasane.studio.compat.toLegacy

val LocalStudioColors = staticCompositionLocalOf { studioColors(StudioThemeMode.Dark) }
val LocalStudioType = staticCompositionLocalOf<StudioType> { error("StudioTheme is not provided") }
val LocalStudioMetrics = staticCompositionLocalOf { StudioMetrics.forInput(StudioInput.Touch) }
val LocalReduceMotion = staticCompositionLocalOf { false }

/** Entry points for components: `Studio.colors`, `Studio.type`, `Studio.metrics`. */
object Studio {
    val colors: StudioColors @Composable @ReadOnlyComposable get() = LocalStudioColors.current
    val type: StudioType @Composable @ReadOnlyComposable get() = LocalStudioType.current
    val metrics: StudioMetrics @Composable @ReadOnlyComposable get() = LocalStudioMetrics.current
    val reduceMotion: Boolean @Composable @ReadOnlyComposable get() = LocalReduceMotion.current
}

/**
 * Provides the Studio theme. [accent] defaults to the stable channel (Teto Red); pass [StudioAccents.nightlyBlue] for the
 * nightly channel or [accentFromSeed] for Monet and user choices.
 */
@Composable
fun StudioTheme(
    mode: StudioThemeMode = StudioThemeMode.Dark,
    accent: StudioAccent = StudioAccents.tetoRed(mode),
    scale: Float = 1f,
    input: StudioInput = StudioInput.Touch,
    reduceMotion: Boolean = false,
    /** Hue (degrees) to lean the neutral surfaces towards, or null for pure neutrals. */
    tintHue: Double? = null,
    content: @Composable () -> Unit,
) {
    val colors = androidx.compose.runtime.remember(mode, accent, tintHue) { studioColors(mode, accent, tintHue) }
    val type = rememberStudioType(scale)
    val legacyColors = androidx.compose.runtime.remember(colors) { colors.toLegacy() }
    val legacyType = androidx.compose.runtime.remember(type, colors.inkSecondary) { buildLegacyTypography(type, colors) }
    CompositionLocalProvider(
        LocalLegacyColors provides legacyColors, LocalLegacyTypography provides legacyType,
        LocalStudioColors provides colors, LocalStudioType provides type, LocalStudioMetrics provides StudioMetrics.forInput(input),
        LocalReduceMotion provides reduceMotion,
        cord.kasane.studio.compat.LocalContentColor provides colors.inkPrimary,
        cord.kasane.studio.compat.LocalTextStyle provides type.body,
        content = content,
    )
}

/** Text colour helpers kept next to the theme so components never reach for raw colours. */
val StudioColors.transparent: Color get() = Color.Transparent

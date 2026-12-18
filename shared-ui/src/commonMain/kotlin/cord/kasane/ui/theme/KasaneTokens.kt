package cord.kasane.ui.theme

import androidx.compose.foundation.border
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * Kasane Studio design tokens (Linear x Raycast):
 * obsidian dark / porcelain light surfaces, 1.dp hairline borders, tight 4..14.dp radii,
 * and tabular monospace metadata styling. Mirrors `docs/design-tokens.json`.
 */
data class KasaneDesignTokens(
    val isDark: Boolean,
    val canvas: Color,
    val surface: Color,
    val surfaceElevated: Color,
    val surfaceHover: Color,
    val borderSubtle: Color,
    val borderStrong: Color,
    val textPrimary: Color,
    val textSecondary: Color,
    val textMuted: Color,
    val accent: Color,
    val accentMuted: Color,
    val radiusXs: Dp = 4.dp,
    val radiusSm: Dp = 6.dp,
    val radiusMd: Dp = 8.dp,
    val radiusLg: Dp = 10.dp,
    val radiusXl: Dp = 14.dp,
    val hairline: Dp = 1.dp,
)

fun kasaneDarkTokens(accent: Color = TetoRedSeed): KasaneDesignTokens = KasaneDesignTokens(
    isDark = true,
    canvas = Color(0xFF09090B),
    surface = Color(0xFF111114),
    surfaceElevated = Color(0xFF18181C),
    surfaceHover = Color(0xFF202026),
    borderSubtle = Color(0xFF23232A),
    borderStrong = Color(0xFF32323C),
    textPrimary = Color(0xFFF4F4F6),
    textSecondary = Color(0xFFA1A1AA),
    textMuted = Color(0xFF71717A),
    accent = accent,
    accentMuted = accent.copy(alpha = 0.16f),
)

fun kasaneTokensFor(scheme: ColorScheme, dark: Boolean, amoled: Boolean): KasaneDesignTokens = KasaneDesignTokens(
    isDark = dark,
    canvas = if (amoled) Color.Black else scheme.background,
    surface = scheme.surfaceContainerLow,
    surfaceElevated = scheme.surfaceContainerHigh,
    surfaceHover = scheme.surfaceContainerHighest,
    borderSubtle = scheme.outlineVariant,
    borderStrong = scheme.outline,
    textPrimary = scheme.onSurface,
    textSecondary = scheme.onSurfaceVariant,
    textMuted = scheme.onSurfaceVariant.copy(alpha = 0.72f),
    accent = scheme.primary,
    accentMuted = scheme.primaryContainer,
)

val LocalKasaneTokens = staticCompositionLocalOf { kasaneDarkTokens() }

val TabularStyle = TextStyle(fontFeatureSettings = "tnum")
val MonoBadgeStyle = TextStyle(fontFamily = FontFamily.Monospace, fontFeatureSettings = "tnum")

@Composable
fun Modifier.kasaneBorder(
    shape: Shape = RoundedCornerShape(8.dp),
    strong: Boolean = false,
): Modifier {
    val tokens = LocalKasaneTokens.current
    return border(tokens.hairline, if (strong) tokens.borderStrong else tokens.borderSubtle, shape)
}

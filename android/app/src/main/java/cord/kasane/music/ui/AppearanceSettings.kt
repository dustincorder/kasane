package cord.kasane.music.ui

import androidx.compose.ui.Modifier

import cord.kasane.studio.components.studioSurface
import androidx.compose.foundation.layout.Box

import cord.kasane.studio.theme.Studio

import android.os.Build
import cord.kasane.studio.compat.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.tooling.preview.Preview
import cord.kasane.music.settings.AccentSource
import cord.kasane.music.settings.MonetStyle
import cord.kasane.music.settings.ThemeMode
import cord.kasane.music.ui.theme.KasaneTheme
import cord.kasane.music.ui.theme.isAndroidNightlyChannel
import cord.kasane.ui.theme.AccentPresets

/** The Appearance screen section is common code (:ui); Android supplies platform copy and bindings. */
@Composable
fun AppearanceSection(
    mode: ThemeMode,
    source: AccentSource,
    accent: Color,
    onMode: (ThemeMode) -> Unit,
    onAuto: () -> Unit,
    onAccent: (Color) -> Unit,
    onBrand: (() -> Unit)? = null,
    monetStyle: MonetStyle = MonetStyle.VIBRANT,
    onMonetStyle: ((MonetStyle) -> Unit)? = null,
    tintSurfaces: Boolean = false,
    onTintSurfaces: ((Boolean) -> Unit)? = null,
    pureBlack: Boolean = false,
    onPureBlack: ((Boolean) -> Unit)? = null,
    showSectionHeader: Boolean = true,
) {
    val wallpaperColors = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
    val brandName = if (isAndroidNightlyChannel) "Nightly Blue" else "Teto Red"
    cord.kasane.ui.screens.AppearanceSection(
        mode = mode,
        source = source,
        accent = accent,
        automaticHint = if (wallpaperColors) {
            "$brandName is the default. Switch to Wallpaper (Material You) or build a custom Monet palette."
        } else {
            "$brandName is the default on this device. Pick a preset or custom Monet palette to personalize."
        },
        onMode = onMode,
        onAuto = onAuto,
        onAccent = onAccent,
        onBrand = onBrand,
        brandLabel = brandName,
        monetStyle = monetStyle,
        onMonetStyle = onMonetStyle,
        tintSurfaces = tintSurfaces,
        onTintSurfaces = onTintSurfaces,
        pureBlack = pureBlack,
        onPureBlack = onPureBlack,
        showSectionHeader = showSectionHeader,
    )
}

@Preview(showBackground = true, widthDp = 390)
@Composable
fun AppearancePreview() {
    KasaneTheme(ThemeMode.DARK, AccentSource.BRAND, AccentPresets[0].second) {
        Box(Modifier.studioSurface(Studio.colors.ground), propagateMinConstraints = true) {
            AppearanceSection(ThemeMode.DARK, AccentSource.BRAND, AccentPresets[0].second, {}, {}, {}, onBrand = {}, onMonetStyle = {}, onTintSurfaces = {}, onPureBlack = {})
        }
    }
}

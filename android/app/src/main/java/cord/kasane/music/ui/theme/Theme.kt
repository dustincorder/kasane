package cord.kasane.music.ui.theme

import android.app.Activity
import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat
import cord.kasane.music.BuildConfig
import cord.kasane.music.settings.AccentSource
import cord.kasane.music.settings.MonetStyle
import cord.kasane.music.settings.ThemeMode
import cord.kasane.ui.components.LocalArtworkLoader
import cord.kasane.ui.theme.FallbackSeed
import cord.kasane.ui.theme.KasaneMaterialTheme
import cord.kasane.ui.theme.channelDefaultSeed
import cord.kasane.ui.theme.seedColorScheme

val isAndroidNightlyChannel: Boolean
    get() = BuildConfig.APPLICATION_ID.endsWith(".nightly")

/**
 * Channel-aware Kasane Monet theme:
 * - [AccentSource.BRAND]: `Teto Red` on stable, `Nightly Blue` on nightly.
 * - [AccentSource.AUTO]: Android 12+ wallpaper seed passed through [seedColorScheme] so the user's
 *   chosen [monetStyle], [tintSurfaces], and [pureBlack] apply uniformly.
 * - [AccentSource.MANUAL]: user-picked preset or custom Hue + Chroma seed.
 */
@Composable
fun KasaneTheme(
    mode: ThemeMode = ThemeMode.SYSTEM,
    accentSource: AccentSource = AccentSource.BRAND,
    accentColor: Color = FallbackSeed,
    monetStyle: MonetStyle = MonetStyle.VIBRANT,
    tintSurfaces: Boolean = false,
    pureBlack: Boolean = false,
    content: @Composable () -> Unit,
) {
    val dark = when (mode) { ThemeMode.SYSTEM -> isSystemInDarkTheme(); ThemeMode.LIGHT -> false; ThemeMode.DARK -> true }
    val context = LocalContext.current
    val channelSeed = channelDefaultSeed(isAndroidNightlyChannel)
    val scheme = remember(dark, accentSource, accentColor, monetStyle, tintSurfaces, pureBlack, channelSeed) {
        val seed = when (accentSource) {
            AccentSource.BRAND -> channelSeed
            AccentSource.AUTO -> if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                dynamicLightColorScheme(context).primary
            } else {
                channelSeed
            }
            AccentSource.MANUAL -> accentColor
        }
        seedColorScheme(
            seed = seed,
            dark = dark,
            monetStyle = monetStyle,
            neutralSurfaces = !tintSurfaces,
            pureBlack = pureBlack,
        )
    }
    val view = LocalView.current
    if (!view.isInEditMode) SideEffect {
        val window = (view.context as? Activity)?.window ?: return@SideEffect
        WindowCompat.getInsetsController(window, view).apply { isAppearanceLightStatusBars = !dark; isAppearanceLightNavigationBars = !dark }
    }
    val artwork = remember(context) { CoilArtworkLoader(context.applicationContext) }
    CompositionLocalProvider(LocalArtworkLoader provides artwork) { KasaneMaterialTheme(scheme, content) }
}

/** Preview helper: a fixed dark fallback scheme. */
@Composable
fun KasaneTheme(dynamicColor: Boolean, content: @Composable () -> Unit) =
    KasaneTheme(mode = ThemeMode.DARK, accentSource = AccentSource.BRAND, content = content)

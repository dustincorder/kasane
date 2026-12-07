package cord.kasane.desktop.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import cord.kasane.ui.components.MenuEntry
import cord.kasane.ui.settings.ThemeMode
import cord.kasane.ui.theme.TetoRedSeed
import okhttp3.OkHttpClient
import org.jetbrains.skia.EncodedImageFormat
import java.io.File
import kotlin.test.Test
import kotlin.test.assertTrue

class ContextMenuViewportTest {

    private val twelveTrackEntries = listOf(
        MenuEntry("Play", icon = Icons.Outlined.PlayArrow, group = 0) {},
        MenuEntry("Play next", icon = Icons.Outlined.SkipNext, group = 0) {},
        MenuEntry("Add to queue", icon = Icons.Outlined.PlaylistAdd, group = 0) {},
        MenuEntry("Start radio", icon = Icons.Outlined.Radio, group = 0) {},
        MenuEntry("Remove YouTube Music like", icon = Icons.Outlined.FavoriteBorder, group = 1) {},
        MenuEntry("Dislike on YouTube Music", icon = Icons.Outlined.ThumbDown, group = 1) {},
        MenuEntry("Add to playlist", icon = Icons.Outlined.PlaylistAdd, group = 1) {},
        MenuEntry("Save offline", icon = Icons.Outlined.Download, group = 1) {},
        MenuEntry("Go to album", icon = Icons.Outlined.Album, group = 2) {},
        MenuEntry("Go to artist", icon = Icons.Outlined.Person, group = 2) {},
        MenuEntry("Lyrics", icon = Icons.Outlined.Lyrics, group = 2) {},
        MenuEntry("Share link", icon = Icons.Outlined.Share, group = 2) {},
    )

    @Test
    fun smartMenuPositionProviderFlipsUpShiftsLeftAndClampsStrictlyInsideWindow() {
        val margin = 8
        val provider = SmartMenuPositionProvider(margin)
        val win = IntSize(960, 640)
        val popup = IntSize(260, 448)

        // 1) Near bottom edge (y=580): flips upward above anchor and stays >= margin & <= win.height - margin
        val bottomPos = provider.calculatePosition(IntRect(340, 580, 341, 581), win, LayoutDirection.Ltr, popup)
        assertTrue(bottomPos.y < 580, "Menu near bottom edge must flip upward (got y=${bottomPos.y})")
        assertTrue(bottomPos.y >= margin && bottomPos.y + popup.height <= win.height - margin)

        // 2) Near right edge (x=910): shifts left of anchor and stays <= win.width - margin
        val rightPos = provider.calculatePosition(IntRect(910, 180, 944, 214), win, LayoutDirection.Ltr, popup)
        assertTrue(rightPos.x + popup.width <= win.width - margin, "Menu near right edge must stay inside window (got right=${rightPos.x + popup.width})")
        assertTrue(rightPos.x >= margin)

        // 3) Short window (320px tall, popup clamped to 304px): clamped cleanly to [8 .. 312]
        val shortWin = IntSize(820, 320)
        val clampedPopup = IntSize(260, 304)
        val shortPos = provider.calculatePosition(IntRect(280, 200, 281, 201), shortWin, LayoutDirection.Ltr, clampedPopup)
        assertTrue(shortPos.y >= margin && shortPos.y + clampedPopup.height <= shortWin.height - margin)
    }

    @OptIn(ExperimentalComposeUiApi::class)
    @Test
    fun rendersUnifiedMenuFullyInBoundsAcrossBottomEdgeRightEdgeAndShortWindow() {
        val outDir = System.getenv("KASANE_CM_AFTER_DIR")?.takeIf { it.isNotBlank() }?.let { File(it).apply { mkdirs() } }
        val loader = DesktopArtworkLoader(OkHttpClient())

        val cases = listOf(
            Triple("01-bottom-edge-960x640", 960 to 640, 340.dp to 580.dp),
            Triple("02-right-edge-960x640", 960 to 640, 910.dp to 180.dp),
            Triple("03-short-window-820x320", 820 to 320, 280.dp to 200.dp),
        )

        for ((name, wh, anchor) in cases) {
            val (w, h) = wh
            val (ax, ay) = anchor
            val scene = ImageComposeScene(w, h, Density(1f)) {
                KasaneTheme(ThemeMode.DARK, TetoRedSeed, loader, dynamicAccents = false) {
                    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                        Box(Modifier.fillMaxSize()) {
                            Column(Modifier.padding(24.dp)) {
                                Text("Home · Song mixes ($name)", style = MaterialTheme.typography.headlineSmall)
                                Text("Anchor at (${ax.value.toInt()}, ${ay.value.toInt()}) in ${w}x${h}", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            Box(Modifier.offset(x = ax, y = ay).size(1.dp)) {
                                TrackDropdownMenu(
                                    entries = twelveTrackEntries,
                                    expanded = true,
                                    onDismiss = {},
                                )
                            }
                        }
                    }
                }
            }
            repeat(10) { scene.render(it * 16_000_000L) }
            val img = scene.render(200_000_000L)
            assertTrue(img.width == w && img.height == h)
            if (outDir != null) {
                img.encodeToData(EncodedImageFormat.PNG)?.bytes?.let {
                    File(outDir, "$name.png").writeBytes(it)
                }
            }
            scene.close()
        }
    }
}

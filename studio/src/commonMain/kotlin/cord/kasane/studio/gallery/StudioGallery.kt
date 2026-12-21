package cord.kasane.studio.gallery

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import cord.kasane.studio.brand.StudioArt
import cord.kasane.studio.brand.StudioAvatar
import cord.kasane.studio.brand.StudioMiniPlayer
import cord.kasane.studio.brand.StudioShelfItem
import cord.kasane.studio.brand.StudioState
import cord.kasane.studio.brand.StudioStateMark
import cord.kasane.studio.brand.StudioTrackRow
import cord.kasane.studio.brand.StudioWipeText
import cord.kasane.studio.components.StudioButton
import cord.kasane.studio.components.StudioButtonKind
import cord.kasane.studio.components.StudioChip
import cord.kasane.studio.components.StudioDestination
import cord.kasane.studio.components.StudioEmptyState
import cord.kasane.studio.components.StudioGroup
import cord.kasane.studio.components.StudioIconButton
import cord.kasane.studio.components.StudioKey
import cord.kasane.studio.components.StudioNavigationBar
import cord.kasane.studio.components.StudioPlayButtonPreview
import cord.kasane.studio.components.StudioRow
import cord.kasane.studio.components.StudioSectionHeader
import cord.kasane.studio.components.StudioSegmented
import cord.kasane.studio.components.StudioSlider
import cord.kasane.studio.components.StudioSwitch
import cord.kasane.studio.components.StudioTooltipBubble
import cord.kasane.studio.icons.KasaneIcons
import cord.kasane.studio.theme.Studio
import cord.kasane.studio.theme.StudioAccents
import cord.kasane.studio.theme.StudioInput
import cord.kasane.studio.theme.StudioTheme
import cord.kasane.studio.theme.StudioThemeMode

/** Every Studio component in one column (412 dp wide). Used by the golden-image tests and as the debug component gallery. */
@Composable
fun StudioGallery(mode: StudioThemeMode, rtl: Boolean = false, typeScale: Float = 1f, input: StudioInput = StudioInput.Touch) {
    CompositionLocalProvider(LocalLayoutDirection provides if (rtl) LayoutDirection.Rtl else LayoutDirection.Ltr) {
        StudioTheme(mode, StudioAccents.tetoRed(mode), typeScale, input) {
            val c = Studio.colors
            Column(Modifier.width(412.dp).background(c.ground).padding(bottom = 24.dp)) {
                Section("Colour roles")
                Row(Modifier.padding(horizontal = 20.dp).fillMaxWidth().height(36.dp)) {
                    listOf(c.stage, c.ground, c.raised, c.control, c.track, c.line, c.lineStrong, c.inkFaint, c.inkSecondary, c.inkBody, c.inkPrimary)
                        .forEach { Box(Modifier.weight(1f).fillMaxWidth().height(36.dp).background(it)) }
                }
                Spacer(Modifier.height(8.dp))
                Row(Modifier.padding(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(c.sung, c.fill, c.voice2, c.paper).forEach { Box(Modifier.weight(1f).height(32.dp).background(it)) }
                }
                Section("Type roles")
                Column(Modifier.padding(horizontal = 20.dp)) {
                    Studio.type.names.sortedBy { it }.forEach { BasicText(it, style = Studio.type[it].copy(color = c.inkPrimary), maxLines = 1) }
                }
                Section("Buttons")
                Row(Modifier.padding(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                    StudioButton("Play", {}, kind = StudioButtonKind.Paper, icon = KasaneIcons.Play)
                    StudioButton("Sign in", {}, kind = StudioButtonKind.Red)
                    StudioButton("Radio", {}, icon = KasaneIcons.Radio)
                }
                Spacer(Modifier.height(10.dp))
                Row(Modifier.padding(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    StudioIconButton(KasaneIcons.Search, "Search", {}); StudioIconButton(KasaneIcons.FavoriteFilled, "Like", {}, tint = c.sung); StudioIconButton(KasaneIcons.QueueMusic, "Queue", {}, toggled = true)
                    StudioPlayButtonPreview(playing = true); StudioPlayButtonPreview(playing = false)
                }
                Section("Selection")
                Row(Modifier.padding(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) { StudioChip("Energize", false, {}); StudioChip("Relax", true, {}); StudioChip("Focus", false, {}, icon = KasaneIcons.Waves) }
                Spacer(Modifier.height(10.dp))
                Box(Modifier.padding(horizontal = 20.dp)) { StudioSegmented(listOf("Off", "Gapless", "Crossfade", "Automix", "Smart Mix"), 4, {}) }
                Spacer(Modifier.height(10.dp))
                Row(Modifier.padding(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    StudioSwitch(true, {}); StudioSwitch(false, {}); Box(Modifier.weight(1f)) { StudioSlider(0.6f, {}) }
                }
                Section("Grouped list")
                StudioGroup {
                    StudioRow("Autoplay", summary = "Radio continues after a song or collection") { StudioSwitch(true, null) }
                    StudioRow("Offline Only", summary = "Play saved and cached music, no network", divider = false) { StudioSwitch(false, null) }
                }
                Spacer(Modifier.height(8.dp)); Row(Modifier.padding(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) { StudioKey("Ctrl B"); StudioKey("Ctrl Shift B"); StudioTooltipBubble("Library", "Ctrl 3") }
                Section("State marks and the wipe")
                Row(Modifier.padding(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically) {
                    StudioStateMark(StudioState.Playing, "Playing"); StudioStateMark(StudioState.Saved, "Saved"); StudioStateMark(StudioState.Saving, "Saving", progress = 0.64f)
                    StudioArt(40.dp); StudioAvatar(40.dp)
                }
                Spacer(Modifier.height(8.dp))
                Column(Modifier.padding(horizontal = 20.dp)) {
                    StudioWipeText("Sung 38 %", Studio.type.stage, 0.38f)
                    StudioWipeText("A long lyric line that wraps onto two lines and is never clipped, whatever the language", Studio.type.h2, 0.62f, maxLines = 4)
                }
                Section("Rows and shelves")
                StudioTrackRow("おんしゃ", "Kasane Teto", {}, state = StudioState.Playing, stateLabel = "Playing", fraction = 0.38f, time = "1:24")
                StudioTrackRow("Sunrise In Your Eyes", "Sofiane Pamart", {}, state = StudioState.Saved, stateLabel = "Saved", time = "2:34")
                StudioTrackRow("Donaudampfschifffahrtsgesellschaftskapitän – Live in der Elbphilharmonie", "Die Ärzte & Friends", {}, time = "3:48", match = "live")
                StudioTrackRow("Untitled", "", {}, state = StudioState.Saving, stateLabel = "Saving", fraction = 0.64f, time = "0:42", onMore = {})
                Spacer(Modifier.height(8.dp))
                Row(Modifier.padding(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    StudioShelfItem("Gentle Piano", "Playlist", 120.dp, {}, state = StudioState.Saved, stateLabel = "Saved")
                    StudioShelfItem("Route C", "kuwagataP", 120.dp, {}, state = StudioState.Saving, stateLabel = "Saving", progress = 0.64f)
                }
                Section("Mini-player")
                Box(Modifier.padding(horizontal = 8.dp)) { StudioMiniPlayer("おんしゃ", "Kasane Teto", "1:24", "3:41", 0.38f, true, {}, {}, {}) }
                Section("Navigation")
                val dests = listOf(
                    StudioDestination("home", "Home", KasaneIcons.Home, KasaneIcons.HomeFilled), StudioDestination("search", "Search", KasaneIcons.Search, KasaneIcons.SearchFilled),
                    StudioDestination("library", "Library", KasaneIcons.Library, KasaneIcons.LibraryFilled),
                )
                StudioNavigationBar(dests, "home", {})
                Section("Empty state")
                Box(Modifier.padding(horizontal = 20.dp)) {
                    StudioEmptyState(KasaneIcons.Lyrics, "No lyrics for this song", "Playback is not affected.") { StudioButton("Search other sources", {}, icon = KasaneIcons.Search) }
                }
            }
        }
    }
}

@Composable
private fun Section(title: String) = StudioSectionHeader(title, pad = 20.dp, height = 40.dp)

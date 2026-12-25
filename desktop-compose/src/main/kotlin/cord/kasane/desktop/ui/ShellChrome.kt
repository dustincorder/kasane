package cord.kasane.desktop.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredWidth
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.isSecondaryPressed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import cord.kasane.studio.components.StudioDestination
import cord.kasane.studio.components.StudioDivider
import cord.kasane.studio.components.StudioIconButton
import cord.kasane.studio.components.StudioMenu
import cord.kasane.studio.components.StudioMenuEntry
import cord.kasane.studio.components.StudioSidebarItem
import cord.kasane.studio.components.StudioTooltipBox
import cord.kasane.studio.icons.KasaneIcons
import cord.kasane.studio.layout.SidebarMode
import cord.kasane.studio.layout.SidebarPref
import cord.kasane.studio.theme.Studio

internal val ShellTopBarHeight = 48.dp

/**
 * The window toolbar: the sidebar toggle at the left, the Now Playing toggle at the right. Both are real buttons with labels,
 * tooltips (label and shortcut) and an exposed state; right-click on the sidebar toggle opens the three-state menu.
 */
@Composable
internal fun ShellTopBar(
    sidebarPref: SidebarPref,
    sidebarMode: SidebarMode,
    showSidebarToggle: Boolean,
    onToggleSidebar: () -> Unit,
    onSelectSidebar: (SidebarPref) -> Unit,
    onResetLayout: () -> Unit,
    panelVisible: Boolean,
    canTogglePanel: Boolean,
    onTogglePanel: () -> Unit,
    modifier: Modifier = Modifier,
    search: (@Composable () -> Unit)? = null,
) {
    val c = Studio.colors
    var menu by remember { mutableStateOf(false) }
    Column(modifier.fillMaxWidth().background(c.ground)) {
        Row(Modifier.fillMaxWidth().height(ShellTopBarHeight - 1.dp).padding(horizontal = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            if (showSidebarToggle) {
                val label = when (sidebarMode) { SidebarMode.Expanded -> "Collapse sidebar"; SidebarMode.Compact -> "Expand sidebar"; SidebarMode.Hidden -> "Show sidebar" }
                Box(
                    Modifier.pointerInput(Unit) {
                        awaitPointerEventScope {
                            while (true) {
                                val e = awaitPointerEvent(PointerEventPass.Initial)
                                if (e.type == PointerEventType.Press && e.buttons.isSecondaryPressed) { menu = true; e.changes.forEach { it.consume() } }
                            }
                        }
                    }.semantics { stateDescription = sidebarMode.name.lowercase() },
                ) {
                    StudioTooltipBox(label, key = "Ctrl B", below = true) {
                        StudioIconButton(KasaneIcons.PanelLeft, label, onToggleSidebar, hit = 32.dp, glyph = 20.dp, tint = c.inkSecondary, toggled = sidebarMode != SidebarMode.Hidden)
                    }
                    if (menu) StudioMenu(
                        listOf(
                            StudioMenuEntry("Expanded sidebar", { onSelectSidebar(SidebarPref.Expanded) }, checked = sidebarPref == SidebarPref.Expanded),
                            StudioMenuEntry("Icons only", { onSelectSidebar(SidebarPref.Compact) }, checked = sidebarPref == SidebarPref.Compact),
                            StudioMenuEntry("Hidden", { onSelectSidebar(SidebarPref.Hidden) }, key = "Ctrl Shift B", checked = sidebarPref == SidebarPref.Hidden),
                            StudioMenuEntry("Reset layout", onResetLayout),
                        ),
                        onDismiss = { menu = false },
                    )
                }
            }
            Box(Modifier.weight(1f).padding(horizontal = 16.dp), contentAlignment = Alignment.Center) {
                search?.invoke()
            }
            if (canTogglePanel) {
                val label = if (panelVisible) "Hide Now Playing" else "Show Now Playing"
                Box(Modifier.semantics { stateDescription = if (panelVisible) "shown" else "hidden" }) {
                    StudioTooltipBox(label, key = "Ctrl J", below = true) {
                        StudioIconButton(KasaneIcons.PanelRight, label, onTogglePanel, hit = 32.dp, glyph = 20.dp, tint = c.inkSecondary, toggled = panelVisible)
                    }
                }
            }
        }
        StudioDivider()
    }
}

/**
 * The navigation sidebar in its drawn mode. It is laid out at its target width and clipped by the animated container, so text
 * never reflows while the width changes. [profile] sits at the top, [footer] (Settings) at the bottom.
 */
@Composable
internal fun ShellSidebar(
    mode: SidebarMode,
    targetWidth: Dp,
    destinations: List<StudioDestination>,
    selected: String?,
    onSelect: (String) -> Unit,
    profile: @Composable () -> Unit,
    playlists: @Composable () -> Unit,
    footer: StudioDestination,
    footerSelected: Boolean,
    onFooter: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val c = Studio.colors
    val compact = mode == SidebarMode.Compact
    Box(modifier.fillMaxHeight().background(c.ground)) {
        Column(Modifier.requiredWidth(targetWidth).fillMaxHeight().padding(horizontal = if (compact) 10.dp else 12.dp, vertical = 8.dp), horizontalAlignment = if (compact) Alignment.CenterHorizontally else Alignment.Start) {
            Box(Modifier.fillMaxWidth(), contentAlignment = if (compact) Alignment.Center else Alignment.CenterStart) { profile() }
            Spacer(Modifier.height(8.dp))
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(2.dp), horizontalAlignment = if (compact) Alignment.CenterHorizontally else Alignment.Start) {
                destinations.forEach { d -> StudioSidebarItem(d, selected == d.key, compact, { onSelect(d.key) }) }
                if (!compact) playlists()
            }
            StudioDivider(Modifier.padding(vertical = 6.dp))
            StudioSidebarItem(footer, footerSelected, compact, onFooter)
        }
    }
}

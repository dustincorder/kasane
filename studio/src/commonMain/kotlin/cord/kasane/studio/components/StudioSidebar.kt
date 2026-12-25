package cord.kasane.studio.components

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import cord.kasane.studio.theme.Studio

/**
 * Sidebar destination. Expanded: icon, label and the shortcut cap. Compact: the icon alone, with a tooltip (label and shortcut)
 * on hover or keyboard focus. Selection is a control fill and primary ink, never the accent.
 */
@Composable
fun StudioSidebarItem(
    destination: StudioDestination,
    selected: Boolean,
    compact: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    shortcut: String? = null,
    leading: (@Composable () -> Unit)? = null,
) {
    val c = Studio.colors
    val shape = RoundedCornerShape(10.dp)
    val tint = if (selected) c.inkPrimary else c.inkSecondary
    val item = Modifier.height(40.dp).studioInteractive(null, shape, Modifier, role = Role.Tab, hoverFill = c.control, restFill = if (selected) c.control else androidx.compose.ui.graphics.Color.Transparent)
        .selectable(selected = selected, interactionSource = null, indication = null, role = Role.Tab, onClick = onClick)
    val body: @Composable () -> Unit = {
        if (compact) {
            Box(item.width(44.dp).semantics { contentDescription = destination.label }, contentAlignment = Alignment.Center) {
                if (leading != null) leading() else StudioIcon(if (selected) destination.selected else destination.idle, tint, 20.dp)
            }
        } else {
            Row(item.fillMaxWidth().padding(horizontal = if (leading != null) 8.dp else 12.dp), verticalAlignment = Alignment.CenterVertically) {
                if (leading != null) leading() else StudioIcon(if (selected) destination.selected else destination.idle, tint, 20.dp)
                Spacer(Modifier.width(if (leading != null) 10.dp else 12.dp))
                BasicText(destination.label, Modifier.weight(1f), style = Studio.type.title.copy(color = if (selected) c.inkPrimary else c.inkBody), maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (shortcut != null) StudioKey(shortcut)
            }
        }
    }
    Box(modifier) {
        if (compact) StudioTooltipBox(destination.label, key = shortcut) { body() } else body()
    }
}

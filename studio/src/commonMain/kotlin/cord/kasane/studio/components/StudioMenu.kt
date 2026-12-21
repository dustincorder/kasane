package cord.kasane.studio.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import cord.kasane.studio.icons.KasaneIcons
import cord.kasane.studio.theme.Studio
import cord.kasane.studio.theme.StudioShapes

/** One row of a [StudioMenu]. [checked] marks the current choice of a radio-like group. */
data class StudioMenuEntry(val label: String, val onClick: () -> Unit, val key: String? = null, val checked: Boolean = false, val enabled: Boolean = true)

/**
 * A raised menu opened at the anchor's lower-left corner. Closes on outside click and on Esc ([onDismiss]); rows are
 * real buttons with keyboard focus. Hairline border, no shadow.
 */
@Composable
fun StudioMenu(entries: List<StudioMenuEntry>, onDismiss: () -> Unit, modifier: Modifier = Modifier, offset: androidx.compose.ui.unit.IntOffset = androidx.compose.ui.unit.IntOffset.Zero) {
    val c = Studio.colors
    Popup(offset = offset, onDismissRequest = onDismiss, properties = PopupProperties(focusable = true)) {
        Column(
            modifier.widthIn(min = 220.dp).clip(RoundedCornerShape(StudioShapes.menu)).background(c.raised)
                .border(1.dp, c.lineStrong, RoundedCornerShape(StudioShapes.menu)).padding(6.dp),
        ) {
            entries.forEach { e ->
                Row(
                    Modifier.fillMaxWidth().heightIn(min = 36.dp).studioInteractive({ e.onClick(); onDismiss() }, RoundedCornerShape(8.dp), Modifier, e.enabled, Role.Button, hoverFill = c.control)
                        .padding(horizontal = 10.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (e.checked) StudioIcon(KasaneIcons.Check, c.inkPrimary, 16.dp) else Spacer(Modifier.width(16.dp))
                    Spacer(Modifier.width(10.dp))
                    BasicText(e.label, Modifier.weight(1f), style = Studio.type.label.copy(color = c.inkPrimary), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (e.key != null) { Spacer(Modifier.width(12.dp)); StudioKey(e.key) }
                }
            }
        }
    }
}

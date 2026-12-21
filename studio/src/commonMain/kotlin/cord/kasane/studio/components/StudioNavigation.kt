package cord.kasane.studio.components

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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import cord.kasane.studio.theme.Studio

/** A navigation destination: label, idle (outline) and selected (filled) glyphs. */
data class StudioDestination(val key: String, val label: String, val idle: ImageVector, val selected: ImageVector)

/** Phone bottom bar: the selected destination gets the filled glyph, primary ink and a short accent tick above the icon. */
@Composable
fun StudioNavigationBar(destinations: List<StudioDestination>, selected: String, onSelect: (String) -> Unit, modifier: Modifier = Modifier, bottomInset: Dp = 0.dp) {
    val c = Studio.colors
    Column(modifier.fillMaxWidth().background(c.ground)) {
        StudioDivider()
        Row(Modifier.fillMaxWidth().height(64.dp)) {
            destinations.forEach { d ->
                val on = d.key == selected
                Column(
                    Modifier.weight(1f).fillMaxHeight().selectable(selected = on, interactionSource = null, indication = null, enabled = true, role = Role.Tab, onClick = { onSelect(d.key) }),
                    horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center,
                ) {
                    Box(Modifier.width(18.dp).height(3.dp).background(if (on) c.fill else Color.Transparent, CircleShape))
                    Spacer(Modifier.height(5.dp))
                    StudioIcon(if (on) d.selected else d.idle, if (on) c.inkPrimary else c.inkSecondary, 24.dp)
                    Spacer(Modifier.height(3.dp))
                    BasicText(d.label, style = Studio.type.tiny.copy(color = if (on) c.inkPrimary else c.inkSecondary), maxLines = 1)
                }
            }
        }
        Spacer(Modifier.height(bottomInset))
    }
}

/**
 * Navigation rail (tablet, landscape phone, narrow desktop): icon over optional label, a 3 dp accent spine on the leading
 * edge of the selected item. [footer] holds Settings or the account button.
 */
@Composable
fun StudioRail(
    destinations: List<StudioDestination>,
    selected: String,
    onSelect: (String) -> Unit,
    modifier: Modifier = Modifier,
    width: Dp = 80.dp,
    labels: Boolean = true,
    itemHeight: Dp = 64.dp,
    header: @Composable () -> Unit = {},
    footer: @Composable () -> Unit = {},
) {
    val c = Studio.colors
    Column(modifier.width(width).fillMaxHeight().background(c.ground).padding(vertical = 12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        header()
        Spacer(Modifier.height(18.dp))
        destinations.forEach { d ->
            val on = d.key == selected
            Box(Modifier.fillMaxWidth().height(itemHeight).selectable(selected = on, interactionSource = null, indication = null, enabled = true, role = Role.Tab, onClick = { onSelect(d.key) })) {
                Box(Modifier.align(Alignment.CenterStart).width(3.dp).height(28.dp).background(if (on) c.fill else Color.Transparent, RoundedCornerShape(topEnd = 3.dp, bottomEnd = 3.dp)))
                Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                    StudioIcon(if (on) d.selected else d.idle, if (on) c.inkPrimary else c.inkSecondary, 24.dp)
                    if (labels) { Spacer(Modifier.height(4.dp)); BasicText(d.label, style = Studio.type.tiny.copy(color = if (on) c.inkPrimary else c.inkSecondary), maxLines = 1) }
                }
            }
        }
        Spacer(Modifier.weight(1f))
        footer()
    }
}

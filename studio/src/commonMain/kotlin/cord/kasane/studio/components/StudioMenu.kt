package cord.kasane.studio.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupPositionProvider
import androidx.compose.ui.window.PopupProperties
import cord.kasane.studio.icons.KasaneIcons
import cord.kasane.studio.theme.Studio
import cord.kasane.studio.theme.StudioInput
import cord.kasane.studio.theme.StudioShapes

/** One row of a [StudioMenu]. [checked] marks the current choice of a radio-like group. */
data class StudioMenuEntry(
    val label: String,
    val onClick: () -> Unit,
    val key: String? = null,
    val checked: Boolean = false,
    val enabled: Boolean = true,
    val icon: ImageVector? = null,
)

/** Anchored commands. A header can identify the account or item these commands act on. */
@Composable
fun StudioMenu(
    entries: List<StudioMenuEntry>,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    offset: IntOffset = IntOffset.Zero,
    header: (@Composable ColumnScope.() -> Unit)? = null,
) {
    val c = Studio.colors
    val hasIcons = entries.any { it.icon != null || it.checked }
    val rowHeight = if (Studio.metrics.input == StudioInput.Touch) 48.dp else 36.dp
    StudioPopover(onDismiss, modifier, offset) {
        header?.invoke(this)
        entries.forEach { entry ->
            val ink = if (entry.enabled) c.inkPrimary else c.inkSecondary.copy(alpha = 0.6f)
            Row(
                Modifier.fillMaxWidth().heightIn(min = rowHeight)
                    .studioInteractive(
                        { onDismiss(); entry.onClick() }, StudioShapes.round8, Modifier, entry.enabled,
                        Role.Button, hoverFill = c.control,
                    )
                    .padding(horizontal = 10.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (hasIcons) {
                    val icon = if (entry.checked) KasaneIcons.Check else entry.icon
                    if (icon != null) StudioIcon(icon, ink, 16.dp) else Spacer(Modifier.width(16.dp))
                    Spacer(Modifier.width(10.dp))
                }
                StudioText(entry.label, Modifier.weight(1f), Studio.type.label, ink, maxLines = 1)
                if (entry.key != null) {
                    Spacer(Modifier.width(12.dp))
                    StudioKey(entry.key)
                }
            }
        }
    }
}

/** Anchored panel for interactive content such as the desktop device picker and its volume controls. */
@Composable
fun StudioPopover(
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    offset: IntOffset = IntOffset.Zero,
    content: @Composable ColumnScope.() -> Unit,
) {
    val colors = Studio.colors
    val margin = with(LocalDensity.current) { 8.dp.roundToPx() }
    val placement = remember(offset, margin) { PopoverPosition(offset, margin) }
    Popup(placement, onDismiss, PopupProperties(focusable = true)) {
        Column(
            modifier.widthIn(min = 220.dp, max = 320.dp)
                .studioSurface(colors.raised, RoundedCornerShape(StudioShapes.menu), BorderStroke(1.dp, colors.lineStrong))
                .padding(6.dp).verticalScroll(rememberScrollState()),
            content = content,
        )
    }
}

private class PopoverPosition(private val offset: IntOffset, private val margin: Int) : PopupPositionProvider {
    override fun calculatePosition(
        anchorBounds: IntRect,
        windowSize: IntSize,
        layoutDirection: LayoutDirection,
        popupContentSize: IntSize,
    ): IntOffset {
        val ltr = layoutDirection == LayoutDirection.Ltr
        val x = if (ltr) anchorBounds.left + offset.x else anchorBounds.right - popupContentSize.width - offset.x
        val below = anchorBounds.bottom + offset.y
        val above = anchorBounds.top - popupContentSize.height - offset.y
        val maxY = (windowSize.height - popupContentSize.height - margin).coerceAtLeast(margin)
        val maxX = (windowSize.width - popupContentSize.width - margin).coerceAtLeast(margin)
        val y = if (below <= maxY || above < margin) below else above
        return IntOffset(x.coerceIn(margin, maxX), y.coerceIn(margin, maxY))
    }
}

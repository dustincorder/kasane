package cord.kasane.studio.components

import androidx.compose.foundation.background
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupPositionProvider
import cord.kasane.studio.theme.Studio
import kotlinx.coroutines.delay

/** Tooltip bubble: label and optional shortcut cap. Inverted ink so it never looks like content. */
@Composable
fun StudioTooltipBubble(label: String, key: String? = null, modifier: Modifier = Modifier) {
    val c = Studio.colors
    Row(modifier.clip(RoundedCornerShape(8.dp)).background(c.inkPrimary).padding(horizontal = 10.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        BasicText(label, style = Studio.type.label.copy(color = c.ground), maxLines = 1)
        if (key != null) {
            Spacer(Modifier.width(8.dp))
            Box(Modifier.clip(RoundedCornerShape(4.dp)).background(c.ground.copy(alpha = 0.18f)).padding(horizontal = 5.dp, vertical = 1.dp)) {
                BasicText(key, style = Studio.type.code.copy(color = c.control), maxLines = 1)
            }
        }
    }
}

/** Places the tooltip to the right of the anchor, vertically centred, clamped inside the window. */
private object SideOfAnchor : PopupPositionProvider {
    override fun calculatePosition(anchorBounds: IntRect, windowSize: IntSize, layoutDirection: LayoutDirection, popupContentSize: IntSize): IntOffset {
        val gap = 8
        val rtl = layoutDirection == LayoutDirection.Rtl
        val x = if (rtl) anchorBounds.left - gap - popupContentSize.width else anchorBounds.right + gap
        val y = anchorBounds.center.y - popupContentSize.height / 2
        return IntOffset(x.coerceIn(0, (windowSize.width - popupContentSize.width).coerceAtLeast(0)), y.coerceIn(0, (windowSize.height - popupContentSize.height).coerceAtLeast(0)))
    }
}

/** Places the tooltip below the anchor, horizontally centred, clamped inside the window (toolbar buttons). */
private object BelowAnchor : PopupPositionProvider {
    override fun calculatePosition(anchorBounds: IntRect, windowSize: IntSize, layoutDirection: LayoutDirection, popupContentSize: IntSize): IntOffset {
        val x = anchorBounds.center.x - popupContentSize.width / 2
        val y = anchorBounds.bottom + 6
        return IntOffset(x.coerceIn(0, (windowSize.width - popupContentSize.width).coerceAtLeast(0)), y.coerceIn(0, (windowSize.height - popupContentSize.height).coerceAtLeast(0)))
    }
}

/**
 * Shows [label] (and [key]) beside this element after [delayMs] of hover or on keyboard focus (docs/design-system.md §10).
 * Only for pointer and keyboard input; on touch and remote it does nothing.
 */
@Composable
fun StudioTooltipBox(label: String, modifier: Modifier = Modifier, key: String? = null, delayMs: Long = 500, below: Boolean = false, content: @Composable () -> Unit) {
    val source = remember { MutableInteractionSource() }
    val hovered by source.collectIsHoveredAsState()
    var focused by remember { mutableStateOf(false) }
    var pointerFocused by remember { mutableStateOf(false) }
    var clickedWhileHovered by remember { mutableStateOf(false) }
    if (!focused && pointerFocused) pointerFocused = false
    val keyboardFocused = focused && !pointerFocused
    var show by remember { mutableStateOf(false) }
    val enabledInput = Studio.metrics.input == cord.kasane.studio.theme.StudioInput.Pointer
    LaunchedEffect(hovered, keyboardFocused, clickedWhileHovered, enabledInput) {
        val wantHover = hovered && !clickedWhileHovered
        if (enabledInput && (wantHover || keyboardFocused)) {
            if (keyboardFocused && !wantHover) show = true else { delay(delayMs); show = true }
        } else {
            show = false
        }
    }
    Box(
        modifier
            .hoverable(source)
            .onFocusChanged { focused = it.hasFocus }
            .pointerInput(Unit) {
                awaitPointerEventScope {
                    while (true) {
                        val e = awaitPointerEvent(PointerEventPass.Initial)
                        when (e.type) {
                            PointerEventType.Press -> {
                                pointerFocused = true
                                clickedWhileHovered = true
                                show = false
                            }
                            PointerEventType.Exit -> clickedWhileHovered = false
                            else -> Unit
                        }
                    }
                }
            },
    ) {
        content()
        if (show) Popup(popupPositionProvider = if (below) BelowAnchor else SideOfAnchor) { StudioTooltipBubble(label, key) }
    }
}

package cord.kasane.studio.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.isSecondaryPressed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.focusable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import cord.kasane.studio.theme.Studio
import cord.kasane.studio.theme.StudioInput
import cord.kasane.studio.theme.StudioMotion

/**
 * The one interaction wrapper of Studio: clickable + hover + keyboard focus ring + press compression + hover fill.
 * Material ripple is not used; state is a fill change and a 2 % compression (docs/design-system.md §9, §12).
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun Modifier.studioInteractive(
    onClick: (() -> Unit)?,
    shape: Shape,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    role: Role? = Role.Button,
    label: String? = null,
    hoverFill: Color? = null,
    restFill: Color = Color.Transparent,
    interaction: MutableInteractionSource = remember { MutableInteractionSource() },
    /** Touch long-press (opens the item menu). */
    onLongClick: (() -> Unit)? = null,
    /** Mouse right-click (opens the item menu). */
    onSecondaryClick: (() -> Unit)? = null,
): Modifier {
    val colors = Studio.colors
    val input = Studio.metrics.input
    val reduce = Studio.reduceMotion
    val hovered by interaction.collectIsHoveredAsState()
    val pressed by interaction.collectIsPressedAsState()
    val focused by interaction.collectIsFocusedAsState()
    var pointerFocused by remember { mutableStateOf(false) }
    if (!focused && pointerFocused) pointerFocused = false
    val scale by animateFloatAsState(if (pressed && enabled) 1f - StudioMotion.PRESS_COMPRESSION else 1f, StudioMotion.effects(reduce), label = "press")
    val fill by animateColorAsState(
        if (enabled && (hovered || pressed) && hoverFill != null) hoverFill else restFill, StudioMotion.effects(reduce), label = "hoverFill",
    )
    val showRing = focused && enabled && input != StudioInput.Touch && (input == StudioInput.Remote || !pointerFocused)
    return this
        .graphicsLayer { scaleX = scale; scaleY = scale; alpha = if (enabled) 1f else 0.38f }
        .background(fill, shape)
        .then(if (showRing) Modifier.border(Studio.metrics.focusRing, if (input == StudioInput.Remote) colors.paper else colors.inkPrimary, shape) else Modifier)
        .then(if (label != null) Modifier.semantics { contentDescription = label } else Modifier)
        .hoverable(interaction, enabled)
        .then(
            if (input == StudioInput.Pointer || onSecondaryClick != null) Modifier.pointerInput(input, onSecondaryClick) {
                awaitPointerEventScope {
                    while (true) {
                        val e = awaitPointerEvent(PointerEventPass.Initial)
                        if (e.type == PointerEventType.Press) {
                            if (input == StudioInput.Pointer) pointerFocused = true
                            if (e.buttons.isSecondaryPressed) onSecondaryClick?.invoke()
                        }
                    }
                }
            } else Modifier,
        )
        .then(
            when {
                onClick != null && onLongClick != null -> Modifier.combinedClickable(interactionSource = interaction, indication = null, enabled = enabled, role = role, onClick = onClick, onLongClick = onLongClick)
                onClick != null -> Modifier.clickable(interactionSource = interaction, indication = null, enabled = enabled, role = role, onClick = onClick)
                else -> Modifier.focusable(enabled, interaction)
            },
        )
        .then(modifier)
}

/** A filled, clipped, optionally outlined region: the plain container every card, banner and panel is built from. */
fun Modifier.studioSurface(color: androidx.compose.ui.graphics.Color, shape: androidx.compose.ui.graphics.Shape = androidx.compose.ui.graphics.RectangleShape, border: androidx.compose.foundation.BorderStroke? = null): Modifier =
    this.then(if (border != null) Modifier.border(border, shape) else Modifier).clip(shape).background(color, shape).pointerInput(Unit) {}

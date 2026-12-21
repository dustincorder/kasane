package cord.kasane.studio.components

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupPositionProvider
import androidx.compose.ui.window.PopupProperties
import cord.kasane.studio.components.studioInteractive
import cord.kasane.studio.theme.Studio
import kotlinx.coroutines.launch

/**
 * Modal bottom sheet in a dialog window: scrim, rounded top, drag handle, drag down to dismiss, Back and outside tap dismiss. The sheet
 * height follows its content up to 92 % of the window and the navigation bar inset is added below the content.
 */
@Composable
fun StudioSheet(
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    maxWidth: Dp = 640.dp,
    containerColor: Color = Studio.colors.raised,
    content: @Composable ColumnScope.() -> Unit,
) {
    val c = Studio.colors
    val scope = rememberCoroutineScope()
    val rise = remember { Animatable(1f) }
    val shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp)
    LaunchedEffect(Unit) { rise.animateTo(0f, cord.kasane.studio.theme.StudioMotion.spatial()) }
    Dialog(onDismiss, DialogProperties(usePlatformDefaultWidth = false)) {
        BoxWithConstraints(Modifier.fillMaxSize().background(c.scrim.copy(alpha = c.scrim.alpha * (1f - rise.value))).clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = onDismiss)) {
            val density = LocalDensity.current
            val maxH = maxHeight * 0.92f
            var drag by remember { mutableStateOf(0f) }
            Column(
                modifier.align(Alignment.BottomCenter).widthIn(max = maxWidth).fillMaxWidth().heightIn(max = maxH)
                    .graphicsLayer { translationY = drag.coerceAtLeast(0f) + rise.value * size.height }
                    .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = {})
                    .clip(shape).background(containerColor, shape)
                    .draggable(rememberDraggableState { drag = (drag + it).coerceAtLeast(0f) }, Orientation.Vertical, onDragStopped = { v ->
                        if (drag > with(density) { 96.dp.toPx() } || v > 1400f) onDismiss() else scope.launch { androidx.compose.animation.core.animate(drag, 0f) { x, _ -> drag = x } }
                    }),
            ) {
                Box(Modifier.fillMaxWidth().padding(vertical = 10.dp), contentAlignment = Alignment.Center) {
                    Box(Modifier.size(width = 36.dp, height = 4.dp).background(c.lineStrong, RoundedCornerShape(2.dp)))
                }
                Column(Modifier.weight(1f, fill = false).windowInsetsPadding(WindowInsets.navigationBars), content = content)
            }
        }
    }
}

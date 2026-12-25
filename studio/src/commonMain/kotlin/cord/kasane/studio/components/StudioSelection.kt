package cord.kasane.studio.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import cord.kasane.studio.theme.Studio
import cord.kasane.studio.theme.StudioMotion
import cord.kasane.studio.theme.StudioShapes

/** Capsule chip; selected = inverted ink fill. Visual height is [height], the hit area grows to the input minimum. */
@Composable
fun StudioChip(
    text: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    enabled: Boolean = true,
    height: Dp = Studio.metrics.chipHeight,
) {
    val c = Studio.colors
    val bg = if (selected) c.inkPrimary else c.control
    val fg = if (selected) c.ground else c.inkBody
    Row(
        Modifier.height(height).studioInteractive(null, StudioShapes.capsule, Modifier, enabled, Role.Button, hoverFill = if (selected) c.inkPrimary else c.track, restFill = bg)
            .selectable(selected = selected, interactionSource = null, indication = null, enabled = enabled, role = Role.Tab, onClick = onClick).then(modifier).padding(horizontal = height * 0.42f),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) { StudioIcon(icon, fg, 16.dp); Spacer(Modifier.width(6.dp)) }
        BasicText(text, style = Studio.type.label.copy(color = fg), maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** Segmented control: [options] with one selected. Uses a smaller label role when there are more than four options. */
@Composable
fun StudioSegmented(
    options: List<String>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
    height: Dp = 40.dp,
) {
    val c = Studio.colors
    val shape = RoundedCornerShape(StudioShapes.segmented)
    Row(modifier.fillMaxWidth().height(height).clip(shape).background(c.control).padding(3.dp)) {
        options.forEachIndexed { i, o ->
            val on = i == selectedIndex
            val label = if (options.size > 4) Studio.type.tiny.copy(fontSize = Studio.type.tiny.fontSize * 1.1f) else Studio.type.label
            Box(
                Modifier.weight(1f).fillMaxHeight().clip(RoundedCornerShape(9.dp)).background(if (on) c.inkPrimary else Color.Transparent)
                    .selectable(selected = on, interactionSource = null, indication = null, enabled = true, role = Role.RadioButton, onClick = { onSelect(i) }),
                contentAlignment = Alignment.Center,
            ) { BasicText(o, style = label.copy(color = if (on) c.ground else c.inkBody), maxLines = 1, overflow = TextOverflow.Ellipsis) }
        }
    }
}

/** Switch: 50 × 30 dp, accent-filled when on. The caller makes the whole row toggleable for a large target. */
@Composable
fun StudioSwitch(checked: Boolean, onCheckedChange: ((Boolean) -> Unit)?, modifier: Modifier = Modifier, enabled: Boolean = true, label: String? = null) {
    val c = Studio.colors
    val reduce = Studio.reduceMotion
    val thumbX by animateDpAsState(if (checked) 20.dp else 0.dp, StudioMotion.spatial(reduce), label = "thumb")
    val track by animateColorAsState(if (checked) c.fill else c.track, StudioMotion.effects(reduce), label = "track")
    Box(
        modifier.size(width = 50.dp, height = 30.dp).clip(CircleShape).background(track)
            .then(if (onCheckedChange != null) Modifier.toggleable(value = checked, interactionSource = null, indication = null, enabled = enabled, role = Role.Switch, onValueChange = onCheckedChange) else Modifier)
            .then(if (label != null) Modifier.semantics { contentDescription = label } else Modifier)
            .padding(4.dp),
    ) { Box(Modifier.offset(x = thumbX).size(22.dp).clip(CircleShape).background(if (checked) Color.White else c.inkSecondary)) }
}

/**
 * Seek / value slider. [fraction] in 0..1; [onChange] is called while dragging, [onChangeFinished] on release. The thumb is
 * shown on touch and drag, and on hover or focus through [showThumb]. Exposes range semantics for assistive technology.
 */
@Composable
fun StudioSlider(
    fraction: Float,
    onChange: (Float) -> Unit,
    modifier: Modifier = Modifier,
    onChangeFinished: () -> Unit = {},
    color: Color = Studio.colors.sung,
    label: String? = null,
    enabled: Boolean = true,
    showThumb: Boolean = true,
    trackHeight: Dp = 4.dp,
    hit: Dp = 24.dp,
    trackColor: Color = Studio.colors.track,
) {
    val c = Studio.colors
    val latest by rememberUpdatedState(onChange)
    val done by rememberUpdatedState(onChangeFinished)
    val currentShowThumb by rememberUpdatedState(showThumb)
    val currentTrackHeight by rememberUpdatedState(trackHeight)
    Canvas(
        modifier.fillMaxWidth().height(hit)
            .semantics {
                if (label != null) contentDescription = label
                progressBarRangeInfo = ProgressBarRangeInfo(fraction.coerceIn(0f, 1f), 0f..1f)
                if (enabled) setProgress { v -> latest(v.coerceIn(0f, 1f)); true }
            }
            .pointerInput(enabled) {
                if (!enabled) return@pointerInput
                detectTapGestures { p ->
                    val inset = if (currentShowThumb) (currentTrackHeight * 1.9f).toPx() else 0f
                    val usable = (size.width - inset * 2f).coerceAtLeast(1f)
                    latest(((p.x - inset) / usable).coerceIn(0f, 1f)); done()
                }
            }
            .pointerInput(enabled) {
                if (!enabled) return@pointerInput
                fun fractionAt(x: Float): Float {
                    val inset = if (currentShowThumb) (currentTrackHeight * 1.9f).toPx() else 0f
                    val usable = (size.width - inset * 2f).coerceAtLeast(1f)
                    return ((x - inset) / usable).coerceIn(0f, 1f)
                }
                detectDragGestures(
                    onDragStart = { p -> latest(fractionAt(p.x)) },
                    onDragEnd = { done() },
                    onDragCancel = { done() },
                ) { change, _ ->
                    change.consume()
                    latest(fractionAt(change.position.x))
                }
            },
    ) {
        val y = size.height / 2; val h = trackHeight.toPx(); val f = fraction.coerceIn(0f, 1f)
        val thumbR = (trackHeight * 1.9f).toPx()
        val inset = if (showThumb) thumbR else 0f
        val usable = (size.width - inset * 2f).coerceAtLeast(1f)
        val cx = inset + usable * f
        drawRoundRect(trackColor, Offset(inset, y - h / 2), Size(usable, h), CornerRadius(h / 2))
        drawRoundRect(color, Offset(inset, y - h / 2), Size(usable * f, h), CornerRadius(h / 2))
        if (showThumb) drawCircle(c.inkPrimary, thumbR, Offset(cx, y))
    }
}

/** A radio mark. Apply selectable semantics and the hit target to the enclosing labelled option. */
@Composable
fun StudioRadio(selected: Boolean, modifier: Modifier = Modifier) {
    val colors = Studio.colors
    Box(
        modifier.size(20.dp).border(2.dp, if (selected) colors.fill else colors.lineStrong, CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        if (selected) Box(Modifier.size(10.dp).background(colors.fill, CircleShape))
    }
}

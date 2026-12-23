package cord.kasane.studio.components

import androidx.compose.runtime.mutableStateOf

import androidx.compose.ui.focus.onFocusChanged

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import cord.kasane.studio.brand.StudioSpinner
import cord.kasane.studio.icons.KasaneIcons
import cord.kasane.studio.theme.Studio
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/**
 * Pull-to-refresh for touch input: dragging a list that is already at its top shows a spinner; releasing past the threshold
 * calls [onRefresh]. [refreshing] keeps the spinner visible while the owner loads. Pointer and remote input use a refresh button.
 */
@Composable
fun StudioPullToRefresh(refreshing: Boolean, onRefresh: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true, content: @Composable () -> Unit) {
    val threshold = 72f
    var pull by remember { mutableFloatStateOf(0f) }
    val settle = remember { Animatable(0f) }
    val scope = rememberCoroutineScope()
    val latestRefresh by rememberUpdatedState(onRefresh)
    val latestRefreshing by rememberUpdatedState(refreshing)
    val density = androidx.compose.ui.platform.LocalDensity.current.density
    val connection = remember(enabled) {
        object : NestedScrollConnection {
            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                if (!enabled || source != NestedScrollSource.UserInput || pull <= 0f || available.y >= 0f) return Offset.Zero
                val used = maxOf(available.y, -pull); pull += used; return Offset(0f, used)
            }
            override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
                if (!enabled || source != NestedScrollSource.UserInput || available.y <= 0f || latestRefreshing) return Offset.Zero
                pull = (pull + available.y * 0.5f / density).coerceAtMost(threshold * 1.6f); return Offset(0f, available.y)
            }
            override suspend fun onPreFling(available: Velocity): Velocity {
                if (pull >= threshold && !latestRefreshing) latestRefresh()
                if (pull > 0f) { settle.snapTo(pull); pull = 0f; scope.launch { settle.animateTo(0f) } }
                return Velocity.Zero
            }
        }
    }
    val shown = if (pull > 0f) pull else settle.value
    val c = Studio.colors
    Box(modifier.nestedScroll(connection)) {
        content()
        // A cache refresh can start without a gesture. Leave the header actions unobstructed.
        if (refreshing && shown <= 4f) {
            StudioProgressBar(null, Modifier.align(Alignment.TopCenter).fillMaxWidth().height(2.dp))
        } else if (shown > 4f) {
            val y = shown
            Box(
                Modifier.align(Alignment.TopCenter).offset { androidx.compose.ui.unit.IntOffset(0, ((y - 36f) * density).roundToInt()) }
                    .size(36.dp).background(c.raised, CircleShape).border(1.dp, c.lineStrong, CircleShape)
                    .graphicsLayer { alpha = if (refreshing) 1f else (shown / threshold).coerceIn(0f, 1f) },
                contentAlignment = Alignment.Center,
            ) { StudioSpinner(c.inkPrimary, Modifier.size(20.dp)) }
        }
    }
}

/** Inline banner (Offline Only, stale data): icon, one line, one optional action. */
@Composable
fun StudioBanner(text: String, modifier: Modifier = Modifier, icon: ImageVector? = null, actionLabel: String? = null, onAction: (() -> Unit)? = null) {
    val c = Studio.colors
    Row(modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(c.control).padding(horizontal = 14.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        if (icon != null) { StudioIcon(icon, c.inkSecondary, 18.dp); Spacer(Modifier.width(10.dp)) }
        BasicText(text, Modifier.weight(1f), style = Studio.type.body.copy(color = c.inkBody), maxLines = 2, overflow = TextOverflow.Ellipsis)
        if (actionLabel != null && onAction != null) {
            Spacer(Modifier.width(10.dp))
            BasicText(actionLabel, Modifier.studioInteractive(onAction, RoundedCornerShape(8.dp), Modifier, hoverFill = c.track).padding(horizontal = 8.dp, vertical = 6.dp), style = Studio.type.label.copy(color = c.inkPrimary), maxLines = 1)
        }
    }
}

/** Single-line search and filter field: leading glyph, placeholder, clear button. A real text field with IME search action. */
@Composable
fun StudioSearchField(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    modifier: Modifier = Modifier,
    clearLabel: String = "Clear",
    onSearch: (() -> Unit)? = null,
    height: androidx.compose.ui.unit.Dp = 48.dp,
    fieldModifier: Modifier = Modifier,
) {
    val c = Studio.colors
    val shape = cord.kasane.studio.theme.StudioShapes.capsule
    var focused by remember { mutableStateOf(false) }
    Row(modifier.fillMaxWidth().height(height).clip(shape).background(c.control).border(if (focused) 2.dp else 1.dp, if (focused) c.lineStrong else c.line, shape).padding(start = 14.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        StudioIcon(KasaneIcons.Search, c.inkSecondary, 20.dp)
        Spacer(Modifier.width(10.dp))
        Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
            if (value.isEmpty()) BasicText(placeholder, style = Studio.type.body.copy(color = c.inkSecondary), maxLines = 1, overflow = TextOverflow.Ellipsis)
            BasicTextField(
                value, onValueChange, fieldModifier.fillMaxWidth().onFocusChanged { focused = it.isFocused }, singleLine = true,
                textStyle = Studio.type.body.copy(color = c.inkPrimary), cursorBrush = SolidColor(c.sung),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search), keyboardActions = KeyboardActions(onSearch = { onSearch?.invoke() }),
            )
        }
        if (value.isNotEmpty()) StudioIconButton(KasaneIcons.Close, clearLabel, { onValueChange("") }, hit = 40.dp, glyph = 18.dp, tint = c.inkSecondary)
    }
}

/** Placeholder block with the real geometry of what will arrive, so content does not jump. */
@Composable
fun StudioSkeletonBlock(modifier: Modifier = Modifier, radius: androidx.compose.ui.unit.Dp = 8.dp) {
    Box(modifier.clip(RoundedCornerShape(radius)).background(Studio.colors.control))
}

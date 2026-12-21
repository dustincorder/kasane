package cord.kasane.studio.compat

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

@Composable
fun AlertDialog(
    onDismissRequest: () -> Unit, confirmButton: @Composable () -> Unit, modifier: Modifier = Modifier, dismissButton: (@Composable () -> Unit)? = null,
    icon: (@Composable () -> Unit)? = null, title: (@Composable () -> Unit)? = null, text: (@Composable () -> Unit)? = null, shape: Shape = RoundedCornerShape(20.dp),
    containerColor: Color = Studio.colors.raised, iconContentColor: Color = Studio.colors.inkSecondary, titleContentColor: Color = Studio.colors.inkPrimary,
    textContentColor: Color = Studio.colors.inkBody, tonalElevation: Dp = 0.dp, properties: DialogProperties = DialogProperties(),
) {
    val c = Studio.colors
    Dialog(onDismissRequest, DialogProperties(dismissOnBackPress = properties.dismissOnBackPress, dismissOnClickOutside = properties.dismissOnClickOutside, usePlatformDefaultWidth = false)) {
        Column(
            modifier.padding(24.dp).widthIn(min = 280.dp, max = 560.dp).clip(shape).background(containerColor, shape).border(1.dp, c.lineStrong, shape).padding(24.dp),
        ) {
            if (icon != null) CompositionLocalProvider(LocalContentColor provides iconContentColor) { Box(Modifier.padding(bottom = 12.dp)) { icon() } }
            if (title != null) CompositionLocalProvider(LocalContentColor provides titleContentColor, LocalTextStyle provides Studio.type.h2) { Box(Modifier.padding(bottom = 12.dp)) { title() } }
            if (text != null) CompositionLocalProvider(LocalContentColor provides textContentColor, LocalTextStyle provides Studio.type.body) { Box(Modifier.weight(1f, fill = false).padding(bottom = 20.dp)) { text() } }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End), verticalAlignment = Alignment.CenterVertically) {
                dismissButton?.invoke()
                confirmButton()
            }
        }
    }
}

@Stable
class SheetState(val skipPartiallyExpanded: Boolean = true) {
    var isVisible by mutableStateOf(true)
    suspend fun hide() { isVisible = false }
    suspend fun show() { isVisible = true }
    suspend fun expand() { isVisible = true }
}

@Composable
fun rememberModalBottomSheetState(skipPartiallyExpanded: Boolean = false, confirmValueChange: (Any) -> Boolean = { true }): SheetState = remember { SheetState(skipPartiallyExpanded) }

/**
 * Modal bottom sheet in a dialog window: scrim, rounded top, drag handle, drag down to dismiss, Back and outside tap dismiss. The sheet
 * height follows its content up to 92 % of the window and the navigation bar inset is added below the content.
 */
@Composable
fun ModalBottomSheet(
    onDismissRequest: () -> Unit, modifier: Modifier = Modifier, sheetState: SheetState = rememberModalBottomSheetState(), sheetMaxWidth: Dp = 640.dp,
    shape: Shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp), containerColor: Color = Studio.colors.raised, contentColor: Color = Studio.colors.inkPrimary,
    tonalElevation: Dp = 0.dp, scrimColor: Color = Studio.colors.scrim, dragHandle: (@Composable () -> Unit)? = { SheetHandle() }, contentWindowInsets: @Composable () -> WindowInsets = { WindowInsets.navigationBars },
    content: @Composable ColumnScope.() -> Unit,
) {
    val c = Studio.colors
    val scope = rememberCoroutineScope()
    val rise = remember { Animatable(1f) }
    LaunchedEffect(Unit) { rise.animateTo(0f, cord.kasane.studio.theme.StudioMotion.spatial()) }
    LaunchedEffect(sheetState.isVisible) { if (!sheetState.isVisible) onDismissRequest() }
    Dialog(onDismissRequest, DialogProperties(usePlatformDefaultWidth = false)) {
        BoxWithConstraints(Modifier.fillMaxSize().background(scrimColor.copy(alpha = scrimColor.alpha * (1f - rise.value))).clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = onDismissRequest)) {
            val density = LocalDensity.current
            val maxH = maxHeight * 0.92f
            var drag by remember { mutableStateOf(0f) }
            Column(
                modifier.align(Alignment.BottomCenter).widthIn(max = sheetMaxWidth).fillMaxWidth().heightIn(max = maxH)
                    .graphicsLayer { translationY = drag.coerceAtLeast(0f) + rise.value * size.height }
                    .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = {})
                    .clip(shape).background(containerColor, shape)
                    .draggable(rememberDraggableState { drag = (drag + it).coerceAtLeast(0f) }, Orientation.Vertical, onDragStopped = { v ->
                        if (drag > with(density) { 96.dp.toPx() } || v > 1400f) onDismissRequest() else scope.launch { androidx.compose.animation.core.animate(drag, 0f) { x, _ -> drag = x } }
                    }),
            ) {
                CompositionLocalProvider(LocalContentColor provides contentColor) {
                    dragHandle?.invoke()
                    Column(Modifier.weight(1f, fill = false).windowInsetsPadding(contentWindowInsets()), content = content)
                }
            }
        }
    }
}

@Composable
fun SheetHandle() {
    Box(Modifier.fillMaxWidth().padding(vertical = 10.dp), contentAlignment = Alignment.Center) {
        Box(Modifier.size(width = 36.dp, height = 4.dp).background(Studio.colors.lineStrong, RoundedCornerShape(2.dp)))
    }
}

@Immutable
class MenuItemColors(val textColor: Color = Color.Unspecified, val leadingIconColor: Color = Color.Unspecified, val trailingIconColor: Color = Color.Unspecified)
object MenuDefaults {
    @Composable fun itemColors(
        textColor: Color = Color.Unspecified, leadingIconColor: Color = Color.Unspecified, trailingIconColor: Color = Color.Unspecified,
        disabledTextColor: Color = Color.Unspecified, disabledLeadingIconColor: Color = Color.Unspecified, disabledTrailingIconColor: Color = Color.Unspecified,
    ) = MenuItemColors(textColor, leadingIconColor, trailingIconColor)
}

/** Anchored below its parent, left edges aligned, flipped above or shifted so it stays inside the window. */
private class BelowAnchor(private val offset: IntOffset, private val margin: Int = 8) : PopupPositionProvider {
    override fun calculatePosition(anchorBounds: IntRect, windowSize: IntSize, layoutDirection: LayoutDirection, popupContentSize: IntSize): IntOffset {
        var x = anchorBounds.left + offset.x
        var y = anchorBounds.bottom + offset.y
        if (y + popupContentSize.height > windowSize.height - margin) {
            val above = anchorBounds.top - popupContentSize.height - offset.y
            y = if (above >= margin) above else (windowSize.height - margin - popupContentSize.height).coerceAtLeast(margin)
        }
        x = x.coerceIn(margin, (windowSize.width - popupContentSize.width - margin).coerceAtLeast(margin))
        return IntOffset(x, y)
    }
}

@Composable
fun DropdownMenu(
    expanded: Boolean, onDismissRequest: () -> Unit, modifier: Modifier = Modifier, offset: DpOffset = DpOffset(0.dp, 0.dp),
    scrollState: androidx.compose.foundation.ScrollState = androidx.compose.foundation.rememberScrollState(), properties: PopupProperties = PopupProperties(focusable = true),
    containerColor: Color = Studio.colors.raised, shape: Shape = RoundedCornerShape(14.dp), border: androidx.compose.foundation.BorderStroke? = null, tonalElevation: Dp = 0.dp, shadowElevation: Dp = 0.dp,
    content: @Composable ColumnScope.() -> Unit,
) {
    if (!expanded) return
    val density = LocalDensity.current
    val provider = remember(offset, density) { BelowAnchor(with(density) { IntOffset(offset.x.roundToPx(), offset.y.roundToPx()) }) }
    Popup(provider, onDismissRequest, PopupProperties(focusable = true, dismissOnClickOutside = true)) {
        Column(
            modifier.widthIn(min = 180.dp, max = 320.dp).clip(shape).background(containerColor, shape).border(1.dp, Studio.colors.lineStrong, shape)
                .padding(6.dp).verticalScroll(scrollState),
            content = content,
        )
    }
}


@Composable
fun DropdownMenuItem(
    text: @Composable () -> Unit, onClick: () -> Unit, modifier: Modifier = Modifier, leadingIcon: (@Composable () -> Unit)? = null, trailingIcon: (@Composable () -> Unit)? = null,
    enabled: Boolean = true, colors: MenuItemColors = MenuDefaults.itemColors(), contentPadding: PaddingValues = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
    interactionSource: MutableInteractionSource? = null,
) {
    val c = Studio.colors
    Row(
        modifier.fillMaxWidth().heightIn(min = 40.dp).studioInteractive(onClick, RoundedCornerShape(8.dp), Modifier, enabled, Role.Button, hoverFill = c.control).padding(contentPadding),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        CompositionLocalProvider(LocalContentColor provides colors.textColor.takeOrElse { c.inkPrimary }, LocalTextStyle provides Studio.type.label) {
            leadingIcon?.let { CompositionLocalProvider(LocalContentColor provides colors.leadingIconColor.takeOrElse { c.inkSecondary }) { it() }; Spacer(Modifier.width(12.dp)) }
            Box(Modifier.weight(1f)) { text() }
            trailingIcon?.let { Spacer(Modifier.width(12.dp)); CompositionLocalProvider(LocalContentColor provides colors.trailingIconColor.takeOrElse { c.inkSecondary }) { it() } }
        }
    }
}

@Immutable
class ListItemColors(val containerColor: Color, val headlineColor: Color, val supportingColor: Color, val leadingIconColor: Color, val trailingIconColor: Color, val overlineColor: Color)
object ListItemDefaults {
    @Composable fun colors(
        containerColor: Color = Color.Transparent, headlineColor: Color = Studio.colors.inkPrimary, leadingIconColor: Color = Studio.colors.inkSecondary,
        overlineColor: Color = Studio.colors.inkSecondary, supportingColor: Color = Studio.colors.inkSecondary, trailingIconColor: Color = Studio.colors.inkSecondary,
        trailingTextColor: Color = Studio.colors.inkSecondary, disabledHeadlineColor: Color = Color.Unspecified, disabledLeadingIconColor: Color = Color.Unspecified,
        disabledTrailingIconColor: Color = Color.Unspecified, selectedContainerColor: Color = Color.Unspecified,
    ) = ListItemColors(containerColor, headlineColor, supportingColor, leadingIconColor, trailingIconColor, overlineColor)
    val Elevation = 0.dp
}

@Composable
fun ListItem(
    headlineContent: @Composable () -> Unit, modifier: Modifier = Modifier, overlineContent: (@Composable () -> Unit)? = null, supportingContent: (@Composable () -> Unit)? = null,
    leadingContent: (@Composable () -> Unit)? = null, trailingContent: (@Composable () -> Unit)? = null, colors: ListItemColors = ListItemDefaults.colors(),
    tonalElevation: Dp = 0.dp, shadowElevation: Dp = 0.dp,
) {
    Row(
        modifier.fillMaxWidth().background(colors.containerColor).defaultMinSize(minHeight = if (supportingContent != null) 64.dp else 52.dp).padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        leadingContent?.let { CompositionLocalProvider(LocalContentColor provides colors.leadingIconColor) { it() }; Spacer(Modifier.width(16.dp)) }
        Column(Modifier.weight(1f)) {
            overlineContent?.let { CompositionLocalProvider(LocalContentColor provides colors.overlineColor, LocalTextStyle provides Studio.type.tiny) { it() } }
            CompositionLocalProvider(LocalContentColor provides colors.headlineColor, LocalTextStyle provides Studio.type.title) { headlineContent() }
            supportingContent?.let { CompositionLocalProvider(LocalContentColor provides colors.supportingColor, LocalTextStyle provides Studio.type.body) { it() } }
        }
        trailingContent?.let { Spacer(Modifier.width(16.dp)); CompositionLocalProvider(LocalContentColor provides colors.trailingIconColor, LocalTextStyle provides Studio.type.label) { it() } }
    }
}

@Immutable
class TopAppBarColors(val containerColor: Color, val titleContentColor: Color, val navigationIconContentColor: Color, val actionIconContentColor: Color)
object TopAppBarDefaults {
    @Composable fun topAppBarColors(
        containerColor: Color = Studio.colors.ground, scrolledContainerColor: Color = Color.Unspecified, navigationIconContentColor: Color = Studio.colors.inkPrimary,
        titleContentColor: Color = Studio.colors.inkPrimary, actionIconContentColor: Color = Studio.colors.inkSecondary,
    ) = TopAppBarColors(containerColor, titleContentColor, navigationIconContentColor, actionIconContentColor)
}

@Composable
fun TopAppBar(
    title: @Composable () -> Unit, modifier: Modifier = Modifier, navigationIcon: @Composable () -> Unit = {}, actions: @Composable RowScope.() -> Unit = {},
    colors: TopAppBarColors = TopAppBarDefaults.topAppBarColors(), windowInsets: WindowInsets? = null,
) {
    Row(
        modifier.fillMaxWidth().background(colors.containerColor).let { m -> if (windowInsets != null) m.windowInsetsPadding(windowInsets) else m }.height(56.dp).padding(horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        CompositionLocalProvider(LocalContentColor provides colors.navigationIconContentColor) { navigationIcon() }
        Spacer(Modifier.width(4.dp))
        CompositionLocalProvider(LocalContentColor provides colors.titleContentColor, LocalTextStyle provides Studio.type.h2) { Box(Modifier.weight(1f)) { title() } }
        CompositionLocalProvider(LocalContentColor provides colors.actionIconContentColor) { actions() }
    }
}

@Stable
class PullToRefreshState
@Composable fun rememberPullToRefreshState() = remember { PullToRefreshState() }

@Composable
fun PullToRefreshBox(
    isRefreshing: Boolean, onRefresh: () -> Unit, modifier: Modifier = Modifier, state: PullToRefreshState = rememberPullToRefreshState(),
    contentAlignment: Alignment = Alignment.TopStart, indicator: @Composable BoxScope.() -> Unit = {}, content: @Composable BoxScope.() -> Unit,
) = cord.kasane.studio.components.StudioPullToRefresh(isRefreshing, onRefresh, modifier) { Box(Modifier.fillMaxSize(), contentAlignment) { content() } }

typealias BoxScope = androidx.compose.foundation.layout.BoxScope

enum class SwipeToDismissBoxValue { Settled, StartToEnd, EndToStart }

@Stable
class SwipeToDismissBoxState(initial: SwipeToDismissBoxValue, val confirmValueChange: (SwipeToDismissBoxValue) -> Boolean) {
    val offset = Animatable(0f)
    var currentValue by mutableStateOf(initial)
    val targetValue: SwipeToDismissBoxValue get() = currentValue
    val dismissDirection: SwipeToDismissBoxValue get() = when { offset.value > 0f -> SwipeToDismissBoxValue.StartToEnd; offset.value < 0f -> SwipeToDismissBoxValue.EndToStart; else -> SwipeToDismissBoxValue.Settled }
}

@Composable
fun rememberSwipeToDismissBoxState(initialValue: SwipeToDismissBoxValue = SwipeToDismissBoxValue.Settled, confirmValueChange: (SwipeToDismissBoxValue) -> Boolean = { true }): SwipeToDismissBoxState =
    remember { SwipeToDismissBoxState(initialValue, confirmValueChange) }

@Composable
fun SwipeToDismissBox(
    state: SwipeToDismissBoxState, backgroundContent: @Composable RowScope.() -> Unit, modifier: Modifier = Modifier, enableDismissFromStartToEnd: Boolean = true,
    enableDismissFromEndToStart: Boolean = true, gesturesEnabled: Boolean = true, content: @Composable () -> Unit,
) {
    val scope = rememberCoroutineScope()
    var width by remember { mutableStateOf(1f) }
    Box(modifier) {
        if (state.offset.value != 0f) Row(Modifier.matchParentSize()) { backgroundContent() }
        Box(
            Modifier.graphicsLayer { translationX = state.offset.value }.onSizeChanged { width = it.width.toFloat().coerceAtLeast(1f) }
                .draggable(rememberDraggableState { d ->
                    val next = state.offset.value + d
                    val ok = (next > 0f && enableDismissFromStartToEnd) || (next < 0f && enableDismissFromEndToStart)
                    if (ok) scope.launch { state.offset.snapTo(next) }
                }, Orientation.Horizontal, enabled = gesturesEnabled, onDragStopped = {
                    val value = when { state.offset.value > width * 0.4f -> SwipeToDismissBoxValue.StartToEnd; state.offset.value < -width * 0.4f -> SwipeToDismissBoxValue.EndToStart; else -> SwipeToDismissBoxValue.Settled }
                    if (value != SwipeToDismissBoxValue.Settled && state.confirmValueChange(value)) state.currentValue = value else scope.launch { state.offset.animateTo(0f) }
                }),
        ) { content() }
    }
}


/** Page background and slots: content, optional top and bottom bars, floating action button and snackbar. */
@Composable
fun Scaffold(
    modifier: Modifier = Modifier, topBar: @Composable () -> Unit = {}, bottomBar: @Composable () -> Unit = {}, snackbarHost: @Composable () -> Unit = {},
    floatingActionButton: @Composable () -> Unit = {}, containerColor: Color = Studio.colors.ground, contentColor: Color = Studio.colors.inkPrimary,
    contentWindowInsets: WindowInsets = WindowInsets.safeDrawing, content: @Composable (PaddingValues) -> Unit,
) {
    Column(modifier.background(containerColor).fillMaxSize()) {
        CompositionLocalProvider(LocalContentColor provides contentColor) {
            topBar()
            Box(Modifier.weight(1f).fillMaxWidth()) {
                val insets = contentWindowInsets.asPaddingValues()
                content(insets)
                Box(Modifier.align(Alignment.BottomCenter)) { snackbarHost() }
                Box(Modifier.align(Alignment.BottomEnd)) { floatingActionButton() }
            }
            bottomBar()
        }
    }
}

@Composable
fun Snackbar(
    modifier: Modifier = Modifier, action: (@Composable () -> Unit)? = null, dismissAction: (@Composable () -> Unit)? = null, shape: Shape = RoundedCornerShape(12.dp),
    containerColor: Color = Studio.colors.inkPrimary, contentColor: Color = Studio.colors.ground, content: @Composable () -> Unit,
) {
    Row(modifier.clip(shape).background(containerColor, shape).padding(horizontal = 16.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        CompositionLocalProvider(LocalContentColor provides contentColor, LocalTextStyle provides Studio.type.body) {
            Box(Modifier.weight(1f)) { content() }
            action?.let { Spacer(Modifier.width(8.dp)); it() }
            dismissAction?.let { it() }
        }
    }
}

@Composable
fun Tab(
    selected: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true, text: (@Composable () -> Unit)? = null, icon: (@Composable () -> Unit)? = null,
    selectedContentColor: Color = Studio.colors.inkPrimary, unselectedContentColor: Color = Studio.colors.inkSecondary,
) {
    Column(
        modifier.defaultMinSize(minHeight = 48.dp).studioInteractive(onClick, RoundedCornerShape(8.dp), Modifier, enabled, Role.Tab, hoverFill = Studio.colors.control).padding(horizontal = 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center,
    ) {
        CompositionLocalProvider(LocalContentColor provides if (selected) selectedContentColor else unselectedContentColor, LocalTextStyle provides Studio.type.label) { icon?.invoke(); text?.invoke() }
    }
}

/** Material's ripple has no counterpart: pressed state is a fill change handled by the component itself. */
@Composable
fun ripple(bounded: Boolean = true, radius: Dp = Dp.Unspecified, color: Color = Color.Unspecified): androidx.compose.foundation.Indication = androidx.compose.foundation.LocalIndication.current

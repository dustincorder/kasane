package cord.kasane.studio.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.isPrimaryPressed
import androidx.compose.ui.input.pointer.isShiftPressed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.scrollBy
import kotlin.math.abs
import kotlinx.coroutines.launch
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import cord.kasane.studio.theme.Studio
import cord.kasane.studio.theme.StudioShapes

@Composable
fun StudioDivider(modifier: Modifier = Modifier, inset: Dp = 0.dp) =
    Box(modifier.padding(horizontal = inset).fillMaxWidth().height(1.dp).background(Studio.colors.line))

/**
 * Section heading with an optional trailing action label ("See all"). With [carousel] and pointer input it also shows
 * previous and next buttons while the shelf below can scroll, like the desktop shelves always had.
 */
@Composable
fun StudioSectionHeader(
    title: String, modifier: Modifier = Modifier, action: String? = null, onAction: (() -> Unit)? = null, pad: Dp = 20.dp, height: Dp = 44.dp,
    large: Boolean = false, carousel: androidx.compose.foundation.lazy.LazyListState? = null,
) {
    val c = Studio.colors
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    Row(modifier.fillMaxWidth().padding(horizontal = pad).height(height), verticalAlignment = Alignment.CenterVertically) {
        BasicText(title, Modifier.weight(1f).semantics { heading() }, style = (if (large) Studio.type.h1 else Studio.type.h2).copy(color = c.inkPrimary), maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (carousel != null && Studio.metrics.input == cord.kasane.studio.theme.StudioInput.Pointer && (carousel.canScrollBackward || carousel.canScrollForward)) {
            fun page(direction: Float) = scope.launch {
                val viewport = carousel.layoutInfo.viewportSize.width.takeIf { it > 0 } ?: 720
                carousel.animateScrollBy(viewport * 0.82f * direction, cord.kasane.studio.theme.StudioMotion.spatial())
            }
            StudioIconButton(cord.kasane.studio.icons.KasaneIcons.ChevronLeft, "Previous", { page(-1f) }, enabled = carousel.canScrollBackward, hit = 32.dp, glyph = 18.dp, tint = c.inkSecondary)
            StudioIconButton(cord.kasane.studio.icons.KasaneIcons.ChevronRight, "Next", { page(1f) }, enabled = carousel.canScrollForward, hit = 32.dp, glyph = 18.dp, tint = c.inkSecondary)
        }
        if (action != null) {
            val m = if (onAction != null) Modifier.studioInteractive(onAction, RoundedCornerShape(8.dp), Modifier, role = Role.Button, hoverFill = c.control).padding(horizontal = 8.dp, vertical = 4.dp) else Modifier
            BasicText(action, m, style = Studio.type.label.copy(color = c.inkSecondary), maxLines = 1)
        }
    }
}

/**
 * Desktop scrolling for horizontal shelves:
 * - Horizontal wheel / Shift+wheel scrolls immediately.
 * - Plain vertical wheel scrolls horizontally only after hovering the shelf for 450 ms without page scrolling
 *   (so fast vertical page scrolling over a shelf is never hijacked).
 * - Left-mouse drag scrolls horizontally and cancels child click on release.
 */
@Composable
fun Modifier.carouselScroll(state: androidx.compose.foundation.lazy.LazyListState): Modifier {
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    return this
        .pointerInput(state) {
            var enteredAt = Long.MAX_VALUE
            var wheelArmed = false
            var lastPageScrollAt = Long.MIN_VALUE
            awaitPointerEventScope {
                while (true) {
                    val e = awaitPointerEvent()
                    val now = e.changes.firstOrNull()?.uptimeMillis ?: 0L
                    when (e.type) {
                        PointerEventType.Enter -> {
                            enteredAt = now
                            wheelArmed = false
                        }
                        PointerEventType.Exit -> {
                            enteredAt = Long.MAX_VALUE
                            wheelArmed = false
                        }
                        PointerEventType.Scroll -> {
                            val change = e.changes.firstOrNull() ?: continue
                            val directDelta = when {
                                change.scrollDelta.x != 0f -> change.scrollDelta.x
                                e.keyboardModifiers.isShiftPressed && change.scrollDelta.y != 0f -> change.scrollDelta.y
                                else -> 0f
                            }
                            val delta = if (directDelta != 0f) {
                                directDelta
                            } else if (change.scrollDelta.y != 0f) {
                                if (!wheelArmed) {
                                    val dwellOk = enteredAt != Long.MAX_VALUE && now - enteredAt >= 450L
                                    val quietOk = lastPageScrollAt == Long.MIN_VALUE || now - lastPageScrollAt >= 450L
                                    if (dwellOk && quietOk) {
                                        wheelArmed = true
                                    } else {
                                        lastPageScrollAt = now
                                        continue
                                    }
                                }
                                change.scrollDelta.y
                            } else {
                                0f
                            }
                            if (delta == 0f) continue
                            if (!(if (delta > 0f) state.canScrollForward else state.canScrollBackward)) continue
                            scope.launch { state.scroll { scrollBy(delta * 168f) } }
                            change.consume()
                        }
                        else -> Unit
                    }
                }
            }
        }
        .pointerInput(state) {
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                if (down.type != PointerType.Mouse || !currentEvent.buttons.isPrimaryPressed) return@awaitEachGesture
                val startX = down.position.x
                val startY = down.position.y
                var lastX = startX
                var dragging = false
                val slop = viewConfiguration.touchSlop.coerceAtLeast(8f)
                while (true) {
                    val ev = awaitPointerEvent(PointerEventPass.Initial)
                    val ch = ev.changes.firstOrNull { it.id == down.id } ?: break
                    if (!ch.pressed) {
                        if (dragging) ch.consume()
                        break
                    }
                    val totalDx = ch.position.x - startX
                    val totalDy = ch.position.y - startY
                    if (!dragging) {
                        if (abs(totalDy) > slop && abs(totalDy) > abs(totalDx)) break
                        if (abs(totalDx) > slop && abs(totalDx) >= abs(totalDy)) {
                            dragging = true
                            ch.consume()
                            val step = ch.position.x - lastX
                            lastX = ch.position.x
                            if (step != 0f) state.dispatchRawDelta(-step)
                        }
                    } else {
                        ch.consume()
                        val step = ch.position.x - lastX
                        lastX = ch.position.x
                        if (step != 0f) state.dispatchRawDelta(-step)
                    }
                }
            }
        }
}

/** Inset grouped list: one raised surface, rows separated by hairlines (Settings, Track details). */
@Composable
fun StudioGroup(modifier: Modifier = Modifier, title: String? = null, pad: Dp = 20.dp, content: @Composable ColumnScope.() -> Unit) {
    val c = Studio.colors
    Column(modifier.fillMaxWidth().padding(horizontal = pad)) {
        if (title != null) BasicText(title, Modifier.padding(start = 6.dp, top = 18.dp, bottom = 8.dp).semantics { heading() }, style = Studio.type.label.copy(color = c.inkSecondary))
        Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(StudioShapes.card)).background(c.raised), content = content)
    }
}

/**
 * Row inside a [StudioGroup]. Supporting text wraps up to two lines and never overlaps the trailing control.
 * Pass [onClick] to make the whole row the target (switches, navigation rows).
 */
@Composable
fun StudioRow(
    title: String,
    modifier: Modifier = Modifier,
    summary: String? = null,
    onClick: (() -> Unit)? = null,
    divider: Boolean = true,
    leading: ImageVector? = null,
    leadingAccessory: (@Composable () -> Unit)? = null,
    enabled: Boolean = true,
    trailing: @Composable () -> Unit = {},
) {
    val c = Studio.colors
    Column(modifier) {
        Row(
            Modifier.fillMaxWidth().then(if (onClick != null) Modifier.studioInteractive(onClick, RoundedCornerShape(0.dp), Modifier, enabled = enabled, role = Role.Button, hoverFill = c.control) else Modifier)
                .heightIn(min = 56.dp).padding(horizontal = 16.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (leadingAccessory != null) {
                leadingAccessory()
                Spacer(Modifier.width(12.dp))
            } else if (leading != null) {
                StudioIcon(leading, c.inkBody, 20.dp)
                Spacer(Modifier.width(12.dp))
            }
            Column(Modifier.weight(1f)) {
                BasicText(title, style = Studio.type.title.copy(color = c.inkPrimary), maxLines = 2, overflow = TextOverflow.Ellipsis)
                if (summary != null) { Spacer(Modifier.height(2.dp)); BasicText(summary, style = Studio.type.body.copy(color = c.inkSecondary), maxLines = 2, overflow = TextOverflow.Ellipsis) }
            }
            Spacer(Modifier.width(12.dp))
            trailing()
        }
        if (divider) StudioDivider(inset = 16.dp)
    }
}

/** Keyboard shortcut cap, shown next to the action it triggers. */
@Composable
fun StudioKey(text: String, modifier: Modifier = Modifier) {
    val c = Studio.colors
    Box(modifier.clip(RoundedCornerShape(5.dp)).border(1.dp, c.lineStrong, RoundedCornerShape(5.dp)).padding(horizontal = 6.dp, vertical = 2.dp)) {
        BasicText(text, style = Studio.type.code.copy(color = c.inkBody), maxLines = 1)
    }
}

/** Empty or no-content state: glyph, title, one line of explanation, at most one action. */
@Composable
fun StudioEmptyState(
    icon: ImageVector,
    title: String,
    body: String,
    modifier: Modifier = Modifier,
    action: (@Composable () -> Unit)? = null,
) {
    val c = Studio.colors
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Box(Modifier.size(44.dp).clip(RoundedCornerShape(12.dp)).background(c.control), contentAlignment = Alignment.Center) { StudioIcon(icon, c.inkSecondary, 22.dp) }
        BasicText(title, style = Studio.type.titleW.copy(color = c.inkPrimary), maxLines = 3)
        BasicText(body, style = Studio.type.body.copy(color = c.inkSecondary), maxLines = 4)
        if (action != null) action()
    }
}

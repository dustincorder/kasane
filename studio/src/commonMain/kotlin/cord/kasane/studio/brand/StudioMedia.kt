package cord.kasane.studio.brand

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import cord.kasane.studio.components.StudioIcon
import cord.kasane.studio.components.StudioIconButton
import cord.kasane.studio.components.studioInteractive
import cord.kasane.studio.icons.KasaneIcons
import cord.kasane.studio.theme.Studio

/** [text] with the first case-insensitive occurrence of [match] in the accent colour (search results). */
@Composable
fun StudioMatchText(text: String, match: String, style: TextStyle, modifier: Modifier = Modifier, base: Color = Studio.colors.inkPrimary, maxLines: Int = 1) {
    val i = if (match.isEmpty()) -1 else text.lowercase().indexOf(match.lowercase())
    val c = Studio.colors
    val annotated = buildAnnotatedString {
        if (i < 0) append(text) else {
            append(text.substring(0, i))
            withStyle(SpanStyle(color = c.sung)) { append(text.substring(i, i + match.length)) }
            append(text.substring(i + match.length))
        }
    }
    BasicText(annotated, modifier, style = style.copy(color = base), maxLines = maxLines, overflow = TextOverflow.Ellipsis)
}

/** Compact 'E' explicit-content badge using Studio tokens. */
@Composable
fun StudioExplicitBadge(
    modifier: Modifier = Modifier,
    tint: Color = Studio.colors.inkSecondary,
    container: Color = Studio.colors.track,
) {
    Box(
        modifier
            .semantics { contentDescription = "Explicit" }
            .height(15.dp)
            .widthIn(min = 15.dp)
            .clip(RoundedCornerShape(3.dp))
            .background(container)
            .padding(horizontal = 4.dp),
        contentAlignment = Alignment.Center,
    ) {
        BasicText(
            "E",
            style = Studio.type.tiny.copy(
                color = tint,
                fontWeight = FontWeight.Bold,
            ),
            maxLines = 1,
            softWrap = false,
        )
    }
}

/**
 * Track row: clean cover, title (wiped while playing), artist, state mark, time, optional overflow. The row is one target
 * (hover and keyboard focus show a control surface; the cover shows a play glyph on hover when [hoverPlay] is true).
 * Strings are passed in already localized; the row holds no domain types.
 */
@Composable
fun StudioTrackRow(
    title: String,
    artist: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    state: StudioState = StudioState.None,
    stateLabel: String = "",
    fraction: Float = 0f,
    time: String = "",
    match: String? = null,
    height: Dp = Studio.metrics.rowHeight,
    cover: Dp = 48.dp,
    pad: Dp = 20.dp,
    explicit: Boolean = false,
    onMore: (() -> Unit)? = null,
    moreLabel: String = "More",
    onLongPress: (() -> Unit)? = null,
    onSecondaryClick: (() -> Unit)? = null,
    coverImage: (@Composable () -> Unit)? = null,
) {
    val c = Studio.colors
    val shape = RoundedCornerShape(12.dp)
    val hoverSource = remember { MutableInteractionSource() }
    val hovered by hoverSource.collectIsHoveredAsState()
    val overlayAlpha by animateFloatAsState(if (hovered) 1f else 0f, label = "trackPlayHover")
    Row(
        Modifier.fillMaxWidth().height(height).hoverable(hoverSource).studioInteractive(onClick, shape, modifier, role = Role.Button, hoverFill = c.control, onLongClick = onLongPress, onSecondaryClick = onSecondaryClick).padding(horizontal = pad - 8.dp.coerceAtMost(pad)).padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(contentAlignment = Alignment.Center) {
            StudioArt(cover, image = coverImage)
            if (overlayAlpha > 0.01f) {
                Box(
                    Modifier.size(cover).clip(RoundedCornerShape(if (cover.value < 40f) 8.dp else 10.dp))
                        .graphicsLayer { alpha = overlayAlpha }
                        .background(Color.Black.copy(alpha = 0.48f)),
                    contentAlignment = Alignment.Center,
                ) {
                    StudioIcon(if (state == StudioState.Playing) KasaneIcons.Pause else KasaneIcons.Play, Color.White, 22.dp)
                }
            }
        }
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            when {
                state == StudioState.Playing -> StudioWipeText(title, Studio.type.title, fraction)
                match != null -> StudioMatchText(title, match, Studio.type.title)
                else -> BasicText(title, style = Studio.type.title.copy(color = c.inkPrimary), maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            if (explicit || artist.isNotEmpty()) {
                Spacer(Modifier.height(2.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (explicit) {
                        StudioExplicitBadge()
                        if (artist.isNotEmpty()) Spacer(Modifier.width(5.dp))
                    }
                    if (artist.isNotEmpty()) {
                        BasicText(artist, style = Studio.type.body.copy(color = c.inkSecondary), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
        Spacer(Modifier.width(12.dp))
        if (state != StudioState.None) { StudioStateMark(state, stateLabel, progress = fraction); Spacer(Modifier.width(8.dp)) }
        if (time.isNotEmpty()) BasicText(time, style = Studio.type.small.copy(color = if (state == StudioState.Playing) c.sung else c.inkSecondary), maxLines = 1)
        if (onMore != null) StudioIconButton(KasaneIcons.MoreVert, moreLabel, onMore, hit = 40.dp, glyph = 20.dp, tint = c.inkSecondary)
    }
}

/** Shelf tile: clean square cover above a caption (state mark + title) and a subtitle. */
@Composable
fun StudioShelfItem(
    title: String,
    subtitle: String,
    size: Dp,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    state: StudioState = StudioState.None,
    stateLabel: String = "",
    progress: Float = 0f,
    /** Artists are round. */
    round: Boolean = false,
    /** Videos keep their 16:9 frame; [size] is then the width. */
    wide: Boolean = false,
    explicit: Boolean = false,
    onLongPress: (() -> Unit)? = null,
    onSecondaryClick: (() -> Unit)? = null,
    coverImage: (@Composable () -> Unit)? = null,
) {
    val c = Studio.colors
    val hoverSource = remember { MutableInteractionSource() }
    val hovered by hoverSource.collectIsHoveredAsState()
    val overlayAlpha by animateFloatAsState(if (hovered) 1f else 0f, label = "shelfPlayHover")
    val artShape = if (round) androidx.compose.foundation.shape.CircleShape else RoundedCornerShape(if (size.value < 40f) 8.dp else 10.dp)
    Column(Modifier.width(size).hoverable(hoverSource).studioInteractive(onClick, RoundedCornerShape(12.dp), modifier, role = Role.Button, hoverFill = c.control.copy(alpha = 0.5f), onLongClick = onLongPress, onSecondaryClick = onSecondaryClick)) {
        Box {
            if (wide) StudioArt(size, Modifier.aspectRatio(16f / 9f), image = coverImage, height = size * 9f / 16f)
            else StudioArt(size, shape = artShape, image = coverImage)
            if (!round && overlayAlpha > 0.01f) {
                Box(
                    Modifier.matchParentSize().clip(artShape)
                        .graphicsLayer { alpha = overlayAlpha }
                        .background(Color.Black.copy(alpha = 0.28f))
                        .padding(10.dp),
                    contentAlignment = Alignment.BottomEnd,
                ) {
                    Box(
                        Modifier.size(38.dp).clip(androidx.compose.foundation.shape.CircleShape).background(c.paper),
                        contentAlignment = Alignment.Center,
                    ) {
                        StudioIcon(if (state == StudioState.Playing) KasaneIcons.Pause else KasaneIcons.Play, c.paperInk, 20.dp)
                    }
                }
            }
        }
        Spacer(Modifier.height(9.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (state != StudioState.None) { StudioStateMark(state, stateLabel, progress = progress, size = 14.dp); Spacer(Modifier.width(6.dp)) }
            BasicText(title, Modifier.weight(1f, fill = false), style = Studio.type.title.copy(color = c.inkPrimary), maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (explicit || subtitle.isNotEmpty()) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (explicit) {
                    StudioExplicitBadge()
                    if (subtitle.isNotEmpty()) Spacer(Modifier.width(5.dp))
                }
                if (subtitle.isNotEmpty()) {
                    BasicText(subtitle, style = Studio.type.body.copy(color = c.inkSecondary), maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
}

/**
 * Floating mini-player: one strip crossed by the wipe. Left of the playback position the whole strip, title, artist and time
 * switch to the wipe colours together; there is no separate progress line. The wipe runs right to left in RTL.
 * [subtitleIsError] shows a playback error in the subtitle line; [onDevices] adds the Connect device button while another
 * device is playing; [loading] replaces the play glyph with a spinner.
 */
@Composable
fun StudioMiniPlayer(
    title: String,
    artist: String,
    position: String,
    duration: String,
    fraction: Float,
    playing: Boolean,
    onOpen: () -> Unit,
    onPlayPause: () -> Unit,
    onNext: () -> Unit,
    modifier: Modifier = Modifier,
    playLabel: String = "Play",
    pauseLabel: String = "Pause",
    nextLabel: String = "Next",
    height: Dp = 64.dp,
    loading: Boolean = false,
    canNext: Boolean = true,
    /** False while the duration is unknown: the strip then shows no time rather than "0:31 / 0:00". */
    showTime: Boolean = true,
    subtitleIsError: Boolean = false,
    onDevices: (() -> Unit)? = null,
    devicesLabel: String = "Devices",
    cornerRadius: Dp = 18.dp,
    explicit: Boolean = false,
    coverImage: (@Composable () -> Unit)? = null,
) {
    val c = Studio.colors
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val shape = RoundedCornerShape(cornerRadius)
    val f = if (fraction.isNaN()) 0f else fraction.coerceIn(0f, 1f)
    val buttons = if (onDevices != null) 3 else 2
    Box(modifier.fillMaxWidth().height(height).clip(shape)) {
        @Composable
        fun strip(bg: Color, titleC: Color, sub: Color, faint: Color, m: Modifier) = Row(
            m.fillMaxSize().background(bg).padding(start = 10.dp, end = 6.dp), verticalAlignment = Alignment.CenterVertically,
        ) {
            StudioArt(height - 20.dp, shape = RoundedCornerShape(8.dp), image = coverImage)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                BasicText(title, style = Studio.type.titleW.copy(color = titleC), maxLines = 1, overflow = TextOverflow.Ellipsis)
                Spacer(Modifier.height(2.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (explicit) {
                        StudioExplicitBadge(tint = sub, container = sub.copy(alpha = 0.16f))
                        Spacer(Modifier.width(5.dp))
                    }
                    BasicText(artist, Modifier.weight(1f, fill = false), style = Studio.type.body.copy(color = if (subtitleIsError) c.error else sub), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (!subtitleIsError && showTime) BasicText("  ·  $position / $duration", style = Studio.type.small.copy(color = faint), maxLines = 1)
                }
            }
            if (onDevices != null) StudioIcon(KasaneIcons.Devices, titleC, 22.dp, Modifier.size(48.dp).padding(13.dp))
            if (loading) StudioSpinner(titleC, Modifier.size(48.dp).padding(11.dp))
            else StudioIcon(if (playing) KasaneIcons.Pause else KasaneIcons.Play, titleC, 26.dp, Modifier.size(48.dp).padding(11.dp))
            StudioIcon(KasaneIcons.SkipNext, if (canNext) titleC else faint, 24.dp, Modifier.size(48.dp).padding(12.dp))
        }
        strip(c.control, c.inkPrimary, c.inkSecondary, c.inkFaint, Modifier)
        // The wipe copy is decoration: assistive technology reads the base strip only.
        strip(c.wipeTint, c.sung, c.sung.copy(alpha = 0.78f), c.sung.copy(alpha = 0.6f), Modifier.clearAndSetSemantics { }.drawWithContent {
            if (rtl) clipRect(left = size.width * (1 - f)) { this@drawWithContent.drawContent() } else clipRect(right = size.width * f) { this@drawWithContent.drawContent() }
        })
        // One transparent hit layer over the strip: open on tap; each transport control keeps its own 48 dp target.
        Row(Modifier.fillMaxSize()) {
            Box(Modifier.weight(1f).fillMaxSize().studioInteractive(onOpen, RoundedCornerShape(0.dp), Modifier, role = Role.Button, label = "$title, $artist"))
            if (onDevices != null) Box(Modifier.size(48.dp).studioInteractive(onDevices, RoundedCornerShape(24.dp), Modifier, role = Role.Button, label = devicesLabel))
            Box(Modifier.size(48.dp).studioInteractive(onPlayPause, RoundedCornerShape(24.dp), Modifier, role = Role.Button, label = if (playing) pauseLabel else playLabel))
            Box(Modifier.size(48.dp).studioInteractive(onNext, RoundedCornerShape(24.dp), Modifier, enabled = canNext, role = Role.Button, label = nextLabel))
            Spacer(Modifier.width(6.dp))
        }
    }
}

/** Small indeterminate spinner (an arc turning once a second). Only while something is loading. */
@Composable
fun StudioSpinner(color: Color, modifier: Modifier = Modifier) {
    val turn = androidx.compose.animation.core.rememberInfiniteTransition(label = "spinner")
    val angle by turn.animateFloat(0f, 360f, androidx.compose.animation.core.infiniteRepeatable(androidx.compose.animation.core.tween(1000, easing = androidx.compose.animation.core.LinearEasing)), label = "angle")
    androidx.compose.foundation.Canvas(modifier) {
        val st = 2.5.dp.toPx()
        drawArc(color, angle, 270f, false, androidx.compose.ui.geometry.Offset(st / 2, st / 2), androidx.compose.ui.geometry.Size(size.width - st, size.height - st), style = androidx.compose.ui.graphics.drawscope.Stroke(st, cap = androidx.compose.ui.graphics.StrokeCap.Round))
    }
}

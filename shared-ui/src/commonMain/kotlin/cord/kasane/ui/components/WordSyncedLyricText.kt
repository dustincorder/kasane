package cord.kasane.ui.components

import cord.kasane.studio.components.StudioText

import cord.kasane.studio.theme.Studio

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import cord.kasane.music.lyrics.LyricLine
import cord.kasane.music.lyrics.LyricWord
import cord.kasane.music.lyrics.wordsCarryInlineWhitespace
import kotlin.math.abs

private const val AUDIO_OUTPUT_LATENCY_MS = 45L

/**
 * Extrapolates [positionMs] at display frame rate while [enabled] is true without forward
 * ratcheting: gentle drift correction converges smoothly to the player's true clock.
 */
@Composable
fun rememberSmoothLyricPositionMs(positionMs: Long, enabled: Boolean): State<Long> {
    val smooth = remember { mutableLongStateOf(positionMs) }
    val target by rememberUpdatedState(positionMs)
    if (!enabled || positionMs < 0L) {
        smooth.longValue = positionMs
        return smooth
    }
    LaunchedEffect(enabled) {
        var anchorPos = target.toDouble()
        var anchorNanos = 0L
        var rate = 1.0
        var lastSeenTarget = target
        smooth.longValue = target
        while (true) {
            withFrameNanos { frameNanos ->
                if (anchorNanos == 0L) anchorNanos = frameNanos
                val dtMs = (frameNanos - anchorNanos) / 1_000_000.0
                val current = anchorPos + dtMs * rate
                val latest = target
                if (latest != lastSeenTarget) {
                    lastSeenTarget = latest
                    val drift = latest.toDouble() - current
                    if (abs(drift) > 260.0) {
                        anchorPos = latest.toDouble()
                        rate = 1.0
                    } else {
                        anchorPos = current
                        rate = (1.0 + drift / 400.0).coerceIn(0.75, 1.25)
                    }
                    anchorNanos = frameNanos
                    smooth.longValue = anchorPos.toLong()
                } else {
                    val capped = minOf(current, lastSeenTarget + 480.0)
                    smooth.longValue = capped.toLong()
                }
            }
        }
    }
    return smooth
}

private data class WordSegmentBox(
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float,
    val rtl: Boolean,
)

private data class WordVisualSpan(
    val startMs: Long,
    val endMs: Long,
    val nextStartMs: Long,
    val boxes: List<WordSegmentBox>,
)

/**
 * Renders an active word-synced [LyricLine] as a single unbroken [Text] run (preserving native
 * kerning and shaping) and paints a smooth left-to-right accent sweep across each sung word
 * followed by a gentle transition from accent into the settled `onSurface` color.
 */
@Composable
fun WordSyncedLyricText(
    line: LyricLine,
    positionMsState: State<Long>,
    offsetMs: Long,
    style: TextStyle,
    modifier: Modifier = Modifier,
    words: List<LyricWord> = line.words,
    sungColor: Color = Studio.colors.inkPrimary,
    activeColor: Color = Studio.colors.sung,
    // Opaque blend keeps offscreen glyph alpha at 1.0 so SrcIn overlays render at full contrast.
    upcomingColor: Color = Studio.colors.inkSecondary,
) {
    val prepared = remember(words) {
        val inlineWs = wordsCarryInlineWhitespace(words)
        val sb = StringBuilder()
        val charRanges = ArrayList<Pair<Int, Int>>(words.size)
        words.forEachIndexed { idx, w ->
            val rawStart = sb.length
            sb.append(w.text)
            val rawEnd = sb.length
            if (!inlineWs && idx < words.lastIndex) sb.append(' ')
            var visStart = rawStart
            var visEnd = rawEnd
            while (visStart < visEnd && sb[visStart].isWhitespace()) visStart++
            while (visEnd > visStart && sb[visEnd - 1].isWhitespace()) visEnd--
            charRanges += visStart to visEnd
        }
        sb.toString() to charRanges
    }

    var spans by remember(words) { mutableStateOf<List<WordVisualSpan>>(emptyList()) }

    StudioText(
        text = prepared.first,
        style = style,
        color = upcomingColor,
        onTextLayout = { layout: TextLayoutResult ->
            val textLen = prepared.first.length
            val ranges = prepared.second
            spans = words.mapIndexed { idx, word ->
                val wStart = word.startMs
                val nextWordStart = words.getOrNull(idx + 1)?.startMs
                val rawEnd = when {
                    word.endMs > wStart -> word.endMs
                    nextWordStart != null && nextWordStart > wStart -> minOf(nextWordStart, wStart + 380L)
                    line.endMs > wStart -> minOf(line.endMs, wStart + 380L)
                    else -> wStart + 220L
                }
                val wEnd = wStart + (rawEnd - wStart).coerceAtLeast(85L)
                val settleStart = if (nextWordStart != null && nextWordStart > wStart) maxOf(wEnd, minOf(nextWordStart, wEnd + 260L)) else wEnd + 90L

                val (visStart, visEnd) = ranges[idx]
                val boxes = if (textLen == 0 || visStart >= visEnd || visStart >= textLen) {
                    emptyList()
                } else {
                    val safeEnd = visEnd.coerceAtMost(textLen)
                    val firstLine = layout.getLineForOffset(visStart)
                    val lastLine = layout.getLineForOffset(safeEnd - 1)
                    buildList {
                        for (l in firstLine..lastLine) {
                            val segStart = if (l == firstLine) visStart else layout.getLineStart(l)
                            val segEnd = if (l == lastLine) safeEnd - 1 else (layout.getLineEnd(l, visibleEnd = true) - 1).coerceAtLeast(segStart)
                            var left = Float.POSITIVE_INFINITY
                            var right = Float.NEGATIVE_INFINITY
                            for (c in segStart..segEnd) {
                                val b = layout.getBoundingBox(c)
                                if (b.right > b.left) {
                                    if (b.left < left) left = b.left
                                    if (b.right > right) right = b.right
                                }
                            }
                            if (right > left) {
                                val padLeft = if (segStart == 0 || prepared.first[segStart - 1].isWhitespace()) 1f else 0f
                                val padRight = if (segEnd + 1 >= textLen || prepared.first[segEnd + 1].isWhitespace()) 1f else 0f
                                add(
                                    WordSegmentBox(
                                        left = (left - padLeft).coerceAtLeast(0f),
                                        top = layout.getLineTop(l),
                                        right = right + padRight,
                                        bottom = layout.getLineBottom(l),
                                        rtl = layout.getBidiRunDirection(segStart) == androidx.compose.ui.text.style.ResolvedTextDirection.Rtl,
                                    ),
                                )
                            }
                        }
                    }
                }
                WordVisualSpan(wStart, wEnd, settleStart, boxes)
            }
        },
        modifier = modifier
            .graphicsLayer(compositingStrategy = CompositingStrategy.Offscreen)
            .drawWithContent {
                drawContent()
                val currentSpans = spans
                if (currentSpans.isEmpty()) return@drawWithContent
                val t = positionMsState.value - offsetMs - AUDIO_OUTPUT_LATENCY_MS
                val feather = 0.22f
                val settleDurationMs = 180f
                for (span in currentSpans) {
                    if (t <= span.startMs || span.boxes.isEmpty()) continue
                    val duration = (span.endMs - span.startMs).coerceAtLeast(1L)
                    val fill = ((t - span.startMs).toFloat() / duration).coerceIn(0f, 1f)
                    val settle = if (t <= span.nextStartMs) 0f else ((t - span.nextStartMs) / settleDurationMs).coerceIn(0f, 1f)
                    val litColor = if (settle <= 0f) activeColor else lerp(activeColor, sungColor, settle)

                    if (fill >= 1f) {
                        for (box in span.boxes) {
                            drawRect(
                                color = litColor,
                                topLeft = Offset(box.left, box.top),
                                size = Size(box.right - box.left, box.bottom - box.top),
                                blendMode = BlendMode.SrcIn,
                            )
                        }
                    } else {
                        var totalW = 0f
                        for (b in span.boxes) totalW += (b.right - b.left)
                        if (totalW <= 0f) continue
                        var consumedW = 0f
                        for (box in span.boxes) {
                            val bw = box.right - box.left
                            val segStartFrac = consumedW / totalW
                            val segEndFrac = (consumedW + bw) / totalW
                            consumedW += bw
                            val p0Global = fill * (1f + feather) - feather
                            val p1Global = fill * (1f + feather)
                            when {
                                p1Global <= segStartFrac -> Unit
                                p0Global >= segEndFrac -> drawRect(
                                    color = litColor,
                                    topLeft = Offset(box.left, box.top),
                                    size = Size(bw, box.bottom - box.top),
                                    blendMode = BlendMode.SrcIn,
                                )
                                else -> {
                                    val local0 = ((p0Global - segStartFrac) / (segEndFrac - segStartFrac)).coerceIn(0f, 1f)
                                    val local1 = ((p1Global - segStartFrac) / (segEndFrac - segStartFrac)).coerceIn(0f, 1f)
                                    val stops = if (local1 - local0 < 0.005f) {
                                        arrayOf(0f to litColor, local1 to litColor, local1 to upcomingColor, 1f to upcomingColor)
                                    } else {
                                        arrayOf(0f to litColor, local0 to litColor, local1 to upcomingColor, 1f to upcomingColor)
                                    }
                                    drawRect(
                                        brush = Brush.horizontalGradient(
                                            colorStops = stops,
                                            startX = if (box.rtl) box.right else box.left,
                                            endX = if (box.rtl) box.left else box.right,
                                        ),
                                        topLeft = Offset(box.left, box.top),
                                        size = Size(bw, box.bottom - box.top),
                                        blendMode = BlendMode.SrcIn,
                                    )
                                }
                            }
                        }
                    }
                }
            },
    )
}

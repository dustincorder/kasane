package cord.kasane.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.outlined.AccountCircle
import androidx.compose.material.icons.outlined.Devices
import androidx.compose.material.icons.outlined.DownloadDone
import androidx.compose.material.icons.outlined.Explore
import androidx.compose.material.icons.outlined.Lyrics
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

private enum class RibbonTone { SHADOW, BODY, HIGHLIGHT }

private data class SpiralLayer(
    val tx: Float,
    val ty: Float,
    val d: String,
    val tone: RibbonTone,
    val evenOdd: Boolean = false,
)

private val SPIRAL_LAYERS = listOf(
    SpiralLayer(223.985f, 378f, "M20.015 0C1.015 0 -3.985 11 3.015 25C11.015 40 16.015 49 8.015 61C28.015 50 39.015 28 32.015 11L41.015 0L20.015 0Z", RibbonTone.SHADOW),
    SpiralLayer(205f, 378.38f, "M37 0.62C56 -3.38 72 12.62 74 29.62C77 54.62 55 73.62 31 75.62C17 77.62 6 73.62 0 67.62C17 73.62 37 60.62 42 43.62C47 27.62 35 15.62 37 0.62Z", RibbonTone.BODY),
    SpiralLayer(196f, 288f, "M0 53C0 43 15 38 31 39C54 40 81 25 113 0C128 14 122 32 102 45C85 55 65 59 47 63L19 62C9 62 2 59 0 53Z", RibbonTone.SHADOW),
    SpiralLayer(196f, 290f, "M0 51C17 58 91 35 114 19C123 13 128 5 124 0C133 12 127 41 121 61C104 79 78 82 54 98C42 107 35 114 29 109C15 100 7 77 0 51Z", RibbonTone.BODY),
    SpiralLayer(196f, 324f, "M0 17C18 25 57 13 87 0C60 19 35 48 29 75C15 66 7 43 0 17Z", RibbonTone.HIGHLIGHT),
    SpiralLayer(271f, 188f, "M77 0C96 15 94 35 73 49L42 69C27 67 17 56 0 48C40 32 68 19 77 0Z", RibbonTone.SHADOW),
    SpiralLayer(156f, 224.263f, "M0 24.737C8 5.737 49 -4.263 77 1.737C96 5.737 116 15.737 132 22.737C109 32.737 81 43.737 56 45.737C31 48.737 10 43.737 0 24.737Z", RibbonTone.SHADOW),
    SpiralLayer(156f, 204f, "M0 45C15 63 50 56 87 49C138 39 186 21 202 0C214 18 207 45 202 67C179 89 144 102 111 104C75 108 42 108 18 98C10 91 4 69 0 45Z", RibbonTone.BODY),
    SpiralLayer(156f, 249f, "M0 0C16 18 49 11 87 4C60 21 31 40 18 53C9 43 4 24 0 0Z", RibbonTone.HIGHLIGHT),
    SpiralLayer(122f, 59.793f, "M0 64.207C4 44.207 58 18.207 123 6.207C179 -4.793 234 -0.793 256 15.207C271 26.207 268 43.207 257 55.207L228 79.207C197 62.207 161 57.207 124 63.207C81 70.207 44 90.207 22 97.207L0 64.207Z", RibbonTone.SHADOW),
    SpiralLayer(122f, 77f, "M0 47C5 67 45 77 88 71C159 61 236 39 256 19C263 12 264 5 260 0C273 19 269 64 265 82C259 107 220 126 171 137C121 149 65 151 29 135C13 128 7 116 5 98L0 47Z", RibbonTone.BODY),
    SpiralLayer(122f, 124f, "M0 0C5 20 46 30 88 24C127 19 161 10 190 1C149 25 91 48 35 76C15 70 7 55 5 39L0 0Z", RibbonTone.HIGHLIGHT),
    SpiralLayer(120.959f, 59.793f, "M1.041 64.207C5.041 44.207 59.041 18.207 124.041 6.207C180.041 -4.793 235.041 -0.793 257.041 15.207C272.041 26.207 269.041 43.207 258.041 55.207C236.041 80.207 174.041 98.207 115.041 106.207C60.041 113.207 13.041 105.207 3.041 85.207C0.041 78.207 -0.959 71.207 1.041 64.207ZM16.041 65.207C10.041 80.207 43.041 95.207 89.041 93.207C146.041 92.207 218.041 72.207 244.041 51.207C265.041 34.207 256.041 21.207 231.041 15.207C197.041 7.207 155.041 10.207 117.041 18.207C66.041 29.207 25.041 50.207 16.041 65.207Z", RibbonTone.BODY, evenOdd = true),
)

private class ParsedSpiral(val layers: List< Triple<Path, Float, Float> >, val tones: List<RibbonTone>)

private fun rememberParsedSpiral(): ParsedSpiral {
    val layers = ArrayList<Triple<Path, Float, Float>>(SPIRAL_LAYERS.size)
    val tones = ArrayList<RibbonTone>(SPIRAL_LAYERS.size)
    for (spec in SPIRAL_LAYERS) {
        val path = PathParser().parsePathString(spec.d).toPath().apply {
            if (spec.evenOdd) fillType = PathFillType.EvenOdd
        }
        layers += Triple(path, spec.tx, spec.ty)
        tones += spec.tone
    }
    return ParsedSpiral(layers, tones)
}

private fun DrawScope.drawSpiralRibbon(
    parsed: ParsedSpiral,
    shadow: Color,
    body: Color,
    highlight: Color,
) {
    parsed.layers.forEachIndexed { idx, (path, tx, ty) ->
        val color = when (parsed.tones[idx]) {
            RibbonTone.SHADOW -> shadow
            RibbonTone.BODY -> body
            RibbonTone.HIGHLIGHT -> highlight
        }
        withTransform({ translate(tx, ty) }) {
            drawPath(path, color = color)
        }
    }
}

/**
 * Kasane's official spiral-drill emblem rendered as a theme-colored vector mark.
 */
@Composable
fun KasaneSpiralMark(modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    val parsed = remember { rememberParsedSpiral() }
    val shadow = lerp(colors.surfaceContainerHighest, colors.primary, 0.36f)
    val body = lerp(colors.primaryContainer, colors.primary, 0.72f)
    val highlight = colors.primary
    Canvas(modifier) {
        val s = minOf(size.width, size.height) / 512f
        val ox = (size.width - 512f * s) / 2f
        val oy = (size.height - 512f * s) / 2f
        withTransform({
            translate(ox, oy)
            scale(s, s, Offset.Zero)
        }) {
            drawSpiralRibbon(parsed, shadow, body, highlight)
        }
    }
}

/**
 * Original vector hero emblem inspired by Kasane Teto: twin spiral drills flanking studio
 * headphones over a tonal acoustic disc, painted strictly from Material 3 theme tokens.
 */
@Composable
fun KasaneTetoHeroArt(modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    val parsed = remember { rememberParsedSpiral() }
    val stageFill = colors.surfaceContainerHigh
    val stageRing = colors.outlineVariant
    val bandColor = colors.onSurface.copy(alpha = 0.90f)
    val padShell = colors.surfaceContainerHighest
    val shadow = lerp(colors.surfaceContainerHighest, colors.primary, 0.35f)
    val body = lerp(colors.primaryContainer, colors.primary, 0.74f)
    val highlight = colors.primary
    val accentSoft = colors.primaryContainer

    Canvas(modifier) {
        val vw = 300f
        val vh = 216f
        val s = minOf(size.width / vw, size.height / vh)
        val ox = (size.width - vw * s) / 2f
        val oy = (size.height - vh * s) / 2f

        withTransform({
            translate(ox, oy)
            scale(s, s, Offset.Zero)
        }) {
            val cx = vw / 2f
            val cy = 108f

            // Tonal vinyl / acoustic stage rings (crisp geometry, no glows).
            drawCircle(color = stageFill, radius = 88f, center = Offset(cx, cy))
            drawCircle(color = stageRing, radius = 88f, center = Offset(cx, cy), style = Stroke(width = 1.5f))
            drawCircle(color = stageRing.copy(alpha = 0.55f), radius = 68f, center = Offset(cx, cy), style = Stroke(width = 1f))
            drawCircle(color = accentSoft.copy(alpha = 0.55f), radius = 44f, center = Offset(cx, cy))

            // Subtle radial acoustic ticks around the outer ring.
            for (i in 0 until 24) {
                val angle = (i * 15.0) * PI / 180.0
                val innerR = if (i % 3 == 0) 76f else 80f
                val outerR = 84f
                drawLine(
                    color = if (i % 6 == 0) highlight.copy(alpha = 0.55f) else stageRing.copy(alpha = 0.65f),
                    start = Offset(cx + cos(angle).toFloat() * innerR, cy + sin(angle).toFloat() * innerR),
                    end = Offset(cx + cos(angle).toFloat() * outerR, cy + sin(angle).toFloat() * outerR),
                    strokeWidth = if (i % 3 == 0) 1.8f else 1.1f,
                    cap = StrokeCap.Round,
                )
            }

            // Left twin-drill (mirrored spiral ribbon anchored below the left earcup).
            withTransform({
                translate(68f, 74f)
                rotate(14f, pivot = Offset.Zero)
                scale(-0.27f, 0.27f, pivot = Offset.Zero)
                translate(-256f, -68f)
            }) {
                drawSpiralRibbon(parsed, shadow, body, highlight)
            }

            // Right twin-drill (spiral ribbon anchored below the right earcup).
            withTransform({
                translate(232f, 74f)
                rotate(-14f, pivot = Offset.Zero)
                scale(0.27f, 0.27f, pivot = Offset.Zero)
                translate(-256f, -68f)
            }) {
                drawSpiralRibbon(parsed, shadow, body, highlight)
            }

            // Studio headphone arch + inner cushion band.
            drawArc(
                color = bandColor,
                startAngle = 194f,
                sweepAngle = 152f,
                useCenter = false,
                topLeft = Offset(cx - 58f, 34f),
                size = Size(116f, 108f),
                style = Stroke(width = 7.5f, cap = StrokeCap.Round),
            )
            drawArc(
                color = highlight,
                startAngle = 212f,
                sweepAngle = 116f,
                useCenter = false,
                topLeft = Offset(cx - 50f, 42f),
                size = Size(100f, 92f),
                style = Stroke(width = 2.8f, cap = StrokeCap.Round),
            )

            // Signature twin-crest ahoge motif atop the headband.
            val ahoge = Path().apply {
                moveTo(cx - 4f, 34f)
                cubicTo(cx - 14f, 16f, cx + 4f, 8f, cx + 15f, 15f)
                cubicTo(cx + 6f, 17f, cx + 2f, 25f, cx + 3f, 34f)
                close()
            }
            drawPath(ahoge, color = highlight)

            // Left & right angled studio earcups with accent trim.
            fun drawEarcup(x: Float, tilt: Float) {
                withTransform({
                    translate(x, 92f)
                    rotate(tilt, Offset.Zero)
                }) {
                    drawRoundRect(
                        color = padShell,
                        topLeft = Offset(-13f, -24f),
                        size = Size(26f, 48f),
                        cornerRadius = CornerRadius(10f, 10f),
                    )
                    drawRoundRect(
                        color = bandColor,
                        topLeft = Offset(-13f, -24f),
                        size = Size(26f, 48f),
                        cornerRadius = CornerRadius(10f, 10f),
                        style = Stroke(width = 2.2f),
                    )
                    drawLine(
                        color = highlight,
                        start = Offset(0f, -13f),
                        end = Offset(0f, 13f),
                        strokeWidth = 3.2f,
                        cap = StrokeCap.Round,
                    )
                }
            }
            drawEarcup(cx - 56f, 8f)
            drawEarcup(cx + 56f, -8f)

            // Center 5-bar musical pulse inside the acoustic disc.
            val barHeights = floatArrayOf(14f, 28f, 40f, 24f, 14f)
            val barSpacing = 10.5f
            barHeights.forEachIndexed { idx, bh ->
                val bx = cx + (idx - 2) * barSpacing
                drawLine(
                    color = if (idx == 2) highlight else bandColor.copy(alpha = 0.82f),
                    start = Offset(bx, cy - bh / 2f + 4f),
                    end = Offset(bx, cy + bh / 2f + 4f),
                    strokeWidth = 4.2f,
                    cap = StrokeCap.Round,
                )
            }
        }
    }
}

/**
 * Shared expressive empty / error / offline state block with a tonal emblem tile, clear copy
 * and optional primary + secondary recovery actions.
 */
@Composable
fun KasaneEmptyState(
    icon: ImageVector,
    title: String,
    subtitle: String,
    modifier: Modifier = Modifier,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null,
    secondaryActionLabel: String? = null,
    onSecondaryAction: (() -> Unit)? = null,
    compact: Boolean = false,
) {
    val colors = MaterialTheme.colorScheme
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 24.dp, vertical = if (compact) 28.dp else 44.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            modifier = Modifier
                .size(if (compact) 56.dp else 68.dp)
                .clip(RoundedCornerShape(20.dp))
                .background(colors.surfaceContainerLow)
                .border(1.dp, colors.outlineVariant, RoundedCornerShape(20.dp)),
            contentAlignment = Alignment.Center,
        ) {
            Box(
                modifier = Modifier
                    .size(if (compact) 36.dp else 44.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(colors.primaryContainer.copy(alpha = 0.65f)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = colors.primary,
                    modifier = Modifier.size(if (compact) 20.dp else 24.dp),
                )
            }
        }
        Spacer(Modifier.height(16.dp))
        Text(
            text = title,
            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
            color = colors.onSurface,
            textAlign = TextAlign.Center,
        )
        if (subtitle.isNotBlank()) {
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodyMedium,
                color = colors.onSurfaceVariant,
                textAlign = TextAlign.Center,
                modifier = Modifier
                    .padding(top = 6.dp)
                    .widthIn(max = 400.dp),
            )
        }
        if ((actionLabel != null && onAction != null) || (secondaryActionLabel != null && onSecondaryAction != null)) {
            Row(
                modifier = Modifier.padding(top = 18.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (actionLabel != null && onAction != null) {
                    FilledTonalButton(
                        onClick = onAction,
                        shape = MaterialTheme.shapes.small,
                        modifier = Modifier.height(40.dp),
                    ) {
                        Text(actionLabel)
                    }
                }
                if (secondaryActionLabel != null && onSecondaryAction != null) {
                    androidx.compose.material3.OutlinedButton(
                        onClick = onSecondaryAction,
                        shape = MaterialTheme.shapes.small,
                        modifier = Modifier.height(40.dp),
                    ) {
                        Text(secondaryActionLabel)
                    }
                }
            }
        }
    }
}

/**
 * Shared responsive onboarding shell used by both Compose Desktop and Android:
 * two-pane showcase + step card on wide windows (≥ 820 dp), compact scrollable stack on phones
 * and high-UI-scale viewports.
 */
@Composable
fun KasaneOnboardingScaffold(
    step: Int,
    onBackToWelcome: (() -> Unit)?,
    welcomeActions: @Composable ColumnScope.() -> Unit,
    setupControls: @Composable ColumnScope.() -> Unit,
    onFinish: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    BoxWithConstraints(
        modifier = modifier.fillMaxSize().background(colors.background),
        contentAlignment = Alignment.Center,
    ) {
        val wide = maxWidth >= 820.dp && maxHeight >= 500.dp
        if (wide) {
            Row(
                modifier = Modifier
                    .widthIn(max = 940.dp)
                    .fillMaxWidth()
                    .heightIn(max = 580.dp)
                    .padding(horizontal = 32.dp, vertical = 24.dp),
                horizontalArrangement = Arrangement.spacedBy(24.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                OnboardingHeroShowcase(
                    compact = false,
                    modifier = Modifier.weight(1.05f).fillMaxHeight(),
                )
                Surface(
                    color = colors.surfaceContainerLow,
                    shape = RoundedCornerShape(24.dp),
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .border(1.dp, colors.outlineVariant, RoundedCornerShape(24.dp)),
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(horizontal = 28.dp, vertical = 24.dp),
                    ) {
                        OnboardingStepBar(step = step, onBack = if (step > 0) onBackToWelcome else null)
                        Spacer(Modifier.height(16.dp))
                        if (step == 0) {
                            Text(
                                "Connect your music",
                                style = MaterialTheme.typography.headlineSmall.copy(fontWeight = FontWeight.SemiBold),
                            )
                            Text(
                                "Choose how you want to listen on this device.",
                                style = MaterialTheme.typography.bodyMedium,
                                color = colors.onSurfaceVariant,
                                modifier = Modifier.padding(top = 6.dp),
                            )
                            Spacer(Modifier.height(18.dp))
                            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                OnboardingModeOptionCard(
                                    icon = Icons.Outlined.AccountCircle,
                                    title = "YouTube Music account",
                                    subtitle = "Syncs your liked songs, cloud playlists, albums, and personal mixes.",
                                )
                                OnboardingModeOptionCard(
                                    icon = Icons.Outlined.Explore,
                                    title = "Guest mode",
                                    subtitle = "Stream, search, save songs offline, and use Kasane Connect without signing in.",
                                )
                            }
                            Spacer(Modifier.weight(1f))
                            welcomeActions()
                        } else {
                            Text(
                                "Set up Kasane",
                                style = MaterialTheme.typography.headlineSmall.copy(fontWeight = FontWeight.SemiBold),
                            )
                            Text(
                                "Pick how Kasane caches songs and metadata. You can change any of this later in Settings.",
                                style = MaterialTheme.typography.bodySmall,
                                color = colors.onSurfaceVariant,
                                modifier = Modifier.padding(top = 4.dp, bottom = 12.dp),
                            )
                            Column(
                                modifier = Modifier
                                    .weight(1f)
                                    .verticalScroll(rememberScrollState()),
                            ) {
                                setupControls()
                            }
                            Spacer(Modifier.height(12.dp))
                            Button(
                                onClick = onFinish,
                                shape = MaterialTheme.shapes.small,
                                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                            ) {
                                Text("Start listening")
                            }
                        }
                    }
                }
            }
        } else {
            val ultraShort = maxHeight < 520.dp
            if (step == 0) {
                Column(
                    modifier = Modifier
                        .widthIn(max = 520.dp)
                        .fillMaxSize()
                        .padding(horizontal = 24.dp, vertical = if (ultraShort) 12.dp else 24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    OnboardingStepBar(step = step, onBack = null)
                    Spacer(Modifier.height(if (ultraShort) 8.dp else 14.dp))
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth()
                            .verticalScroll(rememberScrollState()),
                        contentAlignment = Alignment.Center,
                    ) {
                        OnboardingHeroShowcase(
                            compact = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                    Spacer(Modifier.height(if (ultraShort) 10.dp else 16.dp))
                    Surface(
                        color = colors.surfaceContainerLow,
                        shape = RoundedCornerShape(20.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .border(1.dp, colors.outlineVariant, RoundedCornerShape(20.dp)),
                    ) {
                        Column(
                            modifier = Modifier.padding(horizontal = 18.dp, vertical = if (ultraShort) 12.dp else 16.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            welcomeActions()
                        }
                    }
                }
            } else {
                Column(
                    modifier = Modifier
                        .widthIn(max = 520.dp)
                        .fillMaxSize()
                        .padding(horizontal = 24.dp, vertical = if (ultraShort) 16.dp else 28.dp),
                ) {
                    OnboardingStepBar(step = step, onBack = onBackToWelcome)
                    Spacer(Modifier.height(if (ultraShort) 10.dp else 16.dp))
                    Text(
                        "Set up Kasane",
                        style = MaterialTheme.typography.headlineSmall.copy(fontWeight = FontWeight.SemiBold),
                    )
                    Text(
                        "Everything here stays adjustable in Settings.",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.onSurfaceVariant,
                        modifier = Modifier.padding(top = 4.dp, bottom = 12.dp),
                    )
                    Surface(
                        color = colors.surfaceContainerLow,
                        shape = RoundedCornerShape(20.dp),
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth()
                            .border(1.dp, colors.outlineVariant, RoundedCornerShape(20.dp)),
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxSize()
                                .verticalScroll(rememberScrollState())
                                .padding(vertical = 6.dp),
                        ) {
                            setupControls()
                        }
                    }
                    Spacer(Modifier.height(14.dp))
                    Button(
                        onClick = onFinish,
                        shape = MaterialTheme.shapes.small,
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                    ) {
                        Text("Start listening")
                    }
                }
            }
        }
    }
}

@Composable
private fun OnboardingModeOptionCard(icon: ImageVector, title: String, subtitle: String) {
    val colors = MaterialTheme.colorScheme
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(colors.surfaceContainer)
            .border(1.dp, colors.outlineVariant.copy(alpha = 0.65f), RoundedCornerShape(12.dp))
            .padding(horizontal = 14.dp, vertical = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Icon(
            icon,
            contentDescription = null,
            tint = colors.primary,
            modifier = Modifier.padding(top = 2.dp).size(20.dp),
        )
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, style = MaterialTheme.typography.titleSmall, color = colors.onSurface)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
        }
    }
}

@Composable
private fun OnboardingStepBar(step: Int, onBack: (() -> Unit)?) {
    val colors = MaterialTheme.colorScheme
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (onBack != null) {
            IconButton(onClick = onBack, modifier = Modifier.size(32.dp)) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back", modifier = Modifier.size(18.dp))
            }
        }
        Text(
            text = if (step == 0) "Step 1 of 2 · Welcome" else "Step 2 of 2 · Setup",
            style = MaterialTheme.typography.labelMedium,
            color = colors.onSurfaceVariant,
            modifier = Modifier.weight(1f),
        )
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            repeat(2) { idx ->
                Box(
                    modifier = Modifier
                        .size(width = if (idx == step) 22.dp else 8.dp, height = 6.dp)
                        .clip(CircleShape)
                        .background(if (idx <= step) colors.primary else colors.outlineVariant),
                )
            }
        }
    }
}

@Composable
private fun OnboardingHeroShowcase(compact: Boolean, modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    Surface(
        color = colors.surfaceContainerLow,
        shape = RoundedCornerShape(if (compact) 20.dp else 24.dp),
        modifier = modifier.border(1.dp, colors.outlineVariant, RoundedCornerShape(if (compact) 20.dp else 24.dp)),
    ) {
        Column(
            modifier = Modifier.padding(horizontal = if (compact) 20.dp else 28.dp, vertical = if (compact) 20.dp else 26.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.SpaceBetween,
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                KasaneTetoHeroArt(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(if (compact) 148.dp else 188.dp),
                )
                Spacer(Modifier.height(if (compact) 8.dp else 12.dp))
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text(
                        "Kasane",
                        style = MaterialTheme.typography.headlineLarge.copy(fontWeight = FontWeight.Bold),
                        color = colors.onSurface,
                    )
                    Surface(
                        color = colors.primaryContainer,
                        shape = RoundedCornerShape(6.dp),
                    ) {
                        Text(
                            "カサネ",
                            style = MaterialTheme.typography.labelMedium,
                            color = colors.onPrimaryContainer,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                        )
                    }
                }
                Text(
                    "Your YouTube Music, offline-first.",
                    style = MaterialTheme.typography.bodyLarge,
                    color = colors.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.padding(top = 4.dp),
                )
            }

            Column(
                modifier = Modifier.fillMaxWidth().padding(top = if (compact) 16.dp else 12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                HorizontalDivider(color = colors.outlineVariant)
                HeroFeatureLine(Icons.Outlined.DownloadDone, "Offline library & smart stream cache")
                HeroFeatureLine(Icons.Outlined.Lyrics, "Word-by-word synced lyrics")
                HeroFeatureLine(Icons.Outlined.Devices, "Seamless handoff with Kasane Connect")
            }
        }
    }
}

@Composable
private fun HeroFeatureLine(icon: ImageVector, label: String) {
    val colors = MaterialTheme.colorScheme
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(
            modifier = Modifier
                .size(28.dp)
                .clip(RoundedCornerShape(8.dp))
                .background(colors.primaryContainer.copy(alpha = 0.6f)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(icon, contentDescription = null, tint = colors.primary, modifier = Modifier.size(16.dp))
        }
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall,
            color = colors.onSurface,
        )
    }
}

/** Shared splash view shown briefly while a stored session is validated on startup. */
@Composable
fun KasaneBrandSplash(modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    Box(modifier.fillMaxSize().background(colors.background), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            KasaneSpiralMark(Modifier.size(72.dp))
            Spacer(Modifier.height(14.dp))
            Text(
                "Kasane",
                style = MaterialTheme.typography.headlineMedium.copy(fontWeight = FontWeight.Bold),
                color = colors.onSurface,
            )
            LinearProgressIndicator(
                modifier = Modifier.padding(top = 20.dp).width(128.dp),
                color = colors.primary,
            )
        }
    }
}

/** Shared onboarding toggle row with optional divider. */
@Composable
fun KasaneOnboardingToggle(
    title: String,
    subtitle: String,
    checked: Boolean,
    showDivider: Boolean = false,
    onChange: (Boolean) -> Unit,
) {
    Column {
        if (showDivider) {
            HorizontalDivider(
                modifier = Modifier.padding(horizontal = 16.dp),
                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f),
            )
        }
        ListItem(
            headlineContent = { Text(title, style = MaterialTheme.typography.titleSmall) },
            supportingContent = {
                Text(
                    subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            },
            trailingContent = { Switch(checked = checked, onCheckedChange = onChange) },
            colors = ListItemDefaults.colors(containerColor = Color.Transparent),
            modifier = Modifier
                .clip(MaterialTheme.shapes.small)
                .clickable(onClickLabel = title) { onChange(!checked) },
        )
    }
}

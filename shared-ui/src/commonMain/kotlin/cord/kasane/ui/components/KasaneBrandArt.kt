package cord.kasane.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp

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

private class ParsedSpiral(val layers: List<Triple<Path, Float, Float>>, val tones: List<RibbonTone>)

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
 * Shared expressive empty/error state with tonal icon badge, clear hierarchy, and optional CTA(s).
 */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
fun KasaneEmptyState(
    icon: ImageVector,
    title: String,
    subtitle: String,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null,
    secondaryActionLabel: String? = null,
    onSecondaryAction: (() -> Unit)? = null,
    compact: Boolean = false,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    BoxWithConstraints(modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        val tight = compact || maxHeight < 380.dp
        val ultraTight = maxHeight < 290.dp
        val pad = when {
            ultraTight -> PaddingValues(horizontal = 20.dp, vertical = 12.dp)
            tight -> PaddingValues(horizontal = 24.dp, vertical = 20.dp)
            else -> PaddingValues(horizontal = 32.dp, vertical = 40.dp)
        }
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .then(if (maxHeight < 340.dp) Modifier.verticalScroll(rememberScrollState()) else Modifier)
                .padding(pad),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            Surface(
                color = colors.surfaceContainerHigh,
                shape = RoundedCornerShape(if (tight) 14.dp else 16.dp),
                modifier = Modifier
                    .size(if (tight) 46.dp else 56.dp)
                    .border(1.dp, colors.outlineVariant, RoundedCornerShape(if (tight) 14.dp else 16.dp)),
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = icon,
                        contentDescription = null,
                        tint = colors.primary,
                        modifier = Modifier.size(if (tight) 22.dp else 26.dp),
                    )
                }
            }
            Spacer(Modifier.height(if (tight) 10.dp else 16.dp))
            Text(
                text = title,
                style = if (tight) MaterialTheme.typography.titleLarge else MaterialTheme.typography.headlineSmall,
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
                        .padding(top = if (tight) 4.dp else 6.dp)
                        .widthIn(max = 400.dp),
                )
            }
            if ((actionLabel != null && onAction != null) || (secondaryActionLabel != null && onSecondaryAction != null)) {
                androidx.compose.foundation.layout.FlowRow(
                    modifier = Modifier.padding(top = if (tight) 14.dp else 22.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (actionLabel != null && onAction != null) {
                        androidx.compose.material3.Button(
                            onClick = onAction,
                            shapes = androidx.compose.material3.ButtonDefaults.shapes(),
                            modifier = Modifier.heightIn(min = 44.dp),
                        ) {
                            Text(actionLabel, style = MaterialTheme.typography.labelLargeEmphasized)
                        }
                    }
                    if (secondaryActionLabel != null && onSecondaryAction != null) {
                        OutlinedButton(
                            onClick = onSecondaryAction,
                            shape = MaterialTheme.shapes.small,
                            modifier = Modifier.heightIn(min = 44.dp),
                        ) {
                            Text(secondaryActionLabel)
                        }
                    }
                }
            }
        }
    }
}

/**
 * Shared two-step onboarding shell for Compose Desktop and Android:
 * - Zero card-in-card borders; clean editorial typography directly on `colors.background`.
 * - Channel-matched Kasane Teto illustration (`heroPainter`: red Teto on stable, blue Teto on nightly)
 *   with smooth vertical alpha dissolve (`BlendMode.DstIn`) on wide desktops and vertical/portrait screens.
 * - Adapts seamlessly across 2K/1080p desktops, vertical phones/monitors, and short/high-scale viewports.
 */
@Composable
fun KasaneOnboardingScaffold(
    step: Int,
    onBackToWelcome: (() -> Unit)?,
    welcomeActions: @Composable ColumnScope.() -> Unit,
    setupControls: @Composable ColumnScope.() -> Unit,
    onFinish: () -> Unit,
    heroPainter: Painter? = null,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    BoxWithConstraints(
        modifier = modifier
            .fillMaxSize()
            .background(colors.background)
            .clipToBounds(),
    ) {
        val wide = maxWidth >= 820.dp && maxHeight >= 500.dp
        val short = maxHeight < 520.dp
        val artAlpha = if (step == 0) 0.94f else 0.16f

        if (wide) {
            Box(
                modifier = Modifier
                    .align(Alignment.Center)
                    .widthIn(max = 1220.dp)
                    .fillMaxSize(),
            ) {
                if (heroPainter != null) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.BottomEnd)
                            .fillMaxWidth(0.50f)
                            .fillMaxHeight(0.95f)
                            .graphicsLayer(compositingStrategy = CompositingStrategy.Offscreen)
                            .drawWithContent {
                                drawContent()
                                drawRect(
                                    brush = Brush.verticalGradient(
                                        0.0f to Color.White,
                                        0.70f to Color.White,
                                        0.99f to Color.Transparent,
                                    ),
                                    blendMode = BlendMode.DstIn,
                                )
                            }
                            .alpha(artAlpha),
                        contentAlignment = Alignment.TopCenter,
                    ) {
                        Image(
                            painter = heroPainter,
                            contentDescription = null,
                            contentScale = ContentScale.FillHeight,
                            alignment = Alignment.TopCenter,
                            modifier = Modifier.fillMaxHeight(1.12f).padding(end = 24.dp),
                        )
                    }
                } else {
                    Box(
                        modifier = Modifier
                            .align(Alignment.BottomEnd)
                            .size(420.dp)
                            .alpha(0.12f),
                    ) {
                        KasaneSpiralMark(Modifier.fillMaxSize())
                    }
                }

                Row(
                    modifier = Modifier
                        .align(Alignment.CenterStart)
                        .fillMaxWidth(0.58f)
                        .fillMaxHeight()
                        .padding(start = 64.dp, end = 24.dp, top = 32.dp, bottom = 32.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (step == 0) {
                        Column(Modifier.widthIn(max = 440.dp)) {
                            KasaneSpiralMark(Modifier.size(60.dp))
                            Spacer(Modifier.height(22.dp))
                            Text(
                                "Kasane",
                                style = MaterialTheme.typography.headlineLarge.copy(fontWeight = FontWeight.Bold),
                                color = colors.onSurface,
                            )
                            Text(
                                "Your YouTube Music, offline-first.",
                                style = MaterialTheme.typography.titleMedium,
                                color = colors.onSurfaceVariant,
                                modifier = Modifier.padding(top = 8.dp, bottom = 32.dp),
                            )
                            Column(Modifier.widthIn(max = 350.dp)) {
                                welcomeActions()
                            }
                        }
                    } else {
                        Column(
                            modifier = Modifier
                                .widthIn(max = 520.dp)
                                .fillMaxHeight(),
                            verticalArrangement = Arrangement.Center,
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                if (onBackToWelcome != null) {
                                    IconButton(onClick = onBackToWelcome, modifier = Modifier.size(36.dp)) {
                                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                                    }
                                    Spacer(Modifier.width(6.dp))
                                }
                                Text(
                                    "Set up Kasane",
                                    style = MaterialTheme.typography.headlineMedium.copy(fontWeight = FontWeight.SemiBold),
                                )
                            }
                            Text(
                                "Everything here stays adjustable in Settings.",
                                style = MaterialTheme.typography.bodySmall,
                                color = colors.onSurfaceVariant,
                                modifier = Modifier.padding(start = if (onBackToWelcome != null) 42.dp else 0.dp, top = 2.dp, bottom = 16.dp),
                            )
                            HorizontalDivider(color = colors.outlineVariant)
                            Column(
                                modifier = Modifier
                                    .weight(1f, fill = false)
                                    .verticalScroll(rememberScrollState()),
                            ) {
                                setupControls()
                            }
                            Spacer(Modifier.height(24.dp))
                            Button(
                                onClick = onFinish,
                                shape = RoundedCornerShape(10.dp),
                                modifier = Modifier.widthIn(max = 320.dp).fillMaxWidth().heightIn(min = 48.dp),
                            ) {
                                Text("Start listening")
                            }
                        }
                    }
                }
            }
        } else {
            // Vertical / portrait / compact single-column layout
            if (step == 0) {
                if (!short && heroPainter != null) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.TopCenter)
                            .fillMaxWidth()
                            .fillMaxHeight(0.68f)
                            .offset(x = 34.dp, y = 8.dp)
                            .graphicsLayer(compositingStrategy = CompositingStrategy.Offscreen)
                            .drawWithContent {
                                drawContent()
                                drawRect(
                                    brush = Brush.verticalGradient(
                                        0.0f to Color.White,
                                        0.48f to Color.White,
                                        0.94f to Color.Transparent,
                                    ),
                                    blendMode = BlendMode.DstIn,
                                )
                            }
                            .alpha(artAlpha),
                        contentAlignment = Alignment.TopEnd,
                    ) {
                        Image(
                            painter = heroPainter,
                            contentDescription = null,
                            contentScale = ContentScale.FillWidth,
                            alignment = Alignment.TopCenter,
                            modifier = Modifier.widthIn(max = 300.dp).fillMaxWidth(0.78f),
                        )
                    }
                }

                Column(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .widthIn(max = 460.dp)
                        .fillMaxSize()
                        .padding(horizontal = 28.dp, vertical = if (short) 14.dp else 28.dp),
                ) {
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth()
                            .verticalScroll(rememberScrollState()),
                        verticalArrangement = if (short) Arrangement.Center else Arrangement.Bottom,
                    ) {
                        KasaneSpiralMark(Modifier.size(if (short) 38.dp else 44.dp))
                        Spacer(Modifier.height(if (short) 8.dp else 12.dp))
                        Text(
                            "Kasane",
                            style = MaterialTheme.typography.headlineLarge.copy(fontWeight = FontWeight.Bold),
                            color = colors.onSurface,
                        )
                        Text(
                            "Your YouTube Music, offline-first.",
                            style = MaterialTheme.typography.bodyLarge,
                            color = colors.onSurfaceVariant,
                            modifier = Modifier.padding(top = 6.dp, bottom = if (short) 14.dp else 24.dp),
                        )
                    }
                    welcomeActions()
                }
            } else {
                Column(
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .widthIn(max = 480.dp)
                        .fillMaxSize()
                        .padding(horizontal = 24.dp, vertical = if (short) 14.dp else 24.dp),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (onBackToWelcome != null) {
                            IconButton(onClick = onBackToWelcome, modifier = Modifier.size(36.dp)) {
                                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                            }
                            Spacer(Modifier.width(4.dp))
                        }
                        Text(
                            "Set up Kasane",
                            style = MaterialTheme.typography.headlineSmall.copy(fontWeight = FontWeight.SemiBold),
                        )
                    }
                    Text(
                        "Everything here stays adjustable in Settings.",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.onSurfaceVariant,
                        modifier = Modifier.padding(start = if (onBackToWelcome != null) 40.dp else 0.dp, bottom = 14.dp),
                    )
                    HorizontalDivider(color = colors.outlineVariant)
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth()
                            .verticalScroll(rememberScrollState()),
                    ) {
                        setupControls()
                    }
                    Spacer(Modifier.height(14.dp))
                    Button(
                        onClick = onFinish,
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                    ) {
                        Text("Start listening")
                    }
                }
            }
        }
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
    KasaneSettingsSwitch(title, subtitle, checked, onChange = onChange)
}

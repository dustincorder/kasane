package cord.kasane.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.outlined.Air
import androidx.compose.material.icons.outlined.AutoAwesomeMotion
import androidx.compose.material.icons.outlined.Bolt
import androidx.compose.material.icons.outlined.CenterFocusStrong
import androidx.compose.material.icons.outlined.GraphicEq
import androidx.compose.material.icons.outlined.LocalFireDepartment
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Spa
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material.icons.outlined.WaterDrop
import androidx.compose.material.icons.outlined.WbSunny
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import cord.kasane.music.profile.Mood
import cord.kasane.music.profile.MoodMode
import cord.kasane.music.profile.MoodVector
import cord.kasane.music.profile.SessionMood
import kotlin.math.roundToInt

val Mood.displayName: String
    get() = when (this) {
        Mood.ENERGETIC -> "Energetic"
        Mood.RELAXED -> "Relaxed"
        Mood.MELANCHOLIC -> "Melancholic"
        Mood.EUPHORIC -> "Euphoric"
        Mood.AGGRESSIVE -> "Aggressive"
        Mood.ATMOSPHERIC -> "Atmospheric"
        Mood.FOCUSED -> "Focused"
    }

val Mood.shortDescription: String
    get() = when (this) {
        Mood.ENERGETIC -> "Upbeat, fast tempo, high drive"
        Mood.RELAXED -> "Calm, unhurried, warm"
        Mood.MELANCHOLIC -> "Reflective, minor-key, quiet"
        Mood.EUPHORIC -> "Bright, uplifting, major-key"
        Mood.AGGRESSIVE -> "Heavy, intense, driving"
        Mood.ATMOSPHERIC -> "Spacious, ambient, textured"
        Mood.FOCUSED -> "Steady rhythm for concentration"
    }

val Mood.icon: ImageVector
    get() = when (this) {
        Mood.ENERGETIC -> Icons.Outlined.Bolt
        Mood.RELAXED -> Icons.Outlined.Spa
        Mood.MELANCHOLIC -> Icons.Outlined.WaterDrop
        Mood.EUPHORIC -> Icons.Outlined.WbSunny
        Mood.AGGRESSIVE -> Icons.Outlined.LocalFireDepartment
        Mood.ATMOSPHERIC -> Icons.Outlined.Air
        Mood.FOCUSED -> Icons.Outlined.CenterFocusStrong
    }

data class MoodShare(
    val mood: Mood,
    val weight: Float,
    val percent: Int,
)

data class SessionMoodSummary(
    val mode: MoodMode,
    /** False when AUTO has no meaningful evidence yet (uniform 0-confidence initial state). */
    val hasSignal: Boolean,
    /** Salient mood components in descending weight order (1 when pure, 2–3 when mixed). */
    val components: List<MoodShare>,
    /** Honest compact label: never flattens a genuine mix into a single category. */
    val chipLabel: String,
    /** Expanded human-readable summary for the picker sheet/dialog. */
    val detailLabel: String,
) {
    val isMixed: Boolean get() = components.size > 1
}

object MoodPresentation {
    private const val MIN_SESSION_CONFIDENCE = 0.15f
    private const val MIN_TRACK_CONFIDENCE = 0.22f

    /**
     * Summarizes [session] honestly:
     * - Low-confidence AUTO (`confidence < 0.15`) reports "Mood · Auto" instead of fabricating a dominant label.
     * - Mixed vectors surface their top 2–3 salient categories with normalized percentages.
     */
    fun summarize(session: SessionMood): SessionMoodSummary {
        val manual = session.mode == MoodMode.MANUAL
        if (!manual && session.vector.confidence < MIN_SESSION_CONFIDENCE) {
            return SessionMoodSummary(
                mode = MoodMode.AUTO,
                hasSignal = false,
                components = emptyList(),
                chipLabel = "Mood · Auto",
                detailLabel = "Adapts automatically as you finish songs",
            )
        }
        val sorted = Mood.entries
            .map { it to session.vector[it] }
            .sortedByDescending { it.second }
        val topWeight = sorted.first().second
        val salient = if (manual) {
            sorted.filter { (_, w) -> w >= 0.08f }.take(3).ifEmpty { listOf(sorted.first()) }
        } else {
            sorted.filter { (_, w) -> w >= 0.16f && w >= topWeight * 0.40f }.take(3).ifEmpty { listOf(sorted.first()) }
        }

        val salientSum = salient.sumOf { it.second.toDouble() }.toFloat().coerceAtLeast(0.001f)
        val rawPercents = salient.map { ((it.second / salientSum) * 100f).roundToInt() }.toMutableList()
        val diff = 100 - rawPercents.sum()
        if (rawPercents.isNotEmpty()) rawPercents[0] = (rawPercents[0] + diff).coerceAtLeast(1)

        val shares = salient.mapIndexed { i, (m, w) -> MoodShare(m, w / salientSum, rawPercents[i]) }
        val namesShort = shares.take(2).joinToString(" + ") { it.mood.displayName } +
            if (shares.size > 2) " +${shares.size - 2}" else ""
        val prefix = if (manual) "Manual" else "Auto"
        val detail = if (shares.size == 1) {
            shares.first().mood.displayName
        } else {
            shares.joinToString(" · ") { "${it.mood.displayName} ${it.percent}%" }
        }
        return SessionMoodSummary(
            mode = session.mode,
            hasSignal = true,
            components = shares,
            chipLabel = "$prefix · $namesShort",
            detailLabel = detail,
        )
    }

    /**
     * Salient 1–2 mood categories for a single analyzed track, or empty when absent/uncertain.
     */
    fun trackMoods(vector: MoodVector?): List<Mood> {
        if (vector == null || vector.confidence < MIN_TRACK_CONFIDENCE) return emptyList()
        val sorted = Mood.entries
            .map { it to vector[it] }
            .sortedByDescending { it.second }
        val first = sorted[0]
        val second = sorted[1]
        return if (second.second >= 0.20f && second.second >= first.second * 0.68f) {
            listOf(first.first, second.first)
        } else {
            listOf(first.first)
        }
    }

    fun trackLabel(vector: MoodVector?): String? {
        val moods = trackMoods(vector)
        if (moods.isEmpty()) return null
        return moods.joinToString(" · ") { it.displayName }
    }
}

/**
 * Compact session-mood indicator chip for Home and Now Playing headers.
 * Visually distinguishes AUTO (neutral surface + outline) from MANUAL (accent primaryContainer),
 * shows mixed moods honestly, and offers a direct 1-tap reset when manual override is active.
 */
@Composable
fun SessionMoodChip(
    session: SessionMood,
    onClick: () -> Unit,
    onResetToAuto: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    val summary = remember(session) { MoodPresentation.summarize(session) }
    val manual = summary.mode == MoodMode.MANUAL
    val container = if (manual) colors.primaryContainer else colors.surfaceContainerHigh
    val border = if (manual) colors.primary.copy(alpha = 0.7f) else colors.outlineVariant
    val contentColor = if (manual) colors.onPrimaryContainer else colors.onSurface
    val iconTint = if (manual) colors.primary else colors.onSurfaceVariant
    val leadIcon = when {
        manual && summary.isMixed -> Icons.Outlined.Tune
        summary.components.size == 1 -> summary.components.first().mood.icon
        summary.isMixed -> Icons.Outlined.AutoAwesomeMotion
        else -> Icons.Outlined.GraphicEq
    }

    Surface(
        color = container,
        shape = MaterialTheme.shapes.small,
        modifier = modifier
            .height(34.dp)
            .border(1.dp, border, MaterialTheme.shapes.small)
            .clip(MaterialTheme.shapes.small)
            .clickable(onClickLabel = "Listening mood", onClick = onClick)
            .semantics { contentDescription = "Listening mood: ${summary.chipLabel}" },
    ) {
        Row(
            modifier = Modifier.padding(
                start = 10.dp,
                end = if (manual && onResetToAuto != null) 4.dp else 10.dp,
            ),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Icon(
                imageVector = leadIcon,
                contentDescription = null,
                tint = iconTint,
                modifier = Modifier.size(16.dp),
            )
            Text(
                text = summary.chipLabel,
                style = MaterialTheme.typography.labelMedium.copy(
                    fontWeight = if (manual) FontWeight.SemiBold else FontWeight.Medium,
                ),
                color = contentColor,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.widthIn(max = 220.dp),
            )
            if (manual && onResetToAuto != null) {
                Box(
                    modifier = Modifier
                        .size(24.dp)
                        .clip(CircleShape)
                        .clickable(onClickLabel = "Reset mood to automatic", onClick = onResetToAuto),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = Icons.Filled.Close,
                        contentDescription = "Reset mood to automatic",
                        tint = contentColor.copy(alpha = 0.8f),
                        modifier = Modifier.size(14.dp),
                    )
                }
            }
        }
    }
}

/**
 * Unobtrusive mood badge for an analyzed track (shown in Now Playing metadata and Queue rows).
 * Renders nothing when [vector] is null or low-confidence.
 */
@Composable
fun TrackMoodTag(
    vector: MoodVector?,
    modifier: Modifier = Modifier,
    compact: Boolean = false,
    singleLabelWhenCompact: Boolean = false,
) {
    val allMoods = remember(vector) { MoodPresentation.trackMoods(vector) }
    if (allMoods.isEmpty()) return
    val moods = if (compact && singleLabelWhenCompact) allMoods.take(1) else allMoods
    val colors = MaterialTheme.colorScheme
    val label = moods.joinToString(" · ") { it.displayName }
    Surface(
        color = colors.surfaceContainerHighest,
        shape = RoundedCornerShape(6.dp),
        modifier = modifier,
    ) {
        Row(
            modifier = Modifier.padding(
                horizontal = if (compact) 6.dp else 8.dp,
                vertical = if (compact) 2.dp else 3.dp,
            ),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Icon(
                imageVector = moods.first().icon,
                contentDescription = null,
                tint = colors.onSurfaceVariant,
                modifier = Modifier.size(if (compact) 12.dp else 14.dp),
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = colors.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/**
 * Shared body for the session-mood picker (hosted inside a ModalBottomSheet on Android and a
 * Dialog on Compose Desktop). Supports:
 * - Viewing current AUTO/MANUAL mixed distribution
 * - Picking any single category or blending up to 3 categories with adjustable weights
 * - Instant 1-tap reset to AUTO inference
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun MoodSelectorContent(
    session: SessionMood,
    onOverrideMood: (MoodVector) -> Unit,
    onResetToAuto: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    val summary = remember(session) { MoodPresentation.summarize(session) }
    val manual = session.mode == MoodMode.MANUAL

    // Active manual selection: moods with meaningful weight in manual mode (empty when AUTO).
    val selectedWeights: Map<Mood, Float> = remember(session) {
        if (!manual) emptyMap()
        else Mood.entries
            .map { it to session.vector[it] }
            .filter { it.second >= 0.08f }
            .toMap()
    }

    fun toggleCategory(mood: Mood) {
        val next = LinkedHashMap(selectedWeights)
        if (mood in next) {
            if (next.size <= 1) {
                onResetToAuto()
                return
            }
            next.remove(mood)
        } else {
            if (next.size >= 3) {
                // Keep at most 3 blended categories so a manual mix stays meaningful, not uniform.
                val weakest = next.entries.minByOrNull { it.value }?.key
                if (weakest != null) next.remove(weakest)
            }
            next[mood] = 0.5f
        }
        onOverrideMood(MoodVector.of(*next.entries.map { it.key to it.value }.toTypedArray(), confidence = 1f))
    }

    fun updateWeight(mood: Mood, newWeight: Float) {
        val next = LinkedHashMap(selectedWeights)
        next[mood] = newWeight.coerceIn(0.15f, 1f)
        onOverrideMood(MoodVector.of(*next.entries.map { it.key to it.value }.toTypedArray(), confidence = 1f))
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        // Current state summary + Auto reset
        Surface(
            color = if (manual) colors.primaryContainer.copy(alpha = 0.45f) else colors.surfaceContainer,
            shape = MaterialTheme.shapes.medium,
            modifier = Modifier
                .fillMaxWidth()
                .border(
                    1.dp,
                    if (manual) colors.primary.copy(alpha = 0.55f) else colors.outlineVariant,
                    MaterialTheme.shapes.medium,
                ),
        ) {
            Column(
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Icon(
                        imageVector = if (manual) Icons.Outlined.Tune else Icons.Outlined.GraphicEq,
                        contentDescription = null,
                        tint = colors.primary,
                        modifier = Modifier.size(20.dp),
                    )
                    Column(Modifier.weight(1f)) {
                        Text(
                            text = if (manual) "Manual mood override" else "Automatic session mood",
                            style = MaterialTheme.typography.titleSmall,
                            color = colors.onSurface,
                        )
                        Text(
                            text = summary.detailLabel,
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.onSurfaceVariant,
                        )
                    }
                    if (manual) {
                        FilledTonalButton(
                            onClick = onResetToAuto,
                            shape = MaterialTheme.shapes.small,
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
                            modifier = Modifier.height(34.dp),
                        ) {
                            Icon(Icons.Outlined.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Auto", style = MaterialTheme.typography.labelMedium)
                        }
                    }
                }

                // Segmented proportion bar when 2+ salient moods are active
                if (summary.components.size > 1) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(6.dp)
                            .clip(CircleShape)
                            .background(colors.surfaceContainerHighest),
                        horizontalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        summary.components.forEachIndexed { idx, share ->
                            val alpha = (1f - idx * 0.28f).coerceAtLeast(0.38f)
                            Box(
                                modifier = Modifier
                                    .weight(share.weight.coerceAtLeast(0.05f))
                                    .fillMaxHeight()
                                    .background(colors.primary.copy(alpha = alpha)),
                            )
                        }
                    }
                }
            }
        }

        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
                text = "Choose a mood or blend up to 3",
                style = MaterialTheme.typography.labelLarge,
                color = colors.onSurfaceVariant,
            )
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Mood.entries.forEach { mood ->
                    val picked = mood in selectedWeights
                    val inferredSalient = !manual && summary.components.any { it.mood == mood }
                    MoodCategoryTile(
                        mood = mood,
                        selected = picked,
                        inferredHighlight = inferredSalient,
                        onClick = { toggleCategory(mood) },
                    )
                }
            }
        }

        // Mix balance controls when 2+ manual categories are blended
        if (manual && selectedWeights.size >= 2) {
            HorizontalDivider(color = colors.outlineVariant)
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    text = "Mix balance",
                    style = MaterialTheme.typography.labelLarge,
                    color = colors.onSurfaceVariant,
                )
                val total = selectedWeights.values.sum().coerceAtLeast(0.001f)
                selectedWeights.entries.forEach { (mood, rawW) ->
                    val pct = ((rawW / total) * 100f).roundToInt()
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Icon(
                            mood.icon,
                            contentDescription = null,
                            tint = colors.primary,
                            modifier = Modifier.size(16.dp),
                        )
                        Text(
                            mood.displayName,
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.width(96.dp),
                        )
                        KasaneSlider(
                            value = rawW.coerceIn(0.15f, 1f),
                            valueRange = 0.15f..1f,
                            compact = true,
                            onValueChange = { updateWeight(mood, it) },
                            modifier = Modifier.weight(1f),
                        )
                        Text(
                            "$pct%",
                            style = MaterialTheme.typography.labelSmall,
                            color = colors.onSurfaceVariant,
                            modifier = Modifier.width(36.dp),
                        )
                    }
                }
            }
        }

        Text(
            text = "Musical mood reflects listening direction — computed locally on this device from audio features and completed plays.",
            style = MaterialTheme.typography.bodySmall,
            color = colors.onSurfaceVariant,
        )
    }
}

@Composable
private fun MoodCategoryTile(
    mood: Mood,
    selected: Boolean,
    inferredHighlight: Boolean,
    onClick: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val bg = when {
        selected -> colors.primaryContainer
        inferredHighlight -> colors.secondaryContainer.copy(alpha = 0.55f)
        else -> colors.surfaceContainer
    }
    val border = when {
        selected -> colors.primary
        inferredHighlight -> colors.outline
        else -> colors.outlineVariant
    }
    val titleColor = if (selected) colors.onPrimaryContainer else colors.onSurface
    val iconTint = if (selected || inferredHighlight) colors.primary else colors.onSurfaceVariant

    Surface(
        color = bg,
        shape = MaterialTheme.shapes.small,
        modifier = Modifier
            .border(1.dp, border, MaterialTheme.shapes.small)
            .clip(MaterialTheme.shapes.small)
            .clickable(onClickLabel = "Select ${mood.displayName}", onClick = onClick),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(mood.icon, contentDescription = null, tint = iconTint, modifier = Modifier.size(18.dp))
            Column {
                Text(
                    text = mood.displayName,
                    style = MaterialTheme.typography.labelLarge.copy(
                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                    ),
                    color = titleColor,
                )
                Text(
                    text = mood.shortDescription,
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.onSurfaceVariant,
                    maxLines = 1,
                )
            }
        }
    }
}

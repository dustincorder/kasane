package cord.kasane.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.CompareArrows
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import cord.kasane.music.automix.AutomixSettings
import cord.kasane.music.automix.AutomixTools
import cord.kasane.music.automix.MixAggression
import cord.kasane.music.automix.MixMode
import cord.kasane.music.automix.MoodStrictness
import cord.kasane.music.automix.SmartMixVibe
import cord.kasane.ui.components.KasaneChoiceChip
import cord.kasane.ui.components.KasaneSlider
import kotlin.math.roundToInt

/** User-facing title for each [MixMode] (shared across Settings, Now Playing, and Queue). */
val MixMode.displayTitle: String
    get() = when (this) {
        MixMode.OFF -> "Off"
        MixMode.GAPLESS -> "Gapless"
        MixMode.CROSSFADE -> "Crossfade"
        MixMode.AUTOMIX -> "Automix"
        MixMode.SMART_MIX -> "Smart Mix"
    }

/** Plain-language 5-second explanation of what each [MixMode] actually does — zero DSP jargon. */
val MixMode.plainDescription: String
    get() = when (this) {
        MixMode.OFF -> "Songs play start to finish with standard pauses."
        MixMode.GAPLESS -> "Removes dead silence between songs — ideal for live and concept albums."
        MixMode.CROSSFADE -> "Overlaps the end of each song into the next using a fixed timer."
        MixMode.AUTOMIX -> "Blends your queue at natural intro and outro points without adding songs."
        MixMode.SMART_MIX -> "Automix transitions, plus Kasane continues with matching songs when your queue ends."
    }

val MixAggression.displayTitle: String
    get() = when (this) {
        MixAggression.SMOOTH -> "Smooth"
        MixAggression.BALANCED -> "Balanced"
        MixAggression.EXPERIMENTAL -> "Experimental"
    }

val MixAggression.plainDescription: String
    get() = when (this) {
        MixAggression.SMOOTH -> "Keeps tempo, key, and mood closely matched for seamless flow."
        MixAggression.BALANCED -> "Prioritizes musical fit while allowing natural variety."
        MixAggression.EXPERIMENTAL -> "Welcomes bolder tempo and energy shifts between songs."
    }

val MoodStrictness.displayTitle: String
    get() = when (this) {
        MoodStrictness.STRICT -> "Strict"
        MoodStrictness.BALANCED -> "Balanced"
        MoodStrictness.LOOSE -> "Loose"
    }

val MoodStrictness.plainDescription: String
    get() = when (this) {
        MoodStrictness.STRICT -> "Strongly favors tracks matching your manually chosen mood."
        MoodStrictness.BALANCED -> "Steers toward your chosen mood without locking out good transitions."
        MoodStrictness.LOOSE -> "Treats your manual mood as a gentle hint."
    }

val SmartMixVibe.displayTitle: String
    get() = when (this) {
        SmartMixVibe.AUTO -> "Auto"
        SmartMixVibe.HIGH_ENERGY -> "High energy"
        SmartMixVibe.CHILL -> "Chill"
        SmartMixVibe.INSTRUMENTAL -> "Instrumental"
        SmartMixVibe.NIGHT_DRIVE -> "Night drive"
        SmartMixVibe.ENERGY_ARC -> "Energy arc"
        SmartMixVibe.WORKOUT -> "Workout"
    }

val SmartMixVibe.plainDescription: String
    get() = when (this) {
        SmartMixVibe.AUTO -> "Follows your session mood automatically or from your manual mood pick."
        SmartMixVibe.HIGH_ENERGY -> "Upbeat tempo and high-impact tracks for workouts and club flow."
        SmartMixVibe.CHILL -> "Laid-back, warm, unhurried grooves."
        SmartMixVibe.INSTRUMENTAL -> "Prefers low-vocal beats and textures for focus."
        SmartMixVibe.NIGHT_DRIVE -> "Steady mid-tempo pulse with dark, atmospheric character."
        SmartMixVibe.ENERGY_ARC -> "Builds from warm openers to a peak and lands smoothly."
        SmartMixVibe.WORKOUT -> "Driving 125–150 BPM momentum with sustained energy."
    }

/** Human-language transition tool label — never leaks raw enum names into UI. */
val AutomixTools.TransitionTool.displayLabel: String
    get() = when (this) {
        AutomixTools.TransitionTool.BASS_SWAP -> "Bass swap"
        AutomixTools.TransitionTool.CROSSFADE -> "Smooth blend"
        AutomixTools.TransitionTool.VOCAL_HANDOFF -> "Vocal handoff"
        AutomixTools.TransitionTool.BEAT_CUT -> "Beat cut"
        AutomixTools.TransitionTool.ECHO_OUT -> "Echo fade"
        AutomixTools.TransitionTool.FILTER_SWEEP -> "Filter sweep"
        AutomixTools.TransitionTool.VINYL_BRAKE -> "Vinyl brake"
    }

/** Compact one-line summary for Settings rows and player status pills. */
fun automixSummary(settings: AutomixSettings): String {
    val secs = settings.crossfadeSec.roundToInt().coerceIn(2, 12)
    return when (settings.mode) {
        MixMode.OFF -> "Off"
        MixMode.GAPLESS -> "Gapless"
        MixMode.CROSSFADE -> "Crossfade · ${secs}s"
        MixMode.AUTOMIX -> "Automix · ${secs}s"
        MixMode.SMART_MIX -> buildString {
            append("Smart Mix")
            if (settings.vibe != SmartMixVibe.AUTO) append(" · ${settings.vibe.displayTitle}")
            append(" · ${secs}s")
            if (!settings.onlineCandidates) append(" · Offline")
        }
    }
}

/**
 * Shared Automix settings surface for Android and Compose Desktop:
 * - 1-tap master switch (remembers the last active mode so toggling off/on never loses user choice)
 * - 5-mode radio selector with clear, jargon-free 1-line explanations
 * - Contextual fade-length slider (2–12 s) for overlapping modes
 * - Contextual matching style & offline-only candidate gate for Smart Mix
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AutomixSection(
    settings: AutomixSettings,
    onChange: (AutomixSettings) -> Unit,
    modifier: Modifier = Modifier,
    compact: Boolean = false,
) {
    val colors = MaterialTheme.colorScheme
    var rememberedActiveMode by remember {
        mutableStateOf(settings.mode.takeIf { it != MixMode.OFF } ?: MixMode.AUTOMIX)
    }
    if (settings.mode != MixMode.OFF && rememberedActiveMode != settings.mode) {
        rememberedActiveMode = settings.mode
    }
    val isEnabled = settings.mode != MixMode.OFF
    val usesFade = settings.mode == MixMode.CROSSFADE || settings.mode == MixMode.AUTOMIX || settings.mode == MixMode.SMART_MIX
    var dragSeconds by remember(settings.crossfadeSec) { mutableStateOf<Float?>(null) }
    val displaySec = (dragSeconds ?: settings.crossfadeSec.toFloat()).roundToInt().coerceIn(2, 12)

    Column(
        modifier = modifier.fillMaxWidth().padding(horizontal = if (compact) 4.dp else 16.dp, vertical = if (compact) 4.dp else 8.dp),
        verticalArrangement = Arrangement.spacedBy(if (compact) 10.dp else 14.dp),
    ) {
        // Quick 1-tap enable / disable row
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(MaterialTheme.shapes.small)
                .clickable(role = Role.Switch) {
                    val nextMode = if (isEnabled) MixMode.OFF else rememberedActiveMode
                    onChange(settings.copy(mode = nextMode))
                }
                .padding(vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text("Seamless transitions", style = MaterialTheme.typography.titleSmall)
                Text(
                    if (isEnabled) "Active: ${automixSummary(settings)}"
                    else "Turn on to blend tracks without gaps or pauses",
                    style = MaterialTheme.typography.bodySmall,
                    color = if (isEnabled) colors.primary else colors.onSurfaceVariant,
                )
            }
            Switch(
                checked = isEnabled,
                onCheckedChange = { checked ->
                    val nextMode = if (checked) rememberedActiveMode else MixMode.OFF
                    onChange(settings.copy(mode = nextMode))
                },
            )
        }

        HorizontalDivider(color = colors.outlineVariant)

        // 5-mode picker with plain-English 1-line explanations
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
                "Transition mode",
                style = MaterialTheme.typography.labelLarge,
                color = colors.onSurfaceVariant,
                modifier = Modifier.padding(bottom = 2.dp),
            )
            MixMode.entries.forEach { mode ->
                val selected = settings.mode == mode
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(MaterialTheme.shapes.small)
                        .clickable(role = Role.RadioButton) { onChange(settings.copy(mode = mode)) }
                        .padding(horizontal = 4.dp, vertical = 7.dp),
                    verticalAlignment = Alignment.Top,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    RadioButton(
                        selected = selected,
                        onClick = null,
                        modifier = Modifier.padding(top = 2.dp),
                    )
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            mode.displayTitle,
                            style = MaterialTheme.typography.titleSmall,
                            color = if (selected) colors.primary else colors.onSurface,
                        )
                        Text(
                            mode.plainDescription,
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.onSurfaceVariant,
                        )
                    }
                }
            }
        }

        if (usesFade) {
            HorizontalDivider(color = colors.outlineVariant)
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text("Crossfade length", style = MaterialTheme.typography.titleSmall)
                        Text(
                            if (settings.mode == MixMode.CROSSFADE) "Fixed overlap time between consecutive songs"
                            else "Target overlap window when blending song intros and outros",
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.onSurfaceVariant,
                        )
                    }
                    Text(
                        "$displaySec s",
                        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                        color = colors.primary,
                        modifier = Modifier.padding(start = 12.dp),
                    )
                }
                KasaneSlider(
                    value = dragSeconds ?: settings.crossfadeSec.toFloat().coerceIn(2f, 12f),
                    onValueChange = { raw ->
                        val snapped = raw.roundToInt().coerceIn(2, 12).toFloat()
                        dragSeconds = snapped
                        onChange(settings.copy(crossfadeSec = snapped.toDouble()))
                    },
                    onValueChangeFinished = {
                        dragSeconds?.let { onChange(settings.copy(crossfadeSec = it.roundToInt().coerceIn(2, 12).toDouble())) }
                        dragSeconds = null
                    },
                    valueRange = 2f..12f,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }

        if (settings.mode == MixMode.SMART_MIX) {
            HorizontalDivider(color = colors.outlineVariant)
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Mix vibe", style = MaterialTheme.typography.titleSmall)
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    SmartMixVibe.entries.forEach { vibe ->
                        KasaneChoiceChip(
                            label = vibe.displayTitle,
                            selected = settings.vibe == vibe,
                            onClick = { onChange(settings.copy(vibe = vibe)) },
                        )
                    }
                }
                Text(
                    settings.vibe.plainDescription,
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.onSurfaceVariant,
                )
            }

            HorizontalDivider(color = colors.outlineVariant)
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Matching style", style = MaterialTheme.typography.titleSmall)
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    MixAggression.entries.forEach { level ->
                        KasaneChoiceChip(
                            label = level.displayTitle,
                            selected = settings.aggression == level,
                            onClick = { onChange(settings.copy(aggression = level)) },
                        )
                    }
                }
                Text(
                    settings.aggression.plainDescription,
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.onSurfaceVariant,
                )
            }

            if (!compact) {
                HorizontalDivider(color = colors.outlineVariant)
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Manual mood strength", style = MaterialTheme.typography.titleSmall)
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        MoodStrictness.entries.forEach { level ->
                            KasaneChoiceChip(
                                label = level.displayTitle,
                                selected = settings.moodStrictness == level,
                                onClick = { onChange(settings.copy(moodStrictness = level)) },
                            )
                        }
                    }
                    Text(
                        settings.moodStrictness.plainDescription,
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.onSurfaceVariant,
                    )
                }
            }

            HorizontalDivider(color = colors.outlineVariant)
            val offlineOnly = !settings.onlineCandidates
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(MaterialTheme.shapes.small)
                    .clickable(role = Role.Switch) {
                        onChange(settings.copy(onlineCandidates = offlineOnly))
                    }
                    .padding(vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text("Offline library only", style = MaterialTheme.typography.titleSmall)
                    Text(
                        if (offlineOnly) "Picks strictly from downloaded and imported local tracks — works offline"
                        else "Uses downloaded, local, and YouTube Music radio tracks",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.onSurfaceVariant,
                    )
                }
                Switch(
                    checked = offlineOnly,
                    onCheckedChange = { restrictOffline ->
                        onChange(settings.copy(onlineCandidates = !restrictOffline))
                    },
                )
            }
        }
    }
}

/**
 * Unobtrusive player status pill when an Automix/transition mode is active (or optional muted
 * pill when [showWhenOff] is true on Desktop). Tapping opens [AutomixQuickDialog] in-place.
 */
@Composable
fun AutomixStatusPill(
    settings: AutomixSettings,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    showWhenOff: Boolean = false,
) {
    val active = settings.mode != MixMode.OFF
    if (!active && !showWhenOff) return
    val colors = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(10.dp)
    Surface(
        onClick = onClick,
        shape = shape,
        color = if (active) colors.secondaryContainer else colors.surfaceContainerLow,
        border = BorderStroke(
            1.dp,
            if (active) colors.primary.copy(alpha = 0.40f) else colors.outlineVariant,
        ),
        modifier = modifier.height(32.dp),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Icon(
                Icons.AutoMirrored.Outlined.CompareArrows,
                contentDescription = null,
                modifier = Modifier.size(15.dp),
                tint = if (active) colors.primary else colors.onSurfaceVariant,
            )
            Text(
                if (active) automixSummary(settings) else "Mix · Off",
                style = MaterialTheme.typography.labelMedium,
                color = if (active) colors.onSecondaryContainer else colors.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/** Quick in-player dialog for switching Automix modes or toggling transitions without leaving playback. */
@Composable
fun AutomixQuickDialog(
    settings: AutomixSettings,
    onChange: (AutomixSettings) -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Automix") },
        text = {
            Column(
                modifier = Modifier
                    .widthIn(max = 480.dp)
                    .verticalScroll(rememberScrollState()),
            ) {
                AutomixSection(
                    settings = settings,
                    onChange = onChange,
                    compact = true,
                )
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("Done") }
        },
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
    )
}

/** Human-readable transition explanation model (pure, testable, jargon-free). */
data class TransitionExplanation(
    val headline: String,
    val whyLines: List<String>,
    val howLine: String,
)

/** Builds plain-language transition explanation copy from [AutomixTools.QueueTransitionInfo]. */
fun buildTransitionExplanation(info: AutomixTools.QueueTransitionInfo): TransitionExplanation {
    val fade = info.fadeSeconds?.takeIf { it > 0 } ?: 6
    // Honest degradation first: a boundary proven impossible must never pretend a mix is coming.
    if (info.noMixReason != null) {
        val detail = when {
            info.noMixReason!!.contains("window") ->
                "The playhead was moved past the point where a blend could still start, so this song simply ends and the next begins."
            info.noMixReason!!.contains("geometry") ->
                "This song is too short for the chosen transition length, so it plays out plainly."
            else ->
                "These songs have no musical overlap region that survives silence and skip-section filtering, so the boundary stays plain."
        }
        return TransitionExplanation(
            headline = "No transition at this boundary",
            whyLines = listOf(detail),
            howLine = "Nothing is wrong — Kasane degrades to the honest end-of-song switch instead of a compressed instant duck.",
        )
    }
    if (info.analysisPending && info.matchPercent == null) {
        val headline = if (info.autoAdded) {
            "Picked by Smart Mix · analysis still in progress"
        } else {
            "Analysis still in progress — transition will stay simple"
        }
        val why = buildList {
            if (info.vibeTitle != null) {
                add("Selected for your ${info.vibeTitle} mix while audio features finish scanning.")
            } else if (info.autoAdded) {
                add("Added automatically to keep music playing while audio analysis catches up.")
            }
            if (info.bpm != null && info.bpm!! > 0) {
                add("This song's tempo is ${info.bpm} BPM; the other song is still being analyzed.")
            }
        }
        return TransitionExplanation(
            headline = headline,
            whyLines = why,
            howLine = "Audio analysis hasn't finished yet, so Kasane will use a clean $fade s volume blend instead of beat-matching.",
        )
    }

    val matchPart = info.matchPercent?.takeIf { it in 1..100 }?.let { "$it% compatibility" }
    val headline = when {
        info.autoAdded && info.vibeTitle != null && matchPart != null ->
            "Picked for ${info.vibeTitle} · $matchPart"
        info.autoAdded && matchPart != null ->
            "Picked by Smart Mix · $matchPart"
        info.autoAdded ->
            "Picked automatically by Smart Mix"
        matchPart != null ->
            "Upcoming transition · $matchPart"
        else ->
            "Planned transition"
    }

    val why = buildList {
        val outBpm = info.outgoingBpm?.takeIf { it > 0 }
        val inBpm = info.bpm?.takeIf { it > 0 }
        if (outBpm != null && inBpm != null) {
            val diff = kotlin.math.abs(outBpm - inBpm)
            val halfDiff = minOf(kotlin.math.abs(outBpm - inBpm * 2), kotlin.math.abs(outBpm - inBpm / 2))
            when {
                diff <= 4 -> add(
                    if (info.tempoSynced && diff > 0) "Tempo matches closely ($outBpm → $inBpm BPM, gently locked in sync)."
                    else "Tempo matches closely ($outBpm → $inBpm BPM)."
                )
                info.tempoSynced -> add("Close tempo ($outBpm → $inBpm BPM, smoothly synced during the handoff).")
                halfDiff <= 5 -> add("Natural half/double-time groove ($outBpm → $inBpm BPM).")
                else -> add("Tempo shifts from $outBpm to $inBpm BPM.")
            }
        } else if (inBpm != null) {
            add("Tempo measured at $inBpm BPM.")
        }

        when (info.keyRelation) {
            AutomixTools.KeyRelation.SAME_KEY ->
                add("Same musical key${info.incomingKey?.let { " ($it)" }.orEmpty()}.")
            AutomixTools.KeyRelation.COMPATIBLE_KEY -> {
                val pair = if (info.outgoingKey != null && info.incomingKey != null) " (${info.outgoingKey} → ${info.incomingKey})" else ""
                add("Harmonically compatible keys$pair.")
            }
            AutomixTools.KeyRelation.CONTRASTING_KEY -> {
                val pair = if (info.outgoingKey != null && info.incomingKey != null) " (${info.outgoingKey} → ${info.incomingKey})" else ""
                add("Key shift$pair.")
            }
            null -> {}
        }

        val energyText = when (info.energyRelation) {
            AutomixTools.EnergyRelation.STEADY -> "Keeps energy steady"
            AutomixTools.EnergyRelation.BUILDING -> "Gently lifts energy"
            AutomixTools.EnergyRelation.COOLING -> "Brings energy down smoothly"
            null -> null
        }
        if (energyText != null && info.vibeTitle != null) {
            add("$energyText · fits your ${info.vibeTitle} vibe.")
        } else if (energyText != null) {
            add("$energyText.")
        } else if (info.vibeTitle != null) {
            add("Matches your ${info.vibeTitle} vibe.")
        }
    }

    val howLine = when (info.tool) {
        AutomixTools.TransitionTool.BASS_SWAP ->
            "Blends over $fade s while swapping the sub-bass cleanly on beat so kick drums never clash."
        AutomixTools.TransitionTool.BEAT_CUT ->
            "Switches crisply on the beat instead of overlapping incompatible tempos."
        AutomixTools.TransitionTool.ECHO_OUT ->
            "Fades the outgoing vocal out with a rhythmic echo over $fade s so both voices don't clash."
        AutomixTools.TransitionTool.VOCAL_HANDOFF ->
            "Holds the outgoing vocal until it pauses while the next track's instrumental intro leads in."
        AutomixTools.TransitionTool.FILTER_SWEEP ->
            "Shapes the overlap with a smooth resonant filter sweep over $fade s to bridge the energy shift."
        AutomixTools.TransitionTool.VINYL_BRAKE ->
            "Slows the outgoing track like a turntable power-down before dropping the next beat cleanly."
        AutomixTools.TransitionTool.CROSSFADE ->
            "Smooth $fade s blend between natural outro and intro points with matched loudness."
        null ->
            "Plays seamlessly after the current song."
    }

    return TransitionExplanation(
        headline = headline,
        whyLines = why,
        howLine = howLine,
    )
}

/** Formats the concise transition text inside [QueueTransitionBadges] (pure helper for tests & UI). */
fun formatTransitionPillText(info: AutomixTools.QueueTransitionInfo, compact: Boolean): String? {
    // Honest degradation outranks every other signal: the pill must say the boundary is plain.
    if (info.noMixReason != null) return if (compact) "No transition" else "No transition · plain end"
    if (info.analysisPending && info.matchPercent == null) {
        return when {
            info.autoAdded -> "Auto · Simple blend"
            compact -> "Simple blend"
            else -> "Simple blend · analyzing"
        }
    }
    val parts = buildList {
        if (info.autoAdded) add("Auto")
        info.matchPercent?.takeIf { it in 1..100 }?.let { pct ->
            add(if (compact) "$pct%" else "$pct% match")
        }
        info.tool?.let { add(it.displayLabel) }
    }
    return parts.takeIf { it.isNotEmpty() }?.joinToString(" · ")
}

/**
 * Compact, single-line, tappable queue explainability badges (P2-10 + #336):
 * - Neutral `124 BPM` capsule when measured tempo is known (omitted when unanalyzed).
 * - Tonal `[⇄ Auto · 88% match · Smooth blend]` capsule (or honest `[⇄ Simple blend · analyzing]`
 *   when analysis hasn't finished yet).
 * - Tapping/clicking opens [QueueTransitionExplainDialog] with a plain-language breakdown of
 *   why the song fits and how the transition will play.
 */
@Composable
fun QueueTransitionBadges(
    info: AutomixTools.QueueTransitionInfo?,
    compact: Boolean = false,
    trackTitle: String? = null,
    trackArtist: String? = null,
    modifier: Modifier = Modifier,
) {
    if (info == null || !info.hasAnySignal) return
    val colors = MaterialTheme.colorScheme
    val bpmValue = info.bpm?.takeIf { it > 0 }
    val pillText = formatTransitionPillText(info, compact)
    if (bpmValue == null && pillText == null) return

    var showDetails by remember { mutableStateOf(false) }

    Row(
        modifier = modifier
            .clip(RoundedCornerShape(6.dp))
            .clickable(
                role = Role.Button,
                onClickLabel = "Explain transition",
            ) { showDetails = true },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        if (bpmValue != null) {
            Surface(
                color = colors.surfaceContainerHigh,
                shape = RoundedCornerShape(6.dp),
                border = BorderStroke(1.dp, colors.outlineVariant.copy(alpha = 0.6f)),
            ) {
                Text(
                    "$bpmValue BPM",
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.onSurfaceVariant,
                    maxLines = 1,
                    softWrap = false,
                    modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.5.dp),
                )
            }
        }
        if (pillText != null) {
            val pendingMuted = info.analysisPending && info.matchPercent == null && !info.autoAdded
            val bg = when {
                info.autoAdded -> colors.primaryContainer.copy(alpha = 0.85f)
                pendingMuted -> colors.surfaceContainerHigh
                else -> colors.secondaryContainer.copy(alpha = 0.85f)
            }
            val fg = when {
                info.autoAdded -> colors.onPrimaryContainer
                pendingMuted -> colors.onSurfaceVariant
                else -> colors.onSecondaryContainer
            }
            Surface(
                color = bg,
                shape = RoundedCornerShape(6.dp),
                border = if (pendingMuted) BorderStroke(1.dp, colors.outlineVariant.copy(alpha = 0.6f)) else null,
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 1.5.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(3.dp),
                ) {
                    Icon(
                        Icons.AutoMirrored.Outlined.CompareArrows,
                        contentDescription = null,
                        modifier = Modifier.size(11.dp),
                        tint = fg,
                    )
                    Text(
                        pillText,
                        style = MaterialTheme.typography.labelSmall,
                        color = fg,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }

    if (showDetails) {
        QueueTransitionExplainDialog(
            info = info,
            trackTitle = trackTitle,
            trackArtist = trackArtist,
            onDismiss = { showDetails = false },
        )
    }
}

@Composable
fun QueueTransitionExplainDialog(
    info: AutomixTools.QueueTransitionInfo,
    trackTitle: String? = null,
    trackArtist: String? = null,
    onDismiss: () -> Unit,
) {
    val explanation = remember(info) { buildTransitionExplanation(info) }
    val colors = MaterialTheme.colorScheme
    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = trackTitle?.takeIf { it.isNotBlank() } ?: "Transition details",
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                if (!trackArtist.isNullOrBlank()) {
                    Text(
                        text = trackArtist,
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        },
        text = {
            Column(
                modifier = Modifier.widthIn(max = 420.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Surface(
                    color = if (info.analysisPending && info.matchPercent == null) colors.surfaceContainerHigh else colors.secondaryContainer.copy(alpha = 0.65f),
                    shape = MaterialTheme.shapes.small,
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Icon(
                            Icons.AutoMirrored.Outlined.CompareArrows,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                            tint = colors.primary,
                        )
                        Text(
                            text = explanation.headline,
                            style = MaterialTheme.typography.labelLarge,
                            color = colors.onSurface,
                        )
                    }
                }

                if (explanation.whyLines.isNotEmpty()) {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(
                            text = if (info.autoAdded) "Why this song" else "Musical fit",
                            style = MaterialTheme.typography.labelMedium,
                            color = colors.primary,
                        )
                        explanation.whyLines.forEach { line ->
                            Text(
                                text = "• $line",
                                style = MaterialTheme.typography.bodySmall,
                                color = colors.onSurface,
                            )
                        }
                    }
                }

                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        text = "How it mixes",
                        style = MaterialTheme.typography.labelMedium,
                        color = colors.primary,
                    )
                    Text(
                        text = explanation.howLine,
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.onSurface,
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("Got it") }
        },
        containerColor = colors.surfaceContainerLow,
    )
}

/** Compact, unmistakable queue badge marking tracks appended automatically by Smart Mix. */
@Composable
fun AutoAddedQueueBadge(modifier: Modifier = Modifier) {
    QueueTransitionBadges(
        info = AutomixTools.QueueTransitionInfo(autoAdded = true),
        compact = true,
        modifier = modifier,
    )
}

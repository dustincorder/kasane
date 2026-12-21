package cord.kasane.ui.components

import cord.kasane.studio.compat.Text

import cord.kasane.studio.components.StudioText
import cord.kasane.studio.components.StudioIcon

import cord.kasane.studio.theme.Studio
import cord.kasane.studio.theme.StudioShapes
import cord.kasane.studio.icons.KasaneIcons

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import cord.kasane.studio.compat.CircularProgressIndicator
import cord.kasane.studio.compat.DropdownMenu
import cord.kasane.studio.compat.DropdownMenuItem
import cord.kasane.studio.compat.IconButton
import cord.kasane.studio.compat.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import cord.kasane.music.model.Track
import cord.kasane.music.profile.MoodVector

/** One menu action. [action] never dismisses anything; callers decide what happens around it. */
class MenuEntry(
    val label: String,
    val enabled: Boolean = true,
    val icon: ImageVector? = null,
    val group: Int = 0,
    val action: () -> Unit,
) {
    constructor(label: String, enabled: Boolean = true, action: () -> Unit) : this(label, enabled, null, 0, action)
    constructor(label: String, enabled: Boolean = true, icon: ImageVector?, action: () -> Unit) : this(label, enabled, icon, 0, action)
}

fun formatDuration(seconds: Double): String {
    val total = seconds.toInt()
    if (total < 0) return "--:--"
    return "${total / 60}:${(total % 60).toString().padStart(2, '0')}"
}

/**
 * A track in any list. Tap plays, long-press (touch) or the overflow button opens [menu]; every entry is also a
 * screen-reader action. Rows are at least 56 dp tall with a 48 dp menu target, which suits touch and mouse alike.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun TrackListItem(
    track: Track,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    isPlaying: Boolean = false,
    isLoading: Boolean = false,
    menu: List<MenuEntry> = emptyList(),
    mood: MoodVector? = null,
    subtitleExtra: (@Composable () -> Unit)? = null,
    trailing: (@Composable () -> Unit)? = null,
) {
    var menuOpen by remember { mutableStateOf(false) }
    val colors = Studio.colors
    val haptics = LocalHapticFeedback.current
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val active = isPlaying || isLoading
    val rowShape = RoundedCornerShape(6.dp)
    Row(
        modifier.fillMaxWidth()
            .padding(horizontal = 8.dp, vertical = 1.dp)
            .clip(rowShape)
            .background(
                when {
                    menuOpen -> colors.track
                    hovered -> colors.control
                    else -> Color.Transparent
                },
            )
            .hoverable(interaction)
            .combinedClickable(
                indication = ripple(), interactionSource = interaction,
                onClickLabel = "Play ${track.title}", onClick = onClick, onLongClickLabel = "Open menu",
                onLongClick = { if (menu.isNotEmpty()) { haptics.performHapticFeedback(HapticFeedbackType.LongPress); menuOpen = true } })
            .semantics { customActions = menu.filter { it.enabled }.map { e -> CustomAccessibilityAction(e.label) { e.action(); true } } }
            .padding(start = 8.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier
                .size(48.dp)
                .clip(RoundedCornerShape(6.dp))
                .border(1.dp, colors.line, RoundedCornerShape(6.dp)),
            contentAlignment = Alignment.Center,
        ) {
            TrackArtwork(track.thumbnailUri, Modifier.fillMaxSize(), shape = RoundedCornerShape(6.dp))
            if (isLoading || isPlaying) Box(
                Modifier.fillMaxSize().clip(RoundedCornerShape(6.dp)).background(Color.Black.copy(alpha = 0.55f)),
                contentAlignment = Alignment.Center,
            ) {
                if (isLoading) CircularProgressIndicator(color = colors.sung, strokeWidth = 2.dp, modifier = Modifier.size(20.dp))
                else StudioIcon(KasaneIcons.GraphicEq, colors.sung, modifier = Modifier.size(22.dp), contentDescription = "Playing")
            }
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            StudioText(track.title, style = Studio.type.title,
                color = if (isPlaying || isLoading) colors.sung else colors.inkPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                StudioText(
                    listOfNotNull(track.artist.takeIf { it.isNotBlank() }, track.durationSeconds.takeIf { it > 0 }?.let(::formatDuration)).joinToString(" · "),
                    style = Studio.type.small,
                    color = colors.inkSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                TrackMoodTag(mood, compact = true, singleLabelWhenCompact = true)
            }
            if (subtitleExtra != null) {
                Box(Modifier.padding(top = 3.dp)) {
                    subtitleExtra()
                }
            }
        }
        if (menu.isNotEmpty()) Box {
            IconButton(onClick = { menuOpen = true }) {
                StudioIcon(KasaneIcons.MoreVert, colors.inkSecondary, modifier = Modifier.size(20.dp), contentDescription = "More options for ${track.title}")
            }
            DropdownMenu(
                expanded = menuOpen,
                onDismissRequest = { menuOpen = false },
                shape = StudioShapes.round12,
                containerColor = colors.control,
                border = BorderStroke(1.dp, colors.line),
            ) {
                menu.forEach { e ->
                    DropdownMenuItem(
                        text = { Text(e.label, style = Studio.type.body) },
                        leadingIcon = e.icon?.let { icon ->
                            { StudioIcon(icon, colors.inkSecondary, modifier = Modifier.size(20.dp)) }
                        },
                        enabled = e.enabled,
                        onClick = { menuOpen = false; e.action() },
                    )
                }
            }
        }
        trailing?.invoke()
    }
}


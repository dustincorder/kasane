package cord.kasane.music.ui.components

import cord.kasane.studio.brand.StudioSpinner
import cord.kasane.studio.components.StudioIconButton

import cord.kasane.studio.components.StudioText
import cord.kasane.studio.components.StudioIcon

import cord.kasane.studio.theme.Studio
import cord.kasane.studio.theme.StudioShapes
import cord.kasane.studio.icons.KasaneIcons

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.graphics.Color
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import androidx.compose.ui.tooling.preview.Preview
import cord.kasane.music.model.Track
import cord.kasane.music.ui.theme.*
import cord.kasane.ui.theme.*

fun formatDuration(seconds: Double): String {
    val totalSecs = seconds.toInt()
    if (totalSecs < 0) return "--:--"
    val mins = totalSecs / 60
    val secs = totalSecs % 60
    return "%d:%02d".format(mins, secs)
}

@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
fun TrackRow(
    track: Track,
    isPlaying: Boolean = false,
    isLoading: Boolean = false,
    onClick: () -> Unit,
    onPlayNext: (() -> Unit)? = null,
    onAddToQueue: (() -> Unit)? = null,
    onToggleFavorite: (() -> Unit)? = null,
    isFavorite: Boolean = false,
    modifier: Modifier = Modifier,
    useCloudFavorite: Boolean = true,
    showLike: Boolean = true,
    showMenuButton: Boolean = true,
    leading: (@Composable () -> Unit)? = null,
    extraMenu: List<MenuEntry> = emptyList(),
    trailing: (@Composable () -> Unit)? = null,
) {
    var menuExpanded by remember { mutableStateOf(false) }
    val colors = Studio.colors
    val offline = LocalOfflineBadges.current[track.id]
    val entries = rememberTrackMenuEntries(track, onClick, onPlayNext, onAddToQueue, onToggleFavorite, isFavorite, extraMenu)

    Row(
        modifier = modifier
            .fillMaxWidth()
            .background(if (menuExpanded) colors.track else Color.Transparent)
            .trackGestures(entries, "Play ${track.title}", onClick, { menuExpanded = true })
            .padding(start = if (leading == null) 16.dp else 4.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        leading?.invoke()
        Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) {
            TrackArtwork(track.thumbnailUri, Modifier.fillMaxSize())
            if (isLoading || isPlaying) Box(
                Modifier.fillMaxSize().clip(StudioShapes.round8).background(Color.Black.copy(alpha = 0.55f)),
                contentAlignment = Alignment.Center
            ) {
                if (isLoading) StudioSpinner(colors.sung, Modifier.size(20.dp))
                else StudioIcon(KasaneIcons.GraphicEq, colors.sung, modifier = Modifier.size(22.dp), contentDescription = "Playing")
            }
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            StudioText(track.title, style = Studio.type.title,
                color = if (isPlaying || isLoading) colors.sung else colors.inkPrimary,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                if (offline != null) OfflineBadgeIcon(offline)
                if (track.isExplicit) cord.kasane.studio.brand.StudioExplicitBadge()
                StudioText(
                    listOfNotNull(track.artist.takeIf { it.isNotBlank() },
                        track.durationSeconds.takeIf { it > 0 }?.let(::formatDuration)).joinToString(" · "),
                    style = Studio.type.small, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        if (showLike && (onToggleFavorite != null || LocalCloudLikes.current != null)) {
            TrackLikeButton(track, isFavorite, onToggleFavorite ?: {}, useCloud = useCloudFavorite)
        }
        if (showMenuButton) Box {
            // A 20dp glyph inside the standard 48dp touch target: compact to look at, comfortable to hit.
            StudioIconButton(KasaneIcons.MoreVert, "More options for ${track.title}", { menuExpanded = true }, tint = colors.inkSecondary)
            TrackContextMenu(track, menuExpanded, { menuExpanded = false }, onClick,
                onPlayNext, onAddToQueue, onToggleFavorite, isFavorite, extraMenu)
        }
        trailing?.invoke()
    }
}

@Preview(name = "TrackRow", showBackground = true, backgroundColor = 0xFF0F1012)
@Composable
fun TrackRowPreview() {
    KasaneTheme(dynamicColor = false) {
        Column {
            TrackRow(Track("mock-1", "Beat It", "Michael Jackson", "Thriller", 258.0), onClick = {}, isFavorite = true)
            TrackRow(Track("mock-2", "Espresso", "Sabrina Carpenter", "Short n' Sweet", 175.0), isPlaying = true, onClick = {})
            TrackRow(Track("mock-3", "Subway Melancholy with an unusually long title that must truncate", "Dustin Corder", "Echoes", 188.0),
                isLoading = true, onClick = {})
        }
    }
}

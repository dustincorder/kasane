package cord.kasane.music.ui.components

import cord.kasane.studio.brand.StudioSpinner
import cord.kasane.studio.components.StudioIconButton

import cord.kasane.studio.components.studioSurface

import cord.kasane.studio.components.StudioDivider
import cord.kasane.studio.components.StudioProgressBar
import cord.kasane.studio.brand.StudioSpinner
import cord.kasane.studio.components.StudioButton
import cord.kasane.studio.components.StudioButtonKind

import cord.kasane.studio.components.StudioText
import cord.kasane.studio.components.StudioIcon

import cord.kasane.studio.theme.Studio
import cord.kasane.ui.components.KasaneButtonShape
import cord.kasane.studio.icons.KasaneIcons

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import cord.kasane.studio.compat.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import cord.kasane.music.model.Track
import cord.kasane.music.provider.PlaylistDestination
import cord.kasane.music.provider.PlaylistPicker
import cord.kasane.music.provider.PlaylistPickerState
import cord.kasane.music.ui.theme.*
import cord.kasane.ui.theme.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

val LocalPlaylistPicker = staticCompositionLocalOf<PlaylistPicker?> { null }
private val EmptyPickerState: StateFlow<PlaylistPickerState> = MutableStateFlow(PlaylistPickerState())

@Composable
fun PlaylistPickerHost() {
    val picker = LocalPlaylistPicker.current
    val state by key(picker) { (picker?.state ?: EmptyPickerState).collectAsState() }
    val notice = LocalAppNotice.current
    LaunchedEffect(picker) { picker?.messages?.collect { notice(it) } }
    if (state.visible && picker != null) {
        ModalBottomSheet(onDismissRequest = picker::dismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = Studio.colors.raised, contentColor = Studio.colors.inkPrimary) {
            // Material3's modal handles system insets. Do not double-pad navigation bars.
            PlaylistPickerContent(state, picker::dismiss, picker::refresh, picker::add)
        }
    }
}

@Composable
fun PlaylistPickerContent(state: PlaylistPickerState, onClose: () -> Unit, onRefresh: () -> Unit, onAdd: (String) -> Unit) {
    Column(Modifier.fillMaxWidth().heightIn(max = 540.dp)) {
        Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            StudioText("Add to playlist", style = Studio.type.h2, modifier = Modifier.weight(1f))
            StudioIconButton(KasaneIcons.Close, "Close playlist picker", onClose, tint = Studio.colors.inkSecondary)
        }
        state.track?.let { track ->
            StudioText(track.title, maxLines = 2, overflow = TextOverflow.Ellipsis, style = Studio.type.body,
                modifier = Modifier.padding(horizontal = 20.dp))
            StudioText(track.artist, maxLines = 1, overflow = TextOverflow.Ellipsis, color = Studio.colors.inkSecondary,
                style = Studio.type.body.copy(color = Studio.colors.inkSecondary), modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 4.dp, bottom = 12.dp))
        }
        StudioDivider()
        if (state.loading) StudioProgressBar(null, Modifier.fillMaxWidth(), color = Studio.colors.sung)
        state.error?.let { message ->
            StudioText(message, style = Studio.type.body.copy(color = Studio.colors.inkSecondary), color = Studio.colors.error,
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 12.dp))
        }
        if (!state.loading && state.error == null && state.options.isEmpty()) {
            StudioText("No editable playlists were returned. Create a playlist in YouTube Music, then refresh this list.",
                color = Studio.colors.inkSecondary, style = Studio.type.body.copy(color = Studio.colors.inkSecondary), modifier = Modifier.padding(20.dp))
        }
        LazyColumn(Modifier.weight(1f, fill = false).fillMaxWidth(), contentPadding = PaddingValues(vertical = 8.dp)) {
            items(state.options, key = { it.id }) { playlist ->
                val busy = state.pendingPlaylist == playlist.id
                val enabled = !state.loading && !state.refreshRequired && state.pendingPlaylist == null && !playlist.alreadyAdded
                Row(Modifier.fillMaxWidth().clickable(enabled = enabled) { onAdd(playlist.id) }
                    .heightIn(min = 64.dp).padding(horizontal = 20.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    if (playlist.artwork != null) TrackArtwork(playlist.artwork, Modifier.size(44.dp))
                    else StudioIcon(KasaneIcons.PlaylistPlay, Studio.colors.inkSecondary, modifier = Modifier.size(44.dp).padding(8.dp))
                    Column(Modifier.weight(1f)) {
                        StudioText(playlist.title, style = Studio.type.body, maxLines = 2,
                            overflow = TextOverflow.Ellipsis, color = if (playlist.alreadyAdded) Studio.colors.inkSecondary else Studio.colors.inkPrimary)
                        StudioText(when {
                            busy -> "Adding…"
                            playlist.alreadyAdded -> "Already added"
                            playlist.privacy == "PRIVATE" -> "Private · YouTube Music"
                            playlist.privacy == "UNLISTED" -> "Unlisted · YouTube Music"
                            else -> "YouTube Music"
                        }, style = Studio.type.label.copy(color = Studio.colors.inkSecondary), color = Studio.colors.inkSecondary)
                    }
                    if (busy) StudioSpinner(Studio.colors.sung, Modifier.size(22.dp))
                    else if (playlist.alreadyAdded) StudioIcon(KasaneIcons.Check, Studio.colors.sung, contentDescription = "Already in playlist")
                }
            }
        }
        StudioButton(if (state.loading) "Loading playlists…" else "Refresh playlists", onRefresh, modifier = Modifier.padding(start = 12.dp, end = 12.dp, bottom = 8.dp).heightIn(min = 48.dp), kind = StudioButtonKind.Quiet, enabled = !state.loading && state.pendingPlaylist == null)
    }
}

@Preview(showBackground = true, widthDp = 390, heightDp = 570)
@Composable
fun PlaylistPickerPreview() {
    KasaneTheme(dynamicColor = false) {
        Box(Modifier.studioSurface(Studio.colors.raised), propagateMinConstraints = true) {
            PlaylistPickerContent(PlaylistPickerState(visible = true,
                track = Track("preview0001", "A track title with enough words to wrap naturally", "Preview artist"),
                options = listOf(
                    PlaylistDestination("PLpreview1", "Late night listening", "PRIVATE", null, false),
                    PlaylistDestination("PLpreview2", "Favorites for the road — a longer playlist title", "UNLISTED", null, true),
                    PlaylistDestination("PLpreview3", "Soundtracks", "PUBLIC", null, false))), {}, {}, {})
        }
    }
}

@Preview(showBackground = true, widthDp = 320, heightDp = 420)
@Composable
fun PlaylistPickerErrorPreview() {
    KasaneTheme(dynamicColor = false) {
        Box(Modifier.studioSurface(Studio.colors.raised), propagateMinConstraints = true) {
            PlaylistPickerContent(PlaylistPickerState(visible = true, track = Track("preview0001", "Track title", "Preview artist"),
                error = "Could not confirm the addition. Refresh the list before trying again.", refreshRequired = true), {}, {}, {})
        }
    }
}

@Preview(showBackground = true, widthDp = 320, heightDp = 420)
@Composable
fun PlaylistPickerLoadingPreview() {
    KasaneTheme(dynamicColor = false) {
        Box(Modifier.studioSurface(Studio.colors.raised), propagateMinConstraints = true) {
            PlaylistPickerContent(PlaylistPickerState(visible = true, loading = true,
                track = Track("preview0001", "A track", "Preview artist")), {}, {}, {})
        }
    }
}

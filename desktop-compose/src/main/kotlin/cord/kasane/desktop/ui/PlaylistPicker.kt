package cord.kasane.desktop.ui

import cord.kasane.studio.brand.StudioSpinner
import cord.kasane.studio.components.StudioButton
import cord.kasane.studio.components.StudioButtonKind

import cord.kasane.studio.compat.Text

import cord.kasane.studio.components.StudioText
import cord.kasane.studio.components.StudioIcon

import cord.kasane.studio.theme.Studio
import cord.kasane.studio.theme.StudioShapes
import cord.kasane.ui.components.KasaneButtonShape
import cord.kasane.studio.icons.KasaneIcons

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import cord.kasane.studio.compat.AlertDialog
import cord.kasane.studio.compat.CircularProgressIndicator
import cord.kasane.studio.compat.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import cord.kasane.desktop.library.DesktopPlaylistPicker

/** The "Add to playlist" dialog: editable account playlists, already-added rows disabled. */
@Composable
fun PlaylistPickerDialog(picker: DesktopPlaylistPicker) {
    val state by picker.state.collectAsState()
    if (!state.visible) return
    AlertDialog(
        onDismissRequest = { picker.dismiss() },
        title = {
            Column {
                Text("Add to playlist", style = Studio.type.h2)
                state.track?.let {
                    StudioText(it.title, style = Studio.type.small,
                        color = Studio.colors.inkSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        },
        text = {
            Column(Modifier.heightIn(min = 80.dp, max = 360.dp)) {
                when {
                    state.loading && state.options.isEmpty() ->
                        Row(Modifier.padding(vertical = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                            StudioSpinner(Studio.colors.sung, Modifier.size(20.dp))
                            Spacer(Modifier.width(12.dp))
                            Text("Loading your playlists…", style = Studio.type.body)
                        }
                    state.options.isEmpty() && state.error == null ->
                        StudioText("You have no editable playlists.", style = Studio.type.body,
                            color = Studio.colors.inkSecondary)
                    else -> LazyColumn {
                        items(state.options, key = { it.id }) { option ->
                            val pending = state.pendingPlaylist == option.id
                            Row(
                                Modifier.fillMaxWidth().clip(StudioShapes.round8)
                                    .clickable(enabled = !option.alreadyAdded && !pending && state.pendingPlaylist == null) { picker.add(option.id) }
                                    .padding(horizontal = 4.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Artwork(option.artwork, 40.dp, StudioShapes.round4)
                                Spacer(Modifier.width(12.dp))
                                Column(Modifier.weight(1f)) {
                                    StudioText(option.title, style = Studio.type.title, maxLines = 1, overflow = TextOverflow.Ellipsis,
                                        color = if (option.alreadyAdded) Studio.colors.inkSecondary else Studio.colors.inkPrimary)
                                    if (option.privacy.isNotBlank()) StudioText(option.privacy.lowercase().replaceFirstChar { it.uppercase() },
                                        style = Studio.type.small, color = Studio.colors.inkSecondary)
                                }
                                when {
                                    pending -> StudioSpinner(Studio.colors.sung, Modifier.size(18.dp))
                                    option.alreadyAdded -> StudioIcon(KasaneIcons.Check, Studio.colors.inkSecondary, modifier = Modifier.size(18.dp), contentDescription = "Already in ${option.title}")
                                }
                            }
                        }
                    }
                }
                state.error?.let {
                    Spacer(Modifier.height(8.dp))
                    StudioText(it, style = Studio.type.small, color = Studio.colors.error)
                }
            }
        },
        confirmButton = {
            if (state.error != null || state.refreshRequired) StudioButton("Refresh", { picker.refresh() }, kind = StudioButtonKind.Quiet)
        },
        dismissButton = { StudioButton("Close", { picker.dismiss() }, kind = StudioButtonKind.Quiet) },
    )
}

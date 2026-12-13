package cord.kasane.music.locallibrary

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import cord.kasane.music.model.Track
import cord.kasane.music.ui.components.TrackRow
import cord.kasane.ui.theme.bodySmallMuted

/**
 * Local files tab of Library: imported audio — playable like anything else, with import
 * actions for single files / folders / zip archives at the top. Empty state teaches the
 * feature instead of showing a blank pane. Import progress and results are honest text:
 * counts of imported/skipped, never internals.
 */
@Composable
fun LocalLibraryScreen(
    tracks: List<Track>,
    playlists: List<LocalLibraryManager.LocalList>,
    onPlayList: (List<Track>) -> Unit,
    currentTrackId: String?,
    isPlaying: Boolean,
    isLoading: Boolean,
    favoriteIds: Set<String>,
    importState: ImportUiState,
    onImportFiles: () -> Unit,
    onImportFolder: () -> Unit,
    onImportZip: () -> Unit,
    onPlay: (Track) -> Unit,
    onAddToQueue: (Track) -> Unit,
    onToggleFavorite: (Track) -> Unit,
) {
    Column(Modifier.fillMaxSize()) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            OutlinedButton(onClick = onImportFiles, shape = MaterialTheme.shapes.small) { Text("Files") }
            OutlinedButton(onClick = onImportFolder, shape = MaterialTheme.shapes.small) { Text("Folder") }
            OutlinedButton(onClick = onImportZip, enabled = importState !is ImportUiState.Running,
                shape = MaterialTheme.shapes.small) { Text("Archive") }
        }
        Text("ZIP audio or OpenTune .backup with downloads",
            style = MaterialTheme.typography.bodySmallMuted, modifier = Modifier.padding(horizontal = 20.dp))
        when (val s = importState) {
            is ImportUiState.Running -> Text(
                "Importing…",
                style = MaterialTheme.typography.bodySmallMuted,
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp),
            )
            is ImportUiState.Done -> Text(
                buildString {
                    append("Imported ${s.result.imported}")
                    s.result.note?.let { append(" · $it") }
                    if (s.result.skippedUnsupported > 0) append(" · ${s.result.skippedUnsupported} unsupported skipped")
                    if (s.result.skippedUndecodable > 0) append(" · ${s.result.skippedUndecodable} unreadable skipped")
                },
                style = MaterialTheme.typography.bodySmallMuted,
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp),
            )
            ImportUiState.Idle -> {}
        }
        if (tracks.isEmpty()) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Icon(Icons.Outlined.FolderOpen, null, tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(40.dp))
                    Text("No local music yet", style = MaterialTheme.typography.titleSmall,
                        modifier = Modifier.padding(top = 12.dp))
                    Text("Import mp3, flac, ogg or m4a files, a folder, or a zip archive.\nThey play offline and feed your mixes like any other music.",
                        style = MaterialTheme.typography.bodySmallMuted,
                        modifier = Modifier.padding(top = 6.dp, start = 32.dp, end = 32.dp))
                }
            }
        } else {
            val byId = remember(tracks) { tracks.associateBy { it.id } }
            LazyColumn(Modifier.fillMaxSize()) {
                items(playlists) { playlist ->
                    val queue = remember(byId, playlist) { playlist.ids.mapNotNull(byId::get) }
                    if (queue.isNotEmpty()) TextButton(onClick = { onPlayList(queue) }) {
                        Text("Play ${playlist.name} (${queue.size})")
                    }
                }
                items(tracks, key = { it.id }) { track ->
                    TrackRow(
                        track = track,
                        isPlaying = currentTrackId == track.id && isPlaying,
                        isLoading = currentTrackId == track.id && isLoading,
                        onClick = { onPlay(track) },
                        onAddToQueue = { onAddToQueue(track) },
                        onToggleFavorite = { onToggleFavorite(track) },
                        isFavorite = favoriteIds.contains(track.id),
                    )
                }
            }
        }
    }
}

sealed interface ImportUiState {
    data object Idle : ImportUiState
    data object Running : ImportUiState
    data class Done(val result: LocalLibraryManager.ImportResult) : ImportUiState
}

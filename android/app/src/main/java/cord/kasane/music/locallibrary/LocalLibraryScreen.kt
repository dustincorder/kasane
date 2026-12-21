package cord.kasane.music.locallibrary

import cord.kasane.studio.components.StudioIconButton

import cord.kasane.studio.components.StudioDialog
import cord.kasane.studio.components.StudioDialogAction

import cord.kasane.studio.components.StudioButton
import cord.kasane.studio.components.StudioButtonKind

import cord.kasane.studio.components.StudioText
import cord.kasane.studio.components.StudioIcon

import cord.kasane.studio.theme.Studio
import cord.kasane.studio.theme.StudioShapes
import cord.kasane.ui.components.KasaneButtonShape
import cord.kasane.studio.icons.KasaneIcons

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import cord.kasane.studio.compat.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import cord.kasane.music.model.Track
import cord.kasane.music.ui.components.TrackRow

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
    onRemove: (Set<String>) -> Unit,
    onPlay: (Track) -> Unit,
    onAddToQueue: (Track) -> Unit,
    onToggleFavorite: (Track) -> Unit,
) {
    var selecting by remember { mutableStateOf(false) }
    var selected by remember { mutableStateOf(emptySet<String>()) }
    var confirm by remember { mutableStateOf(false) }
    var filterQuery by rememberSaveable { mutableStateOf("") }
    val busy = importState is ImportUiState.Running
    fun toggle(id: String) {
        selected = if (id in selected) selected - id else selected + id
    }
    if (confirm) StudioDialog(title = "Remove ${selected.size} imported copies?", onDismiss = { confirm = false }, confirm = StudioDialogAction("Remove", {
            onRemove(selected)
            confirm = false
            selecting = false
            selected = emptySet()
        }, StudioButtonKind.Quiet, !busy), dismiss = StudioDialogAction("Cancel", { confirm = false }, StudioButtonKind.Quiet)) { Text("Only Kasane’s copies and their imported playlist entries will be removed. Original files and backups stay untouched.") }
    Column(Modifier.fillMaxSize()) {
        if (selecting) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                StudioButton("Cancel", { selecting = false; selected = emptySet() }, kind = StudioButtonKind.Quiet)
                StudioButton("Select all", { selected = tracks.map { it.id }.toSet() }, kind = StudioButtonKind.Quiet)
                StudioButton("Remove (${selected.size})", { confirm = true }, kind = StudioButtonKind.Quiet, enabled = selected.isNotEmpty() && !busy)
            }
        } else {
        StudioButton("Import OpenTune backup", onImportZip, modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp), kind = StudioButtonKind.Paper, enabled = !busy)
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            StudioButton("Files", onImportFiles, kind = StudioButtonKind.Quiet, enabled = !busy)
            StudioButton("Folder", onImportFolder, kind = StudioButtonKind.Quiet, enabled = !busy)
            StudioButton("ZIP", onImportZip, kind = StudioButtonKind.Quiet, enabled = importState !is ImportUiState.Running)
        }
        if (tracks.isNotEmpty()) StudioButton("Select tracks to remove", { selecting = true }, kind = StudioButtonKind.Quiet, enabled = !busy)
        }
        when (val s = importState) {
            is ImportUiState.Running -> StudioText(
                "Updating local library…",
                style = Studio.type.small.copy(color = Studio.colors.inkSecondary),
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp),
            )
            is ImportUiState.Done -> StudioText(
                buildString {
                    append("Imported ${s.result.imported}")
                    s.result.note?.let { append(" · $it") }
                    if (s.result.skippedUnsupported > 0) append(" · ${s.result.skippedUnsupported} unsupported skipped")
                    if (s.result.skippedUndecodable > 0) append(" · ${s.result.skippedUndecodable} unreadable skipped")
                },
                style = Studio.type.small.copy(color = Studio.colors.inkSecondary),
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp),
            )
            ImportUiState.Idle -> {}
        }
        if (tracks.isEmpty()) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    StudioIcon(KasaneIcons.FolderOpen, Studio.colors.inkSecondary, modifier = Modifier.size(40.dp))
                    Text("No local music yet", style = Studio.type.title,
                        modifier = Modifier.padding(top = 12.dp))
                    StudioText("Import mp3, flac, ogg or m4a files, a folder, or a zip archive.\nThey play offline and feed your mixes like any other music.",
                        style = Studio.type.small.copy(color = Studio.colors.inkSecondary),
                        modifier = Modifier.padding(top = 6.dp, start = 32.dp, end = 32.dp))
                }
            }
        } else {
            val q = filterQuery.trim()
            val shown = remember(tracks, q, selecting) {
                if (q.isEmpty() || selecting) tracks else tracks.filter {
                    it.title.contains(q, true) || it.artist.contains(q, true) || it.album.orEmpty().contains(q, true)
                }
            }
            if (!selecting) {
                OutlinedTextField(
                    value = filterQuery,
                    onValueChange = { filterQuery = it },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 6.dp),
                    placeholder = { Text("Search local files") },
                    leadingIcon = { StudioIcon(KasaneIcons.Search, Studio.colors.inkSecondary) },
                    trailingIcon = if (filterQuery.isNotEmpty()) {
                        { StudioIconButton(KasaneIcons.Close, "Clear search", { filterQuery = "" }, tint = Studio.colors.inkSecondary) }
                    } else null,
                )
            }
            val byId = remember(tracks) { tracks.associateBy { it.id } }
            LazyColumn(Modifier.fillMaxSize()) {
                if (!selecting && q.isEmpty()) items(playlists) { playlist ->
                    val queue = remember(byId, playlist) { playlist.ids.mapNotNull(byId::get) }
                    if (queue.isNotEmpty()) StudioButton("Play ${playlist.name} (${queue.size})", { onPlayList(queue) }, kind = StudioButtonKind.Quiet)
                }
                items(shown, key = { it.id }) { track ->
                    if (selecting) ListItem(
                        headlineContent = { Text(track.title) },
                        supportingContent = { Text(track.artist) },
                        leadingContent = { Checkbox(track.id in selected, null) },
                        modifier = Modifier.toggleable(track.id in selected) { toggle(track.id) },
                    ) else TrackRow(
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

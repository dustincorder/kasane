package cord.kasane.music.ui

import cord.kasane.studio.components.StudioSearchField



import cord.kasane.studio.icons.KasaneIcons

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import cord.kasane.music.data.TrackDao
import cord.kasane.music.model.Track
import cord.kasane.music.ui.components.TrackRow
import cord.kasane.ui.components.KasaneEmptyState

internal fun likePattern(query: String): String =
    "%" + query.trim().replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%"

/** Offline Only replaces catalog search: it only looks through music saved on this device. */
@Composable
fun OfflineSearchScreen(trackDao: TrackDao, currentTrackId: String?, onPlay: (Track) -> Unit) {
    var query by rememberSaveable { mutableStateOf("") }
    val results by remember(query) { trackDao.searchSaved(likePattern(query)) }.collectAsState(initial = emptyList())
    Column(Modifier.fillMaxSize()) {
        Column(Modifier.weight(1f).fillMaxWidth()) {
            if (query.isBlank()) {
                KasaneEmptyState(
                    icon = KasaneIcons.DownloadDone,
                    title = "Search saved music",
                    subtitle = "Offline Only searches through the music you saved on this device.",
                )
            } else if (results.isEmpty()) {
                KasaneEmptyState(
                    icon = KasaneIcons.Search,
                    title = "No saved song matches “$query”",
                    subtitle = "Try another keyword or turn off Offline Only in Settings to search online.",
                    actionLabel = "Clear search",
                    onAction = { query = "" },
                )
            }
            LazyColumn(Modifier.weight(1f)) {
                items(results, key = { it.id }) { track -> TrackRow(track, isPlaying = track.id == currentTrackId, onClick = { onPlay(track) }) }
            }
        }
        StudioSearchField(
            value = query,
            onValueChange = { query = it },
            placeholder = "Search saved music",
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
            clearLabel = "Clear search",
        )
    }
}

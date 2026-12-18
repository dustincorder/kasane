package cord.kasane.desktop.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material.icons.outlined.Album
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.DownloadDone
import androidx.compose.material.icons.outlined.Label
import androidx.compose.material.icons.outlined.Person
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Search
import cord.kasane.ui.components.KasaneButton as Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import cord.kasane.desktop.DesktopApp
import cord.kasane.desktop.offline.DesktopOffline
import cord.kasane.desktop.offline.OfflineRecord
import cord.kasane.desktop.offline.SavedLibrary
import cord.kasane.music.model.Track
import cord.kasane.ui.components.KasaneEmptyState

/** Apple Music-style browsing of the saved collection; a stack so Back can nest artist → album. */
private sealed interface SavedBrowse {
    data object Songs : SavedBrowse
    data object Artists : SavedBrowse
    data class Artist(val name: String) : SavedBrowse
    data object Albums : SavedBrowse
    data class Album(val title: String, val artist: String) : SavedBrowse
    data object Genres : SavedBrowse
    data class Genre(val name: String) : SavedBrowse
}

/**
 * The desktop counterpart of Android's Downloads screen: saved music and the stream cache,
 * the running download queue, and storage management. Saved rows play back without a network.
 * The saved collection browses by Songs/Artists/Albums/Genres like Apple Music's library —
 * genres appear only where enriched metadata actually names them.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun DownloadsScreen(app: DesktopApp, actions: Actions, onOpenSearch: (() -> Unit)? = null) {
    val records by app.offline.records.collectAsState()
    val progress by app.offline.progress.collectAsState()
    val usage by app.offline.usage.collectAsState()
    var filterQuery by remember { mutableStateOf("") }
    val q = filterQuery.trim()
    fun matches(row: OfflineRecord): Boolean {
        if (q.isEmpty()) return true
        val t = row.track
        return (t != null && (t.title.contains(q, true) || t.artist.contains(q, true) || t.album?.contains(q, true) == true)) ||
            row.videoId.contains(q, true)
    }
    val saved = records.filter { it.pinned && it.state == "saved" && matches(it) }
    val busy = records.filter { (it.state == "downloading" || it.state == "queued") && matches(it) }
    val failed = records.filter { it.state == "failed" && matches(it) }
    val cached = records.filter { !it.pinned && it.state == "cached" && matches(it) }

    val savedTracks = saved.mapNotNull { it.track }
    val recordById = saved.associateBy { it.track?.id }
    // Store-only genre lookup — the browser must work with the network off.
    val genresById by produceState(emptyMap<String, List<String>>(), records) {
        value = saved.mapNotNull { r ->
            val id = r.track?.id ?: return@mapNotNull null
            app.metadata.stored(id)?.genres?.takeIf { it.isNotEmpty() }?.let { id to it }
        }.toMap()
    }
    val artistGroups = remember(saved) { SavedLibrary.artists(savedTracks) }
    val albumGroups = remember(saved) { SavedLibrary.albums(savedTracks) }
    val genreGroups = SavedLibrary.genres(savedTracks, genresById)

    var stack by remember { mutableStateOf(listOf<SavedBrowse>(SavedBrowse.Songs)) }
    val browse = stack.last()

    BoxWithConstraints(Modifier.fillMaxSize()) {
    val compactPad = if (maxWidth < 560.dp) 12.dp else 24.dp
    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(top = 8.dp, bottom = 24.dp),
    ) {
        item {
            Surface(
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                shape = MaterialTheme.shapes.large,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = compactPad, vertical = 6.dp)
                    .border(1.dp, MaterialTheme.colorScheme.outlineVariant, MaterialTheme.shapes.large),
            ) {
                Column(Modifier.padding(horizontal = 16.dp, vertical = 14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Box(
                            Modifier
                                .size(40.dp)
                                .clip(MaterialTheme.shapes.small)
                                .background(MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.65f)),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(Icons.Outlined.DownloadDone, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(20.dp))
                        }
                        Column(Modifier.weight(1f)) {
                            Text(
                                "${usage.savedCount} saved · ${DesktopOffline.formatBytes(usage.savedBytes)}",
                                style = MaterialTheme.typography.titleSmall,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                "Temporary cache ${DesktopOffline.formatBytes(usage.tempBytes)} of ${DesktopOffline.formatBytes(usage.tempLimitBytes)}" +
                                    if (usage.replayableCount > 0) " · ${usage.replayableCount} songs replay offline" else "",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.padding(top = 2.dp),
                            )
                        }
                    }
                    if (saved.isNotEmpty() || busy.isNotEmpty() || usage.tempBytes > 0) {
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            if (saved.isNotEmpty()) {
                                Button(onClick = { actions.playList(savedTracks) }, shape = MaterialTheme.shapes.small) {
                                    Icon(Icons.Filled.PlayArrow, null, Modifier.size(18.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text("Play saved", maxLines = 1, softWrap = false)
                                }
                                OutlinedButton(onClick = { actions.playList(savedTracks, shuffle = true) }, shape = MaterialTheme.shapes.small) {
                                    Icon(Icons.Filled.Shuffle, null, Modifier.size(18.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text("Shuffle", maxLines = 1, softWrap = false)
                                }
                            }
                            if (busy.isNotEmpty()) {
                                OutlinedButton(onClick = { app.offline.cancelAll() }, shape = MaterialTheme.shapes.small) {
                                    Text("Cancel all", maxLines = 1, softWrap = false)
                                }
                            }
                            if (usage.tempBytes > 0) {
                                OutlinedButton(onClick = { app.offline.clearTemporaryCache(); app.offline.refreshUsage() }, shape = MaterialTheme.shapes.small) {
                                    Text("Clear cache", maxLines = 1, softWrap = false)
                                }
                            }
                        }
                    }
                    if (usage.tempLimitBytes > 0L) {
                        val cacheFraction = (usage.tempBytes.toFloat() / usage.tempLimitBytes.toFloat()).coerceIn(0f, 1f)
                        LinearProgressIndicator(
                            progress = { cacheFraction },
                            modifier = Modifier.fillMaxWidth().height(4.dp).clip(MaterialTheme.shapes.extraSmall),
                            color = MaterialTheme.colorScheme.primary,
                            trackColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                        )
                    }
                    if (records.isNotEmpty()) {
                        OutlinedTextField(
                            value = filterQuery,
                            onValueChange = { filterQuery = it },
                            singleLine = true,
                            placeholder = { Text("Search saved music") },
                            leadingIcon = { Icon(Icons.Outlined.Search, null) },
                            trailingIcon = if (filterQuery.isNotEmpty()) {
                                { IconButton(onClick = { filterQuery = "" }) { Icon(Icons.Outlined.Close, "Clear search") } }
                            } else null,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                    if ((saved.isNotEmpty() || q.isNotEmpty()) && stack.size == 1) {
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            cord.kasane.ui.components.KasaneChoiceChip(
                                selected = browse == SavedBrowse.Songs,
                                onClick = { stack = listOf(SavedBrowse.Songs) },
                                label = "Songs",
                            )
                            cord.kasane.ui.components.KasaneChoiceChip(
                                selected = browse == SavedBrowse.Artists,
                                onClick = { stack = listOf(SavedBrowse.Artists) },
                                label = "Artists",
                            )
                            cord.kasane.ui.components.KasaneChoiceChip(
                                selected = browse == SavedBrowse.Albums,
                                onClick = { stack = listOf(SavedBrowse.Albums) },
                                label = "Albums",
                            )
                            if (genreGroups.isNotEmpty()) {
                                cord.kasane.ui.components.KasaneChoiceChip(
                                    selected = browse == SavedBrowse.Genres,
                                    onClick = { stack = listOf(SavedBrowse.Genres) },
                                    label = "Genres",
                                )
                            }
                        }
                    }
                }
            }
        }
        if (stack.size == 1) {
            if (busy.isNotEmpty()) {
                item { SectionLabel("Downloading") }
                itemsIndexed(busy, key = { _, r -> "d:" + r.videoId }) { _, row -> DownloadRow(app, row, progress[row.videoId]) }
            }
            if (failed.isNotEmpty()) {
                item { SectionLabel("Needs attention") }
                itemsIndexed(failed, key = { _, r -> "f:" + r.videoId }) { _, row -> DownloadRow(app, row, progress[row.videoId]) }
            }
        }
        when (val b = browse) {
            SavedBrowse.Songs -> if (saved.isNotEmpty()) {
                item { SectionLabel("Saved on this computer") }
                itemsIndexed(saved, key = { i, r -> "s:$i:" + r.videoId }) { i, row ->
                    DownloadRow(
                        app = app,
                        row = row,
                        progress = progress[row.videoId],
                        onPlay = row.track?.let { { actions.playList(savedTracks, i) } },
                    )
                }
            }
            SavedBrowse.Artists -> {
                item { SectionLabel("Artists") }
                itemsIndexed(artistGroups, key = { _, a -> "a:" + a.name }) { _, artist ->
                    GroupRow(
                        icon = Icons.Outlined.Person,
                        artwork = artist.tracks.firstNotNullOfOrNull { it.savedArtwork(app) },
                        title = artist.name,
                        subtitle = "${artist.tracks.size} songs",
                        onClick = { stack = stack + SavedBrowse.Artist(artist.name) },
                    )
                }
            }
            is SavedBrowse.Artist -> {
                val artist = artistGroups.firstOrNull { it.name == b.name }
                item { BrowseHeader(b.name, artist?.let { "${it.tracks.size} songs" }, { stack = stack.dropLast(1) }, artist?.let { { actions.playList(it.tracks) } }) }
                if (artist != null) {
                    itemsIndexed(artist.albums, key = { _, a -> "aa:" + a.artist + a.title }) { _, album ->
                        GroupRow(
                            icon = Icons.Outlined.Album,
                            artwork = album.tracks.firstNotNullOfOrNull { it.savedArtwork(app) },
                            title = album.title,
                            subtitle = "${album.tracks.size} songs",
                            onClick = { stack = stack + SavedBrowse.Album(album.title, album.artist) },
                        )
                    }
                    if (artist.singles.isNotEmpty()) {
                        item { SectionLabel("Songs") }
                        itemsIndexed(artist.singles, key = { i, t -> "as:$i:" + t.id }) { i, track ->
                            recordById[track.id]?.let { row ->
                                DownloadRow(app, row, progress[row.videoId], onPlay = { actions.playList(artist.tracks, artist.tracks.indexOf(track)) })
                            }
                        }
                    }
                }
            }
            SavedBrowse.Albums -> {
                item { SectionLabel("Albums") }
                itemsIndexed(albumGroups, key = { _, a -> "b:" + a.artist + a.title }) { _, album ->
                    GroupRow(
                        icon = Icons.Outlined.Album,
                        artwork = album.tracks.firstNotNullOfOrNull { it.savedArtwork(app) },
                        title = album.title,
                        subtitle = "${album.artist} · ${album.tracks.size} songs",
                        onClick = { stack = stack + SavedBrowse.Album(album.title, album.artist) },
                    )
                }
            }
            is SavedBrowse.Album -> {
                val album = albumGroups.firstOrNull { it.title == b.title && it.artist == b.artist }
                item { BrowseHeader(b.title, album?.let { "${it.artist} · ${it.tracks.size} songs" }, { stack = stack.dropLast(1) }, album?.let { { actions.playList(it.tracks) } }) }
                if (album != null) {
                    itemsIndexed(album.tracks, key = { i, t -> "bt:$i:" + t.id }) { i, track ->
                        recordById[track.id]?.let { row ->
                            DownloadRow(app, row, progress[row.videoId], onPlay = { actions.playList(album.tracks, i) })
                        }
                    }
                }
            }
            SavedBrowse.Genres -> {
                item { SectionLabel("Genres") }
                itemsIndexed(genreGroups, key = { _, g -> "g:" + g.name }) { _, genre ->
                    GroupRow(
                        icon = Icons.Outlined.Label,
                        artwork = genre.tracks.firstNotNullOfOrNull { it.savedArtwork(app) },
                        title = genre.name,
                        subtitle = "${genre.tracks.size} songs",
                        onClick = { stack = stack + SavedBrowse.Genre(genre.name) },
                    )
                }
            }
            is SavedBrowse.Genre -> {
                val genre = genreGroups.firstOrNull { it.name == b.name }
                item { BrowseHeader(b.name, genre?.let { "${it.tracks.size} songs" }, { stack = stack.dropLast(1) }, genre?.let { { actions.playList(it.tracks) } }) }
                if (genre != null) {
                    itemsIndexed(genre.tracks, key = { i, t -> "gt:$i:" + t.id }) { i, track ->
                        recordById[track.id]?.let { row ->
                            DownloadRow(app, row, progress[row.videoId], onPlay = { actions.playList(genre.tracks, i) })
                        }
                    }
                }
            }
        }
        if (stack.size == 1) {
            if (cached.isNotEmpty()) {
                item { SectionLabel("Cached · automatic") }
                itemsIndexed(cached, key = { _, r -> "c:" + r.videoId }) { _, row -> DownloadRow(app, row, progress[row.videoId]) }
            }
            if (records.isEmpty()) {
                item {
                    KasaneEmptyState(
                        icon = Icons.Outlined.DownloadDone,
                        title = "Nothing saved yet",
                        subtitle = "Choose \"Save offline\" in any song or playlist menu to listen without a connection.",
                        actionLabel = if (onOpenSearch != null) "Browse music" else null,
                        onAction = onOpenSearch,
                    )
                }
            }
        }
    }
    }
}

private fun Track.savedArtwork(app: DesktopApp): String? =
    app.offline.savedArtwork(id) ?: thumbnailUri

@Composable
private fun BrowseHeader(title: String, subtitle: String?, onBack: () -> Unit, onPlayAll: (() -> Unit)?) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconButton(onClick = onBack, modifier = Modifier.size(34.dp)) {
            Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back", Modifier.size(20.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Column(Modifier.weight(1f).padding(start = 8.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            subtitle?.let {
                Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        onPlayAll?.let {
            IconButton(onClick = it, modifier = Modifier.size(34.dp)) {
                Icon(Icons.Filled.PlayArrow, "Play all", Modifier.size(20.dp))
            }
        }
    }
}

@Composable
private fun GroupRow(icon: ImageVector, artwork: String?, title: String, subtitle: String, onClick: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp)
            .clip(MaterialTheme.shapes.small)
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(44.dp).clip(MaterialTheme.shapes.small), contentAlignment = Alignment.Center) {
            if (artwork != null) {
                Artwork(artwork, 44.dp, MaterialTheme.shapes.small)
            } else {
                Icon(icon, null, Modifier.size(22.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun SectionLabel(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(horizontal = 24.dp, vertical = 10.dp),
    )
}

@Composable
private fun DownloadRow(
    app: DesktopApp,
    row: OfflineRecord,
    progress: cord.kasane.desktop.offline.DownloadProgress?,
    onPlay: (() -> Unit)? = null,
) {
    val track = row.track
    val artwork = app.offline.savedArtwork(row.videoId) ?: track?.thumbnailUri
    Row(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp)
            .clip(MaterialTheme.shapes.small)
            .then(if (onPlay != null) Modifier.clickable(onClick = onPlay) else Modifier)
            .padding(horizontal = 12.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Artwork(artwork, 44.dp, MaterialTheme.shapes.small)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(track?.title ?: row.videoId, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                when (row.state) {
                    "downloading" -> "Downloading · ${((progress?.fraction ?: 0f) * 100).toInt()}%"
                    "queued" -> row.failure ?: "Queued"
                    "failed" -> row.failure ?: "Download failed"
                    else -> track?.artist.orEmpty()
                },
                style = MaterialTheme.typography.bodySmall,
                color = if (row.state == "failed") MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (row.state == "downloading") {
                LinearProgressIndicator(
                    progress = { progress?.fraction ?: 0f },
                    modifier = Modifier.fillMaxWidth().padding(top = 4.dp).height(3.dp),
                    gapSize = 0.dp,
                    drawStopIndicator = {},
                )
            }
        }
        when (row.state) {
            "failed" -> {
                IconButton(onClick = { app.offline.retry(row.videoId) }, modifier = Modifier.size(34.dp)) {
                    Icon(Icons.Outlined.Refresh, "Retry download", Modifier.size(18.dp))
                }
                IconButton(onClick = { app.offline.remove(row.videoId) }, modifier = Modifier.size(34.dp)) {
                    Icon(Icons.Outlined.Delete, "Remove", Modifier.size(18.dp))
                }
            }
            else -> IconButton(onClick = { app.offline.remove(row.videoId) }, modifier = Modifier.size(34.dp)) {
                Icon(Icons.Outlined.Delete, if (row.pinned) "Remove from offline" else "Remove cached copy", Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

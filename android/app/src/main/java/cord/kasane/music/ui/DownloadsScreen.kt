package cord.kasane.music.ui

import cord.kasane.studio.components.StudioIcon

import cord.kasane.studio.components.StudioIconButton

import cord.kasane.studio.components.studioSurface

import cord.kasane.studio.components.StudioProgressBar
import cord.kasane.studio.components.StudioButton
import cord.kasane.studio.components.StudioButtonKind

import cord.kasane.studio.components.StudioText

import cord.kasane.studio.theme.Studio
import cord.kasane.studio.theme.StudioShapes
import cord.kasane.ui.components.kasaneSecondaryBorder
import cord.kasane.ui.components.kasaneSecondaryIconColors
import cord.kasane.ui.components.KasaneButtonShape
import cord.kasane.ui.components.KasaneBanner
import cord.kasane.studio.icons.KasaneIcons

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import cord.kasane.studio.compat.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import cord.kasane.music.KasaneApplication
import cord.kasane.music.model.Track
import cord.kasane.music.offline.*
import cord.kasane.music.ui.components.TrackArtwork
import cord.kasane.music.ui.theme.KasaneTheme
import cord.kasane.ui.components.KasaneEmptyState

@Composable
fun DownloadsScreen(app: KasaneApplication, onBack: () -> Unit, onPlay: (tracks: List<Track>, index: Int) -> Unit) {
    val records by app.offline.pinned.collectAsState(initial = emptyList())
    val progress by app.offline.progress.collectAsState()
    val usage by app.offline.usage.collectAsState()
    val offlineOnly by app.settings.offlineOnly.collectAsState()
    val wifiOnly by app.settings.wifiOnlyDownloads.collectAsState()
    val tracks by produceState<Map<String, Track>>(emptyMap(), records.map { it.videoId }) {
        value = records.mapNotNull { r -> app.database.trackDao().getTrackById(r.videoId)?.let { r.videoId to it } }.toMap()
    }
    LaunchedEffect(records.size) { app.offline.refreshUsage() }
    DownloadsContent(records, tracks, progress, usage, offlineOnly, onBack, onPlay,
        onCancelAll = app.offline::cancelAll, onRetry = app.offline::retry, onRemove = app.offline::remove,
        wifiOnly = wifiOnly, onAllowMobileData = { app.settings.setWifiOnlyDownloads(false) })
}

@Composable
fun DownloadsContent(
    records: List<AudioFileRecord>,
    tracks: Map<String, Track>,
    progress: Map<String, DownloadProgress>,
    usage: StorageUsage,
    offlineOnly: Boolean,
    onBack: () -> Unit,
    onPlay: (tracks: List<Track>, index: Int) -> Unit,
    onCancelAll: () -> Unit,
    onRetry: (String) -> Unit,
    onRemove: (String) -> Unit,
    wifiOnly: Boolean = false,
    onAllowMobileData: (() -> Unit)? = null,
) {
    val active = records.count { it.audioState == AudioState.QUEUED || it.audioState == AudioState.DOWNLOADING }
    var filterQuery by rememberSaveable { mutableStateOf("") }
    val q = filterQuery.trim()
    val filteredRecords = remember(records, tracks, q) {
        if (q.isEmpty()) records else records.filter { r ->
            val t = tracks[r.videoId]
            (t != null && (t.title.contains(q, true) || t.artist.contains(q, true) || t.album.orEmpty().contains(q, true))) ||
                r.videoId.contains(q, true)
        }
    }
    // Only complete saves are playable; the queue keeps this screen's order.
    val savedTracks = filteredRecords.filter { it.audioState == AudioState.SAVED }.mapNotNull { tracks[it.videoId] }
    val waitingForWifi = wifiOnly && records.any {
        it.audioState == AudioState.QUEUED &&
            (it.failure?.contains("unmetered", true) == true || it.failure?.contains("Wi-Fi", true) == true)
    }
    Column(Modifier.fillMaxSize()) {
        TopAppBar(
            title = { Text("Saved music") },
            navigationIcon = { StudioIconButton(KasaneIcons.ArrowBack, "Back", onBack, tint = Studio.colors.inkSecondary) },
            actions = { if (active > 0) StudioButton("Cancel all", onCancelAll, kind = StudioButtonKind.Quiet) },
            colors = TopAppBarDefaults.topAppBarColors(containerColor = Studio.colors.ground),
        )
        Text(
            "${usage.savedCount} saved · ${OfflinePolicy.formatBytes(usage.savedBytes)} on this device" +
                if (offlineOnly) " · Offline Only is on" else "",
            style = Studio.type.label, modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp))
        if (waitingForWifi && onAllowMobileData != null) {
            KasaneBanner(
                text = "Downloads are waiting for Wi-Fi.",
                icon = KasaneIcons.Info,
                actionLabel = "Use mobile data",
                onAction = onAllowMobileData,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
            )
        }
        if (records.isNotEmpty()) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedTextField(
                    value = filterQuery,
                    onValueChange = { filterQuery = it },
                    singleLine = true,
                    modifier = Modifier.weight(1f),
                    placeholder = { Text("Search saved music") },
                    leadingIcon = { StudioIcon(KasaneIcons.Search, Studio.colors.inkSecondary) },
                    trailingIcon = if (filterQuery.isNotEmpty()) {
                        { StudioIconButton(KasaneIcons.Close, "Clear search", { filterQuery = "" }, tint = Studio.colors.inkSecondary) }
                    } else null,
                )
                if (savedTracks.isNotEmpty()) {
                    OutlinedIconButton(colors = kasaneSecondaryIconColors(), border = kasaneSecondaryBorder(), shape = StudioShapes.round8, onClick = { onPlay(savedTracks, 0) }, modifier = Modifier.size(48.dp)) {
                        StudioIcon(KasaneIcons.Play, Studio.colors.inkSecondary, contentDescription = "Play saved")
                    }
                    OutlinedIconButton(colors = kasaneSecondaryIconColors(), border = kasaneSecondaryBorder(), shape = StudioShapes.round8, onClick = { onPlay(savedTracks.shuffled(), 0) }, modifier = Modifier.size(48.dp)) {
                        StudioIcon(KasaneIcons.Shuffle, Studio.colors.inkSecondary, contentDescription = "Shuffle saved")
                    }
                }
            }
        }
        if (records.isEmpty()) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                KasaneEmptyState(
                    icon = KasaneIcons.DownloadDone,
                    title = "Nothing saved yet",
                    subtitle = "Open a song's menu and choose Save offline, or save a playlist. Saved music plays without a connection and is never removed automatically.",
                )
            }
        } else if (filteredRecords.isEmpty()) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("No matching songs", style = Studio.type.title)
                    StudioButton("Clear search", { filterQuery = "" }, kind = StudioButtonKind.Quiet)
                }
            }
        } else LazyColumn(Modifier.fillMaxSize()) {
            items(filteredRecords, key = { it.videoId }) { record ->
                DownloadRow(record, tracks[record.videoId], progress[record.videoId],
                    onPlay = {
                        val index = savedTracks.indexOfFirst { it.id == record.videoId }
                        if (index >= 0) onPlay(savedTracks, index)
                    }, onRetry, onRemove)
            }
        }
    }
}

@Composable
fun DownloadRow(
    record: AudioFileRecord,
    track: Track?,
    progress: DownloadProgress?,
    onPlay: () -> Unit,
    onRetry: (String) -> Unit,
    onRemove: (String) -> Unit,
) {
    val state = record.audioState
    Row(
        Modifier.fillMaxWidth().then(if (state == AudioState.SAVED && track != null) Modifier.clickable { onPlay() } else Modifier)
            .padding(start = 16.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        TrackArtwork(track?.thumbnailUri, Modifier.size(48.dp))
        Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
            Text(track?.title ?: record.videoId, style = Studio.type.title, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(track?.artist.orEmpty(), style = Studio.type.small, maxLines = 1, overflow = TextOverflow.Ellipsis)
            when (state) {
                AudioState.SAVED -> StudioText("Saved · ${OfflinePolicy.formatBytes(record.contentLength)}", style = Studio.type.label,
                    color = Studio.colors.inkSecondary)
                AudioState.DOWNLOADING -> {
                    val fraction = progress?.fraction ?: 0f
                    StudioProgressBar(fraction, modifier = Modifier.fillMaxWidth().padding(top = 6.dp))
                    Text("Downloading · ${(fraction * 100).toInt()}%", style = Studio.type.label)
                }
                AudioState.QUEUED -> Text(record.failure ?: "Waiting in queue", style = Studio.type.label)
                AudioState.FAILED -> StudioText(record.failure ?: "Download failed", style = Studio.type.label,
                    color = Studio.colors.error)
                AudioState.CACHED -> Unit
            }
        }
        when (state) {
            AudioState.FAILED -> {
                StudioIconButton(KasaneIcons.Refresh, "Retry download", { onRetry(record.videoId) }, tint = Studio.colors.inkSecondary)
                StudioIconButton(KasaneIcons.Delete, "Remove", { onRemove(record.videoId) }, tint = Studio.colors.inkSecondary)
            }
            AudioState.QUEUED, AudioState.DOWNLOADING -> StudioIconButton(KasaneIcons.Close, "Cancel download", { onRemove(record.videoId) }, tint = Studio.colors.inkSecondary)
            else -> StudioIconButton(KasaneIcons.Delete, "Remove from offline", { onRemove(record.videoId) }, tint = Studio.colors.inkSecondary)
        }
    }
}

@Preview(showBackground = true, widthDp = 390, heightDp = 700)
@Composable
fun DownloadsPreview() {
    val now = 0L
    fun rec(id: String, state: AudioState, failure: String? = null) =
        AudioFileRecord(id, "ytm:$id:140", 140, "audio/mp4", 4_200_000, state.key, true, 0, failure, state == AudioState.SAVED, now, now)
    KasaneTheme(dynamicColor = false) {
        Box(Modifier.studioSurface(Studio.colors.ground), propagateMinConstraints = true) {
            DownloadsContent(
                listOf(rec("aaaaaaaaaaa", AudioState.SAVED), rec("bbbbbbbbbbb", AudioState.DOWNLOADING),
                    rec("ccccccccccc", AudioState.QUEUED, "Waiting for an unmetered network."),
                    rec("ddddddddddd", AudioState.FAILED, "This track is delivered as a streaming-only format and cannot be saved offline.")),
                mapOf("aaaaaaaaaaa" to Track("aaaaaaaaaaa", "Midnight City Lights", "Aether"), "bbbbbbbbbbb" to Track("bbbbbbbbbbb", "Subway Melancholy", "Dustin Corder"),
                    "ccccccccccc" to Track("ccccccccccc", "Synthetic Dawn", "Kuro"), "ddddddddddd" to Track("ddddddddddd", "Locked Format", "Unknown")),
                mapOf("bbbbbbbbbbb" to DownloadProgress(1_800_000, 4_200_000)), StorageUsage(4_200_000, 90_000_000, 1L shl 30, 1),
                false, {}, { _, _ -> }, {}, {}, {})
        }
    }
}

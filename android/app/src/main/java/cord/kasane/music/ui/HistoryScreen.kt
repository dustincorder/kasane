package cord.kasane.music.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import cord.kasane.music.library.matchingHistory
import cord.kasane.ui.library.LibrarySearchBar

import cord.kasane.studio.components.StudioRow

import cord.kasane.studio.components.studioSurface

import cord.kasane.studio.components.StudioDivider

import cord.kasane.studio.components.StudioText
import cord.kasane.studio.components.StudioIcon

import cord.kasane.studio.theme.Studio
import cord.kasane.studio.icons.KasaneIcons

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import cord.kasane.music.model.CatalogItem
import cord.kasane.music.model.CatalogPage
import cord.kasane.music.model.HistoryEntity
import cord.kasane.music.model.Track
import cord.kasane.music.ui.components.TrackArtwork
import cord.kasane.music.ui.components.TrackRow
import cord.kasane.music.ui.theme.*
import cord.kasane.ui.components.KasaneEmptyState
import cord.kasane.ui.components.displaySubtitle
import cord.kasane.ui.theme.*

/**
 * Listening history. The client's own plays are primary and never overwritten by the signed-in
 * YouTube Music feed ([remote]) — remote entries only supplement, deduplicated per (track, day)
 * by the shared `mergeHistory` (see its KDoc for the alignment contract). Offline/guest sessions
 * get exactly the local grouping. Mix rows relaunch their source instead of replaying one entry.
 */
@Composable
fun HistoryScreen(
    local: List<HistoryEntity>,
    remote: CatalogPage?,
    currentTrackId: String?,
    isPlaying: Boolean,
    isLoading: Boolean,
    favoriteIds: Set<String>,
    onPlay: (Track) -> Unit,
    onAddToQueue: (Track) -> Unit,
    onToggleFavorite: (Track) -> Unit,
    onOpenCatalog: (CatalogItem) -> Unit,
    onRelaunchMix: (HistoryEntity) -> Unit,
) {
    val merged = remember(local, remote) {
        cord.kasane.music.library.mergeHistory(local, remote?.shelves.orEmpty(),
            { it.playedAt }, { it.id }, { it.trackId })
    }
    var query by rememberSaveable { mutableStateOf("") }
    val shown = remember(merged, query) {
        merged.matchingHistory(query) { "${it.title} ${it.artist} ${it.album.orEmpty()}" }
    }
    when {
        merged.isNotEmpty() -> LazyColumn(Modifier.fillMaxSize()) {
            item(key = "search") { LibrarySearchBar(query, { query = it }, "Search history") }
            if (shown.isEmpty()) item(key = "no-matches") {
                KasaneEmptyState(
                    icon = KasaneIcons.Search,
                    title = "No matching history",
                    subtitle = "Try another title or artist.",
                    actionLabel = "Clear search",
                    onAction = { query = "" },
                )
            }
            shown.forEach { section ->
                item(key = "day|${section.label}") { HistoryDayHeader(section.label) }
                items(section.entries.size, key = { idx ->
                    val e = section.entries[idx]
                    e.local?.let { "l|${it.kind}|${it.id}|$idx" } ?: "r|${e.remote!!.kind}|${e.remote!!.id}|$idx"
                }) { idx ->
                    val entry = section.entries[idx]
                    entry.local?.let { localEntry ->
                        if (localEntry.kind == "mix") {
                            MixEntryRow(localEntry.thumbnailUri, localEntry.title, localEntry.artist) { onRelaunchMix(localEntry) }
                        } else {
                            val track = Track(localEntry.trackId, localEntry.title, localEntry.artist, localEntry.album,
                                thumbnailUri = localEntry.thumbnailUri)
                            TrackRow(
                                track = track,
                                isPlaying = currentTrackId == track.id && isPlaying,
                                isLoading = currentTrackId == track.id && isLoading,
                                onClick = { onPlay(track) },
                                onAddToQueue = { onAddToQueue(track) },
                                onToggleFavorite = { onToggleFavorite(track) },
                                isFavorite = favoriteIds.contains(track.id))
                        }
                    }
                    entry.remote?.let { item ->
                        val track = item.track()
                        if (track != null) {
                            TrackRow(
                                track = track,
                                isPlaying = currentTrackId == track.id && isPlaying,
                                isLoading = currentTrackId == track.id && isLoading,
                                onClick = { onPlay(track) },
                                onAddToQueue = { onAddToQueue(track) },
                                onToggleFavorite = { onToggleFavorite(track) },
                                isFavorite = favoriteIds.contains(track.id))
                        } else MixEntryRow(item.artwork, item.title, item.displaySubtitle) { onOpenCatalog(item) }
                    }
                }
            }
        }
        else -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            KasaneEmptyState(
                icon = KasaneIcons.History,
                title = "Nothing played yet",
                subtitle = "Songs, albums, and radio mixes you listen to appear here grouped by day.",
            )
        }
    }
}

@Composable
private fun HistoryDayHeader(title: String) {
    StudioText(title, style = Studio.type.label, color = Studio.colors.inkSecondary,
        modifier = Modifier.padding(horizontal = 20.dp, vertical = 12.dp))
}

@Composable
private fun HistoryDivider() {
    StudioDivider(Modifier.padding(horizontal = 16.dp))
}

/** A non-song history entry (mix, radio seed, playlist): artwork, title and a chevron that opens/relaunches it. */
@Composable
private fun MixEntryRow(artwork: String?, title: String, subtitle: String, onClick: () -> Unit) {
    StudioRow(
        title,
        divider = false,
        summary = (subtitle).takeIf { subtitle.isNotBlank() },
        leadingAccessory = { TrackArtwork(artwork, Modifier.size(44.dp), shape = RoundedCornerShape(6.dp)) },
        modifier = Modifier.heightIn(min = 56.dp).clickable(onClickLabel = "Open $title", onClick = onClick),
    ) { StudioIcon(KasaneIcons.ChevronRight, Studio.colors.inkSecondary) }
}

@Preview(showBackground = true, widthDp = 390, heightDp = 844)
@Composable
fun HistoryLocalPreview() {
    KasaneTheme(dynamicColor = false) {
        Box(Modifier.studioSurface(Studio.colors.ground), propagateMinConstraints = true) {
            HistoryScreen(
                local = listOf(
                    HistoryEntity(id = 1, kind = "mix", trackId = "seed1", title = "Mix — Midnight City", artist = "M83"),
                    HistoryEntity(id = 2, trackId = "t1", title = "Midnight City", artist = "M83"),
                    HistoryEntity(id = 3, trackId = "t2", title = "Everything Now", artist = "Arcade Fire",
                        playedAt = System.currentTimeMillis() - 2 * 24 * 3600 * 1000L)),
                remote = null, currentTrackId = "t1", isPlaying = true, isLoading = false,
                favoriteIds = setOf("t2"), onPlay = {}, onAddToQueue = {}, onToggleFavorite = {},
                onOpenCatalog = {}, onRelaunchMix = {})
        }
    }
}

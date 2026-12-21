package cord.kasane.music.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import cord.kasane.music.home.HomeSection
import cord.kasane.music.model.CatalogChip
import cord.kasane.music.model.CatalogItem
import cord.kasane.music.model.Track
import cord.kasane.music.profile.SessionMood
import cord.kasane.music.ui.components.CollectionContextMenu
import cord.kasane.music.ui.components.LocalOfflineBadges
import cord.kasane.music.ui.components.OfflineBadge
import cord.kasane.music.ui.components.TrackContextMenu
import cord.kasane.studio.brand.StudioState
import cord.kasane.ui.components.SessionMoodChip
import cord.kasane.ui.studio.StudioHomeActions
import cord.kasane.ui.studio.StudioHomeScreen

/**
 * Home entry: the Studio 2.0 screen when [studio] is on, otherwise the Material one. Both take the same state and actions, so
 * the switch changes only the drawing; the track and collection menus stay the app's own sheets.
 */
@Composable
fun HomeEntry(
    studio: Boolean,
    playingFraction: () -> Float,
    sections: List<HomeSection>,
    loading: Boolean,
    refreshing: Boolean,
    error: String?,
    offlineOnly: Boolean,
    currentTrackId: String?,
    actions: HomeActions,
    chips: List<CatalogChip>,
    selectedChip: String?,
    onChip: (CatalogChip?) -> Unit,
    accountAvatar: String?,
    sessionMood: SessionMood?,
    onOpenMood: (() -> Unit)?,
    onResetMood: (() -> Unit)?,
    hasMore: Boolean,
    loadingMore: Boolean,
    onLoadMore: () -> Unit,
) {
    if (!studio) {
        HomeScreen(sections, loading, refreshing, error, offlineOnly, currentTrackId, actions, chips, selectedChip, onChip, accountAvatar, sessionMood, onOpenMood, onResetMood, hasMore, loadingMore, onLoadMore)
        return
    }
    val badges = LocalOfflineBadges.current
    val studioActions = remember(actions) {
        StudioHomeActions(
            playTrack = actions.playTrack, playList = { tracks, index, shuffle -> actions.playList(if (shuffle) tracks.shuffled() else tracks, index) }, open = actions.open, openSearch = actions.openSearch,
            openSaved = actions.openSaved, refresh = actions.refresh, openShelf = actions.openShelf,
            trackMenu = { track, content ->
                var open by remember { mutableStateOf(false) }
                content { open = true }
                TrackContextMenu(track, open, { open = false }, { actions.playTrack(track) })
            },
            collectionMenu = { item, content ->
                var open by remember { mutableStateOf(false) }
                content { open = true }
                CollectionContextMenu(item, open) { open = false }
            },
            goOnline = actions.goOnline,
        )
    }
    StudioHomeScreen(
        sections = sections, loading = loading, refreshing = refreshing, error = error, offlineOnly = offlineOnly,
        currentTrackId = currentTrackId, playingFraction = playingFraction, actions = studioActions,
        chips = chips, selectedChip = selectedChip, onChip = onChip,
        stateOf = { when (badges[it.id]) { OfflineBadge.SAVED -> StudioState.Saved; OfflineBadge.DOWNLOADING -> StudioState.Saving; else -> StudioState.None } },
        greeting = "Kasane", notice = null,
        headerTrailing = {
            if (sessionMood != null && onOpenMood != null) SessionMoodChip(session = sessionMood, onClick = onOpenMood, onResetToAuto = onResetMood)
            Box(Modifier.size(48.dp).clickable(onClickLabel = "Open profile", onClick = actions.openProfile), contentAlignment = Alignment.Center) { AccountAvatar(accountAvatar, 32.dp) }
        },
        hasMore = hasMore, loadingMore = loadingMore, onLoadMore = onLoadMore,
    )
}

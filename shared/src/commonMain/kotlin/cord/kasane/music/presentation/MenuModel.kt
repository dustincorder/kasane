package cord.kasane.music.presentation

import cord.kasane.music.model.CatalogItem
import cord.kasane.music.model.CatalogKind
import cord.kasane.music.provider.CloudLikeState

/** Where an entry sits in a track or collection menu. Groups are separated by dividers, never by separate surfaces. */
enum class MenuGroup { Playback, Library, Navigate, Offline, Share }

/**
 * Every action a track or collection menu can offer. The platform shell maps an action to its icon and callback; the model
 * decides only *which* entries exist, in what order and in what state (docs/SCREEN_SPEC.md, "Cross-screen requirements").
 */
enum class MenuAction(val defaultLabel: String) {
    Play("Play"), Shuffle("Shuffle"), PlayNext("Play next"), AddToQueue("Add to queue"), StartRadio("Start radio"),
    Like("Like on YouTube Music"), RemoveLike("Remove YouTube Music like"), Dislike("Dislike on YouTube Music"), RemoveDislike("Remove YouTube Music dislike"),
    AddToPlaylist("Add to playlist"), SaveOffline("Save offline"), RemoveOffline("Remove from offline"), CancelDownload("Cancel download"), RetrySave("Retry saving offline"),
    GoToAlbum("Go to album"), GoToArtist("Go to artist"), Lyrics("Lyrics"), TrackDetails("Track details"), Share("Share"),
}

data class MenuItem(val action: MenuAction, val label: String = action.defaultLabel, val group: MenuGroup, val enabled: Boolean = true)

enum class OfflineState { SAVED, DOWNLOADING, QUEUED, FAILED }

data class RatingLabels(val like: String?, val dislike: String?)

/** What the menu needs to know about the track and the surface; no callbacks, no UI types. */
data class TrackMenuInput(
    val isLocal: Boolean,
    /** True for a streamable YouTube track (valid video id, not a local file). */
    val isYouTube: Boolean,
    val isCurrent: Boolean = false,
    val offlineOnly: Boolean = false,
    val canPlayNext: Boolean = true,
    val canAddToQueue: Boolean = true,
    val signedIn: Boolean = false,
    val likeState: CloudLikeState? = null,
    val ratingPending: Boolean = false,
    val dislikeSupported: Boolean = false,
    val canAddToPlaylist: Boolean = false,
    val canSave: Boolean = false,
    val offline: OfflineState? = null,
    val hasAlbumLink: Boolean = false,
    val hasArtistLink: Boolean = false,
    val canShowLyrics: Boolean = false,
    val canShowDetails: Boolean = false,
    val canShare: Boolean = false,
)

object TrackMenu {
    /** Account ratings exist only for a signed-in user and a YouTube track; an existing rating turns into its removal. */
    fun ratings(signedIn: Boolean, local: Boolean, state: CloudLikeState?, dislikeSupported: Boolean): RatingLabels =
        if (!signedIn || local) RatingLabels(null, null) else RatingLabels(
            when (state) {
                CloudLikeState.LIKED -> MenuAction.RemoveLike.defaultLabel
                CloudLikeState.LOADING -> "Loading YouTube Music rating…"
                CloudLikeState.UNKNOWN, null -> "Like on YouTube Music (status unknown)"
                else -> MenuAction.Like.defaultLabel
            },
            if (!dislikeSupported) null else if (state == CloudLikeState.DISLIKED) MenuAction.RemoveDislike.defaultLabel else MenuAction.Dislike.defaultLabel,
        )

    /** The one track menu for every platform and surface: context menu, overflow button and accessibility actions. */
    fun build(i: TrackMenuInput): List<MenuItem> = buildList {
        if (!i.isCurrent) add(MenuItem(MenuAction.Play, group = MenuGroup.Playback))
        if (i.canPlayNext) add(MenuItem(MenuAction.PlayNext, group = MenuGroup.Playback))
        if (i.canAddToQueue) add(MenuItem(MenuAction.AddToQueue, group = MenuGroup.Playback))
        // Radio pages come from YouTube: hidden under Offline Only rather than dead.
        if (i.isYouTube && !i.offlineOnly) add(MenuItem(MenuAction.StartRadio, group = MenuGroup.Playback))
        val r = ratings(i.signedIn, i.isLocal, i.likeState, i.dislikeSupported)
        r.like?.let {
            add(MenuItem(if (i.likeState == CloudLikeState.LIKED) MenuAction.RemoveLike else MenuAction.Like, it, MenuGroup.Library, !i.ratingPending && i.likeState != CloudLikeState.LOADING))
        }
        r.dislike?.let {
            add(MenuItem(if (i.likeState == CloudLikeState.DISLIKED) MenuAction.RemoveDislike else MenuAction.Dislike, it, MenuGroup.Library, !i.ratingPending))
        }
        if (i.canAddToPlaylist) add(MenuItem(MenuAction.AddToPlaylist, group = MenuGroup.Library))
        if (i.canSave) add(MenuItem(
            when (i.offline) {
                OfflineState.SAVED -> MenuAction.RemoveOffline
                OfflineState.DOWNLOADING, OfflineState.QUEUED -> MenuAction.CancelDownload
                OfflineState.FAILED -> MenuAction.RetrySave
                null -> MenuAction.SaveOffline
            }, group = MenuGroup.Library,
        ))
        if (i.hasAlbumLink) add(MenuItem(MenuAction.GoToAlbum, group = MenuGroup.Navigate))
        if (i.hasArtistLink) add(MenuItem(MenuAction.GoToArtist, group = MenuGroup.Navigate))
        if (i.canShowLyrics) add(MenuItem(MenuAction.Lyrics, group = MenuGroup.Navigate))
        if (i.canShowDetails) add(MenuItem(MenuAction.TrackDetails, group = MenuGroup.Navigate))
        if (i.canShare) add(MenuItem(MenuAction.Share, group = MenuGroup.Navigate))
    }
}

/** True when [item] is a playlist or album that supports collection-level actions. */
fun isCollectionMenuEligible(item: CatalogItem): Boolean = item.id.isNotBlank() && (item.kind == CatalogKind.PLAYLIST || item.kind == CatalogKind.ALBUM)

/** Canonical YouTube Music share URL, or null for private (Liked songs) and unsupported collections. */
fun catalogShareUrl(item: CatalogItem): String? {
    val id = item.id.trim()
    if (id.isEmpty()) return null
    return when (item.kind) {
        CatalogKind.PLAYLIST -> {
            val raw = id.removePrefix("VL").trim()
            if (raw.isEmpty() || raw.equals("LM", ignoreCase = true)) null else "https://music.youtube.com/playlist?list=$raw"
        }
        CatalogKind.ALBUM -> "https://music.youtube.com/browse/$id"
        else -> null
    }
}

object CollectionMenu {
    private val network = listOf(MenuAction.Play, MenuAction.Shuffle, MenuAction.PlayNext, MenuAction.AddToQueue, MenuAction.StartRadio)

    /** Only backend-supported actions in [available] appear; network-bound ones hide under Offline Only; Share hides for private collections. */
    fun build(item: CatalogItem, offlineOnly: Boolean, available: Set<MenuAction>): List<MenuItem> {
        if (!isCollectionMenuEligible(item)) return emptyList()
        return buildList {
            if (!offlineOnly) {
                network.filter { it in available }.forEach { add(MenuItem(it, group = MenuGroup.Playback)) }
                if (MenuAction.SaveOffline in available) add(MenuItem(MenuAction.SaveOffline, group = MenuGroup.Offline))
            }
            if (catalogShareUrl(item) != null && MenuAction.Share in available) add(MenuItem(MenuAction.Share, group = MenuGroup.Share))
        }
    }
}

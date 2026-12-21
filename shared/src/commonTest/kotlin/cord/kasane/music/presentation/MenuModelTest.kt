package cord.kasane.music.presentation

import cord.kasane.music.model.CatalogItem
import cord.kasane.music.model.CatalogKind
import cord.kasane.music.provider.CloudLikeState
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class MenuModelTest {
    private fun base() = TrackMenuInput(isLocal = false, isYouTube = true)
    private fun actions(i: TrackMenuInput) = TrackMenu.build(i).map { it.action }

    @Test fun anOnlineTrackGetsTheFullStableOrder() {
        val items = TrackMenu.build(base().copy(canPlayNext = true, canAddToQueue = true, signedIn = true, likeState = CloudLikeState.NEUTRAL, dislikeSupported = true,
            canAddToPlaylist = true, canSave = true, hasAlbumLink = true, hasArtistLink = true, canShowLyrics = true, canShowDetails = true, canShare = true))
        assertEquals(listOf(MenuAction.Play, MenuAction.PlayNext, MenuAction.AddToQueue, MenuAction.StartRadio, MenuAction.Like, MenuAction.Dislike,
            MenuAction.AddToPlaylist, MenuAction.SaveOffline, MenuAction.GoToAlbum, MenuAction.GoToArtist, MenuAction.Lyrics, MenuAction.TrackDetails, MenuAction.Share),
            items.map { it.action })
        assertEquals(listOf(MenuGroup.Playback, MenuGroup.Library, MenuGroup.Navigate), items.map { it.group }.distinct())
    }

    @Test fun theCurrentTrackHasNoPlayEntry() {
        assertTrue(MenuAction.Play !in actions(base().copy(isCurrent = true)))
    }

    @Test fun radioNeedsAYouTubeTrackAndNetwork() {
        assertTrue(MenuAction.StartRadio in actions(base()))
        assertTrue(MenuAction.StartRadio !in actions(base().copy(offlineOnly = true)))
        assertTrue(MenuAction.StartRadio !in actions(base().copy(isYouTube = false)))
    }

    @Test fun guestsAndLocalTracksNeverSeeAccountMutations() {
        assertNull(TrackMenu.ratings(signedIn = false, local = false, state = CloudLikeState.LIKED, dislikeSupported = true).like)
        val local = TrackMenu.ratings(signedIn = true, local = true, state = CloudLikeState.LIKED, dislikeSupported = true)
        assertNull(local.like); assertNull(local.dislike)
        assertTrue(actions(base().copy(signedIn = false, likeState = CloudLikeState.LIKED)).none { it == MenuAction.Like || it == MenuAction.RemoveLike })
    }

    @Test fun anExistingRatingTurnsIntoItsRemoval() {
        assertEquals("Remove YouTube Music like", TrackMenu.ratings(true, false, CloudLikeState.LIKED, true).like)
        assertEquals("Remove YouTube Music dislike", TrackMenu.ratings(true, false, CloudLikeState.DISLIKED, true).dislike)
        assertNull(TrackMenu.ratings(true, false, CloudLikeState.NEUTRAL, false).dislike)
        val liked = TrackMenu.build(base().copy(signedIn = true, likeState = CloudLikeState.LIKED))
        assertEquals(MenuAction.RemoveLike, liked.first { it.group == MenuGroup.Library }.action)
    }

    @Test fun ratingEntriesAreDisabledWhileARequestIsPendingOrLoading() {
        val pending = TrackMenu.build(base().copy(signedIn = true, likeState = CloudLikeState.NEUTRAL, ratingPending = true, dislikeSupported = true))
        assertTrue(pending.filter { it.action == MenuAction.Like || it.action == MenuAction.Dislike }.all { !it.enabled })
        val loading = TrackMenu.build(base().copy(signedIn = true, likeState = CloudLikeState.LOADING)).first { it.action == MenuAction.Like }
        assertTrue(!loading.enabled); assertEquals("Loading YouTube Music rating…", loading.label)
    }

    @Test fun theOfflineEntryFollowsTheSaveState() {
        fun entry(state: OfflineState?, canSave: Boolean = true) = TrackMenu.build(base().copy(canSave = canSave, offline = state)).firstOrNull { it.group == MenuGroup.Library }?.action
        assertEquals(MenuAction.SaveOffline, entry(null))
        assertEquals(MenuAction.RemoveOffline, entry(OfflineState.SAVED))
        assertEquals(MenuAction.CancelDownload, entry(OfflineState.DOWNLOADING))
        assertEquals(MenuAction.CancelDownload, entry(OfflineState.QUEUED))
        assertEquals(MenuAction.RetrySave, entry(OfflineState.FAILED))
        assertNull(entry(null, canSave = false))
    }

    @Test fun collectionMenusHideNetworkActionsUnderOfflineOnlyAndShareThePrivateLikesNever() {
        val album = CatalogItem("MPREb_x", CatalogKind.ALBUM, "Album")
        val online = CollectionMenu.build(album, offlineOnly = false, available = setOf(MenuAction.Play, MenuAction.Shuffle, MenuAction.PlayNext, MenuAction.AddToQueue, MenuAction.StartRadio, MenuAction.SaveOffline, MenuAction.Share))
        assertEquals(listOf(MenuAction.Play, MenuAction.Shuffle, MenuAction.PlayNext, MenuAction.AddToQueue, MenuAction.StartRadio, MenuAction.SaveOffline, MenuAction.Share), online.map { it.action })
        assertEquals(listOf(MenuAction.Share), CollectionMenu.build(album, offlineOnly = true, available = MenuAction.entries.toSet()).map { it.action })
        val liked = CatalogItem("VLLM", CatalogKind.PLAYLIST, "Liked songs")
        assertTrue(MenuAction.Share !in CollectionMenu.build(liked, false, MenuAction.entries.toSet()).map { it.action })
        assertTrue(CollectionMenu.build(CatalogItem("a1", CatalogKind.ARTIST, "Artist"), false, MenuAction.entries.toSet()).isEmpty())
    }

    @Test fun shareUrlsAreCanonical() {
        assertEquals("https://music.youtube.com/playlist?list=PLabc", catalogShareUrl(CatalogItem("VLPLabc", CatalogKind.PLAYLIST, "P")))
        assertEquals("https://music.youtube.com/browse/MPREb_x", catalogShareUrl(CatalogItem("MPREb_x", CatalogKind.ALBUM, "A")))
        assertNull(catalogShareUrl(CatalogItem("LM", CatalogKind.PLAYLIST, "Liked")))
        assertNull(catalogShareUrl(CatalogItem("", CatalogKind.ALBUM, "x")))
    }
}

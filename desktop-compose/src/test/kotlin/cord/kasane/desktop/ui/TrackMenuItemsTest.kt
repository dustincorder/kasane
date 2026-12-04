package cord.kasane.desktop.ui

import cord.kasane.music.model.CatalogItem
import cord.kasane.music.model.CatalogKind
import cord.kasane.music.model.Track
import cord.kasane.music.provider.CloudLikeState
import cord.kasane.music.provider.TrackLinks
import cord.kasane.ui.components.LIKED_SONGS_PLAYLIST_ID
import cord.kasane.ui.components.catalogShareUrl
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Offline-mode menu policy: entries that only fetch online content are hidden, not dead. */
class TrackMenuItemsTest {
    private fun actions(offline: Boolean) = object : Actions {
        override val offlineOnly = offline
        override fun play(track: Track) {}
        override fun playNext(track: Track) {}
        override fun addToQueue(track: Track) {}
        override fun startRadio(track: Track) {}
        override fun open(item: CatalogItem) {}
        override fun playList(tracks: List<Track>, index: Int, shuffle: Boolean) {}
        override val likesEnabled = false
        override fun likeState(id: String): CloudLikeState? = null
        override fun isLikePending(id: String) = false
        override fun toggleLike(track: Track) {}
        override fun toggleDislike(track: Track) {}
        override fun addToPlaylist(track: Track) {}
        override fun lyrics(track: Track) {}
        override fun share(track: Track) {}
        override fun linksFor(id: String): TrackLinks? = null
        override fun loadLinks(track: Track) {}
        override fun offlineBadge(track: Track) = null
        override fun saveOffline(track: Track) {}
        override fun removeOffline(track: Track) {}
        override fun retryOffline(track: Track) {}
    }

    private val youtubeTrack = Track("abcdefghijk", "Song", "Artist") // 11-char id, youtube source

    @Test fun radioIsHiddenUnderOfflineOnly() {
        val items = trackMenuItems(youtubeTrack, actions(offline = true))
        assertNull(items.firstOrNull { it.label == "Start radio" })
    }

    @Test fun radioIsOfferedWhenOnline() {
        val items = trackMenuItems(youtubeTrack, actions(offline = false))
        assertNotNull(items.firstOrNull { it.label == "Start radio" })
    }

    @Test fun queueActionsStayAvailableOffline() {
        // Play next / Add to queue work on saved bytes — they must not be cut with radio.
        val labels = trackMenuItems(youtubeTrack, actions(offline = true)).map { it.label }
        assertNotNull(labels.firstOrNull { it == "Play next" })
        assertNotNull(labels.firstOrNull { it == "Add to queue" })
    }

    @Test fun playlistAndAlbumCollectionMenusExposeSupportedActionsAndHidePrivateShare() {
        val playlist = CatalogItem("VLPL123456", CatalogKind.PLAYLIST, "Chill Mix", "Kasane")
        val album = CatalogItem("MPREb_abc123", CatalogKind.ALBUM, "Mezzanine", "Massive Attack")
        val liked = CatalogItem(LIKED_SONGS_PLAYLIST_ID, CatalogKind.PLAYLIST, "Liked songs", "YouTube Music")
        val artist = CatalogItem("UCartist", CatalogKind.ARTIST, "Artist")

        val plLabels = collectionMenuItems(playlist, actions(offline = false)).map { it.label }
        assertEquals(
            listOf("Play", "Shuffle", "Play next", "Add to queue", "Start radio", "Save offline", "Copy link"),
            plLabels,
        )
        assertEquals("https://music.youtube.com/playlist?list=PL123456", catalogShareUrl(playlist))
        assertEquals("https://music.youtube.com/browse/MPREb_abc123", catalogShareUrl(album))
        assertNull(catalogShareUrl(liked), "Private Liked songs playlist must not emit a dead public share link")

        val likedLabels = collectionMenuItems(liked, actions(offline = false)).map { it.label }
        assertNull(likedLabels.firstOrNull { it == "Copy link" })
        assertNotNull(likedLabels.firstOrNull { it == "Save offline" })

        assertTrue(collectionMenuItems(artist, actions(offline = false)).isEmpty(), "Artists are not track collections")

        // Under Offline Only, cloud-fetching collection entries hide instead of failing on click
        val offlineLabels = collectionMenuItems(playlist, actions(offline = true)).map { it.label }
        assertEquals(listOf("Copy link"), offlineLabels)
    }
}

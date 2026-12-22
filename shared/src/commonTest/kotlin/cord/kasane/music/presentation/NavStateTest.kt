package cord.kasane.music.presentation

import cord.kasane.music.model.CatalogItem
import cord.kasane.music.model.CatalogKind
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class NavStateTest {
    private val album = Route.Collection(CatalogItem("MPREb_x", CatalogKind.ALBUM, "Album"))

    @Test fun backClosesTheMostTransientThingFirst() {
        var s = NavState(top = TopLevel.Library, library = LibraryTab.History, details = listOf(album), overlays = listOf(Route.Settings(), Route.Connect), playerOpen = true, sheetOpen = true)
        val order = mutableListOf<String>()
        while (true) {
            val before = s
            s = s.back() ?: break
            order += when {
                before.sheetOpen && !s.sheetOpen -> "sheet"
                before.playerOpen && !s.playerOpen -> "player"
                s.overlays.size < before.overlays.size -> "overlay"
                s.details.size < before.details.size -> "detail"
                s.library != before.library -> "library tab"
                s.top != before.top -> "top"
                else -> "?"
            }
        }
        assertEquals(listOf("sheet", "player", "overlay", "overlay", "detail", "library tab", "top"), order)
        assertEquals(NavState(), s)
    }

    @Test fun backFromAnOverlayOpenedInsideSettingsReturnsToSettingsNotToTheTab() {
        val s = NavState(top = TopLevel.Library, overlays = listOf(Route.Settings(), Route.Connect))
        val once = checkNotNull(s.back())
        assertEquals(listOf<Route>(Route.Settings()), once.overlays)
        assertEquals(TopLevel.Library, once.top)
    }

    @Test fun nestedAccountOverlaysReturnToTheirCallerInOrder() {
        val library = NavState(top = TopLevel.Library)
        val profile = library.openOverlay(Route.Profile)
        val settings = profile.openOverlay(Route.Settings(SettingsGroup.Devices))
        val connect = settings.openOverlay(Route.Connect)

        assertEquals(settings, connect.back())
        assertEquals(profile, settings.back())
        assertEquals(profile, profile.openOverlay(Route.Saved).back())
        assertEquals(library, profile.back())
    }

    @Test fun backOnTheHomeRootDoesNothingAndNeverExits() {
        assertNull(NavState().back())
    }

    @Test fun selectingATopLevelClearsDetailsAndOverlaysAndTheLibraryFilter() {
        val s = NavState(top = TopLevel.Library, library = LibraryTab.Albums, details = listOf(album), overlays = listOf(Route.Profile)).select(TopLevel.Search)
        assertEquals(NavState(top = TopLevel.Search), s)
    }

    @Test fun selectingTheSameTopLevelPopsToItsRoot() {
        val s = NavState(top = TopLevel.Library, library = LibraryTab.Albums, details = listOf(album)).select(TopLevel.Library)
        assertEquals(NavState(top = TopLevel.Library), s)
    }

    @Test fun opening_a_library_tab_selects_the_library_with_that_tab_by_name_not_index() {
        val s = NavState().openLibrary(LibraryTab.Saved)
        assertEquals(TopLevel.Library, s.top); assertEquals(LibraryTab.Saved, s.library)
        assertTrue(LibraryTab.entries.map { it.name }.containsAll(listOf("All", "History", "Saved", "LocalFiles", "Playlists", "Albums", "Artists")))
    }

    @Test fun pushingTheSameOverlayTwiceDoesNotStackIt() {
        val s = NavState().openOverlay(Route.Connect).openOverlay(Route.Connect)
        assertEquals(listOf<Route>(Route.Connect), s.overlays)
    }

    @Test fun navigationNeverTouchesPlayback() {
        // Back is a pure state transition: it cannot express a playback command.
        val s = NavState(playerOpen = true)
        assertEquals(false, s.back()!!.playerOpen)
    }
}

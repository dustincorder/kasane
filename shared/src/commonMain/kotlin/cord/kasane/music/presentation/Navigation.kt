package cord.kasane.music.presentation

import cord.kasane.music.model.CatalogItem

/** Top-level destinations. Android phones show the first three; desktop, tablet and TV add Settings. */
enum class TopLevel { Home, Search, Library, Settings }

/** Library views by name (never by index, which changed meaning with the sign-in state). */
enum class LibraryTab { All, History, Saved, LocalFiles, Playlists, Albums, Artists }

enum class SettingsGroup { Account, Playback, Sound, Storage, Appearance, Devices, About }

sealed interface Route {
    /** A collection, artist or shelf page opened from a catalogue item. */
    data class Collection(val item: CatalogItem) : Route
    data object Profile : Route
    data class Settings(val group: SettingsGroup? = null) : Route
    data object Connect : Route
    data object Saved : Route
    data class TrackDetails(val trackId: String) : Route
}

/**
 * Navigation as pure state: the top-level destination, a stack of detail pages inside it, a stack of overlays above it
 * (Profile, Settings, Connect), the Now Playing stage and a transient sheet or menu. Back never expresses a playback
 * command (docs/SCREEN_SPEC.md, "Global navigation model").
 */
data class NavState(
    val top: TopLevel = TopLevel.Home,
    val library: LibraryTab = LibraryTab.All,
    val details: List<Route> = emptyList(),
    val overlays: List<Route> = emptyList(),
    val playerOpen: Boolean = false,
    val sheetOpen: Boolean = false,
) {
    /**
     * One Back step: sheet, then Now Playing, then overlays (last opened first, so Connect opened from Settings returns to
     * Settings), then detail pages, then a non-default Library view, then the top-level destination back to Home.
     * Null when there is nothing left to close: Back on the Home root never exits the app.
     */
    fun back(): NavState? = when {
        sheetOpen -> copy(sheetOpen = false)
        playerOpen -> copy(playerOpen = false)
        overlays.isNotEmpty() -> copy(overlays = overlays.dropLast(1))
        details.isNotEmpty() -> copy(details = details.dropLast(1))
        top == TopLevel.Library && library != LibraryTab.All -> copy(library = LibraryTab.All)
        top != TopLevel.Home -> NavState(top = TopLevel.Home)
        else -> null
    }

    /** Selecting a destination (also re-selecting the current one) returns to its root and clears everything above it. */
    fun select(destination: TopLevel): NavState = NavState(top = destination, playerOpen = playerOpen, sheetOpen = false)

    fun openLibrary(tab: LibraryTab): NavState = NavState(top = TopLevel.Library, library = tab)

    fun push(detail: Route): NavState = copy(details = details + detail)

    fun openOverlay(route: Route): NavState = if (overlays.lastOrNull() == route) this else copy(overlays = overlays + route)
}

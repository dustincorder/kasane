package cord.kasane.desktop.ui

import cord.kasane.music.model.CatalogItem
import cord.kasane.music.model.CatalogKind
import cord.kasane.music.model.CatalogShelf
import cord.kasane.music.model.Track

/**
 * One block of Home. Online Home is YouTube Music's own feed (shelves, order and content untouched); the offline kinds
 * exist only when no network is used, where Kasane's own recommender works on saved and imported music.
 */
sealed interface DesktopHomeSection {
    val key: String
    val title: String
    /** A song shelf as compact rows (e.g. "Song mixes", "More like…"); a tap starts that song's radio. */
    data class TrackRows(override val key: String, override val title: String, val tracks: List<Track>, val more: String? = null) : DesktopHomeSection
    /** A shelf the service sent as a cover grid ("Speed dial", the official opening block): drawn as a grid, content untouched. */
    data class Grid(override val key: String, override val title: String, val items: List<CatalogItem>, val more: String? = null) : DesktopHomeSection
    /** Albums, playlists, mixes, artists, videos, mixed shelves: cover cards, each item keeping its own kind. */
    data class Cards(override val key: String, override val title: String, val items: List<CatalogItem>, val more: String? = null) : DesktopHomeSection
    /** Offline only: music saved on this computer — the only shelf guaranteed to play with no network. */
    data class SavedOffline(override val title: String, val tracks: List<Track>) : DesktopHomeSection { override val key = "saved" }
    /** Offline only: a locally computed shelf (heavy rotation, recently added, your mix, local radio): every card queues the shelf. */
    data class OfflineShelf(override val key: String, override val title: String, val tracks: List<Track>) : DesktopHomeSection
}

/**
 * Builds Home with a hard online/offline boundary (docs/PRODUCT_SPEC.md, "Online and offline Home"):
 * online is exactly the shelves YouTube Music returned, in its order, with its items — Kasane adds, hides, reorders,
 * truncates or relabels nothing; offline is Kasane's own recommender over saved music and local listening signals.
 */
internal object HomeComposer {
    fun build(
        remote: List<CatalogShelf>,
        saved: List<Track> = emptyList(),
        offlineOnly: Boolean = false,
        signals: Map<String, cord.kasane.music.recommend.TrackSignal> = emptyMap(),
        now: Long = 0L,
        taste: cord.kasane.music.recommend.MusicTaste? = null,
    ): List<DesktopHomeSection> =
        if (offlineOnly) offline(saved, signals, now, taste) else remote.mapIndexedNotNull { index, shelf -> classify(index, shelf) }

    private fun offline(saved: List<Track>, signals: Map<String, cord.kasane.music.recommend.TrackSignal>, now: Long,
        taste: cord.kasane.music.recommend.MusicTaste?): List<DesktopHomeSection> {
        val out = mutableListOf<DesktopHomeSection>()
        val clock = if (now > 0) now else 1L
        val engine = cord.kasane.music.recommend.RecommendationEngine
        // Independent lenses on the same collection overlap by nature; no cross-section dedup.
        val rotation = engine.heavyRotation(saved, signals, clock, 12)
        if (rotation.size >= 3) out += DesktopHomeSection.OfflineShelf("heavy-rotation", "Heavy rotation", rotation)
        val playedRecent = engine.recentlyPlayed(saved, signals, 12)
        if (playedRecent.size >= 3) out += DesktopHomeSection.OfflineShelf("offline-recent", "Recently played", playedRecent)
        saved.distinctBy { it.id }.take(12).takeIf { it.isNotEmpty() }?.let { out += DesktopHomeSection.SavedOffline("Saved for offline", it) }
        val added = engine.recentlyAdded(saved, signals, 12)
        if (added.size >= 3) out += DesktopHomeSection.OfflineShelf("recently-added", "Recently added", added)
        val mix = engine.personalMix(saved, signals, clock, 25, taste)
        if (mix.size >= 4) out += DesktopHomeSection.OfflineShelf("your-mix", "Your offline mix", mix)
        rotation.firstOrNull()?.let { seed ->
            val radioTracks = engine.localRadio(seed, saved, signals, clock, 25, taste)
            if (radioTracks.size >= 4) out += DesktopHomeSection.OfflineShelf("local-radio", "Local radio — ${seed.artist}", radioTracks)
        }
        return out
    }

    /** Presentation only: song-led shelves are rows, everything else cards. Items and their order never change. */
    private fun classify(index: Int, shelf: CatalogShelf): DesktopHomeSection? {
        val items = shelf.items
        if (items.isEmpty()) return null
        val key = "remote:$index"
        if (shelf.grid) return DesktopHomeSection.Grid(key, shelf.title, items, shelf.moreBrowseId)
        val songs = items.count { it.kind == CatalogKind.SONG }
        return if (songs == items.size) DesktopHomeSection.TrackRows(key, shelf.title, items.mapNotNull { it.track() }, shelf.moreBrowseId)
        else DesktopHomeSection.Cards(key, shelf.title, items, shelf.moreBrowseId)
    }
}

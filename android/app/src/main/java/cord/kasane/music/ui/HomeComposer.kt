package cord.kasane.music.ui

import cord.kasane.music.data.PlayStat
import cord.kasane.music.model.CatalogItem
import cord.kasane.music.model.CatalogKind
import cord.kasane.music.model.CatalogShelf
import cord.kasane.music.model.HistoryEntity
import cord.kasane.music.model.Track

/**
 * One block of Home. Online Home is YouTube Music's own feed (shelves, order and content untouched); the
 * offline kinds below exist only for Offline Only, where Kasane's own recommender works on local music.
 */
sealed interface HomeSection {
    val key: String
    val title: String

    /** A shelf the service sent as a cover grid ("Speed dial", the official opening block): drawn as a grid, content untouched. */
    data class Grid(override val key: String, override val title: String, val items: List<CatalogItem>, val more: String? = null) : HomeSection
    /** A song shelf as compact rows, four per column, paged horizontally. */
    data class SongRows(override val key: String, override val title: String, val tracks: List<Track>, val more: String? = null) : HomeSection
    /** A shelf YouTube Music fills with several kinds at once ("Listen again"): each item keeps its own shape. */
    data class Mixed(override val key: String, override val title: String, val items: List<CatalogItem>, val more: String? = null) : HomeSection
    /** Offline only: recently played saved tracks when there are no listening signals yet. */
    data class RecentTracks(override val title: String, val tracks: List<Track>) : HomeSection { override val key = "recent" }
    /** Albums, playlists and mixes: square covers. */
    data class Collections(override val key: String, override val title: String, val items: List<CatalogItem>, val more: String? = null) : HomeSection
    data class Artists(override val key: String, override val title: String, val items: List<CatalogItem>, val more: String? = null) : HomeSection
    /** Music videos and live stations keep their 16:9 frame, drawn large. */
    data class Videos(override val key: String, override val title: String, val items: List<CatalogItem>, val more: String? = null) : HomeSection
    /** Offline only: music saved on this device. */
    data class SavedOffline(override val title: String, val tracks: List<Track>) : HomeSection { override val key = "saved" }
}

/**
 * Builds Home. Two modes with a hard boundary (docs/PRODUCT_SPEC.md, "Online and offline Home"):
 *
 * - **Online:** exactly the shelves YouTube Music returned, in its order, with its items. Kasane adds, hides, reorders,
 *   truncates or relabels nothing; it only chooses how each shelf is drawn. Personalisation (Listen again, mixes,
 *   history-based picks) is YouTube Music's. A shelf the service did not send does not exist.
 * - **Offline Only:** no network. Kasane's own recommender (heavy rotation, personal mix, local radio) over saved and
 *   imported music, from the local listening signals.
 */
internal object HomeComposer {
    fun build(
        remote: List<CatalogShelf>,
        history: List<HistoryEntity>,
        saved: List<Track>,
        offlineOnly: Boolean,
        signals: Map<String, cord.kasane.music.recommend.TrackSignal> = emptyMap(),
        now: Long = 0L,
        taste: cord.kasane.music.recommend.MusicTaste? = null,
    ): List<HomeSection> =
        if (offlineOnly) offline(history, saved, signals, now, taste)
        else remote.mapIndexedNotNull { index, shelf -> classify(index, shelf) }

    private fun offline(
        history: List<HistoryEntity>,
        saved: List<Track>,
        signals: Map<String, cord.kasane.music.recommend.TrackSignal>,
        now: Long,
        taste: cord.kasane.music.recommend.MusicTaste?,
    ): List<HomeSection> {
        val out = mutableListOf<HomeSection>()
        val engine = cord.kasane.music.recommend.RecommendationEngine
        val savedSection = saved.distinctBy { it.id }.take(12).takeIf { it.isNotEmpty() }?.let { HomeSection.SavedOffline("Saved for offline", it) }
        // Lenses overlap by design (rotation IS mostly recent plays) — no cross-section dedup here.
        if (signals.isNotEmpty()) {
            val rotation = engine.heavyRotation(saved, signals, now, 12)
            if (rotation.size >= 3) out += HomeSection.SongRows("heavy-rotation", "Heavy rotation", rotation)
            val playedRecent = engine.recentlyPlayed(saved, signals, 12)
            if (playedRecent.size >= 3) out += HomeSection.SongRows("offline-recent", "Recently played", playedRecent)
        }
        savedSection?.let { out += it }
        if (signals.isNotEmpty()) {
            val added = engine.recentlyAdded(saved, signals, 12)
            if (added.size >= 3) out += HomeSection.SongRows("recently-added", "Recently added", added)
            val mix = engine.personalMix(saved, signals, now, 25, taste)
            if (mix.size >= 4) out += HomeSection.SongRows("your-mix", "Your offline mix", mix)
            val seed = engine.heavyRotation(saved, signals, now, 1).firstOrNull()
            if (seed != null) {
                val radioTracks = engine.localRadio(seed, saved, signals, now, 25, taste)
                if (radioTracks.size >= 4) out += HomeSection.SongRows("local-radio", "Local radio — ${seed.artist}", radioTracks)
            }
        } else {
            val savedIds = saved.map { it.id }.toSet()
            val recent = history.sortedByDescending { it.playedAt }.filter { it.trackId in savedIds }
                .map { Track(it.trackId, it.title, it.artist, it.album, thumbnailUri = it.thumbnailUri) }.distinctBy { it.id }.take(12)
            if (recent.size >= 3) out += HomeSection.RecentTracks("Recently played", recent)
        }
        return out
    }

    /** Presentation only: which layout draws the shelf. Items and their order are never changed. */
    private fun classify(index: Int, shelf: CatalogShelf): HomeSection? {
        val items = shelf.items
        if (items.isEmpty()) return null
        val title = shelf.title
        val key = "remote:$index"
        if (shelf.grid) return HomeSection.Grid(key, title, items, shelf.moreBrowseId)
        val counts = items.groupingBy { it.kind }.eachCount()
        val tracks = items.count { it.kind == CatalogKind.SONG || it.kind == CatalogKind.VIDEO }
        val mixed = tracks > 0 && tracks < items.size && counts.values.max() < items.size * 0.8
        if (mixed) return HomeSection.Mixed(key, title, items, shelf.moreBrowseId)
        return when (counts.maxByOrNull { it.value }?.key) {
            CatalogKind.SONG -> HomeSection.SongRows(key, title, items.mapNotNull { it.track() }, shelf.moreBrowseId)
            CatalogKind.ARTIST -> HomeSection.Artists(key, title, items, shelf.moreBrowseId)
            CatalogKind.VIDEO -> HomeSection.Videos(key, title, items, shelf.moreBrowseId)
            CatalogKind.ALBUM, CatalogKind.PLAYLIST -> HomeSection.Collections(key, title, items, shelf.moreBrowseId)
            null -> null
        }
    }
}

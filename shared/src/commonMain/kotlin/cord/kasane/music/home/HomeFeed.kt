package cord.kasane.music.home

import cord.kasane.music.model.CatalogItem
import cord.kasane.music.model.CatalogKind
import cord.kasane.music.model.CatalogShelf
import cord.kasane.music.model.Track

/**
 * One block of Home. Online Home is YouTube Music's own feed (shelves, order and content untouched); the only block Kasane
 * adds is [OfflineMusic], which exists for Offline Only. Shared by Android and Desktop; each client decides how a section
 * is drawn (Desktop draws every card-like section as cards).
 */
sealed interface HomeSection {
    val key: String
    val title: String
    /** Browse id of the service's "more" page for this shelf, when it has one. */
    val more: String? get() = null

    /** A shelf the service sent as a cover grid ("Speed dial", the official opening block): content untouched. */
    data class Grid(override val key: String, override val title: String, val items: List<CatalogItem>, override val more: String? = null) : HomeSection
    /** A shelf made only of playable tracks (songs, videos): compact rows. */
    data class SongRows(override val key: String, override val title: String, val tracks: List<Track>, override val more: String? = null) : HomeSection
    /** A shelf YouTube Music fills with several kinds at once ("Listen again"): each item keeps its own shape. */
    data class Mixed(override val key: String, override val title: String, val items: List<CatalogItem>, override val more: String? = null) : HomeSection
    /** Albums, playlists and mixes: square covers. */
    data class Collections(override val key: String, override val title: String, val items: List<CatalogItem>, override val more: String? = null) : HomeSection
    data class Artists(override val key: String, override val title: String, val items: List<CatalogItem>, override val more: String? = null) : HomeSection
    /** Music videos and live stations keep their 16:9 frame. */
    data class Videos(override val key: String, override val title: String, val items: List<CatalogItem>, override val more: String? = null) : HomeSection
    /** Offline only: saved and imported local music as one playlist. */
    data class OfflineMusic(val tracks: List<Track>) : HomeSection {
        override val key = "offline-music"
        override val title = "Offline music"
    }
}

/** The items of any card-like section (everything except [HomeSection.SongRows] and [HomeSection.OfflineMusic]). */
val HomeSection.cardItems: List<CatalogItem>?
    get() = when (this) {
        is HomeSection.Grid -> items
        is HomeSection.Mixed -> items
        is HomeSection.Collections -> items
        is HomeSection.Artists -> items
        is HomeSection.Videos -> items
        is HomeSection.SongRows, is HomeSection.OfflineMusic -> null
    }

/**
 * Builds Home with a hard online/offline boundary (docs/PRODUCT_SPEC.md, "Online and offline Home"):
 * online is exactly the shelves YouTube Music returned, in its order, with all its items — Kasane adds, hides, reorders,
 * truncates or relabels nothing and only chooses how each shelf is drawn; offline Only is one deduplicated playlist of
 * saved and local music. Local history and listening signals are not inputs.
 */
object HomeComposer {
    fun build(
        remote: List<CatalogShelf>,
        saved: List<Track> = emptyList(),
        offlineOnly: Boolean = false,
        hideVideos: Boolean = false,
        audioReplacements: Map<String, Track> = emptyMap(),
    ): List<HomeSection> {
        if (offlineOnly) return offline(saved)
        val built = remote.mapIndexedNotNull { index, shelf -> classify(index, shelf, hideVideos, audioReplacements) }
        // Never leave Home completely blank if every remote shelf happened to contain only videos.
        return if (hideVideos && built.isEmpty() && remote.any { it.items.isNotEmpty() }) {
            remote.mapIndexedNotNull { index, shelf -> classify(index, shelf, hideVideos = false, audioReplacements = emptyMap()) }
        } else built
    }

    private fun offline(saved: List<Track>): List<HomeSection> {
        val unique = saved.distinctBy { it.id }
        return if (unique.isEmpty()) emptyList() else listOf(HomeSection.OfflineMusic(unique))
    }

    /** Presentation only. A shelf becomes rows only when every item is a playable track, so no item is ever dropped. */
    private fun classify(
        index: Int,
        shelf: CatalogShelf,
        hideVideos: Boolean,
        audioReplacements: Map<String, Track>,
    ): HomeSection? {
        val items = if (hideVideos) {
            if (!shelf.grid && shelf.items.isNotEmpty() &&
                shelf.items.all(cord.kasane.music.provider.RadioAudioMatcher::isVideoItem)
            ) {
                return null
            }
            shelf.items.mapNotNull { item ->
                if (!cord.kasane.music.provider.RadioAudioMatcher.isVideoItem(item)) {
                    item
                } else {
                    audioReplacements[item.id]?.let { swapped ->
                        CatalogItem(
                            id = swapped.id,
                            kind = CatalogKind.SONG,
                            title = swapped.title,
                            subtitle = swapped.artist,
                            artwork = swapped.thumbnailUri ?: item.artwork,
                            durationSeconds = swapped.durationSeconds,
                            album = swapped.album,
                            videoType = swapped.videoType,
                        )
                    }
                }
            }.distinctBy { it.id }
        } else shelf.items
        if (items.isEmpty()) return null
        val key = "remote:$index"
        val more = shelf.moreBrowseId
        if (shelf.grid) return HomeSection.Grid(key, shelf.title, items, more)
        val counts = items.groupingBy { it.kind }.eachCount()
        val playable = items.count { it.kind == CatalogKind.SONG || it.kind == CatalogKind.VIDEO }
        val dominant = counts.maxByOrNull { it.value }?.key ?: return null
        val severalKinds = playable > 0 && playable < items.size && counts.values.max() < items.size * 0.8
        return when {
            severalKinds -> HomeSection.Mixed(key, shelf.title, items, more)
            dominant == CatalogKind.SONG && playable == items.size -> HomeSection.SongRows(key, shelf.title, items.mapNotNull { it.track() }, more)
            dominant == CatalogKind.SONG -> HomeSection.Mixed(key, shelf.title, items, more)
            dominant == CatalogKind.ARTIST -> HomeSection.Artists(key, shelf.title, items, more)
            dominant == CatalogKind.VIDEO -> HomeSection.Videos(key, shelf.title, items, more)
            else -> HomeSection.Collections(key, shelf.title, items, more)
        }
    }
}

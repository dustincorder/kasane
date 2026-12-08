package cord.kasane.desktop.ui

import cord.kasane.music.model.CatalogItem
import cord.kasane.music.model.CatalogKind
import cord.kasane.music.model.CatalogShelf
import cord.kasane.music.model.Track

/** One block of Home, mirroring Android's HomeSection semantics for the desktop layout. */
sealed interface DesktopHomeSection {
    val key: String
    val title: String
    /** Large cover grid: YouTube Music's personal picks topped up with local habits and likes. */
    data class QuickPicks(override val title: String, val items: List<CatalogItem>, val more: String? = null) : DesktopHomeSection {
        override val key = "quick-picks"
    }
    /** A song shelf as compact rows (e.g. "Song mixes", "More like…"). */
    data class TrackRows(override val key: String, override val title: String, val tracks: List<Track>, val more: String? = null) : DesktopHomeSection
    /** Albums, playlists, mixes, artists, videos: square/round cover cards. */
    data class Cards(override val key: String, override val title: String, val items: List<CatalogItem>, val more: String? = null) : DesktopHomeSection
    /** What this computer played recently. */
    data class RecentTracks(override val title: String, val tracks: List<Track>) : DesktopHomeSection { override val key = "recent" }
    /** Music saved on this computer — the only shelf guaranteed to play with no network. */
    data class SavedOffline(override val title: String, val tracks: List<Track>) : DesktopHomeSection { override val key = "saved" }
    /** Radios seeded from favourite artists in the history. */
    data class RadioSeeds(override val title: String, val seeds: List<Track>) : DesktopHomeSection { override val key = "radio-seeds" }
    /** An offline-computed shelf (heavy rotation, recently added, your mix, local radio): every card queues the shelf. */
    data class OfflineShelf(override val key: String, override val title: String, val tracks: List<Track>) : DesktopHomeSection
}

/**
 * Builds Home with Android's ordering rules: the lead personal shelf becomes Quick picks, local
 * sections (recent plays, radio seeds) slot in after the second remote shelf, and no song repeats
 * across sections. [local] false (a mood chip is active) shows only the remote feed.
 */
internal object HomeComposer {
    const val PAGE_SIZE = 16
    const val MAX_QUICK_PICKS = 24
    private const val MIN_ROW_ITEMS = 3

    fun build(
        remote: List<CatalogShelf>,
        topPlayed: List<Track>,
        recent: List<Track>,
        saved: List<Track> = emptyList(),
        offlineOnly: Boolean = false,
        local: Boolean = true,
        signals: Map<String, cord.kasane.music.recommend.TrackSignal> = emptyMap(),
        now: Long = 0L,
        listenAgain: CatalogShelf? = null,
    ): List<DesktopHomeSection> {
        val shown = mutableSetOf<String>()
        fun fresh(tracks: List<Track>) = tracks.distinctBy { it.id }.filter { it.id !in shown }
        fun claim(tracks: List<Track>) = tracks.also { list -> list.forEach { shown += it.id } }
        val out = mutableListOf<DesktopHomeSection>()

        // Home's own spec leads with "Listen again" (YouTube's history shelf): pull it ahead of
        // whatever the feed happened to put first (e.g. a videos block), keeping the rest in order.
        val remoteShelves = (if (offlineOnly) emptyList() else remote.filter { it.items.isNotEmpty() })
            .let { shelves ->
                val index = shelves.indexOfFirst(cord.kasane.music.provider.ListenAgain::isListenAgain)
                when {
                    index > 0 -> shelves.toMutableList().also { it.add(0, it.removeAt(index)) }
                    index < 0 && listenAgain != null && local -> listOf(listenAgain) + shelves
                    else -> shelves
                }
            }
        // Same lead rule as Android: the shelf that opens the feed is mostly songs and becomes the cover grid.
        val leadShelf = remoteShelves.indexOfFirst { shelf ->
            shelf.items.count { it.kind == CatalogKind.SONG } * 2 >= shelf.items.size
        }
        val picks = mutableListOf<CatalogItem>()
        if (leadShelf >= 0) picks += remoteShelves[leadShelf].items.distinctBy { it.kind to it.id }.take(PAGE_SIZE)
        if (local && leadShelf < 0) {
            picks += topPlayed.map { it.asItem() }
        }
        val quick = picks.distinctBy { it.kind to it.id }.take(MAX_QUICK_PICKS)
        val quickSection = if (quick.count { it.track() != null } >= MIN_ROW_ITEMS) {
            val title = if (leadShelf >= 0) remoteShelves[leadShelf].title.ifBlank { "Quick picks" } else "Quick picks"
            val more = if (leadShelf >= 0) remoteShelves[leadShelf].moreBrowseId else null
            DesktopHomeSection.QuickPicks(title, quick, more)
        } else null

        val recentTracks = if (!local || listenAgain != null) emptyList() else fresh(recent).take(12).takeIf { it.size >= MIN_ROW_ITEMS }.orEmpty()
        val recentSection = if (recentTracks.isNotEmpty()) DesktopHomeSection.RecentTracks("Recently played", recentTracks) else null
        // Skip the claim under Offline Only: recent is never shown there, and claiming it would
        // hide saved tracks that also appear in history.
        if (recentSection != null && remoteShelves.isEmpty() && !offlineOnly) claim(recentTracks)

        val seedPool = if (local) topPlayed.filter { it.artist.isNotBlank() }.distinctBy { it.artist.lowercase() } else emptyList()
        val seeds = (seedPool.filter { it.id !in shown } + seedPool).distinctBy { it.id }.take(4)
        val radio = if (seeds.size >= 2 && !offlineOnly) DesktopHomeSection.RadioSeeds("Radio from your listening", seeds) else null
        val savedSection = if (!local) null else fresh(saved).take(12).takeIf { it.size >= 2 || (offlineOnly && it.isNotEmpty()) }
            ?.let { DesktopHomeSection.SavedOffline("Saved for offline", it) }

        // Same rule as Android: local sections trail the personalised opening, and lead only when
        // there is nothing remote (guest, Offline Only, no network).
        val localBlock = listOfNotNull(recentSection, radio, savedSection)
        var remoteSections = 0
        var localInserted = false
        fun insertLocal() { if (!localInserted) { localInserted = true; localBlock.forEach { if (it is DesktopHomeSection.RecentTracks) claim(it.tracks); out += it } } }
        // Offline the shelf is the playlist: history rows would hold tracks with no downloaded
        // bytes — unplayable, so nothing but saved music is offered (Android keeps recent because
        // its Media3 cache can still replay it; the desktop's history has no such guarantee).
        if (offlineOnly) {
            // The offline home is the recommender's stage (spec §4): heavy rotation, recently
            // played/added, the personal mix and a local radio — all computed over the saved
            // collection, the only music guaranteed to play without a network.
            val clock = if (now > 0) now else 1L
            val engine = cord.kasane.music.recommend.RecommendationEngine
            // These are independent lenses on the same collection and overlap by nature —
            // heavy rotation IS mostly recently played. Unlike the online feed, no dedup here:
            // hiding a track from one lens because another shows it would gut the sections.
            val rotation = engine.heavyRotation(saved, signals, clock, 12)
            if (rotation.size >= 3) out += DesktopHomeSection.OfflineShelf("heavy-rotation", "Heavy rotation", rotation)
            val playedRecent = engine.recentlyPlayed(saved, signals, 12)
            if (playedRecent.size >= 3) out += DesktopHomeSection.OfflineShelf("offline-recent", "Recently played", playedRecent)
            savedSection?.let { out += it }
            val added = engine.recentlyAdded(saved, signals, 12)
            if (added.size >= 3) out += DesktopHomeSection.OfflineShelf("recently-added", "Recently added", added)
            val mix = engine.personalMix(saved, signals, clock, 25)
            if (mix.size >= 4) out += DesktopHomeSection.OfflineShelf("your-mix", "Your offline mix", mix)
            val seed = rotation.firstOrNull()
            if (seed != null) {
                val radioTracks = engine.localRadio(seed, saved, signals, clock, 25)
                if (radioTracks.size >= 4) out += DesktopHomeSection.OfflineShelf("local-radio", "Local radio — ${seed.artist}", radioTracks)
            }
            return out
        }
        if (remoteShelves.isEmpty()) { quickSection?.let { out += it }; insertLocal(); return out }
        remoteShelves.forEachIndexed { index, shelf ->
            // The lead shelf usually becomes the cover grid; when it cannot (too few playable
            // items) it still renders as its own section instead of disappearing.
            val section = if (index == leadShelf && quickSection != null) quickSection else classify(index, shelf) { it.distinctBy(Track::id) }
            if (section != null) {
                if (section is DesktopHomeSection.TrackRows) claim(section.tracks)
                out += section; remoteSections++
                if (remoteSections == 2) insertLocal()
            }
        }
        insertLocal()
        return out
    }

    private fun classify(index: Int, shelf: CatalogShelf, fresh: (List<Track>) -> List<Track>): DesktopHomeSection? {
        val items = shelf.items.distinctBy { it.kind to it.id }
        val title = shelf.title.ifBlank { return null }
        val key = "remote:$index"
        val dominant = items.groupingBy { it.kind }.eachCount().maxByOrNull { it.value }?.key ?: return null
        val tracks = items.count { it.kind == CatalogKind.SONG || it.kind == CatalogKind.VIDEO }
        val mixed = tracks > 0 && tracks < items.size && items.size - tracks > 0 &&
            items.groupingBy { it.kind }.eachCount().values.max() < items.size * 0.8
        // "Listen again" and similar mixed shelves stay cover cards; song-led shelves are track rows.
        if (mixed) return if (items.size >= 3) DesktopHomeSection.Cards(key, title, items, shelf.moreBrowseId) else null
        return when (dominant) {
            CatalogKind.SONG -> fresh(items.mapNotNull { it.track() }).takeIf { it.size >= MIN_ROW_ITEMS }
                ?.let { DesktopHomeSection.TrackRows(key, title, it.take(24), shelf.moreBrowseId) }
            CatalogKind.ARTIST -> items.filter { it.kind == CatalogKind.ARTIST }.takeIf { it.size >= 2 }
                ?.let { DesktopHomeSection.Cards(key, title, it, shelf.moreBrowseId) }
            CatalogKind.VIDEO -> items.filter { it.kind == CatalogKind.VIDEO }.filter { v -> fresh(listOfNotNull(v.track())).isNotEmpty() }
                .takeIf { it.size >= 2 }?.let { DesktopHomeSection.Cards(key, title, it, shelf.moreBrowseId) }
            CatalogKind.ALBUM, CatalogKind.PLAYLIST -> items.filter { it.kind == CatalogKind.ALBUM || it.kind == CatalogKind.PLAYLIST }
                .takeIf { it.size >= 2 }?.let { DesktopHomeSection.Cards(key, title, it, shelf.moreBrowseId) }
        }
    }
}

private fun Track.asItem() = CatalogItem(id, CatalogKind.SONG, title, artist, thumbnailUri, durationSeconds, album)

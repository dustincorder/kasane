package cord.kasane.music.provider

import cord.kasane.music.model.*
import kotlinx.serialization.json.*

/** Renderer-aware parsing: browse IDs are never treated as playable video IDs. */
object CatalogJsonParser {
    fun objects(value: JsonElement?, key: String): List<JsonObject> {
        val found = mutableListOf<JsonObject>()
        fun visit(node: JsonElement?) {
            when (node) {
                is JsonObject -> {
                    node.optJsonObject(key)?.let { found.add(it); return }
                    node.values.forEach { visit(it) }
                }
                is JsonArray -> node.forEach(::visit)
                else -> Unit
            }
        }
        visit(value)
        return found
    }
    fun text(value: JsonObject?): String = value?.optString("simpleText")?.takeIf { it.isNotEmpty() }
        ?: value?.optJsonArray("runs")?.let { runs ->
            (0 until runs.length()).joinToString("") { runs.optJsonObject(it)?.optString("text").orEmpty() }
        }.orEmpty()
    internal class Byline(val artist: String?, val album: String?)

    private val TYPE_LABELS = setOf("Song", "Video", "Single", "EP", "Album", "Playlist", "Artist")
    private val BYLINE_SEPARATORS = setOf("•", "·")
    private val NOT_AN_ARTIST = Regex("(?i)\\b(plays?|views?|listeners?|subscribers?|songs?|tracks?)\\b|^\\d+(:\\d+)+$")
    /** A trailing "• 12M views" audience figure inside a video byline. */
    private val VIEWS_TAIL = Regex("(?i)\\s*[•·]\\s*[\\d.,]+\\s*[KMBkmb]?\\s+views?\\s*$")
    private val DURATION_PATTERN = Regex("""^\d+(?::\d{2}){1,2}$""")
    private val DURATION_TAIL = Regex("""\s*[•·]\s*(\d+(?::\d{2}){1,2})\s*$""")
    private val VIDEO_TYPES = setOf("MUSIC_VIDEO_TYPE_UGC", "MUSIC_VIDEO_TYPE_OMV", "MUSIC_VIDEO_TYPE_OFFICIAL_SOURCE_MUSIC")

    private fun parseDurationSeconds(value: String): Double {
        val trimmed = value.trim()
        if (!DURATION_PATTERN.matches(trimmed)) return 0.0
        return trimmed.split(':').fold(0.0) { total, part -> total * 60 + part.toDouble() }
    }
    private fun stripDurationAndViews(raw: String): Pair<String, Double> {
        val trimmed = raw.trim()
        val match = DURATION_TAIL.find(trimmed)
        val duration = match?.groupValues?.get(1)?.let(::parseDurationSeconds) ?: 0.0
        val withoutDuration = if (match != null) trimmed.substring(0, match.range.first).trim() else trimmed
        return withoutDuration.replace(VIEWS_TAIL, "").trim() to duration
    }
    private fun hasExplicitBadge(node: JsonObject?): Boolean {
        if (node == null) return false
        fun arrayHasExplicit(arr: JsonArray?): Boolean {
            if (arr == null) return false
            for (el in arr) {
                val obj = el as? JsonObject ?: continue
                val badge = obj.optJsonObject("musicInlineBadgeRenderer") ?: obj
                val iconType = badge.optJsonObject("icon")?.optString("iconType")
                    ?: badge.optJsonObject("badgeIcon")?.optString("iconType")
                if (iconType == "MUSIC_EXPLICIT_BADGE") return true
            }
            return false
        }
        if (arrayHasExplicit(node.optJsonArray("badges")) || arrayHasExplicit(node.optJsonArray("subtitleBadges"))) {
            return true
        }
        val meta = node.optJsonObject("metadata")?.optJsonObject("lockupMetadataViewModel")
        if (meta != null) {
            return objects(meta, "musicInlineBadgeRenderer").any { badge ->
                badge.optJsonObject("icon")?.optString("iconType") == "MUSIC_EXPLICIT_BADGE" ||
                    badge.optJsonObject("badgeIcon")?.optString("iconType") == "MUSIC_EXPLICIT_BADGE"
            }
        }
        return false
    }
    private fun watchVideoType(endpoint: JsonObject?): String? =
        endpoint?.optJsonObject("watchEndpointMusicSupportedConfigs")
            ?.optJsonObject("watchEndpointMusicConfig")
            ?.optString("musicVideoType")
            ?.takeIf { it.isNotBlank() }
    private fun extractVideoType(body: JsonObject, watch: JsonObject?): String? {
        watchVideoType(watch)?.let { return it }
        val playEndpoint = (body.optJsonObject("overlay") ?: body.optJsonObject("thumbnailOverlay"))
            ?.optJsonObject("musicItemThumbnailOverlayRenderer")
            ?.optJsonObject("content")
            ?.optJsonObject("musicPlayButtonRenderer")
            ?.optJsonObject("playNavigationEndpoint")
        return watchVideoType(playEndpoint?.optJsonObject("watchEndpoint")) ?: watchVideoType(playEndpoint)
    }
    private fun isVideoByTypeOrLabel(videoType: String?, subtitleObj: JsonObject?): Boolean {
        if (videoType in VIDEO_TYPES) return true
        val first = bylineParts(subtitleObj).firstOrNull() ?: return false
        return partText(first) == "Video" && !linksTo(first, "UC")
    }
    private fun resolvePlayableKind(
        requested: CatalogKind?,
        classifyVideos: Boolean,
        videoType: String?,
        subtitleObj: JsonObject?,
    ): CatalogKind = when {
        requested == CatalogKind.VIDEO -> CatalogKind.VIDEO
        requested == CatalogKind.SONG -> CatalogKind.SONG
        classifyVideos && isVideoByTypeOrLabel(videoType, subtitleObj) -> CatalogKind.VIDEO
        else -> CatalogKind.SONG
    }

    /** Splits a byline's runs at its "•"/"·" separators into groups: [artists], [album], [year/duration]... */
    internal fun bylineParts(source: JsonObject?): List<List<JsonObject>> {
        val groups = mutableListOf<MutableList<JsonObject>>(mutableListOf())
        source?.optJsonArray("runs")?.forEach { run ->
            val obj = run as? JsonObject ?: return@forEach
            if (obj.optString("text").trim() in BYLINE_SEPARATORS) groups += mutableListOf<JsonObject>() else groups.last() += obj
        }
        return groups.filter { it.isNotEmpty() }
    }
    private fun partText(part: List<JsonObject>) = part.joinToString("") { it.optString("text") }.trim()
    private fun linksTo(part: List<JsonObject>, prefix: String) = part.any {
        it.optJsonObject("navigationEndpoint")?.optJsonObject("browseEndpoint")?.optString("browseId").orEmpty().startsWith(prefix)
    }
    /** A leading "Song"/"Video"/… group in a byline kept as free text is the row's type, not an artist. */
    private fun stripTypeLabel(subtitle: String): String {
        val cut = BYLINE_SEPARATORS.mapNotNull { subtitle.indexOf(it).takeIf { i -> i >= 0 } }.minOrNull()
        return when {
            subtitle.trim() in TYPE_LABELS -> ""
            cut != null && subtitle.substring(0, cut).trim() in TYPE_LABELS -> subtitle.substring(cut + 1).trim()
            else -> subtitle
        }
    }
    /** Artist and album named by a song row, from the structure YouTube sends rather than by guessing at free text. */
    private fun bylineFromParts(parts: List<List<JsonObject>>, extraAlbum: List<JsonObject>? = null): Byline {
        // The row type ("Song"/"Video"/…) opens the byline as its own group — one run or several.
        // A part that links to an artist channel is kept even when its name happens to be a label word.
        val useful = parts.dropWhile { part -> partText(part) in TYPE_LABELS && !linksTo(part, "UC") }
        val artistPart = useful.firstOrNull()?.takeIf { part -> linksTo(part, "UC") || (partText(part).isNotBlank() && !NOT_AN_ARTIST.containsMatchIn(partText(part)) && !linksTo(part, "MPRE")) }
        val albumPart = useful.drop(if (artistPart != null) 1 else 0).firstOrNull { linksTo(it, "MPRE") } ?: extraAlbum?.takeIf { linksTo(it, "MPRE") }
        return Byline(artistPart?.let { stripTypeLabel(partText(it)) }, albumPart?.let(::partText))
    }
    internal fun rowByline(columns: kotlinx.serialization.json.JsonArray?): Byline {
        fun col(i: Int) = columns?.optJsonObject(i)?.optJsonObject("musicResponsiveListItemFlexColumnRenderer")?.optJsonObject("text")
        return bylineFromParts(bylineParts(col(1)), col(2)?.optJsonArray("runs")?.mapNotNull { it as? JsonObject })
    }
    /** Names and ids of every artist/album/channel run in a renderer, in order. */
    internal fun linkedRuns(root: JsonElement?): List<Pair<String, String>> {
        val out = mutableListOf<Pair<String, String>>()
        fun visit(node: JsonElement?) {
            when (node) {
                is JsonObject -> {
                    val id = node.optJsonObject("navigationEndpoint")?.optJsonObject("browseEndpoint")?.optString("browseId")
                    if (!id.isNullOrBlank() && node.optString("text").isNotBlank()) out += node.optString("text") to id
                    node.values.forEach(::visit)
                }
                is JsonArray -> node.forEach(::visit)
                else -> Unit
            }
        }
        visit(root)
        return out
    }
    private fun kind(id: String, pageType: String): CatalogKind? = when {
        pageType.contains("ARTIST") || id.startsWith("UC") -> CatalogKind.ARTIST
        pageType.contains("ALBUM") || id.startsWith("MPRE") -> CatalogKind.ALBUM
        pageType.contains("PLAYLIST") || id.startsWith("VL") -> CatalogKind.PLAYLIST
        else -> null
    }
    fun item(node: JsonObject, requested: CatalogKind? = null): CatalogItem? =
        parseItem(node, requested, classifyVideos = false)
    private fun parseItem(node: JsonObject, requested: CatalogKind?, classifyVideos: Boolean): CatalogItem? {
        val two = node.optJsonObject("musicTwoRowItemRenderer")
        val row = node.optJsonObject("musicResponsiveListItemRenderer")
        val body = two ?: row ?: return null
        val columns = body.optJsonArray("flexColumns")
        val titleObj = two?.optJsonObject("title") ?: columns?.optJsonObject(0)
            ?.optJsonObject("musicResponsiveListItemFlexColumnRenderer")?.optJsonObject("text")
        val subtitleObj = two?.optJsonObject("subtitle") ?: columns?.optJsonObject(1)
            ?.optJsonObject("musicResponsiveListItemFlexColumnRenderer")?.optJsonObject("text")
        val title = text(titleObj)
        if (title.isBlank()) return null
        // Only the title/row navigation endpoint identifies this result. Subtitle endpoints are related entities.
        val endpoint = body.optJsonObject("navigationEndpoint")
            ?: titleObj?.optJsonArray("runs")?.optJsonObject(0)?.optJsonObject("navigationEndpoint")
        val browse = endpoint?.optJsonObject("browseEndpoint")
        val watch = endpoint?.optJsonObject("watchEndpoint")
        val video = watch?.optString("videoId")?.takeIf { it.isNotBlank() }
            ?: body.optJsonObject("playlistItemData")?.optString("videoId")?.takeIf { it.isNotBlank() }
        if (video != null) {
            val overlayWatch = body.optJsonObject("overlay")?.optJsonObject("musicItemThumbnailOverlayRenderer")
                ?.optJsonObject("content")?.optJsonObject("musicPlayButtonRenderer")?.optJsonObject("playNavigationEndpoint")
                ?.optJsonObject("watchEndpoint")
            val radio = listOfNotNull(watch, overlayWatch).firstOrNull { it.optString("playlistId").startsWith("RD") }
            RadioEndpoints.remember(video, radio?.optString("playlistId"), radio?.optString("params"))
        }
        val videoType = extractVideoType(body, watch)
        val id: String
        val type: CatalogKind
        if (browse != null) {
            id = browse.optString("browseId")
            val pageType = browse.optJsonObject("browseEndpointContextSupportedConfigs")
                ?.optJsonObject("browseEndpointContextMusicConfig")?.optString("pageType").orEmpty()
            type = kind(id, pageType) ?: return null
        } else if (video != null) {
            id = video
            type = resolvePlayableKind(requested, classifyVideos, videoType, subtitleObj)
        } else return null
        if (id.isBlank()) return null
        val fixed = body.optJsonArray("fixedColumns")?.optJsonObject(0)
            ?.optJsonObject("musicResponsiveListItemFixedColumnRenderer")?.optJsonObject("text")
        var duration = text(fixed).split(':').mapNotNull { it.toLongOrNull() }
            .fold(0L) { total, n -> total * 60 + n }.toDouble()
        val byline = if (row != null && type == CatalogKind.SONG) rowByline(columns) else null
        var subtitle = if (row != null && type == CatalogKind.SONG) byline?.artist.orEmpty() else stripTypeLabel(text(subtitleObj))
        if (duration == 0.0 && (type == CatalogKind.SONG || type == CatalogKind.VIDEO)) {
            val (cleaned, parsedDuration) = stripDurationAndViews(subtitle)
            subtitle = cleaned
            duration = parsedDuration
        } else {
            // Rows carry a trailing audience figure ("Channel • 12M views") — it is not a name, drop it.
            subtitle = subtitle.replace(VIEWS_TAIL, "").trim()
        }
        return CatalogItem(id, type, title, subtitle, ThumbnailJsonParser.bestUrl(body), duration, album = byline?.album,
            videoType = videoType, isExplicit = hasExplicitBadge(body))
    }
    internal fun cardItem(card: JsonObject, requested: CatalogKind? = null, classifyVideos: Boolean = false): CatalogItem? {
        val titleObj = card.optJsonObject("title") ?: return null
        val title = text(titleObj)
        if (title.isBlank()) return null
        val endpoint = titleObj.optJsonArray("runs")?.optJsonObject(0)?.optJsonObject("navigationEndpoint")
            ?: card.optJsonObject("navigationEndpoint")
            ?: card.optJsonObject("onTap")
            ?: return null
        val browse = endpoint.optJsonObject("browseEndpoint")
        val watch = endpoint.optJsonObject("watchEndpoint")
        val video = watch?.optString("videoId")?.takeIf { it.isNotBlank() }
        if (video != null) {
            val overlayWatch = card.optJsonObject("thumbnailOverlay")?.optJsonObject("musicItemThumbnailOverlayRenderer")
                ?.optJsonObject("content")?.optJsonObject("musicPlayButtonRenderer")?.optJsonObject("playNavigationEndpoint")
                ?.optJsonObject("watchEndpoint")
            val radio = listOfNotNull(watch, overlayWatch).firstOrNull { it.optString("playlistId").startsWith("RD") }
            RadioEndpoints.remember(video, radio?.optString("playlistId"), radio?.optString("params"))
        }
        val subtitleObj = card.optJsonObject("subtitle")
        val videoType = extractVideoType(card, watch)
        val id: String
        val type: CatalogKind
        if (browse != null) {
            id = browse.optString("browseId")
            val pageType = browse.optJsonObject("browseEndpointContextSupportedConfigs")
                ?.optJsonObject("browseEndpointContextMusicConfig")?.optString("pageType").orEmpty()
            type = kind(id, pageType) ?: return null
        } else if (video != null) {
            id = video
            type = resolvePlayableKind(requested, classifyVideos, videoType, subtitleObj)
        } else return null
        if (id.isBlank()) return null
        val subtitle: String
        val duration: Double
        val album: String?
        when (type) {
            CatalogKind.SONG -> {
                val parts = bylineParts(subtitleObj)
                val byline = bylineFromParts(parts)
                val tailDuration = parts.lastOrNull()?.let { parseDurationSeconds(partText(it)) } ?: 0.0
                val (cleaned, parsedDuration) = stripDurationAndViews(stripTypeLabel(text(subtitleObj)))
                subtitle = byline.artist?.ifBlank { null } ?: cleaned
                duration = if (tailDuration > 0.0) tailDuration else parsedDuration
                album = byline.album
            }
            CatalogKind.VIDEO -> {
                val (cleaned, parsedDuration) = stripDurationAndViews(stripTypeLabel(text(subtitleObj)))
                subtitle = cleaned
                duration = parsedDuration
                album = null
            }
            CatalogKind.ARTIST, CatalogKind.ALBUM, CatalogKind.PLAYLIST -> {
                subtitle = stripTypeLabel(text(subtitleObj)).replace(VIEWS_TAIL, "").trim()
                duration = 0.0
                album = null
            }
        }
        val artwork = ThumbnailJsonParser.bestUrl(card.optJsonObject("thumbnail"))
        return CatalogItem(id, type, title, subtitle, artwork, duration, album = album, videoType = videoType,
            isExplicit = hasExplicitBadge(card))
    }
    /**
     * The newer view-model item (`lockupViewModel`), used by the cover grid at the top of Home ("Speed dial", 24 items):
     * the tap command carries a watch, browse or watch-playlist endpoint, the title sits in the lockup metadata.
     */
    fun lockupItem(node: JsonObject): CatalogItem? {
        val lockup = node.optJsonObject("lockupViewModel") ?: return null
        val title = lockup.optJsonObject("metadata")?.optJsonObject("lockupMetadataViewModel")?.optJsonObject("title")
            ?.optString("content").orEmpty()
        if (title.isBlank()) return null
        val tap = lockup.optJsonObject("rendererContext")?.optJsonObject("commandContext")?.optJsonObject("onTap")
            ?.optJsonObject("innertubeCommand") ?: return null
        val artwork = ThumbnailJsonParser.bestUrl(lockup.optJsonObject("contentImage")?.optJsonObject("thumbnailViewModel")
            ?.optJsonObject("image")?.opt("sources"))
        val watch = tap.optJsonObject("watchEndpoint")
        val browse = tap.optJsonObject("browseEndpoint")
        val playlist = tap.optJsonObject("watchPlaylistEndpoint")
        return when {
            watch != null && watch.optString("videoId").isNotBlank() -> {
                val id = watch.optString("videoId")
                RadioEndpoints.remember(id, watch.optString("playlistId").takeIf { it.isNotBlank() }, watch.optString("params").takeIf { it.isNotBlank() })
                CatalogItem(id, CatalogKind.SONG, title, "", artwork, videoType = watch.optJsonObject("watchEndpointMusicSupportedConfigs")
                    ?.optJsonObject("watchEndpointMusicConfig")?.optString("musicVideoType")?.takeIf { it.isNotBlank() },
                    isExplicit = hasExplicitBadge(lockup))
            }
            browse != null && browse.optString("browseId").isNotBlank() -> {
                val id = browse.optString("browseId")
                val pageType = browse.optJsonObject("browseEndpointContextSupportedConfigs")
                    ?.optJsonObject("browseEndpointContextMusicConfig")?.optString("pageType").orEmpty()
                CatalogItem(id, kind(id, pageType) ?: return null, title, "", artwork,
                    isExplicit = hasExplicitBadge(lockup))
            }
            playlist != null && playlist.optString("playlistId").isNotBlank() -> {
                val id = playlist.optString("playlistId")
                CatalogItem(if (id.startsWith("VL")) id else "VL$id", CatalogKind.PLAYLIST, title, "", artwork,
                    isExplicit = hasExplicitBadge(lockup))
            }
            else -> null
        }
    }
    private fun rows(value: JsonElement?, requested: CatalogKind? = null, classifyVideos: Boolean = false): List<CatalogItem> {
        val result = mutableListOf<CatalogItem>()
        fun visit(node: JsonElement?) {
            when (node) {
                is JsonObject -> {
                    if (node.has("musicResponsiveListItemRenderer") || node.has("musicTwoRowItemRenderer")) {
                        parseItem(node, requested, classifyVideos)?.let(result::add)
                    } else if (node.has("lockupViewModel")) {
                        lockupItem(node)?.let(result::add)
                    } else node.values.forEach { visit(it) }
                }
                is JsonArray -> node.forEach(::visit)
                else -> Unit
            }
        }
        visit(value)
        return result.distinctBy { it.kind to it.id }
    }
    fun continuation(root: JsonObject): String? =
        objects(root, "nextContinuationData").firstOrNull()?.optString("continuation")?.takeIf { it.isNotBlank() }
            ?: objects(root, "continuationCommand").firstOrNull()?.optString("token")?.takeIf { it.isNotBlank() }
    fun search(root: JsonObject, requested: CatalogKind?): CatalogPage {
        if (requested != null) {
            val top = objects(root, "musicCardShelfRenderer").firstOrNull()
                ?.let { cardItem(it, requested, classifyVideos = false) }
                ?.takeIf { it.kind == requested }
            val matches = (listOfNotNull(top) + rows(root, requested, classifyVideos = false).filter { it.kind == requested })
                .distinctBy { it.kind to it.id }
            return CatalogPage("", "", null, listOf(CatalogShelf(requested.label, matches)), continuation(root))
        }
        val grouped = parsePage(root, "", classifyVideos = true)
        val top = objects(root, "musicCardShelfRenderer").firstOrNull()
            ?.let { cardItem(it, null, classifyVideos = true) }
            ?: return grouped
        val shelfTitle = if (top.kind == CatalogKind.ARTIST) SEARCH_FEATURED_ARTIST_SHELF else SEARCH_TOP_RESULT_SHELF
        return grouped.copy(shelves = listOf(CatalogShelf(shelfTitle, listOf(top))) + grouped.shelves)
    }
    fun libraryPage(root: JsonObject): CatalogPage {
        val supported = listOf("sectionListRenderer", "gridRenderer", "gridContinuation", "musicShelfRenderer",
            "musicCarouselShelfRenderer", "musicPlaylistShelfRenderer", "musicShelfContinuation",
            "musicPlaylistShelfContinuation", "appendContinuationItemsAction", "musicResponsiveListItemRenderer",
            "musicTwoRowItemRenderer", "messageRenderer").any { objects(root, it).isNotEmpty() }
        if (!supported) throw CatalogFailure(CatalogFailureReason.INVALID_LIBRARY)
        return page(root)
    }
    private fun radioItems(root: JsonObject): List<JsonObject> {
        val items = mutableListOf<JsonObject>()
        fun visit(node: JsonElement?) {
            when (node) {
                is JsonObject -> {
                    val wrapper = node.optJsonObject("playlistPanelVideoWrapperRenderer")
                    if (wrapper != null) {
                        val primary = wrapper.optJsonObject("primaryRenderer")?.optJsonObject("playlistPanelVideoRenderer")
                        val counterpartAtv = wrapper.optJsonArray("counterpart")?.asSequence()
                            ?.mapNotNull { (it as? JsonObject)?.optJsonObject("counterpartRenderer")?.optJsonObject("playlistPanelVideoRenderer") }
                            ?.firstOrNull { watchVideoType(it.optJsonObject("navigationEndpoint")?.optJsonObject("watchEndpoint")) == "MUSIC_VIDEO_TYPE_ATV" }
                        val primaryType = primary?.let { watchVideoType(it.optJsonObject("navigationEndpoint")?.optJsonObject("watchEndpoint")) }
                        val chosen = if (primaryType != "MUSIC_VIDEO_TYPE_ATV" && counterpartAtv != null) counterpartAtv else primary ?: counterpartAtv
                        chosen?.let(items::add)
                        return
                    }
                    val panelVideo = node.optJsonObject("playlistPanelVideoRenderer")
                    if (panelVideo != null) {
                        items.add(panelVideo)
                        return
                    }
                    node.values.forEach(::visit)
                }
                is JsonArray -> node.forEach(::visit)
                else -> Unit
            }
        }
        visit(root)
        return items
    }
    private fun radioChips(root: JsonObject): List<RadioChip> =
        objects(root, "chipCloudChipRenderer").mapNotNull { chip ->
            val label = text(chip.optJsonObject("text")).trim()
            if (label.isBlank()) return@mapNotNull null
            val nav = chip.optJsonObject("navigationEndpoint")
            val watch = nav?.optJsonObject("queueUpdateCommand")
                ?.optJsonObject("fetchContentsCommand")
                ?.optJsonObject("watchEndpoint")
                ?: nav?.optJsonObject("watchEndpoint")
                ?: return@mapNotNull null
            val playlistId = watch.optString("playlistId").takeIf { it.startsWith("RD") } ?: return@mapNotNull null
            val params = watch.optString("params").takeIf { it.isNotBlank() } ?: return@mapNotNull null
            RadioChip(label = label, playlistId = playlistId, params = params, selected = chip.optBoolean("isSelected"))
        }.distinctBy { it.playlistId to it.params }
    fun radio(root: JsonObject): RadioPage {
        val tracks = radioItems(root).mapNotNull {
            val id = it.optString("videoId")
            val videoType = watchVideoType(it.optJsonObject("navigationEndpoint")?.optJsonObject("watchEndpoint"))
            if (id.isBlank() || videoType == "MUSIC_VIDEO_TYPE_PODCAST_EPISODE") null else {
                // longBylineText is "Artist • Album • Year": split it instead of storing the whole line as the artist.
                val by = bylineFromParts(bylineParts(it.optJsonObject("longBylineText")))
                val length = text(it.optJsonObject("lengthText")).trim()
                val seconds = if (length.matches(Regex("""\d+(?::\d{2}){1,2}""")))
                    length.split(':').fold(0.0) { total, part -> total * 60 + part.toDouble() }
                else it.optString("lengthSeconds").toDoubleOrNull() ?: 0.0
                Track(id, text(it.optJsonObject("title")), by.artist ?: stripTypeLabel(text(it.optJsonObject("shortBylineText"))), by.album,
                    durationSeconds = seconds,
                    thumbnailUri = ThumbnailJsonParser.bestUrl(it.optJsonObject("thumbnail")),
                    videoType = videoType,
                    isExplicit = hasExplicitBadge(it))
            }
        }.distinctBy { it.id }
        val token = objects(root, "nextRadioContinuationData").firstOrNull()
            ?.optString("continuation")?.takeIf { it.isNotBlank() } ?: continuation(root)
        return RadioPage(tracks, token, radioChips(root))
    }
    fun page(root: JsonObject, fallback: String = ""): CatalogPage =
        parsePage(root, fallback, classifyVideos = false)
    private fun parsePage(root: JsonObject, fallback: String, classifyVideos: Boolean): CatalogPage {
        val header = sequenceOf("musicResponsiveHeaderRenderer", "musicDetailHeaderRenderer",
            "musicImmersiveHeaderRenderer", "musicVisualHeaderRenderer")
            .flatMap { objects(root, it).asSequence() }.firstOrNull()
        val shelves = mutableListOf<CatalogShelf>()
        fun visit(node: JsonElement?) {
            when (node) {
                is JsonObject -> {
                    val grid = node.optJsonObject("musicGridCarouselShelfViewModel")
                    if (grid != null) {
                        val items = rows(grid.opt("contents"), classifyVideos = classifyVideos)
                        if (items.isNotEmpty()) shelves.add(CatalogShelf(
                            grid.optJsonObject("header")?.optJsonObject("sectionHeaderViewModel")?.optJsonObject("headline")?.optString("content").orEmpty(),
                            items, grid = true))
                        return
                    }
                    val shelf = listOf("musicCarouselShelfRenderer", "musicShelfRenderer", "musicPlaylistShelfRenderer",
                        "musicPlaylistShelfContinuation", "musicShelfContinuation", "gridRenderer")
                        .firstNotNullOfOrNull { node.optJsonObject(it) }
                    if (shelf != null) {
                        val title = text(shelf.optJsonObject("title")).ifBlank {
                            objects(shelf.opt("header"), "title").firstOrNull()?.let(::text).orEmpty()
                        }
                        val shelfRequested = if (classifyVideos && node.has("musicShelfRenderer") && title.equals("Videos", ignoreCase = true)) {
                            CatalogKind.VIDEO
                        } else null
                        val items = rows(shelf.opt("contents") ?: shelf.opt("items"), shelfRequested, classifyVideos)
                        if (items.isNotEmpty()) {
                            val more = objects(shelf.opt("header"), "moreContentButton").firstOrNull()
                                ?.let { objects(it, "browseEndpoint").firstOrNull()?.optString("browseId") }?.takeIf { it.isNotBlank() }
                            shelves.add(CatalogShelf(title, items, more))
                        }
                    } else node.values.forEach { visit(it) }
                }
                is JsonArray -> node.forEach(::visit)
                else -> Unit
            }
        }
        visit(root)
        if (shelves.isEmpty()) {
            val items = rows(root, classifyVideos = classifyVideos)
            if (items.isNotEmpty()) shelves.add(CatalogShelf("", items))
        }
        // A playlist can have a separate continuation for recommendations. Only the
        // playlist shelf's token can extend its track list.
        val playlistShelf = objects(root, "musicPlaylistShelfRenderer").firstOrNull()
            ?: objects(root, "musicPlaylistShelfContinuation").firstOrNull()
        val nextToken = if (playlistShelf != null) continuation(playlistShelf) else continuation(root)
        val creators = creators(header)
        val pageTitle = text(header?.optJsonObject("title")).ifBlank { fallback }
        val kind = text(header?.optJsonObject("subtitle")).substringBefore('•').trim()
        // An album's own rows carry no artist or album column; the album page itself names both.
        val filled = if (kind in setOf("Album", "Single", "EP") && pageTitle.isNotBlank()) shelves.map { shelf ->
            shelf.copy(items = shelf.items.map { item ->
                if (item.kind != CatalogKind.SONG) item else item.copy(
                    subtitle = item.subtitle.ifBlank { creators.joinToString(", ") { it.name } }, album = item.album ?: pageTitle)
            })
        } else shelves
        return CatalogPage(pageTitle,
            text(header?.optJsonObject("subtitle")), header?.let(ThumbnailJsonParser::bestUrl), filled, nextToken,
            text(header?.optJsonObject("description")).ifBlank {
                objects(root, "musicDescriptionShelfRenderer").firstOrNull()?.optJsonObject("description")?.let(::text).orEmpty()
            }, chips(root),
            creators, text(header?.optJsonObject("secondSubtitle")),
            objects(root, "musicEditablePlaylistDetailHeaderRenderer").isNotEmpty(),
            text(header?.optJsonObject("monthlyListenerCount")),
            objects(header?.optJsonObject("startRadioButton"), "watchEndpoint").firstOrNull()?.optString("playlistId")?.takeIf { it.isNotBlank() },
            objects(header?.optJsonObject("startRadioButton"), "watchEndpoint").firstOrNull()?.optString("videoId")?.takeIf { it.isNotBlank() })
    }

    private val SEPARATORS = setOf("&", ",", "•", "and", "·")

    /**
     * Creators from the header: the strapline (albums, most playlists) or the owner facepile (playlists), else
     * artist/channel links inside the subtitle (older album headers). Nothing is inferred from track artists.
     */
    fun creators(header: JsonObject?): List<CatalogCreator> {
        if (header == null) return emptyList()
        fun kindOf(endpoint: JsonObject?): Pair<String?, Boolean> {
            val browse = endpoint?.let { objects(it, "browseEndpoint").firstOrNull() } ?: return null to false
            val id = browse.optString("browseId").takeIf { it.isNotBlank() } ?: return null to false
            val type = objects(browse, "browseEndpointContextMusicConfig").firstOrNull()?.optString("pageType").orEmpty()
            return if (type == "MUSIC_PAGE_TYPE_ARTIST" || type == "MUSIC_PAGE_TYPE_USER_CHANNEL" || id.startsWith("UC")) id to (type == "MUSIC_PAGE_TYPE_USER_CHANNEL") else null to false
        }
        fun fromRuns(source: JsonObject?): List<CatalogCreator> = source?.optJsonArray("runs").orEmpty().mapNotNull { run ->
            val name = (run as? JsonObject)?.optString("text")?.trim().orEmpty()
            if (name.isBlank() || name in SEPARATORS) return@mapNotNull null
            val (id, user) = kindOf((run as JsonObject).optJsonObject("navigationEndpoint"))
            CatalogCreator(name, id, null, user)
        }
        val strap = fromRuns(header.optJsonObject("straplineTextOne"))
        if (strap.isNotEmpty()) {
            val avatar = ThumbnailJsonParser.bestUrl(header.optJsonObject("straplineThumbnail"))
            return if (strap.size == 1 && avatar != null) listOf(strap[0].copy(avatar = avatar)) else strap
        }
        val facepile = objects(header.optJsonObject("facepile"), "avatarStackViewModel").firstOrNull()
        if (facepile != null) {
            val name = facepile.optJsonObject("text")?.optString("content").orEmpty().trim()
            if (name.isNotBlank()) {
                val (id, user) = kindOf(facepile.optJsonObject("rendererContext"))
                val url = facepile.optJsonArray("avatars")?.optJsonObject(0)?.let { a ->
                    objects(a, "image").firstOrNull()?.optJsonArray("sources")?.optJsonObject(0)?.optString("url")
                }?.takeIf { it.isNotBlank() && it.startsWith("https://") }
                return listOf(CatalogCreator(name, id, url, user))
            }
        }
        return fromRuns(header.optJsonObject("subtitle")).filter { it.browseId != null }
    }
    /** Mood and activity filters. Only chips that carry a browse token are usable; the rest are ignored. */
    fun chips(root: JsonObject): List<CatalogChip> = objects(root, "chipCloudChipRenderer").mapNotNull { chip ->
        val params = objects(chip.optJsonObject("navigationEndpoint"), "browseEndpoint").firstOrNull()?.optString("params")
        val title = text(chip.optJsonObject("text"))
        if (params.isNullOrBlank() || title.isBlank()) null else CatalogChip(title, params)
    }.distinctBy { it.params }
}

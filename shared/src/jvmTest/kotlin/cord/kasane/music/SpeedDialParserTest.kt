package cord.kasane.music

import cord.kasane.music.model.CatalogKind
import cord.kasane.music.provider.CatalogJsonParser
import cord.kasane.music.provider.RadioEndpoints
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The opening cover grid of the signed-in web Home arrives as `musicGridCarouselShelfViewModel` (title "Speed dial", 24
 * `lockupViewModel` items, captured from a live FEmusic_home response on 2026-12-09). Ignoring that renderer is what made the
 * official opening block "missing" from Kasane for weeks.
 */
class SpeedDialParserTest {
    private fun lockup(title: String, endpoint: String) = """{"lockupViewModel":{
        "contentImage":{"thumbnailViewModel":{"image":{"sources":[{"url":"https://i.ytimg.com/vi/x/hqdefault.jpg","width":400,"height":225},{"url":"https://i.ytimg.com/vi/x/hq720.jpg","width":800,"height":450}]}}},
        "metadata":{"lockupMetadataViewModel":{"title":{"content":"$title"}}},
        "contentType":"LOCKUP_CONTENT_TYPE_SPEED_DIAL",
        "rendererContext":{"commandContext":{"onTap":{"innertubeCommand":$endpoint}}}}}"""

    private val feed = Json.parseToJsonElement("""{"contents":{"singleColumnBrowseResultsRenderer":{"tabs":[{"tabRenderer":{"content":{"sectionListRenderer":{"contents":[
        {"musicGridCarouselShelfViewModel":{"header":{"sectionHeaderViewModel":{"headline":{"content":"Speed dial"}}},"contents":[
            ${lockup("Camp Buddy OST: Summer Beetle", """{"watchEndpoint":{"videoId":"5g2qr-fangQ","playlistId":"RDAMVM5g2qr-fangQ","params":"wAEB","watchEndpointMusicSupportedConfigs":{"watchEndpointMusicConfig":{"musicVideoType":"MUSIC_VIDEO_TYPE_UGC"}}}}""")},
            ${lockup("2026 Recap", """{"browseEndpoint":{"browseId":"VLLRrecap","browseEndpointContextSupportedConfigs":{"browseEndpointContextMusicConfig":{"pageType":"MUSIC_PAGE_TYPE_PLAYLIST"}}}}""")},
            ${lockup("Archive Mix", """{"watchPlaylistEndpoint":{"playlistId":"RDTMAKarchive"}}""")}]}},
        {"musicCarouselShelfRenderer":{"header":{"musicCarouselShelfBasicHeaderRenderer":{"title":{"runs":[{"text":"Song mixes"}]}}},"contents":[]}}
    ]}}}}]}}}""") as JsonObject

    @Test fun theGridShelfIsParsedWithItsTitleOrderAndKinds() {
        RadioEndpoints.clear()
        val grid = CatalogJsonParser.page(feed).shelves.single()
        assertTrue(grid.grid)
        assertEquals("Speed dial", grid.title)
        assertEquals(listOf("5g2qr-fangQ", "VLLRrecap", "VLRDTMAKarchive"), grid.items.map { it.id })
        assertEquals(listOf(CatalogKind.SONG, CatalogKind.PLAYLIST, CatalogKind.PLAYLIST), grid.items.map { it.kind })
        assertEquals("MUSIC_VIDEO_TYPE_UGC", grid.items.first().videoType)
        assertTrue(grid.items.all { it.artwork == "https://i.ytimg.com/vi/x/hq720.jpg" })
    }

    @Test fun aGridSongKeepsItsOwnRadioEndpoint() {
        RadioEndpoints.clear()
        CatalogJsonParser.page(feed)
        assertEquals("RDAMVM5g2qr-fangQ", RadioEndpoints.get("5g2qr-fangQ")?.playlistId)
    }
}

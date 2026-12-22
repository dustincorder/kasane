package cord.kasane.music

import cord.kasane.music.model.CatalogKind
import cord.kasane.music.model.searchFeaturedArtist
import cord.kasane.music.provider.CatalogJsonParser
import cord.kasane.music.provider.ThumbnailJsonParser
import kotlinx.serialization.json.*
import kotlin.test.*

class CatalogJsonParserTest {
    private fun node(value: String) = Json.parseToJsonElement(value).jsonObject
    private fun song(id: String) = """{"musicResponsiveListItemRenderer":{"flexColumns":[{"musicResponsiveListItemFlexColumnRenderer":{"text":{"runs":[{"text":"Песня $id","navigationEndpoint":{"watchEndpoint":{"videoId":"$id"}}}]}}},{"musicResponsiveListItemFlexColumnRenderer":{"text":{"simpleText":"Artist"}}}],"thumbnail":{"thumbnails":[{"url":"//images.invalid/$id=w120-h120?x=1&y=2"}]}}}"""

    @Test fun portableSearchPreservesUnicodeArtworkAndVideoIdentity() {
        val root = node("""{"contents":[${song("one")},${song("one")},${song("two")}]}""")
        val page = CatalogJsonParser.search(root, CatalogKind.VIDEO)
        assertEquals(listOf("one", "two"), page.tracks.map { it.id })
        assertEquals("Песня one", page.tracks.first().title)
        assertEquals("https://images.invalid/one=w120-h120?x=1&y=2", page.tracks.first().thumbnailUri)
        assertTrue(page.shelves.single().items.all { it.kind == CatalogKind.VIDEO })
    }
    @Test fun unfilteredSearchSurfacesOnlyTheArtistPromotedByTheServer() {
        val root = node("""
            {
              "contents": [
                {"musicCardShelfRenderer": {
                  "title": {"runs": [{"text": "Test Artist", "navigationEndpoint": {"browseEndpoint": {"browseId": "UCfeatured"}}}]},
                  "subtitle": {"simpleText": "Artist · 20K subscribers"}
                }},
                {"musicShelfRenderer": {"title": {"simpleText": "Songs"}, "contents": [${song("one")}]}},
                {"musicShelfRenderer": {"title": {"simpleText": "Artists"}, "contents": [
                  {"musicTwoRowItemRenderer": {
                    "title": {"simpleText": "Other Artist"},
                    "navigationEndpoint": {"browseEndpoint": {"browseId": "UCother"}}
                  }}
                ]}}
              ],
              "continuations": [{"nextContinuationData": {"continuation": "more"}}]
            }
        """.trimIndent())
        val page = CatalogJsonParser.search(root, null)
        assertEquals("UCfeatured", page.searchFeaturedArtist?.id)
        assertEquals("20K subscribers", page.searchFeaturedArtist?.subtitle)
        assertEquals(listOf("one"), page.tracks.map { it.id })
        assertEquals("more", page.continuation)
        assertNull(CatalogJsonParser.search(root, CatalogKind.ARTIST).searchFeaturedArtist)
    }

    @Test fun collectionBrowseEndpointsNeverBecomePlayableRows() {
        for ((id, kind) in listOf("UCartist" to CatalogKind.ARTIST, "MPREalbum" to CatalogKind.ALBUM, "VLplaylist" to CatalogKind.PLAYLIST)) {
            val root = node("""{"musicTwoRowItemRenderer":{"title":{"simpleText":"Collection"},"navigationEndpoint":{"browseEndpoint":{"browseId":"$id"}}}}""")
            val item = assertNotNull(CatalogJsonParser.item(root))
            assertEquals(kind, item.kind)
            assertNull(item.track())
        }
    }
    @Test fun horizontalShelvesKeepServerNamesAndDuplicatesOnlyWithinTheirOwnShelfAreRemoved() {
        val root = node("""{"contents":[{"musicCarouselShelfRenderer":{"title":{"simpleText":"Quick picks"},"contents":[${song("one")},${song("one")}]}},{"musicCarouselShelfRenderer":{"title":{"simpleText":"Listen again"},"contents":[${song("one")}]}},{"musicShelfRenderer":{"title":{"simpleText":"Empty"},"contents":[]}}]}""")
        val page = CatalogJsonParser.page(root)
        assertEquals(listOf("Quick picks", "Listen again"), page.shelves.map { it.title })
        assertEquals(listOf(1, 1), page.shelves.map { it.items.size })
    }
    @Test fun homeFeedParsesListenAgainFromLiveShapedResponse() {
        // Shape captured from a real FEmusic_home response (2026-11-27): shelves sit under
        // singleColumnBrowseResultsRenderer -> tab -> sectionListRenderer, each carousel names
        // itself in header.musicCarouselShelfBasicHeaderRenderer (no top-level title), items are
        // musicTwoRowItemRenderer. "Listen again" no longer opens the feed - it sits behind a
        // video block - and carries both watch-endpoint songs and browse-endpoint playlists.
        val root = node("""{"contents":{"singleColumnBrowseResultsRenderer":{"tabs":[{"tabRenderer":{"content":{"sectionListRenderer":{"contents":[{"musicCarouselShelfRenderer":{"header":{"musicCarouselShelfBasicHeaderRenderer":{"title":{"runs":[{"text":"Music videos for you"}]}}},"contents":[{"musicTwoRowItemRenderer":{"title":{"runs":[{"text":"Song vid00000001"}]},"subtitle":{"runs":[{"text":"Artist"}]},"navigationEndpoint":{"watchEndpoint":{"videoId":"vid00000001"}}}}]}},{"musicCarouselShelfRenderer":{"header":{"musicCarouselShelfBasicHeaderRenderer":{"title":{"runs":[{"text":"Listen again"}]}}},"contents":[{"musicTwoRowItemRenderer":{"title":{"runs":[{"text":"Song song0000001"}]},"subtitle":{"runs":[{"text":"Artist"}]},"navigationEndpoint":{"watchEndpoint":{"videoId":"song0000001"}}}},{"musicTwoRowItemRenderer":{"title":{"runs":[{"text":"Song song0000002"}]},"subtitle":{"runs":[{"text":"Artist"}]},"navigationEndpoint":{"watchEndpoint":{"videoId":"song0000002"}}}},{"musicTwoRowItemRenderer":{"title":{"runs":[{"text":"Playlist VLLM"}]},"subtitle":{"runs":[{"text":"YouTube Music"}]},"navigationEndpoint":{"browseEndpoint":{"browseId":"VLLM","browseEndpointContextSupportedConfigs":{"browseEndpointContextMusicConfig":{"pageType":"MUSIC_PAGE_TYPE_PLAYLIST"}}}}}}]}}]}}}}]}}}""")
        val page = CatalogJsonParser.page(root)
        assertEquals(listOf("Music videos for you", "Listen again"), page.shelves.map { it.title })
        val listenAgain = page.shelves[1]
        assertEquals(listOf("song0000001", "song0000002", "VLLM"), listenAgain.items.map { it.id })
        assertEquals(listOf(CatalogKind.SONG, CatalogKind.SONG, CatalogKind.PLAYLIST), listenAgain.items.map { it.kind })
    }
    @Test fun recommendationTokenCannotExtendPlaylistTracks() {
        val root = node("""{"contents":[{"musicPlaylistShelfRenderer":{"contents":[${song("one")}]}},{"continuations":[{"nextContinuationData":{"continuation":"recommendations"}}]}]}""")
        assertNull(CatalogJsonParser.page(root).continuation)
    }
    @Test fun radioRowsCarryArtworkAndTheirOwnContinuation() {
        val root = node("""{"contents":[{"playlistPanelVideoRenderer":{"videoId":"fixture0001","title":{"simpleText":"Song"},"longBylineText":{"simpleText":"Artist"},"thumbnail":{"thumbnails":[{"url":"https://images.invalid/radio.jpg"}]}}}],"continuations":[{"nextRadioContinuationData":{"continuation":"radio-page"}}]}""")
        val radio = CatalogJsonParser.radio(root)
        assertEquals("radio-page", radio.continuation)
        assertEquals("fixture0001", radio.tracks.single().id)
        assertEquals("https://images.invalid/radio.jpg", radio.tracks.single().thumbnailUri)
    }
    @Test fun likeStateIsScopedToTheRequestedVideoAndUnknownIsNotNeutral() {
        val root = node("""{"items":[{"likeButtonRenderer":{"target":{"videoId":"other"},"likeStatus":"LIKE"}},{"likeButtonRenderer":{"target":{"videoId":"selected"},"likeStatus":"DISLIKE"}}]}""")
        assertEquals(cord.kasane.music.provider.CloudLikeState.DISLIKED,
            cord.kasane.music.provider.CloudLikeJsonParser.parse(root, "selected"))
        assertEquals(cord.kasane.music.provider.CloudLikeState.UNKNOWN,
            cord.kasane.music.provider.CloudLikeJsonParser.parse(root, "missing"))
    }
    @Test fun rowTypeLabelsNeverBecomeTheArtist() {
        // A song surfaced in a video search keeps its whole subtitle as the byline; "Song" is the row's type, not an artist.
        val videoRow = node("""{"musicResponsiveListItemRenderer":{"flexColumns":[{"musicResponsiveListItemFlexColumnRenderer":{"text":{"runs":[{"text":"А чё чё","navigationEndpoint":{"watchEndpoint":{"videoId":"fixture0002"}}}]}}},{"musicResponsiveListItemFlexColumnRenderer":{"text":{"runs":[{"text":"Song"},{"text":" • "},{"text":"Бьянка"},{"text":" • "},{"text":"Album"}]}}}]}}""")
        val item = CatalogJsonParser.item(videoRow, CatalogKind.VIDEO)
        assertEquals("Бьянка • Album", item?.subtitle)
        // The same label at the start of a radio row's fallback byline is dropped too.
        val radio = CatalogJsonParser.radio(node("""{"contents":[{"playlistPanelVideoRenderer":{"videoId":"fixture0003","title":{"simpleText":"T"},"longBylineText":{"runs":[{"text":"Song • Бьянка"}]},"shortBylineText":{"runs":[{"text":"Song • Бьянка"}]}}}]}"""))
        assertEquals("Бьянка", radio.tracks.single().artist)
    }
    @Test fun typeLabelsWithOtherSeparatorsAndRunsNeverBecomeTheArtist() {
        // A "·"-separated label group is still the row's type, not the artist.
        val dotted = CatalogJsonParser.radio(node("""{"contents":[{"playlistPanelVideoRenderer":{"videoId":"fixture0004","title":{"simpleText":"T"},"longBylineText":{"runs":[{"text":"Song"},{"text":"·"},{"text":"Бьянка"}]},"shortBylineText":{"runs":[{"text":"Song · Бьянка"}]}}}]}"""))
        assertEquals("Бьянка", dotted.tracks.single().artist)
        // A label group spread over several runs is dropped as a whole.
        val multiRun = node("""{"musicResponsiveListItemRenderer":{"flexColumns":[{"musicResponsiveListItemFlexColumnRenderer":{"text":{"runs":[{"text":"T2","navigationEndpoint":{"watchEndpoint":{"videoId":"fixture0005"}}}]}}},{"musicResponsiveListItemFlexColumnRenderer":{"text":{"runs":[{"text":"Song"},{"text":" "},{"text":" • "},{"text":"Бьянка"}]}}}]}}""")
        assertEquals("Бьянка", CatalogJsonParser.item(multiRun, CatalogKind.SONG)?.subtitle)
        // A free-text byline that starts with the label and a "·" separator strips the label only.
        val twoRow = node("""{"musicTwoRowItemRenderer":{"title":{"simpleText":"T3"},"subtitle":{"runs":[{"text":"Song · Бьянка · 2024"}]},"navigationEndpoint":{"watchEndpoint":{"videoId":"fixture0006"}}}}""")
        assertEquals("Бьянка · 2024", CatalogJsonParser.item(twoRow)?.subtitle)
    }
    @Test fun videoRowsDropTheAudienceFigureFromTheByline() {
        // "Video • Channel • 12M views" — the views tail is a stat, not part of the channel name.
        val row = node("""{"musicResponsiveListItemRenderer":{"flexColumns":[{"musicResponsiveListItemFlexColumnRenderer":{"text":{"runs":[{"text":"Clip","navigationEndpoint":{"watchEndpoint":{"videoId":"fixture0007"}}}]}}},{"musicResponsiveListItemFlexColumnRenderer":{"text":{"runs":[{"text":"Video"},{"text":" • "},{"text":"Some Channel"},{"text":" • "},{"text":"12M views"}]}}}]}}""")
        assertEquals("Some Channel", CatalogJsonParser.item(row, CatalogKind.VIDEO)?.subtitle)
        // Card form carries the same tail in free text.
        val card = node("""{"musicTwoRowItemRenderer":{"title":{"simpleText":"Clip"},"subtitle":{"runs":[{"text":"Video · Some Channel · 3.4K views"}]},"navigationEndpoint":{"watchEndpoint":{"videoId":"fixture0008"}}}}""")
        assertEquals("Some Channel", CatalogJsonParser.item(card, CatalogKind.VIDEO)?.subtitle)
        // A song row is untouched — "views" never appeared there.
        val song = node("""{"musicResponsiveListItemRenderer":{"flexColumns":[{"musicResponsiveListItemFlexColumnRenderer":{"text":{"runs":[{"text":"S","navigationEndpoint":{"watchEndpoint":{"videoId":"fixture0009"}}}]}}},{"musicResponsiveListItemFlexColumnRenderer":{"text":{"runs":[{"text":"Song"},{"text":" • "},{"text":"Бьянка"}]}}}]}}""")
        assertEquals("Бьянка", CatalogJsonParser.item(song, CatalogKind.SONG)?.subtitle)
    }
    @Test fun malformedFieldsAndJsonNullDoNotInventMetadata() {
        val root = node("""{"musicTwoRowItemRenderer":{"title":null,"navigationEndpoint":42},"unrelated":{"url":"https://images.invalid/wrong.jpg"}}""")
        assertNull(CatalogJsonParser.item(root))
        assertNull(ThumbnailJsonParser.bestUrl(root))
        assertTrue(CatalogJsonParser.page(root).tracks.isEmpty())
    }
    @Test fun artworkSelectsLargestValidCandidateAndRejectsCredentialBearingUris() {
        val images = Json.parseToJsonElement("""[{"url":"https://user:password@images.invalid/private.jpg","width":1000,"height":1000},{"url":"https://images.invalid/large.jpg","width":544,"height":544},{"url":"https://images.invalid/small.jpg","width":60,"height":60},{"url":null,"width":2000,"height":2000}]""")
        assertEquals("https://images.invalid/large.jpg", ThumbnailJsonParser.bestUrl(images))
        assertNull(ThumbnailJsonParser.bestUrl(node("""{"url":"file:///fixture.jpg"}""")))
        assertNull(ThumbnailJsonParser.bestUrl(node("""{"url":"https://"}""")))
    }
}

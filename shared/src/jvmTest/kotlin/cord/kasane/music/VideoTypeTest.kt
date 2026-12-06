package cord.kasane.music

import cord.kasane.music.model.Track
import kotlinx.serialization.json.jsonObject
import kotlin.test.*

class VideoTypeTest {
    @Test fun `video content needs boundary margin, songs and art tracks do not`() {
        fun type(v: String?) = Track("abcdefghijk", "t", "a", videoType = v).needsVideoMargin
        assertTrue(type("MUSIC_VIDEO_TYPE_OMV"))
        assertTrue(type("MUSIC_VIDEO_TYPE_UGC"))
        assertTrue(type("MUSIC_VIDEO_TYPE_OFFICIAL_SOURCE_MUSIC"))
        assertFalse(type("MUSIC_VIDEO_TYPE_ATV"))
        assertFalse(type(null))
        assertFalse(type(""))
    }

    @Test fun `parser extracts musicVideoType from overlay play button config`() {
        val json = kotlinx.serialization.json.Json.parseToJsonElement("""{"musicResponsiveListItemRenderer":{
            "playlistItemData":{"videoId":"abcdefghijk"},
            "flexColumns":[{"musicResponsiveListItemFlexColumnRenderer":{"text":{"runs":[{"text":"Clip"}]}}}],
            "fixedColumns":[{"musicResponsiveListItemFixedColumnRenderer":{"text":{"runs":[{"text":"4:02"}]}}}],
            "overlay":{"musicItemThumbnailOverlayRenderer":{"content":{"musicPlayButtonRenderer":
              {"playNavigationEndpoint":{"watchEndpointMusicSupportedConfigs":
              {"watchEndpointMusicConfig":{"musicVideoType":"MUSIC_VIDEO_TYPE_OMV"}}}}}}}}}""").jsonObject
        val item = cord.kasane.music.provider.CatalogJsonParser.item(json)
        assertNotNull(item)
        assertEquals("MUSIC_VIDEO_TYPE_OMV", item.videoType)
        val track = item.track()
        assertNotNull(track)
        assertTrue(track.needsVideoMargin)
    }

    @Test fun `row without overlay config parses as plain audio`() {
        val json = kotlinx.serialization.json.Json.parseToJsonElement("""{"musicResponsiveListItemRenderer":{"playlistItemData":{"videoId":"abcdefghijk"},"flexColumns":[{"musicResponsiveListItemFlexColumnRenderer":{"text":{"runs":[{"text":"Song"}]}}}]}}""").jsonObject
        val item = cord.kasane.music.provider.CatalogJsonParser.item(json)
        assertNotNull(item)
        assertNull(item.videoType)
        assertFalse(item.track()?.needsVideoMargin ?: true)
    }

    @Test fun `persisted queue keeps videoType through serialization`() {
        val state = cord.kasane.music.playback.PersistedPlaybackState(
            queue = listOf(Track("abcdefghijk", "t", "a", videoType = "MUSIC_VIDEO_TYPE_OMV")), index = 0)
        val json = kotlinx.serialization.json.Json { ignoreUnknownKeys = true }
        val restored = cord.kasane.music.playback.PersistedPlaybackState.parse(json,
            json.encodeToString(cord.kasane.music.playback.PersistedPlaybackState.serializer(), state))
        assertEquals("MUSIC_VIDEO_TYPE_OMV", restored?.queue?.first()?.videoType)
        // and an older file without the field still parses
        val legacy = cord.kasane.music.playback.PersistedPlaybackState.parse(json,
            """{"schema":1,"queue":[{"id":"abcdefghijk","title":"t","artist":"a"}],"index":0,"positionMs":0}""")
        assertNull(legacy?.queue?.first()?.videoType)
    }
}

package cord.kasane.music.provider.verification

import org.json.JSONObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class SelectAudioFormatTest {
    private fun player(vararg itags: Pair<Int, String>, status: String = "OK"): JSONObject {
        val formats = itags.map { (itag, mime) ->
            mapOf("itag" to itag, "mimeType" to mime, "bitrate" to 128000,
                "url" to "https://rr1---sn-x5guiuxaxjvh-q5je.googlevideo.com/videoplayback?expire=9999999999&itag=$itag")
        }
        return JSONObject(mapOf(
            "playabilityStatus" to mapOf("status" to status),
            "videoDetails" to mapOf("videoId" to "sIS8le9n9MY"),
            "streamingData" to mapOf("adaptiveFormats" to formats),
        ))
    }

    @Test fun `picks AAC 140 when present`() {
        val format = VerifiedPlayerResolver.selectAudioFormat(
            player(140 to "audio/mp4", 251 to "audio/webm"), "sIS8le9n9MY")
        assertEquals(140, format.itag)
    }

    @Test fun `falls back to opus 251 when no AAC`() {
        val format = VerifiedPlayerResolver.selectAudioFormat(
            player(249 to "audio/webm", 251 to "audio/webm", 250 to "audio/webm"), "sIS8le9n9MY")
        assertEquals(251, format.itag)
    }

    @Test fun `falls back to AAC 139 when 140 missing`() {
        val format = VerifiedPlayerResolver.selectAudioFormat(
            player(139 to "audio/mp4", 249 to "audio/webm"), "sIS8le9n9MY")
        assertEquals(139, format.itag)
    }

    @Test fun `ignores video-only formats`() {
        val format = VerifiedPlayerResolver.selectAudioFormat(
            player(137 to "video/mp4", 251 to "audio/webm"), "sIS8le9n9MY")
        assertEquals(251, format.itag)
    }

    @Test fun `throws a format-specific error when no audio exists`() {
        val e = assertFailsWith<VerificationException> {
            VerifiedPlayerResolver.selectAudioFormat(player(137 to "video/mp4"), "sIS8le9n9MY")
        }
        assertTrue("no supported audio format" in e.message.orEmpty())
    }

    @Test fun `playability failures keep their status`() {
        val root = player(140 to "audio/mp4", status = "AGE_CHECK_REQUIRED")
        val e = assertFailsWith<VerifiedPlayerResolver.UnplayableException> {
            VerifiedPlayerResolver.selectAudioFormat(root, "sIS8le9n9MY")
        }
        assertEquals("AGE_CHECK_REQUIRED", e.status)
    }
}

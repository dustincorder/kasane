package cord.kasane.music.diagnostics

import cord.kasane.music.lyrics.LyricLine
import cord.kasane.music.lyrics.LyricsDocument
import cord.kasane.music.lyrics.LyricsResolution
import cord.kasane.music.lyrics.LyricsSyncKind
import cord.kasane.music.model.Track
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class StanzaAnalyticsTest {
    private fun onlineTrack(id: String = "dQw4w9WgXcQ") = Track(
        id = id,
        title = "Bed Chem",
        artist = "Sabrina Carpenter",
        album = "Short n' Sweet",
        durationSeconds = 171.0,
        videoType = "ATV",
        isExplicit = true,
    )

    private fun wordSyncedDoc() = LyricsDocument(
        lines = listOf(
            LyricLine(0, 2000, "We good, we fine"),
            LyricLine(2000, 3500, "Don't you try", isBackground = true),
            LyricLine(3500, 4000, ""),
        ),
        syncKind = LyricsSyncKind.WORD,
        providerId = "amll",
    )

    @Test fun optOutSendsNothing() = runBlocking {
        MockWebServer().use { server ->
            server.start()
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
            val analytics = StanzaAnalytics(
                http = OkHttpClient(),
                scope = scope,
                platform = "desktop",
                appVersion = "0.2.2-alpha",
                enabled = { false },
                offlineOnly = { false },
                ingestUrl = { server.url("/ingest").toString() },
            )
            analytics.recordPlay(onlineTrack())
            analytics.recordLyrics(onlineTrack(), LyricsResolution.Found(wordSyncedDoc()))
            assertFalse(analytics.flushNow())
            assertEquals(0, server.requestCount)
            scope.cancel()
        }
    }

    @Test fun offlineOnlySendsNothing() = runBlocking {
        MockWebServer().use { server ->
            server.start()
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
            val analytics = StanzaAnalytics(
                http = OkHttpClient(),
                scope = scope,
                platform = "desktop",
                appVersion = "0.2.2-alpha",
                enabled = { true },
                offlineOnly = { true },
                ingestUrl = { server.url("/ingest").toString() },
            )
            analytics.recordPlay(onlineTrack())
            assertFalse(analytics.flushNow())
            assertEquals(0, server.requestCount)
            scope.cancel()
        }
    }

    @Test fun skipsLocalTracksAndInvalidIds() = runBlocking {
        MockWebServer().use { server ->
            server.start()
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
            val analytics = StanzaAnalytics(
                http = OkHttpClient(),
                scope = scope,
                platform = "desktop",
                appVersion = "0.2.2-alpha",
                enabled = { true },
                offlineOnly = { false },
                ingestUrl = { server.url("/ingest").toString() },
            )
            analytics.recordPlay(onlineTrack(id = "local:/home/user/song.mp3").copy(isLocal = true, streamUri = "file:///home/user/song.mp3"))
            analytics.recordPlay(onlineTrack(id = "short"))
            assertFalse(analytics.flushNow())
            assertEquals(0, server.requestCount)
            scope.cancel()
        }
    }

    @Test fun sendsAnonymousPlayAndLyricsMetadata() = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setResponseCode(200))
            server.start()
            val now = AtomicLong(1_000_000L)
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
            val analytics = StanzaAnalytics(
                http = OkHttpClient(),
                scope = scope,
                platform = "desktop",
                appVersion = "0.2.2-alpha",
                enabled = { true },
                offlineOnly = { false },
                ingestUrl = { server.url("/ingest").toString() },
                nowMs = { now.get() },
                batchSize = 10,
                minFlushIntervalMs = 60_000L,
            )
            val track = onlineTrack().copy(streamUri = "https://rr1---sn.googlevideo.com/videoplayback?sig=secret")
            analytics.recordPlay(track)
            analytics.recordLyrics(track, LyricsResolution.Found(wordSyncedDoc()))
            assertTrue(analytics.flushNow())

            val req = server.takeRequest()
            assertEquals("POST", req.method)
            val body = req.body.readUtf8()
            val root = Json.parseToJsonElement(body).jsonObject
            assertEquals(1, root["schemaVersion"]!!.jsonPrimitive.int)
            assertEquals("desktop", root["platform"]!!.jsonPrimitive.content)
            assertEquals("0.2.2-alpha", root["appVersion"]!!.jsonPrimitive.content)
            val events = root["events"]!!.jsonArray
            assertEquals(1, events.size)
            val ev = events[0].jsonObject
            assertEquals("dQw4w9WgXcQ", ev["trackId"]!!.jsonPrimitive.content)
            assertEquals("https://music.youtube.com/watch?v=dQw4w9WgXcQ", ev["trackUrl"]!!.jsonPrimitive.content)
            assertEquals("Bed Chem", ev["title"]!!.jsonPrimitive.content)
            assertFalse(body.contains("googlevideo"))
            assertFalse(body.contains("secret"))
            assertEquals("Sabrina Carpenter", ev["artist"]!!.jsonPrimitive.content)
            assertEquals("Short n' Sweet", ev["album"]!!.jsonPrimitive.content)
            assertEquals(171000, ev["durationMs"]!!.jsonPrimitive.int)
            assertEquals("ATV", ev["videoType"]!!.jsonPrimitive.content)
            assertTrue(ev["isExplicit"]!!.jsonPrimitive.boolean)
            assertEquals("found", ev["lyricsStatus"]!!.jsonPrimitive.content)
            assertEquals("amll", ev["lyricsProvider"]!!.jsonPrimitive.content)
            assertEquals("WORD", ev["lyricsSyncKind"]!!.jsonPrimitive.content)
            assertTrue(ev["lyricsHasBackgroundVocals"]!!.jsonPrimitive.boolean)
            assertEquals(2, ev["lyricsLineCount"]!!.jsonPrimitive.int)
            assertFalse(body.contains("userId"))
            assertFalse(body.contains("deviceId"))
            assertFalse(body.contains("email"))
            assertFalse(body.contains("cookie"))
            assertFalse(body.contains("timestamp"))
            scope.cancel()
        }
    }

    @Test fun deduplicatesTrackWithin24HoursAndAllowsLyricsUpgrade() = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setResponseCode(200))
            server.enqueue(MockResponse().setResponseCode(200))
            server.start()
            val now = AtomicLong(1_000_000L)
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
            val analytics = StanzaAnalytics(
                http = OkHttpClient(),
                scope = scope,
                platform = "android",
                appVersion = "0.2.2-alpha",
                enabled = { true },
                offlineOnly = { false },
                ingestUrl = { server.url("/ingest").toString() },
                nowMs = { now.get() },
                batchSize = 10,
                minFlushIntervalMs = 60_000L,
            )
            val track = onlineTrack().copy(streamUri = "https://rr1---sn.googlevideo.com/videoplayback?sig=secret")
            analytics.recordPlay(track)
            analytics.recordPlay(track)
            assertTrue(analytics.flushNow())
            assertEquals(1, Json.parseToJsonElement(server.takeRequest().body.readUtf8()).jsonObject["events"]!!.jsonArray.size)

            analytics.recordLyrics(track, LyricsResolution.Absent)
            analytics.recordLyrics(track, LyricsResolution.Absent)
            assertTrue(analytics.flushNow())
            val ev = Json.parseToJsonElement(server.takeRequest().body.readUtf8()).jsonObject["events"]!!.jsonArray[0].jsonObject
            assertEquals("absent", ev["lyricsStatus"]!!.jsonPrimitive.content)
            assertFalse(analytics.flushNow())
            scope.cancel()
        }
    }

    @Test fun clearDropsBufferedEventsOnOptOut() = runBlocking {
        MockWebServer().use { server ->
            server.start()
            val enabled = AtomicBoolean(true)
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
            val analytics = StanzaAnalytics(
                http = OkHttpClient(),
                scope = scope,
                platform = "desktop",
                appVersion = "0.2.2-alpha",
                enabled = { enabled.get() },
                offlineOnly = { false },
                ingestUrl = { server.url("/ingest").toString() },
                batchSize = 10,
                minFlushIntervalMs = 60_000L,
            )
            analytics.recordPlay(onlineTrack())
            enabled.set(false)
            analytics.clear()
            enabled.set(true)
            assertFalse(analytics.flushNow())
            assertEquals(0, server.requestCount)
            scope.cancel()
        }
    }
}

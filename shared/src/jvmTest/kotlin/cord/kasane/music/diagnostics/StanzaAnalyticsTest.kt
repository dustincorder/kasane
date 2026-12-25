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
import kotlinx.coroutines.delay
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
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class StanzaAnalyticsTest {
    private fun onlineTrack(id: String = "dQw4w9WgXcQ", title: String = "Bed Chem") = Track(
        id = id,
        title = title,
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
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            val analytics = StanzaAnalytics(
                http = OkHttpClient(),
                scope = scope,
                platform = "desktop",
                appVersion = "0.2.2-alpha",
                enabled = { false },
                offlineOnly = { false },
                ingestUrl = { server.url("/ingest").toString() },
                allowLocalHttp = true,
            )
            analytics.recordPlay(onlineTrack())
            analytics.recordLyrics(onlineTrack(), LyricsResolution.Found(wordSyncedDoc()))
            assertFalse(analytics.flushNow())
            assertEquals(0, server.requestCount)
            scope.cancel()
        }
    }

    @Test fun offlineOnlyBlocksQueueingAndLaterOnlineFlush() = runBlocking {
        MockWebServer().use { server ->
            server.start()
            val offline = AtomicBoolean(true)
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            val analytics = StanzaAnalytics(
                http = OkHttpClient(),
                scope = scope,
                platform = "desktop",
                appVersion = "0.2.2-alpha",
                enabled = { true },
                offlineOnly = { offline.get() },
                ingestUrl = { server.url("/ingest").toString() },
                allowLocalHttp = true,
            )
            analytics.recordPlay(onlineTrack())
            analytics.recordLyrics(onlineTrack(), LyricsResolution.Found(wordSyncedDoc()))
            offline.set(false)
            assertFalse(analytics.flushNow())
            assertEquals(0, server.requestCount)
            scope.cancel()
        }
    }

    @Test fun skipsLocalTracksAndInvalidIds() = runBlocking {
        MockWebServer().use { server ->
            server.start()
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            val analytics = StanzaAnalytics(
                http = OkHttpClient(),
                scope = scope,
                platform = "desktop",
                appVersion = "0.2.2-alpha",
                enabled = { true },
                offlineOnly = { false },
                ingestUrl = { server.url("/ingest").toString() },
                allowLocalHttp = true,
            )
            analytics.recordPlay(onlineTrack(id = "local:/home/user/song.mp3").copy(isLocal = true, streamUri = "file:///home/user/song.mp3"))
            analytics.recordPlay(onlineTrack(id = "short"))
            assertFalse(analytics.flushNow())
            assertEquals(0, server.requestCount)
            scope.cancel()
        }
    }

    @Test fun sendsAnonymousPlayAndLyricsMetadataWithClampingAndCleanHeaders() = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setResponseCode(200))
            server.start()
            val now = AtomicLong(1_000_000L)
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            val analytics = StanzaAnalytics(
                http = OkHttpClient(),
                scope = scope,
                platform = "desktop",
                appVersion = "0.2.2-alpha",
                enabled = { true },
                offlineOnly = { false },
                ingestUrl = { server.url("/ingest").toString() },
                allowLocalHttp = true,
                nowMs = { now.get() },
                batchSize = 10,
                minFlushIntervalMs = 60_000L,
            )
            val longTitle = "A".repeat(450)
            val track = onlineTrack(title = longTitle).copy(streamUri = "https://rr1---sn.googlevideo.com/videoplayback?sig=secret")
            analytics.recordPlay(track)
            analytics.recordLyrics(track, LyricsResolution.Found(wordSyncedDoc()))
            assertTrue(analytics.flushNow())

            val req = server.takeRequest()
            assertEquals("POST", req.method)
            assertEquals("application/json; charset=utf-8", req.getHeader("Content-Type"))
            assertNotNull(req.getHeader("Content-Length")?.toLongOrNull())
            assertNull(req.getHeader("Cookie"))
            assertNull(req.getHeader("Authorization"))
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
            assertEquals(400, ev["title"]!!.jsonPrimitive.content.length)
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
            assertFalse(body.contains("googlevideo"))
            assertFalse(body.contains("secret"))
            assertFalse(body.contains("userId"))
            assertFalse(body.contains("deviceId"))
            assertFalse(body.contains("email"))
            assertFalse(body.contains("cookie"))
            assertFalse(body.contains("timestamp"))
            scope.cancel()
        }
    }

    @Test fun singleSignalPerTrackIn24HoursRegardlessOfLyricsOrder() = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setResponseCode(200))
            server.enqueue(MockResponse().setResponseCode(200))
            server.start()
            val now = AtomicLong(1_000_000L)
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            val analytics = StanzaAnalytics(
                http = OkHttpClient(),
                scope = scope,
                platform = "android",
                appVersion = "0.2.2-alpha",
                enabled = { true },
                offlineOnly = { false },
                ingestUrl = { server.url("/ingest").toString() },
                allowLocalHttp = true,
                nowMs = { now.get() },
                batchSize = 10,
                minFlushIntervalMs = 60_000L,
            )

            // Track A: lyrics fetched before counted play (preload) -> single enriched signal on play.
            val trackA = onlineTrack(id = "kasane00001")
            analytics.recordLyrics(trackA, LyricsResolution.Found(wordSyncedDoc()))
            analytics.recordPlay(trackA)
            assertTrue(analytics.flushNow())
            val evA = Json.parseToJsonElement(server.takeRequest().body.readUtf8()).jsonObject["events"]!!.jsonArray[0].jsonObject
            assertEquals("found", evA["lyricsStatus"]!!.jsonPrimitive.content)

            // Track B: play flushed first, late lyrics resolution must NOT create a second POST.
            val trackB = onlineTrack(id = "kasane00002")
            analytics.recordPlay(trackB)
            assertTrue(analytics.flushNow())
            assertEquals(1, Json.parseToJsonElement(server.takeRequest().body.readUtf8()).jsonObject["events"]!!.jsonArray.size)
            analytics.recordLyrics(trackB, LyricsResolution.Absent)
            assertFalse(analytics.flushNow())

            // Track C: lyrics opened without a counted play (peek / quick skip) -> nothing sent.
            val trackC = onlineTrack(id = "kasane00003")
            analytics.recordLyrics(trackC, LyricsResolution.Found(wordSyncedDoc()))
            assertFalse(analytics.flushNow())

            assertEquals(2, server.requestCount)
            scope.cancel()
        }
    }

    @Test fun shortSessionAutoFlushesAndOptOutCancelsScheduledFlush() = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setResponseCode(200))
            server.start()
            val enabled = AtomicBoolean(true)
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            val autoFlush = StanzaAnalytics(
                http = OkHttpClient(),
                scope = scope,
                platform = "desktop",
                appVersion = "0.2.2-alpha",
                enabled = { enabled.get() },
                offlineOnly = { false },
                ingestUrl = { server.url("/ingest").toString() },
                allowLocalHttp = true,
                batchSize = 10,
                minFlushIntervalMs = 80L,
            )
            autoFlush.recordPlay(onlineTrack(id = "kasane00011"))
            delay(250L)
            assertEquals(1, server.requestCount)

            val cancelled = StanzaAnalytics(
                http = OkHttpClient(),
                scope = scope,
                platform = "desktop",
                appVersion = "0.2.2-alpha",
                enabled = { enabled.get() },
                offlineOnly = { false },
                ingestUrl = { server.url("/ingest").toString() },
                allowLocalHttp = true,
                batchSize = 10,
                minFlushIntervalMs = 150L,
            )
            cancelled.recordPlay(onlineTrack(id = "kasane00012"))
            enabled.set(false)
            cancelled.clear()
            delay(250L)
            assertEquals(1, server.requestCount)
            scope.cancel()
        }
    }

    @Test fun releaseRejectsInsecureHttpAndNonLoopbackHttp() = runBlocking {
        MockWebServer().use { server ->
            server.start()
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            val release = StanzaAnalytics(
                http = OkHttpClient(),
                scope = scope,
                platform = "android",
                appVersion = "0.2.2-alpha",
                enabled = { true },
                offlineOnly = { false },
                ingestUrl = { server.url("/ingest").toString() },
                allowLocalHttp = false,
            )
            release.recordPlay(onlineTrack())
            assertFalse(release.flushNow())

            val nonLoopback = StanzaAnalytics(
                http = OkHttpClient(),
                scope = scope,
                platform = "desktop",
                appVersion = "0.2.2-alpha",
                enabled = { true },
                offlineOnly = { false },
                ingestUrl = { "http://example.com/v1/ingest/plays" },
                allowLocalHttp = true,
            )
            nonLoopback.recordPlay(onlineTrack())
            assertFalse(nonLoopback.flushNow())
            assertEquals(0, server.requestCount)
            scope.cancel()
        }
    }
}

package cord.kasane.desktop.offline

import com.sun.net.httpserver.HttpServer
import cord.kasane.desktop.DesktopSettings
import cord.kasane.music.model.Track
import cord.kasane.music.provider.ResolvedAudioStream
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.OkHttpClient
import java.io.File
import java.net.InetSocketAddress
import kotlin.io.path.createTempDirectory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * End-to-end save/download/resume against a real local HTTP server that honours Range requests —
 * no YouTube, no mocks of the byte path. The worker runs on Dispatchers.IO just like in the app.
 */
class DesktopOfflineTest {
    private fun track(id: String, title: String = "Song $id") = Track(id, title, "Artist")

    /** Serves `bytes` with Range support, like googlevideo does for progressive audio. */
    private class AudioServer(val bytes: ByteArray, ignoreRange: Boolean = false) : AutoCloseable {
        private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).also { it.start() }
        val url = "http://127.0.0.1:${server.address.port}/audio"
        init {
            server.createContext("/audio") { ex ->
                val range = ex.requestHeaders.getFirst("Range").takeUnless { ignoreRange }
                val (from, to) = range?.removePrefix("bytes=")?.split('-')
                    ?.let { it[0].toLong() to it[1].toLong() } ?: (0L to bytes.size - 1L)
                val body = bytes.copyOfRange(from.toInt(), (to + 1).toInt().coerceAtMost(bytes.size))
                if (range != null) ex.responseHeaders.add("Content-Range", "bytes $from-$to/${bytes.size}")
                ex.sendResponseHeaders(if (range != null) 206 else 200, body.size.toLong())
                ex.responseBody.use { it.write(body) }
                ex.close()
            }
        }
        override fun close() = server.stop(0)
    }

    private class Rig(server: AudioServer, val root: File) {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val settings = DesktopSettings(File(root, "prefs.json"))
        val offline = DesktopOffline(root, OkHttpClient(), scope, settings, resolveForSave = { id ->
            if (id == "missing0000") null
            else ResolvedAudioStream(server.url, itag = 140, mimeType = "audio/mp4",
                expiresAtMs = Long.MAX_VALUE, contentLength = server.bytes.size.toLong())
        })
        suspend fun awaitState(id: String, state: String) = withTimeout(15_000) {
            while (offline.record(id)?.state != state) delay(25)
        }
        fun done() = scope.cancel()
    }

    private fun rig(body: ByteArray = ByteArray(600 * 1024) { (it * 31 % 251).toByte() }): Pair<AudioServer, Rig> {
        val server = AudioServer(body)
        return server to Rig(server, createTempDirectory("offline").toFile())
    }

    @Test fun ignoredRangesNeverPublishRepeatedPrefixes() = runBlocking {
        AudioServer(ByteArray((DesktopOffline.MIN_RANGE_BYTES * 3).toInt()) { (it % 251).toByte() }, true).use { server ->
            val r = Rig(server, createTempDirectory("ignored-range").toFile())
            try {
                val id = "abcdefghijk"
                r.offline.save(listOf(track(id)))
                withTimeout(45000) { while (r.offline.record(id)?.state !in listOf("saved", "failed")) delay(25) }
                val file = r.offline.localFile(id)
                if (file != null) assertTrue(server.bytes.contentEquals(file.readBytes()))
                else assertEquals("failed", r.offline.record(id)?.state)
            } finally { r.done() }
        }
    }

    @Test fun saveDownloadsTheWholeFileAndReportsIt() = runBlocking {
        val (server, r) = rig(); server.use {
            val t = track("abcdefghijk")
            val summary = r.offline.save(listOf(t))
            assertEquals(1, summary.queued)
            r.awaitState("abcdefghijk", "saved")
            val file = r.offline.localFile("abcdefghijk")
            assertNotNull(file)
            assertEquals(server.bytes.size.toLong(), file.length())
            assertEquals(server.bytes.toList(), file.readBytes().toList())
            assertEquals(OfflineBadge.SAVED, r.offline.badge(t))
            assertEquals(listOf("abcdefghijk"), r.offline.searchSaved("song").map { it.id })
        }
        r.done()
    }

    @Test fun offlineDecodeAfterServerShutdown() = runBlocking {
        val source = System.getenv("KASANE_OFFLINE_AUDIO")?.let(::File) ?: return@runBlocking
        val root = createTempDirectory("offline-decode").toFile()
        val server = AudioServer(source.readBytes())
        val id = "abcdefghijk"
        val first = Rig(server, root)
        try {
            first.offline.save(listOf(track(id)))
            first.awaitState(id, "saved")
            first.settings.update { it.copy(offlineOnly = true) }
        } finally { first.done(); server.close() }
        val second = Rig(server, root)
        try {
            assertTrue(second.settings.prefs.value.offlineOnly)
            val file = assertNotNull(second.offline.localFile(id))
            assertTrue(file.readBytes().contentEquals(server.bytes))
            val process = ProcessBuilder("ffmpeg", "-nostdin", "-v", "error", "-xerror",
                "-protocol_whitelist", "file", "-i", file.absolutePath, "-map", "0:a:0", "-f", "null", "-").start()
            assertEquals(0, process.waitFor())
        } finally { second.done(); root.deleteRecursively() }
    }

    @Test fun indexAndBytesSurviveARestart() = runBlocking {
        val (server, r) = rig(); val root = createTempDirectory("offline2").toFile()
        try {
            val first = DesktopOffline(root, OkHttpClient(), r.scope, r.settings, resolveForSave = { id ->
                ResolvedAudioStream(server.url, 140, "audio/mp4", Long.MAX_VALUE, server.bytes.size.toLong()) })
            first.save(listOf(track("abcdefghijk")))
            withTimeout(15_000) { while (first.record("abcdefghijk")?.state != "saved") delay(25) }

            val second = DesktopOffline(root, OkHttpClient(), CoroutineScope(SupervisorJob() + Dispatchers.IO), r.settings, resolveForSave = { null })
            val record = second.record("abcdefghijk")
            assertEquals("saved", record?.state)
            assertNotNull(second.localFile("abcdefghijk")) // replay offline with no resolver at all
            Unit
        } finally { r.done() }
    }

    @Test fun dedupAndRejectionsAreCountedLikeAndroid() = runBlocking {
        val (server, r) = rig(); server.use {
            val t = track("abcdefghijk")
            r.offline.save(listOf(t))
            r.awaitState("abcdefghijk", "saved")
            val second = r.offline.save(listOf(t, track("bad", "Bad"), track("local", "L")))
            assertEquals(1, second.alreadySaved)
            assertTrue(second.rejected >= 1) // short ids can never resolve
        }
        r.done()
    }

    @Test fun anUnresolvableTrackFailsWithAnHonestReason() = runBlocking {
        val (server, r) = rig(); server.use {
            r.offline.save(listOf(track("missing0000")))
            r.awaitState("missing0000", "failed")
            assertTrue(r.offline.record("missing0000")!!.failure!!.contains("streaming-only"))
        }
        r.done()
    }

    @Test fun removeDeletesBytesAndTheRecord() = runBlocking {
        val (server, r) = rig(); server.use {
            r.offline.save(listOf(track("abcdefghijk")))
            r.awaitState("abcdefghijk", "saved")
            r.offline.remove("abcdefghijk")
            withTimeout(5_000) { while (r.offline.record("abcdefghijk") != null) delay(25) }
            assertNull(r.offline.localFile("abcdefghijk"))
        }
        r.done()
    }

    @Test fun badgeTransitionsMatchAndroid() = runBlocking {
        val (server, r) = rig(); server.use {
            val t = track("abcdefghijk")
            assertNull(r.offline.badge(t))
            r.offline.save(listOf(t))
            assertTrue(setOf(OfflineBadge.QUEUED, OfflineBadge.DOWNLOADING).contains(r.offline.badge(t)))
            r.awaitState("abcdefghijk", "saved")
            assertEquals(OfflineBadge.SAVED, r.offline.badge(t))
        }
        r.done()
    }

    @Test fun pinningACachedTrackRefetchesTheBytes() = runBlocking {
        // #30: a cached row carries ranges describing the temp scratch file. Pinning it used to
        // move those ranges into the saved download, where the fresh scratch file stayed
        // zero-filled and was renamed over — saved "bytes" that mpv rejected as unrecognized.
        val (server, r) = rig(); server.use {
            val t = track("abcdefghijk")
            r.offline.played(t)
            r.offline.onStreamBytes(t.id, 140, "audio/mp4", server.bytes.size.toLong(),
                0, server.bytes, 0, server.bytes.size)
            assertEquals("cached", r.offline.record(t.id)?.state)
            r.offline.save(listOf(t))
            r.awaitState(t.id, "saved")
            val file = r.offline.localFile(t.id)
            assertNotNull(file)
            assertEquals(server.bytes.toList(), file.readBytes().toList())
        }
        r.done()
    }

    @Test fun aDamagedSavedFileIsNotServedAndHealsOnRestart() = runBlocking {
        val (server, r) = rig(); server.use {
            val t = track("abcdefghijk")
            r.offline.save(listOf(t))
            r.awaitState(t.id, "saved")
            val file = r.offline.localFile(t.id)!!
            file.writeBytes(ByteArray(file.length().toInt()))
            assertNull(r.offline.localFile(t.id))
            val second = DesktopOffline(r.root, OkHttpClient(),
                CoroutineScope(SupervisorJob() + Dispatchers.IO), r.settings, resolveForSave = { null })
            withTimeout(15_000) { while (second.record(t.id)?.state != "failed") delay(25) }
            assertTrue(second.record(t.id)!!.failure!!.contains("damaged"))
        }
        r.done()
    }

    @Test fun canSaveGatesLikeTheSavedStore() {
        assertTrue(DesktopOffline.canSave(track("abcdefghijk")))
        assertTrue(!DesktopOffline.canSave(track("short")))
        assertTrue(!DesktopOffline.canSave(track("abcdefghijk").copy(isLocal = true)))
        assertTrue(!DesktopOffline.canSave(track("abcdefghijk").copy(sourceProvider = "local")))
    }

    @Test fun removeCancelsInFlightDownloadAndDeletesPartFiles() = runBlocking<Unit> {
        val started = java.util.concurrent.CountDownLatch(1)
        val gate = java.util.concurrent.CountDownLatch(1)
        val (server, r) = rig()
        server.use {
            val offline = DesktopOffline(
                r.root,
                OkHttpClient(),
                r.scope,
                r.settings,
                resolveForSave = { _ ->
                    started.countDown()
                    gate.await()
                    ResolvedAudioStream(server.url, 140, "audio/mp4", Long.MAX_VALUE, server.bytes.size.toLong())
                },
            )
            val t = track("abcdefghijk")
            offline.save(listOf(t))
            assertTrue(started.await(5, java.util.concurrent.TimeUnit.SECONDS))
            offline.remove(t.id)
            withTimeout(2_000) { while (offline.record(t.id) != null) delay(10) }
            assertNull(offline.progress.value[t.id])
            gate.countDown()
            delay(150)
            assertNull(offline.record(t.id))
            val parts = r.root.walkTopDown().filter { it.isFile && it.name.endsWith(".part") }.toList()
            assertTrue(parts.isEmpty(), "part files must be cleaned up: $parts")
        }
        r.done()
    }

    /** `/stall` sends 206 headers and a few bytes, then holds the socket open; `/audio` is a normal ranged file. */
    private class StallingServer(val bytes: ByteArray) : AutoCloseable {
        val release = java.util.concurrent.CountDownLatch(1)
        val stallStarted = java.util.concurrent.CountDownLatch(1)
        private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).also {
            it.executor = java.util.concurrent.Executors.newCachedThreadPool()
            it.start()
        }
        val audioUrl = "http://127.0.0.1:${server.address.port}/audio"
        val stallUrl = "http://127.0.0.1:${server.address.port}/stall"
        init {
            server.createContext("/audio") { ex ->
                val (from, to) = ex.requestHeaders.getFirst("Range").removePrefix("bytes=").split('-').let { it[0].toLong() to it[1].toLong() }
                val body = bytes.copyOfRange(from.toInt(), (to + 1).toInt().coerceAtMost(bytes.size))
                ex.responseHeaders.add("Content-Range", "bytes $from-$to/${bytes.size}")
                ex.sendResponseHeaders(206, body.size.toLong())
                ex.responseBody.use { it.write(body) }
                ex.close()
            }
            server.createContext("/stall") { ex ->
                val (from, to) = ex.requestHeaders.getFirst("Range").removePrefix("bytes=").split('-').let { it[0].toLong() to it[1].toLong() }
                ex.responseHeaders.add("Content-Range", "bytes $from-$to/${bytes.size}")
                ex.sendResponseHeaders(206, to - from + 1)
                runCatching {
                    ex.responseBody.write(ByteArray(4096)); ex.responseBody.flush()
                    stallStarted.countDown()
                    release.await()
                }
                runCatching { ex.close() }
            }
        }
        override fun close() { release.countDown(); server.stop(0) }
    }

    @Test fun removeAbortsAStalledReadAndTheNextDownloadStartsPromptly() = runBlocking<Unit> {
        val body = ByteArray(600 * 1024) { (it * 31 % 251).toByte() }
        StallingServer(body).use { server ->
            val root = createTempDirectory("offline-stall").toFile()
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
            val settings = DesktopSettings(File(root, "prefs.json"))
            val client = OkHttpClient.Builder().readTimeout(60, java.util.concurrent.TimeUnit.SECONDS).build()
            val offline = DesktopOffline(root, client, scope, settings, resolveForSave = { id ->
                ResolvedAudioStream(if (id == "stalledtrac") server.stallUrl else server.audioUrl, 140, "audio/mp4", Long.MAX_VALUE, body.size.toLong())
            })
            try {
                offline.save(listOf(track("stalledtrac")))
                assertTrue(server.stallStarted.await(10, java.util.concurrent.TimeUnit.SECONDS), "the stalled range must start")
                withTimeout(5_000) { while ((offline.progress.value["stalledtrac"]?.bytes ?: 0L) <= 0L) delay(10) }
                delay(300)
                offline.save(listOf(track("nexttrack01")))
                val removedAt = System.currentTimeMillis()
                offline.remove("stalledtrac")
                withTimeout(1_000) { while (offline.record("stalledtrac") != null) delay(10) }
                withTimeout(3_000) { while (offline.record("nexttrack01")?.state != "saved") delay(25) }
                assertTrue(System.currentTimeMillis() - removedAt < 3_000)
                assertNull(offline.record("stalledtrac"))
            } finally { server.release.countDown(); scope.cancel(); root.deleteRecursively() }
        }
    }
}

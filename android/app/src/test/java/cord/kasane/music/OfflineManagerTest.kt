package cord.kasane.music

import android.app.Application
import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkInfo
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.BaseDataSource
import androidx.media3.datasource.ByteArrayDataSource
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.room.Room
import cord.kasane.music.data.KasaneDatabase
import cord.kasane.music.model.Track
import cord.kasane.music.offline.AudioFileRecord
import cord.kasane.music.offline.AudioState
import cord.kasane.music.offline.AudioStores
import cord.kasane.music.offline.OfflineManager
import cord.kasane.music.provider.PlaybackStream
import cord.kasane.music.provider.ProgressiveStream
import cord.kasane.music.provider.ResolvedAudioStream
import cord.kasane.music.provider.UnavailableStream
import cord.kasane.music.settings.AppSettings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowNetwork
import org.robolectric.shadows.ShadowNetworkCapabilities
import org.robolectric.shadows.ShadowNetworkInfo
import java.io.IOException
import java.util.concurrent.CountDownLatch

/**
 * The whole offline pipeline on real Media3 caches and a real Room database: queueing, byte-exact
 * downloads, the "never offer partial audio" guarantee, network-loss behaviour and removal.
 * What a test leaves in the saved store is exactly what tomorrow's no-network playback reads.
 */
@UnstableApi
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class OfflineManagerTest {
    private val videoId = "dQw4w9WgXcQ"
    private val audio = ByteArray(3000) { (it % 251).toByte() }
    private val track = Track(videoId, "Title", "Artist")

    private lateinit var app: Application
    private lateinit var db: KasaneDatabase
    private lateinit var settings: AppSettings
    private lateinit var stores: AudioStores
    private lateinit var scope: CoroutineScope
    private var resolveResult: PlaybackStream? = null
    private var upstream: DataSource.Factory = DataSource.Factory { ByteArrayDataSource(audio) }
    private val dynamicFactory = DataSource.Factory { upstream.createDataSource() }

    @Before fun setUp() {
        @Suppress("DEPRECATION")
        app = RuntimeEnvironment.getApplication()
        db = Room.inMemoryDatabaseBuilder(app, KasaneDatabase::class.java).build()
        settings = AppSettings(app).apply {
            setOfflineOnly(false); setWifiOnlyDownloads(false); setCacheEnabled(true)
        }
        setNetwork(true)
        stores = AudioStores(app, settings)
        scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        resolveResult = ProgressiveStream(ResolvedAudioStream("https://x/v", 140, "audio/mp4", Long.MAX_VALUE, audio.size.toLong()), "TEST")
        upstream = DataSource.Factory { ByteArrayDataSource(audio) }
    }

    @After fun tearDown() {
        scope.cancel()
        runCatching { stores.temp.release() }
        runCatching { stores.saved.release() }
        stores.tempDirectory.deleteRecursively()
        stores.savedDirectory.deleteRecursively()
        db.close()
    }

    private fun manager(managerScope: CoroutineScope = scope) = OfflineManager(app, db.audioDao(), db.trackDao(), stores, settings,
        resolve = { resolveResult ?: throw IllegalStateException("resolve must not be called") },
        network = dynamicFactory, http = OkHttpClient(), scope = managerScope)

    private fun setNetwork(up: Boolean) {
        val connectivity = app.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val shadow = shadowOf(connectivity)
        if (up) {
            val info = ShadowNetworkInfo.newInstance(NetworkInfo.DetailedState.CONNECTED,
                ConnectivityManager.TYPE_WIFI, 0, true, true)
            shadow.addNetwork(ShadowNetwork.newInstance(ConnectivityManager.TYPE_WIFI), info)
            shadow.setActiveNetworkInfo(info)
            shadow.setDefaultNetworkActive(true)
        } else {
            shadow.setActiveNetworkInfo(null)
            shadow.setDefaultNetworkActive(false)
        }
    }

    private suspend fun awaitRow(timeout: Long = 30_000, predicate: (AudioFileRecord?) -> Boolean): AudioFileRecord? {
        val deadline = System.currentTimeMillis() + timeout
        while (System.currentTimeMillis() < deadline) {
            val row = db.audioDao().get(videoId)
            if (predicate(row)) return row
            delay(25)
        }
        return null
    }

    private suspend fun awaitDeleted(timeout: Long = 30_000): Boolean {
        val deadline = System.currentTimeMillis() + timeout
        while (System.currentTimeMillis() < deadline) {
            if (db.audioDao().get(videoId) == null) return true
            delay(25)
        }
        return false
    }

    private fun cacheOnlyBytes(key: String): ByteArray {
        val source = stores.cacheOnlyFactory().createDataSource()
        source.open(DataSpec.Builder().setUri("kasane-cache://audio/$videoId").setKey(key).build())
        val out = java.io.ByteArrayOutputStream()
        try {
            val buf = ByteArray(256)
            while (true) { val n = source.read(buf, 0, buf.size); if (n < 0) break; out.write(buf, 0, n) }
        } catch (e: IOException) { throw IOException("hole after ${out.size()} bytes of key=$key", e) }
        finally { source.close() }
        return out.toByteArray()
    }

    /** One blocking data source lets a test observe the DOWNLOADING state deterministically. */
    private class LatchedDataSource(private val latch: CountDownLatch, bytes: ByteArray) : BaseDataSource(false) {
        private val delegate = ByteArrayDataSource(bytes)
        override fun open(dataSpec: DataSpec): Long { latch.await(); return delegate.open(dataSpec) }
        override fun read(buffer: ByteArray, offset: Int, length: Int) = delegate.read(buffer, offset, length)
        override fun getUri() = delegate.uri
        override fun close() = delegate.close()
    }

    @Test fun savedTrackPlaysEntirelyWithoutANetworkAndCanBeRemoved() = runBlocking {
        val manager = manager()
        assertEquals(1, manager.save(listOf(track)).queued)
        val saved = awaitRow { it?.audioState == AudioState.SAVED }
        assertNotNull("download never finished", saved)
        assertTrue(saved!!.complete)

        // What plays tomorrow in airplane mode: no resolver, no network, byte for byte.
        resolveResult = null
        upstream = DataSource.Factory { error("offline playback must not touch the network") }
        val local = manager.local(videoId)
        assertNotNull(local)
        assertArrayEquals(audio, cacheOnlyBytes(local!!.cacheKey))

        manager.remove(videoId)
        assertTrue("the saved row was not removed", awaitDeleted())
        assertNull(manager.local(videoId))
        assertEquals(0, stores.saved.getCachedBytes(local.cacheKey, 0, audio.size.toLong()))
    }

    @Test fun queuedDownloadWaitsWithoutANetworkAndCompletesWhenItReturns() = runBlocking {
        setNetwork(false)
        val manager = manager()
        manager.save(listOf(track))
        val waiting = awaitRow { it?.audioState == AudioState.QUEUED && it.failure != null }
        assertNotNull("the row was neither queued nor annotated", waiting)
        assertEquals("Waiting for a connection.", waiting!!.failure)

        setNetwork(true)
        settings.setOfflineOnly(true); settings.setOfflineOnly(false) // wake the parked worker
        assertNotNull(awaitRow { it?.audioState == AudioState.SAVED })
        assertNotNull(manager.local(videoId))
    }

    @Test fun offlineOnlyModeHoldsDownloadsUntilReleased() = runBlocking {
        settings.setOfflineOnly(true)
        val manager = manager()
        manager.save(listOf(track))
        val held = awaitRow { it?.audioState == AudioState.QUEUED && it.failure != null }
        assertNotNull(held)
        assertEquals("Offline Only mode is on.", held!!.failure)
        assertNull(manager.local(videoId))

        settings.setOfflineOnly(false)
        assertNotNull(awaitRow { it?.audioState == AudioState.SAVED })
    }

    @Test fun aPartialDownloadIsNeverOfferedAsOfflineAudio() = runBlocking {
        val latch = CountDownLatch(1)
        upstream = DataSource.Factory { LatchedDataSource(latch, audio) }
        val manager = manager()
        manager.save(listOf(track))
        val downloading = awaitRow { it?.audioState == AudioState.DOWNLOADING }
        assertNotNull("download never started", downloading)
        assertNull("an in-flight download must not look playable", manager.local(videoId))

        latch.countDown()
        assertNotNull(awaitRow { it?.audioState == AudioState.SAVED })
        assertNotNull(manager.local(videoId))
    }

    @Test fun permanentFailuresStayFailedAndAreNotRetriedSilently() = runBlocking {
        resolveResult = UnavailableStream("This track is unavailable in this country.", "GEO_BLOCKED")
        val manager = manager()
        manager.save(listOf(track))
        val failed = awaitRow { it?.audioState == AudioState.FAILED }
        assertNotNull(failed)
        assertNull(manager.local(videoId))

        manager.resumeTransientFailures()
        delay(200)
        assertEquals(AudioState.FAILED, db.audioDao().get(videoId)!!.audioState)
    }

    @Test fun connectionFailuresResumeAutomaticallyWhenTheNetworkReturns() = runBlocking {
        resolveResult = UnavailableStream("Could not reach the audio server.", "NETWORK_ERROR")
        val manager = manager()
        manager.save(listOf(track))
        val failed = awaitRow(timeout = 45_000) { it?.audioState == AudioState.FAILED }
        assertNotNull("transient failures must still end as FAILED rows", failed)
        delay(250)
        assertEquals(AudioState.FAILED, db.audioDao().get(videoId)!!.audioState)
        assertNull(manager.local(videoId))

        resolveResult = ProgressiveStream(ResolvedAudioStream("https://x/v", 140, "audio/mp4", Long.MAX_VALUE, audio.size.toLong()), "TEST")
        manager.resumeTransientFailures()
        assertNotNull(awaitRow { it?.audioState == AudioState.SAVED })
    }

    @Test fun savedRowsWhoseBytesVanishedAreMarkedFailedOnStartup() = runBlocking {
        val manager = manager()
        manager.save(listOf(track))
        val saved = awaitRow { it?.audioState == AudioState.SAVED }!!
        stores.saved.removeResource(saved.cacheKey)
        assertNull(manager.local(videoId))

        // A cold start re-verifies every saved row against the bytes actually on disk.
        manager()
        assertNotNull(awaitRow { it?.audioState == AudioState.FAILED })
        assertEquals("Saved audio is missing. Save it again.", db.audioDao().get(videoId)!!.failure)
    }

    @Test fun parallelRangeDownloadAssemblesByteExactAudio() = runBlocking {
        // Above MIN_RANGE_BYTES the file is fetched in several Range requests and committed span by span.
        val big = ByteArray(1_500_000) { ((it * 31 + 7) % 251).toByte() }
        resolveResult = ProgressiveStream(ResolvedAudioStream("https://x/v", 140, "audio/mp4", Long.MAX_VALUE, big.size.toLong()), "TEST")
        upstream = DataSource.Factory { ByteArrayDataSource(big) }
        val manager = manager()
        assertEquals(1, manager.save(listOf(track)).queued)
        val saved = awaitRow { it?.audioState == AudioState.SAVED }
        assertNotNull("parallel download never finished", saved)

        upstream = DataSource.Factory { error("offline playback must not touch the network") }
        assertArrayEquals(big, cacheOnlyBytes(saved!!.cacheKey))
    }

    @Test fun interruptedDownloadsResumeIntoSavedRows() = runBlocking {
        // Simulate a killed process: bytes already written, row left mid-flight, new manager instance.
        val latch = CountDownLatch(1)
        upstream = DataSource.Factory { LatchedDataSource(latch, audio) }
        val firstScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        manager(firstScope).save(listOf(track))
        awaitRow { it?.audioState == AudioState.DOWNLOADING }
        firstScope.cancel()
        db.audioDao().resetInterrupted()
        assertEquals(AudioState.QUEUED, db.audioDao().get(videoId)!!.audioState)

        upstream = DataSource.Factory { ByteArrayDataSource(audio) }
        val second = manager()
        latch.countDown()
        assertNotNull(awaitRow { it?.audioState == AudioState.SAVED })
        assertNotNull(second.local(videoId))
    }

    @Test fun removeCancelsInFlightDownloadImmediatelyWithoutResurrection() = runBlocking {
        val latch = CountDownLatch(1)
        upstream = DataSource.Factory { LatchedDataSource(latch, audio) }
        val manager = manager()
        manager.save(listOf(track))
        assertNotNull(awaitRow { it?.audioState == AudioState.DOWNLOADING })

        manager.remove(videoId)
        assertTrue("row must be deleted promptly while download is blocked", awaitDeleted(timeout = 2_000))
        assertNull("progress must be cleared on remove()", manager.progress.value[videoId])

        latch.countDown()
        delay(200)
        assertNull("cancelled download must never resurrect", db.audioDao().get(videoId))
        assertNull(manager.local(videoId))
    }

    @Test fun switchingWifiOnlyOffOnMeteredNetworkUnblocksQueuedDownload() = runBlocking {
        val connectivity = app.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val shadow = shadowOf(connectivity)
        val mobileInfo = ShadowNetworkInfo.newInstance(
            NetworkInfo.DetailedState.CONNECTED,
            ConnectivityManager.TYPE_MOBILE, 0, true, true,
        )
        shadow.addNetwork(ShadowNetwork.newInstance(ConnectivityManager.TYPE_MOBILE), mobileInfo)
        shadow.setActiveNetworkInfo(mobileInfo)
        shadow.setDefaultNetworkActive(true)

        settings.setWifiOnlyDownloads(true)
        val manager = manager()
        manager.save(listOf(track))
        val held = awaitRow { it?.audioState == AudioState.QUEUED && it.failure != null }
        assertNotNull("mobile network should hold download while wifiOnly=true", held)

        settings.setWifiOnlyDownloads(false)
        assertNotNull(awaitRow { it?.audioState == AudioState.SAVED })
        assertNotNull(manager.local(videoId))
    }

    // ---- Network switches and cancellation latency ---------------------------------------------------

    private val otherId = "abcdefghijk"
    private val thirdId = "zyxwvutsrqp"

    private fun connectivity() = app.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager

    private fun makeActive(type: Int, netId: Int): Network {
        val shadow = shadowOf(connectivity())
        val info = ShadowNetworkInfo.newInstance(NetworkInfo.DetailedState.CONNECTED, type, 0, true, true)
        val network = ShadowNetwork.newInstance(netId)
        shadow.addNetwork(network, info)
        shadow.setActiveNetworkInfo(info)
        shadow.setDefaultNetworkActive(true)
        return network
    }

    private fun capabilities(unmetered: Boolean): NetworkCapabilities {
        val caps = ShadowNetworkCapabilities.newInstance()
        val shadow = shadowOf(caps)
        shadow.addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
        if (unmetered) shadow.addCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
        return caps
    }

    private fun defaultCallback(): ConnectivityManager.NetworkCallback = shadowOf(connectivity()).networkCallbacks.first()

    private suspend fun awaitRowFor(id: String, timeout: Long = 30_000, predicate: (AudioFileRecord?) -> Boolean): AudioFileRecord? {
        val deadline = System.currentTimeMillis() + timeout
        while (System.currentTimeMillis() < deadline) {
            val row = db.audioDao().get(id)
            if (predicate(row)) return row
            delay(25)
        }
        return null
    }

    private fun trackFor(id: String) = Track(id, "Title $id", "Artist")

    private fun streamFor(id: String) =
        ProgressiveStream(ResolvedAudioStream("https://x/v-$id", 140, "audio/mp4", Long.MAX_VALUE, audio.size.toLong()), "TEST")

    /** Blocks inside [open] (interruptibly) for URIs ending in [stalledId] until [release] is counted down. */
    private class StallingDataSource(private val stalledId: String, private val opened: CountDownLatch, private val release: CountDownLatch,
        bytes: ByteArray) : BaseDataSource(false) {
        private val delegate = ByteArrayDataSource(bytes)
        override fun open(dataSpec: DataSpec): Long {
            if (dataSpec.uri.toString().endsWith(stalledId)) { opened.countDown(); release.await() }
            return delegate.open(dataSpec)
        }
        override fun read(buffer: ByteArray, offset: Int, length: Int) = delegate.read(buffer, offset, length)
        override fun getUri() = delegate.uri
        override fun close() = delegate.close()
    }

    private fun switchedManager(): OfflineManager = OfflineManager(app, db.audioDao(), db.trackDao(), stores, settings,
        resolve = { id -> streamFor(id) }, network = dynamicFactory, http = OkHttpClient(), scope = scope)

    @Test fun wifiOnlyDownloadResumesFromNetworkCallbacksWithoutWaitingForThePoll() = runBlocking {
        makeActive(ConnectivityManager.TYPE_MOBILE, 100)
        settings.setWifiOnlyDownloads(true)
        val manager = manager()
        manager.save(listOf(track))
        assertNotNull("mobile network should hold the download", awaitRow { it?.audioState == AudioState.QUEUED && it.failure != null })

        val wifi = makeActive(ConnectivityManager.TYPE_WIFI, 101)
        val callback = defaultCallback()
        callback.onAvailable(wifi)
        callback.onCapabilitiesChanged(wifi, capabilities(unmetered = true))
        assertNotNull("resume must be event-driven, not the 15 s poll", awaitRow(timeout = 5_000) { it?.audioState == AudioState.SAVED })
    }

    @Test fun resumesWhenTheNetworkStillLooksMeteredAtOnAvailableAndCapabilitiesFollow() = runBlocking {
        makeActive(ConnectivityManager.TYPE_MOBILE, 100)
        settings.setWifiOnlyDownloads(true)
        val manager = manager()
        manager.save(listOf(track))
        assertNotNull(awaitRow { it?.audioState == AudioState.QUEUED && it.failure != null })

        val wifi = ShadowNetwork.newInstance(101)
        val callback = defaultCallback()
        callback.onAvailable(wifi)
        delay(200)
        assertEquals("still metered: must stay held", AudioState.QUEUED, db.audioDao().get(videoId)!!.audioState)
        makeActive(ConnectivityManager.TYPE_WIFI, 101)
        callback.onCapabilitiesChanged(wifi, capabilities(unmetered = true))
        assertNotNull("capabilities change must wake the held download", awaitRow(timeout = 5_000) { it?.audioState == AudioState.SAVED })
    }

    @Test fun activeDownloadOnMobileRequeuesAndFinishesAfterSwitchingToWifi() = runBlocking {
        makeActive(ConnectivityManager.TYPE_MOBILE, 100)
        val firstOpen = CountDownLatch(1)
        val stallFirst = java.util.concurrent.atomic.AtomicBoolean(true)
        val never = CountDownLatch(1)
        upstream = DataSource.Factory {
            if (stallFirst.compareAndSet(true, false)) StallingDataSource(videoId, firstOpen, never, audio) else ByteArrayDataSource(audio)
        }
        val manager = switchedManager()
        manager.save(listOf(track))
        assertNotNull(awaitRow { it?.audioState == AudioState.DOWNLOADING })
        assertTrue("the first attempt must reach the network source", firstOpen.await(5, java.util.concurrent.TimeUnit.SECONDS))

        val observed = mutableSetOf<AudioState>()
        val watcher = scope.launch { while (true) { db.audioDao().get(videoId)?.let { observed += it.audioState }; delay(10) } }
        val wifi = makeActive(ConnectivityManager.TYPE_WIFI, 101)
        val callback = defaultCallback()
        callback.onAvailable(wifi)
        callback.onCapabilitiesChanged(wifi, capabilities(unmetered = true))
        assertNotNull("the download must complete on the new network", awaitRow(timeout = 10_000) { it?.audioState == AudioState.SAVED })
        watcher.cancel()
        assertFalse("the switch must never surface as a failure: $observed", AudioState.FAILED in observed)
    }

    private fun stalledSetup(): Triple<OfflineManager, CountDownLatch, CountDownLatch> {
        val opened = CountDownLatch(1)
        val release = CountDownLatch(1)
        upstream = DataSource.Factory { StallingDataSource(videoId, opened, release, audio) }
        return Triple(switchedManager(), opened, release)
    }

    @Test fun removeWhileResolvingFreesTheWorkerPromptly() = runBlocking {
        val resolving = CountDownLatch(1)
        val manager = OfflineManager(app, db.audioDao(), db.trackDao(), stores, settings,
            resolve = { id -> if (id == videoId) { resolving.countDown(); kotlinx.coroutines.awaitCancellation() } else streamFor(id) },
            network = dynamicFactory, http = OkHttpClient(), scope = scope)
        manager.save(listOf(track, trackFor(otherId)))
        assertTrue(resolving.await(5, java.util.concurrent.TimeUnit.SECONDS))
        val started = System.currentTimeMillis()
        manager.remove(videoId)
        assertTrue("row must disappear promptly", awaitDeleted(timeout = 1_000))
        assertNotNull("the next queued download must start right away", awaitRowFor(otherId, 3_000) { it?.audioState == AudioState.SAVED })
        assertTrue(System.currentTimeMillis() - started < 3_500)
    }

    @Test fun removeWhileWritingFreesTheWorkerPromptly() = runBlocking {
        val (manager, opened, release) = stalledSetup()
        manager.save(listOf(track, trackFor(otherId)))
        assertTrue(opened.await(5, java.util.concurrent.TimeUnit.SECONDS))
        val started = System.currentTimeMillis()
        manager.remove(videoId)
        assertTrue("row must be deleted within 1 s", awaitDeleted(timeout = 1_000))
        assertNotNull("the next queued download must start right away", awaitRowFor(otherId, 3_000) { it?.audioState == AudioState.SAVED })
        assertTrue(System.currentTimeMillis() - started < 3_500)
        release.countDown()
    }

    @Test fun cancelAllWhileResolvingFreesTheWorker() = runBlocking {
        val resolving = CountDownLatch(1)
        val manager = OfflineManager(app, db.audioDao(), db.trackDao(), stores, settings,
            resolve = { id -> if (id == videoId) { resolving.countDown(); kotlinx.coroutines.awaitCancellation() } else streamFor(id) },
            network = dynamicFactory, http = OkHttpClient(), scope = scope)
        manager.save(listOf(track, trackFor(otherId)))
        assertTrue(resolving.await(5, java.util.concurrent.TimeUnit.SECONDS))
        manager.cancelAll()
        assertTrue("both rows must be gone within 1 s", awaitDeleted(timeout = 1_000))
        assertNull(db.audioDao().get(otherId))
        manager.save(listOf(trackFor(thirdId)))
        assertNotNull("a new save must start immediately after cancelAll", awaitRowFor(thirdId, 3_000) { it?.audioState == AudioState.SAVED })
    }

    @Test fun cancelAllWhileWritingFreesTheWorker() = runBlocking {
        val (manager, opened, release) = stalledSetup()
        manager.save(listOf(track, trackFor(otherId)))
        assertTrue(opened.await(5, java.util.concurrent.TimeUnit.SECONDS))
        manager.cancelAll()
        assertTrue("rows must be deleted within 1 s", awaitDeleted(timeout = 1_000))
        manager.save(listOf(trackFor(thirdId)))
        assertNotNull("a new save must start immediately after cancelAll", awaitRowFor(thirdId, 3_000) { it?.audioState == AudioState.SAVED })
        assertNull(db.audioDao().get(otherId))
        release.countDown()
    }

    /** Real sockets: the first request for [stallPath] sends headers and 100 bytes, then holds the connection open for an hour. */
    private class SocketServer(private val body: ByteArray, private val stallPath: String) : AutoCloseable {
        val stalled = CountDownLatch(1)
        private val stallNext = java.util.concurrent.atomic.AtomicBoolean(true)
        private val server = okhttp3.mockwebserver.MockWebServer().also { mock ->
            mock.dispatcher = object : okhttp3.mockwebserver.Dispatcher() {
                override fun dispatch(request: okhttp3.mockwebserver.RecordedRequest): okhttp3.mockwebserver.MockResponse {
                    val range = request.getHeader("Range")?.removePrefix("bytes=")?.split('-')
                    val from = range?.getOrNull(0)?.toLongOrNull() ?: 0L
                    val to = range?.getOrNull(1)?.toLongOrNull() ?: (body.size - 1L)
                    val slice = body.copyOfRange(from.toInt(), (to + 1).toInt().coerceAtMost(body.size))
                    val response = okhttp3.mockwebserver.MockResponse().setResponseCode(if (range != null) 206 else 200)
                        .setBody(okio.Buffer().write(slice))
                    if (range != null) response.setHeader("Content-Range", "bytes $from-${from + slice.size - 1}/${body.size}")
                    if (request.path.orEmpty().endsWith(stallPath) && stallNext.compareAndSet(true, false)) {
                        response.throttleBody(100, 1, java.util.concurrent.TimeUnit.HOURS)
                        stalled.countDown()
                    }
                    return response
                }
            }
            mock.start()
        }
        fun url(path: String): String = server.url("/$path").toString()
        override fun close() { runCatching { server.shutdown() } }
    }

    private fun socketManager(server: SocketServer): OfflineManager {
        val client = OkHttpClient.Builder().readTimeout(60, java.util.concurrent.TimeUnit.SECONDS).build()
        return OfflineManager(app, db.audioDao(), db.trackDao(), stores, settings,
            resolve = { id -> ProgressiveStream(ResolvedAudioStream(server.url(id), 140, "audio/mp4", Long.MAX_VALUE, audio.size.toLong()), "TEST") },
            network = cord.kasane.music.playback.OkHttpMediaDataSource.Factory(client), http = client, scope = scope)
    }

    @Test fun aStalledSocketReadIsAbortedAndRetriedAfterSwitchingToWifi() = runBlocking {
        makeActive(ConnectivityManager.TYPE_MOBILE, 100)
        SocketServer(audio, videoId).use { server ->
            val manager = socketManager(server)
            manager.save(listOf(track))
            assertTrue("the stalled request must reach the server", server.stalled.await(10, java.util.concurrent.TimeUnit.SECONDS))
            delay(400)
            val wifi = makeActive(ConnectivityManager.TYPE_WIFI, 101)
            val callback = defaultCallback()
            callback.onAvailable(wifi)
            callback.onCapabilitiesChanged(wifi, capabilities(unmetered = true))
            assertNotNull("a stalled mobile socket must not outlive the switch", awaitRow(timeout = 10_000) { it?.audioState == AudioState.SAVED })
        }
    }

    @Test fun removeAbortsAStalledSocketReadAndTheNextDownloadStarts() = runBlocking {
        SocketServer(audio, videoId).use { server ->
            val manager = socketManager(server)
            manager.save(listOf(track, trackFor(otherId)))
            assertTrue(server.stalled.await(10, java.util.concurrent.TimeUnit.SECONDS))
            delay(400)
            val started = System.currentTimeMillis()
            manager.remove(videoId)
            assertTrue("row must be deleted within 1 s", awaitDeleted(timeout = 1_000))
            assertNotNull("the next download must not wait for the socket timeout", awaitRowFor(otherId, 3_000) { it?.audioState == AudioState.SAVED })
            assertTrue(System.currentTimeMillis() - started < 3_500)
        }
    }
}

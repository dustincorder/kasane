package cord.kasane.music.offline

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.FileDataSource
import androidx.media3.datasource.HttpDataSource
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.CacheWriter
import androidx.media3.datasource.cache.ContentMetadata
import androidx.media3.datasource.cache.ContentMetadataMutations
import cord.kasane.music.data.TrackDao
import cord.kasane.music.model.Track
import cord.kasane.music.provider.PlaybackStream
import cord.kasane.music.provider.ProgressiveStream
import cord.kasane.music.provider.ResolvedAudioStream
import cord.kasane.music.provider.playbackFailure
import cord.kasane.music.settings.AppSettings
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

data class DownloadProgress(val bytes: Long, val total: Long) {
    val fraction: Float get() = if (total > 0) (bytes.toFloat() / total).coerceIn(0f, 1f) else 0f
}

data class StorageUsage(val savedBytes: Long = 0, val tempBytes: Long = 0, val tempLimitBytes: Long = 0, val savedCount: Int = 0,
    /** Streamed songs whose whole file is in the temporary cache: they replay offline but are not "saved". */
    val replayableCount: Int = 0)

data class SaveSummary(val queued: Int, val alreadySaved: Int, val rejected: Int, val blockedBy: String? = null)

/**
 * Owns the offline library: temporary-cache bookkeeping, explicit saves, and the single download queue.
 * Downloads run one at a time, survive process death (interrupted rows are re-queued and resume from the
 * bytes already written), and never log or persist signed stream URLs.
 */
@OptIn(UnstableApi::class)
class OfflineManager(
    context: Context,
    private val dao: AudioFileDao,
    private val trackDao: TrackDao,
    private val stores: AudioStores,
    private val settings: AppSettings,
    private val resolve: suspend (String) -> PlaybackStream,
    private val network: DataSource.Factory,
    private val http: OkHttpClient,
    private val scope: CoroutineScope,
    /** Called after a track is fully saved — e.g. to enrich metadata in the background. */
    private val onTrackSaved: suspend (String) -> Unit = {},
    private val recoverArtworkUrl: suspend (String) -> String? = { null },
) : OfflinePlayback {
    private val app = context.applicationContext
    private val trigger = Channel<Unit>(Channel.CONFLATED)
    private val mutableArtwork = MutableStateFlow<Map<String, String>>(emptyMap())
    val artwork = mutableArtwork.asStateFlow()
    private val mutableProgress = MutableStateFlow<Map<String, DownloadProgress>>(emptyMap())
    private val mutableUsage = MutableStateFlow(StorageUsage())
    @Volatile private var activeId: String? = null
    @Volatile private var activeJob: Job? = null
    private val activeAbort = java.util.concurrent.atomic.AtomicReference<(() -> Unit)?>(null)
    private val abortReason = java.util.concurrent.atomic.AtomicReference<String?>(null)
    private val cancelledIds = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
    private val stateMutex = Mutex()
    @Volatile private var currentNetwork: Network? = null
    @Volatile private var cachedHasNetwork: Boolean? = null
    /** Videos whose last failure was connectivity-related; retried automatically when a network appears. */
    private val transientFailures = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
    /** The transient set also lives on disk so a process restart does not lose the auto-resume promise. */
    private val transientPrefs = app.getSharedPreferences("offline_transient_failures", android.content.Context.MODE_PRIVATE)
    private fun persistTransient() {
        transientPrefs.edit().putStringSet("ids", transientFailures.toSet()).apply()
    }

    val progress: StateFlow<Map<String, DownloadProgress>> = mutableProgress.asStateFlow()
    val usage: StateFlow<StorageUsage> = mutableUsage.asStateFlow()
    val pinned: Flow<List<AudioFileRecord>> get() = dao.observePinned()
    val all: Flow<List<AudioFileRecord>> get() = dao.observeAll()

    /** One-shot snapshot of every audio row — for automix candidate assembly and audits. */
    suspend fun allRowsNow(): List<AudioFileRecord> = withContext(Dispatchers.IO) { dao.all() }

    override val offlineOnly: Boolean get() = settings.offlineOnly.value

    init {
        scope.launch(Dispatchers.IO) {
            // Covers map spans every row with local art — pinned and temp-cached alike:
            // cached music replays offline exactly like saved music, so its covers must too.
            dao.observeAll().collect { rows ->
                val images = rows.mapNotNull { row -> trackDao.getTrackById(row.videoId)?.thumbnailUri
                    ?.takeIf { it.startsWith("file:") }?.let { row.videoId to it } }.toMap()
                mutableArtwork.value = images
            }
        }
        transientFailures += transientPrefs.getStringSet("ids", emptySet()).orEmpty()
        scope.launch(Dispatchers.IO) { workerLoop() }
        scope.launch(Dispatchers.IO) {
            settings.offlineOnly.collect { offline ->
                if (!offline) for (row in dao.all()) {
                    if (settings.offlineOnly.value) break
                    // Saved rows carry complete=true; temp rows never do — their replayability is the
                    // actual span coverage, the same measure clearTemporaryCache/usage accounting uses.
                    val replayable = row.complete || OfflinePolicy.playableFromCache(row.cacheKey, row.contentLength,
                        stores.temp.getCachedBytes(row.cacheKey.ifEmpty { "-" }, 0, row.contentLength.coerceAtLeast(0)))
                    if (!replayable) continue
                    val track = trackDao.getTrackById(row.videoId) ?: continue
                    val uri = track.thumbnailUri
                    if (uri != null && uri.contains("-hq-")) continue
                    val sourceFile = File(app.filesDir, "offline-artwork/${row.videoId}.source")
                    val url = uri?.takeIf { it.startsWith("https://") }
                        ?: sourceFile.takeIf { it.isFile }?.readText()
                        ?: runCatching { recoverArtworkUrl(row.videoId) }.getOrNull()
                    if (url != null) saveArtworkFrom(row.videoId, url)
                    delay(150)
                }
            }
        }
        scope.launch {
            combine(settings.offlineOnly, settings.wifiOnlyDownloads) { a, b -> a to b }.drop(1).collect {
                val blocked = OfflinePolicy.blockReason(offlineOnly, settings.wifiOnlyDownloads.value, isMetered(), hasNetwork()) != null
                if (blocked && activeJob?.isActive == true) {
                    abortReason.set("requeue")
                    activeAbort.get()?.invoke()
                    activeJob?.cancel()
                } else if (!blocked) {
                    scope.launch(Dispatchers.IO) { resumeTransientFailures() }
                }
                trigger.trySend(Unit)
            }
        }
        scope.launch { settings.cacheLimitMb.drop(1).collect { withContext(Dispatchers.IO) { stores.evictor.trim(stores.temp) }; refreshUsage() } }
        runCatching {
            val cm = app.getSystemService(ConnectivityManager::class.java)
            currentNetwork = cm.activeNetwork
            cm.registerDefaultNetworkCallback(object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) {
                    val switched = currentNetwork != null && currentNetwork != network
                    currentNetwork = network
                    cachedHasNetwork = true
                    if (switched) {
                        http.connectionPool.evictAll()
                        if (activeJob?.isActive == true) {
                            abortReason.set("requeue")
                            activeAbort.get()?.invoke()
                            activeJob?.cancel()
                        }
                    }
                    scope.launch(Dispatchers.IO) { resumeTransientFailures() }
                    trigger.trySend(Unit)
                }

                override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) {
                    currentNetwork = network
                    if (caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)) {
                        cachedHasNetwork = true
                    }
                    val metered = isMetered()
                    val blocked = OfflinePolicy.blockReason(offlineOnly, settings.wifiOnlyDownloads.value, metered, hasNetwork()) != null
                    if (blocked && activeJob?.isActive == true) {
                        abortReason.set("requeue")
                        activeAbort.get()?.invoke()
                        activeJob?.cancel()
                    } else if (!blocked) {
                        scope.launch(Dispatchers.IO) { resumeTransientFailures() }
                    }
                    trigger.trySend(Unit)
                }

                override fun onLost(network: Network) {
                    if (currentNetwork == network) {
                        currentNetwork = null
                        cachedHasNetwork = false
                        if (activeJob?.isActive == true) {
                            abortReason.set("requeue")
                            activeAbort.get()?.invoke()
                            activeJob?.cancel()
                        }
                    }
                    trigger.trySend(Unit)
                }
            })
        }
    }

    // ---- Playback integration -------------------------------------------------------------------------

    override suspend fun local(videoId: String): LocalAudio? = withContext(Dispatchers.IO) {
        val row = dao.get(videoId) ?: return@withContext null
        if (row.cacheKey.isEmpty() || row.contentLength <= 0) return@withContext null
        val inSaved = stores.saved.getCachedBytes(row.cacheKey, 0, row.contentLength)
        val inTemp = if (inSaved >= row.contentLength) 0 else stores.temp.getCachedBytes(row.cacheKey, 0, row.contentLength)
        if (!OfflinePolicy.playableFromCache(row.cacheKey, row.contentLength, maxOf(inSaved, inTemp))) return@withContext null
        dao.touch(videoId, System.currentTimeMillis())
        LocalAudio(row.cacheKey, row.mimeType)
    }

    override fun resolved(videoId: String, audio: ResolvedAudioStream) {
        if (!settings.cacheEnabled.value) return
        scope.launch(Dispatchers.IO) {
            val old = dao.get(videoId)
            if (old?.pinned == true) return@launch
            val now = System.currentTimeMillis()
            dao.upsert(AudioFileRecord(videoId, OfflinePolicy.cacheKey(videoId, audio.itag), audio.itag, audio.mimeType,
                audio.contentLength, AudioState.CACHED.key, false, 0, null, false, now, now))
        }
    }

    override fun playbackFactory(network: DataSource.Factory) = stores.playbackFactory(network)
    override fun cacheOnlyFactory() = stores.cacheOnlyFactory()

    // ---- Library actions ------------------------------------------------------------------------------

    suspend fun save(tracks: List<Track>): SaveSummary = withContext(Dispatchers.IO) {
        var queued = 0; var already = 0; var rejected = 0
        val now = System.currentTimeMillis()
        for (track in tracks.distinctBy { it.id }) {
            if (!OfflinePolicy.canRequestSave(track)) { rejected++; continue }
            cancelledIds.remove(track.id)
            val existing = dao.get(track.id)
            if (existing?.pinned == true && existing.audioState != AudioState.FAILED) { already++; continue }
            trackDao.insertTrack(track)
            dao.upsert((existing ?: AudioFileRecord(track.id, "", 0, "", 0, AudioState.QUEUED.key, true, 0, null, false, now, now))
                .copy(pinned = true, state = AudioState.QUEUED.key, failure = null, updatedAt = now))
            queued++
        }
        trigger.trySend(Unit)
        SaveSummary(queued, already, rejected, OfflinePolicy.blockReason(offlineOnly, settings.wifiOnlyDownloads.value, isMetered()))
    }

    fun retry(videoId: String) { scope.launch(Dispatchers.IO) {
        cancelledIds.remove(videoId)
        dao.get(videoId)?.let { dao.upsert(it.copy(state = AudioState.QUEUED.key, failure = null, updatedAt = System.currentTimeMillis())) }
        trigger.trySend(Unit)
    } }

    /** Cancel an active or queued download, or remove saved audio. Partial and complete bytes are deleted. */
    fun remove(videoId: String) {
        cancelledIds.add(videoId)
        mutableProgress.value = mutableProgress.value - videoId
        scope.launch(Dispatchers.IO) {
            val row = stateMutex.withLock {
                cancelledIds.add(videoId)
                mutableProgress.value = mutableProgress.value - videoId
                if (transientFailures.remove(videoId)) persistTransient()
                val existing = dao.get(videoId)
                dao.delete(videoId)
                existing
            }
            if (activeId == videoId) {
                abortReason.set("cancel")
                activeAbort.get()?.invoke()
                activeJob?.cancelAndJoin()
            }
            if (row != null && row.cacheKey.isNotEmpty()) runCatching { stores.saved.removeResource(row.cacheKey) }
            deleteArtworkFiles(videoId)
            refreshUsage()
        }
    }

    fun cancelAll() { scope.launch(Dispatchers.IO) {
        val activeRows = stateMutex.withLock {
            val rows = dao.observePinnedSnapshot().filter {
                it.audioState in setOf(AudioState.QUEUED, AudioState.DOWNLOADING)
            }
            rows.forEach { r ->
                cancelledIds.add(r.videoId)
                mutableProgress.value = mutableProgress.value - r.videoId
                transientFailures.remove(r.videoId)
                dao.delete(r.videoId)
            }
            if (rows.isNotEmpty()) persistTransient()
            rows
        }
        if (activeRows.isEmpty() && activeJob?.isActive != true) return@launch
        abortReason.set("cancel")
        activeAbort.get()?.invoke()
        activeJob?.cancelAndJoin()
        activeRows.forEach { r ->
            if (r.cacheKey.isNotEmpty()) runCatching { stores.saved.removeResource(r.cacheKey) }
            deleteArtworkFiles(r.videoId)
        }
        refreshUsage()
    } }

    /** Deletes only the temporary cache. Saved music is a separate store and is never touched here. */
    fun clearTemporaryCache() { scope.launch(Dispatchers.IO) {
        val cache = stores.temp
        cache.keys.toList().forEach { runCatching { cache.removeResource(it) } }
        dao.unpinnedIds().forEach(::deleteArtworkFiles)
        dao.deleteUnpinned()
        refreshUsage()
    } }

    fun locationApplied(selected: cord.kasane.music.settings.StorageLocation): Boolean = stores.locationApplied(selected)

    fun refreshUsage() { scope.launch(Dispatchers.IO) {
        val replayable = dao.unpinnedRecords().count { r ->
            OfflinePolicy.playableFromCache(r.cacheKey, r.contentLength, stores.temp.getCachedBytes(r.cacheKey.ifEmpty { "-" }, 0, r.contentLength.coerceAtLeast(0)))
        }
        mutableUsage.value = StorageUsage(stores.saved.cacheSpace, stores.temp.cacheSpace,
            settings.cacheLimitMb.value * 1024L * 1024L, dao.pinnedCount(), replayable)
    } }

    // ---- Download queue -------------------------------------------------------------------------------

    private suspend fun workerLoop() {
        dao.resetInterrupted()
        verifySaved()
        refreshUsage()
        // Transient markers survived the restart only as ids; re-arm them when the network is already up.
        if (hasNetwork()) resumeTransientFailures()
        while (scope.isActive) {
            if (transientFailures.isNotEmpty() && hasNetwork() &&
                OfflinePolicy.blockReason(offlineOnly, settings.wifiOnlyDownloads.value, isMetered(), true) == null) {
                resumeTransientFailures()
            }
            val next = dao.nextQueued()
            if (next == null) { trigger.receive(); continue }
            if (next.videoId in cancelledIds) {
                dao.delete(next.videoId)
                continue
            }
            val block = OfflinePolicy.blockReason(offlineOnly, settings.wifiOnlyDownloads.value, isMetered(), hasNetwork())
            if (block != null) {
                if (next.failure != block) dao.upsert(next.copy(failure = block))
                withTimeoutOrNull(DownloadPlan.BLOCK_RECHECK_MS) { trigger.receive() }
                continue
            }
            abortReason.set(null)
            activeId = next.videoId
            val started = next.copy(state = AudioState.DOWNLOADING.key, failure = null, updatedAt = System.currentTimeMillis())
            if (!upsertIfActive(started)) {
                dao.delete(next.videoId)
                continue
            }
            val job = scope.launch(Dispatchers.IO) { download(started) }
            activeJob = job
            job.join()
            val reason = abortReason.getAndSet(null)
            activeId = null; activeJob = null; activeAbort.set(null)
            if (reason == "requeue") {
                stateMutex.withLock {
                    if (next.videoId !in cancelledIds) {
                        dao.get(next.videoId)?.let { cur ->
                            if (cur.pinned && cur.audioState == AudioState.DOWNLOADING) {
                                val b = OfflinePolicy.blockReason(offlineOnly, settings.wifiOnlyDownloads.value, isMetered(), hasNetwork())
                                dao.upsert(cur.copy(state = AudioState.QUEUED.key, failure = b, updatedAt = System.currentTimeMillis()))
                            }
                        }
                    }
                }
            }
            refreshUsage()
        }
    }

    /** Saved rows whose bytes disappeared (storage cleared externally) must not claim to be available. */
    private suspend fun verifySaved() {
        dao.observePinnedSnapshot().filter { it.audioState == AudioState.SAVED }.forEach { row ->
            if (stores.saved.getCachedBytes(row.cacheKey, 0, row.contentLength) < row.contentLength)
                dao.upsert(row.copy(state = AudioState.FAILED.key, complete = false, failure = "Saved audio is missing. Save it again."))
        }
    }

    /** Re-queue pinned rows that stopped on a connectivity error; permanent failures stay failed. */
    internal suspend fun resumeTransientFailures() {
        if (transientFailures.isEmpty()) return
        var resumed = 0
        transientFailures.forEach { id ->
            dao.get(id)?.let {
                if (it.pinned && it.audioState == AudioState.FAILED) {
                    dao.upsert(it.copy(state = AudioState.QUEUED.key, failure = null, updatedAt = System.currentTimeMillis()))
                    resumed++
                }
            }
        }
        transientFailures.clear()
        persistTransient()
        if (resumed > 0) trigger.trySend(Unit)
    }

    private suspend fun download(start: AudioFileRecord) {
        val id = start.videoId
        var row = start
        for (attempt in 1..DownloadPlan.MAX_ATTEMPTS) {
            if (id in cancelledIds) return
            val stream = try { resolve(id) } catch (e: CancellationException) { throw e } catch (e: Exception) { playbackFailure(e) }
            if (id in cancelledIds || abortReason.get() == "requeue") return
            when (val eligible = StreamEligibility.eligibility(stream)) {
                is StreamEligibility.Eligibility.NotSavable -> {
                    if (!StreamEligibility.transient(stream) || attempt == DownloadPlan.MAX_ATTEMPTS)
                        return fail(row, eligible.reason, transient = StreamEligibility.transient(stream))
                    delay(1500L * attempt); continue
                }
                StreamEligibility.Eligibility.Direct -> Unit
            }
            val audio = (stream as ProgressiveStream).audio
            android.util.Log.i("KasanePlayback", "videoId=$id event=save_stream client=${(stream as ProgressiveStream).clientProfile} itag=${audio.itag} mime=${audio.mimeType} bytes=${audio.contentLength}")
            val key = OfflinePolicy.cacheKey(id, audio.itag)
            if (row.cacheKey.isNotEmpty() && row.cacheKey != key) runCatching { stores.saved.removeResource(row.cacheKey) }
            if (id in cancelledIds) return
            row = row.copy(cacheKey = key, itag = audio.itag, mimeType = audio.mimeType, contentLength = audio.contentLength,
                state = AudioState.DOWNLOADING.key, failure = null, updatedAt = System.currentTimeMillis())
            val initialProgress = DownloadProgress(stores.saved.getCachedBytes(key, 0, audio.contentLength), audio.contentLength)
            if (!upsertIfActive(row, initialProgress)) return
            var lastWrite = 0L
            val writeStart = System.currentTimeMillis()
            val error = try {
                write(audio, key) { done ->
                    if (id !in cancelledIds) {
                        mutableProgress.value = mutableProgress.value + (id to DownloadProgress(done, audio.contentLength))
                        val now = System.currentTimeMillis()
                        if (now - lastWrite > 1000) {
                            lastWrite = now
                            scope.launch(Dispatchers.IO) {
                                stateMutex.withLock {
                                    if (id !in cancelledIds) dao.updateProgress(id, done)
                                }
                            }
                        }
                    }
                }
                null
            } catch (e: CancellationException) { throw e } catch (e: Throwable) { e }
            if (id in cancelledIds || abortReason.get() == "requeue") return
            if (error == null) {
                val stored = stores.saved.getCachedBytes(key, 0, audio.contentLength)
                val declared = ContentMetadata.getContentLength(stores.saved.getContentMetadata(key))
                if (stored >= audio.contentLength && (declared < 0 || declared == audio.contentLength)) {
                    // Span-by-span commits never learn the file's end; publish it or cache-only reads run past it.
                    stores.saved.applyContentMetadataMutations(key,
                        ContentMetadataMutations.setContentLength(ContentMetadataMutations(), audio.contentLength))
                    android.util.Log.i("KasanePlayback", "videoId=$id event=save_done bytes=$stored ms=${System.currentTimeMillis() - writeStart}")
                    saveArtwork(id)
                    transientFailures -= id
                    persistTransient()
                    val savedRow = row.copy(state = AudioState.SAVED.key, complete = true, bytesDone = audio.contentLength,
                        failure = null, updatedAt = System.currentTimeMillis())
                    val persisted = stateMutex.withLock {
                        if (id in cancelledIds) false else {
                            dao.upsert(savedRow)
                            mutableProgress.value = mutableProgress.value - id
                            true
                        }
                    }
                    if (persisted) scope.launch(Dispatchers.IO) { runCatching { onTrackSaved(id) } }
                    return
                }
                return fail(row, "The download ended before the whole file was received. Try again.")
            }
            android.util.Log.w("KasanePlayback", "videoId=$id event=save_error attempt=$attempt error=${error.javaClass.simpleName}")
            val code = generateSequence<Throwable>(error) { it.cause }.filterIsInstance<HttpDataSource.InvalidResponseCodeException>().firstOrNull()?.responseCode
            // An expired signed URL (403/410) is fixed by resolving again; written spans are kept and reused.
            if (code != 403 && code != 410) delay(1500L * attempt)
            // A dropped connection is retried when a network appears; an HTTP answer or a cache
            // problem is a real failure. Written spans survive either way.
            if (attempt == DownloadPlan.MAX_ATTEMPTS) return fail(row,
                if (error is IOException) "The network connection failed. The download will resume when the connection is back." else "The download could not be completed.",
                transient = code == null && error is IOException && error !is androidx.media3.datasource.cache.Cache.CacheException)
        }
    }

    private suspend fun upsertIfActive(record: AudioFileRecord, progress: DownloadProgress? = null): Boolean =
        stateMutex.withLock {
            if (record.videoId in cancelledIds) false else {
                dao.upsert(record)
                if (progress != null) mutableProgress.value = mutableProgress.value + (record.videoId to progress)
                true
            }
        }

    private suspend fun fail(row: AudioFileRecord, reason: String, transient: Boolean = false) {
        android.util.Log.w("KasanePlayback", "videoId=${row.videoId} event=save_failed transient=$transient reason=${reason.take(120)}")
        stateMutex.withLock {
            if (row.videoId in cancelledIds) return
            if (transient) transientFailures += row.videoId else transientFailures -= row.videoId
            persistTransient()
            dao.upsert(row.copy(state = AudioState.FAILED.key, failure = reason, updatedAt = System.currentTimeMillis()))
            mutableProgress.value = mutableProgress.value - row.videoId
        }
    }

    private suspend fun write(audio: ResolvedAudioStream, key: String, onProgress: (Long) -> Unit) = suspendCancellableCoroutine<Unit> { cont ->
        val parts = DownloadPlan.chunks(audio.contentLength)
        if (parts.size == 1) {
            val source = stores.saveFactory(network).createDataSource()
            val spec = DataSpec.Builder().setUri(audio.url).setKey(key).build()
            val writer = CacheWriter(source, spec, null) { _, cached, _ -> onProgress(cached) }
            val thread = Thread({
                try { writer.cache(); if (cont.isActive) cont.resume(Unit) }
                catch (e: Throwable) { if (cont.isActive) cont.resumeWithException(e) }
            }, "kasane-save")
            val abort = {
                writer.cancel()
                runCatching { source.close() }
                thread.interrupt()
            }
            activeAbort.set(abort)
            cont.invokeOnCancellation { abort() }
            thread.start()
            return@suspendCancellableCoroutine
        }
        parallelWrite(audio, key, parts, onProgress, cont)
    }

    /**
     * A single googlevideo connection is often capped to a few dozen KB/s; each Range request gets its
     * own share. Ranges are fetched in parallel into a scratch file, then committed into the saved cache
     * one span at a time under a lock — concurrent writers on the same cache key corrupt spans.
     * Committed spans survive process death; an interrupted range is re-fetched on the next attempt.
     */
    private fun parallelWrite(audio: ResolvedAudioStream, key: String, parts: List<LongArray>,
        onProgress: (Long) -> Unit, cont: kotlinx.coroutines.CancellableContinuation<Unit>) {
        val scratch = try { File.createTempFile("kasane-save-", ".part", app.cacheDir) } catch (e: IOException) {
            cont.resumeWithException(e); return
        }
        try { RandomAccessFile(scratch, "rw").use { it.setLength(audio.contentLength) } }
        catch (e: IOException) { scratch.delete(); cont.resumeWithException(e); return }
        val remaining = java.util.concurrent.CountDownLatch(parts.size)
        val failure = java.util.concurrent.atomic.AtomicReference<Throwable>()
        val cancelled = java.util.concurrent.atomic.AtomicBoolean(false)
        val fetched = java.util.concurrent.atomic.AtomicLong(0)
        val commitLock = Any()
        val activeSources = java.util.concurrent.CopyOnWriteArrayList<DataSource>()
        val activeThreads = java.util.concurrent.CopyOnWriteArrayList<Thread>()
        val abort = {
            if (cancelled.compareAndSet(false, true)) {
                activeSources.forEach { runCatching { it.close() } }
                activeThreads.forEach { it.interrupt() }
            }
        }
        activeAbort.set(abort)
        cont.invokeOnCancellation { abort() }
        parts.forEach { (position, length) ->
            val t = Thread({
                try {
                    if (!cancelled.get() && stores.saved.getCachedBytes(key, position, length) < length) {
                        val got = fetchRange(audio, key, position, length, scratch, cancelled, activeSources) {
                            if (!cancelled.get()) onProgress(fetched.addAndGet(it))
                        }
                        if (!cancelled.get() && got == length) commitRange(key, position, length, scratch, commitLock)
                        else if (!cancelled.get()) throw IOException("Short read: $got of $length bytes at $position")
                    }
                } catch (e: Throwable) { if (failure.compareAndSet(null, e)) abort() }
                finally { remaining.countDown() }
            }, "kasane-save")
            activeThreads.add(t)
            t.start()
        }
        Thread({
            try { remaining.await() } catch (_: InterruptedException) { abort() }
            scratch.delete()
            if (cont.isActive) failure.get()?.let { cont.resumeWithException(it) } ?: cont.resume(Unit)
        }, "kasane-save-join").start()
    }

    private fun fetchRange(audio: ResolvedAudioStream, key: String, position: Long, length: Long,
        scratch: File, cancelled: java.util.concurrent.atomic.AtomicBoolean,
        activeSources: java.util.concurrent.CopyOnWriteArrayList<DataSource>, report: (Long) -> Unit): Long {
        if (cancelled.get()) return 0L
        val source = stores.tempReadFactory(network).createDataSource()
        activeSources.add(source)
        val out = RandomAccessFile(scratch, "rw").apply { seek(position) }
        val buffer = ByteArray(64 * 1024)
        var got = 0L
        try {
            source.open(DataSpec.Builder().setUri(audio.url).setKey(key).setPosition(position).setLength(length).build())
            while (!cancelled.get()) {
                val read = source.read(buffer, 0, buffer.size)
                if (read == androidx.media3.common.C.RESULT_END_OF_INPUT || cancelled.get()) break
                out.write(buffer, 0, read); got += read; report(read.toLong())
            }
        } finally {
            activeSources.remove(source)
            runCatching { source.close() }
            runCatching { out.close() }
        }
        return got
    }

    /** Commits one assembled range into the saved cache; serialized because cache keys are single-writer. */
    private fun commitRange(key: String, position: Long, length: Long, scratch: File, lock: Any) {
        synchronized(lock) {
            if (stores.saved.getCachedBytes(key, position, length) >= length) return
            val source = CacheDataSource.Factory().setCache(stores.saved)
                .setUpstreamDataSourceFactory(FileDataSource.Factory()).createDataSource()
            val spec = DataSpec.Builder().setUri(android.net.Uri.fromFile(scratch)).setKey(key)
                .setPosition(position).setLength(length).build()
            CacheWriter(source, spec, null, null).cache()
        }
    }

    /** Drops every offline-artwork artifact of a track: content files (any hash generation) and the source-url marker. */
    private fun deleteArtworkFiles(videoId: String) {
        val dir = File(app.filesDir, "offline-artwork")
        dir.listFiles()?.filter { it.name == "$videoId.source" || it.name.startsWith("$videoId-hq-") || it.name.startsWith("$videoId-") && it.extension == "img" || it.name == "$videoId.img" }
            ?.forEach { runCatching { it.delete() } }
    }

    private suspend fun saveArtwork(videoId: String) {
        val track = trackDao.getTrackById(videoId) ?: return
        val url = track.thumbnailUri?.takeIf { it.startsWith("https://") } ?: return
        saveArtworkFrom(videoId, url)
    }

    /** Downloads artwork for a saved track and repoints its thumbnail to the local file. */
    suspend fun saveArtworkFrom(videoId: String, url: String) {
        val track = trackDao.getTrackById(videoId) ?: return
        val dir = File(app.filesDir, "offline-artwork").apply { mkdirs() }
        try {
            val file = cord.kasane.music.provider.ArtworkDownload.saveCancellable(http, url, dir, videoId + "-hq") { bytes ->
                val options = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
                android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
                options.outWidth > 0 && options.outHeight > 0
            } ?: return
            File(dir, "$videoId.source").writeText(url)
            val uri = android.net.Uri.fromFile(file).toString()
            trackDao.insertTrack(track.copy(thumbnailUri = uri))
            mutableArtwork.value = mutableArtwork.value + (videoId to uri)
        } catch (e: CancellationException) { throw e } catch (_: Exception) {}
    }

    /** Link-level connectivity truth — airplane mode, wifi dead, no route. Cheap enough for
     *  boundary-critical paths: a null active network means any fetch can only fail. */
    fun networkUp(): Boolean = runCatching {
        app.getSystemService(ConnectivityManager::class.java)?.activeNetwork != null
    }.getOrDefault(true)

    private fun isMetered(): Boolean =
        runCatching { app.getSystemService(ConnectivityManager::class.java).isActiveNetworkMetered }.getOrDefault(false)

    /** No network means the worker waits instead of burning attempts on requests that cannot reach anywhere. */
    private fun hasNetwork(): Boolean = if (!networkUp()) false else cachedHasNetwork ?: true

    private suspend fun AudioFileDao.observePinnedSnapshot(): List<AudioFileRecord> = observePinned().first()

}

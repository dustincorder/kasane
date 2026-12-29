package cord.kasane.music.neural

import java.io.File
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient

class NeuralLibrary(
    root: File, client: OkHttpClient, private val scope: CoroutineScope,
    private val initDelayMs: Long = 0L,
    private val offline: () -> Boolean,
) : NeuralControl {
    private val store = NeuralModelStore(client, root)
    private val vadStore = NeuralModelStore(client, root, NeuralModelPack.FIRERED_VAD)
    private val setoStore = NeuralModelStore(client, root, NeuralModelPack.SETO_AUDIO)
    private val cache = File(root, "results")
    private val setoCache = File(root, "seto-results")
    private val results = ConcurrentHashMap<String, NeuralFeatures>()
    private val setoResults = ConcurrentHashMap<String, NeuralFeatures>()
    private val keys get() = results.keys
    private val setoKeys get() = setoResults.keys
    private val keyMemo = ConcurrentHashMap<String, String>()
    private val setoKeyMemo = ConcurrentHashMap<String, String>()
    private val lock = Mutex()
    private val vadLock = Mutex()
    private val setoLock = Mutex()
    @Volatile private var active: DiscogsEffNet? = null
    @Volatile private var activeVad: FireRedVad? = null
    @Volatile private var activeSeto: SetoAudio? = null
    private var idleReleaseJob: Job? = null
    private var vadIdleReleaseJob: Job? = null
    private var setoIdleReleaseJob: Job? = null
    override val state = MutableStateFlow(PackState())
    override val vadState = MutableStateFlow(PackState())
    override val setoState = MutableStateFlow(PackState())
    private val version = store.pack.version + ":mono22050-structure-v3"
    private val setoVersion = setoStore.pack.version + ":mono16k-logmel-v1"
    private fun key(id: String): String = keyMemo.getOrPut(id) {
        if (keyMemo.size > 8192) keyMemo.clear()
        "v3-" + MessageDigest.getInstance("SHA-256")
            .digest("$version:$id".toByteArray()).joinToString("") { (it.toInt() and 255).toString(16).padStart(2, '0') }
    }
    private fun setoKey(id: String): String = setoKeyMemo.getOrPut(id) {
        if (setoKeyMemo.size > 8192) setoKeyMemo.clear()
        "seto-v1-" + MessageDigest.getInstance("SHA-256")
            .digest("$setoVersion:$id".toByteArray()).joinToString("") { (it.toInt() and 255).toString(16).padStart(2, '0') }
    }

    init {
        command(initializing = true) {
            if (initDelayMs > 0L) delay(initDelayMs)
            cache.listFiles().orEmpty().sortedByDescending { it.lastModified() }.forEachIndexed { index, file ->
                val features = if (index < 4096 && System.currentTimeMillis() - file.lastModified() < 90L * 86400000 &&
                    file.name.startsWith("v3-") && file.extension == "json" && file.length() in 1..32768 &&
                    file.isFile
                ) runCatching { Json.decodeFromString<NeuralFeatures>(file.readText()) }.getOrNull() else null
                if (features?.embedding?.size == DiscogsEffNet.EMBEDDING_DIM) results[file.nameWithoutExtension] = features else file.delete()
            }
            if (store.isInstalled() && !store.verifyInstalled()) {
                store.setEnabled(false)
                error("Invalid weights")
            }
        }
        vadCommand(initializing = true) {
            if (initDelayMs > 0L) delay(initDelayMs)
            if (vadStore.isInstalled() && !vadStore.verifyInstalled()) {
                vadStore.setEnabled(false)
                error("Invalid FireRedVAD weights")
            }
        }
        setoCommand(initializing = true) {
            if (initDelayMs > 0L) delay(initDelayMs)
            setoCache.listFiles().orEmpty().sortedByDescending { it.lastModified() }.forEachIndexed { index, file ->
                val features = if (index < 4096 && System.currentTimeMillis() - file.lastModified() < 90L * 86400000 &&
                    file.name.startsWith("seto-v1-") && file.extension == "json" && file.length() in 1..32768 &&
                    file.isFile
                ) runCatching { Json.decodeFromString<NeuralFeatures>(file.readText()) }.getOrNull() else null
                if (features?.embedding?.size == SetoAudio.EMBEDDING_DIM) setoResults[file.nameWithoutExtension] = features else file.delete()
            }
            if (setoStore.isInstalled() && !setoStore.verifyInstalled()) {
                setoStore.setEnabled(false)
                error("Invalid Seto-Audio weights")
            }
        }
    }

    private fun command(initializing: Boolean = false, action: suspend () -> Unit) {
        // Publishing idle must also make the next command admissible immediately.
        state.update {
            if (it.busy && !initializing) return
            it.copy(busy = true, enabled = false, error = null)
        }
        idleReleaseJob?.cancel()
        active?.close()
        active = null
        scope.launch(Dispatchers.IO) {
            try {
                lock.withLock { action() }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                state.update { it.copy(error = "Could not update the pack. Check storage, connection and file integrity.") }
            } finally {
                state.update { it.copy(installed = store.isInstalled(), enabled = store.isEnabled(),
                    count = keys.size, busy = false, progress = null) }
            }
        }
    }

    override fun download() = command {
        check(!offline())
        store.download { done, total ->
            check(!offline())
            state.update { it.copy(progress = done.toFloat() / total) }
        }
    }

    override fun enable(value: Boolean) = command {
        if (value) check(store.verifyInstalled())
        store.setEnabled(value)
        check(store.isEnabled() == value)
    }

    override fun delete() = command {
        store.setEnabled(false)
        store.delete()
        keys.clear()
        keyMemo.clear()
        check(cache.deleteRecursively() && !store.isInstalled())
    }

    private fun vadCommand(initializing: Boolean = false, action: suspend () -> Unit) {
        vadState.update {
            if (it.busy && !initializing) return
            it.copy(busy = true, enabled = false, error = null)
        }
        vadIdleReleaseJob?.cancel()
        activeVad?.close()
        activeVad = null
        scope.launch(Dispatchers.IO) {
            try {
                vadLock.withLock { action() }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                vadState.update { it.copy(error = "Could not update FireRedVAD. Check storage, connection and file integrity.") }
            } finally {
                vadState.update {
                    it.copy(
                        installed = vadStore.isInstalled(),
                        enabled = vadStore.isEnabled(),
                        busy = false,
                        progress = null,
                    )
                }
            }
        }
    }

    override fun downloadVad() = vadCommand {
        check(!offline())
        vadStore.download { done, total ->
            check(!offline())
            vadState.update { it.copy(progress = done.toFloat() / total) }
        }
    }

    override fun enableVad(value: Boolean) = vadCommand {
        if (value) check(vadStore.verifyInstalled())
        vadStore.setEnabled(value)
        check(vadStore.isEnabled() == value)
    }

    override fun deleteVad() = vadCommand {
        vadStore.setEnabled(false)
        vadStore.delete()
        check(!vadStore.isInstalled())
    }

    override suspend fun detectVocals(pcm16k: FloatArray, offsetSec: Float): List<cord.kasane.music.analysis.VocalSection>? {
        if (!vadState.value.enabled || pcm16k.size < 400) return null
        return vadLock.withLock {
            if (!vadStore.isEnabled()) return@withLock null
            vadIdleReleaseJob?.cancel()
            val instance = activeVad ?: FireRedVad(vadStore).also { activeVad = it }
            val result = runCatching { instance.detectVocals(pcm16k, offsetSec) }.getOrNull()
            vadIdleReleaseJob = scope.launch(Dispatchers.IO) {
                delay(20_000)
                vadLock.withLock { activeVad?.releaseSession() }
            }
            result
        }
    }

    private fun setoCommand(initializing: Boolean = false, action: suspend () -> Unit) {
        setoState.update {
            if (it.busy && !initializing) return
            it.copy(busy = true, enabled = false, error = null)
        }
        setoIdleReleaseJob?.cancel()
        activeSeto?.close()
        activeSeto = null
        scope.launch(Dispatchers.IO) {
            try {
                setoLock.withLock { action() }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                setoState.update { it.copy(error = "Could not load Seto-Audio. Check local files and integrity.") }
            } finally {
                setoState.update {
                    it.copy(
                        installed = setoStore.isInstalled(),
                        enabled = setoStore.isEnabled(),
                        count = setoKeys.size,
                        busy = false,
                        progress = null,
                    )
                }
            }
        }
    }

    override fun downloadSeto() = setoCommand {
        check(!offline())
        setoStore.download { done, total ->
            check(!offline())
            setoState.update { it.copy(progress = done.toFloat() / total) }
        }
    }

    override fun enableSeto(value: Boolean) = setoCommand {
        if (value) check(setoStore.verifyInstalled())
        setoStore.setEnabled(value)
        check(setoStore.isEnabled() == value)
    }

    override fun deleteSeto() = setoCommand {
        setoStore.setEnabled(false)
        setoStore.delete()
        setoKeys.clear()
        setoKeyMemo.clear()
        check(setoCache.deleteRecursively() && !setoStore.isInstalled())
    }

    suspend fun analyzeSetoWindow(pcm16k: FloatArray): Pair<FloatArray, NeuralFeatures>? {
        if (!setoState.value.enabled || pcm16k.size < SetoAudio.N_FFT) return null
        return setoLock.withLock {
            if (!setoStore.isEnabled()) return@withLock null
            setoIdleReleaseJob?.cancel()
            val instance = activeSeto ?: SetoAudio(setoStore).also { activeSeto = it }
            val result = runCatching { instance.analyzeWindow(pcm16k) }.getOrNull()
            setoIdleReleaseJob = scope.launch(Dispatchers.IO) {
                delay(20_000)
                setoLock.withLock { activeSeto?.releaseSessions() }
            }
            result
        }
    }

    override suspend fun scoreMix(
        embOutroA: FloatArray,
        embIntroB: FloatArray,
        deltaBpmRatio: Float,
        keyCompatibility: Float,
        deltaEnergy: Float,
        vocalRiskA: Float,
        vocalRiskB: Float,
    ): SetoMixScore? {
        if (!setoState.value.enabled) return null
        return setoLock.withLock {
            if (!setoStore.isEnabled()) return@withLock null
            setoIdleReleaseJob?.cancel()
            val instance = activeSeto ?: SetoAudio(setoStore).also { activeSeto = it }
            val features = floatArrayOf(deltaBpmRatio, keyCompatibility, deltaEnergy, vocalRiskA, vocalRiskB)
            val result = runCatching { instance.scoreTransition(embOutroA, embIntroB, features) }.getOrNull()
            setoIdleReleaseJob = scope.launch(Dispatchers.IO) {
                delay(20_000)
                setoLock.withLock { activeSeto?.releaseSessions() }
            }
            result
        }
    }

    private fun needsEffnet(id: String) = state.value.enabled && key(id) !in keys

    private fun needsSeto(id: String) = setoState.value.enabled && setoKey(id) !in setoKeys

    override fun needs(id: String) = needsEffnet(id) || needsSeto(id)

    fun features(id: String): NeuralFeatures? {
        if (setoState.value.enabled) setoResults[setoKey(id)]?.let { return it }
        return if (state.value.enabled) results[key(id)] else null
    }

    // Called on the platform's minimum-priority analysis worker, never the audio thread.
    override suspend fun process(id: String, pcm: FloatArray) {
        val wantEffnet = needsEffnet(id)
        val wantSeto = needsSeto(id)
        if (!wantEffnet && !wantSeto) return
        val pcm16k = resample(pcm)

        if (wantSeto) {
            setoLock.withLock {
                if (!needsSeto(id)) return@withLock
                setoIdleReleaseJob?.cancel()
                val dispatcher = currentCoroutineContext()[kotlin.coroutines.ContinuationInterceptor] as CoroutineDispatcher
                val analyzer = activeSeto ?: SetoAudio(setoStore, dispatcher).also { activeSeto = it }
                try {
                    if (!needsSeto(id)) return@withLock
                    val (_, result) = analyzer.analyzeWindow(pcm16k)
                    if (!setoState.value.enabled) return@withLock
                    setoCache.mkdirs()
                    val name = setoKey(id)
                    val tmp = File(setoCache, "$name.part")
                    try {
                        tmp.writeText(Json.encodeToString(result))
                        check(tmp.renameTo(File(setoCache, "$name.json")))
                    } finally { tmp.delete() }
                    setoResults[name] = result
                    if (setoKeys.size > 4096) {
                        val oldest = setoCache.listFiles()?.minByOrNull { it.lastModified() }
                        if (oldest != null && oldest.delete()) setoKeys.remove(oldest.nameWithoutExtension)
                    }
                    setoState.update { it.copy(count = setoKeys.size, error = null) }
                    setoIdleReleaseJob = scope.launch(Dispatchers.IO) {
                        delay(20_000)
                        setoLock.withLock { activeSeto?.releaseSessions() }
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    analyzer.releaseSessions()
                    if (setoState.value.enabled) setoState.update { it.copy(error = "Seto-Audio analysis failed. Check local files.") }
                } catch (e: LinkageError) {
                    analyzer.close()
                    activeSeto = null
                    setoState.update { it.copy(enabled = false, error = "Runtime unavailable on this device.") }
                }
            }
        }

        if (!wantEffnet) return
        lock.withLock {
            if (!needsEffnet(id)) return@withLock
            idleReleaseJob?.cancel()
            val dispatcher = currentCoroutineContext()[kotlin.coroutines.ContinuationInterceptor] as CoroutineDispatcher
            val analyzer = active ?: DiscogsEffNet(store, dispatcher).also { active = it }
            try {
                if (!needsEffnet(id)) return@withLock
                val result = analyzer.analyzeExcerpts(pcm16k)
                if (!state.value.enabled) return@withLock
                cache.mkdirs()
                val name = key(id)
                val tmp = File(cache, "$name.part")
                try {
                    tmp.writeText(Json.encodeToString(result))
                    check(tmp.renameTo(File(cache, "$name.json")))
                } finally { tmp.delete() }
                results[name] = result
                if (keys.size > 4096) {
                    val oldest = cache.listFiles()?.minByOrNull { it.lastModified() }
                    if (oldest != null && oldest.delete()) keys.remove(oldest.nameWithoutExtension)
                }
                state.update { it.copy(count = keys.size, error = null) }
                idleReleaseJob = scope.launch(Dispatchers.IO) {
                    delay(20_000)
                    active?.releaseSessions()
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                analyzer.releaseSessions()
                if (state.value.enabled) state.update { it.copy(error = "Local analysis failed. Verify the pack or check storage.") }
            } catch (e: LinkageError) {
                analyzer.close()
                active = null
                state.update { it.copy(enabled = false, error = "Runtime unavailable on this device.") }
            }
        }
    }

    private fun resample(pcm: FloatArray): FloatArray {
        require(pcm.size == 22050 * 6 || pcm.size == 22050 * 9)
        return FloatArray(pcm.size / 441 * 320) { i ->
            val pos = i * 441
            val j = pos / 320
            pcm[j] + (pcm[j + 1] - pcm[j]) * (pos % 320) / 320f
        }
    }
}

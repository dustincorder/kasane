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
    private val offline: () -> Boolean,
) : NeuralControl {
    private val store = NeuralModelStore(client, root)
    private val cache = File(root, "results")
    private val results = ConcurrentHashMap<String, NeuralFeatures>()
    private val keys get() = results.keys
    private val keyMemo = ConcurrentHashMap<String, String>()
    private val lock = Mutex()
    @Volatile private var active: Musicnn? = null
    private var idleReleaseJob: Job? = null
    override val state = MutableStateFlow(PackState())
    private val version = store.pack.version + ":mono22050-structure-v2"
    private fun key(id: String): String = keyMemo.getOrPut(id) {
        if (keyMemo.size > 8192) keyMemo.clear()
        "v2-" + MessageDigest.getInstance("SHA-256")
            .digest("$version:$id".toByteArray()).joinToString("") { (it.toInt() and 255).toString(16).padStart(2, '0') }
    }

    init {
        command(initializing = true) {
            cache.listFiles().orEmpty().sortedByDescending { it.lastModified() }.forEachIndexed { index, file ->
                val features = if (index < 4096 && System.currentTimeMillis() - file.lastModified() < 90L * 86400000 &&
                    file.name.startsWith("v2-") && file.extension == "json" && file.length() in 1..16384 &&
                    file.isFile
                ) runCatching { Json.decodeFromString<NeuralFeatures>(file.readText()) }.getOrNull() else null
                if (features?.embedding?.size == 200) results[file.nameWithoutExtension] = features else file.delete()
            }
            if (store.isInstalled() && !store.verifyInstalled()) {
                store.setEnabled(false)
                error("Invalid weights")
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

    override fun needs(id: String) = state.value.enabled && key(id) !in keys

    fun features(id: String): NeuralFeatures? = if (state.value.enabled) results[key(id)] else null

    // Called on the platform's minimum-priority analysis worker, never the audio thread.
    override suspend fun process(id: String, pcm: FloatArray) = lock.withLock {
        if (!needs(id)) return@withLock
        idleReleaseJob?.cancel()
        val dispatcher = currentCoroutineContext()[kotlin.coroutines.ContinuationInterceptor] as CoroutineDispatcher
        val analyzer = active ?: Musicnn(store, dispatcher).also { active = it }
        try {
            if (!needs(id)) return@withLock
            val result = analyzer.analyzeExcerpts(resample(pcm))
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

    private fun resample(pcm: FloatArray): FloatArray {
        require(pcm.size == 22050 * 6 || pcm.size == 22050 * 9)
        return FloatArray(pcm.size / 441 * 320) { i ->
            val pos = i * 441
            val j = pos / 320
            pcm[j] + (pcm[j + 1] - pcm[j]) * (pos % 320) / 320f
        }
    }
}

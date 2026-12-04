package cord.kasane.music.analysis

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File

/**
 * File-backed [AnalysisCache] for JVM platforms (desktop settings dir, Android files dir):
 * one JSON index, entries keyed `v<algoVersion>:<trackId>`. Writes are atomic (tmp+rename),
 * LRU eviction by last-access timestamp down to [maxBytes] of serialized payload.
 */
class FileAnalysisCache(
    root: File,
    private val maxBytes: Long = 64L * 1024 * 1024,
    private val now: () -> Long = System::currentTimeMillis,
) : AnalysisCache {
    @Serializable
    private data class Entry(val analysis: TrackAnalysis, val bytes: Long, val accessedAt: Long)
    @Serializable
    private data class Index(val entries: Map<String, Entry> = emptyMap())

    private val file = File(root, "analysis/cache.json")
    private val json = Json { ignoreUnknownKeys = true }
    private var index: MutableMap<String, Entry> = runCatching {
        json.decodeFromString<Index>(file.readText()).entries.toMutableMap() }.getOrDefault(mutableMapOf())

    @Synchronized
    override fun get(trackId: String): TrackAnalysis? {
        val key = key(trackId)
        val e = index[key] ?: return null
        index[key] = e.copy(accessedAt = now())
        return e.analysis
    }

    @Synchronized
    override fun put(trackId: String, analysis: TrackAnalysis, bytes: Long) {
        index[key(trackId)] = Entry(analysis, bytes, now())
        // stale versions of the same track never survive a fresh write
        val stale = index.keys.filter { it.endsWith(":$trackId") && it != key(trackId) }
        stale.forEach { index.remove(it) }
        evict()
        save()
    }

    override val sizeBytes: Long get() = index.values.sumOf { it.bytes }

    private fun evict() {
        var total = sizeBytes
        if (total <= maxBytes) return
        val lru = index.entries.sortedBy { it.value.accessedAt }
        for ((k, e) in lru) {
            if (total <= maxBytes) break
            index.remove(k); total -= e.bytes
        }
    }

    private fun save() {
        file.parentFile?.mkdirs()
        val tmp = File(file.parentFile, file.name + ".tmp")
        tmp.writeText(json.encodeToString(Index.serializer(), Index(index)))
        if (!tmp.renameTo(file)) file.writeText(tmp.readText())
    }

    companion object {
        fun key(trackId: String) = "v${TrackAnalysis.ALGO_VERSION}:$trackId"
    }
}

package cord.kasane.desktop.library

import cord.kasane.music.analysis.AudioAnalyzer
import cord.kasane.music.analysis.AudioFeatures
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Cached offline audio features (spec §5): BPM/energy/loudness of saved tracks, computed
 * locally by decoding through ffmpeg — no network, no LLM. Results persist in
 * `analysis/features.json`; a background pass walks the saved store once per launch and
 * analyzes what's missing. Key/tonality/mood need a real DSP stack — deliberately out.
 */
class AudioFeatureStore(
    root: File,
    private val scope: CoroutineScope,
    private val ffmpeg: String = "ffmpeg",
    /** Decode hook swappable in tests; input file → mono float samples + rate. */
    private val decode: (File) -> Pair<FloatArray, Int>? = { file -> decodeWithFfmpeg(file, ffmpeg) },
) {
    @Serializable
    private data class Entry(val bpm: Double? = null, val energyDb: Double = Double.NaN,
        val peakDb: Double = Double.NaN, val loudnessDb: Double = Double.NaN, val bytes: Long = 0)

    @Serializable
    private data class FeatureMap(val entries: Map<String, Entry> = emptyMap())

    private val file = File(root, "analysis/features.json")
    private val json = Json { ignoreUnknownKeys = true }
    private val cache = runCatching {
        json.decodeFromString<FeatureMap>(file.readText()).entries }.getOrDefault(emptyMap()).toMutableMap()
    private val mutex = Mutex()
    private val _features = MutableStateFlow<Map<String, AudioFeatures>>(emptyMap())
    val features = _features.asStateFlow()

    init { publish() }

    private fun publish() {
        _features.value = cache.mapValues { AudioFeatures(it.value.bpm, it.value.energyDb, it.value.peakDb, it.value.loudnessDb) }
    }

    fun featuresFor(videoId: String): AudioFeatures? = _features.value[videoId]

    /** Analyze [file] for [videoId] unless already cached for the same byte length. */
    fun analyzeAsync(videoId: String, file: File) {
        val bytes = file.length()
        if (bytes <= 0) return
        if (cache[videoId]?.bytes == bytes) return
        scope.launch(Dispatchers.IO) {
            val decoded = runCatching { decode(file) }.getOrNull() ?: return@launch
            val f = AudioAnalyzer.analyze(decoded.first, decoded.second)
            mutex.withLock {
                cache[videoId] = Entry(f.bpm, f.energyDb, f.peakDb, f.loudnessDb, bytes)
                file.parentFile?.mkdirs()
                runCatching {
                    val tmp = File(file.parentFile, file.name + ".tmp")
                    tmp.writeText(json.encodeToString(FeatureMap.serializer(), FeatureMap(cache.toMap())))
                    if (!tmp.renameTo(file)) file.writeText(tmp.readText())
                }
            }
            publish()
        }
    }

    /** One background pass over the saved store: analyze everything not yet cached. */
    fun scanSaved(savedDir: File, tracks: Map<String, File>) {
        tracks.forEach { (videoId, file) -> analyzeAsync(videoId, file) }
    }

    companion object {
        /** ffmpeg → 22.05kHz mono float32 PCM on stdout; null when ffmpeg or the decode fails. */
        fun decodeWithFfmpeg(file: File, ffmpeg: String): Pair<FloatArray, Int>? {
            val rate = 22050
            val process = ProcessBuilder(ffmpeg, "-v", "error", "-i", file.absolutePath,
                "-vn", "-ac", "1", "-ar", rate.toString(), "-f", "f32le", "pipe:1")
                .redirectErrorStream(false).start()
            val bytes = process.inputStream.use { it.readBytes() }
            if (!process.waitFor().let { it == 0 } || bytes.isEmpty()) return null
            val count = bytes.size / 4
            val out = FloatArray(count)
            val buf = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
            for (i in 0 until count) out[i] = buf.getFloat()
            return out to rate
        }
    }
}

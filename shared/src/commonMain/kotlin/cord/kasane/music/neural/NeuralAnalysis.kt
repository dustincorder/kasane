package cord.kasane.music.neural

/** One downloadable file of a model pack, pinned by size and SHA-256 (computed from the official files at integration time). */
data class NeuralModelFile(val name: String, val url: String, val sizeBytes: Long, val sha256: String)

/**
 * An optional, user-downloaded set of pre-trained weights. Nothing here ships inside Kasane: the weights are fetched from the
 * official source after the user has seen size, version and license, verified by checksum, kept in the app's private data and
 * deletable. DSP analysis never depends on a pack.
 */
data class NeuralModelPack(
    val id: String, val title: String, val version: String,
    val license: String, val licenseUrl: String, val licenseNote: String,
    val files: List<NeuralModelFile>,
) {
    val totalBytes: Long get() = files.sumOf { it.sizeBytes }

    companion object {
        private const val BASE = "https://essentia.upf.edu/models"
        private fun file(path: String, size: Long, sha: String) = NeuralModelFile(path.substringAfterLast('/'), "$BASE/$path", size, sha)

        /** Essentia Discogs-EffNet (1280-d embeddings + 400 styles) with MTG-Jamendo Mood/Theme (56 classes), ONNX files. */
        val ESSENTIA_DISCOGS_EFFNET = NeuralModelPack(
            id = "essentia-discogs-effnet", title = "Discogs-EffNet + Mood/Theme (Essentia)", version = "discogs-effnet-1 / mtg-jamendo-moodtheme-1",
            license = "CC BY-NC-SA 4.0", licenseUrl = "https://creativecommons.org/licenses/by-nc-sa/4.0/",
            licenseNote = "Weights by the Music Technology Group, UPF (Discogs-EffNet 400 styles + MTG-Jamendo 56 moods/themes). Non-commercial, attribution, share-alike; separate from Kasane's GPL-3.0 code.",
            files = listOf(
                file("feature-extractors/discogs-effnet/discogs-effnet-bsdynamic-1.onnx", 18_027_718L, "a280825b334797cf677939db8cd5762c0392aedd0ca6415dbc1cd083f045e43c"),
                file("classification-heads/mtg_jamendo_moodtheme/mtg_jamendo_moodtheme-discogs-effnet-1.onnx", 2_739_322L, "7d6270acaa5f4bba4b115a0d6849aca05ed6bd153dcb6d9da4f6ab9f99ef10ff"),
            ))

        /** FireRedVAD AED (DFSMN ONNX, 16 kHz, [speech, singing, music]) for vocal detection in Automix. */
        val FIRERED_VAD = NeuralModelPack(
            id = "firered-vad-aed",
            title = "FireRedVAD AED (vocals & singing)",
            version = "fireredvad-aed-onnx-1",
            license = "Apache-2.0 / MIT",
            licenseUrl = "https://www.apache.org/licenses/LICENSE-2.0",
            licenseNote = "FireRedVAD AED weights from FireRedTeam/FireRedVAD (Apache 2.0) via eschmidbauer/fireredvad-onnx (MIT). Detects speech and singing vocals for Automix cues and ducking.",
            files = listOf(
                NeuralModelFile(
                    name = "fireredvad_aed.onnx",
                    url = "https://raw.githubusercontent.com/eschmidbauer/fireredvad-onnx/main/onnx_models/fireredvad_aed.onnx",
                    sizeBytes = 2_463_953L,
                    sha256 = "b77aaf7ef1c719f1ef94cb0a2a686e63c7689cba2e54f5b14b0e4f5ed96cd976",
                ),
                NeuralModelFile(
                    name = "cmvn.ark",
                    url = "https://raw.githubusercontent.com/eschmidbauer/fireredvad-onnx/main/onnx_models/cmvn.ark",
                    sizeBytes = 1_311L,
                    sha256 = "c87f6f13edf0f0ec7535ddfc9cc3387d9268cb234b70182d566c5e2edf3ca473",
                ),
            ),
        )
    }
}

/** What a neural pass adds to a track. Each value is optional: a missing head is "unknown", never a guess. */
@kotlinx.serialization.Serializable
data class NeuralFeatures(
    val valence: Float? = null, val arousal: Float? = null,
    val happy: Float? = null, val sad: Float? = null, val relaxed: Float? = null, val aggressive: Float? = null,
    val danceable: Float? = null, val embedding: FloatArray? = null,
    val energetic: Float? = null, val atmospheric: Float? = null, val focused: Float? = null,
)

data class PackState(
    val installed: Boolean = false, val enabled: Boolean = false, val busy: Boolean = true,
    val count: Int = 0, val error: String? = null, val progress: Float? = null,
)

interface NeuralControl {
    val state: kotlinx.coroutines.flow.StateFlow<PackState>
    val vadState: kotlinx.coroutines.flow.StateFlow<PackState>
        get() = kotlinx.coroutines.flow.MutableStateFlow(PackState(busy = false))
    fun download()
    fun enable(value: Boolean)
    fun delete()
    fun downloadVad() {}
    fun enableVad(value: Boolean) {}
    fun deleteVad() {}
    fun needs(id: String): Boolean
    suspend fun process(id: String, pcm: FloatArray)
    suspend fun detectVocals(pcm16k: FloatArray, offsetSec: Float = 0f): List<cord.kasane.music.analysis.VocalSection>? = null
}

/**
 * Platform-independent inference contract. Input is mono 16 kHz PCM; implementations run fully locally (Offline Only included)
 * and are provided by a platform runtime once a model pack is installed. [packId] ties results to the weights that made them
 * so the cache can be invalidated when a pack version changes.
 */
interface NeuralAudioAnalyzer : AutoCloseable {
    val packId: String
    val packVersion: String
    suspend fun analyze(pcm16k: FloatArray): NeuralFeatures
}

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

        /**
         * Optional downloadable research candidate (Seto-Audio INT8): shared 16 kHz encoder (10 Mood heads + 256-d embedding)
         * and Smart Mix transition scorer. Weights are never bundled inside Kasane builds.
         */
        val SETO_AUDIO = NeuralModelPack(
            id = "seto-audio",
            title = "Seto-Audio (Mood + Smart Mix)",
            version = "seto-audio-1-int8",
            license = "LicenseRef-Seto-MTG-Research",
            licenseUrl = "https://github.com/MTG/mtg-jamendo-dataset#license",
            licenseNote = "Private non-commercial research candidate (MTG-Jamendo metadata CC BY-NC-SA 4.0, recording licenses vary). Downloaded from the seto-audio release; not bundled with Kasane.",
            files = listOf(
                NeuralModelFile(
                    name = "seto_audio_encoder.onnx",
                    url = "https://github.com/dustincorder/seto-audio/releases/download/v0.1.0-mtg-v1/seto_audio_encoder.onnx",
                    sizeBytes = 4_910_535L,
                    sha256 = "fe498e9b73c980d2fad31ba47c1408d1535f01606bfc09552744de90679d91b0",
                ),
                NeuralModelFile(
                    name = "seto_mix_scorer.onnx",
                    url = "https://github.com/dustincorder/seto-audio/releases/download/v0.1.0-mtg-v1/seto_mix_scorer.onnx",
                    sizeBytes = 58_555L,
                    sha256 = "e884339106e8f41429030295f67c6a7bfab61354224b1825ac3c01c682287d8c",
                ),
                NeuralModelFile(
                    name = "model_spec.json",
                    url = "https://github.com/dustincorder/seto-audio/releases/download/v0.1.0-mtg-v1/model_spec.json",
                    sizeBytes = 543L,
                    sha256 = "7c34da72cfce8f6c0e9391499b624a43d278f7d5963a73607f40209c64557446",
                ),
            ),
        )
    }
}

enum class SetoMixStyle {
    CUT,
    SHORT_BLEND,
    LONG_BLEND,
    BASS_SWAP,
}

data class SetoMixScore(
    val transitionScore: Float,
    val recommendedCrossfadeSec: Float,
    val mixStyleLogits: FloatArray,
) {
    val bestStyle: SetoMixStyle
        get() {
            var bestIdx = 0
            for (i in 1 until mixStyleLogits.size.coerceAtMost(SetoMixStyle.entries.size)) {
                if (mixStyleLogits[i] > mixStyleLogits[bestIdx]) bestIdx = i
            }
            return SetoMixStyle.entries[bestIdx]
        }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is SetoMixScore) return false
        return transitionScore == other.transitionScore &&
            recommendedCrossfadeSec == other.recommendedCrossfadeSec &&
            mixStyleLogits.contentEquals(other.mixStyleLogits)
    }

    override fun hashCode(): Int {
        var result = transitionScore.hashCode()
        result = 31 * result + recommendedCrossfadeSec.hashCode()
        result = 31 * result + mixStyleLogits.contentHashCode()
        return result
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
    val setoState: kotlinx.coroutines.flow.StateFlow<PackState>
        get() = kotlinx.coroutines.flow.MutableStateFlow(PackState(busy = false))
    fun download()
    fun enable(value: Boolean)
    fun delete()
    fun downloadVad() {}
    fun enableVad(value: Boolean) {}
    fun deleteVad() {}
    fun downloadSeto() {}
    fun enableSeto(value: Boolean) {}
    fun deleteSeto() {}
    fun needs(id: String): Boolean
    suspend fun process(id: String, pcm: FloatArray)
    suspend fun detectVocals(pcm16k: FloatArray, offsetSec: Float = 0f): List<cord.kasane.music.analysis.VocalSection>? = null
    suspend fun scoreMix(
        embOutroA: FloatArray,
        embIntroB: FloatArray,
        deltaBpmRatio: Float,
        keyCompatibility: Float,
        deltaEnergy: Float,
        vocalRiskA: Float = 0f,
        vocalRiskB: Float = 0f,
    ): SetoMixScore? = null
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

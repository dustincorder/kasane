package cord.kasane.music.audio

import kotlinx.serialization.Serializable
import kotlin.math.*

/** Device-local EQ, before transition gain/echo. Same bands and Q on both clients. */
@Serializable
data class EqualizerSettings(
    val enabled: Boolean = false,
    val bandsDb: List<Float> = List(5) { 0f },
    val preampDb: Float = 0f,
) {
    fun sanitized() = copy(
        bandsDb = List(5) { bandsDb.getOrElse(it) { 0f }.let { v -> if (v.isFinite()) v.coerceIn(-12f, 12f) else 0f } },
        preampDb = if (preampDb.isFinite()) preampDb.coerceIn(-12f, 0f) else 0f,
    )
    /** Reserve headroom for overlapping positive filters, rather than clipping boosted music. */
    val effectivePreampDb: Float get() = sanitized().let { it.preampDb - it.bandsDb.sumOf { v -> max(0f, v).toDouble() }.toFloat() }
    companion object {
        val frequencies = listOf(60, 230, 910, 3600, 14000)
        const val Q = 1.4
    }
}

enum class EqualizerPreset(val label: String, val gains: List<Float>) {
    FLAT("Flat", listOf(0f, 0f, 0f, 0f, 0f)),
    BASS("Bass", listOf(5f, 3f, 0f, -1f, 0f)),
    VOICE("Voice", listOf(-3f, -1f, 3f, 3f, -2f)),
    WARM("Warm", listOf(3f, 2f, 0f, -1f, -2f)),
    BRIGHT("Bright", listOf(-2f, -1f, 0f, 2f, 4f)),
}

/** RBJ peaking filters. Independent channel histories; coefficients glide over 20ms. */
class EqualizerFilter(private val sampleRate: Int, private val channels: Int) {
    private val current = Array(5) { doubleArrayOf(1.0, 0.0, 0.0, 0.0, 0.0) }
    private var target = current.map { it.copyOf() }.toTypedArray()
    private val z1 = Array(5) { DoubleArray(channels) }
    private val z2 = Array(5) { DoubleArray(channels) }
    private var gain = 1.0
    private var gainTarget = 1.0
    private var remaining = 0
    private var initialized = false
    private var targetBypass = true

    fun configure(settings: EqualizerSettings) {
        val s = settings.sanitized()
        targetBypass = !s.enabled || (s.bandsDb.all { it == 0f } && s.preampDb == 0f)
        target = Array(5) { i ->
            val db = if (s.enabled) s.bandsDb[i].toDouble() else 0.0
            val frequency = EqualizerSettings.frequencies[i].toDouble()
            if (frequency >= sampleRate * 0.49 || db == 0.0) doubleArrayOf(1.0, 0.0, 0.0, 0.0, 0.0)
            else {
                val a = 10.0.pow(db / 40.0)
                val w = 2 * PI * frequency / sampleRate
                val alpha = sin(w) / (2 * EqualizerSettings.Q)
                val a0 = 1 + alpha / a
                doubleArrayOf((1 + alpha * a) / a0, -2 * cos(w) / a0, (1 - alpha * a) / a0,
                    -2 * cos(w) / a0, (1 - alpha / a) / a0)
            }
        }
        gainTarget = if (s.enabled) 10.0.pow(s.effectivePreampDb / 20.0) else 1.0
        remaining = max(1, sampleRate / 50)
        if (!initialized) {
            for (i in 0..4) target[i].copyInto(current[i])
            gain = gainTarget; remaining = 0; initialized = true
        }
    }

    fun sample(input: Double, channel: Int): Double {
        if (targetBypass && remaining == 0) return input
        if (channel == 0 && remaining > 0) {
            for (i in 0..4) for (j in 0..4) current[i][j] += (target[i][j] - current[i][j]) / remaining
            gain += (gainTarget - gain) / remaining
            remaining--
        }
        var x = input * gain
        for (i in 0..4) {
            val c = current[i]
            val y = c[0] * x + z1[i][channel]
            z1[i][channel] = c[1] * x - c[3] * y + z2[i][channel]
            z2[i][channel] = c[2] * x - c[4] * y
            x = y
        }
        return x
    }
}

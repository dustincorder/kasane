package cord.kasane.music.playback

import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.AudioProcessor.AudioFormat
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Beat-synced feedback echo for ECHO_OUT transitions — a custom processor in the Media3
 * audio sink (own implementation; concept from the reference study, no borrowed code).
 *
 * Signal flow per sample: out = in + tap·mix, where tap is the delay-line output and the
 * line feeds back through a one-pole lowpass (damping) so repeats darken as they decay —
 * a dub-style tail, not a sterile repeat. The delay time is one beat of the outgoing
 * grid, so the tail rings in tempo through the incoming track's entrance.
 *
 * Operationally inert by contract: with mix = 0 the processor passes audio bit-transparently
 * and never touches its delay lines, so the other tools (and plain playback) are unaffected.
 * Disengaging flushes the tail hard — it only ever happens after the outgoing deck's direct
 * gain has already reached zero at fade end, so the cut tail is inaudible by construction.
 *
 * 16-bit PCM in/out, any sample rate, 1..8 channels (per-channel independent lines).
 */
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
class AutomixEchoProcessor : AudioProcessor {

    /** Loudness-normalization target gain (linear). Smoothed per sample toward the target —
     *  the controller rewrites it per ramp tick, so steps are tiny; the smoother kills the
     *  zipper noise of even a direct jump. */
    @Volatile var gainTarget: Float = 1f
    @Volatile var echoDelayMs: Int = 400
    @Volatile var echoFeedback: Float = 0.45f
    @Volatile var echoMix: Float = 0f
    @Volatile var echoDamping: Float = 0.55f
    /** When false the input stops feeding the line — the existing tail rings out and dies. */
    @Volatile var inputEngaged: Boolean = true

    private var format: AudioFormat = AudioFormat.NOT_SET
    private var lines: Array<FloatArray> = emptyArray()
    private var pos = 0
    private var dampState = FloatArray(0)
    private var gainSmooth = 1f
    private var configuredDelayFrames = 0
    private var outputBuffer: ByteBuffer = EMPTY_BUFFER
    private var inputEnded = false
    private var tailDrained = true

    override fun configure(input: AudioFormat): AudioFormat {
        if (input.encoding != androidx.media3.common.C.ENCODING_PCM_16BIT ||
            input.channelCount < 1 || input.channelCount > 8)
            throw AudioProcessor.UnhandledAudioFormatException(input)
        format = input
        allocate()
        return input
    }

    override fun isActive(): Boolean = format != AudioFormat.NOT_SET

    private fun allocate() {
        val frames = (format.sampleRate * (echoDelayMs.coerceIn(32, 2000)) / 1000).coerceAtLeast(1)
        if (frames == configuredDelayFrames && lines.size == format.channelCount) return
        configuredDelayFrames = frames
        lines = Array(format.channelCount) { FloatArray(frames) }
        dampState = FloatArray(format.channelCount)
        pos = 0
    }

    /** Reallocate when the delay time changes between transitions; cheap, rare, pre-fade. */
    fun applyDelay(delayMs: Int) {
        echoDelayMs = delayMs
        if (format != AudioFormat.NOT_SET) allocate()
    }

    override fun queueInput(input: ByteBuffer) {
        val remaining = input.remaining()
        if (remaining == 0) return
        val frames = remaining / (format.channelCount * 2)
        if (outputBuffer.remaining() < remaining) {
            outputBuffer = ByteBuffer.allocateDirect(remaining + frames * format.channelCount * 2)
                .order(ByteOrder.LITTLE_ENDIAN)
        } else outputBuffer.clear()
        val mix = echoMix
        val fb = echoFeedback
        val damp = echoDamping
        val engaged = inputEngaged
        val chs = format.channelCount
        val bypass = mix <= 0f && tailDrained
        if (bypass && gainSmooth == 1f && gainTarget == 1f) {
            outputBuffer.put(input)
            outputBuffer.flip()
            return
        }
        // one-pole smoother coefficient ≈ 20ms time constant at the configured rate
        val smoothK = (1.0 - kotlin.math.exp(-1.0 / (format.sampleRate * 0.02))).toFloat()
        for (f in 0 until frames) {
            gainSmooth += (gainTarget - gainSmooth) * smoothK
            val g = gainSmooth
            for (ch in 0 until chs) {
                val s = input.short.toInt() / 32768f
                if (bypass) {
                    outputBuffer.putShort((s * g * 32767f).toInt().coerceIn(-32768, 32767).toShort())
                } else {
                    val line = lines[ch]
                    val tap = line[pos]
                    val filtered = dampState[ch] + damp * (tap - dampState[ch])
                    dampState[ch] = filtered
                    line[pos] = if (engaged) s + filtered * fb else filtered * fb
                    val out = ((s + tap * mix) * g).coerceIn(-1f, 1f)
                    outputBuffer.putShort((out * 32767f).toInt().coerceIn(-32768, 32767).toShort())
                    if (tap * mix > 0.001f || kotlin.math.abs(filtered * fb) > 0.0005f) tailDrained = false
                }
            }
            if (!bypass) pos = (pos + 1) % configuredDelayFrames
        }
        if (mix <= 0f && !tailDrained) {
            // once every line sample has decayed below audibility the processor is transparent again
            var maxTap = 0f
            for (line in lines) for (v in line) if (kotlin.math.abs(v) > maxTap) maxTap = kotlin.math.abs(v)
            if (maxTap < 0.0005f) tailDrained = true
        } else if (mix > 0f) tailDrained = false
        outputBuffer.flip()
    }

    override fun getOutput(): ByteBuffer {
        val out = outputBuffer
        outputBuffer = EMPTY_BUFFER
        return out
    }

    override fun queueEndOfStream() { inputEnded = true }

    override fun isEnded(): Boolean = inputEnded && tailDrained

    override fun flush() {
        outputBuffer = EMPTY_BUFFER
        inputEnded = false
        for (line in lines) line.fill(0f)
        dampState.fill(0f)
        pos = 0
        tailDrained = true
        gainSmooth = gainTarget
    }

    override fun reset() {
        flush()
        format = AudioFormat.NOT_SET
        lines = emptyArray()
        configuredDelayFrames = 0
    }

    private companion object {
        val EMPTY_BUFFER: ByteBuffer = ByteBuffer.allocateDirect(0).order(ByteOrder.LITTLE_ENDIAN)
    }
}

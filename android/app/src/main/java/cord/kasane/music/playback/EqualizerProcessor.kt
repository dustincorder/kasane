package cord.kasane.music.playback

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import cord.kasane.music.audio.EqualizerFilter
import cord.kasane.music.audio.EqualizerSettings
import java.nio.ByteBuffer

/** Settings snapshot is supplied at buffer boundaries, without allocations per sample. */
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
class EqualizerProcessor(private val settings: () -> EqualizerSettings) : BaseAudioProcessor() {
    private var filter: EqualizerFilter? = null
    private var applied: EqualizerSettings? = null
    override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
        if (inputAudioFormat.encoding != C.ENCODING_PCM_16BIT)
            throw AudioProcessor.UnhandledAudioFormatException(inputAudioFormat)
        return inputAudioFormat
    }
    override fun onFlush() {
        filter = if (inputAudioFormat.sampleRate > 0 && inputAudioFormat.channelCount > 0)
            EqualizerFilter(inputAudioFormat.sampleRate, inputAudioFormat.channelCount) else null
        applied = null
    }
    override fun onReset() { filter = null; applied = null }
    override fun queueInput(inputBuffer: ByteBuffer) {
        val s = settings()
        val f = filter ?: return
        if (s != applied) { f.configure(s); applied = s }
        val out = replaceOutputBuffer(inputBuffer.remaining())
        var channel = 0
        while (inputBuffer.remaining() >= 2) {
            val value = f.sample(inputBuffer.short.toDouble(), channel)
            out.putShort(value.toInt().coerceIn(-32768, 32767).toShort())
            channel = (channel + 1) % inputAudioFormat.channelCount
        }
        out.flip()
    }
}

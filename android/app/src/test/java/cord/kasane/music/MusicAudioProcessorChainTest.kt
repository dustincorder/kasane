package cord.kasane.music

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.exoplayer.audio.SilenceSkippingAudioProcessor
import cord.kasane.music.playback.MusicAudioProcessorChain
import cord.kasane.music.playback.EqualizerProcessor
import cord.kasane.music.audio.EqualizerSettings
import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.junit.Assert.*

@RunWith(RobolectricTestRunner::class)
class MusicAudioProcessorChainTest {
    @Test fun `silence trims real PCM while preserving quiet music and original media accounting`() {
        val eq = EqualizerProcessor { EqualizerSettings(true, listOf(12f,12f,12f,12f,12f)) }
        val chain = MusicAudioProcessorChain(emptyArray(), arrayOf(eq))
        val processors = chain.audioProcessors
        val silence = processors.filterIsInstance<SilenceSkippingAudioProcessor>().single()
        assertTrue("detect before gain/headroom", processors.indexOf(silence) < processors.indexOf(eq))
        silence.setEnabled(true)
        silence.configure(AudioProcessor.AudioFormat(48000, 2, C.ENCODING_PCM_16BIT))
        silence.flush()
        var quietFramesOut = 0
        var totalOut = 0
        fun drain() {
            val output = silence.output.order(ByteOrder.nativeOrder())
            while (output.remaining() >= 4) {
                val left = output.short.toInt(); val right = output.short.toInt()
                if (kotlin.math.abs(left) > 100 && kotlin.math.abs(right) > 100) quietFramesOut++
                totalOut++
            }
        }
        repeat(400) { chunk -> // 4s: 1s quiet music, 2s silence, 1s quiet music
            val input = ByteBuffer.allocateDirect(480 * 4).order(ByteOrder.nativeOrder())
            repeat(480) { n ->
                val value: Short = if (chunk < 100 || chunk >= 300) (if (n % 2 == 0) 130 else -130).toShort() else 0
                input.putShort(value); input.putShort(value)
            }
            input.flip()
            while (input.hasRemaining()) { silence.queueInput(input); drain() }
        }
        silence.queueEndOfStream(); drain()
        assertTrue("-48dB music retained: $quietFramesOut", quietFramesOut >= 95000)
        assertTrue("silence skipped: ${silence.skippedFrames}", silence.skippedFrames > 48000)
        assertEquals("all original media frames accounted for", 192000L, totalOut.toLong() + silence.skippedFrames)
        silence.reset()
    }
}

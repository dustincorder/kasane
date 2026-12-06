package cord.kasane.music

import androidx.media3.common.audio.AudioProcessor.AudioFormat
import cord.kasane.music.audio.EqualizerSettings
import cord.kasane.music.audio.EqualizerPreset
import cord.kasane.music.playback.EqualizerProcessor
import org.junit.Test
import org.junit.Assert.*
import java.nio.ByteBuffer
import java.nio.ByteOrder

class EqualizerProcessorTest {
    @Test fun `disabled pipeline preserves PCM including channel separation`() {
        val processor = EqualizerProcessor { EqualizerSettings() }
        processor.configure(AudioFormat(48000, 2, 2)); processor.flush()
        val input = ByteBuffer.allocateDirect(400).order(ByteOrder.LITTLE_ENDIAN)
        val expected = ShortArray(200) { (it * 157 - 12000).toShort() }
        expected.forEach { input.putShort(it) }; input.flip()
        processor.queueInput(input)
        val output = processor.output
        assertEquals(400, output.remaining())
        expected.forEach { assertEquals(it, output.short) }
        processor.queueEndOfStream(); assertTrue(processor.isEnded)
        processor.reset()
    }
    @Test fun `enabled pipeline processes audio and flush clears histories`() {
        val processor = EqualizerProcessor { EqualizerSettings(true, EqualizerPreset.BASS.gains) }
        processor.configure(AudioFormat(48000, 2, 2)); processor.flush()
        val input = ByteBuffer.allocateDirect(400).order(ByteOrder.LITTLE_ENDIAN)
        repeat(100) { input.putShort(if (it == 0) 20000 else 0); input.putShort(0) }; input.flip()
        processor.queueInput(input)
        val output = processor.output
        assertTrue(output.short.toInt() != 20000)
        assertEquals(0, output.short.toInt())
        processor.flush()
        val silence = ByteBuffer.allocateDirect(400).order(ByteOrder.LITTLE_ENDIAN)
        processor.queueInput(silence)
        val clean = processor.output
        while (clean.hasRemaining()) assertEquals(0, clean.short.toInt())
        processor.reset()
    }
}

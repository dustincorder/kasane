package cord.kasane.music

import androidx.media3.common.audio.AudioProcessor.AudioFormat
import cord.kasane.music.playback.AutomixEchoProcessor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** DSP verification of the transition echo: impulse response, bypass transparency, gain smoothing. */
class AutomixEchoProcessorTest {

    private fun format(rate: Int = 44100, channels: Int = 2) = AudioFormat(rate, channels, 2) // PCM_16BIT = 2

    private fun pcm(frames: Int, channels: Int, value: (frame: Int, ch: Int) -> Short): ByteBuffer {
        val buf = ByteBuffer.allocateDirect(frames * channels * 2).order(ByteOrder.LITTLE_ENDIAN)
        for (f in 0 until frames) for (ch in 0 until channels) buf.putShort(value(f, ch))
        buf.flip()
        return buf
    }

    private fun drain(p: AutomixEchoProcessor): ShortArray {
        val out = p.getOutput()
        val shorts = ShortArray(out.remaining() / 2)
        for (i in shorts.indices) shorts[i] = out.short
        return shorts
    }

    @Test fun `impulse echoes at the delay period and decays`() {
        val p = AutomixEchoProcessor()
        p.configure(format())
        // 32ms delay at 44100 → 1411 frames (the processor's floor — beat-synced echoes are
        // hundreds of ms in practice; sub-32ms delays are comb filters, clamped by design)
        p.applyDelay(32)
        // reconfigure allocates with new delay — simulate fresh configure after delay set
        p.reset(); p.configure(format())
        p.echoMix = 0.5f; p.echoFeedback = 0.5f; p.echoDamping = 0.5f
        val delayFrames = 1411
        val frames = delayFrames * 3 + 10
        val input = pcm(frames, 2) { f, _ -> if (f == 0) 16000 else 0 }
        p.queueInput(input)
        val out = drain(p)
        assertEquals("direct passthrough", 16000.0, out[0].toDouble(), 200.0)
        val echo1 = out[delayFrames * 2].toInt() // first echo, left channel
        val echo2 = out[delayFrames * 2 * 2].toInt()
        assertTrue("first echo present: $echo1", echo1 in 5000..9000)   // 16000*0.5
        assertTrue("second echo decays: $echo2 vs $echo1", echo2 < echo1 && echo2 > 0)
    }

    @Test fun `mix zero is bit-transparent bypass`() {
        val p = AutomixEchoProcessor()
        p.configure(format())
        p.echoMix = 0f
        val input = pcm(100, 2) { f, ch -> ((f * 137 + ch * 61) % 20000 - 10000).toShort() }
        val expect = pcm(100, 2) { f, ch -> ((f * 137 + ch * 61) % 20000 - 10000).toShort() }
        p.queueInput(input)
        val out = drain(p)
        val exp = ShortArray(expect.remaining() / 2).also { for (i in it.indices) it[i] = expect.short }
        for (i in exp.indices) assertEquals("bypass sample $i", exp[i].toDouble(), out[i].toDouble(), 0.0)
    }

    @Test fun `gain stage reaches target and smooths`() {
        val p = AutomixEchoProcessor()
        p.configure(format())
        p.gainTarget = 0.5f
        val input = pcm(4410, 2) { _, _ -> 10000 } // 100ms of constant signal
        p.queueInput(input)
        val out = drain(p)
        val first = out[0].toInt()
        val late = out[out.size - 2].toInt()
        assertTrue("starts near unity before smoothing converges: $first", first > 9000)
        assertTrue("converged near half: $late (first=$first)", late in 4700..5300)
        assertTrue("monotone convergence", first > late)
    }

    @Test fun `input disengaged rings out then dies`() {
        val p = AutomixEchoProcessor()
        p.applyDelay(32)
        p.reset(); p.configure(format())
        p.echoMix = 0.5f; p.echoFeedback = 0.4f; p.echoDamping = 0.5f
        p.inputEngaged = true
        p.queueInput(pcm(1411 * 2, 2) { f, _ -> if (f == 0) 16000 else 0 })
        drain(p)
        p.inputEngaged = false
        // feed silence — tail must recirculate only from feedback and decay
        p.queueInput(pcm(1411 * 20, 2) { _, _ -> 0 })
        val out = drain(p)
        var maxLate = 0
        for (f in 1411 * 10 until out.size / 2) {
            val v = kotlin.math.abs(out[f * 2].toInt())
            if (v > maxLate) maxLate = v
        }
        assertTrue("tail decays below audibility: $maxLate", maxLate < 300)
    }

    @Test fun `bass swap and vocal ducking process audio cleanly and queueEndOfStream drains finite tail`() {
        val p = AutomixEchoProcessor()
        p.applyDelay(200)
        p.reset(); p.configure(format())
        p.updateOutgoing(
            progress = 0.7f,
            tool = cord.kasane.music.automix.AutomixTools.TransitionTool.BASS_SWAP,
            vocalDucking = true,
        )
        p.echoMix = 0.4f; p.echoFeedback = 0.3f
        p.queueInput(pcm(4410, 2) { f, _ -> (kotlin.math.sin(f * 0.05) * 12000).toInt().toShort() })
        val first = drain(p)
        assertTrue("processed audio should be non-empty", first.isNotEmpty())

        p.queueEndOfStream()
        var iterations = 0
        while (!p.isEnded && iterations++ < 200) {
            drain(p)
        }
        assertTrue("echo tail must finish cleanly on EOS", p.isEnded)
    }
}

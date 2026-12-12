package cord.kasane.music.analysis

import androidx.media3.common.C
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.min
import kotlin.math.sin

/**
 * AnalysisTap logic against synthetic PCM byte buffers — the codec-free half of the adapter.
 * MediaCodec decode itself (OfflineDecode) is platform machinery and is exercised on-device.
 */
class AnalysisTapTest {
    @Test fun `one complete playback clip at 48 kHz without mixing skipped tracks`() {
        val clips = mutableListOf<Pair<String, FloatArray>>()
        val tap = AnalysisTap(onDone = { _, _ -> }, capture = { true }, onClip = { id, pcm -> clips.add(id to pcm) })
        tap.flush(48000, 2, C.ENCODING_PCM_16BIT)
        tap.beginTrack("skipped", 180.0)
        tap.handleBuffer(pcm16(100.0, 7f, 48000))
        tap.beginTrack("played")
        tap.handleBuffer(pcm16(440.0, 5.9f, 48000))
        assertTrue(clips.isEmpty())
        tap.handleBuffer(pcm16(440.0, 1f, 48000))
        tap.finish()
        assertEquals("played", clips.single().first)
        assertEquals(6 * 22050, clips.single().second.size)
    }

    /** Stereo 16-bit PCM buffer of a sine at [freq]. */
    private fun pcm16(freq: Double, seconds: Float, rate: Int, channels: Int = 2, amp: Float = 0.5f): ByteBuffer {
        val frames = (seconds * rate).toInt()
        val buf = ByteBuffer.allocate(frames * channels * 2).order(ByteOrder.LITTLE_ENDIAN)
        for (i in 0 until frames) {
            val v = (sin(2.0 * PI * freq * i / rate) * amp * 32767).toInt().toShort()
            repeat(channels) { buf.putShort(v) }
        }
        buf.flip()
        return buf
    }

    @Test fun `stereo downmixes and decimates — result produced for played audio`() {
        var got: TrackAnalysis? = null
        var gotId: String? = null
        val tap = AnalysisTap(onDone = { id, a -> gotId = id; got = a })
        tap.flush(44100, 2, C.ENCODING_PCM_16BIT)
        tap.beginTrack("vid1")
        val pcm = pcm16(440.0, 5f, 44100)
        // feed in decoder-sized chunks, not one giant write
        while (pcm.remaining() > 0) {
            val chunk = min(8192, pcm.remaining())
            val piece = pcm.slice().limit(chunk) as ByteBuffer
            tap.handleBuffer(piece)
            val pos = pcm.position(); pcm.position(pos + chunk)
        }
        tap.finish()
        assertEquals("vid1", gotId)
        assertNotNull(got)
        assertTrue("duration ≈5s, was ${got!!.durationSec}", got!!.durationSec in 4.5f..5.5f)
        assertTrue("loud tone has energy: ${got!!.energyDb}", got!!.energyDb > -60f)
    }

    @Test fun `pure sine yields no bpm hallucination through tap`() {
        var got: TrackAnalysis? = null
        val tap = AnalysisTap(onDone = { _, a -> got = a })
        tap.flush(48000, 2, C.ENCODING_PCM_16BIT)
        tap.beginTrack("vid2")
        val pcm = pcm16(440.0, 6f, 48000)
        tap.handleBuffer(pcm)
        tap.finish()
        assertEquals(null, got!!.bpm)
    }

    @Test fun `float encoding accepted`() {
        var got: TrackAnalysis? = null
        val tap = AnalysisTap(onDone = { _, a -> got = a })
        tap.flush(44100, 1, C.ENCODING_PCM_FLOAT)
        tap.beginTrack("vid3")
        val frames = 44100 * 3
        val buf = ByteBuffer.allocate(frames * 4).order(ByteOrder.LITTLE_ENDIAN)
        for (i in 0 until frames) buf.putFloat((sin(2.0 * PI * 440.0 * i / 44100) * 0.5).toFloat())
        buf.flip()
        tap.handleBuffer(buf)
        tap.finish()
        assertNotNull(got)
        assertTrue(got!!.durationSec in 2.5f..3.5f)
    }

    @Test fun `no analyzer armed means no crash and no result`() {
        var calls = 0
        val tap = AnalysisTap(onDone = { _, _ -> calls++ })
        tap.flush(44100, 2, C.ENCODING_PCM_16BIT)
        tap.handleBuffer(pcm16(440.0, 1f, 44100)) // no beginTrack — must be a no-op
        tap.finish()
        assertEquals(0, calls)
    }

    @Test fun `switching tracks finishes the previous one`() {
        val done = mutableListOf<String>()
        val tap = AnalysisTap(onDone = { id, _ -> done += id })
        tap.flush(44100, 2, C.ENCODING_PCM_16BIT)
        tap.beginTrack("first")
        tap.handleBuffer(pcm16(440.0, 2f, 44100))
        tap.beginTrack("second") // implicit finish of "first"
        tap.handleBuffer(pcm16(440.0, 2f, 44100))
        tap.finish()
        assertEquals(listOf("first", "second"), done)
    }
}

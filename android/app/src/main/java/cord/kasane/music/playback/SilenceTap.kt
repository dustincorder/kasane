package cord.kasane.music.playback

import androidx.media3.common.C
import androidx.media3.exoplayer.audio.TeeAudioProcessor
import java.nio.ByteBuffer
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.log10
import kotlin.math.sqrt

/**
 * AudioBufferSink that feeds the decoded PCM stream to [BoundarySilence] in 50 ms RMS windows and
 * reports the confident leading-silence length once — a music video's muted intro becomes a lyrics
 * offset. The decision locks in as early as possible (window 1 for tracks that start loud) and
 * never fires twice; [beginNewTrack] arms it again for the next item.
 */
class SilenceTap(private val onResult: (epoch: Long, introMs: Long?) -> Unit) : TeeAudioProcessor.AudioBufferSink {
    private val epoch = AtomicLong()

    @Volatile private var done = true
    private var encoding = C.ENCODING_INVALID
    private var channelCount = 0
    private var sampleRateHz = 0
    private val windowDb = ArrayList<Double>()
    private var windowSamples = 0L
    private var sumSquares = 0.0

    /** Rearm for a new media item; returns the epoch the next result is reported under. */
    fun beginNewTrack(): Long {
        val e = epoch.incrementAndGet()
        synchronized(this) {
            windowDb.clear(); windowSamples = 0; sumSquares = 0.0; done = false
        }
        return e
    }

    override fun flush(sampleRateHz: Int, channelCount: Int, encoding: Int) {
        this.sampleRateHz = sampleRateHz; this.channelCount = channelCount; this.encoding = encoding
    }

    override fun handleBuffer(buffer: ByteBuffer) {
        if (done || sampleRateHz <= 0 || channelCount <= 0) return
        if (encoding != C.ENCODING_PCM_16BIT && encoding != C.ENCODING_PCM_FLOAT) return
        val perWindow = sampleRateHz.toLong() * channelCount * BoundarySilence.WINDOW_MS / 1000
        synchronized(this) {
            while (!done && buffer.hasRemaining()) {
                val sample = when (encoding) {
                    C.ENCODING_PCM_16BIT -> if (buffer.remaining() >= 2) buffer.short / 32768.0 else break
                    else -> if (buffer.remaining() >= 4) buffer.float.toDouble() else break
                }
                sumSquares += sample * sample
                if (++windowSamples >= perWindow) {
                    windowDb += 20.0 * log10(sqrt(sumSquares / windowSamples).coerceAtLeast(1e-10))
                    sumSquares = 0.0; windowSamples = 0
                    decide()
                }
            }
        }
    }

    private fun decide() {
        val first = windowDb.indexOfFirst { it > BoundarySilence.FLOOR_DB }
        val decided = when {
            first == 0 -> true                                       // loud from the first window
            first < 0 -> windowDb.size * BoundarySilence.WINDOW_MS >= BoundarySilence.SCAN_MS
            first * BoundarySilence.WINDOW_MS > BoundarySilence.MAX_INTRO_MS -> true
            else -> BoundarySilence.introMs(windowDb) != null        // sustained content past the intro
        }
        if (decided) {
            done = true
            onResult(epoch.get(), BoundarySilence.introMs(windowDb))
        }
    }
}

package cord.kasane.music.analysis

import androidx.media3.common.C
import androidx.media3.exoplayer.audio.TeeAudioProcessor
import java.nio.ByteBuffer

/**
 * PCM tap for the online path: decoded playback audio feeds a per-track [StreamingAnalyzer]
 * as it plays — the spec-compliant way to analyze streams without re-downloading them.
 * Downmixes to mono and decimates to [TARGET_RATE]; partial playback still yields a result,
 * the duration field honestly reflects what was heard.
 */
class AnalysisTap(
    private val onDone: (trackId: String, analysis: TrackAnalysis) -> Unit,
    private val targetRate: Int = 22050,
    private val capture: (String) -> Boolean = { false },
    private val onClip: (String, FloatArray) -> Unit = { _, _ -> },
) : TeeAudioProcessor.AudioBufferSink {
    companion object { const val TARGET_RATE = 22050 }

    @Volatile private var trackId: String? = null
    @Volatile private var analyzer: StreamingAnalyzer? = null
    private var channelCount = 0
    private var encoding = C.ENCODING_INVALID
    private var stride = 1 // decimation stride in input frames
    private var frameCursor = 0L
    private var block = FloatArray(1024)
    private var blockPos = 0
    private var sourceRate = 0
    @Volatile private var clip: Clip? = null

    private class Clip(val expectedSec: Double) {
        val samples = cord.kasane.music.neural.MusicExcerpts(TARGET_RATE)
        var phase = 0
    }

    /** Arm for a new media item. The previous track (if any) is finished first — its partial
     *  analysis is still worth caching: duration honestly reflects what was heard. */
    fun beginTrack(id: String, expectedSec: Double = 0.0) {
        if (trackId == id) return
        finish()
        trackId = id
        clip = if (capture(id)) Clip(expectedSec) else null
        analyzer = StreamingAnalyzer(targetRate)
        frameCursor = 0; blockPos = 0; block = FloatArray(1024)
    }

    fun finish() {
        val id = trackId; val a = analyzer ?: return
        trackId = null; analyzer = null
        val captured = clip
        clip = null
        flushBlock(a)
        if (id != null && a.framesAnalyzed() > 0) {
            val result = a.result()
            onDone(id, result)
            if (captured != null && captured.samples.durationSec >= captured.expectedSec * .8) {
                captured.samples.select(result)?.let { onClip(id, it) }
            }
        }
    }

    private fun flushBlock(a: StreamingAnalyzer) {
        if (blockPos > 0) {
            a.feed(block, 0, blockPos)
            blockPos = 0; block = FloatArray(1024)
        }
    }

    override fun flush(sampleRateHz: Int, channelCount: Int, encoding: Int) {
        this.channelCount = channelCount; this.encoding = encoding
        sourceRate = sampleRateHz
        stride = maxOf(1, sampleRateHz / targetRate)
    }

    override fun handleBuffer(buffer: ByteBuffer) {
        val a = analyzer ?: return
        if (channelCount <= 0) return
        if (encoding != C.ENCODING_PCM_16BIT && encoding != C.ENCODING_PCM_FLOAT) return
        val bytesPerSample = if (encoding == C.ENCODING_PCM_16BIT) 2 else 4
        val bytesPerFrame = channelCount * bytesPerSample
        val current = clip
        while (buffer.remaining() >= bytesPerFrame) {
            var mono = 0f
            for (ch in 0 until channelCount) {
                mono += if (bytesPerSample == 2) buffer.short / 32768f else buffer.float
            }
            mono /= channelCount
            // Use a fractional step: 48 kHz is not an integer multiple of the worker rate.
            if (current != null && sourceRate >= TARGET_RATE) {
                current.phase += TARGET_RATE
                if (current.phase >= sourceRate) {
                    current.phase -= sourceRate
                    current.samples.push(mono)
                }
            }
            if (frameCursor % stride == 0L) {
                block[blockPos++] = mono
                if (blockPos == 1024) flushBlock(a)
            }
            frameCursor++
        }
    }
}

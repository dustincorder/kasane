package cord.kasane.music.analysis

import androidx.media3.common.C
import androidx.media3.exoplayer.audio.TeeAudioProcessor
import java.nio.ByteBuffer

/**
 * Playback PCM supplies missing DSP and neural inputs independently. A complete
 * cached analysis can guide excerpt selection without another spectral pass.
 */
class AnalysisTap(
    private val onDone: (trackId: String, analysis: TrackAnalysis) -> Unit,
    private val targetRate: Int = 22050,
    private val capture: (String) -> Boolean = { false },
    private val cachedAnalysis: (String) -> TrackAnalysis? = { null },
    private val onClip: (String, FloatArray) -> Unit = { _, _ -> },
    private val executor: java.util.concurrent.ExecutorService? = null,
) : TeeAudioProcessor.AudioBufferSink {
    companion object { const val TARGET_RATE = 22050 }

    @Volatile private var trackId: String? = null
    private var expectedDuration = 0.0
    @Volatile private var analyzer: StreamingAnalyzer? = null
    private var channelCount = 0
    private var encoding = C.ENCODING_INVALID
    private var resampler = AnalysisResampler(targetRate, targetRate)
    private val block = FloatArray(1024)
    private var blockPos = 0
    private var sourceRate = 0
    @Volatile private var clip: Clip? = null
    private val pendingTasks = java.util.concurrent.atomic.AtomicInteger(0)

    private class Clip(val expectedSec: Double, val cached: TrackAnalysis?) {
        val samples = cord.kasane.music.neural.MusicExcerpts(TARGET_RATE)
    }

    private fun cached(id: String, expected: Double) = cachedAnalysis(id)?.takeIf {
        it.version == TrackAnalysis.ALGO_VERSION && it.durationSec.isFinite() && it.durationSec > 0 &&
            (expected <= 0 || kotlin.math.abs(it.durationSec - expected) <= expected * 0.08)
    }

    fun beginTrack(id: String, expectedSec: Double = 0.0) {
        if (trackId == id) return
        finish()
        trackId = id
        expectedDuration = expectedSec
        val known = cached(id, expectedSec)
        resampler.reset()
        blockPos = 0
        clip = if (capture(id)) Clip(expectedSec, known) else null
        analyzer = if (known == null) StreamingAnalyzer(targetRate) else null
    }

    fun finish() {
        val id = trackId ?: return
        val a = analyzer
        val captured = clip
        trackId = null
        analyzer = null
        clip = null
        if (a == null && captured == null) return
        val resultTask = {
            // A queue-ahead decode can finish during playback. Keep its full result.
            val result = captured?.cached ?: cached(id, expectedDuration) ?: run {
                if (a == null) return@run null
                if (a.framesAnalyzed() == 0L) return@run null
                val measured = a.result()
                if (expectedDuration > 0 && measured.durationSec < expectedDuration * .92) return@run null
                onDone(id, measured)
                measured
            }
            if (result != null && captured != null && captured.samples.durationSec >= captured.expectedSec * .8) {
                captured.samples.select(result)?.let { onClip(id, it) }
            }
        }
        if (a != null) flushBlock(a)
        val exec = executor
        if (exec != null && !exec.isShutdown) {
            exec.execute { runCatching { resultTask() } }
        } else {
            resultTask()
        }
    }

    private fun flushBlock(a: StreamingAnalyzer) {
        if (blockPos > 0) {
            val exec = executor
            if (exec != null && !exec.isShutdown) {
                if (pendingTasks.get() < 64) {
                    val copy = block.copyOf(blockPos)
                    pendingTasks.incrementAndGet()
                    exec.execute {
                        try { a.feed(copy, 0, copy.size) } finally { pendingTasks.decrementAndGet() }
                    }
                }
            } else {
                a.feed(block, 0, blockPos)
            }
            blockPos = 0
        }
    }

    override fun flush(sampleRateHz: Int, channelCount: Int, encoding: Int) {
        this.channelCount = channelCount; this.encoding = encoding
        sourceRate = sampleRateHz
        resampler = AnalysisResampler(sampleRateHz, targetRate)
    }

    override fun handleBuffer(buffer: ByteBuffer) {
        val a = analyzer
        val current = clip
        if (a == null && current == null) return
        if (channelCount <= 0) return
        if (encoding != C.ENCODING_PCM_16BIT && encoding != C.ENCODING_PCM_FLOAT) return
        val bytesPerSample = if (encoding == C.ENCODING_PCM_16BIT) 2 else 4
        val bytesPerFrame = channelCount * bytesPerSample
        while (buffer.remaining() >= bytesPerFrame) {
            var mono = 0f
            for (ch in 0 until channelCount) {
                mono += if (bytesPerSample == 2) buffer.short / 32768f else buffer.float
            }
            mono /= channelCount
            resampler.push(mono) { sample ->
                if (current != null && sourceRate >= TARGET_RATE) {
                    current.samples.push(sample)
                }
                if (a != null) {
                    block[blockPos++] = sample
                    if (blockPos == 1024) flushBlock(a)
                }
            }
        }
    }
}

/** Converts Android decoder PCM to the DSP clock. Integer ratios keep the original samples.
 *  For fractional ratios interpolate at the exact target times, even across buffer boundaries. */
internal class AnalysisResampler(private val sourceRate: Int, private val targetRate: Int) {
    init { require(sourceRate > 0 && targetRate > 0) }

    private var offset = 0
    private var previous = 0f

    fun reset() {
        offset = 0
        previous = 0f
    }

    inline fun push(sample: Float, emit: (Float) -> Unit) {
        while (offset <= 0) {
            emit(if (offset == 0) sample else sample + (previous - sample) * (-offset.toFloat() / targetRate))
            offset += sourceRate
        }
        offset -= targetRate
        previous = sample
    }
}

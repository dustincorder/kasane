package cord.kasane.music.analysis

import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import java.io.File

/**
 * Offline decode path for saved/local files: MediaExtractor + MediaCodec straight to mono
 * float blocks at [TARGET_RATE], streamed into the analyzer's sink — the whole file is never
 * in RAM. Pure platform decode, no network ever.
 */
object OfflineDecode {

    /** Decode [file] to mono float PCM at [targetRate], invoking [sink] per block.
     *  Honors [isCancelled] between codec steps. Returns false on abort/decode failure. */
    fun decode(
        file: File,
        targetRate: Int = 22050,
        sink: (FloatArray) -> Unit,
        isCancelled: () -> Boolean = { false },
    ): Boolean {
        val extractor = MediaExtractor()
        try {
            extractor.setDataSource(file.absolutePath)
            var trackIndex = -1
            var format: MediaFormat? = null
            for (i in 0 until extractor.trackCount) {
                val f = extractor.getTrackFormat(i)
                if (f.getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true) {
                    trackIndex = i; format = f; break
                }
            }
            if (trackIndex < 0 || format == null) return false
            extractor.selectTrack(trackIndex)
            val codec = MediaCodec.createDecoderByType(format.getString(MediaFormat.KEY_MIME) ?: return false)
            codec.configure(format, null, null, 0)
            codec.start()
            try {
                var inRate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                var channels = if (format.containsKey(MediaFormat.KEY_CHANNEL_COUNT))
                    format.getInteger(MediaFormat.KEY_CHANNEL_COUNT) else 2
                var resampler = AnalysisResampler(inRate, targetRate)
                val block = FloatArray(4096)
                var blockPos = 0
                var inputDone = false
                var outputDone = false
                val info = MediaCodec.BufferInfo()
                while (!outputDone) {
                    if (isCancelled()) return false
                    if (!inputDone) {
                        val idx = codec.dequeueInputBuffer(10_000)
                        if (idx >= 0) {
                            val buf = codec.getInputBuffer(idx)!!
                            val n = extractor.readSampleData(buf, 0)
                            if (n < 0) {
                                codec.queueInputBuffer(idx, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                                inputDone = true
                            } else {
                                codec.queueInputBuffer(idx, 0, n, extractor.sampleTime, 0)
                                extractor.advance()
                            }
                        }
                    }
                    val outIdx = codec.dequeueOutputBuffer(info, 10_000)
                    if (outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                        val outFmt = codec.outputFormat
                        val newRate = if (outFmt.containsKey(MediaFormat.KEY_SAMPLE_RATE)) outFmt.getInteger(MediaFormat.KEY_SAMPLE_RATE) else inRate
                        val newCh = if (outFmt.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) outFmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT) else channels
                        if (newRate != inRate || newCh != channels) {
                            inRate = newRate; channels = newCh
                            resampler = AnalysisResampler(inRate, targetRate)
                        }
                    } else if (outIdx >= 0) {
                        if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) outputDone = true
                        if (info.size > 0) {
                            val out = codec.getOutputBuffer(outIdx)!!
                            out.position(info.offset); out.limit(info.offset + info.size)
                            // decoder output is PCM 16-bit interleaved
                            val frameBytes = channels * 2
                            while (out.remaining() >= frameBytes) {
                                var mono = 0f
                                for (ch in 0 until channels) mono += out.short / 32768f
                                mono /= channels
                                resampler.push(mono) { sample ->
                                    block[blockPos++] = sample
                                    if (blockPos == block.size) {
                                        sink(block)
                                        blockPos = 0
                                    }
                                }
                            }
                        }
                        codec.releaseOutputBuffer(outIdx, false)
                    }
                }
                if (blockPos > 0) sink(block.copyOf(blockPos))
                return true
            } finally {
                runCatching { codec.stop(); codec.release() }
            }
        } catch (_: Throwable) {
            return false
        } finally {
            extractor.release()
        }
    }

    /** Fast seek-only excerpt decode for 25%/50%/75% windows when DSP is already cached. */
    fun decodeExcerpts(
        file: File,
        durationSec: Float,
        targetRate: Int = 22050,
        isCancelled: () -> Boolean = { false },
    ): FloatArray? {
        if (durationSec < 15f) return null
        val windowSamples = targetRate * 3
        val out = FloatArray(windowSamples * 3)
        val targets = floatArrayOf(0.25f, 0.50f, 0.75f)
        val extractor = MediaExtractor()
        try {
            extractor.setDataSource(file.absolutePath)
            var trackIndex = -1
            var format: MediaFormat? = null
            for (i in 0 until extractor.trackCount) {
                val f = extractor.getTrackFormat(i)
                if (f.getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true) {
                    trackIndex = i; format = f; break
                }
            }
            if (trackIndex < 0 || format == null) return null
            extractor.selectTrack(trackIndex)
            val codec = MediaCodec.createDecoderByType(format.getString(MediaFormat.KEY_MIME) ?: return null)
            codec.configure(format, null, null, 0)
            codec.start()
            try {
                var inRate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                var channels = if (format.containsKey(MediaFormat.KEY_CHANNEL_COUNT))
                    format.getInteger(MediaFormat.KEY_CHANNEL_COUNT) else 2
                var resampler = AnalysisResampler(inRate, targetRate)
                val info = MediaCodec.BufferInfo()
                for ((slot, frac) in targets.withIndex()) {
                    if (isCancelled()) return null
                    val seekUs = (durationSec * frac * 1_000_000f).toLong().coerceAtLeast(0L)
                    extractor.seekTo(seekUs, MediaExtractor.SEEK_TO_CLOSEST_SYNC)
                    codec.flush()
                    resampler.reset()
                    var collected = 0
                    val base = slot * windowSamples
                    var inputDone = false
                    var outputDone = false
                    while (!outputDone && collected < windowSamples) {
                        if (isCancelled()) return null
                        if (!inputDone) {
                            val idx = codec.dequeueInputBuffer(10_000)
                            if (idx >= 0) {
                                val buf = codec.getInputBuffer(idx)!!
                                val n = extractor.readSampleData(buf, 0)
                                if (n < 0) {
                                    codec.queueInputBuffer(idx, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                                    inputDone = true
                                } else {
                                    codec.queueInputBuffer(idx, 0, n, extractor.sampleTime, 0)
                                    extractor.advance()
                                }
                            }
                        }
                        val outIdx = codec.dequeueOutputBuffer(info, 10_000)
                        if (outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                            val outFmt = codec.outputFormat
                            val newRate = if (outFmt.containsKey(MediaFormat.KEY_SAMPLE_RATE)) outFmt.getInteger(MediaFormat.KEY_SAMPLE_RATE) else inRate
                            val newCh = if (outFmt.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) outFmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT) else channels
                            if (newRate != inRate || newCh != channels) {
                                inRate = newRate; channels = newCh
                                resampler = AnalysisResampler(inRate, targetRate)
                            }
                        } else if (outIdx >= 0) {
                            if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) outputDone = true
                            if (info.size > 0) {
                                val buf = codec.getOutputBuffer(outIdx)!!
                                buf.position(info.offset); buf.limit(info.offset + info.size)
                                val frameBytes = channels * 2
                                while (buf.remaining() >= frameBytes && collected < windowSamples) {
                                    var mono = 0f
                                    for (ch in 0 until channels) mono += buf.short / 32768f
                                    mono /= channels
                                    resampler.push(mono) { sample ->
                                        if (collected < windowSamples) {
                                            out[base + collected] = sample
                                            collected++
                                        }
                                    }
                                }
                            }
                            codec.releaseOutputBuffer(outIdx, false)
                        }
                    }
                    if (collected < windowSamples) return null
                }
                return out
            } finally {
                runCatching { codec.stop(); codec.release() }
            }
        } catch (_: Throwable) {
            return null
        } finally {
            extractor.release()
        }
    }
}

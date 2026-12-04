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
                val inRate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                val channels = if (format.containsKey(MediaFormat.KEY_CHANNEL_COUNT))
                    format.getInteger(MediaFormat.KEY_CHANNEL_COUNT) else 2
                val stride = maxOf(1, inRate / targetRate)
                var frameCursor = 0L
                var block = FloatArray(4096)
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
                    if (outIdx >= 0) {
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
                                if (frameCursor % stride == 0L) {
                                    block[blockPos++] = mono
                                    if (blockPos == block.size) {
                                        sink(block)
                                        block = FloatArray(4096); blockPos = 0
                                    }
                                }
                                frameCursor++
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
}

package cord.kasane.music.playback

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.AudioProcessor.AudioFormat
import cord.kasane.music.automix.AutomixTools.TransitionTool
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Sona-inspired DJ DSP processor for Media3 audio sink (own implementation):
 *  - 2-pole low-shelf sub-bass isolator (<240 Hz, -26 dB) for Bass Swap
 *  - Exponential resonant 2-pole LPF sweep (18 kHz -> 120..260 Hz)
 *  - High-pass tension riser (20 Hz -> 3.6 kHz) for Filter Sweep energy lifts
 *  - Vocal presence pocket ducking (1800 Hz, Q=0.85, -11 dB) when vocals overlap
 *  - Beat-synced feedback dub echo with one-pole damping + finite EOS tail
 *  - Varispeed turntable brake ring buffer for Vinyl Brake
 *  - Stereo-linked 0.95 peak limiter + single reusable direct ByteBuffer (zero per-frame alloc)
 *
 * Bit-transparent bypass when all transition parameters and gain are neutral.
 */
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
class AutomixEchoProcessor : AudioProcessor {

    @Volatile var gainTarget: Float = 1f
    @Volatile var echoDelayMs: Int = 400
    @Volatile var echoFeedback: Float = 0.45f
    @Volatile var echoMix: Float = 0f
    @Volatile var echoDamping: Float = 0.55f
    @Volatile var inputEngaged: Boolean = true

    @Volatile private var targetBassCut: Float = 0f
    @Volatile private var targetLpfCutoffHz: Float = 20000f
    @Volatile private var targetLpfQ: Float = 0.7071f
    @Volatile private var targetHpfMix: Float = 0f
    @Volatile private var targetHpfQ: Float = 0.7071f
    @Volatile private var targetVocalDuck: Float = 0f
    @Volatile private var targetBrakeActive: Boolean = false
    @Volatile private var targetBrakeRate: Float = 1f

    private var currentBassCut: Float = 0f
    private var currentLpfCutoffHz: Float = 20000f
    private var currentLpfQ: Float = 0.7071f
    private var currentHpfMix: Float = 0f
    private var currentHpfQ: Float = 0.7071f
    private var currentVocalDuck: Float = 0f
    private var brakeActive: Boolean = false
    private var currentBrakeRate: Float = 1f
    private var limiterGain: Float = 1f
    private var processedFrames: Long = 0L

    private class Biquad {
        var b0 = 1f; var b1 = 0f; var b2 = 0f; var a1 = 0f; var a2 = 0f
        private var z1 = FloatArray(2)
        private var z2 = FloatArray(2)

        fun ensureChannels(ch: Int) {
            if (z1.size < ch) {
                z1 = FloatArray(ch)
                z2 = FloatArray(ch)
            }
        }

        fun setUnity() { b0 = 1f; b1 = 0f; b2 = 0f; a1 = 0f; a2 = 0f }

        fun resetState() { z1.fill(0f); z2.fill(0f) }

        fun setLowPass(sampleRate: Float, cutoffHz: Float, q: Float) {
            val w0 = 2.0 * PI * cutoffHz / sampleRate
            val cosW0 = cos(w0)
            val alpha = sin(w0) / (2.0 * q)
            val a0 = 1.0 + alpha
            b0 = ((1.0 - cosW0) * 0.5 / a0).toFloat()
            b1 = ((1.0 - cosW0) / a0).toFloat()
            b2 = b0
            a1 = (-2.0 * cosW0 / a0).toFloat()
            a2 = ((1.0 - alpha) / a0).toFloat()
        }

        fun setHighPass(sampleRate: Float, cutoffHz: Float, q: Float) {
            val w0 = 2.0 * PI * cutoffHz / sampleRate
            val cosW0 = cos(w0)
            val alpha = sin(w0) / (2.0 * q)
            val a0 = 1.0 + alpha
            b0 = ((1.0 + cosW0) * 0.5 / a0).toFloat()
            b1 = (-(1.0 + cosW0) / a0).toFloat()
            b2 = b0
            a1 = (-2.0 * cosW0 / a0).toFloat()
            a2 = ((1.0 - alpha) / a0).toFloat()
        }

        fun setLowShelf(sampleRate: Float, freqHz: Float, gainDb: Float) {
            val a = 10.0.pow(gainDb / 40.0)
            val w0 = 2.0 * PI * freqHz / sampleRate
            val cosW0 = cos(w0)
            val alpha = sin(w0) / 2.0 * sqrt(2.0)
            val twoSqrtAAlpha = 2.0 * sqrt(a) * alpha
            val a0 = (a + 1.0) + (a - 1.0) * cosW0 + twoSqrtAAlpha
            b0 = (a * ((a + 1.0) - (a - 1.0) * cosW0 + twoSqrtAAlpha) / a0).toFloat()
            b1 = (2.0 * a * ((a - 1.0) - (a + 1.0) * cosW0) / a0).toFloat()
            b2 = (a * ((a + 1.0) - (a - 1.0) * cosW0 - twoSqrtAAlpha) / a0).toFloat()
            a1 = (-2.0 * ((a - 1.0) + (a + 1.0) * cosW0) / a0).toFloat()
            a2 = (((a + 1.0) + (a - 1.0) * cosW0 - twoSqrtAAlpha) / a0).toFloat()
        }

        fun setPeaking(sampleRate: Float, freqHz: Float, q: Float, gainDb: Float) {
            val a = 10.0.pow(gainDb / 40.0)
            val w0 = 2.0 * PI * freqHz / sampleRate
            val cosW0 = cos(w0)
            val alpha = sin(w0) / (2.0 * q)
            val a0 = 1.0 + alpha / a
            b0 = ((1.0 + alpha * a) / a0).toFloat()
            b1 = (-2.0 * cosW0 / a0).toFloat()
            b2 = ((1.0 - alpha * a) / a0).toFloat()
            a1 = (-2.0 * cosW0 / a0).toFloat()
            a2 = ((1.0 - alpha / a) / a0).toFloat()
        }

        fun process(ch: Int, x: Float): Float {
            val y = b0 * x + z1[ch]
            z1[ch] = b1 * x - a1 * y + z2[ch]
            z2[ch] = b2 * x - a2 * y
            return y
        }
    }

    private val lpfBiquad = Biquad()
    private val bassBiquad = Biquad()
    private val vocalBiquad = Biquad()
    private val hpfBiquad = Biquad()

    private var format: AudioFormat = AudioFormat.NOT_SET
    private var lines: Array<FloatArray> = emptyArray()
    private var lineCapacity = 0
    private var pos = 0
    private var dampState = FloatArray(0)
    private var brakeLines: Array<FloatArray> = emptyArray()
    private var brakeCapacity = 0
    private var brakeWritePos = 0
    private var brakeReadPos = 0.0
    private var gainSmooth = 1f
    private var reusableOutBuffer: ByteBuffer = EMPTY_BUFFER
    private var pendingOut: ByteBuffer = EMPTY_BUFFER
    private var inputEnded = false
    private var tailDrained = true
    private var echoTailPending = false
    private var generatingTail = false
    private var frameOut = FloatArray(8)

    /** Update outgoing deck DJ filters for [tool] at normalized progress [0..1]. */
    fun updateOutgoing(progress: Float, tool: TransitionTool, vocalDucking: Boolean = false, energyLift: Boolean = true) {
        val t = progress.coerceIn(0f, 1f)
        targetLpfQ = if (tool == TransitionTool.FILTER_SWEEP) 1.45f else 0.7071f
        targetHpfQ = if (tool == TransitionTool.FILTER_SWEEP) 1.45f else 0.7071f
        targetBrakeActive = false
        targetBrakeRate = 1f
        targetVocalDuck = if (vocalDucking) when {
            t < 0.15f -> (t / 0.15f) * 0.65f
            t < 0.70f -> 0.65f
            else -> 0.65f * ((1f - t) / 0.30f).coerceIn(0f, 1f)
        } else 0f

        when (tool) {
            TransitionTool.BASS_SWAP -> {
                targetBassCut = when {
                    t < 0.42f -> 0f
                    t < 0.54f -> ((t - 0.42f) / 0.12f) * 0.95f
                    else -> 0.95f
                }.coerceIn(0f, 0.96f)
                targetLpfCutoffHz = if (t < 0.38f) 20000f else {
                    val f = ((t - 0.38f) / 0.62f).coerceIn(0f, 1f)
                    (15000.0 * (260.0 / 15000.0).pow(f.toDouble())).toFloat().coerceIn(260f, 20000f)
                }
                targetHpfMix = 0f
            }
            TransitionTool.FILTER_SWEEP -> {
                if (energyLift) {
                    targetBassCut = (t / 0.42f).coerceIn(0f, 0.94f)
                    targetHpfMix = if (t < 0.15f) 0f else ((t - 0.15f) / 0.65f * 0.85f).coerceIn(0f, 0.85f)
                    targetLpfCutoffHz = if (t < 0.65f) 20000f else {
                        val f = ((t - 0.65f) / 0.35f).coerceIn(0f, 1f)
                        (14000.0 * (800.0 / 14000.0).pow(f.toDouble())).toFloat()
                    }
                } else {
                    // Energy cool: resonant LPF wash (Sona FILTER_ECHO_WASH) without rising HPF.
                    targetBassCut = (t / 0.50f).coerceIn(0f, 0.94f)
                    targetHpfMix = 0f
                    targetLpfCutoffHz = if (t < 0.25f) 20000f else {
                        val f = ((t - 0.25f) / 0.70f).coerceIn(0f, 1f)
                        (18000.0 * (380.0 / 18000.0).pow(f.toDouble())).toFloat().coerceIn(380f, 20000f)
                    }
                }
            }
            TransitionTool.VINYL_BRAKE -> {
                if (t >= 0.58f) {
                    targetBrakeActive = true
                    val bf = ((t - 0.58f) / 0.42f).coerceIn(0f, 1f)
                    targetBrakeRate = (1f - bf).pow(1.4f).coerceIn(0.08f, 1f)
                }
                targetBassCut = if (t < 0.50f) 0f else ((t - 0.50f) / 0.25f * 0.85f).coerceIn(0f, 0.85f)
                targetLpfCutoffHz = if (t < 0.55f) 20000f else {
                    val f = ((t - 0.55f) / 0.45f).coerceIn(0f, 1f)
                    (18000.0 * (120.0 / 18000.0).pow(f.toDouble())).toFloat().coerceIn(120f, 20000f)
                }
                targetHpfMix = 0f
            }
            else -> {
                targetBassCut = 0f
                targetHpfMix = 0f
                targetLpfCutoffHz = 20000f
            }
        }
    }

    /** Update incoming deck DJ filters for [tool] at normalized progress [0..1]. */
    fun updateIncoming(progress: Float, tool: TransitionTool, vocalDucking: Boolean = false) {
        val t = progress.coerceIn(0f, 1f)
        targetBrakeActive = false
        targetBrakeRate = 1f
        targetLpfQ = 0.7071f
        targetHpfQ = 0.7071f
        targetVocalDuck = if (vocalDucking) 0.35f * (1f - t) else 0f
        when (tool) {
            TransitionTool.BASS_SWAP -> {
                targetBassCut = when {
                    t < 0.44f -> 0.94f
                    t < 0.54f -> 0.94f * (1f - (t - 0.44f) / 0.10f)
                    else -> 0f
                }.coerceIn(0f, 0.96f)
                targetHpfMix = if (t < 0.40f) ((1f - t / 0.40f) * 0.55f).coerceIn(0f, 0.55f) else 0f
                targetLpfCutoffHz = 20000f
            }
            TransitionTool.FILTER_SWEEP -> {
                targetBassCut = when {
                    t < 0.46f -> 0.94f
                    t < 0.54f -> 0.94f * (1f - (t - 0.46f) / 0.08f)
                    else -> 0f
                }.coerceIn(0f, 0.96f)
                targetHpfMix = if (t < 0.44f) ((1f - t / 0.44f) * 0.55f).coerceIn(0f, 0.55f) else 0f
                targetLpfCutoffHz = 20000f
            }
            TransitionTool.VINYL_BRAKE -> {
                targetBassCut = if (t < 0.55f) 0.75f * (1f - t / 0.55f) else 0f
                targetHpfMix = 0f
                targetLpfCutoffHz = 20000f
            }
            else -> {
                targetBassCut = 0f
                targetHpfMix = 0f
                targetLpfCutoffHz = 20000f
            }
        }
    }

    /** Release all transition EQ/brake/echo controls back to neutral. */
    fun releaseTransition() {
        targetBassCut = 0f
        targetLpfCutoffHz = 20000f
        targetLpfQ = 0.7071f
        targetHpfMix = 0f
        targetHpfQ = 0.7071f
        targetVocalDuck = 0f
        targetBrakeActive = false
        targetBrakeRate = 1f
        echoMix = 0f
        inputEngaged = true
    }

    override fun configure(input: AudioFormat): AudioFormat {
        if (input.encoding != C.ENCODING_PCM_16BIT || input.channelCount < 1 || input.channelCount > 8)
            throw AudioProcessor.UnhandledAudioFormatException(input)
        format = input
        allocate()
        return input
    }

    override fun isActive(): Boolean = format != AudioFormat.NOT_SET

    private fun allocate() {
        val rate = format.sampleRate.coerceAtLeast(8000)
        // Allocate max 2.1s delay buffer once per format so applyDelay never reallocates on Main thread.
        val cap = (rate * 21 / 10).coerceAtLeast(1)
        if (cap != lineCapacity || lines.size != format.channelCount) {
            lineCapacity = cap
            lines = Array(format.channelCount) { FloatArray(cap) }
            dampState = FloatArray(format.channelCount)
            pos = 0
        }
        val bCap = (rate * 21 / 10).coerceAtLeast(1)
        if (bCap != brakeCapacity || brakeLines.size != format.channelCount) {
            brakeCapacity = bCap
            brakeLines = Array(format.channelCount) { FloatArray(bCap) }
            brakeWritePos = 0
            brakeReadPos = 0.0
        }
        lpfBiquad.ensureChannels(format.channelCount)
        bassBiquad.ensureChannels(format.channelCount)
        vocalBiquad.ensureChannels(format.channelCount)
        hpfBiquad.ensureChannels(format.channelCount)
        if (frameOut.size < format.channelCount) frameOut = FloatArray(format.channelCount)
    }

    /** Safe to call from Main thread — only updates the volatile delay ms. */
    fun applyDelay(delayMs: Int) {
        echoDelayMs = delayMs
    }

    private fun ensureOutputBuffer(capacityBytes: Int): ByteBuffer {
        if (reusableOutBuffer.capacity() < capacityBytes) {
            reusableOutBuffer = ByteBuffer.allocateDirect(capacityBytes).order(ByteOrder.LITTLE_ENDIAN)
        } else {
            reusableOutBuffer.clear()
        }
        return reusableOutBuffer
    }

    override fun queueInput(input: ByteBuffer) {
        val remaining = input.remaining()
        if (remaining == 0) return
        val chs = format.channelCount
        val frames = remaining / (chs * 2)
        if (frames <= 0) {
            input.position(input.limit())
            return
        }
        val outBuf = ensureOutputBuffer(frames * chs * 2)
        val mix = echoMix
        val fb = echoFeedback
        val damp = echoDamping
        val engaged = inputEngaged
        val eqIdle = currentBassCut < 0.002f && targetBassCut < 0.002f &&
            currentLpfCutoffHz >= 19000f && targetLpfCutoffHz >= 19000f &&
            currentHpfMix < 0.002f && targetHpfMix < 0.002f &&
            currentVocalDuck < 0.002f && targetVocalDuck < 0.002f &&
            !brakeActive && !targetBrakeActive
        val bypass = mix <= 0f && tailDrained && eqIdle && limiterGain > 0.999f
        if (bypass && gainSmooth == 1f && gainTarget == 1f) {
            outBuf.put(input)
            outBuf.flip()
            pendingOut = outBuf
            return
        }

        val sampleRate = format.sampleRate.toFloat().coerceAtLeast(8000f)
        val delayFrames = (format.sampleRate * echoDelayMs.coerceIn(32, 2000) / 1000).coerceIn(1, lineCapacity)
        val smoothK = (1.0 - exp(-1.0 / (sampleRate * 0.02))).toFloat()
        val filterK = (1.0 - exp(-1.0 / (sampleRate * 0.006))).toFloat()
        val limiterRel = (1.0 - exp(-1.0 / (sampleRate * 0.12))).toFloat()
        val echoActive = mix > 0f || !tailDrained

        val tBass = targetBassCut
        val tLpf = targetLpfCutoffHz.coerceIn(80f, 20000f)
        val tLpfQ = targetLpfQ.coerceIn(0.5f, 3.0f)
        val tHpf = targetHpfMix
        val tHpfQ = targetHpfQ.coerceIn(0.5f, 3.0f)
        val tDuck = targetVocalDuck
        val wantBrake = targetBrakeActive
        val brakeTarget = targetBrakeRate.coerceIn(0.08f, 1f)

        for (f in 0 until frames) {
            gainSmooth += (gainTarget - gainSmooth) * smoothK
            currentBassCut += (tBass - currentBassCut) * filterK
            currentLpfCutoffHz += (tLpf - currentLpfCutoffHz) * filterK
            currentLpfQ += (tLpfQ - currentLpfQ) * filterK
            currentHpfMix += (tHpf - currentHpfMix) * filterK
            currentHpfQ += (tHpfQ - currentHpfQ) * filterK
            currentVocalDuck += (tDuck - currentVocalDuck) * filterK

            if ((processedFrames and 31L) == 0L) {
                if (currentLpfCutoffHz >= 19000f) lpfBiquad.setUnity()
                else lpfBiquad.setLowPass(sampleRate, currentLpfCutoffHz.coerceIn(80f, sampleRate * 0.45f), currentLpfQ)

                if (currentBassCut < 0.002f) bassBiquad.setUnity()
                else bassBiquad.setLowShelf(sampleRate, 240f, -26f * currentBassCut)

                if (currentVocalDuck < 0.002f) vocalBiquad.setUnity()
                else vocalBiquad.setPeaking(sampleRate, 1800f, 0.85f, -11f * (currentVocalDuck / 0.65f))

                if (currentHpfMix < 0.002f) hpfBiquad.setUnity()
                else {
                    val hpfHz = (20.0 * 180.0.pow(currentHpfMix.toDouble())).toFloat().coerceAtMost(sampleRate * 0.45f)
                    hpfBiquad.setHighPass(sampleRate, hpfHz, currentHpfQ)
                }
            }

            if (wantBrake && !brakeActive) {
                brakeActive = true
                brakeReadPos = brakeWritePos.toDouble()
                currentBrakeRate = 1f
            } else if (!wantBrake && brakeActive) {
                brakeActive = false
                currentBrakeRate = 1f
            }
            if (brakeActive) currentBrakeRate += (brakeTarget - currentBrakeRate) * filterK

            val tailFade = if (generatingTail) {
                val rem = 1f - f.toFloat() / frames
                rem * rem
            } else 1f

            var peak = 0f
            val readIdx = (pos - delayFrames + lineCapacity) % lineCapacity
            val idx0 = brakeReadPos.toInt() % brakeCapacity
            val idx1 = (idx0 + 1) % brakeCapacity
            val frac = (brakeReadPos - floor(brakeReadPos)).toFloat()

            for (ch in 0 until chs) {
                val raw = input.short.toInt() / 32768f
                brakeLines[ch][brakeWritePos] = raw
                val src = if (brakeActive) {
                    brakeLines[ch][idx0] + (brakeLines[ch][idx1] - brakeLines[ch][idx0]) * frac
                } else raw

                val eqd = if (eqIdle) src else {
                    val lp = lpfBiquad.process(ch, src)
                    val bass = bassBiquad.process(ch, lp)
                    val voc = vocalBiquad.process(ch, bass)
                    hpfBiquad.process(ch, voc)
                }

                val out = if (!echoActive) {
                    eqd * gainSmooth
                } else {
                    val line = lines[ch]
                    val tap = line[readIdx]
                    val filtered = dampState[ch] + damp * (tap - dampState[ch])
                    dampState[ch] = filtered
                    line[pos] = if (engaged) eqd + filtered * fb else filtered * fb
                    if (tap * mix > 0.001f || abs(filtered * fb) > 0.0005f) tailDrained = false
                    (eqd + tap * mix * tailFade) * gainSmooth
                }
                frameOut[ch] = out
                val a = abs(out)
                if (a > peak) peak = a
            }
            if (brakeActive) brakeReadPos = (brakeReadPos + currentBrakeRate) % brakeCapacity
            brakeWritePos = (brakeWritePos + 1) % brakeCapacity
            if (echoActive) pos = (pos + 1) % lineCapacity

            val allowed = if (peak > 0.95f) 0.95f / peak else 1f
            limiterGain = if (allowed < limiterGain) allowed
            else if (allowed - limiterGain < 0.001f) allowed
            else limiterGain + (allowed - limiterGain) * limiterRel

            for (ch in 0 until chs) {
                val raw = frameOut[ch] * limiterGain
                val absR = abs(raw)
                val limited = if (absR > 0.95f) {
                    kotlin.math.sign(raw) * (0.95f + 0.05f * kotlin.math.tanh(((absR - 0.95f) / 0.05f).toDouble()).toFloat())
                } else raw
                outBuf.putShort((limited * 32767f).toInt().coerceIn(-32768, 32767).toShort())
            }
            processedFrames++
        }
        if (mix <= 0f && !tailDrained) {
            var maxTap = 0f
            for (line in lines) for (v in line) if (abs(v) > maxTap) maxTap = abs(v)
            if (maxTap < 0.0005f) tailDrained = true
        } else if (mix > 0f) tailDrained = false

        outBuf.flip()
        pendingOut = outBuf
    }

    override fun getOutput(): ByteBuffer {
        if (pendingOut.remaining() == 0 && echoTailPending) {
            echoTailPending = false
            val rate = format.sampleRate.coerceAtLeast(8000)
            val frames = (rate * (echoDelayMs * 4).coerceAtMost(2000) / 1000).coerceAtLeast(1)
            val silence = ByteBuffer.allocate(frames * format.channelCount * 2).order(ByteOrder.LITTLE_ENDIAN)
            generatingTail = true
            try { queueInput(silence) } finally { generatingTail = false }
        }
        val out = pendingOut
        pendingOut = EMPTY_BUFFER
        return out
    }

    override fun queueEndOfStream() {
        inputEnded = true
        echoTailPending = echoMix > 0.01f && !tailDrained
    }

    override fun isEnded(): Boolean = inputEnded && !echoTailPending && pendingOut.remaining() == 0

    override fun flush() {
        pendingOut = EMPTY_BUFFER
        inputEnded = false
        echoTailPending = false
        for (line in lines) line.fill(0f)
        for (b in brakeLines) b.fill(0f)
        dampState.fill(0f)
        pos = 0
        brakeWritePos = 0
        brakeReadPos = 0.0
        tailDrained = true
        gainSmooth = gainTarget
        currentBassCut = 0f
        currentLpfCutoffHz = 20000f
        currentHpfMix = 0f
        currentVocalDuck = 0f
        brakeActive = false
        currentBrakeRate = 1f
        limiterGain = 1f
        processedFrames = 0L
        lpfBiquad.setUnity(); lpfBiquad.resetState()
        bassBiquad.setUnity(); bassBiquad.resetState()
        vocalBiquad.setUnity(); vocalBiquad.resetState()
        hpfBiquad.setUnity(); hpfBiquad.resetState()
    }

    override fun reset() {
        releaseTransition()
        flush()
        format = AudioFormat.NOT_SET
        lines = emptyArray()
        lineCapacity = 0
        brakeLines = emptyArray()
        brakeCapacity = 0
    }

    private companion object {
        val EMPTY_BUFFER: ByteBuffer = ByteBuffer.allocateDirect(0).order(ByteOrder.LITTLE_ENDIAN)
    }
}

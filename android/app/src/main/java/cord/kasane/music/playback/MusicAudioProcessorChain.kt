package cord.kasane.music.playback

import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.SonicAudioProcessor
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.audio.DefaultAudioSink
import androidx.media3.exoplayer.audio.SilenceSkippingAudioProcessor

/** Detect before EQ/headroom: reducing gain must never turn quiet music into skippable silence. */
@UnstableApi
internal class MusicAudioProcessorChain(
    private val taps: Array<AudioProcessor>,
    private val effects: Array<AudioProcessor>,
    private val silence: SilenceSkippingAudioProcessor = SilenceSkippingAudioProcessor(
        800_000L, 0.2f, 200_000L, 10, 32.toShort()),
    private val sonic: SonicAudioProcessor = SonicAudioProcessor(),
) : DefaultAudioSink.DefaultAudioProcessorChain(emptyArray(), silence, sonic) {
    override fun getAudioProcessors(): Array<AudioProcessor> = arrayOf(*taps, silence, *effects, sonic)
}

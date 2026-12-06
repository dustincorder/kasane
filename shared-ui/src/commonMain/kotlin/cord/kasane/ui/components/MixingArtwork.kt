package cord.kasane.ui.components

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import cord.kasane.music.automix.LiveTransition

/** Both images preload at overlap start; opacity follows audio progress, not an EOF timer. */
@Composable
fun MixingArtwork(uri: String?, transition: LiveTransition?, modifier: Modifier, shape: Shape, minPixels: Int = 0) {
    Box(modifier) {
        TrackArtwork(transition?.outgoing?.thumbnailUri ?: uri, Modifier.fillMaxSize(), shape, minPixels)
        if (transition != null) {
            val opacity by animateFloatAsState(transition.progress.coerceIn(0f, 1f),
                cord.kasane.ui.theme.KasaneMotion.effectsFast(), label = "Audio transition artwork")
            TrackArtwork(transition.incoming.thumbnailUri,
                Modifier.fillMaxSize().graphicsLayer { alpha = opacity }, shape, minPixels)
        }
    }
}

package cord.kasane.ui.components

import cord.kasane.studio.components.StudioIcon

import cord.kasane.studio.theme.Studio
import cord.kasane.studio.icons.KasaneIcons

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import cord.kasane.music.provider.ArtworkSizing

/** Platform image source (network + decode + caches). Android and desktop each provide one. */
interface ArtworkLoader {
    /** The cached bitmap for [url], if already decoded; lets recomposition skip the loading frame. */
    fun peek(url: String): ImageBitmap?
    suspend fun load(url: String): ImageBitmap?
    fun peekAny(urls: List<String>, targetPx: Int = 0): ImageBitmap? = urls.firstNotNullOfOrNull(::peek)
    suspend fun loadAny(urls: List<String>, targetPx: Int = 0): ImageBitmap? = urls.firstNotNullOfOrNull { load(it) }
}

val LocalArtworkLoader = staticCompositionLocalOf<ArtworkLoader?> { null }

/**
 * Draws a cover at the resolution it is shown at. YouTube serves the same image at any size, so the request is
 * rewritten to the next size bucket above the measured pixel size (see [ArtworkSizing]) instead of upscaling a
 * 120px thumbnail. [minPixels] lets a hero cover ask for more than its current layout size.
 */
@Composable
fun TrackArtwork(uri: String?, modifier: Modifier = Modifier, shape: Shape = RoundedCornerShape(8.dp), minPixels: Int = 0) {
    BoxWithConstraints(modifier.clip(shape).background(Studio.colors.track), contentAlignment = Alignment.Center) {
        val loader = LocalArtworkLoader.current
        val measured = maxOf(if (constraints.hasBoundedWidth) constraints.maxWidth else 0, if (constraints.hasBoundedHeight) constraints.maxHeight else 0)
        val pixels = maxOf((measured * 3) / 2, minPixels, 360)
        val decodeTargetPx = if (measured > 0) measured else minPixels
        val candidates = uri?.takeIf { it.isNotBlank() }?.let { ArtworkSizing.candidates(it, pixels) }.orEmpty()
        val bitmap by produceState(candidates.takeIf { it.isNotEmpty() }?.let { loader?.peekAny(it, decodeTargetPx) }, candidates, decodeTargetPx, loader) {
            value = if (candidates.isEmpty()) null else loader?.loadAny(candidates, decodeTargetPx) ?: value
        }
        val image = bitmap
        // On Skia, FilterQuality.Medium enables mipmaps while High uses non-mipmapped Mitchell cubic resampling.
        if (image != null) Image(image, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop, filterQuality = FilterQuality.Medium)
        else Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            StudioIcon(KasaneIcons.MusicNote, Studio.colors.inkSecondary)
        }
    }
}

/** YouTube Music's system "Liked songs" playlist id (browse id VLLM, playlist LM). */
const val LIKED_SONGS_PLAYLIST_ID = "VLLM"

/**
 * The subtitle a list row should show: system auto-playlists (Liked songs and friends) arrive with
 * YouTube's raw "Auto playlist" byline — unhelpful — so they get the service credit YouTube Music
 * itself displays; everything else keeps its own subtitle, falling back to the kind label.
 */
val cord.kasane.music.model.CatalogItem.displaySubtitle: String
    get() = when {
        id == LIKED_SONGS_PLAYLIST_ID -> "YouTube Music"
        subtitle.isBlank() -> kind.label
        subtitle.equals("Auto playlist", ignoreCase = true) -> "YouTube Music"
        else -> subtitle
    }

/**
 * Tile for the system "Liked songs" playlist: it has no server cover of its own, so it gets a
 * heart on the accent container — same marker YouTube Music itself uses — instead of a generic note.
 */
@Composable
fun LikedSongsArtwork(modifier: Modifier = Modifier, shape: Shape = RoundedCornerShape(8.dp)) {
    Box(modifier.clip(shape).background(Studio.colors.control), contentAlignment = Alignment.Center) {
        StudioIcon(KasaneIcons.FavoriteFilled, Studio.colors.inkSecondary, modifier = Modifier.fillMaxSize(0.42f))
    }
}


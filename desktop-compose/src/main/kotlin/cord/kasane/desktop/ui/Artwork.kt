package cord.kasane.desktop.ui

import androidx.compose.foundation.border
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import cord.kasane.ui.components.ArtworkLoader
import cord.kasane.ui.components.TrackArtwork
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import okhttp3.OkHttpClient
import okhttp3.Request
import org.jetbrains.skia.Image as SkiaImage

/** Desktop image source for the shared artwork component: OkHttp, Skia decode, in-memory LRU. */
class DesktopArtworkLoader(private val http: OkHttpClient) : ArtworkLoader {
    private val loaderScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val cache = object : LinkedHashMap<String, ImageBitmap>(256, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, ImageBitmap>?) = size > 400
    }
    private val inflight = HashMap<String, Deferred<ImageBitmap?>>()

    override fun peek(url: String): ImageBitmap? = synchronized(cache) { cache[url] }

    override suspend fun load(url: String): ImageBitmap? {
        peek(url)?.let { return it }
        val job = synchronized(inflight) {
            peek(url)?.let { return it }
            inflight[url] ?: loaderScope.async {
                try {
                    fetch(url) ?: run {
                        delay(250)
                        fetch(url)
                    }
                } finally {
                    synchronized(inflight) { inflight.remove(url) }
                }
            }.also { inflight[url] = it }
        }
        return job.await()
    }

    private fun fetch(url: String): ImageBitmap? = runCatching {
        if (url.startsWith("file:")) SkiaImage.makeFromEncoded(java.io.File(java.net.URI(url)).readBytes()).toComposeImageBitmap()
        else http.newCall(Request.Builder().url(url).build()).execute().use { r ->
            if (!r.isSuccessful) null else r.body?.bytes()?.let { SkiaImage.makeFromEncoded(it).toComposeImageBitmap() }
        }
    }.getOrNull()?.also { image ->
        synchronized(cache) { cache[url] = image }
    }
}

@Composable
fun Artwork(url: String?, size: Dp, shape: Shape, modifier: Modifier = Modifier) =
    TrackArtwork(
        url,
        modifier
            .size(size)
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.38f), shape),
        shape,
    )

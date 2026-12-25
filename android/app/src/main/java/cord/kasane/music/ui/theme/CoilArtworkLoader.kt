package cord.kasane.music.ui.theme

import android.content.Context
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.core.graphics.drawable.toBitmap
import coil.imageLoader
import coil.request.ImageRequest
import coil.size.Scale
import coil.size.Size
import cord.kasane.ui.components.ArtworkLoader

/** Shared artwork components draw through Coil, so memory and disk caches stay the app-wide ones. */
class CoilArtworkLoader(private val context: Context) : ArtworkLoader {
    private val decoded = object : LinkedHashMap<String, ImageBitmap>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, ImageBitmap>?) = size > 64
    }

    private fun cacheKey(url: String, targetPx: Int): String = if (targetPx > 0) "$url@$targetPx" else url

    override fun peek(url: String): ImageBitmap? = synchronized(decoded) { decoded[cacheKey(url, 0)] }

    override suspend fun load(url: String): ImageBitmap? = loadSized(url, 0)

    override fun peekAny(urls: List<String>, targetPx: Int): ImageBitmap? =
        synchronized(decoded) { urls.firstNotNullOfOrNull { decoded[cacheKey(it, targetPx)] } }

    override suspend fun loadAny(urls: List<String>, targetPx: Int): ImageBitmap? {
        peekAny(urls, targetPx)?.let { return it }
        return urls.firstNotNullOfOrNull { loadSized(it, targetPx) }
    }

    private suspend fun loadSized(url: String, targetPx: Int): ImageBitmap? {
        val key = cacheKey(url, targetPx)
        synchronized(decoded) { decoded[key] }?.let { return it }
        val builder = ImageRequest.Builder(context).data(url).allowHardware(false)
        if (targetPx > 0) builder.size(Size(targetPx, targetPx)).scale(Scale.FILL)
        val result = context.imageLoader.execute(builder.build())
        val image = result.drawable?.toBitmap()?.asImageBitmap() ?: return null
        synchronized(decoded) { decoded[key] = image }
        return image
    }
}

package cord.kasane.desktop.ui

import cord.kasane.studio.theme.Studio

import androidx.compose.foundation.border
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.asComposeImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import cord.kasane.music.provider.ArtworkSizing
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
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.Canvas
import org.jetbrains.skia.FilterMipmap
import org.jetbrains.skia.FilterMode
import org.jetbrains.skia.Image as SkiaImage
import org.jetbrains.skia.MipmapMode
import org.jetbrains.skia.Rect
import org.jetbrains.skia.impl.use
import kotlin.math.roundToInt

/** Desktop image source for the shared artwork component: OkHttp, mipmapped Skia decode, in-memory LRU. */
class DesktopArtworkLoader(private val http: OkHttpClient) : ArtworkLoader {
    private data class DecodedArtwork(val bitmap: ImageBitmap, val sourceWidth: Int, val sourceHeight: Int)

    private val loaderScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val cache = object : LinkedHashMap<String, ImageBitmap>(256, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, ImageBitmap>?) = size > 400
    }
    private val inflight = HashMap<String, Deferred<DecodedArtwork?>>()

    private fun normalizeTargetPx(targetPx: Int): Int = when {
        targetPx <= 0 -> 0
        targetPx <= 256 -> targetPx
        else -> (((targetPx + 31) / 32) * 32).coerceAtMost(ArtworkSizing.MAX_PX)
    }

    private fun cacheKey(url: String, normTarget: Int): String = if (normTarget > 0) "$url@$normTarget" else url

    override fun peek(url: String): ImageBitmap? = synchronized(cache) { cache[cacheKey(url, 0)] }

    override suspend fun load(url: String): ImageBitmap? {
        peek(url)?.let { return it }
        return loadDecoded(url, 0, cacheResult = true)?.bitmap
    }

    override fun peekAny(urls: List<String>, targetPx: Int): ImageBitmap? {
        val norm = normalizeTargetPx(targetPx)
        return synchronized(cache) { urls.firstNotNullOfOrNull { cache[cacheKey(it, norm)] } }
    }

    override suspend fun loadAny(urls: List<String>, targetPx: Int): ImageBitmap? {
        if (urls.isEmpty()) return null
        val norm = normalizeTargetPx(targetPx)
        peekAny(urls, norm)?.let { return it }
        for ((idx, url) in urls.withIndex()) {
            val isFallback = idx < urls.lastIndex
            val decoded = loadDecoded(url, norm, cacheResult = false) ?: continue
            // Reject tiny YouTube 120×90 placeholder images using original source size before accepting.
            if (isFallback && (decoded.sourceWidth < 320 || decoded.sourceHeight < 240)) continue
            synchronized(cache) {
                cache[cacheKey(url, norm)] = decoded.bitmap
                if (url != urls.first()) cache[cacheKey(urls.first(), norm)] = decoded.bitmap
            }
            return decoded.bitmap
        }
        return null
    }

    private suspend fun loadDecoded(url: String, normTarget: Int, cacheResult: Boolean): DecodedArtwork? {
        val key = cacheKey(url, normTarget)
        val job = synchronized(inflight) {
            inflight[key] ?: loaderScope.async {
                try {
                    (fetchDecoded(url, normTarget) ?: run {
                        delay(250)
                        fetchDecoded(url, normTarget)
                    })?.also { decoded ->
                        if (cacheResult) synchronized(cache) { cache[key] = decoded.bitmap }
                    }
                } finally {
                    synchronized(inflight) { inflight.remove(key) }
                }
            }.also { inflight[key] = it }
        }
        return job.await()
    }

    private fun fetchDecoded(url: String, normTarget: Int): DecodedArtwork? = runCatching {
        val bytes = if (url.startsWith("file:")) {
            java.io.File(java.net.URI(url)).readBytes()
        } else {
            http.newCall(Request.Builder().url(url).build()).execute().use { r ->
                if (!r.isSuccessful) null else r.body?.bytes()
            }
        } ?: return@runCatching null
        SkiaImage.makeFromEncoded(bytes).use { image ->
            val srcW = image.width
            val srcH = image.height
            val shortSide = minOf(srcW, srcH)
            val bitmap = if (normTarget > 0 && shortSide > normTarget) {
                val scale = normTarget.toFloat() / shortSide.toFloat()
                val dstW = (srcW * scale).roundToInt().coerceAtLeast(1)
                val dstH = (srcH * scale).roundToInt().coerceAtLeast(1)
                val out = Bitmap()
                check(out.allocN32Pixels(dstW, dstH)) { "Cannot allocate ${dstW}x${dstH} artwork bitmap" }
                Canvas(out).use { canvas ->
                    canvas.drawImageRect(
                        image,
                        Rect.makeWH(srcW.toFloat(), srcH.toFloat()),
                        Rect.makeWH(dstW.toFloat(), dstH.toFloat()),
                        FilterMipmap(FilterMode.LINEAR, MipmapMode.LINEAR),
                        null,
                        false,
                    )
                }
                out.setImmutable().asComposeImageBitmap()
            } else {
                image.toComposeImageBitmap()
            }
            DecodedArtwork(bitmap, srcW, srcH)
        }
    }.getOrNull()
}

@Composable
fun Artwork(url: String?, size: Dp, shape: Shape, modifier: Modifier = Modifier) =
    TrackArtwork(
        url,
        modifier
            .size(size)
            .border(1.dp, Studio.colors.line.copy(alpha = 0.38f), shape),
        shape,
    )

package cord.kasane.music.provider

/**
 * YouTube Music returns artwork at the size of the row that asked for it: search rows carry `=w120-h120-l90-rj`,
 * even though the same image is served at any size from the same host. Requesting the size that will actually be
 * drawn keeps list thumbnails small and makes full-screen covers sharp, without scaling or filtering anything
 * client-side. URLs that are not Google-hosted, or that carry no size parameter, are returned untouched.
 */
object ArtworkSizing {
    /** Discrete sizes so equivalent requests share one image-cache entry instead of one per pixel count. */
    val BUCKETS = listOf(120, 240, 360, 544, 800, 1200)
    const val MAX_PX = 1200

    private val SQUARE_PARAM = Regex("""(^|-)w(\d+)((?:-[^-]+)*?)-h(\d+)(?=-|$)""")
    private val SINGLE_PARAM = Regex("""(^|-)s(\d+)(?=-|$)""")
    private val LOW_QUALITY = Regex("""(^|-)l([1-8]\d)(?=-|$)""")
    private val YTIMG_VIDEO = Regex(
        """^https://(?:i\d?\.ytimg\.com|img\.youtube\.com)/vi(?:_webp)?/([A-Za-z0-9_-]{11})/(?:default|mqdefault|hqdefault|sddefault|hq720|maxresdefault)\.(?:jpg|webp)(?:\?.*)?$""",
        RegexOption.IGNORE_CASE,
    )

    private fun splitGoogleParams(url: String): Triple<String, String, String>? {
        val host = url.substringAfter("://", "").substringBefore('/').substringBefore(':').lowercase()
        if (!host.endsWith(".googleusercontent.com") && !host.endsWith(".ggpht.com")) return null
        val qIdx = url.indexOf('?')
        val basePath = if (qIdx >= 0) url.substring(0, qIdx) else url
        val query = if (qIdx >= 0) url.substring(qIdx) else ""
        val eqIdx = basePath.indexOf('=', basePath.lastIndexOf('/') + 1)
        if (eqIdx < 0) return null
        val prefix = basePath.substring(0, eqIdx + 1)
        val params = basePath.substring(eqIdx + 1)
        return Triple(prefix, params, query)
    }

    private fun upgradeQuality(flags: String): String =
        LOW_QUALITY.replace(flags) { m -> "${m.groupValues[1]}l90" }

    fun isResizable(url: String): Boolean {
        val (_, params, _) = splitGoogleParams(url) ?: return false
        return SQUARE_PARAM.containsMatchIn(params) || SINGLE_PARAM.containsMatchIn(params)
    }

    fun bucketFor(pixels: Int): Int = BUCKETS.firstOrNull { it >= pixels } ?: MAX_PX

    /** The URL to request when the image will be drawn about [pixels] wide. Never asks for less than the URL already has. */
    fun sized(url: String, pixels: Int): String {
        val (prefix, params, query) = splitGoogleParams(url) ?: return url
        val target = bucketFor(pixels.coerceAtLeast(1))
        val updated = SQUARE_PARAM.find(params)?.let { m ->
            val current = maxOf(m.groupValues[2].toInt(), m.groupValues[4].toInt())
            val size = maxOf(target, current.coerceAtMost(MAX_PX))
            params.replaceRange(m.range, "${m.groupValues[1]}w$size${m.groupValues[3]}-h$size")
        } ?: SINGLE_PARAM.find(params)?.let { m ->
            val size = maxOf(target, m.groupValues[2].toInt().coerceAtMost(MAX_PX))
            params.replaceRange(m.range, "${m.groupValues[1]}s$size")
        } ?: return url
        return prefix + upgradeQuality(updated) + query
    }

    /**
     * Ordered artwork URL candidates for [pixels]:
     * - Google-hosted URLs rewrite directly to the requested bucket.
     * - `i.ytimg.com` / `img.youtube.com` video thumbnails try `maxresdefault.jpg` → `hq720.jpg` → original.
     */
    fun candidates(url: String, pixels: Int): List<String> {
        if (isResizable(url)) return listOf(sized(url, pixels))
        val match = YTIMG_VIDEO.matchEntire(url)
        if (match != null && pixels >= 240) {
            val id = match.groupValues[1]
            return listOf(
                "https://i.ytimg.com/vi/$id/maxresdefault.jpg",
                "https://i.ytimg.com/vi/$id/hq720.jpg",
                url,
            ).distinct()
        }
        return listOf(url)
    }
}

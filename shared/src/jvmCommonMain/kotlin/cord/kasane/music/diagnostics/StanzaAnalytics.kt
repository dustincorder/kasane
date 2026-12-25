package cord.kasane.music.diagnostics

import cord.kasane.music.lyrics.LyricsResolution
import cord.kasane.music.model.Track
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import okhttp3.CookieJar
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.util.concurrent.atomic.AtomicBoolean

/** Anonymous track + lyrics-availability signal sent to the Stanza lyrics database when opted in. */
@Serializable
data class StanzaTrackSignal(
    val trackId: String,
    val trackUrl: String,
    val title: String,
    val artist: String,
    val album: String? = null,
    val durationMs: Long,
    val videoType: String? = null,
    val isExplicit: Boolean = false,
    val lyricsStatus: String = "unrequested",
    val lyricsProvider: String? = null,
    val lyricsSyncKind: String? = null,
    val lyricsHasBackgroundVocals: Boolean = false,
    val lyricsLineCount: Int = 0,
)

/** Batch payload posted to the Stanza ingest endpoint. Contains zero user/device/session identifiers. */
@Serializable
data class StanzaIngestBatch(
    val schemaVersion: Int = 1,
    val platform: String,
    val appVersion: String,
    val events: List<StanzaTrackSignal>,
)

/**
 * Opt-in anonymous collector for the Stanza lyrics catalog.
 *
 * Strictly zero PII: no user ID, device ID, session ID, cookies, auth headers, emails, local file
 * paths, or exact play timestamps. Nothing is queued or sent while [enabled] is false,
 * [offlineOnly] is true, or [ingestUrl] is empty/invalid.
 *
 * Each counted play emits at most one signal per [trackId] inside a 24-hour window. Lyrics lookup
 * results never emit standalone events; they enrich an in-flight/pending play or wait in a bounded
 * cache for a subsequent counted play.
 */
class StanzaAnalytics(
    http: OkHttpClient,
    private val scope: CoroutineScope,
    platform: String,
    appVersion: String,
    private val enabled: () -> Boolean,
    private val offlineOnly: () -> Boolean,
    private val ingestUrl: () -> String?,
    private val allowLocalHttp: Boolean = false,
    private val nowMs: () -> Long = System::currentTimeMillis,
    private val batchSize: Int = DEFAULT_BATCH_SIZE,
    private val minFlushIntervalMs: Long = DEFAULT_FLUSH_INTERVAL_MS,
    private val maxDailyEvents: Int = DEFAULT_MAX_DAILY_EVENTS,
) {
    private data class CachedLyrics(val resolution: LyricsResolution, val timestampMs: Long)

    private val client = http.newBuilder().cookieJar(CookieJar.NO_COOKIES).build()
    private val platformValue = platform.trim().take(MAX_SHORT_LEN)
    private val appVersionValue = appVersion.trim().take(MAX_SHORT_LEN)

    private val lock = Any()
    private val pending = ArrayDeque<StanzaTrackSignal>()
    private val seen = object : LinkedHashMap<String, Long>(MAX_SEEN_IDS, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Long>?) = size > MAX_SEEN_IDS
    }
    private val recentLyrics = object : LinkedHashMap<String, CachedLyrics>(MAX_LYRICS_CACHE, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, CachedLyrics>?) = size > MAX_LYRICS_CACHE
    }
    private var scheduledFlushJob: Job? = null
    private val flushing = AtomicBoolean(false)
    private var dayStartMs = 0L
    private var sentToday = 0

    private val json = Json { encodeDefaults = true }

    internal fun isEligible(track: Track): Boolean =
        !track.isLocal &&
            VIDEO_ID_REGEX.matches(track.id) &&
            track.title.isNotBlank() &&
            track.artist.isNotBlank()

    private fun validEndpoint(): String? {
        val raw = ingestUrl()?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val url = raw.toHttpUrlOrNull() ?: return null
        return when {
            url.scheme == "https" -> url.toString()
            allowLocalHttp && url.scheme == "http" && (url.host == "127.0.0.1" || url.host == "localhost") -> url.toString()
            else -> null
        }
    }

    fun recordPlay(track: Track) {
        if (!enabled() || offlineOnly() || validEndpoint() == null || !isEligible(track)) return
        val now = nowMs()
        val flushNow = synchronized(lock) {
            pruneExpiredLocked(now)
            val prev = seen[track.id]
            if (prev != null && now - prev < DEDUPE_WINDOW_MS) return
            seen[track.id] = now
            val cached = recentLyrics[track.id]
            val base = baseSignal(track)
            val signal = if (cached != null && now - cached.timestampMs < DEDUPE_WINDOW_MS) {
                base.withLyrics(cached.resolution)
            } else {
                base
            }
            enqueueLocked(signal)
            if (pending.size >= batchSize) {
                scheduledFlushJob?.cancel()
                scheduledFlushJob = null
                true
            } else {
                scheduleFlushLocked()
                false
            }
        }
        if (flushNow) launchFlush()
    }

    fun recordLyrics(track: Track, resolution: LyricsResolution) {
        if (!enabled() || offlineOnly() || validEndpoint() == null || !isEligible(track)) return
        val now = nowMs()
        synchronized(lock) {
            pruneExpiredLocked(now)
            recentLyrics[track.id] = CachedLyrics(resolution, now)
            val existingIdx = pending.indexOfFirst { it.trackId == track.id }
            if (existingIdx >= 0) {
                pending[existingIdx] = pending[existingIdx].withLyrics(resolution)
            }
        }
    }

    /** Clears all buffered events, caches, and cancels any scheduled flush immediately (opt-out). */
    fun clear() {
        synchronized(lock) {
            scheduledFlushJob?.cancel()
            scheduledFlushJob = null
            pending.clear()
            seen.clear()
            recentLyrics.clear()
        }
    }

    suspend fun flushNow(): Boolean {
        if (!enabled() || offlineOnly()) return false
        val endpoint = validEndpoint() ?: return false
        if (!flushing.compareAndSet(false, true)) return false
        return try {
            val now = nowMs()
            val batch = synchronized(lock) {
                if (dayStartMs == 0L || now - dayStartMs >= DAY_MS) {
                    dayStartMs = now
                    sentToday = 0
                }
                val remaining = (maxDailyEvents - sentToday).coerceAtLeast(0)
                if (remaining == 0 || pending.isEmpty()) return false
                scheduledFlushJob?.cancel()
                scheduledFlushJob = null
                val count = minOf(batchSize, remaining, pending.size)
                buildList(count) { repeat(count) { add(pending.removeFirst()) } }
            }
            val payload = json.encodeToString(
                StanzaIngestBatch(
                    schemaVersion = 1,
                    platform = platformValue,
                    appVersion = appVersionValue,
                    events = batch,
                ),
            )
            val bytes = payload.toByteArray(Charsets.UTF_8)
            if (bytes.size > MAX_PAYLOAD_BYTES) {
                DiagLog.w("StanzaAnalytics", "ingest dropped oversized batch of ${batch.size} (${bytes.size} bytes)")
                return false
            }
            val req = Request.Builder()
                .url(endpoint)
                .header("User-Agent", "Kasane/$appVersionValue")
                .header("Accept", "application/json")
                .header("Accept-Encoding", "identity")
                .post(bytes.toRequestBody(JSON_MEDIA_TYPE))
                .build()
            // Re-check consent/offline right before hitting the network.
            if (!enabled() || offlineOnly()) return false
            val code = try {
                client.newCall(req).execute().use { it.code }
            } catch (e: IOException) {
                DiagLog.w("StanzaAnalytics", "ingest failed: ${e.javaClass.simpleName}")
                return false
            }
            val ok = code in 200..299
            if (ok) {
                synchronized(lock) { sentToday += batch.size }
                DiagLog.i("StanzaAnalytics", "ingest accepted ${batch.size} event(s) (HTTP $code)")
            } else {
                DiagLog.w("StanzaAnalytics", "ingest dropped batch of ${batch.size} (HTTP $code)")
            }
            ok
        } finally {
            flushing.set(false)
        }
    }

    private fun scheduleFlushLocked() {
        if (scheduledFlushJob?.isActive == true) return
        scheduledFlushJob = scope.launch(Dispatchers.IO) {
            delay(minFlushIntervalMs)
            flushNow()
        }
    }

    private fun launchFlush() {
        if (!enabled() || offlineOnly()) return
        scope.launch(Dispatchers.IO) { flushNow() }
    }

    private fun enqueueLocked(signal: StanzaTrackSignal) {
        while (pending.size >= MAX_PENDING) pending.removeFirst()
        pending.addLast(signal)
    }

    private fun pruneExpiredLocked(now: Long) {
        val seenIt = seen.entries.iterator()
        while (seenIt.hasNext()) {
            if (now - seenIt.next().value >= DEDUPE_WINDOW_MS) seenIt.remove()
        }
        val lyricsIt = recentLyrics.entries.iterator()
        while (lyricsIt.hasNext()) {
            if (now - lyricsIt.next().value.timestampMs >= DEDUPE_WINDOW_MS) lyricsIt.remove()
        }
    }

    private fun baseSignal(track: Track) = StanzaTrackSignal(
        trackId = track.id,
        trackUrl = "https://music.youtube.com/watch?v=${track.id}",
        title = track.title.trim().take(MAX_NAME_LEN),
        artist = track.artist.trim().take(MAX_NAME_LEN),
        album = track.album?.trim()?.takeIf { it.isNotEmpty() }?.take(MAX_NAME_LEN),
        durationMs = (track.durationSeconds * 1000.0).toLong().coerceIn(0L, MAX_DURATION_MS),
        videoType = track.videoType?.trim()?.takeIf { it.isNotEmpty() }?.take(MAX_SHORT_LEN),
        isExplicit = track.isExplicit,
    )

    private fun StanzaTrackSignal.withLyrics(resolution: LyricsResolution): StanzaTrackSignal = when (resolution) {
        is LyricsResolution.Found -> {
            val doc = resolution.document
            copy(
                lyricsStatus = "found",
                lyricsProvider = doc.providerId.trim().takeIf { it.isNotEmpty() }?.take(MAX_SHORT_LEN),
                lyricsSyncKind = doc.syncKind.name,
                lyricsHasBackgroundVocals = doc.lines.any {
                    it.isBackground || !it.backgroundText.isNullOrBlank() || it.backgroundWords.isNotEmpty()
                },
                lyricsLineCount = doc.lines.count { !it.isInstrumentalBreak }.coerceIn(0, MAX_LINE_COUNT),
            )
        }
        LyricsResolution.Absent -> copy(lyricsStatus = "absent", lyricsProvider = null, lyricsSyncKind = null, lyricsHasBackgroundVocals = false, lyricsLineCount = 0)
        is LyricsResolution.Unavailable -> copy(lyricsStatus = "unavailable", lyricsProvider = null, lyricsSyncKind = null, lyricsHasBackgroundVocals = false, lyricsLineCount = 0)
    }

    companion object {
        const val DEFAULT_BATCH_SIZE = 10
        const val DEFAULT_FLUSH_INTERVAL_MS = 15_000L
        const val DEFAULT_MAX_DAILY_EVENTS = 150
        private const val MAX_PENDING = 64
        private const val MAX_SEEN_IDS = 512
        private const val MAX_LYRICS_CACHE = 128
        private const val MAX_PAYLOAD_BYTES = 512 * 1024
        private const val MAX_NAME_LEN = 400
        private const val MAX_SHORT_LEN = 80
        private const val MAX_DURATION_MS = 604_800_000L
        private const val MAX_LINE_COUNT = 100_000
        private const val DAY_MS = 24L * 3600_000L
        private const val DEDUPE_WINDOW_MS = DAY_MS
        private val VIDEO_ID_REGEX = Regex("^[A-Za-z0-9_-]{11}$")
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
    }
}

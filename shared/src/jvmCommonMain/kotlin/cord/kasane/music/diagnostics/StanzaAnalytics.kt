package cord.kasane.music.diagnostics

import cord.kasane.music.lyrics.LyricsResolution
import cord.kasane.music.model.Track
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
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
 * Strictly zero PII: no user ID, device ID, session ID, cookies, tokens, emails, local file paths,
 * or exact play timestamps. Nothing is queued or sent while [enabled] is false, [offlineOnly] is
 * true, or [ingestUrl] is blank.
 */
class StanzaAnalytics(
    private val http: OkHttpClient,
    private val scope: CoroutineScope,
    private val platform: String,
    private val appVersion: String,
    private val enabled: () -> Boolean,
    private val offlineOnly: () -> Boolean,
    private val ingestUrl: () -> String?,
    private val nowMs: () -> Long = System::currentTimeMillis,
    private val batchSize: Int = DEFAULT_BATCH_SIZE,
    private val minFlushIntervalMs: Long = DEFAULT_FLUSH_INTERVAL_MS,
    private val maxDailyEvents: Int = DEFAULT_MAX_DAILY_EVENTS,
) {
    private data class SeenEntry(val timestampMs: Long, val hadLyricsOutcome: Boolean)

    private val lock = Any()
    private val pending = ArrayDeque<StanzaTrackSignal>()
    private val seen = object : LinkedHashMap<String, SeenEntry>(MAX_SEEN_IDS, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, SeenEntry>?) = size > MAX_SEEN_IDS
    }
    private val flushing = AtomicBoolean(false)
    private var lastFlushAttemptMs = 0L
    private var dayStartMs = 0L
    private var sentToday = 0

    private val json = Json { encodeDefaults = true }

    internal fun isEligible(track: Track): Boolean =
        !track.isLocal &&
            VIDEO_ID_REGEX.matches(track.id) &&
            track.title.isNotBlank() &&
            track.artist.isNotBlank()

    fun recordPlay(track: Track) {
        if (!enabled() || ingestUrl().isNullOrBlank() || !isEligible(track)) return
        val now = nowMs()
        val signal = baseSignal(track)
        val shouldFlush = synchronized(lock) {
            pruneExpiredLocked(now)
            val prev = seen[track.id]
            if (prev != null && now - prev.timestampMs < DEDUPE_WINDOW_MS) return
            seen[track.id] = SeenEntry(now, hadLyricsOutcome = false)
            enqueueLocked(signal)
            shouldFlushLocked(now)
        }
        if (shouldFlush) maybeFlushAsync()
    }

    fun recordLyrics(track: Track, resolution: LyricsResolution) {
        if (!enabled() || ingestUrl().isNullOrBlank() || !isEligible(track)) return
        val now = nowMs()
        val signal = baseSignal(track).withLyrics(resolution)
        val shouldFlush = synchronized(lock) {
            pruneExpiredLocked(now)
            val existingIdx = pending.indexOfFirst { it.trackId == track.id }
            if (existingIdx >= 0) {
                pending[existingIdx] = signal
                seen[track.id] = SeenEntry(now, hadLyricsOutcome = true)
            } else {
                val prev = seen[track.id]
                if (prev != null && prev.hadLyricsOutcome && now - prev.timestampMs < DEDUPE_WINDOW_MS) return
                seen[track.id] = SeenEntry(now, hadLyricsOutcome = true)
                enqueueLocked(signal)
            }
            shouldFlushLocked(now)
        }
        if (shouldFlush) maybeFlushAsync()
    }

    /** Clears all buffered events and dedupe state immediately (e.g., when user opts out). */
    fun clear() {
        synchronized(lock) {
            pending.clear()
            seen.clear()
        }
    }

    suspend fun flushNow(): Boolean {
        if (!enabled() || offlineOnly()) return false
        val endpoint = ingestUrl()?.trim()?.takeIf { it.startsWith("https://") || it.startsWith("http://") } ?: return false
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
                lastFlushAttemptMs = now
                val count = minOf(batchSize, remaining, pending.size)
                buildList(count) { repeat(count) { add(pending.removeFirst()) } }
            }
            val payload = json.encodeToString(
                StanzaIngestBatch(
                    schemaVersion = 1,
                    platform = platform,
                    appVersion = appVersion,
                    events = batch,
                ),
            )
            val req = Request.Builder()
                .url(endpoint)
                .header("User-Agent", "Kasane/$appVersion")
                .post(payload.toRequestBody(JSON_MEDIA_TYPE))
                .build()
            val ok = try {
                http.newCall(req).execute().use { it.isSuccessful }
            } catch (e: IOException) {
                DiagLog.d("StanzaAnalytics", "ingest failed: ${e.javaClass.simpleName}")
                false
            }
            if (ok) {
                synchronized(lock) { sentToday += batch.size }
            } else {
                DiagLog.d("StanzaAnalytics", "ingest dropped batch of ${batch.size}")
            }
            ok
        } finally {
            flushing.set(false)
        }
    }

    private fun maybeFlushAsync() {
        if (!enabled() || offlineOnly()) return
        scope.launch(Dispatchers.IO) { flushNow() }
    }

    private fun shouldFlushLocked(now: Long): Boolean {
        if (lastFlushAttemptMs == 0L) {
            lastFlushAttemptMs = now
            return pending.size >= batchSize
        }
        return pending.size >= batchSize ||
            (pending.isNotEmpty() && now - lastFlushAttemptMs >= minFlushIntervalMs)
    }

    private fun enqueueLocked(signal: StanzaTrackSignal) {
        while (pending.size >= MAX_PENDING) pending.removeFirst()
        pending.addLast(signal)
    }

    private fun pruneExpiredLocked(now: Long) {
        val it = seen.entries.iterator()
        while (it.hasNext()) {
            if (now - it.next().value.timestampMs >= DEDUPE_WINDOW_MS) it.remove()
        }
    }

    private fun baseSignal(track: Track) = StanzaTrackSignal(
        trackId = track.id,
        trackUrl = "https://music.youtube.com/watch?v=${track.id}",
        title = track.title.trim(),
        artist = track.artist.trim(),
        album = track.album?.trim()?.takeIf { it.isNotEmpty() },
        durationMs = (track.durationSeconds * 1000.0).toLong().coerceAtLeast(0L),
        videoType = track.videoType?.trim()?.takeIf { it.isNotEmpty() },
        isExplicit = track.isExplicit,
    )

    private fun StanzaTrackSignal.withLyrics(resolution: LyricsResolution): StanzaTrackSignal = when (resolution) {
        is LyricsResolution.Found -> {
            val doc = resolution.document
            copy(
                lyricsStatus = "found",
                lyricsProvider = doc.providerId,
                lyricsSyncKind = doc.syncKind.name,
                lyricsHasBackgroundVocals = doc.lines.any {
                    it.isBackground || !it.backgroundText.isNullOrBlank() || it.backgroundWords.isNotEmpty()
                },
                lyricsLineCount = doc.lines.count { !it.isInstrumentalBreak },
            )
        }
        LyricsResolution.Absent -> copy(lyricsStatus = "absent")
        is LyricsResolution.Unavailable -> copy(lyricsStatus = "unavailable")
    }

    companion object {
        const val DEFAULT_BATCH_SIZE = 10
        const val DEFAULT_FLUSH_INTERVAL_MS = 60_000L
        const val DEFAULT_MAX_DAILY_EVENTS = 150
        private const val MAX_PENDING = 64
        private const val MAX_SEEN_IDS = 512
        private const val DAY_MS = 24L * 3600_000L
        private const val DEDUPE_WINDOW_MS = DAY_MS
        private val VIDEO_ID_REGEX = Regex("^[A-Za-z0-9_-]{11}$")
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
    }
}

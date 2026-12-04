package cord.kasane.music.scrobble

import cord.kasane.music.model.Track
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File

/** The scrobbling target the user picked in Settings. OFF is the default — nothing is sent. */
enum class ScrobbleService(val key: String) {
    OFF("off"), LASTFM("lastfm"), LISTENBRAINZ("listenbrainz"), CUSTOM("custom");
    companion object { fun fromKey(key: String?) = entries.firstOrNull { it.key == key } ?: OFF }
}

/** One listen, in Last.fm/ListenBrainz wire terms: the artist/title strings carry no ids. */
@Serializable
data class ScrobbleTrack(
    val title: String,
    val artist: String,
    val album: String? = null,
    val durationSec: Int = 0,
    val playedAtEpochSec: Long = 0,
) {
    companion object {
        fun of(track: Track, playedAtEpochSec: Long = 0) = ScrobbleTrack(
            title = track.title, artist = track.artist, album = track.album,
            durationSec = track.durationSeconds.toInt(), playedAtEpochSec = playedAtEpochSec)
    }
}

/**
 * The standard scrobble rule (Last.fm §When is a scrobble a scrobble): a track shorter than 30 s
 * never counts; otherwise a listen counts at half its duration or at 4 minutes, whichever is
 * earlier. Music videos' quiet intros do not matter — the rule measures playback position.
 */
object ScrobbleRule {
    const val MIN_TRACK_SEC = 30.0
    const val MAX_LISTEN_SEC = 240.0
    const val TRACK_FRACTION = 0.5

    /** Seconds of playback at which the listen counts; [Double.POSITIVE_INFINITY] = never. */
    fun thresholdSec(durationSec: Double): Double = when {
        durationSec <= 0 -> MAX_LISTEN_SEC
        durationSec < MIN_TRACK_SEC -> Double.POSITIVE_INFINITY
        else -> minOf(durationSec * TRACK_FRACTION, MAX_LISTEN_SEC)
    }

    fun counts(positionSec: Double, durationSec: Double): Boolean =
        positionSec > 0 && positionSec >= thresholdSec(durationSec)
}

/** One scrobbling service. Implementations batch their own wire format (Last.fm caps at 50). */
interface ScrobbleSubmitter {
    val service: ScrobbleService
    /** Best-effort; failures are dropped — now-playing is never queued. */
    suspend fun nowPlaying(track: ScrobbleTrack): Boolean
    /** false keeps the whole batch pending for a later retry. */
    suspend fun scrobble(tracks: List<ScrobbleTrack>): Boolean
}

/** Where queued scrobbles survive a restart — a JSON file on both JVM clients. */
interface ScrobbleQueueStore {
    fun load(): List<ScrobbleTrack>
    fun save(pending: List<ScrobbleTrack>)
}

class JsonScrobbleQueueStore(private val file: File) : ScrobbleQueueStore {
    private val json = Json { ignoreUnknownKeys = true }
    private val listSerializer = kotlinx.serialization.builtins.ListSerializer(ScrobbleTrack.serializer())
    override fun load(): List<ScrobbleTrack> =
        runCatching { json.decodeFromString(listSerializer, file.readText()) }.getOrDefault(emptyList())
    @Synchronized
    override fun save(pending: List<ScrobbleTrack>) {
        file.parentFile?.mkdirs()
        val tmp = File(file.parentFile, file.name + ".tmp")
        tmp.writeText(json.encodeToString(listSerializer, pending))
        if (!tmp.renameTo(file)) file.writeText(json.encodeToString(listSerializer, pending))
    }
}

/**
 * Platform-neutral scrobble pump: the player reports track boundaries and progress, listens past
 * [ScrobbleRule] land in the persisted queue and flush to the configured submitter with backoff.
 * Local tracks scrobble by their file metadata exactly like streamed ones.
 */
class Scrobbler(
    private val scope: CoroutineScope,
    private val store: ScrobbleQueueStore,
    private val clock: () -> Long = { System.currentTimeMillis() / 1000 },
    /** First retry wait after a failed submit; doubles up to 5 minutes. Injectable for tests. */
    private val retryBaseMs: Long = 5_000,
) {
    private val pending = ArrayDeque<ScrobbleTrack>()
    private val lock = Any()
    private var flushJob: Job? = null
    private var startedTrack: ScrobbleTrack? = null
    private var startedAtSec = 0L
    private var counted = false

    /** Swapped live when the user changes the scrobbling service; null disables sending. */
    @Volatile var submitter: ScrobbleSubmitter? = null

    init {
        pending += store.load()
        if (pending.isNotEmpty()) scheduleFlush()
    }

    /** The track began loading — a now-playing ping for the chosen service. */
    fun trackStarted(track: ScrobbleTrack) {
        val sub = submitter
        startedTrack = track
        startedAtSec = clock()
        counted = false
        if (sub != null) scope.launch { runCatching { sub.nowPlaying(track) } }
    }

    /** Playback heartbeat (position in seconds). Crosses [ScrobbleRule] once → queued scrobble. */
    fun playbackProgress(positionSec: Double, durationSec: Double) {
        val track = startedTrack ?: return
        if (counted || !ScrobbleRule.counts(positionSec, durationSec)) return
        counted = true
        enqueue(track.copy(playedAtEpochSec = startedAtSec))
    }

    fun trackStopped() {
        startedTrack = null
        counted = false
    }

    fun enqueue(track: ScrobbleTrack) {
        synchronized(lock) { pending += track }
        store.save(snapshot())
        scheduleFlush()
    }

    fun pendingCount(): Int = synchronized(lock) { pending.size }

    /** Retries whatever is queued — call on player events and when settings (re)configure. */
    fun scheduleFlush() {
        if (flushJob?.isActive == true) return
        flushJob = scope.launch { flushLoop() }
    }

    private fun snapshot(): List<ScrobbleTrack> = synchronized(lock) { pending.toList() }

    private suspend fun flushLoop() {
        var backoffMs = retryBaseMs
        while (true) {
            val batch = snapshot()
            if (batch.isEmpty()) return
            val sub = submitter ?: return
            if (runCatching { sub.scrobble(batch) }.getOrDefault(false)) {
                synchronized(lock) { pending.removeAll(batch.toSet()) }
                store.save(snapshot())
                backoffMs = retryBaseMs
            } else {
                delay(backoffMs)
                backoffMs = (backoffMs * 2).coerceAtMost(300_000L)
            }
        }
    }
}

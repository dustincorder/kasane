package cord.kasane.desktop.intelligence

import cord.kasane.music.analysis.AnalysisCache
import cord.kasane.music.analysis.TrackAnalysis
import cord.kasane.music.profile.DayPart
import cord.kasane.music.profile.ListenEventType
import cord.kasane.music.profile.ListenerProfile
import cord.kasane.music.profile.ListeningEvent
import cord.kasane.music.profile.MoodMode
import cord.kasane.music.profile.MoodVector
import cord.kasane.music.profile.SessionMood
import cord.kasane.music.profile.SessionMoodInference
import cord.kasane.music.profile.TrackMoodClassifier
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.util.Calendar

/**
 * Desktop integration of the intelligence core (MI-2): collects raw listening facts from the
 * player, maintains the listener profile with debounced file persistence, tags tracks with
 * mood vectors derived from the stage-(a) analysis cache, and keeps the session mood state
 * ready for UI binding (manual override included — the UI itself is the designer's task).
 *
 * Privacy is structural (spec §3): everything lives in one local JSON file in the data-dir,
 * nothing here ever touches the network.
 */
class DesktopIntelligence(
    root: File,
    private val scope: CoroutineScope,
    private val analysisCache: AnalysisCache,
    private val now: () -> Long = System::currentTimeMillis,
    private val hourOfDay: () -> Int = { Calendar.getInstance().get(Calendar.HOUR_OF_DAY) },
    private val neural: cord.kasane.music.neural.NeuralLibrary? = null,
) {
    fun taste() = cord.kasane.music.recommend.MusicTaste(profile.value, sessionMood.value, now(),
        analysisCache::get) { neural?.features(it) }
    val neuralEnabled get() = neural?.state?.value?.enabled == true || neural?.setoState?.value?.enabled == true

    /** Cosine similarity between two Seto-Audio 256-d embeddings, or null if either is unavailable. */
    fun setoSimilarity(aId: String, bId: String): Double? {
        val lib = neural ?: return null
        if (!lib.setoState.value.enabled) return null
        val a = lib.features(aId)?.embedding?.takeIf { it.size == cord.kasane.music.neural.SetoAudio.EMBEDDING_DIM } ?: return null
        val b = lib.features(bId)?.embedding?.takeIf { it.size == cord.kasane.music.neural.SetoAudio.EMBEDDING_DIM } ?: return null
        var dot = 0.0
        var normA = 0.0
        var normB = 0.0
        for (i in a.indices) {
            val av = a[i].toDouble()
            val bv = b[i].toDouble()
            dot += av * bv
            normA += av * av
            normB += bv * bv
        }
        val denom = kotlin.math.sqrt(normA * normB)
        if (denom <= 1e-8) return null
        return ((dot / denom).coerceIn(-1.0, 1.0) + 1.0) * 0.5
    }

    private fun enhanced(id: String): MoodVector? {
        val features = neural?.features(id) ?: return null
        return analysisCache.get(id)?.let { TrackMoodClassifier.classify(it, features) }
    }
    @Serializable
    private data class MoodEntry(val vector: MoodVector, val algoVersion: Int)

    @Serializable
    private data class State(
        val profile: ListenerProfile = ListenerProfile(),
        val sessionMood: SessionMood = SessionMood(),
        val moods: Map<String, MoodEntry> = emptyMap(),
    )

    private val file = File(root, "intelligence.json")
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = false }
    private val lock = Any()
    private var state: State = runCatching {
        json.decodeFromString<State>(file.readText()) }.getOrDefault(State())

    /** Groups all events of this app run — within-session repeats are not across-session returns. */
    private val sessionId = "s" + now().toString(36)
    /** Tracks that already played this session — a second PLAY is a REPLAY fact. */
    private val playedThisSession = mutableSetOf<String>()
    /** Rolling inference input: (trackMood, completionRatio, ageAtInputMs-as-timestamp) newest-last. */
    private val recentCompleted = ArrayList<Triple<String, Float, Long>>()

    /** Rolling ring of recent translated events — diagnostics and the future explain-feature;
     *  capped, in-memory only, never persisted. */
    private val eventLog = ArrayDeque<ListeningEvent>()
    /** Snapshot of the recent event ring, oldest first. */
    fun recentEvents(): List<ListeningEvent> = synchronized(lock) { eventLog.toList() }

    private val _profile = MutableStateFlow(state.profile)
    val profile = _profile.asStateFlow()

    private val _sessionMood = MutableStateFlow(state.sessionMood)
    /** Session mood for the UI: mode, mixed vector, manual override state. */
    val sessionMood = _sessionMood.asStateFlow()

    private var saveJob: Job? = null

    private val moodCacheVersion = TrackAnalysis.ALGO_VERSION * 100 + TrackMoodClassifier.MOOD_ALGO_VERSION

    /** The player reports raw facts here. Never called on the audio path — cheap aggregations only. */
    fun recordEvent(raw: ListeningEvent) {
        val event = translate(raw)
        synchronized(lock) {
            state = state.copy(profile = state.profile.record(event, DayPart.of(hourOfDay())))
            _profile.value = state.profile
            eventLog.addLast(event)
            while (eventLog.size > 64) eventLog.removeFirst()
            if (event.type == ListenEventType.COMPLETION || event.type == ListenEventType.REPLAY) {
                recentCompleted += Triple(event.trackId, event.completionRatio.coerceAtLeast(0.5f), event.timestampMs)
                while (recentCompleted.size > 12) recentCompleted.removeAt(0)
                refreshAutoMood()
            }
        }
        schedulePersist()
    }

    /** PLAY of a track already heard this session is a REPLAY fact; everything else passes through. */
    private fun translate(raw: ListeningEvent): ListeningEvent {
        if (raw.type != ListenEventType.PLAY) return raw.copy(sessionId = sessionId)
        val repeated = raw.trackId in playedThisSession
        playedThisSession += raw.trackId
        return raw.copy(
            type = if (repeated) ListenEventType.REPLAY else ListenEventType.PLAY,
            sessionId = sessionId,
        )
    }

    /**
     * Mood vector of a track: classified from the stage-(a) analysis entry, memoized in the
     * persisted map keyed by algorithm version — a bump re-derives lazily. Null when the track
     * was never analyzed (unknown is absent, not neutral).
     */
    fun moodFor(trackId: String): MoodVector? {
        enhanced(trackId)?.let { return it }
        synchronized(lock) {
            state.moods[trackId]?.takeIf { it.algoVersion == moodCacheVersion }?.let { return it.vector }
        }
        val analysis = analysisCache.get(trackId) ?: return null
        val vector = TrackMoodClassifier.classify(analysis)
        synchronized(lock) {
            state = state.copy(moods = state.moods + (trackId to MoodEntry(vector, moodCacheVersion)))
        }
        schedulePersist()
        return vector
    }

    /** Manual mood pick (spec §3 — always available regardless of automation). UI binds here. */
    fun overrideMood(vector: MoodVector) {
        synchronized(lock) {
            state = state.copy(sessionMood = state.sessionMood.overrideWith(vector, now()))
            _sessionMood.value = state.sessionMood
        }
        schedulePersist()
    }

    /** Back to inference — the manual pick is dropped, AUTO recomputes from recent listening. */
    fun resetMoodToAuto() {
        synchronized(lock) {
            val inferred = inferNow()
            state = state.copy(sessionMood = state.sessionMood.resetToAuto(inferred, now()))
            _sessionMood.value = state.sessionMood
        }
        schedulePersist()
    }

    private fun refreshAutoMood() {
        synchronized(lock) {
            if (state.sessionMood.mode != MoodMode.AUTO) return  // manual override wins until reset
            val inferred = inferNow()
            state = state.copy(sessionMood = state.sessionMood.copy(vector = inferred, updatedAtMs = now()))
            _sessionMood.value = state.sessionMood
        }
    }

    /** Builds the inference input: mood-tagged recent completions with ages, local hour of day. */
    private fun inferNow(): MoodVector {
        val nowMs = now()
        val input = recentCompleted.map { (id, completion, at) ->
            Triple(moodForNoPersist(id), completion, nowMs - at)
        }
        return SessionMoodInference.infer(input, DayPart.of(hourOfDay()))
    }

    /** Lock-free memo read + lazy classify without persist recursion (persist happens at event level). */
    private fun moodForNoPersist(trackId: String): MoodVector? {
        enhanced(trackId)?.let { return it }
        state.moods[trackId]?.takeIf { it.algoVersion == moodCacheVersion }?.let { return it.vector }
        val analysis = analysisCache.get(trackId) ?: return null
        return TrackMoodClassifier.classify(analysis)
    }

    private fun schedulePersist() {
        if (saveJob?.isActive == true) return
        saveJob = scope.launch(Dispatchers.IO) {
            delay(2000)  // debounce — bursts of events write once
            persist()
        }
    }

    /** Immediate write — close paths call this so the final state survives. */
    fun persist() {
        val snapshot = synchronized(lock) { state }
        runCatching {
            file.parentFile?.mkdirs()
            val tmp = File(file.parentFile, file.name + ".tmp")
            tmp.writeText(json.encodeToString(State.serializer(), snapshot))
            if (!tmp.renameTo(file)) file.writeText(tmp.readText())
        }
    }

    fun close() {
        saveJob?.cancel()
        persist()
    }
}

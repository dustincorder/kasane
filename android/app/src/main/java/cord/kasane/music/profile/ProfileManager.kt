package cord.kasane.music.profile

import android.app.Application
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import java.io.File

/**
 * Android holder of the listener profile, mood tags and session mood — the single integration
 * point UI and future recommendation wiring bind to. All mutations serialize onto one IO
 * coroutine context; nothing here ever runs on the main thread.
 *
 *  - events in → profile updated + persisted (debounced) + session mood recomputed
 *  - mood tags come from the analysis cache (stage a); a track without features contributes
 *    nothing to session inference — unknown is absent, not neutral
 *  - manual override API is UI-ready; the UI itself is the designer's task
 */
class ProfileManager(
    app: Application,
    private val scope: CoroutineScope,
    private val analysisLookup: (trackId: String) -> cord.kasane.music.analysis.TrackAnalysis?,
    private val neural: cord.kasane.music.neural.NeuralLibrary,
) {
    fun taste() = cord.kasane.music.recommend.MusicTaste(profile.value, sessionMood.value,
        System.currentTimeMillis(), analysisLookup, neural::features)
    val neuralEnabled get() = neural.state.value.enabled || neural.setoState.value.enabled

    private val profileStore = ProfileStore(File(app.filesDir, "listener-profile.json"))
    private val moodStore = MoodStore(File(app.filesDir, "mood-tags.json"))
    private val sessionMoodStore = SessionMoodStore(File(app.filesDir, "session-mood.json"))

    private val _profile = MutableStateFlow(profileStore.load())
    val profile: StateFlow<ListenerProfile> = _profile

    private val moodCacheVersion = cord.kasane.music.analysis.TrackAnalysis.ALGO_VERSION * 100 + TrackMoodClassifier.MOOD_ALGO_VERSION
    private val moods = moodStore.load(moodCacheVersion)

    private val _sessionMood = MutableStateFlow(sessionMoodStore.load())
    val sessionMood: StateFlow<SessionMood> = _sessionMood

    /** Recent evidence for session inference: (trackId, completionRatio, ageMs-at-inference-time).
     *  Kept as (id, completion, timestamp) — ages computed at inference. */
    private val recentEvidence = ArrayDeque<Triple<String, Float, Long>>()
    private val maxEvidence = 24

    /** Serialized mutation pipeline — all writes funnel here, off the main thread. */
    private val mutations = Dispatchers.IO.limitedParallelism(1)
    private fun mutate(block: () -> Unit) {
        scope.launch(mutations) { block() }
    }

    fun record(event: ListeningEvent) {
        android.util.Log.i("KasaneProfile", "event=${event.type} pos=${event.positionMs / 1000}s dur=${event.durationMs / 1000}s src=${event.source}")
        mutate {
        val localPart = DayPart.of(java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY))
        _profile.value = _profile.value.record(event, localPart)
        when (event.type) {
            ListenEventType.COMPLETION, ListenEventType.REPLAY -> {
                val ratio = if (event.type == ListenEventType.REPLAY) 1f else event.completionRatio.coerceAtLeast(0.5f)
                recentEvidence.addLast(Triple(event.trackId, ratio, event.timestampMs))
                while (recentEvidence.size > maxEvidence) recentEvidence.removeFirst()
                recomputeSessionMood()
            }
            ListenEventType.SKIP -> if (!event.skipEarly && event.completionRatio > 0.5f) {
                // late skips still heard most of the track — weak evidence
                recentEvidence.addLast(Triple(event.trackId, 0.45f, event.timestampMs))
                while (recentEvidence.size > maxEvidence) recentEvidence.removeFirst()
                recomputeSessionMood()
            }
            else -> Unit
        }
        profileStore.save(_profile.value)
        }
    }

    /** Mood tag for a track — cached if present, computed-and-cached if features exist, null else. */
    fun moodOf(trackId: String): MoodVector? {
        neural.features(trackId)?.let { n ->
            analysisLookup(trackId)?.let { return TrackMoodClassifier.classify(it, n) }
        }
        moods[trackId]?.let { return it }
        val analysis = analysisLookup(trackId) ?: return null
        val vector = TrackMoodClassifier.classify(analysis)
        mutate {
            moods[trackId] = vector
            moodStore.save(moodCacheVersion, moods)
        }
        return vector
    }

    /** Called when the analysis pipeline finishes a track — tag lands next to the features. */
    fun onAnalysisReady(trackId: String, analysis: cord.kasane.music.analysis.TrackAnalysis) = mutate {
        if (!moods.containsKey(trackId)) {
            moods[trackId] = TrackMoodClassifier.classify(analysis)
            moodStore.save(moodCacheVersion, moods)
        }
    }

    private fun recomputeSessionMood() {
        if (_sessionMood.value.mode == MoodMode.MANUAL) return // manual wins until reset — spec §3
        val now = System.currentTimeMillis()
        val evidence = recentEvidence.map { (id, completion, ts) ->
            val vector = analysisLookup(id)?.let { TrackMoodClassifier.classify(it, neural.features(id)) } ?: moods[id]
            Triple(vector, completion, (now - ts).coerceAtLeast(0))
        }
        // local time-of-day: device timezone shift, same contract as the recorder
        val localNow = now + java.util.TimeZone.getDefault().getOffset(now)
        val localHourMs = ((localNow % 86_400_000L) + 86_400_000L) % 86_400_000L
        val part = DayPart.of((localHourMs / 3_600_000L).toInt())
        val inferred = SessionMoodInference.infer(evidence, part)
        android.util.Log.i("KasaneProfile", "session-mood dominant=${inferred.dominant} conf=${"%.2f".format(inferred.confidence)} evidence=${evidence.size}")
        _sessionMood.value = _sessionMood.value.copy(
            mode = MoodMode.AUTO,
            vector = inferred,
            updatedAtMs = now,
        )
    }

    // ---- UI-facing manual override API (the state machine lives in shared core) ----

    fun overrideMood(vector: MoodVector) = mutate {
        _sessionMood.value = _sessionMood.value.overrideWith(vector, System.currentTimeMillis())
        sessionMoodStore.save(_sessionMood.value)
    }

    fun resetMoodToAuto() = mutate {
        val current = _sessionMood.value
        _sessionMood.value = current.copy(mode = MoodMode.AUTO) // next evidence recomputes; do one now
        recomputeSessionMood()
        sessionMoodStore.save(_sessionMood.value)
    }

    /** Spec §3: the user can wipe personalization entirely. */
    fun resetProfile() = mutate {
        _profile.value = ListenerProfile()
        recentEvidence.clear()
        profileStore.save(_profile.value)
        recomputeSessionMood()
    }
}

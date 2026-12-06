package cord.kasane.desktop.playback

import cord.kasane.desktop.analysis.DesktopAnalysis
import cord.kasane.desktop.intelligence.DesktopIntelligence
import cord.kasane.desktop.offline.DesktopOffline
import cord.kasane.music.automix.AutomixEngine
import cord.kasane.music.automix.AutomixSettings
import cord.kasane.music.automix.MixTrack
import cord.kasane.music.automix.ScoredCandidate
import cord.kasane.music.automix.TransitionPoints
import cord.kasane.music.model.Track
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Desktop glue over the shared AutomixEngine (stage 2): candidate assembly, selection with
 * explainable logging, and transition points from the analysis cache. Every input the engine
 * scores is honest — unanalyzed tracks pass null analysis, never guesses; the shared engine
 * already degrades them to neutral feature scores (the no-analysis fallback).
 *
 * Candidate sources:
 *  - offline library: pinned saves + completed stream-cache entries, analyzed or not
 *  - online: the current track's radio page (only when [AutomixSettings.onlineCandidates])
 *
 * Anti-loop inputs are the player's recent listen facts: (trackId, artist, timestampMs).
 */
class DesktopAutomix(
    private val analysis: DesktopAnalysis,
    private val offline: DesktopOffline,
    private val intelligence: DesktopIntelligence,
    private val radio: RadioSource,
    /** Imported local music tracks — offline candidates on equal footing with saved music. */
    private val localTracks: () -> List<Track> = { emptyList() },
    private val skippedIntervals: (String, Double) -> List<cord.kasane.music.playback.SkipInterval> = { _, _ -> emptyList() },
    private val requestSegments: (String) -> Unit = {},
    private val requestAnalysis: (List<Track>) -> Unit = {},
) {
    /** Explainability for verification and debugging: the last selection with its breakdown. */
    @Volatile var lastPickLog: String = ""
        private set
    /** Observability: how many smart picks happened this run. */
    @Volatile var pickCount: Int = 0
        private set

    val analysisRevision: Int get() = 31 * analysis.analyses.value.hashCode() + intelligence.sessionMood.value.hashCode()
    fun analysisFor(trackId: String) = analysis.analysisFor(trackId)

    fun mixTrackOf(track: Track, online: Boolean): MixTrack = MixTrack(
        id = track.id,
        artist = track.artist,
        analysis = analysis.analysisFor(track.id),
        mood = runCatching { intelligence.moodFor(track.id) }.getOrNull(),
        online = online,
    )

    /** Offline library candidates — saved and fully cached tracks, with whatever analysis exists.
     *  Rows without metadata never become candidates: an unnamed pick in the queue is worse than none. */
    private fun offlineCandidates(): List<Pair<Track, MixTrack>> =
        offline.records.value
            .filter { ((it.pinned && it.state == "saved") || (!it.pinned && it.state == "cached")) && it.track != null }
            .map { row ->
                val t = row.track!!
                t to MixTrack(id = row.videoId, artist = t.artist,
                    analysis = analysis.analysisFor(row.videoId),
                    mood = runCatching { intelligence.moodFor(row.videoId) }.getOrNull(),
                    online = false)
            }

    /**
     * Smart Mix selection at the end of a finite queue. Returns the winner and a log line
     * breaking the score down — the spec requires the choice to be explainable. Null when no
     * candidate exists at all (empty library, offline-only with nothing saved).
     */
    suspend fun pickNext(
        current: Track,
        settings: AutomixSettings,
        recent: List<Triple<String, String, Long>>,
        excludeIds: Set<String>,
    ): Pair<Track, ScoredCandidate>? {
        val currentMix = mixTrackOf(current, online = false)
        // Anti-loop hard gate: anything already in the queue never becomes a candidate —
        // the diversity penalty softens repetition, but replaying the just-played track is a bug.
        val localCands = localTracks().map { t -> t to mixTrackOf(t, online = false) }
        val offlineCands = (offlineCandidates() + localCands).filter { it.second.id !in excludeIds && it.second.id != current.id }
        val onlineCands: MutableList<Pair<Track, MixTrack>> = mutableListOf()
        if (settings.onlineCandidates) {
            runCatching { radio.radioPage(current.id, null) }.getOrNull()?.tracks.orEmpty()
                .filter { it.id !in excludeIds && it.id != current.id }
                .take(20)
                .forEach { t -> onlineCands += t to mixTrackOf(t, online = true) }
        }
        val session = runCatching { intelligence.sessionMood.value }.getOrNull()
        val targetMood = session?.vector?.takeIf { it.confidence > 0f }
        val targetManual = session?.mode == cord.kasane.music.profile.MoodMode.MANUAL
        val dayEpoch = System.currentTimeMillis() / 86_400_000L
        val scored = AutomixEngine.pickNext(currentMix,
            (offlineCands + onlineCands).map { it.second }, settings, recent,
            targetMood = targetMood, targetManual = targetManual, dayEpoch = dayEpoch) ?: return null
        pickCount++
        lastPickLog = "pick ${scored.track.id} score=%.2f bpm=%.2f key=%.2f energy=%.2f mood=%.2f diversity=%.2f of %d cands (%d offline/%d online)".format(
            scored.score, scored.bpmScore, scored.keyScore, scored.energyScore, scored.moodScore,
            scored.diversityFactor, offlineCands.size + onlineCands.size, offlineCands.size, onlineCands.size)
        cord.kasane.music.diagnostics.DiagLog.i("Automix", lastPickLog)
        val track = (onlineCands + offlineCands).firstOrNull { it.second.id == scored.track.id }?.first
            ?: return null
        return track to scored
    }

    /** Rank only forthcoming entries; history/current are owned by the player. */
    fun bestQueued(current: Track, upcoming: List<Track>, settings: AutomixSettings): String? {
        requestAnalysis(upcoming.take(3))
        val session = intelligence.sessionMood.value
        return AutomixEngine.pickNext(mixTrackOf(current, false),
            upcoming.map { mixTrackOf(it, false) }, settings,
            targetMood = session.vector.takeIf { it.confidence > 0f },
            targetManual = session.mode == cord.kasane.music.profile.MoodMode.MANUAL)?.track?.id
    }

    /** Pair compatibility for the transition plan's "% Match" display — same scoring the
     *  picker uses, but for the concrete queue-adjacent pair. 0.5-neutral when unanalyzed. */
    fun scorePair(outgoing: Track, incoming: Track, settings: AutomixSettings): Double =
        AutomixEngine.score(mixTrackOf(outgoing, online = false), mixTrackOf(incoming, online = false), settings).score

    /**
     * Where the transition starts in each track. AUTOMIX/SMART_MIX read the analyses;
     * unanalyzed tracks fall back to the time-based points inside the shared engine — the
     * honest no-analysis path the spec demands.
     */
    fun pointsFor(outgoingId: String, incomingId: String, fadeSec: Double): TransitionPoints =
        AutomixEngine.transitionPoints(analysis.analysisFor(outgoingId), analysis.analysisFor(incomingId), fadeSec)

    fun safePoints(points: TransitionPoints, outgoing: Track, incoming: Track, duration: Double): TransitionPoints? {
        requestSegments(outgoing.id); requestSegments(incoming.id)
        // Video-content boundary margins join the measured/sponsor skips — same automix rule as Android.
        val outSkip = skippedIntervals(outgoing.id, duration).let { base ->
            if (outgoing.needsVideoMargin) base + cord.kasane.music.playback.MusicTimeline.videoMargins(duration) else base }
        val inDuration = analysis.analysisFor(incoming.id)?.durationSec?.toDouble() ?: incoming.durationSeconds
        val inSkip = skippedIntervals(incoming.id, incoming.durationSeconds).let { base ->
            if (incoming.needsVideoMargin) base + cord.kasane.music.playback.MusicTimeline.videoMargins(inDuration) else base }
        return cord.kasane.music.playback.MusicTimeline.constrain(points, duration, inDuration, outSkip, inSkip)
    }
}

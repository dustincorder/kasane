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

    fun mixTrackOf(track: Track, online: Boolean): MixTrack =
        intelligence.taste().track(track.id, track.artist, online)

    /** Offline library candidates — saved and fully cached tracks, with whatever analysis exists.
     *  Rows without metadata never become candidates: an unnamed pick in the queue is worse than none. */
    private fun offlineCandidates(): List<Pair<Track, MixTrack>> =
        offline.records.value
            .filter { ((it.pinned && it.state == "saved") || (!it.pinned && it.state == "cached")) && it.track != null }
            .map { row ->
                val t = row.track!!
                t to intelligence.taste().track(row.videoId, t.artist)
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
        val cands = pool(current, settings, excludeIds)
        val offlineCands = cands.filter { !it.second.online }
        val onlineCands = cands.filter { it.second.online }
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

    /** Analyze the next few queued tracks ahead of their transition: beat tools need both sides measured. */
    fun prefetchAnalysis(upcoming: List<Track>) = requestAnalysis(upcoming.take(3))

    /** Mood and mixing settings as Smart Mix sees them: what makes the system tail of the queue rebuild. */
    fun signature(settings: AutomixSettings): String {
        val session = runCatching { intelligence.sessionMood.value }.getOrNull()
        return cord.kasane.music.automix.SmartMixQueue.signature(settings, session?.vector?.takeIf { it.confidence > 0f },
            session?.mode == cord.kasane.music.profile.MoodMode.MANUAL) + "|${session?.vector?.weights}|${intelligence.neuralEnabled}"
    }

    private val radioCache = object : LinkedHashMap<String, Pair<Long, List<Track>>>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Pair<Long, List<Track>>>): Boolean = size > 8
    }

    /** One pool by connectivity: YouTube Music radio while online, the local library offline (never both). */
    private suspend fun pool(anchor: Track, settings: AutomixSettings, exclude: Set<String>): List<Pair<Track, MixTrack>> {
        val remote = settings.onlineCandidates &&
            cord.kasane.music.automix.SmartMixQueue.pool(offline.networkUsable) == cord.kasane.music.automix.SmartMixQueue.Pool.REMOTE
        if (remote) {
            val now = System.currentTimeMillis()
            val cached = synchronized(radioCache) { radioCache[anchor.id]?.takeIf { now - it.first < RADIO_CACHE_TTL_MS }?.second }
            val rawTracks = cached ?: runCatching { radio.radioPage(anchor.id, null) }.getOrNull()?.tracks.orEmpty().also { fetched ->
                if (fetched.isNotEmpty()) synchronized(radioCache) { radioCache[anchor.id] = now to fetched }
            }
            val fromRadio = rawTracks
                .filter { it.id !in exclude && it.id != anchor.id }.take(25).map { t -> t to mixTrackOf(t, online = true) }
            if (fromRadio.isEmpty()) cord.kasane.music.diagnostics.DiagLog.i("Automix", "smart mix: radio returned nothing — keeping the queued system entries, no local fallback while online")
            return fromRadio
        }
        return (offlineCandidates() + localTracks().map { t -> t to mixTrackOf(t, online = false) })
            .filter { it.second.id !in exclude && it.second.id != anchor.id }.distinctBy { it.second.id }
    }

    /** A chain of up to [count] Smart Mix picks continuing from [anchor], best first. */
    suspend fun rankTail(anchor: Track, settings: AutomixSettings, recent: List<Triple<String, String, Long>>,
        exclude: Set<String>, count: Int, queuedSystem: List<Track> = emptyList(),
        prefetchCandidates: Boolean = true): List<Pair<Track, ScoredCandidate>> {
        requestAnalysis(listOf(anchor))
        // The system entries already queued (the radio's own order) compete with fresh candidates of the same pool.
        val online = cord.kasane.music.automix.SmartMixQueue.pool(offline.networkUsable) == cord.kasane.music.automix.SmartMixQueue.Pool.REMOTE && settings.onlineCandidates
        val queuedCandidates = queuedSystem.filter { it.id !in exclude && it.id != anchor.id }.map { it to mixTrackOf(it, online = online) }
        val extraCandidates = if (queuedCandidates.size < MIN_QUEUED_SYSTEM_CANDIDATES) pool(anchor, settings, exclude) else emptyList()
        val candidates = (queuedCandidates + extraCandidates).distinctBy { it.second.id }
        if (prefetchCandidates && candidates.count { it.second.analysis != null } < 14) {
            requestAnalysis(candidates.filter { it.second.analysis == null }.take(3).map { it.first })
        }
        val session = runCatching { intelligence.sessionMood.value }.getOrNull()
        val chain = cord.kasane.music.automix.SmartMixQueue.chain(mixTrackOf(anchor, online = false), candidates.map { it.second }, settings, count, recent,
            targetMood = session?.vector?.takeIf { it.confidence > 0f },
            targetManual = session?.mode == cord.kasane.music.profile.MoodMode.MANUAL, dayEpoch = System.currentTimeMillis() / 86_400_000L)
        pickCount += chain.size
        lastPickLog = "tail ${chain.map { it.track.id }} of ${candidates.size} cands (${if (candidates.firstOrNull()?.second?.online == true) "online" else "local"})"
        cord.kasane.music.diagnostics.DiagLog.i("Automix", lastPickLog)
        return chain.mapNotNull { scored -> candidates.firstOrNull { it.second.id == scored.track.id }?.first?.let { it to scored } }
    }

    private companion object {
        const val RADIO_CACHE_TTL_MS = 10 * 60_000L
        const val MIN_QUEUED_SYSTEM_CANDIDATES = 10
    }

    /** Pair compatibility for the transition plan's "% Match" display — same scoring the
     *  picker uses, but for the concrete queue-adjacent pair. 0.5-neutral when unanalyzed. */
    fun scorePair(outgoing: Track, incoming: Track, settings: AutomixSettings): Double {
        val session = runCatching { intelligence.sessionMood.value }.getOrNull()
        val targetMood = session?.vector?.takeIf { it.confidence > 0f }
        val targetManual = session?.mode == cord.kasane.music.profile.MoodMode.MANUAL
        val baseScore = AutomixEngine.score(
            mixTrackOf(outgoing, online = false),
            mixTrackOf(incoming, online = false),
            settings,
            targetMood = targetMood,
            targetManual = targetManual,
        ).score
        val setoSim = intelligence.setoSimilarity(outgoing.id, incoming.id)
        return if (setoSim != null) (baseScore * 0.72 + setoSim * 0.28).coerceIn(0.0, 1.0) else baseScore
    }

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

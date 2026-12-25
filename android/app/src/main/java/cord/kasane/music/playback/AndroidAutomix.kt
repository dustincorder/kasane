package cord.kasane.music.playback

import cord.kasane.music.analysis.AndroidAnalysisController
import cord.kasane.music.automix.AutomixEngine
import cord.kasane.music.automix.AutomixSettings
import cord.kasane.music.automix.MixTrack
import cord.kasane.music.automix.ScoredCandidate
import cord.kasane.music.automix.TransitionPoints
import cord.kasane.music.data.TrackDao
import cord.kasane.music.locallibrary.LocalLibraryManager
import cord.kasane.music.model.Track
import cord.kasane.music.offline.OfflineManager
import cord.kasane.music.profile.ProfileManager
import cord.kasane.music.provider.YouTubeMusicProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Android glue over the shared AutomixEngine (stage 2) — mirrors DesktopAutomix: candidate
 * assembly, explainable selection logging, transition points from the analysis cache.
 *
 * Candidate sources:
 *  - the offline library: saved/cached audio rows joined with their metadata
 *  - imported local files — analyzed straight from disk, ideal citizens of smart picks
 *  - online: the current track's radio page, only when [AutomixSettings.onlineCandidates]; the pool is ONE of these by connectivity
 *
 * Every input is honest: unanalyzed tracks pass null analysis (never guesses), the engine
 * degrades them to neutral scores itself.
 */
class AndroidAutomix(
    private val analysis: AndroidAnalysisController,
    private val offline: OfflineManager,
    private val localLibrary: LocalLibraryManager,
    private val profile: ProfileManager,
    private val trackDao: TrackDao,
    private val ytProvider: YouTubeMusicProvider,
    private val requestAnalysis: (List<Track>) -> Unit = {},
) {
    /** Explainability for verification: the last selection with its full score breakdown. */
    @Volatile var lastPickLog: String = ""
        private set
    @Volatile var pickCount: Int = 0

    /** watcher ticks at 250ms — a poisoned-analysis drop is logged once per track, not per tick */
    private val poisonedLogged = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()

    private fun mixTrackOf(track: Track, online: Boolean): MixTrack =
        profile.taste().track(track.id, track.artist, online)

    /**
     * Offline library candidates: complete saved or stream-cached rows only — a pick that
     * cannot play offline is a broken promise when the network dies mid-mix. Rows without
     * metadata never become candidates: an unnamed entry in the queue is worse than none.
     */
    private suspend fun offlineCandidates(): List<Pair<Track, MixTrack>> = withContext(Dispatchers.IO) {
        val rows = runCatching { offline.allRowsNow() }.getOrDefault(emptyList())
        rows.filter { it.complete && it.cacheKey.isNotEmpty() }.mapNotNull { row ->
            val meta = runCatching { trackDao.getTrackById(row.videoId) }.getOrNull() ?: return@mapNotNull null
            val t = meta.copy(streamUri = null) // resolution still flows the normal cache-first path
            t to profile.taste().track(row.videoId, meta.artist)
        }
    }

    /** Imported local files — always offline candidates, decode-analyzed straight from disk. */
    private fun localCandidates(): List<Pair<Track, MixTrack>> =
        localLibrary.tracks.value.map { t -> t to mixTrackOf(t, online = false) }

    private val radioCache = object : LinkedHashMap<String, Pair<Long, List<Track>>>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Pair<Long, List<Track>>>): Boolean = size > 8
    }

    /**
     * One pool by connectivity: YouTube Music radio while online, the local library otherwise — never both. Connectivity
     * truth is the link AND the in-app Offline Only mode (with it on, a radio pick could not resolve through the gate).
     */
    private suspend fun pool(anchor: Track, settings: AutomixSettings, exclude: Set<String>): List<Pair<Track, MixTrack>> {
        val networkUp = offline.networkUp() && !offline.offlineOnly
        val remote = settings.onlineCandidates &&
            cord.kasane.music.automix.SmartMixQueue.pool(networkUp) == cord.kasane.music.automix.SmartMixQueue.Pool.REMOTE
        if (remote) {
            val now = System.currentTimeMillis()
            val cached = synchronized(radioCache) { radioCache[anchor.id]?.takeIf { now - it.first < RADIO_CACHE_TTL_MS }?.second }
            val rawTracks = cached ?: runCatching { ytProvider.catalog.radioPage(anchor.id, null) }.getOrNull()?.tracks.orEmpty().also { fetched ->
                if (fetched.isNotEmpty()) synchronized(radioCache) { radioCache[anchor.id] = now to fetched }
            }
            val fromRadio = rawTracks
                .filter { it.id !in exclude && it.id != anchor.id }.take(25).map { t -> t to mixTrackOf(t, online = true) }
            if (fromRadio.isEmpty()) android.util.Log.i("KasaneAutomix", "smart mix: radio returned nothing — keeping the queued system entries, no local fallback while online")
            return fromRadio
        } else if (!networkUp) {
            android.util.Log.i("KasaneAutomix", "smart mix: ${if (offline.offlineOnly) "offline mode on" else "no network"} — local library pool")
        }
        return (offlineCandidates() + localCandidates())
            .filter { it.second.id !in exclude && it.second.id != anchor.id }.distinctBy { it.second.id }
    }

    /** Analyze the next few queued tracks ahead of their transition: beat tools need both sides measured. */
    fun prefetchAnalysis(upcoming: List<Track>) = requestAnalysis(upcoming.take(3))

    /** Mood and mixing settings as Smart Mix sees them: what makes the system tail of the queue rebuild. */
    fun signature(settings: AutomixSettings): String {
        val session = profile.sessionMood.value
        return cord.kasane.music.automix.SmartMixQueue.signature(settings, session.vector.takeIf { it.confidence > 0f },
            session.mode == cord.kasane.music.profile.MoodMode.MANUAL) + "|${profile.neuralEnabled}"
    }

    /** A chain of up to [count] Smart Mix picks continuing from [anchor], best first. */
    suspend fun rankTail(anchor: Track, settings: AutomixSettings, recent: List<Triple<String, String, Long>>,
        exclude: Set<String>, count: Int, queuedSystem: List<Track> = emptyList(),
        prefetchCandidates: Boolean = true): List<Pair<Track, ScoredCandidate>> {
        // The system entries already queued (the radio's own order) compete with fresh candidates of the same pool.
        val online = cord.kasane.music.automix.SmartMixQueue.pool(offline.networkUp() && !offline.offlineOnly) == cord.kasane.music.automix.SmartMixQueue.Pool.REMOTE && settings.onlineCandidates
        val queuedCandidates = queuedSystem.filter { it.id !in exclude && it.id != anchor.id }.map { it to mixTrackOf(it, online = online) }
        val extraCandidates = if (queuedCandidates.size < MIN_QUEUED_SYSTEM_CANDIDATES) pool(anchor, settings, exclude) else emptyList()
        val candidates = (queuedCandidates + extraCandidates).distinctBy { it.second.id }
        if (prefetchCandidates && candidates.count { it.second.analysis != null } < 8) {
            requestAnalysis(candidates.filter { it.second.analysis == null }.take(3).map { it.first })
        }
        val session = profile.sessionMood.value
        val chain = cord.kasane.music.automix.SmartMixQueue.chain(mixTrackOf(anchor, online = false), candidates.map { it.second }, settings, count, recent,
            targetMood = session.vector.takeIf { it.confidence > 0f },
            targetManual = session.mode == cord.kasane.music.profile.MoodMode.MANUAL, dayEpoch = System.currentTimeMillis() / 86_400_000L)
        pickCount += chain.size
        lastPickLog = "tail ${chain.map { it.track.id }} of ${candidates.size} cands (${if (candidates.firstOrNull()?.second?.online == true) "online" else "local"})"
        android.util.Log.i("KasaneAutomix", lastPickLog)
        return chain.mapNotNull { scored -> candidates.firstOrNull { it.second.id == scored.track.id }?.first?.let { it to scored } }
    }

    private companion object {
        const val RADIO_CACHE_TTL_MS = 10 * 60_000L
        const val MIN_QUEUED_SYSTEM_CANDIDATES = 10
    }

    /**
     * Smart Mix selection at the end of a finite queue. The winner plus a log line breaking
     * the score down — the spec requires the choice to be explainable. Null when no candidate
     * exists at all. Anything already in the queue is hard-excluded: the diversity penalty
     * softens repetition, but replaying what is already queued is a bug, not a taste.
     */
    suspend fun pickNext(
        current: Track,
        settings: AutomixSettings,
        recent: List<Triple<String, String, Long>>,
        excludeIds: Set<String>,
        targetMood: cord.kasane.music.profile.MoodVector? = null,
        targetManual: Boolean = false,
    ): Pair<Track, ScoredCandidate>? {
        val currentMix = mixTrackOf(current, online = false)
        val cands = pool(current, settings, excludeIds)
        val offlineCands = cands.filter { !it.second.online }
        val onlineCands = cands.filter { it.second.online }
        val dayEpoch = System.currentTimeMillis() / 86_400_000L
        val scored = AutomixEngine.pickNext(currentMix,
            (offlineCands + onlineCands).map { it.second }, settings, recent, targetMood, targetManual, dayEpoch = dayEpoch) ?: return null
        pickCount++
        val analyzedCount = (offlineCands + onlineCands).count { it.second.analysis != null }
        lastPickLog = "pick ${scored.track.id} score=%.2f bpm=%.2f key=%.2f energy=%.2f mood=%.2f diversity=%.2f of %d cands (%d analyzed, %d offline/%d online) [%s]".format(
            scored.score, scored.bpmScore, scored.keyScore, scored.energyScore, scored.moodScore,
            scored.diversityFactor, offlineCands.size + onlineCands.size, analyzedCount, offlineCands.size, onlineCands.size,
            scored.explanation)
        val mode = if (targetManual) "manual" else "auto"
        val tgt = targetMood?.let { " target=" + it.dominant.name + "(" + mode + ")" }.orEmpty()
        android.util.Log.i("KasaneAutomix", lastPickLog + tgt)
        val track = (onlineCands + offlineCands).firstOrNull { it.second.id == scored.track.id }?.first
            ?: return null
        return track to scored
    }

    /** Pair compatibility score (0..1) for transition explainability badges in the queue UI. */
    fun selectionRevision(upcoming: List<Track>): Int =
        31 * upcoming.map { analysis.analysis(it.id) }.hashCode() + profile.sessionMood.value.hashCode()
    fun scorePair(outgoing: Track, incoming: Track, settings: AutomixSettings): Double =
        AutomixEngine.score(mixTrackOf(outgoing, online = false), mixTrackOf(incoming, online = false), settings).score

    /** Analyses of a pair with the poisoned-defense already applied — shared by the
     *  geometry and the execution planner so both see the same honest evidence. */
    fun honestAnalyses(outgoingId: String, incomingId: String,
        outgoingDurationHintSec: Double = 0.0): Pair<cord.kasane.music.analysis.TrackAnalysis?,
        cord.kasane.music.analysis.TrackAnalysis?> {
        val raw = analysis.analysis(outgoingId)
        val out = raw?.takeUnless {
            outgoingDurationHintSec > 0 && it.durationSec < outgoingDurationHintSec * 0.7 }
        return out to analysis.analysis(incomingId)
    }

    /** Transition points for a pair — engine geometry over whatever analysis exists. */
    fun pointsFor(outgoingId: String, incomingId: String, fadeSec: Double,
        outgoingDurationHintSec: Double = 0.0): TransitionPoints {
        // Poisoned-analysis defense: an analysis whose duration is dramatically shorter than
        // the real audio was decoded from a partial cache file (live-caught: 38.5s analysis
        // for a 151s track, one fake "outro" segment at 0.0). Geometry from it is worse than
        // no geometry — drop it and let the honest duration fallback take over.
        val raw = analysis.analysis(outgoingId)
        val out = raw?.takeUnless {
            outgoingDurationHintSec > 0 && it.durationSec < outgoingDurationHintSec * 0.7 }
        if (raw != null && out == null && poisonedLogged.add(outgoingId)) android.util.Log.i("KasaneAutomix",
            "pointsFor $outgoingId: poisoned analysis dropped (analysisDur=${raw.durationSec}s vs real ${outgoingDurationHintSec}s) — honest fallback")
        return AutomixEngine.transitionPoints(out, analysis.analysis(incomingId), fadeSec,
            outgoingDurationHintSec)
    }
}

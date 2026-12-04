package cord.kasane.music.profile

import kotlinx.serialization.Serializable
import kotlin.math.pow

/**
 * Exponentially decaying affinity counter. Decay is applied lazily at read time — no sweeps,
 * no timers, storage stays compact: one weight + one timestamp per entity.
 */
@Serializable
data class DecayingStat(
    val weight: Double = 0.0,
    val lastUpdateMs: Long = 0,
    val plays: Int = 0,
    val earlySkips: Int = 0,
    val replays: Int = 0,
) {
    /** Weight decayed to [nowMs]; half-life from the profile — ancient history whispers rather
     *  than shouts, but never reaches exactly 0. */
    fun decayed(nowMs: Long, halfLifeMs: Long): Double {
        if (weight <= 0.0 || lastUpdateMs <= 0) return weight
        val age = (nowMs - lastUpdateMs).coerceAtLeast(0)
        return weight * 0.5.pow(age.toDouble() / halfLifeMs)
    }

    fun bump(delta: Double, nowMs: Long, halfLifeMs: Long,
             plays: Int = 0, earlySkips: Int = 0, replays: Int = 0): DecayingStat =
        DecayingStat(
            weight = decayed(nowMs, halfLifeMs) + delta,
            lastUpdateMs = nowMs,
            plays = this.plays + plays,
            earlySkips = this.earlySkips + earlySkips,
            replays = this.replays + replays,
        )
}

/**
 * The listener profile: aggregated from [ListeningEvent]s, incremental, compact, versioned.
 * Never leaves the device by default (spec §3) — transport is a platform decision the engine
 * doesn't know about.
 */
@Serializable
data class ListenerProfile(
    val version: Int = PROFILE_VERSION,
    val tracks: Map<String, DecayingStat> = emptyMap(),
    val artists: Map<String, DecayingStat> = emptyMap(),
    /** DayPart name → entity key "track:<id>" → stat. Separate preference shape per part of day. */
    val dayPartAffinity: Map<String, Map<String, DecayingStat>> = emptyMap(),
    /** Sliding-window repeat timestamps per track — the anti-loop/diversity statistics. */
    val recentPlays: Map<String, List<Long>> = emptyMap(),
    val totalEvents: Long = 0,
) {
    companion object {
        const val PROFILE_VERSION = 1
        const val HALF_LIFE_DAYS = 30
        /** Anti-loop window: repeats inside 3 hours count as looping. */
        const val ANTI_LOOP_WINDOW_MS = 3L * 3600_000
        /** Cap stored timestamps per track — window math doesn't need more. */
        const val MAX_RECENT_TIMESTAMPS = 16
    }

    private val halfLifeMs get() = HALF_LIFE_DAYS * 24L * 3600_000

    /** Positive signal per event type; early skip is negative, late skip nearly neutral. */
    private fun signalOf(e: ListeningEvent): Double = when (e.type) {
        ListenEventType.COMPLETION -> 1.0
        ListenEventType.REPLAY -> 1.5
        ListenEventType.PLAY -> 0.3
        ListenEventType.SKIP -> if (e.skipEarly) -0.8 else -0.1
    }

    fun record(e: ListeningEvent): ListenerProfile {
        val signal = signalOf(e)
        val now = e.timestampMs
        val tStat = (tracks[e.trackId] ?: DecayingStat()).bump(signal, now, halfLifeMs,
            plays = if (e.type == ListenEventType.COMPLETION || e.type == ListenEventType.REPLAY) 1 else 0,
            earlySkips = if (e.skipEarly) 1 else 0,
            replays = if (e.type == ListenEventType.REPLAY) 1 else 0)
        val newTracks = tracks + (e.trackId to tStat)

        val newArtists = if (e.artist.isNotEmpty()) {
            val aStat = (artists[e.artist] ?: DecayingStat()).bump(signal, now, halfLifeMs,
                plays = if (e.type == ListenEventType.COMPLETION || e.type == ListenEventType.REPLAY) 1 else 0,
                earlySkips = if (e.skipEarly) 1 else 0,
                replays = if (e.type == ListenEventType.REPLAY) 1 else 0)
            artists + (e.artist to aStat)
        } else artists

        // time-of-day shape — same signal filed under the part of day it happened in.
        // NOTE: UTC arithmetic — platform adapters pass timestamps; local-time conversion
        // is the adapter's job when constructing events (documented limitation).
        val hourMs = ((now % 86_400_000L) + 86_400_000L) % 86_400_000L
        val part = DayPart.of((hourMs / 3_600_000L).toInt()).name
        val dayMap = dayPartAffinity[part] ?: emptyMap()
        val key = "track:${e.trackId}"
        val dpStat = (dayMap[key] ?: DecayingStat()).bump(signal, now, halfLifeMs)
        val newDayPart = dayPartAffinity + (part to (dayMap + (key to dpStat)))

        // anti-loop window
        val windowStart = now - ANTI_LOOP_WINDOW_MS
        val stamps = (recentPlays[e.trackId] ?: emptyList())
            .filter { it >= windowStart }
            .let { if (e.type != ListenEventType.SKIP) it + now else it }
            .takeLast(MAX_RECENT_TIMESTAMPS)
        val newRecent = recentPlays + (e.trackId to stamps)

        return copy(tracks = newTracks, artists = newArtists, dayPartAffinity = newDayPart,
            recentPlays = newRecent, totalEvents = totalEvents + 1)
    }

    fun trackAffinity(trackId: String, nowMs: Long): Double =
        tracks[trackId]?.decayed(nowMs, halfLifeMs) ?: 0.0

    fun artistAffinity(artist: String, nowMs: Long): Double =
        artists[artist]?.decayed(nowMs, halfLifeMs) ?: 0.0

    /** Early-skip rate of a track — 0 when nothing known. */
    fun skipRate(trackId: String): Double {
        val s = tracks[trackId] ?: return 0.0
        val total = s.plays + s.earlySkips
        return if (total > 0) s.earlySkips.toDouble() / total else 0.0
    }

    /** Anti-loop penalty: repeats inside the window push a candidate down exponentially.
     *  0 repeats → 1.0 (no penalty), each repeat halves the allowance. */
    fun antiLoopFactor(trackId: String, nowMs: Long): Double {
        val stamps = recentPlays[trackId] ?: return 1.0
        val inWindow = stamps.count { it >= nowMs - ANTI_LOOP_WINDOW_MS }
        return 0.5.pow(inWindow)
    }

    /** Diversity pressure: share of recent window plays held by the single most repeated track.
     *  High concentration tells the recommendation engine to widen the net. */
    fun repeatConcentration(nowMs: Long): Double {
        val counts = recentPlays.values.map { stamps -> stamps.count { it >= nowMs - ANTI_LOOP_WINDOW_MS } }
        val total = counts.sum()
        if (total == 0) return 0.0
        return counts.maxOrNull()!!.toDouble() / total
    }

    /** How much a track is preferred in this part of day — decayed per-bucket affinity. */
    fun dayPartAffinity(trackId: String, part: DayPart, nowMs: Long): Double =
        dayPartAffinity[part.name]?.get("track:$trackId")?.decayed(nowMs, halfLifeMs) ?: 0.0
}

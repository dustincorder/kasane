package cord.kasane.music.connect

/**
 * Which side of a Kasane Connect session this device is on right now.
 * SOLO: no group performer exists (nothing plays anywhere, or no session).
 * PERFORMER: this device is the accepted playback source.
 * LISTENER: a remote device is the performer; this one may control it.
 */
enum class PlaybackRole { SOLO, PERFORMER, LISTENER }

/** What a paired device last told us about itself. */
data class RemotePlayback(
    val playback: String = "idle",
    /** The performer the remote itself currently accepts, or null. */
    val activeId: String? = null,
)

/** An action the local side must take, in order. */
sealed interface ArbiterAction {
    /** Tell this remote performer to stand down and accept a new activeId. */
    data class YieldRemote(val deviceId: String, val newActiveId: String) : ArbiterAction
    /** Local playback may start now (issued only after any required yield). */
    data object PlayLocally : ArbiterAction
}

/**
 * Single-performer arbitration for Kasane Connect (docs/connect/protocol.md §Active device).
 *
 * One group has at most one performer. The active device is resolved deterministically so every
 * participant reaches the same answer without comparing clocks:
 * 1. An explicit claim (local play intent, `takeover`, or `yield`) wins while the claimed device
 *    is actually playing.
 * 2. Otherwise every device reporting playback is a candidate; the lexicographically smallest
 *    device id keeps playing and the rest must yield.
 */
class PlaybackArbiter(val localId: String) {

    var localPlayback: String = "idle"
        set(value) { field = value; reportRev[localId] = ++reportCounter }

    /** Device explicitly accepted as the group performer; lapses when it goes silent. */
    var claimedActiveId: String? = null
        private set

    /** Local timestamp of the current claim; a pending claim expires after [claimGraceMs]. */
    private var claimedAtMs: Long = 0

    /** How long a claimed performer may stay silent before the claim is dropped. */
    var claimGraceMs: Long = 30_000

    private val remotes = LinkedHashMap<String, RemotePlayback>()

    /** Monotonic revision of the last state report per device (local included). */
    private var reportCounter = 0L
    private val reportRev = HashMap<String, Long>()

    /** The claimed device's [reportRev] at claim time: its first newer report resolves
     *  the claim — evidence that predates the claim is stale and must not judge it. */
    private var claimBaseRev = -1L

    companion object {
        fun plays(state: String): Boolean = state == "playing" || state == "buffering"

        /** A claimed performer holds the source role while its session is alive:
         *  `paused` is still the accepted source — `idle`/`ended`/`error` mean it stopped. */
        private fun holdsSource(state: String): Boolean = plays(state) || state == "paused"
    }

    fun updateRemote(id: String, playback: String, activeId: String?, nowMs: Long = 0) {
        if (id == localId) return
        remotes[id] = RemotePlayback(playback, activeId)
        reportRev[id] = ++reportCounter
        // Adopt a peer's explicit claim only when it points at a device holding the source
        // role — and never over this device's own claim: the source's stale frames keep
        // arriving while its pause is in flight, and they must not steal a takeover.
        if (activeId != null && activeId != claimedActiveId &&
            claimedActiveId != localId && isHeldNow(activeId)) {
            claimedActiveId = activeId; claimedAtMs = nowMs
            claimBaseRev = reportRev[activeId] ?: -1
        }
    }

    fun removeRemote(id: String) {
        remotes.remove(id)
        reportRev.remove(id)
        if (claimedActiveId == id) claimedActiveId = null
    }

    /**
     * The accepted group performer, or null when nothing plays.
     * `nowMs` is this device's own clock: it only expires a claim whose performer never reported —
     * timestamps are never compared across devices.
     */
    fun activeDeviceId(nowMs: Long = 0): String? {
        val claim = claimedActiveId
        if (claim != null) {
            if ((reportRev[claim] ?: -1L) <= claimBaseRev) {
                // Takeover in flight: no report post-dates the claim yet — honour it
                // briefly (a stale report that predates the claim cannot judge it).
                if (nowMs - claimedAtMs <= claimGraceMs) return claim
                claimedActiveId = null
            } else if (isHeldNow(claim)) {
                // Playing, buffering or paused: the source persists through pause, track and
                // queue changes until a takeover/yield moves it or the device goes away.
                return claim
            } else {
                // The claimed device itself reported idle/ended/error — it stopped, release it.
                claimedActiveId = null
            }
        }
        val playing = buildList {
            if (plays(localPlayback)) add(localId)
            for ((id, r) in remotes) if (plays(r.playback)) add(id)
        }
        return playing.minOrNull()
    }

    fun localRole(): PlaybackRole = when (val active = activeDeviceId()) {
        null -> PlaybackRole.SOLO
        localId -> PlaybackRole.PERFORMER
        else -> PlaybackRole.LISTENER
    }

    /** Local playback must stop: a remote device is the accepted performer. */
    fun shouldLocalYield(): Boolean =
        plays(localPlayback) && activeDeviceId()?.let { it != localId } == true

    /** Local playback (re)starts here; we are the performer from now on. */
    fun claimLocal(nowMs: Long = 0) {
        claimedActiveId = localId; claimedAtMs = nowMs
        claimBaseRev = reportRev[localId] ?: -1
    }

    /** A pending local claim never materialised: the takeover/handoff op failed or was superseded. */
    fun releaseLocalClaim() {
        if (claimedActiveId == localId) claimedActiveId = null
    }

    /** A remote device is now the accepted performer (its `yield`/`takeover` ack). */
    fun acceptRemoteClaim(id: String, nowMs: Long = 0) {
        if (id != localId) {
            claimedActiveId = id; claimedAtMs = nowMs
            claimBaseRev = reportRev[id] ?: -1
        }
    }

    /**
     * The user asked to play locally. Never produces double playback: when a remote performer
     * exists it is yielded BEFORE PlayLocally is returned.
     */
    fun onLocalPlayIntent(nowMs: Long = 0): List<ArbiterAction> {
        val active = activeDeviceId(nowMs)
        val actions = mutableListOf<ArbiterAction>()
        if (active != null && active != localId) actions += ArbiterAction.YieldRemote(active, localId)
        actions += ArbiterAction.PlayLocally
        claimLocal(nowMs)
        return actions
    }

    private fun isHeldNow(id: String): Boolean =
        if (id == localId) holdsSource(localPlayback) else remotes[id]?.playback?.let(::holdsSource) == true
}

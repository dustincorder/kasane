package cord.kasane.music.lyrics

import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.time.TimeSource

/**
 * Orchestrates providers: automatic resolution prefers the most precise timing
 * (word-synced → line-synced → plain), manual search returns every candidate for the picker.
 */
class LyricsResolver(
    private val providers: List<LyricsProvider>,
    private val store: LyricsStore,
    /** Failure sink — platforms wire DiagLog; a dead store or provider must never kill resolution silently. */
    private val onError: (String, Throwable) -> Unit = { _, _ -> },
    /** Per-provider budget for the automatic pick — a stalled host must not stall the sheet. */
    private val fetchTimeoutMs: Long = 10_000,
    /** Per-provider budget for the manual Sources list — providers fan out internally, so it is wider. */
    private val searchTimeoutMs: Long = 15_000,
    /** Grace window to let higher-priority or richer providers finish after a WORD/SYLLABLE hit. */
    private val earlyExitGraceMs: Long = 3_000,
) {
    private companion object { val WHITESPACE = Regex("\\s+") }

    /** Order for AUTO: providers that can yield word/syllable timing first, preserving the given order. */
    private val ordered get() = providers.sortedByDescending {
        (LyricsSyncKind.WORD in it.supportedSyncKinds ||
            LyricsSyncKind.SYLLABLE in it.supportedSyncKinds).compareTo(false)
    }

    /** Stored lyrics if usable, else the best provider candidate; persists the winner. */
    suspend fun resolve(query: LyricsQuery, http: LyricsHttpTransport, refresh: Boolean = false): LyricsDocument? =
        (resolveState(query, http, refresh) as? LyricsResolution.Found)?.document

    /**
     * Like [resolve], but reports why nothing came back: [LyricsResolution.Absent] when every
     * reachable provider answered empty, [LyricsResolution.Unavailable] when at least one
     * provider failed — the UI can then offer retry instead of a wrong "no lyrics" message.
     */
    suspend fun resolveState(query: LyricsQuery, http: LyricsHttpTransport, refresh: Boolean = false): LyricsResolution {
        if (!refresh) {
            // A broken store (migration gap, disk) must not take provider resolution down with it.
            val storedEntry = runCatching { store.stored(query.trackId) }
                .onFailure { onError("lyrics store read failed", it) }
                .getOrNull()
            val stored = storedEntry?.let(::parseStored)
                ?.let { LyricsSync.scaleForRecording(it, storedEntry.providerDurationMs, query.durationMs) }
            if (stored != null && stored.usable) return LyricsResolution.Found(stored)
        }
        // Providers race in parallel; the winner is the richest sync kind (ties keep
        // provider preference order). A WORD/SYLLABLE hit early-exits — the picker
        // need not wait for slower sources to confirm nothing better exists.
        var best: Pair<LyricsCandidate, LyricsDocument>? = null
        var bestIdx = Int.MAX_VALUE
        var failed = 0
        val providerOrder = ordered
        coroutineScope {
            val results = kotlinx.coroutines.channels.Channel<FetchOutcome>(providerOrder.size)
            val jobs = providerOrder.mapIndexed { idx, provider ->
                launch {
                    var err = false
                    val candidate = try {
                        withTimeout(fetchTimeoutMs) { provider.fetch(query, http) }
                    } catch (e: kotlinx.coroutines.TimeoutCancellationException) {
                        err = true; onError("lyrics provider ${provider.id} fetch timed out", e); null
                    } catch (e: kotlinx.coroutines.CancellationException) { throw e }
                      catch (e: Exception) {
                        err = true; onError("lyrics provider ${provider.id} fetch failed", e); null
                    }
                    val doc = candidate?.let { runCatching { parse(it) }
                        .onFailure { f -> onError("lyrics parse failed (${provider.id})", f) }
                        .getOrNull() }
                    results.send(FetchOutcome(idx, candidate, doc, err))
                }
            }
            val done = BooleanArray(providerOrder.size)
            var graceStart: TimeSource.Monotonic.ValueTimeMark? = null
            var remaining = jobs.size
            while (remaining > 0) {
                val r = if (graceStart != null) {
                    val leftMs = earlyExitGraceMs - graceStart.elapsedNow().inWholeMilliseconds
                    if (leftMs <= 0L) {
                        jobs.forEach { it.cancel() }
                        break
                    }
                    withTimeoutOrNull(leftMs) { results.receive() } ?: run {
                        jobs.forEach { it.cancel() }
                        break
                    }
                } else {
                    results.receive()
                }
                remaining--
                done[r.idx] = true
                if (r.err) failed++
                val doc = r.doc
                if (r.candidate != null && doc != null && doc.usable) {
                    if (best == null || isBetter(doc, r.idx, providerOrder[r.idx].preferOtherOnTie, best!!.second, bestIdx, providerOrder[bestIdx].preferOtherOnTie)) {
                        best = r.candidate to doc
                        bestIdx = r.idx
                    }
                }
                val currentBest = best
                if (currentBest != null &&
                    currentBest.second.syncKind.ordinal >= LyricsSyncKind.WORD.ordinal &&
                    !isLikelyStub(currentBest.second, query.durationMs)
                ) {
                    val stillWaitingForBetter = providerOrder.indices.any { i ->
                        !done[i] && canProviderBeat(providerOrder[i], i, currentBest.second, bestIdx, providerOrder[bestIdx].preferOtherOnTie)
                    }
                    if (!stillWaitingForBetter) {
                        jobs.forEach { it.cancel() }
                        break
                    } else if (graceStart == null) {
                        graceStart = TimeSource.Monotonic.markNow()
                    }
                }
            }
        }
        val winner = best ?: return if (failed > 0) LyricsResolution.Unavailable() else LyricsResolution.Absent
        runCatching { store.put(query.trackId, winner.first.toStored()) }
            .onFailure { onError("lyrics store write failed", it) }
        // The winner's timing targets the provider's recording length; a speed-edited
        // track needs the uniform rescale — applied AFTER persisting so the store keeps
        // the raw payload and the ratio is recomputed per track, not baked in.
        val scaled = LyricsSync.scaleForRecording(winner.second, winner.first.durationMs, query.durationMs)
        return LyricsResolution.Found(scaled)
    }

    private fun LyricsDocument.sungLineCount(): Int = lines.count { !it.isInstrumentalBreak }

    /** A 1–3 line record on a track >= 45s is likely a stub; don't early-exit on it. */
    private fun isLikelyStub(doc: LyricsDocument, durationMs: Long?): Boolean =
        durationMs != null && durationMs >= 45_000L && doc.sungLineCount() < 4

    /** True when [candidate] has full lyrics (>= 4 sung lines and >= 3x as many) while [other] is a stub (< 4 lines). */
    private fun isSubstantiallyFuller(candidate: LyricsDocument, other: LyricsDocument): Boolean {
        val cc = candidate.sungLineCount()
        val oc = other.sungLineCount()
        return oc < 4 && cc >= 4 && cc >= oc * 3
    }

    private fun LyricsDocument.hasExplicitWordEnds(): Boolean =
        lines.any { l -> l.words.any { it.endMs > it.startMs } || l.backgroundWords.any { it.endMs > it.startMs } }

    private fun isBetter(
        candidateDoc: LyricsDocument,
        candidateIdx: Int,
        candidateDefersOnTie: Boolean,
        bestDoc: LyricsDocument,
        bestIdx: Int,
        bestDefersOnTie: Boolean,
    ): Boolean = when {
        isSubstantiallyFuller(candidateDoc, bestDoc) -> true
        isSubstantiallyFuller(bestDoc, candidateDoc) -> false
        candidateDoc.syncKind.ordinal != bestDoc.syncKind.ordinal ->
            candidateDoc.syncKind.ordinal > bestDoc.syncKind.ordinal
        candidateDoc.syncKind.ordinal >= LyricsSyncKind.WORD.ordinal &&
            candidateDoc.hasExplicitWordEnds() != bestDoc.hasExplicitWordEnds() ->
            candidateDoc.hasExplicitWordEnds()
        candidateDefersOnTie != bestDefersOnTie -> !candidateDefersOnTie
        else -> candidateIdx < bestIdx
    }

    private fun canProviderBeat(
        provider: LyricsProvider,
        idx: Int,
        bestDoc: LyricsDocument,
        bestIdx: Int,
        bestDefersOnTie: Boolean,
    ): Boolean {
        val maxSync = provider.supportedSyncKinds.maxOfOrNull { it.ordinal } ?: LyricsSyncKind.PLAIN.ordinal
        val couldSupplyExplicitEnds = bestDoc.syncKind.ordinal >= LyricsSyncKind.WORD.ordinal &&
            !bestDoc.hasExplicitWordEnds() &&
            maxSync >= LyricsSyncKind.WORD.ordinal
        val beatsDeferral = bestDefersOnTie && !provider.preferOtherOnTie && maxSync >= bestDoc.syncKind.ordinal
        return idx < bestIdx || maxSync > bestDoc.syncKind.ordinal || couldSupplyExplicitEnds || beatsDeferral
    }

    private class FetchOutcome(val idx: Int, val candidate: LyricsCandidate?,
        val doc: LyricsDocument?, val err: Boolean)

    /**
     * Every candidate every provider can name — deduplicated by content: identical
     * text+timing from different sources collapses into one record that carries
     * [LyricsCandidate.mergedSources]. Clean and explicit records differ in text,
     * so they never merge into each other. When strict matching yields nothing at
     * all, a second relaxed pass (title-only hits, artist gate off) still surfaces
     * near-matches — each flagged [LyricsCandidate.uncertain] for the UI to badge.
     */
    suspend fun candidates(query: LyricsQuery, http: LyricsHttpTransport): List<Pair<LyricsCandidate, LyricsDocument?>> {
        val strict = collect(query, http)
        if (strict.isNotEmpty()) return strict
        return collect(query.copy(relaxed = true), http)
            .map { (candidate, doc) -> candidate.copy(uncertain = true) to doc }
    }

    /** Providers queried in parallel; the merge still walks them in list order for determinism. */
    private suspend fun collect(query: LyricsQuery, http: LyricsHttpTransport): List<Pair<LyricsCandidate, LyricsDocument?>> = coroutineScope {
        val perProvider = providers.map { provider ->
            async {
                try { withTimeout(searchTimeoutMs) { provider.search(query, http) } }
                catch (e: kotlinx.coroutines.TimeoutCancellationException) {
                    onError("lyrics provider ${provider.id} search timed out", e); emptyList()
                } catch (e: kotlinx.coroutines.CancellationException) { throw e }
                  catch (e: Exception) {
                    onError("lyrics provider ${provider.id} search failed", e); emptyList()
                }
            }
        }.map { it.await() }
        val merged = LinkedHashMap<String, Pair<LyricsCandidate, LyricsDocument?>>()
        for (found in perProvider) {
            for (candidate in found) {
                val doc = parse(candidate)
                // Classified rating lands on the candidate too — the picker badges it without re-parsing.
                val rated = doc?.let {
                    candidate.copy(contentRating = it.contentRating).also { c -> c.parsed = it }
                } ?: candidate
                val key = doc?.let(::dedupKey)
                    ?: "raw:${rated.providerId}:${rated.sourceRef}:${rated.title}"
                val existing = merged[key]
                if (existing == null) { merged[key] = rated to doc; continue }
                // The representative keeps the richer sync kind; the loser is absorbed as a label.
                val exDoc = existing.second
                val existingBetter = doc == null ||
                    (exDoc != null && exDoc.syncKind.ordinal >= doc.syncKind.ordinal)
                val keep = if (existingBetter) existing else rated to doc
                val absorbed = if (existingBetter) rated else existing.first
                merged[key] = keep.first.copy(
                    mergedSources = keep.first.mergedSources + absorbed.mergedSources + absorbed.providerLabel) to keep.second
            }
        }
        merged.values.toList()
    }

    /** Content identity: normalized text plus line timing — one record, many upstream mirrors. */
    private fun dedupKey(doc: LyricsDocument): String {
        val text = doc.lines.joinToString("\n") {
            val main = it.text.lowercase().replace(WHITESPACE, " ").trim()
            val bg = it.backgroundText?.lowercase()?.replace(WHITESPACE, " ")?.trim().orEmpty()
            if (bg.isEmpty()) main else "$main|$bg"
        }
        val timing = doc.lines.joinToString(",") { "${it.startMs}-${it.endMs}" }
        return "$timing|$text"
    }

    /** The user picked a specific source: store it marked so AUTO never replaces it. */
    suspend fun choose(trackId: String, candidate: LyricsCandidate) {
        store.setChoice(trackId, candidate.toStored().copy(userPicked = true))
    }

    suspend fun adjustOffset(trackId: String, deltaMs: Long) {
        val stored = store.stored(trackId) ?: return
        store.setOffset(trackId, stored.offsetMs + deltaMs)
    }

    fun parse(candidate: LyricsCandidate): LyricsDocument? =
        candidate.parsed ?: parsePayload(candidate.rawFormat, candidate.rawPayload, candidate.providerId,
            candidate.sourceRef, candidate.title, candidate.artist, candidate.album,
            candidate.attribution, candidate.language)
            ?.let { it.copy(contentRating = LyricsRating.classify(candidate.title, it.plainText)) }
            ?.also { candidate.parsed = it }

    fun parseStored(stored: StoredLyrics): LyricsDocument? =
        parsePayload(stored.rawFormat, stored.rawPayload, stored.providerId, stored.sourceRef)
            ?.let { it.copy(contentRating = LyricsRating.classifyText(it.plainText)) }
            ?.copy(offsetMs = stored.offsetMs)

    private fun parsePayload(format: String, payload: String, providerId: String, sourceRef: String?,
        title: String? = null, artist: String? = null, album: String? = null,
        attribution: String? = null, language: String? = null): LyricsDocument? = when (format.lowercase()) {
        "stanza" -> StanzaParser.parse(payload, providerId = providerId, sourceRef = sourceRef, fallbackTitle = title, fallbackArtist = artist, fallbackAlbum = album, fallbackAttribution = attribution)
        "lrc", "elrc" -> LrcParser.parse(payload, providerId, sourceRef, title, artist, album)
        "ttml" -> TtmlParser.parse(payload, providerId, sourceRef, title, artist, album)
        "lyricsfile" -> LyricsFileParser.parse(payload, providerId, sourceRef, title, artist, album, language)
        "lyricsplus" -> LyricsPlusParser.parse(payload, providerId, sourceRef, title, artist, album, attribution, language)
        "netease" -> NetEaseLyricsParser.parse(payload, providerId, sourceRef, title, artist, album, attribution, language)
        "plain" -> LyricsDocument(
            LyricBackgroundVocals.normalize(
                payload.lineSequence().map { it.trim() }.filter { it.isNotEmpty() }
                    .map { LyricLine(0, 0, it) }.toList(),
            ),
            LyricsSyncKind.PLAIN, providerId, sourceRef, title = title, artist = artist, album = album)
        else -> null
    }?.let { doc ->
        doc.copy(attribution = doc.attribution ?: attribution, language = doc.language ?: language)
    }

    private fun LyricsCandidate.toStored() = StoredLyrics(providerId, sourceRef, rawFormat, rawPayload,
        fetchedAtMs = 0, providerDurationMs = durationMs)
}

package cord.kasane.music.analysis

/**
 * Versioned local store of analysis results. Key = stable track id; entries carry the
 * algorithm version — anything behind [TrackAnalysis.ALGO_VERSION] is invisible to readers
 * and evicted on write. LRU eviction to a byte budget. Platform adapters implement file/DB
 * backends; nothing here ever re-analyzes — that decision is the orchestrator's.
 */
interface AnalysisCache {
    /** Present-and-current entry, or null (absent OR stale version). */
    fun get(trackId: String): TrackAnalysis?
    fun put(trackId: String, analysis: TrackAnalysis, bytes: Long)
    /** True when a current-version entry exists — the never-reanalyze guard. */
    fun has(trackId: String): Boolean = get(trackId) != null
    val sizeBytes: Long
}

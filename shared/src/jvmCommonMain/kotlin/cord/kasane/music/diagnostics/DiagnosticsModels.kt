package cord.kasane.music.diagnostics

import kotlinx.serialization.Serializable

/** Identity of the running build, baked into crash records and bundle manifests. */
@Serializable
data class DiagnosticsInfo(
    val appName: String,
    val version: String,
    val channel: String,
    /** "desktop", "android", ... */
    val platform: String,
    val osName: String,
    val osVersion: String,
)

/** A single uncaught-exception record, written to `crashes/crash-<epochMs>-<rand>.json`. */
@Serializable
data class CrashRecord(
    val schemaVersion: Int = 1,
    val id: String,
    val timestampMs: Long,
    val app: DiagnosticsInfo,
    val threadName: String,
    val exceptionClass: String,
    val message: String?,
    val stacktrace: String,
)

/** Manifest entry of an exported `diagnostics-<ts>.zip`. */
@Serializable
data class BundleManifest(
    val schemaVersion: Int = 1,
    val createdMs: Long,
    val app: DiagnosticsInfo,
    val entries: List<String>,
)

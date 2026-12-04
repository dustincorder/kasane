package cord.kasane.music.profile

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File

/**
 * File-backed profile persistence — the profile is ONE compact document (~7KB/50 tracks), so
 * Room would be machinery without payoff; same pattern as the scrobble queue store. Writes are
 * atomic (tmp+rename) and never on the caller thread — the manager serializes on IO.
 */
class ProfileStore(private val file: File) {
    private val json = Json { ignoreUnknownKeys = true }

    fun load(): ListenerProfile = runCatching {
        json.decodeFromString(ListenerProfile.serializer(), file.readText())
    }.getOrDefault(ListenerProfile())

    fun save(profile: ListenerProfile) {
        runCatching {
            file.parentFile?.mkdirs()
            val tmp = File(file.parentFile, file.name + ".tmp")
            tmp.writeText(json.encodeToString(ListenerProfile.serializer(), profile))
            if (!tmp.renameTo(file)) file.writeText(tmp.readText())
        }
    }
}

/** Mood vectors alongside the analysis cache — keyed by trackId, same lifecycle. */
class MoodStore(private val file: File) {
    private val json = Json { ignoreUnknownKeys = true }

    @Serializable
    private data class Moods(val entries: Map<String, MoodVector> = emptyMap())

    fun load(): MutableMap<String, MoodVector> = runCatching {
        json.decodeFromString<Moods>(file.readText()).entries.toMutableMap()
    }.getOrDefault(mutableMapOf())

    fun save(entries: Map<String, MoodVector>) {
        runCatching {
            file.parentFile?.mkdirs()
            val tmp = File(file.parentFile, file.name + ".tmp")
            tmp.writeText(json.encodeToString(Moods.serializer(), Moods(entries)))
            if (!tmp.renameTo(file)) file.writeText(tmp.readText())
        }
    }
}

/** Session mood (AUTO/MANUAL + vector) — manual override must survive process death:
 *  "manual wins until reset" reads honestly across restarts, not just within one process. */
class SessionMoodStore(private val file: File) {
    private val json = Json { ignoreUnknownKeys = true }

    fun load(): SessionMood = runCatching {
        json.decodeFromString(SessionMood.serializer(), file.readText())
    }.getOrDefault(SessionMood())

    fun save(mood: SessionMood) {
        runCatching {
            file.parentFile?.mkdirs()
            val tmp = File(file.parentFile, file.name + ".tmp")
            tmp.writeText(json.encodeToString(SessionMood.serializer(), mood))
            if (!tmp.renameTo(file)) file.writeText(tmp.readText())
        }
    }
}

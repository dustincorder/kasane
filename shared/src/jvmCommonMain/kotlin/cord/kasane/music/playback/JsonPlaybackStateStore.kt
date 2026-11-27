package cord.kasane.music.playback

import java.io.File
import kotlinx.serialization.json.Json

/** JSON file [PlaybackStateStore] — one file per install, atomic tmp+rename writes. */
class JsonPlaybackStateStore(private val file: File) : PlaybackStateStore {
    private val json = Json { ignoreUnknownKeys = true; prettyPrint = true }

    override fun read(): PersistedPlaybackState? =
        runCatching { file.readText() }.getOrNull()?.let { PersistedPlaybackState.parse(json, it) }

    @Synchronized
    override fun write(state: PersistedPlaybackState) {
        file.parentFile?.mkdirs()
        val tmp = File(file.parentFile, "${file.name}.tmp")
        val text = json.encodeToString(
            PersistedPlaybackState.serializer(),
            state.copy(savedAtMs = System.currentTimeMillis()),
        )
        tmp.writeText(text)
        if (!tmp.renameTo(file)) {
            tmp.copyTo(file, overwrite = true)
            tmp.delete()
        }
    }
}

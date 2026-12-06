package cord.kasane.music.audio

import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

@Serializable
data class SavedEqualizerPreset(val name: String, val settings: EqualizerSettings)

/** Portable file contains EQ only; never preferences, paths or account credentials. */
@Serializable
private data class EqualizerPresetFile(
    val format: String = "kasane-equalizer",
    val version: Int = 1,
    val frequencies: List<Int> = EqualizerSettings.frequencies,
    val presets: List<SavedEqualizerPreset>,
)

object EqualizerPresets {
    const val MAX_BYTES = 65536
    const val MAX_PRESETS = 50
    private val json = Json { prettyPrint = true; encodeDefaults = true }

    fun validate(presets: List<SavedEqualizerPreset>): List<SavedEqualizerPreset> {
        require(presets.size <= MAX_PRESETS) { "Keep at most 50 presets." }
        val result = presets.map { p ->
            val name = p.name.trim()
            require(name.isNotEmpty() && name.length <= 60 && name.none { it < ' ' }) { "Use a name of 1–60 characters." }
            require(p.settings.bandsDb.size == 5 && p.settings.bandsDb.all { it.isFinite() && it in -12f..12f } &&
                p.settings.preampDb.isFinite() && p.settings.preampDb in -12f..0f) { "Unsupported equalizer gains." }
            p.copy(name = name)
        }
        require(result.map { it.name.lowercase() }.distinct().size == result.size) { "Preset names must be unique." }
        return result
    }

    fun encode(presets: List<SavedEqualizerPreset>): String = json.encodeToString(EqualizerPresetFile(presets = validate(presets)))
    fun decode(text: String): List<SavedEqualizerPreset> {
        require(text.encodeToByteArray().size <= MAX_BYTES) { "Preset file is too large." }
        val file = json.decodeFromString<EqualizerPresetFile>(text)
        require(file.format == "kasane-equalizer" && file.version == 1 && file.frequencies == EqualizerSettings.frequencies) {
            "Unsupported preset file. Choose a Kasane equalizer JSON file."
        }
        require(file.presets.isNotEmpty()) { "This file has no presets." }
        return validate(file.presets)
    }

    /** Import never silently overwrites an existing curve with the same name. */
    fun merge(existing: List<SavedEqualizerPreset>, imported: List<SavedEqualizerPreset>): List<SavedEqualizerPreset> {
        val result = validate(existing).toMutableList()
        for (p in validate(imported)) {
            if (result.any { it == p }) continue
            var name = p.name
            var suffix = 2
            while (result.any { it.name.equals(name, ignoreCase = true) }) name = "${p.name.take(54)} (${suffix++})"
            result += p.copy(name = name)
        }
        return validate(result)
    }
}

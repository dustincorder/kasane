package cord.kasane.music.audio

import kotlin.test.*

class EqualizerPresetsTest {
    private val saved = SavedEqualizerPreset("My bass", EqualizerSettings(true, EqualizerPreset.BASS.gains, -2f))
    @Test fun `portable round trip includes curve and preamp only`() {
        val text = EqualizerPresets.encode(listOf(saved))
        assertEquals(listOf(saved), EqualizerPresets.decode(text))
        assertTrue(text.contains("kasane-equalizer"))
        assertFalse(text.contains("cookie"))
        assertFails { EqualizerPresets.decode(text.replace("\"version\": 1", "\"version\": 9")) }
        assertFails { EqualizerPresets.decode(text.replace("60,", "61,")) }
    }
    @Test fun `invalid import is rejected atomically and collisions preserve existing curves`() {
        val changed = saved.copy(settings = EqualizerSettings(true))
        assertEquals(listOf(saved, changed.copy(name = "My bass (2)")), EqualizerPresets.merge(listOf(saved), listOf(changed)))
        assertEquals(listOf(saved), EqualizerPresets.merge(listOf(saved), listOf(saved)))
        assertFails { EqualizerPresets.validate(listOf(saved.copy(name = " "))) }
        assertFails { EqualizerPresets.validate(listOf(saved.copy(settings = EqualizerSettings(bandsDb = listOf(Float.NaN))))) }
        assertFails { EqualizerPresets.decode("x".repeat(65537)) }
        assertFails { EqualizerPresets.merge(List(50) { saved.copy(name = "P$it") }, listOf(saved)) }
    }
}

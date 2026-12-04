package cord.kasane.desktop

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class TilingWmTest {
    private fun envOf(vararg pairs: Pair<String, String>): (String) -> String? {
        val map = mapOf(*pairs)
        return { key -> map[key] }
    }

    @Test
    fun `niri detected via XDG_CURRENT_DESKTOP`() {
        assertTrue(TilingWm.isTilingSession(envOf("XDG_CURRENT_DESKTOP" to "niri")))
    }

    @Test
    fun `sway detected via SWAYSOCK even without XDG vars`() {
        assertTrue(TilingWm.isTilingSession(envOf("SWAYSOCK" to "/run/user/1000/sway.sock")))
    }

    @Test
    fun `hyprland detected via instance signature`() {
        assertTrue(TilingWm.isTilingSession(envOf("HYPRLAND_INSTANCE_SIGNATURE" to "abc")))
    }

    @Test
    fun `kde plasma is not tiling`() {
        assertFalse(
            TilingWm.isTilingSession(
                envOf(
                    "XDG_CURRENT_DESKTOP" to "KDE",
                    "XDG_SESSION_DESKTOP" to "KDE",
                    "XDG_RUNTIME_DIR" to "/nonexistent-dir-for-test",
                ),
            ),
        )
    }

    @Test
    fun `empty environment is not tiling`() {
        assertFalse(TilingWm.isTilingSession(envOf("XDG_RUNTIME_DIR" to "/nonexistent-dir-for-test")))
    }

    @Test
    fun `user-set nonreparenting is respected`() {
        val env = envOf("_JAVA_AWT_WM_NONREPARENTING" to "0", "XDG_CURRENT_DESKTOP" to "niri")
        assertTrue(TilingWm.applyNonReparentingIfNeeded(env) == "user-set")
    }
}

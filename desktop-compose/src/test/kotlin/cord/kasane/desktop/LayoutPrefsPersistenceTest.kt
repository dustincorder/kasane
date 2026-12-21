package cord.kasane.desktop

import cord.kasane.studio.layout.LayoutPrefs
import cord.kasane.studio.layout.NowPlayingPref
import cord.kasane.studio.layout.SidebarPref
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals

class LayoutPrefsPersistenceTest {
    private fun tmp() = File.createTempFile("kasane-settings", ".json").also { it.delete(); it.deleteOnExit() }

    @Test fun theDefaultLayoutIsAnExpandedSidebarAndNoNowPlayingPanel() {
        assertEquals(LayoutPrefs(SidebarPref.Expanded, NowPlayingPref.Hidden), DesktopSettings(tmp()).prefs.value.layout)
    }

    @Test fun theUsersLayoutSurvivesARestart() {
        val file = tmp()
        DesktopSettings(file).setLayout(LayoutPrefs(SidebarPref.Compact, NowPlayingPref.Shown))
        assertEquals(LayoutPrefs(SidebarPref.Compact, NowPlayingPref.Shown), DesktopSettings(file).prefs.value.layout)
    }

    @Test fun hiddenSidebarIsRememberedToo() {
        val file = tmp()
        DesktopSettings(file).setLayout(LayoutPrefs(SidebarPref.Hidden, NowPlayingPref.Hidden))
        assertEquals(SidebarPref.Hidden, DesktopSettings(file).prefs.value.layout.sidebar)
    }

    @Test fun anUnknownLayoutValueFallsBackWithoutWipingTheOtherSettings() {
        val file = tmp()
        file.writeText("""{"offlineOnly": true, "uiScale": 1.25, "sidebar": "floating", "nowPlayingPanel": "sideways"}""")
        val prefs = DesktopSettings(file).prefs.value
        assertEquals(true, prefs.offlineOnly); assertEquals(1.25f, prefs.uiScale)
        assertEquals(LayoutPrefs(), prefs.layout)
    }

    @Test fun resettingTheLayoutRestoresTheDefaults() {
        val file = tmp()
        val s = DesktopSettings(file)
        s.setLayout(LayoutPrefs(SidebarPref.Hidden, NowPlayingPref.Shown))
        s.setLayout(LayoutPrefs())
        assertEquals(LayoutPrefs(), DesktopSettings(file).prefs.value.layout)
    }
}

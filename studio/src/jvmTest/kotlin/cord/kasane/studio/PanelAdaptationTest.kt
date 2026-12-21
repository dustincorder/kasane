package cord.kasane.studio

import cord.kasane.studio.layout.LayoutPrefs
import cord.kasane.studio.layout.NowPlayingMode
import cord.kasane.studio.layout.NowPlayingPref
import cord.kasane.studio.layout.SidebarMode
import cord.kasane.studio.layout.SidebarPref
import cord.kasane.studio.layout.adaptPanels
import cord.kasane.studio.layout.reset
import cord.kasane.studio.layout.toggleNowPlaying
import cord.kasane.studio.layout.toggleSidebarHidden
import cord.kasane.studio.layout.toggleSidebarWidth
import cord.kasane.studio.layout.WindowWidthClass
import cord.kasane.studio.layout.windowWidthClass
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class PanelAdaptationTest {
    private val both = LayoutPrefs(SidebarPref.Expanded, NowPlayingPref.Shown)

    @Test fun roomyWindowShowsEverythingTheUserAskedFor() {
        val e = adaptPanels(1920, both)
        assertEquals(SidebarMode.Expanded, e.sidebar); assertEquals(260, e.sidebarWidthDp)
        assertEquals(NowPlayingMode.Inline, e.nowPlaying)
        assertEquals(1920 - 260 - 380, e.contentWidthDp)
    }

    @Test fun mediumDesktopKeepsBothPanelsInline() {
        val e = adaptPanels(1366, both)
        assertEquals(SidebarMode.Expanded, e.sidebar); assertEquals(232, e.sidebarWidthDp)
        assertEquals(NowPlayingMode.Inline, e.nowPlaying)
        assertEquals(1366 - 232 - 380, e.contentWidthDp)
    }

    @Test fun theNowPlayingPanelBecomesADrawerBeforeTheSidebarShrinks() {
        val e = adaptPanels(1000, both)
        assertEquals(NowPlayingMode.Drawer, e.nowPlaying)
        assertEquals(SidebarMode.Expanded, e.sidebar)
        assertEquals(1000 - 232, e.contentWidthDp)
    }

    @Test fun thenTheSidebarFallsBackToIcons() {
        val e = adaptPanels(800, both)
        assertEquals(SidebarMode.Compact, e.sidebar); assertEquals(64, e.sidebarWidthDp)
        assertEquals(NowPlayingMode.Drawer, e.nowPlaying)
    }

    @Test fun belowTheMinimumWidthNavigationMovesToTheBottomBar() {
        val e = adaptPanels(520, both)
        assertTrue(e.useBottomNavigation)
        assertEquals(0, e.sidebarWidthDp)
        assertEquals(NowPlayingMode.Drawer, e.nowPlaying)
    }

    @Test fun aHiddenSidebarStaysHiddenAndAHiddenPanelStaysOff() {
        val e = adaptPanels(1920, LayoutPrefs(SidebarPref.Hidden, NowPlayingPref.Hidden))
        assertEquals(SidebarMode.Hidden, e.sidebar); assertEquals(0, e.sidebarWidthDp)
        assertEquals(NowPlayingMode.Off, e.nowPlaying)
        assertEquals(1920, e.contentWidthDp)
    }

    @Test fun aCompactPreferenceNeverGrowsToExpanded() {
        for (w in 560..2600 step 10) assertTrue(adaptPanels(w, LayoutPrefs(SidebarPref.Compact, NowPlayingPref.Hidden)).sidebar != SidebarMode.Expanded, "width $w")
    }

    @Test fun growingTheWindowRestoresThePreference() {
        val narrow = adaptPanels(800, both)
        val wide = adaptPanels(1700, both)
        assertEquals(SidebarMode.Compact, narrow.sidebar)
        assertEquals(SidebarMode.Expanded, wide.sidebar)
        assertEquals(NowPlayingMode.Inline, wide.nowPlaying)
    }

    @Test fun contentNeverFallsBelowTheMinimumWhileAnythingCanYield() {
        for (w in 640..2600 step 7) for (s in SidebarPref.entries) for (n in NowPlayingPref.entries) {
            val e = adaptPanels(w, LayoutPrefs(s, n))
            if (e.sidebar == SidebarMode.Expanded) assertTrue(w - e.sidebarWidthDp - (if (e.nowPlaying == NowPlayingMode.Inline) 380 else 0) >= 640, "expanded sidebar squeezes content at w=$w $n")
            if (e.nowPlaying == NowPlayingMode.Inline) assertTrue(e.contentWidthDp >= 640, "inline panel squeezes content at w=$w $s")
        }
    }

    @Test fun adaptationIsPureAndNeverTouchesThePreference() {
        val prefs = both.copy()
        adaptPanels(500, prefs); adaptPanels(3000, prefs)
        assertEquals(both, prefs)
    }

    @Test fun windowClassesFollowTheDocumentedBreakpoints() {
        assertEquals(WindowWidthClass.Compact, windowWidthClass(599))
        assertEquals(WindowWidthClass.Medium, windowWidthClass(600)); assertEquals(WindowWidthClass.Medium, windowWidthClass(839))
        assertEquals(WindowWidthClass.Expanded, windowWidthClass(840)); assertEquals(WindowWidthClass.Expanded, windowWidthClass(1199))
        assertEquals(WindowWidthClass.Large, windowWidthClass(1200))
    }
}

class PanelTogglesTest {
    private fun p(s: SidebarPref, n: NowPlayingPref = NowPlayingPref.Hidden) = LayoutPrefs(s, n)

    @Test fun ctrlBSwitchesExpandedAndCompactAndRestoresFromHidden() {
        assertEquals(SidebarPref.Compact, p(SidebarPref.Expanded).toggleSidebarWidth().sidebar)
        assertEquals(SidebarPref.Expanded, p(SidebarPref.Compact).toggleSidebarWidth().sidebar)
        assertEquals(SidebarPref.Expanded, p(SidebarPref.Hidden).toggleSidebarWidth().sidebar)
    }

    @Test fun ctrlShiftBHidesAndRestores() {
        assertEquals(SidebarPref.Hidden, p(SidebarPref.Expanded).toggleSidebarHidden().sidebar)
        assertEquals(SidebarPref.Hidden, p(SidebarPref.Compact).toggleSidebarHidden().sidebar)
        assertEquals(SidebarPref.Expanded, p(SidebarPref.Hidden).toggleSidebarHidden().sidebar)
    }

    @Test fun ctrlJTogglesOnlyTheNowPlayingPanel() {
        val a = p(SidebarPref.Compact, NowPlayingPref.Hidden).toggleNowPlaying()
        assertEquals(LayoutPrefs(SidebarPref.Compact, NowPlayingPref.Shown), a)
        assertEquals(NowPlayingPref.Hidden, a.toggleNowPlaying().nowPlayingPanel)
    }

    @Test fun theTwoPanelsAreIndependent() {
        val all = LayoutPrefs(SidebarPref.Expanded, NowPlayingPref.Shown)
        assertEquals(NowPlayingPref.Shown, all.toggleSidebarHidden().nowPlayingPanel)
        assertEquals(SidebarPref.Expanded, all.toggleNowPlaying().sidebar)
    }

    @Test fun resetRestoresTheDefaults() {
        assertEquals(LayoutPrefs(), LayoutPrefs(SidebarPref.Hidden, NowPlayingPref.Shown).reset())
    }
}

package cord.kasane.desktop.ui

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.rightClick
import cord.kasane.music.model.CatalogItem
import cord.kasane.music.model.CatalogKind
import cord.kasane.studio.components.StudioSearchField
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasContentDescription
import cord.kasane.studio.components.StudioDestination
import cord.kasane.studio.icons.KasaneIcons
import cord.kasane.studio.layout.SidebarMode
import cord.kasane.studio.layout.SidebarPref
import cord.kasane.studio.theme.StudioInput
import cord.kasane.studio.theme.StudioTheme
import cord.kasane.studio.theme.StudioThemeMode
import org.junit.Rule
import org.junit.Test
import androidx.compose.ui.unit.dp
import kotlin.test.assertEquals

@OptIn(ExperimentalTestApi::class)
class ShellChromeTest {
    @get:Rule val rule = createComposeRule()

    private fun bar(mode: SidebarMode, pref: SidebarPref, panelVisible: Boolean = false, canPanel: Boolean = true, log: MutableList<String> = mutableListOf()) =
        rule.setContent {
            StudioTheme(StudioThemeMode.Dark, input = StudioInput.Pointer) {
                ShellTopBar(
                    sidebarPref = pref, sidebarMode = mode, showSidebarToggle = true,
                    onToggleSidebar = { log += "toggle" }, onSelectSidebar = { log += "select:${it.name}" }, onResetLayout = { log += "reset" },
                    panelVisible = panelVisible, canTogglePanel = canPanel, onTogglePanel = { log += "panel" },
                )
            }
        }

    @Test fun theSidebarToggleNamesItsNextActionAndClicks() {
        val log = mutableListOf<String>()
        bar(SidebarMode.Expanded, SidebarPref.Expanded, log = log)
        rule.onNodeWithContentDescription("Collapse sidebar").performClick()
        assertEquals(listOf("toggle"), log)
    }

    @Test fun theLabelFollowsTheDrawnMode() {
        bar(SidebarMode.Compact, SidebarPref.Compact)
        rule.onNodeWithContentDescription("Expand sidebar").assertExists()
    }

    @Test fun aHiddenSidebarOffersToShowItself() {
        bar(SidebarMode.Hidden, SidebarPref.Hidden)
        rule.onNodeWithContentDescription("Show sidebar").assertExists()
    }

    @Test fun theNowPlayingToggleReflectsTheStateAndClicks() {
        val log = mutableListOf<String>()
        bar(SidebarMode.Expanded, SidebarPref.Expanded, panelVisible = true, log = log)
        rule.onNodeWithContentDescription("Hide Now Playing").performClick()
        assertEquals(listOf("panel"), log)
    }

    @Test fun theNowPlayingToggleIsAbsentWithoutAQueue() {
        bar(SidebarMode.Expanded, SidebarPref.Expanded, canPanel = false)
        rule.onNodeWithContentDescription("Show Now Playing").assertDoesNotExist()
        rule.onNodeWithContentDescription("Hide Now Playing").assertDoesNotExist()
    }

    @Test fun rightClickOpensTheThreeStateMenuAndSelectingAppliesIt() {
        val log = mutableListOf<String>()
        bar(SidebarMode.Expanded, SidebarPref.Expanded, log = log)
        rule.onNodeWithContentDescription("Collapse sidebar").performMouseInput { rightClick() }
        rule.onNodeWithText("Icons only").assertExists()
        rule.onNodeWithText("Expanded sidebar").assertExists()
        rule.onNodeWithText("Reset layout").assertExists()
        rule.onNodeWithText("Hidden").performClick()
        assertEquals(listOf("select:Hidden"), log)
    }

    @Test fun theToolbarButtonsShowTooltipsWithTheirShortcuts() {
        bar(SidebarMode.Expanded, SidebarPref.Expanded)
        rule.mainClock.autoAdvance = false
        rule.onNodeWithContentDescription("Collapse sidebar").performMouseInput { moveTo(center) }
        rule.mainClock.advanceTimeBy(700)
        rule.onNodeWithText("Ctrl B").assertExists()
    }

    @Test fun compactSidebarItemsKeepTheirNamesForAssistiveTechnology() {
        rule.setContent {
            StudioTheme(StudioThemeMode.Dark, input = StudioInput.Pointer) {
                ShellSidebar(
                    mode = SidebarMode.Compact, targetWidth = 64.dp,
                    destinations = listOf(StudioDestination("HOME", "Home", KasaneIcons.Home, KasaneIcons.HomeFilled), StudioDestination("SEARCH", "Search", KasaneIcons.Search, KasaneIcons.SearchFilled)),
                    selected = "HOME", onSelect = {}, profile = {},
                    playlists = { cord.kasane.studio.components.StudioText("Study mix") },
                    footer = StudioDestination("SETTINGS", "Settings", KasaneIcons.Settings, KasaneIcons.SettingsFilled), footerSelected = false, onFooter = {},
                )
            }
        }
        for (name in listOf("Home", "Search", "Settings")) rule.onNodeWithContentDescription(name).assertExists()
        rule.onNodeWithText("Home").assertDoesNotExist()
        rule.onNodeWithText("Study mix").assertDoesNotExist()
    }

    @Test fun expandedSidebarShowsLabelsAndSelectsOnClick() {
        val picked = mutableListOf<String>()
        rule.setContent {
            StudioTheme(StudioThemeMode.Dark, input = StudioInput.Pointer) {
                ShellSidebar(
                    mode = SidebarMode.Expanded, targetWidth = 232.dp,
                    destinations = listOf(StudioDestination("HOME", "Home", KasaneIcons.Home, KasaneIcons.HomeFilled), StudioDestination("SEARCH", "Search", KasaneIcons.Search, KasaneIcons.SearchFilled)),
                    selected = "HOME", onSelect = { picked += it }, profile = {},
                    playlists = { cord.kasane.studio.components.StudioText("Study mix") },
                    footer = StudioDestination("SETTINGS", "Settings", KasaneIcons.Settings, KasaneIcons.SettingsFilled), footerSelected = false, onFooter = { picked += "footer" },
                )
            }
        }
        rule.onNodeWithText("Study mix").assertExists()
        rule.onNodeWithText("Search").performClick()
        rule.onNodeWithText("Settings").performClick()
        assertEquals(listOf("SEARCH", "footer"), picked)
    }

    @Test fun clearingTopBarSearchKeepsCurrentTabStackAndOverlays() {
        val nav = Nav().apply {
            searchQuery = "louise"
            tab = Tab.HOME
            stack = listOf(CatalogItem("VLtest", CatalogKind.ALBUM, "French Exit"))
            connectOpen = true
            nowPlaying = true
        }
        rule.setContent {
            StudioTheme(StudioThemeMode.Dark, input = StudioInput.Pointer) {
                ShellTopBar(
                    sidebarPref = SidebarPref.Expanded, sidebarMode = SidebarMode.Expanded, showSidebarToggle = true,
                    onToggleSidebar = {}, onSelectSidebar = {}, onResetLayout = {},
                    panelVisible = false, canTogglePanel = false, onTogglePanel = {},
                    search = {
                        StudioSearchField(
                            value = nav.searchQuery,
                            onValueChange = nav::updateSearchQuery,
                            placeholder = "Search songs, albums, artists",
                            clearLabel = "Clear search",
                            onSearch = nav::openSearch,
                        )
                    },
                )
            }
        }
        rule.onNodeWithContentDescription("Clear search").performClick()
        assertEquals("", nav.searchQuery)
        assertEquals(Tab.HOME, nav.tab)
        assertEquals(1, nav.stack.size)
        assertEquals(true, nav.connectOpen)
        assertEquals(true, nav.nowPlaying)
    }

    @Test fun typingNonBlankTopBarSearchOpensSearchAndClearsStack() {
        val nav = Nav().apply {
            tab = Tab.HOME
            stack = listOf(CatalogItem("VLtest", CatalogKind.ALBUM, "French Exit"))
        }
        rule.setContent {
            StudioTheme(StudioThemeMode.Dark, input = StudioInput.Pointer) {
                ShellTopBar(
                    sidebarPref = SidebarPref.Expanded, sidebarMode = SidebarMode.Expanded, showSidebarToggle = true,
                    onToggleSidebar = {}, onSelectSidebar = {}, onResetLayout = {},
                    panelVisible = false, canTogglePanel = false, onTogglePanel = {},
                    search = {
                        StudioSearchField(
                            value = nav.searchQuery,
                            onValueChange = nav::updateSearchQuery,
                            placeholder = "Search songs, albums, artists",
                            clearLabel = "Clear search",
                            onSearch = nav::openSearch,
                        )
                    },
                )
            }
        }
        rule.onNode(hasSetTextAction()).performTextInput("tv girl")
        assertEquals("tv girl", nav.searchQuery)
        assertEquals(Tab.SEARCH, nav.tab)
        assertEquals(emptyList(), nav.stack)
    }

    @Test fun clearingTopBarSearchWhileOnSearchStaysOnSearch() {
        val nav = Nav().apply {
            searchQuery = "tv girl"
            tab = Tab.SEARCH
        }
        rule.setContent {
            StudioTheme(StudioThemeMode.Dark, input = StudioInput.Pointer) {
                ShellTopBar(
                    sidebarPref = SidebarPref.Expanded, sidebarMode = SidebarMode.Expanded, showSidebarToggle = true,
                    onToggleSidebar = {}, onSelectSidebar = {}, onResetLayout = {},
                    panelVisible = false, canTogglePanel = false, onTogglePanel = {},
                    search = {
                        StudioSearchField(
                            value = nav.searchQuery,
                            onValueChange = nav::updateSearchQuery,
                            placeholder = "Search songs, albums, artists",
                            clearLabel = "Clear search",
                            onSearch = nav::openSearch,
                        )
                    },
                )
            }
        }
        rule.onNodeWithContentDescription("Clear search").performClick()
        assertEquals("", nav.searchQuery)
        assertEquals(Tab.SEARCH, nav.tab)
    }
}

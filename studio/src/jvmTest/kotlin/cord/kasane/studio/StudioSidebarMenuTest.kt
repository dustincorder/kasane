package cord.kasane.studio

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performMouseInput
import cord.kasane.studio.components.StudioDestination
import cord.kasane.studio.components.StudioMenu
import cord.kasane.studio.components.StudioMenuEntry
import cord.kasane.studio.components.StudioSidebarItem
import cord.kasane.studio.icons.KasaneIcons
import cord.kasane.studio.theme.StudioInput
import cord.kasane.studio.theme.StudioTheme
import cord.kasane.studio.theme.StudioThemeMode
import org.junit.Rule
import org.junit.Test
import kotlin.test.assertEquals

class StudioSidebarMenuTest {
    @get:Rule val rule = createComposeRule()
    private val home = StudioDestination("home", "Home", KasaneIcons.Home, KasaneIcons.HomeFilled)

    @Test fun expandedItemShowsItsLabelAndShortcutAndSelects() {
        var selected by mutableStateOf(false)
        rule.setContent { StudioTheme(StudioThemeMode.Dark, input = StudioInput.Pointer) { StudioSidebarItem(home, selected, compact = false, onClick = { selected = true }, shortcut = "Ctrl 1") } }
        rule.onNodeWithText("Home").assertIsNotSelected().performClick()
        rule.onNodeWithText("Home").assertIsSelected()
        rule.onNodeWithText("Ctrl 1").assertExists()
    }

    @Test fun compactItemHasAnAccessibleNameAndNoVisibleLabel() {
        rule.setContent { StudioTheme(StudioThemeMode.Dark, input = StudioInput.Pointer) { StudioSidebarItem(home, true, compact = true, onClick = {}, shortcut = "Ctrl 1") } }
        rule.onNodeWithContentDescription("Home").assertExists()
        rule.onNodeWithText("Home").assertDoesNotExist()
    }

    @Test fun compactItemShowsATooltipWithTheShortcutAfterHover() {
        rule.setContent { StudioTheme(StudioThemeMode.Dark, input = StudioInput.Pointer) { StudioSidebarItem(home, false, compact = true, onClick = {}, shortcut = "Ctrl 1") } }
        rule.mainClock.autoAdvance = false
        rule.onNodeWithContentDescription("Home").performMouseInput { moveTo(center) }
        rule.mainClock.advanceTimeBy(700)
        rule.onNodeWithText("Home").assertExists()
        rule.onNodeWithText("Ctrl 1").assertExists()
    }

    @Test fun menuShowsItsHeaderAndDisablesUnavailableActions() {
        rule.setContent {
            StudioTheme(StudioThemeMode.Dark, input = StudioInput.Touch) {
                StudioMenu(
                    entries = listOf(StudioMenuEntry("Remove", {}, enabled = false, icon = KasaneIcons.History)),
                    onDismiss = {},
                    header = { cord.kasane.studio.components.StudioText("Saved music") },
                )
            }
        }
        rule.onNodeWithText("Saved music").assertExists()
        rule.onNodeWithText("Remove").assertIsNotEnabled()
    }

    @Test fun menuRunsTheChosenEntryAndDismisses() {
        var chosen = ""
        var dismissed = false
        rule.setContent {
            StudioTheme(StudioThemeMode.Dark, input = StudioInput.Pointer) {
                StudioMenu(listOf(StudioMenuEntry("Expanded", { chosen = "e" }, checked = true), StudioMenuEntry("Hidden", { chosen = "h" }, key = "Ctrl Shift B")), onDismiss = { dismissed = true })
            }
        }
        rule.onNodeWithText("Ctrl Shift B").assertExists()
        rule.onNodeWithText("Hidden").performClick()
        assertEquals("h", chosen); assertEquals(true, dismissed)
    }
}

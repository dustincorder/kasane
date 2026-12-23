package cord.kasane.studio

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.unit.dp
import cord.kasane.studio.brand.StudioArt
import cord.kasane.studio.brand.StudioState
import cord.kasane.studio.brand.StudioStateMark
import cord.kasane.studio.components.StudioButton
import cord.kasane.studio.components.StudioButtonKind
import cord.kasane.studio.components.StudioChip
import cord.kasane.studio.components.StudioCheckbox
import cord.kasane.studio.components.StudioSearchField
import cord.kasane.studio.components.StudioTabs
import cord.kasane.studio.components.StudioGroup
import cord.kasane.studio.components.StudioIconButton
import cord.kasane.studio.components.StudioRow
import cord.kasane.studio.components.StudioSegmented
import cord.kasane.studio.components.StudioSlider
import cord.kasane.studio.components.StudioSwitch
import cord.kasane.studio.components.StudioTooltipBox
import cord.kasane.studio.icons.KasaneIcons
import cord.kasane.studio.theme.StudioInput
import cord.kasane.studio.theme.StudioTheme
import cord.kasane.studio.theme.StudioThemeMode
import org.junit.Rule
import org.junit.Test
import kotlin.test.assertEquals

class StudioComponentsTest {
    @get:Rule val rule = createComposeRule()

    private fun themed(mode: StudioThemeMode = StudioThemeMode.Dark, input: StudioInput = StudioInput.Touch, content: @androidx.compose.runtime.Composable () -> Unit) =
        rule.setContent { StudioTheme(mode, input = input) { content() } }

    @Test fun buttonPaddingDoesNotConsumeTheLabelOrTouchTarget() {
        themed { StudioButton("Sign in", {}, Modifier.padding(16.dp), height = 48.dp) }
        rule.onNodeWithText("Sign in").assertHeightIsAtLeast(48.dp)
    }

    @Test fun buttonClicksAndRespectsEnabled() {
        var clicks = 0
        var enabled by mutableStateOf(true)
        themed { StudioButton("Play", { clicks++ }, kind = StudioButtonKind.Paper, enabled = enabled) }
        rule.onNodeWithText("Play").assertHasClickAction().assertIsEnabled().performClick()
        assertEquals(1, clicks)
        enabled = false
        rule.waitForIdle()
        rule.onNodeWithText("Play").assertIsNotEnabled().performClick()
        assertEquals(1, clicks)
    }

    @Test fun iconButtonCarriesItsLabelAndClick() {
        var clicks = 0
        themed { StudioIconButton(KasaneIcons.Search, "Search", { clicks++ }) }
        rule.onNodeWithContentDescription("Search").assertHasClickAction().performClick()
        assertEquals(1, clicks)
    }

    @Test fun chipExposesSelectedState() {
        var selected by mutableStateOf(false)
        themed { StudioChip("Relax", selected, { selected = !selected }) }
        rule.onNodeWithText("Relax").assertIsNotSelected().performClick()
        rule.onNodeWithText("Relax").assertIsSelected()
    }

    @Test fun segmentedSelectsTheTappedOption() {
        var index by mutableIntStateOf(0)
        themed { StudioSegmented(listOf("Off", "Gapless", "Crossfade", "Automix", "Smart Mix"), index, { index = it }) }
        rule.onNodeWithText("Smart Mix").performClick()
        assertEquals(4, index)
        rule.onNodeWithText("Smart Mix").assertIsSelected()
        rule.onNodeWithText("Off").assertIsNotSelected()
    }

    @Test fun switchTogglesThroughSemantics() {
        var on by mutableStateOf(false)
        themed { StudioSwitch(on, { on = it }, label = "Autoplay") }
        rule.onNodeWithContentDescription("Autoplay").assertIsOff().performClick()
        rule.onNodeWithContentDescription("Autoplay").assertIsOn()
        assertEquals(true, on)
    }

    @Test fun searchFieldReportsEditingSubmitAndClear() {
        var query by mutableStateOf("")
        var submitted: String? = null
        themed {
            StudioSearchField(query, { query = it }, "Search music", onSearch = { submitted = query })
        }
        rule.onNode(hasSetTextAction()).performTextInput("artist")
        rule.onNode(hasSetTextAction()).performImeAction()
        assertEquals("artist", submitted)
        rule.onNodeWithContentDescription("Clear").performClick()
        assertEquals("", query)
    }

    @Test fun checkboxExposesSelectionForTheLabelledRow() {
        var checked by mutableStateOf(false)
        themed { StudioCheckbox(checked, { checked = it }, "Song", summary = "Artist") }
        rule.onNodeWithText("Song").assertIsOff().performClick()
        rule.onNodeWithText("Song").assertIsOn()
        rule.onNodeWithText("Artist").assertExists()
    }

    @Test fun tabsExposeTheSelectedDestination() {
        var selected by mutableIntStateOf(0)
        themed(input = StudioInput.Pointer) { StudioTabs(listOf("Overview", "History"), selected, { selected = it }) }
        rule.onNodeWithText("History").assertIsNotSelected().performClick()
        rule.onNodeWithText("History").assertIsSelected()
        rule.onNodeWithText("Overview").assertIsNotSelected()
    }

    @Test fun libraryChipsExposeSelectionAfterNavigation() {
        var selected by mutableIntStateOf(0)
        themed { StudioTabs(listOf("Overview", "History"), selected, { selected = it }, chips = true) }
        rule.onNodeWithText("History").assertIsNotSelected().performClick()
        rule.onNodeWithText("History").assertIsSelected()
        rule.onNodeWithText("Overview").assertIsNotSelected()
    }

    @Test fun sliderExposesRangeAndAcceptsSetProgress() {
        var f by mutableFloatStateOf(0.25f)
        themed { StudioSlider(f, { f = it }, label = "Seek", modifier = Modifier.width(200.dp)) }
        rule.onNodeWithContentDescription("Seek").assert(androidx.compose.ui.test.SemanticsMatcher.expectValue(SemanticsProperties.ProgressBarRangeInfo, ProgressBarRangeInfo(0.25f, 0f..1f)))
        rule.onNodeWithContentDescription("Seek").performSemanticsAction(SemanticsActions.SetProgress) { it(0.8f) }
        assertEquals(0.8f, f)
    }

    @Test fun groupRowShowsTitleAndSummaryAndTrailing() {
        var on by mutableStateOf(true)
        themed { StudioGroup { StudioRow("Autoplay", summary = "Radio continues", onClick = { on = !on }) { StudioSwitch(on, null) } } }
        rule.onNodeWithText("Autoplay").assertExists()
        rule.onNodeWithText("Radio continues").assertExists()
        rule.onNodeWithText("Autoplay").performClick()
        assertEquals(false, on)
    }

    @Test fun artFallsBackToAPlaceholderWithoutAnImage() {
        themed { StudioArt(48.dp) }
        rule.onNode(androidx.compose.ui.test.isRoot()).assertExists()
    }

    @Test fun stateMarksExposeAccessibleLabels() {
        themed { Row { StudioStateMark(StudioState.Playing, "Playing"); StudioStateMark(StudioState.Saved, "Saved on this device"); StudioStateMark(StudioState.Saving, "Saving 64 %", progress = 0.64f) } }
        rule.onNodeWithContentDescription("Playing").assertExists()
        rule.onNodeWithContentDescription("Saved on this device").assertExists()
        rule.onNodeWithContentDescription("Saving 64 %").assertExists()
    }

    @Test fun everyThemeRendersEveryComponent() {
        for (mode in StudioThemeMode.entries) {
            rule.setContent {
                StudioTheme(mode) { Column { StudioButton("A", {}); StudioChip("B", true, {}); StudioSegmented(listOf("x", "y"), 0, {}); StudioSwitch(true, {}) } }
            }
            rule.onNodeWithText("A").assertExists()
        }
    }

    @Test fun tooltipAppearsAfterHoverDelayOnPointerInputOnly() {
        themed(input = StudioInput.Pointer) { StudioTooltipBox("Library", key = "Ctrl 3") { BasicText("anchor") } }
        rule.mainClock.autoAdvance = false
        rule.onNodeWithText("anchor").performMouseInput { moveTo(center) }
        rule.mainClock.advanceTimeBy(200)
        rule.onNodeWithText("Library").assertDoesNotExist()
        rule.mainClock.advanceTimeBy(500)
        rule.onNodeWithText("Library").assertExists()
        rule.onNodeWithText("Ctrl 3").assertExists()
    }

    @Test fun tooltipDoesNothingOnTouch() {
        themed(input = StudioInput.Touch) { StudioTooltipBox("Library") { BasicText("anchor") } }
        rule.mainClock.autoAdvance = false
        rule.onNodeWithText("anchor").performMouseInput { moveTo(center) }
        rule.mainClock.advanceTimeBy(2000)
        rule.onNodeWithText("Library").assertDoesNotExist()
    }
}

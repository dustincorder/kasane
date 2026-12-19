package cord.kasane.desktop.ui

import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.vector.VectorPath
import cord.kasane.ui.icons.KasaneIcons
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class KasaneIconsTest {

    @Test fun settingsFilledUsesSingleEvenOddPathForCenterHole() {
        val root = KasaneIcons.SettingsFilled.root
        assertEquals(1, root.size, "SettingsFilled must combine outer gear and inner hole into one EvenOdd path")
        val path = root[0] as VectorPath
        assertEquals(PathFillType.EvenOdd, path.pathFillType)
    }

    @Test fun activeStrokeTabIconsAreHeavierThanInactive() {
        val searchStroke = (KasaneIcons.Search.root[0] as VectorPath).strokeLineWidth
        val searchFilledStroke = (KasaneIcons.SearchFilled.root[0] as VectorPath).strokeLineWidth
        assertTrue(searchFilledStroke > 2f && searchFilledStroke > searchStroke)

        val libraryStroke = (KasaneIcons.Library.root[0] as VectorPath).strokeLineWidth
        val libraryFilledStroke = (KasaneIcons.LibraryFilled.root[0] as VectorPath).strokeLineWidth
        assertTrue(libraryFilledStroke > 2f && libraryFilledStroke > libraryStroke)
    }
}

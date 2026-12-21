package cord.kasane.studio

import cord.kasane.studio.brand.wipeLineFractions
import cord.kasane.studio.brand.wipeLineRect
import kotlin.test.Test
import kotlin.test.assertEquals

class WipeGeometryTest {
    @Test fun wholeLinesFillBeforeTheCurrentLine() {
        assertEquals(listOf(1f, 0.5f, 0f), wipeLineFractions(lineCount = 3, progress = 0.5f))
    }

    @Test fun zeroAndFullProgressAreExact() {
        assertEquals(listOf(0f, 0f), wipeLineFractions(2, 0f))
        assertEquals(listOf(1f, 1f), wipeLineFractions(2, 1f))
    }

    @Test fun progressIsClampedAndNanIsEmpty() {
        assertEquals(listOf(1f), wipeLineFractions(1, 7f))
        assertEquals(listOf(0f), wipeLineFractions(1, -2f))
        assertEquals(listOf(0f), wipeLineFractions(1, Float.NaN))
    }

    @Test fun noLinesMeansNoFill() {
        assertEquals(emptyList(), wipeLineFractions(0, 0.5f))
    }

    @Test fun leftToRightFillsFromTheLeftEdgeOfTheLine() {
        val r = wipeLineRect(left = 10f, right = 110f, top = 0f, bottom = 20f, fraction = 0.25f, rtl = false)
        assertEquals(listOf(10f, 0f, 35f, 20f), listOf(r.left, r.top, r.right, r.bottom))
    }

    @Test fun rightToLeftFillsFromTheRightEdgeOfTheLine() {
        val r = wipeLineRect(left = 10f, right = 110f, top = 0f, bottom = 20f, fraction = 0.25f, rtl = true)
        assertEquals(listOf(85f, 0f, 110f, 20f), listOf(r.left, r.top, r.right, r.bottom))
    }
}

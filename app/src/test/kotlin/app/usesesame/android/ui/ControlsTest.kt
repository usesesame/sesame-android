package app.usesesame.android.ui

import androidx.compose.ui.geometry.Size
import kotlin.math.hypot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ControlsTest {
    @Test
    fun segmentsShareTheWidthEvenlyWhenEveryLabelFits() {
        assertEquals(listOf(100, 100, 100), segmentWidths(listOf(40, 90, 60), 300))
    }

    @Test
    fun aLongSegmentLabelTakesRoomFromTheShortOnes() {
        val widths = segmentWidths(listOf(140, 40, 40), 300)
        assertTrue(widths[0] >= 140)
        assertTrue(widths.sum() <= 300)
    }

    @Test
    fun segmentsStackAtFullWidthWhenTheyDoNotFit() {
        assertEquals(listOf(300, 300), segmentWidths(listOf(200, 180), 300))
    }

    @Test
    fun theDialMarksEvenOneLoginThatNeedsCare() {
        assertEquals(0, marksNeedingCare(0, 500))
        assertEquals(1, marksNeedingCare(1, 500))
        assertEquals(DIAL_MARKS, marksNeedingCare(500, 500))
        assertEquals(24, marksNeedingCare(6, 12))
    }

    @Test
    fun theDoorOpensPastTheScreenAndClosesToItsOwnSize() {
        assertEquals(1f, doorScale(opening = true, progress = 0f, wideOpen = 3f), 0.001f)
        assertEquals(7f, doorScale(opening = true, progress = 1f, wideOpen = 3f), 0.001f)
        assertEquals(3f, doorScale(opening = false, progress = 0f, wideOpen = 3f), 0.001f)
        assertEquals(1f, doorScale(opening = false, progress = 0.74f, wideOpen = 3f), 0.001f)
        assertEquals(1f, doorScale(opening = false, progress = 1f, wideOpen = 3f), 0.001f)
    }

    @Test
    fun aClosingDoorStartsJustOutsideAnyScreenAndNeverJumps() {
        val opening = Size(372f, 420f)
        listOf(Size(411f, 891f), Size(891f, 411f), Size(1280f, 800f)).forEach { screen ->
            val start = wideOpen(screen, opening)
            val radius = opening.width / 2 * start
            assertTrue(radius > hypot(screen.width / 2, screen.height / 2 - (opening.height * start / 2 - radius)))
            val steps = (0..50).map { doorScale(opening = false, progress = it / 50f, wideOpen = start) }
            assertTrue(steps.zipWithNext().all { (before, after) -> after <= before && before / after < 1.2f })
        }
    }

    @Test
    fun pagesUnderMoreKeepMoreMarked() {
        assertEquals(listOf(0, 1, 2, 3), rootTabs.map(::tabPlace))
        assertEquals(setOf(4), morePages.map(::tabPlace).toSet())
    }
}

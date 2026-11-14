package app.usesesame.android.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class SetupStepTest {
    @Test
    fun setupLabelsThreeSteps() {
        assertEquals("Step 1 of 3", Copy.setupStep(1))
        assertEquals("Step 2 of 3", Copy.setupStep(2))
        assertEquals("Step 3 of 3", Copy.setupStep(3))
    }
}

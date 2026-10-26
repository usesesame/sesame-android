package app.usesesame.android

import org.junit.Assert.assertEquals
import org.junit.Test

class CoreVersionLabelTest {
    @Test
    fun labelNamesTheVersion() {
        assertEquals("Core API version 1", coreApiVersionLabel(1u))
    }

    @Test
    fun labelKeepsLargeVersionsUnsigned() {
        assertEquals("Core API version 4294967295", coreApiVersionLabel(UInt.MAX_VALUE))
    }
}

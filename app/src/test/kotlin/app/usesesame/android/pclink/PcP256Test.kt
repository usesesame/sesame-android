package app.usesesame.android.pclink

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import java.math.BigInteger

class PcP256Test {
    @Test
    fun shortPublicCoordinatesAreLeftPadded() {
        assertArrayEquals(ByteArray(32).also { it[31] = 1 }, p256Coordinate(BigInteger.ONE))
        assertArrayEquals(ByteArray(32), p256Coordinate(BigInteger.ZERO))
    }

    @Test
    fun aFullWidthPositiveCoordinateDropsOnlyTheSignPrefix() {
        val coordinate = BigInteger.ONE.shiftLeft(255)
        assertArrayEquals(ByteArray(32).also { it[0] = 0x80.toByte() }, p256Coordinate(coordinate))
        assertThrows(IllegalArgumentException::class.java) { p256Coordinate(BigInteger.ONE.shiftLeft(256)) }
        assertThrows(IllegalArgumentException::class.java) { p256Coordinate(BigInteger.valueOf(-1)) }
    }
}

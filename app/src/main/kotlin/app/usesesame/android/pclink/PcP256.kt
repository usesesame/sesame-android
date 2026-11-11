package app.usesesame.android.pclink

import java.math.BigInteger

internal fun p256Coordinate(value: BigInteger): ByteArray {
    require(value.signum() >= 0 && value.bitLength() <= 256)
    val bytes = value.toByteArray()
    val offset = if (bytes.size == 33) 1 else 0
    return ByteArray(32).also {
        bytes.copyInto(it, 32 - (bytes.size - offset), offset)
    }
}

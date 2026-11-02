package app.usesesame.android.ui

import java.security.MessageDigest
import kotlin.random.Random

internal object KitGroupCheck {
    private const val DASH: Byte = '-'.code.toByte()
    private const val NUL: Byte = 0
    private const val SPACE: Byte = ' '.code.toByte()
    private const val LOWER_A: Byte = 'a'.code.toByte()
    private const val LOWER_Z: Byte = 'z'.code.toByte()
    private const val CASE_GAP = 32

    fun pick(random: Random): List<Int> {
        val first = random.nextInt(KIT_GROUPS)
        var second = random.nextInt(KIT_GROUPS - 1)
        if (second >= first) second += 1
        return listOf(first, second).sorted()
    }

    fun matches(kit: ByteArray, groups: List<Int>, first: ByteArray, second: ByteArray): Boolean {
        val expected = groupsOf(kit)
        val typedFirst = normalised(first)
        val typedSecond = normalised(second)
        val matches = groups.size == 2 &&
            MessageDigest.isEqual(typedFirst, expected.getOrNull(groups[0]) ?: ByteArray(0)) and
            MessageDigest.isEqual(typedSecond, expected.getOrNull(groups[1]) ?: ByteArray(0))
        listOf(first, second, typedFirst, typedSecond).forEach { it.fill(0) }
        expected.forEach { it.fill(0) }
        return matches
    }

    private fun groupsOf(kit: ByteArray): List<ByteArray> {
        val groups = mutableListOf<ByteArray>()
        var start = 0
        for (index in 0..kit.size) {
            if (index == kit.size || kit[index] == DASH) {
                groups.add(kit.copyOfRange(start, index))
                start = index + 1
            }
        }
        return groups
    }

    private fun normalised(typed: ByteArray): ByteArray {
        val kept = ByteArray(typed.size)
        var length = 0
        for (byte in typed) {
            if (byte in NUL..SPACE) continue
            kept[length] = upper(byte)
            length += 1
        }
        val result = kept.copyOf(length)
        kept.fill(0)
        return result
    }

    private fun upper(byte: Byte): Byte =
        if (byte in LOWER_A..LOWER_Z) (byte - CASE_GAP).toByte() else byte
}

package app.usesesame.android.ui

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

private class FakePasswordText(initial: String) : PasswordText {
    var chars = initial.toCharArray()
    var wipes = 0

    override val length: Int get() = chars.size

    override fun get(index: Int): Char = chars[index]

    override fun subSequence(startIndex: Int, endIndex: Int): CharSequence =
        throw UnsupportedOperationException()

    override fun wipe() {
        wipes++
        chars = CharArray(0)
    }
}

class PasswordInputTest {
    @Test
    fun consumeReturnsUtf8BytesAndEmptiesTheField() {
        val input = PasswordInput()
        val text = FakePasswordText("päss€")
        input.attach(text)
        assertFalse(input.isEmpty)
        assertArrayEquals("päss€".toByteArray(Charsets.UTF_8), input.consume())
        assertTrue(input.isEmpty)
        assertEquals(1, text.wipes)
    }

    @Test
    fun copyBytesReturnsTheTextAndLeavesTheFieldFilled() {
        val input = PasswordInput()
        val text = FakePasswordText("päss€")
        input.attach(text)
        assertArrayEquals("päss€".toByteArray(Charsets.UTF_8), input.copyBytes())
        assertFalse(input.isEmpty)
        assertEquals(0, text.wipes)
        assertEquals(0, PasswordInput().copyBytes().size)
    }

    @Test
    fun consumeTwiceReturnsNothingTheSecondTime() {
        val input = PasswordInput()
        input.attach(FakePasswordText("fictional"))
        input.consume()
        assertEquals(0, input.consume().size)
    }

    @Test
    fun withoutAFieldTheInputIsEmpty() {
        val input = PasswordInput()
        assertTrue(input.isEmpty)
        assertEquals(0, input.consume().size)
        input.clear()
    }

    @Test
    fun clearWipesTheAttachedText() {
        val input = PasswordInput()
        val text = FakePasswordText("fictional")
        input.attach(text)
        input.clear()
        assertTrue(input.isEmpty)
        assertEquals(1, text.wipes)
    }

    @Test
    fun detachWipesTheTextAndForgetsIt() {
        val input = PasswordInput()
        val text = FakePasswordText("fictional")
        input.attach(text)
        input.detach(text)
        assertEquals(1, text.wipes)
        assertTrue(input.isEmpty)
    }

    @Test
    fun consumeReadsTheLatestTextAfterTheFieldReplacesIt() {
        var current = StringBuilder("first")
        val wiped = mutableListOf<StringBuilder>()
        val input = PasswordInput()
        input.attach(LivePasswordText({ current }, { wiped += it as StringBuilder }))
        current = StringBuilder("second")
        assertFalse(input.isEmpty)
        assertArrayEquals("second".toByteArray(), input.consume())
        assertEquals(1, wiped.size)
        assertTrue(wiped.single() === current)
    }

    @Test
    fun clearWipesTheLatestTextAfterTheFieldReplacesIt() {
        var current = StringBuilder("first")
        val wiped = mutableListOf<StringBuilder>()
        val input = PasswordInput()
        input.attach(LivePasswordText({ current }, { wiped += it as StringBuilder }))
        current = StringBuilder("second")
        input.clear()
        assertTrue(wiped.single() === current)
    }

    @Test
    fun afterWipeRunsAfterConsumeClearAndDetach() {
        val input = PasswordInput()
        val text = FakePasswordText("fictional")
        val order = mutableListOf<String>()
        input.afterWipe = { order += "after:${text.wipes}" }
        input.attach(text)
        input.consume()
        input.clear()
        input.detach(text)
        assertEquals(listOf("after:1", "after:2", "after:3"), order)
    }

    @Test
    fun detachingAnOlderTextLeavesTheNewerOneAttached() {
        val input = PasswordInput()
        val older = FakePasswordText("older")
        val newer = FakePasswordText("newer")
        input.attach(older)
        input.attach(newer)
        input.detach(older)
        assertEquals(1, older.wipes)
        assertEquals(0, newer.wipes)
        assertArrayEquals("newer".toByteArray(), input.consume())
    }
}

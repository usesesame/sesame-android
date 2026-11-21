package app.usesesame.android.ui

import androidx.compose.runtime.snapshots.Snapshot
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

    override fun replaceWith(text: CharSequence) {
        wipes++
        chars = CharArray(text.length) { text[it] }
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

    @Test
    fun aParkedSecretSurvivesTheFieldLeavingAndReturns() {
        val input = PasswordInput()
        val first = FakePasswordText("fictional-pass")
        input.attach(first)
        input.park()
        assertEquals(0, first.length)
        input.detach(first)
        assertFalse(input.isEmpty)
        val second = FakePasswordText("")
        input.attach(second)
        assertEquals("fictional-pass", String(second.chars))
        assertArrayEquals("fictional-pass".toByteArray(), input.consume())
    }

    @Test
    fun aParkedSecretCanBeConsumedWithoutAField() {
        val input = PasswordInput()
        val text = FakePasswordText("fictional-pass")
        input.attach(text)
        input.park()
        input.detach(text)
        assertArrayEquals("fictional-pass".toByteArray(), input.consume())
        assertTrue(input.isEmpty)
    }

    @Test
    fun parkingAnEmptyFieldParksNothing() {
        val input = PasswordInput()
        input.attach(FakePasswordText(""))
        input.park()
        assertTrue(input.isEmpty)
    }

    @Test
    fun clearWipesAParkedSecret() {
        val input = PasswordInput()
        val text = FakePasswordText("fictional-pass")
        input.attach(text)
        input.park()
        input.detach(text)
        input.clear()
        assertTrue(input.isEmpty)
        assertEquals(0, input.consume().size)
    }

    @Test
    fun refillWithoutAFieldParksTheBytesAndWipesThemOnAttach() {
        val input = PasswordInput()
        val bytes = "fictional-pass".toByteArray()
        input.refill(bytes)
        val text = FakePasswordText("")
        input.attach(text)
        assertEquals("fictional-pass", String(text.chars))
        assertTrue(bytes.all { it == 0.toByte() })
    }

    private fun readersOf(input: PasswordInput): Set<Any> {
        val reads = mutableSetOf<Any>()
        val snapshot = Snapshot.takeSnapshot { reads += it }
        try {
            snapshot.enter { input.isEmpty }
        } finally {
            snapshot.dispose()
        }
        return reads
    }

    private fun changedBy(change: () -> Unit): Set<Any> {
        val changed = mutableSetOf<Any>()
        val handle = Snapshot.registerApplyObserver { written, _ -> changed.addAll(written) }
        try {
            change()
            Snapshot.sendApplyNotifications()
        } finally {
            handle.dispose()
        }
        return changed
    }

    @Test
    fun textSetWithoutTypingTellsTheFormThatReadsIt() {
        val input = PasswordInput()
        val text = FakePasswordText("")
        input.attach(text)
        val readers = readersOf(input)
        assertTrue(readers.isNotEmpty())
        assertTrue(input.isEmpty)
        val changed = changedBy {
            text.chars = "fictional-otter-meadow-42".toCharArray()
            input.contentChanged()
        }
        assertTrue(changed.any { it in readers })
        assertFalse(input.isEmpty)
    }

    @Test
    fun clearingTheTextTellsTheFormThatReadsIt() {
        val input = PasswordInput()
        val text = FakePasswordText("fictional-otter-meadow-42")
        input.attach(text)
        assertFalse(input.isEmpty)
        val readers = readersOf(input)
        val changed = changedBy {
            text.chars = CharArray(0)
            input.contentChanged()
        }
        assertTrue(changed.any { it in readers })
        assertTrue(input.isEmpty)
    }

    @Test
    fun everyWayTheSecretChangesUpdatesWhatTheFormReads() {
        val input = PasswordInput()
        val text = FakePasswordText("")
        input.attach(text)
        input.fill("fictional-otter-meadow-42")
        assertFalse(input.isEmpty)
        input.consume()
        assertTrue(input.isEmpty)
        input.refill("fictional-otter-meadow-42".toByteArray())
        assertFalse(input.isEmpty)
        input.clear()
        assertTrue(input.isEmpty)
        input.fill("fictional-otter-meadow-42")
        input.park()
        input.detach(text)
        assertFalse(input.isEmpty)
        input.attach(FakePasswordText(""))
        assertFalse(input.isEmpty)
        input.clear()
        assertTrue(input.isEmpty)
    }
}

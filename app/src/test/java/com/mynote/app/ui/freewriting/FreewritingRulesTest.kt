package com.mynote.app.ui.freewriting

import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FreewritingRulesTest {

    @Test
    fun committedLengthKeepsCurrentLineAndCapsAtEighty() {
        assertEquals(0, FreewritingRules.committedLengthAfter("abc", 0))
        assertEquals(4, FreewritingRules.committedLengthAfter("abc\n", 0))
        assertEquals(20, FreewritingRules.committedLengthAfter("a".repeat(100), 0))
        assertEquals(50, FreewritingRules.committedLengthAfter("a".repeat(100), 50))
        assertEquals(3, FreewritingRules.committedLengthAfter("abc", 100))
        assertEquals(3, FreewritingRules.committedLengthAfter("abcdef", 3, composing = true))
    }

    @Test
    fun allowEditOnlyAllowsAppendAndComposition() {
        assertTrue(FreewritingRules.allowEdit(TextFieldValue("abc"), TextFieldValue("abcd")))
        assertTrue(
            FreewritingRules.allowEdit(
                TextFieldValue("abc"),
                TextFieldValue("abc", selection = TextRange(1))
            )
        )
        assertFalse(FreewritingRules.allowEdit(TextFieldValue("abcd"), TextFieldValue("abc")))
        assertFalse(FreewritingRules.allowEdit(TextFieldValue("abcd"), TextFieldValue("x")))
        assertTrue(
            FreewritingRules.allowEdit(
                TextFieldValue("ni", composition = TextRange(0, 2)),
                TextFieldValue("你好")
            )
        )
        assertFalse(
            FreewritingRules.allowEdit(
                TextFieldValue("abni", composition = TextRange(2, 4)),
                TextFieldValue("你好")
            )
        )
    }

    @Test
    fun maskPreviewHidesCharactersAndKeepsNewlines() {
        val hidden = "第一行\n第二行"
        val masked = FreewritingRules.maskPreview(hidden, seed = 7L)
        assertEquals(hidden.length, masked.length)
        assertEquals('\n', masked[3])
        assertTrue(masked.filter { it != '\n' }.none { it in hidden })
        assertEquals(masked, FreewritingRules.maskPreview(hidden, seed = 7L))
        assertTrue(FreewritingRules.maskPreview("x".repeat(1000), 7L).length <= 240)
    }

    @Test
    fun remainingAndFormat() {
        assertEquals(0L, FreewritingRules.remainingMs(1000L, 1500L))
        assertEquals(600L, FreewritingRules.remainingMs(1000L, 400L))
        assertEquals("05:00", FreewritingRules.formatRemaining(300_000L))
        assertEquals("01:01", FreewritingRules.formatRemaining(61_000L))
        assertEquals("00:00", FreewritingRules.formatRemaining(-5L))
    }

    @Test
    fun durationValidation() {
        assertFalse(FreewritingRules.isValidMinutes(0))
        assertTrue(FreewritingRules.isValidMinutes(1))
        assertTrue(FreewritingRules.isValidMinutes(120))
        assertFalse(FreewritingRules.isValidMinutes(121))
    }
}

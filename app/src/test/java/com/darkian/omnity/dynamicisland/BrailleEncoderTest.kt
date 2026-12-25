package com.darkian.omnity.dynamicisland

import com.darkian.omnity.dynamicisland.ui.BrailleEncoder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The Smbraille style's text: letters as braille dot blocks, packed two by four. */
class BrailleEncoderTest {

    @Test fun aLetterIsTwoBrailleRowsOfBrailleDots() {
        val lines = BrailleEncoder.encode("A")
        // 5 glyph rows padded to a multiple of 4: two braille rows.
        assertEquals(2, lines.size)
        assertTrue(lines.all { line -> line.all { it in '⠀'..'⣿' } })
        assertTrue("A raises dots", lines.joinToString("").any { it != BrailleEncoder.BLANK })
    }

    @Test fun lowercaseReadsAsUppercase() {
        assertEquals(BrailleEncoder.encode("HELLO"), BrailleEncoder.encode("hello"))
    }

    @Test fun differentTextDrawsDifferentlyAndLongerTextRunsWider() {
        assertNotEquals(BrailleEncoder.encode("AB"), BrailleEncoder.encode("BA"))
        assertTrue(
            BrailleEncoder.encode("A B").first().length > BrailleEncoder.encode("AB").first().length,
        )
        assertTrue(BrailleEncoder.encode("HELLO").first().length > BrailleEncoder.encode("HI").first().length)
    }

    @Test fun blankAndUnknownTextAreBlankCells() {
        assertEquals(listOf(BrailleEncoder.BLANK.toString()), BrailleEncoder.encode(""))
        assertTrue(BrailleEncoder.encode(" ").all { line -> line.all { it == BrailleEncoder.BLANK } })
        // A character the font doesn't know is an empty cell, not a crash or a wrong letter.
        assertEquals(BrailleEncoder.encode(" "), BrailleEncoder.encode("~"))
        assertEquals(BrailleEncoder.encode("A A"), BrailleEncoder.encode("A~A"))
    }

    @Test fun wrappingKeepsLinesWithinTheLimit() {
        val lines = BrailleEncoder.wrap("one two three four", 7)
        assertTrue(lines.isNotEmpty())
        assertTrue(lines.all { it.length <= 7 })
        assertEquals(listOf("one two"), BrailleEncoder.wrap("one two", 7))
        assertTrue(BrailleEncoder.wrap("", 5).isEmpty())
        assertTrue(BrailleEncoder.wrap("   ", 5).isEmpty())
    }

    @Test fun progressBarFillsByFraction() {
        assertEquals(BrailleEncoder.EMPTY.toString().repeat(12), BrailleEncoder.progressBar(0f))
        assertEquals(BrailleEncoder.FULL.toString().repeat(12), BrailleEncoder.progressBar(1f))
        assertEquals(6, BrailleEncoder.progressBar(0.5f).count { it == BrailleEncoder.FULL })
        assertEquals(BrailleEncoder.progressBar(1f), BrailleEncoder.progressBar(2f))
        assertEquals(BrailleEncoder.progressBar(0f), BrailleEncoder.progressBar(-1f))
        assertEquals(4, BrailleEncoder.progressBar(0.5f, cells = 4).length)
    }
}

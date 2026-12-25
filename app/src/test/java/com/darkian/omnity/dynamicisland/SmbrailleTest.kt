package com.darkian.omnity.dynamicisland

import com.darkian.omnity.dynamicisland.ui.Smbraille
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The Smbraille style renders the real SMbraille FIGlet font (`toilet -f smbraille`),
 * not a generic dot matrix. Every expected value below is the reference binary's own
 * output for that input, captured from the installed toilet + smbraille.tlf, so a
 * wrong glyph or layout rule fails here instead of in the user's pill.
 */
class SmbrailleTest {

    @Test fun omnityMatchesTheReferenceExactly() {
        assertEquals(
            listOf(" ⡎⢱ ⣀⣀  ⣀⡀ ⠄ ⣰⡀ ⡀⢀", " ⠣⠜ ⠇⠇⠇ ⠇⠸ ⠇ ⠘⠤ ⣑⡺"),
            Smbraille.render("Omnity"),
        )
    }

    @Test fun severalWordsMatchTheReferenceExactly() {
        assertEquals(listOf(" ⣇⣸ ⢀⡀ ⡇ ⡇ ⢀⡀", " ⠇⠸ ⠣⠭ ⠣ ⠣ ⠣⠜"), Smbraille.render("Hello"))
        assertEquals(
            listOf(" ⣇⣸ ⢀⡀ ⡇ ⡇ ⢀⡀   ⢺  ⠊⡱ ⢉⡹ ⡇", " ⠇⠸ ⠣⠭ ⠣ ⠣ ⠣⠜   ⠼⠄ ⠮⠤ ⠤⠜ ⠅"),
            Smbraille.render("Hello 123!"),
        )
        assertEquals(
            listOf(
                " ⢹⠁ ⣇⡀ ⢀⡀   ⢀⣀ ⡀⢀ ⠄ ⢀⣀ ⡇⡠   ⣇⡀ ⡀⣀ ⢀⡀ ⡀ ⢀ ⣀⡀   ⣰⡁ ⢀⡀ ⡀⢀",
                " ⠸  ⠇⠸ ⠣⠭   ⠣⢼ ⠣⠼ ⠇ ⠣⠤ ⠏⠢   ⠧⠜ ⠏  ⠣⠜ ⠱⠱⠃ ⠇⠸   ⢸  ⠣⠜ ⠜⠣",
            ),
            Smbraille.render("The quick brown fox"),
        )
        assertEquals(listOf(" ⣎⣱ ⢀⣀ ⣏⡱ ⣇⡀   ⣎⣵ ⢎⣱", " ⠇⠸ ⠣⠼ ⠧⠜ ⠧⠜   ⠫⠜ ⠠⠜"), Smbraille.render("AaBb 09"))
        assertEquals(
            listOf(" ⡏⢱ ⢀⡀ ⣀⡀ ⠃ ⣰⡀   ⢀⣀ ⣰⡀ ⢀⡀ ⣀⡀ ⡇", " ⠧⠜ ⠣⠜ ⠇⠸   ⠘⠤   ⠭⠕ ⠘⠤ ⠣⠜ ⡧⠜ ⠅"),
            Smbraille.render("Don't stop!"),
        )
        assertEquals(listOf(" ⡇⢸ ⣀⣀  ⡷⢾ ⡇⢸", " ⠟⠻ ⠇⠇⠇ ⠇⠸ ⠟⠻"), Smbraille.render("WmMW"))
        assertEquals(
            listOf(" ⢀⣀ ⣀⣀  ⣇⡀ ⡀⣀ ⢀⣀ ⠄ ⡇ ⡇ ⢀⡀", " ⠭⠕ ⠇⠇⠇ ⠧⠜ ⠏  ⠣⠼ ⠇ ⠣ ⠣ ⠣⠭"),
            Smbraille.render("smbraille"),
        )
    }

    @Test fun lowerAndUpperCaseAreDifferentGlyphs() {
        // The old encoder uppercased everything; the real font has distinct lowercase
        // glyphs (and the reference renders them differently).
        assertNotEquals(Smbraille.render("A"), Smbraille.render("a"))
        assertEquals(listOf(" ⣎⣱", " ⠇⠸"), Smbraille.render("A"))
        assertEquals(listOf(" ⢀⣀", " ⠣⠼"), Smbraille.render("a"))
    }

    @Test fun germanGlyphsMatchTheReference() {
        assertEquals(
            listOf(" ⣕⣪ ⡕⢪ ⡅⢨ ⢂⣐ ⢂⡐ ⡂⢐ ⡔⡢", " ⠇⠸ ⠣⠜ ⠣⠜ ⠣⠼ ⠣⠜ ⠣⠼ ⡇⠜"),
            Smbraille.render("ÄÖÜäöüß"),
        )
    }

    @Test fun missingCharactersPrintThemselvesOnTheSecondRow() {
        // The font's listed missing characters have a blank top row and print the
        // character itself, one column wide, on the second — as toilet does.
        assertEquals(listOf("   ", "#$%"), Smbraille.render("#$%"))
        assertEquals(listOf(" ", "?"), Smbraille.render("?"))
    }

    @Test fun charactersWithoutGlyphsAreDropped() {
        // é (and Greek, emoji, …) have no glyph: the reference drops them entirely,
        // they do not become blank cells.
        assertEquals(Smbraille.render("caf"), Smbraille.render("café"))
        assertEquals(Smbraille.render("ab"), Smbraille.render("a€b"))
        assertEquals(Smbraille.render("ab"), Smbraille.render("a😀b"))
        assertEquals(listOf("", ""), Smbraille.render("Ω"))
    }

    @Test fun emptyIsTwoEmptyRows() {
        assertEquals(listOf("", ""), Smbraille.render(""))
        assertEquals("\n", Smbraille.encode(""))
    }

    @Test fun tabsExpandToEightColumnInputStops() {
        assertEquals(
            listOf(" ⢀⣀               ⣇⡀", " ⠣⠼               ⠧⠜"),
            Smbraille.render("a\tb"),
        )
        assertEquals(Smbraille.render("a       b"), Smbraille.render("a\tb"))
    }

    @Test fun wrappingKeepsSourceLinesWithinTheLimit() {
        assertEquals(listOf("one two", "three"), Smbraille.wrap("one two three", 7))
        assertEquals(listOf("abcd", "efgh"), Smbraille.wrap("abcdefgh", 4))
        assertEquals(listOf(""), Smbraille.wrap("   ", 5))
        assertEquals(listOf(""), Smbraille.wrap("", 5))
        // Wrapped lines render independently, each as its own two-row block.
        val lines = Smbraille.wrap("hello world again", 6)
        assertTrue(lines.all { it.length <= 6 })
        assertEquals(lines.size * 2, lines.flatMap { Smbraille.render(it) }.size)
    }

    /** `toilet -F metal`: band ((x + 8y) / 16) % 4 over the block — verified against the
     *  reference's ANSI runs for Omnity (row 0 bright until the last glyph turns blue at
     *  x=16; row 1 turns blue already at x=8) and for a long run of one glyph. */
    @Test fun metalBandsFollowTheReferenceFormula() {
        // Omnity row 0: every braille cell bright (band 0) except the last glyph's (band 1).
        assertEquals(0, Smbraille.metalBand(14, 0))
        assertEquals(1, Smbraille.metalBand(16, 0))
        assertEquals(1, Smbraille.metalBand(17, 0))
        // Omnity row 1: bright through the m, blue from the n on.
        assertEquals(0, Smbraille.metalBand(6, 1))
        assertEquals(1, Smbraille.metalBand(8, 1))
        // The full cycle: bright blue, blue, white, bright black, then around again,
        // sheared 8 columns per row.
        assertEquals(listOf(0, 1, 2, 3, 0), (0..4).map { Smbraille.metalBand(it * 16 + 1, 0) })
        assertEquals(0, Smbraille.metalBand(1, 1)) // (1 + 8) / 16 = 0
        assertEquals(0, Smbraille.metalBand(7, 1))
        assertEquals(2, Smbraille.metalBand(24, 1))
        assertEquals(3, Smbraille.metalBand(40, 1))
        assertEquals(0, Smbraille.metalBand(56, 1))
    }

}

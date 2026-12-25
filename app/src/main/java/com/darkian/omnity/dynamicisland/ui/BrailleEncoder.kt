package com.darkian.omnity.dynamicisland.ui

import kotlin.math.roundToInt

/**
 * Draws text the way `toilet -f smbraille` does: each letter as a block of braille dots.
 *
 * Letters come from a built-in 3x5 dot font (lowercase reads as uppercase, anything the
 * font doesn't know is a blank cell). The dot bitmap is packed two columns by four rows
 * at a time into Unicode braille patterns (U+2800..U+28FF), so a line of text is a few
 * lines of braille characters. Pure Kotlin, no Android: unit-tested directly. Nothing
 * here shells out to `toilet`; the Smbraille style is this native treatment plus the
 * metallic gradient its presenter paints over it.
 */
object BrailleEncoder {

    /** One braille cell with no dots raised. */
    const val BLANK = '⠀'

    /** A full cell: every dot raised. */
    const val FULL = '⣿'

    /** The lowest cell: only the bottom-left dot raised, for empty progress. */
    const val EMPTY = '⣀'

    /** Heights are padded to a multiple of a braille cell's four rows. */
    private const val GLYPH_ROWS = 5
    private const val CELL_ROWS = 4

    // The 3x5 dot font, rows top to bottom; '#' raises a dot.
    private val FONT: Map<Char, List<String>> = mapOf(
        'A' to listOf("###", "#.#", "###", "#.#", "#.#"),
        'B' to listOf("##.", "#.#", "##.", "#.#", "##."),
        'C' to listOf(".##", "#..", "#..", "#..", ".##"),
        'D' to listOf("##.", "#.#", "#.#", "#.#", "##."),
        'E' to listOf("###", "#..", "##.", "#..", "###"),
        'F' to listOf("###", "#..", "##.", "#..", "#.."),
        'G' to listOf(".##", "#..", "#.#", "#.#", ".##"),
        'H' to listOf("#.#", "#.#", "###", "#.#", "#.#"),
        'I' to listOf("###", ".#.", ".#.", ".#.", "###"),
        'J' to listOf("..#", "..#", "..#", "#.#", ".#."),
        'K' to listOf("#.#", "#.#", "##.", "#.#", "#.#"),
        'L' to listOf("#..", "#..", "#..", "#..", "###"),
        'M' to listOf("#.#", "###", "###", "#.#", "#.#"),
        'N' to listOf("#.#", "###", "#.#", "#.#", "#.#"),
        'O' to listOf(".#.", "#.#", "#.#", "#.#", ".#."),
        'P' to listOf("##.", "#.#", "##.", "#..", "#.."),
        'Q' to listOf(".#.", "#.#", "#.#", ".#.", "..#"),
        'R' to listOf("##.", "#.#", "##.", "#.#", "#.#"),
        'S' to listOf(".##", "#..", ".#.", "..#", "##."),
        'T' to listOf("###", ".#.", ".#.", ".#.", ".#."),
        'U' to listOf("#.#", "#.#", "#.#", "#.#", "###"),
        'V' to listOf("#.#", "#.#", "#.#", "#.#", ".#."),
        'W' to listOf("#.#", "#.#", "#.#", "###", "###"),
        'X' to listOf("#.#", "#.#", ".#.", "#.#", "#.#"),
        'Y' to listOf("#.#", "#.#", ".#.", ".#.", ".#."),
        'Z' to listOf("###", "..#", ".#.", "#..", "###"),
        '0' to listOf(".#.", "#.#", "#.#", "#.#", "###"),
        '1' to listOf(".#.", "##.", ".#.", ".#.", "###"),
        '2' to listOf("##.", "..#", "##.", "#..", "###"),
        '3' to listOf("##.", "..#", ".##", "..#", "##."),
        '4' to listOf("#.#", "#.#", "###", "..#", "..#"),
        '5' to listOf("###", "#..", "##.", "..#", "##."),
        '6' to listOf(".##", "#..", "##.", "#.#", ".#."),
        '7' to listOf("###", "..#", ".#.", ".#.", ".#."),
        '8' to listOf(".#.", "#.#", ".#.", "#.#", ".#."),
        '9' to listOf(".#.", "#.#", ".##", "..#", "##."),
        ' ' to listOf("...", "...", "...", "...", "..."),
        '.' to listOf("...", "...", "...", "...", ".#."),
        ',' to listOf("...", "...", "...", ".#.", "#.."),
        '-' to listOf("...", "...", "###", "...", "..."),
        ':' to listOf("...", ".#.", "...", ".#.", "..."),
        '\'' to listOf(".#.", ".#.", "...", "...", "..."),
        '!' to listOf(".#.", ".#.", ".#.", "...", ".#."),
        '?' to listOf("##.", "..#", ".#.", "...", ".#."),
        '/' to listOf("..#", "..#", ".#.", "#..", "#.."),
        '(' to listOf("..#", ".#.", ".#.", ".#.", "..#"),
        ')' to listOf("#..", ".#.", ".#.", ".#.", "#.."),
        '+' to listOf("...", ".#.", "###", ".#.", "..."),
        '&' to listOf("###", "#.#", ".#.", "#.#", "#.#"),
        '%' to listOf("#.#", "..#", ".#.", "#..", "#.#"),
        '@' to listOf(".##", "#.#", "#.#", "#..", ".##"),
        '•' to listOf("...", ".#.", "...", "...", "..."),
    )

    private val BLANK_GLYPH = List(GLYPH_ROWS) { "..." }

    /** Braille dot bits for (column, row) inside one cell, in Unicode order. */
    private val DOT_BITS = intArrayOf(0x01, 0x02, 0x04, 0x08, 0x10, 0x20, 0x40, 0x80)

    /**
     * [text] as braille lines: one string per row of braille cells, the glyphs one dot
     * column apart. Blank text is one blank cell, so a presenter always has a line.
     */
    fun encode(text: CharSequence): List<String> {
        val upper = text.toString().uppercase()
        if (upper.isEmpty()) return listOf(BLANK.toString())
        // The dot bitmap: glyph rows joined by one blank column.
        val rows = (0 until GLYPH_ROWS).map { r ->
            buildString {
                upper.forEachIndexed { i, ch ->
                    if (i > 0) append('.')
                    append(FONT[ch.uppercaseChar()]?.get(r) ?: BLANK_GLYPH[r])
                }
            }
        }
        val width = rows.first().length
        val paddedWidth = if (width % 2 == 0) width else width + 1
        val paddedRows = (rows.map { it.padEnd(paddedWidth, '.') } +
            List(CELL_ROWS - GLYPH_ROWS % CELL_ROWS) { ".".repeat(paddedWidth) })
        val lines = mutableListOf<String>()
        var r = 0
        while (r < paddedRows.size) {
            val line = StringBuilder(paddedWidth / 2)
            var c = 0
            while (c < paddedWidth) {
                var bits = 0
                for (dy in 0 until CELL_ROWS) {
                    for (dx in 0..1) {
                        if (paddedRows[r + dy][c + dx] == '#') {
                            // Braille order: left column top-to-bottom, then the right.
                            bits = bits or DOT_BITS[dx * CELL_ROWS + dy]
                        }
                    }
                }
                line.append((0x2800 + bits).toChar())
                c += 2
            }
            lines += line.toString()
            r += CELL_ROWS
        }
        return lines
    }

    /** [text] wrapped on word boundaries to lines of at most [maxChars] characters. */
    fun wrap(text: CharSequence, maxChars: Int): List<String> {
        val words = text.toString().trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
        if (words.isEmpty()) return emptyList()
        val out = mutableListOf<String>()
        var line = ""
        for (word in words) {
            val piece = if (word.length > maxChars) word else word
            if (line.isEmpty()) {
                line = piece.take(maxChars)
            } else if (line.length + 1 + piece.length <= maxChars) {
                line += " $piece"
            } else {
                out += line
                line = piece.take(maxChars)
            }
        }
        if (line.isNotEmpty()) out += line
        return out
    }

    /** [fraction] (clamped to 0..1) as [cells] braille cells, full ones first. */
    fun progressBar(fraction: Float, cells: Int = 12): String {
        val n = cells.coerceAtLeast(1)
        val filled = (fraction.coerceIn(0f, 1f) * n).roundToInt().coerceIn(0, n)
        return FULL.toString().repeat(filled) + EMPTY.toString().repeat(n - filled)
    }
}

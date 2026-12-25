// Smbraille: a native renderer for the SMbraille FIGlet font, as `toilet -f smbraille`
// renders it. The glyph table below is generated from the installed smbraille.tlf
// (Sam Hocevar, 2006; TOIlet distribution) — see THIRD_PARTY_NOTICES.md for its licence
// (WTFPL-2, which permits bundling with this notice). Nothing here runs `toilet` at
// runtime; the layout rules were verified against the reference binary (see SmbrailleTest).
//
// Font/layout facts (from the .tlf header `tlf2a<hardblank> 2 3 6 -1 15 0 0 0` and the
// reference output):
//  - height 2, hardblank U+007F (renders as a space), 15 comment lines, then one glyph
//    per character U+0020..U+007E plus Ä Ö Ü ä ö ü ß, each 2 rows terminated by the
//    character itself as endmark (last row doubled).
//  - Glyphs are concatenated at full width: no kerning/smushing/separator is needed to
//    reproduce the reference (verified on dozens of strings), because every glyph carries
//    its own leading blank column(s).
//  - The characters listed as missing in the font (# $ % & * + , : ; < > ?) have a blank
//    top row and print themselves on the second row, one column wide — preserved here.
//  - Tabs expand in the input to the next multiple-of-8 column (each space is then a
//    width-2 space glyph), exactly as the reference does.
//  - Characters with no glyph (é, Greek, emoji, …) are dropped entirely (zero width), as
//    the reference drops them.
package com.darkian.omnity.dynamicisland.ui

/**
 * `toilet -f smbraille` rendering, natively: [render] concatenates the font's glyphs.
 * Pure Kotlin (no Android types), so it is unit-tested against reference output.
 */
object Smbraille {

    /** One rendered block: exactly [HEIGHT] rows for any one input line. */
    const val HEIGHT = 2

    // char -> (row 0, row 1), hardblank already rendered as a space.
    private val GLYPHS: Map<Char, Pair<String, String>> = mapOf(
        ' ' to ("  " to "  "),
        '!' to (" ⡇" to " ⠅"),
        '"' to (" ⠃⠃" to "   "),
        '#' to (" " to "#"),
        '$' to (" " to "$"),
        '%' to (" " to "%"),
        '&' to (" " to "&"),
        '\'' to (" ⠃" to "  "),
        '(' to (" ⡔⠁" to " ⠣⡀"),
        ')' to (" ⠈⢢" to " ⢀⠜"),
        '*' to (" " to "*"),
        '+' to (" " to "+"),
        ',' to (" " to ","),
        '-' to ("   " to " ⠉⠉"),
        '.' to ("  " to " ⠶"),
        '/' to ("  ⡜" to " ⠎ "),
        '0' to (" ⣎⣵" to " ⠫⠜"),
        '1' to (" ⢺ " to " ⠼⠄"),
        '2' to (" ⠊⡱" to " ⠮⠤"),
        '3' to (" ⢉⡹" to " ⠤⠜"),
        '4' to (" ⢇⣸" to "  ⠸"),
        '5' to (" ⣏⡉" to " ⠤⠜"),
        '6' to (" ⣎⡁" to " ⠣⠜"),
        '7' to (" ⠉⡹" to " ⠸ "),
        '8' to (" ⢎⡱" to " ⠣⠜"),
        '9' to (" ⢎⣱" to " ⠠⠜"),
        ':' to (" " to ":"),
        ';' to (" " to ";"),
        '<' to (" " to "<"),
        '=' to (" ⣀⣀" to " ⠒⠒"),
        '>' to (" " to ">"),
        '?' to (" " to "?"),
        '@' to (" ⣎⣱" to " ⠫⠥"),
        'A' to (" ⣎⣱" to " ⠇⠸"),
        'B' to (" ⣏⡱" to " ⠧⠜"),
        'C' to (" ⡎⠑" to " ⠣⠔"),
        'D' to (" ⡏⢱" to " ⠧⠜"),
        'E' to (" ⣏⡉" to " ⠧⠤"),
        'F' to (" ⣏⡉" to " ⠇ "),
        'G' to (" ⡎⠑" to " ⠣⠝"),
        'H' to (" ⣇⣸" to " ⠇⠸"),
        'I' to (" ⡇" to " ⠇"),
        'J' to (" ⠈⢹" to " ⠣⠜"),
        'K' to (" ⣇⠜" to " ⠇⠱"),
        'L' to (" ⡇ " to " ⠧⠤"),
        'M' to (" ⡷⢾" to " ⠇⠸"),
        'N' to (" ⡷⣸" to " ⠇⠹"),
        'O' to (" ⡎⢱" to " ⠣⠜"),
        'P' to (" ⣏⡱" to " ⠇ "),
        'Q' to (" ⡎⢱" to " ⠣⠪"),
        'R' to (" ⣏⡱" to " ⠇⠱"),
        'S' to (" ⢎⡑" to " ⠢⠜"),
        'T' to (" ⢹⠁" to " ⠸ "),
        'U' to (" ⡇⢸" to " ⠣⠜"),
        'V' to (" ⡇⢸" to " ⠸⠃"),
        'W' to (" ⡇⢸" to " ⠟⠻"),
        'X' to (" ⢇⡸" to " ⠇⠸"),
        'Y' to (" ⢇⢸" to "  ⠇"),
        'Z' to (" ⢉⠝" to " ⠮⠤"),
        '[' to (" ⡏" to " ⣇"),
        '\\' to (" ⢣ " to "  ⠱"),
        ']' to (" ⢹" to " ⣸"),
        '^' to (" ⠊⠂" to "   "),
        '_' to ("   " to " ⠤⠤"),
        '`' to (" ⠑" to "  "),
        'a' to (" ⢀⣀" to " ⠣⠼"),
        'b' to (" ⣇⡀" to " ⠧⠜"),
        'c' to (" ⢀⣀" to " ⠣⠤"),
        'd' to (" ⢀⣸" to " ⠣⠼"),
        'e' to (" ⢀⡀" to " ⠣⠭"),
        'f' to (" ⣰⡁" to " ⢸ "),
        'g' to (" ⢀⡀" to " ⣑⡺"),
        'h' to (" ⣇⡀" to " ⠇⠸"),
        'i' to (" ⠄" to " ⠇"),
        'j' to (" ⠠" to " ⡸"),
        'k' to (" ⡇⡠" to " ⠏⠢"),
        'l' to (" ⡇" to " ⠣"),
        'm' to (" ⣀⣀ " to " ⠇⠇⠇"),
        'n' to (" ⣀⡀" to " ⠇⠸"),
        'o' to (" ⢀⡀" to " ⠣⠜"),
        'p' to (" ⣀⡀" to " ⡧⠜"),
        'q' to (" ⢀⣀" to " ⠣⢼"),
        'r' to (" ⡀⣀" to " ⠏ "),
        's' to (" ⢀⣀" to " ⠭⠕"),
        't' to (" ⣰⡀" to " ⠘⠤"),
        'u' to (" ⡀⢀" to " ⠣⠼"),
        'v' to (" ⡀⢀" to " ⠱⠃"),
        'w' to (" ⡀ ⢀" to " ⠱⠱⠃"),
        'x' to (" ⡀⢀" to " ⠜⠣"),
        'y' to (" ⡀⢀" to " ⣑⡺"),
        'z' to (" ⣀⣀" to " ⠴⠥"),
        '{' to (" ⡰⠁" to " ⠘⠄"),
        '|' to (" ⡇" to " ⠇"),
        '}' to (" ⠈⢆" to " ⠠⠃"),
        '~' to (" ⡠⡠" to "   "),
        'Ä' to (" ⣕⣪" to " ⠇⠸"),
        'Ö' to (" ⡕⢪" to " ⠣⠜"),
        'Ü' to (" ⡅⢨" to " ⠣⠜"),
        'ä' to (" ⢂⣐" to " ⠣⠼"),
        'ö' to (" ⢂⡐" to " ⠣⠜"),
        'ü' to (" ⡂⢐" to " ⠣⠼"),
        'ß' to (" ⡔⡢" to " ⡇⠜"),
    )

    fun hasGlyph(ch: Char): Boolean = ch in GLYPHS

    /** The glyph's two rows, or null when the font has no glyph for [ch] (dropped). */
    fun glyph(ch: Char): Pair<String, String>? = GLYPHS[ch]

    /**
     * Renders one input line to its two braille rows, exactly as the reference does:
     * glyphs concatenated at full width, tabs expanded to 8-column input stops first,
     * glyph-less characters dropped. An empty (or all-dropped) line renders as two
     * empty rows, where the reference prints nothing at all.
     */
    fun render(text: CharSequence): List<String> {
        val expanded = expandTabs(text.toString())
        var row0 = ""
        var row1 = ""
        for (ch in expanded) {
            val g = GLYPHS[ch] ?: continue
            row0 += g.first
            row1 += g.second
        }
        return listOf(row0, row1)
    }

    /** [text] rendered and joined with a newline, for a TextView. */
    fun encode(text: CharSequence): String = render(text).joinToString("\n")

    /** Expands tabs to spaces at 8-column input stops, as the reference does. */
    fun expandTabs(text: String): String {
        if ('\t' !in text) return text
        val sb = StringBuilder(text.length + 8)
        var col = 0
        for (ch in text) {
            if (ch == '\t') {
                val n = 8 - col % 8
                repeat(n) { sb.append(' ') }
                col += n
            } else {
                sb.append(ch); col++
            }
        }
        return sb.toString()
    }

    /**
     * Wraps [text] on word boundaries to source lines of at most [maxChars] input
     * characters (words longer than the limit are hard-split). Blank text wraps to
     * one empty line.
     */
    fun wrap(text: CharSequence, maxChars: Int): List<String> {
        val limit = maxChars.coerceAtLeast(1)
        val words = text.toString().replace('\t', ' ').split(Regex("\\s+")).filter { it.isNotEmpty() }
        if (words.isEmpty()) return listOf("")
        val out = mutableListOf<String>()
        var line = ""
        for (word in words) {
            var rest = word
            while (rest.isNotEmpty()) {
                if (line.isEmpty()) {
                    if (rest.length <= limit) { line = rest; rest = "" }
                    else { out += rest.take(limit); rest = rest.drop(limit) }
                } else if (line.length + 1 + rest.length <= limit) {
                    line += " $rest"; rest = ""
                } else if (rest.length > limit) {
                    // Fill this line's remainder is hard to read; just break and split the word.
                    out += line; line = ""
                } else {
                    out += line; line = rest; rest = ""
                }
            }
        }
        if (line.isNotEmpty()) out += line
        return out.ifEmpty { listOf("") }
    }

    /**
     * The `toilet -F metal` colour band for the output cell at column [x], row [y] of a
     * rendered block, as an index into [METAL_COLORS]. Determined empirically from the
     * reference binary: the band is `((x + 8y) / 16) % 4` over the whole block (spaces
     * are emitted uncoloured by the reference and consume no span here).
     */
    fun metalBand(x: Int, y: Int): Int = ((x + 8 * y) / 16) % 4

    /**
     * The metal palette, in band order: bright blue, blue, white, bright black — the
     * ANSI colours the reference cycles through (`1;34;94`, `34`, `37`, `1;30;90`),
     * lifted to hues that stay legible on the island's black/glass surface.
     */
    val METAL_COLORS: IntArray = intArrayOf(
        0xFF5E8BFF.toInt(), // bright blue
        0xFF2E63E7.toInt(), // blue
        0xFFD9D9DE.toInt(), // white
        0xFF7A7A85.toInt(), // bright black
    )

}


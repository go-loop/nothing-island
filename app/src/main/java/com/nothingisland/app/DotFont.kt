package com.nothingisland.app

import android.graphics.Canvas
import android.graphics.Paint

/**
 * A 5x7 dot-matrix typeface drawn as circles. It is the island's signature: the clock, the call
 * timer, the battery level and the initial on a badge are all drawn with it. Only digits, capital
 * letters and a few symbols exist; anything else is left blank.
 */
internal object DotFont {
    const val ALIGN_LEFT = 0
    const val ALIGN_CENTER = 1
    const val ALIGN_RIGHT = 2

    private const val ROWS = 7
    private const val COLUMNS = 5

    // One glyph per line: the character, then seven rows of five bits (1 = dot).
    private val DATA = listOf(
        "0 01110 10001 10011 10101 11001 10001 01110",
        "1 00100 01100 00100 00100 00100 00100 01110",
        "2 01110 10001 00001 00010 00100 01000 11111",
        "3 11110 00001 00001 01110 00001 00001 11110",
        "4 00010 00110 01010 10010 11111 00010 00010",
        "5 11111 10000 11110 00001 00001 10001 01110",
        "6 00110 01000 10000 11110 10001 10001 01110",
        "7 11111 00001 00010 00100 01000 01000 01000",
        "8 01110 10001 10001 01110 10001 10001 01110",
        "9 01110 10001 10001 01111 00001 00010 01100",
        "A 01110 10001 10001 11111 10001 10001 10001",
        "B 11110 10001 10001 11110 10001 10001 11110",
        "C 01110 10001 10000 10000 10000 10001 01110",
        "D 11110 10001 10001 10001 10001 10001 11110",
        "E 11111 10000 10000 11110 10000 10000 11111",
        "F 11111 10000 10000 11110 10000 10000 10000",
        "G 01110 10001 10000 10111 10001 10001 01111",
        "H 10001 10001 10001 11111 10001 10001 10001",
        "I 01110 00100 00100 00100 00100 00100 01110",
        "J 00111 00010 00010 00010 00010 10010 01100",
        "K 10001 10010 10100 11000 10100 10010 10001",
        "L 10000 10000 10000 10000 10000 10000 11111",
        "M 10001 11011 10101 10101 10001 10001 10001",
        "N 10001 10001 11001 10101 10011 10001 10001",
        "O 01110 10001 10001 10001 10001 10001 01110",
        "P 11110 10001 10001 11110 10000 10000 10000",
        "Q 01110 10001 10001 10001 10101 10010 01101",
        "R 11110 10001 10001 11110 10100 10010 10001",
        "S 01111 10000 10000 01110 00001 00001 11110",
        "T 11111 00100 00100 00100 00100 00100 00100",
        "U 10001 10001 10001 10001 10001 10001 01110",
        "V 10001 10001 10001 10001 10001 01010 00100",
        "W 10001 10001 10001 10101 10101 11011 10001",
        "X 10001 10001 01010 00100 01010 10001 10001",
        "Y 10001 10001 01010 00100 00100 00100 00100",
        "Z 11111 00001 00010 00100 01000 10000 11111",
        "% 11000 11001 00010 00100 01000 10011 00011",
        ": 00000 00100 00000 00000 00000 00100 00000",
        ". 00000 00000 00000 00000 00000 00000 00100",
        "- 00000 00000 00000 11111 00000 00000 00000"
    )

    private val glyphs = HashMap<Char, IntArray>()
    private val blank = IntArray(ROWS)

    init {
        for (line in DATA) {
            val parts = line.split(' ')
            val rows = IntArray(ROWS)
            for (r in 0 until ROWS) rows[r] = parts[r + 1].toInt(2)
            glyphs[parts[0][0]] = rows
        }
    }

    /** ':' '.' and space take half a cell so a clock reads "12:45", not "1 2 : 4 5". */
    private fun isNarrow(c: Char): Boolean = c == ':' || c == '.' || c == ' '

    private fun cells(c: Char): Int = if (isNarrow(c)) 3 else COLUMNS + 1

    /** Width in px of [text] when one dot cell is [spacing] px wide. */
    fun width(text: CharSequence, spacing: Float): Float {
        var total = 0
        for (i in text.indices) total += cells(text[i])
        return (total - 1).coerceAtLeast(0) * spacing
    }

    /** Height in px of one line of dots. */
    fun height(spacing: Float): Float = ROWS * spacing

    /**
     * Draws [text] with its vertical middle on [centerY]. [x] is the left edge, the middle or the
     * right edge of the text depending on [align].
     */
    fun draw(
        canvas: Canvas,
        text: CharSequence,
        x: Float,
        centerY: Float,
        spacing: Float,
        radius: Float,
        paint: Paint,
        align: Int
    ) {
        val total = width(text, spacing)
        val startX = when (align) {
            ALIGN_CENTER -> x - total / 2f
            ALIGN_RIGHT -> x - total
            else -> x
        }
        val topY = centerY - (ROWS - 1) * spacing / 2f
        var cell = 0
        for (i in text.indices) {
            val c = text[i].uppercaseChar()
            val rows = glyphs[c] ?: blank
            // A narrow glyph keeps its dot in the middle column, which sits at cell 1 of 3.
            val shift = if (isNarrow(c)) -1 else 0
            for (r in 0 until ROWS) {
                val bits = rows[r]
                if (bits == 0) continue
                for (col in 0 until COLUMNS) {
                    if (bits and (1 shl (COLUMNS - 1 - col)) != 0) {
                        canvas.drawCircle(
                            startX + (cell + col + shift) * spacing + spacing / 2f,
                            topY + r * spacing,
                            radius,
                            paint
                        )
                    }
                }
            }
            cell += cells(c)
        }
    }
}

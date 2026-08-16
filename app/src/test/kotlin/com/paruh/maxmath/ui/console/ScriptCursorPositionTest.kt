package com.paruh.maxmath.ui.console

import org.junit.Assert.assertEquals
import org.junit.Test

class ScriptCursorPositionTest {

    @Test
    fun reportsCursorPositionBeyondOneHundredTwentyLines() {
        val script = (1..160).joinToString("\n") { "line$it" }
        val cursor = script.indexOf("line137") + 4

        val position = scriptCursorPosition(script, cursor)

        assertEquals(137, position.line)
        assertEquals(5, position.column)
        assertEquals(160, position.totalLines)
    }

    @Test
    fun clampsOutOfRangeCursorAndCountsTrailingBlankLine() {
        assertEquals(
            ScriptCursorPosition(line = 2, column = 1, totalLines = 2),
            scriptCursorPosition("x\n", Int.MAX_VALUE),
        )
    }
}

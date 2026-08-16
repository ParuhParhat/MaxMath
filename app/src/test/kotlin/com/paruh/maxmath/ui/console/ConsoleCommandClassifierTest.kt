package com.paruh.maxmath.ui.console

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ConsoleCommandClassifierTest {

    @Test
    fun detectsSymbolicCommands() {
        assertTrue(isSymbolicCommand("syms x"))
        assertTrue(isSymbolicCommand("x = solve(x^2-1, x)"))
        assertTrue(isSymbolicCommand("diff(x^2)"))
        assertTrue(isSymbolicCommand("int(sin(x), x)"))
        assertTrue(isSymbolicCommand("limit(sin(x)/x, x, 0)"))
    }

    @Test
    fun leavesNumericCommandsAlone() {
        assertFalse(isSymbolicCommand("A = [1 2; 3 4]"))
        assertFalse(isSymbolicCommand("plot(x, y)"))
        assertFalse(isSymbolicCommand("integral(@(x) x.^2, 0, 1)"))
        assertFalse(isSymbolicCommand("int8(3)"))
        assertFalse(isSymbolicCommand("x = 1:10; diff(x)"))
    }

    @Test
    fun extractsErrorLine() {
        assertEquals(
            7,
            parseErrorLine("error: 'foo' undefined near line 7, column 3"),
        )
        assertEquals(
            12,
            parseErrorLine("error: called from\n    script at line 12 column 1"),
        )
        assertNull(parseErrorLine("ans = 42"))
    }
}

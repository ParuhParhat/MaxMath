package com.paruh.maxmath.ui.console

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class OctaveLatexTest {

    @Test
    fun scalarVectorAndMatrix() {
        assertEquals("\\begin{pmatrix}1.5\\end{pmatrix}", OctaveLatex.fromValueJson("[1.5]"))
        assertEquals(
            "\\begin{pmatrix}1 & 2 & 3\\end{pmatrix}",
            OctaveLatex.fromValueJson("[1,2,3]"),
        )
        assertEquals(
            "\\begin{pmatrix}\n1 & 2\\\\\n3 & 4\n\\end{pmatrix}",
            OctaveLatex.fromValueJson("[[1,2],[3,4]]"),
        )
    }

    @Test
    fun nullBecomesNan() {
        assertEquals("\\begin{pmatrix}\\mathrm{NaN}\\end{pmatrix}", OctaveLatex.fromValueJson("[null]"))
    }

    @Test
    fun oversizedMatrixFallsBack() {
        val big = buildString {
            append('[')
            repeat(60) {
                if (it > 0) append(',')
                append("[0]")
            }
            append(']')
        }
        assertNull(OctaveLatex.fromValueJson(big))
    }
}

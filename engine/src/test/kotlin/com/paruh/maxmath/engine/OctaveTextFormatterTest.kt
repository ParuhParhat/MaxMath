package com.paruh.maxmath.engine

import org.json.JSONArray
import org.junit.Assert.assertEquals
import org.junit.Test

class OctaveTextFormatterTest {

    @Test
    fun formatsScalarAndVector() {
        assertEquals("[ 1.5 ]", OctaveTextFormatter.format(JSONArray("[1.5]")))
        assertEquals("[ 1 2 3 ]", OctaveTextFormatter.format(JSONArray("[1,2,3]")))
    }

    @Test
    fun formatsMatrixRows() {
        val text = OctaveTextFormatter.format(JSONArray("[[1,2],[3,4]]"))
        assertEquals("[\n  1  2  \n  3  4  \n]", text)
    }

    @Test
    fun formatsComplexAndNonFiniteComponents() {
        assertEquals("1-2i", OctaveTextFormatter.formatJson("""{"re":1,"im":-2}"""))
        assertEquals(
            "[ 1-2i NaN+NaNi ]",
            OctaveTextFormatter.format(
                JSONArray("""[{"re":1,"im":-2},{"re":null,"im":null}]"""),
            ),
        )
    }

    @Test
    fun emptyArray() {
        assertEquals("[]", OctaveTextFormatter.format(JSONArray("[]")))
    }
}

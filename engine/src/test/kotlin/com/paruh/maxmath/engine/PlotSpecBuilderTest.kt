package com.paruh.maxmath.engine

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class PlotSpecBuilderTest {

    @Test
    fun `2d spec contains numpy expressions and annotations`() {
        val task = PlotTask(
            kind = PlotKind.PLOT_2D,
            functions = listOf("x^2", "sin(x)"),
            xMin = "-3",
            xMax = "3",
            yMin = "-2",
            yMax = "2",
        )
        val annotations = PlotAnnotations(zeros = listOf(0.0), extrema = listOf(1.0 to 2.0))
        val obj = JSONObject(PlotSpecBuilder.build(task, annotations))

        assertEquals("plot2d", obj.getString("kind"))
        assertEquals(-3.0, obj.getDouble("xMin"), 0.0)
        assertEquals(3.0, obj.getDouble("xMax"), 0.0)
        assertEquals("(x**2)", obj.getJSONArray("functions").getString(0))
        assertEquals("np.sin(x)", obj.getJSONArray("functions").getString(1))
        assertEquals(0.0, obj.getJSONArray("zeros").getJSONArray(0).getDouble(0), 0.0)
        assertEquals(0.0, obj.getJSONArray("zeros").getJSONArray(0).getDouble(1), 0.0)
        assertEquals(1.0, obj.getJSONArray("extrema").getJSONArray(0).getDouble(0), 0.0)
        assertEquals(2.0, obj.getJSONArray("extrema").getJSONArray(0).getDouble(1), 0.0)
    }

    @Test
    fun `3d spec contains numpy expression and view angles`() {
        val task = PlotTask(
            kind = PlotKind.PLOT_3D,
            expression = "x^2-y^2",
            xMin = "-2",
            xMax = "2",
            yMin = "-2",
            yMax = "2",
            azimuth = "45",
            elevation = "30",
        )
        val obj = JSONObject(PlotSpecBuilder.build(task, null))

        assertEquals("plot3d", obj.getString("kind"))
        assertEquals("((x**2)-(y**2))", obj.getString("expression"))
        assertEquals(45.0, obj.getDouble("azimuth"), 0.0)
        assertEquals(30.0, obj.getDouble("elevation"), 0.0)
    }

    @Test
    fun `contour spec builds`() {
        val task = PlotTask(
            kind = PlotKind.CONTOUR,
            expression = "x^2+y^2",
            xMin = "-1",
            xMax = "1",
            yMin = "-1",
            yMax = "1",
        )
        val obj = JSONObject(PlotSpecBuilder.build(task, null))

        assertEquals("contour", obj.getString("kind"))
        assertEquals("((x**2)+(y**2))", obj.getString("expression"))
    }

    @Test
    fun `invalid range throws with field name`() {
        val task = PlotTask(
            kind = PlotKind.PLOT_2D,
            functions = listOf("x"),
            xMin = "abc",
            xMax = "3",
            yMin = "-2",
            yMax = "2",
        )
        val error = assertThrows(IllegalArgumentException::class.java) {
            PlotSpecBuilder.build(task, null)
        }
        assertEquals("xmin 不是有效数值：abc", error.message)
    }

    @Test
    fun `reversed range throws`() {
        val task = PlotTask(
            kind = PlotKind.PLOT_2D,
            functions = listOf("x"),
            xMin = "3",
            xMax = "-3",
            yMin = "-2",
            yMax = "2",
        )
        val error = assertThrows(IllegalArgumentException::class.java) {
            PlotSpecBuilder.build(task, null)
        }
        assertEquals("xmax 必须大于 xmin", error.message)
    }

    @Test
    fun `empty 2d functions throws`() {
        val task = PlotTask(
            kind = PlotKind.PLOT_2D,
            functions = emptyList(),
            xMin = "-3",
            xMax = "3",
            yMin = "-2",
            yMax = "2",
        )
        val error = assertThrows(IllegalArgumentException::class.java) {
            PlotSpecBuilder.build(task, null)
        }
        assertEquals("请至少输入一个函数", error.message)
    }

    @Test
    fun `invalid expression throws parse error`() {
        val task = PlotTask(
            kind = PlotKind.PLOT_2D,
            functions = listOf("x@@y"),
            xMin = "-3",
            xMax = "3",
            yMin = "-2",
            yMax = "2",
        )
        assertThrows(com.paruh.maxmath.parser.ParseException::class.java) {
            PlotSpecBuilder.build(task, null)
        }
    }
}

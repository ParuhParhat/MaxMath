package com.paruh.maxmath.engine

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OctavePlotSpecTest {

    @Test
    fun `plot artifact keeps request identity`() {
        val figure = OctaveFigure.fromJson(
            """{"version":1,"requestId":"plot-request","layout":[1,1],"axes":[]}""",
        )

        assertEquals("plot-request", figure?.requestId)
        assertEquals(1, figure?.protocolVersion)
    }

    @Test
    fun parses2dLineFigure() {
        val spec = OctaveFigure.fromJson(
            """
            {
              "layout": [1,1],
              "axes": [{
                "position": 1, "type": "2d", "title": "demo",
                "xlabel": "t", "ylabel": "sin",
                "legend": ["a","b"], "grid": 1,
                "xlim": [], "ylim": [], "zlim": [],
                "lines": [{"x":[0,1,2],"y":[0,1,0],"style":"r--"}],
                "lines3d": [], "surfaces": [], "contours": []
              }]
            }
            """.trimIndent(),
        )!!

        assertEquals(1, spec.rows)
        assertEquals(1, spec.cols)
        val axes = spec.axes.single()
        assertEquals("2d", axes.type)
        assertEquals("demo", axes.title)
        assertEquals(listOf("a", "b"), axes.legend)
        assertTrue(axes.grid)
        val line = axes.lines.single()
        assertArrayEquals(doubleArrayOf(0.0, 1.0, 2.0), line.x, 1e-9)
        assertArrayEquals(doubleArrayOf(0.0, 1.0, 0.0), line.y, 1e-9)
        assertEquals("r--", line.style)
    }

    @Test
    fun parsesSurfaceAndContourGrids() {
        val spec = OctaveFigure.fromJson(
            """
            {
              "layout": [1,2],
              "axes": [
                {
                  "position": 1, "type": "3d",
                  "surfaces": [{"x":[[1,2],[1,2]],"y":[[1,1],[2,2]],
                                "z":[[0,1],[1,4]],"kind":"surf"}],
                  "lines": [], "lines3d": [], "contours": [],
                  "legend": [], "xlim": [], "ylim": [], "zlim": []
                },
                {
                  "position": 2, "type": "contour",
                  "contours": [{"x":[1,2],"y":[1,2],
                                "z":[[0,1],[1,4]],"levels":[-4,0,4],"filled":false}],
                  "lines": [], "lines3d": [], "surfaces": [],
                  "legend": [], "xlim": [], "ylim": [], "zlim": []
                }
              ]
            }
            """.trimIndent(),
        )!!

        assertEquals(2, spec.cols)
        val surf = spec.axes[0].surfaces.single()
        assertEquals(2, surf.rows)
        assertEquals(2, surf.cols)
        assertArrayEquals(doubleArrayOf(1.0, 2.0, 1.0, 2.0), surf.x, 1e-9)
        assertArrayEquals(doubleArrayOf(0.0, 1.0, 1.0, 4.0), surf.z, 1e-9)

        val contour = spec.axes[1].contours.single()
        assertEquals(2, contour.rows)
        assertEquals(2, contour.cols)
        assertArrayEquals(doubleArrayOf(-4.0, 0.0, 4.0), contour.levels, 1e-9)
        assertFalse(contour.filled)
    }

    @Test
    fun parsesCameraAndTextAnnotations() {
        val spec = OctaveFigure.fromJson(
            """
            {
              "layout": [1,1],
              "axes": [{
                "position": 1, "type": "3d", "view": [45,30],
                "texts": [{"x":50,"y":0.7,"z":[],"text":" 50.0 Hz"}],
                "lines": [], "lines3d": [], "surfaces": [], "contours": []
              }]
            }
            """.trimIndent(),
        )!!

        val axes = spec.axes.single()
        assertEquals(45.0, axes.azimuth, 1e-9)
        assertEquals(30.0, axes.elevation, 1e-9)
        assertEquals(OctaveText(50.0, 0.7, null, " 50.0 Hz"), axes.texts.single())
    }

    @Test
    fun parsesScaledImageColorLimitsAndDirection() {
        val spec = OctaveFigure.fromJson(
            """
            {
              "layout":[1,1],
              "axes":[{
                "position":1,"type":"image","ydirection":"normal","clim":[-40,0],
                "images":[{"x":[-20,20],"y":[0.1,40],"c":[[-40,-20],[-10,0]]}]
              }]
            }
            """.trimIndent(),
        )!!

        val axes = spec.axes.single()
        val image = axes.images.single()
        assertEquals("image", axes.type)
        assertEquals("normal", axes.yDirection)
        assertArrayEquals(doubleArrayOf(-40.0, 0.0), axes.clim, 1e-9)
        assertEquals(2, image.rows)
        assertEquals(2, image.cols)
        assertArrayEquals(doubleArrayOf(-40.0, -20.0, -10.0, 0.0), image.colors, 1e-9)
    }

    @Test
    fun toleratesMissingFields() {
        val spec = OctaveFigure.fromJson("""{"layout":[1,1],"axes":[]}""")!!
        assertEquals(0, spec.axes.size)
        assertEquals("2d", OctaveFigure.fromJson("""{"axes":[{}]}""")!!.axes.single().type)
        assertEquals(null, OctaveFigure.fromJson("not json"))
    }
}

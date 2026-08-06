package com.paruh.maxmath.ui.plot.gl

import com.paruh.maxmath.parser.MathInputParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class PlotGlMeshTest {

    private fun parse(text: String) = MathInputParser.parseExpression(text)

    @Test
    fun `surface plane has full triangles and unit normals`() {
        val mesh = PlotGlMesh.buildSurface(parse("x"), -2.0, 2.0, -1.0, 1.0, grid = 10)
        assertEquals(100 * 3, mesh.positions.size)
        assertEquals((10 - 1) * (10 - 1) * 6, mesh.indices.size)
        for (v in 0 until 100) {
            val nx = mesh.normals[v * 3]
            val ny = mesh.normals[v * 3 + 1]
            val nz = mesh.normals[v * 3 + 2]
            val len = kotlin.math.sqrt(nx * nx + ny * ny + nz * nz)
            assertEquals(1f, len, 1e-4f)
        }
        assertEquals(-2f, mesh.zMin, 1e-4f)
        assertEquals(2f, mesh.zMax, 1e-4f)
    }

    @Test
    fun `surface referenced vertices are finite with holes`() {
        val mesh = PlotGlMesh.buildSurface(
            parse("sqrt(1-x^2-y^2)"),
            -2.0,
            2.0,
            -2.0,
            2.0,
            grid = 20,
        )
        assertTrue(mesh.indices.size < (20 - 1) * (20 - 1) * 6)
        for (idx in mesh.indices) {
            assertTrue(mesh.positions[idx * 3 + 2].isFinite())
        }
    }

    @Test
    fun `contour mesh is flat with colors and lines`() {
        val mesh = PlotGlMesh.buildContour(
            parse("x^2+y^2"),
            -2.0,
            2.0,
            -2.0,
            2.0,
            grid = 20,
            levels = 4,
        )
        assertTrue(mesh.indices.isNotEmpty())
        assertTrue(mesh.contourLines.isNotEmpty())
        assertTrue(mesh.contourLines.size % 6 == 0)
        for (v in 0 until 400) {
            assertEquals(0f, mesh.positions[v * 3 + 2], 0f)
            for (c in 0 until 4) {
                assertTrue(mesh.colors[v * 4 + c] in 0f..1f)
            }
        }
        assertTrue(mesh.zMin >= 0f)
        assertTrue(mesh.zMax > 1f)
    }

    @Test
    fun `constant function surface has flat colors`() {
        val mesh = PlotGlMesh.buildSurface(parse("3"), -1.0, 1.0, -1.0, 1.0, grid = 8)
        assertEquals(3f, mesh.zMin, 1e-4f)
        assertEquals(3f, mesh.zMax, 1e-4f)
        assertEquals(64 * 3, mesh.positions.size)
        assertTrue(mesh.indices.isNotEmpty())
    }

    @Test
    fun `surface indices fit unsigned short for GL ES 2`() {
        val mesh = PlotGlMesh.buildSurface(parse("x"), -2.0, 2.0, -1.0, 1.0, grid = 120)
        assertTrue(mesh.indices.all { it in 0..0xFFFF })
    }

    @Test
    fun `grid above unsigned short vertex limit is rejected`() {
        val error = assertThrows(IllegalArgumentException::class.java) {
            PlotGlMesh.buildSurface(parse("x"), -1.0, 1.0, -1.0, 1.0, grid = 300)
        }
        assertTrue(error.message!!.contains("65535"))
    }
}

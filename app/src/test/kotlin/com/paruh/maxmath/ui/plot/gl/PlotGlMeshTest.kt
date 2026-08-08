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
    fun `grid density grows with zoom and stays within the index limit`() {
        assertEquals(PlotGlMesh.DEFAULT_GRID, PlotGlMesh.gridFor(1f))
        // 缩小不该让网格比默认还稀疏——那是在给已经看不清的图再降一档。
        assertEquals(PlotGlMesh.DEFAULT_GRID, PlotGlMesh.gridFor(0.5f))
        assertTrue(PlotGlMesh.gridFor(4f) > PlotGlMesh.gridFor(2f))
        assertTrue(PlotGlMesh.gridFor(2f) > PlotGlMesh.gridFor(1f))
        // 手势能到的最大缩放是 8，无论如何都要落在 buildSurface 的合法区间里
        for (zoom in listOf(0.5f, 1f, 2f, 4f, 8f, 100f)) {
            val grid = PlotGlMesh.gridFor(zoom)
            assertTrue("zoom=$zoom 给出 grid=$grid", grid in 2..PlotGlMesh.MAX_GRID)
        }
    }

    @Test
    fun `mesh at the densest grid still fits unsigned short indices`() {
        // gridFor 的上限必须真的能构建出来：索引全部要塞进 unsigned short。
        val mesh = PlotGlMesh.buildSurface(
            parse("x+y"),
            -1.0,
            1.0,
            -1.0,
            1.0,
            grid = PlotGlMesh.MAX_GRID,
        )
        assertEquals(PlotGlMesh.MAX_GRID * PlotGlMesh.MAX_GRID * 3, mesh.positions.size)
        assertTrue(mesh.indices.all { it in 0..0xFFFF })
    }

    @Test
    fun `denser grid resolves more of the same surface`() {
        // 同一个函数、同一个范围，网格加密后顶点更多、三角形更多——
        // 这正是放大时「细节变多」的来源。
        val coarse = PlotGlMesh.buildSurface(parse("sin(x)*cos(y)"), -3.0, 3.0, -3.0, 3.0, grid = 40)
        val fine = PlotGlMesh.buildSurface(parse("sin(x)*cos(y)"), -3.0, 3.0, -3.0, 3.0, grid = 80)
        assertTrue(fine.positions.size > coarse.positions.size)
        assertTrue(fine.indices.size > coarse.indices.size)
        // z 的取值范围应当收敛到同一段，加密不该改变函数本身
        assertEquals(coarse.zMin, fine.zMin, 0.1f)
        assertEquals(coarse.zMax, fine.zMax, 0.1f)
    }

    @Test
    fun `grid above unsigned short vertex limit is rejected`() {
        val error = assertThrows(IllegalArgumentException::class.java) {
            PlotGlMesh.buildSurface(parse("x"), -1.0, 1.0, -1.0, 1.0, grid = 300)
        }
        assertTrue(error.message!!.contains("65535"))
    }
}

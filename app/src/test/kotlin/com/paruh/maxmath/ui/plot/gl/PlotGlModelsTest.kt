package com.paruh.maxmath.ui.plot.gl

import com.paruh.maxmath.ui.plot.PlotRange
import org.junit.Assert.assertEquals
import org.junit.Test

/** 原 PlotGlRendererTest：这些矩阵已从渲染器搬到 [PlotGlModels]，断言未变。 */
class PlotGlModelsTest {

    private fun transformPoint(m: Mat4, x: Float, y: Float, z: Float = 0f): FloatArray {
        val v = floatArrayOf(x, y, z, 1f)
        val out = FloatArray(4)
        for (r in 0 until 4) {
            out[r] = m.m[0 * 4 + r] * v[0] + m.m[1 * 4 + r] * v[1] +
                m.m[2 * 4 + r] * v[2] + m.m[3 * 4 + r] * v[3]
        }
        return out
    }

    @Test
    fun `surface normalize maps data bounds to unit cube`() {
        val range = PlotRange(-2.0, 2.0, -1.0, 3.0)
        val normalize = PlotGlModels.surfaceNormalize(range, zMin = -1f, zMax = 3f)

        val minCorner = transformPoint(normalize, -2f, -1f, -1f)
        val maxCorner = transformPoint(normalize, 2f, 3f, 3f)
        val center = transformPoint(normalize, 0f, 1f, 1f)
        assertEquals(-1f, minCorner[0], 1e-4f)
        assertEquals(-1f, minCorner[1], 1e-4f)
        assertEquals(-1f, minCorner[2], 1e-4f)
        assertEquals(1f, maxCorner[0], 1e-4f)
        assertEquals(1f, maxCorner[1], 1e-4f)
        assertEquals(1f, maxCorner[2], 1e-4f)
        assertEquals(0f, center[0], 1e-4f)
        assertEquals(0f, center[1], 1e-4f)
        assertEquals(0f, center[2], 1e-4f)
    }

    @Test
    fun `contour line model normalizes data range like mesh`() {
        val range = PlotRange(-2.0, 2.0, -1.0, 3.0)
        val model = PlotGlModels.contourLineModel(GlViewState(kind = GlPlotKind.CONTOUR), range)

        val bl = transformPoint(model, -2f, -1f)
        val tr = transformPoint(model, 2f, 3f)
        val center = transformPoint(model, 0f, 1f)
        assertEquals(-1f, bl[0], 1e-4f)
        assertEquals(-1f, bl[1], 1e-4f)
        assertEquals(1f, tr[0], 1e-4f)
        assertEquals(1f, tr[1], 1e-4f)
        assertEquals(0f, center[0], 1e-4f)
        assertEquals(0f, center[1], 1e-4f)
    }

    @Test
    fun `contour frame model stays in normalized space and applies pan zoom`() {
        val model = PlotGlModels.contourFrameModel(
            GlViewState(kind = GlPlotKind.CONTOUR, panX = 0.5f, zoom = 2f),
        )

        val corner = transformPoint(model, 1f, 1f)
        assertEquals(2.5f, corner[0], 1e-4f)
        assertEquals(2f, corner[1], 1e-4f)
    }

    @Test
    fun `contour line model respects pan and zoom`() {
        val range = PlotRange(-2.0, 2.0, -2.0, 2.0)
        val model = PlotGlModels.contourLineModel(
            GlViewState(kind = GlPlotKind.CONTOUR, panX = 0.5f, zoom = 2f),
            range,
        )

        val center = transformPoint(model, 0f, 0f)
        val corner = transformPoint(model, -2f, -2f)
        assertEquals(0.5f, center[0], 1e-4f)
        assertEquals(0f, center[1], 1e-4f)
        assertEquals(-1.5f, corner[0], 1e-4f)
        assertEquals(-2f, corner[1], 1e-4f)
    }
}

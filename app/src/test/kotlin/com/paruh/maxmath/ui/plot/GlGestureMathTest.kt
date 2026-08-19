package com.paruh.maxmath.ui.plot

import androidx.compose.ui.geometry.Offset
import com.paruh.maxmath.ui.plot.gl.GlPlotKind
import com.paruh.maxmath.ui.plot.gl.GlViewState
import org.junit.Assert.assertEquals
import org.junit.Test

class GlGestureMathTest {

    @Test
    fun `3d drag up rotates the object upward`() {
        val state = GlViewState(kind = GlPlotKind.SURFACE, azimuthDeg = 60f, elevationDeg = 30f)
        val next = GlGestureMath.apply3d(state, pan = Offset(0f, -10f), zoom = 1f)
        assertEquals(28f, next.elevationDeg, 1e-4f)
    }

    @Test
    fun `3d drag down rotates the object downward`() {
        val state = GlViewState(kind = GlPlotKind.SURFACE, azimuthDeg = 60f, elevationDeg = 30f)
        val next = GlGestureMath.apply3d(state, pan = Offset(0f, 10f), zoom = 1f)
        assertEquals(32f, next.elevationDeg, 1e-4f)
    }

    @Test
    fun `3d elevation wraps through former dead angles`() {
        val nearBottom = GlViewState(kind = GlPlotKind.SURFACE, elevationDeg = 179f)
        val pastBottom = GlGestureMath.apply3d(nearBottom, Offset(0f, 50f), 1f)
        assertEquals(-171f, pastBottom.elevationDeg, 1e-4f)

        val nearTop = GlViewState(kind = GlPlotKind.SURFACE, elevationDeg = -179f)
        val pastTop = GlGestureMath.apply3d(nearTop, Offset(0f, -50f), 1f)
        assertEquals(171f, pastTop.elevationDeg, 1e-4f)
    }

    @Test
    fun `3d drag right increases azimuth`() {
        val state = GlViewState(kind = GlPlotKind.SURFACE, azimuthDeg = 60f)
        assertEquals(65f, GlGestureMath.apply3d(state, Offset(25f, 0f), 1f).azimuthDeg, 1e-4f)
    }

    @Test
    fun `pinch zoom clamps`() {
        val state = GlViewState(kind = GlPlotKind.SURFACE, zoom = 1f)
        assertEquals(2f, GlGestureMath.apply3d(state, Offset.Zero, 2f).zoom, 1e-4f)
        assertEquals(8f, GlGestureMath.apply3d(state, Offset.Zero, 100f).zoom, 1e-4f)
        assertEquals(0.5f, GlGestureMath.apply3d(state, Offset.Zero, 0.01f).zoom, 1e-4f)
    }

    @Test
    fun `contour pan moves in screen directions`() {
        val state = GlViewState(kind = GlPlotKind.CONTOUR)
        val right = GlGestureMath.applyContour(state, Offset(50f, 0f), 1f, imgW = 200f, imgH = 100f)
        assertEquals(1f, right.panX, 1e-4f)
        val down = GlGestureMath.applyContour(state, Offset(0f, 50f), 1f, imgW = 200f, imgH = 100f)
        assertEquals(-1f, down.panY, 1e-4f)
    }

    @Test
    fun `contour zoom clamps`() {
        val state = GlViewState(kind = GlPlotKind.CONTOUR, zoom = 1f)
        assertEquals(8f, GlGestureMath.applyContour(state, Offset.Zero, 100f, 100f, 100f).zoom, 1e-4f)
        assertEquals(0.5f, GlGestureMath.applyContour(state, Offset.Zero, 0.01f, 100f, 100f).zoom, 1e-4f)
    }

    @Test
    fun `contour range is identity when the view was never moved`() {
        val base = PlotRange(-5.0, 5.0, -2.0, 6.0)
        val next = GlGestureMath.contourRange(base, GlViewState(kind = GlPlotKind.CONTOUR))
        assertEquals(base.xMin, next.xMin, 1e-9)
        assertEquals(base.xMax, next.xMax, 1e-9)
        assertEquals(base.yMin, next.yMin, 1e-9)
        assertEquals(base.yMax, next.yMax, 1e-9)
    }

    @Test
    fun `contour zoom narrows the range around the centre`() {
        val base = PlotRange(-4.0, 4.0, -4.0, 4.0)
        val next = GlGestureMath.contourRange(base, GlViewState(kind = GlPlotKind.CONTOUR, zoom = 2f))
        assertEquals("放大两倍应只剩一半宽度", 4.0, next.xMax - next.xMin, 1e-9)
        assertEquals(0.0, next.centerX, 1e-9)
        assertEquals(0.0, next.centerY, 1e-9)
    }

    @Test
    fun `contour pan shifts the range without resizing it`() {
        val base = PlotRange(-4.0, 4.0, -4.0, 4.0)
        // 向右拖 = panX 变正 = 看到的是更小的 x
        val next = GlGestureMath.contourRange(
            base,
            GlViewState(kind = GlPlotKind.CONTOUR, panX = 0.5f),
        )
        assertEquals(8.0, next.xMax - next.xMin, 1e-9)
        assertEquals(-2.0, next.centerX, 1e-9)
    }

    /**
     * 松手那一刻画面不能跳：重采样前后，同一个数据点必须落在同一个位置。
     * 手势期间的位置是 `n * zoom + pan`；重采样并把视图归位后是新范围下的 n。
     */
    @Test
    fun `rebaking the range and resetting the view keeps points put`() {
        val base = PlotRange(-5.0, 5.0, -2.0, 6.0)
        val moved = GlViewState(kind = GlPlotKind.CONTOUR, panX = -0.8f, panY = 0.35f, zoom = 3f)
        val next = GlGestureMath.contourRange(base, moved)
        val reset = GlGestureMath.resetView(moved)
        assertEquals(0f, reset.panX, 0f)
        assertEquals(0f, reset.panY, 0f)
        assertEquals(1f, reset.zoom, 0f)

        fun norm(v: Double, min: Double, max: Double) = 2.0 * (v - (min + max) / 2.0) / (max - min)
        for (t in 0..10) {
            val x = base.xMin + base.width * t / 10.0
            val y = base.yMin + base.height * t / 10.0
            val beforeX = norm(x, base.xMin, base.xMax) * moved.zoom + moved.panX
            val beforeY = norm(y, base.yMin, base.yMax) * moved.zoom + moved.panY
            // panX/panY 是 Float，反解和正算走的是同一组数值，但 float32
            // 存储误差约 2e-7，1e-9 的容差会让这个纯几何恒等式误报。
            assertEquals(beforeX, norm(x, next.xMin, next.xMax), 1e-6)
            assertEquals(beforeY, norm(y, next.yMin, next.yMax), 1e-6)
        }
    }
}

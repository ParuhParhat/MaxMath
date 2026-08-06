package com.paruh.maxmath.ui.plot

import androidx.compose.ui.geometry.Offset
import com.paruh.maxmath.ui.plot.gl.GlPlotKind
import com.paruh.maxmath.ui.plot.gl.GlViewState
import org.junit.Assert.assertEquals
import org.junit.Test

class GlGestureMathTest {

    @Test
    fun `3d drag up increases elevation`() {
        val state = GlViewState(kind = GlPlotKind.SURFACE, azimuthDeg = 60f, elevationDeg = 30f)
        val next = GlGestureMath.apply3d(state, pan = Offset(0f, -10f), zoom = 1f)
        assertEquals(32f, next.elevationDeg, 1e-4f)
    }

    @Test
    fun `3d drag down decreases elevation`() {
        val state = GlViewState(kind = GlPlotKind.SURFACE, azimuthDeg = 60f, elevationDeg = 30f)
        val next = GlGestureMath.apply3d(state, pan = Offset(0f, 10f), zoom = 1f)
        assertEquals(28f, next.elevationDeg, 1e-4f)
    }

    @Test
    fun `3d elevation clamps to valid range`() {
        val state = GlViewState(kind = GlPlotKind.SURFACE, elevationDeg = 5f)
        assertEquals(0f, GlGestureMath.apply3d(state, Offset(0f, 100f), 1f).elevationDeg, 1e-4f)
        assertEquals(180f, GlGestureMath.apply3d(state, Offset(0f, -1000f), 1f).elevationDeg, 1e-4f)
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
}

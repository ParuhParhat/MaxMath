package com.paruh.maxmath.ui.plot

import androidx.compose.ui.geometry.Offset
import org.junit.Assert.assertEquals
import org.junit.Test

class PlotGestureMathTest {

    private val base = PlotRange(-5.0, 5.0, -5.0, 5.0)

    @Test
    fun `identity transform keeps base range`() {
        val r = PlotGestureMath.transform(base, 1f, Offset.Zero, 300f, 200f)
        assertEquals(base, r)
    }

    @Test
    fun `zoom in narrows range around center`() {
        val r = PlotGestureMath.transform(base, 2f, Offset.Zero, 300f, 200f)
        assertEquals(PlotRange(-2.5, 2.5, -2.5, 2.5), r)
    }

    @Test
    fun `pan right moves center left in data space`() {
        val r = PlotGestureMath.transform(base, 1f, Offset(150f, 0f), 300f, 200f)
        assertEquals(PlotRange(-10.0, 0.0, -5.0, 5.0), r)
    }

    @Test
    fun `residual transform keeps screen position of data points`() {
        val rendered = PlotRange(-5.0, 5.0, -5.0, 5.0)
        val incoming = PlotRange(-2.5, 2.5, -2.5, 2.5)
        val (scale, offset) = PlotGestureMath.residualTransform(
            scale = 2f,
            offset = Offset(30f, -40f),
            rendered = rendered,
            incoming = incoming,
            imgW = 300f,
            imgH = 200f,
        )
        // 新图视口宽度只有旧图一半，等比缩小后仍保持相同数据点位置
        assertEquals(1f, scale, 1e-5f)
        assertEquals(180f, offset.x, 1e-3f)
        assertEquals(60f, offset.y, 1e-3f)
    }

    @Test
    fun `residual transform with offset shift`() {
        val rendered = PlotRange(-10.0, 10.0, -10.0, 10.0)
        val incoming = PlotRange(0.0, 10.0, -10.0, 10.0)
        val (_, offset) = PlotGestureMath.residualTransform(
            scale = 1f,
            offset = Offset.Zero,
            rendered = rendered,
            incoming = incoming,
            imgW = 300f,
            imgH = 200f,
        )
        // incoming.xMin 相对 rendered 右移 0.5 宽度 → 数据点应左移半屏
        assertEquals(150f, offset.x, 1e-3f)
    }
}

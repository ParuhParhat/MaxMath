package com.paruh.maxmath.ui.plot.gl

import com.paruh.maxmath.ui.plot.PlotRange
import com.paruh.maxmath.ui.plot.PlotTicks
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.sqrt

class PlotGlAxesTest {

    private val range = PlotRange(-5.0, 5.0, -2.0, 6.0)

    private fun vertices(data: FloatArray): List<Triple<Float, Float, Float>> =
        (0 until data.size / 3).map { Triple(data[it * 3], data[it * 3 + 1], data[it * 3 + 2]) }

    @Test
    fun `surface box spans the data bounds`() {
        val axes = PlotGlAxes.build(range, zMin = -3f, zMax = 7f, kind = GlPlotKind.SURFACE)
        // 三条主轴各一条线段，都从 (-1,-1,-1) 这个角出发。
        assertEquals(6, axes.axisX.size)
        assertEquals(6, axes.axisY.size)
        assertEquals(6, axes.axisZ.size)
        assertEquals(Triple(-1f, -1f, -1f), vertices(axes.axisX)[0])
        assertEquals(Triple(1f, -1f, -1f), vertices(axes.axisX)[1])
        assertEquals(Triple(-1f, 1f, -1f), vertices(axes.axisY)[1])
        assertEquals(Triple(-1f, -1f, 1f), vertices(axes.axisZ)[1])
    }

    @Test
    fun `frame carries the nine remaining box edges plus tick stubs`() {
        val axes = PlotGlAxes.build(range, zMin = -3f, zMax = 7f, kind = GlPlotKind.SURFACE)
        assertEquals("线段顶点数必须是 3 的倍数", 0, axes.frame.size % 3)
        assertEquals("每条线段两个顶点", 0, axes.frame.size % 6)
        val segments = axes.frame.size / 6
        // 9 条棱 + 三个方向的刻度短线
        assertTrue("只有 $segments 条线段，包围盒都不够", segments > 9)

        // 包围盒的棱必须都在 [-1,1]^3 上；刻度短线才允许探到外面。
        val boxEdges = (0 until segments).count { s ->
            (0 until 6).all { axes.frame[s * 6 + it] in -1f..1f }
        }
        assertEquals("包围盒应恰好剩 9 条棱", 9, boxEdges)
    }

    @Test
    fun `contour has no z axis and stays on the z equals zero plane`() {
        val axes = PlotGlAxes.build(range, zMin = 0f, zMax = 1f, kind = GlPlotKind.CONTOUR)
        assertEquals(0, axes.axisZ.size)
        for (v in vertices(axes.axisX) + vertices(axes.axisY) + vertices(axes.frame)) {
            assertEquals("等高线是俯视图，所有线都在 z=0", 0f, v.third, 0f)
        }
        for (label in axes.labels) {
            assertEquals(0f, label.z, 0f)
        }
    }

    @Test
    fun `tick positions match the shared tick algorithm`() {
        val axes = PlotGlAxes.build(range, zMin = 0f, zMax = 1f, kind = GlPlotKind.CONTOUR)
        // x 轴刻度标签的文本必须来自 PlotTicks——2D 与等高线的刻度要对得上。
        val capacity = PlotTicks.capacity(range.xMin, range.xMax, PlotTicks.TARGET_GL)
        val values = DoubleArray(capacity)
        val count = PlotTicks.into(values, range.xMin, range.xMax, PlotTicks.TARGET_GL)
        val expected = (0 until count).mapNotNull {
            val n = 2.0 * (values[it] - range.centerX) / range.width
            if (n > -0.999 && n < 0.999) PlotTicks.format(values[it]) else null
        }.toSet()
        val actual = axes.labels.map { it.text }.toSet()
        assertTrue("缺少刻度标签 ${expected - actual}", actual.containsAll(expected))
    }

    @Test
    fun `axis names are present per mode`() {
        val surface = PlotGlAxes.build(range, -3f, 7f, GlPlotKind.SURFACE).labels.map { it.text }
        assertTrue(surface.containsAll(listOf("x", "y", "z")))

        val contour = PlotGlAxes.build(range, 0f, 1f, GlPlotKind.CONTOUR).labels.map { it.text }
        assertTrue(contour.containsAll(listOf("x", "y")))
        assertTrue("等高线没有 z 轴，不该有 z 轴名", !contour.contains("z"))
    }

    @Test
    fun `numeric labels sit outside the box so the surface cannot cover them`() {
        val axes = PlotGlAxes.build(range, -3f, 7f, GlPlotKind.SURFACE)
        for (label in axes.labels) {
            val outside = label.x < -1f || label.y < -1f
            assertTrue("标签 ${label.text} 落在盒子里", outside)
        }
    }

    @Test
    fun `constant surface with zero z span still builds`() {
        // 常函数：zMin == zMax，z 轴一个刻度都放不下，但不能崩也不能画废几何。
        val axes = PlotGlAxes.build(range, zMin = 3f, zMax = 3f, kind = GlPlotKind.SURFACE)
        assertEquals(0, axes.frame.size % 6)
        assertTrue(axes.labels.any { it.text == "z" })
        for (v in axes.frame.toList() + axes.axisX.toList()) {
            assertTrue("顶点必须有限", v.isFinite())
        }
    }

    /**
     * 相机距离与近远平面都是从 [PlotGlRenderer.CONTENT_RADIUS] 推出来的，
     * 所以这个半径必须真的兜住全部几何——兜不住就意味着包围盒被视锥切掉，
     * 而这正是把「缩放只应用一次」那次改动做出来要消灭的现象。
     *
     * 最远的不是盒子的角（√3≈1.732），是画在盒外的 z 轴名。
     */
    @Test
    fun `all axis geometry fits inside the camera content radius`() {
        val cases = listOf(
            Triple(PlotRange(-5.0, 5.0, -2.0, 6.0), -3f, 7f),
            Triple(PlotRange(-1.0, 1.0, -1.0, 1.0), -1f, 1f),
            Triple(PlotRange(0.0, 1e-3, 0.0, 1e-3), 0f, 1e-3f),
            Triple(PlotRange(-1e6, 1e6, -1e6, 1e6), -1e6f, 1e6f),
            // 常函数：z 跨度为 0，一个刻度都放不下。
            Triple(PlotRange(-5.0, 5.0, -2.0, 6.0), 3f, 3f),
        )
        val limit = PlotGlRenderer.CONTENT_RADIUS
        for ((range, zMin, zMax) in cases) {
            for (kind in GlPlotKind.values()) {
                val axes = PlotGlAxes.build(range, zMin, zMax, kind)
                val all = axes.axisX + axes.axisY + axes.axisZ + axes.frame
                for (v in vertices(all)) {
                    val r = sqrt(v.first * v.first + v.second * v.second + v.third * v.third)
                    assertTrue("$kind $range 顶点 $v 半径 $r 超出 $limit", r <= limit)
                }
                for (label in axes.labels) {
                    val r = sqrt(label.x * label.x + label.y * label.y + label.z * label.z)
                    assertTrue("$kind $range 标签 ${label.text} 锚点半径 $r 超出 $limit", r <= limit)
                }
            }
        }
    }

    @Test
    fun `ticks flush against the box corners are dropped`() {
        // -1..1 上刻度会正好落在 -1 与 1，也就是包围盒的棱上：
        // 画上去既看不见又会和轴名叠在一起。
        val unit = PlotRange(-1.0, 1.0, -1.0, 1.0)
        val axes = PlotGlAxes.build(unit, -1f, 1f, GlPlotKind.SURFACE)
        val numeric = axes.labels.filter { it.text.toDoubleOrNull() != null }
        assertTrue("端点刻度应被丢弃", numeric.none { it.text == "-1" || it.text == "1" })
    }
}

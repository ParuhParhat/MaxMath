package com.paruh.maxmath.ui.plot.gl

import com.paruh.maxmath.ui.plot.PlotRange
import com.paruh.maxmath.ui.theme.Sizing
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.tan

/**
 * 相机取景的回归测试。
 *
 * 存在的理由很具体：这些参数够不够用，之前是手算的，而且算错了——按外接球加上
 * 一个凭空假设的竖屏宽高比，得出「角上的标签会出屏」的结论，还照此写进了注释。
 * 实际绘图区是 `fillMaxWidth().aspectRatio(3f/2f)`，宽高比恒为 1.5，
 * 每个朝向都装得下。这里直接把真几何按真投影算一遍，不再靠人推。
 */
class PlotGlCameraTest {

    private val range = PlotRange(-5.0, 5.0, -2.0, 6.0)

    /** 与 PlotGlRenderer 逐帧构造的一致：proj * view * (rotY * rotX)。 */
    private fun mvp(aspect: Float, azimuthDeg: Float, elevationDeg: Float, zoom: Float): Mat4 {
        val model = Mat4.rotationY(Math.toRadians(azimuthDeg.toDouble()).toFloat())
            .multiply(Mat4.rotationX(Math.toRadians(elevationDeg.toDouble()).toFloat()))
        val view = Mat4.lookAt(0f, 0f, PlotGlCamera.EYE_DISTANCE, 0f, 0f, 0f, 0f, 1f, 0f)
        val proj = Mat4.perspective(
            PlotGlCamera.fovForZoom(zoom),
            aspect,
            PlotGlCamera.NEAR_PLANE,
            PlotGlCamera.FAR_PLANE,
        )
        return proj.multiply(view).multiply(model)
    }

    /** 返回 (ndcX, ndcY, w)。 */
    private fun projectPoint(m: Mat4, x: Float, y: Float, z: Float): Triple<Float, Float, Float> {
        val out = FloatArray(4)
        for (r in 0 until 4) {
            out[r] = m.m[r] * x + m.m[4 + r] * y + m.m[8 + r] * z + m.m[12 + r]
        }
        return Triple(out[0] / out[3], out[1] / out[3], out[3])
    }

    private fun axisPoints(): List<Triple<Float, Float, Float>> {
        val axes = PlotGlAxes.build(range, zMin = -3f, zMax = 7f, kind = GlPlotKind.SURFACE)
        val data = axes.axisX + axes.axisY + axes.axisZ + axes.frame
        val points = ArrayList<Triple<Float, Float, Float>>()
        for (i in 0 until data.size / 3) {
            points += Triple(data[i * 3], data[i * 3 + 1], data[i * 3 + 2])
        }
        for (label in axes.labels) points += Triple(label.x, label.y, label.z)
        return points
    }

    @Test
    fun `every orientation is fully framed at the plot area aspect ratio`() {
        val points = axisPoints()
        var worstNdc = 0f
        var worstAt = ""
        // 方位角任意，仰角被 GlGestureMath 夹在 0..180。
        for (az in 0 until 360 step 5) {
            for (el in 0..180 step 5) {
                val m = mvp(Sizing.PLOT_ASPECT, az.toFloat(), el.toFloat(), zoom = 1f)
                for (p in points) {
                    val (nx, ny, w) = projectPoint(m, p.first, p.second, p.third)
                    assertTrue("az=$az el=$el 顶点跑到相机背后了", w > 0f)
                    val worst = maxOf(abs(nx), abs(ny))
                    if (worst > worstNdc) {
                        worstNdc = worst
                        worstAt = "az=$az el=$el 点=$p"
                    }
                }
            }
        }
        assertTrue("最坏处 |ndc|=$worstNdc 已出画（$worstAt）", worstNdc <= 1f)
    }

    @Test
    fun `nothing crosses the near or far plane at any zoom`() {
        val points = axisPoints()
        for (zoom in listOf(0.5f, 1f, 2f, 4f, 8f)) {
            for (az in 0 until 360 step 15) {
                for (el in 0..180 step 15) {
                    val m = mvp(Sizing.PLOT_ASPECT, az.toFloat(), el.toFloat(), zoom)
                    for (p in points) {
                        val (_, _, w) = projectPoint(m, p.first, p.second, p.third)
                        // 透视投影里 w = -z_view，就是到相机的距离。
                        assertTrue("zoom=$zoom 处 w=$w 越过近平面", w >= PlotGlCamera.NEAR_PLANE)
                        assertTrue("zoom=$zoom 处 w=$w 越过远平面", w <= PlotGlCamera.FAR_PLANE)
                    }
                }
            }
        }
    }

    @Test
    fun `magnification is exactly proportional to zoom`() {
        // 缩放只应用一次。曾经模型 scale(zoom) 与相机 EYE/zoom 各来一遍，
        // 捏合 2 倍实际放大 4 倍。
        val probe = 0.01f
        val unit = projectPoint(mvp(Sizing.PLOT_ASPECT, 0f, 0f, 1f), probe, 0f, 0f).first
        for (zoom in listOf(0.5f, 2f, 3f, 8f)) {
            val got = projectPoint(mvp(Sizing.PLOT_ASPECT, 0f, 0f, zoom), probe, 0f, 0f).first
            assertEquals("zoom=$zoom 的放大倍率", unit * zoom, got, abs(unit * zoom) * 1e-5f)
        }
    }

    @Test
    fun `fov narrows with zoom and is clamped against division by zero`() {
        assertEquals(PlotGlCamera.FOV_RADIANS, PlotGlCamera.fovForZoom(1f), 1e-6f)
        assertTrue(PlotGlCamera.fovForZoom(2f) < PlotGlCamera.fovForZoom(1f))
        assertTrue(PlotGlCamera.fovForZoom(0.5f) > PlotGlCamera.fovForZoom(1f))
        assertTrue("zoom=0 不能变成 NaN 或无穷", PlotGlCamera.fovForZoom(0f).isFinite())
        // tan(fov'/2) = tan(fov/2)/zoom 是这条路径的定义式。
        assertEquals(
            tan(PlotGlCamera.FOV_RADIANS / 2f) / 4f,
            tan(PlotGlCamera.fovForZoom(4f) / 2f),
            1e-6f,
        )
    }

    @Test
    fun `the near plane sits in front of the camera`() {
        assertTrue(PlotGlCamera.NEAR_PLANE > 0f)
        assertTrue(PlotGlCamera.NEAR_PLANE < PlotGlCamera.FAR_PLANE)
        // 深度范围只需覆盖内容，不该是 0.1..100 那种浪费精度的写法。
        assertTrue(PlotGlCamera.FAR_PLANE - PlotGlCamera.NEAR_PLANE < 6f)
    }
}

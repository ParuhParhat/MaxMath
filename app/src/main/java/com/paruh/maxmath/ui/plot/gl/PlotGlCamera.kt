package com.paruh.maxmath.ui.plot.gl

import kotlin.math.atan
import kotlin.math.sin
import kotlin.math.tan

/**
 * 3D 曲面的相机参数。
 *
 * 单独拆出来，是因为「这些数值到底够不够用」只能靠算，而手算过一次就错过一次：
 * 之前按外接球和一个凭空假设的竖屏宽高比推导，结论是角上的标签会出屏，
 * 实际上绘图区是 `fillMaxWidth().aspectRatio(3f/2f)`，宽高比恒为 1.5，
 * 每个朝向都装得下。现在这些常量连同 [fovForZoom] 都可以在 JVM 上直接投影验证，
 * 见 PlotGlCameraTest——那个测试才是这些数字的依据。
 */
internal object PlotGlCamera {

    /** 竖直视场角。 */
    val FOV_RADIANS = Math.toRadians(45.0).toFloat()

    /** 只是防止除零，不是手势的缩放下限——那个在 GlGestureMath 里。 */
    const val MIN_ZOOM = 0.05f

    /**
     * 归一化空间里坐标轴几何到原点的最大距离：包围盒的角是 √3≈1.732，
     * 但刻度短线、数值标签和轴名都画在盒外，最远的是 z 轴名的锚点
     * （约 2.028）。取 2.05 留一点余量。
     *
     * PlotGlAxesTest 会断言 [PlotGlAxes] 生成的每个顶点和标签锚点都在这个半径内。
     */
    const val CONTENT_RADIUS = 2.05f

    /**
     * 相机到原点的距离。**不随 zoom 变**。
     *
     * 原来是 `EYE_DISTANCE / zoom`，同时模型又乘了一遍 `scale(zoom)`：
     * 缩放被应用了两次（捏合 2 倍实际放大 4 倍），而且相机推近到 zoom≈1.7
     * 时盒子最近的角就穿过近平面被切开了——曲面被切不容易看出来，
     * 一条直棱被切非常显眼。现在缩放只由视场角承担，相机固定不动，
     * 任何缩放级别都不可能切到几何。
     *
     * 半径 R 的球完整落在竖直视场里的条件是 d ≥ R/sin(fov/2)。这是个偏保守的
     * 上界（外接球假设了最坏朝向）：在 3:2 的绘图区里，实测最坏朝向只需要
     * 5.11，这里的 5.36 还富余约 5%。
     */
    val EYE_DISTANCE = CONTENT_RADIUS / sin(FOV_RADIANS / 2f)

    /**
     * 近远平面贴着内容取，而不是 0.1..100，深度精度好得多。
     *
     * 留一成余量：正好取 EYE±R 的话，半径 R 上的点就压在平面上，
     * 舍入到哪一侧全看运气。3.10..7.61 相比 0.1..100 依然是巨大的收窄。
     */
    private const val DEPTH_MARGIN = 1.1f
    val NEAR_PLANE = EYE_DISTANCE - CONTENT_RADIUS * DEPTH_MARGIN
    val FAR_PLANE = EYE_DISTANCE + CONTENT_RADIUS * DEPTH_MARGIN

    /**
     * 缩放后的竖直视场角：`tan(fov'/2) = tan(fov/2) / zoom`。
     * 屏幕上的放大倍率因此与 [zoom] 严格成正比。
     */
    fun fovForZoom(zoom: Float): Float =
        2f * atan(tan(FOV_RADIANS / 2f) / zoom.coerceAtLeast(MIN_ZOOM))
}

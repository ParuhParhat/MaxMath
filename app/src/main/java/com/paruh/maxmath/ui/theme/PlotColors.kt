package com.paruh.maxmath.ui.theme

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb

/**
 * 绘图配色的唯一来源：Compose Canvas（[com.paruh.maxmath.ui.plot.Plot2DPainter]）
 * 与 OpenGL 渲染器（[com.paruh.maxmath.ui.plot.gl.PlotGlRenderer]）共用。
 *
 * 曲线色板刻意沿用 matplotlib 的 tab10 原值：实时画布画的是引擎用 matplotlib
 * 渲染成 PNG 的同一批函数，两边配色一旦分叉，同一个函数在实时视图和导出图里
 * 就是两张不同的图。深色下的对比度让位于这个一致性。
 */
@Immutable
class PlotPalette(
    val background: Color,
    val grid: Color,
    val axis: Color,
    val border: Color,
    val tickLabel: Color,
    val zero: Color,
    val extrema: Color,
    val curves: List<Color>,
    val gl: GlPalette,
) {
    // 预先转成 ARGB int：android.graphics.Paint 只吃 int，
    // 原实现每画一个标注标签都要现算一次 Color.argb(...)。
    val tickLabelArgb: Int = tickLabel.toArgb()
    val zeroArgb: Int = zero.toArgb()
    val extremaArgb: Int = extrema.toArgb()

    fun curve(index: Int): Color = curves[index % curves.size]

    companion object {
        val Light = PlotPalette(
            background = Color.White,
            grid = Color(0xFFE0E0E0),
            axis = Color(0xFF666666),
            border = Color(0xFF999999),
            tickLabel = Color(0xFF5A5A5A),
            zero = Color(0xFFD62728),
            extrema = Color(0xFF2CA02C),
            curves = TAB10,
            gl = GlPalette.Light,
        )

        val Dark = PlotPalette(
            background = Color(0xFF131719),
            grid = Color(0xFF2E3438),
            axis = Color(0xFF8B9298),
            border = Color(0xFF4E565B),
            tickLabel = Color(0xFFB7BDC3),
            zero = Color(0xFFFF7A7A),
            extrema = Color(0xFF6FD16F),
            curves = TAB10_DARK,
            gl = GlPalette.Dark,
        )
    }
}

/** matplotlib tab10，与引擎导出的 PNG 完全一致。 */
private val TAB10 = listOf(
    Color(0xFF1F77B4),
    Color(0xFFFF7F0E),
    Color(0xFF2CA02C),
    Color(0xFFD62728),
    Color(0xFF9467BD),
    Color(0xFF8C564B),
    Color(0xFFE377C2),
    Color(0xFF7F7F7F),
    Color(0xFFBCBD22),
    Color(0xFF17BECF),
)

/** tab10 提亮版，在 #131719 底色上每一条都不低于 6.3:1。 */
private val TAB10_DARK = listOf(
    Color(0xFF6FB8E8),
    Color(0xFFFFA85C),
    Color(0xFF6FD16F),
    Color(0xFFFF7A7A),
    Color(0xFFC39BE0),
    Color(0xFFC48C80),
    Color(0xFFF2A8DA),
    Color(0xFFB0B0B0),
    Color(0xFFDCDD5E),
    Color(0xFF5FDCEA),
)

/**
 * GL 侧配色：rgba FloatArray，可直接喂给 glUniform4fv / glClearColor。
 *
 * 构造后绝不修改。渲染器通过 @Volatile 引用发布，volatile 写建立的
 * happens-before 边覆盖了数组内容——与 GlViewState 的发布方式同理。
 */
@Immutable
class GlPalette(
    val background: FloatArray,
    val axisX: FloatArray,
    val axisY: FloatArray,
    val axisZ: FloatArray,
    val frame: FloatArray,
    val contour: FloatArray,
    /** 坐标轴数值标签。与 [PlotPalette.tickLabel] 取同一个颜色。 */
    val label: FloatArray,
) {
    companion object {
        val Light = GlPalette(
            background = floatArrayOf(1f, 1f, 1f, 1f),
            axisX = floatArrayOf(0.75f, 0.25f, 0.25f, 1f),
            axisY = floatArrayOf(0.25f, 0.65f, 0.25f, 1f),
            axisZ = floatArrayOf(0.25f, 0.35f, 0.85f, 1f),
            frame = floatArrayOf(0.35f, 0.35f, 0.35f, 1f),
            contour = floatArrayOf(0.12f, 0.12f, 0.12f, 1f),
            // #5A5A5A
            label = floatArrayOf(0.353f, 0.353f, 0.353f, 1f),
        )

        val Dark = GlPalette(
            // #131719，与 PlotPalette.Dark.background 一致。
            background = floatArrayOf(0.075f, 0.090f, 0.098f, 1f),
            axisX = floatArrayOf(1.0f, 0.48f, 0.48f, 1f),
            axisY = floatArrayOf(0.44f, 0.82f, 0.44f, 1f),
            axisZ = floatArrayOf(0.50f, 0.62f, 1.0f, 1f),
            frame = floatArrayOf(0.55f, 0.58f, 0.60f, 1f),
            contour = floatArrayOf(0.88f, 0.90f, 0.92f, 1f),
            // #B7BDC3
            label = floatArrayOf(0.718f, 0.741f, 0.765f, 1f),
        )
    }
}

/**
 * 默认浅色而不是跟随系统：非 Composable 的导出路径（renderToBitmap）也读这个
 * 默认值，导出的 PNG 恒为浅色。见 Plot2DPainter.renderToBitmap 的说明。
 */
val LocalPlotPalette = staticCompositionLocalOf { PlotPalette.Light }

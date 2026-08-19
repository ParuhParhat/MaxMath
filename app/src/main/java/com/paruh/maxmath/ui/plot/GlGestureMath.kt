package com.paruh.maxmath.ui.plot

import androidx.compose.ui.geometry.Offset
import com.paruh.maxmath.ui.plot.gl.GlViewState

/**
 * GL 绘图手势 → 视图状态换算（纯函数，可单测）。
 * 3D：单指拖动旋转（物体跟随手指方向）、双指捏合缩放；
 * 等高线：拖动平移、捏合缩放。
 */
object GlGestureMath {

    private const val DEGREES_PER_PIXEL = 0.2f
    private const val MIN_ZOOM = 0.5f
    private const val MAX_ZOOM = 8f

    fun apply3d(state: GlViewState, pan: Offset, zoom: Float): GlViewState = state.copy(
        azimuthDeg = wrapDegrees(state.azimuthDeg + pan.x * DEGREES_PER_PIXEL),
        elevationDeg = wrapDegrees(state.elevationDeg + pan.y * DEGREES_PER_PIXEL),
        zoom = (state.zoom * zoom).coerceIn(MIN_ZOOM, MAX_ZOOM),
    )

    /**
     * 把欧拉角限制到一个稳定周期，但不设置旋转端点。
     * 旧实现把仰角夹在 0..180 度，手指到达两端后继续拖动不会再有响应。
     */
    internal fun wrapDegrees(value: Float): Float {
        val wrapped = (value + 180f) % 360f
        return (if (wrapped < 0f) wrapped + 360f else wrapped) - 180f
    }

    fun applyContour(state: GlViewState, pan: Offset, zoom: Float, imgW: Float, imgH: Float): GlViewState =
        state.copy(
            panX = state.panX + pan.x / imgW * 2f * (imgW / imgH),
            panY = state.panY - pan.y / imgH * 2f,
            zoom = (state.zoom * zoom).coerceIn(MIN_ZOOM, MAX_ZOOM),
        )

    /**
     * 等高线：把当前 pan/zoom 折算回数据视口，供手势结束后按新范围重新采样。
     *
     * 没有这一步，拖动只是在平移一张已经画好的图——拖出原范围就是空白，
     * 放大看到的也只是被放大的网格单元。这与 2D 那条路径的做法一致
     * （[PlotGestureMath.transform] 做的是同一件事，只是它在位图空间里算）。
     *
     * 数据点 v 的归一化坐标是 `n = 2*(v - center)/extent`，边框占据 n∈[-1,1]；
     * 视图又对它做了 `scale(zoom)` 再 `translate(pan)`。反解出此刻落在
     * 边框位置上的那段数据区间即可，随后把视图变换归位（[resetView]），
     * 边框就回到原处，画面不跳。
     */
    fun contourRange(base: PlotRange, state: GlViewState): PlotRange {
        val zoom = state.zoom.coerceAtLeast(MIN_ZOOM)
        val halfWidth = base.width / 2.0
        val halfHeight = base.height / 2.0
        val nxMin = (-1f - state.panX) / zoom
        val nxMax = (1f - state.panX) / zoom
        val nyMin = (-1f - state.panY) / zoom
        val nyMax = (1f - state.panY) / zoom
        return PlotRange(
            xMin = base.centerX + nxMin * halfWidth,
            xMax = base.centerX + nxMax * halfWidth,
            yMin = base.centerY + nyMin * halfHeight,
            yMax = base.centerY + nyMax * halfHeight,
        )
    }

    /** 视口已经并进数据范围之后，把视图变换归位。 */
    fun resetView(state: GlViewState): GlViewState =
        state.copy(panX = 0f, panY = 0f, zoom = 1f)
}

package com.paruh.maxmath.ui.plot

import androidx.compose.ui.geometry.Offset
import com.paruh.maxmath.ui.plot.gl.GlPlotKind
import com.paruh.maxmath.ui.plot.gl.GlViewState

/**
 * GL 绘图手势 → 视图状态换算（纯函数，可单测）。
 * 3D：单指拖动旋转（上下方向与屏幕一致：上移 = 仰角增大）、双指捏合缩放；
 * 等高线：拖动平移、捏合缩放。
 */
object GlGestureMath {

    private const val DEGREES_PER_PIXEL = 0.2f
    private const val MIN_ZOOM = 0.5f
    private const val MAX_ZOOM = 8f

    fun apply3d(state: GlViewState, pan: Offset, zoom: Float): GlViewState = state.copy(
        azimuthDeg = state.azimuthDeg + pan.x * DEGREES_PER_PIXEL,
        elevationDeg = (state.elevationDeg - pan.y * DEGREES_PER_PIXEL).coerceIn(0f, 180f),
        zoom = (state.zoom * zoom).coerceIn(MIN_ZOOM, MAX_ZOOM),
    )

    fun applyContour(state: GlViewState, pan: Offset, zoom: Float, imgW: Float, imgH: Float): GlViewState =
        state.copy(
            panX = state.panX + pan.x / imgW * 2f * (imgW / imgH),
            panY = state.panY - pan.y / imgH * 2f,
            zoom = (state.zoom * zoom).coerceIn(MIN_ZOOM, MAX_ZOOM),
        )
}

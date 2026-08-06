package com.paruh.maxmath.ui.plot

import androidx.compose.ui.geometry.Offset

/** 当前数据坐标视口。 */
data class PlotRange(
    val xMin: Double,
    val xMax: Double,
    val yMin: Double,
    val yMax: Double,
) {
    val width: Double get() = xMax - xMin
    val height: Double get() = yMax - yMin

    val centerX: Double get() = (xMin + xMax) / 2.0
    val centerY: Double get() = (yMin + yMax) / 2.0
}

/**
 * 位图空间手势 → 数据坐标视口的换算（与旧 PlotScreen 公式一致），
 * 以及新渲染帧到达时的残差变换，保证替换位图时画面不跳变。
 */
object PlotGestureMath {

    fun transform(
        base: PlotRange,
        scale: Float,
        offset: Offset,
        imgW: Float,
        imgH: Float,
    ): PlotRange {
        val w = base.width
        val h = base.height
        val newW = w / scale
        val newH = h / scale
        val cx = base.centerX - (offset.x / (imgW * scale)) * w
        val cy = base.centerY + (offset.y / (imgH * scale)) * h
        return PlotRange(
            xMin = cx - newW / 2,
            xMax = cx + newW / 2,
            yMin = cy - newH / 2,
            yMax = cy + newH / 2,
        )
    }

    /**
     * 旧图（rendered 视口）在 [scale]/[offset] 变换下显示；新图渲染的是
     * [incoming] 视口。返回让新图与旧图数据点屏幕位置一致的新 scale/offset。
     */
    fun residualTransform(
        scale: Float,
        offset: Offset,
        rendered: PlotRange,
        incoming: PlotRange,
        imgW: Float,
        imgH: Float,
    ): Pair<Float, Offset> {
        val newScale = scale * (incoming.width / rendered.width).toFloat()
        val newOffset = Offset(
            x = ((incoming.xMin - rendered.xMin) / rendered.width * imgW * scale).toFloat() + offset.x,
            y = ((incoming.yMin - rendered.yMin) / rendered.height * imgH * scale).toFloat() + offset.y,
        )
        return newScale to newOffset
    }
}

package com.paruh.maxmath.ui.theme

import androidx.compose.ui.unit.dp

/**
 * 间距与尺寸标度。
 *
 * 刻意用普通对象而不是 CompositionLocal：全应用只有一套标度，而且普通常量
 * 在非 Composable 代码里也能取（Plot2DPainter 之类）。将来真要做紧凑变体，
 * 再提升成 CompositionLocal 是机械改动。
 */
object Spacing {
    val xxs = 2.dp
    val xs = 4.dp
    val s = 8.dp
    val m = 12.dp
    val l = 16.dp
    val xl = 24.dp
    val xxl = 32.dp
}

object Sizing {
    val iconSmall = 18.dp
    val icon = 24.dp
    val progress = 24.dp
    val moduleIcon = 40.dp
    val matrixCell = 76.dp
    val numberField = 140.dp
    val stepperValue = 32.dp

    /** 错误详情展开后的最大高度，超出部分内部滚动。 */
    val errorBodyMax = 200.dp

    /** 绘图区宽高比，与引擎输出的 720x480 一致。 */
    const val PLOT_ASPECT = 3f / 2f
}

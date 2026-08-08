package com.paruh.maxmath.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider

/**
 * @param darkTheme 显式传入可以让 @Preview 和测试强制某一套配色，
 *   不必伪造系统配置。默认跟随系统。
 *
 * 不接 dynamicColor（Material You）：绘图曲线与 LaTeX 公式的可读性依赖
 * 可预测的对比度，跟随壁纸取色没法保证。
 */
@Composable
fun MaxMathTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit,
) {
    CompositionLocalProvider(
        LocalPlotPalette provides if (darkTheme) PlotPalette.Dark else PlotPalette.Light,
    ) {
        MaterialTheme(
            colorScheme = if (darkTheme) MaxMathDarkColors else MaxMathLightColors,
            typography = MaxMathTypography,
            shapes = MaxMathShapes,
            content = content,
        )
    }
}

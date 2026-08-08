package com.paruh.maxmath.ui.theme

import androidx.compose.material3.Typography
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

private val default = Typography()

/**
 * 保留 M3 默认字号阶梯，只加重四个角色的字重。
 * 不引入自定义字体：应用要离线可用，塞字体会白白增大 APK。
 */
val MaxMathTypography = Typography(
    headlineLarge = default.headlineLarge.copy(
        fontWeight = FontWeight.SemiBold,
        letterSpacing = (-0.25).sp,
    ),
    titleMedium = default.titleMedium.copy(fontWeight = FontWeight.SemiBold),
    titleSmall = default.titleSmall.copy(fontWeight = FontWeight.SemiBold),
    labelLarge = default.labelLarge.copy(fontWeight = FontWeight.Medium),
)

/**
 * Maxima 纯文本输出与原始引擎错误专用。
 *
 * Maxima 的 string() 输出是 ASCII 排版的矩阵，比例字体下列对不齐、根本没法读；
 * 等宽字体是让这些内容可读的唯一办法。LaTeX 渲染失败时的回退文本同理。
 */
val MathMonoStyle = TextStyle(
    fontFamily = FontFamily.Monospace,
    fontSize = 14.sp,
    lineHeight = 20.sp,
)

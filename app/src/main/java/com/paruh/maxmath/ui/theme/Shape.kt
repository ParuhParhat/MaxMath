package com.paruh.maxmath.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Shapes
import androidx.compose.ui.unit.dp

/**
 * medium 同时承担两处：M3 Card 的默认圆角，以及 PlotScreen 里绘图框的
 * `.clip(MaterialTheme.shapes.medium)`。12→16dp 把卡片和图框一起调柔。
 */
val MaxMathShapes = Shapes(
    extraSmall = RoundedCornerShape(4.dp),
    small = RoundedCornerShape(8.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(20.dp),
    extraLarge = RoundedCornerShape(28.dp),
)

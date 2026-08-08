package com.paruh.maxmath.ui.theme

import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.Color

/**
 * 完整的 Material 3 配色。
 *
 * 三个种子色（primary/secondary/tertiary）沿用原来的取值：#1B5E8A 已经落在
 * 明度 40 附近、#8FCBFF 落在明度 80 附近，本就符合 M3 浅色 40 / 深色 80 的惯例。
 * 容器色与中性色围绕它们推导，中性色阶朝蓝色 primary 略微偏冷。
 *
 * 所有文字配对都通过了 WCAG AA 4.5:1：浅色下最紧的是 onSecondary/secondary
 * （4.86），onSurface/surface 为 16.27（浅）/ 14.40（深）。outline/surface
 * 为 4.25 / 5.88，满足非文字元素 3.0 的要求。
 *
 * 改这里的任何一个值都要重新算对比度——ErrorCard 直接用 errorContainer 打底，
 * 而引擎错误正是本应用最常出现的文本。
 */
internal val MaxMathLightColors = lightColorScheme(
    primary = Color(0xFF1B5E8A),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFC9E6FF),
    onPrimaryContainer = Color(0xFF001E31),
    inversePrimary = Color(0xFF8FCBFF),

    secondary = Color(0xFF4A7C59),
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFCCEBD4),
    onSecondaryContainer = Color(0xFF072015),

    tertiary = Color(0xFF8A5A1B),
    onTertiary = Color(0xFFFFFFFF),
    tertiaryContainer = Color(0xFFFFDDB6),
    onTertiaryContainer = Color(0xFF2D1600),

    error = Color(0xFFBA1A1A),
    onError = Color(0xFFFFFFFF),
    errorContainer = Color(0xFFFFDAD6),
    onErrorContainer = Color(0xFF410002),

    background = Color(0xFFF8F9FC),
    onBackground = Color(0xFF191C1E),
    surface = Color(0xFFF8F9FC),
    onSurface = Color(0xFF191C1E),
    surfaceVariant = Color(0xFFDDE3EA),
    onSurfaceVariant = Color(0xFF41484D),
    surfaceTint = Color(0xFF1B5E8A),
    inverseSurface = Color(0xFF2E3133),
    inverseOnSurface = Color(0xFFEFF1F3),

    outline = Color(0xFF71787E),
    outlineVariant = Color(0xFFC1C7CE),
    scrim = Color(0xFF000000),

    surfaceBright = Color(0xFFF8F9FC),
    surfaceDim = Color(0xFFD8DBDF),
    surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceContainerLow = Color(0xFFF2F4F7),
    surfaceContainer = Color(0xFFECEFF3),
    surfaceContainerHigh = Color(0xFFE6E9ED),
    surfaceContainerHighest = Color(0xFFE0E4E8),
)

internal val MaxMathDarkColors = darkColorScheme(
    primary = Color(0xFF8FCBFF),
    onPrimary = Color(0xFF003353),
    primaryContainer = Color(0xFF054A76),
    onPrimaryContainer = Color(0xFFC9E6FF),
    inversePrimary = Color(0xFF1B5E8A),

    secondary = Color(0xFFA5D6A7),
    onSecondary = Color(0xFF0D3A21),
    secondaryContainer = Color(0xFF275235),
    onSecondaryContainer = Color(0xFFCCEBD4),

    tertiary = Color(0xFFFFCC80),
    onTertiary = Color(0xFF4A2800),
    tertiaryContainer = Color(0xFF6A3D00),
    onTertiaryContainer = Color(0xFFFFDDB6),

    error = Color(0xFFFFB4AB),
    onError = Color(0xFF690005),
    errorContainer = Color(0xFF93000A),
    onErrorContainer = Color(0xFFFFDAD6),

    background = Color(0xFF101416),
    onBackground = Color(0xFFE1E3E5),
    surface = Color(0xFF101416),
    onSurface = Color(0xFFE1E3E5),
    surfaceVariant = Color(0xFF41484D),
    onSurfaceVariant = Color(0xFFC1C7CE),
    surfaceTint = Color(0xFF8FCBFF),
    inverseSurface = Color(0xFFE1E3E5),
    inverseOnSurface = Color(0xFF2E3133),

    outline = Color(0xFF8B9298),
    outlineVariant = Color(0xFF41484D),
    scrim = Color(0xFF000000),

    surfaceBright = Color(0xFF363A3C),
    surfaceDim = Color(0xFF101416),
    surfaceContainerLowest = Color(0xFF0B0F11),
    surfaceContainerLow = Color(0xFF191C1E),
    surfaceContainer = Color(0xFF1D2022),
    surfaceContainerHigh = Color(0xFF272A2D),
    surfaceContainerHighest = Color(0xFF323538),
)

package com.paruh.maxmath.ui.theme

import androidx.compose.material3.ColorScheme
import androidx.compose.ui.graphics.Color
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 手写 35 个配色角色最典型的失误就是复制粘贴时漏改一处，
 * 结果某个 onX 和它的容器色撞在一起——界面上表现为文字直接消失。
 * 这里把这类错误挡在编译之后、上手之前。
 */
class ColorSchemeTest {

    private val pairsOf: (ColorScheme) -> List<Triple<String, Color, Color>> = { s ->
        listOf(
            Triple("primary", s.onPrimary, s.primary),
            Triple("primaryContainer", s.onPrimaryContainer, s.primaryContainer),
            Triple("secondary", s.onSecondary, s.secondary),
            Triple("secondaryContainer", s.onSecondaryContainer, s.secondaryContainer),
            Triple("tertiary", s.onTertiary, s.tertiary),
            Triple("tertiaryContainer", s.onTertiaryContainer, s.tertiaryContainer),
            Triple("error", s.onError, s.error),
            Triple("errorContainer", s.onErrorContainer, s.errorContainer),
            Triple("background", s.onBackground, s.background),
            Triple("surface", s.onSurface, s.surface),
            Triple("surfaceVariant", s.onSurfaceVariant, s.surfaceVariant),
            Triple("inverseSurface", s.inverseOnSurface, s.inverseSurface),
        )
    }

    @Test
    fun `light scheme has no role colliding with its container`() {
        assertDistinct(MaxMathLightColors)
    }

    @Test
    fun `dark scheme has no role colliding with its container`() {
        assertDistinct(MaxMathDarkColors)
    }

    @Test
    fun `light and dark actually differ`() {
        // 防止有人把两套方案指到同一批常量上。
        assertNotEquals(MaxMathLightColors.surface, MaxMathDarkColors.surface)
        assertNotEquals(MaxMathLightColors.primary, MaxMathDarkColors.primary)
        assertNotEquals(MaxMathLightColors.onSurface, MaxMathDarkColors.onSurface)
    }

    @Test
    fun `every text pair clears WCAG AA`() {
        listOf(
            "light" to MaxMathLightColors,
            "dark" to MaxMathDarkColors,
        ).forEach { (name, scheme) ->
            pairsOf(scheme).forEach { (role, fg, bg) ->
                val ratio = contrast(fg, bg)
                assertTrue(
                    "$name/$role 对比度只有 %.2f，低于 AA 要求的 4.5".format(ratio),
                    ratio >= 4.5,
                )
            }
        }
    }

    private fun assertDistinct(scheme: ColorScheme) {
        pairsOf(scheme).forEach { (role, fg, bg) ->
            assertNotEquals("$role 的前景色与容器色相同", fg, bg)
            assertNotEquals("$role 前景色未指定", Color.Unspecified, fg)
            assertNotEquals("$role 容器色未指定", Color.Unspecified, bg)
        }
    }

    /** WCAG 2.1 相对亮度对比度。 */
    private fun contrast(a: Color, b: Color): Double {
        val la = luminance(a)
        val lb = luminance(b)
        val hi = maxOf(la, lb)
        val lo = minOf(la, lb)
        return (hi + 0.05) / (lo + 0.05)
    }

    private fun luminance(c: Color): Double {
        fun channel(v: Float): Double {
            val d = v.toDouble()
            return if (d <= 0.03928) d / 12.92 else Math.pow((d + 0.055) / 1.055, 2.4)
        }
        return 0.2126 * channel(c.red) + 0.7152 * channel(c.green) + 0.0722 * channel(c.blue)
    }
}

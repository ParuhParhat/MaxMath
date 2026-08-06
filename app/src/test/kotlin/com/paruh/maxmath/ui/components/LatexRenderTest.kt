package com.paruh.maxmath.ui.components

import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import ru.noties.jlatexmath.JLatexMathAndroid
import ru.noties.jlatexmath.JLatexMathDrawable

/**
 * 真实 Maxima 5.49 tex1 输出必须能被 jlatexmath 渲染成非零尺寸的图标；
 * 无效命令必须抛异常，供 UI 走纯文本兜底。
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34])
class LatexRenderTest {

    @Before
    fun initJLatexMath() {
        JLatexMathAndroid.init(ApplicationProvider.getApplicationContext())
    }

    @Test
    fun integralWithGammaRenders() {
        assertRenders(
            "integral",
            "-\\left({{i\\,\\Gamma\\left(0 , i\\right)}\\over{2}}\\right)+" +
                "{{i\\,\\Gamma\\left(0\\right)}\\over{2}}",
        )
    }

    @Test
    fun integralSin1OverXOverXRenders() {
        assertRenders(
            "sin(1/x) integral",
            "{{2\\,\\sin \\left({{1}\\over{x}}\\right)\\,x+\\Gamma\\left(0 , {{i}\\over{x}}\\right)+" +
                "\\Gamma\\left(0 , -\\left({{i}\\over{x}}\\right)\\right)}\\over{2}}",
        )
        assertRenders(
            "sin(1/x)/x integral",
            "{{i\\,\\Gamma\\left(0 , {{i}\\over{x}}\\right)-i\\,\\Gamma\\left(0 , " +
                "-\\left({{i}\\over{x}}\\right)\\right)}\\over{2}}",
        )
    }

    @Test
    fun derivativeRenders() {
        assertRenders("derivative", "\\cos ^2x-\\sin ^2x")
    }

    @Test
    fun factorRenders() {
        assertRenders("factor", "\\left(x-1\\right)\\,\\left(x+1\\right)")
    }

    @Test
    fun maximaMatrixGuardRenders() {
        assertRenders(
            "matrix",
            "\\ifx\\endpmatrix\\undefined\\pmatrix{\\else\\begin{pmatrix}\\fi " +
                "-2&1\\cr {{3}\\over{2}}&-{{1}\\over{2}}" +
                "\\ifx\\endpmatrix\\undefined}\\else\\end{pmatrix}\\fi",
        )
    }

    @Test
    fun solveRenders() {
        assertRenders("solve", "\\left[ x=-1 , x=1 \\right]")
    }

    @Test
    fun eigenvectorsRenders() {
        assertRenders(
            "eigenvectors",
            "\\left[ \\left[ \\left[ 3 , -1 \\right]  , \\left[ 1 , 1 \\right]  \\right]  , " +
                "\\left[ \\left[ 1 , 1 \\right]  \\right]  \\right]",
        )
    }

    @Test
    fun quarticRootsRender() {
        assertRenders(
            "quartic roots",
            "\\left[ x={{\\sqrt{3}\\,i-1}\\over{2}} , " +
                "x=-\\left({{\\sqrt{3}\\,i+1}\\over{2}}\\right) , x=1 , x=0 \\right]",
        )
    }

    @Test
    fun sinOverXDefiniteIntegralRenders() {
        assertRenders(
            "sin(x)/x definite integral",
            "-\\left({{i\\,\\Gamma\\left(0 , i\\right)}\\over{2}}\\right)+" +
                "{{i\\,\\Gamma\\left(0 , -i\\right)}\\over{2}}+{{i\\,\\log \\left(-1\\right)}\\over{2}}",
        )
    }

    @Test
    fun unknownCommandThrows() {
        assertThrows(Exception::class.java) {
            JLatexMathDrawable.builder("\\notacommand{")
                .textSize(48f)
                .build()
        }
    }

    private fun assertRenders(label: String, tex: String) {
        val d = JLatexMathDrawable.builder(LatexNormalizer.normalize(tex))
            .textSize(48f)
            .build()
        assertTrue(
            "$label 应渲染出非零尺寸 (${d.intrinsicWidth}x${d.intrinsicHeight})",
            d.intrinsicWidth > 0 && d.intrinsicHeight > 0,
        )
    }
}

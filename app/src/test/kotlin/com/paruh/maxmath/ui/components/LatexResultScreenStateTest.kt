package com.paruh.maxmath.ui.components

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import ru.noties.jlatexmath.JLatexMathAndroid

/**
 * 回归：结果公式在原位渲染为排版好的公式，而不是原始 LaTeX 代码；
 * 渲染器不认识的输入回退到纯文本，避免难懂的代码直接铺在界面。
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "zh-rCN")
class LatexResultScreenStateTest {

    @get:Rule
    val compose = createComposeRule()

    @Before
    fun initJLatexMath() {
        JLatexMathAndroid.init(ApplicationProvider.getApplicationContext())
    }

    @Test
    fun validLatexRendersInPlace() {
        compose.setContent {
            LatexResult("\\frac{\\sin x}{x}", plain = "sin(x)/x")
        }
        compose.waitForIdle()

        compose.onNodeWithTag("latex_view").assertExists()
        compose.onNodeWithText("sin(x)/x").assertDoesNotExist()
    }

    @Test
    fun invalidLatexFallsBackToPlainText() {
        compose.setContent {
            LatexResult("\\notacommand{", plain = "plain-result")
        }
        compose.waitForIdle()

        compose.onNodeWithText("plain-result").assertExists()
    }

    @Test
    fun quarticRootsRenderInPlace() {
        compose.setContent {
            LatexResult(
                tex = "\\left[ x={{\\sqrt{3}\\,i-1}\\over{2}} , " +
                    "x=-\\left({{\\sqrt{3}\\,i+1}\\over{2}}\\right) , x=1 , x=0 \\right]",
                plain = "[x = (sqrt(3)*%i-1)/2,...]",
            )
        }
        compose.waitForIdle()

        compose.onNodeWithTag("latex_view").assertExists()
        compose.onNodeWithText("[x = (sqrt(3)*%i-1)/2,...]").assertDoesNotExist()
    }

    @Test
    fun sinOverXDefiniteIntegralRendersInPlace() {
        compose.setContent {
            LatexResult(
                tex = "-\\left({{i\\,\\Gamma\\left(0 , i\\right)}\\over{2}}\\right)+" +
                    "{{i\\,\\Gamma\\left(0 , -i\\right)}\\over{2}}+{{i\\,\\log \\left(-1\\right)}\\over{2}}",
                plain = "plain-integral",
            )
        }
        compose.waitForIdle()

        compose.onNodeWithTag("latex_view").assertExists()
        compose.onNodeWithText("plain-integral").assertDoesNotExist()
    }
}

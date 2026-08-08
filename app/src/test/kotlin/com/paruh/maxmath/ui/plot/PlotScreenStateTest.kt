package com.paruh.maxmath.ui.plot

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performSemanticsAction
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.core.app.ApplicationProvider
import com.paruh.maxmath.engine.CalcRequest
import com.paruh.maxmath.engine.CalcResponse
import com.paruh.maxmath.engine.PlotKind
import com.paruh.maxmath.engine.PlotTask
import com.paruh.maxmath.ui.screens.PlotScreen
import kotlinx.coroutines.CompletableDeferred
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * 回归：绘图页必须复用其他模式的 ResultCard 计算中/错误详情组件，
 * 不能使用自绘的加载行（旧实现只给了 width 导致圆形进度条被压扁）。
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "zh-rCN")
class PlotScreenStateTest {

    @get:Rule
    val compose = createComposeRule()

    @Test
    fun loadingUsesStandardComputingCard() {
        val engine = PendingPlotEngine()
        val vm = PlotViewModel(engine, ApplicationProvider.getApplicationContext())
        compose.setContent {
            PlotScreen(onBack = {}, viewModelOverride = vm)
        }
        compose.waitForIdle()

        vm.regenerate(plot2d)
        compose.waitForIdle()

        compose.onNodeWithText("计算中…").assertExists()
        engine.release()
        compose.waitForIdle()
        compose.onNodeWithText("计算中…").assertDoesNotExist()
    }

    @Test
    fun errorUsesStandardExpandableCard() {
        val vm = PlotViewModel(
            PlotEngine { CalcResponse(id = it.id, ok = false, error = "GLITCH-MARKER") },
            ApplicationProvider.getApplicationContext(),
        )
        compose.setContent {
            PlotScreen(onBack = {}, viewModelOverride = vm)
        }
        compose.waitForIdle()

        vm.regenerate(plot2d)
        compose.waitForIdle()

        compose.onNodeWithText("错误详情").assertExists()
        compose.onNodeWithTag("error_expand_toggle")
            .performSemanticsAction(SemanticsActions.OnClick)
        compose.waitForIdle()
        compose.onNodeWithText("GLITCH-MARKER").assertExists()
    }

    private val plot2d = PlotTask(
        kind = PlotKind.PLOT_2D,
        functions = listOf("x^2"),
        xMin = "-2",
        xMax = "2",
        yMin = "-2",
        yMax = "2",
    )

    private class PendingPlotEngine : PlotEngine {
        private val gate = CompletableDeferred<Unit>()
        override suspend fun compute(request: CalcRequest): CalcResponse {
            gate.await()
            return CalcResponse(id = request.id, ok = true)
        }

        fun release() {
            gate.complete(Unit)
        }
    }
}

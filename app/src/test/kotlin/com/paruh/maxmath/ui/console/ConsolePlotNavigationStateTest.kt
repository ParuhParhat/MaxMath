package com.paruh.maxmath.ui.console

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.assertHeightIsEqualTo
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotDisplayed
import androidx.compose.ui.test.assertWidthIsEqualTo
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.paruh.maxmath.engine.OctaveEvent
import com.paruh.maxmath.engine.OctaveFigure
import com.paruh.maxmath.engine.OctaveGateway
import com.paruh.maxmath.engine.OctavePreview
import com.paruh.maxmath.engine.OctaveRequest
import com.paruh.maxmath.engine.OctaveResponse
import com.paruh.maxmath.engine.OctaveVariable
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import androidx.compose.ui.unit.dp

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "zh-rCN")
class ConsolePlotNavigationStateTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun generatedPlotIsAClickableCardAndNeverOccupiesTheConsoleViewport() {
        var opened = false
        val figure = requireNotNull(
            OctaveFigure.fromJson(
                """{"layout":[2,1],"axes":[{"position":1,"type":"2d"},{"position":2,"type":"2d"}]}""",
            ),
        )
        compose.setContent {
            ConsoleTab(
                state = ConsoleUiState(plot = figure),
                input = "",
                onInputChange = {},
                onSubmit = {},
                onCancel = {},
                onHistoryPrev = {},
                onHistoryNext = {},
                timeoutMs = 30_000,
                onTimeoutChange = {},
                onOpenPlot = { opened = true },
            )
        }

        compose.onNodeWithTag(CONSOLE_PLOT_CARD_TAG).assertExists().performClick()
        compose.onNodeWithTag(OCTAVE_PLOT_PANEL_TAG).assertDoesNotExist()
        compose.runOnIdle { assertTrue(opened) }
    }

    @Test
    fun commandInputHasNoVisiblePromptButKeepsAnAccessibilityLabel() {
        compose.setContent {
            ConsoleTab(
                state = ConsoleUiState(),
                input = "",
                onInputChange = {},
                onSubmit = {},
                onCancel = {},
                onHistoryPrev = {},
                onHistoryNext = {},
                timeoutMs = 30_000,
                onTimeoutChange = {},
                onOpenPlot = {},
            )
        }

        compose.onNodeWithText("输入 Octave/MATLAB 命令，回车发送").assertDoesNotExist()
        compose.onNodeWithContentDescription("输入 Octave/MATLAB 命令，回车发送").assertExists()
    }

    @Test
    fun variableDetailShowsTheSelectedPreviewOnItsOwnPage() {
        val gateway = object : OctaveGateway {
            override suspend fun run(
                request: OctaveRequest,
                onEvent: (OctaveEvent) -> Unit,
            ) = OctaveResponse(request.id, ok = true, output = "")

            override suspend fun cancel(requestId: String): OctaveEvent =
                OctaveEvent.Done(requestId, OctaveResponse(requestId, ok = true, output = ""))
        }
        val state = ConsoleUiState(
            workspace = listOf(
                OctaveVariable(
                    "A",
                    "double",
                    intArrayOf(1, 1),
                    8,
                    complex = false,
                    sparse = false,
                    global = false,
                ),
            ),
            selectedVariableName = "A",
            preview = OctavePreview(text = "42", valueJson = "42", kind = "scalar"),
        )
        compose.setContent {
            VariableDetailScreen(state, ConsoleViewModel(gateway), onBack = {})
        }

        compose.onNodeWithTag(VARIABLE_DETAIL_VALUE_TAG).assertExists()
        compose.onNodeWithText("42").assertExists()
    }

    @Test
    fun plotPageStacksEverySubplotAsAnIndependentCard() {
        val figure = requireNotNull(
            OctaveFigure.fromJson(
                """{"layout":[1,2],"axes":[{"position":1,"type":"2d"},{"position":2,"type":"2d"}]}""",
            ),
        )
        compose.setContent { OctavePlotScreen(ConsoleUiState(plot = figure), onBack = {}) }

        compose.onNodeWithTag(OCTAVE_PLOT_SCREEN_TAG).assertExists()
        compose.onNodeWithTag("${OCTAVE_SUBPLOT_TAG_PREFIX}1").assertExists()
        compose.onNodeWithTag("${OCTAVE_SUBPLOT_TAG_PREFIX}2").assertExists()
    }

    @Test
    fun draggingOnAPlotCardCanReachTheFourthSubplot() {
        val axes = (1..4).joinToString(",") { position ->
            """{"position":$position,"type":"2d","lines":[{"x":[0,1],"y":[0,$position]}]}"""
        }
        val figure = requireNotNull(
            OctaveFigure.fromJson("""{"layout":[4,1],"axes":[$axes]}"""),
        )
        lateinit var plotScroll: ScrollState
        compose.setContent {
            plotScroll = rememberScrollState()
            Box(Modifier.size(width = 360.dp, height = 640.dp)) {
                OctavePlotScreen(
                    ConsoleUiState(plot = figure),
                    onBack = {},
                    scrollState = plotScroll,
                )
            }
        }

        compose.onNodeWithTag("${OCTAVE_SUBPLOT_TAG_PREFIX}1").assertIsDisplayed()
        compose.onNodeWithTag("${OCTAVE_SUBPLOT_TAG_PREFIX}4").assertIsNotDisplayed()
        compose.onNodeWithTag("${OCTAVE_SUBPLOT_TAG_PREFIX}1").performTouchInput {
            swipeUp(startY = bottom - 20f, endY = top + 20f, durationMillis = 500)
        }
        compose.runOnIdle {
            assertTrue("plot gesture must advance the page scroll", plotScroll.value > 0)
            plotScroll.dispatchRawDelta(Float.MAX_VALUE)
        }
        compose.onNodeWithTag("${OCTAVE_SUBPLOT_TAG_PREFIX}4").assertIsDisplayed()
    }

    @Test
    fun surfaceColorScaleIsACompactLegendInsteadOfAFullHeightStrip() {
        val figure = requireNotNull(
            OctaveFigure.fromJson(
                """
                {
                  "layout":[1,1],
                  "axes":[{
                    "position":1,"type":"3d","colorbar":true,"colormap":"jet",
                    "surfaces":[{"x":[[0,1],[0,1]],"y":[[0,0],[1,1]],
                                 "z":[[0,1],[1,2]],"kind":"surf"}],
                    "lines":[],"lines3d":[],"contours":[],"legend":[],
                    "xlim":[],"ylim":[],"zlim":[]
                  }]
                }
                """.trimIndent(),
            ),
        )
        compose.setContent {
            Box(Modifier.size(400.dp)) {
                OctavePlotPanel(figure, Modifier.fillMaxSize())
            }
        }

        compose.onNodeWithTag("octave_color_legend")
            .assertWidthIsEqualTo(112.dp)
            .assertHeightIsEqualTo(42.dp)
    }
}

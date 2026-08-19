package com.paruh.maxmath.ui.console

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.paruh.maxmath.ui.theme.MaxMathTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "zh-rCN")
class ConsoleIconSemanticsStateTest {

    @get:Rule
    val compose = createComposeRule()

    @Test
    fun historyButtonsHaveLocalizedSemanticsAndKeepTheirCallbacks() {
        var previous = 0
        var next = 0
        compose.setContent {
            MaxMathTheme {
                ConsoleTab(
                    state = ConsoleUiState(),
                    input = "",
                    onInputChange = {},
                    onSubmit = {},
                    onCancel = {},
                    onHistoryPrev = { previous++ },
                    onHistoryNext = { next++ },
                    timeoutMs = 30_000,
                    onTimeoutChange = {},
                    onOpenPlot = {},
                )
            }
        }

        compose.onNodeWithContentDescription("上一条命令")
            .assertIsDisplayed()
            .performClick()
        compose.onNodeWithContentDescription("下一条命令")
            .assertIsDisplayed()
            .performClick()

        compose.runOnIdle {
            assertEquals(1, previous)
            assertEquals(1, next)
        }
    }
}

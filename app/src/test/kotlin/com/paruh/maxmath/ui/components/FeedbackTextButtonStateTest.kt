package com.paruh.maxmath.ui.components

import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.paruh.maxmath.ui.icons.AppIcons
import com.paruh.maxmath.ui.theme.MaxMathTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34])
class FeedbackTextButtonStateTest {

    @get:Rule
    val compose = createComposeRule()

    @Test
    fun iconRendersDistinctIdleAndSuccessShapes() {
        val showingFeedback = mutableStateOf(false)
        compose.setContent {
            MaxMathTheme {
                FeedbackActionIcon(
                    showingFeedback = showingFeedback.value,
                    icon = AppIcons.Action.Copy,
                )
            }
        }

        compose.onNodeWithTag(FEEDBACK_ICON_IDLE_TAG, useUnmergedTree = true).assertExists()
        compose.runOnIdle { showingFeedback.value = true }
        compose.waitForIdle()

        compose.onNodeWithTag(FEEDBACK_ICON_SUCCESS_TAG, useUnmergedTree = true).assertExists()
    }

    @Test
    fun clickKeepsTheActionCallback() {
        var clicks = 0
        compose.setContent {
            MaxMathTheme {
                FeedbackTextButton(
                    label = "Copy",
                    onClick = { clicks++ },
                    icon = AppIcons.Action.Copy,
                )
            }
        }

        compose.onNodeWithText("Copy").performClick()
        compose.runOnIdle { assertEquals(1, clicks) }
    }
}

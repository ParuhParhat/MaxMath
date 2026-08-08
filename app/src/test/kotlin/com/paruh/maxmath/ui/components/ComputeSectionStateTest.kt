package com.paruh.maxmath.ui.components

import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * P0 回归：取消按钮。
 *
 * 引擎单次求值上限 120 秒，改动之前 ViewModel 的 cancel() 明明是好的、
 * R.string.cancel 也早就翻译好了，却没有任何界面调用它——用户只能干等。
 * 这几条用例把「运行中一定有取消入口」钉住。
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "zh-rCN")
class ComputeSectionStateTest {

    @get:Rule
    val compose = createComposeRule()

    @Test
    fun cancelIsHiddenWhenIdle() {
        compose.setContent {
            ComputeActionRow(loading = false, onCompute = {}, onCancel = {})
        }
        compose.waitForIdle()

        compose.onNodeWithTag("cancel_button").assertDoesNotExist()
        compose.onNodeWithText("计算").assertIsEnabled()
    }

    @Test
    fun cancelAppearsWhileLoadingAndComputeIsDisabled() {
        compose.setContent {
            ComputeActionRow(loading = true, onCompute = {}, onCancel = {})
        }
        compose.waitForIdle()

        compose.onNodeWithTag("cancel_button").assertExists()
        // 运行中不允许再次点击计算——改动之前只有矩阵页和绘图页有这个保护。
        compose.onNodeWithText("计算").assertIsNotEnabled()
    }

    @Test
    fun tappingCancelInvokesCallback() {
        var cancels = 0
        compose.setContent {
            ComputeActionRow(loading = true, onCompute = {}, onCancel = { cancels++ })
        }
        compose.waitForIdle()

        compose.onNodeWithTag("cancel_button").performClick()
        compose.waitForIdle()

        assertEquals(1, cancels)
    }
}

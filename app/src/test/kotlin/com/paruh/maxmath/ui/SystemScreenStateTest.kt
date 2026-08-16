package com.paruh.maxmath.ui

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.runtime.CompositionLocalProvider
import androidx.lifecycle.HasDefaultViewModelProviderFactory
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.compose.LocalViewModelStoreOwner
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.paruh.maxmath.engine.CalcRequest
import com.paruh.maxmath.engine.CalcResponse
import com.paruh.maxmath.engine.CalcEvent
import com.paruh.maxmath.engine.EngineClient
import com.paruh.maxmath.ui.screens.SystemScreen
import kotlinx.coroutines.CompletableDeferred
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * P0 回归：点击“计算”后，状态变化必须立刻反映到 UI。
 * 旧实现把 StateFlow.value 直接传给 ResultCard，状态变化不会触发重组，
 * 因此用户点击计算看不到“计算中”，要等切换高级模式等本地状态变化才显示。
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "zh-rCN")
class SystemScreenStateTest {

    @get:Rule
    val compose = createComposeRule()

    @Test
    fun stateChangeIsVisibleWithoutExtraUserInteraction() {
        var vm: CalcViewModel? = null
        compose.setContent {
            vm = viewModel()
            SystemScreen(onBack = {})
        }
        compose.waitForIdle()

        vm!!.showError("STATE-CHANGE-MARKER")
        compose.waitForIdle()

        compose.onNodeWithText("错误详情").assertExists()
    }

    @Test
    fun clickComputeShowsLoadingImmediately() {
        val fake = PendingEngineClient()
        val vm = CalcViewModel(
            androidx.test.core.app.ApplicationProvider.getApplicationContext(),
            fake,
        )
        val owner = FakeOwner(vm)
        compose.setContent {
            CompositionLocalProvider(LocalViewModelStoreOwner provides owner) {
                SystemScreen(onBack = {})
            }
        }
        compose.waitForIdle()

        compose.onNodeWithText("计算").performClick()
        compose.waitForIdle()

        compose.onNodeWithText("计算中…").assertExists()
        fake.release()
    }

    @Test
    fun timeoutErrorCanBeExpandedWithoutCrash() {
        var vm: CalcViewModel? = null
        compose.setContent {
            vm = viewModel()
            SystemScreen(onBack = {})
        }
        compose.waitForIdle()

        vm!!.showError("计算超时（120 秒）")
        compose.waitForIdle()

        // 展开控件从裸三角字形换成了带 testTag 的图标按钮：
        // testTag 与语言无关，和 latex_view / language_menu_button 一致。
        compose.onNodeWithTag("error_expand_toggle").performClick()
        compose.waitForIdle()

        // 折叠时显示首行摘要、展开时显示完整正文，两者互斥，
        // 所以这段文本无论何时都只对应一个节点。
        compose.onNodeWithText("计算超时（120 秒）").assertExists()
    }

    private class PendingEngineClient : EngineClient(
        androidx.test.core.app.ApplicationProvider.getApplicationContext()
    ) {
        private val gate = CompletableDeferred<Unit>()
        override suspend fun compute(
            request: CalcRequest,
            onEvent: (CalcEvent) -> Unit,
        ): CalcResponse {
            onEvent(CalcEvent.Preparing(request.id))
            onEvent(CalcEvent.Running(request.id))
            gate.await()
            return CalcResponse(id = request.id, ok = true)
        }

        fun release() {
            gate.complete(Unit)
        }
    }

    private class FakeOwner(private val vm: CalcViewModel) :
        ViewModelStoreOwner,
        HasDefaultViewModelProviderFactory {
        override val viewModelStore = ViewModelStore()
        override val defaultViewModelProviderFactory: ViewModelProvider.Factory =
            object : ViewModelProvider.Factory {
                @Suppress("UNCHECKED_CAST")
                override fun <T : ViewModel> create(modelClass: Class<T>): T = vm as T
            }
    }
}

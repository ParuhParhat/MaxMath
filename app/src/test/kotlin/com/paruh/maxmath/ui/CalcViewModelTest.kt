package com.paruh.maxmath.ui

import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.paruh.maxmath.engine.CalcRequest
import com.paruh.maxmath.engine.CalcResponse
import com.paruh.maxmath.engine.CalcResult
import com.paruh.maxmath.engine.CalcEvent
import com.paruh.maxmath.engine.EngineClient
import com.paruh.maxmath.engine.SimplifyTask
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class CalcViewModelTest {

    // viewModelScope 跑在 Dispatchers.Main 上，必须换成测试调度器，
    // 否则 advanceUntilIdle 推不动它。
    private val scheduler = StandardTestDispatcher()

    @Before
    fun setUp() {
        Dispatchers.setMain(scheduler)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    @Config(sdk = [34], qualifiers = "zh-rCN")
    fun nullMessageFallsBackToLocalizedChinese() {
        val vm = CalcViewModel(ApplicationProvider.getApplicationContext())
        vm.showError(null)
        assertTrue(vm.state.value.error!!.contains("输入无效"))
    }

    @Test
    @Config(sdk = [34], qualifiers = "en-rUS")
    fun nullMessageFallsBackToLocalizedEnglish() {
        val vm = CalcViewModel(ApplicationProvider.getApplicationContext())
        vm.showError(null)
        assertEquals("Invalid input", vm.state.value.error)
    }

    /**
     * 重算不清空上一次结果——旧实现直接赋值 CalcUiState(loading = true)，
     * 每点一次计算界面都要塌陷再展开。
     */
    @Test
    @Config(sdk = [34])
    fun computeKeepsPreviousResultWhileLoading() = runTest(scheduler) {
        val client = GatedEngineClient()
        val vm = CalcViewModel(ApplicationProvider.getApplicationContext(), client)
        val first = firstResultOf(vm, client)

        client.reopen()
        vm.compute(SimplifyTask(expression = "y+y"))
        advanceUntilIdle()

        assertTrue("应处于计算中", vm.state.value.loading)
        assertSame("重算期间旧结果必须保留", first, vm.state.value.response)
        assertNull("发起新计算时旧错误必须清掉", vm.state.value.error)
    }

    /** 取消撤销的是请求，不是界面：结果停留在取消前的样子。 */
    @Test
    @Config(sdk = [34])
    fun cancelRestoresPreviousResult() = runTest(scheduler) {
        val client = GatedEngineClient()
        val vm = CalcViewModel(ApplicationProvider.getApplicationContext(), client)
        val first = firstResultOf(vm, client)

        client.reopen()
        vm.compute(SimplifyTask(expression = "y+y"))
        advanceUntilIdle()
        vm.cancel()
        advanceUntilIdle()

        assertFalse(vm.state.value.loading)
        assertSame("取消后应回到取消前的结果", first, vm.state.value.response)
    }

    /**
     * 被取消的协程不能在稍后覆盖主线程刚写好的状态。
     * compute() 的完成赋值依赖这一点：协程恢复时会先抛 CancellationException。
     */
    @Test
    @Config(sdk = [34])
    fun cancelledRunDoesNotClobberState() = runTest(scheduler) {
        val client = GatedEngineClient()
        val vm = CalcViewModel(ApplicationProvider.getApplicationContext(), client)
        val first = firstResultOf(vm, client)

        client.reopen()
        vm.compute(SimplifyTask(expression = "y+y"))
        advanceUntilIdle()
        vm.cancel()
        // 取消之后才放行第二次计算：它的返回值必须被丢弃。
        client.release()
        advanceUntilIdle()

        assertFalse(vm.state.value.loading)
        assertSame("被取消的计算不得覆盖状态", first, vm.state.value.response)
    }

    /** 跑完一次计算并返回它的结果对象，供后续断言做引用比较。 */
    private fun TestScope.firstResultOf(
        vm: CalcViewModel,
        client: GatedEngineClient,
    ): CalcResponse {
        vm.compute(SimplifyTask(expression = "x+x"))
        advanceUntilIdle()
        client.release()
        advanceUntilIdle()
        return requireNotNull(vm.state.value.response) { "首次计算应产出结果" }
            .also { assertNotNull(it.result) }
    }

    /** 由测试决定何时返回的 EngineClient。 */
    private class GatedEngineClient : EngineClient(
        ApplicationProvider.getApplicationContext()
    ) {
        @Volatile
        private var gate = CompletableDeferred<Unit>()

        override suspend fun compute(
            request: CalcRequest,
            onEvent: (CalcEvent) -> Unit,
        ): CalcResponse {
            onEvent(CalcEvent.Preparing(request.id))
            onEvent(CalcEvent.Running(request.id))
            gate.await()
            return CalcResponse(
                id = request.id,
                ok = true,
                result = CalcResult(tex = "2x", plain = "2*x"),
            )
        }

        override suspend fun cancel(requestId: String): CalcEvent =
            CalcEvent.Done(requestId, CalcResponse(requestId, ok = false))

        /** 开一道新门闩，让下一次 compute 重新挂起。 */
        fun reopen() {
            gate = CompletableDeferred()
        }

        fun release() {
            gate.complete(Unit)
        }
    }
}

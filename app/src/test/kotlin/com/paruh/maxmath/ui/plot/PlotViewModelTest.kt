package com.paruh.maxmath.ui.plot

import com.paruh.maxmath.engine.CalcRequest
import com.paruh.maxmath.engine.CalcResponse
import com.paruh.maxmath.engine.PlotKind
import com.paruh.maxmath.engine.PlotTask
import com.paruh.maxmath.ui.plot.gl.PlotGlMesh
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.core.app.ApplicationProvider

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34])
class PlotViewModelTest {

    private val dispatcher = StandardTestDispatcher()

    @Before
    fun setUp() {
        Dispatchers.setMain(dispatcher)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun `2d regenerate success stores image annotations and ast`() = runTest(dispatcher) {
        val fake = FakeEngine()
        val vm = PlotViewModel(fake, ApplicationProvider.getApplicationContext(), dispatcher)
        vm.regenerate(plot2d)
        dispatcher.scheduler.advanceUntilIdle()

        val state = vm.state.value
        assertEquals("state=" + state, "/tmp/plot.png", state.imagePath)
        assertEquals(1, state.annotations?.zeros?.size)
        assertEquals(1, state.annotations?.extrema?.size)
        assertEquals(2, state.functionsAst?.size)
        assertNull(state.error)
    }

    @Test
    fun `2d regenerate failure surfaces error`() = runTest(dispatcher) {
        val fake = FakeEngine(error = "MAXIMA-DOWN")
        val vm = PlotViewModel(fake, ApplicationProvider.getApplicationContext(), dispatcher)
        vm.regenerate(plot2d)
        dispatcher.scheduler.advanceUntilIdle()

        assertEquals("MAXIMA-DOWN", vm.state.value.error)
        assertNull(vm.state.value.imagePath)
    }

    @Test
    fun `2d regenerate with malformed annotations still shows image`() = runTest(dispatcher) {
        val fake = FakeEngine(malformedExtra = true)
        val vm = PlotViewModel(fake, ApplicationProvider.getApplicationContext(), dispatcher)
        vm.regenerate(plot2d)
        dispatcher.scheduler.advanceUntilIdle()

        assertEquals("/tmp/plot.png", vm.state.value.imagePath)
        assertEquals(0, vm.state.value.annotations?.zeros?.size)
        assertEquals(0, vm.state.value.annotations?.extrema?.size)
        assertNull(vm.state.value.error)
    }

    @Test
    fun `3d regenerate builds gpu mesh without engine call`() = runTest(dispatcher) {
        val fake = FakeEngine()
        val vm = PlotViewModel(fake, ApplicationProvider.getApplicationContext(), dispatcher)
        vm.regenerate(
            plot2d.copy(
                kind = PlotKind.PLOT_3D,
                expression = "x^2-y^2",
                functions = emptyList(),
            ),
        )
        dispatcher.scheduler.advanceUntilIdle()

        assertEquals(0, fake.calls)
        assertNotNull(vm.state.value.glMesh)
        assertEquals(PlotRange(-2.0, 2.0, -2.0, 2.0), vm.state.value.glRange)
    }

    @Test
    fun `contour regenerate builds mesh with lines`() = runTest(dispatcher) {
        val fake = FakeEngine()
        val vm = PlotViewModel(fake, ApplicationProvider.getApplicationContext(), dispatcher)
        vm.regenerate(
            plot2d.copy(
                kind = PlotKind.CONTOUR,
                expression = "x^2+y^2",
                functions = emptyList(),
            ),
        )
        dispatcher.scheduler.advanceUntilIdle()

        assertTrue(vm.state.value.glMesh!!.contourLines.isNotEmpty())
    }

    @Test
    fun `resample rebuilds over the new range without touching the engine`() = runTest(dispatcher) {
        val fake = FakeEngine()
        val vm = PlotViewModel(fake, ApplicationProvider.getApplicationContext(), dispatcher)
        vm.regenerate(
            plot2d.copy(kind = PlotKind.CONTOUR, expression = "x^2+y^2", functions = emptyList()),
        )
        dispatcher.scheduler.advanceUntilIdle()
        val first = vm.state.value.glMesh!!
        // -2..2 上 x^2+y^2 最大 8
        assertEquals(8f, first.zMax, 0.05f)

        vm.resample(PlotRange(0.0, 1.0, 0.0, 1.0), PlotGlMesh.DEFAULT_GRID)
        dispatcher.scheduler.advanceUntilIdle()

        val state = vm.state.value
        assertEquals("重采样是纯本地计算，不该惊动引擎", 0, fake.calls)
        assertEquals(PlotRange(0.0, 1.0, 0.0, 1.0), state.glRange)
        assertEquals("视口也要跟着走，刻度是按它算的", PlotRange(0.0, 1.0, 0.0, 1.0), state.range)
        assertTrue("应当是一张新网格", state.glMesh !== first)
        // 0..1 上 x^2+y^2 最大 2：确实按新范围重新求值了，而不是把旧网格拉伸
        assertEquals(2f, state.glMesh!!.zMax, 0.05f)
        assertTrue(state.glMesh!!.contourLines.isNotEmpty())
    }

    @Test
    fun `resample at a denser grid keeps the range and adds detail`() = runTest(dispatcher) {
        val fake = FakeEngine()
        val vm = PlotViewModel(fake, ApplicationProvider.getApplicationContext(), dispatcher)
        vm.regenerate(
            plot2d.copy(kind = PlotKind.PLOT_3D, expression = "sin(x)*cos(y)", functions = emptyList()),
        )
        dispatcher.scheduler.advanceUntilIdle()
        val coarse = vm.state.value.glMesh!!

        val range = vm.state.value.glRange!!
        vm.resample(range, PlotGlMesh.MAX_GRID)
        dispatcher.scheduler.advanceUntilIdle()

        val fine = vm.state.value.glMesh!!
        assertEquals("加密不改范围", range, vm.state.value.glRange)
        assertTrue("顶点应当变多", fine.positions.size > coarse.positions.size)
    }

    /**
     * 重采样与完整重绘各有各的 Job。合用一个的话，手势会取消掉正在跑的重绘，
     * 而重采样这条路径从不置 loading——进度条就再也收不回去了。
     */
    @Test
    fun `resample is dropped while a full redraw is in flight`() = runTest(dispatcher) {
        val fake = FakeEngine()
        val vm = PlotViewModel(fake, ApplicationProvider.getApplicationContext(), dispatcher)
        val contour = plot2d.copy(
            kind = PlotKind.CONTOUR,
            expression = "x^2+y^2",
            functions = emptyList(),
        )
        vm.regenerate(contour)
        dispatcher.scheduler.advanceUntilIdle()

        // 用户改了范围又点「绘图」，协程还没跑；此刻拖动屏幕上那张旧图。
        vm.regenerate(contour.copy(xMin = "-3", xMax = "3", yMin = "-3", yMax = "3"))
        assertTrue("重绘尚未完成，应当在 loading", vm.state.value.loading)
        vm.resample(PlotRange(0.0, 1.0, 0.0, 1.0), PlotGlMesh.DEFAULT_GRID)
        dispatcher.scheduler.advanceUntilIdle()

        assertFalse("进度条必须收掉", vm.state.value.loading)
        assertEquals(
            "用户敲进输入框的范围比手势反推的更权威",
            PlotRange(-3.0, 3.0, -3.0, 3.0),
            vm.state.value.glRange,
        )
        // -3..3 上 x^2+y^2 最大 18；若被重采样覆盖成 0..1 只会是 2。
        assertEquals(18f, vm.state.value.glMesh!!.zMax, 0.2f)
    }

    @Test
    fun `a new full redraw cancels a pending resample`() = runTest(dispatcher) {
        val fake = FakeEngine()
        val vm = PlotViewModel(fake, ApplicationProvider.getApplicationContext(), dispatcher)
        val contour = plot2d.copy(
            kind = PlotKind.CONTOUR,
            expression = "x^2+y^2",
            functions = emptyList(),
        )
        vm.regenerate(contour)
        dispatcher.scheduler.advanceUntilIdle()

        vm.resample(PlotRange(0.0, 1.0, 0.0, 1.0), PlotGlMesh.DEFAULT_GRID)
        vm.regenerate(contour.copy(xMin = "-3", xMax = "3", yMin = "-3", yMax = "3"))
        dispatcher.scheduler.advanceUntilIdle()

        assertFalse(vm.state.value.loading)
        assertEquals(PlotRange(-3.0, 3.0, -3.0, 3.0), vm.state.value.glRange)
    }

    @Test
    fun `resample before any gl plot does nothing`() = runTest(dispatcher) {
        val fake = FakeEngine()
        val vm = PlotViewModel(fake, ApplicationProvider.getApplicationContext(), dispatcher)
        vm.resample(PlotRange(0.0, 1.0, 0.0, 1.0), PlotGlMesh.DEFAULT_GRID)
        dispatcher.scheduler.advanceUntilIdle()

        assertNull(vm.state.value.glMesh)
        assertNull(vm.state.value.glRange)
    }

    @Test
    fun `3d regenerate with reversed range fails`() = runTest(dispatcher) {
        val fake = FakeEngine()
        val vm = PlotViewModel(fake, ApplicationProvider.getApplicationContext(), dispatcher)
        vm.regenerate(
            PlotTask(
                kind = PlotKind.PLOT_3D,
                expression = "x^2",
                xMin = "3",
                xMax = "-3",
                yMin = "-2",
                yMax = "2",
            ),
        )
        dispatcher.scheduler.advanceUntilIdle()

        assertNotNull(vm.state.value.error)
        assertNull(vm.state.value.glMesh)
    }

    private val plot2d = PlotTask(
        kind = PlotKind.PLOT_2D,
        functions = listOf("x^2", "sin(x)"),
        xMin = "-2",
        xMax = "2",
        yMin = "-2",
        yMax = "2",
    )

    private class FakeEngine(
        private val error: String? = null,
        private val malformedExtra: Boolean = false,
    ) : PlotEngine {
        var calls = 0

        override suspend fun compute(request: CalcRequest): CalcResponse {
            calls++
            return if (error != null) {
                CalcResponse(id = request.id, ok = false, error = error)
            } else {
                CalcResponse(
                    id = request.id,
                    ok = true,
                    result = com.paruh.maxmath.engine.CalcResult(
                        imagePath = "/tmp/plot.png",
                        extra = if (malformedExtra) {
                            JSONObject().apply {
                                put("zeros", JSONArray().put(JSONObject().put("bad", 1)))
                                put("extrema", "not-an-array")
                            }
                        } else {
                            JSONObject().apply {
                                put(
                                    "zeros",
                                    JSONArray().put(JSONArray().put(0.0).put(0.0)),
                                )
                                put(
                                    "extrema",
                                    JSONArray().put(JSONArray().put(1.0).put(2.0)),
                                )
                            }
                        },
                    ),
                )
            }
        }
    }
}

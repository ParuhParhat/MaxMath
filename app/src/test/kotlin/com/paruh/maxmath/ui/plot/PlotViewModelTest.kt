package com.paruh.maxmath.ui.plot

import com.paruh.maxmath.engine.CalcRequest
import com.paruh.maxmath.engine.CalcResponse
import com.paruh.maxmath.engine.PlotKind
import com.paruh.maxmath.engine.PlotTask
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

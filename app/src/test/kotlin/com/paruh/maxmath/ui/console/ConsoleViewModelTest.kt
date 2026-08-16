package com.paruh.maxmath.ui.console

import com.paruh.maxmath.engine.OctaveEvent
import com.paruh.maxmath.engine.OctaveFailure
import com.paruh.maxmath.engine.OctaveFailureCode
import com.paruh.maxmath.engine.OctaveFailureStage
import com.paruh.maxmath.engine.OctaveGateway
import com.paruh.maxmath.engine.OctaveRequest
import com.paruh.maxmath.engine.OctaveResponse
import com.paruh.maxmath.engine.OctaveVariable
import java.util.ArrayDeque
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ConsoleViewModelTest {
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
    fun startingAndRunningAreExplicitRequestScopedStates() = runTest(dispatcher) {
        val gateway = FakeGateway()
        val vm = viewModel(gateway, "request-1")

        vm.submit("1 + 1")
        assertEquals(ConsoleActivity.Starting("request-1"), vm.state.value.activity)
        runCurrent()
        gateway.pending.single().emit(OctaveEvent.Started("request-1"))

        assertEquals(ConsoleActivity.Running("request-1"), vm.state.value.activity)
    }

    @Test
    fun cancellationHandshakeBlocksNewRequestsAndFiltersLateOutput() = runTest(dispatcher) {
        val gateway = FakeGateway()
        val ids = ArrayDeque(listOf("old", "new"))
        val vm = ConsoleViewModel(gateway) { ids.removeFirst() }
        vm.submit("pause(30)")
        runCurrent()
        val old = gateway.pending.single()
        old.emit(OctaveEvent.Started("old"))

        vm.cancel()
        runCurrent()
        assertEquals(ConsoleActivity.Cancelling("old"), vm.state.value.activity)
        vm.submit("2 + 2")
        assertEquals(1, gateway.pending.size)

        gateway.cancelGate.complete(
            OctaveEvent.Done("old", OctaveResponse("old", true, "")),
        )
        runCurrent()
        assertEquals(ConsoleActivity.Idle, vm.state.value.activity)

        vm.submit("2 + 2")
        runCurrent()
        assertEquals(2, gateway.pending.size)
        old.emit(OctaveEvent.Output("old", "stale"))
        assertFalse(vm.state.value.lines.any { it.text == "stale" })
    }

    @Test
    fun failedCancellationDoesNotUnlockUntilOriginalRequestTerminates() = runTest(dispatcher) {
        val gateway = FakeGateway()
        val vm = viewModel(gateway, "slow")
        vm.submit("pause(300)")
        runCurrent()
        val pending = gateway.pending.single()
        pending.emit(OctaveEvent.Started("slow"))

        vm.cancel()
        runCurrent()
        gateway.cancelGate.complete(
            OctaveEvent.Failure(
                "slow",
                OctaveFailure(
                    OctaveFailureCode.CLIENT_DEADLINE,
                    OctaveFailureStage.CANCELLATION,
                    "cancel deadline",
                ),
            ),
        )
        runCurrent()

        assertEquals(ConsoleActivity.Running("slow"), vm.state.value.activity)
        vm.submit("must not start")
        assertEquals(1, gateway.pending.size)

        pending.complete(OctaveResponse("slow", true, "", workspace = emptyList()))
        runCurrent()
        assertEquals(ConsoleActivity.Idle, vm.state.value.activity)
    }

    @Test
    fun runDeadlineWaitsForTerminationConfirmationBeforeUnlocking() = runTest(dispatcher) {
        val gateway = FakeGateway()
        val vm = viewModel(gateway, "deadline")
        vm.submit("pause(300)")
        runCurrent()
        gateway.pending.single().complete(
            OctaveResponse.failed(
                "deadline",
                OctaveFailure(
                    OctaveFailureCode.CLIENT_DEADLINE,
                    OctaveFailureStage.RESPONSE,
                    "deadline",
                ),
            ),
        )
        runCurrent()

        assertEquals(ConsoleActivity.Cancelling("deadline"), vm.state.value.activity)
        vm.submit("must wait")
        assertEquals(1, gateway.pending.size)

        gateway.cancelGate.complete(
            OctaveEvent.Done("deadline", OctaveResponse("deadline", true, "")),
        )
        runCurrent()
        assertEquals(ConsoleActivity.Idle, vm.state.value.activity)
        assertEquals(OctaveFailureCode.CLIENT_DEADLINE, vm.state.value.failure?.code)
    }

    @Test
    fun runDeadlineCannotLeaveTheUiPermanentlyRunningWhenCancelTransportFails() =
        runTest(dispatcher) {
            val gateway = FakeGateway()
            val vm = viewModel(gateway, "deadline-fallback")
            vm.submit("pause(300)")
            runCurrent()
            gateway.pending.single().complete(
                OctaveResponse.failed(
                    "deadline-fallback",
                    OctaveFailure(
                        OctaveFailureCode.CLIENT_DEADLINE,
                        OctaveFailureStage.RESPONSE,
                        "deadline",
                    ),
                ),
            )
            runCurrent()
            gateway.cancelGate.complete(
                OctaveEvent.Failure(
                    "deadline-fallback",
                    OctaveFailure(
                        OctaveFailureCode.CLIENT_DEADLINE,
                        OctaveFailureStage.CANCELLATION,
                        "cancel transport unavailable",
                    ),
                ),
            )

            advanceTimeBy(2_000L)
            runCurrent()

            assertEquals(ConsoleActivity.Idle, vm.state.value.activity)
            assertEquals(OctaveFailureCode.CLIENT_DEADLINE, vm.state.value.failure?.code)
        }

    @Test
    fun workspaceArrivesWithMainResponseWithoutASecondWhosRequest() = runTest(dispatcher) {
        val gateway = FakeGateway()
        val vm = viewModel(gateway, "workspace")
        vm.submit("A = eye(2)")
        runCurrent()
        gateway.pending.single().complete(
            OctaveResponse(
                id = "workspace",
                ok = true,
                output = "",
                workspace = listOf(
                    OctaveVariable("A", "double", intArrayOf(2, 2), 32, false, false, false),
                ),
            ),
        )
        runCurrent()

        assertEquals(ConsoleActivity.Idle, vm.state.value.activity)
        assertEquals("A", vm.state.value.workspace.single().name)
        assertEquals("No follow-up whos request is allowed", 1, gateway.pending.size)
    }

    @Test
    fun workspaceFromAnErroredCommandFrameIsStillApplied() = runTest(dispatcher) {
        val gateway = FakeGateway()
        val vm = viewModel(gateway, "partial")
        vm.submit("A = 1; error('boom')")
        runCurrent()
        gateway.pending.single().complete(
            OctaveResponse(
                id = "partial",
                ok = false,
                output = "",
                workspace = listOf(
                    OctaveVariable("A", "double", intArrayOf(1, 1), 8, false, false, false),
                ),
                failure = OctaveFailure(
                    OctaveFailureCode.EXECUTION_FAILED,
                    OctaveFailureStage.EXECUTION,
                    "boom",
                ),
            ),
        )
        runCurrent()

        assertEquals("A", vm.state.value.workspace.single().name)
        assertEquals(OctaveFailureCode.EXECUTION_FAILED, vm.state.value.failure?.code)
    }

    @Test
    fun openingWorkspaceVariableStartsAQuietDetailPreview() = runTest(dispatcher) {
        val gateway = FakeGateway()
        val ids = ArrayDeque(listOf("seed", "preview"))
        val vm = ConsoleViewModel(gateway) { ids.removeFirst() }
        vm.submit("A = eye(2)")
        runCurrent()
        gateway.pending.single().complete(
            OctaveResponse(
                "seed",
                true,
                "",
                workspace = listOf(
                    OctaveVariable("A", "double", intArrayOf(2, 2), 32, false, false, false),
                ),
            ),
        )
        runCurrent()

        vm.openVariable("A")
        runCurrent()

        assertEquals("A", vm.state.value.selectedVariableName)
        assertEquals(2, gateway.pending.size)
        assertTrue(gateway.pending.last().request.task is com.paruh.maxmath.engine.OctavePreviewTask)
        assertFalse(vm.state.value.lines.any { it.text == ">> A" })
    }

    @Test
    fun requestIdMismatchAndDuplicateTerminalEventsCannotClobberState() = runTest(dispatcher) {
        val gateway = FakeGateway()
        val vm = viewModel(gateway, "current")
        vm.submit("1")
        runCurrent()
        val pending = gateway.pending.single()

        pending.emit(OctaveEvent.Output("different", "wrong"))
        pending.emit(OctaveEvent.Started("different"))
        pending.complete(OctaveResponse("current", true, "ok"))
        runCurrent()
        pending.emit(
            OctaveEvent.Failure(
                "current",
                OctaveFailure(
                    OctaveFailureCode.PROTOCOL_ERROR,
                    OctaveFailureStage.RESPONSE,
                    "duplicate",
                ),
            ),
        )

        assertEquals(ConsoleActivity.Idle, vm.state.value.activity)
        assertFalse(vm.state.value.lines.any { it.text == "wrong" })
        assertFalse(vm.state.value.lines.any { it.text == "duplicate" })
    }

    @Test
    fun structuredFailureSurvivesForExpandableDiagnostics() = runTest(dispatcher) {
        val gateway = FakeGateway()
        val vm = viewModel(gateway, "failure")
        vm.submit("bad()")
        runCurrent()
        val failure = OctaveFailure(
            OctaveFailureCode.PROCESS_EXITED,
            OctaveFailureStage.EXECUTION,
            "Octave exited",
            details = "loader error",
            exitCode = 127,
        )
        gateway.pending.single().complete(OctaveResponse.failed("failure", failure))
        runCurrent()

        assertEquals(failure, vm.state.value.failure)
        assertTrue(vm.state.value.failure!!.diagnosticText().contains("exitCode=127"))
    }

    private fun viewModel(gateway: FakeGateway, id: String) = ConsoleViewModel(gateway) { id }

    private class FakeGateway : OctaveGateway {
        val pending = mutableListOf<Pending>()
        var cancelGate = CompletableDeferred<OctaveEvent>()

        override suspend fun run(
            request: OctaveRequest,
            onEvent: (OctaveEvent) -> Unit,
        ): OctaveResponse {
            val call = Pending(request, onEvent)
            pending += call
            return call.response.await()
        }

        override suspend fun cancel(requestId: String): OctaveEvent = cancelGate.await()
    }

    private class Pending(
        val request: OctaveRequest,
        private val onEvent: (OctaveEvent) -> Unit,
    ) {
        val response = CompletableDeferred<OctaveResponse>()
        fun emit(event: OctaveEvent) = onEvent(event)
        fun complete(value: OctaveResponse) = response.complete(value)
    }
}

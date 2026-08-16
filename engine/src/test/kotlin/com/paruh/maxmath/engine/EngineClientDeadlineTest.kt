package com.paruh.maxmath.engine

import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class EngineClientDeadlineTest {

    @Test
    fun transportWhichNeverSendsATerminalCannotLeaveTheClientComputingForever() = runBlocking {
        val cancelled = AtomicBoolean(false)
        val transport = object : EngineTransport {
            override suspend fun execute(
                request: CalcRequest,
                onEvent: (CalcEvent) -> Unit,
            ): CalcResponse {
                onEvent(CalcEvent.Preparing(request.id))
                awaitCancellation()
            }

            override suspend fun cancel(requestId: String): CalcEvent {
                cancelled.set(true)
                return CalcEvent.Done(requestId, CalcResponse(requestId, ok = false))
            }
        }
        val client = EngineClient(
            transport = transport,
            prepareTimeoutMs = 50,
            executionTimeoutMs = 50,
        )

        val response = client.compute(CalcRequest("deadline", SimplifyTask("x+x"))) { }

        assertEquals(CalcFailureCode.PREPARATION_TIMEOUT, response.failure?.code)
        assertTrue("deadline must actively cancel the orphan request", cancelled.get())
    }

    @Test
    fun runningRequestWhichLosesItsTerminalEndsAtTheExecutionDeadline() = runBlocking {
        val cancelled = AtomicBoolean(false)
        val transport = object : EngineTransport {
            override suspend fun execute(
                request: CalcRequest,
                onEvent: (CalcEvent) -> Unit,
            ): CalcResponse {
                onEvent(CalcEvent.Preparing(request.id))
                onEvent(CalcEvent.Running(request.id))
                awaitCancellation()
            }

            override suspend fun cancel(requestId: String): CalcEvent {
                cancelled.set(true)
                return CalcEvent.Done(requestId, CalcResponse(requestId, ok = false))
            }
        }
        val client = EngineClient(transport, prepareTimeoutMs = 50, executionTimeoutMs = 50)

        val response = client.compute(CalcRequest("execution-deadline", SimplifyTask("x+x"))) { }

        assertEquals(CalcFailureCode.EXECUTION_TIMEOUT, response.failure?.code)
        assertTrue(cancelled.get())
    }

    @Test
    fun serviceDisconnectIsReturnedAsTheSingleTerminalFailure() = runBlocking {
        val events = mutableListOf<CalcEvent>()
        val transport = object : EngineTransport {
            override suspend fun execute(
                request: CalcRequest,
                onEvent: (CalcEvent) -> Unit,
            ): CalcResponse {
                onEvent(CalcEvent.Preparing(request.id))
                return CalcResponse.failed(
                    request.id,
                    CalcFailure(
                        CalcFailureCode.SERVICE_DISCONNECTED,
                        CalcFailureStage.RESPONSE,
                        "Maxima 服务已断开",
                    ),
                )
            }

            override suspend fun cancel(requestId: String): CalcEvent =
                error("completed requests must not be cancelled")
        }
        val client = EngineClient(transport, prepareTimeoutMs = 100, executionTimeoutMs = 100)

        val response = client.compute(CalcRequest("disconnect", SimplifyTask("x")), events::add)

        assertEquals(CalcFailureCode.SERVICE_DISCONNECTED, response.failure?.code)
        assertEquals(1, events.filterIsInstance<CalcEvent.Preparing>().size)
    }

    @Test
    fun coroutineCancellationCancelsTheMatchingRemoteRequestExactlyOnce() = runBlocking {
        val started = CompletableDeferred<Unit>()
        val cancelCalls = AtomicInteger()
        val transport = object : EngineTransport {
            override suspend fun execute(
                request: CalcRequest,
                onEvent: (CalcEvent) -> Unit,
            ): CalcResponse {
                onEvent(CalcEvent.Running(request.id))
                started.complete(Unit)
                awaitCancellation()
            }

            override suspend fun cancel(requestId: String): CalcEvent {
                cancelCalls.incrementAndGet()
                return CalcEvent.Done(requestId, CalcResponse(requestId, ok = false))
            }
        }
        val client = EngineClient(transport, prepareTimeoutMs = 1_000, executionTimeoutMs = 1_000)
        val request = CalcRequest("cancel-one", SimplifyTask("x"))
        val job = async { client.compute(request) { } }
        started.await()

        job.cancelAndJoin()

        assertEquals(1, cancelCalls.get())
    }
}

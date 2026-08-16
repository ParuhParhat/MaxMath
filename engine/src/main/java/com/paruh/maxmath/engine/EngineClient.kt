package com.paruh.maxmath.engine

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.Message
import android.os.Messenger
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.resume
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.supervisorScope
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

internal interface EngineTransport {
    suspend fun execute(request: CalcRequest, onEvent: (CalcEvent) -> Unit): CalcResponse
    suspend fun cancel(requestId: String): CalcEvent
    fun forceStop() = Unit
}

internal object CalcIpc {
    const val ACTION = "action"
    const val ACTION_RUN = "run"
    const val ACTION_CANCEL = "cancel"
    const val JSON = "json"
    const val REQUEST_ID = "requestId"
}

/**
 * Request-scoped Maxima client. All operations use :engine and have independent preparation and
 * execution deadlines, so a lost Binder terminal can never strand the UI.
 */
open class EngineClient internal constructor(
    private val transport: EngineTransport,
    private val prepareTimeoutMs: Long,
    private val executionTimeoutMs: Long,
) {
    constructor(context: Context) : this(
        MessengerEngineTransport(context.applicationContext),
        PREPARE_TIMEOUT_MS,
        EXECUTION_TIMEOUT_MS,
    )

    init {
        require(prepareTimeoutMs > 0)
        require(executionTimeoutMs > 0)
    }

    open suspend fun compute(request: CalcRequest): CalcResponse = compute(request) { }

    open suspend fun compute(
        request: CalcRequest,
        onEvent: (CalcEvent) -> Unit,
    ): CalcResponse = supervisorScope {
        val running = CompletableDeferred<Unit>()
        val execution = async {
            transport.execute(request) { event ->
                if (event is CalcEvent.Running) running.complete(Unit)
                runCatching { onEvent(event) }
            }
        }
        try {
            val prepared = withTimeoutOrNull(prepareTimeoutMs) {
                select<PrepareOutcome> {
                    execution.onAwait { PrepareOutcome.Completed(it) }
                    running.onAwait { PrepareOutcome.Running }
                }
            }
            when (prepared) {
                is PrepareOutcome.Completed -> prepared.response
                PrepareOutcome.Running -> withTimeoutOrNull(executionTimeoutMs) {
                    execution.await()
                } ?: timeout(request, execution, preparing = false)
                null -> timeout(request, execution, preparing = true)
            }
        } catch (cancelled: CancellationException) {
            withContext(NonCancellable) {
                withTimeoutOrNull(CANCEL_TIMEOUT_MS) { transport.cancel(request.id) }
            }
            throw cancelled
        } catch (error: Exception) {
            CalcResponse.failed(
                request.id,
                CalcFailure(
                    CalcFailureCode.UNKNOWN,
                    CalcFailureStage.RESPONSE,
                    "计算请求失败",
                    error.stackTraceToString().take(MAX_DETAILS),
                ),
            )
        }
    }

    open suspend fun cancel(requestId: String): CalcEvent =
        withTimeoutOrNull(CANCEL_TIMEOUT_MS) { transport.cancel(requestId) }
            ?: CalcEvent.Failure(
                requestId,
                CalcFailure(
                    CalcFailureCode.SERVICE_DISCONNECTED,
                    CalcFailureStage.CANCELLATION,
                    "取消请求未得到引擎确认",
                ),
            )

    private suspend fun timeout(
        request: CalcRequest,
        execution: kotlinx.coroutines.Deferred<CalcResponse>,
        preparing: Boolean,
    ): CalcResponse {
        execution.cancelAndJoin()
        withContext(NonCancellable) {
            withTimeoutOrNull(CANCEL_TIMEOUT_MS) { transport.cancel(request.id) }
            transport.forceStop()
        }
        return CalcResponse.failed(
            request.id,
            CalcFailure(
                if (preparing) {
                    CalcFailureCode.PREPARATION_TIMEOUT
                } else {
                    CalcFailureCode.EXECUTION_TIMEOUT
                },
                if (preparing) CalcFailureStage.PREPARATION else CalcFailureStage.EXECUTION,
                if (preparing) {
                    "Maxima 引擎准备超时"
                } else {
                    "Maxima 计算超时"
                },
                "limitMs=${if (preparing) prepareTimeoutMs else executionTimeoutMs}",
            ),
        )
    }

    private sealed interface PrepareOutcome {
        data class Completed(val response: CalcResponse) : PrepareOutcome
        data object Running : PrepareOutcome
    }

    private companion object {
        const val PREPARE_TIMEOUT_MS = 90_000L
        const val EXECUTION_TIMEOUT_MS = 130_000L
        const val CANCEL_TIMEOUT_MS = 5_000L
        const val MAX_DETAILS = 16 * 1024
    }
}

/** Android Messenger adapter. Binder failures become terminal values instead of disappearing. */
private class MessengerEngineTransport(private val context: Context) : EngineTransport {

    override suspend fun execute(
        request: CalcRequest,
        onEvent: (CalcEvent) -> Unit,
    ): CalcResponse = exchange(
        action = CalcIpc.ACTION_RUN,
        requestId = request.id,
        requestJson = request.toJson(),
        onEvent = onEvent,
    ).let { event ->
        when (event) {
            is CalcEvent.Done -> event.response
            is CalcEvent.Failure -> CalcResponse.failed(request.id, event.failure)
            is CalcEvent.Preparing,
            is CalcEvent.Running,
            -> CalcResponse.failed(
                request.id,
                CalcFailure(
                    CalcFailureCode.PROTOCOL_ERROR,
                    CalcFailureStage.RESPONSE,
                    "Maxima 服务缺少终态",
                ),
            )
        }
    }

    override suspend fun cancel(requestId: String): CalcEvent = exchange(
        action = CalcIpc.ACTION_CANCEL,
        requestId = requestId,
        requestJson = null,
        onEvent = {},
    )

    override fun forceStop() {
        runCatching { context.stopService(Intent(context, EngineService::class.java)) }
    }

    private suspend fun exchange(
        action: String,
        requestId: String,
        requestJson: String?,
        onEvent: (CalcEvent) -> Unit,
    ): CalcEvent = suspendCancellableCoroutine { continuation ->
        val terminal = AtomicBoolean(false)
        val bound = AtomicBoolean(false)
        var connection: ServiceConnection? = null

        fun cleanup() {
            val current = connection
            connection = null
            if (current != null && bound.compareAndSet(true, false)) {
                runCatching { context.unbindService(current) }
            }
        }

        fun finish(event: CalcEvent) {
            if (!terminal.compareAndSet(false, true)) return
            if (continuation.isActive) continuation.resume(event)
            cleanup()
        }

        fun failure(code: CalcFailureCode, stage: CalcFailureStage, message: String, details: String? = null) {
            finish(CalcEvent.Failure(requestId, CalcFailure(code, stage, message, details)))
        }

        val reply = Messenger(Handler(Looper.getMainLooper()) { message ->
            val raw = message.data.getString(CalcIpc.JSON)
            val event = runCatching {
                requireNotNull(raw) { "Missing Maxima event payload" }
                CalcEvent.fromJson(raw).also {
                    require(it.requestId == requestId) { "Maxima event request ID mismatch" }
                }
            }.getOrElse { error ->
                failure(
                    CalcFailureCode.PROTOCOL_ERROR,
                    CalcFailureStage.RESPONSE,
                    "Maxima 服务返回了无效响应",
                    error.message,
                )
                return@Handler true
            }
            when (event) {
                is CalcEvent.Preparing,
                is CalcEvent.Running,
                -> if (!terminal.get()) runCatching { onEvent(event) }
                is CalcEvent.Done,
                is CalcEvent.Failure,
                -> finish(event)
            }
            true
        })

        connection = object : ServiceConnection {
            override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
                if (binder == null) {
                    failure(
                        CalcFailureCode.NULL_BINDER,
                        CalcFailureStage.BIND,
                        "Maxima 服务返回了空 Binder",
                    )
                    return
                }
                val message = Message.obtain().apply {
                    data = Bundle().apply {
                        putString(CalcIpc.ACTION, action)
                        putString(CalcIpc.REQUEST_ID, requestId)
                        requestJson?.let { putString(CalcIpc.JSON, it) }
                    }
                    replyTo = reply
                }
                runCatching { Messenger(binder).send(message) }
                    .onFailure { error ->
                        failure(
                            CalcFailureCode.IPC_ERROR,
                            CalcFailureStage.BIND,
                            "无法向 Maxima 服务发送请求",
                            error.message,
                        )
                    }
            }

            override fun onServiceDisconnected(name: ComponentName?) {
                failure(
                    CalcFailureCode.SERVICE_DISCONNECTED,
                    CalcFailureStage.RESPONSE,
                    "Maxima 服务已断开",
                )
            }

            override fun onBindingDied(name: ComponentName?) {
                failure(
                    CalcFailureCode.SERVICE_DISCONNECTED,
                    CalcFailureStage.BIND,
                    "Maxima 服务绑定已失效",
                )
            }

            override fun onNullBinding(name: ComponentName?) {
                failure(
                    CalcFailureCode.NULL_BINDER,
                    CalcFailureStage.BIND,
                    "Maxima 服务不可绑定",
                )
            }
        }

        continuation.invokeOnCancellation {
            terminal.compareAndSet(false, true)
            cleanup()
        }

        val accepted = runCatching {
            context.bindService(
                Intent(context, EngineService::class.java),
                requireNotNull(connection),
                Context.BIND_AUTO_CREATE,
            )
        }.getOrElse { error ->
            failure(
                CalcFailureCode.BIND_FAILED,
                CalcFailureStage.BIND,
                "无法绑定 Maxima 服务",
                error.message,
            )
            false
        }
        if (accepted) {
            bound.set(true)
            if (terminal.get()) cleanup()
        } else if (!terminal.get()) {
            failure(
                CalcFailureCode.BIND_FAILED,
                CalcFailureStage.BIND,
                "无法绑定 Maxima 服务",
            )
        }
    }
}

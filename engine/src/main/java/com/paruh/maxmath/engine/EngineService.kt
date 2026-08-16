package com.paruh.maxmath.engine

import android.app.Service
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.Looper
import android.os.Message
import android.os.Messenger

/** Single-flight Maxima service with request-scoped phases, cancellation and terminal delivery. */
class EngineService : Service() {
    private lateinit var workerThread: HandlerThread
    private lateinit var worker: Handler
    private var messenger: Messenger? = null
    private val lifecycleLock = Any()
    private var activeRequestId: String? = null
    private var cancellingRequestId: String? = null
    private var cancelledRequestId: String? = null
    @Volatile private var stopping = false

    private val idleStop = Runnable {
        val stop = synchronized(lifecycleLock) {
            if (activeRequestId == null && !stopping) {
                stopping = true
                true
            } else {
                false
            }
        }
        if (stop) {
            MaximaEngine.stop()
            stopSelf()
        }
    }

    override fun onCreate() {
        super.onCreate()
        workerThread = HandlerThread("maxima-engine").apply { start() }
        worker = Handler(workerThread.looper)
        messenger = Messenger(Handler(Looper.getMainLooper()) { message ->
            handleIncoming(message)
        })
        runCatching { startService(Intent(this, EngineService::class.java)) }
        restartIdleTimer()
    }

    override fun onBind(intent: Intent?): IBinder? = messenger?.binder
    override fun onUnbind(intent: Intent?): Boolean = true

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_CANCEL) {
            intent.getStringExtra(CalcIpc.REQUEST_ID)?.takeIf(::validRequestId)?.let(::beginCancellation)
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        synchronized(lifecycleLock) { stopping = true }
        worker.removeCallbacks(idleStop)
        activeRequestId?.let(::beginCancellation)
        workerThread.quitSafely()
        messenger = null
        super.onDestroy()
        // :engine is a dedicated process. A client deadline must terminate installation/startup
        // work as well as nativeRun; stopping only the Service leaves its HandlerThread alive.
        // The Maxima child has PR_SET_PDEATHSIG, so it cannot become an orphan.
        android.os.Process.killProcess(android.os.Process.myPid())
    }

    private fun handleIncoming(message: Message): Boolean {
        when (message.data.getString(CalcIpc.ACTION)) {
            CalcIpc.ACTION_RUN -> enqueueRun(message.data, message.replyTo)
            CalcIpc.ACTION_CANCEL -> handleCancel(message.data, message.replyTo)
        }
        return true
    }

    private fun enqueueRun(bundle: Bundle, reply: Messenger?) {
        val raw = bundle.getString(CalcIpc.JSON)
        val request = runCatching {
            requireNotNull(raw) { "Missing calculation request" }
            CalcRequest.fromJson(raw).also { require(validRequestId(it.id)) }
        }.getOrElse { error ->
            sendFailure(
                reply,
                bundle.getString(CalcIpc.REQUEST_ID).orEmpty().ifBlank { "invalid-request" },
                CalcFailureCode.INVALID_REQUEST,
                CalcFailureStage.REQUEST,
                "计算请求无效",
                error.message,
            )
            return
        }
        val accepted = synchronized(lifecycleLock) {
            if (stopping || activeRequestId != null) {
                false
            } else {
                activeRequestId = request.id
                cancellingRequestId = null
                cancelledRequestId = null
                worker.removeCallbacks(idleStop)
                true
            }
        }
        if (!accepted) {
            sendFailure(
                reply,
                request.id,
                CalcFailureCode.INVALID_REQUEST,
                CalcFailureStage.REQUEST,
                if (stopping) "Maxima 服务正在重启" else "Maxima 正在执行另一个请求",
                "activeRequestId=$activeRequestId",
            )
            return
        }
        worker.post {
            try {
                runRequest(request, reply)
            } finally {
                synchronized(lifecycleLock) {
                    if (activeRequestId == request.id) activeRequestId = null
                    if (cancellingRequestId == request.id) cancellingRequestId = null
                    if (cancelledRequestId == request.id) cancelledRequestId = null
                }
                restartIdleTimer()
            }
        }
    }

    private fun runRequest(request: CalcRequest, reply: Messenger?) {
        if (!sendEvent(reply, CalcEvent.Preparing(request.id))) {
            beginCancellation(request.id)
            return
        }
        val initError = runCatching { MaximaEngine.init(applicationContext) }
            .getOrElse { error -> "Maxima 初始化异常：${error.message}" }
        if (initError != null) {
            sendFailure(
                reply,
                request.id,
                CalcFailureCode.INSTALL_FAILED,
                CalcFailureStage.PREPARATION,
                "Maxima 引擎准备失败",
                initError,
            )
            return
        }
        if (isCancelled(request.id)) {
            sendFailure(
                reply,
                request.id,
                CalcFailureCode.CANCELLED,
                CalcFailureStage.CANCELLATION,
                "计算已取消",
            )
            return
        }
        if (!sendEvent(reply, CalcEvent.Running(request.id))) {
            beginCancellation(request.id)
            return
        }
        val response = runCatching { MaximaEngine.run(request) }
            .getOrElse { error ->
                CalcResponse.failed(
                    request.id,
                    CalcFailure(
                        CalcFailureCode.EXECUTION_FAILED,
                        CalcFailureStage.EXECUTION,
                        "Maxima 计算失败",
                        error.stackTraceToString().take(MAX_DETAILS),
                    ),
                )
            }
            .let { value ->
                if (!value.ok && value.failure == null) {
                    value.copy(
                        failure = CalcFailure(
                            if (value.error?.contains("超时") == true) {
                                CalcFailureCode.EXECUTION_TIMEOUT
                            } else {
                                CalcFailureCode.EXECUTION_FAILED
                            },
                            CalcFailureStage.EXECUTION,
                            value.error ?: "Maxima 计算失败",
                        ),
                    )
                } else {
                    value
                }
            }
        sendEvent(reply, CalcEvent.Done(request.id, response.copy(id = request.id)))
    }

    private fun handleCancel(bundle: Bundle, reply: Messenger?) {
        val requestId = bundle.getString(CalcIpc.REQUEST_ID).orEmpty()
        if (!validRequestId(requestId)) {
            sendFailure(
                reply,
                "invalid-request",
                CalcFailureCode.INVALID_REQUEST,
                CalcFailureStage.CANCELLATION,
                "取消请求缺少有效 ID",
            )
            return
        }
        if (!beginCancellation(requestId)) {
            sendFailure(
                reply,
                requestId,
                CalcFailureCode.CANCEL_NOT_ACTIVE,
                CalcFailureStage.CANCELLATION,
                "该计算已不再运行",
            )
            return
        }
        // The acknowledgement runs after the worker exits nativeRun and proves the old process
        // generation has been reaped before the UI admits another request.
        worker.post {
            sendEvent(
                reply,
                CalcEvent.Done(
                    requestId,
                    CalcResponse.failed(
                        requestId,
                        CalcFailure(
                            CalcFailureCode.CANCELLED,
                            CalcFailureStage.CANCELLATION,
                            "计算已取消",
                        ),
                    ),
                ),
            )
        }
    }

    private fun beginCancellation(requestId: String): Boolean {
        val accepted = synchronized(lifecycleLock) {
            when {
                cancellingRequestId == requestId -> true
                activeRequestId == requestId -> {
                    cancellingRequestId = requestId
                    cancelledRequestId = requestId
                    true
                }
                else -> false
            }
        }
        if (accepted) MaximaEngine.cancel()
        return accepted
    }

    private fun isCancelled(requestId: String): Boolean = synchronized(lifecycleLock) {
        cancelledRequestId == requestId
    }

    private fun sendFailure(
        reply: Messenger?,
        requestId: String,
        code: CalcFailureCode,
        stage: CalcFailureStage,
        message: String,
        details: String? = null,
    ): Boolean = sendEvent(
        reply,
        CalcEvent.Failure(requestId, CalcFailure(code, stage, message, details)),
    )

    private fun sendEvent(reply: Messenger?, event: CalcEvent): Boolean {
        if (reply == null) return false
        return runCatching {
            reply.send(Message.obtain().apply {
                data = Bundle().apply { putString(CalcIpc.JSON, event.toJson()) }
            })
        }.isSuccess
    }

    private fun restartIdleTimer() {
        if (stopping) return
        worker.removeCallbacks(idleStop)
        worker.postDelayed(idleStop, IDLE_TIMEOUT_MS)
    }

    private fun validRequestId(value: String): Boolean =
        value.isNotBlank() && value.length <= 128 && value.none { it.isISOControl() }

    companion object {
        const val ACTION_CANCEL = "com.paruh.maxmath.engine.CANCEL"
        private const val IDLE_TIMEOUT_MS = 60_000L
        private const val MAX_DETAILS = 16 * 1024
    }
}

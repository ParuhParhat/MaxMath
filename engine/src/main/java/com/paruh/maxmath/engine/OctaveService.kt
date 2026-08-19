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
import java.io.File
import java.nio.charset.StandardCharsets
import java.util.concurrent.atomic.AtomicReference

/** Isolated Octave service. Every emitted event is scoped to the client's request ID. */
class OctaveService : Service() {
    private lateinit var workerThread: HandlerThread
    private lateinit var worker: Handler
    private lateinit var plotExpiryHandler: Handler
    private var messenger: Messenger? = null
    private val scheduledRequestId = AtomicReference<String?>(null)
    private val cancellingRequestId = AtomicReference<String?>(null)
    private val cancelledRequestId = AtomicReference<String?>(null)
    private val lifecycleLock = Any()
    @Volatile private var stopping = false

    private val idleStop = Runnable {
        val shouldStop = synchronized(lifecycleLock) {
            if (scheduledRequestId.get() == null && cancellingRequestId.get() == null && !stopping) {
                stopping = true
                true
            } else {
                false
            }
        }
        if (shouldStop) {
            OctaveEngine.stop()
            stopSelf()
        }
    }

    override fun onCreate() {
        super.onCreate()
        OctaveEngine.configure(applicationContext)
        workerThread = HandlerThread("octave-engine").apply { start() }
        worker = Handler(workerThread.looper)
        // These callbacks deliberately outlive the service's one-minute idle window. They only
        // retain File values, so an old Service instance is not kept alive for the five-minute TTL.
        plotExpiryHandler = Handler(Looper.getMainLooper())
        worker.post { cleanupExpiredOctavePlotArtifacts(plotOutDir()) }
        // Binder ingress stays off the blocking execution thread so cancel can be acknowledged
        // while a long-running eval owns the worker.
        messenger = Messenger(Handler(Looper.getMainLooper()) { message ->
            handleIncoming(message)
        })
        // Keep the bound service alive until the explicit idle timer expires.
        runCatching { startService(Intent(this, OctaveService::class.java)) }
        restartIdleTimer()
    }

    override fun onBind(intent: Intent?): IBinder? = messenger?.binder

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_CANCEL) {
            intent.getStringExtra(OctaveIpc.KEY_REQUEST_ID)?.let { requestId ->
                if (OctaveRequest.isValidId(requestId)) {
                    beginCancellation(requestId)
                }
            }
        }
        return START_NOT_STICKY
    }

    override fun onUnbind(intent: Intent?): Boolean = true

    override fun onDestroy() {
        synchronized(lifecycleLock) { stopping = true }
        worker.removeCallbacks(idleStop)
        scheduledRequestId.get()?.let(OctaveEngine::cancelScheduled)
        worker.post {
            OctaveEngine.stop()
            workerThread.quitSafely()
        }
        messenger = null
        super.onDestroy()
    }

    private fun restartIdleTimer() {
        if (stopping) return
        worker.removeCallbacks(idleStop)
        worker.postDelayed(idleStop, IDLE_TIMEOUT_MS)
    }

    private fun handleIncoming(message: Message): Boolean {
        val reply = message.replyTo
        when (message.data.getString("action")) {
            OctaveIpc.ACTION_RUN -> enqueueRun(message.data, reply)
            OctaveIpc.ACTION_CANCEL -> handleCancel(message.data, reply)
        }
        return true
    }

    private fun enqueueRun(bundle: Bundle, reply: Messenger?) {
        val raw = bundle.getString(OctaveIpc.KEY_JSON)
        val requestId = runCatching {
            requireNotNull(raw) { "Missing request payload" }
            org.json.JSONObject(raw).getString("id").also { id ->
                require(OctaveRequest.isValidId(id)) { "Invalid request ID" }
            }
        }.getOrElse { error ->
            sendEvent(
                reply,
                OctaveEvent.Failure(
                    "invalid-request",
                    OctaveFailure(
                        OctaveFailureCode.INVALID_REQUEST,
                        OctaveFailureStage.REQUEST,
                        "Invalid Octave request",
                        error.message,
                    ),
                ),
            )
            return
        }
        val accepted = synchronized(lifecycleLock) {
            if (stopping) {
                false
            } else if (cancellingRequestId.get() != null) {
                false
            } else if (scheduledRequestId.compareAndSet(null, requestId)) {
                // Remove the stop callback at ingress. Waiting until the worker starts would
                // allow an already queued idle stop to win the race.
                worker.removeCallbacks(idleStop)
                true
            } else {
                false
            }
        }
        if (!accepted) {
            val isStopping = stopping
            val currentRequestId = scheduledRequestId.get() ?: cancellingRequestId.get()
            sendEvent(
                reply,
                OctaveEvent.Failure(
                    requestId,
                    OctaveFailure(
                        if (isStopping) {
                            OctaveFailureCode.SERVICE_DISCONNECTED
                        } else {
                            OctaveFailureCode.BUSY
                        },
                        OctaveFailureStage.REQUEST,
                        if (isStopping) {
                            "Octave service is restarting"
                        } else {
                            "Octave is already running another request"
                        },
                        "activeRequestId=$currentRequestId",
                    ),
                ),
            )
            return
        }
        val requestBundle = Bundle(bundle)
        worker.post {
            try {
                handleRun(requestBundle, reply)
            } finally {
                releaseScheduled(requestId)
                clearCancelled(requestId)
                clearCancelling(requestId)
                // Clear the engine marker only after the service no longer accepts cancellation
                // for this ID; otherwise a late cancel could recreate the tombstone behind us.
                OctaveEngine.clearScheduledCancellation(requestId)
                restartIdleTimer()
            }
        }
    }

    private fun handleRun(bundle: Bundle, reply: Messenger?) {
        worker.removeCallbacks(idleStop)
        val raw = bundle.getString(OctaveIpc.KEY_JSON)
        val request = runCatching {
            requireNotNull(raw) { "Missing request payload" }
            OctaveRequest.fromJson(org.json.JSONObject(raw))
        }.getOrElse { error ->
            val requestId = runCatching {
                raw?.let { org.json.JSONObject(it) }?.optString("id")
            }.getOrNull().orEmpty().ifBlank { "invalid-request" }
            sendEvent(
                reply,
                OctaveEvent.Failure(
                    requestId,
                    OctaveFailure(
                        code = OctaveFailureCode.INVALID_REQUEST,
                        stage = OctaveFailureStage.REQUEST,
                        message = "Invalid Octave request",
                        details = error.message,
                    ),
                ),
            )
            return
        }
        if (request.task is OctaveEvalTask || request.task is OctaveRunScriptTask) {
            sendEvent(
                reply,
                OctaveEvent.Failure(
                    request.id,
                    OctaveFailure(
                        OctaveFailureCode.INVALID_REQUEST,
                        OctaveFailureStage.REQUEST,
                        "Inline Octave source is not allowed over IPC",
                    ),
                ),
            )
            return
        }
        if (cancelledRequestId.get() == request.id) {
            sendEvent(
                reply,
                OctaveEvent.Failure(
                    request.id,
                    OctaveFailure(
                        OctaveFailureCode.CANCELLED,
                        OctaveFailureStage.CANCELLATION,
                        "Octave request was cancelled before execution",
                    ),
                ),
            )
            return
        }

        var deliveryFailed = false
        val response = runCatching {
            OctaveEngine.eval(
                task = request.task,
                id = request.id,
                onStarted = {
                    if (!deliveryFailed && !sendEvent(reply, OctaveEvent.Started(request.id))) {
                        deliveryFailed = true
                        OctaveEngine.cancel(request.id)
                    }
                },
                onOutput = { text ->
                    if (!deliveryFailed && !sendEvent(reply, OctaveEvent.Output(request.id, text))) {
                        deliveryFailed = true
                        OctaveEngine.cancel(request.id)
                    }
                },
                timeoutMs = request.timeoutMs,
            )
        }.getOrElse { error ->
            OctaveResponse.failed(
                request.id,
                OctaveFailure(
                    code = OctaveFailureCode.UNKNOWN,
                    stage = OctaveFailureStage.EXECUTION,
                    message = "Octave service failed",
                    details = error.stackTraceToString().take(MAX_DIAGNOSTIC_CHARS),
                ),
            )
        }
        if (deliveryFailed) {
            deletePlotArtifact(response)
        } else if (response.ok) {
            if (sendEvent(reply, OctaveEvent.Done(request.id, response.copy(id = request.id)))) {
                schedulePlotExpiry(response)
            } else {
                deletePlotArtifact(response)
            }
        } else {
            // Engine failures still travel as a response so workspace/typed metadata from the
            // same command frame is not discarded. Failure events are reserved for transport
            // and request-level failures which have no OctaveResponse payload.
            sendEvent(reply, OctaveEvent.Done(request.id, response.copy(id = request.id)))
        }
    }

    private fun handleCancel(bundle: Bundle, reply: Messenger?) {
        val requestId = bundle.getString(OctaveIpc.KEY_REQUEST_ID).orEmpty()
        if (!OctaveRequest.isValidId(requestId)) {
            sendEvent(
                reply,
                OctaveEvent.Failure(
                    "invalid-request",
                    OctaveFailure(
                        OctaveFailureCode.INVALID_REQUEST,
                        OctaveFailureStage.CANCELLATION,
                        "Missing cancellation request ID",
                    ),
                ),
            )
            return
        }
        val cancelled = beginCancellation(requestId)
        if (cancelled) {
            // Queue the acknowledgement behind the active worker call. Reaching it proves the
            // child has exited and the old generation has been closed, so the UI may safely
            // admit the next request without racing stale output.
            worker.post {
                try {
                    sendEvent(
                        reply,
                        OctaveEvent.Done(
                            requestId,
                            OctaveResponse(
                                id = requestId,
                                ok = true,
                                output = "",
                            ),
                        ),
                    )
                } finally {
                    clearCancelled(requestId)
                    clearCancelling(requestId)
                }
            }
        } else {
            sendEvent(
                reply,
                OctaveEvent.Failure(
                    requestId,
                    OctaveFailure(
                        OctaveFailureCode.CANCEL_NOT_ACTIVE,
                        OctaveFailureStage.CANCELLATION,
                        "Octave request is no longer active",
                    ),
                ),
            )
        }
    }

    private fun sendEvent(reply: Messenger?, event: OctaveEvent): Boolean {
        if (reply == null) return false
        val original = event.toJson().toString()
        val oversized = original.toByteArray(StandardCharsets.UTF_8).size > MAX_EVENT_BYTES
        val payload = if (oversized) {
            OctaveEvent.Failure(
                event.requestId,
                OctaveFailure(
                    OctaveFailureCode.IPC_ERROR,
                    OctaveFailureStage.RESPONSE,
                    "Octave response exceeded the IPC limit",
                    "limitBytes=$MAX_EVENT_BYTES",
                ),
            ).toJson().toString()
        } else {
            original
        }
        val delivered = runCatching {
            reply.send(Message.obtain().apply {
                data = Bundle().apply {
                    putString(OctaveIpc.KEY_JSON, payload)
                }
            })
        }.isSuccess
        return delivered && !oversized
    }

    private fun deletePlotArtifact(response: OctaveResponse) {
        response.plotPath?.let { path ->
            deleteOctavePlotArtifact(plotOutDir(), File(path))
        }
    }

    private fun schedulePlotExpiry(response: OctaveResponse) {
        val artifact = response.plotPath?.let(::File) ?: return
        val outDir = plotOutDir()
        plotExpiryHandler.postDelayed(
            { deleteExpiredOctavePlotArtifact(outDir, artifact) },
            OCTAVE_PLOT_ARTIFACT_TTL_MS + PLOT_EXPIRY_SCHEDULING_MARGIN_MS,
        )
    }

    private fun plotOutDir(): File = File(filesDir, OCTAVE_PLOT_OUT_DIRECTORY)

    private fun releaseScheduled(requestId: String) {
        synchronized(lifecycleLock) {
            if (scheduledRequestId.get() == requestId) scheduledRequestId.set(null)
        }
    }

    private fun beginCancellation(requestId: String): Boolean {
        val decision = synchronized(lifecycleLock) {
            decideOctaveCancellation(
                scheduledRequestId = scheduledRequestId.get(),
                cancellingRequestId = cancellingRequestId.get(),
                requestId = requestId,
            ).also { decision ->
                if (decision == OctaveCancellationDecision.FIRST) {
                    // Keep the single-flight slot occupied until worker reap/ack. The separate
                    // phase marker prevents duplicate cancel from targeting another request.
                    cancellingRequestId.set(requestId)
                    cancelledRequestId.set(requestId)
                }
            }
        }
        return when (decision) {
            OctaveCancellationDecision.DUPLICATE -> true
            OctaveCancellationDecision.NOT_ACTIVE -> false
            OctaveCancellationDecision.FIRST -> {
                val engineAccepted = OctaveEngine.cancelScheduled(requestId)
                if (!engineAccepted) {
                    clearCancelled(requestId)
                    clearCancelling(requestId)
                }
                engineAccepted
            }
        }
    }

    private fun clearCancelling(requestId: String) {
        synchronized(lifecycleLock) {
            cancellingRequestId.clearOctaveRequest(requestId)
        }
    }

    private fun clearCancelled(requestId: String) {
        synchronized(lifecycleLock) {
            cancelledRequestId.clearOctaveRequest(requestId)
        }
    }

    companion object {
        const val ACTION_CANCEL = "com.paruh.maxmath.octave.CANCEL"
        private const val IDLE_TIMEOUT_MS = 60_000L
        private const val MAX_DIAGNOSTIC_CHARS = 16 * 1024
        private const val MAX_EVENT_BYTES = 384 * 1024
        private const val OCTAVE_PLOT_OUT_DIRECTORY = "octave/out"
        private const val PLOT_EXPIRY_SCHEDULING_MARGIN_MS = 1_000L
    }
}

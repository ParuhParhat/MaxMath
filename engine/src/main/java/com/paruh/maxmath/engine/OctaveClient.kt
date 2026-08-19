package com.paruh.maxmath.engine

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.Bundle
import android.os.IBinder
import android.os.Message
import android.os.Messenger
import java.io.File
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import kotlin.coroutines.resume

/** Request-scoped Messenger client with deterministic terminal and cleanup semantics. */
class OctaveClient(private val context: Context) : OctaveGateway {

    override suspend fun run(
        request: OctaveRequest,
        onEvent: (OctaveEvent) -> Unit,
    ): OctaveResponse {
        val transport = try {
            prepareTransport(request)
        } catch (error: Exception) {
            if (error is kotlinx.coroutines.CancellationException) throw error
            val failure = OctaveFailure(
                code = if (error is IllegalArgumentException) {
                    OctaveFailureCode.INVALID_REQUEST
                } else {
                    OctaveFailureCode.IO_ERROR
                },
                stage = OctaveFailureStage.REQUEST,
                message = "Unable to prepare Octave request",
                details = error.message,
            )
            runCatching { onEvent(OctaveEvent.Failure(request.id, failure)) }
            return OctaveResponse.failed(request.id, failure)
        }
        try {
            val terminal = withTimeoutOrNull(request.timeoutMs + CLIENT_DEADLINE_GRACE_MS) {
                awaitTerminal(
                    requestId = request.id,
                    action = OctaveIpc.ACTION_RUN,
                    payload = transport.request.toJson().toString(),
                    onEvent = onEvent,
                )
            } ?: OctaveEvent.Failure(
                request.id,
                OctaveFailure(
                    code = OctaveFailureCode.CLIENT_DEADLINE,
                    stage = OctaveFailureStage.RESPONSE,
                    message = "Timed out waiting for the Octave service",
                    details = "deadlineMs=${request.timeoutMs + CLIENT_DEADLINE_GRACE_MS}",
                ),
            ).also { runCatching { onEvent(it) } }

            return when (terminal) {
                is OctaveEvent.Done -> terminal.response.copy(id = request.id)
                is OctaveEvent.Failure -> OctaveResponse.failed(request.id, terminal.failure)
                else -> OctaveResponse.failed(
                    request.id,
                    OctaveFailure(
                        code = OctaveFailureCode.PROTOCOL_ERROR,
                        stage = OctaveFailureStage.RESPONSE,
                        message = "Octave event stream ended without a terminal event",
                    ),
                )
            }
        } finally {
            transport.file?.let { file ->
                withContext(NonCancellable + Dispatchers.IO) { runCatching { file.delete() } }
            }
        }
    }

    override suspend fun cancel(requestId: String): OctaveEvent =
        withTimeoutOrNull(CANCEL_DEADLINE_MS) {
            awaitTerminal(
                requestId = requestId,
                action = OctaveIpc.ACTION_CANCEL,
                payload = requestId,
                onEvent = {},
            )
        } ?: OctaveEvent.Failure(
            requestId,
            OctaveFailure(
                code = OctaveFailureCode.CLIENT_DEADLINE,
                stage = OctaveFailureStage.CANCELLATION,
                message = "Timed out waiting for cancellation confirmation",
                details = "deadlineMs=$CANCEL_DEADLINE_MS",
            ),
        )

    /** Compatibility convenience for non-UI callers while IPC migrates to [OctaveRequest]. */
    suspend fun run(
        task: OctaveTask,
        onOutput: (String) -> Unit = {},
        timeoutMs: Long = OctaveRequest.DEFAULT_TIMEOUT_MS,
    ): OctaveResponse = run(
        OctaveRequest(UUID.randomUUID().toString(), task, timeoutMs),
    ) { event ->
        if (event is OctaveEvent.Output) onOutput(event.text)
    }

    private suspend fun awaitTerminal(
        requestId: String,
        action: String,
        payload: String,
        onEvent: (OctaveEvent) -> Unit,
    ): OctaveEvent = suspendCancellableCoroutine { continuation ->
        val terminal = AtomicBoolean(false)
        val binding = SafeBinding(context)
        val remoteRef = AtomicReference<Messenger?>(null)

        fun failure(
            code: OctaveFailureCode,
            message: String,
            details: String? = null,
        ): OctaveEvent.Failure = OctaveEvent.Failure(
            requestId,
            OctaveFailure(
                code = code,
                stage = if (action == OctaveIpc.ACTION_CANCEL) {
                    OctaveFailureStage.CANCELLATION
                } else {
                    OctaveFailureStage.BIND
                },
                message = message,
                details = details,
            ),
        )

        fun finish(event: OctaveEvent) {
            if (!terminal.compareAndSet(false, true)) return
            runCatching { onEvent(event) }
            binding.cleanup()
            if (continuation.isActive) continuation.resume(event)
        }

        fun receive(event: OctaveEvent) {
            if (event.requestId != requestId || terminal.get()) return
            when (event) {
                is OctaveEvent.Started,
                is OctaveEvent.Output,
                -> runCatching { onEvent(event) }
                is OctaveEvent.Done,
                is OctaveEvent.Failure,
                -> finish(event)
            }
        }

        val replyMessenger = Messenger(HandlerProxy { message ->
            val raw = message.data.getString(OctaveIpc.KEY_JSON) ?: return@HandlerProxy
            val event = runCatching { OctaveEvent.fromJson(JSONObject(raw)) }
                .getOrElse { error ->
                    finish(
                        failure(
                            OctaveFailureCode.PROTOCOL_ERROR,
                            "Invalid response from the Octave service",
                            error.message,
                        ),
                    )
                    return@HandlerProxy
                }
            receive(event)
        })

        val connection = object : ServiceConnection {
            override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
                if (terminal.get()) return
                if (binder == null) {
                    finish(failure(OctaveFailureCode.NULL_BINDER, "Octave service returned no binder"))
                    return
                }
                val remote = runCatching { Messenger(binder) }.getOrElse { error ->
                    finish(failure(OctaveFailureCode.NULL_BINDER, "Invalid Octave service binder", error.message))
                    return
                }
                remoteRef.set(remote)
                val message = Message.obtain().apply {
                    data = Bundle().apply {
                        putString("action", action)
                        if (action == OctaveIpc.ACTION_RUN) {
                            putString(OctaveIpc.KEY_JSON, payload)
                        } else {
                            putString(OctaveIpc.KEY_REQUEST_ID, payload)
                        }
                    }
                    replyTo = replyMessenger
                }
                runCatching { remote.send(message) }.onFailure { error ->
                    finish(
                        failure(
                            OctaveFailureCode.BIND_FAILED,
                            "Unable to send request to the Octave service",
                            error.message,
                        ),
                    )
                }
            }

            override fun onServiceDisconnected(name: ComponentName?) {
                finish(
                    failure(
                        OctaveFailureCode.SERVICE_DISCONNECTED,
                        "Octave service disconnected",
                    ),
                )
            }

            override fun onBindingDied(name: ComponentName?) {
                finish(
                    failure(
                        OctaveFailureCode.SERVICE_DISCONNECTED,
                        "Octave service binding died",
                    ),
                )
            }

            override fun onNullBinding(name: ComponentName?) {
                finish(failure(OctaveFailureCode.NULL_BINDER, "Octave service returned a null binding"))
            }
        }
        binding.attach(connection)
        continuation.invokeOnCancellation {
            val ownsCancellation = terminal.compareAndSet(false, true)
            if (ownsCancellation && action == OctaveIpc.ACTION_RUN) {
                val sent = remoteRef.get()?.let { remote ->
                    runCatching {
                        remote.send(Message.obtain().apply {
                            data = Bundle().apply {
                                putString("action", OctaveIpc.ACTION_CANCEL)
                                putString(OctaveIpc.KEY_REQUEST_ID, requestId)
                            }
                        })
                    }.isSuccess
                } == true
                if (!sent) {
                    runCatching {
                        context.startService(
                            Intent(context, OctaveService::class.java)
                                .setAction(OctaveService.ACTION_CANCEL)
                                .putExtra(OctaveIpc.KEY_REQUEST_ID, requestId),
                        )
                    }
                }
            }
            binding.cleanup()
        }

        val bound = runCatching {
            context.bindService(
                Intent(context, OctaveService::class.java),
                connection,
                Context.BIND_AUTO_CREATE,
            )
        }.getOrElse { error ->
            binding.resolve(success = false)
            finish(failure(OctaveFailureCode.BIND_FAILED, "Unable to bind Octave service", error.message))
            return@suspendCancellableCoroutine
        }
        binding.resolve(bound)
        if (!bound) {
            finish(failure(OctaveFailureCode.BIND_FAILED, "Unable to bind Octave service"))
        }
    }

    /** Handles terminal-before-bind-return and never unbinds a failed binding. */
    private class SafeBinding(private val context: Context) {
        private var connection: ServiceConnection? = null
        private var resolved = false
        private var bound = false
        private var cleanupRequested = false

        @Synchronized
        fun attach(value: ServiceConnection) {
            connection = value
        }

        fun resolve(success: Boolean) {
            val toUnbind = synchronized(this) {
                resolved = true
                bound = success
                if (success && cleanupRequested) takeBoundConnection() else null
            }
            safeUnbind(toUnbind)
        }

        fun cleanup() {
            val toUnbind = synchronized(this) {
                cleanupRequested = true
                if (resolved && bound) takeBoundConnection() else null
            }
            safeUnbind(toUnbind)
        }

        private fun takeBoundConnection(): ServiceConnection? {
            if (!bound) return null
            bound = false
            return connection
        }

        private fun safeUnbind(value: ServiceConnection?) {
            if (value != null) runCatching { context.unbindService(value) }
        }
    }

    private class HandlerProxy(
        private val onMessage: (Message) -> Unit,
    ) : android.os.Handler(android.os.Looper.getMainLooper()) {
        override fun handleMessage(message: Message) = onMessage(message)
    }

    private suspend fun prepareTransport(request: OctaveRequest): PreparedTransport =
        withContext(NonCancellable + Dispatchers.IO) {
            val task = request.task
            val source = when (task) {
                is OctaveEvalTask -> task.command
                is OctaveRunScriptTask -> task.script
                else -> return@withContext PreparedTransport(request, null)
            }
            val sourceBytes = source.toByteArray(Charsets.UTF_8).size
            require(sourceBytes <= MAX_SOURCE_BYTES) {
                "Octave source exceeds $MAX_SOURCE_BYTES bytes"
            }
            val displayName = when (task) {
                is OctaveRunScriptTask -> task.name
                else -> "command.m"
            }
            val safeName = displayName
                .replace(Regex("[^A-Za-z0-9_.-]"), "_")
                .take(72)
                .ifBlank { "command.m" }
            val token = "src_${UUID.randomUUID().toString().replace("-", "")}_$safeName"
                .take(180)
            require(OctaveSourceFileTask.SAFE_TOKEN.matches(token)) { "Invalid source token" }
            val directory = File(context.filesDir, OctaveSourceFileTask.DIRECTORY)
            check(directory.isDirectory || directory.mkdirs()) {
                "Unable to create Octave IPC source directory"
            }
            val staleBefore = System.currentTimeMillis() - STALE_SOURCE_MS
            directory.listFiles()
                ?.filter { it.isFile && it.lastModified() < staleBefore }
                ?.forEach { runCatching { it.delete() } }
            val target = File(directory, token)
            check(target.canonicalFile.parentFile == directory.canonicalFile) {
                "Unsafe Octave IPC source path"
            }
            val temporary = File(directory, ".$token.tmp")
            try {
                temporary.writeText(source, Charsets.UTF_8)
                if (target.exists() && !target.delete()) {
                    error("Unable to replace Octave IPC source")
                }
                if (!temporary.renameTo(target)) {
                    error("Unable to publish Octave IPC source")
                }
            } catch (error: Exception) {
                temporary.delete()
                throw error
            }
            PreparedTransport(
                request.copy(task = OctaveSourceFileTask(token, displayName.take(128))),
                target,
            )
        }

    private data class PreparedTransport(
        val request: OctaveRequest,
        val file: File?,
    )

    companion object {
        private const val CLIENT_DEADLINE_GRACE_MS = 5_000L
        private const val CANCEL_DEADLINE_MS = 15_000L
        private const val STALE_SOURCE_MS = 24L * 60L * 60L * 1_000L
        private const val MAX_SOURCE_BYTES = 4 * 1024 * 1024
    }
}

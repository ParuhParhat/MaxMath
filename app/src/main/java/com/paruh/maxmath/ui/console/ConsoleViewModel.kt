package com.paruh.maxmath.ui.console

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.paruh.maxmath.engine.OctaveClearTask
import com.paruh.maxmath.engine.OctaveEvalTask
import com.paruh.maxmath.engine.OctaveEvent
import com.paruh.maxmath.engine.OctaveFailure
import com.paruh.maxmath.engine.OctaveFailureCode
import com.paruh.maxmath.engine.OctaveFailureStage
import com.paruh.maxmath.engine.OctaveFigure
import com.paruh.maxmath.engine.OctaveGateway
import com.paruh.maxmath.engine.OctavePreview
import com.paruh.maxmath.engine.OctavePreviewTask
import com.paruh.maxmath.engine.OctaveRequest
import com.paruh.maxmath.engine.OctaveResetTask
import com.paruh.maxmath.engine.OctaveResponse
import com.paruh.maxmath.engine.OctaveRunScriptTask
import com.paruh.maxmath.engine.OctaveTask
import com.paruh.maxmath.engine.OctaveVariable
import com.paruh.maxmath.engine.OctaveWhosTask
import java.io.File
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

enum class ConsoleLineKind { CMD, OUTPUT, ERROR, INFO }

data class ConsoleLine(val text: String, val kind: ConsoleLineKind)

/** Explicit request lifecycle; Cancelling remains busy until its handshake terminates. */
sealed interface ConsoleActivity {
    val requestId: String?

    data object Idle : ConsoleActivity {
        override val requestId: String? = null
    }

    data class Starting(override val requestId: String) : ConsoleActivity
    data class Running(override val requestId: String) : ConsoleActivity
    data class Cancelling(override val requestId: String) : ConsoleActivity
}

data class ConsoleUiState(
    val lines: List<ConsoleLine> = emptyList(),
    val activity: ConsoleActivity = ConsoleActivity.Idle,
    val workspace: List<OctaveVariable> = emptyList(),
    val plot: OctaveFigure? = null,
    val failure: OctaveFailure? = null,
    val preview: OctavePreview? = null,
    val showLatex: Boolean = false,
    val timeoutMs: Long = OctaveRequest.DEFAULT_TIMEOUT_MS,
    val selectedVariableName: String? = null,
) {
    val running: Boolean get() = activity !is ConsoleActivity.Idle
    val previewText: String? get() = preview?.text
    val previewJson: String? get() = preview?.latexValueJson()
    val error: String? get() = failure?.message
}

class ConsoleViewModel(
    private val gateway: OctaveGateway,
    private val requestIdFactory: () -> String = { UUID.randomUUID().toString() },
) : ViewModel() {
    private val _state = MutableStateFlow(ConsoleUiState())
    val state: StateFlow<ConsoleUiState> = _state.asStateFlow()

    private var requestJob: Job? = null
    private var cancelJob: Job? = null
    private var generation = 0L
    private var activeRequestId: String? = null
    private var pendingTerminal: PendingTerminal? = null

    fun submit(command: String) {
        val trimmed = command.trim()
        if (trimmed.isEmpty() || !isIdle()) return
        append(ConsoleLine(">> $trimmed", ConsoleLineKind.CMD))
        run(OctaveEvalTask(trimmed))
    }

    /** Adds an informational line without entering Octave. */
    fun submitHint(message: String) {
        if (!isIdle()) return
        append(ConsoleLine(message, ConsoleLineKind.INFO))
    }

    fun runScript(name: String, content: String, onError: (OctaveFailure) -> Unit = {}) {
        if (!isIdle()) return
        append(ConsoleLine(">> run $name", ConsoleLineKind.CMD))
        run(OctaveRunScriptTask(script = content, name = name), onError = onError)
    }

    fun refreshWorkspace() {
        if (isIdle()) run(OctaveWhosTask, quiet = true)
    }

    fun openVariable(name: String) {
        if (!isIdle()) return
        if (_state.value.workspace.none { it.name == name }) return
        _state.update {
            it.copy(
                selectedVariableName = name,
                preview = null,
                showLatex = false,
                failure = null,
            )
        }
        run(OctavePreviewTask(name), quiet = true)
    }

    fun retrySelectedVariable() {
        val name = _state.value.selectedVariableName ?: return
        if (!isIdle()) return
        _state.update { it.copy(preview = null, failure = null, showLatex = false) }
        run(OctavePreviewTask(name), quiet = true)
    }

    fun clearVariable(name: String) {
        if (isIdle()) run(OctaveClearTask(name.ifBlank { null }))
    }

    fun reset() {
        if (isIdle()) run(OctaveResetTask)
    }

    fun cancel() {
        val requestId = activeRequestId ?: return
        if (_state.value.activity is ConsoleActivity.Cancelling) return
        val requestGeneration = generation
        _state.update { it.copy(activity = ConsoleActivity.Cancelling(requestId)) }
        cancelJob?.cancel()
        cancelJob = viewModelScope.launch {
            val terminal = try {
                gateway.cancel(requestId)
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                OctaveEvent.Failure(
                    requestId,
                    OctaveFailure(
                        OctaveFailureCode.UNKNOWN,
                        OctaveFailureStage.CANCELLATION,
                        "Unable to cancel Octave request",
                        error.message,
                    ),
                )
            }
            if (!isCurrent(requestGeneration, requestId)) return@launch

            if (terminal is OctaveEvent.Done) {
                // The service queues this acknowledgement after the worker has reaped the old
                // process generation. Only this path may unlock the next request immediately.
                generation += 1
                activeRequestId = null
                val discarded = pendingTerminal
                pendingTerminal = null
                deletePlotArtifact(discarded?.response)
                val oldRequest = requestJob
                requestJob = null
                oldRequest?.cancel()
                _state.update { it.copy(activity = ConsoleActivity.Idle) }
                return@launch
            }

            val cancellationFailure = (terminal as? OctaveEvent.Failure)?.failure
                ?: OctaveFailure(
                    OctaveFailureCode.PROTOCOL_ERROR,
                    OctaveFailureStage.CANCELLATION,
                    "Invalid cancellation response",
                )
            val deferred = pendingTerminal
            pendingTerminal = null
            if (deferred != null) {
                activeRequestId = null
                completeResponse(deferred.response, deferred.quiet, deferred.onError)
            } else {
                // A transport/deadline failure does not prove the child stopped. Keep the UI
                // single-flight and continue listening for the original RUN terminal.
                _state.update { current ->
                    current.copy(
                        activity = ConsoleActivity.Running(requestId),
                        failure = cancellationFailure.takeUnless {
                            it.code == OctaveFailureCode.CANCEL_NOT_ACTIVE
                        } ?: current.failure,
                    )
                }
            }
        }
    }

    fun dismissFailure() {
        _state.update { it.copy(failure = null) }
    }

    fun toggleLatex() {
        _state.update { current ->
            if (current.previewJson == null) current else current.copy(showLatex = !current.showLatex)
        }
    }

    fun setTimeoutMs(timeoutMs: Long) {
        if (isIdle() && timeoutMs > 0) _state.update { it.copy(timeoutMs = timeoutMs) }
    }

    private fun isIdle(): Boolean = _state.value.activity is ConsoleActivity.Idle

    private fun append(line: ConsoleLine) {
        _state.update { it.copy(lines = appendBounded(it.lines, line)) }
    }

    private fun run(
        task: OctaveTask,
        quiet: Boolean = false,
        onError: (OctaveFailure) -> Unit = {},
    ) {
        if (!isIdle()) return
        val requestId = requestIdFactory().ifBlank { UUID.randomUUID().toString() }
        val requestGeneration = ++generation
        activeRequestId = requestId
        pendingTerminal = null
        val request = OctaveRequest(requestId, task, _state.value.timeoutMs)
        _state.update {
            it.copy(
                activity = ConsoleActivity.Starting(requestId),
                failure = null,
            )
        }

        requestJob = viewModelScope.launch {
            try {
                val response = gateway.run(request) { event ->
                    handleEvent(event, requestGeneration, requestId, quiet)
                }
                if (!isCurrent(requestGeneration, requestId)) return@launch
                if (_state.value.activity is ConsoleActivity.Cancelling) {
                    pendingTerminal = PendingTerminal(response, quiet, onError)
                    return@launch
                }
                if (response.failure?.code == OctaveFailureCode.CLIENT_DEADLINE) {
                    // The client has issued request-scoped cancellation, but the service has not
                    // yet acknowledged that the old generation is reaped. Keep single-flight.
                    _state.update {
                        it.copy(
                            activity = ConsoleActivity.Cancelling(requestId),
                            failure = response.failure,
                        )
                    }
                    confirmDeadlineCancellation(
                        requestGeneration,
                        requestId,
                        response,
                        quiet,
                        onError,
                    )
                    return@launch
                }
                activeRequestId = null
                completeResponse(response, quiet, onError)
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                if (!isCurrent(requestGeneration, requestId)) return@launch
                val failure = OctaveFailure(
                    OctaveFailureCode.UNKNOWN,
                    OctaveFailureStage.RESPONSE,
                    "Octave request failed",
                    error.stackTraceToString(),
                )
                if (_state.value.activity is ConsoleActivity.Cancelling) {
                    pendingTerminal = PendingTerminal(
                        OctaveResponse.failed(requestId, failure),
                        quiet,
                        onError,
                    )
                    return@launch
                }
                activeRequestId = null
                showFailure(failure, quiet, onError)
            }
        }
    }

    private fun handleEvent(
        event: OctaveEvent,
        requestGeneration: Long,
        requestId: String,
        quiet: Boolean,
    ) {
        if (!isCurrent(requestGeneration, requestId) || event.requestId != requestId) return
        when (event) {
            is OctaveEvent.Started -> _state.update { current ->
                if (current.activity is ConsoleActivity.Starting) {
                    current.copy(activity = ConsoleActivity.Running(requestId))
                } else {
                    current
                }
            }
            is OctaveEvent.Output -> {
                if (!quiet && _state.value.activity !is ConsoleActivity.Cancelling) {
                    val text = event.text.trimEnd('\r', '\n')
                    if (text.isNotEmpty()) append(ConsoleLine(text, ConsoleLineKind.OUTPUT))
                }
            }
            is OctaveEvent.Done,
            is OctaveEvent.Failure,
            -> Unit // The gateway returns exactly one terminal result to the coroutine above.
        }
    }

    private suspend fun confirmDeadlineCancellation(
        requestGeneration: Long,
        requestId: String,
        deadlineResponse: OctaveResponse,
        quiet: Boolean,
        onError: (OctaveFailure) -> Unit,
    ) {
        var terminal: OctaveEvent? = null
        repeat(DEADLINE_CANCEL_ATTEMPTS) { attempt ->
            terminal = runCatching { gateway.cancel(requestId) }.getOrNull()
            if (!isCurrent(requestGeneration, requestId)) return
            if (terminal is OctaveEvent.Done ||
                (terminal as? OctaveEvent.Failure)?.failure?.code ==
                    OctaveFailureCode.CANCEL_NOT_ACTIVE
            ) {
                activeRequestId = null
                showFailure(
                    deadlineResponse.effectiveFailure() ?: return,
                    quiet,
                    onError,
                )
                return
            }
            if (attempt + 1 < DEADLINE_CANCEL_ATTEMPTS) delay(DEADLINE_CANCEL_RETRY_MS)
        }
        // The RUN channel is already gone, so keeping Running here would strand the UI forever.
        // The service remains the source of truth and will reject a new request as BUSY if the
        // old worker somehow survived every request-scoped cancellation attempt.
        activeRequestId = null
        showFailure(deadlineResponse.effectiveFailure() ?: return, quiet, onError)
    }

    private suspend fun completeResponse(
        response: OctaveResponse,
        quiet: Boolean,
        onError: (OctaveFailure) -> Unit,
    ) {
        val failure = response.effectiveFailure()
        if (failure != null) {
            response.workspace?.let { workspace ->
                _state.update { it.copy(workspace = workspace) }
            }
            showFailure(failure, quiet, onError)
            return
        }

        val (newPlot, plotFailure) = readPlot(response)
        _state.update { current ->
            current.copy(
                activity = ConsoleActivity.Idle,
                workspace = response.workspace ?: current.workspace,
                plot = newPlot ?: current.plot,
                preview = response.preview,
                showLatex = false,
                failure = plotFailure,
                lines = if (plotFailure != null && !quiet) {
                    appendBounded(
                        current.lines,
                        ConsoleLine(plotFailure.message, ConsoleLineKind.ERROR),
                    )
                } else {
                    current.lines
                },
            )
        }
        plotFailure?.let(onError)
    }

    private fun showFailure(
        failure: OctaveFailure,
        quiet: Boolean,
        onError: (OctaveFailure) -> Unit,
    ) {
        _state.update { current ->
            current.copy(
                activity = ConsoleActivity.Idle,
                failure = failure,
                lines = if (!quiet && failure.code == OctaveFailureCode.EXECUTION_FAILED) {
                    appendBounded(current.lines, ConsoleLine(failure.message, ConsoleLineKind.ERROR))
                } else {
                    current.lines
                },
            )
        }
        onError(failure)
    }

    /** Reads bounded same-UID plot output and always removes the per-request file. */
    private suspend fun readPlot(response: OctaveResponse): Pair<OctaveFigure?, OctaveFailure?> {
        if (response.plotPath == null && response.plotSpec == null) return null to null
        return withContext(Dispatchers.IO) {
            val path = response.plotPath
            val raw = if (path != null) {
                val file = File(path)
                try {
                    if (!file.isFile) {
                        return@withContext null to plotFailure("Octave plot file is missing", path)
                    }
                    if (file.length() > MAX_PLOT_BYTES) {
                        return@withContext null to plotFailure(
                            "Octave plot is too large",
                            "path=$path\nbytes=${file.length()}\nlimit=$MAX_PLOT_BYTES",
                        )
                    }
                    file.readText()
                } catch (error: Exception) {
                    return@withContext null to plotFailure("Unable to read Octave plot", error.message)
                } finally {
                    runCatching { file.delete() }
                }
            } else {
                response.plotSpec
            }
            if (raw == null) return@withContext null to null
            val figure = OctaveFigure.fromJson(raw)
                ?: return@withContext null to plotFailure("Invalid Octave plot response", raw.take(4_096))
            if (path != null && (figure.protocolVersion != 1 || figure.requestId != response.id)) {
                return@withContext null to plotFailure(
                    "Octave plot response does not match the request",
                    "expected=${response.id} actual=${figure.requestId} version=${figure.protocolVersion}",
                )
            }
            figure to null
        }
    }

    private fun plotFailure(message: String, details: String?): OctaveFailure = OctaveFailure(
        OctaveFailureCode.PROTOCOL_ERROR,
        OctaveFailureStage.RESPONSE,
        message,
        details,
    )

    private fun deletePlotArtifact(response: OctaveResponse?) {
        response?.plotPath?.let { path -> runCatching { File(path).delete() } }
    }

    private fun isCurrent(expectedGeneration: Long, requestId: String): Boolean =
        generation == expectedGeneration && activeRequestId == requestId

    private fun appendBounded(lines: List<ConsoleLine>, line: ConsoleLine): List<ConsoleLine> {
        val result = (lines + line).takeLast(MAX_CONSOLE_LINES).toMutableList()
        var characters = result.sumOf { it.text.length.coerceAtMost(MAX_CONSOLE_CHARS + 1) }
        while (result.isNotEmpty() && characters > MAX_CONSOLE_CHARS) {
            characters -= result.removeAt(0).text.length.coerceAtMost(MAX_CONSOLE_CHARS + 1)
        }
        return result
    }

    private data class PendingTerminal(
        val response: OctaveResponse,
        val quiet: Boolean,
        val onError: (OctaveFailure) -> Unit,
    )

    companion object {
        private const val MAX_PLOT_BYTES = 4L * 1024L * 1024L
        private const val MAX_CONSOLE_CHARS = 2 * 1024 * 1024
        private const val MAX_CONSOLE_LINES = 4_096
        private const val DEADLINE_CANCEL_ATTEMPTS = 3
        private const val DEADLINE_CANCEL_RETRY_MS = 1_000L
    }
}

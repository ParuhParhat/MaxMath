package com.paruh.maxmath.engine

import java.io.BufferedWriter
import java.io.File
import java.io.InputStream
import java.io.InputStreamReader
import java.io.OutputStream
import java.io.OutputStreamWriter
import java.nio.charset.StandardCharsets
import java.util.UUID
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.thread
import kotlin.concurrent.withLock
import org.json.JSONObject

/** Immutable launch configuration for one generation of the Octave child process. */
internal data class OctaveSessionConfig(
    val execPath: String,
    val libDir: String,
    val octaveHome: String,
    val bridgeDir: String,
    val workDir: String,
    val homeDir: String,
    val tmpDir: String,
    val outDir: String,
)

/** The process seam used by the production adapter and deterministic JVM tests. */
internal interface OctaveChildProcess {
    val stdin: OutputStream
    val stdout: InputStream
    val isAlive: Boolean
    val pid: Long
    fun destroyForcibly()
    fun waitFor(timeoutMs: Long): Boolean
    fun exitCodeOrNull(): Int?
}

internal fun interface OctaveProcessFactory {
    fun start(command: List<String>, environment: Map<String, String>): OctaveChildProcess
}

internal enum class OctaveSessionFailureKind {
    NOT_STARTED,
    START,
    EXECUTION,
    CANCELLED,
    TIMEOUT,
    MEMORY,
    EXITED,
    IO,
    PROTOCOL,
}

internal data class OctaveSessionFailure(
    val kind: OctaveSessionFailureKind,
    val message: String,
    val details: String? = null,
    val exitCode: Int? = null,
)

internal data class OctaveSessionStart(
    val ok: Boolean,
    val failure: OctaveSessionFailure? = null,
)

internal data class OctaveSessionResult(
    val output: String = "",
    val protocolLines: List<String> = emptyList(),
    val errorText: String? = null,
    val plotFile: File? = null,
    val truncated: Boolean = false,
    val failure: OctaveSessionFailure? = null,
) {
    val ok: Boolean get() = failure == null && errorText == null
}

/**
 * A single generation of a persistent Octave REPL.
 *
 * The module deliberately exposes only start/execute/cancel/close. Process ownership,
 * sentinel framing, reader/RSS threads, EOF signalling, output limits and cleanup all stay
 * behind that interface. A failed generation is never reused by its caller.
 */
internal class OctaveSession(
    private val config: OctaveSessionConfig,
    private val processFactory: OctaveProcessFactory = SystemOctaveProcessFactory,
    private val rssReader: (Long) -> Long = ::readProcessRssKb,
) {
    private sealed interface ReadEvent {
        data class Line(val text: String) : ReadEvent
        data class Eof(val exitCode: Int?) : ReadEvent
        data class Failure(val message: String) : ReadEvent
    }

    private val executeLock = ReentrantLock()
    private val closeLock = Any()
    private val events = LinkedBlockingQueue<ReadEvent>(MAX_QUEUED_EVENTS)
    private val activeRequestId = AtomicReference<String?>(null)
    private val cancelledRequestId = AtomicReference<String?>(null)
    private val memoryKilled = AtomicBoolean(false)
    private val closed = AtomicBoolean(false)
    private val commandSequence = AtomicLong(0L)
    private val generationToken = UUID.randomUUID().toString().replace("-", "")

    @Volatile private var process: OctaveChildProcess? = null
    @Volatile private var writer: BufferedWriter? = null
    @Volatile private var readerThread: Thread? = null
    @Volatile private var rssThread: Thread? = null
    @Volatile private var ready = false

    fun start(requestId: String = BOOT_REQUEST_ID): OctaveSessionStart {
        if (closed.get()) {
            return OctaveSessionStart(
                ok = false,
                failure = OctaveSessionFailure(
                    OctaveSessionFailureKind.NOT_STARTED,
                    "Octave session generation is closed",
                ),
            )
        }
        synchronized(closeLock) {
            if (ready && process?.isAlive == true) return OctaveSessionStart(ok = true)
            if (process != null) {
                return OctaveSessionStart(
                    ok = false,
                    failure = OctaveSessionFailure(
                        OctaveSessionFailureKind.START,
                        "Octave session is already starting",
                    ),
                )
            }
            val child = try {
                processFactory.start(buildCommand(), buildEnvironment())
            } catch (e: Exception) {
                resetFailedStart()
                return OctaveSessionStart(
                    ok = false,
                    failure = OctaveSessionFailure(
                        OctaveSessionFailureKind.START,
                        "Unable to launch Octave",
                        e.message,
                    ),
                )
            }
            try {
                process = child
                writer = BufferedWriter(OutputStreamWriter(child.stdin, StandardCharsets.UTF_8))
                events.clear()
                memoryKilled.set(false)
                startReader(child)
                startRssMonitor(child)
            } catch (e: Exception) {
                abortStartup(child)
                return OctaveSessionStart(
                    ok = false,
                    failure = OctaveSessionFailure(
                        OctaveSessionFailureKind.START,
                        "Unable to initialize Octave process streams",
                        e.message,
                        child.exitCodeOrNull(),
                    ),
                )
            }
        }

        val boot = executeInternal(
            requestId = requestId,
            command = "1;",
            timeoutMs = BOOT_TIMEOUT_MS,
            onOutput = {},
        )
        if (!boot.ok || process?.isAlive != true) {
            val failure = boot.failure ?: OctaveSessionFailure(
                OctaveSessionFailureKind.PROTOCOL,
                "Octave startup handshake failed",
                boot.errorText ?: boot.output.takeLast(STARTUP_DETAIL_CHARS),
                process?.exitCodeOrNull(),
            )
            close()
            return OctaveSessionStart(ok = false, failure = failure.withStartupDetails(boot))
        }
        ready = true
        return OctaveSessionStart(ok = true)
    }

    fun execute(
        requestId: String,
        command: String,
        timeoutMs: Long,
        onOutput: (String) -> Unit,
    ): OctaveSessionResult {
        if (!ready || process?.isAlive != true) {
            return OctaveSessionResult(
                failure = OctaveSessionFailure(
                    OctaveSessionFailureKind.NOT_STARTED,
                    "Octave session is not ready",
                    exitDetails(),
                    process?.exitCodeOrNull(),
                ),
            )
        }
        return executeInternal(requestId, command, timeoutMs, onOutput)
    }

    /** Cancels only the matching active request and never waits for the execution lock. */
    fun cancel(requestId: String): Boolean {
        val active = activeRequestId.get()
        if (active != null && active != requestId) return false
        cancelledRequestId.set(requestId)
        if (active == requestId) process?.destroyForcibly()
        return true
    }

    fun isUsable(): Boolean = ready && process?.isAlive == true

    /** Called after the service has closed cancellation admission for this request ID. */
    internal fun clearCancellation(requestId: String) {
        cancelledRequestId.clearOctaveRequest(requestId)
    }

    fun close() {
        if (!closed.compareAndSet(false, true)) return
        val child: OctaveChildProcess?
        val reader: Thread?
        val rss: Thread?
        synchronized(closeLock) {
            ready = false
            child = process
            reader = readerThread
            rss = rssThread
            process = null
            writer = null
            readerThread = null
            rssThread = null
        }
        runCatching { child?.stdin?.close() }
        runCatching { child?.stdout?.close() }
        if (child?.isAlive == true) runCatching { child.destroyForcibly() }
        runCatching { child?.waitFor(PROCESS_STOP_TIMEOUT_MS) }
        reader?.interrupt()
        rss?.interrupt()
        joinUnlessCurrent(reader)
        joinUnlessCurrent(rss)
        events.clear()
        activeRequestId.set(null)
        cancelledRequestId.set(null)
        memoryKilled.set(false)
    }

    /** Tears down a partially initialized child without permanently closing this generation. */
    private fun abortStartup(child: OctaveChildProcess) {
        val reader: Thread?
        val rss: Thread?
        synchronized(closeLock) {
            ready = false
            reader = readerThread
            rss = rssThread
            process = null
            writer = null
            readerThread = null
            rssThread = null
        }
        runCatching { child.stdin.close() }
        runCatching { child.stdout.close() }
        if (child.isAlive) runCatching { child.destroyForcibly() }
        runCatching { child.waitFor(PROCESS_STOP_TIMEOUT_MS) }
        reader?.interrupt()
        rss?.interrupt()
        joinUnlessCurrent(reader)
        joinUnlessCurrent(rss)
        events.clear()
        activeRequestId.set(null)
        cancelledRequestId.set(null)
        memoryKilled.set(false)
    }

    private fun resetFailedStart() {
        synchronized(closeLock) {
            ready = false
            process = null
            writer = null
            readerThread = null
            rssThread = null
        }
        events.clear()
        activeRequestId.set(null)
        cancelledRequestId.set(null)
        memoryKilled.set(false)
    }

    private fun executeInternal(
        requestId: String,
        command: String,
        timeoutMs: Long,
        onOutput: (String) -> Unit,
    ): OctaveSessionResult = executeLock.withLock {
        val child = process ?: return@withLock notStarted()
        val output = BoundedUtf8Buffer(MAX_OUTPUT_BYTES)
        val protocol = mutableListOf<String>()
        var protocolChars = 0
        val error = StringBuilder()
        var collectingError = false
        val stream = BoundedStreamEmitter(
            maxPayloadBytes = MAX_STREAM_PAYLOAD_BYTES,
            maxChunkBytes = MAX_STREAM_CHUNK_BYTES,
            truncationNotice = OUTPUT_TRUNCATED_NOTICE,
            consumer = onOutput,
        )
        val safeId = requestId.replace(Regex("[^A-Za-z0-9_.-]"), "_")
        val outDirectory = File(config.outDir)
        if (!outDirectory.isDirectory && !outDirectory.mkdirs()) {
            return@withLock OctaveSessionResult(
                failure = OctaveSessionFailure(
                    OctaveSessionFailureKind.IO,
                    "Unable to create Octave plot output directory",
                    outDirectory.absolutePath,
                ),
            )
        }
        val plotFile = File(config.outDir, "plot_$safeId.json")
        if (plotFile.exists() && !plotFile.delete()) {
            return@withLock OctaveSessionResult(
                failure = OctaveSessionFailure(
                    OctaveSessionFailureKind.IO,
                    "Unable to replace stale Octave plot artifact",
                    plotFile.absolutePath,
                ),
            )
        }
        val sentinel = "$SENTINEL_PREFIX${generationToken}_${commandSequence.incrementAndGet()}"
        val script = buildString {
            if (command.isNotBlank()) append(command).append('\n')
            append("try\n")
            append("maxmath_flush('")
                .append(octaveQuote(plotFile.absolutePath))
                .append("','")
                .append(octaveQuote(requestId))
                .append("')\n")
            append("maxmath_whos('")
                .append(octaveQuote(requestId))
                .append("')\n")
            append("catch __maxmath_finalize_error\n")
            append("maxmath_emit_error(__maxmath_finalize_error,'")
                .append(octaveQuote(requestId))
                .append("')\n")
            append("end_try_catch\n")
            append("clear('__maxmath_finalize_error')\n")
            append("__maxmath_print_count = printf('\\n")
                .append(sentinel)
                .append("\\n');\n")
            append("__maxmath_flush_status = fflush(stdout);\n")
            append("clear __maxmath_print_count __maxmath_flush_status\n")
        }
        activeRequestId.set(requestId)
        if (cancelledRequestId.get() == requestId) {
            activeRequestId.clearOctaveRequest(requestId)
            return@withLock OctaveSessionResult(
                failure = OctaveSessionFailure(
                    OctaveSessionFailureKind.CANCELLED,
                    "Octave request was cancelled before execution",
                ),
            )
        }

        try {
            val currentWriter = writer ?: return@withLock notStarted()
            currentWriter.write(script)
            currentWriter.flush()
        } catch (e: Exception) {
            val failure = OctaveSessionFailure(
                OctaveSessionFailureKind.IO,
                "Unable to write to Octave",
                e.message,
                child.exitCodeOrNull(),
            )
            close()
            return@withLock OctaveSessionResult(failure = failure)
        }

        val deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMs.coerceAtLeast(1L))
        try {
            while (true) {
                if (cancelledRequestId.get() == requestId) {
                    val result = terminalFailure(
                        kind = OctaveSessionFailureKind.CANCELLED,
                        message = "Octave request was cancelled",
                        output = output,
                        protocol = protocol,
                        error = error,
                        child = child,
                    )
                    close()
                    return@withLock result
                }
                val remainingNanos = deadline - System.nanoTime()
                if (remainingNanos <= 0L) {
                    val result = terminalFailure(
                        kind = OctaveSessionFailureKind.TIMEOUT,
                        message = "Octave request timed out after ${timeoutMs}ms",
                        output = output,
                        protocol = protocol,
                        error = error,
                        child = child,
                    )
                    close()
                    return@withLock result
                }
                when (val event = events.poll(
                    minOf(TimeUnit.NANOSECONDS.toMillis(remainingNanos).coerceAtLeast(1L), POLL_MS),
                    TimeUnit.MILLISECONDS,
                )) {
                    null -> {
                        stream.flush()
                        if (!child.isAlive) {
                            val kind = if (memoryKilled.get()) {
                                OctaveSessionFailureKind.MEMORY
                            } else {
                                OctaveSessionFailureKind.EXITED
                            }
                            val result = terminalFailure(
                                kind,
                                if (kind == OctaveSessionFailureKind.MEMORY) {
                                    "Octave exceeded the 1.5 GB memory limit"
                                } else {
                                    "Octave process exited unexpectedly"
                                },
                                output,
                                protocol,
                                error,
                                child,
                            )
                            close()
                            return@withLock result
                        }
                    }
                    is ReadEvent.Line -> {
                        val line = event.text
                        if (line == sentinel) {
                            stream.flush()
                            break
                        }
                        val protocolPrefix = PROTOCOL_PREFIXES.firstOrNull { prefix ->
                            line.startsWith(prefix)
                        }
                        if (protocolPrefix != null && protocolLineMatchesRequest(
                                line,
                                protocolPrefix,
                                requestId,
                            )
                        ) {
                            if (protocolChars + line.length <= MAX_PROTOCOL_CHARS) {
                                protocol += line
                                protocolChars += line.length
                            } else {
                                val result = terminalFailure(
                                    OctaveSessionFailureKind.PROTOCOL,
                                    "Structured Octave response exceeded 320 KiB",
                                    output,
                                    protocol,
                                    error,
                                    child,
                                )
                                close()
                                return@withLock result
                            }
                            if (line.startsWith(ERROR_PREFIX) && line.length <= MAX_PROTOCOL_CHARS) {
                                collectingError = true
                                error.append(line.removePrefix(ERROR_PREFIX)).append('\n')
                            }
                            continue
                        }
                        if (line.startsWith("error:")) {
                            collectingError = true
                            if (error.length < MAX_ERROR_CHARS) error.append(line).append('\n')
                        } else if (collectingError && isErrorContinuation(line)) {
                            if (error.length < MAX_ERROR_CHARS) error.append(line).append('\n')
                        } else {
                            collectingError = false
                            output.appendLine(line)
                            stream.append(line + "\n")
                        }
                    }
                    is ReadEvent.Eof -> {
                        val kind = when {
                            cancelledRequestId.get() == requestId -> OctaveSessionFailureKind.CANCELLED
                            memoryKilled.get() -> OctaveSessionFailureKind.MEMORY
                            else -> OctaveSessionFailureKind.EXITED
                        }
                        val result = terminalFailure(
                            kind = kind,
                            message = when (kind) {
                                OctaveSessionFailureKind.CANCELLED -> "Octave request was cancelled"
                                OctaveSessionFailureKind.MEMORY -> "Octave exceeded the 1.5 GB memory limit"
                                else -> "Octave process exited unexpectedly"
                            },
                            output = output,
                            protocol = protocol,
                            error = error,
                            child = child,
                            exitCode = event.exitCode ?: child.exitCodeOrNull(),
                        )
                        close()
                        return@withLock result
                    }
                    is ReadEvent.Failure -> {
                        val result = terminalFailure(
                            OctaveSessionFailureKind.IO,
                            "Unable to read Octave output",
                            output,
                            protocol,
                            error,
                            child,
                            details = event.message,
                        )
                        close()
                        return@withLock result
                    }
                }
            }
        } catch (e: InterruptedException) {
            Thread.currentThread().interrupt()
            val result = terminalFailure(
                OctaveSessionFailureKind.CANCELLED,
                "Octave request was interrupted",
                output,
                protocol,
                error,
                child,
                details = e.message,
            )
            close()
            return@withLock result
        } finally {
            stream.flush()
            activeRequestId.clearOctaveRequest(requestId)
            cancelledRequestId.clearOctaveRequest(requestId)
        }

        val errorText = error.toString().trim().ifBlank { null }
        if (errorText != null) runCatching { plotFile.delete() }
        OctaveSessionResult(
            output = output.toString(),
            protocolLines = protocol,
            errorText = errorText,
            plotFile = plotFile.takeIf { errorText == null && it.isFile && it.length() > 0L },
            truncated = output.truncated,
        )
    }

    private fun startReader(child: OctaveChildProcess) {
        readerThread = thread(name = "octave-reader-$generationToken", isDaemon = true) {
            try {
                InputStreamReader(child.stdout, StandardCharsets.UTF_8).use { reader ->
                    val line = StringBuilder()
                    val buffer = CharArray(READER_BUFFER_CHARS)
                    while (!Thread.currentThread().isInterrupted) {
                        val count = reader.read(buffer)
                        if (count < 0) break
                        for (index in 0 until count) {
                            val char = buffer[index]
                            if (char == '\n') {
                                events.put(ReadEvent.Line(line.removeTrailingCarriageReturn()))
                                line.clear()
                            } else {
                                line.append(char)
                                if (line.length >= MAX_LINE_CHARS) {
                                    events.put(ReadEvent.Line(line.toString()))
                                    line.clear()
                                }
                            }
                        }
                    }
                    if (line.isNotEmpty()) {
                        events.put(ReadEvent.Line(line.removeTrailingCarriageReturn()))
                    }
                }
            } catch (e: InterruptedException) {
                Thread.currentThread().interrupt()
            } catch (e: Exception) {
                events.offer(ReadEvent.Failure(e.message ?: e.javaClass.simpleName))
            } finally {
                events.offer(ReadEvent.Eof(child.exitCodeOrNull()))
            }
        }
    }

    private fun isErrorContinuation(line: String): Boolean =
        line.isBlank() || line.startsWith(" ") || line.startsWith("called from", ignoreCase = true)

    /** Only a valid v1 JSON envelope for this request may consume a reserved stdout prefix. */
    private fun protocolLineMatchesRequest(
        line: String,
        prefix: String,
        requestId: String,
    ): Boolean = runCatching {
        val payload = line.removePrefix(prefix).trim()
        val obj = JSONObject(payload)
        requireOctaveProtocolVersion(obj)
        obj.optString("requestId") == requestId
    }.getOrDefault(false)

    private fun startRssMonitor(child: OctaveChildProcess) {
        rssThread = thread(name = "octave-rss-$generationToken", isDaemon = true) {
            try {
                while (child.isAlive && !Thread.currentThread().isInterrupted) {
                    if (rssReader(child.pid) > RSS_CAP_KB) {
                        memoryKilled.set(true)
                        child.destroyForcibly()
                        break
                    }
                    Thread.sleep(RSS_POLL_MS)
                }
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
            }
        }
    }

    private fun buildCommand(): List<String> = listOf(
        config.execPath,
        "--no-gui",
        "--quiet",
        "--no-init-file",
        "--no-window-system",
        "--no-history",
        "--no-line-editing",
        "--persist",
        "--eval",
        "PS1('');PS2('');PS4('');" +
            "addpath('${octaveQuote(config.bridgeDir)}');" +
            "addpath('${octaveQuote(config.bridgeDir)}/private');" +
            "maxmath_init('${octaveQuote(config.bridgeDir)}','${octaveQuote(config.workDir)}')",
    )

    private fun buildEnvironment(): Map<String, String> = mapOf(
        "LD_LIBRARY_PATH" to config.libDir,
        "OCTAVE_HOME" to config.octaveHome,
        "OCTAVE_EXEC_HOME" to config.octaveHome,
        "OCTAVE_HISTFILE" to "/dev/null",
        "HOME" to config.homeDir,
        "TMPDIR" to config.tmpDir,
        "PAGER" to "cat",
        "TERM" to "dumb",
        "LANG" to "C.UTF-8",
        "LC_ALL" to "C.UTF-8",
    )

    private fun terminalFailure(
        kind: OctaveSessionFailureKind,
        message: String,
        output: BoundedUtf8Buffer,
        protocol: List<String>,
        error: StringBuilder,
        child: OctaveChildProcess,
        exitCode: Int? = child.exitCodeOrNull(),
        details: String? = null,
    ): OctaveSessionResult {
        val errorText = error.toString().trim().ifBlank { null }
        val diagnostic = details ?: buildString {
            errorText?.let { append(it).append('\n') }
            append(output.toString().takeLast(STARTUP_DETAIL_CHARS))
        }.trim().takeLast(STARTUP_DETAIL_CHARS).ifBlank { exitDetails() }
        return OctaveSessionResult(
            output = output.toString(),
            protocolLines = protocol,
            errorText = errorText,
            truncated = output.truncated,
            failure = OctaveSessionFailure(kind, message, diagnostic, exitCode),
        )
    }

    private fun OctaveSessionFailure.withStartupDetails(result: OctaveSessionResult): OctaveSessionFailure =
        copy(
            details = buildString {
                details?.let { append(it).append('\n') }
                result.errorText?.let { append(it).append('\n') }
                append(result.output.takeLast(STARTUP_DETAIL_CHARS))
            }.trim().takeLast(STARTUP_DETAIL_CHARS).takeIf { it.isNotBlank() },
            exitCode = exitCode ?: process?.exitCodeOrNull(),
        )

    private fun notStarted() = OctaveSessionResult(
        failure = OctaveSessionFailure(
            OctaveSessionFailureKind.NOT_STARTED,
            "Octave session is not ready",
            exitDetails(),
            process?.exitCodeOrNull(),
        ),
    )

    private fun exitDetails(): String = process?.exitCodeOrNull()?.let { "exitCode=$it" } ?: ""

    private fun joinUnlessCurrent(target: Thread?) {
        if (target != null && target !== Thread.currentThread()) {
            runCatching { target.join(THREAD_JOIN_TIMEOUT_MS) }
        }
    }

    companion object {
        internal const val MAX_OUTPUT_BYTES = 1024 * 1024
        internal const val MAX_STREAM_CHUNK_BYTES = 32 * 1024
        private const val OUTPUT_TRUNCATED_NOTICE = "[Octave output truncated after 1 MiB]\n"
        private val MAX_STREAM_PAYLOAD_BYTES = MAX_OUTPUT_BYTES -
            OUTPUT_TRUNCATED_NOTICE.toByteArray(StandardCharsets.UTF_8).size
        private const val MAX_PROTOCOL_CHARS = 320 * 1024
        private const val MAX_ERROR_CHARS = 64 * 1024
        private const val STARTUP_DETAIL_CHARS = 16 * 1024
        private const val BOOT_REQUEST_ID = "__boot__"
        private const val BOOT_TIMEOUT_MS = 60_000L
        private const val PROCESS_STOP_TIMEOUT_MS = 2_000L
        private const val THREAD_JOIN_TIMEOUT_MS = 2_000L
        private const val POLL_MS = 250L
        private const val MAX_QUEUED_EVENTS = 16
        private const val READER_BUFFER_CHARS = 8 * 1024
        private const val MAX_LINE_CHARS = MAX_PROTOCOL_CHARS + 4 * 1024
        private const val RSS_POLL_MS = 2_000L
        private const val RSS_CAP_KB = 1_500_000L
        private const val SENTINEL_PREFIX = "__MAXMATH_DONE__"
        private const val ERROR_PREFIX = "MAXMATH_ERROR "
        private val PROTOCOL_PREFIXES = listOf(
            "MAXMATH_WHOS ",
            "MAXMATH_PREVIEW ",
            "MAXMATH_ERROR ",
        )
    }
}

private fun StringBuilder.removeTrailingCarriageReturn(): String {
    if (isNotEmpty() && this[lastIndex] == '\r') setLength(length - 1)
    return toString()
}

private object SystemOctaveProcessFactory : OctaveProcessFactory {
    override fun start(command: List<String>, environment: Map<String, String>): OctaveChildProcess {
        val builder = ProcessBuilder(command)
            .directory(File(environment.getValue("HOME")).parentFile)
            .redirectErrorStream(true)
        builder.environment().putAll(environment)
        return SystemOctaveChildProcess(builder.start())
    }
}

private class SystemOctaveChildProcess(private val delegate: Process) : OctaveChildProcess {
    override val stdin: OutputStream get() = delegate.outputStream
    override val stdout: InputStream get() = delegate.inputStream
    override val isAlive: Boolean get() = delegate.isAlive
    override val pid: Long get() = runCatching {
        delegate.javaClass.getMethod("pid").invoke(delegate) as Long
    }.getOrDefault(-1L)

    override fun destroyForcibly() {
        delegate.destroyForcibly()
    }

    override fun waitFor(timeoutMs: Long): Boolean = delegate.waitFor(timeoutMs, TimeUnit.MILLISECONDS)

    override fun exitCodeOrNull(): Int? = if (delegate.isAlive) null else runCatching {
        delegate.exitValue()
    }.getOrNull()
}

private class BoundedUtf8Buffer(private val maxBytes: Int) {
    private val text = StringBuilder()
    private var bytes = 0
    var truncated: Boolean = false
        private set

    fun appendLine(line: String) {
        append(line)
        append("\n")
    }

    private fun append(value: String) {
        var offset = 0
        while (offset < value.length) {
            val codePoint = value.codePointAt(offset)
            val chars = String(Character.toChars(codePoint))
            val encoded = chars.toByteArray(StandardCharsets.UTF_8)
            if (bytes + encoded.size > maxBytes) {
                truncated = true
                return
            }
            text.append(chars)
            bytes += encoded.size
            offset += Character.charCount(codePoint)
        }
    }

    override fun toString(): String = text.toString()
}

private class BoundedStreamEmitter(
    private val maxPayloadBytes: Int,
    private val maxChunkBytes: Int,
    private val truncationNotice: String,
    private val consumer: (String) -> Unit,
) {
    private val chunk = StringBuilder()
    private var chunkBytes = 0
    private var payloadBytes = 0
    private var truncated = false

    fun append(value: String) {
        if (value.isEmpty() || truncated) return
        var offset = 0
        while (offset < value.length) {
            val codePoint = value.codePointAt(offset)
            val chars = String(Character.toChars(codePoint))
            val size = chars.toByteArray(StandardCharsets.UTF_8).size
            if (payloadBytes + size > maxPayloadBytes) {
                notifyTruncated()
                return
            }
            if (chunkBytes + size > maxChunkBytes && chunk.isNotEmpty()) flush()
            chunk.append(chars)
            chunkBytes += size
            payloadBytes += size
            offset += Character.charCount(codePoint)
        }
    }

    fun flush() {
        if (chunk.isEmpty()) return
        consumer(chunk.toString())
        chunk.clear()
        chunkBytes = 0
    }

    private fun notifyTruncated() {
        if (truncated) return
        truncated = true
        flush()
        consumer(truncationNotice)
    }
}

private fun octaveQuote(value: String): String = value.replace("'", "''")

private fun readProcessRssKb(pid: Long): Long {
    if (pid <= 0L) return 0L
    return try {
        File("/proc/$pid/status").useLines { lines ->
            lines.firstOrNull { it.startsWith("VmRSS:") }
                ?.split(Regex("\\s+"))
                ?.getOrNull(1)
                ?.toLongOrNull()
                ?: 0L
        }
    } catch (_: Exception) {
        0L
    }
}

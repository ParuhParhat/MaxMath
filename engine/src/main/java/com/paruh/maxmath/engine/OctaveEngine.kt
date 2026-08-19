package com.paruh.maxmath.engine

import android.content.Context
import android.util.Log
import com.paruh.maxmath.engine.OctaveInstaller.OctaveInstallInfo
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.atomic.AtomicReference
import java.util.concurrent.locks.ReentrantLock

/**
 * Process-independent facade for the persistent Octave session.
 *
 * Installation and session construction are serialized, execution is single-flight, while
 * cancellation deliberately bypasses every execution lock so it can terminate a blocked child.
 */
object OctaveEngine {
    private const val LOG_TAG = "OctaveEngine"
    private const val DEFAULT_TIMEOUT_MS = 120_000L

    private val installLock = Any()
    private val sessionLock = Any()
    private val executeLock = ReentrantLock()
    private val activeRequestId = AtomicReference<String?>(null)
    private val cancelledRequestId = AtomicReference<String?>(null)

    @Volatile private var appContext: Context? = null
    @Volatile private var installInfo: OctaveInstallInfo? = null
    @Volatile private var session: OctaveSession? = null

    /** Stores application context without doing I/O; call from OctaveService.onCreate. */
    fun configure(context: Context) {
        appContext = context.applicationContext
    }

    /** Compatibility entry point which also performs the startup handshake. */
    fun init(context: Context): String? {
        configure(context)
        return ensureSession("__init__")?.message
    }

    fun eval(
        task: OctaveTask,
        id: String,
        onStarted: () -> Unit = {},
        onOutput: (String) -> Unit = {},
        timeoutMs: Long = DEFAULT_TIMEOUT_MS,
    ): OctaveResponse {
        if (!executeLock.tryLock()) {
            return failed(
                id,
                OctaveFailureCode.BUSY,
                OctaveFailureStage.REQUEST,
                "Octave 正在执行另一项任务",
            )
        }
        activeRequestId.set(id)
        try {
            if (isCancelled(id)) return cancelled(id)
            val startupFailure = ensureSession(id)
            if (startupFailure != null) return OctaveResponse.failed(id, startupFailure)
            if (isCancelled(id)) {
                session?.cancel(id)
                return cancelled(id)
            }

            val prepared = try {
                prepareCommand(task, id)
            } catch (e: Exception) {
                return failed(
                    id,
                    OctaveFailureCode.IO_ERROR,
                    OctaveFailureStage.EXECUTION,
                    "无法准备 Octave 任务",
                    e.describe(),
                )
            }
            val current = session ?: return failed(
                id,
                OctaveFailureCode.START_FAILED,
                OctaveFailureStage.STARTUP,
                "Octave 会话未启动",
            )
            onStarted()
            val outcome = try {
                current.execute(id, prepared.command, timeoutMs, onOutput)
            } finally {
                prepared.cleanupFile?.delete()
            }
            if (outcome.failure != null) {
                Log.e(
                    LOG_TAG,
                    "session failure id=$id kind=${outcome.failure.kind} " +
                        "exitCode=${outcome.failure.exitCode} details=${outcome.failure.details.orEmpty()}",
                )
                discardSession(current)
                return OctaveResponse.failed(
                    id = id,
                    failure = outcome.failure.toPublicFailure(),
                    output = "",
                )
            }

            val workspace = parseWorkspace(outcome.protocolLines, id)
            val preview = if (task is OctavePreviewTask) {
                parsePreview(outcome.protocolLines, id)
            } else {
                null
            }
            val protocolFailure = parseProtocolFailure(outcome.protocolLines, id)
            val displayName = (task as? OctaveSourceFileTask)?.displayName
            val normalizedProtocolFailure = protocolFailure?.let { failure ->
                val sourcePath = prepared.cleanupFile?.absolutePath
                val locationPath = failure.location?.file
                val isRequestSource = sourcePath != null && locationPath != null &&
                    (locationPath == sourcePath || File(locationPath).name == File(sourcePath).name)
                if (displayName != null && failure.location != null && isRequestSource) {
                    failure.copy(location = failure.location.copy(file = displayName))
                } else {
                    failure
                }
            }
            val scriptLocation = normalizedProtocolFailure?.location ?: parseScriptLocation(outcome.errorText)
            val errorText = buildString {
                outcome.errorText?.let { append(it.trim()) }
                scriptLocation?.let { location ->
                    if (isNotEmpty()) append('\n')
                    append("script=").append(location.file).append(" line=").append(location.line)
                }
            }.ifBlank { null }
            val commandFailure = normalizedProtocolFailure ?: errorText?.let {
                OctaveFailure(
                    code = OctaveFailureCode.EXECUTION_FAILED,
                    stage = OctaveFailureStage.EXECUTION,
                    message = it.lineSequence().firstOrNull().orEmpty().ifBlank { "Octave 执行失败" },
                    details = it,
                )
            } ?: if (task is OctavePreviewTask && preview == null) {
                OctaveFailure(
                    code = OctaveFailureCode.PROTOCOL_ERROR,
                    stage = OctaveFailureStage.RESPONSE,
                    message = "Octave 变量预览响应缺失或损坏",
                )
            } else if (workspace == null) {
                OctaveFailure(
                    code = OctaveFailureCode.PROTOCOL_ERROR,
                    stage = OctaveFailureStage.RESPONSE,
                    message = "Octave 工作区响应缺失或损坏",
                )
            } else {
                null
            }
            val plot = validatePlotArtifact(outcome.plotFile, id, commandFailure == null)
            val failure = commandFailure ?: plot.failure
            return OctaveResponse(
                id = id,
                ok = failure == null,
                output = "",
                plotSpec = null,
                workspace = workspace,
                preview = preview,
                error = failure?.message,
                failure = failure,
                plotPath = plot.path,
            )
        } catch (e: Exception) {
            val current = session
            discardSession(current)
            return failed(
                id,
                OctaveFailureCode.UNKNOWN,
                OctaveFailureStage.EXECUTION,
                "Octave 引擎内部错误",
                e.describe(),
            )
        } finally {
            activeRequestId.clearOctaveRequest(id)
            cancelledRequestId.clearOctaveRequest(id)
            executeLock.unlock()
        }
    }

    /** Cancels only the matching request, without acquiring [executeLock]. */
    fun cancel(requestId: String): Boolean {
        if (activeRequestId.get() != requestId) return false
        cancelledRequestId.set(requestId)
        session?.cancel(requestId)
        return true
    }

    /** Service-only bridge for the accepted-but-not-yet-entered worker window. */
    internal fun cancelScheduled(requestId: String): Boolean {
        val active = activeRequestId.get()
        if (active != null && active != requestId) return false
        cancelledRequestId.set(requestId)
        if (active == requestId) session?.cancel(requestId)
        return true
    }

    /** Clears a queued cancellation after the service has reaped or skipped that request. */
    internal fun clearScheduledCancellation(requestId: String) {
        cancelledRequestId.clearOctaveRequest(requestId)
        session?.clearCancellation(requestId)
    }

    fun stop() {
        val old = synchronized(sessionLock) {
            val value = session
            session = null
            value
        }
        old?.close()
        activeRequestId.set(null)
        cancelledRequestId.set(null)
        // Runtime metadata remains valid for the lifetime of the isolated app process. Keeping
        // it avoids re-hashing the large immutable JNI closure after every 60-second idle stop.
    }

    private fun ensureSession(requestId: String): OctaveFailure? {
        session?.takeIf { it.isUsable() }?.let { return null }
        synchronized(sessionLock) {
            session?.takeIf { it.isUsable() }?.let { return null }
            session?.close()
            session = null
            if (isCancelled(requestId)) {
                return cancellationFailure()
            }
            ensureInstalled()?.let { failure -> return failure }
            if (isCancelled(requestId)) return cancellationFailure()
            val config = installInfo ?: return OctaveFailure(
                OctaveFailureCode.START_FAILED,
                OctaveFailureStage.STARTUP,
                "Octave 运行时安装信息缺失",
            )
            cleanupPlotArtifacts(config.outDir)
            val created = OctaveSession(config.toSessionConfig())
            session = created // Publish before start so a matching cancel can reach boot.
            val boot = created.start(requestId)
            if (!boot.ok) {
                if (session === created) session = null
                created.close()
                return boot.failure?.toPublicFailure(startup = true) ?: OctaveFailure(
                    OctaveFailureCode.START_FAILED,
                    OctaveFailureStage.STARTUP,
                    "Octave 启动握手失败",
                )
            }
            if (isCancelled(requestId)) {
                if (session === created) session = null
                created.cancel(requestId)
                created.close()
                return cancellationFailure()
            }
            return null
        }
    }

    /** Returns failure, or null after [installInfo] has been populated. */
    private fun ensureInstalled(): OctaveFailure? = synchronized(installLock) {
        if (installInfo != null) return@synchronized null
        val context = appContext ?: return@synchronized OctaveFailure(
            OctaveFailureCode.START_FAILED,
            OctaveFailureStage.STARTUP,
            "Octave 引擎未配置",
        )
        when (val result = OctaveInstaller.install(context)) {
            is OctaveInstaller.InstallResult.Success -> {
                installInfo = result.info
                Log.i(
                    LOG_TAG,
                    "runtime ready: id=${result.info.runtimeId} version=${result.info.version}",
                )
                null
            }
            is OctaveInstaller.InstallResult.Failure -> OctaveFailure(
                code = OctaveFailureCode.INSTALL_FAILED,
                stage = OctaveFailureStage.INSTALLATION,
                message = result.message,
                details = buildString {
                    append("installStage=").append(result.stage.name.lowercase())
                    result.details?.let { append('\n').append(it) }
                },
            ).also { failure -> Log.e(LOG_TAG, failure.diagnosticText()) }
        }
    }

    private fun prepareCommand(task: OctaveTask, requestId: String): PreparedCommand {
        if (task is OctaveWhosTask) return PreparedCommand("")
        val info = installInfo ?: error("Octave runtime is not installed")
        if (task is OctaveSourceFileTask) {
            val directory = File(info.workDir, "ipc")
            val file = File(directory, task.token)
            check(
                file.isFile &&
                    file.length() <= MAX_SOURCE_BYTES &&
                    file.canonicalFile.parentFile == directory.canonicalFile
            ) {
                "Octave IPC source is missing or unsafe"
            }
            return PreparedCommand(
                command = executeFileCommand(file, requestId),
                cleanupFile = file,
            )
        }
        val source = when (task) {
            is OctaveEvalTask -> task.command
            is OctaveRunScriptTask -> task.script
            is OctavePreviewTask ->
                "maxmath_preview('${octaveQuote(task.name)}','${octaveQuote(requestId)}')"
            is OctaveClearTask -> if (task.name == null) {
                "clear"
            } else {
                "clear('${octaveQuote(task.name)}')"
            }
            OctaveResetTask -> "clear; figure"
            OctaveWhosTask -> error("handled above")
            is OctaveSourceFileTask -> error("handled above")
        }
        val directory = if (task is OctaveRunScriptTask) {
            File(info.workDir, "scripts")
        } else {
            File(info.workDir, "requests")
        }.apply { check(isDirectory || mkdirs()) { "Unable to create Octave source directory" } }
        val name = if (task is OctaveRunScriptTask) {
            sanitizeScriptName(task.name)
        } else {
            "request_${requestId.replace(Regex("[^A-Za-z0-9_.-]"), "_")}.m"
        }
        val file = File(directory, name)
        check(file.canonicalFile.parentFile == directory.canonicalFile) { "Unsafe Octave source path" }
        file.writeText(source)
        return PreparedCommand(
            command = executeFileCommand(file, requestId),
            cleanupFile = file.takeUnless { task is OctaveRunScriptTask },
        )
    }

    private fun executeFileCommand(file: File, requestId: String): String =
        "maxmath_execute_file('${octaveQuote(file.absolutePath)}','${octaveQuote(requestId)}')"

    private fun octaveQuote(value: String): String = value.replace("'", "''")

    private fun parseWorkspace(
        protocolLines: List<String>,
        requestId: String,
    ): List<OctaveVariable>? {
        val json = protocolLines.lastOrNull { it.startsWith(WHOS_PREFIX) }
            ?.removePrefix(WHOS_PREFIX)
            ?.trim()
            ?: return null
        return runCatching {
            val token = org.json.JSONTokener(json).nextValue()
            val array = when (token) {
                is JSONObject -> {
                    requireOctaveProtocolVersion(token)
                    require(token.optString("requestId") == requestId)
                    token.getJSONArray("variables")
                }
                else -> error("Invalid workspace envelope")
            }
            buildList(array.length()) {
                for (i in 0 until array.length()) add(OctaveVariable.fromJson(array.getJSONObject(i)))
            }
        }.onFailure { Log.w(LOG_TAG, "invalid workspace envelope", it) }.getOrNull()
    }

    private fun parsePreview(protocolLines: List<String>, requestId: String): OctavePreview? {
        val typedLine = protocolLines.lastOrNull { it.startsWith(PREVIEW_PREFIX) }
        if (typedLine != null) {
            return runCatching {
                parseTypedPreview(
                    JSONObject(typedLine.removePrefix(PREVIEW_PREFIX).trim()),
                    requestId,
                )
            }
                .onFailure { Log.w(LOG_TAG, "invalid typed preview envelope", it) }
                .getOrNull()
        }
        return null
    }

    private fun parseTypedPreview(obj: JSONObject, requestId: String): OctavePreview {
        requireOctaveProtocolVersion(obj)
        require(obj.optString("requestId") == requestId)
        val kind = obj.optString("kind")
        val value = obj.opt("value")
        val dimensions = obj.optJSONArray("shape")?.let { shape ->
            IntArray(shape.length()) { shape.getInt(it) }
        }
        val typed = when {
            kind == "string" || kind == "summary" -> OctavePreviewValue.Text(value?.toString().orEmpty())
            kind == "matrix" && value is JSONArray && value.length() == 0 ->
                OctavePreviewValue.Matrix(emptyList())
            value == null -> null
            else -> OctavePreviewValue.fromJsonLiteral(
                jsonLiteral(value),
            )
        }
        val valueJson = if (value == null) null else jsonLiteral(value)
        val text = when {
            typed != null -> typed.displayText()
            valueJson != null -> OctaveTextFormatter.formatJson(valueJson)
            else -> ""
        }
        return OctavePreview(
            text = text,
            valueJson = valueJson,
            value = typed,
            kind = kind.ifBlank { null },
            className = obj.optString("class").ifBlank { null },
            dims = dimensions,
            complex = obj.optBoolean("complex", false),
            truncated = obj.optBoolean("truncated", false),
            estimatedBytes = if (obj.has("estimatedBytes") && !obj.isNull("estimatedBytes")) {
                obj.getLong("estimatedBytes")
            } else {
                null
            },
        )
    }

    private fun parseScriptLocation(errorText: String?): OctaveScriptLocation? {
        if (errorText.isNullOrBlank()) return null
        val match = SCRIPT_LOCATION.findAll(errorText).lastOrNull() ?: return null
        return OctaveScriptLocation(
            file = match.groupValues[1].trim().ifBlank { "script.m" },
            name = null,
            line = match.groupValues[2].toIntOrNull() ?: return null,
            column = null,
        )
    }

    private fun parseProtocolFailure(
        protocolLines: List<String>,
        requestId: String,
    ): OctaveFailure? {
        val raw = protocolLines.lastOrNull { it.startsWith(ERROR_PREFIX) }
            ?.removePrefix(ERROR_PREFIX)
            ?.trim()
            ?: return null
        return runCatching {
            val obj = JSONObject(raw)
            requireOctaveProtocolVersion(obj)
            require(obj.optString("requestId") == requestId)
            val stack = obj.optJSONArray("stack")
            val location = if (stack != null) {
                (0 until stack.length()).asSequence()
                    .map { stack.getJSONObject(it) }
                    .mapNotNull { frame ->
                        val line = frame.optInt("line", 0)
                        if (line <= 0) null else OctaveScriptLocation(
                            file = frame.optString("file").ifBlank { null },
                            name = frame.optString("name").ifBlank { null },
                            line = line,
                            column = frame.optInt("column", 0).takeIf { it > 0 },
                        )
                    }
                    .firstOrNull()
            } else {
                null
            }
            OctaveFailure(
                code = if (obj.optString("identifier") == "MaxMath:plotWrite") {
                    OctaveFailureCode.IO_ERROR
                } else {
                    OctaveFailureCode.EXECUTION_FAILED
                },
                stage = if (obj.optString("identifier") == "MaxMath:plotWrite") {
                    OctaveFailureStage.RESPONSE
                } else {
                    OctaveFailureStage.EXECUTION
                },
                message = obj.optString("message").ifBlank { "Octave 执行失败" },
                details = raw.take(MAX_FAILURE_DETAILS),
                location = location,
            )
        }.getOrElse { error ->
            Log.w(LOG_TAG, "invalid error envelope", error)
            OctaveFailure(
                code = OctaveFailureCode.PROTOCOL_ERROR,
                stage = OctaveFailureStage.RESPONSE,
                message = "Octave 错误响应损坏或请求标识不匹配",
                details = raw.take(MAX_FAILURE_DETAILS),
            )
        }
    }

    private fun validatePlotArtifact(
        file: File?,
        requestId: String,
        accept: Boolean,
    ): PlotArtifact {
        if (file == null) return PlotArtifact()
        if (!accept || !file.isFile || file.length() > MAX_PLOT_BYTES) {
            Log.w(LOG_TAG, "plot artifact rejected: ${file.absolutePath} (${file.length()} bytes)")
            runCatching { file.delete() }
            return if (accept) {
                PlotArtifact(
                    failure = OctaveFailure(
                        OctaveFailureCode.PROTOCOL_ERROR,
                        OctaveFailureStage.RESPONSE,
                        "Octave 绘图制品缺失或过大",
                    ),
                )
            } else {
                PlotArtifact()
            }
        }
        val valid = runCatching {
            val artifact = JSONObject(file.readText())
            runCatching { requireOctaveProtocolVersion(artifact) }.isSuccess &&
                artifact.optString("requestId") == requestId
        }.getOrDefault(false)
        if (!valid) {
            runCatching { file.delete() }
            return PlotArtifact(
                failure = OctaveFailure(
                    OctaveFailureCode.PROTOCOL_ERROR,
                    OctaveFailureStage.RESPONSE,
                    "Octave 绘图请求标识不匹配",
                ),
            )
        }
        return PlotArtifact(path = file.absolutePath)
    }

    private fun discardSession(expected: OctaveSession?) {
        val old = synchronized(sessionLock) {
            if (expected == null || session !== expected) return@synchronized null
            session = null
            expected
        }
        old?.close()
    }

    private fun cleanupPlotArtifacts(outDir: String) {
        runCatching {
            File(outDir).listFiles()
                ?.filter { file ->
                    file.isFile && (file.name.startsWith("plot_") || file.name.contains(".tmp."))
                }
                ?.forEach { it.delete() }
        }
    }

    private fun isCancelled(requestId: String): Boolean = cancelledRequestId.get() == requestId

    private fun cancelled(id: String): OctaveResponse = OctaveResponse.failed(id, cancellationFailure())

    private fun cancellationFailure(): OctaveFailure = OctaveFailure(
        OctaveFailureCode.CANCELLED,
        OctaveFailureStage.CANCELLATION,
        "计算已取消",
    )

    private fun failed(
        id: String,
        code: OctaveFailureCode,
        stage: OctaveFailureStage,
        message: String,
        details: String? = null,
    ): OctaveResponse = OctaveResponse.failed(id, OctaveFailure(code, stage, message, details))

    private fun OctaveInstallInfo.toSessionConfig() = OctaveSessionConfig(
        execPath = execPath,
        libDir = libDir,
        octaveHome = octaveHome,
        bridgeDir = bridgeDir,
        workDir = workDir,
        homeDir = homeDir,
        tmpDir = tmpDir,
        outDir = outDir,
    )

    private fun OctaveSessionFailure.toPublicFailure(startup: Boolean = false): OctaveFailure {
        val linkerFailure = startup && kind == OctaveSessionFailureKind.EXITED &&
            looksLikeLinkerFailure(listOfNotNull(message, details).joinToString("\n"))
        val code = when {
            linkerFailure -> OctaveFailureCode.LINK_FAILED
            startup && kind == OctaveSessionFailureKind.EXITED -> OctaveFailureCode.START_FAILED
            startup && kind == OctaveSessionFailureKind.START -> OctaveFailureCode.START_FAILED
            startup && kind == OctaveSessionFailureKind.NOT_STARTED -> OctaveFailureCode.START_FAILED
            startup && kind == OctaveSessionFailureKind.PROTOCOL -> OctaveFailureCode.START_FAILED
            startup && kind == OctaveSessionFailureKind.EXECUTION -> OctaveFailureCode.START_FAILED
            else -> when (kind) {
                OctaveSessionFailureKind.START,
                OctaveSessionFailureKind.NOT_STARTED,
                -> OctaveFailureCode.START_FAILED
                OctaveSessionFailureKind.CANCELLED -> OctaveFailureCode.CANCELLED
                OctaveSessionFailureKind.TIMEOUT -> OctaveFailureCode.TIMEOUT
                OctaveSessionFailureKind.MEMORY -> OctaveFailureCode.MEMORY_LIMIT
                OctaveSessionFailureKind.EXITED -> OctaveFailureCode.PROCESS_EXITED
                OctaveSessionFailureKind.IO -> OctaveFailureCode.IO_ERROR
                OctaveSessionFailureKind.PROTOCOL -> OctaveFailureCode.PROTOCOL_ERROR
                OctaveSessionFailureKind.EXECUTION -> OctaveFailureCode.EXECUTION_FAILED
            }
        }
        val stage = when {
            linkerFailure -> OctaveFailureStage.LINKING
            startup && kind != OctaveSessionFailureKind.CANCELLED -> OctaveFailureStage.STARTUP
            else -> when (kind) {
            OctaveSessionFailureKind.START,
            OctaveSessionFailureKind.NOT_STARTED,
            -> OctaveFailureStage.STARTUP
            OctaveSessionFailureKind.PROTOCOL -> if (startup) {
                OctaveFailureStage.STARTUP
            } else {
                OctaveFailureStage.RESPONSE
            }
                OctaveSessionFailureKind.CANCELLED -> OctaveFailureStage.CANCELLATION
                else -> OctaveFailureStage.EXECUTION
            }
        }
        val summary = when (kind) {
            OctaveSessionFailureKind.START -> "Octave 启动失败"
            OctaveSessionFailureKind.NOT_STARTED -> "Octave 未启动"
            OctaveSessionFailureKind.CANCELLED -> "计算已取消"
            OctaveSessionFailureKind.TIMEOUT -> "计算超时"
            OctaveSessionFailureKind.MEMORY -> "内存超限（超过 1.5GB），已终止"
            OctaveSessionFailureKind.EXITED -> if (linkerFailure) {
                "Octave 动态链接失败"
            } else if (startup) {
                "Octave 启动阶段意外退出"
            } else {
                "Octave 进程意外退出"
            }
            OctaveSessionFailureKind.IO -> "Octave 输入输出失败"
            OctaveSessionFailureKind.PROTOCOL -> "Octave 启动握手失败"
            OctaveSessionFailureKind.EXECUTION -> message
        }
        return OctaveFailure(
            code = code,
            stage = stage,
            message = summary,
            details = buildString {
                append(message)
                details?.takeIf { it.isNotBlank() }?.let {
                    append('\n').append(it.take(MAX_FAILURE_DETAILS))
                }
            }.take(MAX_FAILURE_DETAILS),
            exitCode = exitCode,
        )
    }

    private fun looksLikeLinkerFailure(diagnostic: String): Boolean = LINKER_FAILURE_MARKERS.any {
        diagnostic.contains(it, ignoreCase = true)
    }

    private fun Throwable.describe(): String = buildString {
        append(javaClass.simpleName)
        message?.let { append(": ").append(it) }
    }.take(MAX_FAILURE_DETAILS)

    private fun jsonLiteral(value: Any): String = when (value) {
        is String -> JSONObject.quote(value)
        else -> value.toString()
    }

    private fun sanitizeScriptName(name: String): String {
        val safe = name.replace(Regex("[^A-Za-z0-9_.-]"), "_").ifBlank { "script.m" }
        return if (safe.endsWith(".m", ignoreCase = true)) safe else "$safe.m"
    }

    private data class PreparedCommand(
        val command: String,
        val cleanupFile: File? = null,
    )

    private data class PlotArtifact(
        val path: String? = null,
        val failure: OctaveFailure? = null,
    )

    private const val MAX_FAILURE_DETAILS = 16 * 1024
    private const val MAX_PLOT_BYTES = 4L * 1024L * 1024L
    private const val MAX_SOURCE_BYTES = 4L * 1024L * 1024L
    private const val WHOS_PREFIX = "MAXMATH_WHOS "
    private const val PREVIEW_PREFIX = "MAXMATH_PREVIEW "
    private const val ERROR_PREFIX = "MAXMATH_ERROR "
    private val LINKER_FAILURE_MARKERS = listOf(
        "CANNOT LINK EXECUTABLE",
        "cannot locate symbol",
        "library not found",
        "needed or dlopened by",
        "dlopen failed",
    )
    private val SCRIPT_LOCATION = Regex("(?:called from\\s+)?([^\\n]*?)\\s+(?:at )?line\\s+(\\d+)", RegexOption.IGNORE_CASE)
}

/** Formats legacy numeric preview JSON using MATLAB-like notation. */
object OctaveTextFormatter {
    fun formatJson(raw: String): String = runCatching {
        val token = org.json.JSONTokener(raw).nextValue()
        when (token) {
            is JSONArray -> format(token)
            is JSONObject -> display(token)
            is Number -> token.toString()
            JSONObject.NULL -> "NaN"
            else -> token.toString()
        }
    }.getOrDefault(raw)

    fun format(arr: JSONArray): String {
        val first = arr.optJSONArray(0)
        if (first == null) {
            return arr.length().let { length ->
                if (length == 0) "[]" else buildString {
                    append("[ ")
                    for (i in 0 until length) append(display(arr.opt(i))).append(' ')
                    append(']')
                }
            }
        }
        return buildString {
            append("[\n")
            for (i in 0 until arr.length()) {
                val row = arr.getJSONArray(i)
                append("  ")
                for (j in 0 until row.length()) append(display(row.opt(j))).append("  ")
                append('\n')
            }
            append(']')
        }
    }

    private fun display(value: Any?): String = when (value) {
        null, JSONObject.NULL -> "NaN"
        is JSONObject -> if (value.has("re") && value.has("im")) {
            val imaginary = display(value.opt("im"))
            "${display(value.opt("re"))}${if (imaginary.startsWith('-')) "" else "+"}${imaginary}i"
        } else {
            value.toString()
        }
        else -> value.toString()
    }
}

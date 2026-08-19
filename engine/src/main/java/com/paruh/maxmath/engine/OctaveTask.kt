package com.paruh.maxmath.engine

import org.json.JSONObject

/**
 * Octave 控制台任务：命令求值、脚本运行与工作区管理。
 * 与 [MathTask] 一样用密封类型 + 显式 JSON，避免字符串操作名漂移。
 */
sealed interface OctaveTask {

    fun toJson(): JSONObject

    companion object {
        fun fromJson(obj: JSONObject): OctaveTask = when (obj.getString("kind")) {
            "eval" -> OctaveEvalTask(command = obj.getString("command"))
            "runScript" -> OctaveRunScriptTask(
                script = obj.getString("script"),
                name = obj.optString("name", "script.m"),
            )
            "whos" -> OctaveWhosTask
            "preview" -> OctavePreviewTask(name = obj.getString("name"))
            "clear" -> OctaveClearTask(name = obj.optString("name").ifBlank { null })
            "reset" -> OctaveResetTask
            "sourceFile" -> OctaveSourceFileTask(
                token = obj.getString("token"),
                displayName = obj.optString("displayName").ifBlank { null },
            )
            else -> throw IllegalArgumentException("未知 Octave 任务：${obj.getString("kind")}")
        }
    }
}

/**
 * 一次 Octave IPC 请求。请求标识由客户端生成，并在整个事件流中保持不变。
 */
data class OctaveRequest(
    val id: String,
    val task: OctaveTask,
    val timeoutMs: Long = DEFAULT_TIMEOUT_MS,
) {
    init {
        require(isValidId(id)) {
            "Octave 请求 ID 无效"
        }
        require(timeoutMs in 1..MAX_TIMEOUT_MS) { "Octave 请求超时超出允许范围" }
    }

    fun toJson(): JSONObject = JSONObject()
        .put("version", OCTAVE_PROTOCOL_VERSION)
        .put("id", id)
        .put("task", task.toJson())
        .put("timeoutMs", timeoutMs)

    companion object {
        const val DEFAULT_TIMEOUT_MS = 120_000L
        const val MAX_TIMEOUT_MS = 15L * 60L * 1_000L
        private val REQUEST_ID = Regex("[A-Za-z0-9_.-]{1,128}")

        internal fun isValidId(id: String): Boolean = REQUEST_ID.matches(id)

        fun fromJson(obj: JSONObject): OctaveRequest = OctaveRequest(
            id = obj.getString("id"),
            task = OctaveTask.fromJson(obj.getJSONObject("task")),
            timeoutMs = parseTimeout(obj),
        ).also { requireOctaveProtocolVersion(obj, allowMissing = true) }

        private fun parseTimeout(obj: JSONObject): Long {
            if (!obj.has("timeoutMs")) return DEFAULT_TIMEOUT_MS
            val raw = obj.get("timeoutMs") as? Number
                ?: throw IllegalArgumentException("Octave timeout must be numeric")
            val value = raw.toDouble()
            require(value.isFinite() && value % 1.0 == 0.0 && value in 1.0..MAX_TIMEOUT_MS.toDouble()) {
                "Octave request timeout is invalid"
            }
            return value.toLong()
        }
    }
}

/** 控制台输入：可以是一次提交的多行命令（含 ... 续行）。 */
data class OctaveEvalTask(val command: String) : OctaveTask {
    init {
        require(command.length <= MAX_INLINE_CHARS) { "Octave command is too large" }
    }
    override fun toJson(): JSONObject = JSONObject()
        .put("kind", "eval")
        .put("command", command)

    companion object { private const val MAX_INLINE_CHARS = 4 * 1024 * 1024 }
}

/** 运行脚本文件；脚本内容由 UI 写入沙箱后以 source() 执行。 */
data class OctaveRunScriptTask(
    val script: String,
    val name: String = "script.m",
) : OctaveTask {
    init {
        require(script.length <= MAX_INLINE_CHARS) { "Octave script is too large" }
        require(name.length <= MAX_NAME_CHARS) { "Octave script name is too long" }
    }
    override fun toJson(): JSONObject = JSONObject()
        .put("kind", "runScript")
        .put("script", script)
        .put("name", name)

    companion object {
        private const val MAX_INLINE_CHARS = 4 * 1024 * 1024
        private const val MAX_NAME_CHARS = 128
    }
}

/** 刷新工作区变量列表。 */
data object OctaveWhosTask : OctaveTask {
    override fun toJson(): JSONObject = JSONObject().put("kind", "whos")
}

/** 预览单个变量的值（结构化 JSON，供文本与 LaTeX 两种渲染）。 */
data class OctavePreviewTask(val name: String) : OctaveTask {
    init {
        require(NAME.matches(name)) { "Invalid Octave variable name" }
    }
    override fun toJson(): JSONObject = JSONObject()
        .put("kind", "preview")
        .put("name", name)

    companion object { private val NAME = Regex("[A-Za-z][A-Za-z0-9_]{0,127}") }
}

/** 删除一个变量（name=null 时清空工作区）。 */
data class OctaveClearTask(val name: String? = null) : OctaveTask {
    init {
        require(name == null || NAME.matches(name)) { "Invalid Octave variable name" }
    }
    override fun toJson(): JSONObject = JSONObject()
        .put("kind", "clear")
        .put("name", name ?: "")

    companion object { private val NAME = Regex("[A-Za-z][A-Za-z0-9_]{0,127}") }
}

/** 重置工作区并清空绘图状态。 */
data object OctaveResetTask : OctaveTask {
    override fun toJson(): JSONObject = JSONObject().put("kind", "reset")
}

/** Same-UID file transport used internally so arbitrary source never crosses Binder. */
internal data class OctaveSourceFileTask(
    val token: String,
    val displayName: String? = null,
) : OctaveTask {
    init {
        require(SAFE_TOKEN.matches(token)) { "Invalid Octave source token" }
        require(displayName == null || displayName.length <= 128) {
            "Octave source display name is too long"
        }
    }

    override fun toJson(): JSONObject = JSONObject()
        .put("kind", "sourceFile")
        .put("token", token)
        .apply { displayName?.let { put("displayName", it) } }

    companion object {
        val SAFE_TOKEN = Regex("[A-Za-z0-9_.-]{1,180}")
        const val DIRECTORY = "octave/work/ipc"
    }
}

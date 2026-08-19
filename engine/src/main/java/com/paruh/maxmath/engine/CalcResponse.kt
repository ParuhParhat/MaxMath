package com.paruh.maxmath.engine

import org.json.JSONObject

enum class CalcFailureCode(val wireValue: String) {
    INVALID_REQUEST("invalid_request"),
    BIND_FAILED("bind_failed"),
    NULL_BINDER("null_binder"),
    SERVICE_DISCONNECTED("service_disconnected"),
    PREPARATION_TIMEOUT("preparation_timeout"),
    EXECUTION_TIMEOUT("execution_timeout"),
    CANCELLED("cancelled"),
    CANCEL_NOT_ACTIVE("cancel_not_active"),
    INSTALL_FAILED("install_failed"),
    START_FAILED("start_failed"),
    EXECUTION_FAILED("execution_failed"),
    PROTOCOL_ERROR("protocol_error"),
    IPC_ERROR("ipc_error"),
    UNKNOWN("unknown");

    companion object {
        fun fromWire(value: String): CalcFailureCode = entries.firstOrNull {
            it.wireValue == value
        } ?: UNKNOWN
    }
}

enum class CalcFailureStage(val wireValue: String) {
    REQUEST("request"),
    BIND("bind"),
    PREPARATION("preparation"),
    STARTUP("startup"),
    EXECUTION("execution"),
    CANCELLATION("cancellation"),
    RESPONSE("response");

    companion object {
        fun fromWire(value: String): CalcFailureStage = entries.firstOrNull {
            it.wireValue == value
        } ?: RESPONSE
    }
}

data class CalcFailure(
    val code: CalcFailureCode,
    val stage: CalcFailureStage,
    val message: String,
    val details: String? = null,
) {
    fun toJson(): JSONObject = JSONObject()
        .put("code", code.wireValue)
        .put("stage", stage.wireValue)
        .put("message", message)
        .apply { details?.let { put("details", it) } }

    companion object {
        fun fromJson(obj: JSONObject): CalcFailure = CalcFailure(
            CalcFailureCode.fromWire(obj.optString("code")),
            CalcFailureStage.fromWire(obj.optString("stage")),
            obj.optString("message").ifBlank { "计算失败" },
            obj.optString("details").ifBlank { null },
        )
    }
}

/** 计算结果：tex 用于 jlatexmath 渲染，plain 用于复制/展示，imagePath 用于绘图。 */
data class CalcResult(
    val tex: String? = null,
    val plain: String? = null,
    val imagePath: String? = null,
    val extra: JSONObject? = null,
)

data class CalcResponse(
    val id: String,
    val ok: Boolean,
    val result: CalcResult? = null,
    val error: String? = null,
    val failure: CalcFailure? = null,
) {
    fun toJson(): String {
        val obj = JSONObject()
        obj.put("id", id)
        obj.put("ok", ok)
        result?.let { r ->
            val ro = JSONObject()
            r.tex?.let { ro.put("tex", it) }
            r.plain?.let { ro.put("plain", it) }
            r.imagePath?.let { ro.put("imagePath", it) }
            r.extra?.let { ro.put("extra", it) }
            obj.put("result", ro)
        }
        error?.let { obj.put("error", it) }
        failure?.let { obj.put("failure", it.toJson()) }
        return obj.toString()
    }

    companion object {
        fun fromJson(json: String): CalcResponse {
            val obj = JSONObject(json)
            val ok = obj.getBoolean("ok")
            val result = if (obj.has("result")) {
                val ro = obj.getJSONObject("result")
                CalcResult(
                    tex = ro.optString("tex").ifBlank { null },
                    plain = ro.optString("plain").ifBlank { null },
                    imagePath = ro.optString("imagePath").ifBlank { null },
                    extra = ro.optJSONObject("extra"),
                )
            } else {
                null
            }
            return CalcResponse(
                id = obj.getString("id"),
                ok = ok,
                result = result,
                error = obj.optString("error").ifBlank { null },
                failure = obj.optJSONObject("failure")?.let(CalcFailure::fromJson),
            )
        }

        fun failed(id: String, failure: CalcFailure): CalcResponse = CalcResponse(
            id = id,
            ok = false,
            error = failure.message,
            failure = failure,
        )
    }
}

/** Request-scoped service protocol. Terminal events are Done or Failure. */
sealed interface CalcEvent {
    val requestId: String

    data class Preparing(override val requestId: String) : CalcEvent
    data class Running(override val requestId: String) : CalcEvent
    data class Done(override val requestId: String, val response: CalcResponse) : CalcEvent
    data class Failure(override val requestId: String, val failure: CalcFailure) : CalcEvent

    fun toJson(): String = JSONObject()
        .put("version", PROTOCOL_VERSION)
        .put("requestId", requestId)
        .apply {
            when (this@CalcEvent) {
                is Preparing -> put("type", "preparing")
                is Running -> put("type", "running")
                is Done -> put("type", "done").put("response", JSONObject(response.toJson()))
                is Failure -> put("type", "failure").put("failure", failure.toJson())
            }
        }
        .toString()

    companion object {
        const val PROTOCOL_VERSION = 1

        fun fromJson(json: String): CalcEvent {
            val obj = JSONObject(json)
            require(obj.getInt("version") == PROTOCOL_VERSION) { "Unsupported calculation protocol" }
            val requestId = obj.getString("requestId")
            require(requestId.isNotBlank()) { "Missing calculation request ID" }
            return when (obj.getString("type")) {
                "preparing" -> Preparing(requestId)
                "running" -> Running(requestId)
                "done" -> {
                    val response = CalcResponse.fromJson(obj.getJSONObject("response").toString())
                    require(response.id == requestId) { "Calculation response ID mismatch" }
                    Done(requestId, response)
                }
                "failure" -> Failure(requestId, CalcFailure.fromJson(obj.getJSONObject("failure")))
                else -> throw IllegalArgumentException("Unknown calculation event")
            }
        }
    }
}

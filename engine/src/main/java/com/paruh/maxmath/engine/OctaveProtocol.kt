package com.paruh.maxmath.engine

import org.json.JSONObject

internal const val OCTAVE_PROTOCOL_VERSION = 1

internal fun requireOctaveProtocolVersion(
    obj: JSONObject,
    allowMissing: Boolean = false,
): Int {
    if (allowMissing && !obj.has("version")) return OCTAVE_PROTOCOL_VERSION
    val raw = obj.get("version") as? Number
        ?: throw IllegalArgumentException("Octave protocol version must be numeric")
    val value = raw.toDouble()
    require(value.isFinite() && value % 1.0 == 0.0 && value == OCTAVE_PROTOCOL_VERSION.toDouble()) {
        "Unsupported Octave protocol version: $raw"
    }
    return value.toInt()
}

/** 可被控制台 ViewModel 替换为确定性测试实现的 Octave 会话接口。 */
interface OctaveGateway {
    suspend fun run(
        request: OctaveRequest,
        onEvent: (OctaveEvent) -> Unit = {},
    ): OctaveResponse

    /** 返回与 [requestId] 对应的取消握手终态。 */
    suspend fun cancel(requestId: String): OctaveEvent
}

/** Messenger 上传输的请求生命周期事件。 */
sealed interface OctaveEvent {
    val requestId: String

    data class Started(override val requestId: String) : OctaveEvent

    data class Output(
        override val requestId: String,
        val text: String,
    ) : OctaveEvent

    data class Done(
        override val requestId: String,
        val response: OctaveResponse,
    ) : OctaveEvent

    data class Failure(
        override val requestId: String,
        val failure: OctaveFailure,
    ) : OctaveEvent

    fun toJson(): JSONObject = JSONObject()
        .put("version", OCTAVE_PROTOCOL_VERSION)
        .put("requestId", requestId)
        .apply {
            when (this@OctaveEvent) {
                is Started -> put("kind", "started")
                is Output -> put("kind", "output").put("text", text)
                is Done -> put("kind", "done").put("response", response.toJson())
                is Failure -> put("kind", "failure").put("failure", failure.toJson())
            }
        }

    companion object {
        const val PROTOCOL_VERSION = OCTAVE_PROTOCOL_VERSION

        fun fromJson(obj: JSONObject): OctaveEvent {
            requireOctaveProtocolVersion(obj)
            val requestId = obj.getString("requestId")
            require(OctaveRequest.isValidId(requestId)) { "Octave 事件请求 ID 无效" }
            return when (obj.getString("kind")) {
                "started" -> Started(requestId)
                "output" -> Output(requestId, obj.optString("text"))
                "done" -> Done(
                    requestId,
                    OctaveResponse.fromJson(obj.getJSONObject("response")).also { response ->
                        require(response.id == requestId) {
                            "Octave terminal response ID does not match its event"
                        }
                    },
                )
                "failure" -> Failure(
                    requestId,
                    OctaveFailure.fromJson(obj.getJSONObject("failure")),
                )
                else -> throw IllegalArgumentException("未知 Octave 事件：${obj.getString("kind")}")
            }
        }
    }
}

internal object OctaveIpc {
    const val ACTION_RUN = "run"
    const val ACTION_CANCEL = "cancel"
    const val KEY_JSON = "json"
    const val KEY_REQUEST_ID = "requestId"
}

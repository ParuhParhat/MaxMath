package com.paruh.maxmath.engine

import org.json.JSONObject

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
            )
        }
    }
}

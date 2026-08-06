package com.paruh.maxmath.engine

import org.json.JSONObject

/** 计算请求：id 用于关联结果，task 为类型化计算任务。 */
data class CalcRequest(
    val id: String,
    val task: MathTask,
) {
    fun toJson(): String {
        val obj = JSONObject()
        obj.put("id", id)
        obj.put("task", task.toJson())
        return obj.toString()
    }

    companion object {
        fun fromJson(json: String): CalcRequest {
            val obj = JSONObject(json)
            return CalcRequest(
                id = obj.getString("id"),
                task = MathTask.fromJson(obj.getJSONObject("task")),
            )
        }
    }
}

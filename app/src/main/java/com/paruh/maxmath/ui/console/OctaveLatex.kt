package com.paruh.maxmath.ui.console

import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale
import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.pow

/**
 * 把 Octave 预览的结构化 JSON 值转成 LaTeX，供控制台的结果切换渲染。
 * 只处理标量/向量/矩阵；字符串与其它类型直接回落纯文本。
 */
object OctaveLatex {

    fun fromValueJson(json: String): String? {
        return runCatching {
            val arr = JSONArray(json)
            val rows = arr.length()
            if (rows == 0) return null
            val first = arr.optJSONArray(0)
            if (first == null) {
                // 标量或行向量
                return "\\begin{pmatrix}${arr.joinToString(" & ") { num(it) }}\\end{pmatrix}"
            }
            val cols = first.length()
            if (rows > 50 || cols > 50) return null
            buildString {
                append("\\begin{pmatrix}\n")
                for (i in 0 until rows) {
                    val row = arr.getJSONArray(i)
                    append(row.joinToString(" & ") { num(it) })
                    if (i < rows - 1) append("\\\\\n")
                }
                append("\n\\end{pmatrix}")
            }
        }.getOrNull()
    }

    private fun JSONArray.joinToString(separator: String, transform: (Any?) -> String): String =
        buildString {
            for (i in 0 until length()) {
                if (i > 0) append(separator)
                append(transform(opt(i)))
            }
        }

    private fun num(value: Any?): String = when (value) {
        is Number -> formatNumber(value.toDouble())
        is JSONArray -> "\\ldots"
        null, JSONObject.NULL -> "\\mathrm{NaN}"
        else -> "\\ldots"
    }

    private fun formatNumber(v: Double): String {
        if (v.isNaN()) return "\\mathrm{NaN}"
        if (v.isInfinite()) return if (v > 0) "+\\infty" else "-\\infty"
        if (v == 0.0) return "0"
        val abs = abs(v)
        val digits = if (abs >= 1e5 || abs < 1e-4) 2 else 4
        val text = String.format(Locale.ROOT, "%.${digits}g", v)
        return if (text.contains('.')) text.trimEnd('0').trimEnd('.') else text
    }
}

package com.paruh.maxmath.engine

import org.json.JSONArray
import org.json.JSONObject

/**
 * 类型化的计算任务：每个操作对应一种密封子类型，表单侧不再使用
 * “字符串 op + 手写 JSON payload”，避免分支漂移与非法 payload。
 */
sealed interface MathTask {

    fun toJson(): JSONObject

    companion object {
        fun fromJson(obj: JSONObject): MathTask = when (obj.getString("kind")) {
            "simplify" -> SimplifyTask(
                expression = obj.getString("expression"),
                raw = obj.optBoolean("raw"),
            )
            "expand" -> ExpandTask(
                expression = obj.getString("expression"),
                raw = obj.optBoolean("raw"),
            )
            "evaluate" -> EvaluateTask(
                expression = obj.getString("expression"),
                values = stringMap(obj.optJSONObject("values")),
                raw = obj.optBoolean("raw"),
            )
            "matrix" -> MatrixTask(
                kind = MatrixKind.valueOf(obj.getString("matrixKind")),
                matrix = MatrixInput.fromJson(obj.getJSONObject("matrix")),
                variables = stringList(obj.optJSONArray("variables")),
                raw = obj.optBoolean("raw"),
            )
            "system" -> SystemTask(
                equations = obj.getString("equations"),
                variables = stringList(obj.optJSONArray("variables")),
                raw = obj.optBoolean("raw"),
            )
            "polynomial" -> PolynomialTask(
                kind = PolynomialKind.valueOf(obj.getString("polynomialKind")),
                expression = obj.getString("expression"),
                expr2 = obj.optString("expr2").ifBlank { null },
                variable = obj.optString("variable", "x"),
                raw = obj.optBoolean("raw"),
            )
            "vector" -> VectorTask(
                kind = VectorKind.valueOf(obj.getString("vectorKind")),
                vectors = matrixStrings(obj.getJSONArray("vectors")),
                raw = obj.optBoolean("raw"),
            )
            "calculus" -> CalculusTask(
                kind = CalculusKind.valueOf(obj.getString("calculusKind")),
                expression = obj.getString("expression"),
                variable = obj.getString("variable"),
                point = obj.optString("point"),
                direction = obj.optString("direction").ifBlank { null },
                order = obj.optInt("order", 1),
                lower = obj.optString("lower").ifBlank { null },
                upper = obj.optString("upper").ifBlank { null },
                raw = obj.optBoolean("raw"),
            )
            "plot" -> PlotTask(
                kind = PlotKind.valueOf(obj.getString("plotKind")),
                functions = stringList(obj.optJSONArray("functions")),
                expression = obj.optString("expression"),
                xMin = obj.getString("xmin"),
                xMax = obj.getString("xmax"),
                yMin = obj.getString("ymin"),
                yMax = obj.getString("ymax"),
                annotate = obj.optBoolean("annotate"),
                azimuth = obj.optString("azimuth", "60"),
                elevation = obj.optString("elevation", "30"),
            )
            else -> throw IllegalArgumentException("未知任务类型：${obj.getString("kind")}")
        }

        private fun stringList(arr: JSONArray?): List<String> = buildList {
            if (arr == null) return@buildList
            for (i in 0 until arr.length()) add(arr.getString(i))
        }

        private fun stringMap(obj: JSONObject?): Map<String, String> = buildMap {
            if (obj == null) return@buildMap
            obj.keys().forEach { key -> put(key, obj.getString(key)) }
        }

        private fun matrixStrings(arr: JSONArray): List<List<String>> = buildList {
            for (i in 0 until arr.length()) {
                val row = arr.getJSONArray(i)
                add(buildList { for (j in 0 until row.length()) add(row.getString(j)) })
            }
        }
    }
}

data class SimplifyTask(
    val expression: String,
    val raw: Boolean = false,
) : MathTask {
    override fun toJson(): JSONObject = JSONObject()
        .put("kind", "simplify")
        .put("expression", expression)
        .put("raw", raw)
}

data class ExpandTask(
    val expression: String,
    val raw: Boolean = false,
) : MathTask {
    override fun toJson(): JSONObject = JSONObject()
        .put("kind", "expand")
        .put("expression", expression)
        .put("raw", raw)
}

data class EvaluateTask(
    val expression: String,
    val values: Map<String, String> = emptyMap(),
    val raw: Boolean = false,
) : MathTask {
    override fun toJson(): JSONObject = JSONObject()
        .put("kind", "evaluate")
        .put("expression", expression)
        .put("values", JSONObject(values))
        .put("raw", raw)
}

enum class MatrixKind {
    DET,
    INV,
    TRANSPOSE,
    RANK,
    TRACE,
    EIGEN,
    QUAD_EXPAND,
    QUAD_SIGNATURE,
}

/** 矩阵输入：非 raw 模式用单元格文本，raw 模式用用户手写的 Maxima matrix(...)。 */
data class MatrixInput(
    val cells: List<List<String>> = emptyList(),
    val rawText: String? = null,
) {
    fun toJson(): JSONObject {
        val rows = JSONArray()
        cells.forEach { row ->
            val arr = JSONArray()
            row.forEach { arr.put(it) }
            rows.put(arr)
        }
        return JSONObject()
            .put("cells", rows)
            .put("rawText", rawText ?: "")
    }

    companion object {
        fun fromJson(obj: JSONObject): MatrixInput {
            val rows = obj.getJSONArray("cells")
            val cells = buildList {
                for (i in 0 until rows.length()) {
                    val row = rows.getJSONArray(i)
                    add(buildList { for (j in 0 until row.length()) add(row.getString(j)) })
                }
            }
            return MatrixInput(
                cells = cells,
                rawText = obj.optString("rawText").ifBlank { null },
            )
        }
    }
}

data class MatrixTask(
    val kind: MatrixKind,
    val matrix: MatrixInput,
    val variables: List<String> = emptyList(),
    val raw: Boolean = false,
) : MathTask {
    override fun toJson(): JSONObject = JSONObject()
        .put("kind", "matrix")
        .put("matrixKind", kind.name)
        .put("matrix", matrix.toJson())
        .put("variables", JSONArray(variables))
        .put("raw", raw)
}

data class SystemTask(
    val equations: String,
    val variables: List<String> = emptyList(),
    val raw: Boolean = false,
) : MathTask {
    override fun toJson(): JSONObject = JSONObject()
        .put("kind", "system")
        .put("equations", equations)
        .put("variables", JSONArray(variables))
        .put("raw", raw)
}

enum class PolynomialKind {
    FACTOR,
    GCD,
    ROOTS,
}

data class PolynomialTask(
    val kind: PolynomialKind,
    val expression: String,
    val expr2: String? = null,
    val variable: String = "x",
    val raw: Boolean = false,
) : MathTask {
    override fun toJson(): JSONObject = JSONObject()
        .put("kind", "polynomial")
        .put("polynomialKind", kind.name)
        .put("expression", expression)
        .put("expr2", expr2 ?: "")
        .put("variable", variable)
        .put("raw", raw)
}

enum class VectorKind {
    INNER,
    NORM,
    GRAMSCHMIDT,
}

data class VectorTask(
    val kind: VectorKind,
    val vectors: List<List<String>>,
    val raw: Boolean = false,
) : MathTask {
    override fun toJson(): JSONObject {
        val rows = JSONArray()
        vectors.forEach { vec ->
            val arr = JSONArray()
            vec.forEach { arr.put(it) }
            rows.put(arr)
        }
        return JSONObject()
            .put("kind", "vector")
            .put("vectorKind", kind.name)
            .put("vectors", rows)
            .put("raw", raw)
    }
}

enum class CalculusKind {
    LIMIT,
    DIFF,
    INTEGRATE,
    INDEFINITE_INTEGRATE,
}

data class CalculusTask(
    val kind: CalculusKind,
    val expression: String,
    val variable: String,
    val point: String = "",
    val direction: String? = null,
    val order: Int = 1,
    val lower: String? = null,
    val upper: String? = null,
    val raw: Boolean = false,
) : MathTask {
    override fun toJson(): JSONObject = JSONObject()
        .put("kind", "calculus")
        .put("calculusKind", kind.name)
        .put("expression", expression)
        .put("variable", variable)
        .put("point", point)
        .put("direction", direction ?: "")
        .put("order", order)
        .put("lower", lower ?: "")
        .put("upper", upper ?: "")
        .put("raw", raw)
}

enum class PlotKind {
    PLOT_2D,
    PLOT_3D,
    CONTOUR,
}

data class PlotTask(
    val kind: PlotKind,
    val functions: List<String> = emptyList(),
    val expression: String = "",
    val xMin: String,
    val xMax: String,
    val yMin: String,
    val yMax: String,
    val annotate: Boolean = false,
    val azimuth: String = "60",
    val elevation: String = "30",
) : MathTask {
    override fun toJson(): JSONObject = JSONObject()
        .put("kind", "plot")
        .put("plotKind", kind.name)
        .put("functions", JSONArray(functions))
        .put("expression", expression)
        .put("xmin", xMin)
        .put("xmax", xMax)
        .put("ymin", yMin)
        .put("ymax", yMax)
        .put("annotate", annotate)
        .put("azimuth", azimuth)
        .put("elevation", elevation)
}

package com.paruh.maxmath.engine

import com.paruh.maxmath.parser.MathInputParser
import org.json.JSONArray
import org.json.JSONObject

/**
 * 绘图任务 → Matplotlib 渲染契约（PlotSpec JSON）。
 * 表达式在 Kotlin 侧用同一个 parser 转成 numpy 语法，Python 端只做
 * 数值求值与渲染，避免维护两套数学语法。
 */
internal object PlotSpecBuilder {

    fun build(task: PlotTask, annotations: PlotAnnotations?): String {
        val obj = JSONObject()
        obj.put("kind", kind(task.kind))
        val x0 = number(task.xMin, "xmin")
        val x1 = number(task.xMax, "xmax")
        val y0 = number(task.yMin, "ymin")
        val y1 = number(task.yMax, "ymax")
        require(x1 > x0) { "xmax 必须大于 xmin" }
        require(y1 > y0) { "ymax 必须大于 ymin" }
        obj.put("xMin", x0)
        obj.put("xMax", x1)
        obj.put("yMin", y0)
        obj.put("yMax", y1)
        when (task.kind) {
            PlotKind.PLOT_2D -> {
                require(task.functions.isNotEmpty()) { "请至少输入一个函数" }
                obj.put("functions", JSONArray(task.functions.map { numpy(it) }))
                obj.put("zeros", zeroPoints(annotations?.zeros ?: emptyList()))
                obj.put("extrema", pointArray(annotations?.extrema ?: emptyList()))
            }
            PlotKind.PLOT_3D -> {
                obj.put("expression", numpy(task.expression))
                obj.put("azimuth", number(task.azimuth, "azimuth"))
                obj.put("elevation", number(task.elevation, "elevation"))
            }
            PlotKind.CONTOUR -> {
                obj.put("expression", numpy(task.expression))
            }
        }
        return obj.toString()
    }

    private fun kind(kind: PlotKind): String = when (kind) {
        PlotKind.PLOT_2D -> "plot2d"
        PlotKind.PLOT_3D -> "plot3d"
        PlotKind.CONTOUR -> "contour"
    }

    private fun numpy(input: String): String = MathInputParser.toNumpy(input.trim())

    private fun number(text: String, field: String): Double =
        text.trim().toDoubleOrNull()
            ?: throw IllegalArgumentException("$field 不是有效数值：$text")

    private fun zeroPoints(xs: List<Double>): JSONArray = JSONArray().apply {
        xs.forEach { put(JSONArray().put(it).put(0.0)) }
    }

    private fun pointArray(points: List<Pair<Double, Double>>): JSONArray = JSONArray().apply {
        points.forEach { (x, y) -> put(JSONArray().put(x).put(y)) }
    }
}

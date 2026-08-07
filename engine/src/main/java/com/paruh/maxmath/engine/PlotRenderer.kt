package com.paruh.maxmath.engine

import android.content.Context
import com.chaquo.python.PyException
import com.paruh.maxmath.parser.ParseException
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * 绘图渲染：负责 2D/3D/等高线的 Matplotlib 渲染、零点/极值标注探测与
 * PNG 结果发现。渲染底层由 [MatplotlibPlotter] 提供，编排与响应组装
 * 集中在本模块，调用方只需一个 PlotTask。
 */
internal object PlotRenderer {

    fun run(
        request: CalcRequest,
        context: Context,
        dir: File,
        outDir: File,
        stamp: String,
    ): CalcResponse {
        val task = request.task as PlotTask
        val annotations = if (task.kind == PlotKind.PLOT_2D && task.annotate) {
            collectAnnotations(task.functions, "x", dir)
        } else {
            null
        }
        val spec = try {
            PlotSpecBuilder.build(task, annotations)
        } catch (e: ParseException) {
            return CalcResponse(request.id, ok = false, error = "绘图表达式无法解析：${e.message}")
        } catch (e: IllegalArgumentException) {
            return CalcResponse(request.id, ok = false, error = e.message ?: "绘图参数无效")
        }
        val png = try {
            val bytes = MatplotlibPlotter.render(context, spec)
            File(outDir, "plot_$stamp.png").apply { writeBytes(bytes) }.also {
                PlotOutputCleaner.pruneStalePngs(outDir, it)
            }
        } catch (e: PyException) {
            return CalcResponse(
                request.id,
                ok = false,
                error = "绘图失败：${e.message?.trim()?.take(2000) ?: "未知错误"}",
            )
        } catch (e: Exception) {
            return CalcResponse(
                request.id,
                ok = false,
                error = "绘图失败：${e.message ?: "未知错误"}",
            )
        }
        val extra = if (task.kind == PlotKind.PLOT_2D) {
            JSONObject().apply {
                put("zeros", JSONArray(annotations?.zeros ?: emptyList<Double>()))
                put("extrema", JSONArray().apply {
                    (annotations?.extrema ?: emptyList()).forEach { (x, y) ->
                        put(JSONArray().put(x).put(y))
                    }
                })
            }
        } else {
            null
        }
        return CalcResponse(
            id = request.id,
            ok = true,
            result = CalcResult(imagePath = png.absolutePath, extra = extra),
        )
    }

    private fun collectAnnotations(
        functions: List<String>,
        variable: String,
        dir: File,
    ): PlotAnnotations = try {
        val outDir = File(dir, "out").apply { mkdirs() }
        val zeros = mutableListOf<Double>()
        val extrema = mutableListOf<Pair<Double, Double>>()
        // 每个函数一次引擎往返：零点与极值原先是两份脚本，而两者都要先解
        // 一次 solve，合并后默认的双函数图从 4 次往返降到 2 次。
        functions.forEach { f ->
            val probeFile = File(outDir, "probe_${System.nanoTime()}.txt")
            val outcome = ScriptRunner.runScript(
                MaximaScriptBuilder.buildAnnotationProbe(f, variable, probeFile.absolutePath),
                probeFile,
            )
            outcome.plain?.let { zeros += parseNumberList(it) }
            outcome.tex?.let { line ->
                val nums = parseNumberList(line)
                // 成对取用：奇数个数字说明输出被截断，丢掉尾巴而不是错位。
                for (i in 0 until nums.size - 1 step 2) {
                    extrema += nums[i] to nums[i + 1]
                }
            }
        }
        PlotAnnotations(zeros.distinct(), extrema)
    } catch (_: Exception) {
        // 标注探测失败不应阻塞绘图本身（Matplotlib 仍会渲染曲线）。
        PlotAnnotations(emptyList(), emptyList())
    }

    private fun parseNumberList(text: String): List<Double> {
        val regex = Regex("-?\\d+(?:\\.\\d+)?(?:[eE][+-]?\\d+)?")
        return regex.findAll(text).map { it.value.toDoubleOrNull() }.filterNotNull().toList()
    }

}

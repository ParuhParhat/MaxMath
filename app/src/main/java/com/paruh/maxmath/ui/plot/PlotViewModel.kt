package com.paruh.maxmath.ui.plot

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.paruh.maxmath.engine.CalcRequest
import com.paruh.maxmath.engine.CalcResponse
import com.paruh.maxmath.engine.EngineClient
import com.paruh.maxmath.engine.MaximaEngine
import com.paruh.maxmath.engine.PlotAnnotations
import com.paruh.maxmath.engine.PlotKind
import com.paruh.maxmath.engine.PlotTask
import com.paruh.maxmath.parser.Expr
import com.paruh.maxmath.parser.MathInputParser
import com.paruh.maxmath.ui.plot.gl.GlMesh
import com.paruh.maxmath.ui.plot.gl.PlotGlMesh
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.paruh.maxmath.R
import org.json.JSONObject
import java.util.UUID

data class PlotUiState(
    val loading: Boolean = false,
    val error: String? = null,
    val imagePath: String? = null,
    val annotations: PlotAnnotations? = null,
    val functionsAst: List<Expr>? = null,
    val glMesh: GlMesh? = null,
    val glRange: PlotRange? = null,
    val range: PlotRange? = null,
)

fun interface PlotEngine {
    suspend fun compute(request: CalcRequest): CalcResponse
}

class EnginePlotEngine(context: Context) : PlotEngine {
    private val client = EngineClient(context.applicationContext)
    override suspend fun compute(request: CalcRequest): CalcResponse = client.compute(request)
}

/**
 * 绘图视图模型：
 * - 2D 完整渲染仍走引擎（Matplotlib + Maxima 标注），实时画布用同一份 AST。
 * - 3D/等高线不走引擎，本地解析表达式并构建 GPU 网格，拖动只更新视图矩阵。
 */
class PlotViewModel(
    private val engine: PlotEngine,
    private val context: Context,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.Default,
) : ViewModel() {

    private val _state = MutableStateFlow(PlotUiState())
    val state: StateFlow<PlotUiState> = _state.asStateFlow()

    private var job: Job? = null

    /**
     * 手势结束后的重采样任务，与 [job] 分开。
     *
     * 合用一个字段会出两个问题：重采样取消掉正在跑的 [regenerate] 之后没人再把
     * loading 置回 false，进度条就永远转下去；而且用户刚点的「绘图」会被一次拖动
     * 悄悄吃掉。分开之后 loading 只由 [regenerate] 持有，这两件事都不会发生。
     */
    private var resampleJob: Job? = null

    /**
     * 上一次 GL 绘图用的表达式与模式。[resample] 靠它们在手势结束后重建网格，
     * 不必再走一遍 [PlotTask] 的解析与校验——那些输入框此刻可能已经被改过了，
     * 重新读会拿到用户还没点「绘图」的内容。
     */
    private var glExpr: Expr? = null
    private var glKind: PlotKind? = null

    fun regenerate(task: PlotTask) {
        job?.cancel()
        // 迟到的重采样会把用户刚输入的范围盖回旧值。
        resampleJob?.cancel()
        if (task.kind == PlotKind.PLOT_2D) {
            MaximaEngine.cancel()
        }
        // 只改入口状态，不清空图像：重绘期间上一张图继续留在屏幕上。
        // 完成时 regenerate2d/regenerateGl 仍整体赋值一个新的 PlotUiState，
        // 这正是 2D↔3D 切换能丢掉另一种模式残留产物的原因，不要改成 copy。
        _state.update { it.copy(loading = true, error = null) }
        job = viewModelScope.launch {
            when (task.kind) {
                PlotKind.PLOT_2D -> regenerate2d(task)
                PlotKind.PLOT_3D, PlotKind.CONTOUR -> regenerateGl(task)
            }
        }
    }

    /** 与 CalcViewModel.cancel 一致：撤销请求，不清屏。 */
    fun cancel() {
        job?.cancel()
        resampleJob?.cancel()
        MaximaEngine.cancel()
        _state.update { it.copy(loading = false) }
    }

    private suspend fun regenerate2d(task: PlotTask) {
        val asts = try {
            task.functions.map { MathInputParser.parseExpression(it.trim()) }
        } catch (e: Exception) {
            _state.value = PlotUiState(
                loading = false,
                error = expressionError(e),
            )
            return
        }
        val range = parseRange(task).getOrNull()
        val request = CalcRequest(UUID.randomUUID().toString(), task)
        val response = try {
            engine.compute(request)
        } catch (e: Exception) {
            _state.value = PlotUiState(
                loading = false,
                error = e.message ?: context.getString(R.string.error_plot_failed),
            )
            return
        }
        _state.value = if (response.ok) {
            PlotUiState(
                loading = false,
                imagePath = response.result?.imagePath,
                annotations = annotationsFrom(response.result?.extra),
                functionsAst = asts,
                range = range,
            )
        } else {
            PlotUiState(
                loading = false,
                error = response.error ?: context.getString(R.string.error_plot_failed),
            )
        }
    }

    private suspend fun regenerateGl(task: PlotTask) {
        val expr = try {
            MathInputParser.parseExpression(task.expression.trim())
        } catch (e: Exception) {
            _state.value = PlotUiState(
                loading = false,
                error = expressionError(e),
            )
            return
        }
        val range = parseRange(task).getOrElse { e ->
            _state.value = PlotUiState(
                loading = false,
                error = e.message ?: context.getString(R.string.error_plot_params_invalid),
            )
            return
        }
        glExpr = expr
        glKind = task.kind
        val mesh = withContext(ioDispatcher) {
            buildMesh(expr, task.kind, range, PlotGlMesh.DEFAULT_GRID)
        }
        _state.value = PlotUiState(loading = false, glMesh = mesh, glRange = range, range = range)
    }

    /**
     * 按新视口/新网格密度重建 3D 或等高线网格，供手势结束后调用。
     *
     * 与 [regenerate] 有三处刻意的不同：
     * - 不置 loading，也不碰 [job]。网格构建现在只有几毫秒，每次松手闪一下
     *   进度条纯属噪声；新网格到达之前旧的一直留在屏幕上。
     * - 用 copy 而不是整体赋值一个新 PlotUiState。整体赋值是给 2D↔3D 切换
     *   丢弃另一种模式残留产物用的，这里模式没变，丢掉 functionsAst 之类
     *   反而会出问题。
     * - 完整重绘正在跑时直接放弃本次重采样。它读的是用户刚在输入框里敲的范围，
     *   比从手势反推出来的更权威，而且马上就会整体替换掉当前状态。
     */
    fun resample(range: PlotRange, grid: Int) {
        val expr = glExpr ?: return
        val kind = glKind ?: return
        if (job?.isActive == true) return
        resampleJob?.cancel()
        resampleJob = viewModelScope.launch {
            val mesh = withContext(ioDispatcher) { buildMesh(expr, kind, range, grid) }
            _state.update {
                it.copy(error = null, glMesh = mesh, glRange = range, range = range)
            }
        }
    }

    private fun buildMesh(expr: Expr, kind: PlotKind, range: PlotRange, grid: Int): GlMesh =
        if (kind == PlotKind.PLOT_3D) {
            PlotGlMesh.buildSurface(expr, range.xMin, range.xMax, range.yMin, range.yMax, grid)
        } else {
            PlotGlMesh.buildContour(expr, range.xMin, range.xMax, range.yMin, range.yMax, grid)
        }

    private fun parseRange(task: PlotTask): Result<PlotRange> = runCatching {
        fun number(raw: String, invalidRes: Int): Double =
            raw.trim().toDoubleOrNull()
                ?: throw IllegalArgumentException(context.getString(invalidRes, raw.trim()))
        fun greaterThan(large: Double, small: Double, orderRes: Int) {
            require(large > small) { context.getString(orderRes) }
        }
        val xMin = number(task.xMin, R.string.error_plot_xmin_invalid)
        val xMax = number(task.xMax, R.string.error_plot_xmax_invalid)
        val yMin = number(task.yMin, R.string.error_plot_ymin_invalid)
        val yMax = number(task.yMax, R.string.error_plot_ymax_invalid)
        greaterThan(xMax, xMin, R.string.error_plot_xrange_order)
        greaterThan(yMax, yMin, R.string.error_plot_yrange_order)
        PlotRange(xMin, xMax, yMin, yMax)
    }

    private fun expressionError(e: Exception): String =
        context.getString(R.string.error_plot_expression_invalid, e.message ?: "")

    private fun annotationsFrom(extra: JSONObject?): PlotAnnotations {
        // 引擎标注是辅助信息：格式异常时降级为空标注，绝不能让整张图失败。
        val zeros = runCatching {
            extra?.optJSONArray("zeros")?.let { zeroArr ->
                buildList {
                    for (i in 0 until zeroArr.length()) {
                        zeroArr.getJSONArray(i).optDouble(0).takeIf { it.isFinite() }?.let(::add)
                    }
                }
            } ?: emptyList()
        }.getOrDefault(emptyList())
        val extrema = runCatching {
            extra?.optJSONArray("extrema")?.let { extremaArr ->
                buildList {
                    for (i in 0 until extremaArr.length()) {
                        val row = extremaArr.getJSONArray(i)
                        val x = row.optDouble(0)
                        val y = row.optDouble(1)
                        if (x.isFinite() && y.isFinite()) add(x to y)
                    }
                }
            } ?: emptyList()
        }.getOrDefault(emptyList())
        return PlotAnnotations(zeros, extrema)
    }
}

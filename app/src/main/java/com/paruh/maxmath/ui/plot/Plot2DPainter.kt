package com.paruh.maxmath.ui.plot

import android.graphics.Bitmap
import android.graphics.Paint as AndroidPaint
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.PaintingStyle
import androidx.compose.ui.graphics.nativeCanvas
import com.paruh.maxmath.engine.PlotAnnotations
import com.paruh.maxmath.parser.Evaluator
import com.paruh.maxmath.parser.Expr
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.log10
import kotlin.math.pow

/**
 * 2D 实时绘图画布：网格、坐标轴、刻度、曲线、零点/极值标注。
 * 同一套绘制逻辑既画 Compose Canvas，也离屏渲染高清 PNG（保存用）。
 *
 * 拖动/缩放期间 [draw] 每帧都会被调用，因此画笔、路径、采样缓冲与刻度
 * 标签全部复用：这些对象原先都是每帧新建，是手势掉帧的主要来源。
 *
 * 复用状态非线程安全——[draw] 与 [renderToBitmap] 都只在主线程调用。
 */
object Plot2DPainter {

    private const val SAMPLE_COUNT = 800

    private val CURVE_COLORS = listOf(
        Color(0xFF1F77B4),
        Color(0xFFFF7F0E),
        Color(0xFF2CA02C),
        Color(0xFFD62728),
        Color(0xFF9467BD),
        Color(0xFF8C564B),
        Color(0xFFE377C2),
        Color(0xFF7F7F7F),
        Color(0xFFBCBD22),
        Color(0xFF17BECF),
    )

    private val ZERO_COLOR = Color(0xFFD62728)
    private val EXTREMA_COLOR = Color(0xFF2CA02C)

    private val bgPaint = Paint().apply { color = Color.White }
    private val gridPaint = Paint().apply { color = Color(0xFFE0E0E0) }
    private val axisPaint = Paint().apply { color = Color(0xFF666666) }
    private val curvePaint = Paint().apply {
        strokeWidth = 2.5f
        style = PaintingStyle.Stroke
    }
    private val borderPaint = Paint().apply {
        color = Color(0xFF999999)
        style = PaintingStyle.Stroke
        strokeWidth = 1f
    }
    private val markerPaint = Paint()
    private val textPaint = AndroidPaint(AndroidPaint.ANTI_ALIAS_FLAG)

    private val curvePath = Path()
    private val diamondPath = Path()
    private val samples = CurveSampler.Samples()
    private val xTicks = TickCache()
    private val yTicks = TickCache()

    fun draw(
        canvas: Canvas,
        size: Size,
        range: PlotRange,
        expressions: List<Expr>,
        annotations: PlotAnnotations?,
        textSizePx: Float,
    ) {
        if (size.width <= 0f || size.height <= 0f) return
        val w = range.width
        val h = range.height
        if (w <= 0.0 || h <= 0.0) return

        fun sx(x: Double): Float = ((x - range.xMin) / w * size.width).toFloat()
        fun sy(y: Double): Float = ((range.yMax - y) / h * size.height).toFloat()

        canvas.drawRect(Rect(0f, 0f, size.width, size.height), bgPaint)

        xTicks.update(range.xMin, range.xMax)
        yTicks.update(range.yMin, range.yMax)
        for (i in 0 until xTicks.count) {
            val px = sx(xTicks.values[i])
            canvas.drawLine(Offset(px, 0f), Offset(px, size.height), gridPaint)
        }
        for (i in 0 until yTicks.count) {
            val py = sy(yTicks.values[i])
            canvas.drawLine(Offset(0f, py), Offset(size.width, py), gridPaint)
        }

        if (range.xMin < 0.0 && range.xMax > 0.0) {
            canvas.drawLine(Offset(sx(0.0), 0f), Offset(sx(0.0), size.height), axisPaint)
        }
        if (range.yMin < 0.0 && range.yMax > 0.0) {
            canvas.drawLine(Offset(0f, sy(0.0)), Offset(size.width, sy(0.0)), axisPaint)
        }

        val maxJump = h * 50.0
        val vars = HashMap<String, Double>()
        expressions.forEachIndexed { index, expr ->
            curvePaint.color = CURVE_COLORS[index % CURVE_COLORS.size]
            CurveSampler.sampleInto(
                samples,
                { x ->
                    vars["x"] = x
                    Evaluator.eval(expr, vars)
                },
                range.xMin,
                range.xMax,
                SAMPLE_COUNT,
                maxJump = maxJump,
            )
            for (seg in 0 until samples.segmentCount) {
                val start = samples.segmentStart(seg)
                val end = samples.segmentEnds[seg]
                curvePath.reset()
                for (p in start until end) {
                    val px = sx(samples.xy[p * 2])
                    val py = sy(samples.xy[p * 2 + 1])
                    if (p == start) curvePath.moveTo(px, py) else curvePath.lineTo(px, py)
                }
                canvas.drawPath(curvePath, curvePaint)
            }
        }

        annotations?.let { ann ->
            markerPaint.color = ZERO_COLOR
            ann.zeros.forEach { x ->
                if (x in range.xMin..range.xMax) {
                    canvas.drawCircle(Offset(sx(x), sy(0.0)), 4f, markerPaint)
                    drawLabel(canvas, "(${fmt(x)}, 0)", sx(x), sy(0.0) - 6f, textSizePx, ZERO_COLOR)
                }
            }
            markerPaint.color = EXTREMA_COLOR
            ann.extrema.forEach { (x, y) ->
                if (x in range.xMin..range.xMax && y in range.yMin..range.yMax) {
                    val cx = sx(x)
                    val cy = sy(y)
                    diamondPath.reset()
                    diamondPath.moveTo(cx, cy - 6f)
                    diamondPath.lineTo(cx + 6f, cy)
                    diamondPath.lineTo(cx, cy + 6f)
                    diamondPath.lineTo(cx - 6f, cy)
                    diamondPath.close()
                    canvas.drawPath(diamondPath, markerPaint)
                    drawLabel(
                        canvas,
                        "(${fmt(x)}, ${fmt(y)})",
                        cx,
                        cy - 10f,
                        textSizePx,
                        EXTREMA_COLOR,
                    )
                }
            }
        }

        drawTickLabels(canvas, size, range, textSizePx)
        canvas.drawRect(Rect(0f, 0f, size.width, size.height), borderPaint)
    }

    fun renderToBitmap(
        width: Int,
        height: Int,
        range: PlotRange,
        expressions: List<Expr>,
        annotations: PlotAnnotations?,
        textSizePx: Float = 12f,
    ): Bitmap {
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(android.graphics.Canvas(bitmap))
        draw(canvas, Size(width.toFloat(), height.toFloat()), range, expressions, annotations, textSizePx)
        return bitmap
    }

    /**
     * 刻度值与其格式化标签。两者只随坐标范围变化，纯平移/缩放的中间帧
     * 可以直接复用，避免每帧重算刻度并对每个标签做一次 String.format。
     */
    private class TickCache {
        var values: DoubleArray = DoubleArray(0)
            private set
        var labels: Array<String> = emptyArray()
            private set
        var count: Int = 0
            private set

        private var cachedMin = Double.NaN
        private var cachedMax = Double.NaN

        fun update(min: Double, max: Double) {
            if (min == cachedMin && max == cachedMax) return
            cachedMin = min
            cachedMax = max
            count = 0
            val span = max - min
            if (span <= 0.0) return
            val raw = span / 8.0
            val exp = floor(log10(raw))
            val fraction = raw / 10.0.pow(exp)
            val step = when {
                fraction <= 1.0 -> 1.0
                fraction <= 2.0 -> 2.0
                fraction <= 5.0 -> 5.0
                else -> 10.0
            } * 10.0.pow(exp)
            // 上界按 step 估算容量，避免边界浮点误差导致越界。
            val capacity = ((span / step).toInt() + 3).coerceAtLeast(1)
            if (values.size < capacity) {
                values = DoubleArray(capacity)
                labels = Array(capacity) { "" }
            }
            var v = ceil(min / step) * step
            while (v <= max + step * 1e-9 && count < capacity) {
                values[count] = v
                labels[count] = fmt(v)
                count++
                v += step
            }
        }
    }

    private fun drawTickLabels(
        canvas: Canvas,
        size: Size,
        range: PlotRange,
        textSizePx: Float,
    ) {
        textPaint.color = android.graphics.Color.rgb(90, 90, 90)
        textPaint.textSize = textSizePx
        val native = canvas.nativeCanvas
        for (i in 0 until xTicks.count) {
            val px = ((xTicks.values[i] - range.xMin) / range.width * size.width).toFloat()
            val label = xTicks.labels[i]
            native.drawText(label, px - textPaint.measureText(label) / 2f, size.height - 4f, textPaint)
        }
        for (i in 0 until yTicks.count) {
            val py = ((range.yMax - yTicks.values[i]) / range.height * size.height).toFloat()
            native.drawText(yTicks.labels[i], 4f, py - 4f, textPaint)
        }
    }

    private fun drawLabel(
        canvas: Canvas,
        text: String,
        x: Float,
        y: Float,
        textSizePx: Float,
        color: Color,
    ) {
        textPaint.color = android.graphics.Color.argb(
            255,
            (color.red * 255).toInt(),
            (color.green * 255).toInt(),
            (color.blue * 255).toInt(),
        )
        textPaint.textSize = textSizePx
        canvas.nativeCanvas.drawText(text, x - textPaint.measureText(text) / 2f, y, textPaint)
    }
}

/** 顶层私有：嵌套的 TickCache 也要用，放在 object 内会引入作用域歧义。 */
private fun fmt(v: Double): String = "%.4g".format(v)

package com.paruh.maxmath.ui.plot

import android.graphics.Bitmap
import android.graphics.Paint as AndroidPaint
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PaintingStyle
import androidx.compose.ui.graphics.nativeCanvas
import com.paruh.maxmath.engine.PlotAnnotations
import com.paruh.maxmath.parser.Evaluator
import com.paruh.maxmath.parser.Expr
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.log10
import kotlin.math.pow

/**
 * 2D 实时绘图画布：网格、坐标轴、刻度、曲线、零点/极值标注。
 * 同一套绘制逻辑既画 Compose Canvas，也离屏渲染高清 PNG（保存用）。
 */
object Plot2DPainter {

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

        canvas.drawRect(Rect(0f, 0f, size.width, size.height), androidx.compose.ui.graphics.Paint().apply { color = Color.White })

        val xTicks = ticks(range.xMin, range.xMax)
        val yTicks = ticks(range.yMin, range.yMax)
        val gridPaint = androidx.compose.ui.graphics.Paint().apply { color = Color(0xFFE0E0E0) }
        val axisPaint = androidx.compose.ui.graphics.Paint().apply { color = Color(0xFF666666) }
        for (x in xTicks) {
            canvas.drawLine(Offset(sx(x), 0f), Offset(sx(x), size.height), gridPaint)
        }
        for (y in yTicks) {
            canvas.drawLine(Offset(0f, sy(y)), Offset(size.width, sy(y)), gridPaint)
        }

        if (range.xMin < 0.0 && range.xMax > 0.0) {
            canvas.drawLine(Offset(sx(0.0), 0f), Offset(sx(0.0), size.height), axisPaint)
        }
        if (range.yMin < 0.0 && range.yMax > 0.0) {
            canvas.drawLine(Offset(0f, sy(0.0)), Offset(size.width, sy(0.0)), axisPaint)
        }

        val maxJump = h * 50.0
        expressions.forEachIndexed { index, expr ->
            val color = CURVE_COLORS[index % CURVE_COLORS.size]
            val paint = androidx.compose.ui.graphics.Paint().apply {
                this.color = color
                strokeWidth = 2.5f
                style = PaintingStyle.Stroke
            }
            val vars = HashMap<String, Double>()
            val segments = CurveSampler.segments(
                { x ->
                    vars["x"] = x
                    Evaluator.eval(expr, vars)
                },
                range.xMin,
                range.xMax,
                800,
                maxJump = maxJump,
            )
            for (segment in segments) {
                val path = Path()
                segment.forEachIndexed { i, (x, y) ->
                    if (i == 0) path.moveTo(sx(x), sy(y)) else path.lineTo(sx(x), sy(y))
                }
                canvas.drawPath(path, paint)
            }
        }

        annotations?.let { ann ->
            val zeroPaint = androidx.compose.ui.graphics.Paint().apply { color = Color(0xFFD62728) }
            val extremaPaint = androidx.compose.ui.graphics.Paint().apply { color = Color(0xFF2CA02C) }
            ann.zeros.forEach { x ->
                if (x in range.xMin..range.xMax) {
                    canvas.drawCircle(Offset(sx(x), sy(0.0)), 4f, zeroPaint)
                    drawLabel(canvas, "(${fmt(x)}, 0)", sx(x), sy(0.0) - 6f, textSizePx, Color(0xFFD62728))
                }
            }
            ann.extrema.forEach { (x, y) ->
                if (x in range.xMin..range.xMax && y in range.yMin..range.yMax) {
                    val cx = sx(x)
                    val cy = sy(y)
                    val diamond = Path().apply {
                        moveTo(cx, cy - 6f)
                        lineTo(cx + 6f, cy)
                        lineTo(cx, cy + 6f)
                        lineTo(cx - 6f, cy)
                        close()
                    }
                    canvas.drawPath(diamond, extremaPaint)
                    drawLabel(canvas, "(${fmt(x)}, ${fmt(y)})", cx, cy - 10f, textSizePx, Color(0xFF2CA02C))
                }
            }
        }

        drawTickLabels(canvas, size, range, xTicks, yTicks, textSizePx)
        canvas.drawRect(
            Rect(0f, 0f, size.width, size.height),
            androidx.compose.ui.graphics.Paint().apply {
                color = Color(0xFF999999)
                style = PaintingStyle.Stroke
                strokeWidth = 1f
            },
        )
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

    private fun ticks(min: Double, max: Double): List<Double> {
        val span = max - min
        if (span <= 0.0) return emptyList()
        val raw = span / 8.0
        val exp = floor(log10(raw))
        val fraction = raw / 10.0.pow(exp)
        val step = when {
            fraction <= 1.0 -> 1.0
            fraction <= 2.0 -> 2.0
            fraction <= 5.0 -> 5.0
            else -> 10.0
        } * 10.0.pow(exp)
        val result = mutableListOf<Double>()
        var v = ceil(min / step) * step
        while (v <= max + step * 1e-9) {
            result += v
            v += step
        }
        return result
    }

    private fun drawTickLabels(
        canvas: Canvas,
        size: Size,
        range: PlotRange,
        xTicks: List<Double>,
        yTicks: List<Double>,
        textSizePx: Float,
    ) {
        val paint = AndroidPaint(AndroidPaint.ANTI_ALIAS_FLAG).apply {
            color = android.graphics.Color.rgb(90, 90, 90)
            textSize = textSizePx
        }
        val native = canvas.nativeCanvas
        for (x in xTicks) {
            val px = ((x - range.xMin) / range.width * size.width).toFloat()
            val label = fmt(x)
            native.drawText(label, px - paint.measureText(label) / 2f, size.height - 4f, paint)
        }
        for (y in yTicks) {
            val py = ((range.yMax - y) / range.height * size.height).toFloat()
            val label = fmt(y)
            native.drawText(label, 4f, py - 4f, paint)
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
        val paint = AndroidPaint(AndroidPaint.ANTI_ALIAS_FLAG).apply {
            this.color = android.graphics.Color.argb(
                255,
                (color.red * 255).toInt(),
                (color.green * 255).toInt(),
                (color.blue * 255).toInt(),
            )
            textSize = textSizePx
        }
        canvas.nativeCanvas.drawText(text, x - paint.measureText(text) / 2f, y, paint)
    }

    private fun fmt(v: Double): String = "%.4g".format(v)
}

package com.paruh.maxmath.ui.console

import android.graphics.Paint as AndroidPaint
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Card
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.paruh.maxmath.engine.OctaveAxes
import com.paruh.maxmath.engine.OctaveFigure
import com.paruh.maxmath.engine.OctaveLine
import com.paruh.maxmath.ui.plot.PlotRange
import com.paruh.maxmath.ui.plot.PlotTicks
import com.paruh.maxmath.ui.plot.gl.GlMesh
import com.paruh.maxmath.ui.plot.gl.GlPlotKind
import com.paruh.maxmath.ui.plot.gl.GlViewState
import com.paruh.maxmath.ui.plot.gl.PlotGlController
import com.paruh.maxmath.ui.plot.gl.PlotGlSurface
import com.paruh.maxmath.ui.plot.GlGestureMath
import com.paruh.maxmath.ui.theme.GlPalette
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/**
 * Octave 控制台的绘图面板：按 subplot 布局渲染 2D 折线、3D 曲面/折线
 * 与等高线。每个子图的手势相互独立。
 */
@Composable
fun OctavePlotPanel(
    figure: OctaveFigure,
    modifier: Modifier = Modifier,
    stacked: Boolean = false,
    stackedScrollState: ScrollState? = null,
) {
    if (figure.axes.isEmpty()) return
    val rows = figure.rows.coerceAtLeast(1)
    val cols = figure.cols.coerceAtLeast(1)
    Column(
        modifier = modifier.testTag(OCTAVE_PLOT_PANEL_TAG),
        verticalArrangement = Arrangement.spacedBy(if (stacked) 12.dp else 4.dp),
    ) {
        if (stacked) {
            figure.axes.sortedBy { it.position }.forEach { axes ->
                Card(
                    Modifier
                        .fillMaxWidth()
                        .testTag("$OCTAVE_SUBPLOT_TAG_PREFIX${axes.position}"),
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .aspectRatio(1.35f)
                            .background(MaterialTheme.colorScheme.surfaceVariant),
                    ) {
                        OctaveAxesView(axes, stackedScrollState)
                    }
                }
            }
            return@Column
        }
        for (r in 0 until rows) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                for (c in 0 until cols) {
                    val index = r * cols + c + 1
                    val axes = figure.axes.firstOrNull { it.position == index }
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .aspectRatio(1.35f)
                            .background(MaterialTheme.colorScheme.surfaceVariant),
                    ) {
                        if (axes != null) {
                            OctaveAxesView(axes)
                        }
                    }
                }
            }
        }
    }
}

internal const val OCTAVE_PLOT_PANEL_TAG = "octave_plot_panel"
internal const val OCTAVE_SUBPLOT_TAG_PREFIX = "octave_subplot_"

@Composable
private fun OctaveAxesView(axes: OctaveAxes, pageScroll: ScrollState? = null) {
    Box(Modifier.fillMaxSize()) {
        when {
            axes.type == "3d" && axes.surfaces.isNotEmpty() ->
                OctaveGlPanel(GlPlotKind.SURFACE, axes, pageScroll)
            axes.type == "contour" && axes.contours.isNotEmpty() ->
                OctaveGlPanel(GlPlotKind.CONTOUR, axes, pageScroll)
            axes.type == "image" && axes.images.isNotEmpty() -> OctaveHeatmapPanel(axes, pageScroll)
            axes.type == "3d" && axes.lines3d.isNotEmpty() -> OctaveLine3dCanvas(axes, pageScroll)
            else -> OctaveLineCanvas(axes, pageScroll)
        }
        // 标题与坐标轴名用覆盖层，GL 画布不重复画文字。
        if (axes.title.isNotBlank()) {
            Text(
                axes.title,
                style = MaterialTheme.typography.labelMedium,
                modifier = Modifier.align(Alignment.TopCenter).padding(top = 2.dp),
            )
        }
        if (axes.xlabel.isNotBlank()) {
            Text(
                axes.xlabel,
                style = MaterialTheme.typography.labelSmall,
                modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 1.dp),
            )
        }
        if (axes.ylabel.isNotBlank()) {
            Text(
                axes.ylabel,
                style = MaterialTheme.typography.labelSmall,
                modifier = Modifier.align(Alignment.CenterStart).padding(start = 2.dp),
            )
        }
        if (axes.zlabel.isNotBlank()) {
            Text(
                axes.zlabel,
                style = MaterialTheme.typography.labelSmall,
                modifier = Modifier
                    .align(Alignment.CenterEnd)
                    .rotate(-90f)
                    .padding(end = 2.dp),
            )
        }
        if (axes.legend.isNotEmpty()) {
            Column(
                modifier = Modifier.align(Alignment.TopEnd).padding(top = 2.dp, end = 4.dp),
                verticalArrangement = Arrangement.spacedBy(1.dp),
            ) {
                axes.legend.take(6).forEach { item ->
                    Text(item, style = MaterialTheme.typography.labelSmall, fontSize = 9.sp)
                }
            }
        }
    }
}

private val lineColors = listOf(
    Color(0xFF1F77B4),
    Color(0xFFFF7F0E),
    Color(0xFF2CA02C),
    Color(0xFFD62728),
    Color(0xFF9467BD),
    Color(0xFF8C564B),
    Color(0xFFE377C2),
    Color(0xFF7F7F7F),
)

@Composable
private fun OctaveLineCanvas(axes: OctaveAxes, pageScroll: ScrollState? = null) {
    var range by remember(axes) {
        mutableStateOf(defaultRange(axes))
    }
    var size by remember { mutableStateOf(Size(1f, 1f)) }
    val annotationColor = MaterialTheme.colorScheme.onSurface.toArgb()
    val annotationSizePx = with(LocalDensity.current) { 11.sp.toPx() }
    val annotationPaint = remember(annotationColor, annotationSizePx) {
        AndroidPaint(AndroidPaint.ANTI_ALIAS_FLAG).apply {
            color = annotationColor
            textSize = annotationSizePx
        }
    }
    Canvas(
        modifier = Modifier
            .fillMaxSize()
            .onSizeChanged { size = Size(it.width.toFloat(), it.height.toFloat()) }
            .pointerInput(axes) {
                detectTransformGestures { _, pan, zoom, _ ->
                    range = panZoom(range, remainingPlotPan(pan, zoom, pageScroll), zoom, size)
                }
            },
    ) {
        drawLines(axes, range, size, annotationPaint)
    }
}

private fun androidx.compose.ui.graphics.drawscope.DrawScope.drawLines(
    axes: OctaveAxes,
    range: PlotRange,
    size: Size,
    annotationPaint: AndroidPaint,
) {
    if (size.width <= 0f || size.height <= 0f) return
    val w = range.width
    val h = range.height
    if (w <= 0.0 || h <= 0.0) return
    fun sx(x: Double): Float = ((x - range.xMin) / w * size.width).toFloat()
    fun sy(y: Double): Float = ((range.yMax - y) / h * size.height).toFloat()

    // 背景与网格
    drawRect(Color.White)
    if (axes.grid) {
        val gridColor = Color(0xFFE0E0E0)
        val gx = DoubleArray(PlotTicks.capacity(range.xMin, range.xMax, PlotTicks.TARGET_2D))
        val n = PlotTicks.into(gx, range.xMin, range.xMax, PlotTicks.TARGET_2D)
        for (i in 0 until n) {
            drawLine(gridColor, Offset(sx(gx[i]), 0f), Offset(sx(gx[i]), size.height), 1f)
        }
        val gy = DoubleArray(PlotTicks.capacity(range.yMin, range.yMax, PlotTicks.TARGET_2D))
        val m = PlotTicks.into(gy, range.yMin, range.yMax, PlotTicks.TARGET_2D)
        for (i in 0 until m) {
            drawLine(gridColor, Offset(0f, sy(gy[i])), Offset(size.width, sy(gy[i])), 1f)
        }
    }

    // 坐标轴与边框
    drawLine(Color(0xFF666666), Offset(0f, sy(0.0)), Offset(size.width, sy(0.0)), 1.2f)
    drawLine(Color(0xFF666666), Offset(sx(0.0), 0f), Offset(sx(0.0), size.height), 1.2f)

    // 数据线
    axes.lines.forEachIndexed { index, line ->
        val style = LineStyle.parse(line.style)
        val color = style.color ?: lineColors[index % lineColors.size]
        val path = Path()
        var started = false
        val n = min(line.x.size, line.y.size)
        for (i in 0 until n) {
            val x = line.x[i]
            val y = line.y[i]
            if (!x.isFinite() || !y.isFinite()) {
                started = false
                continue
            }
            val sxv = sx(x)
            val syv = sy(y)
            if (!started) {
                path.moveTo(sxv, syv)
                started = true
            } else {
                path.lineTo(sxv, syv)
            }
            if (style.marker != null && i % max(1, n / 40) == 0) {
                drawCircle(color, radius = 3f, center = Offset(sxv, syv))
            }
        }
        drawPath(path, color, style = Stroke(width = 2.2f))
    }

    axes.texts.forEach { annotation ->
        if (annotation.x.isFinite() && annotation.y.isFinite() && annotation.text.isNotEmpty()) {
            drawContext.canvas.nativeCanvas.drawText(
                annotation.text,
                sx(annotation.x) + 4f,
                sy(annotation.y) - 4f,
                annotationPaint,
            )
        }
    }
}

private fun panZoom(range: PlotRange, pan: Offset, zoom: Float, size: Size): PlotRange {
    val factor = 1f / zoom.coerceIn(0.2f, 8f)
    val w = range.width * factor
    val h = range.height * factor
    val cx = range.xMin + range.width / 2
    val cy = range.yMin + range.height / 2
    val dx = pan.x / size.width.coerceAtLeast(1f) * w
    val dy = pan.y / size.height.coerceAtLeast(1f) * h
    return PlotRange(
        xMin = cx - w / 2 - dx,
        xMax = cx + w / 2 - dx,
        yMin = cy - h / 2 + dy,
        yMax = cy + h / 2 + dy,
    )
}

private fun defaultRange(axes: OctaveAxes): PlotRange =
    computeRange(axes, includeLines = true)

/** 2D 与 GL 共用的数据范围：含 2D 折线时加 5% 边距，纯网格不加。 */
private fun computeRange(axes: OctaveAxes, includeLines: Boolean): PlotRange {
    var xMin = Double.POSITIVE_INFINITY
    var xMax = Double.NEGATIVE_INFINITY
    var yMin = Double.POSITIVE_INFINITY
    var yMax = Double.NEGATIVE_INFINITY
    if (includeLines) {
        axes.lines.forEach { line ->
            val n = min(line.x.size, line.y.size)
            for (i in 0 until n) {
                val x = line.x[i]
                val y = line.y[i]
                if (x.isFinite()) {
                    xMin = min(xMin, x)
                    xMax = max(xMax, x)
                }
                if (y.isFinite()) {
                    yMin = min(yMin, y)
                    yMax = max(yMax, y)
                }
            }
        }
    }
    axes.surfaces.forEach { s ->
        s.x.forEach { if (it.isFinite()) { xMin = min(xMin, it); xMax = max(xMax, it) } }
        s.y.forEach { if (it.isFinite()) { yMin = min(yMin, it); yMax = max(yMax, it) } }
    }
    axes.contours.forEach { c ->
        c.x.forEach { if (it.isFinite()) { xMin = min(xMin, it); xMax = max(xMax, it) } }
        c.y.forEach { if (it.isFinite()) { yMin = min(yMin, it); yMax = max(yMax, it) } }
    }
    if (!xMin.isFinite()) xMin = -1.0
    if (!xMax.isFinite()) xMax = 1.0
    if (!yMin.isFinite()) yMin = -1.0
    if (!yMax.isFinite()) yMax = 1.0
    if (xMax <= xMin) {
        xMax = xMin + 1
    }
    if (yMax <= yMin) {
        yMax = yMin + 1
    }
    val xPad = if (includeLines) (xMax - xMin) * 0.05 else 0.0
    val yPad = if (includeLines) (yMax - yMin) * 0.05 else 0.0
    var r = PlotRange(
        xMin = xMin - xPad,
        xMax = xMax + xPad,
        yMin = yMin - yPad,
        yMax = yMax + yPad,
    )
    axes.xlim?.takeIf { it.size == 2 && it[1] > it[0] }?.let {
        r = PlotRange(it[0], it[1], r.yMin, r.yMax)
    }
    axes.ylim?.takeIf { it.size == 2 && it[1] > it[0] }?.let {
        r = PlotRange(r.xMin, r.xMax, it[0], it[1])
    }
    return r
}

/** 简化 linespec 解析：颜色字符与标记（虚线绘制暂不实现）。 */
private data class ParsedLineStyle(val color: Color?, val marker: Char?)

private object LineStyle {
    fun parse(style: String): ParsedLineStyle {
        var color: Color? = null
        var marker: Char? = null
        style.forEach { ch ->
            when (ch) {
                'r' -> color = Color(0xFFD62728)
                'g' -> color = Color(0xFF2CA02C)
                'b' -> color = Color(0xFF1F77B4)
                'k' -> color = Color(0xFF222222)
                'm' -> color = Color(0xFF9467BD)
                'c' -> color = Color(0xFF17BECF)
                'y' -> color = Color(0xFFFFD700)
                'w' -> color = Color.White
                '.' -> marker = '.'
                'o', '+', '*', 'x', 's', 'd', '^', 'v', '<', '>' -> marker = ch
            }
        }
        return ParsedLineStyle(color, marker)
    }
}

@Composable
private fun OctaveGlPanel(kind: GlPlotKind, axes: OctaveAxes, pageScroll: ScrollState? = null) {
    val mesh = remember(axes, kind) {
        when (kind) {
            GlPlotKind.SURFACE -> buildSurfaceMesh(axes)
            GlPlotKind.CONTOUR -> buildContourMesh(axes)
        }
    }
    val range = remember(axes) { computeRange(axes, includeLines = false) }
    if (mesh == null) return
    val controller = remember { PlotGlController() }
    var state by remember(axes, kind) {
        mutableStateOf(octaveGlViewState(axes, kind))
    }
    var size by remember { mutableStateOf(Size(1f, 1f)) }
    LaunchedEffect(mesh, range, axes.azimuth, axes.elevation) {
        controller.setMesh(mesh, range)
        controller.setState(state)
    }
    Box(
        Modifier
            .fillMaxSize()
            .onSizeChanged { size = Size(it.width.toFloat(), it.height.toFloat()) }
            .pointerInput(axes, kind) {
                detectTransformGestures { _, pan, zoom, _ ->
                    val plotPan = remainingPlotPan(pan, zoom, pageScroll)
                    state = when (kind) {
                        GlPlotKind.SURFACE -> GlGestureMath.apply3d(state, plotPan, zoom)
                        GlPlotKind.CONTOUR -> GlGestureMath.applyContour(
                            state, plotPan, zoom, size.width, size.height,
                        )
                    }
                    controller.setState(state)
                }
            },
    ) {
        PlotGlSurface(
            controller = controller,
            modifier = Modifier.fillMaxSize(),
            palette = GlPalette.Light,
        )
        if (axes.colorbar) {
            val limits = axes.colorLimits(mesh.zMin.toDouble(), mesh.zMax.toDouble())
            ColorBar(
                colormap = axes.colormap,
                zMin = limits.first,
                zMax = limits.second,
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(top = 24.dp, end = 4.dp),
            )
        }
    }
}

@Composable
private fun OctaveHeatmapPanel(axes: OctaveAxes, pageScroll: ScrollState? = null) {
    val image = axes.images.firstOrNull() ?: return
    val finite = image.colors.filter(Double::isFinite)
    val fallbackMin = finite.minOrNull() ?: 0.0
    val fallbackMax = finite.maxOrNull()?.takeIf { it > fallbackMin } ?: (fallbackMin + 1.0)
    val limits = axes.colorLimits(fallbackMin, fallbackMax)
    Box(Modifier.fillMaxSize()) {
        Canvas(
            Modifier
                .fillMaxSize()
                .pointerInput(axes) {
                    detectTransformGestures { _, pan, zoom, _ ->
                        remainingPlotPan(pan, zoom, pageScroll)
                    }
                },
        ) {
            drawRect(Color.White)
            if (image.rows <= 0 || image.cols <= 0) return@Canvas
            val cellWidth = size.width / image.cols
            val cellHeight = size.height / image.rows
            val span = (limits.second - limits.first).takeIf { it > 0.0 } ?: 1.0
            for (row in 0 until image.rows) {
                val displayRow = if (axes.yDirection.equals("reverse", ignoreCase = true)) {
                    row
                } else {
                    image.rows - row - 1
                }
                for (column in 0 until image.cols) {
                    val value = image.colors.getOrNull(row * image.cols + column) ?: Double.NaN
                    val color = if (value.isFinite()) {
                        MatlabColormaps.color(
                            axes.colormap,
                            ((value - limits.first) / span).toFloat().coerceIn(0f, 1f),
                        )
                    } else {
                        Color.Transparent
                    }
                    drawRect(
                        color = color,
                        topLeft = Offset(column * cellWidth, displayRow * cellHeight),
                        size = Size(cellWidth + 1f, cellHeight + 1f),
                    )
                }
            }
            val xRange = image.x.finiteRange(1.0, image.cols.toDouble())
            val yRange = image.y.finiteRange(1.0, image.rows.toDouble())
            val xSpan = (xRange.second - xRange.first).takeIf { it > 0.0 } ?: 1.0
            val ySpan = (yRange.second - yRange.first).takeIf { it > 0.0 } ?: 1.0
            fun sx(value: Double): Float =
                ((value - xRange.first) / xSpan * size.width).toFloat()
            fun sy(value: Double): Float = if (axes.yDirection.equals("reverse", true)) {
                ((value - yRange.first) / ySpan * size.height).toFloat()
            } else {
                ((yRange.second - value) / ySpan * size.height).toFloat()
            }
            axes.lines.forEachIndexed { index, line ->
                val style = LineStyle.parse(line.style)
                val color = style.color ?: lineColors[index % lineColors.size]
                val path = Path()
                var started = false
                val count = min(line.x.size, line.y.size)
                for (point in 0 until count) {
                    val x = line.x[point]
                    val y = line.y[point]
                    if (!x.isFinite() || !y.isFinite()) {
                        started = false
                        continue
                    }
                    val position = Offset(sx(x), sy(y))
                    if (started) path.lineTo(position.x, position.y)
                    else {
                        path.moveTo(position.x, position.y)
                        started = true
                    }
                    if (style.marker != null) drawCircle(color, 4f, position)
                }
                drawPath(path, color, style = Stroke(width = 2.2f))
            }
        }
        if (axes.colorbar) {
            ColorBar(
                colormap = axes.colormap,
                zMin = limits.first,
                zMax = limits.second,
                modifier = Modifier.align(Alignment.TopEnd).padding(top = 24.dp, end = 4.dp),
            )
        }
    }
}

private fun DoubleArray.finiteRange(defaultMin: Double, defaultMax: Double): Pair<Double, Double> {
    var minimum = Double.POSITIVE_INFINITY
    var maximum = Double.NEGATIVE_INFINITY
    for (value in this) {
        if (value.isFinite()) {
            minimum = min(minimum, value)
            maximum = max(maximum, value)
        }
    }
    return if (minimum.isFinite() && maximum.isFinite() && maximum > minimum) {
        minimum to maximum
    } else {
        defaultMin to defaultMax
    }
}

private fun OctaveAxes.colorLimits(fallbackMin: Double, fallbackMax: Double): Pair<Double, Double> {
    val values = clim
    return if (values != null && values.size >= 2 && values[0].isFinite() &&
        values[1].isFinite() && values[1] > values[0]
    ) {
        values[0] to values[1]
    } else {
        fallbackMin to fallbackMax
    }
}

private fun remainingPlotPan(pan: Offset, zoom: Float, pageScroll: ScrollState?): Offset {
    if (pageScroll == null || abs(zoom - 1f) > 0.01f || pan.y == 0f) return pan
    val consumed = pageScroll.dispatchRawDelta(-pan.y)
    return Offset(pan.x, pan.y + consumed)
}

internal fun octaveGlViewState(axes: OctaveAxes, kind: GlPlotKind): GlViewState =
    GlViewState(
        kind = kind,
        azimuthDeg = axes.azimuth.toFloat(),
        elevationDeg = axes.elevation.toFloat(),
    )

private fun buildSurfaceMesh(axes: OctaveAxes): GlMesh? {
    val s = axes.surfaces.firstOrNull() ?: return null
    return PlotDataMesh.surface(s.x, s.y, s.z, s.rows, s.cols, axes.colormap)
}

private fun buildContourMesh(axes: OctaveAxes): GlMesh? {
    val c = axes.contours.firstOrNull() ?: return null
    val levelCount = if (c.levels.size >= 2) c.levels.size else 10
    return PlotDataMesh.contour(c.x, c.y, c.z, c.rows, c.cols, axes.colormap, levelCount)
}

@Composable
private fun ColorBar(colormap: String, zMin: Double, zMax: Double, modifier: Modifier = Modifier) {
    Box(modifier) {
        Column(
            modifier = Modifier
                .testTag("octave_color_legend")
                .width(112.dp)
                .height(42.dp)
                .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.92f))
                .padding(4.dp),
            verticalArrangement = Arrangement.spacedBy(3.dp),
        ) {
            Canvas(
                Modifier
                    .fillMaxWidth()
                    .height(12.dp),
            ) {
                val steps = 64
                val stepWidth = size.width / steps
                for (i in 0 until steps) {
                    val t = i / (steps - 1f)
                    drawRect(
                        color = MatlabColormaps.color(colormap, t),
                        topLeft = Offset(i * stepWidth, 0f),
                        size = Size(stepWidth + 1f, size.height),
                    )
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    PlotTicks.formatValue(zMin),
                    style = MaterialTheme.typography.labelSmall,
                    fontSize = 8.sp,
                )
                Text(
                    PlotTicks.formatValue(zMax),
                    style = MaterialTheme.typography.labelSmall,
                    fontSize = 8.sp,
                    textAlign = TextAlign.End,
                )
            }
        }
    }
}

@Composable
private fun OctaveLine3dCanvas(axes: OctaveAxes, pageScroll: ScrollState? = null) {
    var azimuth by remember(axes) { mutableFloatStateOf(axes.azimuth.toFloat()) }
    var elevation by remember(axes) { mutableFloatStateOf(axes.elevation.toFloat()) }
    var size by remember { mutableStateOf(Size(1f, 1f)) }
    Canvas(
        Modifier
            .fillMaxSize()
            .onSizeChanged { size = Size(it.width.toFloat(), it.height.toFloat()) }
            .pointerInput(axes) {
                detectTransformGestures { _, pan, zoom, _ ->
                    val plotPan = remainingPlotPan(pan, zoom, pageScroll)
                    azimuth = (azimuth - plotPan.x * 0.5f) % 360f
                    elevation = (elevation + plotPan.y * 0.5f).coerceIn(-89f, 89f)
                }
            },
    ) {
        drawRect(Color.White)
        var xMin = Double.POSITIVE_INFINITY
        var xMax = Double.NEGATIVE_INFINITY
        var yMin = Double.POSITIVE_INFINITY
        var yMax = Double.NEGATIVE_INFINITY
        var zMin = Double.POSITIVE_INFINITY
        var zMax = Double.NEGATIVE_INFINITY
        axes.lines3d.forEach { l ->
            l.x.forEach { if (it.isFinite()) { xMin = min(xMin, it); xMax = max(xMax, it) } }
            l.y.forEach { if (it.isFinite()) { yMin = min(yMin, it); yMax = max(yMax, it) } }
            l.z.forEach { if (it.isFinite()) { zMin = min(zMin, it); zMax = max(zMax, it) } }
        }
        if (!xMin.isFinite()) return@Canvas
        val sx0 = (azimuth * PI / 180f).toFloat()
        val sy0 = (elevation * PI / 180f).toFloat()
        val cosA = cos(sx0)
        val sinA = sin(sx0)
        val cosE = cos(sy0)
        val sinE = sin(sy0)
        val cx = (xMin + xMax) / 2
        val cy = (yMin + yMax) / 2
        val cz = (zMin + zMax) / 2
        val scale = size.minDimension / maxOf(xMax - xMin, yMax - yMin, zMax - zMin) * 0.8f
        fun proj(x: Double, y: Double, z: Double): Offset {
            val xr = x - cx
            val yr = y - cy
            val zr = z - cz
            val x1 = cosA * xr - sinA * yr
            val y1 = sinA * xr + cosA * yr
            val z1 = zr
            val x2 = x1
            val y2 = cosE * y1 - sinE * z1
            val z2 = sinE * y1 + cosE * z1
            return Offset(
                (size.width / 2 + x2 * scale).toFloat(),
                (size.height / 2 - y2 * scale).toFloat(),
            )
        }
        axes.lines3d.forEachIndexed { index, line ->
            val color = lineColors[index % lineColors.size]
            val path = Path()
            var started = false
            val n = minOf(line.x.size, line.y.size, line.z.size)
            for (i in 0 until n) {
                val p = proj(line.x[i], line.y[i], line.z[i])
                if (!line.x[i].isFinite() || !line.y[i].isFinite() || !line.z[i].isFinite()) {
                    started = false
                    continue
                }
                if (!started) {
                    path.moveTo(p.x, p.y)
                    started = true
                } else {
                    path.lineTo(p.x, p.y)
                }
            }
            drawPath(path, color, style = Stroke(width = 2.2f))
        }
    }
}

package com.paruh.maxmath.ui.plot.gl

import com.paruh.maxmath.ui.plot.PlotRange
import com.paruh.maxmath.ui.plot.PlotTicks

/** 一条数值标签：文本 + 它在归一化空间里的锚点，渲染时以锚点为中心贴屏。 */
data class AxisLabel(
    val text: String,
    val x: Float,
    val y: Float,
    val z: Float,
)

/**
 * 坐标轴几何。顶点都在**归一化空间**（数据范围映射到 [-1,1]），
 * 与 [PlotGlRenderer] 画覆盖层时用的 model 矩阵（不含 normalize 那一步）一致。
 */
class GlAxes(
    /** 三条主轴各 2 个顶点；等高线没有 z 轴，对应数组为空。 */
    val axisX: FloatArray,
    val axisY: FloatArray,
    val axisZ: FloatArray,
    /** 其余边框线与全部刻度短线，同色绘制。 */
    val frame: FloatArray,
    val labels: List<AxisLabel>,
)

/**
 * 由数据范围生成 3D/等高线的坐标轴：包围盒、主轴、刻度短线与数值标签。
 *
 * 原先这里只有三条从 -1.2 到 1.2 的固定直线，既不表示数据边界也没有任何
 * 数值——看到一个曲面却无从知道它横跨的是 -5..5 还是 -0.5..0.5。现在盒子
 * **就是**数据边界，刻度落在 [PlotTicks] 给出的整值上，与 2D 模式同一套算法，
 * 所以同一个函数在两种模式下的刻度是对得上的。
 *
 * 纯计算、不依赖 GL，可在 JVM 单测。只在网格上传时跑，不在逐帧路径上。
 */
object PlotGlAxes {

    /** 刻度短线长度（归一化单位）。 */
    const val TICK = 0.05f

    /** 数值标签锚点相对刻度末端再向外推的距离。 */
    private const val LABEL_GAP = 0.09f

    /** 轴名（x/y/z）锚点向外推的距离，要躲开数值标签。 */
    private const val NAME_GAP = 0.30f

    /** z 轴刻度朝盒外的对角方向伸，免得和 x、y 的标签在角上叠一起。 */
    private const val DIAGONAL = 0.70710678f

    private val EXTREMES = floatArrayOf(-1f, 1f)

    fun build(range: PlotRange, zMin: Float, zMax: Float, kind: GlPlotKind): GlAxes {
        val surface = kind == GlPlotKind.SURFACE
        // 曲面的轴画在包围盒底面，等高线是俯视平面图，一切都在 z=0。
        val floor = if (surface) -1f else 0f

        val frame = LineBuilder()
        val labels = ArrayList<AxisLabel>(32)

        val axisX = floatArrayOf(-1f, -1f, floor, 1f, -1f, floor)
        val axisY = floatArrayOf(-1f, -1f, floor, -1f, 1f, floor)
        val axisZ = if (surface) floatArrayOf(-1f, -1f, -1f, -1f, -1f, 1f) else FloatArray(0)

        if (surface) {
            boxEdges(frame)
        } else {
            // 等高线只补上边与右边——下边、左边已经是两条主轴。
            frame.add(-1f, 1f, floor, 1f, 1f, floor)
            frame.add(1f, -1f, floor, 1f, 1f, floor)
        }

        // x 刻度：沿 x 棱，朝 -y 伸。
        forEachTick(range.xMin, range.xMax) { value, n ->
            frame.add(n, -1f, floor, n, -1f - TICK, floor)
            labels += AxisLabel(PlotTicks.format(value), n, -1f - TICK - LABEL_GAP, floor)
        }
        labels += AxisLabel("x", 1f, -1f - TICK - NAME_GAP, floor)

        // y 刻度：沿 y 棱，朝 -x 伸。
        forEachTick(range.yMin, range.yMax) { value, n ->
            frame.add(-1f, n, floor, -1f - TICK, n, floor)
            labels += AxisLabel(PlotTicks.format(value), -1f - TICK - LABEL_GAP, n, floor)
        }
        labels += AxisLabel("y", -1f - TICK - NAME_GAP, 1f, floor)

        // z 刻度：只有曲面有。z 的范围来自网格实际取到的函数值，不是用户输入。
        if (surface) {
            val stub = TICK * DIAGONAL
            val anchor = (TICK + LABEL_GAP) * DIAGONAL
            forEachTick(zMin.toDouble(), zMax.toDouble()) { value, n ->
                frame.add(-1f, -1f, n, -1f - stub, -1f - stub, n)
                labels += AxisLabel(PlotTicks.format(value), -1f - anchor, -1f - anchor, n)
            }
            val nameOut = (TICK + NAME_GAP) * DIAGONAL
            labels += AxisLabel("z", -1f - nameOut, -1f - nameOut, 1f)
        }

        return GlAxes(axisX, axisY, axisZ, frame.build(), labels)
    }

    /**
     * 遍历 [min]..[max] 上的刻度，回调收到数据值与它的归一化坐标。
     *
     * 贴在两端的刻度会被跳过：它们正好压在包围盒的棱上，标签也会和轴名打架。
     */
    private inline fun forEachTick(min: Double, max: Double, emit: (value: Double, n: Float) -> Unit) {
        val extent = max - min
        if (!(extent > 0.0)) return
        val capacity = PlotTicks.capacity(min, max, PlotTicks.TARGET_GL)
        if (capacity == 0) return
        val values = DoubleArray(capacity)
        val count = PlotTicks.into(values, min, max, PlotTicks.TARGET_GL)
        val center = (min + max) / 2.0
        for (i in 0 until count) {
            val n = (2.0 * (values[i] - center) / extent).toFloat()
            if (n <= -0.999f || n >= 0.999f) continue
            emit(values[i], n)
        }
    }

    /** 包围盒 12 条棱里除去三条主轴的那 9 条。 */
    private fun boxEdges(out: LineBuilder) {
        for (y in EXTREMES) {
            for (z in EXTREMES) {
                if (y == -1f && z == -1f) continue // x 主轴
                out.add(-1f, y, z, 1f, y, z)
            }
        }
        for (x in EXTREMES) {
            for (z in EXTREMES) {
                if (x == -1f && z == -1f) continue // y 主轴
                out.add(x, -1f, z, x, 1f, z)
            }
        }
        for (x in EXTREMES) {
            for (y in EXTREMES) {
                if (x == -1f && y == -1f) continue // z 主轴
                out.add(x, y, -1f, x, y, 1f)
            }
        }
    }

    /** 可增长的线段缓冲。用 ArrayList<Float> 会把每个坐标都装箱。 */
    private class LineBuilder {
        private var data = FloatArray(256)
        private var count = 0

        fun add(x0: Float, y0: Float, z0: Float, x1: Float, y1: Float, z1: Float) {
            if (count + 6 > data.size) data = data.copyOf(data.size * 2)
            data[count] = x0
            data[count + 1] = y0
            data[count + 2] = z0
            data[count + 3] = x1
            data[count + 4] = y1
            data[count + 5] = z1
            count += 6
        }

        fun build(): FloatArray = if (count == data.size) data else data.copyOf(count)
    }
}

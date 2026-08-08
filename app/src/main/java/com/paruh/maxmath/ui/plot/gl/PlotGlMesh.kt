package com.paruh.maxmath.ui.plot.gl

import com.paruh.maxmath.parser.CompiledExpr
import com.paruh.maxmath.parser.Expr
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.sqrt

/**
 * GPU 渲染用的网格数据。构建是纯 Kotlin 计算（不依赖 GL），可在 JVM 单测。
 *
 * - [PlotGlMesh.buildSurface]：3D 曲面，带逐顶点法线用于光照。
 * - [PlotGlMesh.buildContour]：等高线热力图（顶视图），z 编码为颜色，
 *   另生成等值线段 [GlMesh.contourLines]。
 *
 * 默认 120×120 网格有 14161 个单元，内层循环里任何一次装箱都会被放大成
 * 十万级分配，因此索引、等值线与配色全部写进预分配数组。
 */
data class GlMesh(
    val positions: FloatArray,
    val normals: FloatArray,
    val colors: FloatArray,
    val indices: IntArray,
    val contourLines: FloatArray,
    val zMin: Float,
    val zMax: Float,
)

object PlotGlMesh {

    const val DEFAULT_GRID = 120

    /** GL ES 2.0 用 unsigned short 索引，n×n 顶点要求 n² ≤ 65535。 */
    const val MAX_GRID = 255

    /** 槽位顺序：slots[0] = x，slots[1] = y。 */
    private val XY_VARS = listOf("x", "y")

    /**
     * 按缩放倍数挑网格密度。
     *
     * 曲面放大时数据范围不变（转着看的东西再改范围会让人失去方位感），
     * 所以「更多细节」只能来自更密的网格——否则放大后看到的只是被拉大的
     * 多边形。按 √zoom 增长：屏幕上的三角形边长大致维持不变。
     */
    fun gridFor(zoom: Float): Int =
        (DEFAULT_GRID * sqrt(zoom.coerceAtLeast(1f))).toInt().coerceIn(DEFAULT_GRID, MAX_GRID)

    fun buildSurface(
        expr: Expr,
        xMin: Double,
        xMax: Double,
        yMin: Double,
        yMax: Double,
        grid: Int = DEFAULT_GRID,
    ): GlMesh {
        require(grid in 2..MAX_GRID) { "grid 必须在 2..$MAX_GRID 之间（GL ES 2.0 索引上限 65535）" }
        val (xs, ys, zs) = evaluateGrid(expr, xMin, xMax, yMin, yMax, grid)
        val n = grid
        val positions = FloatArray(n * n * 3)
        val normals = FloatArray(n * n * 3)
        val colors = FloatArray(n * n * 4)
        val (zMin, zMax) = finiteRange(zs)
        val zSpan = if (zMax > zMin) zMax - zMin else 1f

        for (i in 0 until n) {
            for (j in 0 until n) {
                val idx = i * n + j
                positions[idx * 3] = xs[i].toFloat()
                positions[idx * 3 + 1] = ys[j].toFloat()
                positions[idx * 3 + 2] = zs[idx]
                val t = if (zs[idx].isFinite()) (zs[idx] - zMin) / zSpan else 0f
                viridisInto(t, colors, idx * 4)
                colors[idx * 4 + 3] = 1f
            }
        }

        val indices = IntArray((n - 1) * (n - 1) * 6)
        var written = 0
        for (i in 0 until n - 1) {
            for (j in 0 until n - 1) {
                val a = i * n + j
                val b = a + 1
                val c = a + n + 1
                val d = a + n
                if (allFinite(zs, a, b, c, d)) {
                    indices[written] = a
                    indices[written + 1] = b
                    indices[written + 2] = c
                    indices[written + 3] = a
                    indices[written + 4] = c
                    indices[written + 5] = d
                    written += 6
                    accumulateNormal(positions, normals, a, b, c, d)
                }
            }
        }

        for (v in 0 until n * n) {
            val nx = normals[v * 3]
            val ny = normals[v * 3 + 1]
            val nz = normals[v * 3 + 2]
            val len = sqrt(nx * nx + ny * ny + nz * nz)
            if (len > 1e-6f) {
                normals[v * 3] = nx / len
                normals[v * 3 + 1] = ny / len
                normals[v * 3 + 2] = nz / len
            } else {
                normals[v * 3 + 2] = 1f
            }
        }

        return GlMesh(
            positions = positions,
            normals = normals,
            colors = colors,
            indices = if (written == indices.size) indices else indices.copyOf(written),
            contourLines = FloatArray(0),
            zMin = zMin,
            zMax = zMax,
        )
    }

    fun buildContour(
        expr: Expr,
        xMin: Double,
        xMax: Double,
        yMin: Double,
        yMax: Double,
        grid: Int = DEFAULT_GRID,
        levels: Int = 10,
    ): GlMesh {
        require(grid in 2..MAX_GRID) { "grid 必须在 2..$MAX_GRID 之间（GL ES 2.0 索引上限 65535）" }
        val (xs, ys, zs) = evaluateGrid(expr, xMin, xMax, yMin, yMax, grid)
        val n = grid
        val positions = FloatArray(n * n * 3)
        val normals = FloatArray(n * n * 3)
        val colors = FloatArray(n * n * 4)
        val (zMin, zMax) = finiteRange(zs)
        val zSpan = if (zMax > zMin) zMax - zMin else 1f

        for (i in 0 until n) {
            for (j in 0 until n) {
                val idx = i * n + j
                positions[idx * 3] = xs[i].toFloat()
                positions[idx * 3 + 1] = ys[j].toFloat()
                positions[idx * 3 + 2] = 0f
                normals[idx * 3 + 2] = 1f
                val t = if (zs[idx].isFinite()) (zs[idx] - zMin) / zSpan else 0f
                viridisInto(t, colors, idx * 4)
                colors[idx * 4 + 3] = if (zs[idx].isFinite()) 1f else 0f
            }
        }

        val indices = IntArray((n - 1) * (n - 1) * 6)
        var written = 0
        for (i in 0 until n - 1) {
            for (j in 0 until n - 1) {
                val a = i * n + j
                val b = a + 1
                val c = a + n + 1
                val d = a + n
                if (allFinite(zs, a, b, c, d)) {
                    indices[written] = a
                    indices[written + 1] = b
                    indices[written + 2] = c
                    indices[written + 3] = a
                    indices[written + 4] = c
                    indices[written + 5] = d
                    written += 6
                }
            }
        }

        return GlMesh(
            positions = positions,
            normals = normals,
            colors = colors,
            indices = if (written == indices.size) indices else indices.copyOf(written),
            contourLines = buildContourLines(xs, ys, zs, n, zMin, zMax, levels),
            zMin = zMin,
            zMax = zMax,
        )
    }

    private fun allFinite(zs: FloatArray, a: Int, b: Int, c: Int, d: Int): Boolean =
        zs[a].isFinite() && zs[b].isFinite() && zs[c].isFinite() && zs[d].isFinite()

    /**
     * 在 n×n 网格上求值。表达式先 [CompiledExpr.compile] 一次，之后每个采样点
     * 只有 double 运算：走 `Evaluator` 的话，每个点都要重新解析每个数字字面量
     * 并对 x、y 各做一次装箱的 HashMap 查找，而这里默认要跑 14400 个点。
     */
    private fun evaluateGrid(
        expr: Expr,
        xMin: Double,
        xMax: Double,
        yMin: Double,
        yMax: Double,
        n: Int,
    ): Triple<DoubleArray, DoubleArray, FloatArray> {
        val xs = linspace(xMin, xMax, n)
        val ys = linspace(yMin, yMax, n)
        val zs = FloatArray(n * n)
        val compiled = CompiledExpr.compile(expr, XY_VARS)
        val slots = compiled.newSlots()
        for (i in 0 until n) {
            slots[0] = xs[i]
            for (j in 0 until n) {
                slots[1] = ys[j]
                zs[i * n + j] = compiled.eval(slots).toFloat()
            }
        }
        return Triple(xs, ys, zs)
    }

    private fun linspace(start: Double, end: Double, n: Int): DoubleArray {
        val out = DoubleArray(n)
        for (i in 0 until n) {
            out[i] = if (n == 1) start else start + (end - start) * i / (n - 1)
        }
        return out
    }

    private fun finiteRange(zs: FloatArray): Pair<Float, Float> {
        var min = Float.POSITIVE_INFINITY
        var max = Float.NEGATIVE_INFINITY
        for (z in zs) {
            if (z.isFinite()) {
                if (z < min) min = z
                if (z > max) max = z
            }
        }
        if (!min.isFinite()) min = 0f
        if (!max.isFinite()) max = 1f
        return min to max
    }

    private fun accumulateNormal(
        positions: FloatArray,
        normals: FloatArray,
        a: Int,
        b: Int,
        c: Int,
        d: Int,
    ) {
        val ax = positions[a * 3]
        val ay = positions[a * 3 + 1]
        val az = positions[a * 3 + 2]
        val bx = positions[b * 3]
        val by = positions[b * 3 + 1]
        val bz = positions[b * 3 + 2]
        val dx = positions[d * 3]
        val dy = positions[d * 3 + 1]
        val dz = positions[d * 3 + 2]

        val e1x = bx - ax
        val e1y = by - ay
        val e1z = bz - az
        val e2x = dx - ax
        val e2y = dy - ay
        val e2z = dz - az
        var nx = e1y * e2z - e1z * e2y
        var ny = e1z * e2x - e1x * e2z
        var nz = e1x * e2y - e1y * e2x
        val len = sqrt(nx * nx + ny * ny + nz * nz)
        if (len > 1e-8f) {
            nx /= len
            ny /= len
            nz /= len
            // 手动展开：intArrayOf(a,b,c,d) 会在每个单元多分配一个数组。
            addNormal(normals, a, nx, ny, nz)
            addNormal(normals, b, nx, ny, nz)
            addNormal(normals, c, nx, ny, nz)
            addNormal(normals, d, nx, ny, nz)
        }
    }

    private fun addNormal(normals: FloatArray, v: Int, nx: Float, ny: Float, nz: Float) {
        normals[v * 3] += nx
        normals[v * 3 + 1] += ny
        normals[v * 3 + 2] += nz
    }

    /**
     * Marching squares。**按单元遍历，等值线在内层**——反过来（原实现）意味着
     * 默认 10 条等值线要把 14161 个单元各走 10 遍，每遍重读四个角、重做一次
     * 有限性判断，一共 141610 次。
     *
     * 单元一次读齐四角后，只有落在 [cellMin, cellMax] 之间的等值线才可能穿过
     * 它，典型单元因此只需试 1~2 条而不是全部 10 条。
     *
     * 与原实现相比线段的**输出顺序**从「按层」变成「按单元」。它们是各自独立、
     * 同色的 GL_LINES，画面完全相同。
     */
    private fun buildContourLines(
        xs: DoubleArray,
        ys: DoubleArray,
        zs: FloatArray,
        n: Int,
        zMin: Float,
        zMax: Float,
        levelCount: Int,
    ): FloatArray {
        if (zMax <= zMin || levelCount <= 0) return FloatArray(0)
        val divisions = levelCount + 1
        val levels = FloatArray(levelCount) { zMin + (zMax - zMin) * (it + 1) / divisions }
        // 等值线等距，所以「z 值 → 等值线下标」是一次乘法。
        val toLevelIndex = divisions.toDouble() / (zMax - zMin).toDouble()

        var lines = FloatArray(1024)
        var count = 0
        // 一个单元最多 4 个交点，每个交点存 (x, y)。
        val hits = DoubleArray(8)
        for (i in 0 until n - 1) {
            for (j in 0 until n - 1) {
                val a = i * n + j
                val b = a + 1
                val c = a + n + 1
                val d = a + n
                val za = zs[a]
                val zb = zs[b]
                val zc = zs[c]
                val zd = zs[d]
                if (!za.isFinite() || !zb.isFinite() || !zc.isFinite() || !zd.isFinite()) continue
                val cellMin = minOf(minOf(za, zb), minOf(zc, zd))
                val cellMax = maxOf(maxOf(za, zb), maxOf(zc, zd))

                // 下标区间两端各放宽一格，格内再用 [cellMin, cellMax] 精确判断：
                // 区间只用来剪枝，判定权在精确比较手里，浮点舍入漏不掉线段。
                val kLo = (ceil((cellMin - zMin).toDouble() * toLevelIndex).toInt() - 2)
                    .coerceAtLeast(0)
                val kHi = floor((cellMax - zMin).toDouble() * toLevelIndex).toInt()
                    .coerceAtMost(levelCount - 1)
                for (k in kLo..kHi) {
                    val level = levels[k]
                    if (level < cellMin || level > cellMax) continue
                    var hitCount = 0
                    hitCount = addEdgeHit(hits, hitCount, za, zb, xs[i], ys[j], xs[i + 1], ys[j], level)
                    hitCount = addEdgeHit(hits, hitCount, zb, zc, xs[i + 1], ys[j], xs[i + 1], ys[j + 1], level)
                    hitCount = addEdgeHit(hits, hitCount, zc, zd, xs[i + 1], ys[j + 1], xs[i], ys[j + 1], level)
                    hitCount = addEdgeHit(hits, hitCount, zd, za, xs[i], ys[j + 1], xs[i], ys[j], level)
                    var p = 0
                    while (p + 1 < hitCount) {
                        if (count + 6 > lines.size) lines = lines.copyOf(lines.size * 2)
                        lines[count] = hits[p * 2].toFloat()
                        lines[count + 1] = hits[p * 2 + 1].toFloat()
                        lines[count + 2] = 0f
                        lines[count + 3] = hits[(p + 1) * 2].toFloat()
                        lines[count + 4] = hits[(p + 1) * 2 + 1].toFloat()
                        lines[count + 5] = 0f
                        count += 6
                        p += 2
                    }
                }
            }
        }
        return if (count == lines.size) lines else lines.copyOf(count)
    }

    /** 命中则把交点写入 [hits] 并返回新的交点数，否则原样返回。 */
    private fun addEdgeHit(
        hits: DoubleArray,
        hitCount: Int,
        z0: Float,
        z1: Float,
        x0: Double,
        y0: Double,
        x1: Double,
        y1: Double,
        level: Float,
    ): Int {
        val d0 = z0 - level
        val d1 = z1 - level
        if (d0 * d1 > 0f) return hitCount
        if (d0 == d1) return hitCount
        val t = (d0 / (d0 - d1)).toDouble()
        hits[hitCount * 2] = x0 + (x1 - x0) * t
        hits[hitCount * 2 + 1] = y0 + (y1 - y0) * t
        return hitCount + 1
    }

    /** 近似 viridis 色表，线性插值；直接写入目标数组，避免逐点分配。 */
    private fun viridisInto(t: Float, dest: FloatArray, offset: Int) {
        val stops = VIRIDIS_STOPS.size / 3
        val x = (t.coerceIn(0f, 1f)) * (stops - 1)
        val i = x.toInt().coerceIn(0, stops - 2)
        val f = x - i
        val a = i * 3
        val b = a + 3
        dest[offset] = VIRIDIS_STOPS[a] + (VIRIDIS_STOPS[b] - VIRIDIS_STOPS[a]) * f
        dest[offset + 1] = VIRIDIS_STOPS[a + 1] + (VIRIDIS_STOPS[b + 1] - VIRIDIS_STOPS[a + 1]) * f
        dest[offset + 2] = VIRIDIS_STOPS[a + 2] + (VIRIDIS_STOPS[b + 2] - VIRIDIS_STOPS[a + 2]) * f
    }

    /** 11 个 RGB 停靠点，扁平存放。 */
    private val VIRIDIS_STOPS = floatArrayOf(
        0.267f, 0.005f, 0.329f,
        0.283f, 0.141f, 0.458f,
        0.254f, 0.265f, 0.530f,
        0.207f, 0.372f, 0.553f,
        0.164f, 0.471f, 0.558f,
        0.128f, 0.567f, 0.551f,
        0.135f, 0.659f, 0.518f,
        0.267f, 0.749f, 0.441f,
        0.478f, 0.821f, 0.318f,
        0.741f, 0.873f, 0.150f,
        0.993f, 0.906f, 0.144f,
    )
}

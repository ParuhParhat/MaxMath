package com.paruh.maxmath.ui.plot.gl

import com.paruh.maxmath.parser.Evaluator
import com.paruh.maxmath.parser.Expr
import kotlin.math.sqrt

/**
 * GPU 渲染用的网格数据。构建是纯 Kotlin 计算（不依赖 GL），可在 JVM 单测。
 *
 * - [PlotGlMesh.buildSurface]：3D 曲面，带逐顶点法线用于光照。
 * - [PlotGlMesh.buildContour]：等高线热力图（顶视图），z 编码为颜色，
 *   另生成等值线段 [GlMesh.contourLines]。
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

    private const val DEFAULT_GRID = 120

    fun buildSurface(
        expr: Expr,
        xMin: Double,
        xMax: Double,
        yMin: Double,
        yMax: Double,
        grid: Int = DEFAULT_GRID,
    ): GlMesh {
        require(grid in 2..255) { "grid 必须在 2..255 之间（GL ES 2.0 索引上限 65535）" }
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
                val rgb = viridis(t)
                colors[idx * 4] = rgb[0]
                colors[idx * 4 + 1] = rgb[1]
                colors[idx * 4 + 2] = rgb[2]
                colors[idx * 4 + 3] = 1f
            }
        }

        val indexList = mutableListOf<Int>()
        for (i in 0 until n - 1) {
            for (j in 0 until n - 1) {
                val a = i * n + j
                val b = a + 1
                val c = a + n + 1
                val d = a + n
                if (listOf(a, b, c, d).all { zs[it].isFinite() }) {
                    indexList += a
                    indexList += b
                    indexList += c
                    indexList += a
                    indexList += c
                    indexList += d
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
            indices = indexList.toIntArray(),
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
        require(grid in 2..255) { "grid 必须在 2..255 之间（GL ES 2.0 索引上限 65535）" }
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
                val rgb = viridis(t)
                colors[idx * 4] = rgb[0]
                colors[idx * 4 + 1] = rgb[1]
                colors[idx * 4 + 2] = rgb[2]
                colors[idx * 4 + 3] = if (zs[idx].isFinite()) 1f else 0f
            }
        }

        val indexList = mutableListOf<Int>()
        for (i in 0 until n - 1) {
            for (j in 0 until n - 1) {
                val a = i * n + j
                val b = a + 1
                val c = a + n + 1
                val d = a + n
                if (listOf(a, b, c, d).all { zs[it].isFinite() }) {
                    indexList += a
                    indexList += b
                    indexList += c
                    indexList += a
                    indexList += c
                    indexList += d
                }
            }
        }

        return GlMesh(
            positions = positions,
            normals = normals,
            colors = colors,
            indices = indexList.toIntArray(),
            contourLines = buildContourLines(xs, ys, zs, n, zMin, zMax, levels),
            zMin = zMin,
            zMax = zMax,
        )
    }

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
        val vars = HashMap<String, Double>()
        for (i in 0 until n) {
            vars["x"] = xs[i]
            for (j in 0 until n) {
                vars["y"] = ys[j]
                zs[i * n + j] = Evaluator.eval(expr, vars).toFloat()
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
        val cx = positions[c * 3]
        val cy = positions[c * 3 + 1]
        val cz = positions[c * 3 + 2]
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
            for (v in intArrayOf(a, b, c, d)) {
                normals[v * 3] += nx
                normals[v * 3 + 1] += ny
                normals[v * 3 + 2] += nz
            }
        }
    }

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
        val lines = mutableListOf<Float>()
        for (k in 0 until levelCount) {
            val level = zMin + (zMax - zMin) * (k + 1) / (levelCount + 1)
            for (i in 0 until n - 1) {
                for (j in 0 until n - 1) {
                    val a = i * n + j
                    val b = a + 1
                    val c = a + n + 1
                    val d = a + n
                    if (!listOf(a, b, c, d).all { zs[it].isFinite() }) continue
                    val hits = mutableListOf<DoubleArray>()
                    edgeHit(zs[a], zs[b], xs[i], ys[j], xs[i + 1], ys[j], level)?.let { hits += it }
                    edgeHit(zs[b], zs[c], xs[i + 1], ys[j], xs[i + 1], ys[j + 1], level)?.let { hits += it }
                    edgeHit(zs[c], zs[d], xs[i + 1], ys[j + 1], xs[i], ys[j + 1], level)?.let { hits += it }
                    edgeHit(zs[d], zs[a], xs[i], ys[j + 1], xs[i], ys[j], level)?.let { hits += it }
                    var p = 0
                    while (p + 1 < hits.size) {
                        val p0 = hits[p]
                        val p1 = hits[p + 1]
                        lines += p0[0].toFloat()
                        lines += p0[1].toFloat()
                        lines += 0f
                        lines += p1[0].toFloat()
                        lines += p1[1].toFloat()
                        lines += 0f
                        p += 2
                    }
                }
            }
        }
        return lines.toFloatArray()
    }

    private fun edgeHit(
        z0: Float,
        z1: Float,
        x0: Double,
        y0: Double,
        x1: Double,
        y1: Double,
        level: Float,
    ): DoubleArray? {
        val d0 = z0 - level
        val d1 = z1 - level
        if (d0 * d1 > 0f) return null
        if (d0 == d1) return null
        val t = (d0 / (d0 - d1)).toDouble()
        return doubleArrayOf(x0 + (x1 - x0) * t, y0 + (y1 - y0) * t)
    }

    /** 近似 viridis 色表，线性插值。 */
    private fun viridis(t: Float): FloatArray {
        val x = (t.coerceIn(0f, 1f)) * (VIRIDIS_STOPS.size - 1)
        val i = x.toInt().coerceIn(0, VIRIDIS_STOPS.size - 2)
        val f = x - i
        val a = VIRIDIS_STOPS[i]
        val b = VIRIDIS_STOPS[i + 1]
        return floatArrayOf(
            a[0] + (b[0] - a[0]) * f,
            a[1] + (b[1] - a[1]) * f,
            a[2] + (b[2] - a[2]) * f,
        )
    }

    private val VIRIDIS_STOPS = listOf(
        floatArrayOf(0.267f, 0.005f, 0.329f),
        floatArrayOf(0.283f, 0.141f, 0.458f),
        floatArrayOf(0.254f, 0.265f, 0.530f),
        floatArrayOf(0.207f, 0.372f, 0.553f),
        floatArrayOf(0.164f, 0.471f, 0.558f),
        floatArrayOf(0.128f, 0.567f, 0.551f),
        floatArrayOf(0.135f, 0.659f, 0.518f),
        floatArrayOf(0.267f, 0.749f, 0.441f),
        floatArrayOf(0.478f, 0.821f, 0.318f),
        floatArrayOf(0.741f, 0.873f, 0.150f),
        floatArrayOf(0.993f, 0.906f, 0.144f),
    )
}

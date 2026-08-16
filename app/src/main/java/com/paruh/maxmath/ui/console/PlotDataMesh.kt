package com.paruh.maxmath.ui.console

import androidx.compose.ui.graphics.Color
import com.paruh.maxmath.ui.plot.gl.GlMesh
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.sqrt

/**
 * MATLAB/Octave 常用 colormap 的近似实现（0..1 采样）。
 * 2D 画布与 GL 顶点颜色共用同一份映射，保证 colorbar 与图面一致。
 */
object MatlabColormaps {

    fun color(name: String, t: Float): Color {
        val x = t.coerceIn(0f, 1f)
        return when (name.lowercase()) {
            "jet" -> jet(x)
            "hot" -> Color(1f, x, x * x)
            "gray" -> Color(x, x, x)
            "autumn" -> Color(1f, x, 0f)
            "cool" -> Color(x, 1f - x, 1f)
            "hsv" -> hsv(x)
            "parula", "viridis", "" -> viridis(x)
            else -> viridis(x)
        }
    }

    fun rgba(name: String, t: Float, alpha: Float = 1f): FloatArray {
        val c = color(name, t)
        return floatArrayOf(c.red, c.green, c.blue, alpha)
    }

    private fun viridis(t: Float): Color {
        // 简化版 viridis：首末端点加两个中间控制色，足够区分等值面。
        val stops = listOf(
            0.000f to Color(0.267f, 0.005f, 0.329f),
            0.300f to Color(0.230f, 0.322f, 0.546f),
            0.520f to Color(0.128f, 0.567f, 0.551f),
            0.740f to Color(0.369f, 0.789f, 0.383f),
            1.000f to Color(0.993f, 0.906f, 0.144f),
        )
        return lerp(stops, t)
    }

    private fun jet(t: Float): Color {
        val stops = listOf(
            0.000f to Color(0f, 0f, 0.5f),
            0.125f to Color(0f, 0f, 1f),
            0.375f to Color(0f, 1f, 1f),
            0.625f to Color(1f, 1f, 0f),
            0.875f to Color(1f, 0f, 0f),
            1.000f to Color(0.5f, 0f, 0f),
        )
        return lerp(stops, t)
    }

    private fun hsv(t: Float): Color {
        val h = t * 6f
        val x = 1f - kotlin.math.abs(h % 2f - 1f)
        return when {
            h < 1f -> Color(1f, x, 0f)
            h < 2f -> Color(x, 1f, 0f)
            h < 3f -> Color(0f, 1f, x)
            h < 4f -> Color(0f, x, 1f)
            h < 5f -> Color(x, 0f, 1f)
            else -> Color(1f, 0f, x)
        }
    }

    private fun lerp(stops: List<Pair<Float, Color>>, t: Float): Color {
        if (t <= stops.first().first) return stops.first().second
        if (t >= stops.last().first) return stops.last().second
        for (i in 1 until stops.size) {
            val (t0, c0) = stops[i - 1]
            val (t1, c1) = stops[i]
            if (t <= t1) {
                val f = ((t - t0) / (t1 - t0)).coerceIn(0f, 1f)
                return Color(
                    c0.red + (c1.red - c0.red) * f,
                    c0.green + (c1.green - c0.green) * f,
                    c0.blue + (c1.blue - c0.blue) * f,
                )
            }
        }
        return stops.last().second
    }
}

/**
 * 由 Octave 数据网格构建 GL 网格（行列数任意，不要求 n×n）。
 * 曲面带逐顶点法线；等高线把 z 编码为热力图色并生成等值线段。
 */
object PlotDataMesh {

    const val MAX_CELLS = 65_535

    fun surface(
        xs: DoubleArray,
        ys: DoubleArray,
        z: DoubleArray,
        rows: Int,
        cols: Int,
        colormap: String = "viridis",
    ): GlMesh? {
        if (rows < 2 || cols < 2 || z.size < rows * cols) return null
        if (rows * cols > MAX_CELLS) return null
        if (!validCoordinates(xs, ys, rows, cols)) return null
        val positions = FloatArray(rows * cols * 3)
        val normals = FloatArray(rows * cols * 3)
        val colors = FloatArray(rows * cols * 4)
        val zf = FloatArray(rows * cols)
        var zMin = Float.POSITIVE_INFINITY
        var zMax = Float.NEGATIVE_INFINITY
        for (i in 0 until rows) {
            for (j in 0 until cols) {
                val idx = i * cols + j
                val zv = z[idx].toFloat()
                zf[idx] = zv
                positions[idx * 3] = xAt(xs, idx, j, rows, cols).toFloat()
                positions[idx * 3 + 1] = yAt(ys, idx, i, rows, cols).toFloat()
                positions[idx * 3 + 2] = zv
                if (zv.isFinite()) {
                    if (zv < zMin) zMin = zv
                    if (zv > zMax) zMax = zv
                }
            }
        }
        if (!zMin.isFinite()) zMin = 0f
        if (!zMax.isFinite()) zMax = 1f
        val span = if (zMax > zMin) zMax - zMin else 1f
        for (v in 0 until rows * cols) {
            val t = if (zf[v].isFinite()) (zf[v] - zMin) / span else 0f
            val c = MatlabColormaps.rgba(colormap, t)
            System.arraycopy(c, 0, colors, v * 4, 4)
            colors[v * 4 + 3] = if (zf[v].isFinite()) 1f else 0f
        }

        val indices = IntArray((rows - 1) * (cols - 1) * 6)
        var written = 0
        for (i in 0 until rows - 1) {
            for (j in 0 until cols - 1) {
                val a = i * cols + j
                val b = a + 1
                val c = a + cols + 1
                val d = a + cols
                if (finite(zf, a, b, c, d)) {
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
        for (v in 0 until rows * cols) {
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

    fun contour(
        xs: DoubleArray,
        ys: DoubleArray,
        z: DoubleArray,
        rows: Int,
        cols: Int,
        colormap: String = "viridis",
        levelCount: Int = 10,
    ): GlMesh? {
        if (rows < 2 || cols < 2 || z.size < rows * cols) return null
        if (rows * cols > MAX_CELLS) return null
        if (!validCoordinates(xs, ys, rows, cols)) return null
        val positions = FloatArray(rows * cols * 3)
        val normals = FloatArray(rows * cols * 3)
        val colors = FloatArray(rows * cols * 4)
        val zf = FloatArray(rows * cols)
        var zMin = Float.POSITIVE_INFINITY
        var zMax = Float.NEGATIVE_INFINITY
        for (i in 0 until rows) {
            for (j in 0 until cols) {
                val idx = i * cols + j
                val zv = z[idx].toFloat()
                zf[idx] = zv
                positions[idx * 3] = xAt(xs, idx, j, rows, cols).toFloat()
                positions[idx * 3 + 1] = yAt(ys, idx, i, rows, cols).toFloat()
                normals[idx * 3 + 2] = 1f
                if (zv.isFinite()) {
                    if (zv < zMin) zMin = zv
                    if (zv > zMax) zMax = zv
                }
            }
        }
        if (!zMin.isFinite()) zMin = 0f
        if (!zMax.isFinite()) zMax = 1f
        val span = if (zMax > zMin) zMax - zMin else 1f
        for (v in 0 until rows * cols) {
            val t = if (zf[v].isFinite()) (zf[v] - zMin) / span else 0f
            val c = MatlabColormaps.rgba(colormap, t)
            System.arraycopy(c, 0, colors, v * 4, 4)
            colors[v * 4 + 3] = if (zf[v].isFinite()) 1f else 0f
        }
        val indices = IntArray((rows - 1) * (cols - 1) * 6)
        var written = 0
        for (i in 0 until rows - 1) {
            for (j in 0 until cols - 1) {
                val a = i * cols + j
                val b = a + 1
                val c = a + cols + 1
                val d = a + cols
                if (finite(zf, a, b, c, d)) {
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
            contourLines = contourLines(xs, ys, zf, rows, cols, zMin, zMax, levelCount),
            zMin = zMin,
            zMax = zMax,
        )
    }

    private fun finite(zf: FloatArray, a: Int, b: Int, c: Int, d: Int): Boolean =
        zf[a].isFinite() && zf[b].isFinite() && zf[c].isFinite() && zf[d].isFinite()

    /**
     * Octave's surf/mesh bridge serializes X and Y as full meshgrid matrices,
     * while older artifacts may contain the compact x/y vectors. Keep both wire
     * shapes, but never read a flattened Y matrix as though it were a vector: for
     * an n x n mesh that made every row use Y[0] and collapsed the surface to a
     * plane.
     */
    private fun validCoordinates(
        xs: DoubleArray,
        ys: DoubleArray,
        rows: Int,
        cols: Int,
    ): Boolean {
        val cells = rows * cols
        val validX = xs.size >= cells || xs.size >= cols
        val validY = ys.size >= cells || ys.size >= rows
        return validX && validY
    }

    private fun xAt(
        xs: DoubleArray,
        cellIndex: Int,
        column: Int,
        rows: Int,
        cols: Int,
    ): Double = if (xs.size >= rows * cols) xs[cellIndex] else xs[column]

    private fun yAt(
        ys: DoubleArray,
        cellIndex: Int,
        row: Int,
        rows: Int,
        cols: Int,
    ): Double = if (ys.size >= rows * cols) ys[cellIndex] else ys[row]

    private fun accumulateNormal(
        positions: FloatArray,
        normals: FloatArray,
        a: Int,
        b: Int,
        c: Int,
        d: Int,
    ) {
        val ax = positions[a * 3]; val ay = positions[a * 3 + 1]; val az = positions[a * 3 + 2]
        val bx = positions[b * 3]; val by = positions[b * 3 + 1]; val bz = positions[b * 3 + 2]
        val dx = positions[d * 3]; val dy = positions[d * 3 + 1]; val dz = positions[d * 3 + 2]
        var nx = (by - ay) * (dz - az) - (bz - az) * (dy - ay)
        var ny = (bz - az) * (dx - ax) - (bx - ax) * (dz - az)
        var nz = (bx - ax) * (dy - ay) - (by - ay) * (dx - ax)
        val len = sqrt(nx * nx + ny * ny + nz * nz)
        if (len > 1e-8f) {
            nx /= len; ny /= len; nz /= len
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

    /** Marching squares（矩形网格版），输出 GL_LINES 顶点序列。 */
    private fun contourLines(
        xs: DoubleArray,
        ys: DoubleArray,
        zs: FloatArray,
        rows: Int,
        cols: Int,
        zMin: Float,
        zMax: Float,
        levelCount: Int,
    ): FloatArray {
        if (zMax <= zMin || levelCount <= 0) return FloatArray(0)
        val divisions = levelCount + 1
        val levels = FloatArray(levelCount) { zMin + (zMax - zMin) * (it + 1) / divisions }
        val toLevelIndex = divisions.toDouble() / (zMax - zMin).toDouble()
        var lines = FloatArray(1024)
        var count = 0
        val hits = DoubleArray(8)
        for (i in 0 until rows - 1) {
            for (j in 0 until cols - 1) {
                val a = i * cols + j
                val b = a + 1
                val c = a + cols + 1
                val d = a + cols
                val za = zs[a]; val zb = zs[b]; val zc = zs[c]; val zd = zs[d]
                if (!finite(zs, a, b, c, d)) continue
                val cellMin = minOf(minOf(za, zb), minOf(zc, zd))
                val cellMax = maxOf(maxOf(za, zb), maxOf(zc, zd))
                val kLo = (ceil((cellMin - zMin).toDouble() * toLevelIndex).toInt() - 2).coerceAtLeast(0)
                val kHi = floor((cellMax - zMin).toDouble() * toLevelIndex).toInt().coerceAtMost(levelCount - 1)
                for (k in kLo..kHi) {
                    val level = levels[k]
                    if (level < cellMin || level > cellMax) continue
                    val ax = xAt(xs, a, j, rows, cols)
                    val ay = yAt(ys, a, i, rows, cols)
                    val bx = xAt(xs, b, j + 1, rows, cols)
                    val by = yAt(ys, b, i, rows, cols)
                    val cx = xAt(xs, c, j + 1, rows, cols)
                    val cy = yAt(ys, c, i + 1, rows, cols)
                    val dx = xAt(xs, d, j, rows, cols)
                    val dy = yAt(ys, d, i + 1, rows, cols)
                    var hitCount = 0
                    hitCount = addHit(hits, hitCount, za, zb, ax, ay, bx, by, level)
                    hitCount = addHit(hits, hitCount, zb, zc, bx, by, cx, cy, level)
                    hitCount = addHit(hits, hitCount, zc, zd, cx, cy, dx, dy, level)
                    hitCount = addHit(hits, hitCount, zd, za, dx, dy, ax, ay, level)
                    if (hitCount == 2) {
                        if (count + 4 > lines.size) lines = lines.copyOf(lines.size * 2)
                        lines[count++] = hits[0].toFloat()
                        lines[count++] = hits[1].toFloat()
                        lines[count++] = hits[2].toFloat()
                        lines[count++] = hits[3].toFloat()
                    }
                }
            }
        }
        return lines.copyOf(count)
    }

    private fun addHit(
        hits: DoubleArray,
        count: Int,
        z1: Float,
        z2: Float,
        x1: Double,
        y1: Double,
        x2: Double,
        y2: Double,
        level: Float,
    ): Int {
        if (count >= 4) return count
        if ((z1 <= level && level <= z2) || (z2 <= level && level <= z1)) {
            val t = if (z2 == z1) 0.5 else ((level - z1) / (z2 - z1)).toDouble()
            hits[count * 2] = x1 + (x2 - x1) * t
            hits[count * 2 + 1] = y1 + (y2 - y1) * t
            return count + 1
        }
        return count
    }
}

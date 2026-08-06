package com.paruh.maxmath.ui.plot

import kotlin.math.abs

/**
 * 2D 曲线采样：在 [x0, x1] 上取 n 个点，遇到非有限值或数值跳变
 * （超过 [maxJump]，用于 tan 等渐近线）时断成多个线段。
 */
object CurveSampler {

    fun segments(
        f: (Double) -> Double,
        x0: Double,
        x1: Double,
        n: Int,
        maxJump: Double = Double.POSITIVE_INFINITY,
    ): List<List<Pair<Double, Double>>> {
        val points = ArrayList<Pair<Double, Double>>(n)
        val result = ArrayList<List<Pair<Double, Double>>>()
        var lastY = Double.NaN
        for (i in 0 until n) {
            val x = if (n == 1) x0 else x0 + (x1 - x0) * i / (n - 1)
            val y = f(x)
            val broken = !y.isFinite() ||
                (maxJump.isFinite() && points.isNotEmpty() && abs(y - lastY) > maxJump)
            if (broken) {
                flush(points, result)
            } else {
                points += x to y
                lastY = y
            }
        }
        flush(points, result)
        return result
    }

    private fun flush(points: MutableList<Pair<Double, Double>>, result: MutableList<List<Pair<Double, Double>>>) {
        if (points.size >= 2) {
            result += points.toList()
        }
        points.clear()
    }
}

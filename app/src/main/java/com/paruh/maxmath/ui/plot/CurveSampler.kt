package com.paruh.maxmath.ui.plot

import kotlin.math.abs

/**
 * 2D 曲线采样：在 [x0, x1] 上取 n 个点，遇到非有限值或数值跳变
 * （超过 [maxJump]，用于 tan 等渐近线）时断成多个线段。
 *
 * 拖动/缩放时每帧都要重新采样，因此主入口 [sampleInto] 写进调用方复用的
 * [Samples] 缓冲：按 Pair 返回会让每帧产生上千个装箱对象。
 * [segments] 是等价的装箱版本，只用于测试与非热路径。
 */
object CurveSampler {

    /** 可复用的采样结果。坐标交错存放，段边界用下标表示，全程零装箱。 */
    class Samples {
        /** 交错的 x,y；有效范围是前 [pointCount] * 2 个元素。 */
        var xy: DoubleArray = DoubleArray(0)
            private set

        /** 已写入的点数（所有段之和）。 */
        var pointCount: Int = 0
            internal set

        /** 第 i 段的结束点下标（不含）；起点是前一段的结束下标，首段为 0。 */
        var segmentEnds: IntArray = IntArray(0)
            private set

        /** 有效段数。 */
        var segmentCount: Int = 0
            internal set

        /** 第 [index] 段的起点下标（含）。 */
        fun segmentStart(index: Int): Int = if (index == 0) 0 else segmentEnds[index - 1]

        internal fun ensureCapacity(points: Int) {
            if (xy.size < points * 2) xy = DoubleArray(points * 2)
            // 每段至少两个点，段数不会超过 points / 2；+1 容纳收尾段。
            if (segmentEnds.size < points / 2 + 1) segmentEnds = IntArray(points / 2 + 1)
        }
    }

    /** 采样进复用缓冲；[dest] 的既有内容会被覆盖。 */
    fun sampleInto(
        dest: Samples,
        f: (Double) -> Double,
        x0: Double,
        x1: Double,
        n: Int,
        maxJump: Double = Double.POSITIVE_INFINITY,
    ) {
        dest.ensureCapacity(n)
        val xy = dest.xy
        val ends = dest.segmentEnds
        val checkJump = maxJump.isFinite()
        var write = 0
        var segStart = 0
        var segCount = 0
        var lastY = Double.NaN

        for (i in 0 until n) {
            val x = if (n == 1) x0 else x0 + (x1 - x0) * i / (n - 1)
            val y = f(x)
            // write > segStart 等价于“当前段已有点”：段刚断开时不比较跳变，
            // 否则会拿上一段的 lastY 去判定新段的第一个点。
            val broken = !y.isFinite() ||
                (checkJump && write > segStart && abs(y - lastY) > maxJump)
            if (broken) {
                if (write - segStart >= 2) ends[segCount++] = write else write = segStart
                segStart = write
            } else {
                xy[write * 2] = x
                xy[write * 2 + 1] = y
                write++
                lastY = y
            }
        }
        if (write - segStart >= 2) ends[segCount++] = write else write = segStart

        dest.pointCount = write
        dest.segmentCount = segCount
    }

    fun segments(
        f: (Double) -> Double,
        x0: Double,
        x1: Double,
        n: Int,
        maxJump: Double = Double.POSITIVE_INFINITY,
    ): List<List<Pair<Double, Double>>> {
        val samples = Samples()
        sampleInto(samples, f, x0, x1, n, maxJump)
        val result = ArrayList<List<Pair<Double, Double>>>(samples.segmentCount)
        for (seg in 0 until samples.segmentCount) {
            val start = samples.segmentStart(seg)
            val end = samples.segmentEnds[seg]
            val points = ArrayList<Pair<Double, Double>>(end - start)
            for (p in start until end) {
                points += samples.xy[p * 2] to samples.xy[p * 2 + 1]
            }
            result += points
        }
        return result
    }
}

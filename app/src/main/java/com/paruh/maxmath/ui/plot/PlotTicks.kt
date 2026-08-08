package com.paruh.maxmath.ui.plot

import java.util.Locale
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.log10
import kotlin.math.pow

/**
 * 刻度值与其标签的唯一来源：2D 画布（[Plot2DPainter]）与 3D/等高线坐标轴
 * （[com.paruh.maxmath.ui.plot.gl.PlotGlAxes]）共用。
 *
 * 分成两份实现的话，同一个 x 范围在 2D 与等高线下会给出两组不同的刻度，
 * 而这两种模式画的本来就是同一个函数——用户切一下模式就会看到刻度跳变。
 *
 * 纯函数，无状态，可在 JVM 单测。
 */
object PlotTicks {

    /** 2D 画布的目标刻度数。 */
    const val TARGET_2D = 8

    /** 3D/等高线坐标轴的目标刻度数：三条轴同时带标签，密了会糊成一片。 */
    const val TARGET_GL = 6

    /**
     * 1-2-5 步长：把 `span / target` 向上取整到 1、2、5 或 10 乘以 10 的幂。
     * 范围非正时返回 0。
     */
    fun step(span: Double, target: Int): Double {
        if (!(span > 0.0) || target <= 0) return 0.0
        val raw = span / target
        val exp = floor(log10(raw))
        val fraction = raw / 10.0.pow(exp)
        val mantissa = when {
            fraction <= 1.0 -> 1.0
            fraction <= 2.0 -> 2.0
            fraction <= 5.0 -> 5.0
            else -> 10.0
        }
        return mantissa * 10.0.pow(exp)
    }

    /**
     * [min]..[max] 内刻度数的上界。按步长估算并留出余量，
     * 让调用方一次分配到位——边界上的浮点误差不该导致越界。
     */
    fun capacity(min: Double, max: Double, target: Int): Int {
        val span = max - min
        val step = step(span, target)
        if (step <= 0.0) return 0
        return ((span / step).toInt() + 3).coerceAtLeast(1)
    }

    /**
     * 把 [min]..[max] 内的刻度写进 [dest]，返回写入个数。
     * [dest] 不够长时写满为止——用 [capacity] 分配就不会发生。
     */
    fun into(dest: DoubleArray, min: Double, max: Double, target: Int): Int {
        val step = step(max - min, target)
        if (step <= 0.0) return 0
        var count = 0
        var v = ceil(min / step) * step
        // 容差按步长取相对值：绝对值大时 v 的末位误差也按比例放大。
        val limit = max + step * 1e-9
        while (v <= limit && count < dest.size) {
            dest[count] = v
            count++
            v += step
        }
        return count
    }

    /**
     * 刻度标签。刻度值都是 1-2-5 的「整」数，所以定点输出后把尾随的零去掉：
     * 轴上写「2」而不是「2.000」，省下的横向空间在 3D 里尤其值钱。
     *
     * 固定精度的四舍五入顺带吸收了 `ceil(min/step)*step` 带来的末位噪声
     * （0.30000000000000004 → "0.3"）。
     *
     * 显式用 [Locale.ROOT]：数字标签在任何界面语言下都该是小数点，
     * 跟随默认区域会在德语等语言下变成逗号。
     */
    fun format(v: Double): String {
        if (!v.isFinite()) return ""
        if (v == 0.0) return "0"
        val magnitude = abs(v)
        if (magnitude >= FIXED_MAX || magnitude < FIXED_MIN) return compactExponent(v)
        return trimTrailingZeros("%.4f".format(Locale.ROOT, v))
    }

    /**
     * 任意数值的标签：零点、极值这类坐标，不是刻度。
     *
     * 和 [format] 分开是因为两者要的东西不同。刻度值是 1-2-5 的整数，固定四位
     * 小数够用；而零点可能落在 0.000123 这种地方，固定四位小数会把它压成
     * 「0.0001」——只剩一位有效数字，标注也就没了意义。这里按量级选小数位，
     * 保住四位有效数字。
     *
     * 区域同样固定为 [Locale.ROOT]：坐标里的小数点不该随界面语言变成逗号。
     */
    fun formatValue(v: Double): String {
        if (!v.isFinite()) return ""
        if (v == 0.0) return "0"
        val magnitude = abs(v)
        if (magnitude >= FIXED_MAX || magnitude < FIXED_MIN) return compactExponent(v)
        // 四位有效数字所需的小数位；|v| ≥ 1e4 时取 0，直接输出整数部分。
        val decimals = (3 - floor(log10(magnitude)).toInt()).coerceIn(0, 12)
        return trimTrailingZeros("%.${decimals}f".format(Locale.ROOT, v))
    }

    /** 定点输出的量级区间，两个格式化函数共用。 */
    private const val FIXED_MIN = 1e-4
    private const val FIXED_MAX = 1e5

    /** `1.000e+05` → `1e5`，`3.000e-07` → `3e-7`：轴上一个字符都不浪费。 */
    private fun compactExponent(v: Double): String {
        val raw = "%.3e".format(Locale.ROOT, v)
        val e = raw.indexOf('e')
        val mantissa = trimTrailingZeros(raw.substring(0, e))
        val rawExponent = raw.substring(e + 1)
        val negative = rawExponent.startsWith("-")
        val digits = rawExponent.trimStart('+', '-').trimStart('0').ifEmpty { "0" }
        return mantissa + "e" + (if (negative) "-" else "") + digits
    }

    private fun trimTrailingZeros(s: String): String =
        if (s.contains('.')) s.trimEnd('0').trimEnd('.') else s
}

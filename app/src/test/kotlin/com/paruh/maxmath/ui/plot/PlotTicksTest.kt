package com.paruh.maxmath.ui.plot

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class PlotTicksTest {

    private fun ticks(min: Double, max: Double, target: Int = PlotTicks.TARGET_2D): DoubleArray {
        val capacity = PlotTicks.capacity(min, max, target)
        val dest = DoubleArray(capacity)
        val count = PlotTicks.into(dest, min, max, target)
        return dest.copyOf(count)
    }

    @Test
    fun `step is a 1-2-5 multiple of a power of ten`() {
        val spans = doubleArrayOf(1.0, 3.0, 7.0, 10.0, 0.037, 1234.0, 9.9e7, 4.2e-6)
        for (span in spans) {
            val step = PlotTicks.step(span, PlotTicks.TARGET_2D)
            assertTrue("$span 的步长应为正", step > 0.0)
            // step / 10^floor(log10(step)) 必须是 1、2 或 5
            val exp = Math.floor(Math.log10(step))
            val mantissa = step / Math.pow(10.0, exp)
            val nearest = doubleArrayOf(1.0, 2.0, 5.0).minByOrNull { abs(it - mantissa) }!!
            assertEquals("span=$span step=$step 的尾数", nearest, mantissa, 1e-9)
        }
    }

    @Test
    fun `degenerate spans produce nothing instead of looping`() {
        assertEquals(0.0, PlotTicks.step(0.0, 8), 0.0)
        assertEquals(0.0, PlotTicks.step(-1.0, 8), 0.0)
        assertEquals(0, PlotTicks.capacity(1.0, 1.0, 8))
        assertEquals(0, PlotTicks.into(DoubleArray(4), 1.0, 1.0, 8))
        assertEquals(0.0, PlotTicks.step(1.0, 0), 0.0)
    }

    @Test
    fun `ticks are inside the range ascending and on step multiples`() {
        val cases = listOf(
            -5.0 to 5.0,
            0.0 to 1.0,
            -0.003 to 0.004,
            100.0 to 100.5,
            -1e6 to 1e6,
        )
        for ((min, max) in cases) {
            val values = ticks(min, max)
            assertTrue("$min..$max 应至少有一个刻度", values.isNotEmpty())
            val step = PlotTicks.step(max - min, PlotTicks.TARGET_2D)
            for (i in values.indices) {
                val v = values[i]
                val slack = step * 1e-9
                assertTrue("$v 落在 $min..$max 外", v >= min - slack && v <= max + slack)
                if (i > 0) assertTrue("刻度未递增", v > values[i - 1])
                val multiples = v / step
                assertEquals("$v 不是 $step 的整数倍", Math.round(multiples).toDouble(), multiples, 1e-6)
            }
        }
    }

    @Test
    fun `capacity is an upper bound on the tick count`() {
        var min = -7.3
        while (min < 7.0) {
            var span = 0.017
            while (span < 500.0) {
                val capacity = PlotTicks.capacity(min, min + span, PlotTicks.TARGET_2D)
                // 传一个足够大的数组，确认真实数量不超过 capacity 的估计
                val generous = DoubleArray(capacity + 64)
                val count = PlotTicks.into(generous, min, min + span, PlotTicks.TARGET_2D)
                assertTrue("min=$min span=$span 实际 $count 超过容量 $capacity", count <= capacity)
                span *= 2.7
            }
            min += 1.9
        }
    }

    @Test
    fun `gl target yields fewer ticks than the 2d target`() {
        assertTrue(
            ticks(-5.0, 5.0, PlotTicks.TARGET_GL).size <= ticks(-5.0, 5.0, PlotTicks.TARGET_2D).size,
        )
    }

    @Test
    fun `labels drop trailing zeros`() {
        assertEquals("0", PlotTicks.format(0.0))
        assertEquals("2", PlotTicks.format(2.0))
        assertEquals("-2", PlotTicks.format(-2.0))
        assertEquals("0.5", PlotTicks.format(0.5))
        assertEquals("2.5", PlotTicks.format(2.5))
        assertEquals("1000", PlotTicks.format(1000.0))
        assertEquals("0.001", PlotTicks.format(0.001))
    }

    @Test
    fun `labels absorb the noise in ceil times step`() {
        // 0.1 + 0.2 那一类：刻度是 ceil(min/step)*step 算出来的，末位常有噪声。
        assertEquals("0.3", PlotTicks.format(0.30000000000000004))
        assertEquals("-0.7", PlotTicks.format(-0.6999999999999998))
    }

    @Test
    fun `labels switch to exponent form outside the readable band`() {
        assertEquals("1e5", PlotTicks.format(100000.0))
        assertEquals("-2.5e6", PlotTicks.format(-2500000.0))
        assertEquals("1e-5", PlotTicks.format(0.00001))
        assertEquals("3e-7", PlotTicks.format(0.0000003))
    }

    @Test
    fun `labels always use a decimal point regardless of default locale`() {
        val original = java.util.Locale.getDefault()
        try {
            // 德语区默认用逗号做小数点，数字标签不该跟着变。
            java.util.Locale.setDefault(java.util.Locale.GERMANY)
            assertEquals("0.5", PlotTicks.format(0.5))
            assertEquals("1.5e6", PlotTicks.format(1500000.0))
        } finally {
            java.util.Locale.setDefault(original)
        }
    }

    @Test
    fun `non finite values format to empty rather than throwing`() {
        assertEquals("", PlotTicks.format(Double.NaN))
        assertEquals("", PlotTicks.format(Double.POSITIVE_INFINITY))
    }

    /**
     * 零点/极值坐标不是刻度，落在哪儿都有可能。用刻度的定点格式会把有效数字
     * 削掉——下面第一对断言就是这个区别本身。
     */
    @Test
    fun `formatValue keeps four significant digits where format would not`() {
        assertEquals("0.000123", PlotTicks.formatValue(0.000123))
        assertEquals("0.0001", PlotTicks.format(0.000123))

        assertEquals("1235", PlotTicks.formatValue(1234.5678))
        assertEquals("12.35", PlotTicks.formatValue(12.345678))
        assertEquals("1.235", PlotTicks.formatValue(1.2345678))
        assertEquals("0.1235", PlotTicks.formatValue(0.12345678))
        assertEquals("-0.1235", PlotTicks.formatValue(-0.12345678))
        // 1e4..1e5 之间小数位取 0，直接给整数——比截成四位有效数字更有用。
        assertEquals("12346", PlotTicks.formatValue(12345.6))
    }

    @Test
    fun `formatValue shares the exponent form locale and edge cases`() {
        assertEquals("0", PlotTicks.formatValue(0.0))
        assertEquals("", PlotTicks.formatValue(Double.NaN))
        assertEquals("", PlotTicks.formatValue(Double.NEGATIVE_INFINITY))
        assertEquals("1.235e6", PlotTicks.formatValue(1234567.0))
        assertEquals("1.5e-7", PlotTicks.formatValue(1.5e-7))

        val original = java.util.Locale.getDefault()
        try {
            java.util.Locale.setDefault(java.util.Locale.GERMANY)
            assertEquals("1.235", PlotTicks.formatValue(1.2345678))
        } finally {
            java.util.Locale.setDefault(original)
        }
    }
}

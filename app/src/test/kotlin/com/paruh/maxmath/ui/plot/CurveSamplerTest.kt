package com.paruh.maxmath.ui.plot

import org.junit.Assert.assertEquals
import org.junit.Test

class CurveSamplerTest {

    @Test
    fun `smooth curve produces one segment`() {
        val segments = CurveSampler.segments({ x -> x * x }, -1.0, 1.0, 101)
        assertEquals(1, segments.size)
        assertEquals(101, segments[0].size)
    }

    @Test
    fun `discontinuity splits at non finite value`() {
        val segments = CurveSampler.segments({ x -> 1.0 / x }, -1.0, 1.0, 101)
        assertEquals(2, segments.size)
        assert(segments[0].last().first < 0.0)
        assert(segments[1].first().first > 0.0)
    }

    @Test
    fun `asymptote jump splits segments`() {
        val segments = CurveSampler.segments(
            { x -> kotlin.math.tan(x) },
            -1.5,
            1.7,
            2001,
            maxJump = 1000.0,
        )
        assertEquals(2, segments.size)
    }

    @Test
    fun `constant function is one segment`() {
        val segments = CurveSampler.segments({ _ -> 3.0 }, -5.0, 5.0, 50)
        assertEquals(1, segments.size)
        assertEquals(50, segments[0].size)
    }
}

package com.paruh.maxmath.parser

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class EvaluatorTest {

    private fun eval(text: String, vars: Map<String, Double> = emptyMap()): Double =
        Evaluator.eval(MathInputParser.parseExpression(text), vars)

    @Test
    fun `arithmetic and precedence`() {
        assertEquals(7.0, eval("1+2*3"), 1e-12)
        assertEquals(512.0, eval("2^3^2"), 1e-12)
        assertEquals(-4.0, eval("-x^2", mapOf("x" to 2.0)), 1e-12)
        assertEquals(6.0, eval("2x", mapOf("x" to 3.0)), 1e-12)
        assertEquals(0.5, eval("1/2"), 1e-12)
    }

    @Test
    fun `constants`() {
        assertEquals(Math.PI, eval("pi"), 1e-12)
        assertEquals(Math.E, eval("e"), 1e-12)
        assertTrue(eval("i").isNaN())
    }

    @Test
    fun `common functions`() {
        assertEquals(1.0, eval("sin(pi/2)"), 1e-12)
        assertEquals(-1.0, eval("cos(pi)"), 1e-12)
        assertEquals(1.0, eval("tan(pi/4)"), 1e-12)
        assertEquals(3.0, eval("sqrt(9)"), 1e-12)
        assertEquals(2.0, eval("ln(e^2)"), 1e-12)
        assertEquals(2.0, eval("log(e^2)"), 1e-12)
        assertEquals(Math.E, eval("exp(1)"), 1e-12)
        assertEquals(3.0, eval("abs(-3)"), 1e-12)
        assertEquals(2.0, eval("floor(2.7)"), 1e-12)
        assertEquals(3.0, eval("ceiling(2.1)"), 1e-12)
    }

    @Test
    fun `reciprocal trig functions`() {
        assertEquals(1.0, eval("cot(pi/4)"), 1e-12)
        assertEquals(2.0, eval("sec(pi/3)"), 1e-12)
        assertEquals(2.0, eval("csc(pi/6)"), 1e-12)
    }

    @Test
    fun `inverse functions`() {
        assertEquals(0.0, eval("asin(0)"), 1e-12)
        assertEquals(0.0, eval("acos(1)"), 1e-12)
        assertEquals(Math.PI / 4, eval("atan(1)"), 1e-12)
        assertEquals(0.0, eval("acot(1000000000)"), 1e-9)
        assertEquals(0.0, eval("asec(1)"), 1e-12)
        assertEquals(Math.PI / 2, eval("acsc(1)"), 1e-12)
    }

    @Test
    fun `hyperbolic functions`() {
        assertEquals(0.0, eval("sinh(0)"), 1e-12)
        assertEquals(1.0, eval("cosh(0)"), 1e-12)
        assertEquals(0.0, eval("tanh(0)"), 1e-12)
        assertEquals(1.0, eval("sech(0)"), 1e-12)
        assertEquals(0.0, eval("acosh(1)"), 1e-12)
    }

    @Test
    fun `variadic min and max`() {
        assertEquals(1.0, eval("min(3,1,2)"), 1e-12)
        assertEquals(3.0, eval("max(3,1,2)"), 1e-12)
        assertTrue(eval("min(1,0/0)").isNaN())
        assertTrue(eval("max(1,0/0)").isNaN())
    }

    @Test
    fun `non finite values propagate`() {
        assertTrue(eval("sqrt(-1)").isNaN())
        assertEquals(Double.NEGATIVE_INFINITY, eval("ln(0)"), 0.0)
        assertEquals(Double.POSITIVE_INFINITY, eval("1/0"), 0.0)
        assertTrue(eval("(-2)^0.5").isNaN())
    }

    @Test
    fun `missing variable is nan`() {
        assertTrue(eval("y").isNaN())
        assertTrue(eval("sin(y)").isNaN())
    }
}

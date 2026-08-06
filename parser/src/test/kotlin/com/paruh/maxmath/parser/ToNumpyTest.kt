package com.paruh.maxmath.parser

import org.junit.Assert.assertEquals
import org.junit.Test

class ToNumpyTest {

    @Test
    fun `power maps to numpy power`() {
        assertEquals("(x**2)", MathInputParser.toNumpy("x^2"))
        assertEquals("(2**(3**2))", MathInputParser.toNumpy("2^3^2"))
    }

    @Test
    fun `implicit multiplication and unary minus`() {
        assertEquals("(2*x)", MathInputParser.toNumpy("2x"))
        assertEquals("-((x**2))", MathInputParser.toNumpy("-x^2"))
        assertEquals("(2*(x**2))", MathInputParser.toNumpy("2x^2"))
    }

    @Test
    fun `sqrt and common functions map to numpy`() {
        assertEquals("np.sqrt((x+1))", MathInputParser.toNumpy("sqrt(x+1)"))
        assertEquals("np.log(x)", MathInputParser.toNumpy("ln(x)"))
        assertEquals("np.log(x)", MathInputParser.toNumpy("log(x)"))
        assertEquals("np.exp(x)", MathInputParser.toNumpy("exp(x)"))
        assertEquals("np.abs((x-1))", MathInputParser.toNumpy("abs(x-1)"))
    }

    @Test
    fun `constants map to numpy`() {
        assertEquals("np.pi", MathInputParser.toNumpy("π"))
        assertEquals("(np.e**x)", MathInputParser.toNumpy("e^x"))
        assertEquals("1j", MathInputParser.toNumpy("i"))
    }

    @Test
    fun `trig names map to numpy arc names`() {
        assertEquals("np.sin(x)", MathInputParser.toNumpy("sin(x)"))
        assertEquals("np.cos(x)", MathInputParser.toNumpy("cos(x)"))
        assertEquals("np.tan(x)", MathInputParser.toNumpy("tan(x)"))
        assertEquals("np.arcsin(x)", MathInputParser.toNumpy("asin(x)"))
        assertEquals("np.arccos(x)", MathInputParser.toNumpy("acos(x)"))
        assertEquals("np.arctan(x)", MathInputParser.toNumpy("atan(x)"))
        assertEquals("(1/np.tan(x))", MathInputParser.toNumpy("cot(x)"))
        assertEquals("(1/np.cos(x))", MathInputParser.toNumpy("sec(x)"))
        assertEquals("(1/np.sin(x))", MathInputParser.toNumpy("csc(x)"))
    }

    @Test
    fun `floor ceiling min max map to elementwise numpy`() {
        assertEquals("np.floor(x)", MathInputParser.toNumpy("floor(x)"))
        assertEquals("np.ceil(x)", MathInputParser.toNumpy("ceiling(x)"))
        assertEquals("np.minimum(x,1)", MathInputParser.toNumpy("min(x,1)"))
        assertEquals("np.maximum(x,1)", MathInputParser.toNumpy("max(x,1)"))
        assertEquals(
            "np.minimum(np.minimum(x,1),2)",
            MathInputParser.toNumpy("min(x,1,2)"),
        )
        assertEquals(
            "np.maximum(np.maximum(np.maximum(x,1),2),3)",
            MathInputParser.toNumpy("max(x,1,2,3)"),
        )
    }
}

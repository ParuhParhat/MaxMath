package com.paruh.maxmath.parser

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class MathInputParserTest {

    @Test
    fun `implicit multiplication number-identifier`() {
        assertEquals("(2*x)", MathInputParser.toMaxima("2x"))
        assertEquals("(2*x)", MathInputParser.toMaxima("2 x"))
    }

    @Test
    fun `implicit multiplication with parens`() {
        assertEquals("(x*(x+1))", MathInputParser.toMaxima("x(x+1)"))
        assertEquals("((x+1)*(x-1))", MathInputParser.toMaxima("(x+1)(x-1)"))
    }

    @Test
    fun `implicit multiplication before function`() {
        assertEquals("(2*sin(x))", MathInputParser.toMaxima("2 sin(x)"))
    }

    @Test
    fun `power is right associative`() {
        assertEquals("(2^(3^2))", MathInputParser.toMaxima("2^3^2"))
    }

    @Test
    fun `power binds tighter than implicit multiplication`() {
        assertEquals("(2*(x^2))", MathInputParser.toMaxima("2x^2"))
    }

    @Test
    fun `unary minus binds looser than power`() {
        assertEquals("-((x^2))", MathInputParser.toMaxima("-x^2"))
    }

    @Test
    fun `sqrt token and sqrt function`() {
        assertEquals("sqrt(3)", MathInputParser.toMaxima("√3"))
        assertEquals("sqrt((x+1))", MathInputParser.toMaxima("sqrt(x+1)"))
    }

    @Test
    fun `fractions and decimals`() {
        assertEquals("((1/2)*x)", MathInputParser.toMaxima("1/2 x"))
        assertEquals("(1.5*x)", MathInputParser.toMaxima("1.5x"))
    }

    @Test
    fun `common functions map to maxima`() {
        assertEquals("log(x)", MathInputParser.toMaxima("ln(x)"))
        assertEquals("%e^(x)", MathInputParser.toMaxima("exp(x)"))
        assertEquals("abs((x-1))", MathInputParser.toMaxima("abs(x-1)"))
    }

    @Test
    fun `constants map to maxima`() {
        assertEquals("%pi", MathInputParser.toMaxima("π"))
        assertEquals("(%e^x)", MathInputParser.toMaxima("e^x"))
        assertEquals("(2*%pi)", MathInputParser.toMaxima("2π"))
    }

    @Test
    fun `natural equation system`() {
        val system = MathInputParser.parseSystem("x+y=1; 2x-y=3")
        assertEquals(listOf("x", "y"), system.variables)
        assertEquals(
            "solve([((x+y)=1),(((2*x)-y)=3)],[x,y])",
            MathInputParser.systemToMaxima("x+y=1; 2x-y=3"),
        )
    }

    @Test
    fun `single equation system`() {
        assertEquals(
            "solve([((x^2)=4)],[x])",
            MathInputParser.systemToMaxima("x^2=4"),
        )
    }

    @Test
    fun `empty input throws`() {
        assertThrows(ParseException::class.java) { MathInputParser.toMaxima("") }
        assertThrows(ParseException::class.java) { MathInputParser.toMaxima("   ") }
    }

    @Test
    fun `unbalanced parens throws`() {
        assertThrows(ParseException::class.java) { MathInputParser.toMaxima("(x+1") }
    }

    @Test
    fun `unknown character throws`() {
        assertThrows(ParseException::class.java) { MathInputParser.toMaxima("x@y") }
    }

    @Test
    fun `missing operator between equations throws`() {
        assertThrows(ParseException::class.java) {
            MathInputParser.systemToMaxima("x+y=1; )")
        }
    }
}

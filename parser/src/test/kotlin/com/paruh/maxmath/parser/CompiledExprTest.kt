package com.paruh.maxmath.parser

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * [CompiledExpr] 与 [Evaluator] 的一致性扫描。
 *
 * 这是那次编译改造唯一的安全网：编译路径把字面量解析、变量查找、运算符分派
 * 全挪到了构建期，任何一处走样都只会表现为某个函数在某段定义域上悄悄给出
 * 另一个数。所以这里不抽查，而是拿一张表逐点比对，默认要求**逐位相同**
 * （NaN 归一化后比较，±0.0 视为不同）。
 *
 * 唯一放宽的是 `integer powers` 里 n=2..4 那几例，允许 1 ulp——
 * 理由见 [CompiledExpr] 的 KDoc。
 */
class CompiledExprTest {

    private val vars = listOf("x", "y")

    /** 覆盖定义域内、边界、定义域外与非有限输入。 */
    private val samples = doubleArrayOf(
        0.0,
        -0.0,
        1.0,
        -1.0,
        0.5,
        -0.5,
        2.0,
        -2.0,
        3.7,
        -3.7,
        1e-8,
        1e8,
        Double.NaN,
        Double.POSITIVE_INFINITY,
        Double.NEGATIVE_INFINITY,
    )

    private fun parse(text: String) = MathInputParser.parseExpression(text)

    /** NaN 归一化，±0.0 保持可区分——正是逐位比较想要的语义。 */
    private fun bits(value: Double): Long = java.lang.Double.doubleToLongBits(value)

    private fun assertParity(expr: Expr, label: String) {
        val compiled = CompiledExpr.compile(expr, vars)
        val slots = compiled.newSlots()
        for (x in samples) {
            for (y in samples) {
                slots[0] = x
                slots[1] = y
                val expected = Evaluator.eval(expr, mapOf("x" to x, "y" to y))
                val actual = compiled.eval(slots)
                assertEquals("$label at x=$x y=$y", bits(expected), bits(actual))
            }
        }
    }

    private fun assertParity(text: String) = assertParity(parse(text), text)

    private fun assertParityWithinOneUlp(text: String) {
        val expr = parse(text)
        val compiled = CompiledExpr.compile(expr, vars)
        val slots = compiled.newSlots()
        for (x in samples) {
            for (y in samples) {
                slots[0] = x
                slots[1] = y
                val expected = Evaluator.eval(expr, mapOf("x" to x, "y" to y))
                val actual = compiled.eval(slots)
                val label = "$text at x=$x y=$y: $expected vs $actual"
                if (expected.isNaN() || actual.isNaN()) {
                    assertTrue(label, expected.isNaN() && actual.isNaN())
                } else if (expected != actual) {
                    // 非有限值不给容差：±Infinity 之间 ulp 也是 Infinity，
                    // 会把符号翻转这类真错误放过去。
                    assertTrue(label, expected.isFinite() && actual.isFinite())
                    assertTrue(label, Math.abs(expected - actual) <= Math.ulp(expected))
                }
            }
        }
    }

    @Test
    fun `every parser function name is covered and agrees`() {
        // 直接遍历解析器那份集合，不要在测试里抄一遍：抄一份的话，
        // 以后往 MathParser 里加了函数却忘了加实现，这条断言根本扫不到它，
        // 一个能打出来的函数就这样悄悄变成 NaN。
        assertTrue("解析器的函数名集合是空的？", MathParser.FUNCTION_NAMES.isNotEmpty())
        for (name in MathParser.FUNCTION_NAMES) {
            assertTrue(
                "$name 不在 MathFunctions 里",
                MathFunctions.unary(name) != null || MathFunctions.reducer(name) != null,
            )
            assertTrue("$name 解析器不认识", MathParser.isFunctionName(name))
            assertParity("$name(x)")
        }
    }

    @Test
    fun `arithmetic operators and variables`() {
        assertParity("x+y")
        assertParity("x-y")
        assertParity("x*y")
        assertParity("x/y")
        assertParity("x^y")
        assertParity("-x")
        assertParity("+x")
        assertParity("-(x+y)")
        assertParity("x*y-y/x+2")
    }

    @Test
    fun `constants and folding`() {
        assertParity("pi")
        assertParity("e")
        assertParity("i")
        assertParity("2*pi")
        assertParity("1/2")
        assertParity("(1+2)^(3-1)")
        assertParity("2^3^2")
        assertParity("sin(pi/2)*x")
    }

    @Test
    fun `integer powers`() {
        // n=0、n=1 与 Math.pow 逐位一致，仍走严格比较。
        assertParity("x^0")
        assertParity("x^1")
        // n=2..4 展开成连乘，允许 1 ulp。
        assertParityWithinOneUlp("x^2")
        assertParityWithinOneUlp("x^3")
        assertParityWithinOneUlp("x^4")
        assertParityWithinOneUlp("x^2+y^2")
        // 超出展开范围与非整数、负指数都回到 Math.pow，必须逐位一致。
        assertParity("x^5")
        assertParity("x^0.5")
        assertParity("x^(-2)")
    }

    @Test
    fun `variadic min and max`() {
        assertParity("min(x,y)")
        assertParity("max(x,y)")
        assertParity("min(x,y,2)")
        assertParity("max(x,1,y,-1)")
        assertParity("min(x)")
        assertParity("min(1,2)")
    }

    @Test
    fun `degenerate calls degrade to nan exactly like the interpreter`() {
        assertParity("sin(x,y)") // 元数不符
        assertParity("min()") // 空参数
        assertParity(Expr.Call("foo", listOf(Expr.Var("x"))), "unknown function")
        assertParity(Expr.Call("sin", emptyList()), "sin()")
        assertParity(Expr.Unary("?", Expr.Var("x")), "unknown unary op")
        assertParity(Expr.Binary("?", Expr.Var("x"), Expr.Var("y")), "unknown binary op")
        assertParity(Expr.Num("not-a-number"), "unparsable literal")
        assertParity(Expr.Const("tau"), "unknown constant")
    }

    @Test
    fun `unbound variable is nan`() {
        assertParity("z")
        assertParity("sin(z)+x")
    }

    @Test
    fun `slots are positional and the instance holds no state`() {
        val compiled = CompiledExpr.compile(parse("x-y"), vars)
        assertEquals(listOf("x", "y"), compiled.variables)
        assertEquals(2, compiled.newSlots().size)
        // 两组独立槽位交替求值：实例本身无可变状态，可被多线程共享。
        val a = doubleArrayOf(5.0, 2.0)
        val b = doubleArrayOf(1.0, 10.0)
        assertEquals(3.0, compiled.eval(a), 0.0)
        assertEquals(-9.0, compiled.eval(b), 0.0)
        assertEquals(3.0, compiled.eval(a), 0.0)
    }

}

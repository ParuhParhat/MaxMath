package com.paruh.maxmath.engine

import com.paruh.maxmath.parser.MathInputParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MaximaScriptBuilderTest {

    private fun request(task: MathTask): CalcRequest = CalcRequest(id = "t", task = task)
    private fun parse(expr: String): String = MathInputParser.toMaxima(expr)

    @Test
    fun `simplify script wraps with stdout and errcatch`() {
        val script = MaximaScriptBuilder.build(request(SimplifyTask("x^2+2*x+1")).task, "/tmp/out.txt")
        assertTrue(script.contains("with_stdout(\"/tmp/out.txt\""))
        assertTrue(script.contains("ratsimp((${parse("x^2+2*x+1")}))"))
        assertTrue(script.contains("MAXMATH_TEX"))
    }

    @Test
    fun `matrix determinant command`() {
        val task = MatrixTask(
            kind = MatrixKind.DET,
            matrix = MatrixInput(cells = listOf(listOf("1", "2"), listOf("3", "4"))),
        )
        val script = MaximaScriptBuilder.build(request(task).task, "/tmp/out.txt")
        assertTrue(script.contains("M: matrix([1,2],[3,4])"))
        assertTrue(script.contains("determinant(M)"))
    }

    @Test
    fun `raw matrix passes through`() {
        val task = MatrixTask(
            kind = MatrixKind.INV,
            matrix = MatrixInput(rawText = "matrix([a,b],[c,d])"),
            raw = true,
        )
        val script = MaximaScriptBuilder.build(request(task).task, "/tmp/out.txt")
        assertTrue(script.contains("M: matrix([a,b],[c,d])"))
        assertTrue(script.contains("invert(M)"))
    }

    @Test
    fun `natural equation system command`() {
        val task = SystemTask(equations = "x+y=1; 2x-y=3")
        val script = MaximaScriptBuilder.build(request(task).task, "/tmp/out.txt")
        assertTrue(script.contains("solve([((x+y)=1),(((2*x)-y)=3)],[x,y])"))
    }

    @Test
    fun `raw equation system command`() {
        val task = SystemTask(
            equations = "x^2+%e^x=1; x-y=0",
            variables = listOf("x", "y"),
            raw = true,
        )
        val script = MaximaScriptBuilder.build(request(task).task, "/tmp/out.txt")
        assertTrue(script.contains("solve([x^2+%e^x=1,x-y=0],[x,y])"))
    }

    @Test
    fun `gram schmidt command`() {
        val task = VectorTask(
            kind = VectorKind.GRAMSCHMIDT,
            vectors = listOf(listOf("1", "0"), listOf("1", "1")),
        )
        val script = MaximaScriptBuilder.build(request(task).task, "/tmp/out.txt")
        assertTrue(script.contains("gramschmidt([v0,v1])"))
        assertTrue(script.contains("load(\"eigen\")"))
    }

    @Test
    fun `definite integral command`() {
        val task = CalculusTask(
            kind = CalculusKind.INTEGRATE,
            expression = "sin(x)",
            variable = "x",
            lower = "0",
            upper = "%pi",
        )
        val script = MaximaScriptBuilder.build(request(task).task, "/tmp/out.txt")
        assertTrue(script.contains("integrate((sin(x)),x,0,%pi)"))
    }

    @Test
    fun `indefinite integral command`() {
        val task = CalculusTask(
            kind = CalculusKind.INDEFINITE_INTEGRATE,
            expression = "sin(x)",
            variable = "x",
        )
        val script = MaximaScriptBuilder.build(request(task).task, "/tmp/out.txt")
        assertTrue(script.contains("integrate((sin(x)),x)"))
    }

    @Test
    fun `annotation probe parses natural expression and emits both markers`() {
        val script = MaximaScriptBuilder.buildAnnotationProbe("2x-1", "x", "/tmp/z.txt")
        assertTrue(script.contains("solve("))
        assertTrue(script.contains("(2*x)"))
        // 零点走 MAXMATH_RESULT，极值走 MAXMATH_TEX，一次往返取回两组标注。
        assertTrue(script.contains("MAXMATH_RESULT"))
        assertTrue(script.contains("MAXMATH_TEX"))
        assertTrue(script.contains("diff("))
    }

    /**
     * 回归：solve 解不出闭式时（如 x-cos(x)），单侧失败不能连累另一侧——
     * 合并成一份脚本后，两组探测各自套一层 errcatch。
     */
    @Test
    fun `annotation probe isolates each solve with errcatch`() {
        val script = MaximaScriptBuilder.buildAnnotationProbe("x-cos(x)", "x", "/tmp/z.txt")
        assertTrue(script.contains("zs: errcatch("))
        assertTrue(script.contains("crits: errcatch("))
        assertTrue(script.contains("pts: errcatch("))
    }

    @Test
    fun `op registry classifies heavy`() {
        assertTrue(OpRegistry.isHeavy(MatrixTask(MatrixKind.EIGEN, MatrixInput())))
        assertTrue(
            OpRegistry.isHeavy(
                PlotTask(PlotKind.PLOT_2D, xMin = "-3", xMax = "3", yMin = "-2", yMax = "2")
            )
        )
        assertFalse(OpRegistry.isHeavy(SimplifyTask("x")))
        assertFalse(OpRegistry.isHeavy(CalculusTask(CalculusKind.DIFF, "x", "x")))
        assertTrue(OpRegistry.isHeavy(CalculusTask(CalculusKind.LIMIT, "x", "x", point = "0")))
        assertFalse(
            OpRegistry.isHeavy(
                MatrixTask(MatrixKind.DET, MatrixInput(listOf(listOf("1", "2"), listOf("3", "4"))))
            )
        )
        assertTrue(
            OpRegistry.isHeavy(
                MatrixTask(MatrixKind.DET, MatrixInput(List(5) { List(2) { "" } }))
            )
        )
    }

    @Test
    fun `calc request json roundtrip`() {
        val task = CalculusTask(
            kind = CalculusKind.INTEGRATE,
            expression = "sin(x)",
            variable = "x",
            lower = "0",
            upper = "1",
        )
        val back = CalcRequest.fromJson(request(task).toJson())
        assertEquals("t", back.id)
        assertEquals(task, back.task)
    }

    @Test
    fun `matrix task json roundtrip`() {
        val task = MatrixTask(
            kind = MatrixKind.QUAD_EXPAND,
            matrix = MatrixInput(listOf(listOf("1", "2"), listOf("3", "4"))),
            variables = listOf("x1", "x2"),
        )
        assertEquals(task, CalcRequest.fromJson(request(task).toJson()).task)
    }

    @Test(expected = IllegalArgumentException::class)
    fun `inner product requires two vectors`() {
        MaximaScriptBuilder.build(
            request(VectorTask(VectorKind.INNER, listOf(listOf("1")))).task,
            "/tmp/o.txt",
        )
    }
}

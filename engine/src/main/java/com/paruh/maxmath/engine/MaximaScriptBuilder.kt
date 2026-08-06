package com.paruh.maxmath.engine

import com.paruh.maxmath.parser.MathInputParser
import com.paruh.maxmath.parser.ToMaxima

/**
 * 表单任务 → Maxima 脚本。所有非绘图脚本统一用 with_stdout + errcatch 输出
 * MAXMATH_RESULT / MAXMATH_TEX 标记，方便引擎解析。
 */
object MaximaScriptBuilder {

    /** 输出文件名中的双引号和反斜杠需要转义（路径来自应用私有目录，一般不含）。 */
    private fun escapeForMaximaString(s: String): String =
        s.replace("\\", "\\\\").replace("\"", "\\\"")

    fun build(task: MathTask, outFile: String): String {
        val cmd = commandFor(task)
        return """
            |with_stdout("${escapeForMaximaString(outFile)}",
            |  errcatch(block([ans],
            |    ans: $cmd,
            |    print("MAXMATH_RESULT"),
            |    print(string(ans)),
            |    print("MAXMATH_TEX"),
            |    print(tex1(ans)),
            |    ans)))$
        """.trimMargin()
    }

    /** 零点探测脚本：输出带 MAXMATH_RESULT 标记的数值列表。 */
    fun buildZeroProbe(expression: String, variable: String, outFile: String): String = probeScript(
        outFile = outFile,
        resultVar = "zs",
        body = """
            |    zs: map(rhs, solve((${expr(expression)})=0,$variable)),
            |    zs: sublist(zs, lambda([z], is(imagpart(float(z))=0))),
        """.trimMargin(),
    )

    /** 极值点探测脚本：输出 [[x1,y1],[x2,y2],...] 形式的数值列表。 */
    fun buildExtremaProbe(expression: String, variable: String, outFile: String): String = probeScript(
        outFile = outFile,
        resultVar = "pts",
        body = """
            |    crits: map(rhs, solve(diff((${expr(expression)}),$variable)=0,$variable)),
            |    crits: sublist(crits, lambda([z], is(imagpart(float(z))=0))),
            |    pts: map(lambda([z], [float(realpart(z)), float(ev((${expr(expression)}),$variable=z))]), crits),
        """.trimMargin(),
    )

    private fun probeScript(outFile: String, resultVar: String, body: String): String = """
        |with_stdout("${escapeForMaximaString(outFile)}",
        |  errcatch(block([$resultVar],
        |$body
        |    print("MAXMATH_RESULT"),
        |    print(string($resultVar)))))$
    """.trimMargin()

    private fun commandFor(task: MathTask): String = when (task) {
        is SimplifyTask -> "ratsimp((${expr(task.expression, task.raw)}))"
        is ExpandTask -> "expand((${expr(task.expression, task.raw)}))"
        is EvaluateTask -> evaluateCommand(task)
        is MatrixTask -> matrixCommand(task)
        is SystemTask -> systemCommand(task)
        is PolynomialTask -> polynomialCommand(task)
        is VectorTask -> vectorCommand(task)
        is CalculusTask -> calculusCommand(task)
        is PlotTask -> throw IllegalArgumentException("绘图任务应走 plot 构建器")
    }

    private fun evaluateCommand(task: EvaluateTask): String {
        val e = expr(task.expression, task.raw)
        if (task.values.isEmpty()) return "ev(($e))"
        val assigns = task.values.map { (k, v) -> "$k=$v" }.joinToString(",")
        return "ev(($e),$assigns)"
    }

    private fun matrixCommand(task: MatrixTask): String = when (task.kind) {
        MatrixKind.DET -> matrixBody(task, "determinant(M)")
        MatrixKind.INV -> matrixBody(task, "invert(M)")
        MatrixKind.TRANSPOSE -> matrixBody(task, "transpose(M)")
        MatrixKind.RANK -> matrixBody(task, "rank(M)")
        MatrixKind.TRACE -> matrixBody(task, "mat_trace(M)")
        MatrixKind.EIGEN -> matrixBody(task, "load(\"eigen\"), eigenvectors(M)")
        MatrixKind.QUAD_EXPAND -> quadraticExpandCommand(task)
        MatrixKind.QUAD_SIGNATURE -> matrixBody(task, "load(\"eigen\"), eigenvalues(M)")
    }

    private fun matrixBody(task: MatrixTask, body: String): String =
        "block([M], M: ${matrixLiteral(task)}, $body)"

    private fun quadraticExpandCommand(task: MatrixTask): String {
        val xVector = task.variables.joinToString(",") { it }
        return "block([M,X], M: ${matrixLiteral(task)}, X: matrix([$xVector]), expand(transpose(X).M.X))"
    }

    private fun systemCommand(task: SystemTask): String {
        if (task.raw) {
            val eqs = task.equations.split(';').joinToString(",") { it.trim() }
            return if (task.variables.isEmpty()) {
                "solve([$eqs])"
            } else {
                "solve([$eqs],[${task.variables.joinToString(",")}])"
            }
        }
        val parsed = MathInputParser.parseSystem(task.equations)
        return if (task.variables.isEmpty()) {
            MathInputParser.systemToMaxima(task.equations)
        } else {
            val eqs = parsed.equations.joinToString(",") { ToMaxima.expr(it) }
            "solve([$eqs],[${task.variables.joinToString(",")}])"
        }
    }

    private fun polynomialCommand(task: PolynomialTask): String = when (task.kind) {
        PolynomialKind.FACTOR -> "factor((${expr(task.expression, task.raw)}))"
        PolynomialKind.GCD -> {
            val second = task.expr2 ?: throw IllegalArgumentException("GCD 需要第二个表达式")
            "gcd((${expr(task.expression, task.raw)}),(${expr(second, task.raw)}))"
        }
        PolynomialKind.ROOTS -> "solve((${expr(task.expression, task.raw)})=0,${task.variable})"
    }

    private fun vectorCommand(task: VectorTask): String = when (task.kind) {
        VectorKind.INNER -> {
            require(task.vectors.size >= 2) { "内积需要两个向量" }
            val u = vectorLiteral(task.vectors[0], task.raw)
            val v = vectorLiteral(task.vectors[1], task.raw)
            "block([u,v], u: $u, v: $v, load(\"eigen\"), dotproduct(u,v))"
        }
        VectorKind.NORM -> {
            val u = vectorLiteral(task.vectors.first(), task.raw)
            "block([u], u: $u, load(\"eigen\"), sqrt(dotproduct(u,u)))"
        }
        VectorKind.GRAMSCHMIDT -> {
            val defs = task.vectors.mapIndexed { i, vec ->
                "v$i: [${vec.joinToString(",") { cell -> if (cell.isBlank()) "0" else expr(cell, task.raw) }}]"
            }
            val names = task.vectors.indices.map { "v$it" }
            "block([${names.joinToString(",")}], ${defs.joinToString(", ")}, load(\"eigen\"), gramschmidt([${names.joinToString(",")}]))"
        }
    }

    private fun calculusCommand(task: CalculusTask): String = when (task.kind) {
        CalculusKind.LIMIT -> {
            val direction = task.direction?.takeIf { it.isNotBlank() }
            if (direction == null) {
                "limit((${expr(task.expression, task.raw)}),${task.variable},${task.point})"
            } else {
                "limit((${expr(task.expression, task.raw)}),${task.variable},${task.point},$direction)"
            }
        }
        CalculusKind.DIFF -> {
            val order = task.order.coerceAtLeast(1)
            "diff((${expr(task.expression, task.raw)}),${task.variable},$order)"
        }
        CalculusKind.INDEFINITE_INTEGRATE ->
            "integrate((${expr(task.expression, task.raw)}),${task.variable})"
        CalculusKind.INTEGRATE -> {
            val lower = task.lower?.takeIf { it.isNotBlank() }
            val upper = task.upper?.takeIf { it.isNotBlank() }
            if (lower == null && upper == null) {
                "integrate((${expr(task.expression, task.raw)}),${task.variable})"
            } else {
                "integrate((${expr(task.expression, task.raw)}),${task.variable},$lower,$upper)"
            }
        }
    }

    private fun matrixLiteral(task: MatrixTask): String {
        if (task.raw && !task.matrix.rawText.isNullOrBlank()) {
            return task.matrix.rawText!!.trim()
        }
        val rows = task.matrix.cells.map { row ->
            row.joinToString(",") { cell -> if (cell.isBlank()) "0" else expr(cell, task.raw) }
        }
        return "matrix(${rows.joinToString(",") { "[$it]" }})"
    }

    private fun vectorLiteral(vector: List<String>, raw: Boolean): String =
        "[${vector.joinToString(",") { cell -> if (cell.isBlank()) "0" else expr(cell, raw) }}]"

    private fun expr(text: String, raw: Boolean): String =
        if (raw) text.trim() else MathInputParser.toMaxima(text)

    private fun expr(text: String): String = MathInputParser.toMaxima(text)
}

/** 2D 绘图标注数据（零点/极值由 Maxima solve 探测，不经 draw）。 */
data class PlotAnnotations(
    val zeros: List<Double>,
    val extrema: List<Pair<Double, Double>>,
)

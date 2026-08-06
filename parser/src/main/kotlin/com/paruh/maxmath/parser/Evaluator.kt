package com.paruh.maxmath.parser

/**
 * AST 数值求值器：与 [ToNumpy] 共用同一棵 AST，把表达式按 numpy 的
 * 实值语义求值为 Double，供 2D 实时绘图本地采样。
 *
 * 非有限值（NaN / ±Infinity）直接向上传播，由绘图层负责断线；
 * 不支持在实值上下文中求值的 `i` 返回 NaN（numpy 中复数转 float 同样失败）。
 */
object Evaluator {

    fun eval(expr: Expr, vars: Map<String, Double> = emptyMap()): Double = when (expr) {
        is Expr.Num -> expr.text.toDoubleOrNull() ?: Double.NaN
        is Expr.Var -> vars[expr.name] ?: Double.NaN
        is Expr.Const -> when (expr.name) {
            "pi" -> Math.PI
            "e" -> Math.E
            else -> Double.NaN // "i" 在实值绘图上下文无意义
        }
        is Expr.Unary -> when (expr.op) {
            "-" -> -eval(expr.operand, vars)
            "+" -> eval(expr.operand, vars)
            else -> Double.NaN
        }
        is Expr.Binary -> {
            val left = eval(expr.left, vars)
            val right = eval(expr.right, vars)
            when (expr.op) {
                "+" -> left + right
                "-" -> left - right
                "*" -> left * right
                "/" -> left / right
                "^" -> Math.pow(left, right)
                else -> Double.NaN
            }
        }
        is Expr.Call -> call(expr, vars)
    }

    private fun call(call: Expr.Call, vars: Map<String, Double>): Double {
        val args = call.args.map { eval(it, vars) }
        return when (call.name) {
            "ln", "log" -> unary(args, Math::log)
            "exp" -> unary(args, Math::exp)
            "sqrt" -> unary(args, Math::sqrt)
            "abs" -> unary(args, Math::abs)
            "floor" -> unary(args, Math::floor)
            "ceiling" -> unary(args, Math::ceil)
            "sin" -> unary(args, Math::sin)
            "cos" -> unary(args, Math::cos)
            "tan" -> unary(args, Math::tan)
            "sinh" -> unary(args, Math::sinh)
            "cosh" -> unary(args, Math::cosh)
            "tanh" -> unary(args, Math::tanh)
            "asin" -> unary(args, Math::asin)
            "acos" -> unary(args, Math::acos)
            "atan" -> unary(args, Math::atan)
            "asinh" -> unary(args) { Math.log(it + Math.sqrt(it * it + 1.0)) }
            "acosh" -> unary(args) { Math.log(it + Math.sqrt(it * it - 1.0)) }
            "atanh" -> unary(args) { 0.5 * Math.log((1.0 + it) / (1.0 - it)) }
            "cot" -> unary(args) { 1.0 / Math.tan(it) }
            "sec" -> unary(args) { 1.0 / Math.cos(it) }
            "csc" -> unary(args) { 1.0 / Math.sin(it) }
            "acot" -> unary(args) { Math.atan(1.0 / it) }
            "asec" -> unary(args) { Math.acos(1.0 / it) }
            "acsc" -> unary(args) { Math.asin(1.0 / it) }
            "coth" -> unary(args) { 1.0 / Math.tanh(it) }
            "sech" -> unary(args) { 1.0 / Math.cosh(it) }
            "csch" -> unary(args) { 1.0 / Math.sinh(it) }
            "acoth" -> unary(args) { 0.5 * Math.log((it + 1.0) / (it - 1.0)) }
            "asech" -> unary(args) { Math.log(1.0 / it + Math.sqrt(1.0 / (it * it) - 1.0)) }
            "acsch" -> unary(args) { Math.log(1.0 / it + Math.sqrt(1.0 / (it * it) + 1.0)) }
            "min" -> variadicReduce(args) { a, b -> minOf(a, b) }
            "max" -> variadicReduce(args) { a, b -> maxOf(a, b) }
            else -> Double.NaN
        }
    }

    private fun unary(args: List<Double>, f: (Double) -> Double): Double =
        if (args.size == 1) f(args[0]) else Double.NaN

    /** numpy 的 minimum/maximum 会传播 NaN；空参数视为无法求值。 */
    private fun variadicReduce(args: List<Double>, op: (Double, Double) -> Double): Double {
        if (args.isEmpty()) return Double.NaN
        return args.reduce { acc, value ->
            if (acc.isNaN() || value.isNaN()) Double.NaN else op(acc, value)
        }
    }
}

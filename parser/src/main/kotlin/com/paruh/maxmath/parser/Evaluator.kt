package com.paruh.maxmath.parser

/**
 * AST 数值求值器：与 [ToNumpy] 共用同一棵 AST，把表达式按 numpy 的
 * 实值语义求值为 Double，供 2D 实时绘图本地采样。
 *
 * 非有限值（NaN / ±Infinity）直接向上传播，由绘图层负责断线；
 * 不支持在实值上下文中求值的 `i` 返回 NaN（numpy 中复数转 float 同样失败）。
 *
 * 同一棵 AST 要在同一组变量上求值成千上万次时（3D 曲面的 n² 网格）用
 * [CompiledExpr]：它把这里每次都要重做的字面量解析与变量查找挪到构建期。
 * 本类仍是可读的参考实现，两者的数值一致性由 `CompiledExprTest` 钉住。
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

    /**
     * 函数公式来自 [MathFunctions]，与 [CompiledExpr] 是同一份。
     *
     * 参数逐个按需求值，不再先 `args.map { }` 成一个 List：求值是纯函数，
     * 元数不符时提前返回 NaN 与「先全求值再判元数」结果相同，但每个
     * [Expr.Call] 少一次装箱 List 分配——2D 那条路径每帧都会走到这里。
     */
    private fun call(call: Expr.Call, vars: Map<String, Double>): Double {
        val reducer = MathFunctions.reducer(call.name)
        if (reducer != null) {
            // 空参数视为无法求值；NaN 传播在 reducer 内部。
            if (call.args.isEmpty()) return Double.NaN
            var acc = eval(call.args[0], vars)
            for (i in 1 until call.args.size) acc = reducer(acc, eval(call.args[i], vars))
            return acc
        }
        val fn = MathFunctions.unary(call.name) ?: return Double.NaN
        if (call.args.size != 1) return Double.NaN
        return fn(eval(call.args[0], vars))
    }
}

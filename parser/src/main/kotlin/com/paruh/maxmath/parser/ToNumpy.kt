package com.paruh.maxmath.parser

/**
 * 把 AST 转成 numpy 可求值的表达式字符串（供 Matplotlib 绘图渲染）。
 * 与 [ToMaxima] 共用同一棵 AST，保证计算器与绘图的输入语义一致。
 */
object ToNumpy {

    fun expr(expr: Expr): String = when (expr) {
        is Expr.Num -> expr.text
        is Expr.Var -> expr.name
        is Expr.Const -> when (expr.name) {
            "pi" -> "np.pi"
            "e" -> "np.e"
            "i" -> "1j"
            else -> expr.name
        }
        is Expr.Unary -> when (expr.op) {
            "-" -> "-(${expr(expr.operand)})"
            "+" -> "(${expr(expr.operand)})"
            else -> "(${expr.op}(${expr(expr.operand)}))"
        }
        is Expr.Binary ->
            "(${expr(expr.left)}${if (expr.op == "^") "**" else expr.op}${expr(expr.right)})"
        is Expr.Call -> call(expr)
    }

    private fun call(call: Expr.Call): String {
        val args = call.args.joinToString(",") { expr(it) }
        return when (call.name) {
            "ln", "log" -> "np.log($args)"
            "exp" -> "np.exp($args)"
            "sqrt" -> "np.sqrt($args)"
            "abs" -> "np.abs($args)"
            "floor" -> "np.floor($args)"
            "ceiling" -> "np.ceil($args)"
            "min" -> variadic("np.minimum", call.args)
            "max" -> variadic("np.maximum", call.args)
            "sin" -> "np.sin($args)"
            "cos" -> "np.cos($args)"
            "tan" -> "np.tan($args)"
            "sinh" -> "np.sinh($args)"
            "cosh" -> "np.cosh($args)"
            "tanh" -> "np.tanh($args)"
            "asin" -> "np.arcsin($args)"
            "acos" -> "np.arccos($args)"
            "atan" -> "np.arctan($args)"
            "asinh" -> "np.arcsinh($args)"
            "acosh" -> "np.arccosh($args)"
            "atanh" -> "np.arctanh($args)"
            "cot" -> "(1/np.tan($args))"
            "sec" -> "(1/np.cos($args))"
            "csc" -> "(1/np.sin($args))"
            "acot" -> "np.arctan(1/($args))"
            "asec" -> "np.arccos(1/($args))"
            "acsc" -> "np.arcsin(1/($args))"
            "coth" -> "(1/np.tanh($args))"
            "sech" -> "(1/np.cosh($args))"
            "csch" -> "(1/np.sinh($args))"
            "acoth" -> "np.arctanh(1/($args))"
            "asech" -> "np.arccosh(1/($args))"
            "acsch" -> "np.arcsinh(1/($args))"
            else -> "${call.name}($args)"
        }
    }

    /** NumPy 的 minimum/maximum 是二元 ufunc，多参数必须嵌套展开。 */
    private fun variadic(name: String, args: List<Expr>): String {
        require(args.isNotEmpty()) { "min/max 至少需要一个参数" }
        val rendered = args.map { expr(it) }
        return when (rendered.size) {
            1 -> "$name(${rendered[0]},${rendered[0]})"
            else -> rendered.reduce { acc, item -> "$name($acc,$item)" }
        }
    }
}

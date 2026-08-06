package com.paruh.maxmath.parser

/** 把 AST 转成 Maxima 可执行的表达式字符串。 */
object ToMaxima {

    fun expr(expr: Expr): String = when (expr) {
        is Expr.Num -> expr.text
        is Expr.Var -> expr.name
        is Expr.Const -> when (expr.name) {
            "pi" -> "%pi"
            "e" -> "%e"
            "i" -> "%i"
            else -> expr.name
        }
        is Expr.Unary -> when (expr.op) {
            "-" -> "-(${expr(expr.operand)})"
            "+" -> "(${expr(expr.operand)})"
            else -> "(${expr.op}(${expr(expr.operand)}))"
        }
        is Expr.Binary -> "(${expr(expr.left)}${expr.op}${expr(expr.right)})"
        is Expr.Call -> call(expr)
    }

    fun system(system: ParsedSystem): String {
        val eqs = system.equations.joinToString(",") { expr(it) }
        val vars = system.variables.joinToString(",") { it }
        return if (vars.isEmpty()) "solve([$eqs])" else "solve([$eqs],[$vars])"
    }

    private fun call(call: Expr.Call): String {
        val args = call.args.joinToString(",") { expr(it) }
        return when (call.name) {
            "ln", "log" -> "log($args)"
            "exp" -> "%e^($args)"
            "ceiling" -> "ceiling($args)"
            else -> "${call.name}($args)"
        }
    }
}

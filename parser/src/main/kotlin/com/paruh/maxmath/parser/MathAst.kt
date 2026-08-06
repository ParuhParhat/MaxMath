package com.paruh.maxmath.parser

/** 数学表达式 AST。 */
sealed class Expr {
    data class Num(val text: String) : Expr()

    /** 普通变量，如 x、y、a1。 */
    data class Var(val name: String) : Expr()

    /** 内置常量：pi / e / i。 */
    data class Const(val name: String) : Expr()

    data class Unary(val op: String, val operand: Expr) : Expr()

    data class Binary(val op: String, val left: Expr, val right: Expr) : Expr()

    data class Call(val name: String, val args: List<Expr>) : Expr()
}

/** 自然写法方程组，如 x+y=1; 2x-y=3。 */
data class ParsedSystem(
    val equations: List<Expr>,
    val variables: List<String>,
)

package com.paruh.maxmath.parser

/**
 * 数学函数表：[Evaluator]（AST 解释）与 [CompiledExpr]（预编译节点）共用。
 *
 * 两条求值路径必须给出完全相同的数值，所以 acosh、acoth、asech 这类没有
 * java.lang.Math 对应项、只能手写公式的函数**只允许在这里出现一次**——
 * 各写一份是它们悄悄分叉的唯一方式。
 *
 * 全部写成显式 lambda 而非方法引用：`Math::abs` 有四个重载，
 * 依赖期望类型去消歧在这种表里没有可读性上的好处。
 */
internal object MathFunctions {

    /** 一元函数；未知名字返回 null，调用方按 NaN 处理。 */
    fun unary(name: String): ((Double) -> Double)? = UNARY[name]

    /**
     * min/max 的两两合并函数；未知名字返回 null。
     *
     * NaN 传播（与 numpy 的 minimum/maximum 一致）写在合并函数**内部**，
     * 这样两条求值路径直接 reduce 即可，不必各自复述这条规则。
     */
    fun reducer(name: String): ((Double, Double) -> Double)? = REDUCERS[name]

    private val UNARY: Map<String, (Double) -> Double> = mapOf(
        "ln" to { x: Double -> Math.log(x) },
        "log" to { x: Double -> Math.log(x) },
        "exp" to { x: Double -> Math.exp(x) },
        "sqrt" to { x: Double -> Math.sqrt(x) },
        "abs" to { x: Double -> Math.abs(x) },
        "floor" to { x: Double -> Math.floor(x) },
        "ceiling" to { x: Double -> Math.ceil(x) },
        "sin" to { x: Double -> Math.sin(x) },
        "cos" to { x: Double -> Math.cos(x) },
        "tan" to { x: Double -> Math.tan(x) },
        "sinh" to { x: Double -> Math.sinh(x) },
        "cosh" to { x: Double -> Math.cosh(x) },
        "tanh" to { x: Double -> Math.tanh(x) },
        "asin" to { x: Double -> Math.asin(x) },
        "acos" to { x: Double -> Math.acos(x) },
        "atan" to { x: Double -> Math.atan(x) },
        "asinh" to { x: Double -> Math.log(x + Math.sqrt(x * x + 1.0)) },
        "acosh" to { x: Double -> Math.log(x + Math.sqrt(x * x - 1.0)) },
        "atanh" to { x: Double -> 0.5 * Math.log((1.0 + x) / (1.0 - x)) },
        "cot" to { x: Double -> 1.0 / Math.tan(x) },
        "sec" to { x: Double -> 1.0 / Math.cos(x) },
        "csc" to { x: Double -> 1.0 / Math.sin(x) },
        "acot" to { x: Double -> Math.atan(1.0 / x) },
        "asec" to { x: Double -> Math.acos(1.0 / x) },
        "acsc" to { x: Double -> Math.asin(1.0 / x) },
        "coth" to { x: Double -> 1.0 / Math.tanh(x) },
        "sech" to { x: Double -> 1.0 / Math.cosh(x) },
        "csch" to { x: Double -> 1.0 / Math.sinh(x) },
        "acoth" to { x: Double -> 0.5 * Math.log((x + 1.0) / (x - 1.0)) },
        "asech" to { x: Double -> Math.log(1.0 / x + Math.sqrt(1.0 / (x * x) - 1.0)) },
        "acsch" to { x: Double -> Math.log(1.0 / x + Math.sqrt(1.0 / (x * x) + 1.0)) },
    )

    private val REDUCERS: Map<String, (Double, Double) -> Double> = mapOf(
        "min" to { a: Double, b: Double -> if (a.isNaN() || b.isNaN()) Double.NaN else minOf(a, b) },
        "max" to { a: Double, b: Double -> if (a.isNaN() || b.isNaN()) Double.NaN else maxOf(a, b) },
    )
}

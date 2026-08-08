package com.paruh.maxmath.parser

/**
 * 预编译表达式：把 [Expr] 一次性编译成「按下标取变量」的节点树，之后每次求值
 * 只剩虚调用与 double 运算——没有字符串解析、没有哈希查找、没有装箱、零分配。
 *
 * 存在的理由是 3D 曲面：默认 120×120 网格要求值 14400 次，而 [Evaluator] 每次
 * 都会重新 `toDoubleOrNull()` 每个数字字面量、给每个变量引用做一次装箱的
 * HashMap 查找、按字符串比较分派运算符、给每个 [Expr.Call] 新建一个 List。
 * 这些成本与采样点数无关，全部可以挪到构建期只付一次。
 *
 * 语义与 [Evaluator] 逐位一致（唯一例外见 [Companion.power]），
 * `CompiledExprTest` 用一张表逐点比对两者来钉住这一点。
 *
 * 本类**不持有可变状态**：变量值由调用方传入的 [DoubleArray] 承载，
 * 因此同一个实例可以被多个线程各持一份槽位并发求值。
 */
class CompiledExpr internal constructor(
    private val root: Node,
    /** 槽位顺序：[eval] 的 `slots[i]` 对应 `variables[i]`。 */
    val variables: List<String>,
) {

    /**
     * 求值。[slots] 必须至少有 [variables] 那么长——用 [newSlots] 分配即可，
     * 热路径上不做长度检查。
     */
    fun eval(slots: DoubleArray): Double = root.eval(slots)

    /** 按 [variables] 分配一组槽位。每个求值线程持有自己的一份。 */
    fun newSlots(): DoubleArray = DoubleArray(variables.size)

    companion object {

        /**
         * 编译 [expr]，把 [variables] 里的名字绑定到对应下标。
         * 不在表内的变量（以及未知常量、未知函数、元数不符的调用）编译成 NaN
         * 常量，与 [Evaluator] 对同样输入的返回值一致。
         */
        fun compile(expr: Expr, variables: List<String>): CompiledExpr =
            CompiledExpr(node(expr, variables), variables)

        private val NAN = ConstNode(Double.NaN)

        private fun node(expr: Expr, variables: List<String>): Node = when (expr) {
            is Expr.Num -> ConstNode(expr.text.toDoubleOrNull() ?: Double.NaN)
            is Expr.Var -> {
                val index = variables.indexOf(expr.name)
                if (index >= 0) SlotNode(index) else NAN
            }
            is Expr.Const -> ConstNode(
                when (expr.name) {
                    "pi" -> Math.PI
                    "e" -> Math.E
                    else -> Double.NaN // "i" 在实值绘图上下文无意义
                },
            )
            is Expr.Unary -> when (expr.op) {
                "-" -> negate(node(expr.operand, variables))
                "+" -> node(expr.operand, variables)
                else -> NAN
            }
            is Expr.Binary -> binary(
                expr.op,
                node(expr.left, variables),
                node(expr.right, variables),
            )
            is Expr.Call -> callNode(expr, variables)
        }

        private fun negate(operand: Node): Node =
            if (operand is ConstNode) ConstNode(-operand.value) else NegNode(operand)

        /** 两侧都是常量时直接折叠：`2*pi`、`1/2` 这类子树塌成一次取数。 */
        private fun binary(op: String, left: Node, right: Node): Node {
            if (left is ConstNode && right is ConstNode) {
                return ConstNode(applyBinary(op, left.value, right.value))
            }
            return when (op) {
                "+" -> AddNode(left, right)
                "-" -> SubNode(left, right)
                "*" -> MulNode(left, right)
                "/" -> DivNode(left, right)
                "^" -> power(left, right)
                else -> NAN
            }
        }

        private fun applyBinary(op: String, a: Double, b: Double): Double = when (op) {
            "+" -> a + b
            "-" -> a - b
            "*" -> a * b
            "/" -> a / b
            "^" -> Math.pow(a, b)
            else -> Double.NaN
        }

        /**
         * 指数是 0..4 的字面整数时展开成连乘：`x^2+y^2` 是 3D 曲面最常见的写法，
         * 而 `Math.pow` 每次都是一趟 libm 调用。
         *
         * n=0、n=1 与 `Math.pow` 逐位一致（`pow(x,0)` 恒为 1.0，含 NaN 与无穷；
         * `pow(x,1)` 恒为 x）。**n=2..4 是本类唯一允许与 [Evaluator] 不一致的
         * 地方**：`Math.pow` 的规范只保证 1 ulp，连乘可能与它相差 1 ulp。调用方
         * （[com.paruh.maxmath.ui.plot.gl.PlotGlMesh]）随后把结果收窄成 Float，
         * double 的 1 ulp 比 Float 的精度低约 29 个二进制位，不可见。
         */
        private fun power(base: Node, exponent: Node): Node {
            if (exponent is ConstNode) {
                val e = exponent.value
                // NaN 在这里全部为 false，自然落到通用 Math.pow 分支。
                if (e >= 0.0 && e <= 4.0 && e == Math.floor(e)) {
                    return when (e.toInt()) {
                        0 -> ConstNode(1.0)
                        1 -> base
                        else -> IntPowNode(base, e.toInt())
                    }
                }
            }
            return PowNode(base, exponent)
        }

        private fun callNode(expr: Expr.Call, variables: List<String>): Node {
            val reducer = MathFunctions.reducer(expr.name)
            if (reducer != null) {
                if (expr.args.isEmpty()) return NAN // 空参数无法求值，同 Evaluator
                val args = Array(expr.args.size) { node(expr.args[it], variables) }
                if (args.all { it is ConstNode }) {
                    var acc = (args[0] as ConstNode).value
                    for (i in 1 until args.size) acc = reducer(acc, (args[i] as ConstNode).value)
                    return ConstNode(acc)
                }
                return ReduceNode(reducer, args)
            }
            val fn = MathFunctions.unary(expr.name) ?: return NAN
            if (expr.args.size != 1) return NAN
            val arg = node(expr.args[0], variables)
            return if (arg is ConstNode) ConstNode(fn(arg.value)) else Call1Node(fn, arg)
        }
    }
}

/**
 * 编译后的节点。`internal` 而非 `private`：[CompiledExpr] 的 internal 构造函数
 * 以它为参数类型，可见性必须不窄于构造函数。具体节点则是文件私有的。
 */
internal abstract class Node {
    abstract fun eval(slots: DoubleArray): Double
}

/** [value] 对文件内可见，常量折叠靠它读出子节点的值。 */
private class ConstNode(val value: Double) : Node() {
    override fun eval(slots: DoubleArray): Double = value
}

private class SlotNode(private val index: Int) : Node() {
    override fun eval(slots: DoubleArray): Double = slots[index]
}

private class NegNode(private val operand: Node) : Node() {
    override fun eval(slots: DoubleArray): Double = -operand.eval(slots)
}

private class AddNode(private val left: Node, private val right: Node) : Node() {
    override fun eval(slots: DoubleArray): Double = left.eval(slots) + right.eval(slots)
}

private class SubNode(private val left: Node, private val right: Node) : Node() {
    override fun eval(slots: DoubleArray): Double = left.eval(slots) - right.eval(slots)
}

private class MulNode(private val left: Node, private val right: Node) : Node() {
    override fun eval(slots: DoubleArray): Double = left.eval(slots) * right.eval(slots)
}

private class DivNode(private val left: Node, private val right: Node) : Node() {
    override fun eval(slots: DoubleArray): Double = left.eval(slots) / right.eval(slots)
}

private class PowNode(private val left: Node, private val right: Node) : Node() {
    override fun eval(slots: DoubleArray): Double = Math.pow(left.eval(slots), right.eval(slots))
}

/** 见 [CompiledExpr.Companion.power] 关于 1 ulp 的说明。[exponent] 恒在 2..4。 */
private class IntPowNode(private val base: Node, private val exponent: Int) : Node() {
    override fun eval(slots: DoubleArray): Double {
        val x = base.eval(slots)
        var acc = x
        for (i in 2..exponent) acc *= x
        return acc
    }
}

private class Call1Node(private val fn: (Double) -> Double, private val arg: Node) : Node() {
    override fun eval(slots: DoubleArray): Double = fn(arg.eval(slots))
}

/** min/max：NaN 传播在 [MathFunctions.reducer] 内部，这里只负责折叠。 */
private class ReduceNode(
    private val op: (Double, Double) -> Double,
    private val args: Array<Node>,
) : Node() {
    override fun eval(slots: DoubleArray): Double {
        var acc = args[0].eval(slots)
        for (i in 1 until args.size) acc = op(acc, args[i].eval(slots))
        return acc
    }
}

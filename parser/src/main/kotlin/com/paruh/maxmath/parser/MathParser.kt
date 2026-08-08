package com.paruh.maxmath.parser

/**
 * Pratt 解析器，支持：
 * - 隐式乘法：2x、2(x+1)、(x+1)(x-1)、x sin(x)
 * - 幂 `^` 右结合
 * - 一元负号优先级介于乘法与幂之间（-x^2 = -(x^2)）
 * - 常用函数调用与内置常量
 * - 自然写法方程组（顶层按 ; 分隔）
 */
class MathParser(input: String) {

    private val tokens: List<Token> = MathLexer(input).tokenize()
    private var pos = 0

    fun parseExpression(): Expr = parseExpr(0)

    fun parseEquation(): Expr {
        val left = parseExpr(0)
        if (peek().type == TokenType.OP && peek().text == "=") {
            next()
            val right = parseExpr(0)
            return Expr.Binary("=", left, right)
        }
        return left
    }

    fun parseSystem(): ParsedSystem {
        val equations = mutableListOf<Expr>()
        while (!atEnd()) {
            equations += parseEquation()
            if (peek().type == TokenType.OP && peek().text == ";") {
                next()
                if (atEnd()) break
                continue
            }
            if (atEnd()) break
            throw ParseException("方程组之间请用分号分隔，无法识别「${peek().text}」", peek().pos)
        }
        if (equations.isEmpty()) {
            throw ParseException("方程组为空", 0)
        }
        val variables = collectVariables(equations)
        return ParsedSystem(equations, variables)
    }

    private fun parseExpr(minPrec: Int): Expr {
        var left = parsePrefix()
        while (true) {
            val t = peek()
            if (t.type == TokenType.OP) {
                val op = t.text
                val prec = infixPrecedence(op)
                if (prec < minPrec) break
                next()
                val rightMin = if (op == "^") prec else prec + 1
                val right = parseExpr(rightMin)
                left = Expr.Binary(op, left, right)
            } else if (startsPrimary(t)) {
                // 隐式乘法：2x、2(x+1)、x sin(x)、(x+1)(x-1)
                if (60 < minPrec) break
                val right = parseExpr(61)
                left = Expr.Binary("*", left, right)
            } else {
                break
            }
        }
        return left
    }

    private fun parsePrefix(): Expr {
        val t = peek()
        when {
            t.type == TokenType.OP && t.text == "-" -> {
                next()
                return Expr.Unary("-", parseExpr(70))
            }
            t.type == TokenType.OP && t.text == "+" -> {
                next()
                return parseExpr(70)
            }
            t.type == TokenType.NUMBER -> {
                next()
                return Expr.Num(t.text)
            }
            t.type == TokenType.SQRT -> {
                next()
                return Expr.Call("sqrt", listOf(parseExpr(80)))
            }
            t.type == TokenType.LPAREN -> {
                next()
                val inner = parseExpr(0)
                expect(TokenType.RPAREN, ")")
                return inner
            }
            t.type == TokenType.IDENT -> {
                next()
                return parseIdent(t)
            }
            else -> throw ParseException("此处需要一个表达式，但遇到了「${t.text}」", t.pos)
        }
    }

    private fun parseIdent(t: Token): Expr {
        val lower = t.text.lowercase()
        if (t.text == "π") return Expr.Const("pi")
        if (lower == "pi") return Expr.Const("pi")
        if (lower == "e") return Expr.Const("e")
        if (lower == "i") return Expr.Const("i")
        if (peek().type == TokenType.LPAREN && isFunctionName(lower)) {
            next()
            val args = mutableListOf<Expr>()
            if (peek().type != TokenType.RPAREN) {
                args += parseExpr(0)
                while (peek().type == TokenType.OP && peek().text == ",") {
                    next()
                    args += parseExpr(0)
                }
            }
            expect(TokenType.RPAREN, ")")
            return Expr.Call(lower, args)
        }
        return Expr.Var(t.text)
    }

    private fun startsPrimary(t: Token): Boolean = when (t.type) {
        TokenType.NUMBER,
        TokenType.IDENT,
        TokenType.LPAREN,
        TokenType.SQRT,
        -> true
        else -> false
    }

    private fun infixPrecedence(op: String): Int = when (op) {
        "=" -> 10
        "+", "-" -> 50
        "*", "/" -> 60
        "^" -> 80
        else -> -1
    }

    private fun atEnd(): Boolean = peek().type == TokenType.END

    private fun peek(): Token = tokens[pos]

    private fun next(): Token = tokens[pos++]

    private fun expect(type: TokenType, text: String) {
        val t = peek()
        if (t.type != type) {
            throw ParseException("期望「$text」，但遇到了「${t.text}」", t.pos)
        }
        next()
    }

    private fun collectVariables(equations: List<Expr>): List<String> = buildList {
        fun walk(e: Expr) {
            when (e) {
                is Expr.Var -> {
                    val name = e.name
                    if (name !in this && !isFunctionName(name.lowercase())) add(name)
                }
                is Expr.Unary -> walk(e.operand)
                is Expr.Binary -> {
                    walk(e.left)
                    walk(e.right)
                }
                is Expr.Call -> e.args.forEach(::walk)
                else -> Unit
            }
        }
        equations.forEach(::walk)
    }

    companion object {
        /**
         * 解析器认得的函数名。设为 internal 是给 CompiledExprTest 用的：
         * 它要遍历这个集合，确认每个名字在 MathFunctions 里都有实现。
         * 测试自己抄一份的话，新加的函数永远不会被扫到，那条断言就废了。
         */
        internal val FUNCTION_NAMES = setOf(
            "sin", "cos", "tan", "cot", "sec", "csc",
            "asin", "acos", "atan", "acot", "asec", "acsc",
            "sinh", "cosh", "tanh", "coth", "sech", "csch",
            "asinh", "acosh", "atanh", "acoth", "asech", "acsch",
            "log", "ln", "exp", "sqrt", "abs",
            "floor", "ceiling", "min", "max",
        )

        fun isFunctionName(name: String): Boolean = name.lowercase() in FUNCTION_NAMES
    }
}

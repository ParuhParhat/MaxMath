package com.paruh.maxmath.parser

/**
 * 对外入口：自然数学习惯写法 → Maxima 表达式 / solve 命令。
 */
object MathInputParser {

    fun parseExpression(input: String): Expr {
        requireValid(input)
        return MathParser(input).parseExpression()
    }

    fun toMaxima(input: String): String {
        requireValid(input)
        return ToMaxima.expr(parseExpression(input))
    }

    /** 转成 numpy 表达式字符串（Matplotlib 绘图用），语法与 [toMaxima] 同源。 */
    fun toNumpy(input: String): String {
        requireValid(input)
        return ToNumpy.expr(parseExpression(input))
    }

    fun parseSystem(input: String): ParsedSystem {
        requireValid(input)
        return MathParser(input).parseSystem()
    }

    fun systemToMaxima(input: String): String {
        requireValid(input)
        return ToMaxima.system(parseSystem(input))
    }

    private fun requireValid(input: String) {
        if (input.isBlank()) {
            throw ParseException("输入不能为空", 0)
        }
    }

}

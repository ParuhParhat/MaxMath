package com.paruh.maxmath.parser

/**
 * 词法分析器：把自然数学习惯写法切分成 token。
 *
 * 支持：数字（含小数）、字母/下划线标识符、+ - * / ^ = ; , ( ) [ ]、√、π。
 * `1e5` 之类科学计数法不在此层处理（按 1*e*5 语义解析），高级模式可直通 Maxima。
 */
class MathLexer(private val input: String) {

    private var pos = 0

    fun tokenize(): List<Token> {
        val tokens = mutableListOf<Token>()
        while (pos < input.length) {
            val c = input[pos]
            when {
                c.isWhitespace() -> pos++
                c.isDigit() || c == '.' -> tokens += number()
                c.isLetter() || c == '_' || c == 'π' -> tokens += identifier()
                c == '√' -> {
                    tokens += Token(TokenType.SQRT, "√", pos)
                    pos++
                }
                c == '+' || c == '-' || c == '*' || c == '/' || c == '^' ||
                    c == '=' || c == ';' || c == ',' -> {
                    tokens += Token(TokenType.OP, c.toString(), pos)
                    pos++
                }
                c == '(' -> {
                    tokens += Token(TokenType.LPAREN, "(", pos)
                    pos++
                }
                c == ')' -> {
                    tokens += Token(TokenType.RPAREN, ")", pos)
                    pos++
                }
                c == '[' -> {
                    tokens += Token(TokenType.LBRACKET, "[", pos)
                    pos++
                }
                c == ']' -> {
                    tokens += Token(TokenType.RBRACKET, "]", pos)
                    pos++
                }
                else -> throw ParseException("无法识别的字符「$c」", pos)
            }
        }
        tokens += Token(TokenType.END, "", input.length)
        return tokens
    }

    private fun number(): Token {
        val start = pos
        var seenDot = false
        while (pos < input.length) {
            val c = input[pos]
            if (c.isDigit()) {
                pos++
            } else if (c == '.' && !seenDot) {
                seenDot = true
                pos++
            } else {
                break
            }
        }
        val text = input.substring(start, pos)
        if (text == ".") throw ParseException("数字格式不完整", start)
        return Token(TokenType.NUMBER, text, start)
    }

    private fun identifier(): Token {
        val start = pos
        while (pos < input.length && (input[pos].isLetterOrDigit() || input[pos] == '_')) {
            pos++
        }
        return Token(TokenType.IDENT, input.substring(start, pos), start)
    }
}

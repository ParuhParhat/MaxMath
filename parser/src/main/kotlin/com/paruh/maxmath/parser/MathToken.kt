package com.paruh.maxmath.parser

enum class TokenType {
    NUMBER,
    IDENT,
    OP,
    LPAREN,
    RPAREN,
    LBRACKET,
    RBRACKET,
    SQRT,
    END,
}

data class Token(
    val type: TokenType,
    val text: String,
    val pos: Int,
)

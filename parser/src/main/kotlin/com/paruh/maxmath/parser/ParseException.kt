package com.paruh.maxmath.parser

/** 解析错误：携带中文可读信息与出错位置。 */
class ParseException(
    message: String,
    val position: Int,
) : RuntimeException("$message（位置 $position）")

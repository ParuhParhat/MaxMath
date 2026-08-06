package com.paruh.maxmath.ui

import android.content.Context
import com.paruh.maxmath.parser.MathInputParser
import com.paruh.maxmath.parser.ParseException
import com.paruh.maxmath.R

/** 表单输入校验：raw 模式跳过解析，否则每个非空单元格必须可解析为 Maxima。 */
object InputValidator {

    fun requireParsable(context: Context, cells: List<List<String>>, raw: Boolean) {
        if (raw) return
        cells.flatten().filter { it.isNotBlank() }.forEach { cell ->
            try {
                MathInputParser.toMaxima(cell)
            } catch (e: ParseException) {
                throw IllegalArgumentException(
                    context.getString(R.string.error_input_cell_invalid, cell, e.message ?: ""),
                )
            }
        }
    }
}

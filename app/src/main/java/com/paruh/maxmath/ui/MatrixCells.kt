package com.paruh.maxmath.ui

/** 不可变更新矩阵中的单个单元格，供矩阵类表单共享。 */
fun updateCell(
    cells: List<List<String>>,
    row: Int,
    col: Int,
    value: String,
): List<List<String>> =
    cells.mapIndexed { ri, r ->
        if (ri == row) {
            r.mapIndexed { ci, old -> if (ci == col) value else old }
        } else {
            r
        }
    }

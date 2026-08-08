package com.paruh.maxmath.ui

import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.listSaver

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

/**
 * `List<List<String>>` 的 Saver，用于矩阵/向量/二次型三个表单的单元格。
 *
 * 这三处原先用的是普通 `remember`，旋转屏幕后行列数还在、格子里填的东西全没了。
 * 换成 `rememberSaveable` 时不能依赖默认路径：默认路径能不能work取决于
 * `List(n){}` 在运行时恰好返回 `ArrayList`（Serializable），换个 List 实现就会在
 * 旋转时崩，而单元测试根本发现不了。所以显式声明。
 *
 * 编码成扁平列表 `[行数, 列数, v00, v01, …, v10, …]`——Int 和 String 都是
 * Bundle 原生支持的类型。刻意不做分隔符拼接：单元格内容可以是任意表达式，
 * 里面出现逗号或分号会直接把数据切坏。
 *
 * 三个调用点的行长都一致（都用 `List(n) { List(m) { … } }` 构造），所以只带
 * 行列数就够；restore 里的 `getOrNull`/`as?` 是防御性的，正常路径走不到。
 */
val MatrixCellsSaver: Saver<List<List<String>>, Any> = listSaver(
    save = { cells ->
        buildList {
            add(cells.size)
            add(cells.firstOrNull()?.size ?: 0)
            cells.forEach { row -> addAll(row) }
        }
    },
    restore = { flat ->
        val rows = flat.getOrNull(0) as? Int ?: 0
        val cols = flat.getOrNull(1) as? Int ?: 0
        val values = flat.drop(2)
        List(rows) { r ->
            List(cols) { c -> values.getOrNull(r * cols + c) as? String ?: "" }
        }
    },
)

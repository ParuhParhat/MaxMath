package com.paruh.maxmath.ui

import androidx.compose.runtime.saveable.SaverScope
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test

/**
 * 纯 JVM 测试，不需要 Robolectric。
 *
 * 这些用例存在的理由：矩阵/向量/二次型三个表单原先用普通 remember，旋转屏幕
 * 会丢掉所有已填内容。换成 rememberSaveable 之后必须保证编码是无损的——
 * 尤其是含逗号/分号的表达式，那正是分隔符式编码会切坏的输入。
 */
class MatrixCellsSaverTest {

    private fun roundTrip(cells: List<List<String>>): List<List<String>> {
        val saved = with(MatrixCellsSaver) { SaverScope { true }.save(cells) }
        assertNotNull("save 不应返回 null", saved)
        return MatrixCellsSaver.restore(saved!!)!!
    }

    @Test
    fun `plain cells round trip`() {
        val cells = listOf(listOf("1", "-2.5"), listOf("x^2", "0"))
        assertEquals(cells, roundTrip(cells))
    }

    @Test
    fun `empty cells survive`() {
        // 空格子按 0 处理，是受支持的输入，不能在恢复时被吃掉或错位。
        val cells = listOf(listOf("", "3"), listOf("", ""))
        assertEquals(cells, roundTrip(cells))
    }

    @Test
    fun `cells containing separators are not corrupted`() {
        val cells = listOf(
            listOf("f(a,b)", "1;2"),
            listOf("[1,2]", "sin(x),cos(x)"),
        )
        assertEquals(cells, roundTrip(cells))
    }

    @Test
    fun `non square matrices keep their shape`() {
        val cells = listOf(listOf("1", "2", "3"), listOf("4", "5", "6"))
        val restored = roundTrip(cells)
        assertEquals(2, restored.size)
        assertEquals(3, restored[0].size)
        assertEquals(cells, restored)
    }

    @Test
    fun `single cell round trips`() {
        val cells = listOf(listOf("42"))
        assertEquals(cells, roundTrip(cells))
    }
}

package com.paruh.maxmath.ui.components

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Maxima tex1 矩阵条件宏与 \cr 行分隔符的归一化回归。
 */
class LatexNormalizerTest {

    @Test
    fun matrixGuardBecomesStandardPmatrix() {
        val raw = "\\ifx\\endpmatrix\\undefined\\pmatrix{\\else\\begin{pmatrix}\\fi " +
            "-2&1\\cr {{3}\\over{2}}&-{{1}\\over{2}}" +
            "\\ifx\\endpmatrix\\undefined}\\else\\end{pmatrix}\\fi"

        assertEquals(
            "\\begin{pmatrix} -2&1\\\\ {{3}\\over{2}}&-{{1}\\over{2}}\\end{pmatrix}",
            LatexNormalizer.normalize(raw),
        )
    }

    @Test
    fun ordinaryTexIsUnchanged() {
        val tex = "\\left(x-1\\right)\\,\\left(x+1\\right)"
        assertEquals(tex, LatexNormalizer.normalize(tex))
    }

    @Test
    fun crBecomesDoubleBackslash() {
        assertEquals("a\\\\ b", LatexNormalizer.normalize("a\\cr b"))
    }
}

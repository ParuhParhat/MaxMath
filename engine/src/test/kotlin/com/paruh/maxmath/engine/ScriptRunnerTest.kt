package com.paruh.maxmath.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * P0 回归：引擎执行失败时，错误详情必须透出原生层诊断（execve 失败、
 * 子进程退出码/信号），不能一律吞成“Maxima 无输出”。
 */
class ScriptRunnerTest {

    @Test
    fun execFailureIsSurfacedInsteadOfGenericNoOutput() {
        val out = tempOut()
        val outcome = ScriptRunner.runScript(
            script = "1+1$",
            outFile = out,
        ) {
            "[engine] execve 失败: errno=13 path=/data/app/.../lib/arm64/libmaxima.so"
        }

        assertFalse(outcome.ok)
        assertTrue(outcome.errorText!!.contains("execve 失败"))
        assertTrue(outcome.errorText!!.contains("errno=13"))
    }

    @Test
    fun crashSignalIsSurfaced() {
        val out = tempOut()
        val outcome = ScriptRunner.runScript(
            script = "1+1$",
            outFile = out,
        ) {
            "banner\n[exit] 信号=11"
        }

        assertFalse(outcome.ok)
        assertTrue(outcome.errorText!!.contains("[exit] 信号=11"))
    }

    @Test
    fun trulyEmptyEngineOutputStillReportsNoOutput() {
        val out = tempOut()
        val outcome = ScriptRunner.runScript(script = "1+1$", outFile = out) { "" }

        assertFalse(outcome.ok)
        assertTrue(outcome.errorText!!.contains("Maxima 无输出"))
    }

    @Test
    fun resultFileWinsOverEngineStdout() {
        val out = tempOut()
        out.writeText("MAXMATH_RESULT\n[[x = 1]]\nMAXMATH_TEX\n[[x=1]]\n")
        val outcome = ScriptRunner.runScript(
            script = "1+1$",
            outFile = out,
        ) {
            "[engine] execve 失败: errno=13"
        }

        assertTrue(outcome.ok)
        assertEquals("[[x = 1]]", outcome.plain)
        assertEquals("[[x=1]]", outcome.tex)
    }

    @Test
    fun wrappedLongResultsAreJoinedAcrossContinuationLines() {
        val out = tempOut()
        // Maxima 默认 linel=79，长结果会在文件里换行，并在断行处插入一个
        // 续行反斜杠；当前实现只取标记后第一行，会拿到截断的 plain/tex。
        out.writeText(
            "MAXMATH_RESULT\n" +
                "(%i*gamma_incomplete(0,%i/x)-%i*gamma_incomplete(0,-(%i/x)))/2\n" +
                "MAXMATH_TEX\n" +
                "{{i\\,\\Gamma\\left(0 , {{i}\\over{x}}\\right)-i\\,\\Gamma\\left(0 , -\\left({{i}\\over{\\\n" +
                "x}}\\right)\\right)}\\over{2}}\n",
        )

        val outcome = ScriptRunner.runScript(script = "1+1$", outFile = out) { "" }

        assertTrue(outcome.ok)
        assertEquals(
            "(%i*gamma_incomplete(0,%i/x)-%i*gamma_incomplete(0,-(%i/x)))/2",
            outcome.plain,
        )
        assertEquals(
            "{{i\\,\\Gamma\\left(0 , {{i}\\over{x}}\\right)-i\\,\\Gamma\\left(0 , -\\left({{i}\\over{x}}\\right)\\right)}\\over{2}}",
            outcome.tex,
        )
    }

    @Test
    fun wrappedLongResultsPreserveOriginalBackslash() {
        val out = tempOut()
        // 断点恰好落在 \Gamma 前时，Maxima 会写 `\\`（一个续行标记 + 一个
        // 真正的反斜杠），拼接后必须保留一个反斜杠，不能把 \Gamma 弄丢。
        out.writeText(
            "MAXMATH_TEX\n" +
                "{{2\\,\\sin \\left({{1}\\over{x}}\\right)\\,x+\\Gamma\\left(0 , {{i}\\over{x}}\\right)+\\\\\n" +
                "Gamma\\left(0 , -\\left({{i}\\over{x}}\\right)\\right)}\\over{2}}\n",
        )

        val outcome = ScriptRunner.runScript(script = "1+1$", outFile = out) { "" }

        assertTrue(outcome.ok)
        assertEquals(
            "{{2\\,\\sin \\left({{1}\\over{x}}\\right)\\,x+\\Gamma\\left(0 , {{i}\\over{x}}\\right)+" +
                "\\Gamma\\left(0 , -\\left({{i}\\over{x}}\\right)\\right)}\\over{2}}",
            outcome.tex,
        )
    }

    @Test
    fun crlfWrappedResultsAreStillJoined() {
        val out = tempOut()
        out.writeText(
            "MAXMATH_TEX\r\n" +
                "\\left[ x={{\\sqrt{3}\\,i-1}\\over{2}} , x=-\\left({{\\sqrt{3}\\,i+1}\\over{2}}\\right)\\\r\n" +
                " , x=1 , x=0 \\right]\r\n",
        )

        val outcome = ScriptRunner.runScript(script = "1+1$", outFile = out) { "" }

        assertTrue(outcome.ok)
        assertEquals(
            "\\left[ x={{\\sqrt{3}\\,i-1}\\over{2}} , x=-\\left({{\\sqrt{3}\\,i+1}\\over{2}}\\right) , x=1 , x=0 \\right]",
            outcome.tex,
        )
    }

    private fun tempOut(): File =
        File.createTempFile("maxmath-out", ".txt").apply { deleteOnExit() }
}

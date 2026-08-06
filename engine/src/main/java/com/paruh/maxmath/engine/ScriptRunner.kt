package com.paruh.maxmath.engine

import java.io.File

/**
 * 脚本执行：把任务脚本写入 Maxima 子进程，按 MAXMATH_RESULT / MAXMATH_TEX
 * 标记从结果文件提取输出，并转成 CalcResponse。
 */
internal object ScriptRunner {

    data class ScriptOutcome(
        val ok: Boolean,
        val plain: String?,
        val tex: String?,
        val errorText: String?,
    )

    fun run(request: CalcRequest, outDir: File, stamp: String): CalcResponse {
        val outFile = File(outDir, "result_$stamp.txt")
        val script = MaximaScriptBuilder.build(request.task, outFile.absolutePath)
        val outcome = runScript(script, outFile)
        return respond(request, outcome)
    }

    internal fun runScript(
        script: String,
        outFile: File,
        eval: (String) -> String = MaximaEngine::eval,
    ): ScriptOutcome {
        val stdout = eval(script)
        val text = try {
            outFile.readText()
        } catch (e: Exception) {
            ""
        } finally {
            // 结果/探测文件是一次性产物：读完后立即删除，避免 out/ 目录
            // 随每次计算与缩放无界增长（绘图 PNG 由 PlotOutputCleaner 负责）。
            outFile.delete()
        }
        // Maxima 默认 linel=79，长结果会在文件里换行，并在断行处追加一个
        // 续行反斜杠；必须先按逻辑行拼接，否则 plain/tex 只取到截断片段。
        val logical = joinContinuations(text)
        val plain = logical.lineSequence()
            .indexOfAfter("MAXMATH_RESULT")
            ?.takeUnless { it.isBlank() }
        val tex = logical.lineSequence()
            .indexOfAfter("MAXMATH_TEX")
            ?.takeUnless { it.isBlank() }
        return if (plain != null || tex != null) {
            ScriptOutcome(ok = true, plain = plain, tex = tex, errorText = null)
        } else {
            val error = logical.ifBlank { stdout }.trim()
                .take(2000)
                .ifBlank { "Maxima 无输出（引擎无任何输出，请查看日志中的 MaximaEngine 标记）" }
            ScriptOutcome(ok = false, plain = null, tex = null, errorText = error)
        }
    }

    /**
     * Maxima 长行换行时会在断行处写一个续行反斜杠（例如 `\over{\` + 换行 +
     * `x}}` 实为 `\over{x}}`）。拼接规则：行尾每多一个反斜杠，只去掉其中
     * 一个续行标记，把下一行接上来；LaTeX 自身的 `\\` 不会被误删。
     */
    internal fun joinContinuations(text: String): String {
        // 统一换行符：Android/ECL 某些输出可能是 \r\n 或 \r，行尾残留 \r
        // 会让 endsWith("\\") 判定失败，续行拼接直接失效。
        val lines = text.replace("\r\n", "\n").replace('\r', '\n').split("\n")
        val out = StringBuilder(text.length)
        var i = 0
        while (i < lines.size) {
            var line = lines[i]
            while (line.endsWith("\\") && i + 1 < lines.size) {
                line = line.dropLast(1) + lines[i + 1]
                i += 1
            }
            out.append(line).append('\n')
            i += 1
        }
        return out.toString()
    }

    private fun respond(request: CalcRequest, outcome: ScriptOutcome): CalcResponse =
        if (outcome.ok) {
            CalcResponse(
                id = request.id,
                ok = true,
                result = CalcResult(tex = outcome.tex, plain = outcome.plain),
            )
        } else {
            CalcResponse(id = request.id, ok = false, error = outcome.errorText)
        }

    private fun Sequence<String>.indexOfAfter(marker: String): String? {
        var found = false
        for (line in this) {
            if (found) return line.trim().removeSuffix("$").trim().ifBlank { null }
            if (line.trim().removeSuffix("$").trim() == marker) found = true
        }
        return null
    }

}

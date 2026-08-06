package com.paruh.maxmath.engine

/** 轻重分类：轻操作在 UI 进程执行，重操作转发到 :engine 独立进程。 */
object OpRegistry {

    fun isHeavy(task: MathTask): Boolean = when (task) {
        is SimplifyTask, is ExpandTask, is EvaluateTask -> false
        is CalculusTask -> task.kind != CalculusKind.DIFF
        is MatrixTask -> when (task.kind) {
            MatrixKind.DET,
            MatrixKind.INV,
            MatrixKind.TRANSPOSE,
            MatrixKind.RANK,
            MatrixKind.TRACE,
            -> task.raw && !task.matrix.rawText.isNullOrBlank() || task.matrix.cells.size > 4

            else -> true
        }
        else -> true
    }
}

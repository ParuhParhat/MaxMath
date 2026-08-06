package com.paruh.maxmath.engine

import java.io.File

/**
 * 绘图输出清理：每次重新生成/缩放只保留最新一张 PNG，避免 out/ 目录
 * 无界增长（每拖动一次手势都会生成新图）。
 */
internal object PlotOutputCleaner {

    fun pruneStalePngs(outDir: File, keep: File) {
        outDir.listFiles { f ->
            f.isFile && f.name.startsWith("plot_") && f.name.endsWith(".png") && f != keep
        }?.forEach { it.delete() }
    }
}

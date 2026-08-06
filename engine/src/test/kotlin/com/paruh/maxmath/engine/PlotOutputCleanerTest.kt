package com.paruh.maxmath.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import kotlin.io.path.createTempDirectory

class PlotOutputCleanerTest {

    @Test
    fun pruneStalePngsKeepsOnlyNewestPlot() {
        val dir = createTempDirectory("maxmath-plot-cleaner").toFile()
        try {
            val old = File(dir, "plot_1_a.png").apply { writeBytes(byteArrayOf(1)) }
            val other = File(dir, "plot_2_b.png").apply { writeBytes(byteArrayOf(2)) }
            val result = File(dir, "plot_3_c.png").apply { writeBytes(byteArrayOf(3)) }
            File(dir, "result_1.txt").writeText("x")

            PlotOutputCleaner.pruneStalePngs(dir, result)

            val plots = dir.listFiles { f -> f.name.endsWith(".png") }!!.map { it.name }.sorted()
            assertEquals(listOf("plot_3_c.png"), plots)
            assertTrue(result.exists())
            assertTrue(!old.exists())
            assertTrue(!other.exists())
            assertTrue(File(dir, "result_1.txt").exists())
        } finally {
            dir.deleteRecursively()
        }
    }
}

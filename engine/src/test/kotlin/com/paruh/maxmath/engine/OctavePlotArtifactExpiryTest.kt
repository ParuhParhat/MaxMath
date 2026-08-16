package com.paruh.maxmath.engine

import java.io.File
import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OctavePlotArtifactExpiryTest {

    @Test
    fun cleanupDeletesOnlyExpiredPlotJsonArtifacts() = withPlotDirectory { root, outDir ->
        val expired = createFile(outDir, "plot_expired.json", lastModifiedMs = 1_000L)
        val recent = createFile(outDir, "plot_recent.json", lastModifiedMs = 2_000L)
        val unrelated = createFile(outDir, "preview.json", lastModifiedMs = 1_000L)

        val deleted = cleanupExpiredOctavePlotArtifacts(
            outDir = outDir,
            nowMs = 301_000L,
        )

        assertEquals(1, deleted)
        assertFalse(expired.exists())
        assertTrue(recent.exists())
        assertTrue(unrelated.exists())
        assertTrue(root.exists())
    }

    @Test
    fun expiryRejectsAPlotOutsideTheCanonicalOutputDirectory() =
        withPlotDirectory { root, outDir ->
            val escaped = createFile(root, "plot_escape.json", lastModifiedMs = 1_000L)

            val deleted = deleteExpiredOctavePlotArtifact(
                outDir = outDir,
                artifact = File(outDir, "../plot_escape.json"),
                nowMs = 301_000L,
            )

            assertFalse(deleted)
            assertTrue(escaped.exists())
        }

    private fun withPlotDirectory(block: (root: File, outDir: File) -> Unit) {
        val root = Files.createTempDirectory("maxmath-plot-expiry").toFile()
        try {
            val outDir = File(root, "out").apply {
                check(mkdirs())
            }
            block(root, outDir)
        } finally {
            root.deleteRecursively()
        }
    }

    private fun createFile(directory: File, name: String, lastModifiedMs: Long): File =
        File(directory, name).apply {
            writeText("{}")
            check(setLastModified(lastModifiedMs))
        }
}

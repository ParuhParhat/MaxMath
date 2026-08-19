package com.paruh.maxmath.engine

import java.io.File

internal const val OCTAVE_PLOT_ARTIFACT_TTL_MS = 5L * 60L * 1_000L

/** Deletes a delivered plot after its fallback retention period has elapsed. */
internal fun deleteExpiredOctavePlotArtifact(
    outDir: File,
    artifact: File,
    nowMs: Long = System.currentTimeMillis(),
): Boolean {
    val safeArtifact = safeOctavePlotArtifact(outDir, artifact) ?: return false
    val modifiedMs = safeArtifact.lastModified()
    if (nowMs < modifiedMs) return false
    if (nowMs - modifiedMs < OCTAVE_PLOT_ARTIFACT_TTL_MS) return false
    return safeArtifact.delete()
}

/** Removes expired plots left behind when a client disappeared before acknowledging them. */
internal fun cleanupExpiredOctavePlotArtifacts(
    outDir: File,
    nowMs: Long = System.currentTimeMillis(),
): Int = runCatching {
    outDir.canonicalFile.listFiles()
        ?.count { artifact -> deleteExpiredOctavePlotArtifact(outDir, artifact, nowMs) }
        ?: 0
}.getOrDefault(0)

/** Immediate counterpart for failed Binder delivery; it observes the same path boundary. */
internal fun deleteOctavePlotArtifact(outDir: File, artifact: File): Boolean =
    safeOctavePlotArtifact(outDir, artifact)?.delete() ?: false

private fun safeOctavePlotArtifact(outDir: File, artifact: File): File? = runCatching {
    val canonicalOutDir = outDir.canonicalFile
    val canonicalArtifact = artifact.canonicalFile
    canonicalArtifact.takeIf {
        it.isFile &&
            it.parentFile == canonicalOutDir &&
            it.name.startsWith("plot_") &&
            it.name.endsWith(".json")
    }
}.getOrNull()

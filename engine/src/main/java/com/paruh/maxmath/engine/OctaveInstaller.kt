package com.paruh.maxmath.engine

import android.annotation.SuppressLint
import android.content.Context
import android.os.Build
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import java.security.MessageDigest
import java.nio.file.Files
import java.util.UUID

/**
 * Installs the immutable Octave asset runtime transactionally.
 *
 * User-owned work and home directories live beside, never inside, the replaceable runtime.
 * A new runtime is fully extracted and verified in staging before an atomic directory swap.
 */
object OctaveInstaller {

    data class OctaveInstallInfo(
        val execPath: String,
        val libDir: String,
        val octaveHome: String,
        val bridgeDir: String,
        val workDir: String,
        val homeDir: String,
        val tmpDir: String,
        val outDir: String,
        val version: String,
        val runtimeId: String,
    )

    enum class InstallStage { ABI, MANIFEST, INSTALL, INTEGRITY, NATIVE }

    sealed interface InstallResult {
        data class Success(val info: OctaveInstallInfo) : InstallResult
        data class Failure(
            val message: String,
            val details: String? = null,
            val stage: InstallStage = InstallStage.INSTALL,
        ) : InstallResult
    }

    // This is only an early diagnostic. Transactional copying still detects ENOSPC,
    // returns a structured failure and restores the previous runtime.
    @SuppressLint("UsableSpace")
    fun install(context: Context): InstallResult {
        if (Build.SUPPORTED_ABIS.none { it == OctaveRuntimeManifest.SUPPORTED_ABI }) {
            return InstallResult.Failure(
                message = "不支持的 ABI：${Build.SUPPORTED_ABIS.joinToString()}",
                stage = InstallStage.ABI,
            )
        }

        val manifestJson = try {
            context.assets.open(MANIFEST_ASSET).bufferedReader().use { it.readText() }
        } catch (e: Exception) {
            return InstallResult.Failure(
                message = "Octave 运行时清单未打包",
                details = e.describe(),
                stage = InstallStage.MANIFEST,
            )
        }
        val manifest = try {
            OctaveRuntimeManifest.parse(manifestJson)
        } catch (e: Exception) {
            return InstallResult.Failure(
                message = "Octave 运行时清单无效",
                details = e.describe(),
                stage = InstallStage.MANIFEST,
            )
        }

        val root = File(context.filesDir, ROOT_DIR)
        val runtime = File(root, RUNTIME_DIR)
        val work = File(root, WORK_DIR)
        val home = File(root, HOME_DIR)
        val tmp = File(root, TMP_DIR)
        val out = File(root, OUT_DIR)
        try {
            listOf(root, work, home, tmp, out, File(work, "scripts")).forEach { dir ->
                if (!dir.isDirectory && !dir.mkdirs()) {
                    throw IOException("无法创建目录：${dir.absolutePath}")
                }
            }
            recoverInterruptedInstall(root, runtime)
            val current = isCurrentRuntime(runtime, manifest)
            if (!current) {
                val requiredBytes = manifest.totalBytes + INSTALL_SPACE_MARGIN_BYTES
                val usableBytes = root.usableSpace
                if (usableBytes > 0L && usableBytes < requiredBytes) {
                    throw RuntimeInstallException(
                        InstallStage.INSTALL,
                        "存储空间不足，无法安装 Octave 运行时",
                        IOException("required=$requiredBytes usable=$usableBytes"),
                    )
                }
                replaceRuntime(context, root, runtime, manifest, manifestJson)
            } else {
                removeLegacyImmutableRuntime(root)
            }
        } catch (e: RuntimeInstallException) {
            return InstallResult.Failure(e.userMessage, e.describe(), e.stage)
        } catch (e: Exception) {
            return InstallResult.Failure(
                message = if (e.isNoSpaceFailure()) {
                    "存储空间不足，无法安装 Octave 运行时"
                } else {
                    "Octave 运行时安装失败"
                },
                details = e.describe(),
                stage = InstallStage.INSTALL,
            )
        }

        val nativeLibDir: File
        val exec: File
        try {
            nativeLibDir = context.applicationInfo.nativeLibraryDir
                ?.takeIf { it.isNotBlank() }
                ?.let(::File)
                ?: return InstallResult.Failure(
                    "nativeLibraryDir 不可用",
                    stage = InstallStage.NATIVE,
                )
            validateNativeRuntime(nativeLibDir, manifest)?.let { return it }
            exec = File(nativeLibDir, EXECUTABLE)
            if (!exec.canExecute()) exec.setExecutable(true, false)
            if (!exec.canExecute()) {
                return InstallResult.Failure(
                    "Octave 可执行文件无执行权限：${exec.absolutePath}",
                    stage = InstallStage.NATIVE,
                )
            }
        } catch (e: Exception) {
            return InstallResult.Failure(
                message = "Octave 原生运行时校验失败",
                details = e.describe(),
                stage = InstallStage.NATIVE,
            )
        }

        return InstallResult.Success(
            OctaveInstallInfo(
                execPath = exec.absolutePath,
                libDir = nativeLibDir.absolutePath,
                octaveHome = File(runtime, "usr").absolutePath,
                bridgeDir = File(runtime, "maxmath").absolutePath,
                workDir = work.absolutePath,
                homeDir = home.absolutePath,
                tmpDir = tmp.absolutePath,
                outDir = out.absolutePath,
                version = manifest.octaveVersion,
                runtimeId = manifest.runtimeId,
            ),
        )
    }

    private fun replaceRuntime(
        context: Context,
        root: File,
        runtime: File,
        manifest: OctaveRuntimeManifest,
        manifestJson: String,
    ) {
        val staging = File(root, ".$RUNTIME_DIR-staging-${UUID.randomUUID()}")
        val previous = File(root, ".$RUNTIME_DIR-previous")
        ensureChild(root, staging)
        ensureChild(root, previous)
        if (staging.exists() && !staging.deleteRecursively()) {
            throw RuntimeInstallException(InstallStage.INSTALL, "无法清理 Octave 安装暂存目录")
        }
        if (!staging.mkdirs()) {
            throw RuntimeInstallException(InstallStage.INSTALL, "无法创建 Octave 安装暂存目录")
        }

        try {
            extractAssets(context, ASSET_ROOT, staging)
            val extractedManifest = File(staging, MANIFEST_NAME)
            if (!extractedManifest.isFile) {
                throw RuntimeInstallException(InstallStage.INTEGRITY, "Octave 运行时清单解压后缺失")
            }
            val staged = runCatching { OctaveRuntimeManifest.parse(extractedManifest.readText()) }
                .getOrElse {
                    throw RuntimeInstallException(
                        InstallStage.INTEGRITY,
                        "Octave 运行时清单解压后损坏",
                        it,
                    )
                }
            if (staged.runtimeId != manifest.runtimeId || extractedManifest.readText() != manifestJson) {
                throw RuntimeInstallException(InstallStage.INTEGRITY, "Octave 运行时清单不一致")
            }
            verifyStagedRuntime(staging, manifest)

            if (previous.exists() && !previous.deleteRecursively()) {
                throw RuntimeInstallException(InstallStage.INSTALL, "无法清理上一次 Octave 运行时备份")
            }
            val hadRuntime = runtime.exists()
            if (hadRuntime && !runtime.renameTo(previous)) {
                throw RuntimeInstallException(InstallStage.INSTALL, "无法备份当前 Octave 运行时")
            }
            if (!staging.renameTo(runtime)) {
                val rolledBack = !hadRuntime || previous.renameTo(runtime)
                throw RuntimeInstallException(
                    InstallStage.INSTALL,
                    if (rolledBack) "无法启用新的 Octave 运行时，已回滚" else "无法启用新的 Octave 运行时，且回滚失败",
                )
            }
            if (previous.exists() && !previous.deleteRecursively()) {
                // The active runtime is already valid. A stale private backup is harmless and
                // will be retried on the next install, so do not roll back a successful switch.
            }
            removeLegacyImmutableRuntime(root)
        } finally {
            if (staging.exists()) staging.deleteRecursively()
        }
    }

    /** Restores the last verified runtime after a crash in either rename window. */
    private fun recoverInterruptedInstall(root: File, runtime: File) {
        root.listFiles()
            ?.filter { it.name.startsWith(".$RUNTIME_DIR-staging-") }
            ?.forEach { orphan ->
                ensureChild(root, orphan)
                if (Files.isSymbolicLink(orphan.toPath()) || orphan.parentFile?.canonicalFile != root.canonicalFile) {
                    throw RuntimeInstallException(
                        InstallStage.INSTALL,
                        "Octave 安装暂存路径不安全",
                    )
                }
                if (!orphan.deleteRecursively()) {
                    throw RuntimeInstallException(
                        InstallStage.INSTALL,
                        "无法清理中断的 Octave 安装暂存目录",
                    )
                }
            }

        val previous = File(root, ".$RUNTIME_DIR-previous")
        val invalid = File(root, ".$RUNTIME_DIR-invalid")
        ensureChild(root, previous)
        ensureChild(root, invalid)
        if (!runtime.exists()) {
            if (isSelfConsistentRuntime(previous)) {
                if (!previous.renameTo(runtime)) {
                    throw RuntimeInstallException(
                        InstallStage.INSTALL,
                        "无法恢复上一次可用的 Octave 运行时",
                    )
                }
                if (invalid.exists() && !invalid.deleteRecursively()) {
                    throw RuntimeInstallException(InstallStage.INSTALL, "无法清理损坏的 Octave 运行时备份")
                }
            }
            return
        }

        if (isSelfConsistentRuntime(runtime)) {
            if (previous.exists() && !previous.deleteRecursively()) {
                // The active runtime is verified. A private stale backup is harmless and can be
                // retried during a future upgrade; it must not block startup.
            }
            if (invalid.exists() && !invalid.deleteRecursively()) {
                // Same policy for a quarantined invalid generation.
            }
            return
        }
        if (!isSelfConsistentRuntime(previous)) return

        if (invalid.exists() && !invalid.deleteRecursively()) {
            throw RuntimeInstallException(InstallStage.INSTALL, "无法清理损坏的 Octave 运行时")
        }
        if (!runtime.renameTo(invalid)) {
            throw RuntimeInstallException(InstallStage.INSTALL, "无法隔离损坏的 Octave 运行时")
        }
        if (!previous.renameTo(runtime)) {
            invalid.renameTo(runtime)
            throw RuntimeInstallException(InstallStage.INSTALL, "无法回滚到上一次 Octave 运行时")
        }
        invalid.deleteRecursively()
    }

    private fun isSelfConsistentRuntime(runtime: File): Boolean {
        if (!runtime.isDirectory) return false
        val manifest = runCatching {
            OctaveRuntimeManifest.parse(File(runtime, MANIFEST_NAME).readText())
        }.getOrNull() ?: return false
        return isCurrentRuntime(runtime, manifest)
    }

    private fun isCurrentRuntime(runtime: File, expected: OctaveRuntimeManifest): Boolean {
        if (!runtime.isDirectory) return false
        val installedManifest = File(runtime, MANIFEST_NAME)
        val installed = runCatching {
            OctaveRuntimeManifest.parse(installedManifest.readText())
        }.getOrNull() ?: return false
        if (installed != expected) return false
        val actual = runtime.walkTopDown()
            .filter { it.isFile }
            .map { it.relativeTo(runtime).invariantSeparatorsPath }
            .filter { it != MANIFEST_NAME }
            .toSet()
        if (actual != expected.files.mapTo(HashSet()) { it.path }) return false
        return expected.files.all { record ->
            val file = resolveRuntimeFile(runtime, record.path)
            file.isFile && file.length() == record.size && sha256(file) == record.sha256
        }
    }

    private fun verifyStagedRuntime(staging: File, manifest: OctaveRuntimeManifest) {
        val expected = manifest.files.associateBy { it.path }
        val actual = staging.walkTopDown()
            .filter { it.isFile }
            .map { it.relativeTo(staging).invariantSeparatorsPath }
            .filter { it != MANIFEST_NAME }
            .toSet()
        if (actual != expected.keys) {
            val missing = (expected.keys - actual).take(8)
            val extra = (actual - expected.keys).take(8)
            throw RuntimeInstallException(
                InstallStage.INTEGRITY,
                "Octave 运行时文件集合不完整",
                IllegalStateException("missing=$missing extra=$extra"),
            )
        }
        expected.values.forEach { record ->
            val file = resolveRuntimeFile(staging, record.path)
            if (!file.isFile || file.length() != record.size) {
                throw RuntimeInstallException(
                    InstallStage.INTEGRITY,
                    "Octave 运行时文件损坏：${record.path}",
                )
            }
            if (sha256(file) != record.sha256) {
                throw RuntimeInstallException(
                    InstallStage.INTEGRITY,
                    "Octave 运行时校验失败：${record.path}",
                )
            }
        }
        if (!File(staging, "usr/share/octave/${manifest.octaveVersion}").isDirectory ||
            !File(staging, "maxmath/maxmath_init.m").isFile
        ) {
            throw RuntimeInstallException(InstallStage.INTEGRITY, "Octave 核心运行数据缺失")
        }
    }

    private fun validateNativeRuntime(
        nativeLibDir: File,
        manifest: OctaveRuntimeManifest,
    ): InstallResult.Failure? {
        REQUIRED_NATIVE_FILES.forEach { name ->
            val file = File(nativeLibDir, name)
            if (!file.isFile) {
                return InstallResult.Failure(
                    message = "Octave 原生文件未打包：$name",
                    details = file.absolutePath,
                    stage = InstallStage.NATIVE,
                )
            }
        }
        manifest.jniFiles.forEach { record ->
            val file = resolveRuntimeFile(nativeLibDir, record.path)
            if (!file.isFile || file.length() != record.size || sha256(file) != record.sha256) {
                return InstallResult.Failure(
                    message = "Octave 原生运行时与清单不一致：${record.path}",
                    details = buildString {
                        append("expectedSize=").append(record.size)
                        append(" actualSize=").append(file.takeIf { it.exists() }?.length())
                        if (file.isFile && file.length() == record.size) {
                            append(" expectedSha256=").append(record.sha256)
                            append(" actualSha256=").append(sha256(file))
                        }
                    },
                    stage = InstallStage.NATIVE,
                )
            }
        }
        return null
    }

    private fun extractAssets(context: Context, path: String, target: File) {
        val list = try {
            context.assets.list(path)
        } catch (_: IOException) {
            null
        }
        if (list == null) {
            copyAssetFile(context, path, target)
            return
        }
        if (list.isEmpty()) {
            try {
                copyAssetFile(context, path, target)
                return
            } catch (_: FileNotFoundException) {
                if (!target.isDirectory && !target.mkdirs()) {
                    throw IOException("无法创建资产目录：${target.absolutePath}")
                }
                return
            }
        }
        if (!target.isDirectory && !target.mkdirs()) {
            throw IOException("无法创建资产目录：${target.absolutePath}")
        }
        list.forEach { name -> extractAssets(context, "$path/$name", File(target, name)) }
    }

    private fun copyAssetFile(context: Context, path: String, target: File) {
        target.parentFile?.let { parent ->
            if (!parent.isDirectory && !parent.mkdirs()) {
                throw IOException("无法创建资产父目录：${parent.absolutePath}")
            }
        }
        context.assets.open(path).use { input ->
            target.outputStream().use { output -> input.copyTo(output) }
        }
    }

    private fun removeLegacyImmutableRuntime(root: File) {
        listOf("usr", "maxmath").forEach { name ->
            val legacy = File(root, name)
            ensureChild(root, legacy)
            if (legacy.exists()) legacy.deleteRecursively()
        }
        File(root, "octave_version").delete()
    }

    private fun resolveRuntimeFile(root: File, relativePath: String): File {
        val safe = OctaveRuntimeManifest.normalizeRelativePath(relativePath)
        val file = File(root, safe.replace('/', File.separatorChar))
        ensureChild(root, file)
        return file
    }

    private fun ensureChild(root: File, target: File) {
        val rootPath = root.canonicalFile.toPath()
        val targetPath = target.canonicalFile.toPath()
        require(targetPath.startsWith(rootPath) && targetPath != rootPath) {
            "Unsafe Octave runtime path: $target"
        }
    }

    private fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().buffered().use { input ->
            val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                if (count > 0) digest.update(buffer, 0, count)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    private class RuntimeInstallException(
        val stage: InstallStage,
        val userMessage: String,
        cause: Throwable? = null,
    ) : IOException(userMessage, cause)

    private fun Throwable.describe(): String = buildString {
        append(javaClass.simpleName)
        message?.takeIf { it.isNotBlank() }?.let { append(": ").append(it) }
        cause?.message?.takeIf { it.isNotBlank() }?.let { append("; cause=").append(it) }
    }.take(MAX_DETAIL_CHARS)

    private fun Throwable.isNoSpaceFailure(): Boolean = generateSequence(this) { it.cause }
        .mapNotNull { error -> error.message }
        .any { message ->
            message.contains("ENOSPC", ignoreCase = true) ||
                message.contains("No space left", ignoreCase = true) ||
                message.contains("空间不足")
        }

    private const val ROOT_DIR = "octave"
    private const val RUNTIME_DIR = "runtime"
    private const val WORK_DIR = "work"
    private const val HOME_DIR = "home"
    private const val TMP_DIR = "tmp"
    private const val OUT_DIR = "out"
    private const val ASSET_ROOT = "octave"
    private const val MANIFEST_NAME = "runtime-manifest.json"
    private const val MANIFEST_ASSET = "$ASSET_ROOT/$MANIFEST_NAME"
    private const val EXECUTABLE = "liboctavebin.so"
    private const val MAX_DETAIL_CHARS = 16 * 1024
    private const val INSTALL_SPACE_MARGIN_BYTES = 32L * 1024L * 1024L
    private val REQUIRED_NATIVE_FILES = listOf(
        EXECUTABLE,
        "liboctave.so",
        "liboctinterp.so",
        "liboctmex.so",
        "libc++_shared.so",
    )
}

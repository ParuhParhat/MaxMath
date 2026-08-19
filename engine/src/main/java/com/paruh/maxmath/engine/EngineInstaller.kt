package com.paruh.maxmath.engine

import android.annotation.SuppressLint
import android.content.Context
import android.os.Build
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.security.MessageDigest
import java.util.UUID
import java.util.zip.ZipInputStream

/** Transactional installer for the immutable Maxima/ECL runtime archive. */
object EngineInstaller {

    enum class InstallStage { ABI, MANIFEST, INSTALL, INTEGRITY, NATIVE }

    sealed interface InstallResult {
        data class Success(
            val maximaPath: String,
            val runtimeDir: String,
            val workDir: String,
            val userDir: String,
            val initLispPath: String,
            val libDir: String,
            val eclDataDir: String,
            val runtimeId: String,
        ) : InstallResult

        data class Failure(
            val message: String,
            val details: String? = null,
            val stage: InstallStage = InstallStage.INSTALL,
        ) : InstallResult
    }

    @SuppressLint("UsableSpace")
    fun install(context: Context): InstallResult {
        if (Build.SUPPORTED_ABIS.none { it == EngineRuntimeManifest.SUPPORTED_ABI }) {
            return InstallResult.Failure(
                "不支持的 ABI：${Build.SUPPORTED_ABIS.joinToString()}",
                stage = InstallStage.ABI,
            )
        }
        val manifestJson = try {
            context.assets.open(MANIFEST_ASSET).bufferedReader().use { it.readText() }
        } catch (error: Exception) {
            return InstallResult.Failure(
                "Maxima 运行时清单未打包",
                error.describe(),
                InstallStage.MANIFEST,
            )
        }
        val manifest = try {
            EngineRuntimeManifest.parse(manifestJson)
        } catch (error: Exception) {
            return InstallResult.Failure(
                "Maxima 运行时清单无效",
                error.describe(),
                InstallStage.MANIFEST,
            )
        }

        val root = File(context.filesDir, ROOT_DIR)
        val runtime = File(root, RUNTIME_DIR)
        val work = File(root, WORK_DIR)
        val user = File(root, USER_DIR)
        val tmp = File(work, TMP_DIR)
        val out = File(work, OUT_DIR)
        try {
            listOf(root, work, user, tmp, out).forEach(::ensureDirectory)
            recoverInterruptedInstall(root, runtime)
            if (!isCurrentRuntime(runtime, manifest)) {
                val required = manifest.totalBytes + INSTALL_SPACE_MARGIN_BYTES
                val usable = root.usableSpace
                if (usable > 0L && usable < required) {
                    throw RuntimeInstallException(
                        InstallStage.INSTALL,
                        "存储空间不足，无法安装 Maxima 运行时",
                        IOException("required=$required usable=$usable"),
                    )
                }
                replaceRuntime(context, root, runtime, work, manifest, manifestJson)
            }
            removeLegacyRuntime(root)
        } catch (error: RuntimeInstallException) {
            return InstallResult.Failure(error.userMessage, error.describe(), error.stage)
        } catch (error: Exception) {
            return InstallResult.Failure(
                if (error.isNoSpaceFailure()) {
                    "存储空间不足，无法安装 Maxima 运行时"
                } else {
                    "Maxima 运行时安装失败"
                },
                error.describe(),
                InstallStage.INSTALL,
            )
        }

        val nativeLibDir = context.applicationInfo.nativeLibraryDir
            ?.takeIf(String::isNotBlank)
            ?.let(::File)
            ?: return InstallResult.Failure("nativeLibraryDir 不可用", stage = InstallStage.NATIVE)
        validateNativeRuntime(nativeLibDir, manifest)?.let { return it }
        val maxima = File(nativeLibDir, EXECUTABLE)
        if (!maxima.canExecute()) maxima.setExecutable(true, false)
        if (!maxima.canExecute()) {
            return InstallResult.Failure(
                "Maxima 引擎二进制无执行权限：${maxima.absolutePath}",
                stage = InstallStage.NATIVE,
            )
        }
        val eclDir = findEclDataDir(runtime)
        if (eclDir.isBlank() || !File(eclDir, "sb-bsd-sockets.fas").isFile) {
            return InstallResult.Failure(
                "ECL 运行文件未找到",
                eclDir,
                InstallStage.INTEGRITY,
            )
        }
        val init = try {
            writeInitLisp(runtime, work, user)
        } catch (error: Exception) {
            return InstallResult.Failure(
                "Maxima 初始化文件生成失败",
                error.describe(),
                InstallStage.INSTALL,
            )
        }
        return InstallResult.Success(
            maximaPath = maxima.absolutePath,
            runtimeDir = runtime.absolutePath,
            workDir = work.absolutePath,
            userDir = user.absolutePath,
            initLispPath = init.absolutePath,
            libDir = nativeLibDir.absolutePath,
            eclDataDir = eclDir,
            runtimeId = manifest.runtimeId,
        )
    }

    private fun replaceRuntime(
        context: Context,
        root: File,
        runtime: File,
        work: File,
        manifest: EngineRuntimeManifest,
        manifestJson: String,
    ) {
        val staging = File(root, ".$RUNTIME_DIR-staging-${UUID.randomUUID()}")
        val previous = File(root, ".$RUNTIME_DIR-previous")
        val archive = File(work, ".${manifest.runtimeId.removePrefix("sha256:")}.zip.tmp")
        listOf(staging, previous, archive).forEach { ensureChild(root, it) }
        if (staging.exists() && !staging.deleteRecursively()) {
            throw RuntimeInstallException(InstallStage.INSTALL, "无法清理 Maxima 安装暂存目录")
        }
        ensureDirectory(staging)
        try {
            copyAsset(context, "$ASSET_ROOT/${manifest.archive.path}", archive)
            if (archive.length() != manifest.archive.size || sha256(archive) != manifest.archive.sha256) {
                throw RuntimeInstallException(InstallStage.INTEGRITY, "Maxima 运行时归档校验失败")
            }
            extractArchive(archive, staging, manifest)
            File(staging, MANIFEST_NAME).writeText(manifestJson)
            verifyRuntime(staging, manifest)

            if (previous.exists() && !previous.deleteRecursively()) {
                throw RuntimeInstallException(InstallStage.INSTALL, "无法清理上一次 Maxima 运行时备份")
            }
            val hadRuntime = runtime.exists()
            if (hadRuntime && !runtime.renameTo(previous)) {
                throw RuntimeInstallException(InstallStage.INSTALL, "无法备份当前 Maxima 运行时")
            }
            if (!staging.renameTo(runtime)) {
                val rolledBack = !hadRuntime || previous.renameTo(runtime)
                throw RuntimeInstallException(
                    InstallStage.INSTALL,
                    if (rolledBack) {
                        "无法启用新的 Maxima 运行时，已回滚"
                    } else {
                        "无法启用新的 Maxima 运行时，且回滚失败"
                    },
                )
            }
            if (previous.exists()) previous.deleteRecursively()
        } finally {
            archive.delete()
            if (staging.exists()) staging.deleteRecursively()
        }
    }

    private fun extractArchive(
        archive: File,
        staging: File,
        manifest: EngineRuntimeManifest,
    ) {
        val expected = manifest.files.associateBy { it.path }
        val extracted = HashSet<String>(expected.size)
        ZipInputStream(archive.inputStream().buffered()).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                val path = EngineRuntimeManifest.normalizeRelativePath(entry.name)
                val target = resolveRuntimeFile(staging, path)
                if (entry.isDirectory) {
                    ensureDirectory(target)
                    zip.closeEntry()
                    continue
                }
                val record = expected[path]
                    ?: throw RuntimeInstallException(
                        InstallStage.INTEGRITY,
                        "Maxima 运行时归档包含未知文件：$path",
                    )
                if (!extracted.add(path)) {
                    throw RuntimeInstallException(
                        InstallStage.INTEGRITY,
                        "Maxima 运行时归档包含重复文件：$path",
                    )
                }
                target.parentFile?.let(::ensureDirectory)
                target.outputStream().use { output ->
                    val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                    var written = 0L
                    while (true) {
                        val count = zip.read(buffer)
                        if (count < 0) break
                        written += count
                        if (written > record.size) {
                            throw RuntimeInstallException(
                                InstallStage.INTEGRITY,
                                "Maxima 运行时归档文件超出清单大小：$path",
                            )
                        }
                        output.write(buffer, 0, count)
                    }
                }
                zip.closeEntry()
            }
        }
        if (extracted != expected.keys) {
            throw RuntimeInstallException(
                InstallStage.INTEGRITY,
                "Maxima 运行时文件集合不完整",
                IllegalStateException("missing=${(expected.keys - extracted).take(8)}"),
            )
        }
    }

    private fun recoverInterruptedInstall(root: File, runtime: File) {
        root.listFiles()
            ?.filter { it.name.startsWith(".$RUNTIME_DIR-staging-") }
            ?.forEach { orphan ->
                ensureChild(root, orphan)
                if (Files.isSymbolicLink(orphan.toPath()) ||
                    orphan.parentFile?.canonicalFile != root.canonicalFile ||
                    !orphan.deleteRecursively()
                ) {
                    throw RuntimeInstallException(
                        InstallStage.INSTALL,
                        "无法安全清理中断的 Maxima 安装暂存目录",
                    )
                }
            }
        val previous = File(root, ".$RUNTIME_DIR-previous")
        ensureChild(root, previous)
        if (!runtime.exists() && isSelfConsistentRuntime(previous)) {
            if (!previous.renameTo(runtime)) {
                throw RuntimeInstallException(InstallStage.INSTALL, "无法恢复上一次 Maxima 运行时")
            }
            return
        }
        if (isSelfConsistentRuntime(runtime) && previous.exists()) previous.deleteRecursively()
    }

    private fun isSelfConsistentRuntime(runtime: File): Boolean {
        val manifest = runCatching {
            EngineRuntimeManifest.parse(File(runtime, MANIFEST_NAME).readText())
        }.getOrNull() ?: return false
        return isCurrentRuntime(runtime, manifest)
    }

    private fun isCurrentRuntime(runtime: File, expected: EngineRuntimeManifest): Boolean {
        if (!runtime.isDirectory) return false
        val installed = runCatching {
            EngineRuntimeManifest.parse(File(runtime, MANIFEST_NAME).readText())
        }.getOrNull() ?: return false
        if (installed != expected) return false
        return runCatching {
            verifyRuntime(runtime, expected)
            true
        }.getOrDefault(false)
    }

    private fun verifyRuntime(runtime: File, manifest: EngineRuntimeManifest) {
        val expected = manifest.files.associateBy { it.path }
        val actual = runtime.walkTopDown()
            .filter(File::isFile)
            .map { it.relativeTo(runtime).invariantSeparatorsPath }
            .filter { it != MANIFEST_NAME }
            .toSet()
        if (actual != expected.keys) {
            throw RuntimeInstallException(
                InstallStage.INTEGRITY,
                "Maxima 运行时文件集合不完整",
                IllegalStateException(
                    "missing=${(expected.keys - actual).take(8)} extra=${(actual - expected.keys).take(8)}",
                ),
            )
        }
        expected.values.forEach { record ->
            val file = resolveRuntimeFile(runtime, record.path)
            if (!file.isFile || file.length() != record.size || sha256(file) != record.sha256) {
                throw RuntimeInstallException(
                    InstallStage.INTEGRITY,
                    "Maxima 运行时文件损坏：${record.path}",
                )
            }
        }
    }

    private fun validateNativeRuntime(
        nativeLibDir: File,
        manifest: EngineRuntimeManifest,
    ): InstallResult.Failure? {
        manifest.jniFiles.forEach { record ->
            val file = resolveRuntimeFile(nativeLibDir, record.path)
            if (!file.isFile || file.length() != record.size || sha256(file) != record.sha256) {
                return InstallResult.Failure(
                    "Maxima 原生运行时与清单不一致：${record.path}",
                    "expectedSize=${record.size} actualSize=${file.takeIf(File::exists)?.length()}",
                    InstallStage.NATIVE,
                )
            }
        }
        return null
    }

    internal fun findEclDataDir(runtime: File): String = File(runtime, "lib")
        .listFiles { file -> file.isDirectory && file.name.startsWith("ecl-") }
        ?.maxByOrNull(File::getName)
        ?.absolutePath
        .orEmpty()

    internal fun writeInitLisp(runtime: File, work: File, user: File): File {
        val template = File(runtime, INIT_TEMPLATE)
        require(template.isFile) { "Missing $INIT_TEMPLATE" }
        val tmp = File(work, TMP_DIR).also(::ensureDirectory)
        val content = template.readText()
            .replace("__MAXIMA_DIR__", runtime.absolutePath)
            .replace("__TEMP_DIR__", tmp.absolutePath)
            .replace("__USER_DIR__", user.absolutePath)
        return File(work, "init.lisp").apply { writeText(content) }
    }

    private fun removeLegacyRuntime(root: File) {
        listOf("bin", "lib", "share", "tmp", "out").forEach { name ->
            val legacy = File(root, name)
            ensureChild(root, legacy)
            if (legacy.exists()) legacy.deleteRecursively()
        }
        listOf("init.lisp", INIT_TEMPLATE, "engine_version").forEach { name ->
            File(root, name).delete()
        }
    }

    private fun copyAsset(context: Context, path: String, target: File) {
        target.parentFile?.let(::ensureDirectory)
        context.assets.open(path).use { input ->
            target.outputStream().use { output -> input.copyTo(output) }
        }
    }

    private fun resolveRuntimeFile(root: File, relativePath: String): File {
        val safe = EngineRuntimeManifest.normalizeRelativePath(relativePath)
        val file = File(root, safe.replace('/', File.separatorChar))
        ensureChild(root, file)
        return file
    }

    private fun ensureDirectory(directory: File) {
        if (!directory.isDirectory && !directory.mkdirs()) {
            throw IOException("无法创建目录：${directory.absolutePath}")
        }
    }

    private fun ensureChild(root: File, target: File) {
        val rootPath = root.canonicalFile.toPath()
        val targetPath = target.canonicalFile.toPath()
        require(targetPath.startsWith(rootPath) && targetPath != rootPath) {
            "Unsafe Maxima runtime path: $target"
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
        message?.takeIf(String::isNotBlank)?.let { append(": ").append(it) }
        cause?.message?.takeIf(String::isNotBlank)?.let { append("; cause=").append(it) }
    }.take(MAX_DETAILS)

    private fun Throwable.isNoSpaceFailure(): Boolean = generateSequence(this) { it.cause }
        .mapNotNull { it.message }
        .any { message ->
            message.contains("ENOSPC", true) ||
                message.contains("No space left", true) ||
                message.contains("空间不足")
        }

    private const val ROOT_DIR = "engine"
    private const val RUNTIME_DIR = "runtime"
    private const val WORK_DIR = "work"
    private const val USER_DIR = "user"
    private const val TMP_DIR = "tmp"
    private const val OUT_DIR = "out"
    private const val ASSET_ROOT = "engine"
    private const val MANIFEST_NAME = "runtime-manifest.json"
    private const val MANIFEST_ASSET = "$ASSET_ROOT/$MANIFEST_NAME"
    private const val INIT_TEMPLATE = "init.lisp.template"
    private const val EXECUTABLE = "libmaxima.so"
    private const val MAX_DETAILS = 16 * 1024
    private const val INSTALL_SPACE_MARGIN_BYTES = 16L * 1024L * 1024L
}

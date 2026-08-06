package com.paruh.maxmath.engine

import android.content.Context
import android.os.Build
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException

/**
 * 引擎安装：把 assets/engine 解压到应用私有目录、选择 ABI 对应的 Maxima
 * 二进制并生成 init.lisp。负责安装相关的全部文件操作，避免 MaximaEngine
 * 同时承担安装、执行与绘图多个职责。
 */
object EngineInstaller {

    sealed interface InstallResult {
        data class Success(
            val maximaPath: String,
            val workDir: String,
            val initLispPath: String,
            /** libecl.so 所在目录（优先 nativeLibraryDir，回退 assets 解压目录）。 */
            val libDir: String,
            /** ECL 运行文件目录（.fas/encodings），传给子进程设置 ECLDIR。 */
            val eclDataDir: String,
        ) : InstallResult

        data class Failure(val message: String) : InstallResult
    }

    fun install(context: Context): InstallResult {
        val dir = File(context.filesDir, "engine").apply { mkdirs() }
        val hasEngine = File(dir, "share/maxima").isDirectory || File(dir, MAXIMA_DATA_DIR).isDirectory
        val marker = File(dir, ENGINE_MARKER)
        val currentVersion = if (marker.exists()) marker.readText() else ""
        if (!hasEngine || currentVersion != ENGINE_VERSION || !File(dir, INIT_TEMPLATE).exists()) {
            extractAssets(context, dir)
            // 升级自旧版 MoA 引擎时清理 32 位二进制与旧 share 树，避免回退选择。
            File(dir, "maxima.pie").delete()
            File(dir, "maxima.x86.pie").delete()
            File(dir, MAXIMA_DATA_DIR).deleteRecursively()
            marker.writeText(ENGINE_VERSION)
        }
        File(dir, "tmp").mkdirs()
        File(dir, "user").mkdirs()

        val abi = Build.SUPPORTED_ABIS.firstOrNull { it in SUPPORTED_ABIS }
            ?: return InstallResult.Failure("不支持的 ABI：${Build.SUPPORTED_ABIS.joinToString()}")
        val isArm = abi.startsWith("arm")
        // Android 10+ 禁止 execve filesDir 下的文件（W^X 策略），因此
        // 可执行文件必须放在 APK 的 nativeLibraryDir（jniLibs，安装时解压，
        // 带可执行 SELinux 标签）。assets 里的旧布局仅作回退。
        val nativeLibDir = context.applicationInfo.nativeLibraryDir
            ?.takeIf { it.isNotBlank() }
            ?.let { File(it) }
            ?: File(dir, "lib")
        val nativeMaxima = File(nativeLibDir, "libmaxima.so").takeIf { it.exists() }
            ?: File(nativeLibDir, "maxima").takeIf { it.exists() }
        if (
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q &&
            nativeMaxima != null &&
            !nativeMaxima.canExecute()
        ) {
            return InstallResult.Failure("引擎二进制无执行权限：${nativeMaxima.absolutePath}")
        }
        val maxima = nativeMaxima
            ?: findMaximaBinary(dir)
            ?: findMoABinary(dir, isArm)
            ?: File(dir, "bin/maxima")
        if (!maxima.exists()) {
            return InstallResult.Failure("Maxima 引擎二进制未打包（${maxima.absolutePath}）")
        }
        maxima.setExecutable(true, false)
        val libDir = if (File(nativeLibDir, "libecl.so").exists()) {
            nativeLibDir.absolutePath
        } else {
            File(dir, "lib").absolutePath
        }
        if (!File(libDir, "libecl.so").exists()) {
            return InstallResult.Failure("libecl.so 未找到（$libDir）")
        }
        val initLisp = writeInitLisp(dir)
        val eclDir = findEclDataDir(dir)
        if (eclDir.isBlank() || !File(eclDir, "sb-bsd-sockets.fas").exists()) {
            return InstallResult.Failure("ECL 运行文件未找到（$eclDir）")
        }
        return InstallResult.Success(
            maximaPath = maxima.absolutePath,
            workDir = dir.absolutePath,
            initLispPath = initLisp.absolutePath,
            libDir = libDir,
            eclDataDir = eclDir,
        )
    }

    /** ECL 运行文件目录（sb-bsd-sockets.fas 等），用于设置 ECLDIR。 */
    internal fun findEclDataDir(dir: File): String {
        val lib = File(dir, "lib")
        val versionDir = lib.listFiles { f -> f.isDirectory && f.name.startsWith("ecl-") }
            ?.maxByOrNull { it.name }
            ?: return ""
        return versionDir.absolutePath
    }

    internal fun writeInitLisp(dir: File): File {
        val template = File(dir, INIT_TEMPLATE)
        // 标准 prefix 布局：share/maxima/<ver> 位于引擎根目录下；
        // 旧 MoA 布局则指向版本目录。
        val maximaDir = if (File(dir, "share/maxima").isDirectory) {
            dir.absolutePath
        } else {
            File(dir, MAXIMA_DATA_DIR).absolutePath
        }
        val content = if (template.exists()) {
            template.readText()
                .replace("__MAXIMA_DIR__", maximaDir)
                .replace("__TEMP_DIR__", File(dir, "tmp").absolutePath)
                .replace("__USER_DIR__", File(dir, "user").absolutePath)
        } else {
            ""
        }
        val init = File(dir, "init.lisp")
        init.writeText(content)
        return init
    }

    private fun extractAssets(context: Context, target: File) {
        copyAssetDir(context, "engine", target)
    }

    private fun copyAssetDir(context: Context, path: String, target: File) {
        // 真机 AOSP：AssetManager.list() 对“文件路径”抛 FileNotFoundException
        // （OpenDir 返回 null），对目录返回子项；Robolectric 则对文件返回空数组。
        // 必须先按 list 是否抛异常区分文件/目录，否则真机解压会在第一个文件处
        // 中断，导致引擎数据不完整、每次计算都秒出错误。
        val list = try {
            context.assets.list(path)
        } catch (_: IOException) {
            null
        }
        if (list == null) {
            // list 抛异常 => 这是文件（AOSP 真机行为），直接复制。
            copyAssetFile(context, path, target)
            return
        }
        if (list.isEmpty()) {
            // 可能是空目录（AOSP），也可能是文件（Robolectric/部分实现）：
            // 先按文件 open()，失败则视为空目录。
            try {
                copyAssetFile(context, path, target)
                return
            } catch (_: FileNotFoundException) {
                target.mkdirs()
                return
            }
        }
        target.mkdirs()
        list.forEach { name ->
            copyAssetDir(context, "$path/$name", File(target, name))
        }
    }

    private fun copyAssetFile(context: Context, path: String, target: File) {
        target.parentFile?.mkdirs()
        context.assets.open(path).use { input ->
            target.writeBytes(input.readBytes())
        }
    }

    private fun findMaximaBinary(dir: File): File? {
        val images = File(dir, "lib/maxima")
        if (!images.isDirectory) return null
        images.listFiles()?.forEach { versionDir ->
            val candidate = File(versionDir, "binary-ecl/maxima")
            if (candidate.exists()) return candidate
        }
        return null
    }

    private fun findMoABinary(dir: File, isArm: Boolean): File? {
        val name = if (isArm) "maxima.pie" else "maxima.x86.pie"
        return File(dir, name).takeIf { it.exists() }
    }

    private const val MAXIMA_DATA_DIR = "maxima-5.41.0"
    private const val ENGINE_MARKER = "engine_version"
    private const val ENGINE_VERSION = "maxima-5.49.0-arm64-jnilib-autoconf-matplotlib-assetfix"
    private const val INIT_TEMPLATE = "init.lisp.template"
    private val SUPPORTED_ABIS = setOf("arm64-v8a", "armeabi-v7a", "armeabi", "x86_64", "x86")
}

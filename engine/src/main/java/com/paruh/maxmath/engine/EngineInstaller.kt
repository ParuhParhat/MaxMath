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
            /** libecl.so 所在目录，恒为 nativeLibraryDir。 */
            val libDir: String,
            /** ECL 运行文件目录（.fas/encodings），传给子进程设置 ECLDIR。 */
            val eclDataDir: String,
        ) : InstallResult

        data class Failure(val message: String) : InstallResult
    }

    fun install(context: Context): InstallResult {
        val dir = File(context.filesDir, "engine").apply { mkdirs() }
        val hasEngine = File(dir, "share/maxima").isDirectory
        val marker = File(dir, ENGINE_MARKER)
        val currentVersion = if (marker.exists()) marker.readText() else ""
        if (!hasEngine || currentVersion != ENGINE_VERSION || !File(dir, INIT_TEMPLATE).exists()) {
            // 整目录重建而不是覆盖解压：解压只会新增/改写文件，旧版本里
            // 已不再打包的内容（MoA 的 maxima.pie/additions、与 jniLibs 重复
            // 的 binary-ecl 与 libecl.so）会永久留在 filesDir 里白占空间。
            dir.deleteRecursively()
            dir.mkdirs()
            extractAssets(context, dir)
            marker.writeText(ENGINE_VERSION)
        }
        File(dir, "tmp").mkdirs()
        File(dir, "user").mkdirs()

        Build.SUPPORTED_ABIS.firstOrNull { it in SUPPORTED_ABIS }
            ?: return InstallResult.Failure("不支持的 ABI：${Build.SUPPORTED_ABIS.joinToString()}")
        // Android 10+ 禁止 execve filesDir 下的文件（W^X 策略），因此可执行
        // 文件只能来自 APK 的 nativeLibraryDir（jniLibs，安装时解压，带可执行
        // SELinux 标签）。assets 里再放一份既执行不了，又要多占一倍空间，
        // 所以这里不再保留 assets 回退路径——找不到就是打包错误。
        val nativeLibDir = context.applicationInfo.nativeLibraryDir
            ?.takeIf { it.isNotBlank() }
            ?.let { File(it) }
            ?: return InstallResult.Failure("nativeLibraryDir 不可用，引擎二进制无处可执行")
        val maxima = File(nativeLibDir, "libmaxima.so").takeIf { it.exists() }
            ?: File(nativeLibDir, "maxima").takeIf { it.exists() }
            ?: return InstallResult.Failure(
                "Maxima 引擎二进制未打包（${File(nativeLibDir, "libmaxima.so").absolutePath}）",
            )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && !maxima.canExecute()) {
            return InstallResult.Failure("引擎二进制无执行权限：${maxima.absolutePath}")
        }
        maxima.setExecutable(true, false)
        val libDir = nativeLibDir.absolutePath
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
        // 标准 autoconf prefix 布局：share/maxima/<ver> 就在引擎根目录下。
        val maximaDir = dir.absolutePath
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
        // 流式拷贝：readBytes() 会把整个文件读进内存，share 树里有若干 MB
        // 级条目，逐个全量装载会在首次安装时造成明显的内存尖峰。
        context.assets.open(path).use { input ->
            target.outputStream().use { output -> input.copyTo(output) }
        }
    }

    private const val ENGINE_MARKER = "engine_version"
    private const val ENGINE_VERSION = "maxima-5.49.0-arm64-jnilib-autoconf-matplotlib-slim"
    private const val INIT_TEMPLATE = "init.lisp.template"
    private val SUPPORTED_ABIS = setOf("arm64-v8a", "armeabi-v7a", "armeabi", "x86_64", "x86")
}

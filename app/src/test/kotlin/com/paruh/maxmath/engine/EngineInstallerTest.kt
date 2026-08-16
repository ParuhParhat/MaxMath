package com.paruh.maxmath.engine

import android.content.Context
import android.content.ContextWrapper
import android.content.res.AssetManager
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.ArgumentMatchers.anyString
import org.mockito.Mockito
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowBuild
import java.io.ByteArrayInputStream
import java.io.File
import java.io.FileNotFoundException

/**
 * P0 回归：首次安装必须完整解压 engine 数据资产并定位可执行引擎。
 *
 * 可执行文件在真机走 nativeLibraryDir（jniLibs，Android 10+ 唯一允许
 * execve 的位置）；数据（share/lib/init 模板）走 assets 解压。Robolectric
 * 不会填充 nativeLibraryDir，因此测试自行铺一份，模拟真机契约——assets
 * 里不再有可执行文件回退，那条路径在设备上本来也走不通。
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34])
class EngineInstallerTest {

    /** 把本地已验证的 arm64 JNI 载荷铺成 Robolectric 的 nativeLibraryDir。 */
    private fun stagePackagedNativeLibDir(ctx: Context): File {
        val root = generateSequence(File(System.getProperty("user.dir") ?: ".")) { it.parentFile }
            .take(8)
            .firstOrNull { File(it, "app/src/main/jniLibs/arm64-v8a/libmaxima.so").isFile }
        assumeTrue("源码检出未包含本地生成的 Maxima JNI 载荷", root != null)
        val source = File(root!!, "app/src/main/jniLibs/arm64-v8a")
        return File(ctx.cacheDir, "native-libs").apply {
            deleteRecursively()
            mkdirs()
            File(source, "libmaxima.so").copyTo(File(this, "libmaxima.so"), overwrite = true).apply {
                setExecutable(true, false)
            }
            File(source, "libecl.so").copyTo(File(this, "libecl.so"), overwrite = true)
            ctx.applicationInfo.nativeLibraryDir = absolutePath
        }
    }

    private fun requirePackagedRuntime(ctx: Context) {
        val present = runCatching {
            ctx.assets.open("engine/runtime-manifest.json").close()
            ctx.assets.open("engine/runtime.zip").close()
            true
        }.getOrDefault(false)
        assumeTrue("源码检出未包含本地生成的 Maxima/ECL 运行时", present)
    }

    @Test
    fun freshInstallExtractsEngineAssetsAndLocatesMaxima() {
        ShadowBuild.setSupportedAbis(arrayOf("arm64-v8a"))
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        requirePackagedRuntime(ctx)
        File(ctx.filesDir, "engine").deleteRecursively()
        stagePackagedNativeLibDir(ctx)
        val result = EngineInstaller.install(ctx)

        assertTrue(
            "安装应成功：$result",
            result is EngineInstaller.InstallResult.Success,
        )
        result as EngineInstaller.InstallResult.Success

        val runtimeDir = File(result.runtimeDir)
        assertTrue("Maxima 二进制应存在", File(result.maximaPath).exists())
        assertTrue("init.lisp 应生成", File(result.initLispPath).exists())
        assertTrue("libDir 应非空", result.libDir.isNotBlank())
        assertTrue("libecl.so 应可定位", File(result.libDir, "libecl.so").exists())
        assertTrue(
            "ECL 运行目录应可定位",
            File(result.eclDataDir, "sb-bsd-sockets.fas").exists(),
        )
        assertTrue(
            "share 目录应使用 autoconf 布局（share/maxima/<ver>/share）",
            File(runtimeDir, "share/maxima/5.49.0/share").isDirectory,
        )
        assertTrue(
            "draw 包应已移除（绘图改由 Matplotlib 渲染）",
            !File(runtimeDir, "share/maxima/5.49.0/share/draw").exists(),
        )
        assertTrue("linearalgebra 应存在", File(runtimeDir, "share/maxima/5.49.0/share/linearalgebra/linearalgebra.mac").exists())
        assertTrue("lisp-utils 应存在", File(runtimeDir, "share/maxima/5.49.0/share/lisp-utils/defsystem.lisp").exists())
        assertTrue(
            "init.lisp 不应再引用 gnuplot",
            !File(result.initLispPath).readText().contains("gnuplot"),
        )
        assertTrue(
            "运行时清单应写入并作为缓存身份",
            File(runtimeDir, "runtime-manifest.json").readText().contains(result.runtimeId),
        )
        // 可执行文件只应来自 nativeLibraryDir。assets 里的 binary-ecl/maxima
        // 与 lib/libecl.so 同 jniLibs 逐字节相同（合计约 16MB），既进 APK 又
        // 解压到 filesDir，且在 Android 10+ 上根本无法 execve。
        assertTrue(
            "引擎二进制应来自 nativeLibraryDir",
            result.maximaPath.startsWith(ctx.applicationInfo.nativeLibraryDir),
        )
        assertTrue(
            "binary-ecl/maxima 副本不应再打包",
            !File(runtimeDir, "lib/maxima/5.49.0/binary-ecl/maxima").exists(),
        )
        assertTrue(
            "libecl.so 副本不应再打包进 assets",
            !File(runtimeDir, "lib/libecl.so").exists(),
        )
        assertTrue(
            "PDF 手册不应再打包",
            File(runtimeDir, "share/maxima/5.49.0/share").walkTopDown()
                .none { it.extension == "pdf" },
        )
    }

    /**
     * 回归：真实 Android 的 AssetManager.list() 对“文件路径”会抛出
     * FileNotFoundException（AOSP NativeList 对文件调用 OpenDir 返回 null）。
     * 之前的递归解压在真机上因此永远半途中断，导致所有计算/绘图秒出错误；
     * Robolectric 的 list() 对文件返回空数组，掩盖了该问题。
     */
    @Test
    fun installSucceedsWhenListThrowsForFilePathsLikeRealAndroid() {
        ShadowBuild.setSupportedAbis(arrayOf("arm64-v8a"))
        val app = ApplicationProvider.getApplicationContext<Context>()
        requirePackagedRuntime(app)
        File(app.filesDir, "engine").deleteRecursively()
        stagePackagedNativeLibDir(app)
        val packaged = mapOf(
            "engine/runtime-manifest.json" to app.assets.open("engine/runtime-manifest.json").use { it.readBytes() },
            "engine/runtime.zip" to app.assets.open("engine/runtime.zip").use { it.readBytes() },
        )
        val assets = mockAospAssetManager(packaged)
        val context = object : ContextWrapper(app) {
            override fun getAssets(): AssetManager = assets
        }

        val result = EngineInstaller.install(context)

        assertTrue("安装应成功：$result", result is EngineInstaller.InstallResult.Success)
        val runtimeDir = File((result as EngineInstaller.InstallResult.Success).runtimeDir)
        assertTrue("init.lisp.template 文件应被解压", File(runtimeDir, "init.lisp.template").exists())
        assertTrue("ECL .fas 文件应被解压", File(runtimeDir, "lib/ecl-26.3.27/sb-bsd-sockets.fas").exists())
        assertTrue("share 文件应被解压", File(runtimeDir, "share/maxima/5.49.0/share/lisp-utils/defsystem.lisp").exists())
    }

    /**
     * 回归：assets 里缺可执行文件时不再静默回退，必须给出明确的打包错误，
     * 否则失败会推迟到 execve 才暴露成一句无从下手的 errno。
     */
    @Test
    fun installFailsClearlyWhenNativeBinaryMissing() {
        ShadowBuild.setSupportedAbis(arrayOf("arm64-v8a"))
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        requirePackagedRuntime(ctx)
        File(ctx.filesDir, "engine").deleteRecursively()
        val emptyNativeDir = File(ctx.cacheDir, "empty-native-libs").apply {
            deleteRecursively()
            mkdirs()
        }
        ctx.applicationInfo.nativeLibraryDir = emptyNativeDir.absolutePath

        val result = EngineInstaller.install(ctx)

        assertTrue("应失败：$result", result is EngineInstaller.InstallResult.Failure)
        assertTrue(
            "错误信息应指向缺失的引擎二进制：$result",
            (result as EngineInstaller.InstallResult.Failure).message.contains("libmaxima.so"),
        )
    }
}

/**
 * 模拟 AOSP 真机 AssetManager：list() 对文件路径抛 FileNotFoundException，
 * 对目录返回子项。这是与 Robolectric 行为（文件返回空数组）的关键差异。
 */
private fun mockAospAssetManager(files: Map<String, ByteArray>): AssetManager {
    val assets = Mockito.mock(AssetManager::class.java)
    Mockito.`when`(assets.list(anyString())).thenAnswer { invocation ->
        val path = invocation.getArgument<String>(0)
        throw FileNotFoundException("$path is not a directory")
    }
    Mockito.`when`(assets.open(anyString())).thenAnswer { invocation ->
        val path = invocation.getArgument<String>(0)
        files[path]?.let { ByteArrayInputStream(it) }
            ?: throw FileNotFoundException("$path is not a file")
    }
    return assets
}

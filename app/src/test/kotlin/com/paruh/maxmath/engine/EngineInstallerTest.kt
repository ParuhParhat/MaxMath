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

    /** 铺一份假的 nativeLibraryDir：jniLibs 在真机由系统解压，测试里没有。 */
    private fun stageNativeLibDir(ctx: Context): File =
        File(ctx.cacheDir, "native-libs").apply {
            deleteRecursively()
            mkdirs()
            File(this, "libmaxima.so").apply {
                writeText("maxima")
                setExecutable(true, false)
            }
            File(this, "libecl.so").writeText("ecl")
            ctx.applicationInfo.nativeLibraryDir = absolutePath
        }

    @Test
    fun freshInstallExtractsEngineAssetsAndLocatesMaxima() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val packagedEnginePresent = runCatching {
            !ctx.assets.list("engine").isNullOrEmpty()
        }.getOrDefault(false)
        assumeTrue(
            "源码检出未包含本地生成的 Maxima/ECL 运行时，跳过打包资产集成测试",
            packagedEnginePresent,
        )
        stageNativeLibDir(ctx)
        val result = EngineInstaller.install(ctx)

        assertTrue(
            "安装应成功：$result",
            result is EngineInstaller.InstallResult.Success,
        )
        result as EngineInstaller.InstallResult.Success

        val workDir = File(result.workDir)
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
            File(workDir, "share/maxima/5.49.0/share").isDirectory,
        )
        assertTrue(
            "draw 包应已移除（绘图改由 Matplotlib 渲染）",
            !File(workDir, "share/maxima/5.49.0/share/draw").exists(),
        )
        assertTrue("lisp-utils 应存在", File(workDir, "share/maxima/5.49.0/share/lisp-utils/defsystem.lisp").exists())
        assertTrue(
            "init.lisp 不应再引用 gnuplot",
            !File(workDir, "init.lisp").readText().contains("gnuplot"),
        )
        assertTrue(
            "版本标记应写入，避免每次计算重复解压",
            File(workDir, "engine_version").readText().isNotBlank(),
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
            !File(workDir, "lib/maxima/5.49.0/binary-ecl/maxima").exists(),
        )
        assertTrue(
            "libecl.so 副本不应再打包进 assets",
            !File(workDir, "lib/libecl.so").exists(),
        )
        assertTrue(
            "PDF 手册不应再打包",
            File(workDir, "share/maxima/5.49.0/share").walkTopDown()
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
        val app = ApplicationProvider.getApplicationContext<Context>()
        stageNativeLibDir(app)
        val assets = mockAospAssetManager()
        val context = object : ContextWrapper(app) {
            override fun getAssets(): AssetManager = assets
        }

        val result = EngineInstaller.install(context)

        assertTrue("安装应成功：$result", result is EngineInstaller.InstallResult.Success)
        val workDir = File((result as EngineInstaller.InstallResult.Success).workDir)
        assertTrue("init.lisp.template 文件应被解压", File(workDir, "init.lisp.template").exists())
        assertTrue("ECL .fas 文件应被解压", File(workDir, "lib/ecl-26.3.27/sb-bsd-sockets.fas").exists())
        assertTrue("share 文件应被解压", File(workDir, "share/maxima/5.49.0/share/lisp-utils/defsystem.lisp").exists())
    }

    /**
     * 回归：assets 里缺可执行文件时不再静默回退，必须给出明确的打包错误，
     * 否则失败会推迟到 execve 才暴露成一句无从下手的 errno。
     */
    @Test
    fun installFailsClearlyWhenNativeBinaryMissing() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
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
private fun mockAospAssetManager(): AssetManager {
    // 与 package-engine.sh 的产物保持一致：assets 只放数据，可执行文件
    // （maxima、libecl.so）走 jniLibs，不再有 binary-ecl / additions。
    val dirs = mapOf(
        "engine" to listOf("init.lisp.template", "lib", "share"),
        "engine/lib" to listOf("ecl-26.3.27", "maxima"),
        "engine/lib/ecl-26.3.27" to listOf("encodings", "sb-bsd-sockets.fas"),
        "engine/lib/ecl-26.3.27/encodings" to emptyList(),
        "engine/lib/maxima" to listOf("5.49.0"),
        "engine/lib/maxima/5.49.0" to emptyList(),
        "engine/share" to listOf("maxima"),
        "engine/share/maxima" to listOf("5.49.0"),
        "engine/share/maxima/5.49.0" to listOf("share"),
        "engine/share/maxima/5.49.0/share" to listOf("lisp-utils"),
        "engine/share/maxima/5.49.0/share/lisp-utils" to listOf("defsystem.lisp"),
    )
    val files = mapOf(
        "engine/init.lisp.template" to "template".toByteArray(),
        "engine/lib/ecl-26.3.27/sb-bsd-sockets.fas" to "fas".toByteArray(),
        "engine/share/maxima/5.49.0/share/lisp-utils/defsystem.lisp" to "lisp".toByteArray(),
    )

    val assets = Mockito.mock(AssetManager::class.java)
    Mockito.`when`(assets.list(anyString())).thenAnswer { invocation ->
        val path = invocation.getArgument<String>(0)
        if (files.containsKey(path)) {
            throw FileNotFoundException("$path is a file")
        }
        dirs[path]?.toTypedArray() ?: throw FileNotFoundException("$path does not exist")
    }
    Mockito.`when`(assets.open(anyString())).thenAnswer { invocation ->
        val path = invocation.getArgument<String>(0)
        files[path]?.let { ByteArrayInputStream(it) }
            ?: throw FileNotFoundException("$path is not a file")
    }
    return assets
}

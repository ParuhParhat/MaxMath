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
 * execve 的位置）；数据（share/lib/init 模板）走 assets 解压。此测试
 * 覆盖 Robolectric 下 assets 回退路径，确保解压不因空目录或零字节文件
 * 中途抛异常（每次计算秒出错误的根因之一）。
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34])
class EngineInstallerTest {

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
        assertTrue(
            "binary-ecl/maxima 应存在",
            File(workDir, "lib/maxima/5.49.0/binary-ecl/maxima").exists(),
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
        assertTrue("additions 文件应被解压", File(workDir, "additions/cpuarch.sh").exists())
    }
}

/**
 * 模拟 AOSP 真机 AssetManager：list() 对文件路径抛 FileNotFoundException，
 * 对目录返回子项。这是与 Robolectric 行为（文件返回空数组）的关键差异。
 */
private fun mockAospAssetManager(): AssetManager {
    val dirs = mapOf(
        "engine" to listOf("additions", "init.lisp.template", "lib", "share"),
        "engine/additions" to listOf("cpuarch.sh"),
        "engine/lib" to listOf("ecl-26.3.27", "maxima", "libecl.so"),
        "engine/lib/ecl-26.3.27" to listOf("encodings", "sb-bsd-sockets.fas"),
        "engine/lib/ecl-26.3.27/encodings" to emptyList(),
        "engine/lib/maxima" to listOf("5.49.0"),
        "engine/lib/maxima/5.49.0" to listOf("binary-ecl"),
        "engine/lib/maxima/5.49.0/binary-ecl" to listOf("maxima"),
        "engine/share" to listOf("maxima"),
        "engine/share/maxima" to listOf("5.49.0"),
        "engine/share/maxima/5.49.0" to listOf("share"),
        "engine/share/maxima/5.49.0/share" to listOf("lisp-utils"),
        "engine/share/maxima/5.49.0/share/lisp-utils" to listOf("defsystem.lisp"),
    )
    val files = mapOf(
        "engine/init.lisp.template" to "template".toByteArray(),
        "engine/additions/cpuarch.sh" to "script".toByteArray(),
        "engine/lib/libecl.so" to "ecl".toByteArray(),
        "engine/lib/ecl-26.3.27/sb-bsd-sockets.fas" to "fas".toByteArray(),
        "engine/lib/maxima/5.49.0/binary-ecl/maxima" to "binary".toByteArray(),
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

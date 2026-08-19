package com.paruh.maxmath.engine

import android.content.Context
import android.content.ContextWrapper
import android.content.res.AssetManager
import android.os.Build
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.io.ByteArrayInputStream
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import java.security.MessageDigest
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.ArgumentMatchers.anyString
import org.mockito.Mockito
import org.robolectric.annotation.Config
import org.robolectric.util.ReflectionHelpers

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class OctaveInstallerTest {

    @Test
    fun sameOctaveVersionWithNewRuntimeIdUpdatesBridgeAndPreservesUserData() {
        arm64Only()
        val root = freshRoot("octave-installer-update")
        val nativeDir = stageNativeRuntime(root)
        val first = context(root, nativeDir, runtimeAssets(runtimeId('a'), "old bridge"))
        val firstResult = OctaveInstaller.install(first)
        assertTrue(firstResult.toString(), firstResult is OctaveInstaller.InstallResult.Success)
        val firstInfo = (firstResult as OctaveInstaller.InstallResult.Success).info
        File(firstInfo.workDir, "scripts/lesson.m").writeText("A = 1")
        File(firstInfo.homeDir, ".octaverc").writeText("format long")

        val second = context(root, nativeDir, runtimeAssets(runtimeId('b'), "fixed bridge"))
        val secondResult = OctaveInstaller.install(second)

        assertTrue(secondResult.toString(), secondResult is OctaveInstaller.InstallResult.Success)
        val info = (secondResult as OctaveInstaller.InstallResult.Success).info
        assertEquals("fixed bridge", File(info.bridgeDir, "maxmath_init.m").readText())
        assertEquals("A = 1", File(info.workDir, "scripts/lesson.m").readText())
        assertEquals("format long", File(info.homeDir, ".octaverc").readText())
        assertEquals(runtimeId('b'), info.runtimeId)
    }

    @Test
    fun corruptUpgradeRollsBackWithoutTouchingUserData() {
        arm64Only()
        val root = freshRoot("octave-installer-rollback")
        val nativeDir = stageNativeRuntime(root)
        val first = context(root, nativeDir, runtimeAssets(runtimeId('a'), "working bridge"))
        val firstInfo = (OctaveInstaller.install(first) as OctaveInstaller.InstallResult.Success).info
        val script = File(firstInfo.workDir, "scripts/keep.m").apply { writeText("keep = 1") }
        val corrupt = runtimeAssets(runtimeId('b'), "broken bridge").toMutableMap()
        val manifest = JSONObject(corrupt.getValue("octave/runtime-manifest.json").decodeToString())
        manifest.getJSONArray("files").getJSONObject(0)
            .put("sha256", "0".repeat(64))
        corrupt["octave/runtime-manifest.json"] = manifest.toString().toByteArray()

        val result = OctaveInstaller.install(context(root, nativeDir, corrupt))

        assertTrue(result.toString(), result is OctaveInstaller.InstallResult.Failure)
        assertEquals("working bridge", File(firstInfo.bridgeDir, "maxmath_init.m").readText())
        assertEquals("keep = 1", script.readText())
    }

    @Test
    fun sameSizeNativeCorruptionIsRejectedByHash() {
        arm64Only()
        val root = freshRoot("octave-installer-native-hash")
        val nativeDir = stageNativeRuntime(root)
        File(nativeDir, "liboctave.so").writeText("X".repeat("liboctave.so".length))

        val result = OctaveInstaller.install(
            context(root, nativeDir, runtimeAssets(runtimeId('a'), "bridge")),
        )

        assertTrue(result.toString(), result is OctaveInstaller.InstallResult.Failure)
    }

    @Test
    fun interruptedRenameRestoresPreviousBeforeAttemptingUpgrade() {
        arm64Only()
        val root = freshRoot("octave-installer-crash-recovery")
        val nativeDir = stageNativeRuntime(root)
        val first = context(root, nativeDir, runtimeAssets(runtimeId('a'), "working bridge"))
        val firstInfo = (OctaveInstaller.install(first) as OctaveInstaller.InstallResult.Success).info
        File(firstInfo.workDir, "keep.m").writeText("keep = 7")
        val octaveRoot = File(root, "files/octave")
        val runtime = File(octaveRoot, "runtime")
        val previous = File(octaveRoot, ".runtime-previous")
        assertTrue(runtime.renameTo(previous))

        val corrupt = runtimeAssets(runtimeId('b'), "broken bridge").toMutableMap()
        val manifest = JSONObject(corrupt.getValue("octave/runtime-manifest.json").decodeToString())
        manifest.getJSONArray("files").getJSONObject(0).put("sha256", "0".repeat(64))
        corrupt["octave/runtime-manifest.json"] = manifest.toString().toByteArray()

        val result = OctaveInstaller.install(context(root, nativeDir, corrupt))

        assertTrue(result.toString(), result is OctaveInstaller.InstallResult.Failure)
        assertEquals("working bridge", File(runtime, "maxmath/maxmath_init.m").readText())
        assertEquals("keep = 7", File(octaveRoot, "work/keep.m").readText())
    }

    @Test
    fun diskFullDuringCopyKeepsPreviousRuntimeAndUserHome() {
        arm64Only()
        val root = freshRoot("octave-installer-disk-full")
        val nativeDir = stageNativeRuntime(root)
        val firstInfo = (OctaveInstaller.install(
            context(root, nativeDir, runtimeAssets(runtimeId('a'), "working bridge")),
        ) as OctaveInstaller.InstallResult.Success).info
        File(firstInfo.homeDir, ".octaverc").writeText("format long")
        val nextFiles = runtimeAssets(runtimeId('b'), "new bridge")
        val brokenAssets = mockAssets(nextFiles)
        Mockito.`when`(brokenAssets.open("octave/maxmath/maxmath_init.m"))
            .thenThrow(IOException("ENOSPC: No space left on device"))

        val result = OctaveInstaller.install(context(root, nativeDir, brokenAssets))

        assertTrue(result.toString(), result is OctaveInstaller.InstallResult.Failure)
        assertTrue((result as OctaveInstaller.InstallResult.Failure).message.contains("空间不足"))
        assertEquals("working bridge", File(firstInfo.bridgeDir, "maxmath_init.m").readText())
        assertEquals("format long", File(firstInfo.homeDir, ".octaverc").readText())
    }

    private fun arm64Only() {
        ReflectionHelpers.setStaticField(Build::class.java, "SUPPORTED_ABIS", arrayOf("arm64-v8a"))
    }

    private fun freshRoot(name: String): File {
        val app = ApplicationProvider.getApplicationContext<Context>()
        return File(app.cacheDir, name).apply {
            deleteRecursively()
            check(mkdirs())
        }
    }

    private fun stageNativeRuntime(root: File): File = File(root, "native").apply {
        check(mkdirs())
        NATIVE_NAMES.forEach { name ->
            File(this, name).apply {
                writeText(name)
                if (name == "liboctavebin.so") setExecutable(true, false)
            }
        }
    }

    private fun context(root: File, nativeDir: File, files: Map<String, ByteArray>): Context {
        return context(root, nativeDir, mockAssets(files))
    }

    private fun context(root: File, nativeDir: File, assets: AssetManager): Context {
        val app = ApplicationProvider.getApplicationContext<Context>()
        app.applicationInfo.nativeLibraryDir = nativeDir.absolutePath
        return object : ContextWrapper(app) {
            override fun getFilesDir(): File = File(root, "files").apply { mkdirs() }
            override fun getAssets(): AssetManager = assets
        }
    }

    private fun runtimeAssets(runtimeId: String, bridge: String): Map<String, ByteArray> {
        val payload = linkedMapOf(
            "maxmath/maxmath_init.m" to bridge.toByteArray(),
            "usr/share/octave/11.3.0/etc/startup/octaverc" to "startup".toByteArray(),
        )
        val records = payload.map { (path, bytes) ->
            JSONObject()
                .put("path", path)
                .put("size", bytes.size)
                .put("sha256", sha256(bytes))
        }
        val jniRecords = NATIVE_NAMES.map { name ->
            val bytes = name.toByteArray()
            JSONObject()
                .put("path", name)
                .put("size", bytes.size)
                .put("sha256", sha256(bytes))
        }
        val libcxxSha = sha256("libc++_shared.so".toByteArray())
        val manifest = JSONObject()
            .put("schemaVersion", 1)
            .put("runtimeId", runtimeId)
            .put("octaveVersion", "11.3.0")
            .put("bridgeVersion", 1)
            .put("abi", "arm64-v8a")
            .put(
                "sourcePackages",
                JSONArray(
                    listOf(
                        JSONObject()
                            .put("name", "octave")
                            .put("version", "2:11.3.0")
                            .put("filename", "octave.deb")
                            .put("sha256", "a".repeat(64)),
                        JSONObject()
                            .put("name", "libc++")
                            .put("version", "29")
                            .put("filename", "libcxx.deb")
                            .put("sha256", "b".repeat(64)),
                        JSONObject()
                            .put("name", "control")
                            .put("version", "4.2.3")
                            .put("filename", "control.tar.gz")
                            .put("sha256", "c".repeat(64)),
                        JSONObject()
                            .put("name", "signal")
                            .put("version", "1.4.8")
                            .put("filename", "signal.tar.gz")
                            .put("sha256", "d".repeat(64)),
                    ),
                ),
            )
            .put(
                "cxxRuntime",
                JSONObject()
                    .put("path", "libc++_shared.so")
                    .put("sha256", libcxxSha)
                    .put("packageVersion", "29")
                    .put("compilerMarkers", JSONArray(listOf("Android clang version 21.0.0"))),
            )
            .put("files", JSONArray(records))
            .put("jniFiles", JSONArray(jniRecords))
        return buildMap {
            payload.forEach { (path, bytes) -> put("octave/$path", bytes) }
            put("octave/runtime-manifest.json", manifest.toString().toByteArray())
        }
    }

    private fun mockAssets(files: Map<String, ByteArray>): AssetManager {
        val directories = mutableMapOf<String, MutableSet<String>>()
        files.keys.forEach { path ->
            val parts = path.split('/')
            for (index in 0 until parts.lastIndex) {
                val dir = parts.take(index + 1).joinToString("/")
                directories.getOrPut(dir) { linkedSetOf() }.add(parts[index + 1])
            }
        }
        val assets = Mockito.mock(AssetManager::class.java)
        Mockito.`when`(assets.list(anyString())).thenAnswer { invocation ->
            val path = invocation.getArgument<String>(0)
            if (files.containsKey(path)) throw FileNotFoundException("$path is a file")
            directories[path]?.toTypedArray() ?: throw FileNotFoundException("$path does not exist")
        }
        Mockito.`when`(assets.open(anyString())).thenAnswer { invocation ->
            val path = invocation.getArgument<String>(0)
            files[path]?.let(::ByteArrayInputStream)
                ?: throw FileNotFoundException("$path is not a file")
        }
        return assets
    }

    private fun sha256(bytes: ByteArray): String = MessageDigest.getInstance("SHA-256")
        .digest(bytes)
        .joinToString("") { "%02x".format(it) }

    private fun runtimeId(digit: Char): String = "sha256:" + digit.toString().repeat(64)

    companion object {
        private val NATIVE_NAMES = listOf(
            "liboctavebin.so",
            "liboctave.so",
            "liboctinterp.so",
            "liboctmex.so",
            "libc++_shared.so",
        )
    }
}

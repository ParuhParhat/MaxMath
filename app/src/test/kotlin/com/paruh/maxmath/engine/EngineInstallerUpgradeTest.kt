package com.paruh.maxmath.engine

import android.content.Context
import android.content.ContextWrapper
import android.content.res.AssetManager
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileNotFoundException
import java.security.MessageDigest
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.ArgumentMatchers.anyString
import org.mockito.Mockito
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowBuild

/** Upgrade behavior at the public installer boundary. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class EngineInstallerUpgradeTest {

    @Test
    fun sameRuntimeIdWithMissingLinearAlgebraIsRepairedWithoutDeletingUserFiles() {
        ShadowBuild.setSupportedAbis(arrayOf("arm64-v8a"))
        val app = ApplicationProvider.getApplicationContext<Context>()
        val nativeDir = File(app.cacheDir, "engine-upgrade-native").apply {
            deleteRecursively()
            mkdirs()
        }
        val maxima = File(nativeDir, "libmaxima.so").apply { writeText("maxima-binary") }
        val ecl = File(nativeDir, "libecl.so").apply { writeText("ecl-binary") }
        app.applicationInfo.nativeLibraryDir = nativeDir.absolutePath

        val fixture = runtimeFixture(maxima, ecl)
        val root = File(app.filesDir, "engine").apply {
            deleteRecursively()
            mkdirs()
        }
        val userFile = File(root, "user/keep.mac").apply {
            parentFile!!.mkdirs()
            writeText("keep-me")
        }
        // This is the state produced by a same-version partial/corrupt install: the marker says
        // current, but a module required by determinant()/invert() is absent.
        File(root, "runtime").mkdirs()
        File(root, "runtime/runtime-manifest.json").writeText(fixture.manifest)

        val context = object : ContextWrapper(app) {
            override fun getAssets(): AssetManager = fixture.assets
        }

        val result = EngineInstaller.install(context)

        assertTrue("install should repair the runtime: $result", result is EngineInstaller.InstallResult.Success)
        assertTrue(
            File(
                root,
                "runtime/" +
                "share/maxima/5.49.0/share/linearalgebra/linearalgebra.mac",
            ).isFile,
        )
        assertEquals("keep-me", userFile.readText())
    }

    @Test
    fun sameSizeRuntimeCorruptionIsDetectedAndRepaired() {
        ShadowBuild.setSupportedAbis(arrayOf("arm64-v8a"))
        val app = ApplicationProvider.getApplicationContext<Context>()
        val nativeDir = File(app.cacheDir, "engine-corrupt-native").apply {
            deleteRecursively()
            mkdirs()
        }
        val maxima = File(nativeDir, "libmaxima.so").apply { writeText("maxima-binary") }
        val ecl = File(nativeDir, "libecl.so").apply { writeText("ecl-binary") }
        app.applicationInfo.nativeLibraryDir = nativeDir.absolutePath
        val fixture = runtimeFixture(maxima, ecl)
        val root = File(app.filesDir, "engine").apply { deleteRecursively() }
        val context = object : ContextWrapper(app) {
            override fun getAssets(): AssetManager = fixture.assets
        }

        assertTrue(EngineInstaller.install(context) is EngineInstaller.InstallResult.Success)
        val module = File(
            root,
            "runtime/share/maxima/5.49.0/share/linearalgebra/linearalgebra.mac",
        )
        val original = module.readBytes()
        module.writeBytes(ByteArray(original.size) { 'x'.code.toByte() })

        val repaired = EngineInstaller.install(context)

        assertTrue("same-size corruption should trigger repair: $repaired", repaired is EngineInstaller.InstallResult.Success)
        assertTrue("module bytes should be restored", original.contentEquals(module.readBytes()))
    }

    @Test
    fun corruptUpgradeArchiveRollsBackAndPreservesUserData() {
        ShadowBuild.setSupportedAbis(arrayOf("arm64-v8a"))
        val app = ApplicationProvider.getApplicationContext<Context>()
        val nativeDir = File(app.cacheDir, "engine-rollback-native").apply {
            deleteRecursively()
            mkdirs()
        }
        val maxima = File(nativeDir, "libmaxima.so").apply { writeText("maxima-binary") }
        val ecl = File(nativeDir, "libecl.so").apply { writeText("ecl-binary") }
        app.applicationInfo.nativeLibraryDir = nativeDir.absolutePath
        val root = File(app.filesDir, "engine").apply { deleteRecursively() }
        val current = runtimeFixture(maxima, ecl, runtimeDigit = '1')
        val currentContext = object : ContextWrapper(app) {
            override fun getAssets(): AssetManager = current.assets
        }
        assertTrue(EngineInstaller.install(currentContext) is EngineInstaller.InstallResult.Success)
        val userFile = File(root, "user/keep.mac").apply {
            parentFile!!.mkdirs()
            writeText("keep-me")
        }
        val module = File(
            root,
            "runtime/share/maxima/5.49.0/share/linearalgebra/linearalgebra.mac",
        )
        val original = module.readBytes()
        val brokenUpgrade = runtimeFixture(
            maxima,
            ecl,
            runtimeDigit = '2',
            corruptPackagedArchive = true,
        )
        val brokenContext = object : ContextWrapper(app) {
            override fun getAssets(): AssetManager = brokenUpgrade.assets
        }

        val result = EngineInstaller.install(brokenContext)

        assertTrue("corrupt upgrade must fail: $result", result is EngineInstaller.InstallResult.Failure)
        assertTrue("current runtime must remain usable", original.contentEquals(module.readBytes()))
        assertEquals("keep-me", userFile.readText())
    }

    private data class Fixture(val manifest: String, val assets: AssetManager)

    private fun runtimeFixture(
        maxima: File,
        ecl: File,
        runtimeDigit: Char = '1',
        corruptPackagedArchive: Boolean = false,
    ): Fixture {
        val files = linkedMapOf(
            "init.lisp.template" to "__MAXIMA_DIR__|__TEMP_DIR__|__USER_DIR__".toByteArray(),
            "lib/ecl-26.3.27/sb-bsd-sockets.fas" to "fas".toByteArray(),
            "share/maxima/5.49.0/share/linearalgebra/linearalgebra.mac" to
                "linearalgebra".toByteArray(),
            "share/maxima/5.49.0/share/lisp-utils/defsystem.lisp" to "defsystem".toByteArray(),
        )
        val archive = ByteArrayOutputStream().use { bytes ->
            ZipOutputStream(bytes).use { zip ->
                files.forEach { (path, value) ->
                    zip.putNextEntry(ZipEntry(path))
                    zip.write(value)
                    zip.closeEntry()
                }
            }
            bytes.toByteArray()
        }
        fun record(path: String, value: ByteArray) = JSONObject()
            .put("path", path)
            .put("size", value.size)
            .put("sha256", sha256(value))
        val manifest = JSONObject()
            .put("schemaVersion", 1)
            .put("runtimeId", "sha256:${runtimeDigit.toString().repeat(64)}")
            .put("maximaVersion", "5.49.0")
            .put("compiledMaximaVersion", "5.49.0")
            .put("eclVersion", "26.3.27")
            .put("abi", "arm64-v8a")
            .put("archive", record("runtime.zip", archive))
            .put("files", JSONArray(files.map { (path, value) -> record(path, value) }))
            .put(
                "jniFiles",
                JSONArray(
                    listOf(
                        record("libmaxima.so", maxima.readBytes()),
                        record("libecl.so", ecl.readBytes()),
                    ),
                ),
            )
            .toString()

        val assets = Mockito.mock(AssetManager::class.java)
        val packagedArchive = if (corruptPackagedArchive) {
            archive.copyOf().also { bytes ->
                bytes[bytes.lastIndex] = (bytes.last().toInt() xor 1).toByte()
            }
        } else {
            archive
        }
        val assetFiles = mapOf(
            "engine/runtime-manifest.json" to manifest.toByteArray(),
            "engine/runtime.zip" to packagedArchive,
        )
        Mockito.`when`(assets.list(anyString())).thenAnswer { invocation ->
            when (val path = invocation.getArgument<String>(0)) {
                "engine" -> arrayOf("runtime-manifest.json", "runtime.zip")
                in assetFiles -> throw FileNotFoundException("$path is a file")
                else -> throw FileNotFoundException(path)
            }
        }
        Mockito.`when`(assets.open(anyString())).thenAnswer { invocation ->
            val path = invocation.getArgument<String>(0)
            assetFiles[path]?.let(::ByteArrayInputStream) ?: throw FileNotFoundException(path)
        }
        return Fixture(manifest, assets)
    }

    private fun sha256(value: ByteArray): String = MessageDigest.getInstance("SHA-256")
        .digest(value)
        .joinToString("") { "%02x".format(it) }
}

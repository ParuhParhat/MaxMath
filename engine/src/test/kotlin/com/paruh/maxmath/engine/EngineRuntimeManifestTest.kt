package com.paruh.maxmath.engine

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class EngineRuntimeManifestTest {

    @Test
    fun `accepts matching compiled and packaged Maxima versions`() {
        val manifest = EngineRuntimeManifest.parse(manifestJson("5.49.0"))

        assertEquals("5.49.0", manifest.maximaVersion)
        assertEquals("5.49.0", manifest.compiledMaximaVersion)
    }

    @Test
    fun `rejects binary compiled for a different Maxima search directory`() {
        val error = assertThrows(IllegalArgumentException::class.java) {
            EngineRuntimeManifest.parse(manifestJson("v1.1.0_2_g084c646_dirty"))
        }

        assertTrue(error.message!!.contains("compiled/runtime version mismatch"))
    }

    private fun manifestJson(compiledVersion: String): String {
        fun record(path: String) = JSONObject()
            .put("path", path)
            .put("size", 1)
            .put("sha256", "a".repeat(64))
        return JSONObject()
            .put("schemaVersion", 1)
            .put("runtimeId", "sha256:${"b".repeat(64)}")
            .put("maximaVersion", "5.49.0")
            .put("compiledMaximaVersion", compiledVersion)
            .put("eclVersion", "26.3.27")
            .put("abi", "arm64-v8a")
            .put("archive", record("runtime.zip"))
            .put(
                "files",
                JSONArray(
                    listOf(
                        record("init.lisp.template"),
                        record("share/maxima/5.49.0/share/linearalgebra/linearalgebra.mac"),
                        record("share/maxima/5.49.0/share/lisp-utils/defsystem.lisp"),
                    ),
                ),
            )
            .put(
                "jniFiles",
                JSONArray(listOf(record("libmaxima.so"), record("libecl.so"))),
            )
            .toString()
    }
}

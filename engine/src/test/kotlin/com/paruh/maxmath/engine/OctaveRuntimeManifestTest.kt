package com.paruh.maxmath.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.fail
import org.junit.Test

class OctaveRuntimeManifestTest {

    @Test
    fun parsesPinnedArm64Manifest() {
        val manifest = OctaveRuntimeManifest.parse(
            """
            {
              "schemaVersion":1,
              "runtimeId":"sha256:aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa",
              "octaveVersion":"11.3.0",
              "bridgeVersion":1,
              "abi":"arm64-v8a",
              "sourcePackages":[
                {"name":"octave","version":"2:11.3.0","filename":"octave.deb","sha256":"dddddddddddddddddddddddddddddddddddddddddddddddddddddddddddddddd"},
                {"name":"libc++","version":"29","filename":"libcxx.deb","sha256":"eeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeee"},
                {"name":"control","version":"4.2.3","filename":"control.tar.gz","sha256":"1111111111111111111111111111111111111111111111111111111111111111"},
                {"name":"signal","version":"1.4.8","filename":"signal.tar.gz","sha256":"2222222222222222222222222222222222222222222222222222222222222222"}
              ],
              "cxxRuntime":{"path":"libc++_shared.so","sha256":"ffffffffffffffffffffffffffffffffffffffffffffffffffffffffffffffff","packageVersion":"29","compilerMarkers":["Android clang version 21.0.0"]},
              "files":[
                {"path":"usr/share/octave/11.3.0/etc/startup/octaverc","size":12,"sha256":"aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"},
                {"path":"maxmath/maxmath_init.m","size":34,"sha256":"bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb"}
              ],
              "jniFiles":[
                {"path":"liboctavebin.so","size":99,"sha256":"cccccccccccccccccccccccccccccccccccccccccccccccccccccccccccccccc"},
                {"path":"libc++_shared.so","size":101,"sha256":"ffffffffffffffffffffffffffffffffffffffffffffffffffffffffffffffff"}
              ]
            }
            """.trimIndent(),
        )

        assertEquals(
            "sha256:aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa",
            manifest.runtimeId,
        )
        assertEquals("11.3.0", manifest.octaveVersion)
        assertEquals("arm64-v8a", manifest.abi)
        assertEquals(46L, manifest.totalBytes)
    }

    @Test
    fun rejectsTraversalAndMalformedHashes() {
        listOf(
            validManifestJson().replace("maxmath/maxmath_init.m", "../home/script.m"),
            validManifestJson().replace(
                "dddddddddddddddddddddddddddddddddddddddddddddddddddddddddddddddd",
                "bad",
            ),
        ).forEach { json ->
            try {
                OctaveRuntimeManifest.parse(json)
                fail("unsafe manifest should have been rejected")
            } catch (_: IllegalArgumentException) {
                // expected
            }
        }
    }

    @Test
    fun rejectsUnknownSchemaAndMissingJniContract() {
        listOf(
            validManifestJson().replace("\"schemaVersion\":1", "\"schemaVersion\":2"),
            validManifestJson().replace(
                "\"jniFiles\":[{\"path\":\"libc++_shared.so\",\"size\":101,\"sha256\":\"cccccccccccccccccccccccccccccccccccccccccccccccccccccccccccccccc\"}]",
                "\"jniFiles\":[]",
            ),
        ).forEach { json ->
            try {
                OctaveRuntimeManifest.parse(json)
                fail("unknown schema or missing JNI contract should have been rejected")
            } catch (_: IllegalArgumentException) {
                // expected
            }
        }
    }

    @Test
    fun rejectsStringBridgeVersionInsteadOfSilentlyCoercingIt() {
        val json = validManifestJson().replace("\"bridgeVersion\":1", "\"bridgeVersion\":\"1\"")
        try {
            OctaveRuntimeManifest.parse(json)
            fail("string bridgeVersion should have been rejected")
        } catch (_: IllegalArgumentException) {
            // expected
        }
    }

    @Test
    fun rejectsABridgeProtocolNewerThanTheAppUnderstands() {
        val json = validManifestJson().replace("\"bridgeVersion\":1", "\"bridgeVersion\":2")
        try {
            OctaveRuntimeManifest.parse(json)
            fail("unsupported bridgeVersion should have been rejected")
        } catch (_: IllegalArgumentException) {
            // expected
        }
    }

    @Test
    fun rejectsRuntimeWithoutBundledSignalPackage() {
        val json = validManifestJson().replace(
            """,{"name":"signal","version":"1.4.8","filename":"signal.tar.gz","sha256":"ffffffffffffffffffffffffffffffffffffffffffffffffffffffffffffffff"}""",
            "",
        )
        try {
            OctaveRuntimeManifest.parse(json)
            fail("runtime without Signal should have been rejected")
        } catch (_: IllegalArgumentException) {
            // expected
        }
    }

    @Test
    fun rejectsFractionalSchema() {
        val json = validManifestJson().replace("\"schemaVersion\":1", "\"schemaVersion\":1.5")
        try {
            OctaveRuntimeManifest.parse(json)
            fail("fractional schema should have been rejected")
        } catch (_: IllegalArgumentException) {
            // expected
        }
    }

    @Test
    fun rejectsFractionalAndOverflowingFileSizes() {
        listOf("1.5", "1e100").forEach { invalidSize ->
            val json = validManifestJson().replace("\"size\":12", "\"size\":$invalidSize")
            try {
                OctaveRuntimeManifest.parse(json)
                fail("invalid file size should have been rejected: $invalidSize")
            } catch (_: IllegalArgumentException) {
                // expected
            }
        }
    }

    private fun validManifestJson(): String =
        """{"schemaVersion":1,"runtimeId":"sha256:aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa","octaveVersion":"11.3.0","bridgeVersion":1,"abi":"arm64-v8a","sourcePackages":[{"name":"octave","version":"2:11.3.0","filename":"octave.deb","sha256":"aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"},{"name":"libc++","version":"29","filename":"libcxx.deb","sha256":"bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb"},{"name":"control","version":"4.2.3","filename":"control.tar.gz","sha256":"eeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeee"},{"name":"signal","version":"1.4.8","filename":"signal.tar.gz","sha256":"ffffffffffffffffffffffffffffffffffffffffffffffffffffffffffffffff"}],"cxxRuntime":{"path":"libc++_shared.so","sha256":"cccccccccccccccccccccccccccccccccccccccccccccccccccccccccccccccc","packageVersion":"29","compilerMarkers":["clang version 21"]},"files":[{"path":"maxmath/maxmath_init.m","size":12,"sha256":"dddddddddddddddddddddddddddddddddddddddddddddddddddddddddddddddd"}],"jniFiles":[{"path":"libc++_shared.so","size":101,"sha256":"cccccccccccccccccccccccccccccccccccccccccccccccccccccccccccccccc"}]}"""
}

package com.paruh.maxmath.engine

import org.json.JSONObject

internal data class EngineRuntimeFile(
    val path: String,
    val size: Long,
    val sha256: String,
)

/** Deterministic contract shared by the Maxima packager, installer and APK gate. */
internal data class EngineRuntimeManifest(
    val runtimeId: String,
    val maximaVersion: String,
    val compiledMaximaVersion: String,
    val eclVersion: String,
    val abi: String,
    val archive: EngineRuntimeFile,
    val files: List<EngineRuntimeFile>,
    val jniFiles: List<EngineRuntimeFile>,
) {
    val totalBytes: Long get() = archive.size + files.sumOf { it.size }

    companion object {
        private val SHA256 = Regex("[0-9a-f]{64}")
        private val RUNTIME_ID = Regex("sha256:[0-9a-f]{64}")

        fun parse(json: String): EngineRuntimeManifest {
            val obj = JSONObject(json)
            requireInteger(obj.get("schemaVersion"), SCHEMA_VERSION.toLong(), "schemaVersion")
            val runtimeId = obj.getString("runtimeId")
            require(RUNTIME_ID.matches(runtimeId)) { "Invalid Maxima runtimeId" }
            val maximaVersion = obj.getString("maximaVersion")
            val compiledMaximaVersion = obj.getString("compiledMaximaVersion")
            val eclVersion = obj.getString("eclVersion")
            val abi = obj.getString("abi")
            require(maximaVersion == MAXIMA_VERSION) {
                "Unsupported Maxima version: $maximaVersion"
            }
            require(compiledMaximaVersion == maximaVersion) {
                "Maxima compiled/runtime version mismatch: $compiledMaximaVersion != $maximaVersion"
            }
            require(eclVersion.isNotBlank()) { "Missing ECL version" }
            require(abi == SUPPORTED_ABI) { "Unsupported Maxima ABI: $abi" }

            val archive = parseFile(obj.getJSONObject("archive"))
            require(archive.path == ARCHIVE_NAME) { "Unexpected Maxima archive path" }
            val files = parseFiles(obj, "files")
            val jniFiles = parseFiles(obj, "jniFiles")
            require(files.isNotEmpty()) { "Maxima runtime manifest has no files" }
            require(jniFiles.isNotEmpty()) { "Maxima runtime manifest has no JNI files" }
            REQUIRED_JNI.forEach { required ->
                require(jniFiles.any { it.path == required }) { "Missing Maxima JNI record: $required" }
            }
            REQUIRED_RUNTIME.forEach { required ->
                require(files.any { it.path == required }) { "Missing Maxima runtime record: $required" }
            }
            return EngineRuntimeManifest(
                runtimeId,
                maximaVersion,
                compiledMaximaVersion,
                eclVersion,
                abi,
                archive,
                files,
                jniFiles,
            )
        }

        private fun parseFiles(obj: JSONObject, field: String): List<EngineRuntimeFile> {
            val array = obj.getJSONArray(field)
            val seen = HashSet<String>(array.length())
            return buildList(array.length()) {
                for (index in 0 until array.length()) {
                    val record = parseFile(array.getJSONObject(index))
                    require(seen.add(record.path)) { "Duplicate Maxima runtime file: ${record.path}" }
                    add(record)
                }
            }
        }

        private fun parseFile(obj: JSONObject): EngineRuntimeFile {
            val path = normalizeRelativePath(obj.getString("path"))
            val rawSize = obj.get("size")
            val sizeDouble = (rawSize as? Number)?.toDouble()
            require(
                sizeDouble != null &&
                    sizeDouble.isFinite() &&
                    sizeDouble % 1.0 == 0.0 &&
                    sizeDouble in 0.0..MAX_SAFE_JSON_INTEGER.toDouble()
            ) { "Invalid Maxima runtime file size: $path" }
            val sha256 = obj.getString("sha256").lowercase()
            require(SHA256.matches(sha256)) { "Invalid Maxima SHA-256: $path" }
            return EngineRuntimeFile(path, sizeDouble.toLong(), sha256)
        }

        private fun requireInteger(value: Any, expected: Long, name: String) {
            val number = value as? Number
            val double = number?.toDouble()
            require(double != null && double.isFinite() && double == expected.toDouble()) {
                "Unsupported Maxima runtime $name"
            }
        }

        internal fun normalizeRelativePath(raw: String): String {
            require(raw.isNotBlank()) { "Empty Maxima runtime path" }
            val normalized = raw.replace('\\', '/')
            require(!normalized.startsWith('/') && !Regex("^[A-Za-z]:").containsMatchIn(normalized)) {
                "Absolute Maxima runtime path is not allowed: $raw"
            }
            val parts = normalized.split('/')
            require(parts.none { it.isBlank() || it == "." || it == ".." }) {
                "Unsafe Maxima runtime path: $raw"
            }
            return parts.joinToString("/")
        }

        const val SCHEMA_VERSION = 1
        const val MAXIMA_VERSION = "5.49.0"
        const val SUPPORTED_ABI = "arm64-v8a"
        const val ARCHIVE_NAME = "runtime.zip"
        private const val MAX_SAFE_JSON_INTEGER = 9_007_199_254_740_991L
        private val REQUIRED_JNI = setOf("libmaxima.so", "libecl.so")
        private val REQUIRED_RUNTIME = setOf(
            "init.lisp.template",
            "share/maxima/5.49.0/share/linearalgebra/linearalgebra.mac",
            "share/maxima/5.49.0/share/lisp-utils/defsystem.lisp",
        )
    }
}

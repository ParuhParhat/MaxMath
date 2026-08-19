package com.paruh.maxmath.engine

import org.json.JSONObject

internal data class OctaveSourcePackage(
    val name: String,
    val version: String,
    val filename: String,
    val sha256: String,
)

internal data class OctaveCxxRuntime(
    val path: String,
    val sha256: String,
    val packageVersion: String,
    val compilerMarkers: List<String>,
)

internal data class OctaveRuntimeFile(
    val path: String,
    val size: Long,
    val sha256: String,
)

internal data class OctaveRuntimeManifest(
    val runtimeId: String,
    val octaveVersion: String,
    val bridgeVersion: Int,
    val abi: String,
    val sourcePackages: List<OctaveSourcePackage>,
    val cxxRuntime: OctaveCxxRuntime,
    val files: List<OctaveRuntimeFile>,
    val jniFiles: List<OctaveRuntimeFile>,
) {
    val totalBytes: Long get() = files.sumOf { it.size }

    companion object {
        private val SHA256 = Regex("[0-9a-f]{64}")
        private val RUNTIME_ID = Regex("sha256:[0-9a-f]{64}")

        fun parse(json: String): OctaveRuntimeManifest {
            val obj = JSONObject(json)
            val schemaVersion = obj.get("schemaVersion")
            require(schemaVersion is Number && schemaVersion.toDouble() == SCHEMA_VERSION.toDouble()) {
                "Unsupported Octave runtime manifest schema"
            }
            val runtimeId = obj.getString("runtimeId")
            require(runtimeId.isNotBlank() && RUNTIME_ID.matches(runtimeId)) {
                "Invalid Octave runtimeId"
            }
            val octaveVersion = obj.getString("octaveVersion")
            val rawBridgeVersion = obj.get("bridgeVersion")
            require(rawBridgeVersion is Number) { "Invalid Octave bridgeVersion type" }
            val bridgeDouble = rawBridgeVersion.toDouble()
            require(
                bridgeDouble.isFinite() &&
                    bridgeDouble % 1.0 == 0.0 &&
                    bridgeDouble in 1.0..Int.MAX_VALUE.toDouble()
            ) { "Invalid Octave bridgeVersion" }
            val bridgeVersion = rawBridgeVersion.toInt()
            require(bridgeVersion == SUPPORTED_BRIDGE_VERSION) {
                "Unsupported Octave bridgeVersion: $bridgeVersion"
            }
            val abi = obj.getString("abi")
            require(octaveVersion == OCTAVE_VERSION) {
                "Unsupported Octave runtime version: $octaveVersion"
            }
            require(abi == SUPPORTED_ABI) { "Unsupported Octave runtime ABI: $abi" }
            val files = parseFiles(obj, "files")
            require(files.isNotEmpty()) { "Octave runtime manifest has no assets" }
            val jniFiles = parseFiles(obj, "jniFiles")
            require(jniFiles.isNotEmpty()) { "Octave runtime manifest has no JNI files" }
            val sourcePackages = parseSourcePackages(obj)
            require(
                sourcePackages.singleOrNull { it.name == "octave" }?.version == OCTAVE_PACKAGE_VERSION
            ) { "Octave source package version is missing or inconsistent" }
            require(sourcePackages.any { it.name == "libc++" }) { "libc++ source package is missing" }
            require(sourcePackages.singleOrNull { it.name == "control" }?.version == CONTROL_VERSION) {
                "Octave control package is missing or inconsistent"
            }
            require(sourcePackages.singleOrNull { it.name == "signal" }?.version == SIGNAL_VERSION) {
                "Octave signal package is missing or inconsistent"
            }
            val cxxRuntime = parseCxxRuntime(obj)
            require(sourcePackages.single { it.name == "libc++" }.version == cxxRuntime.packageVersion) {
                "C++ runtime package provenance does not match sourcePackages"
            }
            val cxxRecord = jniFiles.singleOrNull { it.path == cxxRuntime.path }
            require(cxxRecord?.sha256 == cxxRuntime.sha256) {
                "C++ runtime provenance does not match jniFiles"
            }
            return OctaveRuntimeManifest(
                runtimeId = runtimeId,
                octaveVersion = octaveVersion,
                bridgeVersion = bridgeVersion,
                abi = abi,
                sourcePackages = sourcePackages,
                cxxRuntime = cxxRuntime,
                files = files,
                jniFiles = jniFiles,
            )
        }

        private fun parseSourcePackages(obj: JSONObject): List<OctaveSourcePackage> {
            val array = obj.getJSONArray("sourcePackages")
            require(array.length() > 0) { "Octave runtime manifest has no source packages" }
            val seen = HashSet<String>(array.length())
            return buildList(array.length()) {
                for (index in 0 until array.length()) {
                    val item = array.getJSONObject(index)
                    val name = item.getString("name")
                    val version = item.getString("version")
                    val filename = item.getString("filename")
                    val sha256 = item.getString("sha256").lowercase()
                    require(name.isNotBlank() && version.isNotBlank() && filename.isNotBlank()) {
                        "Invalid Octave source package provenance"
                    }
                    require(seen.add(name)) { "Duplicate Octave source package: $name" }
                    require(SHA256.matches(sha256)) { "Invalid package SHA-256 for $name" }
                    add(OctaveSourcePackage(name, version, filename, sha256))
                }
            }
        }

        private fun parseCxxRuntime(obj: JSONObject): OctaveCxxRuntime {
            val cxx = obj.getJSONObject("cxxRuntime")
            val path = normalizeRelativePath(cxx.getString("path"))
            require(path == "libc++_shared.so") { "Unexpected C++ runtime path" }
            val sha256 = cxx.getString("sha256").lowercase()
            require(SHA256.matches(sha256)) { "Invalid C++ runtime SHA-256" }
            val rawPackageVersion = cxx.get("packageVersion")
            require(rawPackageVersion is String) { "Invalid C++ runtime package version type" }
            val packageVersion = rawPackageVersion
            require(packageVersion.isNotBlank()) { "Missing C++ runtime package version" }
            val markers = cxx.getJSONArray("compilerMarkers")
            val compilerMarkers = buildList(markers.length()) {
                for (index in 0 until markers.length()) {
                    add(markers.getString(index).also { require(it.isNotBlank()) })
                }
            }
            require(compilerMarkers.isNotEmpty()) { "Missing C++ compiler provenance" }
            return OctaveCxxRuntime(path, sha256, packageVersion, compilerMarkers)
        }

        private fun parseFiles(
            obj: JSONObject,
            field: String,
        ): List<OctaveRuntimeFile> {
            val arr = obj.optJSONArray(field)
            require(arr != null) { "Octave runtime manifest is missing $field" }
            val seen = HashSet<String>(arr.length())
            return buildList(arr.length()) {
                for (i in 0 until arr.length()) {
                    val item = arr.getJSONObject(i)
                    val path = normalizeRelativePath(item.getString("path"))
                    val rawSize = item.get("size")
                    val sizeDouble = (rawSize as? Number)?.toDouble()
                    require(
                        sizeDouble != null &&
                            sizeDouble.isFinite() &&
                            sizeDouble % 1.0 == 0.0 &&
                            sizeDouble in 0.0..MAX_SAFE_JSON_INTEGER.toDouble()
                    ) {
                        "Invalid runtime file size: $path"
                    }
                    val size = sizeDouble.toLong()
                    val sha256 = item.getString("sha256").lowercase()
                    require(size >= 0L) { "Negative runtime file size: $path" }
                    require(SHA256.matches(sha256)) { "Invalid SHA-256 for $path" }
                    require(seen.add(path)) { "Duplicate runtime file: $path" }
                    add(OctaveRuntimeFile(path, size, sha256))
                }
            }
        }

        internal fun normalizeRelativePath(raw: String): String {
            require(raw.isNotBlank()) { "Empty runtime file path" }
            val normalized = raw.replace('\\', '/')
            require(!normalized.startsWith('/') && !Regex("^[A-Za-z]:").containsMatchIn(normalized)) {
                "Absolute runtime path is not allowed: $raw"
            }
            val parts = normalized.split('/')
            require(parts.none { it.isBlank() || it == "." || it == ".." }) {
                "Unsafe runtime path: $raw"
            }
            return parts.joinToString("/")
        }

        const val OCTAVE_VERSION = "11.3.0"
        const val OCTAVE_PACKAGE_VERSION = "2:11.3.0"
        const val SUPPORTED_ABI = "arm64-v8a"
        const val SCHEMA_VERSION = 1
        const val SUPPORTED_BRIDGE_VERSION = 1
        const val CONTROL_VERSION = "4.2.3"
        const val SIGNAL_VERSION = "1.4.8"
        private const val MAX_SAFE_JSON_INTEGER = 9_007_199_254_740_991L
    }
}

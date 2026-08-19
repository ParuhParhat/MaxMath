#!/usr/bin/env python3
"""Static integrity gate for the packaged Android Octave runtime.

The checker intentionally uses only the Python standard library.  It verifies the
arm64 ELF dependency graph without executing Android binaries, writes the runtime
manifest consumed by OctaveInstaller, and catches C++ runtime ABI mismatches such
as an unresolved libc++ floating-point from_chars implementation.
"""

from __future__ import annotations

import argparse
import hashlib
import json
import re
import struct
import sys
from dataclasses import dataclass
from pathlib import Path
from typing import Iterable


EXPECTED_ABI = "arm64-v8a"
EXPECTED_MACHINE = 183  # EM_AARCH64
EXPECTED_INTERPRETER = "/system/bin/linker64"
EXPECTED_LOAD_ALIGNMENT = 16 * 1024
MANIFEST_NAME = "runtime-manifest.json"
OVERRIDE_LOCK_NAME = "octave-16k-overrides.lock"
OVERRIDE_FILES = (
    "libandroid-complex-math.so",
    "libsharpyuv.so",
    "libwebp.so",
    "libwebpdemux.so",
    "libwebpmux.so",
)
AAPT_DOTFILE_IGNORE_PATTERN = ".*"
GRADLE_OWNED_JNI = {
    "libchaquopy_java.so",
    "libcrypto_chaquopy.so",
    "libcrypto_python.so",
    "libmaxmath_engine.so",
    "libpython3.10.so",
    "libsqlite3_chaquopy.so",
    "libsqlite3_python.so",
    "libssl_chaquopy.so",
    "libssl_python.so",
}

SYSTEM_LIBRARIES = {
    "libandroid.so",
    "libc.so",
    "libdl.so",
    "libEGL.so",
    "libGLESv1_CM.so",
    "libGLESv2.so",
    "libjnigraphics.so",
    "liblog.so",
    "libm.so",
    "libOpenSLES.so",
    "libstdc++.so",
}

# Android's libc, rather than libc++_shared, provides these two process-runtime
# symbols.  Every other strong C++ ABI reference must resolve inside the packaged
# Octave closure.
SYSTEM_CPP_SYMBOLS = {"__cxa_atexit", "__cxa_finalize"}
CPP_SYMBOL_PREFIXES = (
    "_Z",
    "__cxa_",
    "__gxx_",
    "_Unwind_",
    "__clang_call_terminate",
    "__dynamic_cast",
)
VERSIONED_SO = re.compile(r"^.+\.so\.\d+(?:\.\d+)*$")
PRINTABLE_RUN = re.compile(rb"[ -~]{20,}")


class VerificationError(RuntimeError):
    pass


@dataclass(frozen=True)
class LockedPackage:
    name: str
    version: str
    filename: str
    sha256: str


@dataclass(frozen=True)
class RuntimeLock:
    schema_version: int
    abi: str
    termux_arch: str
    octave_version: str
    octave_package_version: str
    bridge_version: int
    repository: str
    mirror: str
    libcxx_runtime_sha256: str
    packages: tuple[LockedPackage, ...]


@dataclass(frozen=True)
class ElfInfo:
    path: Path
    machine: int
    interpreter: str | None
    soname: str | None
    needed: tuple[str, ...]
    rpath: str | None
    runpath: str | None
    defined: frozenset[str]
    undefined_strong: frozenset[str]
    load_alignments: tuple[int, ...]


def fail(message: str) -> None:
    raise VerificationError(message)


def sha256_file(path: Path) -> str:
    digest = hashlib.sha256()
    with path.open("rb") as handle:
        for chunk in iter(lambda: handle.read(1024 * 1024), b""):
            digest.update(chunk)
    return digest.hexdigest()


def parse_lock(path: Path) -> RuntimeLock:
    metadata: dict[str, str] = {}
    packages: list[LockedPackage] = []
    in_packages = False
    for line_number, raw in enumerate(path.read_text(encoding="utf-8").splitlines(), 1):
        line = raw.strip()
        if not line or line.startswith("#"):
            continue
        if line == "packages:":
            if in_packages:
                fail(f"{path}:{line_number}: duplicate packages marker")
            in_packages = True
            continue
        if not in_packages:
            if "=" not in line:
                fail(f"{path}:{line_number}: expected key=value")
            key, value = line.split("=", 1)
            if key in metadata:
                fail(f"{path}:{line_number}: duplicate key {key}")
            metadata[key] = value
            continue
        fields = raw.split("\t")
        if len(fields) != 4:
            fail(f"{path}:{line_number}: package rows require 4 tab-separated fields")
        name, version, filename, digest = fields
        if not re.fullmatch(r"[0-9a-f]{64}", digest):
            fail(f"{path}:{line_number}: invalid SHA-256 for {name}")
        packages.append(LockedPackage(name, version, filename, digest))

    required = {
        "schemaVersion",
        "abi",
        "termuxArch",
        "octaveVersion",
        "octavePackageVersion",
        "bridgeVersion",
        "repository",
        "mirror",
        "libcxxRuntimeSha256",
        "packageCount",
    }
    missing = sorted(required - metadata.keys())
    if missing:
        fail(f"{path}: missing lock metadata: {', '.join(missing)}")
    if int(metadata["packageCount"]) != len(packages):
        fail(f"{path}: packageCount does not match package rows")
    names = [package.name for package in packages]
    if len(names) != len(set(names)):
        fail(f"{path}: duplicate package names")
    package_by_name = {package.name: package for package in packages}
    if "octave" not in package_by_name or "libc++" not in package_by_name:
        fail(f"{path}: octave and libc++ must both be locked")
    if package_by_name["octave"].version != metadata["octavePackageVersion"]:
        fail(f"{path}: octave package version does not match metadata")
    if not re.fullmatch(r"[0-9a-f]{64}", metadata["libcxxRuntimeSha256"]):
        fail(f"{path}: invalid libcxxRuntimeSha256")

    return RuntimeLock(
        schema_version=int(metadata["schemaVersion"]),
        abi=metadata["abi"],
        termux_arch=metadata["termuxArch"],
        octave_version=metadata["octaveVersion"],
        octave_package_version=metadata["octavePackageVersion"],
        bridge_version=int(metadata["bridgeVersion"]),
        repository=metadata["repository"],
        mirror=metadata["mirror"],
        libcxx_runtime_sha256=metadata["libcxxRuntimeSha256"],
        packages=tuple(packages),
    )


def parse_forge_lock(path: Path) -> tuple[LockedPackage, ...]:
    metadata: dict[str, str] = {}
    packages: list[LockedPackage] = []
    in_packages = False
    for line_number, raw in enumerate(path.read_text(encoding="utf-8").splitlines(), 1):
        line = raw.strip()
        if not line or line.startswith("#"):
            continue
        if line == "packages:":
            in_packages = True
            continue
        if not in_packages:
            if "=" not in line:
                fail(f"{path}:{line_number}: expected key=value")
            key, value = line.split("=", 1)
            metadata[key] = value
            continue
        fields = raw.split("\t")
        if len(fields) != 5:
            fail(f"{path}:{line_number}: Forge rows require 5 tab-separated fields")
        name, version, filename, url, digest = fields
        if not url.startswith("https://github.com/gnu-octave/"):
            fail(f"{path}:{line_number}: Forge source must use the official GNU Octave GitHub org")
        if not re.fullmatch(r"[0-9a-f]{64}", digest):
            fail(f"{path}:{line_number}: invalid SHA-256 for {name}")
        packages.append(LockedPackage(name, version, filename, digest))
    required = {"schemaVersion", "abi", "octaveVersion", "octaveApiVersion", "packageCount"}
    missing = sorted(required - metadata.keys())
    if missing:
        fail(f"{path}: missing Forge lock metadata: {', '.join(missing)}")
    if metadata["schemaVersion"] != "1" or metadata["abi"] != EXPECTED_ABI:
        fail(f"{path}: Forge lock must use schema 1 arm64-v8a")
    if metadata["octaveVersion"] != "11.3.0" or metadata["octaveApiVersion"] != "api-v61":
        fail(f"{path}: Forge lock is incompatible with Octave 11.3.0/api-v61")
    if int(metadata["packageCount"]) != len(packages):
        fail(f"{path}: Forge packageCount does not match package rows")
    by_name = {package.name: package for package in packages}
    if set(by_name) != {"control", "signal"}:
        fail(f"{path}: Forge lock must contain exactly control and signal")
    if by_name["control"].version != "4.2.3" or by_name["signal"].version != "1.4.8":
        fail(f"{path}: unsupported control/signal package version")
    return tuple(packages)


def parse_override_lock(path: Path) -> dict[str, str]:
    values: dict[str, str] = {}
    for line_number, raw in enumerate(path.read_text(encoding="utf-8").splitlines(), 1):
        line = raw.strip()
        if not line or line.startswith("#"):
            continue
        if "=" not in line:
            fail(f"{path}:{line_number}: expected key=value")
        key, value = line.split("=", 1)
        if key in values:
            fail(f"{path}:{line_number}: duplicate key {key}")
        values[key] = value
    required = {
        "schemaVersion",
        "abi",
        "androidApi",
        "ndkVersion",
        "pageSize",
        "complexMathVersion",
        "complexMathUrl",
        "complexMathSha256",
        "complexMathNamespaceUrl",
        "complexMathNamespaceSha256",
        "libwebpVersion",
        "libwebpUrl",
        "libwebpSha256",
    }
    missing = sorted(required - values.keys())
    if missing:
        fail(f"{path}: missing override metadata: {', '.join(missing)}")
    if values["schemaVersion"] != "1" or values["abi"] != EXPECTED_ABI:
        fail(f"{path}: unsupported schema or ABI")
    if values["androidApi"] != "26" or values["pageSize"] != str(EXPECTED_LOAD_ALIGNMENT):
        fail(f"{path}: overrides must target Android API 26 with 16 KiB pages")
    for key in ("complexMathSha256", "complexMathNamespaceSha256", "libwebpSha256"):
        if re.fullmatch(r"[0-9a-f]{64}", values[key]) is None:
            fail(f"{path}: invalid SHA-256 in {key}")
    for key in ("complexMathUrl", "complexMathNamespaceUrl", "libwebpUrl"):
        if not values[key].startswith("https://"):
            fail(f"{path}: {key} must use HTTPS")
    return values


def c_string(data: bytes, offset: int) -> str:
    if offset < 0 or offset >= len(data):
        fail(f"invalid ELF string offset {offset}")
    end = data.find(b"\0", offset)
    if end < 0:
        fail("unterminated ELF string")
    return data[offset:end].decode("utf-8", errors="strict")


def parse_elf(path: Path) -> ElfInfo | None:
    data = path.read_bytes()
    if len(data) < 64 or data[:4] != b"\x7fELF":
        return None
    if data[4] != 2 or data[5] != 1:
        fail(f"{path}: expected ELF64 little-endian")

    machine = struct.unpack_from("<H", data, 18)[0]
    program_offset = struct.unpack_from("<Q", data, 32)[0]
    section_offset = struct.unpack_from("<Q", data, 40)[0]
    program_entry_size = struct.unpack_from("<H", data, 54)[0]
    program_count = struct.unpack_from("<H", data, 56)[0]
    section_entry_size = struct.unpack_from("<H", data, 58)[0]
    section_count = struct.unpack_from("<H", data, 60)[0]

    loads: list[tuple[int, int, int]] = []
    load_alignments: list[int] = []
    dynamic: tuple[int, int] | None = None
    interpreter: str | None = None
    for index in range(program_count):
        offset = program_offset + index * program_entry_size
        if offset + 56 > len(data):
            fail(f"{path}: truncated program header")
        kind, _, file_offset, virtual_address, _, file_size, _, alignment = struct.unpack_from(
            "<IIQQQQQQ", data, offset
        )
        if kind == 1:  # PT_LOAD
            loads.append((virtual_address, file_offset, file_size))
            load_alignments.append(alignment)
        elif kind == 2:  # PT_DYNAMIC
            dynamic = (file_offset, file_size)
        elif kind == 3:  # PT_INTERP
            raw = data[file_offset : file_offset + file_size]
            interpreter = raw.rstrip(b"\0").decode("ascii")

    def virtual_to_file(virtual_address: int) -> int:
        for load_address, file_offset, file_size in loads:
            if load_address <= virtual_address < load_address + file_size:
                return file_offset + virtual_address - load_address
        fail(f"{path}: dynamic string table is outside PT_LOAD")

    needed_offsets: list[int] = []
    string_table_address: int | None = None
    soname_offset: int | None = None
    rpath_offset: int | None = None
    runpath_offset: int | None = None
    if dynamic is not None:
        offset, size = dynamic
        end = min(offset + size, len(data))
        while offset + 16 <= end:
            tag, value = struct.unpack_from("<qQ", data, offset)
            offset += 16
            if tag == 0:
                break
            if tag == 1:
                needed_offsets.append(value)
            elif tag == 5:
                string_table_address = value
            elif tag == 14:
                soname_offset = value
            elif tag == 15:
                rpath_offset = value
            elif tag == 29:
                runpath_offset = value

    needed: tuple[str, ...] = ()
    soname = rpath = runpath = None
    if string_table_address is not None:
        string_table = virtual_to_file(string_table_address)
        needed = tuple(c_string(data, string_table + value) for value in needed_offsets)
        if soname_offset is not None:
            soname = c_string(data, string_table + soname_offset)
        if rpath_offset is not None:
            rpath = c_string(data, string_table + rpath_offset)
        if runpath_offset is not None:
            runpath = c_string(data, string_table + runpath_offset)

    sections: list[tuple[int, int, int, int, int]] = []
    for index in range(section_count):
        offset = section_offset + index * section_entry_size
        if offset + 64 > len(data):
            fail(f"{path}: truncated section header")
        _, kind, _, _, file_offset, size, link, _, _, entry_size = struct.unpack_from(
            "<IIQQQQIIQQ", data, offset
        )
        sections.append((kind, file_offset, size, link, entry_size))

    defined: set[str] = set()
    undefined_strong: set[str] = set()
    for kind, file_offset, size, link, entry_size in sections:
        if kind != 11:  # SHT_DYNSYM
            continue
        if link >= len(sections):
            fail(f"{path}: invalid dynamic string-table link")
        _, strings_offset, strings_size, _, _ = sections[link]
        strings = data[strings_offset : strings_offset + strings_size]
        entry_size = entry_size or 24
        for symbol_offset in range(file_offset, file_offset + size, entry_size):
            if symbol_offset + 24 > len(data):
                fail(f"{path}: truncated dynamic symbol table")
            name_offset, info, _, section_index, _, _ = struct.unpack_from(
                "<IBBHQQ", data, symbol_offset
            )
            binding = info >> 4
            if binding not in (1, 2):  # STB_GLOBAL, STB_WEAK
                continue
            name = c_string(strings, name_offset)
            if not name:
                continue
            if section_index == 0:
                if binding == 1:
                    undefined_strong.add(name)
            else:
                defined.add(name)

    return ElfInfo(
        path=path,
        machine=machine,
        interpreter=interpreter,
        soname=soname,
        needed=needed,
        rpath=rpath,
        runpath=runpath,
        defined=frozenset(defined),
        undefined_strong=frozenset(undefined_strong),
        load_alignments=tuple(load_alignments),
    )


def all_files(root: Path) -> Iterable[Path]:
    # Path ordering follows host-platform semantics (WindowsPath is
    # case-insensitive), which made a WSL-generated manifest fail verification
    # under Windows despite identical files. Sort explicit POSIX strings so the
    # runtime identity is byte-for-byte stable on every supported host.
    return sorted(
        (path for path in root.rglob("*") if path.is_file()),
        key=lambda path: path.relative_to(root).as_posix(),
    )


def file_record(path: Path, root: Path) -> dict[str, object]:
    return {
        "path": path.relative_to(root).as_posix(),
        "size": path.stat().st_size,
        "sha256": sha256_file(path),
    }


def canonical_json(value: object) -> bytes:
    return json.dumps(value, ensure_ascii=False, sort_keys=True, separators=(",", ":")).encode(
        "utf-8"
    )


def is_cpp_symbol(symbol: str) -> bool:
    return symbol.startswith(CPP_SYMBOL_PREFIXES)


def build_closure(
    entry: ElfInfo,
    plugins: list[ElfInfo],
    jni_by_name: dict[str, ElfInfo],
) -> tuple[list[ElfInfo], list[str]]:
    errors: list[str] = []
    reachable: dict[str, ElfInfo] = {entry.path.name: entry}
    queue: list[ElfInfo] = [entry, *plugins]
    visited: set[Path] = set()
    while queue:
        elf = queue.pop(0)
        if elf.path in visited:
            continue
        visited.add(elf.path)
        for dependency in elf.needed:
            if dependency in SYSTEM_LIBRARIES:
                continue
            target = jni_by_name.get(dependency)
            if target is None:
                errors.append(f"{elf.path}: missing DT_NEEDED {dependency}")
                continue
            if dependency not in reachable:
                reachable[dependency] = target
                queue.append(target)
    return [reachable[name] for name in sorted(reachable)], errors


def manifest_payload(
    lock: RuntimeLock,
    forge_packages: tuple[LockedPackage, ...],
    override_lock: dict[str, str],
    override_lock_path: Path,
    assets: Path,
    jni: Path,
    closure: list[ElfInfo],
) -> dict[str, object]:
    asset_records = [
        file_record(path, assets)
        for path in all_files(assets)
        if path.name != MANIFEST_NAME
    ]
    jni_records = [file_record(elf.path, jni) for elf in closure]
    libcxx_package = next(package for package in lock.packages if package.name == "libc++")
    libcxx_path = jni / "libc++_shared.so"
    compiler_markers = sorted(
        {
            text.decode("ascii", errors="ignore")[:512]
            for text in PRINTABLE_RUN.findall(libcxx_path.read_bytes())
            if b"clang version" in text.lower()
        }
    )
    if not compiler_markers:
        fail(f"{libcxx_path}: compiler provenance marker is missing")
    override_paths = [jni / name for name in OVERRIDE_FILES]
    missing_overrides = [path.name for path in override_paths if not path.is_file()]
    if missing_overrides:
        fail(f"missing 16 KiB native overrides: {', '.join(missing_overrides)}")
    identity: dict[str, object] = {
        "octaveVersion": lock.octave_version,
        "bridgeVersion": lock.bridge_version,
        "abi": lock.abi,
        "sourcePackages": [
            {
                "name": package.name,
                "version": package.version,
                "filename": package.filename,
                "sha256": package.sha256,
            }
            for package in (*lock.packages, *forge_packages)
        ],
        "cxxRuntime": {
            "path": "libc++_shared.so",
            "sha256": sha256_file(libcxx_path),
            "packageVersion": libcxx_package.version,
            "compilerMarkers": compiler_markers,
        },
        "nativeOverrides": {
            "lockSha256": sha256_file(override_lock_path),
            "androidApi": int(override_lock["androidApi"]),
            "ndkVersion": override_lock["ndkVersion"],
            "pageSize": int(override_lock["pageSize"]),
            "sources": [
                {
                    "name": "libandroid-complex-math",
                    "version": override_lock["complexMathVersion"],
                    "url": override_lock["complexMathUrl"],
                    "sha256": override_lock["complexMathSha256"],
                    "namespaceUrl": override_lock["complexMathNamespaceUrl"],
                    "namespaceSha256": override_lock["complexMathNamespaceSha256"],
                },
                {
                    "name": "libwebp",
                    "version": override_lock["libwebpVersion"],
                    "url": override_lock["libwebpUrl"],
                    "sha256": override_lock["libwebpSha256"],
                },
            ],
            "files": [file_record(path, jni) for path in override_paths],
        },
        "files": asset_records,
        "jniFiles": jni_records,
    }
    runtime_id = "sha256:" + hashlib.sha256(canonical_json(identity)).hexdigest()
    return {"schemaVersion": 1, "runtimeId": runtime_id, **identity}


def verify_manifest(path: Path, expected: dict[str, object]) -> list[str]:
    errors: list[str] = []
    try:
        actual = json.loads(path.read_text(encoding="utf-8"))
    except (OSError, json.JSONDecodeError) as error:
        return [f"{path}: cannot read runtime manifest: {error}"]
    for field in (
        "runtimeId",
        "octaveVersion",
        "bridgeVersion",
        "abi",
        "sourcePackages",
        "cxxRuntime",
        "nativeOverrides",
        "files",
        "jniFiles",
    ):
        if field not in actual:
            errors.append(f"{path}: missing field {field}")
    if actual != expected:
        errors.append(f"{path}: manifest content or runtimeId is stale")
    return errors


def verify_android_asset_configuration(
    root: Path,
    asset_records: list[dict[str, object]],
) -> list[str]:
    """Ensure AAPT will not silently drop manifest-owned hidden runtime files."""
    hidden_assets = sorted(
        str(record["path"])
        for record in asset_records
        if any(part.startswith(".") for part in Path(str(record["path"])).parts)
    )
    if not hidden_assets:
        return []

    gradle_path = root / "app" / "build.gradle.kts"
    try:
        gradle = gradle_path.read_text(encoding="utf-8")
    except OSError as error:
        return [f"{gradle_path}: cannot verify AAPT asset rules: {error}"]

    configured = re.findall(r'ignoreAssetsPattern\s*=\s*"([^"]*)"', gradle)
    if not configured:
        return [
            f"{gradle_path}: manifest owns {len(hidden_assets)} hidden assets but "
            "AGP's default AAPT pattern '.*' removes them"
        ]
    effective_patterns = configured[-1].split(":")
    if AAPT_DOTFILE_IGNORE_PATTERN in effective_patterns:
        return [
            f"{gradle_path}: ignoreAssetsPattern still contains '.*' and would remove "
            f"manifest asset {hidden_assets[0]}"
        ]
    return []


def main() -> int:
    parser = argparse.ArgumentParser()
    parser.add_argument(
        "--root",
        type=Path,
        default=Path(__file__).resolve().parents[1],
        help="repository root (defaults to the parent of native/)",
    )
    parser.add_argument(
        "--write-manifest",
        action="store_true",
        help="write a deterministic runtime-manifest.json before verification",
    )
    parser.add_argument(
        "--lock-file",
        type=Path,
        help="override octave-termux.lock (used by transactional packagers)",
    )
    parser.add_argument(
        "--assets-dir",
        type=Path,
        help="override the packaged assets/octave directory",
    )
    parser.add_argument(
        "--jni-dir",
        type=Path,
        help="override the packaged arm64-v8a jniLibs directory",
    )
    parser.add_argument(
        "--lock-only",
        action="store_true",
        help="validate only octave-termux.lock (for source-only CI checkouts)",
    )
    args = parser.parse_args()

    root = args.root.resolve()
    lock_path = (args.lock_file or root / "native" / "octave-termux.lock").resolve()
    assets = (args.assets_dir or root / "app" / "src" / "main" / "assets" / "octave").resolve()
    jni = (args.jni_dir or root / "app" / "src" / "main" / "jniLibs" / EXPECTED_ABI).resolve()
    manifest_path = assets / MANIFEST_NAME

    try:
        lock = parse_lock(lock_path)
        forge_packages = parse_forge_lock(root / "native" / "octave-forge.lock")
        override_lock_path = root / "native" / OVERRIDE_LOCK_NAME
        override_lock = parse_override_lock(override_lock_path)
        if lock.schema_version != 1:
            fail(f"{lock_path}: unsupported schemaVersion {lock.schema_version}")
        if lock.abi != EXPECTED_ABI or lock.termux_arch != "aarch64":
            fail(f"{lock_path}: runtime must be arm64-v8a/aarch64")
        if lock.octave_version != "11.3.0" or lock.octave_package_version != "2:11.3.0":
            fail(f"{lock_path}: Octave must remain pinned to 11.3.0")
        if args.lock_only:
            print(
                "Octave lock verification passed: "
                f"{len(lock.packages)} Termux + {len(forge_packages)} Forge packages"
            )
            return 0
        if not assets.is_dir() or not jni.is_dir():
            fail("packaged Octave assets or arm64-v8a jniLibs are missing")

        asset_paths = list(all_files(assets))
        required_signal_assets = {
            "usr/share/octave/packages/control-4.2.3/packinfo/DESCRIPTION",
            "usr/share/octave/packages/signal-1.4.8/packinfo/DESCRIPTION",
            "usr/share/octave/packages/signal-1.4.8/hilbert.m",
            "usr/share/octave/packages/signal-1.4.8/butter.m",
            "usr/share/octave/packages/signal-1.4.8/filtfilt.m",
            "usr/share/octave/packages/signal-1.4.8/findpeaks.m",
            "usr/share/octave/octave-forge-manifest.json",
            "usr/share/octave/octave-forge.lock.sha256",
        }
        actual_asset_names = {path.relative_to(assets).as_posix() for path in asset_paths}
        missing_signal_assets = sorted(required_signal_assets - actual_asset_names)
        if missing_signal_assets:
            fail("packaged Signal runtime is incomplete: " + ", ".join(missing_signal_assets))
        signal_oct_root = (
            "usr/lib/octave/packages/signal-1.4.8/"
            "aarch64-unknown-linux-android"
        )
        expected_signal_modules = {
            f"{signal_oct_root}/{name}"
            for name in (
                "__fwht__.oct",
                "__ultrwin__.oct",
                "cl2bp.oct",
                "firpm.oct",
                "medfilt1.oct",
                "remez.oct",
                "sosfilt.oct",
                "upfirdn.oct",
            )
        }
        missing_signal_modules = sorted(expected_signal_modules - actual_asset_names)
        if missing_signal_modules:
            fail("packaged Signal native modules are incomplete: " + ", ".join(missing_signal_modules))
        forbidden_x86 = [path for path in assets.rglob("*") if "x86_64" in path.as_posix()]
        if forbidden_x86:
            fail(f"x86_64 Octave assets are forbidden: {forbidden_x86[0]}")
        x86_jni = root / "app" / "src" / "main" / "jniLibs" / "x86_64"
        if x86_jni.exists():
            fail(f"x86_64 JNI directory is forbidden for the arm64-only runtime: {x86_jni}")
        duplicate_gradle_jni = sorted(path.name for path in jni.iterdir() if path.name in GRADLE_OWNED_JNI)
        if duplicate_gradle_jni:
            fail(
                "Gradle-owned JNI libraries must not also be stored in app jniLibs: "
                + ", ".join(duplicate_gradle_jni)
            )

        jni_infos: list[ElfInfo] = []
        for path in sorted(jni.iterdir()):
            if not path.is_file():
                continue
            info = parse_elf(path)
            if info is not None:
                jni_infos.append(info)
        jni_by_name = {info.path.name: info for info in jni_infos}
        for info in jni_infos:
            for dependency in info.needed:
                if (
                    dependency not in SYSTEM_LIBRARIES
                    and dependency not in GRADLE_OWNED_JNI
                    and dependency not in jni_by_name
                ):
                    fail(f"{info.path}: missing packaged DT_NEEDED {dependency}")
        entry = jni_by_name.get("liboctavebin.so")
        if entry is None:
            fail(f"{jni}: liboctavebin.so is missing or not ELF")

        plugins: list[ElfInfo] = []
        for path in asset_paths:
            if path.name == MANIFEST_NAME:
                continue
            info = parse_elf(path)
            if info is not None:
                plugins.append(info)
        if not plugins:
            fail(f"{assets}: no packaged .oct ELF plugins found")
        non_oct_plugins = [info.path for info in plugins if info.path.suffix != ".oct"]
        if non_oct_plugins:
            fail(f"unexpected ELF asset outside .oct plugins: {non_oct_plugins[0]}")
        signal_entry_symbols = {
            "__fwht__.oct": "G__fwht__",
            "__ultrwin__.oct": "G__ultrwin__",
            "cl2bp.oct": "Gcl2bp",
            "firpm.oct": "Gfirpm",
            "medfilt1.oct": "Gmedfilt1",
            "remez.oct": "Gremez",
            "sosfilt.oct": "Gsosfilt",
            "upfirdn.oct": "Gupfirdn",
        }
        signal_plugins = {
            info.path.name: info
            for info in plugins
            if signal_oct_root in info.path.relative_to(assets).as_posix()
        }
        for filename, symbol in signal_entry_symbols.items():
            info = signal_plugins.get(filename)
            if info is None or symbol not in info.defined:
                fail(f"Signal module {filename} does not export Octave entry {symbol}")

        closure, errors = build_closure(entry, plugins, jni_by_name)
        if errors:
            fail("\n".join(errors))

        expected_manifest = manifest_payload(
            lock,
            forge_packages,
            override_lock,
            override_lock_path,
            assets,
            jni,
            closure,
        )
        if args.write_manifest:
            manifest_path.write_text(
                json.dumps(expected_manifest, ensure_ascii=False, indent=2) + "\n",
                encoding="utf-8",
            )

        errors = verify_manifest(manifest_path, expected_manifest)
        errors.extend(
            verify_android_asset_configuration(
                root,
                expected_manifest["files"],
            )
        )
        # Validate every packaged JNI consumer, including preserved Maxima/Chaquopy libraries;
        # the manifest still owns only the Octave-reachable closure.
        checked_elves = [*jni_infos, *plugins]
        for elf in checked_elves:
            if elf.machine != EXPECTED_MACHINE:
                errors.append(f"{elf.path}: expected AArch64 ELF (e_machine=183)")
            if not elf.load_alignments:
                errors.append(f"{elf.path}: ELF has no PT_LOAD segments")
            elif any(alignment < EXPECTED_LOAD_ALIGNMENT for alignment in elf.load_alignments):
                rendered = ", ".join(f"0x{alignment:x}" for alignment in elf.load_alignments)
                errors.append(
                    f"{elf.path}: PT_LOAD alignment [{rendered}] is below "
                    f"0x{EXPECTED_LOAD_ALIGNMENT:x} required for 16 KiB Android pages"
                )
            if elf.rpath or elf.runpath:
                errors.append(f"{elf.path}: RPATH/RUNPATH must be removed")
        if entry.interpreter != EXPECTED_INTERPRETER:
            errors.append(
                f"{entry.path}: interpreter {entry.interpreter!r}, expected {EXPECTED_INTERPRETER!r}"
            )
        for elf in closure:
            name = elf.path.name
            if VERSIONED_SO.match(name):
                errors.append(f"{elf.path}: versioned .so filename is not APK-safe")
            if name != "liboctavebin.so" and elf.soname and elf.soname != name:
                errors.append(f"{elf.path}: SONAME {elf.soname!r} does not match filename")

        libcxx = jni_by_name.get("libc++_shared.so")
        alternate_cxx_runtimes = sorted(
            info.path
            for info in jni_infos
            if (
                ("libc++" in info.path.name or "cxx" in info.path.name.lower())
                and info.path.name != "libc++_shared.so"
            )
        )
        if alternate_cxx_runtimes:
            errors.append(
                "multiple C++ runtimes are forbidden: "
                + ", ".join(str(path) for path in alternate_cxx_runtimes)
            )
        alternate_cxx_needed = sorted(
            (elf.path, needed)
            for elf in checked_elves
            for needed in elf.needed
            if ("libc++" in needed or "cxx" in needed.lower())
            and needed != "libc++_shared.so"
        )
        for path, needed in alternate_cxx_needed:
            errors.append(f"{path}: alternate C++ runtime dependency {needed}")
        if libcxx is None or libcxx not in closure:
            errors.append("Termux libc++_shared.so is not in the reachable Octave closure")
        elif sha256_file(libcxx.path) != lock.libcxx_runtime_sha256:
            errors.append(
                f"{libcxx.path}: SHA-256 does not match locked Termux libc++ runtime"
            )

        def provider_closure(consumer: ElfInfo) -> set[str]:
            providers: set[str] = set()
            pending = list(consumer.needed)
            visited_names: set[str] = set()
            while pending:
                name = pending.pop()
                if name in visited_names or name in SYSTEM_LIBRARIES:
                    continue
                visited_names.add(name)
                provider = jni_by_name.get(name)
                if provider is None:
                    continue
                providers.update(provider.defined)
                pending.extend(provider.needed)
            return providers

        unresolved: list[tuple[Path, str]] = []
        for elf in checked_elves:
            providers = provider_closure(elf)
            for symbol in elf.undefined_strong:
                if (
                    is_cpp_symbol(symbol)
                    and symbol not in providers
                    and symbol not in SYSTEM_CPP_SYMBOLS
                ):
                    unresolved.append((elf.path, symbol))
        for path, symbol in sorted(unresolved, key=lambda item: (str(item[0]), item[1])):
            errors.append(f"{path}: unresolved strong C++ symbol {symbol}")

        if errors:
            raise VerificationError("\n".join(errors))

        print(
            "Octave runtime verification passed: "
            f"{len(closure)} JNI ELF, {len(plugins)} .oct ELF, "
            f"runtimeId={expected_manifest['runtimeId']}"
        )
        return 0
    except (OSError, ValueError, struct.error, VerificationError) as error:
        print(f"Octave runtime verification failed:\n{error}", file=sys.stderr)
        return 1


if __name__ == "__main__":
    raise SystemExit(main())

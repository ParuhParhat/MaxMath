#!/usr/bin/env python3
"""Verify that an assembled APK contains the complete Octave runtime manifest.

The source-runtime verifier cannot observe AAPT filtering.  This artifact-level
gate reads the manifest back from the APK and verifies every owned asset and JNI
file by path, size, and SHA-256.
"""

from __future__ import annotations

import argparse
import hashlib
import json
import re
import struct
import sys
import tempfile
import zipfile
from dataclasses import dataclass
from pathlib import Path, PurePosixPath


EXPECTED_ABI = "arm64-v8a"
ASSET_ROOT = "assets/octave"
MANIFEST_ENTRY = f"{ASSET_ROOT}/runtime-manifest.json"
SHA256 = re.compile(r"[0-9a-f]{64}")
EXPECTED_LOAD_ALIGNMENT = 16 * 1024


class VerificationError(RuntimeError):
    pass


@dataclass(frozen=True)
class FileRecord:
    path: str
    size: int
    sha256: str


@dataclass(frozen=True)
class VerificationSummary:
    runtime_id: str
    assets: int
    jni_files: int
    native_files: int


def parse_record(value: object, label: str) -> FileRecord:
    if not isinstance(value, dict):
        raise VerificationError(f"{label}: expected an object")
    path = value.get("path")
    size = value.get("size")
    digest = value.get("sha256")
    if not isinstance(path, str) or not path:
        raise VerificationError(f"{label}.path: expected a non-empty string")
    normalized = PurePosixPath(path)
    if normalized.is_absolute() or ".." in normalized.parts or normalized.as_posix() != path:
        raise VerificationError(f"{label}.path: unsafe or non-normalized path {path!r}")
    if isinstance(size, bool) or not isinstance(size, int) or size < 0:
        raise VerificationError(f"{label}.size: expected a non-negative integer")
    if not isinstance(digest, str) or SHA256.fullmatch(digest) is None:
        raise VerificationError(f"{label}.sha256: expected 64 lowercase hexadecimal characters")
    return FileRecord(path=path, size=size, sha256=digest)


def parse_records(manifest: dict[str, object], field: str) -> list[FileRecord]:
    raw = manifest.get(field)
    if not isinstance(raw, list) or not raw:
        raise VerificationError(f"runtime manifest {field}: expected a non-empty array")
    records = [parse_record(value, f"{field}[{index}]") for index, value in enumerate(raw)]
    paths = [record.path for record in records]
    duplicates = sorted({path for path in paths if paths.count(path) > 1})
    if duplicates:
        raise VerificationError(f"runtime manifest {field}: duplicate paths {duplicates[:8]}")
    return records


def hash_entry(archive: zipfile.ZipFile, info: zipfile.ZipInfo) -> str:
    digest = hashlib.sha256()
    with archive.open(info, "r") as handle:
        for chunk in iter(lambda: handle.read(1024 * 1024), b""):
            digest.update(chunk)
    return digest.hexdigest()


def elf_load_alignments(value: bytes, label: str) -> tuple[int, ...]:
    if len(value) < 64 or value[:4] != b"\x7fELF":
        raise VerificationError(f"{label}: native-library entry is not ELF")
    if value[4] != 2 or value[5] != 1:
        raise VerificationError(f"{label}: expected ELF64 little-endian")
    program_offset = struct.unpack_from("<Q", value, 32)[0]
    program_entry_size = struct.unpack_from("<H", value, 54)[0]
    program_count = struct.unpack_from("<H", value, 56)[0]
    if program_entry_size < 56:
        raise VerificationError(f"{label}: invalid program-header entry size")
    if program_offset + program_entry_size * program_count > len(value):
        raise VerificationError(f"{label}: truncated program headers")
    alignments: list[int] = []
    for index in range(program_count):
        offset = program_offset + index * program_entry_size
        kind, _, _, _, _, _, _, alignment = struct.unpack_from("<IIQQQQQQ", value, offset)
        if kind == 1:  # PT_LOAD
            alignments.append(alignment)
    if not alignments:
        raise VerificationError(f"{label}: ELF has no PT_LOAD segments")
    return tuple(alignments)


def minimal_elf(load_alignment: int) -> bytes:
    value = bytearray(64 + 56)
    value[:16] = b"\x7fELF\x02\x01\x01" + b"\0" * 9
    struct.pack_into("<H", value, 16, 3)  # ET_DYN
    struct.pack_into("<H", value, 18, 183)  # EM_AARCH64
    struct.pack_into("<I", value, 20, 1)
    struct.pack_into("<Q", value, 32, 64)
    struct.pack_into("<H", value, 52, 64)
    struct.pack_into("<H", value, 54, 56)
    struct.pack_into("<H", value, 56, 1)
    struct.pack_into(
        "<IIQQQQQQ",
        value,
        64,
        1,
        4,
        0,
        0,
        0,
        len(value),
        len(value),
        load_alignment,
    )
    return bytes(value)


def verify_record(
    archive: zipfile.ZipFile,
    entries: dict[str, zipfile.ZipInfo],
    entry_name: str,
    record: FileRecord,
) -> list[str]:
    info = entries.get(entry_name)
    if info is None:
        return [f"missing={entry_name}"]
    errors: list[str] = []
    if info.file_size != record.size:
        errors.append(f"{entry_name}: size={info.file_size}, expected={record.size}")
    digest = hash_entry(archive, info)
    if digest != record.sha256:
        errors.append(f"{entry_name}: SHA-256={digest}, expected={record.sha256}")
    return errors


def verify_apk(apk: Path) -> tuple[VerificationSummary | None, list[str]]:
    errors: list[str] = []
    try:
        with zipfile.ZipFile(apk) as archive:
            infos = [info for info in archive.infolist() if not info.is_dir()]
            names = [info.filename for info in infos]
            duplicate_entries = sorted({name for name in names if names.count(name) > 1})
            if duplicate_entries:
                errors.append(f"duplicate APK entries={duplicate_entries[:8]}")
            entries = {info.filename: info for info in infos}
            manifest_info = entries.get(MANIFEST_ENTRY)
            if manifest_info is None:
                raise VerificationError(f"{apk}: {MANIFEST_ENTRY} is missing")
            try:
                manifest = json.loads(archive.read(manifest_info).decode("utf-8"))
            except (UnicodeDecodeError, json.JSONDecodeError) as error:
                raise VerificationError(f"{MANIFEST_ENTRY}: invalid UTF-8 JSON: {error}") from error
            if not isinstance(manifest, dict):
                raise VerificationError(f"{MANIFEST_ENTRY}: expected a JSON object")
            if manifest.get("abi") != EXPECTED_ABI:
                raise VerificationError(
                    f"{MANIFEST_ENTRY}: ABI {manifest.get('abi')!r}, expected {EXPECTED_ABI!r}"
                )
            runtime_id = manifest.get("runtimeId")
            if not isinstance(runtime_id, str) or not runtime_id.startswith("sha256:"):
                raise VerificationError(f"{MANIFEST_ENTRY}: invalid runtimeId")

            asset_records = parse_records(manifest, "files")
            jni_records = parse_records(manifest, "jniFiles")
            native_overrides = manifest.get("nativeOverrides")
            if not isinstance(native_overrides, dict):
                raise VerificationError("runtime manifest nativeOverrides: expected an object")
            if native_overrides.get("pageSize") != EXPECTED_LOAD_ALIGNMENT:
                raise VerificationError(
                    "runtime manifest nativeOverrides.pageSize must be 16384"
                )
            override_records = parse_records(native_overrides, "files")
            expected_assets = {
                f"{ASSET_ROOT}/{record.path}": record for record in asset_records
            }
            actual_assets = {
                name
                for name in entries
                if name.startswith(f"{ASSET_ROOT}/") and name != MANIFEST_ENTRY
            }
            missing_assets = sorted(expected_assets.keys() - actual_assets)
            extra_assets = sorted(actual_assets - expected_assets.keys())
            if missing_assets:
                errors.append(f"missing assets={missing_assets[:8]}")
            if extra_assets:
                errors.append(f"extra assets={extra_assets[:8]}")
            for entry_name in sorted(expected_assets.keys() & actual_assets):
                errors.extend(
                    verify_record(archive, entries, entry_name, expected_assets[entry_name])
                )

            for record in jni_records:
                entry_name = f"lib/{EXPECTED_ABI}/{record.path}"
                errors.extend(verify_record(archive, entries, entry_name, record))
            for record in override_records:
                entry_name = f"lib/{EXPECTED_ABI}/{record.path}"
                errors.extend(verify_record(archive, entries, entry_name, record))
            native_entries = sorted(
                name for name in entries if name.startswith(f"lib/{EXPECTED_ABI}/")
            )
            for entry_name in native_entries:
                try:
                    alignments = elf_load_alignments(archive.read(entries[entry_name]), entry_name)
                    if any(alignment < EXPECTED_LOAD_ALIGNMENT for alignment in alignments):
                        rendered = ", ".join(f"0x{alignment:x}" for alignment in alignments)
                        errors.append(
                            f"{entry_name}: PT_LOAD alignment [{rendered}] is below "
                            f"0x{EXPECTED_LOAD_ALIGNMENT:x} required for 16 KiB Android pages"
                        )
                except (OSError, struct.error, VerificationError) as error:
                    errors.append(str(error))
            forbidden_abis = sorted(
                name
                for name in entries
                if name.startswith("lib/") and not name.startswith(f"lib/{EXPECTED_ABI}/")
            )
            if forbidden_abis:
                errors.append(f"non-arm64 JNI entries={forbidden_abis[:8]}")

            return (
                VerificationSummary(
                    runtime_id=runtime_id,
                    assets=len(asset_records),
                    jni_files=len(jni_records),
                    native_files=len(native_entries),
                ),
                errors,
            )
    except (OSError, zipfile.BadZipFile, VerificationError) as error:
        return None, [str(error)]


def sha256_bytes(value: bytes) -> str:
    return hashlib.sha256(value).hexdigest()


def self_test() -> None:
    asset = b"required hidden metadata\n"
    jni = minimal_elf(EXPECTED_LOAD_ALIGNMENT)
    bad_jni = minimal_elf(4096)
    manifest = {
        "schemaVersion": 1,
        "runtimeId": "sha256:" + "a" * 64,
        "abi": EXPECTED_ABI,
        "files": [
            {
                "path": "usr/share/octave/11.3.0/m/audio/.oct-config",
                "size": len(asset),
                "sha256": sha256_bytes(asset),
            }
        ],
        "jniFiles": [
            {
                "path": "liboctavebin.so",
                "size": len(jni),
                "sha256": sha256_bytes(jni),
            }
        ],
        "nativeOverrides": {
            "pageSize": EXPECTED_LOAD_ALIGNMENT,
            "files": [
                {
                    "path": "liboctavebin.so",
                    "size": len(jni),
                    "sha256": sha256_bytes(jni),
                }
            ],
        },
    }
    with tempfile.TemporaryDirectory(prefix="verify-octave-apk-") as directory:
        good = Path(directory) / "good.apk"
        bad = Path(directory) / "aapt-filtered.apk"
        bad_alignment = Path(directory) / "bad-alignment.apk"
        for path, include_hidden in ((good, True), (bad, False)):
            with zipfile.ZipFile(path, "w") as archive:
                archive.writestr(MANIFEST_ENTRY, json.dumps(manifest))
                archive.writestr(f"lib/{EXPECTED_ABI}/liboctavebin.so", jni)
                if include_hidden:
                    archive.writestr(
                        f"{ASSET_ROOT}/usr/share/octave/11.3.0/m/audio/.oct-config",
                        asset,
                    )
        bad_alignment_manifest = json.loads(json.dumps(manifest))
        bad_alignment_manifest["jniFiles"][0]["size"] = len(bad_jni)
        bad_alignment_manifest["jniFiles"][0]["sha256"] = sha256_bytes(bad_jni)
        with zipfile.ZipFile(bad_alignment, "w") as archive:
            archive.writestr(MANIFEST_ENTRY, json.dumps(bad_alignment_manifest))
            archive.writestr(f"lib/{EXPECTED_ABI}/liboctavebin.so", bad_jni)
            archive.writestr(
                f"{ASSET_ROOT}/usr/share/octave/11.3.0/m/audio/.oct-config",
                asset,
            )
        _, good_errors = verify_apk(good)
        _, bad_errors = verify_apk(bad)
        if good_errors:
            raise VerificationError(f"self-test good fixture failed: {good_errors}")
        if not any(".oct-config" in error and "missing assets=" in error for error in bad_errors):
            raise VerificationError(f"self-test did not detect AAPT-filtered dotfile: {bad_errors}")
        _, alignment_errors = verify_apk(bad_alignment)
        if not any("PT_LOAD alignment" in error for error in alignment_errors):
            raise VerificationError(
                f"self-test did not detect 4 KiB ELF alignment: {alignment_errors}"
            )


def main() -> int:
    parser = argparse.ArgumentParser()
    parser.add_argument("apk", nargs="?", type=Path, help="assembled APK to verify")
    parser.add_argument(
        "--self-test",
        action="store_true",
        help="run the deterministic AAPT dotfile regression fixture",
    )
    args = parser.parse_args()
    if args.self_test:
        try:
            self_test()
            print("Octave APK verifier self-test passed")
            return 0
        except VerificationError as error:
            print(f"Octave APK verifier self-test failed:\n{error}", file=sys.stderr)
            return 1
    if args.apk is None:
        parser.error("APK path is required unless --self-test is used")
    summary, errors = verify_apk(args.apk.resolve())
    if errors:
        print("Octave APK verification failed:\n" + "\n".join(errors), file=sys.stderr)
        return 1
    assert summary is not None
    print(
        "Octave APK verification passed: "
        f"{summary.assets} assets, {summary.jni_files} Octave JNI files, "
        f"{summary.native_files} total native files, "
        f"runtimeId={summary.runtime_id}"
    )
    return 0


if __name__ == "__main__":
    raise SystemExit(main())

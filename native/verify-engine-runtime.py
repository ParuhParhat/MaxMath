#!/usr/bin/env python3
"""Build and verify the deterministic Maxima/ECL asset archive and manifest."""

from __future__ import annotations

import argparse
import hashlib
import json
import os
import stat
import sys
import zipfile
from dataclasses import dataclass
from pathlib import Path, PurePosixPath


SCHEMA_VERSION = 1
SUPPORTED_ABI = "arm64-v8a"
ARCHIVE_NAME = "runtime.zip"
MANIFEST_NAME = "runtime-manifest.json"
REQUIRED_RUNTIME = (
    "init.lisp.template",
    "share/maxima/5.49.0/share/linearalgebra/linearalgebra.mac",
    "share/maxima/5.49.0/share/lisp-utils/defsystem.lisp",
)
REQUIRED_JNI = ("libmaxima.so", "libecl.so")


class VerificationError(RuntimeError):
    pass


@dataclass(frozen=True)
class FileRecord:
    path: str
    size: int
    sha256: str

    def json(self) -> dict[str, object]:
        return {"path": self.path, "size": self.size, "sha256": self.sha256}


def sha256_file(path: Path) -> str:
    digest = hashlib.sha256()
    with path.open("rb") as stream:
        while block := stream.read(1024 * 1024):
            digest.update(block)
    return digest.hexdigest()


def safe_relative(path: Path, root: Path) -> str:
    relative = path.relative_to(root).as_posix()
    pure = PurePosixPath(relative)
    if not relative or pure.is_absolute() or any(part in ("", ".", "..") for part in pure.parts):
        raise VerificationError(f"unsafe runtime path: {relative!r}")
    return relative


def scan_runtime(root: Path) -> list[FileRecord]:
    if not root.is_dir():
        raise VerificationError(f"runtime directory is missing: {root}")
    records: list[FileRecord] = []
    for path in sorted(root.rglob("*"), key=lambda item: item.relative_to(root).as_posix()):
        if path.is_symlink():
            raise VerificationError(f"runtime symlink is not allowed: {path}")
        if path.is_file():
            relative = safe_relative(path, root)
            records.append(FileRecord(relative, path.stat().st_size, sha256_file(path)))
    found = {record.path for record in records}
    missing = [path for path in REQUIRED_RUNTIME if path not in found]
    if missing:
        raise VerificationError(f"required Maxima runtime files are missing: {missing}")
    return records


def scan_jni(root: Path) -> list[FileRecord]:
    records: list[FileRecord] = []
    for name in REQUIRED_JNI:
        path = root / name
        if not path.is_file():
            raise VerificationError(f"required Maxima JNI file is missing: {path}")
        records.append(FileRecord(name, path.stat().st_size, sha256_file(path)))
    return records


def runtime_id(
    maxima_version: str,
    compiled_maxima_version: str,
    ecl_version: str,
    abi: str,
    files: list[FileRecord],
    jni_files: list[FileRecord],
) -> str:
    identity = {
        "schemaVersion": SCHEMA_VERSION,
        "maximaVersion": maxima_version,
        "compiledMaximaVersion": compiled_maxima_version,
        "eclVersion": ecl_version,
        "abi": abi,
        "files": [record.json() for record in files],
        "jniFiles": [record.json() for record in jni_files],
    }
    canonical = json.dumps(identity, sort_keys=True, separators=(",", ":")).encode("utf-8")
    return "sha256:" + hashlib.sha256(canonical).hexdigest()


def write_archive(runtime: Path, records: list[FileRecord], target: Path) -> None:
    target.parent.mkdir(parents=True, exist_ok=True)
    temporary = target.with_name(f".{target.name}.tmp")
    temporary.unlink(missing_ok=True)
    try:
        with zipfile.ZipFile(
            temporary,
            "w",
            compression=zipfile.ZIP_DEFLATED,
            compresslevel=9,
            strict_timestamps=True,
        ) as archive:
            for record in records:
                info = zipfile.ZipInfo(record.path, date_time=(1980, 1, 1, 0, 0, 0))
                info.compress_type = zipfile.ZIP_DEFLATED
                info.external_attr = (stat.S_IFREG | 0o644) << 16
                info.create_system = 3
                archive.writestr(info, (runtime / record.path).read_bytes(), compresslevel=9)
        os.replace(temporary, target)
    finally:
        temporary.unlink(missing_ok=True)


def verify_archive(archive_path: Path, records: list[FileRecord]) -> None:
    expected = {record.path: record for record in records}
    with zipfile.ZipFile(archive_path, "r") as archive:
        names = archive.namelist()
        if len(names) != len(set(names)):
            raise VerificationError("Maxima runtime archive contains duplicate entries")
        if set(names) != set(expected):
            raise VerificationError(
                "Maxima runtime archive file set mismatch: "
                f"missing={sorted(set(expected) - set(names))[:8]} "
                f"extra={sorted(set(names) - set(expected))[:8]}"
            )
        for name, record in expected.items():
            value = archive.read(name)
            if len(value) != record.size or hashlib.sha256(value).hexdigest() != record.sha256:
                raise VerificationError(f"Maxima runtime archive entry mismatch: {name}")


def manifest_payload(
    maxima_version: str,
    compiled_maxima_version: str,
    ecl_version: str,
    abi: str,
    archive_path: Path,
    files: list[FileRecord],
    jni_files: list[FileRecord],
) -> dict[str, object]:
    return {
        "schemaVersion": SCHEMA_VERSION,
        "runtimeId": runtime_id(
            maxima_version,
            compiled_maxima_version,
            ecl_version,
            abi,
            files,
            jni_files,
        ),
        "maximaVersion": maxima_version,
        "compiledMaximaVersion": compiled_maxima_version,
        "eclVersion": ecl_version,
        "abi": abi,
        "archive": FileRecord(
            ARCHIVE_NAME,
            archive_path.stat().st_size,
            sha256_file(archive_path),
        ).json(),
        "files": [record.json() for record in files],
        "jniFiles": [record.json() for record in jni_files],
    }


def parse_args() -> argparse.Namespace:
    parser = argparse.ArgumentParser()
    parser.add_argument("--runtime", type=Path, required=True)
    parser.add_argument("--jni", type=Path, required=True)
    parser.add_argument("--assets", type=Path, required=True)
    parser.add_argument("--maxima-version", required=True)
    parser.add_argument("--compiled-version-file", type=Path, required=True)
    parser.add_argument("--ecl-version", required=True)
    parser.add_argument("--abi", required=True)
    parser.add_argument("--write", action="store_true")
    return parser.parse_args()


def main() -> int:
    args = parse_args()
    if args.abi != SUPPORTED_ABI:
        raise VerificationError(f"unsupported ABI: {args.abi}")
    if args.maxima_version != "5.49.0":
        raise VerificationError(f"unsupported Maxima version: {args.maxima_version}")
    compiled_maxima_version = args.compiled_version_file.read_text(encoding="utf-8").strip()
    if compiled_maxima_version != args.maxima_version:
        raise VerificationError(
            "compiled Maxima search-path version mismatch: "
            f"{compiled_maxima_version!r} != {args.maxima_version!r}"
        )
    runtime = args.runtime.resolve()
    jni = args.jni.resolve()
    assets = args.assets.resolve()
    archive_path = assets / ARCHIVE_NAME
    manifest_path = assets / MANIFEST_NAME
    files = scan_runtime(runtime)
    jni_files = scan_jni(jni)
    if args.write:
        assets.mkdir(parents=True, exist_ok=True)
        write_archive(runtime, files, archive_path)
        manifest = manifest_payload(
            args.maxima_version,
            compiled_maxima_version,
            args.ecl_version,
            args.abi,
            archive_path,
            files,
            jni_files,
        )
        manifest_path.write_text(
            json.dumps(manifest, ensure_ascii=False, indent=2) + "\n",
            encoding="utf-8",
        )
    if not archive_path.is_file() or not manifest_path.is_file():
        raise VerificationError("Maxima runtime archive/manifest is missing")
    verify_archive(archive_path, files)
    expected = manifest_payload(
        args.maxima_version,
        compiled_maxima_version,
        args.ecl_version,
        args.abi,
        archive_path,
        files,
        jni_files,
    )
    actual = json.loads(manifest_path.read_text(encoding="utf-8"))
    if actual != expected:
        raise VerificationError("Maxima runtime manifest is stale or inconsistent")
    print(
        f"Maxima runtime verified: {len(files)} assets, {len(jni_files)} JNI, "
        f"runtimeId={expected['runtimeId']}"
    )
    return 0


if __name__ == "__main__":
    try:
        raise SystemExit(main())
    except VerificationError as error:
        print(f"ERROR: {error}", file=sys.stderr)
        raise SystemExit(1)

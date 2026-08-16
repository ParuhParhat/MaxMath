#!/usr/bin/env python3
"""Verify the packaged Maxima/ECL runtime at the final APK boundary."""

from __future__ import annotations

import argparse
import hashlib
import io
import json
import re
import sys
import tempfile
import zipfile
from dataclasses import dataclass
from pathlib import Path, PurePosixPath


ABI = "arm64-v8a"
MANIFEST_ENTRY = "assets/engine/runtime-manifest.json"
ARCHIVE_ENTRY = "assets/engine/runtime.zip"
SHA256 = re.compile(r"[0-9a-f]{64}")
REQUIRED_RUNTIME = {
    "init.lisp.template",
    "share/maxima/5.49.0/share/linearalgebra/linearalgebra.mac",
    "share/maxima/5.49.0/share/lisp-utils/defsystem.lisp",
}
REQUIRED_JNI = {"libmaxima.so", "libecl.so"}


class VerificationError(RuntimeError):
    pass


@dataclass(frozen=True)
class Record:
    path: str
    size: int
    sha256: str


def digest(value: bytes) -> str:
    return hashlib.sha256(value).hexdigest()


def record(value: object, label: str) -> Record:
    if not isinstance(value, dict):
        raise VerificationError(f"{label}: expected object")
    path, size, sha = value.get("path"), value.get("size"), value.get("sha256")
    if not isinstance(path, str) or not path:
        raise VerificationError(f"{label}.path: expected non-empty string")
    normalized = PurePosixPath(path)
    if normalized.is_absolute() or ".." in normalized.parts or normalized.as_posix() != path:
        raise VerificationError(f"{label}.path: unsafe path {path!r}")
    if isinstance(size, bool) or not isinstance(size, int) or size < 0:
        raise VerificationError(f"{label}.size: expected non-negative integer")
    if not isinstance(sha, str) or SHA256.fullmatch(sha) is None:
        raise VerificationError(f"{label}.sha256: expected lowercase SHA-256")
    return Record(path, size, sha)


def records(manifest: dict[str, object], field: str) -> dict[str, Record]:
    raw = manifest.get(field)
    if not isinstance(raw, list) or not raw:
        raise VerificationError(f"manifest {field}: expected non-empty array")
    parsed = [record(value, f"{field}[{index}]") for index, value in enumerate(raw)]
    result = {item.path: item for item in parsed}
    if len(result) != len(parsed):
        raise VerificationError(f"manifest {field}: duplicate paths")
    return result


def verify_value(value: bytes, expected: Record, label: str) -> list[str]:
    errors: list[str] = []
    if len(value) != expected.size:
        errors.append(f"{label}: size={len(value)}, expected={expected.size}")
    actual = digest(value)
    if actual != expected.sha256:
        errors.append(f"{label}: SHA-256={actual}, expected={expected.sha256}")
    return errors


def verify_apk(path: Path) -> tuple[str | None, list[str]]:
    errors: list[str] = []
    try:
        with zipfile.ZipFile(path) as apk:
            apk_entries = {info.filename: info for info in apk.infolist() if not info.is_dir()}
            if MANIFEST_ENTRY not in apk_entries or ARCHIVE_ENTRY not in apk_entries:
                raise VerificationError("Maxima runtime manifest/archive is missing from APK")
            manifest = json.loads(apk.read(MANIFEST_ENTRY).decode("utf-8"))
            if not isinstance(manifest, dict) or manifest.get("schemaVersion") != 1:
                raise VerificationError("Maxima runtime manifest schema must be 1")
            if (
                manifest.get("abi") != ABI
                or manifest.get("maximaVersion") != "5.49.0"
                or manifest.get("compiledMaximaVersion") != "5.49.0"
            ):
                raise VerificationError("Maxima runtime version/ABI mismatch")
            runtime_id = manifest.get("runtimeId")
            if not isinstance(runtime_id, str) or re.fullmatch(r"sha256:[0-9a-f]{64}", runtime_id) is None:
                raise VerificationError("Maxima runtimeId is invalid")
            archive_record = record(manifest.get("archive"), "archive")
            if archive_record.path != "runtime.zip":
                raise VerificationError("Maxima archive path must be runtime.zip")
            archive_value = apk.read(ARCHIVE_ENTRY)
            errors.extend(verify_value(archive_value, archive_record, ARCHIVE_ENTRY))

            runtime = records(manifest, "files")
            jni = records(manifest, "jniFiles")
            missing_runtime = sorted(REQUIRED_RUNTIME - runtime.keys())
            missing_jni = sorted(REQUIRED_JNI - jni.keys())
            if missing_runtime:
                errors.append(f"required Maxima files missing from manifest={missing_runtime}")
            if missing_jni:
                errors.append(f"required Maxima JNI missing from manifest={missing_jni}")

            try:
                with zipfile.ZipFile(io.BytesIO(archive_value)) as nested:
                    infos = [info for info in nested.infolist() if not info.is_dir()]
                    names = [info.filename for info in infos]
                    if len(names) != len(set(names)):
                        errors.append("Maxima runtime archive has duplicate entries")
                    actual = set(names)
                    expected = set(runtime)
                    if actual != expected:
                        errors.append(
                            "Maxima runtime archive file set mismatch: "
                            f"missing={sorted(expected - actual)[:8]} extra={sorted(actual - expected)[:8]}"
                        )
                    for name in sorted(actual & expected):
                        errors.extend(verify_value(nested.read(name), runtime[name], f"runtime.zip!/{name}"))
            except zipfile.BadZipFile as error:
                errors.append(f"Maxima runtime.zip is invalid: {error}")

            for name, expected in jni.items():
                entry = f"lib/{ABI}/{name}"
                if entry not in apk_entries:
                    errors.append(f"missing={entry}")
                else:
                    errors.extend(verify_value(apk.read(entry), expected, entry))
            raw_engine_assets = sorted(
                name for name in apk_entries
                if name.startswith("assets/engine/") and name not in {MANIFEST_ENTRY, ARCHIVE_ENTRY}
            )
            if raw_engine_assets:
                errors.append(f"unexpected raw Maxima assets={raw_engine_assets[:8]}")
            return runtime_id, errors
    except (OSError, UnicodeDecodeError, json.JSONDecodeError, zipfile.BadZipFile, VerificationError) as error:
        return None, [str(error)]


def fixture(
    path: Path,
    include_linearalgebra: bool = True,
    corrupt_jni: bool = False,
    compiled_version: str = "5.49.0",
) -> None:
    runtime = {
        "init.lisp.template": b"template",
        "share/maxima/5.49.0/share/lisp-utils/defsystem.lisp": b"lisp-utils",
    }
    if include_linearalgebra:
        runtime["share/maxima/5.49.0/share/linearalgebra/linearalgebra.mac"] = b"linear"
    nested_bytes = io.BytesIO()
    with zipfile.ZipFile(nested_bytes, "w") as nested:
        for name, value in runtime.items():
            nested.writestr(name, value)
    archive = nested_bytes.getvalue()
    jni_values = {"libmaxima.so": b"maxima", "libecl.so": b"ecl"}
    rec = lambda name, value: {"path": name, "size": len(value), "sha256": digest(value)}
    manifest = {
        "schemaVersion": 1,
        "runtimeId": "sha256:" + "a" * 64,
        "maximaVersion": "5.49.0",
        "compiledMaximaVersion": compiled_version,
        "eclVersion": "26.3.27",
        "abi": ABI,
        "archive": rec("runtime.zip", archive),
        "files": [rec(name, value) for name, value in runtime.items()],
        "jniFiles": [rec(name, value) for name, value in jni_values.items()],
    }
    with zipfile.ZipFile(path, "w") as apk:
        apk.writestr(MANIFEST_ENTRY, json.dumps(manifest))
        apk.writestr(ARCHIVE_ENTRY, archive)
        for name, value in jni_values.items():
            apk.writestr(f"lib/{ABI}/{name}", value + (b"bad" if corrupt_jni and name == "libecl.so" else b""))


def self_test() -> None:
    with tempfile.TemporaryDirectory(prefix="verify-engine-apk-") as directory:
        good = Path(directory) / "good.apk"
        missing = Path(directory) / "missing.apk"
        corrupt = Path(directory) / "corrupt.apk"
        wrong_version = Path(directory) / "wrong-version.apk"
        fixture(good)
        fixture(missing, include_linearalgebra=False)
        fixture(corrupt, corrupt_jni=True)
        fixture(wrong_version, compiled_version="v1.1.0_2_g084c646_dirty")
        if verify_apk(good)[1]:
            raise VerificationError(f"good fixture failed: {verify_apk(good)[1]}")
        if not any("linearalgebra" in error for error in verify_apk(missing)[1]):
            raise VerificationError("missing linearalgebra was not detected")
        if not any("libecl.so" in error for error in verify_apk(corrupt)[1]):
            raise VerificationError("corrupt JNI was not detected")
        if not any("version/ABI mismatch" in error for error in verify_apk(wrong_version)[1]):
            raise VerificationError("compiled Maxima version mismatch was not detected")


def main() -> int:
    parser = argparse.ArgumentParser()
    parser.add_argument("apk", nargs="?", type=Path)
    parser.add_argument("--self-test", action="store_true")
    args = parser.parse_args()
    if args.self_test:
        self_test()
        print("Maxima APK verifier self-test passed")
        return 0
    if args.apk is None:
        parser.error("APK path is required unless --self-test is used")
    runtime_id, errors = verify_apk(args.apk.resolve())
    if errors:
        print("Maxima APK verification failed:\n" + "\n".join(errors), file=sys.stderr)
        return 1
    print(f"Maxima APK verification passed: runtimeId={runtime_id}")
    return 0


if __name__ == "__main__":
    try:
        raise SystemExit(main())
    except VerificationError as error:
        print(f"Maxima APK verifier failed: {error}", file=sys.stderr)
        raise SystemExit(1)

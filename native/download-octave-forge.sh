#!/usr/bin/env bash
# Download and unpack the exact GNU Octave packages declared in octave-forge.lock.
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
LOCK="$ROOT/native/octave-forge.lock"
CACHE="$ROOT/.build/octave-forge-sources"
STAGE_ROOT="$ROOT/.build/octave-forge-stage"
STAGE="$STAGE_ROOT/src"
RUNTIME_LOCK="$ROOT/.build/octave-runtime.lock"

for tool in curl flock python3 sha256sum tar; do
  command -v "$tool" >/dev/null 2>&1 || { echo "missing required tool: $tool" >&2; exit 1; }
done
[[ -f "$LOCK" ]] || { echo "missing lock: $LOCK" >&2; exit 1; }
mkdir -p "$CACHE" "$ROOT/.build"
exec 9>"$RUNTIME_LOCK"
flock -n 9 || { echo "another Octave download/package operation is active" >&2; exit 1; }

rm -rf "$STAGE_ROOT"
mkdir -p "$STAGE"
python3 - "$LOCK" "$CACHE" "$STAGE" <<'PYEOF'
import hashlib
import shutil
import subprocess
import sys
import urllib.request
from pathlib import Path

lock, cache, stage = map(Path, sys.argv[1:4])
lines = lock.read_text(encoding="utf-8").splitlines()
values = {}
packages = []
in_packages = False
for raw in lines:
    line = raw.strip()
    if not line or line.startswith("#"):
        continue
    if line == "packages:":
        in_packages = True
        continue
    if in_packages:
        fields = raw.split("\t")
        if len(fields) != 5:
            raise SystemExit(f"invalid forge package row: {raw!r}")
        packages.append(fields)
    else:
        key, separator, value = line.partition("=")
        if not separator:
            raise SystemExit(f"invalid forge lock line: {raw!r}")
        values[key] = value

if values.get("schemaVersion") != "1" or values.get("abi") != "arm64-v8a":
    raise SystemExit("octave-forge.lock must describe schema 1 arm64-v8a")
if values.get("octaveVersion") != "11.3.0" or values.get("octaveApiVersion") != "api-v61":
    raise SystemExit("octave-forge.lock is incompatible with the embedded Octave")
if int(values.get("packageCount", "-1")) != len(packages):
    raise SystemExit("octave-forge.lock packageCount mismatch")
if {row[0] for row in packages} != {"control", "signal"}:
    raise SystemExit("octave-forge.lock must contain exactly control and signal")

for name, version, filename, url, expected_hash in packages:
    archive = cache / filename
    if not archive.is_file() or hashlib.sha256(archive.read_bytes()).hexdigest() != expected_hash:
        partial = archive.with_suffix(archive.suffix + ".part")
        partial.unlink(missing_ok=True)
        print(f"==> Downloading {name} {version}")
        urllib.request.urlretrieve(url, partial)
        actual = hashlib.sha256(partial.read_bytes()).hexdigest()
        if actual != expected_hash:
            partial.unlink(missing_ok=True)
            raise SystemExit(f"SHA-256 mismatch for {filename}: {actual}")
        partial.replace(archive)
    subprocess.run(["tar", "-xf", archive, "-C", stage], check=True)
    source = stage / f"{name}-{version}"
    if not (source / "DESCRIPTION").is_file() or not (source / "inst").is_dir():
        raise SystemExit(f"invalid {name} source archive")

(stage.parent / "octave-forge.lock.sha256").write_text(
    hashlib.sha256(lock.read_bytes()).hexdigest() + "\n", encoding="ascii"
)
print(f"Octave Forge source verification passed: {len(packages)} packages")
PYEOF

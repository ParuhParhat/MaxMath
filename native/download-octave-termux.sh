#!/usr/bin/env bash
#
# Download the exactly locked Termux aarch64 packages and create a clean Octave
# staging tree.  This script never resolves a mutable "latest" package set.

set -euo pipefail

ABI="${1:-arm64-v8a}"
if [[ $# -gt 1 || "$ABI" != "arm64-v8a" ]]; then
  echo "usage: $0 [arm64-v8a] (Octave runtime is arm64-only)" >&2
  exit 2
fi

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
LOCK="$ROOT/native/octave-termux.lock"
STAGE_ROOT="$ROOT/.build/octave-stage/arm64-v8a"
STAGE="$STAGE_ROOT/usr"
DEBS="$ROOT/.build/octave-debs/aarch64"
PACKAGES_TSV="$DEBS/locked-packages.tsv"
LOCK_FILE="$ROOT/.build/octave-runtime.lock"

[[ -f "$LOCK" ]] || { echo "missing lock file: $LOCK" >&2; exit 1; }
for tool in curl dpkg-deb flock python3 sha256sum; do
  command -v "$tool" >/dev/null 2>&1 || { echo "missing required tool: $tool" >&2; exit 1; }
done
mkdir -p "$ROOT/.build"
exec 9>"$LOCK_FILE"
flock -n 9 || { echo "another Octave download/package operation is active" >&2; exit 1; }

lock_value() {
  local key="$1"
  sed -n "s/^${key}=//p" "$LOCK"
}

[[ "$(lock_value schemaVersion)" == "1" ]] || { echo "unsupported lock schema" >&2; exit 1; }
[[ "$(lock_value abi)" == "arm64-v8a" ]] || { echo "lock is not arm64-v8a" >&2; exit 1; }
[[ "$(lock_value termuxArch)" == "aarch64" ]] || { echo "lock is not aarch64" >&2; exit 1; }
[[ "$(lock_value octaveVersion)" == "11.3.0" ]] || { echo "Octave must remain pinned to 11.3.0" >&2; exit 1; }
[[ "$(lock_value octavePackageVersion)" == "2:11.3.0" ]] || { echo "unexpected Octave package version" >&2; exit 1; }

REPOSITORY="$(lock_value repository)"
MIRROR="$(lock_value mirror)"
LIBCXX_RUNTIME_SHA256="$(lock_value libcxxRuntimeSha256)"

mkdir -p "$DEBS"
python3 - "$LOCK" "$PACKAGES_TSV" <<'PYEOF'
import re
import sys
from pathlib import Path

lock_path, output_path = map(Path, sys.argv[1:])
metadata = {}
packages = []
in_packages = False
for line_number, raw in enumerate(lock_path.read_text(encoding="utf-8").splitlines(), 1):
    line = raw.strip()
    if not line or line.startswith("#"):
        continue
    if line == "packages:":
        in_packages = True
        continue
    if not in_packages:
        if "=" not in line:
            raise SystemExit(f"{lock_path}:{line_number}: expected key=value")
        key, value = line.split("=", 1)
        if key in metadata:
            raise SystemExit(f"{lock_path}:{line_number}: duplicate key {key}")
        metadata[key] = value
        continue
    fields = raw.split("\t")
    if len(fields) != 4:
        raise SystemExit(f"{lock_path}:{line_number}: expected four tab-separated fields")
    name, version, filename, sha256 = fields
    if not re.fullmatch(r"[0-9a-f]{64}", sha256):
        raise SystemExit(f"{lock_path}:{line_number}: invalid SHA-256 for {name}")
    packages.append(fields)

if int(metadata.get("packageCount", "-1")) != len(packages):
    raise SystemExit(f"{lock_path}: packageCount does not match package rows")
names = [row[0] for row in packages]
if len(names) != len(set(names)):
    raise SystemExit(f"{lock_path}: duplicate package names")
required = {"octave", "libc++"}
if not required.issubset(names):
    raise SystemExit(f"{lock_path}: octave and libc++ must both be locked")
octave = next(row for row in packages if row[0] == "octave")
if octave[1] != metadata.get("octavePackageVersion"):
    raise SystemExit(f"{lock_path}: Octave package metadata mismatch")

output_path.write_text(
    "".join("\t".join(row) + "\n" for row in packages),
    encoding="utf-8",
)
PYEOF

echo "==> Fetching $(wc -l < "$PACKAGES_TSV") locked Termux aarch64 packages"
download_locked() {
  local filename="$1" destination="$2" temporary base
  temporary="${destination}.part"
  rm -f "$temporary"
  for base in "$REPOSITORY" "$MIRROR"; do
    echo "   GET $base/$filename"
    if curl -fsSL --retry 3 --retry-all-errors --retry-delay 2 --max-time 300 \
      -o "$temporary" "$base/$filename"; then
      mv "$temporary" "$destination"
      return 0
    fi
    rm -f "$temporary"
  done
  return 1
}

while IFS=$'\t' read -r name version filename expected_sha; do
  deb="$DEBS/$(basename "$filename")"
  if [[ -f "$deb" ]] && ! echo "$expected_sha  $deb" | sha256sum -c - >/dev/null 2>&1; then
    echo "   discarding stale/corrupt cache entry: $deb"
    rm -f "$deb"
  fi
  if [[ ! -f "$deb" ]]; then
    download_locked "$filename" "$deb" || { echo "download failed: $filename" >&2; exit 1; }
  fi
  echo "$expected_sha  $deb" | sha256sum -c - >/dev/null || {
    echo "SHA-256 mismatch: $deb" >&2
    exit 1
  }
  actual_name="$(dpkg-deb -f "$deb" Package)"
  actual_version="$(dpkg-deb -f "$deb" Version)"
  actual_arch="$(dpkg-deb -f "$deb" Architecture)"
  if [[ "$actual_name" != "$name" || "$actual_version" != "$version" || "$actual_arch" != "aarch64" ]]; then
    echo "package metadata mismatch: $deb" >&2
    echo "  expected: $name $version aarch64" >&2
    echo "  actual:   $actual_name $actual_version $actual_arch" >&2
    exit 1
  fi
done < "$PACKAGES_TSV"

# Always reconstruct staging from only the locked rows.  Old packages, removed
# files and partial extraction state must not leak into a subsequent runtime.
echo "==> Rebuilding clean stage: $STAGE"
rm -rf "$STAGE_ROOT"
EXTRACT="$STAGE_ROOT/extract"
mkdir -p "$EXTRACT" "$STAGE"
while IFS=$'\t' read -r _name _version filename _sha; do
  dpkg-deb -x "$DEBS/$(basename "$filename")" "$EXTRACT"
done < "$PACKAGES_TSV"

SRC="$EXTRACT/data/data/com.termux/files/usr"
[[ -d "$SRC" ]] || { echo "unexpected Termux package layout" >&2; exit 1; }
cp -a "$SRC/." "$STAGE/"
rm -rf "$EXTRACT"

[[ -x "$STAGE/bin/octave-cli-11.3.0" ]] || {
  echo "locked Octave CLI entry is missing: $STAGE/bin/octave-cli-11.3.0" >&2
  exit 1
}
[[ -d "$STAGE/share/octave/11.3.0" ]] || { echo "locked Octave share tree is missing" >&2; exit 1; }
[[ -f "$STAGE/lib/libc++_shared.so" ]] || { echo "locked Termux libc++ is missing" >&2; exit 1; }
echo "$LIBCXX_RUNTIME_SHA256  $STAGE/lib/libc++_shared.so" | sha256sum -c - >/dev/null || {
  echo "extracted Termux libc++ does not match libcxxRuntimeSha256" >&2
  exit 1
}

sha256sum "$LOCK" | awk '{print $1}' > "$STAGE_ROOT/octave-termux.lock.sha256"
cp "$PACKAGES_TSV" "$STAGE_ROOT/locked-packages.tsv"
echo "==> Locked Octave 11.3.0 stage ready: $STAGE"
du -sh "$STAGE"

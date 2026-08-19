#!/usr/bin/env bash
# Build the native modules from GNU Octave's signal package for Android arm64.
set -euo pipefail

ABI="${1:-arm64-v8a}"
if [[ $# -gt 1 || "$ABI" != "arm64-v8a" ]]; then
  echo "usage: $0 [arm64-v8a]" >&2
  exit 2
fi

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
LOCK="$ROOT/native/octave-forge.lock"
STAGE_ROOT="$ROOT/.build/octave-forge-stage"
SOURCE="$STAGE_ROOT/src"
OCTAVE_STAGE="$ROOT/.build/octave-stage/arm64-v8a/usr"
OUTPUT="$ROOT/.build/dist/octave-forge/arm64-v8a"
RUNTIME_LOCK="$ROOT/.build/octave-runtime.lock"
NDK_ROOT="${MAXMATH_ANDROID_NDK_ROOT:-/opt/android-sdk/ndk/27.2.12479018}"
TOOLCHAIN="$NDK_ROOT/toolchains/llvm/prebuilt/linux-x86_64/bin"
CXX="$TOOLCHAIN/aarch64-linux-android26-clang++"
CC="$TOOLCHAIN/aarch64-linux-android26-clang"
STRIP="$TOOLCHAIN/llvm-strip"

for tool in flock python3 readelf sha256sum; do
  command -v "$tool" >/dev/null 2>&1 || { echo "missing required tool: $tool" >&2; exit 1; }
done
[[ -x "$CXX" && -x "$CC" && -x "$STRIP" ]] || {
  echo "Android NDK toolchain is missing: $TOOLCHAIN" >&2
  exit 1
}
[[ -d "$SOURCE/control-4.2.3/inst" && -d "$SOURCE/signal-1.4.8/inst" ]] || {
  echo "missing Forge source stage: run native/download-octave-forge.sh first" >&2
  exit 1
}
[[ -d "$OCTAVE_STAGE/include/octave-11.3.0/octave" ]] || {
  echo "missing Octave headers in locked Termux stage" >&2
  exit 1
}
expected_lock_sha="$(sha256sum "$LOCK" | awk '{print $1}')"
actual_lock_sha="$(cat "$STAGE_ROOT/octave-forge.lock.sha256" 2>/dev/null || true)"
[[ "$actual_lock_sha" == "$expected_lock_sha" ]] || {
  echo "Forge source stage was not produced from the current lock" >&2
  exit 1
}

mkdir -p "$ROOT/.build"
exec 9>"$RUNTIME_LOCK"
flock -n 9 || { echo "another Octave download/package operation is active" >&2; exit 1; }
rm -rf "$OUTPUT"

CONTROL_M="$OUTPUT/usr/share/octave/packages/control-4.2.3"
SIGNAL_M="$OUTPUT/usr/share/octave/packages/signal-1.4.8"
SIGNAL_OCT="$OUTPUT/usr/lib/octave/packages/signal-1.4.8/aarch64-unknown-linux-android"
mkdir -p "$CONTROL_M/packinfo" "$SIGNAL_M/packinfo" "$SIGNAL_OCT"
cp -a "$SOURCE/control-4.2.3/inst/." "$CONTROL_M/"
cp -a "$SOURCE/signal-1.4.8/inst/." "$SIGNAL_M/"
for filename in DESCRIPTION INDEX NEWS COPYING README.md; do
  [[ -f "$SOURCE/control-4.2.3/$filename" ]] && cp "$SOURCE/control-4.2.3/$filename" "$CONTROL_M/packinfo/$filename"
  [[ -f "$SOURCE/signal-1.4.8/$filename" ]] && cp "$SOURCE/signal-1.4.8/$filename" "$SIGNAL_M/packinfo/$filename"
done
printf '%s\n' '__load_signal__ ();' > "$SIGNAL_M/PKG_ADD"

INCLUDE_ONE="$OCTAVE_STAGE/include/octave-11.3.0"
INCLUDE_TWO="$INCLUDE_ONE/octave"
LIB_ONE="$OCTAVE_STAGE/lib/octave/11.3.0"
LIB_TWO="$OCTAVE_STAGE/lib"
SIGNAL_SRC="$SOURCE/signal-1.4.8/src"
COMMON_CXX=(
  -std=gnu++17 -fPIC -shared
  -I"$INCLUDE_ONE" -I"$INCLUDE_TWO"
  -L"$LIB_ONE" -L"$LIB_TWO"
  -loctinterp -loctave -lc++_shared -ldl -lm
  -Wl,-z,max-page-size=16384 -Wl,-z,common-page-size=16384
)

compile_oct() {
  local output="$1"
  shift
  "$CXX" "${COMMON_CXX[@]}" "$@" -o "$SIGNAL_OCT/$output"
  "$STRIP" --strip-unneeded "$SIGNAL_OCT/$output"
}

compile_oct __fwht__.oct "$SIGNAL_SRC/__fwht__.cc"
compile_oct __ultrwin__.oct "$SIGNAL_SRC/__ultrwin__.cc"
compile_oct cl2bp.oct "$SIGNAL_SRC/cl2bp.cc" "$SIGNAL_SRC/cl2bp_lib.cc"
"$CC" -fPIC -I"$INCLUDE_ONE" -I"$INCLUDE_TWO" -c "$SIGNAL_SRC/mmfir.c" -o "$STAGE_ROOT/mmfir.o"
compile_oct firpm.oct "$SIGNAL_SRC/firpm.cc" "$STAGE_ROOT/mmfir.o"
compile_oct medfilt1.oct "$SIGNAL_SRC/medfilt1.cc"
compile_oct remez.oct "$SIGNAL_SRC/remez.cc"
compile_oct sosfilt.oct "$SIGNAL_SRC/sosfilt.cc"
compile_oct upfirdn.oct "$SIGNAL_SRC/upfirdn.cc"

sed -n 's/.*PKG_ADD: \(.*\)/\1/p' "$SIGNAL_SRC"/*.cc > "$SIGNAL_OCT/PKG_ADD"
sed -n 's/.*PKG_DEL: \(.*\)/\1/p' "$SIGNAL_SRC"/*.cc > "$SIGNAL_OCT/PKG_DEL"
python3 "$ROOT/native/verify-elf-page-size.py" --page-size 16384 "$SIGNAL_OCT"

python3 - "$ROOT" "$LOCK" "$OUTPUT" <<'PYEOF'
import hashlib
import json
import sys
from pathlib import Path

root, lock, output = map(Path, sys.argv[1:4])
packages = []
in_packages = False
for raw in lock.read_text(encoding="utf-8").splitlines():
    if raw.strip() == "packages:":
        in_packages = True
        continue
    if in_packages and raw.strip() and not raw.lstrip().startswith("#"):
        name, version, filename, url, sha256 = raw.split("\t")
        packages.append({
            "name": name, "version": version, "filename": filename,
            "url": url, "sha256": sha256,
        })

def record(path):
    data = path.read_bytes()
    return {
        "path": path.relative_to(output).as_posix(),
        "size": len(data),
        "sha256": hashlib.sha256(data).hexdigest(),
    }

files = [record(path) for path in sorted(
    (item for item in output.rglob("*") if item.is_file()),
    key=lambda item: item.relative_to(output).as_posix(),
)]
manifest = {
    "schemaVersion": 1,
    "abi": "arm64-v8a",
    "octaveVersion": "11.3.0",
    "octaveApiVersion": "api-v61",
    "sourcePackages": packages,
    "files": files,
}
(output / "octave-forge-manifest.json").write_text(
    json.dumps(manifest, ensure_ascii=False, sort_keys=True, separators=(",", ":")) + "\n",
    encoding="utf-8",
)
(output / "octave-forge.lock.sha256").write_text(
    hashlib.sha256(lock.read_bytes()).hexdigest() + "\n", encoding="ascii"
)
print(f"Octave Forge Android build passed: {len(files)} files")
PYEOF

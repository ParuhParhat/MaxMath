#!/usr/bin/env bash
#
# Assemble the locked arm64 Android Octave runtime:
#   - jniLibs/arm64-v8a: CLI entry plus the actual DT_NEEDED closure
#   - assets/octave: Octave 11.3.0 data, arm64 .oct files and MaxMath bridge
#   - assets/octave/runtime-manifest.json: deterministic installer contract

set -euo pipefail

ABI="${1:-arm64-v8a}"
if [[ $# -gt 1 || "$ABI" != "arm64-v8a" ]]; then
  echo "usage: $0 [arm64-v8a] (Octave runtime is arm64-only)" >&2
  exit 2
fi

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
LOCK="$ROOT/native/octave-termux.lock"
OVERRIDE_LOCK="$ROOT/native/octave-16k-overrides.lock"
FORGE_LOCK="$ROOT/native/octave-forge.lock"
VERIFY="$ROOT/native/verify-octave-runtime.py"
VERIFY_PAGE_SIZE="$ROOT/native/verify-elf-page-size.py"
STAGE_ROOT="$ROOT/.build/octave-stage/arm64-v8a"
STAGE="$STAGE_ROOT/usr"
LOCK_FILE="$ROOT/.build/octave-runtime.lock"
TARGET_JNI="$ROOT/app/src/main/jniLibs/arm64-v8a"
TARGET_ASSETS="$ROOT/app/src/main/assets/octave"
BRIDGE_SOURCE="$ROOT/native/octave-m"
OVERRIDE_DIR="$ROOT/.build/dist/octave-16k-overrides/arm64-v8a"
FORGE_DIR="$ROOT/.build/dist/octave-forge/arm64-v8a"
PACKAGE_ROOT=""
JNI=""
ASSETS=""
KEEP_DIR=""
OLD_OWNED=""
TERMUX_NAMES=""
OLD_MANIFEST_PRESENT=0
SWAP_STARTED=0
COMMITTED=0
JNI_HAD_ORIGINAL=0
ASSETS_HAD_ORIGINAL=0

path_exists() {
  [[ -e "$1" || -L "$1" ]]
}

restore_target() {
  local label="$1" had_original="$2" candidate="$3" backup="$4" target="$5"

  if [[ "$had_original" == 1 ]]; then
    if path_exists "$backup"; then
      if path_exists "$target" && ! rm -rf -- "$target"; then
        echo "rollback could not remove new $label payload: $target" >&2
        return 1
      fi
      if ! mv -- "$backup" "$target"; then
        echo "rollback could not restore previous $label payload: $backup" >&2
        return 1
      fi
      return 0
    fi

    # Before the backup rename completes, both the original target and the
    # candidate still exist. Any other shape means recovery state was lost.
    if path_exists "$target" && path_exists "$candidate"; then
      return 0
    fi
    echo "rollback found inconsistent $label payload state" >&2
    return 1
  fi

  # There was no original payload, so a target can only be a newly installed
  # generation from this transaction.
  if path_exists "$target" && ! rm -rf -- "$target"; then
    echo "rollback could not remove new $label payload: $target" >&2
    return 1
  fi
  return 0
}

cleanup() {
  local status=$? rollback_ok=1
  trap - EXIT
  trap '' HUP INT TERM
  set +e
  if [[ "$SWAP_STARTED" == 1 && "$COMMITTED" == 0 ]]; then
    restore_target \
      "JNI" "$JNI_HAD_ORIGINAL" "$JNI" "$PACKAGE_ROOT/previous-jni" "$TARGET_JNI" || rollback_ok=0
    restore_target \
      "assets" "$ASSETS_HAD_ORIGINAL" "$ASSETS" "$PACKAGE_ROOT/previous-assets" "$TARGET_ASSETS" || rollback_ok=0
  fi
  if [[ -n "$PACKAGE_ROOT" && -d "$PACKAGE_ROOT" ]]; then
    if [[ "$rollback_ok" == 1 ]]; then
      rm -rf "$PACKAGE_ROOT"
    else
      echo "rollback incomplete; preserved recovery payload at $PACKAGE_ROOT" >&2
    fi
  fi
  if [[ "$rollback_ok" != 1 ]]; then status=1; fi
  exit "$status"
}
trap cleanup EXIT
trap 'exit 129' HUP
trap 'exit 130' INT
trap 'exit 143' TERM

for tool in flock patchelf python3 readelf sha256sum; do
  command -v "$tool" >/dev/null 2>&1 || { echo "missing required tool: $tool" >&2; exit 1; }
done
mkdir -p "$ROOT/.build"
exec 9>"$LOCK_FILE"
flock -n 9 || { echo "another Octave download/package operation is active" >&2; exit 1; }
[[ -f "$LOCK" && -f "$OVERRIDE_LOCK" && -f "$FORGE_LOCK" && -f "$VERIFY" && -f "$VERIFY_PAGE_SIZE" ]] || {
  echo "Octave lock/verifier/page-size verifier is missing" >&2
  exit 1
}
[[ -d "$STAGE" ]] || { echo "missing stage: run native/download-octave-termux.sh first" >&2; exit 1; }
expected_forge_sha="$(sha256sum "$FORGE_LOCK" | awk '{print $1}')"
actual_forge_sha="$(cat "$FORGE_DIR/octave-forge.lock.sha256" 2>/dev/null || true)"
[[ "$actual_forge_sha" == "$expected_forge_sha" ]] || {
  echo "missing or stale Forge build: run download/build-octave-forge first" >&2
  exit 1
}

lock_value() {
  local key="$1"
  sed -n "s/^${key}=//p" "$LOCK"
}

VER="$(lock_value octaveVersion)"
[[ "$VER" == "11.3.0" ]] || { echo "Octave must remain pinned to 11.3.0" >&2; exit 1; }
CLI="$STAGE/bin/octave-cli-$VER"
PLUGIN_SOURCE="$STAGE/lib/octave/$VER/oct/aarch64-unknown-linux-android"
[[ -x "$CLI" ]] || { echo "missing locked CLI entry: $CLI" >&2; exit 1; }
[[ -d "$STAGE/share/octave/$VER" ]] || { echo "missing Octave $VER share tree" >&2; exit 1; }
[[ -d "$PLUGIN_SOURCE" ]] || { echo "missing arm64 .oct directory: $PLUGIN_SOURCE" >&2; exit 1; }
find "$PLUGIN_SOURCE" -maxdepth 1 -type f -name '*.oct' -print -quit | grep -q . || {
  echo "arm64 .oct root contains no modules" >&2
  exit 1
}

expected_lock_sha="$(sha256sum "$LOCK" | awk '{print $1}')"
actual_lock_sha="$(cat "$STAGE_ROOT/octave-termux.lock.sha256" 2>/dev/null || true)"
[[ "$actual_lock_sha" == "$expected_lock_sha" ]] || {
  echo "stage was not produced from the current octave-termux.lock; download again" >&2
  exit 1
}

PACKAGE_ROOT="$(mktemp -d "$STAGE_ROOT/package-output.XXXXXX")"
JNI="$PACKAGE_ROOT/jni"
ASSETS="$PACKAGE_ROOT/assets"
KEEP_DIR="$PACKAGE_ROOT/preserve-non-octave-jni"
OLD_OWNED="$PACKAGE_ROOT/old-octave-owned-jni.txt"
TERMUX_NAMES="$PACKAGE_ROOT/termux-library-names.txt"

# Preserve the other app runtimes before rebuilding jniLibs.  A previous Octave
# manifest is authoritative when present; the stage-name fallback handles the
# first migration from runtimes produced before manifests existed.
rm -rf "$KEEP_DIR"
mkdir -p "$KEEP_DIR"
if [[ -d "$TARGET_JNI" ]]; then
  cp -a "$TARGET_JNI/." "$KEEP_DIR/"
fi
: > "$OLD_OWNED"
if [[ -f "$TARGET_ASSETS/runtime-manifest.json" ]]; then
  OLD_MANIFEST_PRESENT=1
  python3 - "$TARGET_ASSETS/runtime-manifest.json" "$OLD_OWNED" <<'PYEOF'
import json
import sys
from pathlib import Path

manifest = json.loads(Path(sys.argv[1]).read_text(encoding="utf-8"))
names = []
for item in manifest.get("jniFiles", []):
    path = item.get("path")
    if isinstance(path, str) and "/" not in path and "\\" not in path:
        names.append(path)
Path(sys.argv[2]).write_text("".join(name + "\n" for name in sorted(set(names))), encoding="utf-8")
PYEOF
fi

python3 - "$STAGE" "$VER" "$TERMUX_NAMES" <<'PYEOF'
import os
import re
import sys
from pathlib import Path

stage, version, output = Path(sys.argv[1]), sys.argv[2], Path(sys.argv[3])
roots = (stage / "lib", stage / "lib" / "octave" / version)
names = set()
for root in roots:
    if not root.is_dir():
        continue
    for directory, dirnames, filenames in os.walk(root):
        dirnames.sort()
        for filename in sorted(filenames):
            path = Path(directory) / filename
            try:
                if path.read_bytes()[:4] != b"\x7fELF":
                    continue
            except OSError:
                continue
            names.add(filename)
            match = re.match(r"^(.*\.so)\.\d+(?:\.\d+)*$", filename)
            if match:
                names.add(match.group(1))
output.write_text("".join(name + "\n" for name in sorted(names)), encoding="utf-8")
PYEOF

# Octave assets are always rebuilt, so stale x86_64 modules and old versions can
# never survive an arm64 package operation.
mkdir -p "$JNI" "$ASSETS/usr/share/octave" \
  "$ASSETS/usr/lib/octave/$VER/oct/aarch64-unknown-linux-android" \
  "$ASSETS/maxmath/private"

cp "$CLI" "$JNI/liboctavebin.so"
cp -a "$STAGE/share/octave/$VER/." "$ASSETS/usr/share/octave/$VER/"
rm -rf "$ASSETS/usr/share/octave/$VER/doc" "$ASSETS/usr/share/octave/$VER/etc/tests"
cp -a "$PLUGIN_SOURCE/." "$ASSETS/usr/lib/octave/$VER/oct/aarch64-unknown-linux-android/"
cp -a "$FORGE_DIR/usr/share/octave/packages" "$ASSETS/usr/share/octave/"
mkdir -p "$ASSETS/usr/lib/octave"
cp -a "$FORGE_DIR/usr/lib/octave/packages" "$ASSETS/usr/lib/octave/"
cp "$FORGE_DIR/octave-forge-manifest.json" "$ASSETS/usr/share/octave/"
cp "$FORGE_DIR/octave-forge.lock.sha256" "$ASSETS/usr/share/octave/"
cp "$BRIDGE_SOURCE/"*.m "$ASSETS/maxmath/"
cp "$BRIDGE_SOURCE/private/"*.m "$ASSETS/maxmath/private/"

# Traverse only the CLI and packaged .oct roots.  This is the runtime closure,
# unlike the old "all ELF files in stage" union which copied unrelated packages.
FORGE_PLUGIN_SOURCE="$ASSETS/usr/lib/octave/packages/signal-1.4.8/aarch64-unknown-linux-android"
python3 - "$STAGE" "$JNI" "$CLI" "$PLUGIN_SOURCE" "$FORGE_PLUGIN_SOURCE" "$VER" <<'PYEOF'
import os
import re
import shutil
import subprocess
import sys
from collections import deque
from pathlib import Path

stage, jni, cli = map(Path, sys.argv[1:4])
plugin_roots = [Path(value) for value in sys.argv[4:-1]]
version = sys.argv[-1]
system = {
    "libandroid.so", "libc.so", "libdl.so", "libEGL.so", "libGLESv1_CM.so",
    "libGLESv2.so", "libjnigraphics.so", "liblog.so", "libm.so",
    "libOpenSLES.so", "libstdc++.so",
}

def is_elf(path: Path) -> bool:
    try:
        return path.open("rb").read(4) == b"\x7fELF"
    except OSError:
        return False

def needed(path: Path) -> list[str]:
    result = subprocess.run(["readelf", "-d", path], capture_output=True, text=True)
    if result.returncode != 0:
        raise SystemExit(f"readelf failed for {path}: {result.stderr.strip()}")
    return re.findall(r"\(NEEDED\)\s+Shared library: \[([^]]+)]", result.stdout)

library_roots = [stage / "lib", stage / "lib" / "octave" / version]
by_name: dict[str, Path] = {}
for root in library_roots:
    if not root.is_dir():
        continue
    for directory, dirnames, filenames in os.walk(root):
        dirnames.sort()
        for filename in sorted(filenames):
            path = Path(directory) / filename
            if is_elf(path):
                by_name.setdefault(filename, path)

roots = [cli]
for plugin_root in plugin_roots:
    roots.extend(sorted(path for path in plugin_root.glob("*.oct") if is_elf(path)))
queue = deque(roots)
visited: set[Path] = set()
copied: dict[str, Path] = {}
while queue:
    elf = queue.popleft()
    resolved = elf.resolve()
    if resolved in visited:
        continue
    visited.add(resolved)
    for name in needed(elf):
        if name in system or name in copied:
            continue
        source = by_name.get(name)
        if source is None:
            raise SystemExit(f"missing DT_NEEDED {name} required by {elf}")
        destination = jni / name
        shutil.copyfile(source.resolve(), destination)
        copied[name] = destination
        queue.append(source)

required = {"liboctave.so", "liboctinterp.so", "liboctmex.so", "libc++_shared.so"}
missing = sorted(required - copied.keys())
if missing:
    raise SystemExit("entry/.oct closure misses required libraries: " + ", ".join(missing))
print(f"==> Copied entry/.oct DT_NEEDED closure: {len(copied) + 1} JNI ELF")
PYEOF

# The official Termux packages below currently contain 4 KiB-only PT_LOAD
# segments. Replace only those locked files with reproducibly rebuilt variants.
expected_override_sha="$(sha256sum "$OVERRIDE_LOCK" | awk '{print $1}')"
actual_override_sha="$(cat "$OVERRIDE_DIR/octave-16k-overrides.lock.sha256" 2>/dev/null || true)"
[[ "$actual_override_sha" == "$expected_override_sha" ]] || {
  echo "16 KiB overrides are missing/stale; run native/build-octave-16k-overrides.sh" >&2
  exit 1
}
for name in \
  libandroid-complex-math.so \
  libsharpyuv.so \
  libwebp.so \
  libwebpdemux.so \
  libwebpmux.so; do
  [[ -f "$OVERRIDE_DIR/$name" ]] || {
    echo "missing expected 16 KiB override: $name" >&2
    exit 1
  }
  # libwebpdemux can be loaded dynamically by another embedded runtime and is
  # therefore intentionally retained even when no static Octave edge reaches it.
  cp -a "$OVERRIDE_DIR/$name" "$JNI/$name"
done

# AGP only packages names ending in .so.  Materialize libX.so.N as libX.so,
# rewrite NEEDED/SONAME, remove the versioned file, and remove Termux RPATHs.
PATCHELF=patchelf python3 - "$JNI" "$ASSETS" <<'PYEOF'
import os
import re
import shutil
import subprocess
import sys
from pathlib import Path

jni, assets = map(Path, sys.argv[1:])
patchelf = os.environ["PATCHELF"]

def elf_files(root: Path):
    for directory, dirnames, filenames in os.walk(root):
        dirnames.sort()
        for filename in sorted(filenames):
            path = Path(directory) / filename
            try:
                if path.open("rb").read(4) == b"\x7fELF":
                    yield path
            except OSError:
                pass

versioned: dict[str, Path] = {}
for path in elf_files(jni):
    match = re.match(r"^(.*\.so)\.\d+(?:\.\d+)*$", path.name)
    if match:
        plain = match.group(1)
        if plain in versioned and versioned[plain].read_bytes() != path.read_bytes():
            raise SystemExit(f"multiple incompatible versions normalize to {plain}")
        versioned[plain] = path

renames = {path.name: plain for plain, path in versioned.items()}
for plain, source in versioned.items():
    destination = jni / plain
    if destination.exists() and destination.read_bytes() != source.read_bytes():
        raise SystemExit(f"normalization would overwrite a different {plain}")
    if not destination.exists():
        shutil.copyfile(source, destination)
for source in versioned.values():
    source.unlink()

changed = 0
for path in list(elf_files(jni)) + list(elf_files(assets)):
    dirty = False
    for old, new in renames.items():
        result = subprocess.run(
            [patchelf, "--page-size", "16384", "--replace-needed", old, new, path],
            capture_output=True,
        )
        if result.returncode == 0:
            dirty = True
        elif b"cannot find" not in result.stderr.lower() and b"not found" not in result.stderr.lower():
            raise SystemExit(f"patchelf --replace-needed failed for {path}: {result.stderr.decode()}")
    soname = subprocess.run(
        [patchelf, "--print-soname", path], capture_output=True, text=True, check=True
    ).stdout.strip()
    if soname in renames:
        subprocess.run(
            [patchelf, "--page-size", "16384", "--set-soname", renames[soname], path],
            check=True,
        )
        dirty = True
    dynamic = subprocess.run(["readelf", "-d", path], capture_output=True, check=True).stdout
    if b"RPATH" in dynamic or b"RUNPATH" in dynamic:
        subprocess.run(
            [patchelf, "--page-size", "16384", "--remove-rpath", path], check=True
        )
        dirty = True
    changed += int(dirty)
print(f"==> Normalized {len(versioned)} versioned libraries; patched {changed} ELF files")
PYEOF

# Restore only non-Termux files and never overwrite the newly packaged Octave
# closure.  In particular, the locked Termux libc++ always wins over NDK libc++.
python3 - "$KEEP_DIR" "$JNI" "$OLD_OWNED" "$TERMUX_NAMES" "$OLD_MANIFEST_PRESENT" <<'PYEOF'
import shutil
import sys
from pathlib import Path

keep, destination, old_owned_path, termux_names_path = map(Path, sys.argv[1:5])
old_manifest_present = sys.argv[5] == "1"
old_owned = set(old_owned_path.read_text(encoding="utf-8").splitlines())
termux_names = set(termux_names_path.read_text(encoding="utf-8").splitlines())
# Once a manifest exists, its ownership list is authoritative.  The broad
# Termux-name fallback is only for the one-time migration from a pre-manifest
# payload; otherwise it would drop non-Octave JNI libraries (for example GMP)
# merely because an Octave dependency package happens to contain the same name.
use_termux_name_fallback = not old_manifest_present
restored = []
if keep.is_dir():
    for source in sorted(path for path in keep.iterdir() if path.is_file()):
        name = source.name
        target = destination / name
        if (
            name == "libc++_shared.so"
            or name in old_owned
            or (use_termux_name_fallback and name in termux_names)
            or target.exists()
        ):
            continue
        shutil.copy2(source, target)
        restored.append(name)
print(f"==> Restored {len(restored)} non-Octave JNI files without overwrites")
PYEOF

# Android 15+ can use 16 KiB pages. This is a strict check: binary rewriting
# cannot safely repair pre-linked LOAD segments, so undersized dependencies must
# be rebuilt with the linker flags used by build-octave-16k-overrides.sh.
python3 "$VERIFY_PAGE_SIZE" --page-size 16384 "$JNI" "$ASSETS"

python3 "$VERIFY" \
  --root "$ROOT" \
  --lock-file "$LOCK" \
  --assets-dir "$ASSETS" \
  --jni-dir "$JNI" \
  --write-manifest

# Only verified output reaches the workspace. Both previous directories remain in
# PACKAGE_ROOT until the two-directory switch has completed, and the EXIT trap
# restores them if either rename fails.
mkdir -p "$(dirname "$TARGET_JNI")" "$(dirname "$TARGET_ASSETS")"
if path_exists "$TARGET_JNI"; then JNI_HAD_ORIGINAL=1; fi
if path_exists "$TARGET_ASSETS"; then ASSETS_HAD_ORIGINAL=1; fi
SWAP_STARTED=1
if [[ "$JNI_HAD_ORIGINAL" == 1 ]]; then
  mv "$TARGET_JNI" "$PACKAGE_ROOT/previous-jni"
fi
mv "$JNI" "$TARGET_JNI"
if [[ "$ASSETS_HAD_ORIGINAL" == 1 ]]; then
  mv "$TARGET_ASSETS" "$PACKAGE_ROOT/previous-assets"
fi
mv "$ASSETS" "$TARGET_ASSETS"
COMMITTED=1

echo "==> Packaged locked GNU Octave $VER (arm64-v8a only)"
du -sh "$TARGET_JNI" "$TARGET_ASSETS"

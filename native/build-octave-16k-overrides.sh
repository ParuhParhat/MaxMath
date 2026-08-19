#!/usr/bin/env bash
# Rebuild the small subset of the locked Termux closure which is not compatible
# with Android devices using a 16 KiB kernel page size.

set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
LOCK="$ROOT/native/octave-16k-overrides.lock"
SOURCE_CACHE="$ROOT/.build/src/octave-16k"
WORK="$ROOT/.build/work/octave-16k-overrides"
OUT="$ROOT/.build/dist/octave-16k-overrides/arm64-v8a"

[[ -f "$LOCK" ]] || { echo "missing override lock: $LOCK" >&2; exit 1; }
for tool in cmake curl ninja patchelf python3 sha256sum tar; do
  command -v "$tool" >/dev/null 2>&1 || { echo "missing required tool: $tool" >&2; exit 1; }
done

lock_value() {
  local key="$1"
  sed -n "s/^${key}=//p" "$LOCK"
}

[[ "$(lock_value schemaVersion)" == 1 ]] || { echo "unsupported override lock schema" >&2; exit 1; }
[[ "$(lock_value abi)" == arm64-v8a ]] || { echo "override lock must be arm64-v8a" >&2; exit 1; }
ANDROID_API="$(lock_value androidApi)"
NDK_VERSION="$(lock_value ndkVersion)"
PAGE_SIZE="$(lock_value pageSize)"
[[ "$PAGE_SIZE" == 16384 ]] || { echo "override page size must be 16384" >&2; exit 1; }

if [[ -z "${NDK_PATH:-}" ]]; then
  if [[ -n "${ANDROID_SDK_ROOT:-}" ]]; then
    NDK_PATH="$ANDROID_SDK_ROOT/ndk/$NDK_VERSION"
  elif [[ -d "/opt/android-sdk/ndk/$NDK_VERSION" ]]; then
    NDK_PATH="/opt/android-sdk/ndk/$NDK_VERSION"
  else
    echo "set NDK_PATH or ANDROID_SDK_ROOT" >&2
    exit 1
  fi
fi
TOOLCHAIN="$NDK_PATH/toolchains/llvm/prebuilt/linux-x86_64"
CC="$TOOLCHAIN/bin/aarch64-linux-android${ANDROID_API}-clang"
STRIP="$TOOLCHAIN/bin/llvm-strip"
TOOLCHAIN_FILE="$NDK_PATH/build/cmake/android.toolchain.cmake"
[[ -x "$CC" && -x "$STRIP" && -f "$TOOLCHAIN_FILE" ]] || {
  echo "incomplete Android NDK toolchain: $NDK_PATH" >&2
  exit 1
}

mkdir -p "$SOURCE_CACHE" "$ROOT/.build/work" "$ROOT/.build/dist"

download_locked() {
  local url="$1" destination="$2" expected="$3" temporary
  temporary="${destination}.part"
  if [[ -f "$destination" ]] && echo "$expected  $destination" | sha256sum -c - >/dev/null 2>&1; then
    return
  fi
  rm -f "$temporary"
  curl -fsSL --retry 3 --retry-all-errors --retry-delay 2 --max-time 300 \
    -o "$temporary" "$url"
  echo "$expected  $temporary" | sha256sum -c - >/dev/null || {
    echo "source SHA-256 mismatch: $destination" >&2
    rm -f "$temporary"
    exit 1
  }
  mv "$temporary" "$destination"
}

COMPLEX_ARCHIVE="$SOURCE_CACHE/android-complex-math-$(lock_value complexMathVersion).tar.gz"
COMPLEX_NAMESPACE_ARCHIVE="$SOURCE_CACHE/android-libm-src-$(lock_value complexMathVersion).tar.gz"
WEBP_ARCHIVE="$SOURCE_CACHE/libwebp-v$(lock_value libwebpVersion).tar.gz"
download_locked "$(lock_value complexMathUrl)" "$COMPLEX_ARCHIVE" "$(lock_value complexMathSha256)"
download_locked \
  "$(lock_value complexMathNamespaceUrl)" \
  "$COMPLEX_NAMESPACE_ARCHIVE" \
  "$(lock_value complexMathNamespaceSha256)"
download_locked "$(lock_value libwebpUrl)" "$WEBP_ARCHIVE" "$(lock_value libwebpSha256)"

rm -rf -- "$WORK"
mkdir -p \
  "$WORK/complex-src" \
  "$WORK/complex-obj" \
  "$WORK/src" \
  "$WORK/webp-src" \
  "$WORK/webp-build"
tar xzf "$COMPLEX_ARCHIVE" -C "$WORK/complex-src"
tar xzf "$COMPLEX_NAMESPACE_ARCHIVE" -C "$WORK/src"
tar xzf "$WEBP_ARCHIVE" -C "$WORK/webp-src" --strip-components=1

LINK_PAGE_FLAGS=(
  "-Wl,-z,max-page-size=$PAGE_SIZE"
  "-Wl,-z,common-page-size=$PAGE_SIZE"
)

for source in "$WORK"/complex-src/*.c; do
  "$CC" -O2 -fPIC -D__USE_GNU -c "$source" \
    -o "$WORK/complex-obj/$(basename "${source%.c}").o"
done
"$CC" -shared "${LINK_PAGE_FLAGS[@]}" -Wl,-soname,libandroid-complex-math.so \
  -o "$WORK/libandroid-complex-math.so" "$WORK"/complex-obj/*.o -lm

cmake -S "$WORK/webp-src" -B "$WORK/webp-build" -G Ninja \
  -DCMAKE_TOOLCHAIN_FILE="$TOOLCHAIN_FILE" \
  -DANDROID_ABI=arm64-v8a \
  -DANDROID_PLATFORM="android-$ANDROID_API" \
  -DANDROID_SUPPORT_FLEXIBLE_PAGE_SIZES=ON \
  -DCMAKE_BUILD_TYPE=Release \
  -DBUILD_SHARED_LIBS=ON \
  -DWEBP_BUILD_ANIM_UTILS=OFF \
  -DWEBP_BUILD_CWEBP=OFF \
  -DWEBP_BUILD_DWEBP=OFF \
  -DWEBP_BUILD_EXTRAS=OFF \
  -DWEBP_BUILD_GIF2WEBP=OFF \
  -DWEBP_BUILD_IMG2WEBP=OFF \
  -DWEBP_BUILD_VWEBP=OFF \
  -DWEBP_BUILD_WEBPINFO=OFF \
  -DWEBP_BUILD_WEBPMUX=OFF \
  -DCMAKE_SHARED_LINKER_FLAGS="${LINK_PAGE_FLAGS[*]}"
cmake --build "$WORK/webp-build" --target sharpyuv webp webpdemux libwebpmux

rm -rf -- "$OUT"
mkdir -p "$OUT"
cp "$WORK/libandroid-complex-math.so" "$OUT/libandroid-complex-math.so"
for name in sharpyuv webp webpdemux webpmux; do
  source="$(find "$WORK/webp-build" -type f -name "lib${name}.so*" -print | sort | head -n 1)"
  [[ -n "$source" ]] || { echo "missing built lib${name}" >&2; exit 1; }
  cp "$source" "$OUT/lib${name}.so"
  patchelf --page-size "$PAGE_SIZE" --set-soname "lib${name}.so" "$OUT/lib${name}.so"
done

"$STRIP" --strip-unneeded "$OUT"/*.so
sha256sum "$LOCK" | awk '{print $1}' > "$OUT/octave-16k-overrides.lock.sha256"
python3 "$ROOT/native/verify-elf-page-size.py" --page-size "$PAGE_SIZE" "$OUT"
echo "16 KiB Octave overrides ready: $OUT"
sha256sum "$OUT"/*.so

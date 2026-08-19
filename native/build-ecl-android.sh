#!/usr/bin/env bash
set -euo pipefail

if [ $# -ne 1 ]; then
  echo "用法: $0 <arm64-v8a|x86_64>"
  exit 1
fi
ABI="$1"

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
SRC="$ROOT/.build/src"
DIST="$ROOT/.build/dist"
ECL_VERSION="${ECL_VERSION:-26.3.27}"
NDK_VERSION="${NDK_VERSION:-27.2.12479018}"
if [ -z "${NDK_PATH:-}" ]; then
  if [ -z "${ANDROID_SDK_ROOT:-}" ]; then
    echo "请设置 ANDROID_SDK_ROOT 或 NDK_PATH"
    exit 1
  fi
  NDK_PATH="$ANDROID_SDK_ROOT/ndk/$NDK_VERSION"
fi
ANDROID_API="${ANDROID_API:-26}"

ECL_SRC="$SRC/ecl-${ECL_VERSION}"
[ -d "$ECL_SRC" ] || { echo "缺少 ECL 源码"; exit 1; }
[ -x "$DIST/ecl-host/bin/ecl" ] || { echo "缺少宿主 ECL，先运行 build-host-ecl.sh"; exit 1; }
[ -d "$NDK_PATH/toolchains/llvm/prebuilt/linux-x86_64" ] || { echo "NDK 不存在: $NDK_PATH"; exit 1; }

TOOLCHAIN="$NDK_PATH/toolchains/llvm/prebuilt/linux-x86_64"
case "$ABI" in
  arm64-v8a)
    TARGET="aarch64-linux-android"
    CROSS_CONFIG="android-arm64.cross_config"
    ;;
  x86_64)
    TARGET="x86_64-linux-android"
    CROSS_CONFIG="android-x86_64.cross_config"
    ;;
  *)
    echo "不支持的 ABI: $ABI"
    exit 1
    ;;
esac

OUT="$DIST/ecl-android/$ABI"
mkdir -p "$OUT"
cd "$ECL_SRC"
make distclean >/dev/null 2>&1 || true

export CC="$TOOLCHAIN/bin/clang --target=${TARGET}${ANDROID_API}"
export LD="$TOOLCHAIN/bin/ld"
export AR="$TOOLCHAIN/bin/llvm-ar"
export RANLIB="$TOOLCHAIN/bin/llvm-ranlib"
export ECL_TO_RUN="$DIST/ecl-host/bin/ecl"
export CFLAGS="-O2 -fPIC"
export LDFLAGS="-fPIC -Wl,-z,max-page-size=16384 -Wl,-z,common-page-size=16384"

if [ -f "src/util/$CROSS_CONFIG" ]; then
  CROSS_ARG="--with-cross-config=$PWD/src/util/$CROSS_CONFIG"
else
  # 官方只有 android-arm.cross_config；aarch64/x86_64 先尝试同款
  CROSS_ARG="--with-cross-config=$PWD/src/util/android-arm.cross_config"
  echo "警告：$CROSS_CONFIG 不存在，回退使用 android-arm.cross_config"
fi

./configure --host="$TARGET" \
  --prefix="$OUT" \
  --disable-c99complex \
  $CROSS_ARG
make -j"$(nproc)"
make install

"$TOOLCHAIN/bin/llvm-strip" --strip-unneeded "$OUT/lib/libecl.so"
python3 "$ROOT/native/verify-elf-page-size.py" --page-size 16384 "$OUT/lib/libecl.so"

echo "Android ECL（$ABI）已安装到 $OUT"
ls "$OUT/lib" | head

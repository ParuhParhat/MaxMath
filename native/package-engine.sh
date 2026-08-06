#!/usr/bin/env bash
set -euo pipefail

if [ $# -ne 1 ]; then
  echo "用法: $0 <arm64-v8a|x86_64>"
  exit 1
fi
ABI="$1"

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
DIST="$ROOT/.build/dist"
TARGET="$ROOT/app/src/main/assets/engine"
JNI_TARGET="$ROOT/app/src/main/jniLibs/$ABI"
MAXIMA_VERSION="${MAXIMA_VERSION:-5.49.0}"

MAXIMA_DIR="$DIST/maxima-android/$ABI"
ECL_ANDROID="$DIST/ecl-android/$ABI"
[ -d "$MAXIMA_DIR" ] || { echo "缺少 Maxima 产物（$ABI）"; exit 1; }
[ -d "$ECL_ANDROID" ] || { echo "缺少 ECL 产物（$ABI）"; exit 1; }

mkdir -p "$TARGET/bin" "$TARGET/lib" "$TARGET/share"
# 可执行文件只进 jniLibs（Android 10+ 禁止从 filesDir execve），assets 里
# 不再放 maxima 二进制，避免误导后续维护者。
cp -a "$MAXIMA_DIR/lib/maxima/." "$TARGET/lib/maxima/"
# 标准 autoconf 布局：Maxima 的 file_search 指向
# <prefix>/share/maxima/<version>/share/**（缺少这一层会导致共享包
# 找不到文件）；lisp-utils 是部分 share 包在 ECL 下的运行时依赖。
cp -a "$MAXIMA_DIR/share/maxima/$MAXIMA_VERSION/." \
    "$TARGET/share/maxima/$MAXIMA_VERSION/share/"
# 绘图已改 Matplotlib 渲染，不再打包 draw 共享包，避免 ECL 在设备端
# 尝试运行时编译 draw（缺 include 目录会报错）。
rm -rf "$TARGET/share/maxima/$MAXIMA_VERSION/share/draw"
if [ -d "$ROOT/.build/src/maxima-$MAXIMA_VERSION/lisp-utils" ]; then
  cp -a "$ROOT/.build/src/maxima-$MAXIMA_VERSION/lisp-utils" \
      "$TARGET/share/maxima/$MAXIMA_VERSION/share/"
fi

# Android 10+ 禁止从 filesDir execve（W^X 策略）；可执行文件与 libecl.so
# 必须放在 jniLibs，随 APK 解压到 nativeLibraryDir 才能运行。
mkdir -p "$JNI_TARGET"
cp -a "$MAXIMA_DIR/bin/maxima" "$JNI_TARGET/libmaxima.so"
cp -a "$ECL_ANDROID/lib/libecl.so" "$JNI_TARGET/libecl.so"
# 其余 ECL 运行文件（module .fas、encodings、licenses）仍是数据，留在 assets。
find "$ECL_ANDROID/lib" -maxdepth 1 -mindepth 1 -not -name 'libecl.so' -exec cp -a {} "$TARGET/lib/" \;

echo "引擎已打包到 $TARGET（ABI: $ABI）"
du -sh "$TARGET"

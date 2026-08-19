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
MAXIMA_VERSION="${MAXIMA_VERSION:-5.49.0}"
NDK_VERSION="${NDK_VERSION:-27.2.12479018}"
if [ -z "${NDK_PATH:-}" ]; then
  if [ -z "${ANDROID_SDK_ROOT:-}" ]; then
    echo "请设置 ANDROID_SDK_ROOT 或 NDK_PATH"
    exit 1
  fi
  NDK_PATH="$ANDROID_SDK_ROOT/ndk/$NDK_VERSION"
fi
ANDROID_API="${ANDROID_API:-26}"

MAXIMA_SRC="$SRC/maxima-${MAXIMA_VERSION}"
ECL_ANDROID="$DIST/ecl-android/$ABI"
HOST_ECL="$DIST/ecl-host/bin/ecl"
[ -d "$MAXIMA_SRC" ] || { echo "缺少 Maxima 源码"; exit 1; }
[ -d "$ECL_ANDROID" ] || { echo "缺少 Android ECL（$ABI），先运行 build-ecl-android.sh"; exit 1; }
[ -x "$HOST_ECL" ] || { echo "缺少宿主 ECL，先运行 build-host-ecl.sh"; exit 1; }

TOOLCHAIN="$NDK_PATH/toolchains/llvm/prebuilt/linux-x86_64"
case "$ABI" in
  arm64-v8a) TARGET="aarch64-linux-android" ;;
  x86_64)   TARGET="x86_64-linux-android" ;;
  *) echo "不支持的 ABI: $ABI"; exit 1 ;;
esac

OUT="$DIST/maxima-android/$ABI"
WORK="$ROOT/.build/work/maxima-android/$ABI"
rm -r -- "$OUT" 2>/dev/null || true
rm -r -- "$WORK" 2>/dev/null || true
mkdir -p "$OUT/bin" "$OUT/lib/maxima" "$OUT/share/maxima" "$WORK"

# 1) 生成 autoconf-variables.lisp（configure 会用宿主 ECL 探测，产物仅作源文件）
cd "$MAXIMA_SRC"
make distclean >/dev/null 2>&1 || true
export PATH="$TOOLCHAIN/bin:$PATH"
export MAKEINFO="$ROOT/native/fake-makeinfo.sh"
# Maxima's configure prefers `git describe` over AC_INIT's release version.
# The extracted tarball lives below the MaxMath worktree, so without a ceiling
# it accidentally reads the outer repository tag (for example
# v1.1.0-2-g...-dirty). That value becomes *autoconf-version* and makes the
# Android binary search share/maxima/<wrong-version>/ on every startup.
ac_cv_prog_git_found=false GIT_CEILING_DIRECTORIES="$MAXIMA_SRC" \
  ./configure --with-ecl="$HOST_ECL" --disable-build-docs >"$WORK/maxima-configure.log" 2>&1

AUTOCONF_VARIABLES="$MAXIMA_SRC/src/autoconf-variables.lisp"
COMPILED_MAXIMA_VERSION="$(sed -n 's/.*\*autoconf-version\* "\([^"]*\)".*/\1/p' "$AUTOCONF_VARIABLES")"
if [ "$COMPILED_MAXIMA_VERSION" != "$MAXIMA_VERSION" ]; then
  echo "Maxima 编译版本目录错误：compiled=$COMPILED_MAXIMA_VERSION expected=$MAXIMA_VERSION"
  exit 1
fi

# 2) 目标 ECL 的 cmpdefs 用 defvar，宿主 ECL 已有同名变量时不会覆盖，
#    必须改成 defparameter 强制生效（gist 同款处理）。
ECL_BUILD_DIR="$SRC/ecl-26.3.27/build"
CMPDEFS_PARAM="$WORK/cmpdefs-param.lsp"
sed 's/(defvar /(defparameter /g' "$ECL_BUILD_DIR/cmp/cmpdefs.lsp" > "$CMPDEFS_PARAM"

# 3) 用宿主 ECL 驱动交叉编译：Lisp -> C -> NDK clang -> Android libecl
cd "$MAXIMA_SRC/src"
mkdir -p binary-ecl/numerical/slatec
export ECL_ANDROID_CMPDEFS="$CMPDEFS_PARAM"
export AR="$TOOLCHAIN/bin/llvm-ar"
export RANLIB="$TOOLCHAIN/bin/llvm-ranlib"
"$HOST_ECL" --load "$ROOT/native/maxima-cross.lisp" >"$WORK/maxima-cross-build.log" 2>&1

# 4) 组装标准 prefix 布局（与 package-engine.sh 期望一致）
MAXIMA_BIN="$MAXIMA_SRC/src/binary-ecl/maxima"
cp "$MAXIMA_BIN" "$OUT/bin/maxima"
printf '%s\n' "$COMPILED_MAXIMA_VERSION" > "$OUT/maxima-compiled-version.txt"
mkdir -p "$OUT/lib/maxima/$MAXIMA_VERSION/binary-ecl"
cp "$MAXIMA_BIN" "$OUT/lib/maxima/$MAXIMA_VERSION/binary-ecl/maxima"
cp "$ECL_ANDROID/lib/libecl.so" "$OUT/lib/libecl.so"
cp -a "$MAXIMA_SRC/share/." "$OUT/share/maxima/$MAXIMA_VERSION/"

"$TOOLCHAIN/bin/llvm-strip" --strip-unneeded "$OUT/bin/maxima" "$OUT/lib/libecl.so"
python3 "$ROOT/native/verify-elf-page-size.py" --page-size 16384 \
  "$OUT/bin/maxima" "$OUT/lib/libecl.so"

echo "Android Maxima（$ABI）已组装到 $OUT"
du -sh "$OUT"
file "$OUT/bin/maxima"

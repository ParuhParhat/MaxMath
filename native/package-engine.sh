#!/usr/bin/env bash
set -euo pipefail

if [ $# -ne 1 ]; then
  echo "用法: $0 <arm64-v8a>"
  exit 1
fi
ABI="$1"
if [ "$ABI" != "arm64-v8a" ]; then
  echo "Maxima 运行时仅支持 arm64-v8a：$ABI"
  exit 1
fi

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
VERIFY_PAGE_SIZE="$ROOT/native/verify-elf-page-size.py"
VERIFY_RUNTIME="$ROOT/native/verify-engine-runtime.py"
DIST="$ROOT/.build/dist"
ASSET_TARGET="$ROOT/app/src/main/assets/engine"
JNI_TARGET="$ROOT/app/src/main/jniLibs/$ABI"
MAXIMA_VERSION="${MAXIMA_VERSION:-5.49.0}"
PACKAGE_ROOT="$ROOT/.build/work/package-engine-$ABI"
TARGET="$PACKAGE_ROOT/runtime"
ASSET_CANDIDATE="$PACKAGE_ROOT/assets"

MAXIMA_DIR="$DIST/maxima-android/$ABI"
ECL_ANDROID="$DIST/ecl-android/$ABI"
COMPILED_VERSION_FILE="$MAXIMA_DIR/maxima-compiled-version.txt"
[ -f "$VERIFY_PAGE_SIZE" ] || { echo "缺少 ELF 页面对齐验证器（$VERIFY_PAGE_SIZE）"; exit 1; }
[ -f "$VERIFY_RUNTIME" ] || { echo "缺少 Maxima 运行时验证器（$VERIFY_RUNTIME）"; exit 1; }
for tool in patchelf python3; do
  command -v "$tool" >/dev/null 2>&1 || { echo "缺少必需工具：$tool"; exit 1; }
done
[ -d "$MAXIMA_DIR" ] || { echo "缺少 Maxima 产物（$ABI）"; exit 1; }
[ -d "$ECL_ANDROID" ] || { echo "缺少 ECL 产物（$ABI）"; exit 1; }
[ -f "$COMPILED_VERSION_FILE" ] || { echo "缺少 Maxima 编译版本证明，请重新运行 build-maxima-android.sh"; exit 1; }
ECL_DATA_DIR="$(find "$ECL_ANDROID/lib" -maxdepth 1 -mindepth 1 -type d -name 'ecl-*' | sort | tail -n 1)"
[ -n "$ECL_DATA_DIR" ] || { echo "缺少 ECL 数据目录"; exit 1; }
ECL_VERSION="${ECL_DATA_DIR##*/ecl-}"

# 先清空再打包：脚本只做增量 cp，历史遗留文件（旧版 libecl.so、
# package-moa-engine.sh 解压的 additions/qepcad）会一直留在工作区并被
# 打进 APK。必须整目录重建，assets 才等于本次产物。
rm -rf "$PACKAGE_ROOT"
mkdir -p "$TARGET/bin" "$TARGET/lib" "$TARGET/share"
# 可执行文件只进 jniLibs（Android 10+ 禁止从 filesDir execve），assets 里
# 不再放 maxima 二进制，避免误导后续维护者。
cp -a "$MAXIMA_DIR/lib/maxima/." "$TARGET/lib/maxima/"
# binary-ecl/maxima 与 jniLibs/libmaxima.so 逐字节相同（约 12MB）：assets
# 副本既进 APK 又解压到 filesDir，而 Android 10+ 根本不允许从那里 execve。
rm -rf "$TARGET/lib/maxima/$MAXIMA_VERSION/binary-ecl"
# 标准 autoconf 布局：Maxima 的 file_search 指向
# <prefix>/share/maxima/<version>/share/**（缺少这一层会导致共享包
# 找不到文件）；lisp-utils 是部分 share 包在 ECL 下的运行时依赖。
mkdir -p "$TARGET/share/maxima/$MAXIMA_VERSION/share"
cp -a "$MAXIMA_DIR/share/maxima/$MAXIMA_VERSION/." \
    "$TARGET/share/maxima/$MAXIMA_VERSION/share/"
# 绘图已改 Matplotlib 渲染，不再打包 draw 共享包，避免 ECL 在设备端
# 尝试运行时编译 draw（缺 include 目录会报错）。
rm -rf "$TARGET/share/maxima/$MAXIMA_VERSION/share/draw"
if [ -d "$ROOT/.build/src/maxima-$MAXIMA_VERSION/lisp-utils" ]; then
  cp -a "$ROOT/.build/src/maxima-$MAXIMA_VERSION/lisp-utils" \
      "$TARGET/share/maxima/$MAXIMA_VERSION/share/"
fi

# init.lisp 模板：占位符由 EngineInstaller.writeInitLisp 在运行时替换。
# 过去只有 package-moa-engine.sh 生成它，本脚本清空 assets 后必须自己产出，
# 否则 init.lisp 为空、Maxima 找不到 share 树。
cat > "$TARGET/init.lisp.template" <<'EOF'
;;; MaxMath engine init (paths filled at runtime)
(setq *maxima-dir* "__MAXIMA_DIR__")
(defun maxima-getenv (a)
  (cond ((string-equal a "MAXIMA_PREFIX") *maxima-dir*)
        ((string-equal a "MAXIMA_TEMPDIR") "__TEMP_DIR__")
        ((string-equal a "MAXIMA_USERDIR") "__USER_DIR__")
        (t nil)))
(setq *maxima-default-layout-autotools* "true")

;;; 常驻进程的完成信号。计算结果本身由 with_stdout 写进文件，stdout 只用来
;;; 传这一行；finish-output 是阻塞刷新，解决“块缓冲下哨兵永远到不了原生层”
;;; ——正是当初只能靠“进程退出”表示完成的原因。
(defun $maxmath_done ()
  (format *standard-output* "~&<<<MAXMATH_DONE>>>~%")
  (finish-output *standard-output*)
  '$done)
EOF

# Android 10+ 禁止从 filesDir execve（W^X 策略）；可执行文件与 libecl.so
# 必须放在 jniLibs，随 APK 解压到 nativeLibraryDir 才能运行。
mkdir -p "$JNI_TARGET"
cp -a "$MAXIMA_DIR/bin/maxima" "$JNI_TARGET/libmaxima.so"
cp -a "$ECL_ANDROID/lib/libecl.so" "$JNI_TARGET/libecl.so"
# Cross-build paths must never leak into the APK. Supplying page-size here also
# keeps any segment which patchelf needs to add compatible with 16 KiB devices.
for elf in "$JNI_TARGET/libmaxima.so" "$JNI_TARGET/libecl.so"; do
  patchelf --page-size 16384 --remove-rpath "$elf"
done
# Refuse 4 KiB-only ECL/Maxima outputs; they cannot be repaired after linking.
python3 "$VERIFY_PAGE_SIZE" --page-size 16384 \
  "$JNI_TARGET/libmaxima.so" "$JNI_TARGET/libecl.so"
# 其余 ECL 运行文件（module .fas、encodings、licenses）仍是数据，留在 assets。
find "$ECL_ANDROID/lib" -maxdepth 1 -mindepth 1 -not -name 'libecl.so' -exec cp -a {} "$TARGET/lib/" \;

# ECL 的 .a 是链接期静态库，设备端永远用不到；help.doc/TAGS/ecl_min 是
# 开发期产物。sb-bsd-sockets.fas 等 .fas 与 encodings/ 必须保留
# （EngineInstaller.findEclDataDir 以 sb-bsd-sockets.fas 定位 ECLDIR）。
find "$TARGET/lib" -maxdepth 2 -name '*.a' -delete
rm -f "$TARGET/lib"/ecl-*/help.doc "$TARGET/lib"/ecl-*/TAGS "$TARGET/lib"/ecl-*/ecl_min

# share 树里的文档对离线 App 没有价值：13 个 PDF 手册就占 9.3MB。
# 只删文档，不动 .mac/.lisp，raw 模式仍可 load 任意共享包。
find "$TARGET/share" \
  \( -name '*.pdf' -o -name '*.texi' -o -name '*.info' -o -name '*.html' \
     -o -name '*.dem' -o -name '*.usg' -o -name '*.tex' -o -name '*.TEX' \) \
  -delete

python3 "$VERIFY_RUNTIME" \
  --runtime "$TARGET" \
  --jni "$JNI_TARGET" \
  --assets "$ASSET_CANDIDATE" \
  --maxima-version "$MAXIMA_VERSION" \
  --compiled-version-file "$COMPILED_VERSION_FILE" \
  --ecl-version "$ECL_VERSION" \
  --abi "$ABI" \
  --write

# Candidate is fully built and verified before replacing the previous packaged assets.
ASSET_BACKUP="$PACKAGE_ROOT/previous-assets"
if [ -e "$ASSET_TARGET" ]; then
  mv "$ASSET_TARGET" "$ASSET_BACKUP"
fi
if ! mv "$ASSET_CANDIDATE" "$ASSET_TARGET"; then
  if [ -e "$ASSET_BACKUP" ]; then
    mv "$ASSET_BACKUP" "$ASSET_TARGET" || true
  fi
  echo "无法启用新的 Maxima assets，已尝试恢复旧载荷"
  exit 1
fi
rm -rf "$ASSET_BACKUP"

echo "引擎已打包到 $ASSET_TARGET（ABI: $ABI）"
du -sh "$ASSET_TARGET"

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

# 先清空再打包：脚本只做增量 cp，历史遗留文件（旧版 libecl.so、
# package-moa-engine.sh 解压的 additions/qepcad）会一直留在工作区并被
# 打进 APK。必须整目录重建，assets 才等于本次产物。
rm -rf "$TARGET"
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

echo "引擎已打包到 $TARGET（ABI: $ABI）"
du -sh "$TARGET"

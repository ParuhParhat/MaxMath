#!/usr/bin/env bash
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
MOA="${1:-$ROOT/.build/moa-as/app/src/main/assets}"
TARGET="$ROOT/app/src/main/assets/engine"

[ -f "$MOA/maxima.pie.zip" ] || { echo "缺少 MoA assets: $MOA"; exit 1; }

mkdir -p "$TARGET"

unzip -o -q "$MOA/maxima.pie.zip" -d "$TARGET"
unzip -o -q "$MOA/maxima.x86.pie.zip" -d "$TARGET"
unzip -o -q "$MOA/maxima-5.41.0.zip" -d "$TARGET"
unzip -o -q "$MOA/additions.zip" -d "$TARGET"

cat > "$TARGET/init.lisp.template" <<'EOF'
;;; MaxMath engine init (paths filled at runtime)
(setq *maxima-dir* "__MAXIMA_DIR__")
(defun maxima-getenv (a)
  (cond ((string-equal a "MAXIMA_PREFIX") *maxima-dir*)
        ((string-equal a "MAXIMA_TEMPDIR") "__TEMP_DIR__")
        ((string-equal a "MAXIMA_USERDIR") "__USER_DIR__")
        (t nil)))
(setq *maxima-default-layout-autotools* "false")
EOF

echo "MoA 引擎已打包到 $TARGET"
du -sh "$TARGET"

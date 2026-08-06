#!/usr/bin/env bash
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
SRC="$ROOT/.build/src"
DIST="$ROOT/.build/dist"
MAXIMA_VERSION="${MAXIMA_VERSION:-5.49.0}"

MAXIMA_SRC="$SRC/maxima-${MAXIMA_VERSION}"
ECL_HOST="$DIST/ecl-host"
[ -d "$MAXIMA_SRC" ] || { echo "缺少 Maxima 源码"; exit 1; }
[ -x "$ECL_HOST/bin/ecl" ] || { echo "缺少宿主 ECL，先运行 build-host-ecl.sh"; exit 1; }

OUT="$DIST/maxima-host"
mkdir -p "$OUT"
cd "$MAXIMA_SRC"
make distclean >/dev/null 2>&1 || true

export PATH="$ECL_HOST/bin:$PATH"
export MAKEINFO="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)/fake-makeinfo.sh"
./configure --prefix="$OUT" \
  --with-ecl="$ECL_HOST/bin/ecl" \
  --disable-xmaxima \
  --disable-build-docs \
  --disable-gcl
make -j"$(nproc)"
make install

echo "宿主 Maxima 已安装到 $OUT"
"$OUT/bin/maxima" --version | head -1

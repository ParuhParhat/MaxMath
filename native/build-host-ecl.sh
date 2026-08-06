#!/usr/bin/env bash
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
SRC="$ROOT/.build/src"
DIST="$ROOT/.build/dist"
ECL_VERSION="${ECL_VERSION:-26.3.27}"

ECL_SRC="$SRC/ecl-${ECL_VERSION}"
[ -d "$ECL_SRC" ] || { echo "缺少 ECL 源码，先运行 download-sources.sh"; exit 1; }

mkdir -p "$DIST"
PREFIX="$DIST/ecl-host"

cd "$ECL_SRC"
make distclean >/dev/null 2>&1 || true
./configure --prefix="$PREFIX" --enable-c99complex=no
make -j"$(nproc)"
make install

"$PREFIX/bin/ecl" --version | head -1
echo "宿主 ECL 已安装到 $PREFIX"

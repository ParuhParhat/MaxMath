#!/usr/bin/env bash
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
SRC="$ROOT/.build/src"
mkdir -p "$SRC"
cd "$SRC"

ECL_VERSION="${ECL_VERSION:-26.3.27}"
MAXIMA_VERSION="${MAXIMA_VERSION:-5.49.0}"

if [ ! -f "ecl-${ECL_VERSION}.tgz" ]; then
  curl -fsSL -o "ecl-${ECL_VERSION}.tgz" \
    "https://ecl.common-lisp.dev/static/files/release/ecl-${ECL_VERSION}.tgz"
fi
if [ ! -d "ecl-${ECL_VERSION}" ]; then
  tar xzf "ecl-${ECL_VERSION}.tgz"
fi

if [ ! -f "maxima-${MAXIMA_VERSION}.tar.gz" ]; then
  curl -fsSL -o "maxima-${MAXIMA_VERSION}.tar.gz" \
    "https://downloads.sourceforge.net/project/maxima/Maxima-source/${MAXIMA_VERSION}-source/maxima-${MAXIMA_VERSION}.tar.gz"
fi
if [ ! -d "maxima-${MAXIMA_VERSION}" ]; then
  tar xzf "maxima-${MAXIMA_VERSION}.tar.gz"
fi

echo "源码就绪：$SRC"

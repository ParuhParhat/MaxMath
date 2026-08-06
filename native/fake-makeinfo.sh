#!/usr/bin/env bash
# 无 texinfo 环境时替代 makeinfo：创建目标输出空文件，保证 Maxima 文档目录可构建。
out=""
prev=""
for a in "$@"; do
  case "$a" in
    -o=*|--output=*)
      out="${a#*=}"
      ;;
    *)
      if [ "$prev" = "-o" ] || [ "$prev" = "--output" ]; then
        out="$a"
      fi
      prev="$a"
      ;;
  esac
done
if [ -n "$out" ]; then
  mkdir -p "$(dirname "$out")"
  : > "$out"
fi
exit 0

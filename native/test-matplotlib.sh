#!/usr/bin/env bash
set -euo pipefail

# 宿主冒烟测试：验证 engine/src/main/python/plot_renderer.py 能独立渲染
# 2D/3D/等高线 PNG（不依赖 Android/Chaquopy）。与设备端使用同一份脚本。
#
# 用法：./native/test-matplotlib.sh

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
RENDERER="$ROOT/engine/src/main/python/plot_renderer.py"
PY="${PYTHON:-python3.10}"
VENV="$ROOT/.build/matplotlib-venv"

if [ ! -d "$VENV" ]; then
  "$PY" -m venv "$VENV"
fi
"$VENV/bin/pip" install -q \
  "matplotlib==3.6.0" \
  "numpy==1.23.3" \
  "contourpy==1.0.5" \
  "kiwisolver==1.4.5" \
  "pillow==9.2.0"

"$VENV/bin/python" - "$RENDERER" <<'PY'
import importlib.util
import json
import pathlib
import sys

path = pathlib.Path(sys.argv[1])
spec = importlib.util.spec_from_file_location("plot_renderer", path)
module = importlib.util.module_from_spec(spec)
spec.loader.exec_module(module)

cases = {
    "plot2d": {
        "kind": "plot2d",
        "functions": ["np.sin(x)", "x**2", "2.0"],
        "xMin": -3.0,
        "xMax": 3.0,
        "yMin": -2.0,
        "yMax": 4.0,
        "zeros": [[0.0, 0.0]],
        "extrema": [[-1.570796, -1.0]],
    },
    "plot2d_constant": {
        "kind": "plot2d",
        "functions": ["3.0"],
        "xMin": -1.0,
        "xMax": 1.0,
        "yMin": 0.0,
        "yMax": 5.0,
    },
    "plot3d": {
        "kind": "plot3d",
        "expression": "x**2 - y**2",
        "xMin": -2.0,
        "xMax": 2.0,
        "yMin": -2.0,
        "yMax": 2.0,
        "azimuth": 60.0,
        "elevation": 30.0,
    },
    "plot3d_constant": {
        "kind": "plot3d",
        "expression": "2.5",
        "xMin": -1.0,
        "xMax": 1.0,
        "yMin": -1.0,
        "yMax": 1.0,
    },
    "contour": {
        "kind": "contour",
        "expression": "x**2 + y**2",
        "xMin": -2.0,
        "xMax": 2.0,
        "yMin": -2.0,
        "yMax": 2.0,
    },
}

for name, spec in cases.items():
    data = module.render(json.dumps(spec))
    assert data[:8] == b"\x89PNG\r\n\x1a\n", f"{name}: 不是有效 PNG"
    assert len(data) > 500, f"{name}: PNG 过小"
    print(f"{name}: {len(data)} bytes OK")
PY

echo "Matplotlib 渲染器宿主冒烟通过"

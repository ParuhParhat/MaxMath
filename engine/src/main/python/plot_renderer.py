"""MaxMath Matplotlib 渲染器。

纯 Python 实现，不依赖 Chaquopy/Android API，可在宿主机直接测试。
对外唯一入口 render(spec_json: str) -> bytes（PNG 字节）。

spec_json 契约（由 Kotlin 侧 PlotSpecBuilder 生成）：
{
  "kind": "plot2d" | "plot3d" | "contour",
  "functions": ["np.sin(x)", "x**2"],        # 仅 plot2d
  "expression": "x**2 - y**2",               # 仅 plot3d / contour
  "xMin": -5.0, "xMax": 5.0,
  "yMin": -5.0, "yMax": 5.0,
  "azimuth": 60.0, "elevation": 30.0,        # 仅 plot3d
  "zeros": [[x, 0.0], ...],                  # 仅 plot2d，可空
  "extrema": [[x, y], ...]                   # 仅 plot2d，可空
}
"""

import io
import json
import os
import tempfile

# Android 上没有系统字体缓存目录，必须在导入 matplotlib 前设置
# MPLCONFIGDIR，否则字体缓存写入失败会导致渲染报错。
os.environ.setdefault(
    "MPLCONFIGDIR",
    os.path.join(os.environ.get("HOME") or tempfile.gettempdir(), ".matplotlib"),
)

import matplotlib

matplotlib.use("Agg")  # 无 GUI 后端，必须在导入 pyplot 前设置

import matplotlib.pyplot as plt
import numpy as np


def _eval(expr, variables):
    scope = {"np": np, "__builtins__": {}}
    scope.update(variables)
    return eval(expr, scope, {})


def _as_float_array(value):
    return np.asarray(value, dtype=float)


def _eval_array(expr, variables, shape):
    """求值并把标量广播到网格/采样形状，保证常量函数也能绘图。"""
    value = _as_float_array(_eval(expr, variables))
    if value.ndim == 0:
        return np.full(shape, float(value))
    return value


def _parse_points(data):
    return [(float(x), float(y)) for x, y in (data or [])]


def _save(fig):
    buf = io.BytesIO()
    try:
        fig.savefig(buf, format="png", dpi=100, bbox_inches="tight")
        return buf.getvalue()
    finally:
        plt.close(fig)


def _grid(spec, size=100):
    x = np.linspace(float(spec["xMin"]), float(spec["xMax"]), size)
    y = np.linspace(float(spec["yMin"]), float(spec["yMax"]), size)
    return np.meshgrid(x, y)


def render(spec_json):
    spec = json.loads(spec_json)
    kind = spec["kind"]
    if kind == "plot2d":
        return _render_2d(spec)
    if kind == "plot3d":
        return _render_3d(spec)
    if kind == "contour":
        return _render_contour(spec)
    raise ValueError("未知绘图类型: %s" % kind)


def _render_2d(spec):
    x = np.linspace(float(spec["xMin"]), float(spec["xMax"]), 600)
    fig, ax = plt.subplots(figsize=(7.2, 4.8))
    with np.errstate(all="ignore"):
        for expr in spec.get("functions") or []:
            y = _eval_array(expr, {"x": x}, x.shape)
            mask = np.isfinite(y)
            ax.plot(x[mask], y[mask], linewidth=2)
    for (zx, zy) in _parse_points(spec.get("zeros")):
        ax.plot([zx], [zy], "o", color="tab:red", markersize=6)
        ax.annotate(
            "(%g, 0)" % zx,
            (zx, zy),
            xytext=(0, 10),
            textcoords="offset points",
            fontsize=8,
        )
    for (ex, ey) in _parse_points(spec.get("extrema")):
        ax.plot([ex], [ey], "D", color="tab:green", markersize=6)
        ax.annotate(
            "(%g, %g)" % (ex, ey),
            (ex, ey),
            xytext=(0, 10),
            textcoords="offset points",
            fontsize=8,
        )
    ax.set_xlim(float(spec["xMin"]), float(spec["xMax"]))
    ax.set_ylim(float(spec["yMin"]), float(spec["yMax"]))
    ax.grid(True, linestyle=":", alpha=0.6)
    fig.tight_layout()
    return _save(fig)


def _render_3d(spec):
    x, y = _grid(spec)
    with np.errstate(all="ignore"):
        z = _eval_array(spec["expression"], {"x": x, "y": y}, x.shape)
    z = np.where(np.isfinite(z), z, np.nan)
    fig = plt.figure(figsize=(7.2, 4.8))
    ax = fig.add_subplot(111, projection="3d")
    ax.plot_surface(x, y, z, cmap="viridis", linewidth=0, antialiased=True)
    ax.view_init(
        elev=float(spec.get("elevation", 30.0)),
        azim=float(spec.get("azimuth", 60.0)),
    )
    fig.tight_layout()
    return _save(fig)


def _render_contour(spec):
    x, y = _grid(spec)
    with np.errstate(all="ignore"):
        z = _eval_array(spec["expression"], {"x": x, "y": y}, x.shape)
    z = np.where(np.isfinite(z), z, np.nan)
    fig, ax = plt.subplots(figsize=(7.2, 4.8))
    cf = ax.contourf(x, y, z, levels=20, cmap="viridis")
    ax.contour(x, y, z, levels=10, colors="black", linewidths=0.5, alpha=0.5)
    ax.set_xlim(float(spec["xMin"]), float(spec["xMax"]))
    ax.set_ylim(float(spec["yMin"]), float(spec["yMax"]))
    fig.colorbar(cf, ax=ax, shrink=0.9)
    fig.tight_layout()
    return _save(fig)

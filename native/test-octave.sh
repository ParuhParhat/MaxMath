#!/usr/bin/env bash
#
# 宿主机验证 Octave 桥接层（不需要 Android）：
#   - 用宿主 Octave 启动常驻会话；
#   - 验证哨兵协议在错误后仍可继续，并对读取实施真正的非阻塞超时；
#   - 值级校验 workspace、typed preview、plot/surf/contour 与 reset；
#   - 校验 plot_spec.json 的 requestId 与原子临时文件清理。
#
# 用法：
#   OCTAVE_BIN=/path/to/octave-cli ./native/test-octave.sh
# 未设置时依次尝试 octave / octave-cli。
#

set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
BRIDGE_ROOT="$(mktemp -d)"
BRIDGE="$BRIDGE_ROOT/maxmath"
WORK="$(mktemp -d)"
SPEC="$WORK/plot_spec.json"
cleanup() {
  local status=$?
  trap - EXIT HUP INT TERM
  if [[ -n "${PY_PID:-}" ]] && kill -0 "$PY_PID" 2>/dev/null; then
    kill -TERM "$PY_PID" 2>/dev/null || true
    wait "$PY_PID" 2>/dev/null || true
  fi
  rm -rf "$BRIDGE_ROOT" "$WORK"
  exit "$status"
}
trap cleanup EXIT
trap 'exit 129' HUP
trap 'exit 130' INT
trap 'exit 143' TERM
mkdir -p "$BRIDGE/private"
cp "$ROOT"/native/octave-m/*.m "$BRIDGE/"
cp "$ROOT"/native/octave-m/private/*.m "$BRIDGE/private/"

OCTAVE_BIN="${OCTAVE_BIN:-}"
if [[ -z "$OCTAVE_BIN" ]]; then
  for cand in octave octave-cli; do
    if command -v "$cand" >/dev/null 2>&1; then
      OCTAVE_BIN="$(command -v "$cand")"
      break
    fi
  done
fi
[[ -n "$OCTAVE_BIN" ]] || { echo "找不到宿主 Octave，请设置 OCTAVE_BIN" >&2; exit 2; }

echo "==> 使用 $OCTAVE_BIN"
python3 - "$OCTAVE_BIN" "$BRIDGE" "$WORK" "$SPEC" <<'PYEOF' &
import glob
import json
import os
import queue
import signal
import subprocess
import sys
import threading
import time

octave, bridge, work, spec = sys.argv[1], sys.argv[2], sys.argv[3], sys.argv[4]
env = os.environ.copy()


def octave_quote(value):
    return "'" + value.replace("'", "''") + "'"


p = subprocess.Popen(
    [
        octave,
        "--no-gui",
        "--quiet",
        "--no-init-file",
        "--no-window-system",
        "--persist",
        "--eval",
        (
            f"addpath({octave_quote(bridge)});"
            f"addpath({octave_quote(os.path.join(bridge, 'private'))});"
            f"maxmath_init({octave_quote(bridge)},{octave_quote(work)})"
        ),
    ],
    stdin=subprocess.PIPE,
    stdout=subprocess.PIPE,
    stderr=subprocess.STDOUT,
    env=env,
    text=True,
    encoding="utf-8",
    errors="replace",
    bufsize=1,
)

events = queue.Queue()


def read_output():
    try:
        for raw in p.stdout:
            events.put(("line", raw.rstrip("\r\n")))
    except BaseException as exc:
        events.put(("reader_error", repr(exc)))
    finally:
        events.put(("eof", p.poll()))


reader = threading.Thread(target=read_output, name="octave-smoke-reader", daemon=True)
reader.start()


def stop_process():
    if p.poll() is None:
        p.terminate()
        try:
            p.wait(timeout=3)
        except subprocess.TimeoutExpired:
            p.kill()
            p.wait(timeout=3)
    reader.join(timeout=1)


def terminate_on_signal(signum, _frame):
    raise SystemExit(128 + signum)


signal.signal(signal.SIGTERM, terminate_on_signal)


request_seq = 0
requests_dir = os.path.join(work, "requests")
os.makedirs(requests_dir, exist_ok=True)


def run(command, timeout=60):
    global request_seq
    request_seq += 1
    request_id = f"REQ_{request_seq}_{time.time_ns()}"
    command = command.replace("__MAXMATH_REQUEST_ID__", request_id)
    sentinel = f"SENT_{request_id}"
    request_file = os.path.join(requests_dir, request_id + ".m")
    with open(request_file, "w", encoding="utf-8", newline="\n") as handle:
        handle.write(command)
        if not command.endswith("\n"):
            handle.write("\n")
    wrapped = (
        f"maxmath_execute_file({octave_quote(request_file)},{octave_quote(request_id)});"
    )
    wire = (
        f"{wrapped}\n"
        f"maxmath_flush({octave_quote(spec)},{octave_quote(request_id)});\n"
        f"__maxmath_print_count = printf('\\n{sentinel}\\n');\n"
        "__maxmath_flush_status = fflush(stdout);\n"
        "clear __maxmath_print_count __maxmath_flush_status\n"
    )
    if p.poll() is not None:
        raise RuntimeError(f"Octave 已退出，exit={p.returncode}")
    try:
        p.stdin.write(wire)
        p.stdin.flush()
    except (BrokenPipeError, OSError) as exc:
        raise RuntimeError(f"写入 Octave 失败，exit={p.poll()}: {exc}") from exc

    output = []
    deadline = time.monotonic() + timeout
    while True:
        remaining = deadline - time.monotonic()
        if remaining <= 0:
            raise TimeoutError(f"哨兵超时；输出尾部: {output[-8:]}")
        try:
            kind, value = events.get(timeout=min(remaining, 0.25))
        except queue.Empty:
            if p.poll() is not None:
                raise RuntimeError(
                    f"Octave 在哨兵前退出，exit={p.returncode}；输出尾部: {output[-8:]}"
                )
            continue
        if kind == "line":
            if value == sentinel:
                return output, request_id
            output.append(value)
        elif kind == "reader_error":
            raise RuntimeError(f"读取 Octave 输出失败: {value}")
        elif kind == "eof":
            raise RuntimeError(
                f"Octave 在哨兵前 EOF，exit={value}；输出尾部: {output[-8:]}"
            )


def marker_json(lines, marker):
    matches = [line[len(marker):] for line in lines if line.startswith(marker)]
    if len(matches) != 1:
        raise AssertionError(f"期望一个 {marker!r} 标记，实际 {matches!r}；输出={lines!r}")
    return json.loads(matches[0])


def plot_spec(request_id):
    with open(spec, encoding="utf-8") as handle:
        value = json.load(handle)
    assert value["requestId"] == request_id, value
    assert value["version"] == 1, value
    return value


try:
    boot, _ = run("1;")
    assert not any(line.startswith("MAXMATH_ERROR ") for line in boot), boot

    # 工作区与空 struct JSON。
    run("A=[1 2;3 4]; B=inv(A)")
    whos, whos_id = run("maxmath_whos('__MAXMATH_REQUEST_ID__')")
    whos_envelope = marker_json(whos, "MAXMATH_WHOS ")
    assert whos_envelope["requestId"] == whos_id, whos_envelope
    assert whos_envelope["version"] == 1, whos_envelope
    whos_value = whos_envelope["variables"]
    assert {item["name"] for item in whos_value} >= {"A", "B"}, whos_value
    run("clear")
    run("single_value=1")
    single_whos, _ = run("maxmath_whos('__MAXMATH_REQUEST_ID__')")
    single_value = marker_json(single_whos, "MAXMATH_WHOS ")["variables"]
    assert [item["name"] for item in single_value] == ["single_value"], single_value
    run("clear")
    empty_whos, _ = run("maxmath_whos('__MAXMATH_REQUEST_ID__')")
    assert marker_json(empty_whos, "MAXMATH_WHOS ")["variables"] == [], empty_whos

    # Typed preview v1 is the sole preview frame; duplicate legacy payloads are forbidden.
    run("scalar_value=42; matrix_value=[1 2;3 4]; complex_value=1+2i")
    run(
        "special_value=[NaN Inf -Inf]; text_value='hello'; "
        "multiline_text=sprintf('first\\nsecond'); logical_value=logical([1 0])"
    )

    scalar, scalar_id = run("maxmath_preview('scalar_value','__MAXMATH_REQUEST_ID__')")
    scalar_value = marker_json(scalar, "MAXMATH_PREVIEW ")
    assert scalar_value == {
        "version": 1,
        "requestId": scalar_id,
        "kind": "scalar",
        "class": "double",
        "shape": [1, 1],
        "complex": False,
        "value": 42,
        "truncated": False,
    }, scalar_value

    matrix, matrix_id = run("maxmath_preview('matrix_value','__MAXMATH_REQUEST_ID__')")
    matrix_value = marker_json(matrix, "MAXMATH_PREVIEW ")
    assert matrix_value["kind"] == "matrix", matrix_value
    assert matrix_value["requestId"] == matrix_id, matrix_value
    assert matrix_value["shape"] == [2, 2], matrix_value
    assert matrix_value["value"] == [[1, 2], [3, 4]], matrix_value

    complex_out, complex_id = run("maxmath_preview('complex_value','__MAXMATH_REQUEST_ID__')")
    complex_value = marker_json(complex_out, "MAXMATH_PREVIEW ")
    assert complex_value["kind"] == "scalar", complex_value
    assert complex_value["requestId"] == complex_id, complex_value
    assert complex_value["complex"] is True, complex_value
    assert complex_value["value"] == {"re": 1, "im": 2}, complex_value

    special, special_id = run("maxmath_preview('special_value','__MAXMATH_REQUEST_ID__')")
    special_value = marker_json(special, "MAXMATH_PREVIEW ")
    assert special_value["kind"] == "vector", special_value
    assert special_value["requestId"] == special_id, special_value
    assert special_value["value"] == ["NaN", "Inf", "-Inf"], special_value

    text, text_id = run("maxmath_preview('text_value','__MAXMATH_REQUEST_ID__')")
    text_value = marker_json(text, "MAXMATH_PREVIEW ")
    assert text_value["kind"] == "string", text_value
    assert text_value["requestId"] == text_id, text_value
    assert text_value["value"] == "hello", text_value

    multiline, multiline_id = run(
        "maxmath_preview('multiline_text','__MAXMATH_REQUEST_ID__')"
    )
    multiline_value = marker_json(multiline, "MAXMATH_PREVIEW ")
    assert multiline_value["requestId"] == multiline_id, multiline_value
    assert multiline_value["value"] == "first\nsecond", multiline_value
    assert not any(line == "second" for line in multiline), multiline

    logical_out, logical_id = run(
        "maxmath_preview('logical_value','__MAXMATH_REQUEST_ID__')"
    )
    logical_value = marker_json(logical_out, "MAXMATH_PREVIEW ")
    assert logical_value["requestId"] == logical_id, logical_value
    assert logical_value["kind"] == "vector", logical_value
    assert logical_value["value"] == [True, False], logical_value

    oversized, oversized_id = run(
        "large_preview=zeros(101,100); "
        "maxmath_preview('large_preview','__MAXMATH_REQUEST_ID__')"
    )
    oversized_value = marker_json(oversized, "MAXMATH_PREVIEW ")
    assert oversized_value["kind"] == "summary", oversized_value
    assert oversized_value["requestId"] == oversized_id, oversized_value
    assert oversized_value["truncated"] is True, oversized_value
    assert oversized_value["shape"] == [101, 100], oversized_value
    assert "10100 elements" in oversized_value["value"], oversized_value
    oversized_line = next(line for line in oversized if line.startswith("MAXMATH_PREVIEW "))
    assert len(oversized_line) < 2048, oversized_line

    # 多序列、LineSpec 与属性/值必须互不吞噬。
    _, request_id = run(
        "plot([1 2],[3 4],'r--','LineWidth',2,"
        "[5 6],[7 8],'bo','DisplayName','two')"
    )
    value = plot_spec(request_id)
    lines = value["axes"][0]["lines"]
    assert len(lines) == 2, lines
    assert lines[0] == {"x": [1, 2], "y": [3, 4], "style": "r--"}, lines
    assert lines[1] == {"x": [5, 6], "y": [7, 8], "style": "bo"}, lines

    # 标准三参数 surf/contour 的 X/Y/Z 映射必须保持原值。
    xyz = "X=[10 20;10 20]; Y=[1 1;2 2]; Z=[101 102;201 202]"
    _, request_id = run(f"{xyz}; surf(X,Y,Z)")
    surface = plot_spec(request_id)["axes"][0]["surfaces"][0]
    assert surface["x"] == [[10, 20], [10, 20]], surface
    assert surface["y"] == [[1, 1], [2, 2]], surface
    assert surface["z"] == [[101, 102], [201, 202]], surface

    # view() must stay inside the bridge instead of falling through to Octave's
    # handle-graphics gca/axes path, and its camera must reach the plot artifact.
    view_output, request_id = run(
        f"{xyz}; figure; surf(X,Y,Z); colormap(jet); colorbar; view(45,30)"
    )
    assert not any(line.startswith("MAXMATH_ERROR ") for line in view_output), view_output
    view_axes = plot_spec(request_id)["axes"][0]
    assert view_axes["view"] == [45, 30]
    assert view_axes["colormap"] == "jet"
    assert view_axes["colorbar"] is True

    # text() annotations have the same handle-graphics failure mode. Preserve
    # their coordinates and formatted label in the bridge protocol.
    text_output, request_id = run(
        "figure; plot([1 2 3],[1 4 9]); "
        "text(2,4,sprintf(' %.1f Hz',50))"
    )
    assert not any(line.startswith("MAXMATH_ERROR ") for line in text_output), text_output
    assert plot_spec(request_id)["axes"][0]["texts"] == [
        {"x": 2, "y": 4, "z": [], "text": " 50.0 Hz"}
    ]

    # User-reported full examples: keep the real call combinations in the
    # smoke suite so future bridge additions cannot silently re-enter gca().
    surface_example, request_id = run(
        "x=linspace(-8,8,50); y=linspace(-8,8,50); "
        "[X,Y]=meshgrid(x,y); R=sqrt(X.^2+Y.^2); Z=sin(R)./R; "
        "Z(R==0)=1; figure; surf(X,Y,Z); colormap(jet); colorbar; "
        "xlabel('X'); ylabel('Y'); zlabel('Z'); "
        "title('三维曲面图: z = sin(r)/r'); view(45,30)"
    )
    assert not any(line.startswith("MAXMATH_ERROR ") for line in surface_example), surface_example
    surface_axes = plot_spec(request_id)["axes"][0]
    assert surface_axes["view"] == [45, 30], surface_axes
    assert surface_axes["colormap"] == "jet", surface_axes

    fft_example, request_id = run(
        "clear; close all; clc; Fs=1000; T=1; N=Fs*T; t=(0:N-1)/Fs; "
        "f1=50; f2=120; A1=0.7; A2=1.2; "
        "signal=A1*sin(2*pi*f1*t)+A2*sin(2*pi*f2*t); "
        "Y=fft(signal); P2=abs(Y/N); P1=P2(1:N/2+1); "
        "P1(2:end-1)=2*P1(2:end-1); f=Fs*(0:(N/2))/N; figure; "
        "subplot(2,1,1); plot(t,signal,'b'); xlabel('时间 (s)'); "
        "ylabel('幅值'); title('原始时域信号'); grid on; "
        "subplot(2,1,2); plot(f,P1,'r','LineWidth',1.5); "
        "xlabel('频率 (Hz)'); ylabel('幅值'); title('单侧幅值频谱'); grid on; "
        "hold on; [~,idx1]=min(abs(f-f1)); [~,idx2]=min(abs(f-f2)); "
        "plot(f(idx1),P1(idx1),'ko','MarkerFaceColor','k'); "
        "plot(f(idx2),P1(idx2),'ko','MarkerFaceColor','k'); "
        "text(f(idx1)+5,P1(idx1),sprintf(' %.1f Hz',f1)); "
        "text(f(idx2)+5,P1(idx2),sprintf(' %.1f Hz',f2)); hold off"
    )
    assert not any(line.startswith("MAXMATH_ERROR ") for line in fft_example), fft_example
    fft_spec = plot_spec(request_id)
    assert fft_spec["layout"] == [2, 1], fft_spec
    assert len(fft_spec["axes"]) >= 2, fft_spec
    assert [item["text"] for item in fft_spec["axes"][1]["texts"]] == [
        " 50.0 Hz", " 120.0 Hz"
    ], fft_spec

    # Signal-analysis scripts commonly start with stem() and imagesc().  They
    # must remain inside the MaxMath bridge instead of falling through to
    # Octave's native handle-graphics axes/newplot path.
    stem_output, request_id = run(
        "figure; stem([0 1 2],[1 3 2],'filled'); "
        "xlabel('element'); ylabel('delay')"
    )
    assert not any(line.startswith("MAXMATH_ERROR ") for line in stem_output), stem_output
    stem_axes = plot_spec(request_id)["axes"][0]
    assert stem_axes["type"] == "2d", stem_axes
    assert len(stem_axes["lines"]) == 1, stem_axes
    assert stem_axes["lines"][0]["x"] == [0, 0, None, 1, 1, None, 2, 2], stem_axes
    assert stem_axes["lines"][0]["y"] == [0, 1, None, 0, 3, None, 0, 2], stem_axes

    image_output, request_id = run(
        "figure; imagesc([10 20],[1 2],[1 2;3 4]); "
        "axis xy; caxis([1 4]); colormap jet; colorbar"
    )
    assert not any(line.startswith("MAXMATH_ERROR ") for line in image_output), image_output
    image_axes = plot_spec(request_id)["axes"][0]
    assert image_axes["type"] == "image", image_axes
    assert image_axes["images"] == [
        {"x": [10, 20], "y": [1, 2], "c": [[1, 2], [3, 4]]}
    ], image_axes
    assert image_axes["clim"] == [1, 4], image_axes
    assert image_axes["ydirection"] == "normal", image_axes

    overlay_output, request_id = run(
        "figure; imagesc([-1 1],[0 2],[1 2;3 4]); axis xy; hold on; "
        "plot([-0.5 0.5],[0 1],'w^','MarkerFaceColor','w'); caxis([1 4])"
    )
    assert not any(line.startswith("MAXMATH_ERROR ") for line in overlay_output), overlay_output
    overlay_axes = plot_spec(request_id)["axes"][0]
    assert overlay_axes["type"] == "image", overlay_axes
    assert len(overlay_axes["images"]) == 1, overlay_axes
    assert len(overlay_axes["lines"]) == 1, overlay_axes

    # Reduced form of the reported phased-array/TFM script.  Keep the exact
    # stem -> imagesc/axis/hold/plot/caxis combinations without its long
    # numerical loop so graphics regressions remain fast to diagnose.
    phased_array_output, request_id = run(
        "N=16; x_elem=((0:N-1)-(N-1)/2)*0.6; delays=(0:N-1)/100; "
        "figure; stem(x_elem,delays,'filled'); grid on; "
        "x_grid=linspace(-20,20,20); z_grid=linspace(0.1,40,24); "
        "[GX,GZ]=meshgrid(x_grid,z_grid); field=-abs(sin(GX/5).*cos(GZ/8)); "
        "figure; imagesc(x_grid,z_grid,field); axis xy; colormap jet; colorbar; "
        "hold on; plot(x_elem,zeros(1,N),'w^','MarkerFaceColor','w'); caxis([-1 0]); "
        "figure; imagesc(x_grid,z_grid,field/2); axis xy; colormap jet; colorbar; "
        "hold on; plot(2,25,'wo','MarkerSize',10,'LineWidth',2); caxis([-1 0])"
    )
    assert not any(
        line.startswith("MAXMATH_ERROR ") for line in phased_array_output
    ), phased_array_output
    phased_axes = plot_spec(request_id)["axes"][0]
    assert phased_axes["type"] == "image", phased_axes
    assert phased_axes["clim"] == [-1, 0], phased_axes

    animation_output, request_id = run(
        "figure; for frame=1:4; plot(1:8,sin((1:8)+frame/4)); drawnow; end"
    )
    assert not any(
        line.startswith("MAXMATH_ERROR ") for line in animation_output
    ), animation_output
    assert len(plot_spec(request_id)["axes"][0]["lines"]) == 1

    _, request_id = run(f"{xyz}; figure; contour(X,Y,Z,[120 180])")
    contour = plot_spec(request_id)["axes"][0]["contours"][0]
    assert contour["x"] == [[10, 20], [10, 20]], contour
    assert contour["y"] == [[1, 1], [2, 2]], contour
    assert contour["z"] == [[101, 102], [201, 202]], contour
    assert contour["levels"] == [120, 180], contour

    # figure/close/clf/reset 后 axes 必须仍是单层 cell，且可以继续绘图。
    for reset in ("figure", "close", "clf", "clear; figure"):
        _, request_id = run(f"{reset}; plot([1 2 3],[3 2 1])")
        reset_spec = plot_spec(request_id)
        assert reset_spec["axes"][0]["lines"][0]["y"] == [3, 2, 1], reset_spec

    # Plot publication failures are structured and still allow the outer sentinel to complete.
    plot_error, plot_error_id = run(
        "figure; plot([1 2],[2 1]); "
        f"maxmath_flush({octave_quote(work)},'__MAXMATH_REQUEST_ID__')"
    )
    plot_error_value = marker_json(plot_error, "MAXMATH_ERROR ")
    assert plot_error_value["requestId"] == plot_error_id, plot_error_value
    assert plot_error_value["identifier"] == "MaxMath:plotWrite", plot_error_value

    # 结构化错误必须带 requestId 和 stack；错误后下一条命令仍能命中哨兵。
    error_lines, request_id = run("error('boom')")
    error_value = marker_json(error_lines, "MAXMATH_ERROR ")
    assert error_value["requestId"] == request_id, error_value
    assert error_value["kind"] == "error", error_value
    assert "boom" in error_value["message"], error_value
    assert isinstance(error_value["stack"], list), error_value

    after_error, _ = run("after_error=4; after_error")
    assert any("4" in line for line in after_error), after_error

    script_error, _ = run(
        "known_value = 1;\n"
        "missing_script_symbol + known_value;"
    )
    script_value = marker_json(script_error, "MAXMATH_ERROR ")
    assert any(
        os.path.basename(frame.get("file", "")).startswith("REQ_")
        and frame.get("line") == 2
        for frame in script_value["stack"]
    ), script_value

    assert not glob.glob(spec + ".tmp.*"), glob.glob(spec + ".tmp.*")
    print("==> Octave 桥接宿主验证通过")
finally:
    stop_process()
PYEOF
PY_PID=$!
wait "$PY_PID"
PY_PID=""

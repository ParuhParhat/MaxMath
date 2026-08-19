#!/usr/bin/env bash
# Host smoke for the packaged signal/control registry and common pure-M tools.
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
FORGE="$ROOT/.build/dist/octave-forge/arm64-v8a/usr"
REGISTRY_ROOT="$(mktemp -d)"
cleanup() {
  local status=$?
  trap - EXIT HUP INT TERM
  rm -rf "$REGISTRY_ROOT"
  exit "$status"
}
trap cleanup EXIT
trap 'exit 129' HUP
trap 'exit 130' INT
trap 'exit 143' TERM

OCTAVE_BIN="${OCTAVE_BIN:-}"
if [[ -z "$OCTAVE_BIN" ]]; then
  for candidate in octave octave-cli; do
    if command -v "$candidate" >/dev/null 2>&1; then
      OCTAVE_BIN="$(command -v "$candidate")"
      break
    fi
  done
fi
[[ -n "$OCTAVE_BIN" ]] || { echo "missing host Octave" >&2; exit 2; }
[[ -f "$FORGE/share/octave/packages/signal-1.4.8/hilbert.m" ]] || {
  echo "packaged signal package is missing" >&2
  exit 1
}

cat > "$REGISTRY_ROOT/smoke.m" <<MEOF
pkg('prefix', '$FORGE/share/octave/packages', '$FORGE/lib/octave/packages');
pkg('local_list', '$REGISTRY_ROOT/octave_packages');
pkg('rebuild', '-local');
pkg('load', 'signal');
installed = pkg('list', 'signal');
assert(strcmp(installed{1}.version, '1.4.8'));
x = cos(2*pi*(0:127)/16);
analytic = hilbert(x);
assert(max(abs(real(analytic)-x)) < 1e-10);
[b,a] = butter(4, 0.2);
filtered = filtfilt(b, a, x);
assert(numel(filtered) == numel(x));
[peaks, locations] = findpeaks([0 1 0 2 0]);
assert(isequal(peaks, [1 2]));
assert(isequal(locations, [2 4]));
disp('==> Octave Signal package verification passed');
MEOF
"$OCTAVE_BIN" --quiet --no-gui --no-window-system "$REGISTRY_ROOT/smoke.m"

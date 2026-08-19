# MaxMath Octave bridge protocol

The bridge is line-oriented. Every machine-readable record occupies one UTF-8
line and starts with a fixed marker followed by JSON.

## Entry points

The Android client writes each command or script to
`work/requests/<safe-request-id>.m` and sends only a quoted file path and request
ID to the REPL. This keeps arbitrary user source out of the stdin protocol.

Protocol v1 adds request correlation and structured values:

- `maxmath_execute_file(path, request_id)` sources the request file in the base
  workspace. On failure it emits `MAXMATH_ERROR {json}` and returns without
  aborting the REPL, so the caller can still flush and print its sentinel.
- `maxmath_execute(command, request_id)` provides the same error boundary for
  trusted host tools and compatibility callers; Android does not use it for
  arbitrary user source.
- `maxmath_flush(path, request_id)` atomically replaces `plot_spec.json`; the
  JSON object includes `version` and `requestId`. The one-argument form remains valid and
  writes an empty request ID.
- `maxmath_preview(name, request_id)` emits one `MAXMATH_PREVIEW {json}` record.
- `maxmath_whos(request_id)` emits a `MAXMATH_WHOS` envelope containing
  `version`, `requestId`, and the `variables` array.

Plot axes may additionally contain `view: [azimuth,elevation]` and `texts`, an
array of `{x,y,z,text}` annotations. The bridge shadows Octave's `view()` and
`text()` so these common calls never enter unavailable native handle graphics.

## Typed preview v1

`MAXMATH_PREVIEW` has these fields:

- `version`: `1`
- `requestId`: the caller's request ID
- `kind`: `scalar`, `vector`, `matrix`, `array`, `string`, or `summary`
- `class`: the Octave class name
- `shape`: the full Octave dimensions
- `complex`: JSON boolean
- `truncated`: JSON boolean
- `value`: row-major JSON arrays for matrices; a complex element is
  `{"re": value, "im": value}`

Finite real numbers remain JSON numbers. `NaN`, positive infinity, and negative
infinity are encoded as the strings `"NaN"`, `"Inf"`, and `"-Inf"` so their
meaning is not lost through JSON `null`; logical values remain JSON booleans.

Structured previews are capped at 10,000 elements and a conservative 192 KiB
wire-size estimate. Larger values emit `kind: "summary"`, `truncated: true`,
their class/shape/estimated size, and a short text summary; the bridge does not
serialize the full value or emit a legacy `MAXMATH_VALUE` line.

## Structured error v1

`MAXMATH_ERROR` contains `version`, `kind`, `requestId`, `identifier`,
`message`, and `stack`. `stack` is always a JSON array; every frame contains
`file`, `name`, `line`, and `column`.

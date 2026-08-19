# MaxMath (Higher Algebra Calculator / MATLAB on the phone)

[![CI](https://github.com/ParuhParhat/MaxMath/actions/workflows/ci.yml/badge.svg)](https://github.com/ParuhParhat/MaxMath/actions/workflows/ci.yml)
[![Release](https://img.shields.io/github/v/release/ParuhParhat/MaxMath?label=release)](https://github.com/ParuhParhat/MaxMath/releases/latest)
[![License: MIT](https://img.shields.io/badge/license-MIT-blue.svg)](LICENSE)

<p align="center">
  <strong>English</strong> |
  <a href="README.zh-CN.md"><strong>简体中文</strong></a>
</p>

[Download MaxMath 2.0.1 APK](https://github.com/ParuhParhat/MaxMath/releases/download/v2.0.1/MaxMath-v2.0.1-arm64-v8a.apk)
· [Release notes](https://github.com/ParuhParhat/MaxMath/releases/tag/v2.0.1)

MaxMath is an offline Android app for higher-algebra computation, numeric
computation and interactive plotting, powered by GNU Maxima and GNU Octave. Its
interface is built with Kotlin and Jetpack Compose, mathematical input is
handled by a pure Kotlin parser, and complex computations run in separate
engine processes.

> Current release: 2.0.1. Minimum supported version: Android 8.0 (API 26).
> The native computation engine currently provides an `arm64-v8a` build
> workflow only.

## Features

- Octave console: MATLAB-style command line, workspace browser, .m script
  editing/import/export, interactive plot/plot3/surf/contour/stem/imagesc/
  subplot/colormap/colorbar rendering, and bundled Signal 1.4.8 tools such as
  `hilbert`, `butter`, `filtfilt` and `findpeaks` (fully offline)
- Matrices: determinant, inverse, transpose, rank, trace, eigenvalues, and eigenvectors
- Systems of equations: natural syntax such as `x+y=1; 2x-y=3`, plus raw Maxima input
- Polynomials: factorization, greatest common divisor, root finding, expansion, and simplification
- Vector spaces: inner product, norm, and Gram-Schmidt orthogonalization
- Quadratic forms: expansion, eigenvalues, and signature
- Calculus: limits, derivatives of arbitrary order, and definite or indefinite integrals
- Plotting: touch-enabled 2D multi-function plots, 3D surfaces, and contour plots,
  all with axis ticks and numeric labels
- Input: implicit multiplication, radicals, fractions, common functions, π/e, and natural equation syntax
- Output: offline LaTeX rendering, copyable text, and PNG saving or sharing
- Localization: Chinese, English, or the system language
- Appearance: complete light and dark themes, including interactive plots
- Privacy: no network permission, accounts, ads, analytics, or telemetry

## Architecture

| Path | Responsibility |
| --- | --- |
| `parser/` | Lexing, AST construction, expression evaluation, and Maxima/NumPy code generation |
| `engine/` | Typed computation tasks, Maxima scripts, JNI subprocesses, isolated process services, 2D plotting, and the Octave interactive subprocess (:octave) |
| `app/` | Compose screens, state management, LaTeX output, and interactive OpenGL 3D/contour rendering |
| `native/` | Android cross-compilation and runtime packaging scripts for ECL and Maxima |
| `docs/` | Product specifications and implementation constraints |

Lightweight operations run in the UI process. Long-running work is forwarded
through Android Messenger to the isolated `:engine` process. Cancellation or a
timeout terminates the corresponding Maxima subprocess. Maxima assists with 2D
plot analysis before Matplotlib renders the image; 3D surfaces and contour plots
are sampled locally from the same expression AST and rendered with OpenGL.
The Octave console runs in its own `:octave` process; its plot commands are
exported as plot_spec.json by the bridge layer and rendered by Compose/OpenGL.

## Getting the Source

~~~bash
git clone https://github.com/ParuhParhat/MaxMath.git
cd MaxMath
~~~

### Requirements

- JDK 17
- Android Studio, or Android SDK 36
- Android NDK 27.2.12479018 and CMake 3.22 (required to compile the JNI bridge)
- Python 3.10 (required when Chaquopy packages Python runtime dependencies)

Put the local SDK path in the untracked `local.properties` file. The repository
does not contain signing keys; place release-signing configuration in the
untracked `keystore.properties` file.

### Running Tests

~~~bash
./gradlew :parser:test
./gradlew -Pmaxmath.buildNative=false :engine:testDebugUnitTest :app:testDebugUnitTest
~~~

On Windows, use:

~~~cmd
gradlew.bat :parser:test
gradlew.bat -Pmaxmath.buildNative=false :engine:testDebugUnitTest :app:testDebugUnitTest
~~~

### Building the Android App

~~~bash
./gradlew :app:assembleDebug
~~~

The APK is written to `app/build/outputs/apk/debug/app-debug.apk`.

## Native Maxima Engine

The Maxima/ECL download directories, cross-compilation outputs, and generated
application runtime are large and governed by their respective licenses, so they
are not tracked by Git. A fresh checkout can build and install the UI, but actual
Maxima computation requires generating and packaging the native engine first:

~~~bash
cd native
./download-sources.sh
./build-host-ecl.sh
./build-ecl-android.sh arm64-v8a
./build-maxima-android.sh arm64-v8a
./package-engine.sh arm64-v8a
cd ..
./gradlew :app:assembleDebug
~~~

`package-engine.sh` writes one `assets/engine/runtime.zip` plus a content-addressed
manifest. Installation uses full hash verification, staging, and an atomic runtime
switch while keeping `user/` and `work/` separate. After assembling, run
`python3 native/verify-engine-apk.py app/build/outputs/apk/debug/app-debug.apk` to
verify the nested archive file set, `linearalgebra`, ECL data, and Maxima/ECL JNI
hashes at the final APK boundary.

The current scripts target a Linux x86_64 host and the NDK's `linux-x86_64`
toolchain. See [native/README.md](native/README.md) for complete dependency,
environment-variable, and troubleshooting information.

Generated directories that must not be committed include:

- `.build/`
- `app/src/main/assets/engine/`
- `app/src/main/assets/octave/`
- `app/src/main/jniLibs/`

## Octave console engine

The console uses the official Termux GNU Octave 11.3.0 runtime and supports
`arm64-v8a` only. Every Termux package version, filename and SHA-256 is pinned in
`native/octave-termux.lock`; fetching never resolves a mutable latest package.
Recreate and package the runtime with:

~~~bash
./native/download-octave-termux.sh arm64-v8a
./native/build-octave-16k-overrides.sh
./native/download-octave-forge.sh
./native/build-octave-forge-android.sh arm64-v8a
./native/package-octave-engine.sh arm64-v8a
~~~

The download step rebuilds a clean stage from only the locked archives. The
Forge steps verify and cross-compile the pinned GNU Octave Signal 1.4.8 package
and its Control 4.2.3 dependency. Signal is registered and loaded at engine
startup, so its common functions are available without a network install. The
packager follows `DT_NEEDED` from the CLI entry and arm64 `.oct` modules, keeps
the matching Termux `libc++_shared.so`, removes stale/non-arm64 Octave assets,
verifies the complete payload before transactionally switching it, and writes a
deterministic `assets/octave/runtime-manifest.json`. The complex-math and WebP
packages which still ship 4 KiB-aligned ELF segments are rebuilt from pinned
official Android/WebM sources for 16 KiB Android page compatibility. It finishes by
running `native/verify-octave-runtime.py`, which checks architecture, dependency
and strong C++ symbol closure, locked libc++ identity, file hashes and the
manifest `runtimeId`. After assembling the APK, run
`python3 native/verify-octave-apk.py app/build/outputs/apk/debug/app-debug.apk` to
confirm that AAPT retained every manifest-owned file, including `.oct-config`,
and that every packaged native ELF has 16 KiB-compatible LOAD alignment.
See [native/README.md](native/README.md) for prerequisites.

## Project Documentation

- [Product and implementation specification](docs/SPEC.md)
- [Native engine build guide](native/README.md)
- [Release notes](RELEASE_NOTES.md)
- [Contributing guide](CONTRIBUTING.md)
- [Security policy](SECURITY.md)
- [Privacy notice](PRIVACY.md)
- [Third-party license notices](THIRD_PARTY_NOTICES.md)

## Known Limitations

- The packaged Maxima and Octave computation runtimes support `arm64-v8a` only.
- A fresh source checkout does not include a prebuilt Maxima/ECL runtime. Generate it as described above before running full computations.
- Results come from computer algebra and numerical algorithms and should not be treated as formal proofs.

## License

Source code contributed to MaxMath that is original to the project and does not
carry a separate license notice is licensed under the [MIT License](LICENSE).

The build resolves the GPL-2.0-licensed `jlatexmath-android` and may include the
GPL-licensed GNU Maxima. ECL, Chaquopy, Matplotlib, NumPy, and other components
also retain their respective licenses. Distribution of a complete APK must
comply with those third-party license obligations. See
[THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md) for details.

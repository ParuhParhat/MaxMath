# 第三方软件与许可证说明

根目录 LICENSE 中的 MIT License 仅适用于 MaxMath 贡献者原创、且没有独立许可证
声明的源代码。构建系统会下载第三方依赖；这些依赖及其生成物继续受各自许可证约束，
MIT License 不会覆盖或替代这些条款。

## 直接运行时依赖

| 组件 | 使用版本 | 用途 | 上游许可证与来源 |
| --- | --- | --- | --- |
| GNU Maxima | 5.49.0 | 符号计算引擎 | GNU GPL；https://www.gnu.org/software/maxima/ |
| ECL | 26.3.27 | Maxima 的 Common Lisp 运行时 | LGPL-2.1-or-later；https://ecl.common-lisp.dev/posts/ECL-license.html |
| jlatexmath-android 与 font-greek | 0.2.0 | Android 端 LaTeX 结果渲染 | GPL-2.0；https://central.sonatype.com/artifact/ru.noties/jlatexmath-android/0.2.0 |
| Chaquopy | 17.0.0 | Android 内嵌 CPython | MIT；https://github.com/chaquo/chaquopy |
| Matplotlib | 3.6.0 | 2D 图像渲染 | Matplotlib License；https://matplotlib.org/3.6.0/users/project/license.html |
| NumPy | 1.23.3 | 数值数组与表达式求值 | BSD-3-Clause；https://github.com/numpy/numpy |
| GNU Octave | 11.3.0 | Octave 控制台数值引擎（Termux 预编译 CLI） | GNU GPL-3.0-or-later；https://octave.org/ |
| GNU Octave Signal | 1.4.8 | 离线信号处理函数与 ARM64 `.oct` 模块 | GPL-3.0-or-later / public domain；https://github.com/gnu-octave/octave-signal |
| GNU Octave Control | 4.2.3 | Signal 包依赖的控制系统函数 | GPL-3.0-or-later，部分 SLICOT 文件为 BSD-3-Clause；https://github.com/gnu-octave/pkg-control |
| ContourPy | 1.0.5 | 等高线计算 | BSD-3-Clause；https://github.com/contourpy/contourpy |
| kiwisolver | 1.4.5 | Matplotlib 约束求解 | BSD-3-Clause；https://github.com/nucleic/kiwi |
| Pillow | 9.2.0 | Python 图像支持 | HPND；https://github.com/python-pillow/Pillow/blob/9.2.0/LICENSE |
| AndroidX 与 Jetpack Compose | 版本见 gradle/libs.versions.toml | Android UI 与生命周期 | Apache-2.0；https://source.android.com/docs/setup/about/licenses |
| Kotlin 与 kotlinx.coroutines | 版本见 gradle/libs.versions.toml | 语言与协程运行时 | Apache-2.0；https://github.com/JetBrains/kotlin |

Gradle 的测试依赖不会打入正式 APK，其准确版本记录在 gradle/libs.versions.toml。
传递依赖的完整许可证清单应以实际构建解析出的依赖元数据为准。

## 生成的原生运行时

以下目录由 native/ 中的脚本生成，默认不提交到 Git：

- .build/
- app/src/main/assets/engine/
- app/src/main/assets/octave/
- app/src/main/jniLibs/

本地工作区可能仍保留这些目录。发布 APK 或重新分发其中的 Maxima、ECL、Python
包、C++ 运行库或其他文件时，发布者必须随制品提供适用的许可证声明，并履行相应的
源代码提供、署名及其他再分发义务。

尤其需要注意：应用直接依赖 GPL-2.0 的 jlatexmath-android，并可包含 GPL 的
Maxima 与 GPL-3.0 的 GNU Octave。分发完整 APK 时必须同时满足这些 GPL 组件的
条款；将 MaxMath 原创源码置于 MIT License 下并不会消除该义务。GNU Octave 的
对应源码可从 https://ftpmirror.gnu.org/octave/ 取得（11.3.0 版本）；
Termux 的构建配方见 https://github.com/termux/termux-packages （packages/octave）。

## Octave 运行时依赖（Termux 预编译包）

Octave 引擎及其共享库来自 Termux 官方仓库（packages.termux.dev，当前仅使用
arm64-v8a 对应的 aarch64 包）。主要组件与许可证：

| 组件 | 许可证 |
| --- | --- |
| GNU Octave 11.3.0 | GPL-3.0-or-later |
| OpenBLAS（含 LAPACK） | BSD-3-Clause |
| FFTW | GPL-2.0-or-later（可选，已随包分发） |
| ARPACK-ng | BSD-3-Clause |
| SuiteSparse（CHOLMOD/UMFPACK/SPQR 等） | BSD-2-Clause |
| Sundials | BSD-3-Clause |
| PCRE2 | BSD-3-Clause |
| Qhull | Qhull License（BSD 风格） |
| readline | GPL-3.0-or-later |
| ncurses | MIT |
| zlib | zlib License |
| bzip2 | BSD-4-Clause |
| libcurl / libssh2 / nghttp2 | curl License / BSD-3-Clause / MIT |
| OpenSSL | Apache-2.0 |
| HDF5 | BSD-3-Clause |
| GraphicsMagick | MIT |
| freetype | FTL / BSD |
| glib / gdk-pixbuf | LGPL-2.1-or-later |
| libxml2 / libexpat | MIT |
| libpng / libjpeg-turbo / libtiff / libwebp / giflib | 各自 BSD/MIT 风格许可 |
| libsndfile / FLAC / Ogg / Vorbis / Opus | LGPL-2.1-or-later / BSD |
| libiconv | LGPL-2.1-or-later |
| libicu | Unicode-3.0 |
| GMP / MPFR | LGPL-3.0-or-later / LGPL-3.0-or-later |
| Android Bionic/NetBSD complex math | BSD-2-Clause；锁定 Android 官方源码见 `native/octave-16k-overrides.lock` |
| GLib 相关 Termux 兼容库（其他 libandroid-* 等） | 以 Termux 包元数据为准 |
| libc++ | Apache-2.0 with LLVM exception |

以上清单以 Octave 的 ELF DT_NEEDED 闭包为准（native/package-octave-engine.sh
自动收集）。每个包的精确版本、来源与校验和记录在 `native/octave-termux.lock`、
`native/octave-16k-overrides.lock`、`native/octave-forge.lock` 及打包生成的
`assets/octave/runtime-manifest.json` 中；
完整逐包许可证以 Termux 仓库的 .deb 元数据（usr/share/doc/*/copyright）为准。

如果在本地加入 QEPCAD 或其他可选组件，请在分发前单独确认其来源和许可证。本仓库
默认不会发布此类本地生成或手动加入的资产。

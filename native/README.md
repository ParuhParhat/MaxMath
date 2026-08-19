# MaxMath 原生引擎构建

本目录把 ECL 26.3.27 与 GNU Maxima 5.49.0 交叉编译到 Android，并生成应用运行
所需的 arm64-v8a 文件。2D 绘图由 Chaquopy 内嵌的 Matplotlib 渲染；3D 与等高线
由应用侧 OpenGL 渲染，不依赖 gnuplot。

## 重要说明

下载源码、交叉编译目录和最终运行时文件默认不提交到 Git：

- ../.build/
- ../app/src/main/assets/engine/
- ../app/src/main/jniLibs/

这些文件可能仍存在于本机工作区。公开或分发生成物前，请阅读
../THIRD_PARTY_NOTICES.md，并随制品履行 Maxima、ECL 及其他组件的许可证义务。

## 已验证的主机要求

- Linux x86_64
- JDK 17
- Android SDK
- Android NDK r27c（27.2.12479018）
- C/C++ 工具链、autotools、curl、tar、make 与 sed
- Octave 打包工具：Python 3、CMake、Ninja、dpkg-deb、readelf、patchelf、flock 与 sha256sum
- ECL 构建依赖：GMP、Boehm GC、libffi

Ubuntu/Debian 可安装：

~~~bash
sudo apt install build-essential autoconf automake libtool pkg-config \
  cmake curl dpkg-dev ninja-build patchelf python3 util-linux \
  libgmp-dev libgc-dev libffi-dev
~~~

脚本当前直接使用 NDK 的 toolchains/llvm/prebuilt/linux-x86_64。macOS 或其他主机
需要先调整脚本中的主机工具链标签，当前不属于已验证流程。

## 环境变量

~~~bash
export JAVA_HOME=/path/to/jdk-17
export ANDROID_SDK_ROOT=/path/to/android-sdk
export NDK_VERSION=27.2.12479018
export NDK_PATH=$ANDROID_SDK_ROOT/ndk/$NDK_VERSION
~~~

可选变量：

- ECL_VERSION，默认 26.3.27
- MAXIMA_VERSION，默认 5.49.0
- ANDROID_API，默认 26

## 构建步骤

在 native/ 目录执行：

~~~bash
./download-sources.sh
./build-host-ecl.sh
./build-ecl-android.sh arm64-v8a
./build-maxima-android.sh arm64-v8a
./package-engine.sh arm64-v8a
~~~

生成后回到仓库根目录构建 APK：

~~~bash
cd ..
./gradlew :app:assembleDebug
~~~

## 目录与产物

- ../.build/src/：下载并解压的 ECL/Maxima 源码
- ../.build/dist/ecl-host/：交叉编译时使用的宿主 ECL
- ../.build/dist/ecl-android/arm64-v8a/：Android ECL 与 libecl.so
- ../.build/dist/maxima-android/arm64-v8a/：Android Maxima
- ../app/src/main/jniLibs/arm64-v8a/：Maxima/ECL、Octave 闭包和共享 C++ 运行库
- ../app/src/main/assets/engine/：确定性的 `runtime.zip` 与逐文件哈希清单

`build-maxima-android.sh` 会阻止 Maxima 的 `configure` 向上发现外层 MaxMath Git
仓库，并在交叉编译前断言 `*autoconf-version*` 必须等于 5.49.0。输出目录同时写入
`maxima-compiled-version.txt`；`package-engine.sh`、运行时清单和最终 APK 门禁会再次
核对它，避免二进制搜索 `share/maxima/<错误 Git 版本>/`。

Android 10 及更高版本禁止从应用私有数据目录执行文件。Maxima 可执行文件因此以
libmaxima.so 名称放入 jniLibs，使安装器将它解压到带可执行权限的 nativeLibraryDir。
其余 share 数据和 ECL 模块写入单个 `runtime.zip`；安装器会在应用私有目录中校验、
解压到暂存目录，再原子切换不可变的 `runtime/`。`user/` 与 `work/` 独立保留。

可执行文件只放 jniLibs 一份。assets 里不再保留 `lib/maxima/<ver>/binary-ecl/maxima`
与 `lib/libecl.so`：它们与 jniLibs 逐字节相同（合计约 16MB），既进 APK 又解压到
filesDir，而 Android 10+ 根本不允许从那里执行。打包脚本同时会删掉 share 树里的
文档（PDF/texi/info/html/dem/usg/tex）和 ECL 的链接期静态库（`*.a`、help.doc、
TAGS、ecl_min）。打包脚本先在 D 盘构建候选归档和清单，验证 1768 项左右的完整
文件集合、`linearalgebra`、`lisp-utils`、ECL 数据及两个 JNI 哈希后，才替换旧 assets。

APK 构建后必须从最终制品回读归档和清单：

~~~bash
python3 ./verify-engine-apk.py ../app/build/outputs/apk/debug/app-debug.apk
~~~

该门禁核对嵌套归档的精确文件集合、逐文件大小/SHA-256、`libmaxima.so`、
`libecl.so` 与编译/运行时 Maxima 版本，并拒绝缺少 `linearalgebra.mac` 或残留的
散装 Maxima assets。

## GNU Octave 运行时

Octave 运行时同样只支持 `arm64-v8a`。`octave-termux.lock` 固定 GNU Octave
11.3.0、全部 Termux 输入包及其 SHA-256，并单独固定最终
`libc++_shared.so` 的文件哈希。不要手工混用 NDK libc++：当前 Termux Octave
使用更新的 C++ ABI 符号，打包时必须让锁定的 Termux libc++ 最终胜出。

~~~bash
./download-octave-termux.sh arm64-v8a
./build-octave-16k-overrides.sh
./download-octave-forge.sh
./build-octave-forge-android.sh arm64-v8a
./package-octave-engine.sh arm64-v8a
~~~

下载脚本每次先删除旧 stage，再只解包 lock 中的归档；缓存归档也会重新校验包名、
版本、架构和 SHA-256。打包脚本在同级临时目录完整组装并通过门禁后才切换 JNI 与
`assets/octave`，失败会恢复原有载荷；因此旧版本及 x86_64 `.oct` 不会残留。
运行库只从 `octave-cli-11.3.0` 与 arm64 `.oct` 的实际
`DT_NEEDED` 闭包收集。恢复 Maxima、Chaquopy 等已有 JNI 文件时不会覆盖新生成的
Octave 文件，锁定的 Termux libc++ 始终优先。

`octave-forge.lock` 另行固定 GNU Octave Signal 1.4.8 与 Control 4.2.3 的官方发布
归档及 SHA-256。Signal 的 8 个 C/C++ `.oct` 模块使用同一 NDK 交叉编译并通过
16 KiB LOAD 对齐门禁；M 文件、包注册信息和 ARM64 模块一起进入运行时。可用
`MAXMATH_ANDROID_NDK_ROOT` 覆盖默认 `/opt/android-sdk/ndk/27.2.12479018`，并运行
`./test-octave-signal.sh` 验证 `pkg load signal` 与常用函数。

Termux 当前提供的 `libandroid-complex-math` 与 libwebp 二进制仍含 4 KiB
`PT_LOAD` 段。`octave-16k-overrides.lock` 固定 Android/Google 与 WebM 官方源码
归档及 SHA-256；覆盖构建脚本用 NDK r27 从链接阶段生成 16 KiB 兼容库。不要尝试
事后只改 ELF header：段偏移不满足 16 KiB 同余时仍会在设备 linker 阶段失败。

产物中的 `assets/octave/runtime-manifest.json` 包含稳定 `runtimeId`、Octave 与桥接
版本、ABI、锁定源包、16 KiB 覆盖来源、C++ 编译器来源，以及 assets/JNI 闭包逐文件
大小与 SHA-256。
可独立重跑：

~~~bash
python3 ./verify-octave-runtime.py --root ..
~~~

验证器不执行 Android ELF，也不触发 Gradle；它检查 arm64 架构、linker 路径、
`DT_NEEDED`、SONAME/RPATH、全部 `PT_LOAD` 的 16 KiB 对齐、强 C++ 符号解析、
锁定 libc++ 哈希、非 arm64 残留与 manifest 一致性。构建 APK 后还必须从最终制品
回读清单，确认 AAPT 没有过滤
`.oct-config` 等隐藏运行时文件：

~~~bash
python3 ./verify-octave-apk.py ../app/build/outputs/apk/debug/app-debug.apk
~~~

APK 门禁逐项核对 manifest 管理的 assets/JNI 路径、大小与 SHA-256，扫描 APK 中
每个 native ELF 的 16 KiB LOAD 对齐，并拒绝非 arm64 JNI 或清单之外的 Octave assets。

宿主机已安装 Octave 时，可单独验证桥协议与数值映射（同样不运行 Gradle）：

~~~bash
./test-octave.sh
~~~

真机验收时使用 `adb logcat` 筛选
`OctaveEngine|linker|CANNOT LINK EXECUTABLE|cannot locate symbol`；冷启动、
`pause(300)` 取消、`exit` 后自动恢复之外，还应回归 Maxima 与
Chaquopy/Matplotlib，确保共享运行库没有引入跨引擎退化。

## 验证

至少检查以下内容：

~~~bash
test -f ../app/src/main/jniLibs/arm64-v8a/libmaxima.so
test -f ../app/src/main/jniLibs/arm64-v8a/libecl.so
test -d ../app/src/main/assets/engine/share/maxima/5.49.0/share
test -f ../app/src/main/assets/engine/lib/ecl-26.3.27/sb-bsd-sockets.fas
# 重复文件不应回归（各约 12MB / 4MB）
test ! -e ../app/src/main/assets/engine/lib/maxima/5.49.0/binary-ecl
test ! -e ../app/src/main/assets/engine/lib/libecl.so
~~~

随后在 arm64-v8a 设备上安装 Debug APK，分别验证轻量计算、方程组、积分、2D 绘图
与取消操作。宿主机可以使用 test-matplotlib.sh 验证 Python 绘图依赖。

## 已知限制

- 正式支持目标目前只有 arm64-v8a。
- Maxima 5.49.0 交叉编译失败时可以临时设置 MAXIMA_VERSION=5.48.1；发布前必须
  同步更新文档、生成资产版本和第三方声明。

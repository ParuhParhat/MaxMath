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
- Android NDK r27d（27.2.12479018）
- C/C++ 工具链、autotools、curl、tar、make 与 sed
- ECL 构建依赖：GMP、Boehm GC、libffi

Ubuntu/Debian 可安装：

~~~bash
sudo apt install build-essential autoconf automake libtool pkg-config \
  curl libgmp-dev libgc-dev libffi-dev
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
- ../app/src/main/jniLibs/arm64-v8a/：libmaxima.so、libecl.so 和 C++ 运行库
- ../app/src/main/assets/engine/：Maxima share 数据、ECL 运行文件与初始化模板

Android 10 及更高版本禁止从应用私有数据目录执行文件。Maxima 可执行文件因此以
libmaxima.so 名称放入 jniLibs，使安装器将它解压到带可执行权限的 nativeLibraryDir。
其余 share 数据和 ECL 模块仍作为 assets 解压到应用私有目录。

可执行文件只放 jniLibs 一份。assets 里不再保留 `lib/maxima/<ver>/binary-ecl/maxima`
与 `lib/libecl.so`：它们与 jniLibs 逐字节相同（合计约 16MB），既进 APK 又解压到
filesDir，而 Android 10+ 根本不允许从那里执行。打包脚本同时会删掉 share 树里的
文档（PDF/texi/info/html/dem/usg/tex）和 ECL 的链接期静态库（`*.a`、help.doc、
TAGS、ecl_min）。打包前脚本会先 `rm -rf` 整个 assets/engine，否则历史遗留文件
会一直留在工作区并被打进 APK。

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
- x86_64 分支存在于脚本中，但交叉配置和模拟器运行尚未完成验证。
- Maxima 5.49.0 交叉编译失败时可以临时设置 MAXIMA_VERSION=5.48.1；发布前必须
  同步更新文档、生成资产版本和第三方声明。

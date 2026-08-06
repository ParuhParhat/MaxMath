# 参与贡献

感谢你改进 MaxMath。提交改动前，请先确认问题范围明确，并尽量让每个提交只解决一件事。

## 开发环境

- JDK 17
- Android Studio 或 Android SDK 36
- Android NDK 27.2.12479018 与 CMake 3.22（构建 JNI 桥时需要）
- Python 3.10（Chaquopy 打包 Python 依赖时需要）

本机 SDK 路径请写入未跟踪的 local.properties，签名信息请写入未跟踪的
keystore.properties。不要把密码、密钥、证书或个人绝对路径提交到仓库。

## 验证改动

纯 Kotlin 解析器测试：

~~~bash
./gradlew :parser:test
~~~

不编译 JNI 桥的 Android 单元测试：

~~~bash
./gradlew -Pmaxmath.buildNative=false :engine:testDebugUnitTest :app:testDebugUnitTest
~~~

完整 Debug APK：

~~~bash
./gradlew :app:assembleDebug
~~~

Windows 下请将 ./gradlew 替换为 gradlew.bat。

## 原生引擎

Maxima/ECL 的源码、交叉编译目录和生成后的运行时文件不纳入 Git。需要修改
原生引擎时，请阅读 native/README.md，并确认以下目录仍处于忽略状态：

- .build/
- app/src/main/assets/engine/
- app/src/main/jniLibs/

不要提交来源或再分发权不明确的第三方二进制文件。

## 提交与拉取请求

1. 从 main 创建短生命周期分支。
2. 为行为变化补充或更新测试。
3. 更新受影响的 README、规格或发布说明。
4. 运行与改动最相关的测试。
5. 在拉取请求中说明目的、用户影响、验证方式和已知限制。

贡献到本仓库的原创代码按 MIT License 提供。第三方代码仍受其原许可证约束；
新增或升级依赖时，请同步更新 THIRD_PARTY_NOTICES.md。

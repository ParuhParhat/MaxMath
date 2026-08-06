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
- app/src/main/jniLibs/

本地工作区可能仍保留这些目录。发布 APK 或重新分发其中的 Maxima、ECL、Python
包、C++ 运行库或其他文件时，发布者必须随制品提供适用的许可证声明，并履行相应的
源代码提供、署名及其他再分发义务。

尤其需要注意：应用直接依赖 GPL-2.0 的 jlatexmath-android，并可包含 GPL 的
Maxima。分发完整 APK 时必须同时满足这些 GPL 组件的条款；将 MaxMath 原创源码置于
MIT License 下并不会消除该义务。

如果在本地加入 QEPCAD 或其他可选组件，请在分发前单独确认其来源和许可证。本仓库
默认不会发布此类本地生成或手动加入的资产。

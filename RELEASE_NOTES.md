# MaxMath 1.0.0

首个正式发布版本（2026-08-06）。

## 功能

- 基于 Maxima 5.49（ECL 26.3.27）的离线高等代数计算：矩阵、方程组、
  多项式、向量空间、二次型、微积分（极限/导数/定积分/不定积分）。
- 2D / 3D / 等高线绘图：Matplotlib 渲染完整图像，OpenGL 实时交互。
- 中英双语，可跟随系统或应用内切换。
- LaTeX 结果原生渲染（jlatexmath），支持复制 LaTeX/纯文本。

## 本版修复

- 修复真机首次安装时引擎资产解压中断导致的“所有计算/绘图秒出错误”。
- 子进程环境变量改为覆盖继承值，避免 PATH/LD_LIBRARY_PATH 冲突。
- 桌面图标改为黑底琥珀橙衬线 M²（MaxMath 双 M 标志）。

## 构建

```bash
./gradlew assembleRelease
```

签名密钥（keystore）与密码不随源码分发；需要发布时在本地
`keystore.properties` 中配置 `storeFile/storePassword/keyAlias/keyPassword`。

## 说明

- 仅支持 arm64-v8a（引擎交叉编译产物）。
- 引擎运行数据（Maxima/ECL/Python）已包含在 `app/src/main/assets/engine`。

# MaxMath 1.0.1

性能与体积优化版（2026-08-07），详见 `docs/OPTIMIZATION.md`。

## 本版改进

- 引擎资产精简 38.3 MB：去除与 jniLibs 重复的可执行文件、share 文档与
  ECL 链接期产物；安装器整目录重建，升级后不再残留旧文件。
- Maxima 子进程常驻复用：完成信号改为 `maxmath_done()` 刷新哨兵，
  请求间 `kill(all)` 复位，省去每次请求重新载入 ECL 映像的开销；
  `:engine` 进程保留 60 秒空闲期，取消/超时/异常退出才重建子进程。
- 2D/3D 绘图热路径去装箱：曲线采样、刻度、画笔/路径、网格与等值线
  全部改用复用缓冲与预分配数组；GL 位置查询与常量提升到链接期。
- 零点/极值探测合并为一次引擎往返；图像解码移到 IO 线程。
- CI 增加 `assembleDebug` 编译检查与非阻断 lint。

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

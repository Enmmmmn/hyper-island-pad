# HyperIslandPad+ 交接与后续开发指引

## 一、当前状态

- 工程路径：本仓库根目录（本文件所在目录）
- 应用信息：`HyperIslandPad+` / `com.hyper.island.pad` / Modern Xposed API 102（静态作用域 `com.android.systemui`）
- 离线构建：配置 `ANDROID_SDK_ROOT`（或 `ANDROID_HOME`）与 JDK 11+ 后执行 `./build.sh` → 产物 `dist/hyper-island-pad.apk`（可通过 `ANDROID_JAR`、`KS_PATH`、`KS_ALIAS`、`KS_PASS_FILE` 覆盖默认平台与签名配置）
- 当前结论：核心功能已在实机 `pipa`（Xiaomi Pad 6，`OS3.0.7.0.VMZCNXM`，Android 15）调通，模块表现基本稳定；旧名称 `miui-pad-island`（`com.miui.pad.island`）已在改名后替换，如实机仍有残留旧包需先卸载再启用新包。

## 二、后续开发所需参考资料

1. **ROM 基线对照（需自行从对应设备或官方 ROM 提取，未随仓库分发）**：
   - 目标机基线：`OS3.0.7.0.VMZCNXM`（Android 15）的 `MiuiSystemUI.apk` 与 `MIUISystemUIPlugin.apk`；
   - 参考机基线：`OS3.0.304.0.WNXCNXM`（Android 16）的 `MiuiSystemUI.apk`、`MIUISystemUIPlugin.apk` 及其 `*pad*.xml` 布局与资源。
2. **逆向结论与 Hook 符号清单**：
   - [docs/reverse-engineering.md](docs/reverse-engineering.md)
   - 记录 A15/A16 核心差异、实机调试已踩坑点与完整类/方法映射。

## 三、待补测项与后续可选扩展

- **待在实机进一步观察的边界场景**：
  - 横屏展开动画中途底部黑条回归验证；
  - 日期向中心陷入/吐出（`420ms` / `460ms`）模糊动画手感；
  - 双岛互相切换覆盖过渡；
  - 临时岛（`properties == 0`，如充电、耳机弹窗）居中展示与切换。
- **未来若继续增强的方向**：
  - 针对特定通知类型（如导航/外卖/通话）比对 A16 `*pad*.xml` 布局细调 `PadLayoutScaler`；
  - 后续若升级新版本 HyperOS 3.0，结合设备提取的新 `MiuiSystemUI.apk` / `MIUISystemUIPlugin.apk` 对照 `docs/reverse-engineering.md` 复核 Hook 签名。

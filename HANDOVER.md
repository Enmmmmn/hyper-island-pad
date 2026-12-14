# HyperIslandPad+ 交接与后续开发指引

## 一、当前状态

- 工程路径：本仓库根目录（本文件所在目录）
- 应用信息：`HyperIslandPad+` / `com.hyper.island.pad` / Modern Xposed API 102（静态作用域 `com.android.systemui`）
- 离线构建：`./build.sh` → 产物 `dist/hyper-island-pad.apk`（依赖 `/opt/android-sdk/sdk` 与 JDK 21）
- 当前结论：核心功能已在实机 `pipa`（Xiaomi Pad 6，`OS3.0.7.0.VMZCNXM`，Android 15）调通，模块表现基本稳定；旧名称 `miui-pad-island`（`com.miui.pad.island`）已在改名后替换，如实机仍有残留旧包需先卸载再启用新包。

## 二、已保存的长期开发资料

为避免长期保留约 17.4 GB 的 ROM 完整解包，后续开发所需的精简资料已归档至本地工作区的固定目录：

1. **ROM 基线二进制与预提取资源**（共 ~230 MB，**未随仓库分发**，仅存于本地工作区）：
   - 本地路径：`records/hyper-island-pad-baseline/`
   - 含 A15 目标机（`OS3.0.7.0.VMZCNXM`）与 A16 参考机（`OS3.0.304.0.WNXCNXM`）的 `MiuiSystemUI.apk`、`MIUISystemUIPlugin.apk`、`miui-framework.jar`、`framework-ext-res.apk`、`framework-res.apk`、`overlays/`、`build_prop/`，以及 A16 全部 27 个 `*pad*.xml` 布局、资源 dump 与类清单，附 `SHA256SUMS`。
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
  - 针对特定通知类型（如导航/外卖/通话）比对 `records/hyper-island-pad-baseline/a16_pad_resources/layouts/` 细调 `PadLayoutScaler`；
  - 后续若升级新版本 HyperOS 3.0，用基线目录中的 `jadx` / `aapt2` 命令对照 `docs/reverse-engineering.md` 复核 Hook 签名。

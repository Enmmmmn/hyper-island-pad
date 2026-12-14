# 第三方组件与许可声明

本工程在构建期引用以下第三方组件，均由各自版权持有人按其许可条款提供。

## libxposed API

| 项 | 内容 |
|---|---|
| 组件 | `io.github.libxposed:api` |
| 版本 | `102.0.0` |
| 文件 | `vendor/libxposed-api-102.0.0.jar` |
| 用途 | Modern Xposed API 的类型安全 Hook 接口；**仅编译期**作为 `javac -cp` 符号来源（`compileOnly`），不打入 APK，运行时由 Xposed 框架（LSPosed 等）提供实现 |
| 许可证 | Apache License 2.0 |
| 上游 | <https://github.com/libxposed/api> |
| 版权 | Copyright libxposed / LSPosed contributors |

该 jar 以原始二进制形式随仓库分发，Apache License 2.0 全文见仓库根目录 [`LICENSE`](LICENSE)（本项目同样采用 Apache-2.0，二者条款一致）。

## 关于小米 ROM 内容

- 本工程**不包含**任何小米公司 ROM 的二进制文件（`MiuiSystemUI.apk`、`MIUISystemUIPlugin.apk`、框架、overlay 等）、反编译输出或提取资源。
- [`docs/reverse-engineering.md`](docs/reverse-engineering.md) 中对宿主的类名、方法名、字段与数值仅为互操作性分析的事实性描述，不含原始代码。
- 相关商标与代码版权归小米公司所有；本项目与小米公司无隶属或授权关系，详见 [`README.md`](README.md) 的「许可与免责」一节。

## 本工程

- 许可证：Apache License 2.0，全文见 [`LICENSE`](LICENSE)。
- 源码之外的构建产物（`dist/*.apk`）与签名密钥库（`keystore/`）不入库。

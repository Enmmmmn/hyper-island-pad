# hyper-island-pad

将 HyperOS 3.3（Android 16，`OS3.0.304.0.W`）平板超级岛体验移植到 HyperOS 3.0（Android 15，`OS3.0.7.0.V`）平板上的独立 Xposed 模块。**不注入额外 XML 布局或 DataBinding 类**，完全基于 A15 现有的手机样式超级岛布局原地改造，使观感与交互尽量贴近 3.3 官方平板超级岛。

- 应用名：`HyperIslandPad+`
- 包名：`com.hyper.island.pad`
- 产物：`dist/hyper-island-pad.apk`（libxposed **Modern Xposed API 102**，仅作用域 `com.android.systemui`，`staticScope=true`）
- 逆向对照基线：
  - 目标宿主：`OS3.0.7.0.VMZCNXM`（Android 15 / SDK 35，`MiuiSystemUI.apk` + `MIUISystemUIPlugin.apk`）
  - 体验参考：`OS3.0.304.0.WNXCNXM`（Android 16 / SDK 36，`MiuiSystemUI.apk` + `MIUISystemUIPlugin.apk`）

## 一、实现要点（对照 HyperOS 3.3 平板超级岛）

| 维度 | 3.3 平板原生实现 | 本模块在 A15 上的改造方式 |
|---|---|---|
| 自动启用 | `DynamicFeatureConfig.FEATURE_DYNAMIC_ISLAND` 默认 `true` | 拦截 `SystemProperties.getBoolean("feature.island.debug", ...)` 恒返回 `true`（免手动 `setprop`），同时兜底反射置位 `FEATURE_DYNAMIC_ISLAND` |
| 停靠位置 | 常驻岛（`properties != 0`）停靠在状态栏左上角时钟右侧（`mClockView` + 间距），替换日期 `mPadClockView`；临时岛（`properties == 0`，如充电/耳机）保持居中 | `MiuiCollapsedStatusBarFragment.onViewCreated` 监听 `mClockView`/`mPadClockView` 布局，算出 `datePosX`/`padClockWidth` 经 `PadIslandBridge` 传给插件；常驻岛用 `padTransX = targetLeft - bigIslandX` 定位到时钟右侧 |
| 状态栏避让与下拉隐藏 | 隐藏日期 `mPadClockView`（A16 `DATE_CLOCK_BLUR`：`alpha 1↔0` + `scale 1↔0.8` + 模糊），右移通知图标 `notificationView`（偏移 `bigIslandWidth - padClockWidth`），状态栏右侧电量与图标不收缩，下拉通知中心或控制中心 >5% 即隐藏岛；全屏沉浸隐藏后将视图置 `View.INVISIBLE` 防毛玻璃闪烁 | 接管 `IslandStretchAnimation` 实现日期中心深度模糊缩放淡入淡出（基于内容区中心锚点，隐藏 `420ms` 缩放 `1.0→0.55` 领先透明度淡出呈现“向中心陷入”，显示 `460ms` 带微回弹曲线 `0.55→1.0` 呈现“从中心吐出”，配合 `RenderEffect.createBlurEffect(0↔30px, DECAL)` 非线性模糊坡度 `t^0.65` 与父容器 `clipChildren=false`）与通知右移；时钟分钟跳变或横竖屏切换改变 `datePosX`/`screenWidth` 时同步重算 `bigIslandX` 并仅在非 `tempHidden` 态经 `bigIslandChangedAnimation` 更新裁剪框与胶囊位置；拦截 `DynamicIslandEventCoordinator.updateWindowHeightAnimStart`、`DynamicIslandAnimationDelegate.containerScheduleUpdate`/`onComplete`/`setViewVisible` 并在 `applyPadContainerBackground` 幂等缓存模糊状态，杜绝全屏沉浸态下时钟跳变或后台通知更新引起的窗口撑开与毛玻璃闪烁；拦截 `MiuiCollapsedStatusBarFragment.startAnimation/animateShow/showClock` 防日期漏出；屏蔽状态栏右侧收缩；拦截通知中心与控制中心 `notifyExpandHeightChanged` 在下拉 >5% 时同步触发隐藏；拦截 `IslandMonitor` 防通知图标误裁成 0 宽 |
| 布局与尺寸 | 28 套 `*_pad` 布局 + `DynamicIslandContentViewPadHelper`（高 `28dp`，宽 `74–180dp`，压缩档 `87dp`，中间间距 `6dp`，字号 `12dp`，图标 `16/18/26dp`）；展开宽与音乐展开卡宽 = `notification_panel_width - 2 * notification_side_paddings`（`476dp`）；横屏 `islandWindowHeight` 取状态栏基准高度后再将 `expandedViewY` 覆写为横屏顶边距 | 复用 A15 现有手机布局：拦截 `IslandTemplateBuilder` 清零 `area_left`/`area_right` 的 `layout_weight` 并改 `wrap_content`；拦截 `IslandModuleViewHolderAdapter.createModuleViewHolder` 原地缩放子 View；拦截插件 `Resources` 关键 dimen；替换 `calculateBigIslandWidth`/`calculateBigIslandY`（先按状态栏基准高度写入 `islandWindowHeight` 再覆写横屏 `expandedViewY`，避免横屏窗口高度缩成 22px 截断胶囊）/`updateCutoutWidth`（按 `data.getKey()` 匹配并直接更新 `area_cutout` + `requestLayout()`）；`onConfigChanged` 旋转后同步刷新窗口高度与触摸区；同步 SystemUI `notification_panel_width - 2 * notification_side_paddings` 到展开容器与 `PlayerIslandConstraintLayout.calWidth`（消除音乐卡片左右黑边） |
| 动画与防烧屏 | 胶囊与居中展开卡片间同步位移动画（`PAD_CHANGE_EASE` = `spring(0.86, 0.4)`，`BIG_ISLAND_SCALE` 按高比缩放，退场透明度用 `PAD_HIGHT_HIDDEN_EASE`）；双岛切换时旧岛用 `PAD_BOTTOM_ISLAND_HIDDEN_EASE`（`spring(0.95, 0.35)`）在底层 `z=0` 缩放模糊下沉被新岛覆盖；首次出现延迟 100ms 原地 80%↔100% 缩放淡入（给日期留出模糊退场窗口，无手机挖孔中心向两侧滑开动画）；从目标 App 返回胶囊走 `getMultiTopIslandAnimState` + `SHOW_EASE`（50ms/0ms 延迟原地收拢淡入）；隐藏动画用 `PAD_HIGHT_HIDDEN_EASE`（`spring(0.95, 0.15)`、0 延迟）；展开卡片删除/临时隐藏走 `getSlideOffAnimStatePad()` + `SHOW_EASE` 居中向上滑出，直接弹出走 `EASE_FAST_OUT_SLOW_IN` 从顶部滑入（不覆盖左上角已显示的日期）；A16 `expandedScheduleUpdate` 已移除逐帧 `updateExpandViewBlur` 裁剪，并在 `dispatchUpdateEvent` 中动态刷新展开卡片底部小窗横条 `miniBar` 位置；平板支持 Lottie 动效且禁用防烧屏位移 | `DynamicIslandAnimationDelegate.bigIslandScheduleUpdate`/`expandedScheduleUpdate` 按当前裁剪框中心 `(clipStart + clipEnd)/2 - screenCenter` 实时驱动 `bigIslandView`/`expandedView`/`miniBar` 的 `translationX`（并屏蔽 `doBigIslandAnim` 对 `bigIslandView` 的竞争 `cubicOut` 位移动画）；`Expanded → Expanded` 卡片高度更新时在 `expandedScheduleUpdate` 按 `containerClipBottomProgress - islandViewMarginTop` 逐帧平滑驱动 `miniBar.translationY`（并在 `updateExpandedSize`/`expandedChangedAnimation` 中同步 `fakeView` 与无动画路径，避让小窗拖拽态）；1:1 移植 A16 `getSlideOffAnimStatePad()`、`getSupposedContainerAlpha() -> 0f`、`SHOW_EASE`（修复 A15 `supportShowElementAndFreeformAnim()` 返回 `false` 退化为高速 `HIDDEN_EASE`）与 `initToExpandedAnimation` 的 `bezier(0.4, 0.0, 0.2, 1.0, 250ms)` 顶部滑入；拦截 `appExpandedToBigIslandAnimation` 与 `getHiddenAnimState` 按 A16 `getMultiTopIslandAnimState` + `SHOW_EASE`（50ms/0ms 延迟）原地返回胶囊，消除打开目标 App 再退出偶发手机侧边飞入；禁用 `DynamicIslandContentView.updateExpandViewBlur(int)` 消除横屏展开中途 RenderNode 底边裁切出的黑条；重定 `getCutoutLeft/Width/Top/Height` 为左上角原地 80% 锚点并归零 `getAreaLeftCollapseTransX`/`getAreaRightCollapseTransX`（消除从中心向两边滑出）；`getCutoutAnimState` 置 `BIG_ISLAND_SCALE=0.8f`、`getExpandedAnimState` 改高比缩放；`bigIslandToHiddenAnimation` 检测到存在新岛接管时改用 `SHOW_EASE`（`spring(0.95, 0.35)`）底层下沉且收起新岛置顶 `z=3`；`initToBigIslandAnimation` 对齐 A16 100ms 延迟 + `SHOW_EASE`、`tempHiddenToBigIslandAnimation` 0 延迟 `SHOW_EASE`、展开/收起切 `spring(0.86, 0.4)` + `ALPHA_EASE`、普通隐藏切 `ALPHA_EASE` 并清零 400ms 挖孔延迟；置位 `CommonUtils.NOT_SUPPORT_LOTTIE = false` 恢复音乐波形等右侧 Lottie 动效；禁用 `AvoidScreenBurnInHelper` 防止定时漂移 |
| 材质与阴影 | 常驻胶囊走 50dp 实时背景模糊 + 混色（关闭高级材质时回退 `#A82E2E2E`），无胶囊投影；展开态用 `10dp/30dp` 平板投影；音乐波形取色走 `MiPalette` HCT（顶部 `tertiary` `hue+60/c=24/t=85`、底部 `primary` `c>=56/t=70`，均 60% 透明度） | 拦截 `updateDarkLightMode`/`updateMedianLuma`/`updateShadow`，按 `MiBlurCompat` 状态切换毛玻璃与 `#A82E2E2E`；拦截 `IslandIconViewHolder.setLottieColor` 与 `lottieValueCallback.getValue`，复用 SystemUI 内置 `libmonet.hct.Hct` 纯 Java 复刻 A16 `MiPalette` HCT 音乐波形取色与 60% 透明度渐变 |
| 交互与双岛 | 平板禁用小岛（双岛）、禁用滑动、禁用大岛长按；支持媒体展开卡片下拉底部横条开启小窗 | `hasSmallIsland() -> false`，`SmallIslandStateHandler` 透传到 `HiddenStateHandler` 并在 `BigIslandStateHandler.handleFillInState` 中出队；`canSwipe() -> false`、拦截 `SwipeEventCoordinator.handleSwipe` 彻底屏蔽非展开胶囊态横向拖动动画、`performLongClick()` 在大岛上消费；拦截 `DynamicIslandBaseContentView.canExpandedViewSlide` 对齐 A16 放行带 `miui.pending.intent` 的媒体卡片显示底部小窗下拉横条并经 `PadMediaDrag`（Hook `DynamicIslandContentFakeView.updateOutline`）在下拉/回弹时同步拉伸媒体卡片背景 |

## 二、目录结构

```text
hyper-island-pad/
├── AndroidManifest.xml
├── build.sh                          # 离线构建（javac + d8 + aapt2 + zipalign + apksigner）
├── meta/META-INF/xposed/             # module.prop / java_init.list / scope.list
├── res/values/strings.xml
├── vendor/libxposed-api-102.0.0.jar  # 编译期 API（不打入 APK）
├── keystore/hyper-island-pad.jks      # 签名密钥库（.gitignore 排除，不入库）
├── dist/hyper-island-pad.apk          # 构建产物（.gitignore 排除）
└── src/com/hyper/island/pad/
    ├── PadIslandModule.java          # XposedModule 入口（仅平板生效）
    ├── SystemUiHooks.java            # MiuiSystemUI 侧 Hook 与插件加载拦截
    ├── PluginHooks.java              # MIUISystemUIPlugin 侧尺寸/位置/动画/交互 Hook
    ├── PadLayoutScaler.java          # 现有手机布局原地平板化缩放与毛玻璃背景
    ├── PadMediaDrag.java             # 媒体展开卡片下拉小窗时的背景实时拉伸跟随
    ├── PadMusicWavePalette.java      # A16 MiPalette HCT 音乐波形取色与渐变复刻
    ├── PadIslandBridge.java          # SystemUI ↔ Plugin 同进程状态桥
    └── ReflectUtil.java              # 反射与屏幕/dp 工具
```

## 三、构建与安装

完全离线构建（依赖 Android SDK + JDK 11+，无需 Gradle 与网络；`build.sh` 优先读取 `$ANDROID_SDK_ROOT` / `$ANDROID_HOME`，并支持通过 `ANDROID_JAR`、`KS_PATH`、`KS_ALIAS`、`KS_PASS_FILE` 覆盖默认平台与签名路径）：

```bash
./build.sh    # 生成并签名 dist/hyper-island-pad.apk
```

> `build.sh` 默认使用 `keystore/hyper-island-pad.jks` + 同目录 `.pass` 文件签名。**该密钥库不随仓库分发**，自行构建时请自备密钥库并通过 `KS_PATH`/`KS_ALIAS`/`KS_PASS_FILE`（或 `HIP_KS_PASS`）指定，或临时改用 debug 签名；使用不同签名打包的 APK 覆盖安装会失败，需先卸载旧版。

安装步骤：

1. 安装 `dist/hyper-island-pad.apk` 并在 LSPosed 中启用模块；
2. 作用域已静态锁定为 `com.android.systemui`；
3. 重启 SystemUI（`su -c 'killall com.android.systemui'`）或重启平板生效；
4. 无需再手动执行 `setprop feature.island.debug true`；查看日志：`logcat -s HyperIslandPad`。

## 四、验证状态与已知限制

- **已完成**：
  - 基于 `OS3.0.7.0.VMZCNXM` 静态反编译的 88/88 个宿主符号核对、离线编译打包、APK V1/V2/V3 签名与 `META-INF/xposed/` 校验；
  - `pipa`（Xiaomi Pad 6，`OS3.0.7.0.VMZCNXM`，Android 15，density 400）实机重启 SystemUI 后全部 SystemUI + Plugin Hook 一次命中、0 报错/0 警告；已禁用 A15 逐帧 `updateExpandViewBlur` 修复横屏展开中途底部黑条裁切，并加强状态栏日期中心陷入/吐出缩放（`1.0↔0.55` + 微回弹）。
- **待补充实测**：横屏展开中途无黑条复测、状态栏日期中心陷入/吐出模糊动画手感复测、双岛切换覆盖感与充电/耳机等临时岛（`properties == 0`）。
- **不包含的能力**：Android 16 专属 API（Promoted Notification / Live Updates）、多岛并排与小窗联动工作台新特性。

## 五、参考文档

- 交接与后续扩展指引：[HANDOVER.md](HANDOVER.md)
- 逆向分析、规格参数与 Hook 清单：[docs/reverse-engineering.md](docs/reverse-engineering.md)
- 精简 ROM 基线二进制（`MiuiSystemUI.apk` / `MIUISystemUIPlugin.apk` / 框架 / overlay / A16 Pad 布局，约 230 MB）属于小米 ROM 的提取产物，**未随本仓库分发**，需自行从对应版本 ROM 解包获取。

## 六、许可与免责

- 本工程源码以 [Apache License 2.0](LICENSE) 发布。
- `vendor/libxposed-api-102.0.0.jar` 为 [libxposed/api](https://github.com/libxposed/api) 的编译期接口，按 Apache License 2.0 分发，详见 [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md)。
- 本项目为个人研究性质的 Xposed 模块，**与小米公司无关**，未获得其授权或认可。文中涉及的 `MiuiSystemUI.apk`、`MIUISystemUIPlugin.apk` 及其类名、资源、数值均由公开 ROM 静态分析得出，相关商标与代码版权归小米公司所有。
- 仅供学习与研究使用。修改系统 UI 存在导致 SystemUI 崩溃、开机异常的风险，**刷机与安装风险自负**，请务必确认已备份数据并具备救砖能力。

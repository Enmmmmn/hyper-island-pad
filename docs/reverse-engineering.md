# HyperIslandPad+ 逆向分析与 Hook 机制说明

本文档沉淀 `hyper-island-pad` 在移植 HyperOS 3.3（A16，`OS3.0.304.0.WNXCNXM`）平板超级岛体验到 HyperOS 3.0（A15，`OS3.0.7.0.VMZCNXM`）过程中确认的**架构差异、关键数值、Hook 符号清单与实机踩坑根因**，供后续维护、适配新版本系统更新或扩展功能时直接查阅。

- 离线基线二进制与预提取资源（`MiuiSystemUI.apk` 等 ROM 提取产物）**未随本仓库分发**，需自行从对应版本 ROM 解包获取；本文所有类名、资源名与数值均来自对公开 ROM 的静态分析。

---

## 一、A15 vs A16 核心架构差异

1. **特性开关**：
   - A15 `DynamicFeatureConfig` 对 `feature.island.debug` 取默认 `!MiuiConfigs.IS_PAD`（平板默认关闭）。
   - A16 默认为 `true`。模块拦截 `android.os.SystemProperties.getBoolean("feature.island.debug", def)` 恒返回 `true`，并兜底反射设置 `DynamicFeatureConfig.FEATURE_DYNAMIC_ISLAND = true`。

2. **Pad 专属分支与布局同构性**：
   - A16 `MIUISystemUIPlugin` 新增 37 个 `Pad*` 类与 27 个 `*_pad.xml` 布局（A15 为 0），核心入口为 `DynamicIslandUtils.isDynamicIslandPadNoPropOnce()`（`IS_TABLET && DynamicIslandData.properties != 0`）、`PadIslandModuleViewLayoutResources`、`DynamicIslandContentViewPadHelper`、`DynamicIslandSizeRepository$PadContentViewDimensions`、`PadDynamicIslandAnimationDelegateHelper`。
   - **同构性**：A16 的 `*_pad.xml` 布局与手机模板 view ID 相同，差异主要集中在 `area_left`/`area_right` 不再 `layout_weight=1` 均分、中间不再留手机居中挖孔间距，以及字号/图标/内边距缩放。本模块选择**不注入额外 XML/DataBinding 类**，直接在 `IslandTemplateBuilder` 与 `IslandModuleViewHolderAdapter.createModuleViewHolder` 原地调整手机模板。

3. **A16 新增但不移植的能力**：
   - Android 16 `promoted` / Live Updates API、`SubScreenCoordinator`、`DynamicIslandLifetimeController`、多岛并排与小窗联动工作台新特性。

---

## 二、3.3 平板规格与关键数值（来源：`OS3.0.304.0.WNXCNXM`）

| 项 | 数值 / 公式 | 备注 |
|---|---|---|
| 常驻岛高度 (`island_height_pad`) | `28dp` | A15 原手机值 `34dp` |
| 常驻岛宽范围 (`big_island_min/max_width_pad`) | `74dp` – `180dp`，压缩档 `87dp` | `DynamicIslandContentViewPadHelper` 三段宽度公式 |
| 中间间距 (`big_island_fixed_margin_width_pad`) | `6dp` | 替代手机居中挖孔区 `area_cutout`；若左右内容总宽不足 `74dp`，用 `area_cutout` 补齐最小宽度 |
| 标题与图标尺寸 | 标题高 `16dp` / 字号 `12dp`；图标 `16/18/26dp` | 将手机模板右侧纯黑渐隐遮罩替换为 `16dp` `DST_OUT` 透明通道渐隐遮罩，配合文本内层水平渐隐 |
| 停靠位置 | 常驻岛（`properties != 0`）紧贴左上角时钟 `mClockView` 右侧；临时岛（`properties == 0`）保持居中 | 临时岛竖屏位于状态栏下方 `8dp` |
| 展开卡片宽 / 音乐展开卡宽 | `notification_panel_width - 2 * notification_side_paddings`（`pipa` 实测 `504 - 28 = 476dp`） | 同步覆盖 `measureExpandedViewHeight`、`updateExpandedView`、`updateExpandedSize` 与 `PlayerIslandConstraintLayout.onMeasure` |
| 横屏展开顶边距 (`expandedViewY`) | `7.27dp + 2dp = 9.27dp` | 必须先写入状态栏基准 `islandWindowHeight` 再覆写横屏 `expandedViewY` |
| 材质与阴影 | 开启高级材质走 `50dp` 实时背景模糊 + 混色；关闭时回退 `#A82E2E2E`；胶囊无投影，展开态用 `10dp/30dp` | `PadLayoutScaler` 按 `MiBlurCompat` 状态切换 |
| 交互限制 | 禁用小岛（双岛）、禁用滑动、禁用大岛长按 | `hasSmallIsland() -> false`，`SmallIslandStateHandler` 透传并在 `BigIslandStateHandler.handleFillInState` 出队 |

---

## 三、实机调试确认的关键坑点与根因（`pipa` / `OS3.0.7.0.VMZCNXM`）

以下问题均已在当前模块代码中修复，后续改动画/布局时需注意避免回退：

1. **计时等动态更新引发左侧错位（左偏出界）**：
   - 秒跳更新会生成新的 `DynamicIslandData` 实例，若按对象引用缓存 `PadViewState` 会失配并回落到手机 `46px` 挖孔宽。必须按 `data.getKey()` 匹配，并在 `updateCutoutWidth` 中直接同步 `area_cutout` 宽度与 `requestLayout()`。
2. **状态栏日期动画与防闪烁**：
   - A15 的 `MiuiClock` 调用 `View.setMiSelfBlurType` 会报 `radisu is -1`，需改用 A15 状态栏原生的 `RenderEffect.createBlurEffect(..., Shader.TileMode.DECAL)`；同时放开父容器 `clipChildren=false`。
   - `IslandStretchAnimation.onIslandStatusChanged` / `setTranslationX` 会在动画启动数毫秒后以 `animate=false` 连续回调，且收起通知栏时 `MiuiCollapsedStatusBarFragment.showClock` / `startAnimation` / `animateShow` 会把 `mPadClockView` 拍回 `alpha=1`。需屏蔽同向 `animate=false` 打断并锁定日期隐藏态。
   - 当前日期动画参数（[PadIslandBridge.java](../src/com/hyper/island/pad/PadIslandBridge.java)）：隐藏 `420ms`（缩放 `1.0→0.55` 领先 `t^0.78`、模糊 `0→30px` `t^0.65`、透明度 `t^1.18`）；显示 `460ms`（`PathInterpolator(0.22, 0.0, 0.18, 1.08)` 带微回弹 `0.55→~1.03→1.0`）。
3. **每分钟“疑似防烧屏漂移”实为时钟数字宽度跳变**：
   - `AvoidScreenBurnInHelper` 已被禁用（A15 该类缺失 `IS_TABLET` 判断）；分钟跳变（如 `9:19 → 9:20`）改变 `mClockView` 宽度导致 `datePosX` 变化，仅改 `translationX` 会让内容在旧裁剪框内错位。必须调用 `animatorDelegate.bigIslandChangedAnimation(view)` 同步刷新裁剪框与位置。
4. **状态栏右侧收缩与通知图标裁剪**：
   - A15 缺少 `!IS_PAD` 守卫，需屏蔽 `MiuiBatteryMeterView.updateIslandShowing*`、`MiuiStatusIconContainer.getIslandShowing()` 恒返 `false`、`StatusBarIslandControllerImpl.getTranslationX()` 恒返 `0`；同时拦截 `IslandMonitor$RealContainerIslandMonitor.updateContainerSize` 防止通知图标被左侧岛误裁成 `0` 宽。
5. **下拉通知中心 / 控制中心隐藏时机**：
   - A15 `action_notification_panel_expanded` 仅在展开完成触发，需同时 Hook SystemUI `NotificationPanelExpandController.notifyExpandHeightChanged` 与插件 `ControlCenterExpandController.notifyExpandHeightChanged` / `notifyAppearanceChanged`，下拉超过 `5%`（`expandHeight > expandThresh / 20`）即隐藏岛。
6. **横屏展开中途底部黑条与横屏窗口裁剪**：
   - 若先覆写横屏 `expandedViewY` 再写 `islandWindowHeight`，窗口高度会缩成 `~22px` 裁掉胶囊下半截。必须对齐 A16 `calculateBigIslandY` 顺序先写基准高度，并在 `onConfigChanged` 刷新窗口高度与触摸区。
   - A15 `DynamicIslandAnimationDelegate.expandedScheduleUpdate()` 每帧调用 `DynamicIslandContentView.updateExpandViewBlur(int)`（用 `RenderNode.setPosition` 裁底边），横屏贴顶时会在展开中途裁出底部实心黑条（A16 已移除该调用），需在插件侧直接禁用 `updateExpandViewBlur(int)`。
7. **动画曲线、Folme 竞争与双岛覆盖感**：
   - `doBigIslandAnim` 会额外启动 `300ms cubicOut` 的 `Folme(TRANSLATION_X)` 与 `bigIslandScheduleUpdate` 互抢位置，需对平板常驻岛屏蔽。
   - `getAreaLeftCollapseTransX` / `getAreaRightCollapseTransX` 归零以消除手机挖孔居中滑开动画；`getCutoutAnimState` 置 `BIG_ISLAND_SCALE = 0.8f`；`getExpandedAnimState` 改按高度比缩放。
   - 双岛切换时检测 `bigIslandStateHandler.getCurrent()` 已变为新岛，则旧岛在 `z=0` 走 `SHOW_EASE = spring(0.95, 0.35)` 下沉，新岛收起置顶 `z=3` + `bringToFront()`；首次出现保留 `100ms` 延迟给日期模糊留窗。
8. **右侧 Lottie 动效（如音乐波形）**：
   - A15 `CommonUtils.NOT_SUPPORT_LOTTIE` 包含 `|| Build.IS_TABLET`（A16 已移除），插件加载时置为 `false` 即可恢复循环动效。
9. **展开态卡片高度变化时底部小窗下拉横条（`miniBar`）错位**：
   - `layout/dynamic_island_child_view` 中 `id/mini_window_bar` 采用 `layout_gravity=top|center_horizontal` + `topMargin=islandViewMarginTop`，纵向位置完全依赖 `DynamicIslandBaseContentView.updateMiniBarTranslation` 计算 `translationY = expandedViewHeight - miniBarMarginBottom - miniBarHeight`。
   - A15 中 `updateMiniBarTranslation` 为 `private` 且仅被 `updateMiniBar` 调用，而 `DynamicIslandAnimationController.onStateChange` 用异或条件 `lastIsExpanded != curIsExpanded` 过滤了 `Expanded → Expanded` 状态内更新，`DynamicIslandWindowView.updateDynamicIslandView` 亦缺少 A16 在 `dispatchUpdateEvent` 新增的 `updateMiniBarTranslation` 调用。
   - 修复方式：在 `expandedScheduleUpdate` 中针对 `Expanded → Expanded` 按每帧 `containerClipBottomProgress - islandViewMarginTop` 平滑驱动 `miniBar.translationY`（避让 `trackingToOpenMW` 与 `islandFreeformAnimRunning`），同时在 `updateExpandedSize` 与 `expandedChangedAnimation` 中同步 `fakeView.miniBar` 及无动画/零高度差场景，使横条在卡片缩放时始终紧贴新底边。
10. **展开态消失/临时隐藏时飞往左上角覆盖日期与退场过快（`Expanded → Deleted / TempHidden / Hidden`）**：
   - 展开态下左上角日期已恢复显示；A15 的 `expandedToDeletedAnimation` / `expandedToTempHiddenAnimation` / `initToExpandedAnimation` 仍沿用手机挖孔的 `getCutoutAnimState()`，被平板左停靠锚点映射后会把展开卡片拉向左上角直接压在日期上；且 A15 `getSupposedContainerAlpha()` 缺少 `|| IS_TABLET`、`supportShowElementAndFreeformAnim()` 在平板桌面返回 `false` 导致退场曲线退化为高速 `HIDDEN_EASE = spring(1.0, 0.2)`。
   - 1:1 对齐 A16 平板 `getSlideOffAnimStatePad()`：Hook `getSupposedContainerAlpha() -> 0f`；在 `expandedToDeleted*` / `expandedToTempHiddenAnimation` 中返回 `getExpandedAnimState().add(CONTAINER_TRANS_Y, -getExpandedHeight())`（不提前淡出 `CONTAINER_ALPHA`）并恢复 A16 `SHOW_EASE = spring(0.95, 0.35)`（非锁屏态）；`initToExpandedAnimation` 对齐 A16 `EASE_FAST_OUT_SLOW_IN = bezier(0.4, 0.0, 0.2, 1.0, 250ms)` 从顶部滑入；`tempHiddenToBigIslandAnimation` 恢复胶囊前若 `containerTransY < 0` 先重置 Folme 至左上角锚点。
11. **打开目标 App 再退出时偶发手机侧边飞入（`appExpandedToBigIslandAnimation` / `getHiddenAnimState`）**：
   - A15 的 `appExpandedToBigIslandAnimation`（含 `miniWindowToBigIslandAnimation`）沿用手机 `APPEAR_EASE` + `FolmeEase.linear(1L)` 且未先重置 Folme 起点；当隐藏态触发 `hiddenChangedAnimation` 调用 `getHiddenAnimState()` 时，还会把岛停放到不存在的手机居中偏右 `smallIsland` 坐标，导致退出 App 返回胶囊时从侧边弹飞入位。
   - 1:1 对齐 A16 平板实现：在 `appExpandedToBigIslandAnimation(view, z)` 前先按 A16 `getMultiTopIslandAnimState` 重置起点（单岛 `1.1x / ±5%` 原地收拢淡入，有其他岛时 `0.8x` 锚点）并统一走 `SHOW_EASE` + `50ms/0ms` 延迟；同时拦截所有平板常驻岛对 `getHiddenAnimState()` 的调用改为停放到左上角锚点，杜绝手机小岛坐标泄漏。
12. **音乐胶囊右侧波形取色与 A16 不一致且偏亮（`IslandIconViewHolder.setLottieColor`）**：
   - A15 使用旧版 AndroidX `PaletteUtils.extractTopThreeTargetColors(bitmap)` 取色，并在 `lottieValueCallback` 中给顶部/底部叠加 `85% (0xD9)` / `70% (0xB3)` 透明度；
   - A16 改用 `MiPalette.getMainColorHCT(bitmap)`（5-5-5 RGB 量化 + 16 盒中位切分 + HCT `chroma>=20` / `tone∈[20,80]→[10,90]→[5,95]` 三级过滤）+ `MiPalette.getPaletteColor`（顶部 `tertiary`：`hue+60, chroma=24, tone=85`；底部 `primary`：`hue, max(chroma,56), tone=70`），并在 `GradientLottieValueCallback` 中统一使用 **`60% (153 / 0x99)`** 透明度。
   - 修复方式：复用 A15 `MiuiSystemUI` 同进程内置的 `com.google.ux.material.libmonet.hct.Hct` 在 [PadMusicWavePalette.java](../src/com/hyper/island/pad/PadMusicWavePalette.java) 纯 Java 1:1 复刻 A16 取色与 HCT 调色板公式，拦截 `IslandIconViewHolder.setLottieColor(Bitmap)` 与 `lottieValueCallback.getValue` 返回一致的 60% 透明渐变色。
13. **HyperOS 4 应用计时岛数字在 A15 上消失（如录屏 4.16.3.9.1 的 `sameWidthDigitInfo.timerInfo`）**：
   - HyperOS 4 协议允许 `timerInfo` 省略 `timerSystemCurrent`（仅传 `timerType` 与 `timerWhen`），由新插件自动以 `System.currentTimeMillis()` 兜底；而 HyperOS 3.0（A15）与 3.3（A16）的 `IslandSameWidthDigitViewHolder.bind` 在 `timerSystemCurrent == null` 时直接将 `HyperChronometer` 置为 `View.GONE`。
   - 修复方式：Hook `miui.systemui.dynamicisland.model.TimerInfo` 与 `miui.systemui.notification.focus.model.TimerInfo` 的 `getTimerSystemCurrent()`，当返回 `null` 且 `timerWhen != null` 时兜底返回 `System.currentTimeMillis()`（`elapsedRealtime + timerWhen - currentTimeMillis` 恒等于开机基准下的准确起始时刻，既覆盖胶囊右侧计时也覆盖展开卡片）。
14. **全屏沉浸状态下胶囊岛区域偶发闪烁**：
   - 全屏沉浸态下胶囊岛的 `view.state` 仍停留在 `DynamicIslandState.BigIsland`（仅 `windowState.isTempHidden(properties)` 为 `true`，隐藏动画结束后窗口高度由 `updateWindowHeight()` 缩至 `0`）。实际排查确认存在三条叠加诱因：
     1. 时钟分钟跳变或状态栏后台 relayout 触发 `PadIslandBridge.refreshTrackedContentViews()` 时未校验 `isTempHidden`，直接调用 `bigIslandChangedAnimation()` 将隐藏胶囊拉回 `alpha = 1.0`；
     2. 全屏期间后台通知/媒体/计时刷新触发 `onStateChange` → `DynamicIslandEventCoordinator.updateWindowHeightAnimStart()`，在 `_state == 0 && current != null` 分支未校验 `isTempHidden`，会将叠加层窗口高度临时撑开至全屏高度，同时 A15 `bigIslandToTempHiddenAnimation` / `updateOrientationBigIslandToTempHiddenNoAnimation` 在 `onBegin` 将 `view`/`backgroundView` 置 `VISIBLE` 且结束后永不置 `INVISIBLE`（A16 `moveUpAnimation.onComplete` 已显式置 `View.INVISIBLE`）；
     3. `updateDarkLightMode` 在 `tempHidden` 态下仍会触发 `backgroundView.alphaAnimation(1.0f)`，且 `PadLayoutScaler.applyPadContainerBackground` 每次均无条件 `clearMiBackgroundBlendColorCompat` 后重建 50dp `MiBlur` 模糊层，在窗口短暂撑开时引发毛玻璃/胶囊闪烁。
   - 修复方式：`PadIslandBridge.refreshTrackedContentViews()` 增加 `isContentViewTempHidden` 守卫（仅更新 `padTransX` 留待退出全屏恢复）；Hook `DynamicIslandEventCoordinator.updateWindowHeightAnimStart` 在窗口已缩为 `0` 且常驻岛已处 `tempHidden`（非切换帧/非展开/非临时岛）时不再撑开窗口；Hook `DynamicIslandAnimationDelegate.containerScheduleUpdate`/`onComplete`/`setViewVisible` 对齐 A16 隐藏完成后置 `View.INVISIBLE`、静默更新抑制回 `VISIBLE`、恢复显示自动切回 `VISIBLE` 并在 `tempHiddenToBigIslandAnimation` 同步最新 `padTransX`；`updateDarkLightMode` 在隐藏态将 `z3` 置 `true` 且 `applyPadContainerBackground` 按容器缓存模式幂等化避免重复拆建 `MiBlur`。
15. **媒体展开卡片解锁底部小窗下拉横条（`canExpandedViewSlide`）**：
   - A15 `MiuiIslandMediaController.addDynamicIslandView` 构造的媒体岛 `DynamicIslandData.extras` 携带 `miui.pkg.name`、`miui.user.id`、`miui.pending.intent`（无 `miui.sbn`），且 A15 SystemUI `DynamicIslandController.onDynamicPluginCallback("onDynamicPluginCallback_openFreeform")` 与插件 `DynamicIslandContentFakeView.startEnterAndLaunchMiniWindow()` 已原生支持经 `miui.pending.intent` 拉起小窗；但 A15 `DynamicIslandBaseContentView.canExpandedViewSlide` 显式写死了 `if (pendingIntent != null) return false` 且要求 `sbn.notification.contentIntent != null`，直接隐藏了媒体卡片的 `miniBar`。
   - 修复方式：Hook `DynamicIslandBaseContentView.canExpandedViewSlide`，对携带 `miui.pending.intent` 且无 `miui.sbn` 的媒体卡片对齐 A16 逻辑放行（保留锁屏、控制中心、应用锁、分屏、画中画、前台同包、小窗支持/黑名单与 `pendingIntent.isActivity()` 等完整校验，并在黑名单校验中正确传入 `pendingIntent`）。
   - 下拉时 A15 `DynamicIslandContentFakeView.updateOutline` 会延伸外框并移动横条，但没有 A16 的媒体背景跟随回调。`PadMediaDrag` 只在拖拽和回弹时按外框增量延伸副本的 `MusicBgView`，复位时恢复原变换、裁剪和图层。静态卡片高度及进度条间距沿用 ROM 布局，无需为拖拽预留额外空间。
16. **胶囊动态更新时的缩放相位差、左缘漂移与长文本黑边遮罩（如实时歌词胶囊）**：
   - A15 `DynamicIslandBaseContentView.doBigIslandAnim` 对内部 `areaLeft`/`areaRight`/`bigContainer` 的 `ViewProperty.WIDTH` 硬编码了 `FolmeEase.cubicOut(300L)`，与外框 `bigIslandChangedAnimation` 使用的 Folme 默认弹簧（`AnimConfig.sDefEase`）存在曲线相位差（A16 已改为无显式 ease 的 `new AnimConfig()`）；且 A15 单次更新会连续触发 3 次 `updateBigIslandLayout()`（`calculateBigIslandWidth` → `bigIslandChangedAnimation` → `bigIslandChangedAnimation$1.onBegin`），叠加 `bigIslandView` 居中布局与 `doBigIslandAnim` 提前写入目标 `padTransX` 会引起第 0 帧横跳与逐帧左缘漂移。
   - A15 手机文本模板的 `id/island_text_shade` 是纯黑渐变（`#00000000 → #FF000000`），长文本溢出进入 `IslandTextViewHolder` / `IslandRightTextViewHolder` 的 `case7` 时会被重新置为 `VISIBLE`，在半透明毛玻璃平板胶囊上截出垂直黑边（A16 `*_pad.xml` 已移除该 View）。
   - 修复方式：在 `doBigIslandAnim` 期间拦截 `AnimConfig.setEase` 对齐 A16 默认弹簧并去重 250ms 内同数据/同尺寸重复调用；纯 `BigIsland` 态（`!isExpanded && |bigIslandScale - 1| < 0.002`）改为按 `clipStart - target.getLeft()`（RTL 用 `clipEnd - right`）锁死起始边，并在 `bigIslandView` 挂 `OnLayoutChangeListener` 消除 1 帧布局滞后；将 `island_text_shade` 替换为 `16dp` 宽的 `PorterDuff.Mode.DST_OUT` 透明通道渐隐遮罩（配合父文本容器 `LAYER_TYPE_HARDWARE`），并仅对文本容器内层 `LinearLayout` 开启水平渐隐。
17. **胶囊横向拖动出现右滑缩窄变暗并卡死在半滑态（`SwipeEventCoordinator.handleSwipe`）**：
   - 仅 Hook `DynamicIslandWindowState.canSwipe() -> false` 只拦截松手时（`ACTION_UP`）的切岛/隐藏事件派发；A15 `SwipeEventCoordinator.handleSwipe()` 缺少 A16 新增的 `if (!CommonUtils.INSTANCE.getIS_TABLET())` 守卫，导致 `ACTION_MOVE` 仍会执行 `BigIslandStateHandler.onSwipe` → `onSwipeBigToHiddenAnimation`（把 `clipStart` 右移、`clipEnd` 左缩、左右内容区向中心挤压重叠、透明度变暗）。更糟的是，拖动超过 `swipeThreshold` 后松手时，`DynamicIslandTouchInteractor.onTouchEvent` 因 `canSwipe()` 为 `false` 直接 `return true` 而跳过 `resetSwipe()`，胶囊会一直卡在半滑右偏变暗态。
   - 修复方式：Hook `SwipeEventCoordinator.handleSwipe(float, float, boolean, ArrayList)`，当非展开卡片滑动（`!z2 || expandedStateHandler.getCurrent() == null`）时直接返回，保留展开卡片的横向/上滑收起与下拉小窗手势，彻底屏蔽平板胶囊态的横向拖动动画。

---

## 四、Hook 目标类与方法清单（核对基线：`OS3.0.7.0.VMZCNXM`）

### 1. SystemUI 侧（[SystemUiHooks.java](../src/com/hyper/island/pad/SystemUiHooks.java)）

| 类名 | Hook 方法 / 作用 |
|---|---|
| `android.os.SystemProperties` | `getBoolean`（`feature.island.debug` 恒返回 `true`） |
| `com.android.systemui.statusbar.notification.DynamicFeatureConfig` | 兜底反射置位 `FEATURE_DYNAMIC_ISLAND = true` |
| `com.android.systemui.statusbar.phone.MiuiCollapsedStatusBarFragment` | `onViewCreated`、`onDestroyView`、`startAnimation`、`animateShow`、`showClock` |
| `com.android.systemui.statusbar.phone.IslandStretchAnimation` | `onIslandStatusChanged`、`setTranslationX` |
| `com.android.systemui.statusbar.IslandMonitor$RealContainerIslandMonitor` | `updateContainerSize` |
| `com.android.systemui.statusbar.notification.DynamicIslandPluginController` | `onPluginLoaded`（注入 `MIUISystemUIPlugin` ClassLoader 与 Resources） |
| `com.android.systemui.shade.NotificationPanelExpandController` | `notifyExpandHeightChanged` |
| `com.android.systemui.statusbar.notification.mediaisland.PlayerIslandConstraintLayout` | `onAttachedToWindow`、`onMeasure` |
| `com.android.systemui.statusbar.StatusBarIslandControllerImpl` | `getTranslationX`、`refreshTranslation` |
| `com.android.systemui.statusbar.views.MiuiBatteryMeterView` | `updateIslandShowing*`（3 参数方法） |
| `com.android.systemui.statusbar.views.MiuiStatusIconContainer` | `getIslandShowing` |

### 2. MIUISystemUIPlugin 侧（[PluginHooks.java](../src/com/hyper/island/pad/PluginHooks.java)）

| 类名 | Hook 方法 / 字段 |
|---|---|
| `android.content.res.Resources` | `getDimensionPixelSize`、`getDimension`（仅针对插件资源覆盖平板 dimen） |
| `miui.systemui.util.CommonUtils` | 静态字段 `NOT_SUPPORT_LOTTIE = false` |
| `miui.systemui.dynamicisland.template.IslandTemplateBuilder` & `IslandTemplateFactory` | `<init>`、`updateCutoutWidth` |
| `miui.systemui.dynamicisland.module.IslandModuleViewHolderAdapter` | `createModuleViewHolder` |
| `miui.systemui.dynamicisland.module.IslandIconViewHolder` & `$Companion$lottieValueCallback` | `setLottieColor`、`getValue`（复用 SystemUI `libmonet.hct.Hct` 复刻 A16 `MiPalette` 取色与 60% 透明度） |
| `miui.systemui.dynamicisland.model.TimerInfo` & `miui.systemui.notification.focus.model.TimerInfo` | `getTimerSystemCurrent`（缺省且 `timerWhen != null` 时以 `System.currentTimeMillis()` 兜底，兼容省略该字段的 HyperOS 4 计时岛） |
| `miui.systemui.dynamicisland.window.content.DynamicIslandBaseContentView` | `calculateBigIslandWidth`、`calculateBigIslandY`、`getCurrentBigIslandX`、`doBigIslandAnim`、`hasSmallIsland`、`updateExpandedSize`、`updateMedianLuma`、`updateShadow`、`updateDarkLightMode`、`canExpandedViewSlide` |
| `miui.systemui.dynamicisland.window.content.DynamicIslandContentView` | `onFinishInflate`、`updateBigIslandView`、`updateExpandedView`、`updateExpandViewBlur` |
| `miui.systemui.dynamicisland.window.content.DynamicIslandContentFakeView` | `onFinishInflate`、`updateBigIslandView`、`updateOutline`、`setVisibility`、`resetFakeViewState`、`updateViewStateWhenOpenAnimStart`（含 `PadMediaDrag` 媒体卡片下拉背景同步拉伸） |
| `miui.systemui.dynamicisland.window.DynamicIslandWindowView` | `measureExpandedViewHeight`、`onIslandTempHide` |
| `miui.systemui.dynamicisland.window.DynamicIslandWindowViewController` | `notificationAppearance`、`handleDynamicIsland`、`onConfigChanged` |
| `miui.systemui.controlcenter.windowview.ControlCenterExpandController` | `notifyExpandHeightChanged`、`notifyAppearanceChanged` |
| `miui.systemui.dynamicisland.anim.DynamicIslandAnimationDelegate` | `bigIslandScheduleUpdate`、`expandedScheduleUpdate`、`containerScheduleUpdate`、`onComplete`、`setViewVisible`、`expandedChangedAnimation`、`getSupposedContainerAlpha`、`getCutoutAnimState`、`getHiddenAnimState`、`getExpandedAnimState`、`getCutoutLeft`、`getCutoutWidth`、`getCutoutTop`、`getCutoutHeight`、`getAreaLeftCollapseTransX`、`getAreaRightCollapseTransX`、`bigIslandToTempHiddenAnimation`、`expandedToTempHiddenAnimation`、`expandedToDeletedAnimation`、`expandedToDeletedNoAnimation`、`expandedToHiddenAnimation`、`initToExpandedAnimation`、`appExpandedToBigIslandAnimation`、`bigIslandToDeletedAnimation`、`bigIslandToHiddenAnimation`、`initToBigIslandAnimation`、`tempHiddenToBigIslandAnimation`、`bigIslandToExpandedAnimation`、`expandedToBigIslandAnimation` |
| `miui.systemui.dynamicisland.event.DynamicIslandEventCoordinator` | `updateWindowHeightAnimStart`（全屏/隐藏态静默刷新防撑开窗口） |
| `miui.systemui.dynamicisland.event.SwipeEventCoordinator` | `handleSwipe`（屏蔽平板非展开态胶囊横向拖动动画） |
| `miuix.animation.FolmeEase` / `miuix.animation.controller.AnimState` / `miuix.animation.base.AnimConfig` / `miui.systemui.animation.FolmeKt` | `spring`、`add`、`setEase`、`setSpecial`、`getFolme`（动画曲线覆盖） |
| `miui.systemui.dynamicisland.display.AvoidScreenBurnInHelper` | `start`、`updateViewForAvoidingScreenBurnIn`、`updateTranslationX`、`updateTranslationY`、`fadeBackground` |
| `miui.systemui.dynamicisland.event.handler.SmallIslandStateHandler` | `handleReplacedState`、`handleFillInState` |
| `miui.systemui.dynamicisland.event.handler.BigIslandStateHandler` | `setCurrent`、`handleFillInState` |
| `miui.systemui.dynamicisland.window.DynamicIslandWindowState` | `canSwipe`、`isAdaptDesktopAnimation` |
| `miui.systemui.dynamicisland.touch.domain.interactor.DynamicIslandTouchInteractor` | `performLongClick` |

---

## 五、LSPosed 打包与系统升级复查要点

1. **Modern Xposed API 102 描述字段**：LSPosed 仅读取 `<application android:description="@string/xposed_description">`，不再读取旧式 `xposeddescription` meta-data（`AndroidManifest.xml` 中两者均已保留指向同一字符串）。
2. **宿主系统升级后复查**：如平板升级 `OS3.0.x`，从设备提取新的 `/system_ext/priv-app/MiuiSystemUI/MiuiSystemUI.apk` 与 `/product/app/MIUISystemUIPlugin/MIUISystemUIPlugin.apk`，对照上表核对方法签名与字段名，或直接查看 `logcat -s HyperIslandPad` 是否出现 `WARN`/`ERROR` 挂钩失败。

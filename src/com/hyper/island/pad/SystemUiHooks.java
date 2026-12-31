package com.hyper.island.pad;

import android.animation.TimeInterpolator;
import android.content.Context;
import android.content.res.Resources;
import android.graphics.Rect;
import android.os.Bundle;
import android.util.Log;
import android.view.View;

import java.lang.reflect.Method;

import io.github.libxposed.api.XposedInterface;
import io.github.libxposed.api.XposedModule;

/**
 * Hooks inside com.android.systemui:
 *  1. Force-enable DynamicFeatureConfig.FEATURE_DYNAMIC_ISLAND on Pad (no manual setprop).
 *  2. Track status bar clock / date (mClockView / mPadClockView) layout & tablet notification card width.
 *  3. Prevent MiuiCollapsedStatusBarFragment from leaking mPadClockView back to alpha=1 while island is active.
 *  4. Replace IslandStretchAnimation with HyperOS 3.3 Pad behavior (hide date, shift notifications right).
 *  5. Hook ShadeExpansionStateManager.onPanelExpansionChanged to hide island immediately on shade pull-down.
 *  6. Prevent IslandMonitor from clipping notification icons when left-side Pad island is active.
 *  7. Intercept DynamicIslandPluginController.onPluginLoaded to install PluginHooks into MIUISystemUIPlugin.
 */
final class SystemUiHooks {

    private static final String TAG = PadIslandModule.TAG;

    private static final String CLS_SYS_PROPS = "android.os.SystemProperties";
    private static final String CLS_FEATURE_CFG =
            "com.android.systemui.statusbar.notification.DynamicFeatureConfig";
    private static final String CLS_STATUS_BAR_FRAG =
            "com.android.systemui.statusbar.phone.MiuiCollapsedStatusBarFragment";
    private static final String CLS_STRETCH_ANIM =
            "com.android.systemui.statusbar.phone.IslandStretchAnimation";
    private static final String CLS_ISLAND_MONITOR =
            "com.android.systemui.statusbar.IslandMonitor$RealContainerIslandMonitor";
    private static final String CLS_PLUGIN_CTRL =
            "com.android.systemui.statusbar.notification.DynamicIslandPluginController";
    private static final String CLS_NOTIF_EXPAND_CTRL =
            "com.android.systemui.shade.NotificationPanelExpandController";
    private static final String CLS_MEDIA_ISLAND_LAYOUT =
            "com.android.systemui.statusbar.notification.mediaisland.PlayerIslandConstraintLayout";
    private static final String CLS_ISLAND_CTRL =
            "com.android.systemui.statusbar.StatusBarIslandControllerImpl";
    private static final String CLS_BATTERY_METER =
            "com.android.systemui.statusbar.views.MiuiBatteryMeterView";
    private static final String CLS_STATUS_ICON_CONTAINER =
            "com.android.systemui.statusbar.views.MiuiStatusIconContainer";

    private SystemUiHooks() {}

    static void install(XposedModule module, ClassLoader sysUiCl) {
        PadIslandBridge.setSysUiClassLoader(sysUiCl);
        hookEnableIsland(module, sysUiCl);
        hookStatusBarClockTracker(module, sysUiCl);
        hookPadClockLeakGuard(module, sysUiCl);
        hookIslandStretchAnimation(module, sysUiCl);
        hookRightStatusBarNoChange(module, sysUiCl);
        hookShadeDragHide(module, sysUiCl);
        hookMediaIslandWidth(module, sysUiCl);
        hookIslandMonitor(module, sysUiCl);
        hookPluginLoaded(module, sysUiCl);
    }

    private static void hookEnableIsland(XposedModule module, ClassLoader sysUiCl) {
        try {
            Method getBool = ReflectUtil.findDeclaredMethod(
                    sysUiCl, CLS_SYS_PROPS, "getBoolean", String.class, boolean.class);
            module.hook(getBool).intercept(chain -> {
                String key = (String) chain.getArg(0);
                if ("feature.island.debug".equals(key)) {
                    return Boolean.TRUE;
                }
                return chain.proceed();
            });
            module.log(Log.INFO, TAG, "hooked SystemProperties.getBoolean(feature.island.debug)");
        } catch (Throwable t) {
            module.log(Log.ERROR, TAG, "hook SystemProperties.getBoolean failed", t);
        }

        // Fallback if DynamicFeatureConfig was already initialized before our hook ran
        try {
            Object cur = ReflectUtil.getStaticField(sysUiCl, CLS_FEATURE_CFG, "FEATURE_DYNAMIC_ISLAND");
            if (Boolean.FALSE.equals(cur)) {
                boolean ok = ReflectUtil.setStaticField(
                        sysUiCl, CLS_FEATURE_CFG, "FEATURE_DYNAMIC_ISLAND", Boolean.TRUE);
                module.log(Log.INFO, TAG, "forced DynamicFeatureConfig.FEATURE_DYNAMIC_ISLAND=true ok=" + ok);
            }
        } catch (Throwable t) {
            module.log(Log.WARN, TAG, "fallback DynamicFeatureConfig reflection skipped: " + t.getMessage());
        }
    }

    private static void hookStatusBarClockTracker(XposedModule module, ClassLoader sysUiCl) {
        try {
            Method onViewCreated = ReflectUtil.findDeclaredMethod(
                    sysUiCl, CLS_STATUS_BAR_FRAG, "onViewCreated", View.class, Bundle.class);
            module.hook(onViewCreated).intercept(chain -> {
                Object result = chain.proceed();
                try {
                    Object frag = chain.getThisObject();
                    View clockView = (View) ReflectUtil.getField(frag, "mClockView");
                    View padClockView = (View) ReflectUtil.getField(frag, "mPadClockView");
                    Object stretchAnim = ReflectUtil.getField(frag, "mStretchAnimation");
                    PadIslandBridge.registerStatusBarViews(padClockView, stretchAnim);

                    if (clockView != null) {
                        Runnable reportPos = () -> reportClockPosition(clockView, padClockView);
                        View.OnLayoutChangeListener listener =
                                (v, l, t, r, b, ol, ot, or_, ob) -> reportPos.run();
                        clockView.addOnLayoutChangeListener(listener);
                        if (padClockView != null) {
                            padClockView.addOnLayoutChangeListener(listener);
                        }
                        clockView.post(reportPos);
                    }
                } catch (Throwable t) {
                    module.log(Log.ERROR, TAG, "onViewCreated status bar tracker error", t);
                }
                return result;
            });
            module.log(Log.INFO, TAG, "hooked MiuiCollapsedStatusBarFragment.onViewCreated");
        } catch (Throwable t) {
            module.log(Log.ERROR, TAG, "hook MiuiCollapsedStatusBarFragment.onViewCreated failed", t);
        }

        try {
            Method onDestroyView = ReflectUtil.findDeclaredMethod(
                    sysUiCl, CLS_STATUS_BAR_FRAG, "onDestroyView");
            module.hook(onDestroyView).intercept(chain -> {
                PadIslandBridge.clearStatusBarViews();
                return chain.proceed();
            });
        } catch (Throwable t) {
            module.log(Log.WARN, TAG, "hook MiuiCollapsedStatusBarFragment.onDestroyView failed", t);
        }
    }

    private static void reportClockPosition(View clockView, View padClockView) {
        if (clockView == null || !clockView.isAttachedToWindow()) return;
        int w = clockView.getWidth();
        if (w <= 0) return;

        Context ctx = clockView.getContext();
        Resources res = ctx.getResources();
        String pkg = ctx.getPackageName();

        int[] loc = new int[2];
        clockView.getLocationOnScreen(loc);

        // Matches A16 MiuiCollapsedStatusBarFragment$$ExternalSyntheticLambda5:
        // gap = status_bar_clock_margin_new (3dp) + status_bar_padding_extra_start (2.5dp)
        int clockMargin = ReflectUtil.getDimenByName(
                res, pkg, "status_bar_clock_margin_new", ReflectUtil.dp(ctx, 3.0f));
        int extraStart = ReflectUtil.getDimenByName(
                res, pkg, "status_bar_padding_extra_start", ReflectUtil.dp(ctx, 2.5f));
        int gap = clockMargin + extraStart;

        int datePosX = ReflectUtil.isRtl(ctx) ? (loc[0] - gap) : (loc[0] + w + gap);
        int dateMarginTop = ReflectUtil.getDimenByName(res, pkg, "status_bar_padding_top", 0);
        int padClkW = padClockView != null ? padClockView.getWidth() : 0;

        // Exact A16 DynamicIslandController.updateIslandDimenData():
        // expandedIslandWidth = notification_panel_width - 2 * notification_side_paddings
        PadIslandBridge.setPadExpandedWidth(computePadExpandedWidth(ctx));

        PadIslandBridge.updateStatusBarDatePosition(datePosX, dateMarginTop, padClkW);
    }

    private static int computePadExpandedWidth(Context ctx) {
        if (ctx == null) return 0;
        Resources res = ctx.getResources();
        String pkg = ctx.getPackageName();
        int panelW = ReflectUtil.getDimenByName(res, pkg, "notification_panel_width", -1);
        int sidePad = ReflectUtil.getDimenByName(
                res, pkg, "notification_side_paddings", ReflectUtil.dp(ctx, 14.0f));
        int screenW = ReflectUtil.getScreenWidth(ctx);
        int expandedW;
        if (panelW > ReflectUtil.dp(ctx, 380.0f)) {
            expandedW = panelW - (sidePad * 2);
        } else {
            expandedW = ReflectUtil.dp(ctx, 476.0f);
        }
        if (screenW > 0) {
            expandedW = Math.min(expandedW, screenW - ReflectUtil.dp(ctx, 32.0f));
        }
        return expandedW;
    }

    /**
     * Prevents MiuiCollapsedStatusBarFragment from animating mPadClockView (date) back to alpha=1
     * when closing the notification shade while a left-side Pad island is active.
     */
    private static void hookPadClockLeakGuard(XposedModule module, ClassLoader sysUiCl) {
        try {
            Method startAnim = ReflectUtil.findDeclaredMethod(
                    sysUiCl, CLS_STATUS_BAR_FRAG, "startAnimation",
                    View.class, float.class, long.class, TimeInterpolator.class,
                    Runnable.class, boolean.class);
            module.hook(startAnim).intercept(chain -> {
                View target = (View) chain.getArg(0);
                float toAlpha = (Float) chain.getArg(1);
                View padClock = PadIslandBridge.getPadClockView();
                if (padClock != null && target == padClock && toAlpha > 0f
                        && PadIslandBridge.isLeftPadIslandActive()) {
                    PadIslandBridge.forceHidePadClockImmediate(padClock);
                    return null;
                }
                return chain.proceed();
            });
            module.log(Log.INFO, TAG, "hooked MiuiCollapsedStatusBarFragment.startAnimation");
        } catch (Throwable t) {
            module.log(Log.WARN, TAG, "hook MiuiCollapsedStatusBarFragment.startAnimation failed", t);
        }

        try {
            Method animShow = ReflectUtil.findDeclaredMethod(
                    sysUiCl, CLS_STATUS_BAR_FRAG, "animateShow",
                    View.class, boolean.class, boolean.class);
            module.hook(animShow).intercept(chain -> {
                View target = (View) chain.getArg(0);
                View padClock = PadIslandBridge.getPadClockView();
                if (padClock != null && target == padClock && PadIslandBridge.isLeftPadIslandActive()) {
                    PadIslandBridge.forceHidePadClockImmediate(padClock);
                    return null;
                }
                return chain.proceed();
            });
            module.log(Log.INFO, TAG, "hooked MiuiCollapsedStatusBarFragment.animateShow");
        } catch (Throwable t) {
            module.log(Log.WARN, TAG, "hook MiuiCollapsedStatusBarFragment.animateShow failed", t);
        }

        try {
            Method showClock = ReflectUtil.findDeclaredMethod(
                    sysUiCl, CLS_STATUS_BAR_FRAG, "showClock", boolean.class);
            module.hook(showClock).intercept(chain -> {
                Object ret = chain.proceed();
                if (PadIslandBridge.isLeftPadIslandActive()) {
                    View padClock = PadIslandBridge.getPadClockView();
                    if (padClock != null) {
                        PadIslandBridge.forceHidePadClockImmediate(padClock);
                        padClock.post(() -> {
                            if (PadIslandBridge.isLeftPadIslandActive()) {
                                PadIslandBridge.forceHidePadClockImmediate(padClock);
                            }
                        });
                    }
                }
                return ret;
            });
            module.log(Log.INFO, TAG, "hooked MiuiCollapsedStatusBarFragment.showClock");
        } catch (Throwable t) {
            module.log(Log.WARN, TAG, "hook MiuiCollapsedStatusBarFragment.showClock failed", t);
        }
    }

    /**
     * Prevents right-side status bar icons (battery percentage style, mobile/wifi icon layout,
     * and StatusBarIslandControllerImpl translationX) from changing when the left-side Pad island shows.
     * Matches A16 MiuiBatteryMeterView (!MiuiConfigs.IS_PAD guard) and tablet status bar behavior.
     */
    private static void hookRightStatusBarNoChange(XposedModule module, ClassLoader sysUiCl) {
        try {
            Class<?> batCls = ReflectUtil.loadClass(sysUiCl, CLS_BATTERY_METER);
            boolean hooked = false;
            for (Method m : batCls.getDeclaredMethods()) {
                if (m.getName().startsWith("updateIslandShowing") && m.getParameterCount() == 3) {
                    m.setAccessible(true);
                    module.hook(m).intercept(chain -> null);
                    module.log(Log.INFO, TAG, "hooked MiuiBatteryMeterView." + m.getName());
                    hooked = true;
                }
            }
            if (!hooked) {
                module.log(Log.WARN, TAG, "MiuiBatteryMeterView.updateIslandShowing* not found");
            }
        } catch (Throwable t) {
            module.log(Log.WARN, TAG, "hook MiuiBatteryMeterView failed", t);
        }

        try {
            Method getShowing = ReflectUtil.findDeclaredMethod(
                    sysUiCl, CLS_STATUS_ICON_CONTAINER, "getIslandShowing");
            module.hook(getShowing).intercept(chain -> Boolean.FALSE);
            module.log(Log.INFO, TAG, "hooked MiuiStatusIconContainer.getIslandShowing");
        } catch (Throwable t) {
            module.log(Log.WARN, TAG, "hook MiuiStatusIconContainer.getIslandShowing failed", t);
        }

        try {
            Method getTx = ReflectUtil.findDeclaredMethod(sysUiCl, CLS_ISLAND_CTRL, "getTranslationX");
            module.hook(getTx).intercept(chain -> 0);

            Method refreshTx = ReflectUtil.findDeclaredMethod(sysUiCl, CLS_ISLAND_CTRL, "refreshTranslation");
            module.hook(refreshTx).intercept(chain -> null);
            module.log(Log.INFO, TAG, "hooked StatusBarIslandControllerImpl translationX=0");
        } catch (Throwable t) {
            module.log(Log.WARN, TAG, "hook StatusBarIslandControllerImpl translationX failed", t);
        }
    }

    /**
     * Immediately hides the Pad island as soon as the user begins pulling down the notification shade
     * (expandHeight > expandThresh / 20), matching A16's exact notificationPanelSwipeToAppearance rule.
     */
    private static void hookShadeDragHide(XposedModule module, ClassLoader sysUiCl) {
        try {
            Method notifyHeight = ReflectUtil.findDeclaredMethod(
                    sysUiCl, CLS_NOTIF_EXPAND_CTRL, "notifyExpandHeightChanged",
                    float.class, float.class, boolean.class, boolean.class);
            module.hook(notifyHeight).intercept(chain -> {
                Object ret = chain.proceed();
                try {
                    float height = (Float) chain.getArg(0);
                    float thresh = (Float) chain.getArg(1);
                    if (!Float.isNaN(height) && !Float.isNaN(thresh)) {
                        boolean swiped = (thresh > 0f) ? (height > thresh / 20.0f) : (height > 0f);
                        PadIslandBridge.onNotifExpandHeightChanged(swiped);
                    }
                } catch (Throwable ignored) {
                }
                return ret;
            });
            module.log(Log.INFO, TAG, "hooked NotificationPanelExpandController.notifyExpandHeightChanged");
        } catch (Throwable t) {
            module.log(Log.WARN, TAG, "hook NotificationPanelExpandController.notifyExpandHeightChanged failed", t);
        }
    }

    /**
     * Widens PlayerIslandConstraintLayout (music expanded card) from hardcoded phone 364dp
     * to tablet notification_panel_width - 2 * notification_side_paddings (~476dp),
     * matching A16 PlayerIslandConstraintLayout.calSizeByDensity() IS_PAD branch.
     */
    private static void hookMediaIslandWidth(XposedModule module, ClassLoader sysUiCl) {
        try {
            Method onAttached = ReflectUtil.findDeclaredMethod(
                    sysUiCl, CLS_MEDIA_ISLAND_LAYOUT, "onAttachedToWindow");
            module.hook(onAttached).intercept(chain -> {
                Object ret = chain.proceed();
                try {
                    View v = (View) chain.getThisObject();
                    int padW = computePadExpandedWidth(v.getContext());
                    if (padW > 0) {
                        PadIslandBridge.setPadExpandedWidth(padW);
                        ReflectUtil.setField(v, "calWidth", padW);
                        v.requestLayout();
                    }
                } catch (Throwable ignored) {
                }
                return ret;
            });

            Method onMeasure = ReflectUtil.findDeclaredMethod(
                    sysUiCl, CLS_MEDIA_ISLAND_LAYOUT, "onMeasure", int.class, int.class);
            module.hook(onMeasure).intercept(chain -> {
                try {
                    View v = (View) chain.getThisObject();
                    int padW = computePadExpandedWidth(v.getContext());
                    if (padW > 0) {
                        ReflectUtil.setField(v, "calWidth", padW);
                    }
                } catch (Throwable ignored) {
                }
                return chain.proceed();
            });
            module.log(Log.INFO, TAG, "hooked PlayerIslandConstraintLayout Pad expanded width");
        } catch (Throwable t) {
            module.log(Log.WARN, TAG, "hook PlayerIslandConstraintLayout failed", t);
        }
    }

    private static void hookIslandStretchAnimation(XposedModule module, ClassLoader sysUiCl) {
        try {
            Method onStatusChanged = ReflectUtil.findDeclaredMethod(
                    sysUiCl, CLS_STRETCH_ANIM, "onIslandStatusChanged",
                    boolean.class, boolean.class, boolean.class);
            module.hook(onStatusChanged).intercept(chain -> {
                Object stretch = chain.getThisObject();
                boolean showing = (Boolean) chain.getArg(0);
                boolean byIslandTrigger = (Boolean) chain.getArg(1);
                boolean animate = (Boolean) chain.getArg(2);
                PadIslandBridge.applyPadStretch(stretch, showing, byIslandTrigger || animate);
                return null;
            });
            module.log(Log.INFO, TAG, "hooked IslandStretchAnimation.onIslandStatusChanged");
        } catch (Throwable t) {
            module.log(Log.ERROR, TAG, "hook IslandStretchAnimation.onIslandStatusChanged failed", t);
        }

        try {
            Method setTx = ReflectUtil.findDeclaredMethod(
                    sysUiCl, CLS_STRETCH_ANIM, "setTranslationX", float.class);
            module.hook(setTx).intercept(chain -> {
                Object stretch = chain.getThisObject();
                float tx = (Float) chain.getArg(0);
                PadIslandBridge.applyPadStretch(stretch, tx != 0f, false);
                return null;
            });
            module.log(Log.INFO, TAG, "hooked IslandStretchAnimation.setTranslationX");
        } catch (Throwable t) {
            module.log(Log.ERROR, TAG, "hook IslandStretchAnimation.setTranslationX failed", t);
        }
    }

    private static void hookIslandMonitor(XposedModule module, ClassLoader sysUiCl) {
        try {
            Method updateSize = ReflectUtil.findDeclaredMethod(
                    sysUiCl, CLS_ISLAND_MONITOR, "updateContainerSize",
                    boolean.class, boolean.class, Rect.class);
            module.hook(updateSize).intercept(chain -> {
                if (PadIslandBridge.isLeftPadIslandActive()) {
                    // Left-side Pad island is handled by shifting NotificationIconContainer right;
                    // prevent IslandMonitor from shrinking NotificationIconContainer width to 0.
                    return chain.proceed(new Object[]{Boolean.FALSE, Boolean.FALSE, new Rect()});
                }
                return chain.proceed();
            });
            module.log(Log.INFO, TAG, "hooked IslandMonitor$RealContainerIslandMonitor.updateContainerSize");
        } catch (Throwable t) {
            module.log(Log.WARN, TAG, "hook IslandMonitor.updateContainerSize failed", t);
        }
    }

    private static void hookPluginLoaded(XposedModule module, ClassLoader sysUiCl) {
        try {
            Method onPluginLoaded = ReflectUtil.findFirstMethodByName(
                    sysUiCl, CLS_PLUGIN_CTRL, "onPluginLoaded");
            module.hook(onPluginLoaded).intercept(new XposedInterface.Hooker() {
                @Override
                public Object intercept(XposedInterface.Chain chain) throws Throwable {
                    Object plugin = chain.getArg(0);
                    Context pluginCtx = chain.getArg(1) instanceof Context ? (Context) chain.getArg(1) : null;
                    if (plugin != null) {
                        ClassLoader pluginCl = plugin.getClass().getClassLoader();
                        if (pluginCl != null) {
                            PluginHooks.install(module, pluginCl, pluginCtx);
                        }
                    }
                    return chain.proceed();
                }
            });
            module.log(Log.INFO, TAG, "hooked DynamicIslandPluginController.onPluginLoaded");
        } catch (Throwable t) {
            module.log(Log.ERROR, TAG, "hook DynamicIslandPluginController.onPluginLoaded failed", t);
        }
    }
}

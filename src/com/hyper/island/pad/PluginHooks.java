package com.hyper.island.pad;

import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.res.Configuration;
import android.content.res.Resources;
import android.graphics.Bitmap;
import android.os.Bundle;
import android.os.SystemClock;
import android.service.notification.StatusBarNotification;
import android.util.Log;
import android.util.SparseArray;
import android.view.Display;
import android.view.DisplayCutout;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.LinearLayout;

import java.lang.ref.WeakReference;
import java.lang.reflect.Constructor;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;

import io.github.libxposed.api.XposedModule;

/**
 * Hooks inside MIUISystemUIPlugin (loaded dynamically into com.android.systemui).
 * Transforms HyperOS 3.0 (A15) phone-style centered island into HyperOS 3.3 Pad island experience
 * while reusing the existing phone layouts.
 */
final class PluginHooks {

    private static final String TAG = PadIslandModule.TAG;

    private static final String CLS_BASE_CONTENT =
            "miui.systemui.dynamicisland.window.content.DynamicIslandBaseContentView";
    private static final String CLS_CONTENT_VIEW =
            "miui.systemui.dynamicisland.window.content.DynamicIslandContentView";
    private static final String CLS_FAKE_VIEW =
            "miui.systemui.dynamicisland.window.content.DynamicIslandContentFakeView";
    private static final String CLS_TEMPLATE_BUILDER =
            "miui.systemui.dynamicisland.template.IslandTemplateBuilder";
    private static final String CLS_TEMPLATE_FACTORY =
            "miui.systemui.dynamicisland.template.IslandTemplateFactory";
    private static final String CLS_MODULE_ADAPTER =
            "miui.systemui.dynamicisland.module.IslandModuleViewHolderAdapter";
    private static final String CLS_ICON_VIEW_HOLDER =
            "miui.systemui.dynamicisland.module.IslandIconViewHolder";
    private static final String CLS_ICON_LOTTIE_CB =
            "miui.systemui.dynamicisland.module.IslandIconViewHolder$Companion$lottieValueCallback";
    private static final String CLS_ANIM_DELEGATE =
            "miui.systemui.dynamicisland.anim.DynamicIslandAnimationDelegate";
    private static final String CLS_SMALL_HANDLER =
            "miui.systemui.dynamicisland.event.handler.SmallIslandStateHandler";
    private static final String CLS_BIG_HANDLER =
            "miui.systemui.dynamicisland.event.handler.BigIslandStateHandler";
    private static final String CLS_EVENT_COORDINATOR =
            "miui.systemui.dynamicisland.event.DynamicIslandEventCoordinator";
    private static final String CLS_SWIPE_COORDINATOR =
            "miui.systemui.dynamicisland.event.SwipeEventCoordinator";
    private static final String CLS_WINDOW_STATE =
            "miui.systemui.dynamicisland.window.DynamicIslandWindowState";
    private static final String CLS_TOUCH_INTERACTOR =
            "miui.systemui.dynamicisland.touch.domain.interactor.DynamicIslandTouchInteractor";
    private static final String CLS_WINDOW_VIEW_CTRL =
            "miui.systemui.dynamicisland.window.DynamicIslandWindowViewController";
    private static final String CLS_WINDOW_VIEW =
            "miui.systemui.dynamicisland.window.DynamicIslandWindowView";
    private static final String CLS_BURN_IN_HELPER =
            "miui.systemui.dynamicisland.display.AvoidScreenBurnInHelper";
    private static final String CLS_CC_EXPAND_CTRL =
            "miui.systemui.controlcenter.windowview.ControlCenterExpandController";
    private static final String CLS_ANIM_CONFIG =
            "miuix.animation.base.AnimConfig";
    private static final String CLS_ANIM_STATE =
            "miuix.animation.controller.AnimState";
    private static final String CLS_FOLME_EASE =
            "miuix.animation.FolmeEase";
    private static final String CLS_FOLME_KT =
            "miui.systemui.animation.FolmeKt";
    private static final String CLS_COMMON_UTILS =
            "miui.systemui.util.CommonUtils";
    private static final String CLS_DEVICE_UTILS =
            "miui.systemui.util.DeviceUtils";
    private static final String CLS_FLOAT_PROP =
            "miuix.animation.property.FloatProperty";
    private static final String CLS_EASE_STYLE =
            "miuix.animation.utils.EaseManager$EaseStyle";
    private static final String CLS_ISLAND_DATA =
            "com.android.systemui.plugins.miui.dynamicisland.DynamicIslandData";
    private static final String CLS_ISLAND_UTILS =
            "miui.systemui.dynamicisland.DynamicIslandUtils";
    private static final String CLS_ISLAND_CONSTANTS =
            "miui.systemui.dynamicisland.DynamicIslandConstants";
    private static final String CLS_ANIM_UTILS =
            "miui.systemui.dynamicisland.window.DynamicIslandAnimUtils";
    private static final String CLS_ISLAND_TIMER_INFO =
            "miui.systemui.dynamicisland.model.TimerInfo";
    private static final String CLS_FOCUS_TIMER_INFO =
            "miui.systemui.notification.focus.model.TimerInfo";

    private static final int ANIM_MODE_NONE = 0;
    private static final int ANIM_MODE_FAST_HIDE = 1;
    private static final int ANIM_MODE_EXPAND_COLLAPSE = 2;
    private static final int ANIM_MODE_PAD_INIT_APPEAR = 3;
    private static final int ANIM_MODE_PAD_TEMP_APPEAR = 4;
    private static final int ANIM_MODE_OVERLAP_HIDE = 5;
    private static final int ANIM_MODE_PAD_SLIDE_OFF = 6;
    private static final int ANIM_MODE_PAD_SLIDE_IN = 7;
    private static final int ANIM_MODE_PAD_EXP_TO_HIDDEN = 8;
    private static final int ANIM_MODE_PAD_APP_RETURN = 9;

    private static final ThreadLocal<Integer> ANIM_OVERRIDE_MODE =
            ThreadLocal.withInitial(() -> ANIM_MODE_NONE);
    private static final ThreadLocal<Object> ANIM_OVERRIDE_DELEGATE = new ThreadLocal<>();
    private static final ThreadLocal<Long> ANIM_OVERRIDE_DELAY_MS =
            ThreadLocal.withInitial(() -> 0L);
    private static final ThreadLocal<Boolean> IN_DO_BIG_ISLAND_ANIM =
            ThreadLocal.withInitial(() -> Boolean.FALSE);
    private static volatile Object cachedPadChangeEase = null;
    private static volatile Object cachedFastOutSlowInEase = null;

    private static final Set<ClassLoader> HOOKED_LOADERS =
            Collections.newSetFromMap(new WeakHashMap<>());
    private static final Set<View> LAYOUT_SYNCED_BIG_VIEWS =
            Collections.newSetFromMap(new WeakHashMap<>());
    private static final WeakHashMap<View, Runnable> PENDING_STRETCH_REAPPLY =
            new WeakHashMap<>();
    private static volatile boolean resourcesHookInstalled = false;
    private static volatile Resources targetPluginResources = null;
    private static volatile String targetPluginPkg = null;
    private static volatile SparseArray<Float> padDimenOverridesDp = new SparseArray<>();
    private static final Map<Resources, Boolean> PLUGIN_RESOURCES_CACHE =
            Collections.synchronizedMap(new WeakHashMap<>());

    private PluginHooks() {}

    static synchronized void install(XposedModule module, ClassLoader pluginCl, Context pluginCtx) {
        if (pluginCtx != null && pluginCtx.getResources() != null) {
            setupPluginDimenOverrides(module, pluginCtx);
        }
        if (HOOKED_LOADERS.contains(pluginCl)) {
            return;
        }
        HOOKED_LOADERS.add(pluginCl);
        module.log(Log.INFO, TAG, "Installing PluginHooks into " + pluginCl);

        enableTabletLottie(module, pluginCl);
        hookMusicWavePalette(module, pluginCl);
        hookTemplateBuilderAndModules(module, pluginCl);
        hookBaseContentView(module, pluginCl);
        hookContentAndFakeViews(module, pluginCl);
        hookWindowViewAndExpandedWidth(module, pluginCl);
        hookControlCenterHide(module, pluginCl);
        hookImmersiveFlickerGuard(module, pluginCl);
        hookAnimationDelegate(module, pluginCl);
        hookDisableBurnInShift(module, pluginCl);
        hookStateAndInteraction(module, pluginCl);
        hookConfigChanged(module, pluginCl);
    }

    /**
     * Overrides runtime-queried plugin dimens (for ViewHolder text/icon math) scoped strictly
     * to the MIUISystemUIPlugin Resources (including configuration-wrapped Resources instances).
     * Uses an immutable volatile SparseArray snapshot to eliminate concurrent read/write races.
     */
    private static void setupPluginDimenOverrides(XposedModule module, Context pluginCtx) {
        SparseArray<Float> overrides = new SparseArray<>(12);
        try {
            Resources res = pluginCtx.getResources();
            String pkg = pluginCtx.getPackageName();

            putDimenOverride(overrides, res, pkg, "big_island_min_width", PadLayoutScaler.PAD_MIN_WIDTH_DP);
            putDimenOverride(overrides, res, pkg, "island_fixed_width", 28.0f);
            putDimenOverride(overrides, res, pkg, "island_title_height", 16.0f);
            putDimenOverride(overrides, res, pkg, "island_title_size", 12.0f);
            putDimenOverride(overrides, res, pkg, "island_app_icon_size", 16.0f);
            putDimenOverride(overrides, res, pkg, "island_big_icon_size", 18.0f);
            putDimenOverride(overrides, res, pkg, "island_fix_icon_size", 16.0f);
            putDimenOverride(overrides, res, pkg, "island_flash_icon_size", 26.0f);
            putDimenOverride(overrides, res, pkg, "island_icon_margin", 1.0f);
            putDimenOverride(overrides, res, pkg, "progress_size", 18.0f);
            putDimenOverride(overrides, res, pkg, "text_padding", 2.0f);
            putDimenOverride(overrides, res, pkg, "island_mini_y", PadLayoutScaler.PAD_MINI_Y_DP);

            targetPluginPkg = pkg;
            targetPluginResources = res;
            PLUGIN_RESOURCES_CACHE.clear();
            PLUGIN_RESOURCES_CACHE.put(res, Boolean.TRUE);
            padDimenOverridesDp = overrides;
        } catch (Throwable t) {
            module.log(Log.ERROR, TAG, "setupPluginDimenOverrides populate failed", t);
            return;
        }

        if (resourcesHookInstalled) return;
        resourcesHookInstalled = true;

        try {
            Method getDimenPx = Resources.class.getDeclaredMethod("getDimensionPixelSize", int.class);
            ReflectUtil.hookProtective(module, getDimenPx, chain -> {
                try {
                    SparseArray<Float> map = padDimenOverridesDp;
                    int id = (Integer) chain.getArg(0);
                    Float dpVal = map.get(id);
                    if (dpVal != null) {
                        Object self = chain.getThisObject();
                        if (self instanceof Resources && isPluginResources((Resources) self, id)) {
                            Resources r = (Resources) self;
                            float px = dpVal * r.getDisplayMetrics().density;
                            int resPx = (int) (px >= 0 ? px + 0.5f : px - 0.5f);
                            return resPx != 0 ? resPx : (dpVal == 0f ? 0 : 1);
                        }
                    }
                } catch (Throwable ignored) {
                }
                return chain.proceed();
            });

            Method getDimen = Resources.class.getDeclaredMethod("getDimension", int.class);
            ReflectUtil.hookProtective(module, getDimen, chain -> {
                try {
                    SparseArray<Float> map = padDimenOverridesDp;
                    int id = (Integer) chain.getArg(0);
                    Float dpVal = map.get(id);
                    if (dpVal != null) {
                        Object self = chain.getThisObject();
                        if (self instanceof Resources && isPluginResources((Resources) self, id)) {
                            Resources r = (Resources) self;
                            return dpVal * r.getDisplayMetrics().density;
                        }
                    }
                } catch (Throwable ignored) {
                }
                return chain.proceed();
            });
            module.log(Log.INFO, TAG, "hooked plugin Resources dimen overrides (" + overrides.size() + " entries)");
        } catch (Throwable t) {
            module.log(Log.ERROR, TAG, "hook Resources dimens failed", t);
        }
    }

    private static boolean isPluginResources(Resources res, int resId) {
        if (res == null) return false;
        if (res == targetPluginResources) return true;
        Boolean cached = PLUGIN_RESOURCES_CACHE.get(res);
        if (cached != null) return cached;
        String pkg = targetPluginPkg;
        if (pkg == null) return false;
        boolean match = false;
        try {
            match = pkg.equals(res.getResourcePackageName(resId));
        } catch (Throwable ignored) {
        }
        PLUGIN_RESOURCES_CACHE.put(res, match);
        return match;
    }

    private static void putDimenOverride(SparseArray<Float> target, Resources res, String pkg,
                                         String name, float dpVal) {
        int id = res.getIdentifier(name, "dimen", pkg);
        if (id != 0) {
            target.put(id, dpVal);
        }
    }

    private static Object invokeSafe(Method method, Object receiver, Object... args) {
        if (method == null) return null;
        try {
            return method.invoke(receiver, args);
        } catch (InvocationTargetException e) {
            Throwable cause = e.getTargetException();
            Log.w(TAG, "Reflective call " + method.getName() + " failed: "
                    + (cause != null ? cause.getMessage() : e.getMessage()));
            return null;
        } catch (Throwable t) {
            Log.w(TAG, "Reflective call " + method.getName() + " failed: " + t.getMessage());
            return null;
        }
    }

    private static void hookTemplateBuilderAndModules(XposedModule module, ClassLoader pluginCl) {
        // 1) IslandTemplateBuilder.<init>: convert phone big_container to Pad wrap_content + weight=0
        try {
            Constructor<?> ctor = ReflectUtil.findFirstConstructor(pluginCl, CLS_TEMPLATE_BUILDER, 6);
            ReflectUtil.hookProtective(module, ctor, chain -> {
                Object ret = chain.proceed();
                try {
                    boolean bigIsland = Boolean.TRUE.equals(chain.getArg(2));
                    boolean isFake = Boolean.TRUE.equals(chain.getArg(3));
                    if (bigIsland) {
                        Object layoutObj = ReflectUtil.getField(chain.getThisObject(), "islandLayout");
                        if (layoutObj instanceof View) {
                            PadLayoutScaler.adaptBigContainer((View) layoutObj, isFake);
                        }
                    }
                } catch (Throwable t) {
                    module.log(Log.ERROR, TAG, "IslandTemplateBuilder adapt error", t);
                }
                return ret;
            });
            module.log(Log.INFO, TAG, "hooked IslandTemplateBuilder.<init>");
        } catch (Throwable t) {
            module.log(Log.ERROR, TAG, "hook IslandTemplateBuilder.<init> failed", t);
        }

        // 2) IslandModuleViewHolderAdapter.createModuleViewHolder: rescale phone module views to Pad sizes
        try {
            Method createVh = ReflectUtil.findFirstMethodByName(
                    pluginCl, CLS_MODULE_ADAPTER, "createModuleViewHolder", 3);
            ReflectUtil.hookProtective(module, createVh, chain -> {
                Object ret = chain.proceed();
                try {
                    Object arg2 = chain.getArg(2);
                    if (arg2 instanceof ViewGroup && !PadLayoutScaler.isSmallContainer((ViewGroup) arg2)) {
                        PadLayoutScaler.scaleModuleViewTree((ViewGroup) arg2);
                    }
                } catch (Throwable t) {
                    module.log(Log.ERROR, TAG, "createModuleViewHolder scale error", t);
                }
                return ret;
            });
            module.log(Log.INFO, TAG, "hooked IslandModuleViewHolderAdapter.createModuleViewHolder");
        } catch (Throwable t) {
            module.log(Log.ERROR, TAG, "hook IslandModuleViewHolderAdapter failed", t);
        }

        // 3) IslandTemplateFactory.updateCutoutWidth(DynamicIslandData, int, boolean):
        //    replace phone 30dp camera cutout gap with Pad computed margin width (6dp or minWidth filler)
        try {
            Class<?> dataCls = ReflectUtil.loadClass(pluginCl, CLS_ISLAND_DATA);
            Method updateCutout = ReflectUtil.findDeclaredMethod(
                    pluginCl, CLS_TEMPLATE_FACTORY, "updateCutoutWidth",
                    dataCls, int.class, boolean.class);
            ReflectUtil.hookProtective(module, updateCutout, chain -> {
                try {
                    Object data = chain.getArg(0);
                    if (PadIslandBridge.isPadNoPropOnce(data)) {
                        PadIslandBridge.PadViewState st = PadIslandBridge.findStateByData(data);
                        if (st != null && st.padMarginWidth >= 0 && st.padIslandWidth > 0) {
                            return chain.proceed(new Object[]{data, st.padMarginWidth, chain.getArg(2)});
                        }
                    }
                } catch (Throwable ignored) {
                }
                return chain.proceed();
            });
            module.log(Log.INFO, TAG, "hooked IslandTemplateFactory.updateCutoutWidth");
        } catch (Throwable t) {
            module.log(Log.ERROR, TAG, "hook IslandTemplateFactory.updateCutoutWidth failed", t);
        }

        // 4) IslandTemplateBuilder.updateCutoutWidth(int): ensure cutout view requests layout after width change
        try {
            Method builderCutout = ReflectUtil.findDeclaredMethod(
                    pluginCl, CLS_TEMPLATE_BUILDER, "updateCutoutWidth", int.class);
            ReflectUtil.hookProtective(module, builderCutout, chain -> {
                Object ret = chain.proceed();
                try {
                    Object cutout = ReflectUtil.getField(chain.getThisObject(), "cutout");
                    if (cutout instanceof View) {
                        ((View) cutout).requestLayout();
                    }
                } catch (Throwable ignored) {
                }
                return ret;
            });
            module.log(Log.INFO, TAG, "hooked IslandTemplateBuilder.updateCutoutWidth");
        } catch (Throwable t) {
            module.log(Log.WARN, TAG, "hook IslandTemplateBuilder.updateCutoutWidth failed", t);
        }

        // 5) TimerInfo.getTimerSystemCurrent() null fallback (both island capsule & focus expanded card):
        //    HyperOS 4 apps (e.g. com.miui.screenrecorder 4.16.3.9.1) omit "timerSystemCurrent" in
        //    timerInfo JSON; on HyperOS 3.0/3.3, IslandSameWidthDigitViewHolder.bind hides the
        //    chronometer (View.GONE) when timerSystemCurrent == null. Fall back to
        //    System.currentTimeMillis() whenever timerWhen != null (elapsedRealtime + timerWhen - now
        //    is constant across calls and equals exact recording start time in elapsedRealtime).
        for (String timerCls : new String[]{CLS_ISLAND_TIMER_INFO, CLS_FOCUS_TIMER_INFO}) {
            try {
                Method getSysCur = ReflectUtil.findDeclaredMethod(
                        pluginCl, timerCls, "getTimerSystemCurrent");
                ReflectUtil.hookProtective(module, getSysCur, chain -> {
                    Object ret = chain.proceed();
                    try {
                        if (ret == null) {
                            Object timerWhen = ReflectUtil.getField(chain.getThisObject(), "timerWhen");
                            if (timerWhen != null) {
                                return System.currentTimeMillis();
                            }
                        }
                    } catch (Throwable ignored) {
                    }
                    return ret;
                });
                module.log(Log.INFO, TAG, "hooked " + timerCls + ".getTimerSystemCurrent fallback");
            } catch (Throwable t) {
                module.log(Log.WARN, TAG, "hook " + timerCls + ".getTimerSystemCurrent failed", t);
            }
        }
    }

    private static void hookBaseContentView(XposedModule module, ClassLoader pluginCl) {
        // 1) calculateBigIslandWidth(View, View): exact A16 DynamicIslandContentViewPadHelper 3-rule width
        try {
            Method calcWidth = ReflectUtil.findDeclaredMethod(
                    pluginCl, CLS_BASE_CONTENT, "calculateBigIslandWidth", View.class, View.class);
            ReflectUtil.hookProtective(module, calcWidth, chain -> {
                try {
                    View self = (View) chain.getThisObject();
                    Object data = ReflectUtil.getField(self, "currentIslandData");
                    if (PadIslandBridge.isPadNoPropOnce(data)) {
                        calculatePadBigIslandWidth(self, (View) chain.getArg(0), (View) chain.getArg(1));
                        return null;
                    }
                } catch (Throwable t) {
                    module.log(Log.WARN, TAG, "calculatePadBigIslandWidth fallback", t);
                }
                return chain.proceed();
            });
            module.log(Log.INFO, TAG, "hooked DynamicIslandBaseContentView.calculateBigIslandWidth");
        } catch (Throwable t) {
            module.log(Log.ERROR, TAG, "hook calculateBigIslandWidth failed", t);
        }

        // 2) calculateBigIslandY(): exact A16 Pad height & vertical positioning (portrait + landscape)
        try {
            Method calcY = ReflectUtil.findDeclaredMethod(
                    pluginCl, CLS_BASE_CONTENT, "calculateBigIslandY");
            ReflectUtil.hookProtective(module, calcY, chain -> {
                Object ret = chain.proceed();
                try {
                    applyPadBigIslandY((View) chain.getThisObject());
                } catch (Throwable t) {
                    module.log(Log.ERROR, TAG, "applyPadBigIslandY error", t);
                }
                return ret;
            });
            module.log(Log.INFO, TAG, "hooked DynamicIslandBaseContentView.calculateBigIslandY");
        } catch (Throwable t) {
            module.log(Log.ERROR, TAG, "hook calculateBigIslandY failed", t);
        }

        // 3) getCurrentBigIslandX(Boolean): return left-side datePosX for Pad persistent islands
        try {
            Method getCurX = ReflectUtil.findDeclaredMethod(
                    pluginCl, CLS_BASE_CONTENT, "getCurrentBigIslandX", Boolean.class);
            ReflectUtil.hookProtective(module, getCurX, chain -> {
                try {
                    Object self = chain.getThisObject();
                    if (PadIslandBridge.isContentViewPadNoPropOnce(self)) {
                        PadIslandBridge.PadViewState st = PadIslandBridge.getState(self);
                        if (st != null && st.padIslandWidth > 0) {
                            int bigX = ReflectUtil.getIntField(self, "bigIslandX", 0);
                            return bigX + st.padTransX;
                        }
                    }
                } catch (Throwable ignored) {
                }
                return chain.proceed();
            });
            module.log(Log.INFO, TAG, "hooked DynamicIslandBaseContentView.getCurrentBigIslandX");
        } catch (Throwable t) {
            module.log(Log.ERROR, TAG, "hook getCurrentBigIslandX failed", t);
        }

        // 4) doBigIslandAnim(...):
        //    - Keep area_cutout synced and strip A15's hardcoded cubicOut(300L) so areaLeft/areaRight/
        //      bigContainer animate with Folme's default spring (matching A16/OS4 and syncing 1:1 with
        //      DynamicIslandAnimationDelegate.bigIslandChangedAnimation).
        //    - Deduplicate A15's redundant triple updateBigIslandLayout() bursts per update
        //      (calculateBigIslandWidth -> bigIslandChangedAnimation -> bigIslandChangedAnimation$1.onBegin).
        //    - Never launch a competing Folme on bigIslandView.TRANSLATION_X and never snap to target
        //      st.padTransX ahead of the width animation (eliminates Frame-0 sideways jump); instead keep
        //      bigIslandView edge-anchored via bigIslandScheduleUpdate + OnLayoutChangeListener.
        try {
            Class<?> contentViewCls = ReflectUtil.loadClass(pluginCl, CLS_CONTENT_VIEW);
            Method doAnim = ReflectUtil.findDeclaredMethod(
                    pluginCl, CLS_BASE_CONTENT, "doBigIslandAnim",
                    int.class, int.class, int.class, float.class,
                    FrameLayout.class, FrameLayout.class, LinearLayout.class,
                    FrameLayout.class, contentViewCls, boolean.class);
            ReflectUtil.hookProtective(module, doAnim, chain -> {
                Object[] customArgs = null;
                boolean enteredDoAnim = false;
                boolean prevInDoAnim = false;
                try {
                    Object self = chain.getThisObject();
                    Object realView = chain.getArg(8);
                    Object target = realView != null ? realView : self;
                    if (PadIslandBridge.isContentViewPadNoPropOnce(target)) {
                        PadIslandBridge.PadViewState st = PadIslandBridge.getState(target);
                        if (st != null && st.padIslandWidth > 0) {
                            Object data = ReflectUtil.getField(target, "currentIslandData");
                            PadIslandBridge.registerStateKey(st, data);
                            int reqLeft = (Integer) chain.getArg(0);
                            int reqRight = (Integer) chain.getArg(1);
                            int reqTotal = (Integer) chain.getArg(2);
                            View bigContainer = chain.getArg(6) instanceof View ? (View) chain.getArg(6) : null;
                            boolean isFake = Boolean.TRUE.equals(chain.getArg(9));

                            if (isDuplicateBigIslandAnim(st, target, data, bigContainer,
                                    reqLeft, reqRight, reqTotal, isFake)) {
                                return null;
                            }

                            // Keep area_cutout / fake_area_cutout strictly synced to padMarginWidth
                            applyCutoutWidthDirect(bigContainer, isFake, st.padMarginWidth);

                            Object[] args = chain.getArgs().toArray();
                            args[3] = (float) st.padTransX;
                            if (!isFake) {
                                View bigIslandView = args[7] instanceof View ? (View) args[7] : null;
                                args[7] = null; // prevent competing Folme(bigIslandView).to(TRANSLATION_X)
                                if (bigIslandView != null) {
                                    ensureBigIslandLayoutSync(bigIslandView, target);
                                    if (ANIM_OVERRIDE_MODE.get() == ANIM_MODE_NONE
                                            && !isExpandedState(target)) {
                                        cancelViewFolme(pluginCl, bigIslandView);
                                        Object delegate = ReflectUtil.getField(target, "animatorDelegate");
                                        if (!syncViewTranslationToClipCenter(delegate, true)
                                                && !isAnimatorRunning(target)) {
                                            bigIslandView.setTranslationX((float) st.padTransX);
                                        }
                                    }
                                }
                            }
                            customArgs = args;
                            prevInDoAnim = Boolean.TRUE.equals(IN_DO_BIG_ISLAND_ANIM.get());
                            IN_DO_BIG_ISLAND_ANIM.set(Boolean.TRUE);
                            enteredDoAnim = true;
                        }
                    }
                } catch (Throwable t) {
                    module.log(Log.WARN, TAG, "doBigIslandAnim prep fallback", t);
                    customArgs = null;
                }
                if (enteredDoAnim) {
                    try {
                        return chain.proceed(customArgs);
                    } finally {
                        IN_DO_BIG_ISLAND_ANIM.set(prevInDoAnim);
                    }
                }
                return chain.proceed();
            });
            module.log(Log.INFO, TAG, "hooked DynamicIslandBaseContentView.doBigIslandAnim");
        } catch (Throwable t) {
            module.log(Log.ERROR, TAG, "hook doBigIslandAnim failed", t);
        }

        // 5) hasSmallIsland(): always false on Tablet (matches A16 L1373)
        try {
            Method hasSmall = ReflectUtil.findDeclaredMethod(
                    pluginCl, CLS_BASE_CONTENT, "hasSmallIsland");
            ReflectUtil.hookProtective(module, hasSmall, chain -> Boolean.FALSE);
            module.log(Log.INFO, TAG, "hooked DynamicIslandBaseContentView.hasSmallIsland");
        } catch (Throwable t) {
            module.log(Log.ERROR, TAG, "hook hasSmallIsland failed", t);
        }

        // 6) updateExpandedSize(int, int, DynamicIslandData): uniform tablet expanded width
        //    matching A16 notification_panel_width - 2 * notification_side_paddings (~476dp),
        //    and resync miniBar vertical position when an expanded card changes height
        //    (A15 omits A16's dispatchUpdateEvent -> updateMiniBarTranslation call).
        try {
            Class<?> dataCls = ReflectUtil.loadClass(pluginCl, CLS_ISLAND_DATA);
            Method updateExpSize = ReflectUtil.findDeclaredMethod(
                    pluginCl, CLS_BASE_CONTENT, "updateExpandedSize",
                    int.class, int.class, dataCls);
            ReflectUtil.hookProtective(module, updateExpSize, chain -> {
                View self = null;
                Object[] customArgs = null;
                try {
                    self = (View) chain.getThisObject();
                    int padExpW = PadIslandBridge.getPadExpandedWidth(self.getContext());
                    if (padExpW > 0) {
                        ReflectUtil.setField(self, "expandedViewMaxWidth", padExpW);
                        Object[] args = chain.getArgs().toArray();
                        args[0] = padExpW;
                        customArgs = args;
                    }
                } catch (Throwable ignored) {
                }
                Object ret = customArgs != null ? chain.proceed(customArgs) : chain.proceed();
                try {
                    if (self != null) {
                        syncMiniBarAfterExpandedSizeUpdate(self);
                    }
                } catch (Throwable ignored) {
                }
                return ret;
            });
            module.log(Log.INFO, TAG, "hooked DynamicIslandBaseContentView.updateExpandedSize");
        } catch (Throwable t) {
            module.log(Log.WARN, TAG, "hook updateExpandedSize failed", t);
        }

        // 7) updateDarkLightMode: Pad translucent blur pill background on BigIsland/Deleted/Hidden
        try {
            Method updateDarkLight = ReflectUtil.findFirstMethodByName(
                    pluginCl, CLS_BASE_CONTENT, "updateDarkLightMode", 3);
            ReflectUtil.hookProtective(module, updateDarkLight, chain -> {
                Object self = chain.getThisObject();
                boolean usePadPillBg = false;
                Object[] customArgs = null;
                try {
                    Object state = chain.getArg(0);
                    boolean isPadNoOnce = PadIslandBridge.isContentViewPadNoPropOnce(self);
                    boolean isBigOrHidden = isBigOrDeletedOrHidden(state);
                    usePadPillBg = isPadNoOnce && isBigOrHidden;
                    if (usePadPillBg) {
                        Object[] args = chain.getArgs().toArray();
                        args[2] = Boolean.TRUE; // use dynamic_island_background_island on backgroundView
                        if (args.length > 3 && PadIslandBridge.isContentViewTempHidden(self)) {
                            // Do not animate backgroundView drawable alpha back to 1.0 while temp-hidden
                            args[3] = Boolean.TRUE;
                        }
                        customArgs = args;
                    }
                } catch (Throwable ignored) {
                }
                Object ret = customArgs != null ? chain.proceed(customArgs) : chain.proceed();
                try {
                    Object containerObj = ReflectUtil.getField(self, "container");
                    if (!(containerObj instanceof View)) {
                        containerObj = ReflectUtil.getField(self, "fakeContainer");
                    }
                    if (containerObj instanceof View) {
                        PadLayoutScaler.applyPadContainerBackground(pluginCl, (View) containerObj, usePadPillBg);
                    }
                } catch (Throwable t) {
                    module.log(Log.WARN, TAG, "applyPadContainerBackground error", t);
                }
                return ret;
            });
            module.log(Log.INFO, TAG, "hooked DynamicIslandBaseContentView.updateDarkLightMode");
        } catch (Throwable t) {
            module.log(Log.ERROR, TAG, "hook updateDarkLightMode failed", t);
        }

        // 8) updateMedianLuma: don't clobber Pad pill background with opaque dark drawable
        try {
            Method updateLuma = ReflectUtil.findDeclaredMethod(
                    pluginCl, CLS_BASE_CONTENT, "updateMedianLuma", float.class);
            ReflectUtil.hookProtective(module, updateLuma, chain -> {
                try {
                    Object self = chain.getThisObject();
                    if (PadIslandBridge.isContentViewPadNoPropOnce(self) && !isExpandedState(self)) {
                        return null;
                    }
                } catch (Throwable ignored) {
                }
                return chain.proceed();
            });
            module.log(Log.INFO, TAG, "hooked DynamicIslandBaseContentView.updateMedianLuma");
        } catch (Throwable t) {
            module.log(Log.WARN, TAG, "hook updateMedianLuma failed", t);
        }

        // 9) updateShadow: skip drop shadow on flat Pad status-bar pill; use Pad shadow (10dp/30dp) on expanded
        try {
            Class<?> baseCls = ReflectUtil.loadClass(pluginCl, CLS_BASE_CONTENT);
            Method updateShadow = ReflectUtil.findDeclaredMethod(
                    pluginCl, CLS_BASE_CONTENT, "updateShadow", baseCls, int.class);
            ReflectUtil.hookProtective(module, updateShadow, chain -> {
                try {
                    Object self = chain.getThisObject();
                    if (PadIslandBridge.isContentViewPadNoPropOnce(self)) {
                        if (!isExpandedState(self)) {
                            return null;
                        }
                        View target = chain.getArg(0) instanceof View ? (View) chain.getArg(0) : null;
                        int color = (Integer) chain.getArg(1);
                        if (target != null) {
                            Class<?> shadowCls = ReflectUtil.loadClass(pluginCl, "miuix.core.util.MiShadowUtils");
                            Method setMiShadow = shadowCls.getDeclaredMethod(
                                    "setMiShadow", View.class, int.class, float.class, float.class,
                                    float.class, float.class, boolean.class);
                            Context ctx = target.getContext();
                            setMiShadow.invoke(null, target, color, 0.0f,
                                    ReflectUtil.dpFloat(ctx, PadLayoutScaler.PAD_SHADOW_Y_DP),
                                    ReflectUtil.dpFloat(ctx, PadLayoutScaler.PAD_SHADOW_RADIUS_DP),
                                    1.0f, true);
                            return null;
                        }
                    }
                } catch (Throwable ignored) {
                }
                return chain.proceed();
            });
            module.log(Log.INFO, TAG, "hooked DynamicIslandBaseContentView.updateShadow");
        } catch (Throwable t) {
            module.log(Log.WARN, TAG, "hook updateShadow failed", t);
        }

        // 10) canExpandedViewSlide(DynamicIslandContentView): unlock bottom mini-window drag bar
        //     for media cards (extras has "miui.pending.intent" without "miui.sbn").
        //     A15 hardcoded `if (pendingIntent != null) return false;`, whereas A15 SystemUI
        //     DynamicIslandController.onDynamicPluginCallback("onDynamicPluginCallback_openFreeform")
        //     already launches freeform via "miui.pending.intent". Mirror A16's media freeform checks.
        try {
            Class<?> contentViewCls = ReflectUtil.loadClass(pluginCl, CLS_CONTENT_VIEW);
            Method canSlide = ReflectUtil.findDeclaredMethod(
                    pluginCl, CLS_BASE_CONTENT, "canExpandedViewSlide", contentViewCls);
            ReflectUtil.hookProtective(module, canSlide, chain -> {
                try {
                    View self = (View) chain.getThisObject();
                    Object contentView = chain.getArg(0);
                    if (isMediaCardPendingIntentIsland(self, contentView)) {
                        return canMediaExpandedViewSlide(pluginCl, self, contentView);
                    }
                } catch (Throwable ignored) {
                }
                return chain.proceed();
            });
            module.log(Log.INFO, TAG, "hooked DynamicIslandBaseContentView.canExpandedViewSlide (media mini-window bar)");
        } catch (Throwable t) {
            module.log(Log.WARN, TAG, "hook canExpandedViewSlide failed", t);
        }
    }

    private static boolean isMediaCardPendingIntentIsland(View self, Object contentView) {
        if (self == null || contentView == null) return false;
        try {
            Object realData = ReflectUtil.getField(contentView, "currentIslandData");
            Object realExtrasObj = realData != null ? ReflectUtil.invoke(realData, "getExtras") : null;
            if (!(realExtrasObj instanceof Bundle)) return false;
            Bundle realExtras = (Bundle) realExtrasObj;
            PendingIntent pendingIntent = realExtras.getParcelable("miui.pending.intent", PendingIntent.class);
            if (pendingIntent == null) return false;

            Object selfData = ReflectUtil.getField(self, "currentIslandData");
            Object selfExtrasObj = selfData != null ? ReflectUtil.invoke(selfData, "getExtras") : null;
            Bundle selfExtras = selfExtrasObj instanceof Bundle ? (Bundle) selfExtrasObj : realExtras;
            StatusBarNotification sbn = selfExtras != null
                    ? selfExtras.getParcelable("miui.sbn", StatusBarNotification.class) : null;
            return sbn == null;
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static boolean canMediaExpandedViewSlide(ClassLoader pluginCl, View self, Object contentView) {
        try {
            Object state = ReflectUtil.getField(contentView, "state");
            if (!isExactExpandedState(state)) {
                return false;
            }
            Object coord = ReflectUtil.getField(self, "dynamicIslandEventCoordinator");
            if (coord != null && Boolean.TRUE.equals(ReflectUtil.invoke(coord, "getKeyguardShowing"))) {
                return false;
            }
            Object ws = getCoordinatorWindowState(coord);
            if (ws != null) {
                Object ccFlow = ReflectUtil.invoke(ws, "getControlCenterExpanded");
                if (ccFlow != null && Boolean.TRUE.equals(ReflectUtil.invoke(ccFlow, "getValue"))) {
                    return false;
                }
                Object pinFlow = ReflectUtil.invoke(ws, "getScreenPinning");
                if (pinFlow != null && Boolean.TRUE.equals(ReflectUtil.invoke(pinFlow, "getValue"))) {
                    return false;
                }
            }

            Object realData = ReflectUtil.getField(contentView, "currentIslandData");
            Bundle realExtras = realData != null ? (Bundle) ReflectUtil.invoke(realData, "getExtras") : null;
            if (realExtras == null) return false;

            PendingIntent pendingIntent = realExtras.getParcelable("miui.pending.intent", PendingIntent.class);
            if (pendingIntent == null || !pendingIntent.isActivity()) {
                return false;
            }

            String pkg = realExtras.getString("miui.pkg.name");
            Object selfData = ReflectUtil.getField(self, "currentIslandData");
            Bundle selfExtras = selfData != null ? (Bundle) ReflectUtil.invoke(selfData, "getExtras") : null;
            Bundle userExtras = selfExtras != null ? selfExtras : realExtras;
            Integer userId = userExtras.containsKey("miui.user.id") ? userExtras.getInt("miui.user.id") : null;

            Context ctx = self.getContext();
            Object islandUtils = ReflectUtil.getStaticField(pluginCl, CLS_ISLAND_UTILS, "INSTANCE");
            Object intentObj = ReflectUtil.invoke(pendingIntent, "getIntent");
            if (intentObj instanceof Intent && islandUtils != null) {
                Method isExist = ReflectUtil.findMethodInHierarchy(
                        islandUtils.getClass(), "isIntentActivityExist",
                        Context.class, Intent.class, String.class);
                if (isExist != null) {
                    Object resolved = isExist.invoke(islandUtils, ctx, intentObj, pkg);
                    if (resolved instanceof String) {
                        pkg = (String) resolved;
                    }
                }
            }
            if (pkg == null || pkg.isEmpty()) {
                return false;
            }

            Object unsupported = ReflectUtil.getField(self, "unsupportedExpandedViewSlidePackages");
            if (unsupported instanceof Collection && ((Collection<?>) unsupported).contains(pkg)) {
                return false;
            }

            try {
                Method isTiny = ReflectUtil.findDeclaredMethod(
                        pluginCl, CLS_COMMON_UTILS, "isTinyScreen", Context.class);
                if (Boolean.TRUE.equals(isTiny.invoke(null, ctx))) {
                    return false;
                }
            } catch (Throwable ignored) {
            }

            if (coord != null) {
                Object lastFullPkg = ReflectUtil.invoke(coord, "getLastFullScreenActivityPkg");
                if (pkg.equals(lastFullPkg)) {
                    return false;
                }
            }

            Object animUtils = ReflectUtil.getStaticField(pluginCl, CLS_ANIM_UTILS, "INSTANCE");
            if (animUtils != null && !Boolean.TRUE.equals(ReflectUtil.invoke(animUtils, "getSUPPORT_FREEFORM"))) {
                return false;
            }

            // PIP check
            if (coord != null) {
                Object listener = ReflectUtil.invoke(coord, "getDynamicIslandViewChangedListener");
                if (listener != null) {
                    Object actionKey = ReflectUtil.getStaticField(pluginCl, CLS_ISLAND_CONSTANTS, "ACTION_KEY");
                    Object actionPip = ReflectUtil.getStaticField(pluginCl, CLS_ISLAND_CONSTANTS, "ACTION_HAS_PIP_IN_SCREEN");
                    Object extraPip = ReflectUtil.getStaticField(pluginCl, CLS_ISLAND_CONSTANTS, "EXTRA_PACKAGE_PIP_IN_SCREEN");
                    if (actionKey instanceof String && actionPip instanceof String && extraPip instanceof String) {
                        Bundle query = new Bundle();
                        query.putString((String) actionKey, (String) actionPip);
                        Method onChanged = ReflectUtil.findMethodInHierarchy(
                                listener.getClass(), "onIslandViewChanged", Bundle.class);
                        if (onChanged != null) {
                            Object resObj = onChanged.invoke(listener, query);
                            if (resObj instanceof Bundle && pkg.equals(((Bundle) resObj).getString((String) extraPip))) {
                                return false;
                            }
                        }
                    }
                }
            }

            if (islandUtils != null) {
                Method isSplit = ReflectUtil.findMethodInHierarchy(
                        islandUtils.getClass(), "isSplitPkg", String.class, Context.class);
                if (isSplit != null && Boolean.TRUE.equals(isSplit.invoke(islandUtils, pkg, ctx))) {
                    return false;
                }
                Method isPin = ReflectUtil.findMethodInHierarchy(
                        islandUtils.getClass(), "isPinMode", String.class, PendingIntent.class);
                if (isPin != null && Boolean.TRUE.equals(isPin.invoke(islandUtils, pkg, pendingIntent))) {
                    return false;
                }
            }

            Method pkgSupport = ReflectUtil.findMethodInHierarchy(
                    self.getClass(), "packageSupportFreeform", String.class);
            if (pkgSupport != null) {
                pkgSupport.invoke(self, pkg);
            }
            if (coord != null) {
                Object mapObj = ReflectUtil.invoke(coord, "getPkgSupportFreeform");
                if (!(mapObj instanceof Map) || !Boolean.TRUE.equals(((Map<?, ?>) mapObj).get(pkg))) {
                    return false;
                }
                Method isBlackList = ReflectUtil.findMethodInHierarchy(
                        coord.getClass(), "isDynamicIslandMiniWindowBlackList", String.class);
                if (isBlackList != null && Boolean.TRUE.equals(isBlackList.invoke(coord, pkg))) {
                    if (islandUtils != null) {
                        Method actSupport = ReflectUtil.findMethodInHierarchy(
                                islandUtils.getClass(), "activitySupportFreeform",
                                Context.class, PendingIntent.class);
                        if (actSupport != null
                                && !Boolean.TRUE.equals(actSupport.invoke(islandUtils, ctx, pendingIntent))) {
                            return false;
                        }
                    }
                }
            }

            if (islandUtils != null) {
                Method isInstalled = ReflectUtil.findMethodInHierarchy(
                        islandUtils.getClass(), "isAppInstalledForUser",
                        Context.class, String.class, Integer.class);
                if (isInstalled != null
                        && !Boolean.TRUE.equals(isInstalled.invoke(islandUtils, ctx, pkg, userId))) {
                    return false;
                }
            }

            if (coord != null && userId != null) {
                Method isLocked = ReflectUtil.findMethodInHierarchy(
                        coord.getClass(), "isInLockMode", String.class, int.class);
                if (isLocked != null && Boolean.TRUE.equals(isLocked.invoke(coord, pkg, userId))) {
                    return false;
                }
            }

            return true;
        } catch (Throwable t) {
            Log.w(TAG, "canMediaExpandedViewSlide fallback: " + t.getMessage());
            return false;
        }
    }

    private static Object getCoordinatorWindowState(Object coord) {
        if (coord == null) return null;
        Object wv = ReflectUtil.invoke(coord, "getWindowView");
        Object ctrl = wv != null ? ReflectUtil.invoke(wv, "getWindowViewController") : null;
        return ctrl != null ? ReflectUtil.invoke(ctrl, "getWindowState") : null;
    }

    private static void calculatePadBigIslandWidth(View self, View leftView, View rightView) {
        Context ctx = self.getContext();
        int leftW = leftView != null ? leftView.getMeasuredWidth() : 0;
        int rightW = rightView != null ? rightView.getMeasuredWidth() : 0;

        int minW = ReflectUtil.dp(ctx, PadLayoutScaler.PAD_MIN_WIDTH_DP);
        int maxW = ReflectUtil.dp(ctx, PadLayoutScaler.PAD_MAX_WIDTH_DP);
        int reducedW = ReflectUtil.dp(ctx, PadLayoutScaler.PAD_REDUCED_WIDTH_DP);
        int fixedMargin = ReflectUtil.dp(ctx, PadLayoutScaler.PAD_FIXED_MARGIN_WIDTH_DP);

        int contentW = leftW + rightW + fixedMargin;
        int finalLeft;
        int finalRight;
        int marginW;
        int islandW;

        if (contentW <= minW) {
            // Rule 1: Small content -> pad center margin to reach 74dp minWidth
            finalLeft = leftW;
            finalRight = rightW;
            marginW = Math.max(0, minW - leftW - rightW);
            islandW = minW;
        } else if (contentW <= maxW) {
            // Rule 2: Middle content -> exact wrap with 6dp center gap
            finalLeft = leftW;
            finalRight = rightW;
            marginW = fixedMargin;
            islandW = contentW;
        } else {
            // Rule 3: Large content -> balanced shrink within 180dp maxWidth (reducedWidth = 87dp)
            int avail = maxW - fixedMargin;
            if (leftW > rightW) {
                finalLeft = Math.max(avail - rightW, reducedW);
                finalRight = (finalLeft + rightW > avail) ? Math.max(0, avail - finalLeft) : rightW;
            } else {
                finalRight = Math.max(avail - leftW, reducedW);
                finalLeft = (finalRight + leftW > avail) ? Math.max(0, avail - finalRight) : leftW;
            }
            marginW = fixedMargin;
            islandW = finalLeft + finalRight + fixedMargin;
        }

        int screenW = ReflectUtil.getScreenWidth(ctx);
        int bigIslandX = (screenW - islandW) / 2;

        ReflectUtil.setField(self, "bigIslandMinWidth", minW);
        ReflectUtil.setField(self, "bigIslandLeftWidth", finalLeft);
        ReflectUtil.setField(self, "bigIslandRightWidth", finalRight);
        ReflectUtil.setField(self, "bigIslandViewWidth", islandW);
        ReflectUtil.setField(self, "bigIslandX", bigIslandX);

        // Mirror into *HasSmallIsland fields for safety
        ReflectUtil.setField(self, "bigIslandLeftWidthHasSmallIsland", finalLeft);
        ReflectUtil.setField(self, "bigIslandRightWidthHasSmallIsland", finalRight);
        ReflectUtil.setField(self, "bigIslandViewWidthHasSmallIsland", islandW);
        ReflectUtil.setField(self, "bigIslandXHasSmallIsland", bigIslandX);

        int datePosX = PadIslandBridge.getStatusBarDatePosX(ctx);
        int targetLeft = ReflectUtil.isRtl(ctx) ? (datePosX - islandW) : datePosX;
        int padTransX = targetLeft - bigIslandX;

        PadIslandBridge.PadViewState st = PadIslandBridge.getOrCreateState(self);
        st.padMarginWidth = marginW;
        st.padIslandWidth = islandW;
        st.padTransX = padTransX;
        st.padNoPropOnce = true;
        PadIslandBridge.registerStateKey(st, ReflectUtil.getField(self, "currentIslandData"));

        View bigContainer = (View) ReflectUtil.getField(self, "bigContainer");
        applyCutoutWidthDirect(bigContainer, false, marginW);

        PadIslandBridge.onPadIslandWidthChanged(self, islandW);
        ReflectUtil.invoke(self, "updateBigIslandLayout");
    }

    private static void applyCutoutWidthDirect(View bigContainer, boolean isFake, int widthPx) {
        if (bigContainer == null || widthPx < 0) return;
        Context ctx = bigContainer.getContext();
        int id = ctx.getResources().getIdentifier(
                isFake ? "fake_area_cutout" : "area_cutout", "id", ctx.getPackageName());
        if (id == 0) return;
        View cutout = bigContainer.findViewById(id);
        if (cutout != null && cutout.getLayoutParams() != null
                && cutout.getLayoutParams().width != widthPx) {
            cutout.getLayoutParams().width = widthPx;
            cutout.requestLayout();
        }
    }

    private static void applyPadBigIslandY(View self) {
        Context ctx = self.getContext();
        int sbH = ReflectUtil.getIntField(self, "statusBarHeight", 0);
        if (sbH <= 0) {
            sbH = ReflectUtil.getStatusBarHeight(ctx);
            ReflectUtil.setField(self, "statusBarHeight", sbH);
        }

        Object data = ReflectUtil.getField(self, "currentIslandData");
        boolean padNoPropOnce = PadIslandBridge.isPadNoPropOnce(data);

        int targetHeight = padNoPropOnce
                ? PadLayoutScaler.computePadIslandHeight(ctx, sbH)
                : ReflectUtil.dp(ctx, 34.0f);
        PadLayoutScaler.applyIslandHeight(self, targetHeight);

        int miniY = ReflectUtil.dp(ctx, PadLayoutScaler.PAD_MINI_Y_DP);
        boolean horizontal = ReflectUtil.isLandscape(ctx);
        int dateMarginTop = PadIslandBridge.getStatusBarDateMarginTop();

        int marginTop;
        if (!padNoPropOnce && !horizontal) {
            // Portrait temporary/once island (charging, earbuds): below status bar + 8dp (A16 L761)
            marginTop = Math.max(sbH + ReflectUtil.dp(ctx, 8.0f), miniY);
        } else {
            // Vertically centered inside tablet status bar (A16 L820)
            marginTop = Math.max(((sbH + dateMarginTop) - targetHeight) / 2, miniY);
        }
        int prevMarginTop = ReflectUtil.getIntField(self, "islandViewMarginTop", -1);
        ReflectUtil.setField(self, "islandViewMarginTop", marginTop);

        int baseExpandedY = (sbH > marginTop + targetHeight)
                ? (sbH + ReflectUtil.dp(ctx, 4.0f))
                : (marginTop + targetHeight + ReflectUtil.dp(ctx, 8.0f));

        // Exact A16 L830-838: islandWindowHeight MUST be set from baseExpandedY BEFORE
        // overriding expandedViewY for landscape (~9.27dp), otherwise DynamicIslandWindow
        // shrinks to ~22px in landscape and slices off the bottom 80% of the status-bar pill!
        int windowH = padNoPropOnce ? baseExpandedY : ReflectUtil.getScreenHeight(ctx);
        ReflectUtil.setField(self, "islandWindowHeight", windowH);

        int expandedY = baseExpandedY;
        // Landscape Pad expanded card sits near top (A16 L845-848)
        if (horizontal) {
            int safeInsetTop = 0;
            try {
                Display d = ctx.getDisplay();
                DisplayCutout cutout = d != null ? d.getCutout() : null;
                if (cutout != null) safeInsetTop = cutout.getSafeInsetTop();
            } catch (Throwable ignored) {
            }
            expandedY = ReflectUtil.dp(ctx, PadLayoutScaler.PAD_LANDSCAPE_MARGIN_TOP_DP)
                    + miniY + safeInsetTop;
        }

        ReflectUtil.setField(self, "expandedViewY", expandedY);
        int padExpW = PadIslandBridge.getPadExpandedWidth(ctx);
        if (padExpW > 0) {
            ReflectUtil.setField(self, "expandedViewMaxWidth", padExpW);
        }

        PadIslandBridge.PadViewState st = PadIslandBridge.getOrCreateState(self);
        st.padHeight = targetHeight;
        st.padNoPropOnce = padNoPropOnce;

        if (marginTop != prevMarginTop || marginTop != st.lastAppliedMarginTop) {
            st.lastAppliedMarginTop = marginTop;
            ReflectUtil.invoke(self, "updateMarginTop");
        }
    }

    private static void hookContentAndFakeViews(XposedModule module, ClassLoader pluginCl) {
        PadMediaDrag.install(module, pluginCl, CLS_FAKE_VIEW);
        String[] viewClasses = new String[]{CLS_CONTENT_VIEW, CLS_FAKE_VIEW};
        for (String clsName : viewClasses) {
            try {
                Method onFinish = ReflectUtil.findDeclaredMethod(pluginCl, clsName, "onFinishInflate");
                ReflectUtil.hookProtective(module, onFinish, chain -> {
                    Object ret = chain.proceed();
                    try {
                        View self = (View) chain.getThisObject();
                        int sbH = ReflectUtil.getStatusBarHeight(self.getContext());
                        int padH = PadLayoutScaler.computePadIslandHeight(self.getContext(), sbH);
                        PadLayoutScaler.applyIslandHeight(self, padH);
                    } catch (Throwable ignored) {
                    }
                    return ret;
                });
            } catch (Throwable t) {
                module.log(Log.WARN, TAG, "hook " + clsName + ".onFinishInflate failed", t);
            }

            try {
                Class<?> dataCls = ReflectUtil.loadClass(pluginCl, CLS_ISLAND_DATA);
                Method updateBig = ReflectUtil.findDeclaredMethod(
                        pluginCl, clsName, "updateBigIslandView", dataCls, boolean.class);
                ReflectUtil.hookProtective(module, updateBig, chain -> {
                    Object ret = chain.proceed();
                    try {
                        View self = (View) chain.getThisObject();
                        applyPadBigIslandY(self);
                    } catch (Throwable ignored) {
                    }
                    return ret;
                });
            } catch (Throwable t) {
                module.log(Log.WARN, TAG, "hook " + clsName + ".updateBigIslandView failed", t);
            }
        }

        // Ensure expanded notification view gets tablet expandedViewMaxWidth before layoutParams assignment
        try {
            Class<?> dataCls = ReflectUtil.loadClass(pluginCl, CLS_ISLAND_DATA);
            Method updateExp = ReflectUtil.findDeclaredMethod(
                    pluginCl, CLS_CONTENT_VIEW, "updateExpandedView", dataCls, boolean.class);
            ReflectUtil.hookProtective(module, updateExp, chain -> {
                try {
                    View self = (View) chain.getThisObject();
                    int padExpW = PadIslandBridge.getPadExpandedWidth(self.getContext());
                    if (padExpW > 0) {
                        ReflectUtil.setField(self, "expandedViewMaxWidth", padExpW);
                    }
                } catch (Throwable ignored) {
                }
                return chain.proceed();
            });
            module.log(Log.INFO, TAG, "hooked DynamicIslandContentView.updateExpandedView");
        } catch (Throwable t) {
            module.log(Log.WARN, TAG, "hook DynamicIslandContentView.updateExpandedView failed", t);
        }

        // Disable A15 per-frame updateExpandViewBlur RenderNode bottom clipping (removed in A16).
        // In landscape (expandedViewY=22px, containerTransY=+10px), updateExpandViewBlur(clipBottom+transY)
        // chops off the bottom ~100px of expandedView's RenderNode mid-animation, leaving a solid black strip.
        try {
            Method updateExpBlur = ReflectUtil.findDeclaredMethod(
                    pluginCl, CLS_CONTENT_VIEW, "updateExpandViewBlur", int.class);
            ReflectUtil.hookProtective(module, updateExpBlur, chain -> null);
            module.log(Log.INFO, TAG, "hooked DynamicIslandContentView.updateExpandViewBlur (disabled)");
        } catch (Throwable t) {
            module.log(Log.WARN, TAG, "hook DynamicIslandContentView.updateExpandViewBlur failed", t);
        }
    }

    private static void hookWindowViewAndExpandedWidth(XposedModule module, ClassLoader pluginCl) {
        // 1) measureExpandedViewHeight: inject tablet expandedViewMaxWidth (~476dp) before measuring
        try {
            Class<?> baseCls = ReflectUtil.loadClass(pluginCl, CLS_BASE_CONTENT);
            Method measureExp = ReflectUtil.findDeclaredMethod(
                    pluginCl, CLS_WINDOW_VIEW, "measureExpandedViewHeight", baseCls);
            ReflectUtil.hookProtective(module, measureExp, chain -> {
                try {
                    Object arg0 = chain.getArg(0);
                    if (arg0 instanceof View) {
                        View contentView = (View) arg0;
                        int padExpW = PadIslandBridge.getPadExpandedWidth(contentView.getContext());
                        if (padExpW > 0) {
                            ReflectUtil.setField(contentView, "expandedViewMaxWidth", padExpW);
                            Object data = ReflectUtil.getField(contentView, "currentIslandData");
                            if (data != null) {
                                Object innerObj = ReflectUtil.invoke(data, "getView");
                                if (innerObj instanceof View) {
                                    View inner = (View) innerObj;
                                    if (inner.getLayoutParams() != null) {
                                        inner.getLayoutParams().width = padExpW;
                                    }
                                }
                            }
                        }
                    }
                } catch (Throwable ignored) {
                }
                return chain.proceed();
            });
            module.log(Log.INFO, TAG, "hooked DynamicIslandWindowView.measureExpandedViewHeight");
        } catch (Throwable t) {
            module.log(Log.WARN, TAG, "hook measureExpandedViewHeight failed", t);
        }

        // 2) onIslandTempHide: re-enforce Pad date hiding when island reappears after shade closes,
        //    cancelling any stale delayed reapply whenever temp-hide becomes true again.
        try {
            Method onTempHide = ReflectUtil.findFirstMethodByName(
                    pluginCl, CLS_WINDOW_VIEW, "onIslandTempHide", 1);
            ReflectUtil.hookProtective(module, onTempHide, chain -> {
                Object ret = chain.proceed();
                try {
                    boolean hidden = Boolean.TRUE.equals(chain.getArg(0));
                    Object thisObj = chain.getThisObject();
                    View wv = thisObj instanceof View ? (View) thisObj : null;
                    if (wv != null) {
                        Runnable prev = PENDING_STRETCH_REAPPLY.remove(wv);
                        if (prev != null) {
                            wv.removeCallbacks(prev);
                        }
                    }
                    if (!hidden) {
                        if (PadIslandBridge.isLeftPadIslandActive()) {
                            PadIslandBridge.reapplyPadStretch();
                        }
                        if (wv != null) {
                            Runnable task = () -> {
                                if (PadIslandBridge.isLeftPadIslandActive()) {
                                    PadIslandBridge.reapplyPadStretch();
                                }
                            };
                            PENDING_STRETCH_REAPPLY.put(wv, task);
                            wv.post(task);
                            wv.postDelayed(task, 180L);
                        }
                    }
                } catch (Throwable ignored) {
                }
                return ret;
            });
            module.log(Log.INFO, TAG, "hooked DynamicIslandWindowView.onIslandTempHide");
        } catch (Throwable t) {
            module.log(Log.WARN, TAG, "hook onIslandTempHide failed", t);
        }

        // 3) DynamicIslandWindowViewController.handleDynamicIsland & notificationAppearance:
        //    capture controller reference and merge immediate shade-drag state into notificationAppearance
        try {
            Method handleMethod = ReflectUtil.findFirstMethodByName(
                    pluginCl, CLS_WINDOW_VIEW_CTRL, "handleDynamicIsland", 0);
            ReflectUtil.hookProtective(module, handleMethod, chain -> {
                try {
                    PadIslandBridge.registerWindowViewController(chain.getThisObject());
                } catch (Throwable ignored) {
                }
                return chain.proceed();
            });

            Method notifApp = ReflectUtil.findDeclaredMethod(
                    pluginCl, CLS_WINDOW_VIEW_CTRL, "notificationAppearance", boolean.class);
            ReflectUtil.hookProtective(module, notifApp, chain -> {
                Object[] overrideArgs = null;
                try {
                    PadIslandBridge.registerWindowViewController(chain.getThisObject());
                    boolean val = (Boolean) chain.getArg(0);
                    if (!PadIslandBridge.isDispatchingShade()) {
                        boolean effective = PadIslandBridge.onSysUiNotifAppearance(val);
                        if (effective != val) {
                            overrideArgs = new Object[]{effective};
                        }
                    } else {
                        PadIslandBridge.recordDispatchedPanelHidden(val);
                    }
                } catch (Throwable ignored) {
                }
                return overrideArgs != null ? chain.proceed(overrideArgs) : chain.proceed();
            });
            module.log(Log.INFO, TAG, "hooked DynamicIslandWindowViewController panel hide sync");
        } catch (Throwable t) {
            module.log(Log.WARN, TAG, "hook DynamicIslandWindowViewController panel hide sync failed", t);
        }
    }

    /**
     * Hides the Pad island immediately when Control Center is pulled down or opened
     * (expandHeight > expandThresh / 20), matching A16's controlCenterPanelSwipeToAppearance rule.
     */
    private static void hookControlCenterHide(XposedModule module, ClassLoader pluginCl) {
        try {
            Method notifyHeight = ReflectUtil.findDeclaredMethod(
                    pluginCl, CLS_CC_EXPAND_CTRL, "notifyExpandHeightChanged",
                    float.class, float.class, boolean.class, boolean.class);
            ReflectUtil.hookProtective(module, notifyHeight, chain -> {
                Object ret = chain.proceed();
                try {
                    float height = (Float) chain.getArg(0);
                    float thresh = (Float) chain.getArg(1);
                    if (!Float.isNaN(height) && !Float.isNaN(thresh)) {
                        boolean swiped = (thresh > 0f) ? (height > thresh / 20.0f) : (height > 0f);
                        PadIslandBridge.onControlCenterExpandHeightChanged(swiped);
                    }
                } catch (Throwable ignored) {
                }
                return ret;
            });

            Method notifyAppear = ReflectUtil.findDeclaredMethod(
                    pluginCl, CLS_CC_EXPAND_CTRL, "notifyAppearanceChanged",
                    boolean.class, boolean.class);
            ReflectUtil.hookProtective(module, notifyAppear, chain -> {
                Object ret = chain.proceed();
                try {
                    boolean appear = (Boolean) chain.getArg(0);
                    PadIslandBridge.onControlCenterExpandHeightChanged(appear);
                } catch (Throwable ignored) {
                }
                return ret;
            });
            module.log(Log.INFO, TAG, "hooked ControlCenterExpandController Pad hide sync");
        } catch (Throwable t) {
            module.log(Log.WARN, TAG, "hook ControlCenterExpandController failed", t);
        }
    }

    private static void hookAnimationDelegate(XposedModule module, ClassLoader pluginCl) {
        // 1) bigIslandScheduleUpdate & expandedScheduleUpdate:
        //    keep bigIslandView and expandedView centered inside the animating clip rect on every frame!
        //    At BigIsland: clipCenterX - screenCenterX == padTransX (left next to clock).
        //    At Expanded:  clipCenterX - screenCenterX == 0 (centered card).
        //    During morph: smoothly tracks the pill<->card center pixel-for-pixel!
        try {
            Method bigUpdate = ReflectUtil.findDeclaredMethod(
                    pluginCl, CLS_ANIM_DELEGATE, "bigIslandScheduleUpdate");
            ReflectUtil.hookProtective(module, bigUpdate, chain -> {
                Object ret = chain.proceed();
                syncViewTranslationToClipCenter(chain.getThisObject(), true);
                return ret;
            });

            Method expUpdate = ReflectUtil.findDeclaredMethod(
                    pluginCl, CLS_ANIM_DELEGATE, "expandedScheduleUpdate");
            ReflectUtil.hookProtective(module, expUpdate, chain -> {
                Object ret = chain.proceed();
                Object delegate = chain.getThisObject();
                syncViewTranslationToClipCenter(delegate, false);
                syncExpandedMiniBarY(delegate);
                return ret;
            });

            // Sync View.INVISIBLE / View.VISIBLE on Pad temp-hidden pills (matching A16
            // moveUpAnimation.onComplete -> setViewVisible(view, View.INVISIBLE)) so an active
            // 50dp MiBlur RenderNode never composites a ghost pill in fullscreen immersive mode,
            // while immediately restoring View.VISIBLE whenever containerAlpha rises above 0.
            Method containerUpdate = ReflectUtil.findDeclaredMethod(
                    pluginCl, CLS_ANIM_DELEGATE, "containerScheduleUpdate");
            ReflectUtil.hookProtective(module, containerUpdate, chain -> {
                Object ret = chain.proceed();
                try {
                    syncPadTempHiddenVisibility(chain.getThisObject(), false);
                } catch (Throwable ignored) {
                }
                return ret;
            });

            Method onAnimComplete = ReflectUtil.findDeclaredMethod(
                    pluginCl, CLS_ANIM_DELEGATE, "onComplete", Object.class);
            ReflectUtil.hookProtective(module, onAnimComplete, chain -> {
                Object ret = chain.proceed();
                try {
                    Object delegate = chain.getThisObject();
                    syncPadTempHiddenVisibility(delegate, true);
                    resetBgViewZIfElevated(delegate);
                } catch (Throwable ignored) {
                }
                return ret;
            });

            Class<?> baseContentCls = ReflectUtil.loadClass(pluginCl, CLS_BASE_CONTENT);
            Method setViewVisible = ReflectUtil.findDeclaredMethod(
                    pluginCl, CLS_ANIM_DELEGATE, "setViewVisible", baseContentCls, int.class);
            ReflectUtil.hookProtective(module, setViewVisible, chain -> {
                try {
                    int vis = (Integer) chain.getArg(1);
                    if (vis == View.VISIBLE) {
                        Object delegate = chain.getThisObject();
                        Object targetView = chain.getArg(0);
                        if (shouldSuppressTempHiddenVisible(delegate, targetView)) {
                            return chain.proceed(new Object[]{targetView, View.INVISIBLE});
                        }
                    }
                } catch (Throwable ignored) {
                }
                return chain.proceed();
            });

            Class<?> contentViewCls = ReflectUtil.loadClass(pluginCl, CLS_CONTENT_VIEW);
            Method expChanged = ReflectUtil.findDeclaredMethod(
                    pluginCl, CLS_ANIM_DELEGATE, "expandedChangedAnimation", contentViewCls);
            ReflectUtil.hookProtective(module, expChanged, chain -> {
                Object delegate = chain.getThisObject();
                Object view = null;
                try {
                    view = chain.getArg(0);
                    if (view != null) {
                        PadIslandBridge.PadViewState st = PadIslandBridge.getOrCreateState(view);
                        st.expandedResizeAnimStarted = true;
                    }
                } catch (Throwable ignored) {
                }
                Object ret = chain.proceed();
                try {
                    if (view != null) {
                        int expH = ReflectUtil.getIntField(view, "expandedViewHeight", 0);
                        if (expH > 0) {
                            Object fakeView = ReflectUtil.getField(view, "fakeView");
                            if (fakeView != null) {
                                syncMiniBarVerticalPosition(fakeView, expH);
                            }
                            // If clipBottom is already at the target expanded height, Folme may not
                            // tick expandedScheduleUpdate; snap miniBar directly to keep it aligned.
                            float clipBottom = ReflectUtil.getFloatField(
                                    delegate, "containerClipBottomProgress", 0f);
                            int marginTop = ReflectUtil.getIntField(view, "islandViewMarginTop", 0);
                            if (Math.abs((clipBottom - marginTop) - expH) < 1.0f) {
                                syncMiniBarVerticalPosition(view, expH);
                            }
                        }
                    }
                } catch (Throwable ignored) {
                }
                return ret;
            });
            module.log(Log.INFO, TAG, "hooked DynamicIslandAnimationDelegate scheduleUpdate & expandedChangedAnimation");
        } catch (Throwable t) {
            module.log(Log.ERROR, TAG, "hook DynamicIslandAnimationDelegate scheduleUpdate failed", t);
        }

        // 2) getCutoutLeft / getCutoutWidth / getCutoutTop / getCutoutHeight:
        //    anchor appear/hide animations in-place at the left-side Pad island (80% shrink box)
        //    instead of flying to/from screen center cutout.
        hookCutoutBound(module, pluginCl, "getCutoutLeft", 0);
        hookCutoutBound(module, pluginCl, "getCutoutWidth", 1);
        hookCutoutBound(module, pluginCl, "getCutoutTop", 2);
        hookCutoutBound(module, pluginCl, "getCutoutHeight", 3);

        // 2b) getAreaLeftCollapseTransX / getAreaRightCollapseTransX:
        //     return 0f on Pad persistent islands so icons fade/scale in-place instead of sliding
        //     outward from a phone center camera punch-hole (matches A16 getBigIslandHiddenAnimState).
        hookZeroAreaCollapseTransX(module, pluginCl, "getAreaLeftCollapseTransX");
        hookZeroAreaCollapseTransX(module, pluginCl, "getAreaRightCollapseTransX");

        // 3) Pad animation curves & scale fixes:
        //    - Hide animations: A16 PAD_HIGHT_HIDDEN_EASE (spring 0.95, 0.15) with 0ms delay.
        //    - Appear animations: A16 getBigIslandHiddenAnimState (scale 0.8->1.0) + PAD_SHOW_EASE (spring 0.95, 0.35),
        //      no 1ms black pop or phone APPEAR_EASE center-outward stretch.
        //    - Expand / Collapse animations: cancel stray bigIslandView Folme, A16 PAD_CHANGE_EASE (spring 0.86, 0.4),
        //      fast ALPHA_EASE for outgoing alpha/blur, and BIG_ISLAND_SCALE by height ratio (exact A16 L1336).
        hookPadAnimCurves(module, pluginCl);
    }

    private static void resetBgViewZIfElevated(Object delegate) {
        if (delegate == null) return;
        Object viewObj = ReflectUtil.getField(delegate, "view");
        if (viewObj == null) return;
        Object bgObj = ReflectUtil.getField(viewObj, "backgroundView");
        if (bgObj instanceof View) {
            View bgView = (View) bgObj;
            if (bgView.getZ() > 0f) {
                bgView.setZ(0.0f);
            }
        }
    }

    private static void hookZeroAreaCollapseTransX(XposedModule module, ClassLoader pluginCl, String methodName) {
        try {
            Method m = ReflectUtil.findDeclaredMethod(pluginCl, CLS_ANIM_DELEGATE, methodName);
            ReflectUtil.hookProtective(module, m, chain -> {
                try {
                    Object viewObj = ReflectUtil.getField(chain.getThisObject(), "view");
                    if (viewObj instanceof View && PadIslandBridge.isContentViewPadNoPropOnce(viewObj)) {
                        return 0.0f;
                    }
                } catch (Throwable ignored) {
                }
                return chain.proceed();
            });
        } catch (Throwable t) {
            module.log(Log.WARN, TAG, "hook DynamicIslandAnimationDelegate." + methodName + " failed", t);
        }
    }

    /**
     * Enables Lottie animations (e.g. musicWave visualizer on right side of pill) on Pad.
     * A15 CommonUtils.NOT_SUPPORT_LOTTIE erroneously OR'd Build.IS_TABLET; A16 removed Build.IS_TABLET.
     */
    private static void enableTabletLottie(XposedModule module, ClassLoader pluginCl) {
        try {
            Class<?> devCls = ReflectUtil.loadClass(pluginCl, CLS_DEVICE_UTILS);
            boolean low = Boolean.TRUE.equals(devCls.getDeclaredMethod("isLowLevel").invoke(null));
            boolean midLow = Boolean.TRUE.equals(devCls.getDeclaredMethod("isMidLowLevel").invoke(null));
            if (!low && !midLow) {
                boolean ok = ReflectUtil.setStaticField(
                        pluginCl, CLS_COMMON_UTILS, "NOT_SUPPORT_LOTTIE", Boolean.FALSE);
                module.log(Log.INFO, TAG, "enabled tablet Lottie (CommonUtils.NOT_SUPPORT_LOTTIE=false, ok=" + ok + ")");
            }
        } catch (Throwable t) {
            module.log(Log.WARN, TAG, "enableTabletLottie failed", t);
        }
    }

    /**
     * Ports A16 IslandIconViewHolder.setLottieColor(Bitmap) + GradientLottieValueCallback:
     * replaces A15 AndroidX Palette (85%/70% alpha) with A16 MiPalette HCT extraction
     * ("tertiary" tone=85 + "primary" tone=70, both at 60% alpha = 0x99), running bitmap copy
     * and HCT computation off the UI thread to prevent track-switch jank.
     */
    private static void hookMusicWavePalette(XposedModule module, ClassLoader pluginCl) {
        try {
            Method setLottieColor = ReflectUtil.findDeclaredMethod(
                    pluginCl, CLS_ICON_VIEW_HOLDER, "setLottieColor", Bitmap.class);
            ReflectUtil.hookProtective(module, setLottieColor, chain -> {
                try {
                    Object arg0 = chain.getArg(0);
                    Bitmap bmp = arg0 instanceof Bitmap ? (Bitmap) arg0 : null;
                    if (bmp == null) {
                        PadMusicWavePalette.reset();
                        return chain.proceed();
                    }
                    Object lottieObj = ReflectUtil.getField(chain.getThisObject(), "lottieView");
                    final WeakReference<View> lottieRef =
                            lottieObj instanceof View ? new WeakReference<>((View) lottieObj) : null;
                    if (PadMusicWavePalette.updateFromBitmapAsync(bmp, res -> {
                        ReflectUtil.setStaticField(pluginCl, CLS_ICON_VIEW_HOLDER,
                                "colorTertiary", res.topRgbOpaque);
                        ReflectUtil.setStaticField(pluginCl, CLS_ICON_VIEW_HOLDER,
                                "colorPrimary", res.bottomRgbOpaque);
                        View lv = lottieRef != null ? lottieRef.get() : null;
                        if (lv != null) {
                            lv.postInvalidate();
                        }
                    })) {
                        return null;
                    }
                } catch (Throwable ignored) {
                }
                return chain.proceed();
            });

            Class<?> cbCls = ReflectUtil.loadClass(pluginCl, CLS_ICON_LOTTIE_CB);
            int cbHooked = 0;
            for (Method m : cbCls.getDeclaredMethods()) {
                if ("getValue".equals(m.getName())
                        && m.getParameterCount() == 1
                        && m.getReturnType() == Integer[].class) {
                    m.setAccessible(true);
                    ReflectUtil.hookProtective(module, m, chain -> {
                        try {
                            if (PadMusicWavePalette.hasExtractedColors()) {
                                return PadMusicWavePalette.getGradientStops();
                            }
                        } catch (Throwable ignored) {
                        }
                        return chain.proceed();
                    });
                    cbHooked++;
                }
            }
            module.log(Log.INFO, TAG, "hooked A16 MiPalette HCT music wave colors (cb=" + cbHooked
                    + ", hct=" + PadMusicWavePalette.isHctAvailable() + ")");
        } catch (Throwable t) {
            module.log(Log.WARN, TAG, "hookMusicWavePalette failed", t);
        }
    }

    private static Object getOrCreatePadChangeEase(ClassLoader pluginCl) {
        Object ease = cachedPadChangeEase;
        if (ease != null) return ease;
        try {
            Method spring = ReflectUtil.findDeclaredMethod(
                    pluginCl, CLS_FOLME_EASE, "spring", float.class, float.class);
            ease = spring.invoke(null, 0.86f, 0.4f);
            cachedPadChangeEase = ease;
        } catch (Throwable ignored) {
        }
        return ease;
    }

    /**
     * Exact A16 DynamicIslandAnimationDelegate.EASE_FAST_OUT_SLOW_IN:
     * FolmeEase.bezier(0.4f, 0.0f, 0.2f, 1.0f, 250L).
     */
    private static Object getOrCreateFastOutSlowInEase(ClassLoader pluginCl) {
        Object ease = cachedFastOutSlowInEase;
        if (ease != null) return ease;
        try {
            Method bezier = ReflectUtil.findDeclaredMethod(
                    pluginCl, CLS_FOLME_EASE, "bezier",
                    float.class, float.class, float.class, float.class, long.class);
            ease = bezier.invoke(null, 0.4f, 0.0f, 0.2f, 1.0f, 250L);
            cachedFastOutSlowInEase = ease;
        } catch (Throwable ignored) {
        }
        return ease;
    }

    private static boolean isToScreenLockNoAnim(Object delegate) {
        if (delegate == null) return false;
        try {
            Object animCtrl = ReflectUtil.getField(delegate, "dynamicIslandAnimController");
            Object winState = animCtrl != null
                    ? ReflectUtil.invoke(animCtrl, "getDynamicIslandWindowState") : null;
            return winState != null
                    && Boolean.TRUE.equals(ReflectUtil.invoke(winState, "isToScreenLockNoAnimation"));
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static boolean hasOtherBigIsland(Object delegate, Object selfView) {
        if (delegate == null) return false;
        Object bigHandler = ReflectUtil.getField(delegate, "bigIslandStateHandler");
        Object curBig = bigHandler != null ? ReflectUtil.invoke(bigHandler, "getCurrent") : null;
        return curBig != null && curBig != selfView;
    }

    private static void cancelViewFolme(ClassLoader pluginCl, View view) {
        if (view == null) return;
        try {
            Method getFolme = ReflectUtil.findDeclaredMethod(pluginCl, CLS_FOLME_KT, "getFolme", View.class);
            Object folme = getFolme.invoke(null, view);
            if (folme != null) {
                Object state = ReflectUtil.invoke(folme, "state");
                if (state != null) {
                    ReflectUtil.invoke(state, "cancel");
                }
            }
        } catch (Throwable ignored) {
        }
    }

    private static boolean isAnimatorRunning(Object contentView) {
        if (contentView == null) return false;
        try {
            Object delegate = ReflectUtil.getField(contentView, "animatorDelegate");
            if (delegate != null) {
                Object animCtrl = ReflectUtil.getField(delegate, "dynamicIslandAnimController");
                if (animCtrl != null && ReflectUtil.getBooleanField(animCtrl, "animatorRunning", false)) {
                    return true;
                }
            }
        } catch (Throwable ignored) {
        }
        return false;
    }

    private static void hookPadAnimCurves(XposedModule module, ClassLoader pluginCl) {
        try {
            // Exact A16 getSupposedContainerAlpha(): return 0.0f on Tablet (eliminates portrait
            // 400ms phone punch-hole alpha delay across hide/delete animations).
            try {
                Method supposedAlpha = ReflectUtil.findDeclaredMethod(
                        pluginCl, CLS_ANIM_DELEGATE, "getSupposedContainerAlpha");
                ReflectUtil.hookProtective(module, supposedAlpha, chain -> 0.0f);
            } catch (Throwable t) {
                module.log(Log.WARN, TAG, "hook getSupposedContainerAlpha failed", t);
            }

            Class<?> delegateCls = ReflectUtil.loadClass(pluginCl, CLS_ANIM_DELEGATE);
            int hideWrapped = 0;
            int appearWrapped = 0;
            int expandWrapped = 0;
            int slideOffWrapped = 0;
            int appReturnWrapped = 0;
            for (Method m : delegateCls.getDeclaredMethods()) {
                String name = m.getName();
                if ("bigIslandToTempHiddenAnimation".equals(name)
                        || "bigIslandToDeletedAnimation".equals(name)
                        || "bigIslandToHiddenAnimation".equals(name)) {
                    final boolean isBigToHidden = "bigIslandToHiddenAnimation".equals(name);
                    final boolean isBigToTempHidden = "bigIslandToTempHiddenAnimation".equals(name);
                    final boolean isBigToDeleted = "bigIslandToDeletedAnimation".equals(name);
                    m.setAccessible(true);
                    ReflectUtil.hookProtective(module, m, chain -> {
                        Object delegate = chain.getThisObject();
                        int targetMode = ANIM_MODE_FAST_HIDE;
                        try {
                            if (delegate != null) {
                                Object viewObj = ReflectUtil.getField(delegate, "view");
                                if (isBigToTempHidden) {
                                    resetBgViewZIfElevated(delegate);
                                }
                                if (isBigToDeleted && viewObj != null) {
                                    PadIslandBridge.onContentViewDeleted(viewObj);
                                }
                                if (isBigToHidden && viewObj instanceof View) {
                                    // Exact A16 bigIslandToHiddenAnimation (L6468): when another island is taking
                                    // over the BigIsland slot, sink/blur/fade the old island gently underneath
                                    // using PAD_BOTTOM_ISLAND_HIDDEN_EASE (spring 0.95, 0.35 = SHOW_EASE)
                                    // so the incoming island smoothly covers it instead of it vanishing abruptly.
                                    if (hasOtherBigIsland(delegate, viewObj)) {
                                        targetMode = ANIM_MODE_OVERLAP_HIDE;
                                    }
                                }
                            }
                        } catch (Throwable ignored) {
                        }
                        int prevMode = ANIM_OVERRIDE_MODE.get();
                        Object prevDel = ANIM_OVERRIDE_DELEGATE.get();
                        ANIM_OVERRIDE_MODE.set(targetMode);
                        ANIM_OVERRIDE_DELEGATE.set(delegate);
                        try {
                            return chain.proceed();
                        } finally {
                            ANIM_OVERRIDE_MODE.set(prevMode);
                            if (prevDel == null) ANIM_OVERRIDE_DELEGATE.remove();
                            else ANIM_OVERRIDE_DELEGATE.set(prevDel);
                        }
                    });
                    hideWrapped++;
                } else if ("expandedToDeletedAnimation".equals(name)
                        || "expandedToDeletedNoAnimation".equals(name)
                        || "expandedToTempHiddenAnimation".equals(name)
                        || "initToExpandedAnimation".equals(name)
                        || "expandedToHiddenAnimation".equals(name)) {
                    // Exact A16 Tablet behavior: expanded cards slide straight up off the top edge
                    // (getSlideOffAnimStatePad) on delete/tempHide and slide down from top on
                    // initToExpanded instead of flying over the visible top-left status-bar date.
                    final boolean isExpDeleted = "expandedToDeletedAnimation".equals(name)
                            || "expandedToDeletedNoAnimation".equals(name);
                    final int targetMode = "initToExpandedAnimation".equals(name)
                            ? ANIM_MODE_PAD_SLIDE_IN
                            : ("expandedToHiddenAnimation".equals(name)
                                    ? ANIM_MODE_PAD_EXP_TO_HIDDEN
                                    : ANIM_MODE_PAD_SLIDE_OFF);
                    m.setAccessible(true);
                    ReflectUtil.hookProtective(module, m, chain -> {
                        Object delegate = chain.getThisObject();
                        if (isExpDeleted && delegate != null) {
                            try {
                                PadIslandBridge.onContentViewDeleted(ReflectUtil.getField(delegate, "view"));
                            } catch (Throwable ignored) {
                            }
                        }
                        int prevMode = ANIM_OVERRIDE_MODE.get();
                        Object prevDel = ANIM_OVERRIDE_DELEGATE.get();
                        ANIM_OVERRIDE_MODE.set(targetMode);
                        ANIM_OVERRIDE_DELEGATE.set(delegate);
                        try {
                            return chain.proceed();
                        } finally {
                            ANIM_OVERRIDE_MODE.set(prevMode);
                            if (prevDel == null) ANIM_OVERRIDE_DELEGATE.remove();
                            else ANIM_OVERRIDE_DELEGATE.set(prevDel);
                        }
                    });
                    slideOffWrapped++;
                } else if ("appExpandedToBigIslandAnimation".equals(name) && m.getParameterCount() == 2) {
                    // Exact A16 Tablet appExpandedToBigIslandAnimation (also covers miniWindowToBigIslandAnimation):
                    // reset Folme start state to getMultiTopIslandAnimState (top-left pill anchor,
                    // 1.1x settle-in or 0.8x when replacing another pill) and animate with SHOW_EASE
                    // + 50ms/0ms delay instead of phone APPEAR_EASE flying in from stale/small-island X.
                    m.setAccessible(true);
                    ReflectUtil.hookProtective(module, m, chain -> {
                        Object delegate = chain.getThisObject();
                        boolean padReturn = false;
                        boolean otherBig = false;
                        try {
                            Object viewObj = ReflectUtil.getField(delegate, "view");
                            if (viewObj instanceof View && PadIslandBridge.isContentViewPadNoPropOnce(viewObj)) {
                                View baseView = (View) viewObj;
                                otherBig = hasOtherBigIsland(delegate, baseView);
                                ReflectUtil.invoke(baseView, "updateBigIslandLayout");
                                resetDelegateFolmeToPadAppReturn(pluginCl, delegate, baseView, otherBig);
                                padReturn = true;
                            }
                        } catch (Throwable ignored) {
                        }
                        if (!padReturn) {
                            return chain.proceed();
                        }
                        int prevMode = ANIM_OVERRIDE_MODE.get();
                        Object prevDel = ANIM_OVERRIDE_DELEGATE.get();
                        long prevDelay = ANIM_OVERRIDE_DELAY_MS.get();
                        ANIM_OVERRIDE_MODE.set(ANIM_MODE_PAD_APP_RETURN);
                        ANIM_OVERRIDE_DELEGATE.set(delegate);
                        ANIM_OVERRIDE_DELAY_MS.set(otherBig ? 0L : 50L);
                        try {
                            return chain.proceed();
                        } finally {
                            ANIM_OVERRIDE_MODE.set(prevMode);
                            ANIM_OVERRIDE_DELAY_MS.set(prevDelay);
                            if (prevDel == null) ANIM_OVERRIDE_DELEGATE.remove();
                            else ANIM_OVERRIDE_DELEGATE.set(prevDel);
                        }
                    });
                    appReturnWrapped++;
                } else if ("initToBigIslandAnimation".equals(name)
                        || "tempHiddenToBigIslandAnimation".equals(name)) {
                    final boolean isInitAppear = "initToBigIslandAnimation".equals(name);
                    m.setAccessible(true);
                    ReflectUtil.hookProtective(module, m, chain -> {
                        Object delegate = chain.getThisObject();
                        boolean padAppear = false;
                        try {
                            Object viewObj = ReflectUtil.getField(delegate, "view");
                            if (viewObj instanceof View && PadIslandBridge.isContentViewPadNoPropOnce(viewObj)) {
                                View baseView = (View) viewObj;
                                if (!isInitAppear) {
                                    // If this view was previously temp-hidden from Expanded via upward
                                    // slide-off (containerTransY < 0), or fully hidden (alpha <= 0.02, e.g.
                                    // while clock width changed during fullscreen), reset Folme to the
                                    // up-to-date top-left pill anchor before animating back in.
                                    float curTransY = ReflectUtil.getFloatField(delegate, "containerTransY", 0f);
                                    if (curTransY < -1.0f || baseView.getAlpha() <= 0.02f) {
                                        resetDelegateFolmeToCutout(pluginCl, delegate);
                                    }
                                    if (!PadIslandBridge.isContentViewTempHidden(baseView)
                                            && baseView.getVisibility() == View.INVISIBLE) {
                                        setContentAndBgVisibility(baseView, View.VISIBLE);
                                    }
                                }
                                padAppear = true;
                            }
                        } catch (Throwable ignored) {
                        }
                        if (!padAppear) {
                            return chain.proceed();
                        }
                        int prevMode = ANIM_OVERRIDE_MODE.get();
                        Object prevDel = ANIM_OVERRIDE_DELEGATE.get();
                        ANIM_OVERRIDE_MODE.set(isInitAppear ? ANIM_MODE_PAD_INIT_APPEAR : ANIM_MODE_PAD_TEMP_APPEAR);
                        ANIM_OVERRIDE_DELEGATE.set(delegate);
                        try {
                            return chain.proceed();
                        } finally {
                            ANIM_OVERRIDE_MODE.set(prevMode);
                            if (prevDel == null) ANIM_OVERRIDE_DELEGATE.remove();
                            else ANIM_OVERRIDE_DELEGATE.set(prevDel);
                        }
                    });
                    appearWrapped++;
                } else if ("bigIslandToExpandedAnimation".equals(name)
                        || "expandedToBigIslandAnimation".equals(name)) {
                    final boolean isCollapseToBig = "expandedToBigIslandAnimation".equals(name);
                    m.setAccessible(true);
                    ReflectUtil.hookProtective(module, m, chain -> {
                        Object delegate = chain.getThisObject();
                        try {
                            Object viewObj = ReflectUtil.getField(delegate, "view");
                            if (viewObj instanceof View) {
                                Object bigObj = ReflectUtil.getField(viewObj, "bigIslandView");
                                if (bigObj instanceof View) {
                                    cancelViewFolme(pluginCl, (View) bigObj);
                                }
                                if (isCollapseToBig) {
                                    // Render collapsing island above any old island sinking underneath (z=0)
                                    Object bgObj = ReflectUtil.getField(viewObj, "backgroundView");
                                    if (bgObj instanceof View) {
                                        View bgView = (View) bgObj;
                                        bgView.setZ(3.0f);
                                        bgView.bringToFront();
                                    }
                                }
                            }
                        } catch (Throwable ignored) {
                        }
                        int prevMode = ANIM_OVERRIDE_MODE.get();
                        Object prevDel = ANIM_OVERRIDE_DELEGATE.get();
                        ANIM_OVERRIDE_MODE.set(ANIM_MODE_EXPAND_COLLAPSE);
                        ANIM_OVERRIDE_DELEGATE.set(delegate);
                        try {
                            return chain.proceed();
                        } finally {
                            ANIM_OVERRIDE_MODE.set(prevMode);
                            if (prevDel == null) ANIM_OVERRIDE_DELEGATE.remove();
                            else ANIM_OVERRIDE_DELEGATE.set(prevDel);
                        }
                    });
                    expandWrapped++;
                }
            }

            // Override getCutoutAnimState():
            //  - In ANIM_MODE_PAD_SLIDE_OFF / ANIM_MODE_PAD_SLIDE_IN: return A16 getSlideOffAnimStatePad()
            //    so expanded cards slide straight up/down at screen center instead of flying over the date.
            //  - Otherwise: set BIG_ISLAND_SCALE -> 0.8f (exact A16 getBigIslandHiddenAnimState L1293).
            // Override getHiddenAnimState() in ANIM_MODE_PAD_EXP_TO_HIDDEN so expanded->hidden never
            // shrinks into a non-existent phone small-island circle or covers the visible date.
            // Override getExpandedAnimState(): BIG_ISLAND_SCALE -> height ratio (exact A16 L1336).
            try {
                Class<?> floatPropCls = ReflectUtil.loadClass(pluginCl, CLS_FLOAT_PROP);
                Method addFloatProp = ReflectUtil.findDeclaredMethod(
                        pluginCl, CLS_ANIM_STATE, "add", floatPropCls, float.class, long[].class);
                Object bigScaleProp = ReflectUtil.getStaticField(pluginCl, CLS_ANIM_DELEGATE, "BIG_ISLAND_SCALE");
                if (bigScaleProp != null) {
                    Method getCutoutState = ReflectUtil.findDeclaredMethod(
                            pluginCl, CLS_ANIM_DELEGATE, "getCutoutAnimState");
                    ReflectUtil.hookProtective(module, getCutoutState, chain -> {
                        try {
                            int mode = ANIM_OVERRIDE_MODE.get();
                            if (mode == ANIM_MODE_PAD_SLIDE_OFF || mode == ANIM_MODE_PAD_SLIDE_IN) {
                                Object slideOff = buildPadSlideOffAnimState(
                                        pluginCl, chain.getThisObject(), addFloatProp);
                                if (slideOff != null) {
                                    return slideOff;
                                }
                            }
                        } catch (Throwable ignored) {
                        }
                        Object animState = chain.proceed();
                        try {
                            Object baseObj = ReflectUtil.getField(chain.getThisObject(), "view");
                            if (animState != null && baseObj instanceof View
                                    && PadIslandBridge.isContentViewPadNoPropOnce(baseObj)) {
                                addFloatProp.invoke(animState, bigScaleProp, 0.8f, new long[0]);
                            }
                        } catch (Throwable ignored) {
                        }
                        return animState;
                    });

                    Method getHiddenState = ReflectUtil.findDeclaredMethod(
                            pluginCl, CLS_ANIM_DELEGATE, "getHiddenAnimState");
                    ReflectUtil.hookProtective(module, getHiddenState, chain -> {
                        try {
                            int mode = ANIM_OVERRIDE_MODE.get();
                            Object delegate = chain.getThisObject();
                            Object baseObj = ReflectUtil.getField(delegate, "view");
                            View baseView = baseObj instanceof View ? (View) baseObj : null;
                            if (mode == ANIM_MODE_PAD_EXP_TO_HIDDEN) {
                                if (hasOtherBigIsland(delegate, baseView)) {
                                    // Another island is taking over the top-left pill (date is hiding):
                                    // shrink underneath it at z=0 (matches A16 getHiddenAnimStatePad).
                                    ANIM_OVERRIDE_MODE.set(ANIM_MODE_NONE);
                                    try {
                                        Object cutoutState = ReflectUtil.invoke(delegate, "getCutoutAnimState");
                                        if (cutoutState != null) {
                                            if (baseView != null) {
                                                Object bgObj = ReflectUtil.getField(baseView, "backgroundView");
                                                if (bgObj instanceof View) ((View) bgObj).setZ(0.0f);
                                            }
                                            return cutoutState;
                                        }
                                    } finally {
                                        ANIM_OVERRIDE_MODE.set(ANIM_MODE_PAD_EXP_TO_HIDDEN);
                                    }
                                } else {
                                    Object slideOff = buildPadSlideOffAnimState(
                                            pluginCl, delegate, addFloatProp);
                                    if (slideOff != null) {
                                        return slideOff;
                                    }
                                }
                            } else if (baseView != null && PadIslandBridge.isContentViewPadNoPropOnce(baseView)) {
                                // Never park hidden Pad islands at phone center-right smallIsland coords
                                // (e.g. hiddenChangedAnimation while target app is open).
                                int prev = ANIM_OVERRIDE_MODE.get();
                                ANIM_OVERRIDE_MODE.set(ANIM_MODE_NONE);
                                try {
                                    Object cutoutState = ReflectUtil.invoke(delegate, "getCutoutAnimState");
                                    if (cutoutState != null) {
                                        Object bgObj = ReflectUtil.getField(baseView, "backgroundView");
                                        if (bgObj instanceof View) ((View) bgObj).setZ(0.0f);
                                        return cutoutState;
                                    }
                                } finally {
                                    ANIM_OVERRIDE_MODE.set(prev);
                                }
                            }
                        } catch (Throwable ignored) {
                        }
                        return chain.proceed();
                    });

                    Method getExpState = ReflectUtil.findDeclaredMethod(
                            pluginCl, CLS_ANIM_DELEGATE, "getExpandedAnimState");
                    ReflectUtil.hookProtective(module, getExpState, chain -> {
                        Object animState = chain.proceed();
                        try {
                            Object delegate = chain.getThisObject();
                            Object baseObj = ReflectUtil.getField(delegate, "view");
                            if (animState != null && baseObj instanceof View
                                    && PadIslandBridge.isContentViewPadNoPropOnce(baseObj)) {
                                int expH = ReflectUtil.getIntField(baseObj, "expandedViewHeight", 0);
                                int islH = ReflectUtil.getIntField(baseObj, "islandViewHeight", 0);
                                if (expH > 0 && islH > 0) {
                                    addFloatProp.invoke(animState, bigScaleProp,
                                            ((float) expH) / ((float) islH), new long[0]);
                                }
                            }
                        } catch (Throwable ignored) {
                        }
                        return animState;
                    });
                }
            } catch (Throwable t) {
                module.log(Log.WARN, TAG, "hook getCutout/Hidden/ExpandedAnimState fix failed", t);
            }

            Class<?> floatPropCls = ReflectUtil.loadClass(pluginCl, CLS_FLOAT_PROP);
            Class<?> easeCls = ReflectUtil.loadClass(pluginCl, CLS_EASE_STYLE);
            Method setEase = ReflectUtil.findDeclaredMethod(pluginCl, CLS_ANIM_CONFIG, "setEase", easeCls);
            // Inside doBigIslandAnim on Pad, drop A15's hardcoded FolmeEase.cubicOut(300L) so
            // areaLeft/areaRight/bigContainer inherit Folme's default spring (matching A16/OS4 and
            // synchronizing 1:1 with DynamicIslandAnimationDelegate.bigIslandChangedAnimation).
            ReflectUtil.hookProtective(module, setEase, chain -> {
                if (Boolean.TRUE.equals(IN_DO_BIG_ISLAND_ANIM.get())) {
                    return chain.getThisObject();
                }
                return chain.proceed();
            });

            Method setSpec4 = ReflectUtil.findDeclaredMethod(
                    pluginCl, CLS_ANIM_CONFIG, "setSpecial",
                    floatPropCls, easeCls, long.class, float[].class);

            Method setSpec3 = ReflectUtil.findDeclaredMethod(
                    pluginCl, CLS_ANIM_CONFIG, "setSpecial", floatPropCls, easeCls, float[].class);
            ReflectUtil.hookProtective(module, setSpec3, chain -> {
                try {
                    int mode = ANIM_OVERRIDE_MODE.get();
                    if (mode != ANIM_MODE_NONE) {
                        Object delegate = ANIM_OVERRIDE_DELEGATE.get();
                        if (mode == ANIM_MODE_FAST_HIDE && delegate != null) {
                            Object alphaEase = ReflectUtil.getField(delegate, "ALPHA_EASE");
                            if (alphaEase != null) {
                                invokeSafe(setEase, chain.getThisObject(), alphaEase);
                                Object[] args = chain.getArgs().toArray();
                                args[1] = alphaEase;
                                return chain.proceed(args);
                            }
                        } else if (mode == ANIM_MODE_OVERLAP_HIDE && delegate != null) {
                            Object showEase = ReflectUtil.getField(delegate, "SHOW_EASE");
                            if (showEase != null) {
                                invokeSafe(setEase, chain.getThisObject(), showEase);
                                Object[] args = chain.getArgs().toArray();
                                args[1] = showEase;
                                return chain.proceed(args);
                            }
                        } else if (mode == ANIM_MODE_PAD_INIT_APPEAR && delegate != null) {
                            // Exact A16 initToBigIslandAnimation (L4506): 100ms delay with PAD_SHOW_EASE
                            // so the date (mPadClockView) visibly blurs & fades out first before the pill appears.
                            Object showEase = ReflectUtil.getField(delegate, "SHOW_EASE");
                            if (showEase != null) {
                                invokeSafe(setEase, chain.getThisObject(), showEase);
                                ANIM_OVERRIDE_MODE.set(ANIM_MODE_NONE);
                                try {
                                    Object res = invokeSafe(setSpec4, chain.getThisObject(),
                                            chain.getArg(0), showEase, 100L, chain.getArg(2));
                                    if (res != null) return res;
                                } finally {
                                    ANIM_OVERRIDE_MODE.set(mode);
                                }
                            }
                        } else if (mode == ANIM_MODE_PAD_TEMP_APPEAR && delegate != null) {
                            Object showEase = ReflectUtil.getField(delegate, "SHOW_EASE");
                            if (showEase != null) {
                                invokeSafe(setEase, chain.getThisObject(), showEase);
                                Object[] args = chain.getArgs().toArray();
                                args[1] = showEase;
                                return chain.proceed(args);
                            }
                        } else if (mode == ANIM_MODE_PAD_APP_RETURN && delegate != null) {
                            // Exact A16 Tablet appExpandedToBigIslandAnimation: SHOW_EASE + 50ms (or 0ms) delay
                            Object showEase = ReflectUtil.getField(delegate, "SHOW_EASE");
                            if (showEase != null) {
                                invokeSafe(setEase, chain.getThisObject(), showEase);
                                long delay = ANIM_OVERRIDE_DELAY_MS.get();
                                ANIM_OVERRIDE_MODE.set(ANIM_MODE_NONE);
                                try {
                                    Object res = invokeSafe(setSpec4, chain.getThisObject(),
                                            chain.getArg(0), showEase, delay, chain.getArg(2));
                                    if (res != null) return res;
                                } finally {
                                    ANIM_OVERRIDE_MODE.set(mode);
                                }
                            }
                        } else if ((mode == ANIM_MODE_PAD_SLIDE_OFF || mode == ANIM_MODE_PAD_EXP_TO_HIDDEN)
                                && delegate != null) {
                            // A15 supportShowElementAndFreeformAnim() returns false on A15 Pad launcher,
                            // causing expandedToDeleted/TempHidden/Hidden to degrade from SHOW_EASE (0.95, 0.35)
                            // to fast HIDDEN_EASE (1.0, 0.2). Restore A16's exact SHOW_EASE unless screen-lock.
                            if (!isToScreenLockNoAnim(delegate)) {
                                Object showEase = ReflectUtil.getField(delegate, "SHOW_EASE");
                                if (showEase != null) {
                                    Object[] args = chain.getArgs().toArray();
                                    args[1] = showEase;
                                    return chain.proceed(args);
                                }
                            }
                        } else if (mode == ANIM_MODE_PAD_SLIDE_IN && delegate != null) {
                            // Exact A16 initToExpandedAnimation on Tablet:
                            // CONTAINER_TRANS_Y uses EASE_FAST_OUT_SLOW_IN = bezier(0.4, 0.0, 0.2, 1.0, 250ms).
                            // Do not clobber special eases configured for other properties.
                            Object fastOutSlowIn = getOrCreateFastOutSlowInEase(pluginCl);
                            Object transYProp = ReflectUtil.getStaticField(
                                    pluginCl, CLS_ANIM_DELEGATE, "CONTAINER_TRANS_Y");
                            if (fastOutSlowIn != null && transYProp != null) {
                                invokeSafe(setEase, chain.getThisObject(), fastOutSlowIn);
                                if (chain.getArg(0) == transYProp) {
                                    Object[] args = chain.getArgs().toArray();
                                    args[1] = fastOutSlowIn;
                                    return chain.proceed(args);
                                }
                                ANIM_OVERRIDE_MODE.set(ANIM_MODE_NONE);
                                try {
                                    invokeSafe(setSpec3, chain.getThisObject(),
                                            transYProp, fastOutSlowIn, new float[0]);
                                } finally {
                                    ANIM_OVERRIDE_MODE.set(mode);
                                }
                            }
                        } else if (mode == ANIM_MODE_EXPAND_COLLAPSE && delegate != null) {
                            Object inEase = chain.getArg(1);
                            Object changeEase = ReflectUtil.getField(delegate, "CHANGE_EASE");
                            Object hiddenEase = ReflectUtil.getField(delegate, "HIDDEN_EASE");
                            Object replacement = null;
                            if (inEase != null && inEase == changeEase) {
                                replacement = getOrCreatePadChangeEase(pluginCl);
                            } else if (inEase != null && inEase == hiddenEase) {
                                replacement = ReflectUtil.getField(delegate, "ALPHA_EASE");
                            }
                            if (replacement != null) {
                                Object[] args = chain.getArgs().toArray();
                                args[1] = replacement;
                                return chain.proceed(args);
                            }
                        }
                    }
                } catch (Throwable ignored) {
                }
                return chain.proceed();
            });

            ReflectUtil.hookProtective(module, setSpec4, chain -> {
                try {
                    int mode = ANIM_OVERRIDE_MODE.get();
                    if (mode == ANIM_MODE_FAST_HIDE) {
                        Object delegate = ANIM_OVERRIDE_DELEGATE.get();
                        Object alphaEase = delegate != null ? ReflectUtil.getField(delegate, "ALPHA_EASE") : null;
                        if (alphaEase != null) {
                            invokeSafe(setEase, chain.getThisObject(), alphaEase);
                            Object[] args = chain.getArgs().toArray();
                            args[1] = alphaEase;
                            args[2] = 0L; // eliminate phone 400ms punch-hole alpha delay
                            return chain.proceed(args);
                        }
                    } else if (mode == ANIM_MODE_PAD_INIT_APPEAR) {
                        Object delegate = ANIM_OVERRIDE_DELEGATE.get();
                        Object showEase = delegate != null ? ReflectUtil.getField(delegate, "SHOW_EASE") : null;
                        if (showEase != null) {
                            invokeSafe(setEase, chain.getThisObject(), showEase);
                            Object[] args = chain.getArgs().toArray();
                            args[1] = showEase;
                            args[2] = 100L; // match A16 L4506 100ms delay for date blur-out head start
                            return chain.proceed(args);
                        }
                    } else if (mode == ANIM_MODE_PAD_APP_RETURN) {
                        Object delegate = ANIM_OVERRIDE_DELEGATE.get();
                        Object showEase = delegate != null ? ReflectUtil.getField(delegate, "SHOW_EASE") : null;
                        if (showEase != null) {
                            invokeSafe(setEase, chain.getThisObject(), showEase);
                            Object[] args = chain.getArgs().toArray();
                            args[1] = showEase;
                            args[2] = ANIM_OVERRIDE_DELAY_MS.get();
                            return chain.proceed(args);
                        }
                    } else if (mode == ANIM_MODE_PAD_SLIDE_OFF || mode == ANIM_MODE_PAD_EXP_TO_HIDDEN) {
                        Object delegate = ANIM_OVERRIDE_DELEGATE.get();
                        if (delegate != null && !isToScreenLockNoAnim(delegate)) {
                            Object showEase = ReflectUtil.getField(delegate, "SHOW_EASE");
                            if (showEase != null) {
                                Object[] args = chain.getArgs().toArray();
                                args[1] = showEase;
                                return chain.proceed(args);
                            }
                        }
                    } else if (mode == ANIM_MODE_OVERLAP_HIDE || mode == ANIM_MODE_PAD_TEMP_APPEAR) {
                        Object delegate = ANIM_OVERRIDE_DELEGATE.get();
                        Object showEase = delegate != null ? ReflectUtil.getField(delegate, "SHOW_EASE") : null;
                        if (showEase != null) {
                            invokeSafe(setEase, chain.getThisObject(), showEase);
                            Object[] args = chain.getArgs().toArray();
                            args[1] = showEase;
                            args[2] = 0L; // smooth synchronized overlap / temp-show without phone delay
                            return chain.proceed(args);
                        }
                    }
                } catch (Throwable ignored) {
                }
                return chain.proceed();
            });

            module.log(Log.INFO, TAG, "hooked Pad anim curves (hide=" + hideWrapped
                    + ", appear=" + appearWrapped + ", expand/collapse=" + expandWrapped
                    + ", slideOff=" + slideOffWrapped + ", appReturn=" + appReturnWrapped + ")");
        } catch (Throwable t) {
            module.log(Log.WARN, TAG, "hook Pad anim curves failed", t);
        }
    }

    /**
     * Exact 1:1 port of A16 DynamicIslandAnimationDelegate.getSlideOffAnimStatePad():
     * keeps the expanded card centered at full opacity and translates it cleanly above the top edge
     * (CONTAINER_TRANS_Y = -getExpandedHeight()) instead of flying into the top-left date area.
     */
    private static Object buildPadSlideOffAnimState(ClassLoader pluginCl, Object delegate,
                                                    Method addFloatProp) {
        if (delegate == null) return null;
        try {
            Object expState = ReflectUtil.invoke(delegate, "getExpandedAnimState");
            Object expHeightObj = ReflectUtil.invoke(delegate, "getExpandedHeight");
            Object transYProp = ReflectUtil.getStaticField(pluginCl, CLS_ANIM_DELEGATE, "CONTAINER_TRANS_Y");
            if (expState == null || !(expHeightObj instanceof Number) || transYProp == null) {
                return null;
            }
            float slideOffY = -((Number) expHeightObj).floatValue();
            addFloatProp.invoke(expState, transYProp, slideOffY, new long[0]);
            View baseView = (View) ReflectUtil.getField(delegate, "view");
            if (baseView != null) {
                View bgView = (View) ReflectUtil.getField(baseView, "backgroundView");
                if (bgView != null) {
                    bgView.setZ(0.0f);
                }
            }
            return expState;
        } catch (Throwable ignored) {
            return null;
        }
    }

    /**
     * Exact port of A16 DynamicIslandAnimationDelegate.getMultiTopIslandAnimState(view) + setTo():
     * anchors appExpandedToBigIslandAnimation / miniWindowToBigIslandAnimation right at the top-left
     * Pad pill (1.1x settle-in when solo, 0.8x when another pill is showing) so returning from the
     * target app never flies in sideways from a stale phone/small-island coordinate.
     */
    private static void resetDelegateFolmeToPadAppReturn(ClassLoader pluginCl, Object delegate,
                                                         View baseView, boolean hasOtherBig) {
        if (delegate == null || baseView == null) return;
        int prevMode = ANIM_OVERRIDE_MODE.get();
        ANIM_OVERRIDE_MODE.set(ANIM_MODE_NONE);
        try {
            Object startState = ReflectUtil.invoke(delegate, "getCutoutAnimState");
            if (startState == null) return;

            if (!hasOtherBig) {
                int bigW = ReflectUtil.getIntField(baseView, "bigIslandViewWidth", 0);
                int bigH = ReflectUtil.getIntField(baseView, "islandViewHeight", 0);
                if (bigW > 0 && bigH > 0) {
                    PadIslandBridge.PadViewState st = PadIslandBridge.getState(baseView);
                    int bigX = ReflectUtil.getIntField(baseView, "bigIslandX", 0);
                    int left = bigX + (st != null ? st.padTransX : 0);
                    int top = ReflectUtil.getIntField(baseView, "islandViewMarginTop", 0);

                    Class<?> floatPropCls = ReflectUtil.loadClass(pluginCl, CLS_FLOAT_PROP);
                    Method addFloatProp = ReflectUtil.findDeclaredMethod(
                            pluginCl, CLS_ANIM_STATE, "add", floatPropCls, float.class, long[].class);
                    Object pStart = ReflectUtil.getStaticField(pluginCl, CLS_ANIM_DELEGATE, "CONTAINER_CLIP_START_PROGRESS");
                    Object pEnd = ReflectUtil.getStaticField(pluginCl, CLS_ANIM_DELEGATE, "CONTAINER_CLIP_END_PROGRESS");
                    Object pTop = ReflectUtil.getStaticField(pluginCl, CLS_ANIM_DELEGATE, "CONTAINER_CLIP_TOP_PROGRESS");
                    Object pBottom = ReflectUtil.getStaticField(pluginCl, CLS_ANIM_DELEGATE, "CONTAINER_CLIP_BOTTOM_PROGRESS");
                    Object pScale = ReflectUtil.getStaticField(pluginCl, CLS_ANIM_DELEGATE, "BIG_ISLAND_SCALE");

                    if (pStart != null) addFloatProp.invoke(startState, pStart, left - bigW * 0.05f, new long[0]);
                    if (pEnd != null) addFloatProp.invoke(startState, pEnd, (left + bigW) + bigW * 0.05f, new long[0]);
                    if (pTop != null) addFloatProp.invoke(startState, pTop, top - bigH * 0.05f, new long[0]);
                    if (pBottom != null) addFloatProp.invoke(startState, pBottom, (top + bigH) + bigH * 0.05f, new long[0]);
                    if (pScale != null) addFloatProp.invoke(startState, pScale, 1.1f, new long[0]);
                }
            }

            applyDelegateFolmeSetTo(pluginCl, delegate, startState);
        } catch (Throwable ignored) {
        } finally {
            ANIM_OVERRIDE_MODE.set(prevMode);
        }
    }

    private static void resetDelegateFolmeToCutout(ClassLoader pluginCl, Object delegate) {
        if (delegate == null) return;
        int prevMode = ANIM_OVERRIDE_MODE.get();
        ANIM_OVERRIDE_MODE.set(ANIM_MODE_NONE);
        try {
            Object cutoutState = ReflectUtil.invoke(delegate, "getCutoutAnimState");
            if (cutoutState != null) {
                applyDelegateFolmeSetTo(pluginCl, delegate, cutoutState);
            }
        } catch (Throwable ignored) {
        } finally {
            ANIM_OVERRIDE_MODE.set(prevMode);
        }
    }

    private static void applyDelegateFolmeSetTo(ClassLoader pluginCl, Object delegate, Object animState)
            throws Exception {
        Class<?> folmeObjCls = ReflectUtil.loadClass(pluginCl, "miuix.animation.FolmeObject");
        Method getFolme = ReflectUtil.findDeclaredMethod(pluginCl, CLS_FOLME_KT, "getFolme", folmeObjCls);
        Object folme = getFolme.invoke(null, delegate);
        if (folme == null || animState == null) return;
        Method setTo = ReflectUtil.findMethodInHierarchy(folme.getClass(), "setTo", Object.class);
        if (setTo != null) {
            setTo.invoke(folme, animState);
            return;
        }
        Object state = ReflectUtil.invoke(folme, "state");
        if (state != null) {
            Method stateSetTo = ReflectUtil.findMethodInHierarchy(state.getClass(), "setTo", Object.class);
            if (stateSetTo != null) {
                stateSetTo.invoke(state, animState);
            }
        }
    }

    private static boolean isDuplicateBigIslandAnim(PadIslandBridge.PadViewState st,
                                                    Object target, Object data, View bigContainer,
                                                    int leftW, int rightW, int totalW, boolean isFake) {
        long now = SystemClock.uptimeMillis();
        boolean canDedupe = ANIM_OVERRIDE_MODE.get() == ANIM_MODE_NONE
                && !isExpandedState(target)
                && !isLastStateExpanded(target);
        if (isFake) {
            Object prevData = st.lastFakeAnimData != null ? st.lastFakeAnimData.get() : null;
            View prevContainer = st.lastFakeAnimContainer != null ? st.lastFakeAnimContainer.get() : null;
            boolean dup = canDedupe
                    && (now - st.lastFakeAnimTimeMs < 250L)
                    && prevData == data
                    && prevContainer == bigContainer
                    && st.lastFakeAnimLeft == leftW
                    && st.lastFakeAnimRight == rightW
                    && st.lastFakeAnimTotal == totalW
                    && st.lastFakeAnimMargin == st.padMarginWidth
                    && st.lastFakeAnimTransX == st.padTransX;
            if (dup) return true;
            st.lastFakeAnimTimeMs = now;
            st.lastFakeAnimData = data != null ? new WeakReference<>(data) : null;
            st.lastFakeAnimContainer = bigContainer != null ? new WeakReference<>(bigContainer) : null;
            st.lastFakeAnimLeft = leftW;
            st.lastFakeAnimRight = rightW;
            st.lastFakeAnimTotal = totalW;
            st.lastFakeAnimMargin = st.padMarginWidth;
            st.lastFakeAnimTransX = st.padTransX;
            return false;
        }
        Object prevData = st.lastRealAnimData != null ? st.lastRealAnimData.get() : null;
        View prevContainer = st.lastRealAnimContainer != null ? st.lastRealAnimContainer.get() : null;
        boolean dup = canDedupe
                && (now - st.lastRealAnimTimeMs < 250L)
                && prevData == data
                && prevContainer == bigContainer
                && st.lastRealAnimLeft == leftW
                && st.lastRealAnimRight == rightW
                && st.lastRealAnimTotal == totalW
                && st.lastRealAnimMargin == st.padMarginWidth
                && st.lastRealAnimTransX == st.padTransX;
        if (dup) return true;
        st.lastRealAnimTimeMs = now;
        st.lastRealAnimData = data != null ? new WeakReference<>(data) : null;
        st.lastRealAnimContainer = bigContainer != null ? new WeakReference<>(bigContainer) : null;
        st.lastRealAnimLeft = leftW;
        st.lastRealAnimRight = rightW;
        st.lastRealAnimTotal = totalW;
        st.lastRealAnimMargin = st.padMarginWidth;
        st.lastRealAnimTransX = st.padTransX;
        return false;
    }

    private static void ensureBigIslandLayoutSync(View bigIslandView, Object contentView) {
        if (bigIslandView == null || contentView == null) return;
        if (LAYOUT_SYNCED_BIG_VIEWS.add(bigIslandView)) {
            final WeakReference<Object> contentRef = new WeakReference<>(contentView);
            bigIslandView.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or_, ob) -> {
                if (l == ol && r == or_) return;
                Object cv = contentRef.get();
                if (cv == null || !PadIslandBridge.isContentViewPadNoPropOnce(cv)) return;
                Object delegate = ReflectUtil.getField(cv, "animatorDelegate");
                if (delegate != null) {
                    syncViewTranslationToClipCenter(delegate, true);
                }
            });
        }
    }

    private static boolean syncViewTranslationToClipCenter(Object delegate, boolean forBigIsland) {
        try {
            if (delegate == null) return false;
            View baseView = (View) ReflectUtil.getField(delegate, "view");
            if (baseView == null || !PadIslandBridge.isContentViewPadNoPropOnce(baseView)) return false;

            float clipStart = ReflectUtil.getFloatField(delegate, "containerClipStartProgress", 0f);
            float clipEnd = ReflectUtil.getFloatField(delegate, "containerClipEndProgress", 0f);
            if (clipEnd <= clipStart) return false;

            View target = (View) ReflectUtil.getField(baseView, forBigIsland ? "bigIslandView" : "expandedView");
            if (target == null) return false;

            float tx;
            if (forBigIsland) {
                ensureBigIslandLayoutSync(target, baseView);
                float bigScale = ReflectUtil.getFloatField(delegate, "bigIslandScale", 1.0f);
                boolean anchorEdge = !isExpandedState(baseView)
                        && Math.abs(bigScale - 1.0f) < 0.002f
                        && target.getWidth() > 0;
                if (anchorEdge) {
                    // Lock the pill's start edge directly to clipStart (or end edge to clipEnd in RTL)
                    // so width changes never cause the left icon/text to drift or clip during resize.
                    tx = ReflectUtil.isRtl(baseView.getContext())
                            ? (clipEnd - target.getRight())
                            : (clipStart - target.getLeft());
                } else {
                    int viewW = baseView.getWidth();
                    float screenCenter = (viewW > 0 ? viewW : ReflectUtil.getScreenWidth(baseView.getContext())) * 0.5f;
                    tx = ((clipStart + clipEnd) * 0.5f) - screenCenter;
                }
                target.setTranslationX(tx);
            } else {
                int viewW = baseView.getWidth();
                float screenCenter = (viewW > 0 ? viewW : ReflectUtil.getScreenWidth(baseView.getContext())) * 0.5f;
                tx = ((clipStart + clipEnd) * 0.5f) - screenCenter;
                target.setTranslationX(tx);
                View miniBar = (View) ReflectUtil.getField(baseView, "miniBar");
                if (miniBar != null) {
                    miniBar.setTranslationX(tx);
                }
            }
            return true;
        } catch (Throwable ignored) {
            return false;
        }
    }

    /**
     * Dynamically tracks miniBar.translationY against containerClipBottomProgress during
     * Expanded -> Expanded resize animations. A15 DynamicIslandAnimationController.onStateChange
     * only calls updateExpandedViewMiniBar when entering/exiting Expanded (XOR), and A15
     * DynamicIslandWindowView.updateDynamicIslandView omits A16's updateMiniBarTranslation call,
     * leaving miniBar stuck at the old card bottom whenever an expanded card resizes.
     */
    private static void syncExpandedMiniBarY(Object delegate) {
        try {
            if (delegate == null) return;
            if (ReflectUtil.getBooleanField(delegate, "islandFreeformAnimRunning", false)) return;
            Object baseView = ReflectUtil.getField(delegate, "view");
            if (baseView == null) return;
            Object state = ReflectUtil.getField(baseView, "state");
            Object lastState = ReflectUtil.getField(baseView, "lastState");
            if (!isExactExpandedState(state) || !isExactExpandedState(lastState)) return;

            float clipBottom = ReflectUtil.getFloatField(delegate, "containerClipBottomProgress", 0f);
            int marginTop = ReflectUtil.getIntField(baseView, "islandViewMarginTop", 0);
            float visibleHeight = clipBottom - marginTop;
            if (visibleHeight > 0f) {
                syncMiniBarVerticalPosition(baseView, visibleHeight);
            }
        } catch (Throwable ignored) {
        }
    }

    private static void syncMiniBarAfterExpandedSizeUpdate(View self) {
        if (self == null) return;
        int expH = ReflectUtil.getIntField(self, "expandedViewHeight", 0);
        if (expH <= 0) return;

        if (CLS_FAKE_VIEW.equals(self.getClass().getName())) {
            syncMiniBarVerticalPosition(self, expH);
            return;
        }

        Object fakeView = ReflectUtil.getField(self, "fakeView");
        if (fakeView != null) {
            syncMiniBarVerticalPosition(fakeView, expH);
        }

        Object state = ReflectUtil.getField(self, "state");
        if (!isExactExpandedState(state)) {
            syncMiniBarVerticalPosition(self, expH);
            return;
        }

        // In Expanded state, updateDynamicIslandView invokes expandedChangedAnimation synchronously
        // in the same Looper message. Defer snap to the next message so animated resizes glide
        // smoothly via syncExpandedMiniBarY, while non-animated resizes (e.g. onConfigChanged)
        // still resync immediately without jumping early.
        PadIslandBridge.PadViewState st = PadIslandBridge.getOrCreateState(self);
        st.expandedResizeAnimStarted = false;
        self.post(() -> {
            if (!st.expandedResizeAnimStarted) {
                int curH = ReflectUtil.getIntField(self, "expandedViewHeight", 0);
                if (curH > 0) {
                    syncMiniBarVerticalPosition(self, curH);
                }
            }
        });
    }

    private static void syncMiniBarVerticalPosition(Object baseView, float visibleExpandedHeight) {
        if (baseView == null || visibleExpandedHeight <= 0f) return;
        if (isTrackingMiniWindow(baseView)) return;
        View miniBar = (View) ReflectUtil.getField(baseView, "miniBar");
        if (miniBar == null) return;

        float marginBottom = ReflectUtil.getFloatField(baseView, "miniBarMarginBottom", 0f);
        float barHeight = ReflectUtil.getFloatField(baseView, "miniBarHeight", 0f);
        if (barHeight <= 0f) {
            barHeight = miniBar.getMeasuredHeight();
        }
        float targetY = visibleExpandedHeight - marginBottom - barHeight;
        if (targetY < 0f) targetY = 0f;
        if (Math.abs(miniBar.getTranslationY() - targetY) > 0.25f) {
            miniBar.setTranslationY(targetY);
        }
    }

    private static boolean isTrackingMiniWindow(Object baseView) {
        if (baseView == null) return false;
        Object fake = ReflectUtil.getField(baseView, "fakeView");
        if (fake == null && CLS_FAKE_VIEW.equals(baseView.getClass().getName())) {
            fake = baseView;
        }
        if (fake == null) return false;
        Object flow = ReflectUtil.invoke(fake, "getTrackingToOpenMW");
        if (flow == null) return false;
        return Boolean.TRUE.equals(ReflectUtil.invoke(flow, "getValue"));
    }

    private static boolean isExactExpandedState(Object state) {
        return state != null && "Expanded".equals(state.getClass().getSimpleName());
    }

    private static void hookCutoutBound(XposedModule module, ClassLoader pluginCl,
                                        String methodName, int edgeIndex) {
        try {
            Method m = ReflectUtil.findDeclaredMethod(pluginCl, CLS_ANIM_DELEGATE, methodName);
            ReflectUtil.hookProtective(module, m, chain -> {
                try {
                    Object delegate = chain.getThisObject();
                    Object viewObj = ReflectUtil.getField(delegate, "view");
                    if (viewObj instanceof View && PadIslandBridge.isContentViewPadNoPropOnce(viewObj)) {
                        View baseView = (View) viewObj;
                        int bigW = ReflectUtil.getIntField(baseView, "bigIslandViewWidth", 0);
                        int bigH = ReflectUtil.getIntField(baseView, "islandViewHeight", 0);
                        if (bigW > 0 && bigH > 0) {
                            PadIslandBridge.PadViewState st = PadIslandBridge.getState(baseView);
                            int bigX = ReflectUtil.getIntField(baseView, "bigIslandX", 0);
                            int left = bigX + (st != null ? st.padTransX : 0);
                            int top = ReflectUtil.getIntField(baseView, "islandViewMarginTop", 0);
                            switch (edgeIndex) {
                                case 0: return left + bigW * 0.1f;
                                case 1: return (left + bigW) - bigW * 0.1f;
                                case 2: return top + bigH * 0.1f;
                                case 3: return (top + bigH) - bigH * 0.1f;
                            }
                        }
                    }
                } catch (Throwable ignored) {
                }
                return chain.proceed();
            });
        } catch (Throwable t) {
            module.log(Log.WARN, TAG, "hook DynamicIslandAnimationDelegate." + methodName + " failed", t);
        }
    }

    /**
     * Disables OLED anti-burn-in periodic X/Y pixel shifting on tablets (A15 AvoidScreenBurnInHelper
     * lacked an IS_TABLET check, causing the left-side Pad pill to drift over time).
     */
    private static void hookDisableBurnInShift(XposedModule module, ClassLoader pluginCl) {
        try {
            Class<?> contentViewCls = ReflectUtil.loadClass(pluginCl, CLS_CONTENT_VIEW);
            Method start = ReflectUtil.findDeclaredMethod(pluginCl, CLS_BURN_IN_HELPER, "start");
            ReflectUtil.hookProtective(module, start, chain -> null);

            Method updateView = ReflectUtil.findDeclaredMethod(
                    pluginCl, CLS_BURN_IN_HELPER, "updateViewForAvoidingScreenBurnIn",
                    contentViewCls, int.class);
            ReflectUtil.hookProtective(module, updateView, chain -> null);

            Method tx = ReflectUtil.findDeclaredMethod(
                    pluginCl, CLS_BURN_IN_HELPER, "updateTranslationX",
                    contentViewCls, boolean.class);
            ReflectUtil.hookProtective(module, tx, chain -> null);

            Method ty = ReflectUtil.findDeclaredMethod(
                    pluginCl, CLS_BURN_IN_HELPER, "updateTranslationY",
                    contentViewCls, boolean.class);
            ReflectUtil.hookProtective(module, ty, chain -> null);

            Method fade = ReflectUtil.findDeclaredMethod(pluginCl, CLS_BURN_IN_HELPER, "fadeBackground");
            ReflectUtil.hookProtective(module, fade, chain -> null);

            module.log(Log.INFO, TAG, "hooked AvoidScreenBurnInHelper (disabled on Pad)");
        } catch (Throwable t) {
            module.log(Log.WARN, TAG, "hook AvoidScreenBurnInHelper failed", t);
        }
    }

    private static void hookStateAndInteraction(XposedModule module, ClassLoader pluginCl) {
        // 1) SmallIslandStateHandler: skip small island slot on Tablet (exact A16 L82 & L130)
        try {
            Class<?> contentViewCls = ReflectUtil.loadClass(pluginCl, CLS_CONTENT_VIEW);
            Method handleReplaced = ReflectUtil.findDeclaredMethod(
                    pluginCl, CLS_SMALL_HANDLER, "handleReplacedState",
                    contentViewCls, ArrayList.class, Boolean.class);
            ReflectUtil.hookProtective(module, handleReplaced, chain -> {
                try {
                    Object self = chain.getThisObject();
                    Object view = chain.getArg(0);
                    if (view != null) {
                        Object state = ReflectUtil.getField(view, "state");
                        boolean tempShow = state != null
                                && Boolean.TRUE.equals(ReflectUtil.invoke(state, "getTempShow"));
                        if (tempShow) {
                            return chain.proceed();
                        }
                        Object next = ReflectUtil.invoke(self, "getNext");
                        if (next != null) {
                            Method nextReplaced = ReflectUtil.findMethodInHierarchy(
                                    next.getClass(), "handleReplacedState",
                                    contentViewCls, ArrayList.class, Boolean.class);
                            if (nextReplaced != null) {
                                invokeSafe(nextReplaced, next, view, chain.getArg(1), chain.getArg(2));
                            }
                        }
                    }
                    return null;
                } catch (Throwable t) {
                    module.log(Log.WARN, TAG, "SmallIslandStateHandler.handleReplacedState fallback", t);
                    return chain.proceed();
                }
            });

            Method handleFillIn = ReflectUtil.findDeclaredMethod(
                    pluginCl, CLS_SMALL_HANDLER, "handleFillInState", ArrayList.class);
            ReflectUtil.hookProtective(module, handleFillIn, chain -> {
                try {
                    Object self = chain.getThisObject();
                    Object next = ReflectUtil.invoke(self, "getNext");
                    if (next != null) {
                        Method nextFill = ReflectUtil.findMethodInHierarchy(
                                next.getClass(), "handleFillInState", ArrayList.class);
                        if (nextFill != null) {
                            return invokeSafe(nextFill, next, chain.getArg(0));
                        }
                    }
                    return null;
                } catch (Throwable t) {
                    module.log(Log.WARN, TAG, "SmallIslandStateHandler.handleFillInState fallback", t);
                    return chain.proceed();
                }
            });
            module.log(Log.INFO, TAG, "hooked SmallIslandStateHandler (disabled on Pad)");
        } catch (Throwable t) {
            module.log(Log.ERROR, TAG, "hook SmallIslandStateHandler failed", t);
        }

        // 2) BigIslandStateHandler.setCurrent & handleFillInState:
        //    track active Pad island for status bar stretch sync, and pop promoted hidden item
        //    since SmallIslandStateHandler is bypassed on Tablet (exact A16 L199-214).
        try {
            Class<?> contentViewCls = ReflectUtil.loadClass(pluginCl, CLS_CONTENT_VIEW);
            Method setCurrent = ReflectUtil.findDeclaredMethod(
                    pluginCl, CLS_BIG_HANDLER, "setCurrent", contentViewCls);
            ReflectUtil.hookProtective(module, setCurrent, chain -> {
                Object ret = chain.proceed();
                try {
                    PadIslandBridge.onActiveBigIslandChanged(chain.getArg(0));
                } catch (Throwable ignored) {
                }
                return ret;
            });

            Method bigFillIn = ReflectUtil.findDeclaredMethod(
                    pluginCl, CLS_BIG_HANDLER, "handleFillInState", ArrayList.class);
            ReflectUtil.hookProtective(module, bigFillIn, chain -> {
                Object self = chain.getThisObject();
                Object arg0 = chain.getArg(0);
                @SuppressWarnings("unchecked")
                ArrayList<Object> hiddenList = arg0 instanceof ArrayList ? (ArrayList<Object>) arg0 : null;
                Object promoted = chain.proceed();
                try {
                    if (promoted != null && isDeletedState(promoted)) {
                        PadIslandBridge.onContentViewDeleted(promoted);
                        if (hiddenList != null && !hiddenList.isEmpty() && hiddenList.get(0) == promoted) {
                            hiddenList.remove(0);
                        }
                        if (hiddenList != null) {
                            while (!hiddenList.isEmpty()) {
                                Object head = hiddenList.get(0);
                                if (head == null || isDeletedState(head)) {
                                    PadIslandBridge.onContentViewDeleted(head);
                                    hiddenList.remove(0);
                                } else {
                                    break;
                                }
                            }
                        }
                        Method sc = ReflectUtil.findMethodInHierarchy(
                                self.getClass(), "setCurrent", contentViewCls);
                        if (sc != null) invokeSafe(sc, self, new Object[]{null});

                        if (hiddenList != null && !hiddenList.isEmpty()) {
                            promoted = chain.proceed(new Object[]{hiddenList});
                            if (promoted != null && isDeletedState(promoted)) {
                                PadIslandBridge.onContentViewDeleted(promoted);
                                if (sc != null) invokeSafe(sc, self, new Object[]{null});
                                return null;
                            }
                        } else {
                            return null;
                        }
                    }
                    if (promoted != null && hiddenList != null && !hiddenList.isEmpty()
                            && hiddenList.get(0) == promoted) {
                        hiddenList.remove(0);
                        Object smallNext = ReflectUtil.invoke(self, "getNext");
                        Object hiddenNext = smallNext != null ? ReflectUtil.invoke(smallNext, "getNext") : null;
                        if (hiddenNext != null) {
                            Method hf = ReflectUtil.findMethodInHierarchy(
                                    hiddenNext.getClass(), "handleFillInState", ArrayList.class);
                            if (hf != null) invokeSafe(hf, hiddenNext, hiddenList);
                        }
                    }
                } catch (Throwable t) {
                    module.log(Log.WARN, TAG, "BigIslandStateHandler.handleFillInState error", t);
                }
                return promoted;
            });
            module.log(Log.INFO, TAG, "hooked BigIslandStateHandler");
        } catch (Throwable t) {
            module.log(Log.ERROR, TAG, "hook BigIslandStateHandler failed", t);
        }

        // 3) DynamicIslandWindowState: disable swipe & phone desktop animation on Tablet (A16 L197 & L322)
        try {
            Method canSwipe = ReflectUtil.findDeclaredMethod(pluginCl, CLS_WINDOW_STATE, "canSwipe");
            ReflectUtil.hookProtective(module, canSwipe, chain -> Boolean.FALSE);

            Method adaptDesktop = ReflectUtil.findDeclaredMethod(
                    pluginCl, CLS_WINDOW_STATE, "isAdaptDesktopAnimation", Context.class);
            ReflectUtil.hookProtective(module, adaptDesktop, chain -> Boolean.FALSE);
            module.log(Log.INFO, TAG, "hooked DynamicIslandWindowState");
        } catch (Throwable t) {
            module.log(Log.WARN, TAG, "hook DynamicIslandWindowState failed", t);
        }

        // 3b) SwipeEventCoordinator.handleSwipe: disable capsule horizontal drag animation on Tablet
        //     (exact A16 !IS_TABLET guard, also covering HiddenStateHandler fallback when not dragging Expanded).
        //     Without this, A15 ACTION_MOVE still runs BigIslandStateHandler.onSwipe -> onSwipeBigToHiddenAnimation
        //     (shrinking/shifting/fading the pill and squashing left/right areas), and ACTION_UP returns early
        //     without resetSwipe() when drag exceeds swipeThreshold because canSwipe() is false, leaving the
        //     capsule permanently stuck mid-swipe.
        try {
            Method handleSwipe = ReflectUtil.findDeclaredMethod(
                    pluginCl, CLS_SWIPE_COORDINATOR, "handleSwipe",
                    float.class, float.class, boolean.class, ArrayList.class);
            ReflectUtil.hookProtective(module, handleSwipe, chain -> {
                try {
                    if (!Boolean.TRUE.equals(chain.getArg(2))) {
                        return null;
                    }
                    Object expHandler = ReflectUtil.invoke(chain.getThisObject(), "getExpandedStateHandler");
                    Object curExpanded = expHandler != null ? ReflectUtil.invoke(expHandler, "getCurrent") : null;
                    if (curExpanded == null) {
                        return null;
                    }
                } catch (Throwable ignored) {
                }
                return chain.proceed();
            });
            module.log(Log.INFO, TAG, "hooked SwipeEventCoordinator.handleSwipe (disabled non-expanded swipe on Pad)");
        } catch (Throwable t) {
            module.log(Log.WARN, TAG, "hook SwipeEventCoordinator.handleSwipe failed", t);
        }

        // 4) DynamicIslandTouchInteractor.performLongClick: consume long-click on BigIsland (A16 L595)
        try {
            Method longClick = ReflectUtil.findDeclaredMethod(
                    pluginCl, CLS_TOUCH_INTERACTOR, "performLongClick");
            ReflectUtil.hookProtective(module, longClick, chain -> {
                try {
                    boolean downInBig = ReflectUtil.getBooleanField(
                            chain.getThisObject(), "downInBigIsland", false);
                    if (downInBig) {
                        return Boolean.TRUE;
                    }
                } catch (Throwable ignored) {
                }
                return chain.proceed();
            });
            module.log(Log.INFO, TAG, "hooked DynamicIslandTouchInteractor.performLongClick");
        } catch (Throwable t) {
            module.log(Log.WARN, TAG, "hook DynamicIslandTouchInteractor.performLongClick failed", t);
        }
    }

    private static boolean isDeletedState(Object contentView) {
        if (contentView == null) return false;
        Object state = ReflectUtil.getField(contentView, "state");
        return state != null && "Deleted".equals(state.getClass().getSimpleName());
    }

    private static void hookConfigChanged(XposedModule module, ClassLoader pluginCl) {
        try {
            Method onConfig = ReflectUtil.findDeclaredMethod(
                    pluginCl, CLS_WINDOW_VIEW_CTRL, "onConfigChanged", Configuration.class);
            ReflectUtil.hookProtective(module, onConfig, chain -> {
                Object ret = chain.proceed();
                try {
                    Object windowView = ReflectUtil.invoke(chain.getThisObject(), "getView");
                    Context fallbackCtx = windowView instanceof View ? ((View) windowView).getContext() : null;
                    PadIslandBridge.refreshPadExpandedWidth(fallbackCtx);
                    Object list = ReflectUtil.getField(windowView, "contentViewList");
                    if (list instanceof Iterable) {
                        for (Object item : (Iterable<?>) list) {
                            if (item instanceof View) {
                                applyPadBigIslandY((View) item);
                            }
                        }
                    }
                    PadIslandBridge.refreshTrackedContentViews();
                    Object coordinator = ReflectUtil.getField(windowView, "eventCoordinator");
                    if (coordinator != null) {
                        ReflectUtil.invoke(coordinator, "updateWindowHeight");
                        ReflectUtil.invoke(coordinator, "updateTouchRegion");
                    }
                } catch (Throwable t) {
                    module.log(Log.WARN, TAG, "onConfigChanged refresh error", t);
                }
                return ret;
            });
            module.log(Log.INFO, TAG, "hooked DynamicIslandWindowViewController.onConfigChanged");
        } catch (Throwable t) {
            module.log(Log.WARN, TAG, "hook DynamicIslandWindowViewController.onConfigChanged failed", t);
        }
    }

    private static boolean isBigOrDeletedOrHidden(Object state) {
        if (state == null) return false;
        String name = state.getClass().getSimpleName();
        return "BigIsland".equals(name) || "Deleted".equals(name) || "Hidden".equals(name);
    }

    private static boolean isExpandedState(Object contentView) {
        Object state = ReflectUtil.getField(contentView, "state");
        return state != null && state.getClass().getSimpleName().contains("Expanded");
    }

    private static boolean isLastStateExpanded(Object contentView) {
        Object state = ReflectUtil.getField(contentView, "lastState");
        return state != null && state.getClass().getSimpleName().contains("Expanded");
    }

    /**
     * Prevents DynamicIslandEventCoordinator.updateWindowHeightAnimStart from temporarily
     * expanding the overlay window from height 0 to full screen height whenever a background
     * notification/media/timer update fires while a Pad persistent pill is already temp-hidden
     * (e.g. fullscreen immersive mode).
     */
    private static void hookImmersiveFlickerGuard(XposedModule module, ClassLoader pluginCl) {
        try {
            Class<?> contentViewCls = ReflectUtil.loadClass(pluginCl, CLS_CONTENT_VIEW);
            Method updateWinAnimStart = ReflectUtil.findDeclaredMethod(
                    pluginCl, CLS_EVENT_COORDINATOR, "updateWindowHeightAnimStart",
                    boolean.class, contentViewCls);
            ReflectUtil.hookProtective(module, updateWinAnimStart, chain -> {
                try {
                    boolean needExpand = Boolean.TRUE.equals(chain.getArg(0));
                    if (!needExpand) {
                        Object coord = chain.getThisObject();
                        Object view = chain.getArg(1);
                        int collapseCount = ReflectUtil.getIntField(coord, "collapseAnimationRunningCount", 0);
                        if (collapseCount <= 0 && getCurrentWindowHeightValue(coord) == 0) {
                            Object bigHandler = ReflectUtil.getField(coord, "bigIslandStateHandler");
                            Object curTempShow = bigHandler != null
                                    ? ReflectUtil.invoke(bigHandler, "getCurrentTempShow") : null;
                            Object curBig = bigHandler != null
                                    ? ReflectUtil.invoke(bigHandler, "getCurrent") : null;
                            if (curTempShow == null
                                    && curBig != null
                                    && PadIslandBridge.isContentViewPadNoPropOnce(curBig)
                                    && PadIslandBridge.isContentViewTempHidden(curBig)
                                    && !isExpandedState(view)
                                    && !isLastStateExpanded(view)
                                    && !isCoordinatorTempHiddenChanging(coord)) {
                                return null;
                            }
                        }
                    }
                } catch (Throwable ignored) {
                }
                return chain.proceed();
            });
            module.log(Log.INFO, TAG, "hooked DynamicIslandEventCoordinator.updateWindowHeightAnimStart (immersive flicker guard)");
        } catch (Throwable t) {
            module.log(Log.WARN, TAG, "hook updateWindowHeightAnimStart failed", t);
        }
    }

    private static int getCurrentWindowHeightValue(Object coordinator) {
        if (coordinator == null) return -1;
        Object stateFlow = ReflectUtil.getField(coordinator, "_state");
        if (stateFlow == null) return -1;
        Object val = ReflectUtil.invoke(stateFlow, "getValue");
        return val instanceof Number ? ((Number) val).intValue() : -1;
    }

    private static boolean isCoordinatorTempHiddenChanging(Object coordinator) {
        if (coordinator == null) return false;
        Object ws = ReflectUtil.invoke(coordinator, "getWindowState");
        if (ws == null) {
            ws = ReflectUtil.getField(coordinator, "dynamicIslandWindowState");
        }
        return ws != null && Boolean.TRUE.equals(ReflectUtil.invoke(ws, "getTempHiddenChange"));
    }

    private static boolean isTempHiddenChanging(Object delegate, Object contentView) {
        Object ws = contentView != null ? ReflectUtil.invoke(contentView, "getWindowState") : null;
        if (ws == null && delegate != null) {
            Object animCtrl = ReflectUtil.getField(delegate, "dynamicIslandAnimController");
            if (animCtrl != null) {
                ws = ReflectUtil.invoke(animCtrl, "getDynamicIslandWindowState");
            }
        }
        return ws != null && Boolean.TRUE.equals(ReflectUtil.invoke(ws, "getTempHiddenChange"));
    }

    private static boolean shouldSuppressTempHiddenVisible(Object delegate, Object targetView) {
        if (!(targetView instanceof View)) return false;
        if (!PadIslandBridge.isContentViewPadNoPropOnce(targetView)) return false;
        if (!PadIslandBridge.isContentViewTempHidden(targetView)) return false;
        if (isExpandedState(targetView)) return false;
        if (isTempHiddenChanging(delegate, targetView)) return false;
        View v = (View) targetView;
        Object lastState = ReflectUtil.getField(targetView, "lastState");
        if (lastState != null && "Init".equals(lastState.getClass().getSimpleName())) {
            return true;
        }
        float containerAlpha = ReflectUtil.getFloatField(delegate, "containerAlpha", 1.0f);
        if (v.getAlpha() <= 0.02f && containerAlpha <= 0.02f) {
            return true;
        }
        float containerTransY = ReflectUtil.getFloatField(delegate, "containerTransY", 0.0f);
        return v.getVisibility() != View.VISIBLE && containerTransY <= -10.0f;
    }

    private static void syncPadTempHiddenVisibility(Object delegate, boolean onComplete) {
        if (delegate == null) return;
        Object viewObj = ReflectUtil.getField(delegate, "view");
        if (!(viewObj instanceof View)) return;
        View v = (View) viewObj;
        if (!PadIslandBridge.isContentViewPadNoPropOnce(v)) return;

        float containerAlpha = ReflectUtil.getFloatField(delegate, "containerAlpha", 1.0f);
        float containerTransY = ReflectUtil.getFloatField(delegate, "containerTransY", 0.0f);
        boolean tempHidden = PadIslandBridge.isContentViewTempHidden(v);
        boolean expanded = isExpandedState(v);

        if (containerAlpha > 0.02f && (!tempHidden || expanded || isTempHiddenChanging(delegate, v))) {
            if (v.getVisibility() == View.INVISIBLE) {
                setContentAndBgVisibility(v, View.VISIBLE);
            }
        } else if (tempHidden && !expanded
                && (containerAlpha <= (onComplete ? 0.02f : 0.005f)
                        || (onComplete && containerTransY <= -10.0f))) {
            if (v.getVisibility() == View.VISIBLE) {
                setContentAndBgVisibility(v, View.INVISIBLE);
            }
        }
    }

    private static void setContentAndBgVisibility(View contentView, int visibility) {
        if (contentView == null) return;
        if (contentView.getVisibility() != visibility) {
            contentView.setVisibility(visibility);
        }
        Object bgObj = ReflectUtil.invoke(contentView, "getBackgroundView");
        if (bgObj == null) {
            bgObj = ReflectUtil.getField(contentView, "backgroundView");
        }
        if (bgObj instanceof View) {
            View bg = (View) bgObj;
            if (bg.getVisibility() != visibility) {
                bg.setVisibility(visibility);
            }
        }
    }
}

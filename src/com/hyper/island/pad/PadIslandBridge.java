package com.hyper.island.pad;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.RenderEffect;
import android.graphics.Shader;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.view.ViewGroup;
import android.view.animation.DecelerateInterpolator;
import android.view.animation.PathInterpolator;

import java.lang.ref.WeakReference;
import java.util.Collections;
import java.util.Iterator;
import java.util.Set;
import java.util.WeakHashMap;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Shared in-process state bridge between SystemUI hooks (MiuiSystemUI ClassLoader)
 * and Plugin hooks (MIUISystemUIPlugin ClassLoader), both running in com.android.systemui.
 */
final class PadIslandBridge {

    static final class PadViewState {
        String dataKey;
        int padMarginWidth;
        int padTransX;
        int padIslandWidth;
        int padHeight;
        int lastAppliedMarginTop = -1;
        boolean padNoPropOnce = true;
        boolean expandedResizeAnimStarted;

        // Deduplication slots for redundant doBigIslandAnim calls (real vs fake)
        long lastRealAnimTimeMs;
        WeakReference<Object> lastRealAnimData;
        WeakReference<View> lastRealAnimContainer;
        int lastRealAnimLeft;
        int lastRealAnimRight;
        int lastRealAnimTotal;
        int lastRealAnimMargin;
        int lastRealAnimTransX;

        long lastFakeAnimTimeMs;
        WeakReference<Object> lastFakeAnimData;
        WeakReference<View> lastFakeAnimContainer;
        int lastFakeAnimLeft;
        int lastFakeAnimRight;
        int lastFakeAnimTotal;
        int lastFakeAnimMargin;
        int lastFakeAnimTransX;
    }

    private static final WeakHashMap<Object, PadViewState> VIEW_STATES = new WeakHashMap<>();
    private static final ConcurrentHashMap<String, WeakReference<PadViewState>> KEY_STATES =
            new ConcurrentHashMap<>();
    private static final Set<Object> TRACKED_CONTENT_VIEWS =
            Collections.newSetFromMap(new WeakHashMap<>());
    private static final Handler MAIN_HANDLER = new Handler(Looper.getMainLooper());

    private static volatile int statusBarDatePosX = -1;
    private static volatile int statusBarDateMarginTop = 0;
    private static volatile int padClockWidth = 0;
    private static volatile int padExpandedWidth = 0;

    private static volatile ClassLoader sysUiClassLoader = null;
    private static volatile WeakReference<Context> sysUiContextRef = new WeakReference<>(null);
    private static volatile WeakReference<View> padClockViewRef = new WeakReference<>(null);
    private static volatile WeakReference<Object> stretchAnimRef = new WeakReference<>(null);
    private static volatile WeakReference<Object> activeBigIslandViewRef = new WeakReference<>(null);
    private static volatile WeakReference<Object> windowViewControllerRef = new WeakReference<>(null);

    private static volatile boolean leftPadIslandShowing = false;
    private static volatile int activePadIslandWidth = 0;
    private static volatile boolean notifSwipeHidden = false;
    private static volatile boolean ccSwipeHidden = false;
    private static volatile boolean lastSysUiNotifAppearance = false;
    private static volatile boolean lastDispatchedPanelHidden = false;
    private static final ThreadLocal<Boolean> DISPATCHING_SHADE =
            ThreadLocal.withInitial(() -> Boolean.FALSE);
    private static volatile boolean lastAppliedPadStretchShowing = false;
    private static volatile float lastAppliedNotifTx = Float.NaN;
    private static ValueAnimator padClockBlurAnimator = null;
    private static boolean padClockAnimatingToHide = false;
    private static float padClockHideProgress = 0f; // 0 = visible/clear, 1 = hidden/blurred

    private static final DecelerateInterpolator DECEL = new DecelerateInterpolator(1.5f);
    // Distinct curves for "sink into center" (hide) and "emerge/pop from center" (show):
    // hide: smooth ease-in-out; show: gentle spring overshoot (y2=1.08) so text subtly pops outward.
    private static final PathInterpolator PAD_CLOCK_HIDE_CURVE = new PathInterpolator(0.38f, 0.0f, 0.22f, 1.0f);
    private static final PathInterpolator PAD_CLOCK_SHOW_CURVE = new PathInterpolator(0.22f, 0.0f, 0.18f, 1.08f);
    private static final float PAD_CLOCK_MAX_BLUR_PX = 30.0f;
    private static final float PAD_CLOCK_MIN_SCALE = 0.55f; // 45% shrink toward center for clear depth
    private static final long PAD_CLOCK_HIDE_DURATION_MS = 420L;
    private static final long PAD_CLOCK_SHOW_DURATION_MS = 460L;

    private PadIslandBridge() {}

    static synchronized PadViewState getOrCreateState(Object contentView) {
        PadViewState st = VIEW_STATES.get(contentView);
        if (st == null) {
            st = new PadViewState();
            VIEW_STATES.put(contentView, st);
        }
        TRACKED_CONTENT_VIEWS.add(contentView);
        return st;
    }

    static synchronized PadViewState getState(Object contentView) {
        return VIEW_STATES.get(contentView);
    }

    private static void runOnMainThread(Runnable r) {
        if (r == null) return;
        if (Looper.myLooper() == Looper.getMainLooper()) {
            r.run();
        } else {
            MAIN_HANDLER.post(r);
        }
    }

    static void registerStateKey(PadViewState st, Object islandData) {
        if (st == null || islandData == null) return;
        Object keyObj = ReflectUtil.invoke(islandData, "getKey");
        if (keyObj instanceof String && !((String) keyObj).isEmpty()) {
            String key = (String) keyObj;
            String prevKey = st.dataKey;
            if (prevKey != null && !prevKey.equals(key)) {
                WeakReference<PadViewState> prevRef = KEY_STATES.get(prevKey);
                if (prevRef != null && (prevRef.get() == null || prevRef.get() == st)) {
                    KEY_STATES.remove(prevKey, prevRef);
                }
            }
            st.dataKey = key;
            KEY_STATES.put(key, new WeakReference<>(st));
        }
    }

    static synchronized void onContentViewDeleted(Object contentView) {
        if (contentView == null) return;
        PadViewState st = VIEW_STATES.get(contentView);
        if (st != null && st.dataKey != null) {
            WeakReference<PadViewState> ref = KEY_STATES.get(st.dataKey);
            if (ref != null && (ref.get() == null || ref.get() == st)) {
                KEY_STATES.remove(st.dataKey, ref);
            }
            st.dataKey = null;
        }
        Object data = ReflectUtil.getField(contentView, "currentIslandData");
        if (data != null) {
            Object keyObj = ReflectUtil.invoke(data, "getKey");
            if (keyObj instanceof String) {
                WeakReference<PadViewState> ref = KEY_STATES.get(keyObj);
                if (ref != null && (ref.get() == null || ref.get() == st)) {
                    KEY_STATES.remove(keyObj, ref);
                }
            }
        }
    }

    static synchronized PadViewState findStateByData(Object islandData) {
        if (islandData == null) return null;
        Object keyObj = ReflectUtil.invoke(islandData, "getKey");
        // Prefer populated real-view states (padIslandWidth > 0): both DynamicIslandContentView
        // and DynamicIslandContentFakeView can share the same currentIslandData reference,
        // while only the real view runs calculatePadBigIslandWidth() and populates padMarginWidth.
        PadViewState fallback = null;
        for (Object v : TRACKED_CONTENT_VIEWS) {
            if (v == null) continue;
            Object data = ReflectUtil.getField(v, "currentIslandData");
            if (data == islandData) {
                PadViewState st = VIEW_STATES.get(v);
                if (st != null && st.padIslandWidth > 0) {
                    return st;
                }
                if (fallback == null) {
                    fallback = st;
                }
            }
        }
        if (keyObj instanceof String) {
            WeakReference<PadViewState> ref = KEY_STATES.get(keyObj);
            if (ref != null) {
                PadViewState byKey = ref.get();
                if (byKey != null) {
                    if (byKey.padIslandWidth > 0) {
                        return byKey;
                    }
                    if (fallback == null) {
                        fallback = byKey;
                    }
                } else {
                    KEY_STATES.remove(keyObj, ref);
                }
            }
            for (Object v : TRACKED_CONTENT_VIEWS) {
                if (v == null) continue;
                Object data = ReflectUtil.getField(v, "currentIslandData");
                if (data != null) {
                    Object dk = ReflectUtil.invoke(data, "getKey");
                    if (keyObj.equals(dk)) {
                        PadViewState st = VIEW_STATES.get(v);
                        if (st != null && st.padIslandWidth > 0) {
                            return st;
                        }
                        if (fallback == null) {
                            fallback = st;
                        }
                    }
                }
            }
        }
        return fallback;
    }

    static boolean isPadNoPropOnce(Object islandData) {
        if (islandData == null) return true;
        Object props = ReflectUtil.invoke(islandData, "getProperties");
        if (props instanceof Integer) {
            return ((Integer) props) != 0;
        }
        return true;
    }

    static boolean isContentViewPadNoPropOnce(Object contentView) {
        if (contentView == null) return false;
        Object data = ReflectUtil.getField(contentView, "currentIslandData");
        return isPadNoPropOnce(data);
    }

    /**
     * Checks whether the given DynamicIslandBaseContentView is currently temp-hidden
     * (e.g., fullscreen immersive mode, shade/control center open, keyguard/bouncer).
     * Note: during fullscreen immersive mode, view.state remains DynamicIslandState.BigIsland
     * while windowState.isTempHidden(properties) is true.
     */
    static boolean isContentViewTempHidden(Object contentView) {
        if (contentView == null) return false;
        try {
            Object ws = ReflectUtil.invoke(contentView, "getWindowState");
            if (ws == null) {
                ws = ReflectUtil.getField(contentView, "windowState");
            }
            if (ws == null) {
                Object delegate = ReflectUtil.getField(contentView, "animatorDelegate");
                if (delegate != null) {
                    Object animCtrl = ReflectUtil.getField(delegate, "dynamicIslandAnimController");
                    if (animCtrl != null) {
                        ws = ReflectUtil.invoke(animCtrl, "getDynamicIslandWindowState");
                    }
                }
            }
            if (ws == null) return false;
            Integer props = null;
            Object data = ReflectUtil.getField(contentView, "currentIslandData");
            if (data != null) {
                Object p = ReflectUtil.invoke(data, "getProperties");
                if (p instanceof Integer) {
                    props = (Integer) p;
                }
            }
            java.lang.reflect.Method isTempHidden = ReflectUtil.findMethodInHierarchy(
                    ws.getClass(), "isTempHidden", Integer.class);
            if (isTempHidden != null) {
                return Boolean.TRUE.equals(isTempHidden.invoke(ws, props));
            }
        } catch (Throwable ignored) {
        }
        return false;
    }

    static int getStatusBarDatePosX(Context ctx) {
        int x = statusBarDatePosX;
        if (x > 0) return x;
        if (ctx != null) {
            int fallback = ReflectUtil.dp(ctx, 76f);
            return ReflectUtil.isRtl(ctx) ? (ReflectUtil.getScreenWidth(ctx) - fallback) : fallback;
        }
        return 200;
    }

    static int getStatusBarDateMarginTop() {
        return statusBarDateMarginTop;
    }

    static View getPadClockView() {
        return padClockViewRef.get();
    }

    static void setSysUiClassLoader(ClassLoader cl) {
        if (cl != null) {
            sysUiClassLoader = cl;
        }
    }

    static ClassLoader getSysUiClassLoader() {
        return sysUiClassLoader;
    }

    static void setSysUiContext(Context ctx) {
        if (ctx != null) {
            sysUiContextRef = new WeakReference<>(ctx);
        }
    }

    static void refreshPadExpandedWidth(Context fallbackCtx) {
        Context sysCtx = sysUiContextRef.get();
        if (sysCtx == null) {
            View clk = padClockViewRef.get();
            if (clk != null) {
                sysCtx = clk.getContext();
            }
        }
        Context targetCtx = sysCtx != null ? sysCtx : fallbackCtx;
        if (targetCtx != null) {
            int w = SystemUiHooks.computePadExpandedWidth(targetCtx);
            if (w > 0) {
                padExpandedWidth = w;
            }
        }
    }

    static void setPadExpandedWidth(int widthPx) {
        if (widthPx > 0) {
            padExpandedWidth = widthPx;
        }
    }

    static int getPadExpandedWidth(Context ctx) {
        int w = padExpandedWidth;
        if (w > 0) return w;
        if (ctx != null) {
            // Fallback to A16 sw600dp formula: notification_panel_width (504dp) - 2 * 14dp = 476dp
            int screenW = ReflectUtil.getScreenWidth(ctx);
            int fallback = ReflectUtil.dp(ctx, 476.0f);
            return screenW > 0 ? Math.min(fallback, screenW - ReflectUtil.dp(ctx, 32.0f)) : fallback;
        }
        return 1190;
    }

    static void registerWindowViewController(Object controller) {
        if (controller != null) {
            windowViewControllerRef = new WeakReference<>(controller);
        }
    }

    static boolean isAnyPanelSwipeHidden() {
        return notifSwipeHidden || ccSwipeHidden;
    }

    static boolean isDispatchingShade() {
        return Boolean.TRUE.equals(DISPATCHING_SHADE.get());
    }

    static boolean onSysUiNotifAppearance(boolean value) {
        boolean prev = lastSysUiNotifAppearance;
        lastSysUiNotifAppearance = value;
        if (!value && prev) {
            // Host explicitly transitioned panel from expanded -> collapsed; clear any stale swipe latches
            notifSwipeHidden = false;
            ccSwipeHidden = false;
        }
        boolean effective = value || notifSwipeHidden || ccSwipeHidden;
        lastDispatchedPanelHidden = effective;
        return effective;
    }

    static void recordDispatchedPanelHidden(boolean value) {
        lastDispatchedPanelHidden = value;
    }

    static void onNotifExpandHeightChanged(boolean swiped) {
        if (notifSwipeHidden == swiped) return;
        notifSwipeHidden = swiped;
        dispatchPanelHideState();
    }

    static void onControlCenterExpandHeightChanged(boolean swiped) {
        if (ccSwipeHidden == swiped) return;
        ccSwipeHidden = swiped;
        dispatchPanelHideState();
    }

    private static void dispatchPanelHideState() {
        final boolean target = notifSwipeHidden || ccSwipeHidden || lastSysUiNotifAppearance;
        if (target == lastDispatchedPanelHidden) return;
        lastDispatchedPanelHidden = target;
        final Object ctrl = windowViewControllerRef.get();
        if (ctrl == null) return;
        Runnable task = () -> {
            DISPATCHING_SHADE.set(Boolean.TRUE);
            try {
                java.lang.reflect.Method m = ReflectUtil.findMethodInHierarchy(
                        ctrl.getClass(), "notificationAppearance", boolean.class);
                if (m != null) {
                    m.invoke(ctrl, target);
                }
            } catch (Throwable ignored) {
            } finally {
                DISPATCHING_SHADE.set(Boolean.FALSE);
            }
        };
        runOnMainThread(task);
    }

    static void reapplyPadStretch() {
        Object stretch = stretchAnimRef.get();
        if (stretch != null) {
            applyPadStretch(stretch, isLeftPadIslandActive(), false);
        }
    }

    static boolean isLeftPadIslandActive() {
        if (!leftPadIslandShowing || activePadIslandWidth <= 0) {
            return false;
        }
        Object active = activeBigIslandViewRef.get();
        return active != null && !isContentViewTempHidden(active);
    }

    static int getActivePadIslandWidth() {
        return activePadIslandWidth;
    }

    static void registerStatusBarViews(View padClockView, Object stretchAnim) {
        if (padClockView != null) {
            padClockViewRef = new WeakReference<>(padClockView);
            setSysUiContext(padClockView.getContext());
        }
        if (stretchAnim != null) {
            stretchAnimRef = new WeakReference<>(stretchAnim);
        }
    }

    static void clearStatusBarViews() {
        final View oldClock = padClockViewRef.get();
        padClockViewRef = new WeakReference<>(null);
        stretchAnimRef = new WeakReference<>(null);
        lastAppliedPadStretchShowing = false;
        lastAppliedNotifTx = Float.NaN;
        padClockHideProgress = 0f;
        runOnMainThread(() -> cancelPadClockAnimator(oldClock));
    }

    static boolean isPadClockAnimatingHide() {
        return padClockBlurAnimator != null && padClockAnimatingToHide;
    }

    static void forceHidePadClockImmediate(View padClock) {
        if (padClock == null) return;
        runOnMainThread(() -> {
            if (isPadClockAnimatingHide()) {
                // Cancel any competing ViewPropertyAnimator started by host (e.g. showClock)
                // while letting our own blur-out ValueAnimator finish smoothly.
                padClock.animate().cancel();
                return;
            }
            cancelPadClockAnimator(padClock);
            padClock.animate().cancel();
            padClockHideProgress = 1f;
            padClock.setAlpha(0f);
            padClock.setScaleX(PAD_CLOCK_MIN_SCALE);
            padClock.setScaleY(PAD_CLOCK_MIN_SCALE);
            applyViewRenderBlur(padClock, 0f);
        });
    }

    private static void cancelPadClockAnimator(View padClock) {
        if (padClockBlurAnimator != null) {
            padClockBlurAnimator.cancel();
            padClockBlurAnimator = null;
        }
        if (padClock != null) {
            padClock.animate().cancel();
        }
    }

    /**
     * Hardware-accelerated Gaussian blur on mPadClockView via Android 12+ RenderEffect
     * (DECAL tile mode feathers edges smoothly without hard clamp boxes).
     */
    private static void applyViewRenderBlur(View view, float radiusPx) {
        if (view == null) return;
        try {
            if (radiusPx > 0.25f) {
                view.setRenderEffect(RenderEffect.createBlurEffect(
                        radiusPx, radiusPx, Shader.TileMode.DECAL));
            } else {
                view.setRenderEffect(null);
            }
        } catch (Throwable ignored) {
        }
    }

    static void updateStatusBarDatePosition(int datePosX, int dateMarginTop, int clockWidth) {
        boolean changed = (statusBarDatePosX != datePosX)
                || (statusBarDateMarginTop != dateMarginTop)
                || (padClockWidth != clockWidth);
        statusBarDatePosX = datePosX;
        statusBarDateMarginTop = dateMarginTop;
        padClockWidth = clockWidth;
        if (!changed) return;

        refreshTrackedContentViews();
        Object stretch = stretchAnimRef.get();
        if (stretch != null && isLeftPadIslandActive()) {
            applyPadStretch(stretch, true, true);
        }
    }

    static void onActiveBigIslandChanged(Object contentView) {
        if (contentView == null) {
            activeBigIslandViewRef = new WeakReference<>(null);
            leftPadIslandShowing = false;
            activePadIslandWidth = 0;
        } else {
            boolean isLeftPad = isContentViewPadNoPropOnce(contentView);
            activeBigIslandViewRef = new WeakReference<>(contentView);
            leftPadIslandShowing = isLeftPad;
            if (isLeftPad) {
                int w = ReflectUtil.getIntField(contentView, "bigIslandViewWidth", 0);
                if (w > 0) {
                    activePadIslandWidth = w;
                }
            } else {
                activePadIslandWidth = 0;
            }
        }
        Object stretch = stretchAnimRef.get();
        if (stretch != null) {
            applyPadStretch(stretch, isLeftPadIslandActive(), true);
        }
    }

    static void onPadIslandWidthChanged(Object contentView, int widthPx) {
        if (contentView == null || widthPx <= 0) return;
        Object active = activeBigIslandViewRef.get();
        if (active == contentView || (active == null && isContentViewPadNoPropOnce(contentView))) {
            activePadIslandWidth = widthPx;
            if (isLeftPadIslandActive()) {
                Object stretch = stretchAnimRef.get();
                if (stretch != null) {
                    applyPadStretch(stretch, true, true);
                }
            }
        }
    }

    /**
     * Applies HyperOS 3.3 Pad status bar stretch behavior on IslandStretchAnimation:
     *  - leftContainer / rightContainer / privacyArea stay at translationX = 0
     *  - padClockView (date) fades & scales out when left Pad island shows, restores when hidden
     *  - notificationView shifts horizontally by (bigIslandWidth - padClockWidth)
     */
    static void applyPadStretch(Object stretchAnim, boolean showing, boolean animate) {
        if (stretchAnim == null) return;
        if (Looper.myLooper() != Looper.getMainLooper()) {
            final WeakReference<Object> ref = new WeakReference<>(stretchAnim);
            MAIN_HANDLER.post(() -> {
                Object s = ref.get();
                if (s != null) {
                    applyPadStretch(s, showing, animate);
                }
            });
            return;
        }
        try {
            applyPadStretchOnMain(stretchAnim, showing, animate);
        } catch (Throwable ignored) {
        }
    }

    private static void applyPadStretchOnMain(Object stretchAnim, boolean showing, boolean animate) {
        stretchAnimRef = new WeakReference<>(stretchAnim);

        Object leftObj = ReflectUtil.getField(stretchAnim, "leftContainer");
        Object rightObj = ReflectUtil.getField(stretchAnim, "rightContainer");
        Object privacyObj = ReflectUtil.getField(stretchAnim, "privacyArea");
        Object notifObj = ReflectUtil.getField(stretchAnim, "notificationView");
        View leftContainer = leftObj instanceof View ? (View) leftObj : null;
        View rightContainer = rightObj instanceof View ? (View) rightObj : null;
        View privacyArea = privacyObj instanceof View ? (View) privacyObj : null;
        View notificationView = notifObj instanceof View ? (View) notifObj : null;
        View padClockView = padClockViewRef.get();

        if (leftContainer != null) leftContainer.setTranslationX(0f);
        if (rightContainer != null) rightContainer.setTranslationX(0f);
        if (privacyArea != null) privacyArea.setTranslationX(0f);

        boolean effectiveShow = showing && isLeftPadIslandActive();
        int islandW = activePadIslandWidth;
        int dateW = padClockWidth;
        if (dateW == 0 && padClockView != null) {
            dateW = padClockView.getWidth();
        }

        float targetNotifTx = 0f;
        if (effectiveShow && islandW > 0) {
            Context ctx = notificationView != null ? notificationView.getContext()
                    : (padClockView != null ? padClockView.getContext() : null);
            int extraGap = (dateW == 0 && ctx != null) ? ReflectUtil.dp(ctx, 6f) : 0;
            targetNotifTx = (islandW - dateW) + extraGap;
            if (ctx != null && ReflectUtil.isRtl(ctx)) {
                targetNotifTx = -targetNotifTx;
            }
        }

        if (padClockView != null) {
            boolean stateChanged = (effectiveShow != lastAppliedPadStretchShowing);
            boolean alreadyAnimatingSameTarget = (padClockBlurAnimator != null && padClockAnimatingToHide == effectiveShow);
            boolean leakedVisible = effectiveShow && !alreadyAnimatingSameTarget && padClockView.getAlpha() > 0.01f;
            boolean stuckHidden = !effectiveShow && !alreadyAnimatingSameTarget && padClockView.getAlpha() < 0.99f;
            if (alreadyAnimatingSameTarget) {
                // Keep the running blur + scale + fade animation uninterrupted!
            } else if (!animate && !stateChanged) {
                if (leakedVisible || stuckHidden) {
                    cancelPadClockAnimator(padClockView);
                    padClockHideProgress = effectiveShow ? 1f : 0f;
                    padClockView.setAlpha(effectiveShow ? 0f : 1f);
                    padClockView.setScaleX(effectiveShow ? PAD_CLOCK_MIN_SCALE : 1f);
                    padClockView.setScaleY(effectiveShow ? PAD_CLOCK_MIN_SCALE : 1f);
                    applyViewRenderBlur(padClockView, 0f);
                }
            } else if (stateChanged || leakedVisible || stuckHidden) {
                long dur = (leakedVisible && !stateChanged)
                        ? 200L
                        : (effectiveShow ? PAD_CLOCK_HIDE_DURATION_MS : PAD_CLOCK_SHOW_DURATION_MS);
                animatePadClockBlur(padClockView, effectiveShow, dur);
            }
        }

        if (notificationView != null) {
            boolean txChanged = Float.isNaN(lastAppliedNotifTx)
                    || Math.abs(targetNotifTx - lastAppliedNotifTx) > 0.5f;
            if (!animate) {
                notificationView.animate().cancel();
                notificationView.setTranslationX(targetNotifTx);
            } else if (txChanged) {
                notificationView.animate().cancel();
                notificationView.animate()
                        .translationX(targetNotifTx)
                        .setDuration(280L)
                        .setInterpolator(DECEL)
                        .start();
            }
        }

        lastAppliedPadStretchShowing = effectiveShow;
        lastAppliedNotifTx = targetNotifTx;
    }

    /**
     * Depth blur + center-zoom fade on mPadClockView:
     *  - Hide ("向中心陷入"): scale (1.0 -> 0.55) and blur (0 -> 30px) lead ahead of alpha fade
     *    so the date visibly pulls inward into a soft frosted center before vanishing.
     *  - Show ("从中心吐出"): emerges from center (0.55 -> 1.0 with subtle 1.035x spring pop)
     *    while de-blurring (30px -> 0) and fading in.
     */
    private static void animatePadClockBlur(View padClockView, boolean hide, long durationMs) {
        final float startT = padClockBlurAnimator != null
                ? padClockHideProgress
                : Math.max(0f, Math.min(1f, 1.0f - padClockView.getAlpha()));
        final float targetT = hide ? 1.0f : 0.0f;

        cancelPadClockAnimator(padClockView);

        if (padClockView.getWidth() > 0 && padClockView.getHeight() > 0) {
            int contentW = padClockView.getWidth() - padClockView.getPaddingLeft() - padClockView.getPaddingRight();
            int contentH = padClockView.getHeight() - padClockView.getPaddingTop() - padClockView.getPaddingBottom();
            padClockView.setPivotX(padClockView.getPaddingLeft() + Math.max(0, contentW) * 0.5f);
            padClockView.setPivotY(padClockView.getPaddingTop() + Math.max(0, contentH) * 0.5f);
        }
        if (padClockView.getParent() instanceof ViewGroup) {
            ((ViewGroup) padClockView.getParent()).setClipChildren(false);
        }

        if (Math.abs(targetT - startT) < 0.005f) {
            padClockHideProgress = targetT;
            padClockView.setAlpha(1.0f - targetT);
            float restScale = 1.0f - (1.0f - PAD_CLOCK_MIN_SCALE) * targetT;
            padClockView.setScaleX(restScale);
            padClockView.setScaleY(restScale);
            applyViewRenderBlur(padClockView, 0f);
            return;
        }

        padClockAnimatingToHide = hide;
        final float scaleDelta = 1.0f - PAD_CLOCK_MIN_SCALE;
        ValueAnimator anim = ValueAnimator.ofFloat(0f, 1f);
        anim.setDuration(durationMs);
        anim.setInterpolator(hide ? PAD_CLOCK_HIDE_CURVE : PAD_CLOCK_SHOW_CURVE);
        anim.addUpdateListener(va -> {
            float u = (Float) va.getAnimatedValue();
            float rawT = startT + (targetT - startT) * u; // may dip slightly < 0 on show overshoot
            float t = Math.max(0f, Math.min(1f, rawT));
            padClockHideProgress = t;

            // Scale follows rawT so show gets a subtle ~1.03x pop before settling to 1.0;
            // during hide, scale leads slightly (t^0.78) while alpha lags slightly (t^1.18)
            // so the inward pull toward center is clearly visible before text disappears.
            float scale;
            float alpha;
            if (hide) {
                float scaleT = t <= 0f ? 0f : (float) Math.pow(t, 0.78);
                scale = 1.0f - scaleDelta * scaleT;
                float alphaT = t <= 0f ? 0f : (float) Math.pow(t, 1.18);
                alpha = 1.0f - alphaT;
            } else {
                // On show: alpha rises slightly earlier so the text is visible while expanding from 0.55 -> 1.0
                scale = 1.0f - scaleDelta * rawT;
                float alphaT = t <= 0f ? 0f : (float) Math.pow(t, 1.15);
                alpha = 1.0f - alphaT;
            }
            padClockView.setAlpha(Math.max(0f, Math.min(1f, alpha)));
            padClockView.setScaleX(scale);
            padClockView.setScaleY(scale);

            float blurT = t <= 0f ? 0f : (float) Math.pow(t, 0.65);
            applyViewRenderBlur(padClockView, PAD_CLOCK_MAX_BLUR_PX * blurT);
        });
        anim.addListener(new AnimatorListenerAdapter() {
            private boolean cancelled = false;

            @Override
            public void onAnimationCancel(Animator animation) {
                cancelled = true;
            }

            @Override
            public void onAnimationEnd(Animator animation) {
                if (padClockBlurAnimator == animation) {
                    padClockBlurAnimator = null;
                }
                if (!cancelled) {
                    padClockView.setAlpha(1.0f - targetT);
                    float restScale = 1.0f - scaleDelta * targetT;
                    padClockView.setScaleX(restScale);
                    padClockView.setScaleY(restScale);
                    // Release blur render-layer at rest (both fully hidden & fully visible)
                    applyViewRenderBlur(padClockView, 0f);
                }
            }
        });
        padClockBlurAnimator = anim;
        anim.start();
    }

    static synchronized void refreshTrackedContentViews() {
        Iterator<Object> it = TRACKED_CONTENT_VIEWS.iterator();
        while (it.hasNext()) {
            Object v = it.next();
            if (!(v instanceof View)) continue;
            if (!isContentViewPadNoPropOnce(v)) continue;
            PadViewState st = VIEW_STATES.get(v);
            if (st == null || st.padIslandWidth <= 0) continue;

            View view = (View) v;
            Context ctx = view.getContext();
            int screenW = ReflectUtil.getScreenWidth(ctx);
            int bigIslandX = ReflectUtil.getIntField(v, "bigIslandX", 0);
            if (screenW > 0) {
                int expectedBigX = (screenW - st.padIslandWidth) / 2;
                if (expectedBigX != bigIslandX) {
                    bigIslandX = expectedBigX;
                    ReflectUtil.setField(v, "bigIslandX", expectedBigX);
                    ReflectUtil.setField(v, "bigIslandXHasSmallIsland", expectedBigX);
                }
            }
            int dateX = getStatusBarDatePosX(ctx);
            int targetLeft = ReflectUtil.isRtl(ctx) ? (dateX - st.padIslandWidth) : dateX;
            int newTransX = targetLeft - bigIslandX;
            if (newTransX != st.padTransX) {
                st.padTransX = newTransX;
                Object state = ReflectUtil.getField(v, "state");
                boolean isBigState = state != null && "BigIsland".equals(state.getClass().getSimpleName());
                if (isBigState && !isContentViewTempHidden(v)) {
                    view.post(() -> {
                        if (!view.isAttachedToWindow()) return;
                        Object curState = ReflectUtil.getField(v, "state");
                        if (curState == null || !"BigIsland".equals(curState.getClass().getSimpleName())) {
                            return;
                        }
                        if (isContentViewTempHidden(v)) return;
                        // Sync BOTH the animation delegate's clip box (containerClipStart/End)
                        // AND bigIslandView.translationX atomically so minute-tick clock width changes
                        // (e.g. 9:19 -> 9:20) never cause the pill content to drift inside a stale clip rect!
                        Object delegate = ReflectUtil.getField(v, "animatorDelegate");
                        boolean updatedViaDelegate = false;
                        if (delegate != null) {
                            try {
                                java.lang.reflect.Method changedAnim = ReflectUtil.findMethodInHierarchy(
                                        delegate.getClass(), "bigIslandChangedAnimation", v.getClass());
                                if (changedAnim != null) {
                                    changedAnim.invoke(delegate, v);
                                    updatedViaDelegate = true;
                                }
                            } catch (Throwable ignored) {
                            }
                        }
                        if (!updatedViaDelegate) {
                            ReflectUtil.invoke(v, "updateBigIslandLayout");
                        }
                        Object coordinator = ReflectUtil.getField(v, "dynamicIslandEventCoordinator");
                        if (coordinator != null) {
                            ReflectUtil.invoke(coordinator, "updateTouchRegion");
                        }
                    });
                }
            }
        }
    }
}

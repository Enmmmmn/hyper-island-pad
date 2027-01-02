package com.hyper.island.pad;

import android.util.Log;
import android.view.View;
import android.view.ViewGroup;

import java.lang.ref.WeakReference;
import java.lang.reflect.Method;
import java.util.WeakHashMap;

import io.github.libxposed.api.XposedModule;

/** A15 moves the fake card outline and miniBar but lacks A16's media pull-down callback. */
final class PadMediaDrag implements View.OnAttachStateChangeListener {
    private static final String TAG = PadIslandModule.TAG;
    private static final String MUSIC_BG = "com.mi.widget.view.MusicBgView";
    // UI thread only. The player's attach listener owns the drag, not this lookup table.
    private static final WeakHashMap<View, WeakReference<PadMediaDrag>> ACTIVE = new WeakHashMap<>();

    private final View fake;
    private final View background;
    private final ViewGroup player;
    private final ViewGroup expanded;
    private final ViewGroup wrapper;
    private final boolean clipPlayer, clipExpanded, clipWrapper;
    private final int layerType;
    private final float scaleY, translationY;

    static void install(XposedModule module, ClassLoader cl, String fakeClass) {
        try {
            Method outline = ReflectUtil.findDeclaredMethod(cl, fakeClass, "updateOutline",
                    int.class, int.class, boolean.class);
            ReflectUtil.hookProtective(module, outline, chain -> {
                Object result = chain.proceed();
                View fake = null;
                try {
                    fake = (View) chain.getThisObject();
                    update(fake, (int) chain.getArg(0), (boolean) chain.getArg(2));
                } catch (Throwable t) {
                    if (fake != null) {
                        safeFinish(fake);
                    }
                    Log.w(TAG, "Media drag background update failed", t);
                }
                return result;
            });
            module.log(Log.INFO, TAG, "hooked media drag background on fake updateOutline");
        } catch (Throwable t) {
            module.log(Log.WARN, TAG, "hook media drag background failed", t);
            return;
        }

        // Hook end/cleanup triggers independently so a signature change on one does not disable updateOutline
        try {
            Method visibility = ReflectUtil.findDeclaredMethod(cl, fakeClass, "setVisibility", int.class);
            ReflectUtil.hookProtective(module, visibility, chain -> {
                try {
                    if ((int) chain.getArg(0) != View.VISIBLE) {
                        safeFinish((View) chain.getThisObject());
                    }
                } catch (Throwable ignored) {
                }
                return chain.proceed();
            });
        } catch (Throwable t) {
            module.log(Log.WARN, TAG, "hook media drag fake setVisibility skipped", t);
        }

        for (String endName : new String[]{"resetFakeViewState", "updateViewStateWhenOpenAnimStart"}) {
            try {
                Method end = ReflectUtil.findDeclaredMethod(cl, fakeClass, endName);
                ReflectUtil.hookProtective(module, end, chain -> {
                    try {
                        safeFinish((View) chain.getThisObject());
                    } catch (Throwable ignored) {
                    }
                    return chain.proceed();
                });
            } catch (Throwable t) {
                module.log(Log.WARN, TAG, "hook media drag fake " + endName + " skipped", t);
            }
        }
    }

    private static void safeFinish(View fake) {
        if (fake == null) return;
        try {
            finish(fake);
        } catch (Throwable ignored) {
        }
    }

    private static void update(View fake, int bottom, boolean reset) {
        // updateOutline(..., false) clamps bottom to mFakeViewHeight + islandViewMarginTop.
        // It runs on both touch and Folme return frames, even after trackingToOpenMW is false.
        Object real = ReflectUtil.getField(fake, "realView");
        int height = ReflectUtil.getIntField(fake, "mFakeViewHeight", 0);
        int top = ReflectUtil.getIntField(real, "islandViewMarginTop", 0);
        int extra = bottom - top - height;
        if (reset || real == null || height <= 0 || extra <= 0 || fake.getVisibility() != View.VISIBLE) {
            finish(fake);
            return;
        }
        WeakReference<PadMediaDrag> ref = ACTIVE.get(fake);
        PadMediaDrag drag = ref != null ? ref.get() : null;
        if (drag == null) {
            Object frame = ReflectUtil.getField(fake, "fakeExpandedView");
            if (!(frame instanceof ViewGroup)) return;
            ViewGroup expanded = (ViewGroup) frame;
            View child = expanded.getChildAt(0);
            if (!(child instanceof ViewGroup) || !child.isAttachedToWindow()
                    || !SystemUiHooks.CLS_MEDIA_ISLAND_LAYOUT.equals(child.getClass().getName())
                    || !(expanded.getParent() instanceof ViewGroup)) return;
            ViewGroup player = (ViewGroup) child;
            View bg = null;
            for (int i = 0; i < player.getChildCount(); i++) {
                View candidate = player.getChildAt(i);
                if (MUSIC_BG.equals(candidate.getClass().getName())) {
                    bg = candidate;
                    break;
                }
            }
            if (bg == null || bg.getHeight() <= 0) return;
            drag = new PadMediaDrag(fake, expanded, player, bg);
            ACTIVE.put(fake, new WeakReference<>(drag));
            drag.begin();
        }
        // Keep the top edge covered too: A15 has a card-sized gradient, not an overscan
        // image. Compensate its pivot without changing the player's controls or layout.
        int h = drag.background.getHeight();
        if (h <= 0) return;
        float delta = (float) extra / h;
        drag.background.setScaleY(drag.scaleY + delta);
        drag.background.setTranslationY(drag.translationY + drag.background.getPivotY() * delta);
    }

    private PadMediaDrag(View fake, ViewGroup expanded, ViewGroup player, View background) {
        this.fake = fake;
        this.background = background;
        this.player = player;
        this.expanded = expanded;
        wrapper = (ViewGroup) expanded.getParent();
        clipPlayer = player.getClipChildren();
        clipExpanded = expanded.getClipChildren();
        clipWrapper = wrapper.getClipChildren();
        layerType = player.getLayerType();
        scaleY = background.getScaleY();
        translationY = background.getTranslationY();
    }

    private void begin() {
        player.addOnAttachStateChangeListener(this);
        // A cached player layer clips at the old height. Keep the outer rounded outline.
        player.setLayerType(View.LAYER_TYPE_NONE, null);
        player.setClipChildren(false);
        expanded.setClipChildren(false);
        wrapper.setClipChildren(false);
    }

    private static void finish(View fake) {
        WeakReference<PadMediaDrag> ref = ACTIVE.remove(fake);
        PadMediaDrag drag = ref != null ? ref.get() : null;
        if (drag == null) return;
        drag.player.removeOnAttachStateChangeListener(drag);
        drag.background.setScaleY(drag.scaleY);
        drag.background.setTranslationY(drag.translationY);
        drag.player.setClipChildren(drag.clipPlayer);
        drag.expanded.setClipChildren(drag.clipExpanded);
        drag.wrapper.setClipChildren(drag.clipWrapper);
        drag.player.setLayerType(drag.layerType, null);
    }

    @Override public void onViewDetachedFromWindow(View v) { finish(fake); }
    @Override public void onViewAttachedToWindow(View v) {}
}

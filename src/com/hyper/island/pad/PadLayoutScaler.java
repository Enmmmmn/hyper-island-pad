package com.hyper.island.pad;

import android.content.Context;
import android.content.res.Resources;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorFilter;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffXfermode;
import android.graphics.Rect;
import android.graphics.Shader;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.util.Log;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.lang.reflect.Method;
import java.util.WeakHashMap;

/**
 * Adapts the existing HyperOS 3.0 phone island layout hierarchy IN PLACE to match
 * HyperOS 3.3 Pad island dimensions, spacing, typography, and translucent blur styling.
 */
final class PadLayoutScaler {

    private static final String TAG = PadIslandModule.TAG;

    // Exact HyperOS 3.3 Pad island dimens (from OS3.0.304.0.W MIUISystemUIPlugin)
    static final float PAD_ISLAND_HEIGHT_DP = 28.0f;
    static final float PAD_MIN_WIDTH_DP = 74.0f;
    static final float PAD_MAX_WIDTH_DP = 180.0f;
    static final float PAD_REDUCED_WIDTH_DP = 87.0f;
    static final float PAD_FIXED_MARGIN_WIDTH_DP = 6.0f;
    static final float PAD_MIN_MARGIN_DP = 2.0f;
    static final float PAD_MINI_Y_DP = 2.0f;
    static final float PAD_LANDSCAPE_MARGIN_TOP_DP = 7.27f;
    static final float PAD_MULTI_NOTIF_MARGIN_DP = 6.0f;
    static final float PAD_SHADOW_Y_DP = 10.0f;
    static final float PAD_SHADOW_RADIUS_DP = 30.0f;

    // Exact A16 color/big_island_background_color and array/big_island_background_blend_colors
    private static final int COLOR_PAD_BIG_ISLAND_BG = 0xA82E2E2E;
    private static final int[] PAD_BLUR_BLEND_COLORS = new int[]{
            0x42000000, 19,
            0xA82E2E2E, 3
    };

    private PadLayoutScaler() {}

    /**
     * Exact port of A16 DynamicIslandContentViewPadHelper.getIslandHeight().
     */
    static int computePadIslandHeight(Context ctx, int statusBarHeight) {
        int h = ReflectUtil.dp(ctx, PAD_ISLAND_HEIGHT_DP);
        int minMargin = ReflectUtil.dp(ctx, PAD_MIN_MARGIN_DP);
        if (statusBarHeight > 0) {
            int halfSb = statusBarHeight / 2;
            if (halfSb - (h / 2) < minMargin) {
                int clamped = (halfSb - minMargin) * 2;
                return Math.max(clamped, 0);
            }
        }
        return h;
    }

    /**
     * Updates height on DynamicIslandBaseContentView and its bigIslandView / bigContainer / fake views.
     */
    static void applyIslandHeight(Object contentView, int targetHeight) {
        if (contentView == null || targetHeight <= 0) return;
        ReflectUtil.setField(contentView, "islandViewHeight", targetHeight);

        updateViewHeight((View) ReflectUtil.getField(contentView, "bigIslandView"), targetHeight);
        updateViewHeight((View) ReflectUtil.getField(contentView, "bigContainer"), targetHeight);
        updateViewHeight((View) ReflectUtil.getField(contentView, "fakeBigIsland"), targetHeight);
        updateViewHeight((View) ReflectUtil.getField(contentView, "fakeBigContainer"), targetHeight);
    }

    private static void updateViewHeight(View v, int h) {
        if (v == null) return;
        ViewGroup.LayoutParams lp = v.getLayoutParams();
        if (lp != null && lp.height != h) {
            lp.height = h;
            v.setLayoutParams(lp);
        }
    }

    /**
     * Adapts inflated dynamic_big_island_template_standard / fake_dynamic_big_island_template
     * so area_left and area_right use wrap_content (weight=0) instead of symmetric phone weights,
     * and area_cutout starts at 6dp (Pad fixed margin width) instead of 30dp camera cutout.
     */
    static void adaptBigContainer(View islandLayout, boolean isFake) {
        if (islandLayout == null) return;
        Context ctx = islandLayout.getContext();
        Resources res = ctx.getResources();
        String pkg = ctx.getPackageName();

        View bigContainer = findByName(islandLayout, res, pkg,
                isFake ? "fake_big_container" : "big_container");
        View areaLeft = findByName(islandLayout, res, pkg,
                isFake ? "fake_area_left" : "area_left");
        View areaCutout = findByName(islandLayout, res, pkg,
                isFake ? "fake_area_cutout" : "area_cutout");
        View areaRight = findByName(islandLayout, res, pkg,
                isFake ? "fake_area_right" : "area_right");

        if (bigContainer != null) {
            ViewGroup.LayoutParams lp = bigContainer.getLayoutParams();
            if (lp != null) {
                lp.width = ViewGroup.LayoutParams.WRAP_CONTENT;
                lp.height = ViewGroup.LayoutParams.MATCH_PARENT;
                bigContainer.setLayoutParams(lp);
            }
            if (bigContainer instanceof ViewGroup) {
                ((ViewGroup) bigContainer).setClipChildren(false);
                ((ViewGroup) bigContainer).setClipToPadding(false);
            }
        }

        clearWeightWrapWidth(areaLeft);
        clearWeightWrapWidth(areaRight);

        if (areaCutout != null) {
            ViewGroup.LayoutParams lp = areaCutout.getLayoutParams();
            if (lp != null) {
                lp.width = ReflectUtil.dp(ctx, PAD_FIXED_MARGIN_WIDTH_DP);
                areaCutout.setLayoutParams(lp);
            }
        }
    }

    private static void clearWeightWrapWidth(View v) {
        if (v == null) return;
        ViewGroup.LayoutParams lp = v.getLayoutParams();
        if (lp instanceof LinearLayout.LayoutParams) {
            LinearLayout.LayoutParams llp = (LinearLayout.LayoutParams) lp;
            llp.weight = 0.0f;
            llp.width = ViewGroup.LayoutParams.WRAP_CONTENT;
            v.setLayoutParams(llp);
        } else if (lp != null) {
            lp.width = ViewGroup.LayoutParams.WRAP_CONTENT;
            v.setLayoutParams(lp);
        }
    }

    /**
     * Walks a newly inflated module subtree inside area_left / area_right and rescales
     * text sizes, icon sizes, paddings, and fading edges to match A16 *_pad.xml layouts.
     */
    static void scaleModuleViewTree(View root) {
        if (root == null) return;
        Context ctx = root.getContext();
        Resources res = ctx.getResources();
        scaleViewRecursive(root, ctx, res);
    }

    private static void scaleViewRecursive(View v, Context ctx, Resources res) {
        if (v == null) return;
        String idName = getEntryNameSafe(res, v.getId());

        if (idName != null) {
            applyIdSpecificPadScale(v, idName, ctx);
        }

        // Convert 3dp text_padding -> 2dp on module containers
        int pad3 = ReflectUtil.dp(ctx, 3.0f);
        int pad2 = ReflectUtil.dp(ctx, 2.0f);
        if (idName != null && idName.startsWith("island_container_module_")) {
            int ps = v.getPaddingStart();
            int pe = v.getPaddingEnd();
            boolean changed = false;
            if (ps >= pad3 && ps <= pad3 + 2) {
                ps = pad2;
                changed = true;
            }
            if (pe >= pad3 && pe <= pad3 + 2) {
                pe = pad2;
                changed = true;
            }
            if (changed) {
                v.setPaddingRelative(ps, v.getPaddingTop(), pe, v.getPaddingBottom());
            }
            if ((idName.contains("text") || idName.contains("digit")) && !idName.contains("image_text")) {
                View fadeTarget = v;
                if (v instanceof ViewGroup && ((ViewGroup) v).getChildCount() > 0) {
                    View firstChild = ((ViewGroup) v).getChildAt(0);
                    if (firstChild instanceof LinearLayout) {
                        fadeTarget = firstChild;
                    }
                }
                fadeTarget.setHorizontalFadingEdgeEnabled(true);
                fadeTarget.setFadingEdgeLength(ReflectUtil.dp(ctx, 16.0f));
            }
        }

        if (v instanceof ViewGroup) {
            ViewGroup vg = (ViewGroup) v;
            for (int i = 0; i < vg.getChildCount(); i++) {
                scaleViewRecursive(vg.getChildAt(i), ctx, res);
            }
        }
    }

    private static void applyIdSpecificPadScale(View v, String idName, Context ctx) {
        ViewGroup.LayoutParams lp = v.getLayoutParams();
        switch (idName) {
            case "island_title":
                if (v instanceof TextView) {
                    ((TextView) v).setTextSize(TypedValue.COMPLEX_UNIT_DIP, 12.0f);
                }
                if (lp != null && lp.height > ReflectUtil.dp(ctx, 18.0f)) {
                    lp.height = ReflectUtil.dp(ctx, 16.0f);
                    v.setLayoutParams(lp);
                }
                break;

            case "island_digit":
                if (v instanceof TextView) {
                    ((TextView) v).setTextSize(TypedValue.COMPLEX_UNIT_DIP, 12.0f);
                }
                if (lp != null && lp.width > ReflectUtil.dp(ctx, 28.0f)) {
                    lp.width = ReflectUtil.dp(ctx, 28.0f);
                    v.setLayoutParams(lp);
                }
                break;

            case "island_chronometer":
            case "fixed_width_text":
                if (v instanceof TextView) {
                    ((TextView) v).setTextSize(TypedValue.COMPLEX_UNIT_DIP, 12.0f);
                }
                break;

            case "island_front_title":
                if (v instanceof TextView) {
                    TextView tv = (TextView) v;
                    if (tv.getTextSize() > ReflectUtil.dpFloat(ctx, 12.1f)) {
                        tv.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 12.0f);
                    }
                }
                break;

            case "island_content":
            case "unit_text":
                if (v instanceof TextView) {
                    ((TextView) v).setTextSize(TypedValue.COMPLEX_UNIT_DIP, 11.0f);
                }
                break;

            case "island_app_icon":
            case "island_fix_icon":
            case "island_pic":
                setSquareSize(v, ReflectUtil.dp(ctx, 16.0f));
                break;

            case "island_icon":
            case "island_lottie":
            case "island_lottie_static":
            case "island_video": {
                int s16 = ReflectUtil.dp(ctx, 16.0f);
                if (lp != null) {
                    if (lp.height > s16) {
                        lp.height = s16;
                    }
                    if (lp.width > s16) {
                        lp.width = s16;
                    }
                    v.setLayoutParams(lp);
                }
                if (v instanceof ImageView) {
                    ((ImageView) v).setMaxWidth(ReflectUtil.dp(ctx, 24.0f));
                }
                break;
            }

            case "island_lottie_bigger":
            case "island_lottie_bigger_static":
                setSquareSize(v, ReflectUtil.dp(ctx, 18.0f));
                break;

            case "island_flash_icon":
                setSquareSize(v, ReflectUtil.dp(ctx, 26.0f));
                break;

            case "island_text_shade":
                // A15's dynamic_island_shade is an opaque #00000000 -> #FF000000 gradient designed
                // for a solid-black phone pill. On Pad's translucent frosted-glass capsule, case7
                // (long text overflow) sets island_text_shade back to VISIBLE, producing an ugly
                // vertical black strip stopping 8dp short of the capsule corner.
                // Replace it with a true DST_OUT alpha-fade mask inside a hardware-layered text
                // container so overflowing text dissolves smoothly into the frosted-glass background.
                if (v.getBackground() instanceof PadTextFadeDrawable) {
                    int w16 = ReflectUtil.dp(ctx, 16.0f);
                    if (lp != null && lp.width != w16) {
                        lp.width = w16;
                        v.setLayoutParams(lp);
                    }
                    break;
                }
                if (lp != null) {
                    lp.width = ReflectUtil.dp(ctx, 16.0f);
                    v.setLayoutParams(lp);
                }
                v.setBackground(new PadTextFadeDrawable(v));
                v.setVisibility(View.GONE);
                if (v.getParent() instanceof ViewGroup) {
                    ((ViewGroup) v.getParent()).setLayerType(View.LAYER_TYPE_HARDWARE, null);
                }
                break;

            default:
                if (idName.contains("progress") && lp != null
                        && lp.width > ReflectUtil.dp(ctx, 18.0f)
                        && lp.width == lp.height) {
                    setSquareSize(v, ReflectUtil.dp(ctx, 18.0f));
                }
                break;
        }
    }

    private static void setSquareSize(View v, int px) {
        ViewGroup.LayoutParams lp = v.getLayoutParams();
        if (lp != null && (lp.width != px || lp.height != px)) {
            lp.width = px;
            lp.height = px;
            v.setLayoutParams(lp);
        }
    }

    private static final int BG_MODE_NORMAL = 0;
    private static final int BG_MODE_PAD_BLUR = 1;
    private static final int BG_MODE_PAD_SOLID = 2;

    private static final class ContainerBgState {
        final int mode;
        final int blurRadiusPx;

        ContainerBgState(int mode, int blurRadiusPx) {
            this.mode = mode;
            this.blurRadiusPx = blurRadiusPx;
        }
    }

    private static final WeakHashMap<View, ContainerBgState> CONTAINER_BG_MODES = new WeakHashMap<>();

    /**
     * Exact port of A16 PadDynamicIslandAnimationDelegateHelper.updateBigIslandContainerBackground.
     * Applies 50dp MiBlur + blend colors on advanced-blur tablets, or translucent #A82E2E2E fallback,
     * and restores normal solid black container background when expanded or for prop==0 once-islands.
     * Idempotent per container (and blur radius across DPI changes) to prevent 1-frame MiBlur
     * clear-and-rebuild flashes on repeated updateDarkLightMode calls.
     */
    static void applyPadContainerBackground(ClassLoader pluginCl, View container, boolean padBigStyle) {
        if (container == null) return;
        Context ctx = container.getContext();
        try {
            Class<?> blurCls = ReflectUtil.loadClass(pluginCl, "miui.systemui.util.MiBlurCompat");
            Method getBlurOpened = blurCls.getDeclaredMethod("getBackgroundBlurOpened", Context.class);
            Method setBgBlurMode = blurCls.getDeclaredMethod("setMiBackgroundBlurModeCompat", View.class, int.class);
            Method setBgBlurRadius = blurCls.getDeclaredMethod("setMiBackgroundBlurRadiusCompat", View.class, int.class);
            Method setViewBlurMode = blurCls.getDeclaredMethod("setMiViewBlurModeCompat", View.class, int.class);
            Method clearBlend = blurCls.getDeclaredMethod("clearMiBackgroundBlendColorCompat", View.class);
            Method setBlendColors = blurCls.getDeclaredMethod(
                    "setMiBackgroundBlendColors", View.class, int[].class);

            int desiredMode;
            if (padBigStyle) {
                boolean blurOpened = Boolean.TRUE.equals(getBlurOpened.invoke(null, ctx));
                boolean isLowDevice = isLowOrMidLowDevice(pluginCl);
                desiredMode = (!isLowDevice && blurOpened && container.getParent() != null)
                        ? BG_MODE_PAD_BLUR
                        : BG_MODE_PAD_SOLID;
            } else {
                desiredMode = BG_MODE_NORMAL;
            }

            int blurRadiusPx = desiredMode == BG_MODE_PAD_BLUR ? ReflectUtil.dp(ctx, 50.0f) : 0;

            ContainerBgState prev;
            synchronized (CONTAINER_BG_MODES) {
                prev = CONTAINER_BG_MODES.get(container);
            }
            if (prev != null && prev.mode == desiredMode) {
                if (desiredMode == BG_MODE_PAD_BLUR
                        && prev.blurRadiusPx == blurRadiusPx
                        && container.getBackground() == null) {
                    return;
                }
                if (desiredMode == BG_MODE_PAD_SOLID && container.getBackground() instanceof ColorDrawable) {
                    return;
                }
                if (desiredMode == BG_MODE_NORMAL && container.getBackground() != null) {
                    return;
                }
            }

            if (desiredMode == BG_MODE_PAD_BLUR) {
                clearBlend.invoke(null, container);
                setBgBlurMode.invoke(null, container, 1);
                setBgBlurRadius.invoke(null, container, blurRadiusPx);
                setViewBlurMode.invoke(null, container, 1);
                setBlendColors.invoke(null, container, PAD_BLUR_BLEND_COLORS);
                container.setBackground(null);
            } else if (desiredMode == BG_MODE_PAD_SOLID) {
                clearBlend.invoke(null, container);
                setViewBlurMode.invoke(null, container, 0);
                setBgBlurMode.invoke(null, container, 0);
                container.setBackground(new ColorDrawable(COLOR_PAD_BIG_ISLAND_BG));
            } else {
                clearBlend.invoke(null, container);
                setViewBlurMode.invoke(null, container, 0);
                setBgBlurMode.invoke(null, container, 0);
                Drawable bg = null;
                int bgId = ctx.getResources().getIdentifier(
                        "dynamic_island_background", "drawable", ctx.getPackageName());
                if (bgId != 0) {
                    bg = ctx.getResources().getDrawable(bgId, ctx.getTheme());
                }
                container.setBackground(bg != null ? bg : new ColorDrawable(Color.BLACK));
            }
            synchronized (CONTAINER_BG_MODES) {
                CONTAINER_BG_MODES.put(container, new ContainerBgState(desiredMode, blurRadiusPx));
            }
        } catch (Throwable t) {
            Log.w(TAG, "applyPadContainerBackground fallback: " + t.getMessage());
            container.setBackground(new ColorDrawable(
                    padBigStyle ? COLOR_PAD_BIG_ISLAND_BG : Color.BLACK));
        }
    }

    private static boolean isLowOrMidLowDevice(ClassLoader pluginCl) {
        try {
            Class<?> devCls = ReflectUtil.loadClass(pluginCl, "miui.systemui.util.DeviceUtils");
            Method isLow = devCls.getDeclaredMethod("isLowLevel");
            if (Boolean.TRUE.equals(isLow.invoke(null))) return true;
            Method isMidLow = devCls.getDeclaredMethod("isMidLowLevel");
            if (Boolean.TRUE.equals(isMidLow.invoke(null))) return true;
        } catch (Throwable ignored) {
        }
        return false;
    }

    static boolean isSmallContainer(ViewGroup vg) {
        if (vg == null) return false;
        String name = getEntryNameSafe(vg.getResources(), vg.getId());
        return "small_container".equals(name) || "fake_small_container".equals(name);
    }

    private static View findByName(View root, Resources res, String pkg, String name) {
        int id = res.getIdentifier(name, "id", pkg);
        return id != 0 ? root.findViewById(id) : null;
    }

    private static String getEntryNameSafe(Resources res, int id) {
        if (id == View.NO_ID || id == 0 || res == null) return null;
        try {
            return res.getResourceEntryName(id);
        } catch (Throwable ignored) {
            return null;
        }
    }

    /**
     * Erases overflowing text alpha smoothly (0 -> 100% DST_OUT) over the last 16dp without
     * painting any opaque black pixels onto the translucent frosted-glass Pad capsule.
     */
    private static final class PadTextFadeDrawable extends Drawable {
        private final View hostView;
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private int cachedWidth = -1;
        private boolean cachedFadeLeft = false;

        PadTextFadeDrawable(View hostView) {
            this.hostView = hostView;
            paint.setXfermode(new PorterDuffXfermode(PorterDuff.Mode.DST_OUT));
        }

        @Override
        public void draw(Canvas canvas) {
            Rect b = getBounds();
            int w = b.width();
            int h = b.height();
            if (w <= 0 || h <= 0) return;

            boolean fadeLeft = isAnchoredLeft();
            if (w != cachedWidth || fadeLeft != cachedFadeLeft || paint.getShader() == null) {
                cachedWidth = w;
                cachedFadeLeft = fadeLeft;
                int startColor = fadeLeft ? 0xFFFFFFFF : 0x00FFFFFF;
                int endColor = fadeLeft ? 0x00FFFFFF : 0xFFFFFFFF;
                paint.setShader(new LinearGradient(
                        0f, 0f, (float) w, 0f, startColor, endColor, Shader.TileMode.CLAMP));
            }
            canvas.drawRect(b, paint);
        }

        private boolean isAnchoredLeft() {
            ViewGroup.LayoutParams lp = hostView.getLayoutParams();
            if (lp instanceof FrameLayout.LayoutParams) {
                int abs = Gravity.getAbsoluteGravity(
                        ((FrameLayout.LayoutParams) lp).gravity,
                        hostView.getLayoutDirection());
                int horiz = abs & Gravity.HORIZONTAL_GRAVITY_MASK;
                if (horiz == Gravity.LEFT) return true;
                if (horiz == Gravity.RIGHT) return false;
            }
            return ReflectUtil.isRtl(hostView.getContext());
        }

        @Override
        public void setAlpha(int alpha) {
            paint.setAlpha(alpha);
        }

        @Override
        public void setColorFilter(ColorFilter colorFilter) {
            paint.setColorFilter(colorFilter);
        }

        @Override
        @SuppressWarnings("deprecation")
        public int getOpacity() {
            return PixelFormat.TRANSLUCENT;
        }
    }
}

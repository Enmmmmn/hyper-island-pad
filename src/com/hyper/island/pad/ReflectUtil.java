package com.hyper.island.pad;

import android.content.Context;
import android.content.res.Configuration;
import android.content.res.Resources;
import android.graphics.Point;
import android.util.DisplayMetrics;
import android.view.Display;
import android.view.View;
import android.view.WindowManager;

import java.lang.reflect.Constructor;
import java.lang.reflect.Executable;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.concurrent.ConcurrentHashMap;

import io.github.libxposed.api.XposedInterface;
import io.github.libxposed.api.XposedModule;

final class ReflectUtil {

    @SuppressWarnings("unused")
    private static final Object SENTINEL_FIELD_HOLDER = null;
    private static final Field MISSING_FIELD;
    private static final Method MISSING_METHOD;

    static {
        try {
            MISSING_FIELD = ReflectUtil.class.getDeclaredField("SENTINEL_FIELD_HOLDER");
            MISSING_METHOD = ReflectUtil.class.getDeclaredMethod("sentinelMethod");
        } catch (ReflectiveOperationException e) {
            throw new AssertionError(e);
        }
    }

    @SuppressWarnings("unused")
    private static void sentinelMethod() {}

    /**
     * Per-Class caches via ClassValue (available on API 34+; module minSdk=35).
     * Automatically isolates classes with identical names across reloaded plugin ClassLoaders
     * and allows unloaded ClassLoaders to be garbage-collected without leaking.
     */
    private static final ClassValue<ConcurrentHashMap<String, Field>> FIELD_CACHE =
            new ClassValue<ConcurrentHashMap<String, Field>>() {
                @Override
                protected ConcurrentHashMap<String, Field> computeValue(Class<?> type) {
                    return new ConcurrentHashMap<>();
                }
            };

    private static final ClassValue<ConcurrentHashMap<String, Method>> METHOD_CACHE =
            new ClassValue<ConcurrentHashMap<String, Method>>() {
                @Override
                protected ConcurrentHashMap<String, Method> computeValue(Class<?> type) {
                    return new ConcurrentHashMap<>();
                }
            };

    private ReflectUtil() {}

    static XposedInterface.HookHandle hookProtective(XposedModule module,
                                                     Executable executable,
                                                     XposedInterface.Hooker hooker) {
        return module.hook(executable)
                .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                .intercept(hooker);
    }

    static Class<?> loadClass(ClassLoader cl, String name) throws ClassNotFoundException {
        return Class.forName(name, false, cl);
    }

    static Method findDeclaredMethod(ClassLoader cl, String className, String methodName,
                                     Class<?>... paramTypes) throws Exception {
        Class<?> clazz = loadClass(cl, className);
        Method m = clazz.getDeclaredMethod(methodName, paramTypes);
        m.setAccessible(true);
        return m;
    }

    private static String methodCacheKey(String methodName, Class<?>[] paramTypes) {
        if (paramTypes == null || paramTypes.length == 0) {
            return methodName + "()";
        }
        StringBuilder sb = new StringBuilder(methodName.length() + paramTypes.length * 24 + 2);
        sb.append(methodName).append('(');
        for (int i = 0; i < paramTypes.length; i++) {
            if (i > 0) sb.append(',');
            Class<?> pt = paramTypes[i];
            sb.append(pt != null ? pt.getName() : "null");
        }
        sb.append(')');
        return sb.toString();
    }

    static Method findMethodInHierarchy(Class<?> clazz, String methodName, Class<?>... paramTypes) {
        if (clazz == null || methodName == null) return null;
        ConcurrentHashMap<String, Method> cache = METHOD_CACHE.get(clazz);
        String key = methodCacheKey(methodName, paramTypes);
        Method cached = cache.get(key);
        if (cached != null) {
            return cached == MISSING_METHOD ? null : cached;
        }
        Class<?> cur = clazz;
        while (cur != null) {
            try {
                Method m = cur.getDeclaredMethod(methodName, paramTypes);
                m.setAccessible(true);
                cache.put(key, m);
                return m;
            } catch (NoSuchMethodException ignored) {
                cur = cur.getSuperclass();
            }
        }
        cache.put(key, MISSING_METHOD);
        return null;
    }

    static Method findFirstMethodByName(ClassLoader cl, String className, String methodName) throws Exception {
        return findFirstMethodByName(cl, className, methodName, -1);
    }

    static Method findFirstMethodByName(ClassLoader cl, String className, String methodName,
                                        int minParamCount) throws Exception {
        Class<?> clazz = loadClass(cl, className);
        Method fallback = null;
        for (Method m : clazz.getDeclaredMethods()) {
            if (!methodName.equals(m.getName())) {
                continue;
            }
            if (minParamCount >= 0 && m.getParameterCount() < minParamCount) {
                continue;
            }
            if (m.isBridge() || m.isSynthetic()) {
                if (fallback == null) {
                    fallback = m;
                }
                continue;
            }
            m.setAccessible(true);
            return m;
        }
        if (fallback != null) {
            fallback.setAccessible(true);
            return fallback;
        }
        throw new NoSuchMethodException(className + "#" + methodName
                + (minParamCount >= 0 ? "(>=" + minParamCount + ")" : ""));
    }

    static Constructor<?> findFirstConstructor(ClassLoader cl, String className, int paramCount) throws Exception {
        Class<?> clazz = loadClass(cl, className);
        for (Constructor<?> c : clazz.getDeclaredConstructors()) {
            if (c.isSynthetic()) continue;
            if (c.getParameterCount() == paramCount) {
                c.setAccessible(true);
                return c;
            }
        }
        throw new NoSuchMethodException(className + "#<init>/" + paramCount);
    }

    static Field findField(Class<?> clazz, String name) {
        if (clazz == null || name == null) return null;
        ConcurrentHashMap<String, Field> cache = FIELD_CACHE.get(clazz);
        Field cached = cache.get(name);
        if (cached != null) {
            return cached == MISSING_FIELD ? null : cached;
        }
        Class<?> cur = clazz;
        while (cur != null) {
            try {
                Field f = cur.getDeclaredField(name);
                f.setAccessible(true);
                cache.put(name, f);
                return f;
            } catch (NoSuchFieldException ignored) {
                cur = cur.getSuperclass();
            }
        }
        cache.put(name, MISSING_FIELD);
        return null;
    }

    static Object getField(Object obj, String name) {
        if (obj == null) return null;
        Field f = findField(obj.getClass(), name);
        if (f == null) return null;
        try {
            return f.get(obj);
        } catch (Throwable ignored) {
            return null;
        }
    }

    static int getIntField(Object obj, String name, int fallback) {
        Object v = getField(obj, name);
        return v instanceof Number ? ((Number) v).intValue() : fallback;
    }

    static float getFloatField(Object obj, String name, float fallback) {
        Object v = getField(obj, name);
        return v instanceof Number ? ((Number) v).floatValue() : fallback;
    }

    static boolean getBooleanField(Object obj, String name, boolean fallback) {
        Object v = getField(obj, name);
        return v instanceof Boolean ? (Boolean) v : fallback;
    }

    static boolean setField(Object obj, String name, Object value) {
        if (obj == null) return false;
        Field f = findField(obj.getClass(), name);
        if (f == null) return false;
        try {
            f.set(obj, value);
            return true;
        } catch (Throwable ignored) {
            return false;
        }
    }

    static Object getStaticField(ClassLoader cl, String className, String fieldName) {
        try {
            Class<?> clazz = loadClass(cl, className);
            Field f = findField(clazz, fieldName);
            return f != null ? f.get(null) : null;
        } catch (Throwable ignored) {
            return null;
        }
    }

    static boolean setStaticField(ClassLoader cl, String className, String fieldName, Object value) {
        try {
            Class<?> clazz = loadClass(cl, className);
            Field f = findField(clazz, fieldName);
            if (f == null) return false;
            f.set(null, value);
            return true;
        } catch (Throwable ignored) {
            return false;
        }
    }

    static Object invoke(Object obj, String methodName) {
        if (obj == null) return null;
        Method m = findMethodInHierarchy(obj.getClass(), methodName);
        if (m == null) return null;
        try {
            return m.invoke(obj);
        } catch (Throwable ignored) {
            return null;
        }
    }

    static int dp(Context ctx, float dpValue) {
        float density = ctx.getResources().getDisplayMetrics().density;
        return Math.round(dpValue * density);
    }

    static float dpFloat(Context ctx, float dpValue) {
        return dpValue * ctx.getResources().getDisplayMetrics().density;
    }

    static boolean isRtl(Context ctx) {
        if (ctx == null) return false;
        return ctx.getResources().getConfiguration().getLayoutDirection() == View.LAYOUT_DIRECTION_RTL;
    }

    static boolean isLandscape(Context ctx) {
        if (ctx == null) return false;
        return ctx.getResources().getConfiguration().orientation == Configuration.ORIENTATION_LANDSCAPE;
    }

    @SuppressWarnings("deprecation")
    static int getScreenWidth(Context ctx) {
        if (ctx == null) return 0;
        try {
            WindowManager wm = (WindowManager) ctx.getSystemService(Context.WINDOW_SERVICE);
            if (wm != null) {
                return wm.getCurrentWindowMetrics().getBounds().width();
            }
        } catch (Throwable ignored) {
        }
        try {
            Display d = ctx.getDisplay();
            if (d != null) {
                Point p = new Point();
                d.getRealSize(p);
                return p.x;
            }
        } catch (Throwable ignored) {
        }
        DisplayMetrics dm = ctx.getResources().getDisplayMetrics();
        return dm.widthPixels;
    }

    static int getScreenHeight(Context ctx) {
        if (ctx == null) return 0;
        try {
            WindowManager wm = (WindowManager) ctx.getSystemService(Context.WINDOW_SERVICE);
            if (wm != null) {
                return wm.getCurrentWindowMetrics().getBounds().height();
            }
        } catch (Throwable ignored) {
        }
        DisplayMetrics dm = ctx.getResources().getDisplayMetrics();
        return dm.heightPixels;
    }

    static int getStatusBarHeight(Context ctx) {
        if (ctx == null) return 0;
        Resources res = ctx.getResources();
        int id = res.getIdentifier("status_bar_height", "dimen", "android");
        if (id != 0) {
            int h = res.getDimensionPixelSize(id);
            if (h > 0) return h;
        }
        return dp(ctx, 32f);
    }

    static int getDimenByName(Resources res, String pkg, String name, int fallbackPx) {
        if (res == null) return fallbackPx;
        int id = res.getIdentifier(name, "dimen", pkg);
        if (id != 0) {
            try {
                return res.getDimensionPixelSize(id);
            } catch (Throwable ignored) {
            }
        }
        return fallbackPx;
    }

    static boolean isTabletDevice(ClassLoader cl) {
        Object isPad = getStaticField(cl, "com.miui.utils.configs.MiuiConfigs", "IS_PAD");
        if (isPad instanceof Boolean) {
            return (Boolean) isPad;
        }
        Object isTablet = getStaticField(cl, "miui.os.Build", "IS_TABLET");
        if (isTablet instanceof Boolean) {
            return (Boolean) isTablet;
        }
        return false;
    }
}

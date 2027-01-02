package com.hyper.island.pad;

import android.util.Log;

import io.github.libxposed.api.XposedModule;
import io.github.libxposed.api.XposedModuleInterface;

/**
 * HyperIslandPad — HyperOS 3.3 Pad Super Island experience ported to
 * HyperOS 3.0 (Android 15) tablets by adapting the existing phone island layout.
 *
 * Modern Xposed API 102 (libxposed), static scope: com.android.systemui.
 */
public class PadIslandModule extends XposedModule {

    static final String TAG = "HyperIslandPad";
    private static final String TARGET_PKG = "com.android.systemui";

    @Override
    public void onPackageLoaded(XposedModuleInterface.PackageLoadedParam param) {
        if (!param.isFirstPackage() || !TARGET_PKG.equals(param.getPackageName())) {
            return;
        }
        ClassLoader sysUiCl = param.getDefaultClassLoader();
        if (!ReflectUtil.isTabletDevice(sysUiCl)) {
            log(Log.INFO, TAG, "Non-tablet device detected, skipping HyperIslandPad hooks");
            return;
        }
        log(Log.INFO, TAG, "Installing HyperIslandPad hooks, api=" + getApiVersion());
        SystemUiHooks.install(this, sysUiCl);
    }
}

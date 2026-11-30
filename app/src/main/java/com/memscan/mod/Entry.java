package com.memscan.mod;

import android.app.Activity;

import de.robv.android.xposed.IXposedHookLoadPackage;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;
import de.robv.android.xposed.callbacks.XC_LoadPackage;

public class Entry implements IXposedHookLoadPackage {
    private static boolean hooked = false;

    @Override
    public void handleLoadPackage(XC_LoadPackage.LoadPackageParam lpparam) throws Throwable {
        if (lpparam == null || lpparam.packageName == null) return;
        if (lpparam.packageName.equals("com.memscan.mod") || lpparam.packageName.equals("android")) return;
        synchronized (Entry.class) {
            if (hooked) return;
            hooked = true;
        }
        XposedHelpers.findAndHookMethod(Activity.class, "onResume", new XC_MethodHook() {
            @Override
            protected void afterHookedMethod(MethodHookParam param) {
                try {
                    Panel.onResume((Activity) param.thisObject);
                } catch (Throwable t) {
                    XposedBridge.log("MemScan onResume: " + t);
                }
            }
        });
        XposedHelpers.findAndHookMethod(Activity.class, "onPause", new XC_MethodHook() {
            @Override
            protected void beforeHookedMethod(MethodHookParam param) {
                try {
                    Panel.onPause((Activity) param.thisObject);
                } catch (Throwable t) {
                    XposedBridge.log("MemScan onPause: " + t);
                }
            }
        });
        XposedBridge.log("MemScan Mod active in " + lpparam.packageName);
    }
}
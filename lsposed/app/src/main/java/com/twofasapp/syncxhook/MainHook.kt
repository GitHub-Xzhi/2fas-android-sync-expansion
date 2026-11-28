package com.twofasapp.syncxhook

import com.twofasapp.syncxhook.hook.DataLayerHooks
import com.twofasapp.syncxhook.hook.UiEntryHook
import de.robv.android.xposed.IXposedHookLoadPackage
import de.robv.android.xposed.callbacks.XC_LoadPackage

// LSPosed 模块入口：只在官方 2FAS 进程内装载 Hook。
class MainHook : IXposedHookLoadPackage {

    override fun handleLoadPackage(lpparam: XC_LoadPackage.LoadPackageParam) {
        if (lpparam.packageName != HostPackage) {
            return
        }

        DataLayerHooks.install(lpparam.classLoader)
        UiEntryHook.install(lpparam.classLoader)
    }

    private companion object {
        const val HostPackage = "com.twofasapp"
    }
}

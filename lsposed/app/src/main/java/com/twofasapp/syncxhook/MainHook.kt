package com.twofasapp.syncxhook

import android.util.Log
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

        Log.i(Tag, "Loading hooks into ${lpparam.packageName}")

        // 诊断：确认模块加载器能否看到宿主的 Compose 运行时，决定注入 UI 的实现路径。
        runCatching {
            val moduleLoader = MainHook::class.java.classLoader
            Log.i(
                Tag,
                "moduleLoader=${moduleLoader.javaClass.name} parent=${moduleLoader.parent?.javaClass?.name} " +
                    "grandParent=${moduleLoader.parent?.parent?.javaClass?.name}",
            )

            val composer = Class.forName("androidx.compose.runtime.Composer", false, moduleLoader)
            Log.i(Tag, "Composer resolved by=${composer.classLoader?.javaClass?.name}")

            val hostLoader = lpparam.classLoader
            val hostComposer = runCatching {
                Class.forName("androidx.compose.runtime.Composer", false, hostLoader)
            }.getOrNull()
            Log.i(
                Tag,
                "hostComposer=${hostComposer?.classLoader?.javaClass?.name} same=${hostComposer === composer}",
            )
        }.onFailure { Log.w(Tag, "loader diagnostics failed", it) }

        DataLayerHooks.install(lpparam.classLoader)
        UiEntryHook.install(lpparam.classLoader)

        Log.i(Tag, "Hooks installed")
    }

    private companion object {
        const val Tag = "SyncxHook"
        const val HostPackage = "com.twofasapp"
    }
}

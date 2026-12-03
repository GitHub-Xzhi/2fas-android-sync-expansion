package com.twofasapp.syncxhook

import android.util.Log
import de.robv.android.xposed.IXposedHookZygoteInit

// 独立入口：LSPosed 的 xposed_init 支持多行，Zygote 阶段与 LoadPackage 阶段
// 必须由不同的类实现，否则 LoadPackage 不会被调度。
class ZygoteHook : IXposedHookZygoteInit {

    override fun initZygote(startupParam: IXposedHookZygoteInit.StartupParam) {
        ModulePath.value = startupParam.modulePath
        Log.e(MainHook.Tag, "initZygote modulePath=${startupParam.modulePath}")
    }
}

package com.twofasapp.syncxhook

// 模块 APK 的绝对路径。由 ZygoteHook 在 initZygote 阶段写入，
// 宿主内注入的原生 View 据此加载模块资源（syncx 全部语言文案）。
internal object ModulePath {
    @Volatile
    var value: String? = null
}

package com.twofasapp.syncxhook.ui

import android.content.Context
import android.content.res.AssetManager
import android.util.Log
import com.twofasapp.syncxhook.ModulePath
import java.io.InputStream

// 宿主进程读取模块 APK 的 assets：通过模块路径直接挂载 AssetManager。
// 文案以 XML 资源原样打包在 assets/i18n/values*/ 下，运行时按系统语言挑选，
// 既绕开 Android 11+ 的包可见性限制，也绕开多资源表在宿主进程中的语言解析问题。
internal object ModuleResources {

    private const val Tag = "SyncxHook"

    @Volatile
    private var assetManager: AssetManager? = null

    fun ensure(context: Context) {
        if (assetManager != null) return
        synchronized(this) {
            if (assetManager != null) return
            val path = ModulePath.value ?: run {
                Log.e(Tag, "module path unavailable, using built-in strings")
                return
            }
            runCatching {
                val assets = AssetManager::class.java.getDeclaredConstructor().newInstance()
                val cookie = AssetManager::class.java
                    .getMethod("addAssetPath", String::class.java)
                    .invoke(assets, path) as Int
                check(cookie != 0) { "addAssetPath failed" }
                assetManager = assets
                Log.i(Tag, "module assets mounted path=$path")
            }.onFailure { Log.e(Tag, "module assets unavailable", it) }
        }
    }

    fun open(path: String): InputStream? {
        val assets = assetManager ?: run {
            val context = HostStateBridge.context() ?: return null
            ensure(context)
            assetManager
        } ?: return null
        return runCatching { assets.open(path) }.getOrNull()
    }
}

// 避免 ui 包直接依赖 HostState 的具体类型，便于后续替换。
private object HostStateBridge {
    fun context(): Context? = com.twofasapp.syncxhook.HostState.currentActivity?.get()
        ?: com.twofasapp.syncxhook.HostState.appContext
}

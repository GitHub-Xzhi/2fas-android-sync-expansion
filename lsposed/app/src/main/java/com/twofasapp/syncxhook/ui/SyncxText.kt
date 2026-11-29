package com.twofasapp.syncxhook.ui

import android.content.Context

// 界面文案访问。
// 模块 App 进程内直接读自身资源；官方 2FAS 进程内不能跨包读模块资源
// （Android 11+ 包可见性会拒绝 createPackageContext），改用内置文案表。
class SyncxText private constructor(private val resolver: (Int) -> String) {

    companion object {
        fun forModule(context: Context): SyncxText = SyncxText { id -> context.getString(id) }

        fun forHost(): SyncxText = SyncxText { id -> SyncxStrings.resolve(id) }
    }

    fun get(id: Int): String = resolver(id)

    fun get(id: Int, vararg formatArgs: Any): String = String.format(resolver(id), *formatArgs)
}

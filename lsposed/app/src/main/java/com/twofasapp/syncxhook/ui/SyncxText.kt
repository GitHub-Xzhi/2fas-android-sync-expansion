package com.twofasapp.syncxhook.ui

import android.content.Context
import androidx.annotation.StringRes

// 界面文案访问：模块 App 进程内用自身 context，
// 宿主进程内用 createPackageContext("com.twofasapp.syncxhook") 拿到的模块 context，
// 避免在官方进程里通过 stringResource 解析模块 R 资源 ID。
class SyncxText(private val context: Context) {

    fun get(@StringRes id: Int): String = context.getString(id)

    fun get(@StringRes id: Int, vararg formatArgs: Any): String = context.getString(id, *formatArgs)
}

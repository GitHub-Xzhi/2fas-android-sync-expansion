package com.twofasapp.syncxhook.config

import android.net.Uri

// 宿主进程与模块 App 之间共享配置的契约。
// 宿主进程经 ContentResolver.call() 读写模块 App 的加密偏好；
// 模块 App 保存后 notifyChange，宿主的 ContentObserver 重载配置。
object ConfigContracts {
    const val AUTHORITY = "com.twofasapp.syncxhook.config"

    val CONTENT_URI: Uri = Uri.parse("content://$AUTHORITY")

    const val METHOD_GET_CONFIG = "get_config"
    const val METHOD_SET_CONFIG = "set_config"

    const val KEY_CONFIG = "config"
}

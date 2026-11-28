package com.twofasapp.syncxhook.config

import android.net.Uri

// 宿主进程与模块 App 之间共享配置与状态的契约。
// 宿主进程经 ContentResolver.call() 读写模块 App 的加密偏好；
// 模块 App 保存后 notifyChange，宿主的 ContentObserver 重载配置。
// 反向：宿主进程把云同步状态快照写入模块 App，同步设置页据此渲染。
object ConfigContracts {
    const val AUTHORITY = "com.twofasapp.syncxhook.config"

    val CONTENT_URI: Uri = Uri.parse("content://$AUTHORITY")

    val SNAPSHOT_URI: Uri = Uri.parse("content://$AUTHORITY/snapshot")

    const val METHOD_GET_CONFIG = "get_config"
    const val METHOD_SET_CONFIG = "set_config"
    const val METHOD_PUT_SNAPSHOT = "put_snapshot"

    const val KEY_CONFIG = "config"

    const val KEY_ACCOUNT = "account"
    const val KEY_STATE = "state"
    const val KEY_LAST_SYNC = "lastSyncMillis"
    const val KEY_REFERENCE = "reference"
    const val KEY_SYNC_STATUS = "syncStatus"

    // 模块 App → 宿主进程的命令广播。
    const val COMMAND_ACTION = "com.twofasapp.syncxhook.action.COMMAND"
    const val EXTRA_COMMAND = "command"
    const val COMMAND_SYNC_NOW = "sync_now"
    const val COMMAND_WIPE_SYNCX = "wipe_syncx"
    const val EXTRA_PASSWORD = "password"
}

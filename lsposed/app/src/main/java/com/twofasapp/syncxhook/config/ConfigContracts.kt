package com.twofasapp.syncxhook.config

// 宿主进程的命令广播契约：外部脚本 / adb 可以触发同步，模块本身不再声明 Activity。
object ConfigContracts {
    const val COMMAND_ACTION = "com.twofasapp.syncxhook.action.COMMAND"
    const val EXTRA_COMMAND = "command"
    const val COMMAND_SYNC_NOW = "sync_now"
    const val COMMAND_WIPE_SYNCX = "wipe_syncx"
    const val EXTRA_PASSWORD = "password"
}

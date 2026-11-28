package com.twofasapp.syncxhook.ui

import com.twofasapp.common.time.TimeProvider

// 模块 App 进程使用的系统时间源。
// 宿主进程由官方 Koin 提供 TimeProvider，本实现只服务于模块 App 自身的界面操作。
class SystemTimeProvider : TimeProvider {
    override fun systemCurrentTime(): Long = System.currentTimeMillis()
    override fun systemElapsedTime(): Long = android.os.SystemClock.elapsedRealtime()
    override fun realCurrentTime(): Long = System.currentTimeMillis()
}

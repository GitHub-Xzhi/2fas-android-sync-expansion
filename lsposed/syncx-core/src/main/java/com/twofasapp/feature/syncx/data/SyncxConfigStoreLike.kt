package com.twofasapp.feature.syncx.data

import kotlinx.coroutines.flow.StateFlow

// 配置仓库抽象。
// 宿主进程：HookConfigStore 通过 ContentResolver 桥接模块 App 的加密偏好；
// 模块 App 进程：SyncxConfigStore 直接读写 EncryptedSharedPreferences。
interface SyncxConfigStoreLike {
    val flow: StateFlow<SyncxConfig?>

    suspend fun get(): SyncxConfig

    suspend fun save(config: SyncxConfig)
}

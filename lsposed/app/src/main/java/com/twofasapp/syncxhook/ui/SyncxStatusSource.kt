package com.twofasapp.syncxhook.ui

import kotlinx.coroutines.flow.Flow

// 同步状态快照：提供方配置页与同步设置页共用。
// 模块 App 从模块私有偏好读取（宿主进程写入的快照），
// 宿主进程直接从 Koin 的备份状态流读取真值。
data class SyncxStatusSnapshot(
    val account: String? = null,
    val isActive: Boolean = false,
    val isSyncxAccount: Boolean = false,
    val lastSyncMillis: Long = 0L,
    val encrypted: Boolean = false,
    val syncStatus: String? = null,
)

interface SyncxStatusSource {

    suspend fun load(): SyncxStatusSnapshot

    fun observe(): Flow<SyncxStatusSnapshot>
}

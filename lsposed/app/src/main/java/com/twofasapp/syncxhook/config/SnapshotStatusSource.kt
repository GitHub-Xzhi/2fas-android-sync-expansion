package com.twofasapp.syncxhook.config

import com.twofasapp.syncxhook.ui.SyncxStatusSource
import com.twofasapp.syncxhook.ui.SyncxStatusSnapshot
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.map

// 模块 App 的状态源：读取宿主进程经 Provider 写入的快照（普通偏好文件 2fas-syncx-snapshot）。
class SnapshotStatusSource(private val repo: SyncxSnapshotRepo) : SyncxStatusSource {

    override suspend fun load(): SyncxStatusSnapshot = repo.reload().toSnapshot()

    override fun observe(): Flow<SyncxStatusSnapshot> =
        repo.flow.filterNotNull().map { it.toSnapshot() }
}

private fun SyncxSnapshot.toSnapshot(): SyncxStatusSnapshot {
    return SyncxStatusSnapshot(
        account = account,
        isActive = isActive,
        isSyncxAccount = isSyncx,
        lastSyncMillis = lastSyncMillis,
        encrypted = encrypted,
        syncStatus = syncStatus,
    )
}

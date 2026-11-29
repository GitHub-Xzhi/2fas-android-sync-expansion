package com.twofasapp.syncxhook.hook

import com.twofasapp.data.services.domain.CloudSyncAccounts
import com.twofasapp.data.services.local.BackupLocalSource
import com.twofasapp.data.services.local.model.RemoteBackupStatusEntity
import com.twofasapp.syncxhook.HostState
import com.twofasapp.syncxhook.ui.SyncxStatusSource
import com.twofasapp.syncxhook.ui.SyncxStatusSnapshot
import de.robv.android.xposed.XposedHelpers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

// 宿主进程的状态源：直接读已缓存的备份仓库实例，不依赖模块 App 的中转快照，
// 界面显示的就是官方 App 当前真实状态。
class HostStatusSource : SyncxStatusSource {

    override suspend fun load(): SyncxStatusSnapshot {
        return withTimeoutOrNull(LoadTimeoutMillis) {
            runCatching { observe().first() }.getOrNull()
        } ?: SyncxStatusSnapshot()
    }

    override fun observe(): Flow<SyncxStatusSnapshot> {
        val repository = HostState.backupRepository ?: return emptyFlow()
        val local = runCatching {
            XposedHelpers.getObjectField(repository, "local") as BackupLocalSource
        }.getOrNull() ?: return emptyFlow()

        return combine(
            local.observeRemoteBackupStatus(),
            repository.observeCloudSyncStatus(),
        ) { status, syncStatus ->
            SyncxStatusSnapshot(
                account = status.account,
                isActive = status.state == RemoteBackupStatusEntity.State.ACTIVE,
                isSyncxAccount = CloudSyncAccounts.isSyncx(status.account),
                lastSyncMillis = status.lastSyncMillis,
                encrypted = status.reference.isNullOrBlank().not(),
                syncStatus = syncStatus::class.simpleName,
            )
        }
    }

    private companion object {
        const val LoadTimeoutMillis = 1500L
    }
}

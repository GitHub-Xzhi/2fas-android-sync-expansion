package com.twofasapp.syncxhook.hook

import android.app.Application
import android.os.Bundle
import android.util.Log
import com.twofasapp.data.services.BackupRepository
import com.twofasapp.data.services.domain.CloudSyncAccounts
import com.twofasapp.data.services.domain.CloudSyncStatus
import com.twofasapp.data.services.domain.CloudSyncTrigger
import com.twofasapp.data.services.local.BackupLocalSource
import com.twofasapp.data.services.local.model.RemoteBackupStatusEntity
import com.twofasapp.feature.syncx.data.SyncxConfig
import com.twofasapp.feature.syncx.data.SyncxProvider
import com.twofasapp.syncxhook.config.ConfigContracts
import com.twofasapp.syncxhook.config.HookConfigStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.launch
import org.koin.core.context.GlobalContext

// 状态协调：官方 App 的 UI 无法直接驱动扩展同步，
// 这里在宿主进程内观察「配置流 × 备份状态流 × 同步状态流」，
// 把配置变化翻译成上游的云同步调用，并把状态快照推给模块 App 的同步设置页。
class HostReconciler(
    private val appContext: Application,
    private val configStore: HookConfigStore,
) {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    fun start() {
        scope.launch {
            // 首次主动拉取一次配置，让配置流有值并触发首轮协调。
            runCatching { configStore.get() }

            combine(
                configStore.flow.filterNotNull(),
                backupLocalSource().observeRemoteBackupStatus(),
                backupRepository().observeCloudSyncStatus(),
            ) { config, status, syncStatus ->
                Triple(config.normalized(), status, syncStatus)
            }.collect { (config, status, syncStatus) ->
                reconcile(config, status)
                pushSnapshot(status, syncStatus)
            }
        }
    }

    private fun backupLocalSource(): BackupLocalSource = GlobalContext.get().get()

    private fun backupRepository(): BackupRepository = GlobalContext.get().get()

    private suspend fun reconcile(config: SyncxConfig, status: RemoteBackupStatusEntity) {
        val primary = config.primaryProvider()

        // 扩展同步全部关闭：若当前云状态被扩展同步占用，则恢复为未配置。
        if (primary == null) {
            if (
                status.state == RemoteBackupStatusEntity.State.ACTIVE &&
                CloudSyncAccounts.isSyncx(status.account)
            ) {
                backupRepository().setCloudSyncNotConfigured()
            }

            return
        }

        // 启用扩展同步：写入 ACTIVE（账号=提供方标签），并在需要时触发同步。
        // Google Drive 已生效的账号保持原样，扩展提供方作为并行的写入目标。
        val statusProvider = config.providerFromAccount(status.account)
        val staleStatus = statusProvider != null && config.isEnabled(statusProvider).not()
        val needsWrite = status.state != RemoteBackupStatusEntity.State.ACTIVE ||
            status.account.isNullOrBlank() ||
            staleStatus

        if (needsWrite) {
            backupRepository().setCloudSyncActive(config.accountLabel(primary))

            val lastSync = when (primary) {
                SyncxProvider.WEBDAV -> config.webDavLastSyncMillis
                SyncxProvider.S3 -> config.s3LastSyncMillis
            }

            backupRepository().dispatchCloudSync(
                if (lastSync > 0) CloudSyncTrigger.AppStart else CloudSyncTrigger.FirstConnect,
            )
        }
    }

    // 把云状态快照写入模块 App，同步设置页据此显示账号、状态与最后同步时间。
    private fun pushSnapshot(status: RemoteBackupStatusEntity, syncStatus: CloudSyncStatus) {
        runCatching {
            val payload = Bundle().apply {
                putString(ConfigContracts.KEY_ACCOUNT, status.account)
                putString(ConfigContracts.KEY_STATE, status.state.name)
                putLong(ConfigContracts.KEY_LAST_SYNC, status.lastSyncMillis)
                putString(ConfigContracts.KEY_REFERENCE, status.reference)
                putString(ConfigContracts.KEY_SYNC_STATUS, syncStatus::class.simpleName)
            }

            appContext.contentResolver.call(
                ConfigContracts.SNAPSHOT_URI,
                ConfigContracts.METHOD_PUT_SNAPSHOT,
                null,
                payload,
            )
        }.onFailure { Log.w(Tag, "pushSnapshot failed", it) }
    }

    private companion object {
        const val Tag = "SyncxHook"
    }
}

package com.twofasapp.syncxhook.hook

import com.twofasapp.data.services.BackupRepository
import com.twofasapp.data.services.domain.CloudSyncAccounts
import com.twofasapp.data.services.domain.CloudSyncTrigger
import com.twofasapp.data.services.local.BackupLocalSource
import com.twofasapp.data.services.local.model.RemoteBackupStatusEntity
import com.twofasapp.feature.syncx.data.SyncxConfig
import com.twofasapp.feature.syncx.data.SyncxProvider
import com.twofasapp.syncxhook.HostState
import com.twofasapp.syncxhook.config.HookConfigStore
import de.robv.android.xposed.XposedHelpers
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.launch

// 状态协调：官方 App 的 UI 无法直接驱动扩展同步，
// 这里在宿主进程内观察「配置流 × 备份状态流 × 同步状态流」，
// 把配置变化翻译成上游的云同步调用。
class HostReconciler(
    private val configStore: HookConfigStore,
) {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    fun start() {
        scope.launch {
            // 首次主动拉取一次配置，让配置流有值并触发首轮协调。
            runCatching { configStore.get() }

            val repository = HostState.backupRepository ?: return@launch
            val local = runCatching {
                XposedHelpers.getObjectField(repository, "local") as BackupLocalSource
            }.getOrNull() ?: return@launch

            combine(
                configStore.flow.filterNotNull(),
                local.observeRemoteBackupStatus(),
                repository.observeCloudSyncStatus(),
            ) { config, status, syncStatus ->
                Triple(config.normalized(), status, syncStatus)
            }.collect { (config, status, _) ->
                reconcile(config, status, repository)
            }
        }
    }

    private suspend fun reconcile(
        config: SyncxConfig,
        status: RemoteBackupStatusEntity,
        repository: BackupRepository,
    ) {
        val primary = config.primaryProvider()

        // 扩展同步全部关闭：若当前云状态被扩展同步占用，则恢复为未配置。
        if (primary == null) {
            if (
                status.state == RemoteBackupStatusEntity.State.ACTIVE &&
                CloudSyncAccounts.isSyncx(status.account)
            ) {
                repository.setCloudSyncNotConfigured()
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
            repository.setCloudSyncActive(config.accountLabel(primary))

            val lastSync = when (primary) {
                SyncxProvider.WEBDAV -> config.webDavLastSyncMillis
                SyncxProvider.S3 -> config.s3LastSyncMillis
            }

            repository.dispatchCloudSync(
                if (lastSync > 0) CloudSyncTrigger.AppStart else CloudSyncTrigger.FirstConnect,
            )
        }
    }
}

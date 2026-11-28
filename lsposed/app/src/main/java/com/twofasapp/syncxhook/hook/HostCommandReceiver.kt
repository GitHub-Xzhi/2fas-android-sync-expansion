package com.twofasapp.syncxhook.hook

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.util.Log
import com.twofasapp.data.cloud.googledrive.GoogleDrive
import com.twofasapp.data.services.BackupRepository
import com.twofasapp.data.services.domain.CloudSyncAccounts
import com.twofasapp.data.services.domain.CloudSyncTrigger
import com.twofasapp.data.services.local.BackupLocalSource
import com.twofasapp.feature.syncx.data.SyncxProvider
import com.twofasapp.syncxhook.HostState
import com.twofasapp.syncxhook.config.ConfigContracts
import kotlinx.coroutines.GlobalScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import org.koin.core.context.GlobalContext

// 宿主进程的命令接收器：模块 App 无法直接调用官方 2FAS 的仓库层，
// 配置页的「立即同步 / 删除云端备份」通过广播交给宿主进程执行。
class HostCommandReceiver(private val context: Context) {

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(receiverContext: Context?, intent: Intent?) {
            if (intent?.action != ConfigContracts.COMMAND_ACTION) {
                return
            }

            when (intent.getStringExtra(ConfigContracts.EXTRA_COMMAND)) {
                ConfigContracts.COMMAND_SYNC_NOW -> {
                    handleSyncNow(intent.getStringExtra(ConfigContracts.EXTRA_PASSWORD))
                }

                ConfigContracts.COMMAND_WIPE_SYNCX -> {
                    handleWipeSyncx()
                }
            }
        }
    }

    fun register() {
        context.registerReceiver(receiver, IntentFilter(ConfigContracts.COMMAND_ACTION))
    }

    // 立即同步：从未成功同步过用 FirstConnect；带密码时按 EnterPassword 解锁远端备份。
    private fun handleSyncNow(password: String?) {
        GlobalScope.launch(Dispatchers.IO) {
            runCatching {
                val config = HostState.hookConfigStore?.get() ?: return@runCatching
                val primary = config.primaryProvider() ?: return@runCatching

                val lastSync = when (primary) {
                    SyncxProvider.WEBDAV -> config.webDavLastSyncMillis
                    SyncxProvider.S3 -> config.s3LastSyncMillis
                }

                val trigger = when {
                    password.isNullOrBlank().not() -> CloudSyncTrigger.EnterPassword
                    lastSync > 0 -> CloudSyncTrigger.AppStart
                    else -> CloudSyncTrigger.FirstConnect
                }

                GlobalContext.get().get<BackupRepository>()
                    .dispatchCloudSync(trigger, password)
            }.onFailure { Log.w(Tag, "handleSyncNow failed", it) }
        }
    }

    // 删除扩展同步的云端备份：路由层只删已启用的扩展提供方，不影响 Google Drive。
    // 只有当前云状态被扩展同步占用时才清空统一状态。
    private fun handleWipeSyncx() {
        GlobalScope.launch(Dispatchers.IO) {
            runCatching {
                val koin = GlobalContext.get()
                val repository = koin.get<BackupRepository>()
                val status = koin.get<BackupLocalSource>().getRemoteBackupStatus()

                koin.get<GoogleDrive>().deleteBackupFiles()

                if (CloudSyncAccounts.isSyncx(status.account)) {
                    repository.setCloudSyncNotConfigured()
                }
            }.onFailure { Log.w(Tag, "handleWipeSyncx failed", it) }
        }
    }

    private companion object {
        const val Tag = "SyncxHook"
    }
}

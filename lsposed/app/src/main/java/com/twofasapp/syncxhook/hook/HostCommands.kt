package com.twofasapp.syncxhook.hook

import android.util.Log
import com.twofasapp.data.cloud.googledrive.GoogleDrive
import com.twofasapp.data.services.BackupRepository
import com.twofasapp.data.services.domain.CloudSyncAccounts
import com.twofasapp.data.services.domain.CloudSyncTrigger
import com.twofasapp.data.services.local.BackupLocalSource
import com.twofasapp.feature.syncx.data.SyncxProvider
import com.twofasapp.syncxhook.HostState
import kotlinx.coroutines.GlobalScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import org.koin.core.context.GlobalContext

// 宿主进程内的命令执行：官方 App 内注入的界面直接调用，
// 模块 App 的广播入口（HostCommandReceiver）也复用同一份逻辑。
object HostCommands {

    // 立即同步：从未成功同步过用 FirstConnect；带密码时按 EnterPassword 解锁远端备份。
    fun syncNow(password: String?) {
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

                GlobalContext.get().get<BackupRepository>().dispatchCloudSync(trigger, password)
            }.onFailure { Log.w(Tag, "syncNow failed", it) }
        }
    }

    // 删除扩展同步的云端备份：路由层只删已启用的扩展提供方，不影响 Google Drive。
    // 只有当前云状态被扩展同步占用时才清空统一状态。
    fun wipeSyncx() {
        GlobalScope.launch(Dispatchers.IO) {
            runCatching {
                val koin = GlobalContext.get()
                val repository = koin.get<BackupRepository>()
                val status = koin.get<BackupLocalSource>().getRemoteBackupStatus()

                koin.get<GoogleDrive>().deleteBackupFiles()

                if (CloudSyncAccounts.isSyncx(status.account)) {
                    repository.setCloudSyncNotConfigured()
                }
            }.onFailure { Log.w(Tag, "wipeSyncx failed", it) }
        }
    }

    private const val Tag = "SyncxHook"
}

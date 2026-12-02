package com.twofasapp.syncxhook.hook

import android.os.Handler
import android.os.Looper
import android.util.Log
import com.twofasapp.data.services.domain.CloudSyncAccounts
import com.twofasapp.data.services.domain.CloudSyncStatus
import com.twofasapp.data.services.domain.CloudSyncTrigger
import com.twofasapp.data.services.local.BackupLocalSource
import com.twofasapp.data.services.local.model.isSet
import com.twofasapp.feature.syncx.data.CloudFileInfo
import com.twofasapp.feature.syncx.data.CloudListResult
import com.twofasapp.feature.syncx.data.CloudReadResult
import com.twofasapp.feature.syncx.data.CloudStoreError
import com.twofasapp.feature.syncx.data.CloudStoreFactory
import com.twofasapp.feature.syncx.data.CloudWriteResult
import com.twofasapp.feature.syncx.data.SyncxBackupFilePrefix
import com.twofasapp.feature.syncx.data.SyncxBackupFiles
import com.twofasapp.feature.syncx.data.SyncxConfig
import com.twofasapp.feature.syncx.data.SyncxProvider
import com.twofasapp.feature.syncx.data.createSyncxHttpClient
import com.twofasapp.syncxhook.HostState
import com.twofasapp.syncxhook.ui.SystemTimeProvider
import de.robv.android.xposed.XposedHelpers
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.GlobalScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

// 宿主进程内的命令执行：官方 App 内注入的界面直接调用，
// 模块 App 的广播入口（HostCommandReceiver）也复用同一份逻辑。
// 行为对齐 feature/syncx 的 SyncxSettingsViewModel：
// 手动备份写带时间戳的快照、启用/停用走统一云状态、云端文件管理走 CloudFileStore。
object HostCommands {

    // 命令结果统一回主线程，注入页面只负责展示。
    data class CommandResult(
        val success: Boolean,
        val fileName: String? = null,
        val message: String? = null,
        val error: CloudStoreError? = null,
    )

    // 立即同步：从未成功同步过用 FirstConnect；带密码时按 EnterPassword 解锁远端备份。
    fun syncNow(password: String?) {
        GlobalScope.launch(Dispatchers.IO) {
            runCatching {
                val repository = HostState.resolveRepository() ?: return@runCatching
                val config = HostState.hookConfigStore?.get() ?: return@runCatching
                val primary = config.primaryProvider() ?: return@runCatching

                val lastSync = lastSyncMillis(config, primary)

                val trigger = when {
                    password.isNullOrBlank().not() -> CloudSyncTrigger.EnterPassword
                    lastSync > 0 -> CloudSyncTrigger.AppStart
                    else -> CloudSyncTrigger.FirstConnect
                }

                repository.dispatchCloudSync(trigger, password)
            }.onFailure { Log.w(Tag, "syncNow failed", it) }
        }
    }

    // 页面上的「立即同步」：提供方固定，密码取宿主当前的备份密码，trigger 按最近一次同步时间判断。
    fun syncNow(provider: SyncxProvider, onDone: (CommandResult) -> Unit = {}) {
        GlobalScope.launch(Dispatchers.IO) {
            val result = runCatching {
                val repository = HostState.resolveRepository()
                    ?: return@runCatching CommandResult(false, message = "备份服务尚未就绪")
                val config = HostState.hookConfigStore?.get()
                    ?: return@runCatching CommandResult(false, message = "同步配置不可用")

                val password = HostState.backupPassword
                val trigger = if (lastSyncMillis(config, provider) > 0) {
                    CloudSyncTrigger.AppStart
                } else {
                    CloudSyncTrigger.FirstConnect
                }
                repository.dispatchCloudSync(trigger, password)
                CommandResult(true)
            }.getOrElse { CommandResult(false, message = it.message ?: "同步失败") }

            deliver { onDone(result) }
        }
    }

    // 「立即备份」：与 syncx 的 backupNow 一致，额外写一个带时间戳的快照文件，
    // 自动同步文件保持原名，不参与这里的手动备份。
    fun backupNow(provider: SyncxProvider, onDone: (CommandResult) -> Unit = {}) {
        GlobalScope.launch(Dispatchers.IO) {
            var client: io.ktor.client.HttpClient? = null
            val result = try {
                val repository = HostState.resolveRepository()
                    ?: return@launch deliver { onDone(CommandResult(false, message = "备份服务尚未就绪")) }
                val config = HostState.hookConfigStore?.get()
                    ?: return@launch deliver { onDone(CommandResult(false, message = "同步配置不可用")) }

                val status = runCatching { repository.observeCloudBackupStatus().first() }.getOrNull()
                val remoteKey = runCatching { repository.getRemoteBackupKey() }.getOrNull()
                val password = HostState.backupPassword

                // 与 syncx 相同的保护：云端已加密但本机既没有密码也没有加密密钥时，不写明文备份。
                if (status?.encrypted == true && password.isNullOrEmpty() && remoteKey.isSet().not()) {
                    return@launch deliver {
                        onDone(CommandResult(false, message = "备份已加密，但本机没有可用的备份密码"))
                    }
                }

                val content = repository.createBackupContentSerialized(
                    password = password,
                    keyEncoded = remoteKey?.keyEncoded?.ifBlank { null },
                    saltEncoded = remoteKey?.saltEncoded?.ifBlank { null },
                    account = config.accountLabel(provider),
                )

                client = createSyncxHttpClient()
                val store = CloudStoreFactory(client, SystemTimeProvider(), Dispatchers.IO)
                    .create(config, provider)
                    ?: return@launch deliver { onDone(CommandResult(false, message = "同步配置不完整")) }

                val fileName = SyncxBackupFiles.snapshotName(System.currentTimeMillis())
                when (val write = store.write(fileName, content)) {
                    is CloudWriteResult.Success -> CommandResult(true, fileName = fileName)
                    is CloudWriteResult.Failure -> CommandResult(
                        false,
                        fileName = fileName,
                        message = describeError(write.error),
                        error = write.error,
                    )
                }
            } catch (e: Exception) {
                Log.w(Tag, "backupNow failed", e)
                CommandResult(false, message = e.message ?: "备份失败")
            } finally {
                client?.close()
            }

            deliver { onDone(result) }
        }
    }

    // 启用同步：保存配置 → 若当前没有其他活动的云同步，先登记统一云同步账号 →
    // 首次连接用 FirstConnect 上传完整备份，否则用 AppStart 增量同步。
    fun enableSync(provider: SyncxProvider, onDone: (CommandResult) -> Unit = {}) {
        GlobalScope.launch(Dispatchers.IO) {
            val result = runCatching {
                val repository = HostState.resolveRepository()
                    ?: return@runCatching CommandResult(false, message = "备份服务尚未就绪")
                val store = HostState.hookConfigStore
                    ?: return@runCatching CommandResult(false, message = "同步配置不可用")
                val config = store.get().withEnabled(provider, true)

                store.save(config)

                val status = runCatching { repository.observeCloudBackupStatus().first() }.getOrNull()
                val anotherSyncActive = status?.active == true
                if (!anotherSyncActive) {
                    repository.setCloudSyncActive(config.accountLabel(provider))
                }

                val password = HostState.backupPassword
                val trigger = if (anotherSyncActive) CloudSyncTrigger.AppStart else CloudSyncTrigger.FirstConnect
                repository.dispatchCloudSync(trigger, password)
                CommandResult(true)
            }.getOrElse { CommandResult(false, message = it.message ?: "启用同步失败") }

            deliver { onDone(result) }
        }
    }

    // 停用同步：只关闭扩展提供方开关，不删除云端文件。
    // 所有扩展提供方都关闭且 Google Drive 未激活时，清空统一云同步状态。
    fun disableSync(provider: SyncxProvider, onDone: (CommandResult) -> Unit = {}) {
        GlobalScope.launch(Dispatchers.IO) {
            val result = runCatching {
                val repository = HostState.resolveRepository()
                    ?: return@runCatching CommandResult(false, message = "备份服务尚未就绪")
                val store = HostState.hookConfigStore
                    ?: return@runCatching CommandResult(false, message = "同步配置不可用")
                val nextConfig = store.get().withEnabled(provider, false)

                store.save(nextConfig)

                val status = runCatching { repository.observeCloudBackupStatus().first() }.getOrNull()
                val googleActive = status?.active == true && configOrNull(status.account) == null
                if (nextConfig.enabledProviders().isEmpty() && !googleActive) {
                    repository.setCloudSyncNotConfigured()
                    repository.publishCloudSyncStatus(CloudSyncStatus.Default)
                }
                CommandResult(true)
            }.getOrElse { CommandResult(false, message = it.message ?: "停用同步失败") }

            deliver { onDone(result) }
        }
    }

    // 云端文件管理：只列出扩展同步管理的备份文件，当前自动同步文件排在第一位。
    fun listCloudFiles(provider: SyncxProvider, onDone: (CloudListResult) -> Unit) {
        GlobalScope.launch(Dispatchers.IO) {
            var client: io.ktor.client.HttpClient? = null
            val result = try {
                val config = HostState.hookConfigStore?.get()
                    ?: return@launch deliver {
                        onDone(CloudListResult.Failure(CloudStoreError.Configuration))
                    }
                client = createSyncxHttpClient()
                val store = CloudStoreFactory(client, SystemTimeProvider(), Dispatchers.IO)
                    .create(config, provider)
                    ?: return@launch deliver {
                        onDone(CloudListResult.Failure(CloudStoreError.Configuration))
                    }

                when (val list = store.list(SyncxBackupFilePrefix)) {
                    is CloudListResult.Success -> CloudListResult.Success(
                        list.files
                            .filter { SyncxBackupFiles.isManaged(it.name) }
                            .sortedWith(
                                compareBy<CloudFileInfo> { if (SyncxBackupFiles.isActive(it.name)) 0 else 1 }
                                    .thenByDescending { it.name },
                            ),
                    )

                    is CloudListResult.Failure -> list
                }
            } catch (e: Exception) {
                Log.w(Tag, "listCloudFiles failed", e)
                CloudListResult.Failure(CloudStoreError.Unknown, e.message)
            } finally {
                client?.close()
            }

            deliver { onDone(result) }
        }
    }

    // 删除快照：当前自动同步文件是恢复与自动同步的基准，界面与 ViewModel 都不提供删除入口。
    fun deleteCloudFile(provider: SyncxProvider, fileName: String, onDone: (CommandResult) -> Unit) {
        GlobalScope.launch(Dispatchers.IO) {
            if (SyncxBackupFiles.isActive(fileName)) {
                deliver { onDone(CommandResult(false, fileName = fileName, message = "当前同步文件不可删除")) }
                return@launch
            }

            var client: io.ktor.client.HttpClient? = null
            val result = try {
                val config = HostState.hookConfigStore?.get()
                    ?: return@launch deliver {
                        onDone(CommandResult(false, fileName = fileName, message = "同步配置不可用"))
                    }
                client = createSyncxHttpClient()
                val store = CloudStoreFactory(client, SystemTimeProvider(), Dispatchers.IO)
                    .create(config, provider)
                    ?: return@launch deliver {
                        onDone(CommandResult(false, fileName = fileName, message = "同步配置不完整"))
                    }

                when (val write = store.delete(fileName)) {
                    is CloudWriteResult.Success -> CommandResult(true, fileName = fileName)
                    is CloudWriteResult.Failure -> CommandResult(
                        false,
                        fileName = fileName,
                        message = describeError(write.error),
                        error = write.error,
                    )
                }
            } catch (e: Exception) {
                Log.w(Tag, "deleteCloudFile failed", e)
                CommandResult(false, fileName = fileName, message = e.message ?: "删除失败")
            } finally {
                client?.close()
            }

            deliver { onDone(result) }
        }
    }

    // 恢复快照：与 syncx 的恢复顺序一致，先把快照写回自动同步文件，
    // 再交给宿主自己的云同步任务下载、解密并按备份内容导入，避免模块内重复实现导入链路。
    fun restoreCloudFile(provider: SyncxProvider, fileName: String, onDone: (CommandResult) -> Unit) {
        GlobalScope.launch(Dispatchers.IO) {
            var client: io.ktor.client.HttpClient? = null
            val result = try {
                val repository = HostState.resolveRepository()
                    ?: return@launch deliver {
                        onDone(CommandResult(false, fileName = fileName, message = "备份服务尚未就绪"))
                    }
                val config = HostState.hookConfigStore?.get()
                    ?: return@launch deliver {
                        onDone(CommandResult(false, fileName = fileName, message = "同步配置不可用"))
                    }

                client = createSyncxHttpClient()
                val store = CloudStoreFactory(client, SystemTimeProvider(), Dispatchers.IO)
                    .create(config, provider)
                    ?: return@launch deliver {
                        onDone(CommandResult(false, fileName = fileName, message = "同步配置不完整"))
                    }

                when (val read = store.read(fileName)) {
                    is CloudReadResult.NotFound -> CommandResult(
                        false,
                        fileName = fileName,
                        message = describeError(CloudStoreError.NotFound),
                        error = CloudStoreError.NotFound,
                    )

                    is CloudReadResult.Failure -> CommandResult(
                        false,
                        fileName = fileName,
                        message = describeError(read.error),
                        error = read.error,
                    )

                    is CloudReadResult.Found -> when (val write = store.write(read.content)) {
                        is CloudWriteResult.Success -> {
                            val password = HostState.backupPassword
                            val lastSync = lastSyncMillis(config, provider)
                            val trigger = if (lastSync > 0) CloudSyncTrigger.AppStart else CloudSyncTrigger.FirstConnect
                            repository.dispatchCloudSync(trigger, password)
                            CommandResult(true, fileName = fileName)
                        }

                        is CloudWriteResult.Failure -> CommandResult(
                            false,
                            fileName = fileName,
                            message = describeError(write.error),
                            error = write.error,
                        )
                    }
                }
            } catch (e: Exception) {
                Log.w(Tag, "restoreCloudFile failed", e)
                CommandResult(false, fileName = fileName, message = e.message ?: "恢复失败")
            } finally {
                client?.close()
            }

            deliver { onDone(result) }
        }
    }

    // 同步设置页的密码状态：与 SyncxBackupSettingsViewModel 一致，
    // 只有扩展同步占用统一云状态时才把云端加密状态算作自己的；否则只看本机备份密码。
    fun backupCredentialState(
        provider: SyncxProvider,
        onDone: (encrypted: Boolean, hasPassword: Boolean, syncActive: Boolean) -> Unit,
    ) {
        GlobalScope.launch(Dispatchers.IO) {
            val repository = HostState.resolveRepository()
            val config = HostState.hookConfigStore?.refresh()
            val syncActive = config?.enabledProviders()?.isNotEmpty() == true
            val status = repository?.let {
                runCatching { it.observeCloudBackupStatus().first() }.getOrNull()
            }
            val statusOwned = syncActive && config?.providerFromAccount(status?.account) != null
            val encrypted = statusOwned && status?.encrypted == true

            deliver { onDone(encrypted, !HostState.backupPassword.isNullOrBlank(), syncActive) }
        }
    }

    // 设置备份密码：与 SyncxBackupSettingsViewModel.setPassword 一致，密码只写入进程内存储，
    // 已启用同步时再按 SetPassword 重新加密云端备份；保存动作本身不依赖宿主仓库。
    fun setBackupPassword(password: String, onDone: (CommandResult) -> Unit = {}) {
        GlobalScope.launch(Dispatchers.IO) {
            val result = runCatching {
                val syncActive = HostState.hookConfigStore
                    ?.refresh()
                    ?.enabledProviders()
                    ?.isNotEmpty() == true

                HostState.backupPassword = password
                if (syncActive) {
                    HostState.resolveRepository()
                        ?.dispatchCloudSync(CloudSyncTrigger.SetPassword, password)
                }
                CommandResult(true)
            }.getOrElse { CommandResult(false, message = it.message ?: "设置密码失败") }

            deliver { onDone(result) }
        }
    }

    // 删除备份密码：未启用同步时只与当前进程内密码比对；已启用时先用宿主仓库校验，
    // 校验通过再按 RemovePassword 让云端备份转成明文。
    fun removeBackupPassword(password: String, onDone: (CommandResult) -> Unit = {}) {
        GlobalScope.launch(Dispatchers.IO) {
            val result = runCatching {
                val syncActive = HostState.hookConfigStore
                    ?.refresh()
                    ?.enabledProviders()
                    ?.isNotEmpty() == true

                if (!syncActive) {
                    if (password != HostState.backupPassword) {
                        return@runCatching CommandResult(false, message = "备份密码不正确。")
                    }
                    HostState.backupPassword = null
                    return@runCatching CommandResult(true)
                }

                val repository = HostState.resolveRepository()
                    ?: return@runCatching CommandResult(false, message = "备份服务尚未就绪")
                if (!repository.checkCloudBackupPassword(password)) {
                    return@runCatching CommandResult(false, message = "备份密码不正确。")
                }
                repository.dispatchCloudSync(CloudSyncTrigger.RemovePassword, password)
                HostState.backupPassword = null
                CommandResult(true)
            }.getOrElse { CommandResult(false, message = it.message ?: "删除密码失败") }

            deliver { onDone(result) }
        }
    }

    // 删除扩展同步的云端备份：路由层只删已启用的扩展提供方，不影响 Google Drive。
    // 只有当前云状态被扩展同步占用时才清空统一状态。
    fun wipeSyncx() {
        GlobalScope.launch(Dispatchers.IO) {
            runCatching {
                val repository = HostState.resolveRepository() ?: return@runCatching
                val routed = HostState.routedGoogleDrive ?: return@runCatching
                val local = XposedHelpers.getObjectField(repository, "local") as? BackupLocalSource
                    ?: return@runCatching

                val status = local.getRemoteBackupStatus()

                routed.deleteBackupFiles()

                if (CloudSyncAccounts.isSyncx(status.account)) {
                    repository.setCloudSyncNotConfigured()
                }
            }.onFailure { Log.w(Tag, "wipeSyncx failed", it) }
        }
    }

    private fun lastSyncMillis(config: SyncxConfig, provider: SyncxProvider): Long {
        return when (provider) {
            SyncxProvider.WEBDAV -> config.webDavLastSyncMillis
            SyncxProvider.S3 -> config.s3LastSyncMillis
        }
    }

    private fun configOrNull(account: String?): SyncxProvider? =
        HostState.hookConfigStore?.refresh()?.providerFromAccount(account)

    private fun describeError(error: CloudStoreError): String = when (error) {
        CloudStoreError.AuthFailure -> "身份验证失败，请检查凭据。"
        CloudStoreError.NotFound -> "未找到远程路径或存储桶。"
        CloudStoreError.NetworkUnavailable -> "网络不可用，请检查端点和网络连接。"
        CloudStoreError.HttpApiFailure -> "服务器返回错误。"
        CloudStoreError.Configuration -> "配置不完整或无效。"
        CloudStoreError.Unknown -> "未知错误。"
    }

    private fun deliver(block: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            block()
        } else {
            MainHandler.post(block)
        }
    }

    private val MainHandler = Handler(Looper.getMainLooper())

    private const val Tag = "SyncxHook"
}

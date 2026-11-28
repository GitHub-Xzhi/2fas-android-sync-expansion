package com.twofasapp.feature.syncx.data

import android.content.Context
import com.twofasapp.data.services.domain.BackupContent
import com.twofasapp.data.services.domain.CloudSyncAccounts
import com.twofasapp.data.services.local.BackupLocalSource
import com.twofasapp.data.services.local.model.RemoteBackupStatusEntity
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import timber.log.Timber

internal enum class TrackedProvider {
    WEBDAV,
    S3,
    GOOGLE,
}

/**
 * 记录最后一次生效的同步提供方。
 *
 * 删除云端备份时，上游会先清掉同步状态再启动 Worker；只读当前状态会不知道应该删哪一端。
 */
internal class SyncxActiveProviderTracker(
    context: Context,
    backupLocalSource: BackupLocalSource,
    configStore: SyncxConfigStore,
    io: CoroutineDispatcher,
) {
    private val preferences = context.applicationContext
        .getSharedPreferences(PreferencesFile, Context.MODE_PRIVATE)

    private val scope = CoroutineScope(SupervisorJob() + io)

    init {
        // 只记录 ACTIVE 状态，删除备份前状态被清空时还能找回最后生效的提供方。
        scope.launch {
            backupLocalSource.observeRemoteBackupStatus().collect { status ->
                if (status.state == RemoteBackupStatusEntity.State.ACTIVE) {
                    val provider = when {
                        status.account?.startsWith(CloudSyncAccounts.WEBDAV_PREFIX) == true -> TrackedProvider.WEBDAV
                        status.account?.startsWith(CloudSyncAccounts.S3_PREFIX) == true -> TrackedProvider.S3
                        else -> TrackedProvider.GOOGLE
                    }

                    preferences.edit().putString(ActiveProviderKey, provider.name).apply()
                    Timber.d("SyncX active provider: %s", provider.name)
                }

                // 关闭 Google Drive 会清空统一状态；若扩展同步仍启用，把状态恢复到扩展提供方。
                if (status.state == RemoteBackupStatusEntity.State.NOT_CONFIGURED) {
                    val config = configStore.get().normalized()
                    val primary = config.primaryProvider()
                    if (primary != null) {
                        backupLocalSource.setRemoteBackupStatus(
                            RemoteBackupStatusEntity(
                                state = RemoteBackupStatusEntity.State.ACTIVE,
                                account = config.accountLabel(primary),
                                schemaVersion = BackupContent.CurrentSchema,
                            ),
                        )
                        Timber.d("SyncX restored active state for %s", primary.name)
                    }
                }
            }
        }
    }

    fun lastActiveProvider(): TrackedProvider? {
        val stored = preferences.getString(ActiveProviderKey, null) ?: return null
        return runCatching { TrackedProvider.valueOf(stored) }.getOrNull()
    }

    // 启用扩展同步时主动写一次，避免状态流还没回调就先触发了 Worker。
    fun markActive(provider: SyncxProvider) {
        val tracked = when (provider) {
            SyncxProvider.WEBDAV -> TrackedProvider.WEBDAV
            SyncxProvider.S3 -> TrackedProvider.S3
        }

        preferences.edit().putString(ActiveProviderKey, tracked.name).commit()
    }

    private companion object {
        const val PreferencesFile = "2fas-syncx-state"
        const val ActiveProviderKey = "activeProvider"
    }
}

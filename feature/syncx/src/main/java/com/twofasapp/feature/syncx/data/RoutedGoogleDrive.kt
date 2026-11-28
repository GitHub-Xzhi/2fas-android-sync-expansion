package com.twofasapp.feature.syncx.data

import com.twofasapp.data.cloud.googledrive.GoogleDrive
import com.twofasapp.data.cloud.googledrive.GoogleDriveError
import com.twofasapp.data.cloud.googledrive.GoogleDriveFileResult
import com.twofasapp.data.cloud.googledrive.GoogleDriveResult
import com.twofasapp.data.services.local.BackupLocalSource
import com.twofasapp.data.services.local.model.RemoteBackupStatusEntity
import timber.log.Timber

// 对上游暴露成 GoogleDrive，内部按当前生效提供方转发请求。
internal class RoutedGoogleDrive(
    private val configStore: SyncxConfigStore,
    private val backupLocalSource: BackupLocalSource,
    private val storeFactory: CloudStoreFactory,
    private val tracker: SyncxActiveProviderTracker,
    private val fallback: GoogleDrive,
) : GoogleDrive {

    override suspend fun getBackupFile(): GoogleDriveFileResult {
        val (config, provider) = activeConfig() ?: return fallback.getBackupFile()
        val store = storeFactory.create(config, provider)
            ?: return GoogleDriveFileResult.Failure(GoogleDriveError.CredentialsNotFound)

        Timber.d("SyncX reading backup from %s", provider.name)

        return when (val result = store.read()) {
            is CloudReadResult.Found -> GoogleDriveFileResult.Success(result.content)
            is CloudReadResult.NotFound -> GoogleDriveFileResult.Failure(GoogleDriveError.FileNotFound)
            is CloudReadResult.Failure -> {
                Timber.w("SyncX read failed: %s %s", result.error.name, result.detail.orEmpty())
                GoogleDriveFileResult.Failure(result.error.asGoogleDriveError())
            }
        }
    }

    override suspend fun updateBackupFile(backupContent: String): GoogleDriveResult {
        val (config, provider) = activeConfig() ?: return fallback.updateBackupFile(backupContent)
        val store = storeFactory.create(config, provider)
            ?: return GoogleDriveResult.Failure(GoogleDriveError.CredentialsNotFound)

        Timber.d("SyncX writing backup to %s", provider.name)

        return when (val result = store.write(backupContent)) {
            is CloudWriteResult.Success -> GoogleDriveResult.Success
            is CloudWriteResult.Failure -> {
                Timber.w("SyncX write failed: %s %s", result.error.name, result.detail.orEmpty())
                GoogleDriveResult.Failure(result.error.asGoogleDriveError())
            }
        }
    }

    // 删除只处理扩展提供方；Google Drive 的删除由限定实现直接执行，不经过这里。
    override suspend fun deleteBackupFiles(): GoogleDriveResult {
        val config = configStore.get()
        val currentStatus = backupLocalSource.getRemoteBackupStatus()

        val currentProvider = if (currentStatus.state == RemoteBackupStatusEntity.State.ACTIVE) {
            config.providerFromAccount(currentStatus.account)
        } else {
            null
        }

        val provider = currentProvider ?: when (tracker.lastActiveProvider()) {
            TrackedProvider.WEBDAV -> SyncxProvider.WEBDAV
            TrackedProvider.S3 -> SyncxProvider.S3
            TrackedProvider.GOOGLE,
            null,
            -> null
        }

        if (config.enabled.not() || provider == null) {
            return GoogleDriveResult.Success
        }

        val store = storeFactory.create(config, provider)
            ?: return GoogleDriveResult.Failure(GoogleDriveError.CredentialsNotFound)

        Timber.d("SyncX deleting backup from %s", provider.name)

        return when (val result = store.delete()) {
            is CloudWriteResult.Success -> GoogleDriveResult.Success
            is CloudWriteResult.Failure -> {
                Timber.w("SyncX delete failed: %s %s", result.error.name, result.detail.orEmpty())
                GoogleDriveResult.Failure(result.error.asGoogleDriveError())
            }
        }
    }

    // 读写只跟随当前 active 状态；用户切回 Google Drive 后，这里会自动退回 fallback。
    private suspend fun activeConfig(): Pair<SyncxConfig, SyncxProvider>? {
        val config = configStore.get()
        if (config.enabled.not()) {
            return null
        }

        val status = backupLocalSource.getRemoteBackupStatus()
        if (status.state != RemoteBackupStatusEntity.State.ACTIVE) {
            return null
        }

        val provider = config.providerFromAccount(status.account) ?: return null
        return config to provider
    }

    // 映射到上游已有错误枚举，备份页才能继续显示统一错误状态。
    private fun CloudStoreError.asGoogleDriveError(): GoogleDriveError {
        return when (this) {
            CloudStoreError.AuthFailure -> GoogleDriveError.AuthFailure
            CloudStoreError.NotFound -> GoogleDriveError.FileNotFound
            CloudStoreError.NetworkUnavailable -> GoogleDriveError.NetworkUnavailable
            CloudStoreError.HttpApiFailure -> GoogleDriveError.HttpApiFailure
            CloudStoreError.Configuration -> GoogleDriveError.CredentialsNotFound
            CloudStoreError.Unknown -> GoogleDriveError.Unknown
        }
    }
}

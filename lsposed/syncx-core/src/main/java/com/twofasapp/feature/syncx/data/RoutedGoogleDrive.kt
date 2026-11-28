package com.twofasapp.feature.syncx.data

import com.twofasapp.common.time.TimeProvider
import com.twofasapp.data.cloud.googledrive.GoogleDrive
import com.twofasapp.data.cloud.googledrive.GoogleDriveError
import com.twofasapp.data.cloud.googledrive.GoogleDriveFileResult
import com.twofasapp.data.cloud.googledrive.GoogleDriveResult
import com.twofasapp.data.services.local.BackupLocalSource
import com.twofasapp.data.services.local.model.RemoteBackupStatusEntity
import timber.log.Timber

// 对上游暴露成 GoogleDrive，内部同时分发到 Google Drive 与所有已启用的扩展提供方。
// 配置来源抽象为 SyncxConfigStoreLike：宿主进程经 ContentResolver 读取模块 App 的加密偏好。
class RoutedGoogleDrive(
    private val configStore: SyncxConfigStoreLike,
    private val backupLocalSource: BackupLocalSource,
    private val storeFactory: CloudStoreFactory,
    private val timeProvider: TimeProvider,
    private val fallback: GoogleDrive,
) : GoogleDrive {

    override suspend fun getBackupFile(): GoogleDriveFileResult {
        val config = configStore.get().normalized()
        val status = backupLocalSource.getRemoteBackupStatus()
        val statusProvider = if (status.state == RemoteBackupStatusEntity.State.ACTIVE) {
            config.providerFromAccount(status.account)
        } else {
            null
        }
        val googleActive = status.state == RemoteBackupStatusEntity.State.ACTIVE && statusProvider == null

        // Google Drive 正在生效时优先读它；否则读当前启用的扩展提供方。
        if (googleActive) {
            return fallback.getBackupFile()
        }

        val provider = statusProvider?.takeIf { config.isEnabled(it) } ?: config.primaryProvider()
        if (provider == null) {
            return fallback.getBackupFile()
        }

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
        val config = configStore.get().normalized()
        val status = backupLocalSource.getRemoteBackupStatus()
        val googleActive = status.state == RemoteBackupStatusEntity.State.ACTIVE &&
            config.providerFromAccount(status.account) == null
        val providers = config.enabledProviders()

        var hasSuccess = false
        var firstFailure: GoogleDriveError? = null

        if (googleActive) {
            when (val result = fallback.updateBackupFile(backupContent)) {
                is GoogleDriveResult.Success -> hasSuccess = true
                is GoogleDriveResult.Failure -> firstFailure = result.error
            }
        }

        providers.forEach { provider ->
            val store = storeFactory.create(config, provider)
            if (store == null) {
                if (firstFailure == null) firstFailure = GoogleDriveError.CredentialsNotFound
                return@forEach
            }

            Timber.d("SyncX writing backup to %s", provider.name)

            when (val result = store.write(backupContent)) {
                is CloudWriteResult.Success -> {
                    hasSuccess = true
                    val latest = configStore.get().normalized()
                    configStore.save(latest.withLastSync(provider, timeProvider.systemCurrentTime()))
                }

                is CloudWriteResult.Failure -> {
                    Timber.w("SyncX write failed (%s): %s %s", provider.name, result.error.name, result.detail.orEmpty())
                    if (firstFailure == null) {
                        firstFailure = result.error.asGoogleDriveError()
                    }
                }
            }
        }

        // 扩展未启用时保持上游 Google Drive 的原始行为。
        if (googleActive.not() && providers.isEmpty()) {
            return fallback.updateBackupFile(backupContent)
        }

        return if (hasSuccess) {
            GoogleDriveResult.Success
        } else {
            GoogleDriveResult.Failure(firstFailure ?: GoogleDriveError.CredentialsNotFound)
        }
    }

    // 删除所有已启用的扩展提供方；Google Drive 的删除由限定实现直接执行。
    override suspend fun deleteBackupFiles(): GoogleDriveResult {
        val config = configStore.get().normalized()
        val providers = config.enabledProviders()
        if (providers.isEmpty()) {
            return GoogleDriveResult.Success
        }

        var hasSuccess = false
        var firstFailure: GoogleDriveError? = null

        providers.forEach { provider ->
            val store = storeFactory.create(config, provider)
            if (store == null) {
                if (firstFailure == null) firstFailure = GoogleDriveError.CredentialsNotFound
                return@forEach
            }

            Timber.d("SyncX deleting backup from %s", provider.name)

            when (val result = store.delete()) {
                is CloudWriteResult.Success -> hasSuccess = true
                is CloudWriteResult.Failure -> {
                    Timber.w("SyncX delete failed (%s): %s %s", provider.name, result.error.name, result.detail.orEmpty())
                    if (firstFailure == null) {
                        firstFailure = result.error.asGoogleDriveError()
                    }
                }
            }
        }

        return if (hasSuccess) {
            GoogleDriveResult.Success
        } else {
            GoogleDriveResult.Failure(firstFailure ?: GoogleDriveError.CredentialsNotFound)
        }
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

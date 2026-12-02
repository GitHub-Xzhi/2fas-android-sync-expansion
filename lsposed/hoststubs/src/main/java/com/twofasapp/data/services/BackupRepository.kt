// 宿主类型桩（编译期）：与上游 6.1.0 同名同包同签名。
// HostReconciler 通过宿主 Koin 取实例，只调用下面这些方法。
package com.twofasapp.data.services

import com.twofasapp.data.services.domain.CloudBackupStatus
import com.twofasapp.data.services.domain.CloudSyncStatus
import com.twofasapp.data.services.domain.CloudSyncTrigger
import com.twofasapp.data.services.local.model.RemoteBackupKey
import kotlinx.coroutines.flow.Flow

interface BackupRepository {
    fun dispatchCloudSync(trigger: CloudSyncTrigger, password: String? = null)

    suspend fun createBackupContentSerialized(
        password: String? = null,
        keyEncoded: String? = null,
        saltEncoded: String? = null,
        account: String? = null,
    ): String

    suspend fun setCloudSyncActive(email: String)

    suspend fun setCloudSyncNotConfigured()

    suspend fun getRemoteBackupKey(): RemoteBackupKey

    fun observeCloudBackupStatus(): Flow<CloudBackupStatus>

    fun observeCloudSyncStatus(): Flow<CloudSyncStatus>

    fun observePasswordForCloudSync(): Flow<String?>

    fun setPasswordForCloudSync(password: String?)

    suspend fun checkCloudBackupPassword(password: String?): Boolean

    fun publishCloudSyncStatus(status: CloudSyncStatus)
}

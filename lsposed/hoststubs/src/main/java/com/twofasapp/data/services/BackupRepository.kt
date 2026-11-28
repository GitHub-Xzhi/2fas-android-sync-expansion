// 宿主类型桩（编译期）：与上游 6.1.0 同名同包同签名。
// HostReconciler 通过宿主 Koin 取实例，只调用下面这些方法。
package com.twofasapp.data.services

import com.twofasapp.data.services.domain.CloudBackupStatus
import com.twofasapp.data.services.domain.CloudSyncStatus
import com.twofasapp.data.services.domain.CloudSyncTrigger
import kotlinx.coroutines.flow.Flow

interface BackupRepository {
    fun dispatchCloudSync(trigger: CloudSyncTrigger, password: String? = null)

    suspend fun setCloudSyncActive(email: String)

    suspend fun setCloudSyncNotConfigured()

    fun observeCloudBackupStatus(): Flow<CloudBackupStatus>

    fun observeCloudSyncStatus(): Flow<CloudSyncStatus>
}
